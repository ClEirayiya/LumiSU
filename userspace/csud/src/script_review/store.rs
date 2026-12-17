//! Root-private, bounded request storage. One answer consumes one request, never a whitelist.
use std::fmt::Write as _;
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Write};
use std::os::unix::fs::{MetadataExt, OpenOptionsExt, PermissionsExt};
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use anyhow::{Context, Result, bail, ensure};
use serde_json::{Value, json};

const MAX_RECORD: usize = 2 * 1024 * 1024;
const MAX_HISTORY: usize = 128;
pub const DEFAULT_TIMEOUT: u64 = 90;
/// Cap on whitelisted uids so a single config cannot grow without bound.
pub const MAX_ALLOWLIST: usize = 512;

/// Whitelistable uids are external app/shell ids only; root itself is never listed.
pub fn valid_allow_uid(uid: u64) -> bool {
    let appid = uid % 100_000;
    appid == 2000 || (10_000..100_000).contains(&appid)
}
/// Version 2 makes the default disabled and migrates legacy configs once.
pub const SETTINGS_SCHEMA: u64 = 2;
/// Review strategies, in order of increasing strictness.
pub const STRATEGIES: [&str; 4] = ["off", "observe", "smart", "strict"];

pub fn now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |v| v.as_secs())
}

pub fn nonce() -> Result<String> {
    let mut bytes = [0_u8; 16];
    File::open("/dev/urandom")?.read_exact(&mut bytes)?;
    let mut encoded = String::with_capacity(bytes.len() * 2);
    for byte in bytes {
        write!(encoded, "{byte:02x}")?;
    }
    Ok(encoded)
}

pub fn valid_id(id: &str) -> bool {
    id.len() == 32 && id.bytes().all(|b| b.is_ascii_hexdigit())
}

fn secure_dir(path: &Path) -> Result<()> {
    if !path.exists() {
        fs::create_dir(path)?;
        fs::set_permissions(path, fs::Permissions::from_mode(0o700))?;
    }
    let m = fs::symlink_metadata(path)?;
    ensure!(
        m.is_dir() && !m.file_type().is_symlink(),
        "not a private directory"
    );
    ensure!(
        m.uid() == unsafe { libc::geteuid() } && m.mode().trailing_zeros() >= 6,
        "unsafe directory ownership/mode"
    );
    Ok(())
}

fn read_json(path: &Path) -> Result<Value> {
    let mut f = OpenOptions::new()
        .read(true)
        .custom_flags(libc::O_NOFOLLOW | libc::O_NONBLOCK)
        .open(path)?;
    let m = f.metadata()?;
    ensure!(
        m.is_file()
            && m.nlink() == 1
            && m.uid() == unsafe { libc::geteuid() }
            && m.mode().trailing_zeros() >= 6,
        "unsafe record"
    );
    ensure!(m.len() <= MAX_RECORD as u64, "record is too large");
    let mut bytes = Vec::new();
    Read::by_ref(&mut f)
        .take((MAX_RECORD + 1) as u64)
        .read_to_end(&mut bytes)?;
    ensure!(bytes.len() <= MAX_RECORD, "record grew while reading");
    Ok(serde_json::from_slice(&bytes)?)
}

fn write_new(path: &Path, value: &Value) -> Result<()> {
    let bytes = serde_json::to_vec(value)?;
    ensure!(bytes.len() <= MAX_RECORD, "record is too large");
    let mut f = OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(0o600)
        .custom_flags(libc::O_NOFOLLOW)
        .open(path)?;
    f.write_all(&bytes)?;
    f.sync_all()?;
    Ok(())
}

fn atomic_json(path: &Path, value: &Value) -> Result<()> {
    let parent = path.parent().context("record parent")?;
    secure_dir(parent)?;
    let staging = parent.join(format!(".{}.tmp", nonce()?));
    let result: Result<()> = (|| {
        write_new(&staging, value)?;
        fs::rename(&staging, path)?;
        File::open(parent)?.sync_all()?;
        Ok(())
    })();
    if result.is_err() {
        let _ = fs::remove_file(staging);
    }
    result
}

#[derive(Debug)]
pub enum Publication {
    Durable,
    PublishedButNotDurable(std::io::Error),
}

fn publish_new_json_with(
    path: &Path,
    value: &Value,
    sync_parent: impl FnOnce(&Path) -> std::io::Result<()>,
) -> Result<Publication> {
    use std::ffi::CString;
    use std::os::unix::ffi::OsStrExt;
    let parent = path.parent().context("record parent")?;
    secure_dir(parent)?;
    let staging = parent.join(format!(".{}.tmp", nonce()?));
    let result: Result<Publication> = (|| {
        write_new(&staging, value)?;
        let from = CString::new(staging.as_os_str().as_bytes())?;
        let to = CString::new(path.as_os_str().as_bytes())?;
        // Rename is the visibility commit point. Never report a later fsync failure
        // as an unpublished vote/grant: another reader can already consume it.
        let rc = unsafe {
            libc::syscall(
                libc::SYS_renameat2,
                libc::AT_FDCWD,
                from.as_ptr(),
                libc::AT_FDCWD,
                to.as_ptr(),
                1u32,
            )
        };
        if rc != 0 {
            return Err(std::io::Error::last_os_error()).context("publish new record");
        }
        Ok(match sync_parent(parent) {
            Ok(()) => Publication::Durable,
            Err(error) => Publication::PublishedButNotDurable(error),
        })
    })();
    if result.is_err() {
        let _ = fs::remove_file(staging);
    }
    result
}

fn publish_new_json(path: &Path, value: &Value) -> Result<Publication> {
    publish_new_json_with(path, value, |parent| File::open(parent)?.sync_all())
}

fn atomic_new_json(path: &Path, value: &Value) -> Result<()> {
    match publish_new_json(path, value)? {
        Publication::Durable => {}
        Publication::PublishedButNotDurable(error) => {
            log::warn!("record published, but directory durability is unconfirmed: {error}");
        }
    }
    Ok(())
}

#[derive(Clone)]
pub struct Store {
    root: PathBuf,
}

impl Store {
    pub fn open(root: &Path) -> Result<Self> {
        // The caller creates /data/adb/csu; do not recursively traverse attacker symlinks.
        secure_dir(root)?;
        for d in [
            "pending", "content", "answers", "history", "grants", "policies",
        ] {
            secure_dir(&root.join(d))?;
        }
        Ok(Self {
            root: root.to_path_buf(),
        })
    }
    fn path(&self, dir: &str, id: &str) -> Result<PathBuf> {
        ensure!(valid_id(id), "invalid request identifier");
        Ok(self.root.join(dir).join(format!("{id}.json")))
    }
    fn records(&self, dir: &str) -> Result<Vec<Value>> {
        let mut values = Vec::new();
        for entry in fs::read_dir(self.root.join(dir))?.take(512) {
            let entry = entry?;
            let path = entry.path();
            if path.extension().and_then(|s| s.to_str()) != Some("json") {
                continue;
            }
            let value = read_json(&path)?;
            values.push(value);
        }
        values.sort_by_key(|v| std::cmp::Reverse(v["created_at"].as_u64().unwrap_or(0)));
        Ok(values)
    }
    pub fn settings(&self) -> Result<Value> {
        let p = self.root.join("config.json");
        if !p.exists() {
            return Ok(json!({
                "schema": SETTINGS_SCHEMA,
                "strategy": "off",
                "enabled": false,
                "direct_confirm": false,
                "timeout_secs": DEFAULT_TIMEOUT,
                "allowlist": [],
                "allow_system": true,
            }));
        }
        let mut v = read_json(&p)?;
        ensure!(
            v["enabled"].is_boolean()
                && v["direct_confirm"].is_boolean()
                && v["timeout_secs"]
                    .as_u64()
                    .is_some_and(|n| (5..=120).contains(&n))
                && v.get("schema")
                    .is_none_or(|s| s.as_u64().is_some_and(|n| n <= SETTINGS_SCHEMA)),
            "invalid script review settings"
        );
        let strategy = if v["schema"].as_u64() != Some(SETTINGS_SCHEMA) {
            // Before schema 2 the implicit default was enabled. Require a fresh
            // explicit opt-in instead of silently arming the kernel gate on upgrade.
            "off".to_owned()
        } else if let Some(raw) = v.get("strategy") {
            ensure!(
                raw.as_str().is_some_and(|s| STRATEGIES.contains(&s)),
                "invalid script review settings"
            );
            raw.as_str().unwrap_or_default().to_owned()
        } else if v["enabled"].as_bool() == Some(false) {
            "off".to_owned()
        } else if v["auto_allow_safe"].as_bool() == Some(false) {
            // Configs written before strategies carried only the hidden auto_allow_safe
            // switch; false meant "ask for every script", which is strict now.
            "strict".to_owned()
        } else {
            "smart".to_owned()
        };
        v["strategy"] = json!(strategy);
        // "enabled" stays on the wire for older Manager builds and is always
        // derived from the strategy.
        v["enabled"] = json!(strategy != "off");
        v["schema"] = json!(SETTINGS_SCHEMA);
        if let Some(map) = v.as_object_mut() {
            map.remove("auto_allow_safe");
        }
        if let Some(list) = v.get("allowlist") {
            ensure!(
                list.as_array().is_some_and(|a| {
                    a.len() <= MAX_ALLOWLIST
                        && a.iter().all(|u| u.as_u64().is_some_and(valid_allow_uid))
                }),
                "invalid script review settings"
            );
        }
        v["allowlist"] = v.get("allowlist").cloned().unwrap_or_else(|| json!([]));
        if let Some(b) = v.get("allow_system") {
            ensure!(b.is_boolean(), "invalid script review settings");
        }
        v["allow_system"] = v.get("allow_system").cloned().unwrap_or(json!(true));
        Ok(v)
    }
    pub fn config(&self) -> Result<Value> {
        let mut v = self.settings()?;
        v["source_policies"] = Value::Array(self.records("policies")?);
        Ok(v)
    }
    pub fn update(&self, fields: &[String]) -> Result<()> {
        let mut v = self.settings()?;
        let mut strategy = v["strategy"].as_str().unwrap_or("off").to_owned();
        for field in fields {
            let (k, s) = field.split_once('=').context("expected key=value")?;
            match k {
                "strategy" => {
                    ensure!(
                        STRATEGIES.contains(&s),
                        "strategy must be off, observe, smart, or strict"
                    );
                    s.clone_into(&mut strategy);
                }
                "enabled" => match s {
                    "1" | "true" => {
                        if strategy == "off" {
                            "smart".clone_into(&mut strategy);
                        }
                    }
                    "0" | "false" => "off".clone_into(&mut strategy),
                    _ => bail!("expected true/false"),
                },
                "auto_allow_safe" => {
                    // Legacy switch: only moves between the two prompting strategies.
                    match s {
                        "1" | "true" if strategy == "strict" => "smart".clone_into(&mut strategy),
                        "0" | "false" if strategy == "smart" => "strict".clone_into(&mut strategy),
                        "1" | "true" | "0" | "false" => {}
                        _ => bail!("expected true/false"),
                    }
                }
                "direct_confirm" => {
                    v[k] = json!(match s {
                        "1" | "true" => true,
                        "0" | "false" => false,
                        _ => bail!("expected true/false"),
                    });
                }
                "timeout_secs" => {
                    let n = s.parse::<u64>()?;
                    ensure!((5..=120).contains(&n), "timeout must be 5..120 seconds");
                    v[k] = json!(n);
                }
                "allowlist" => {
                    let mut list = v["allowlist"].as_array().cloned().unwrap_or_default();
                    if let Some(rest) = s.strip_prefix('+') {
                        let uid = rest.parse::<u64>().context("expected uid")?;
                        ensure!(valid_allow_uid(uid), "uid must be an external app uid");
                        if !list.iter().any(|u| u.as_u64() == Some(uid)) {
                            ensure!(list.len() < MAX_ALLOWLIST, "allowlist is full");
                            list.push(json!(uid));
                        }
                    } else if let Some(rest) = s.strip_prefix('-') {
                        let uid = rest.parse::<u64>().context("expected uid")?;
                        list.retain(|u| u.as_u64() != Some(uid));
                    } else if s.is_empty() {
                        list.clear();
                    } else {
                        let mut next: Vec<Value> = Vec::new();
                        for part in s.split(',').map(str::trim).filter(|p| !p.is_empty()) {
                            let uid = part.parse::<u64>().context("expected uid")?;
                            ensure!(valid_allow_uid(uid), "uid must be an external app uid");
                            if !next.iter().any(|u| u.as_u64() == Some(uid)) {
                                next.push(json!(uid));
                            }
                        }
                        ensure!(next.len() <= MAX_ALLOWLIST, "allowlist is full");
                        list = next;
                    }
                    v["allowlist"] = json!(list);
                }
                "allow_system" => {
                    v[k] = json!(match s {
                        "1" | "true" => true,
                        "0" | "false" => false,
                        _ => bail!("expected true/false"),
                    });
                }
                _ => bail!("unknown script review setting"),
            }
        }
        v["strategy"] = json!(strategy);
        v["enabled"] = json!(strategy != "off");
        v["schema"] = json!(SETTINGS_SCHEMA);
        atomic_json(&self.root.join("config.json"), &v)
    }
    pub fn publish(&self, mut request: Value, content: &Value) -> Result<String> {
        let id = nonce()?;
        request["id"] = json!(id);
        // Content is separate so history and pending-list serialization cannot leak it.
        atomic_new_json(&self.path("content", &id)?, content)?;
        if let Err(e) = atomic_new_json(&self.path("pending", &id)?, &request) {
            let _ = fs::remove_file(self.path("content", &id)?);
            return Err(e);
        }
        Ok(id)
    }
    pub fn request(&self, id: &str) -> Result<Value> {
        read_json(&self.path("pending", id)?)
    }
    pub fn content(&self, id: &str) -> Result<Value> {
        let v = self.request(id)?;
        ensure!(
            v["expires_at"].as_u64().is_some_and(|t| t > now()),
            "request expired"
        );
        read_json(&self.path("content", id)?)
    }
    pub fn pending(&self) -> Result<Vec<Value>> {
        Ok(self
            .records("pending")?
            .into_iter()
            .filter(|v| {
                v["expires_at"].as_u64().is_some_and(|t| t > now())
                    && super::process::request_process_alive(v)
            })
            .collect())
    }
    pub fn answer(
        &self,
        id: &str,
        choice: &str,
        digest: &str,
        seconds: u64,
        ack: bool,
    ) -> Result<()> {
        ensure!(
            matches!(choice, "allow" | "deny" | "temporary"),
            "unknown decision"
        );
        let v = self.request(id)?;
        ensure!(
            v["digest"].as_str() == Some(digest),
            "request digest changed"
        );
        ensure!(
            v["expires_at"].as_u64().is_some_and(|t| t > now()),
            "request expired"
        );
        ensure!(
            super::process::request_process_alive(&v),
            "request process exited or changed identity"
        );
        let risk = v["report"]["risk"].as_str().unwrap_or("unknown");
        let complete = v["report"]["complete"].as_bool().unwrap_or(false);
        if choice != "deny" && (!complete || matches!(risk, "high" | "critical" | "unknown")) {
            ensure!(ack, "explicit extra risk acknowledgement required");
        }
        if choice == "temporary" {
            ensure!(
                complete && matches!(risk, "safe" | "low" | "medium"),
                "temporary grants require complete non-high-risk analysis"
            );
            ensure!(
                (1..=3600).contains(&seconds),
                "temporary grant must expire within one hour"
            );
        }
        // create_new makes the first explicit answer win. A later tap cannot overwrite it.
        atomic_new_json(
            &self.path("answers", id)?,
            &json!({"choice":choice,"digest":digest,"seconds":seconds,"acknowledged":ack,"created_at":now()}),
        )
    }
    pub fn decision(&self, id: &str) -> Result<Option<Value>> {
        let p = self.path("answers", id)?;
        if !p.exists() {
            return Ok(None);
        }
        Ok(Some(read_json(&p)?))
    }
    pub fn finish(&self, id: &str, decision: &str, outcome: &str) -> Result<()> {
        let mut v = self.request(id)?;
        v["decision"] = json!(decision);
        v["outcome"] = json!(outcome);
        v["finished_at"] = json!(now());
        v["status"] = json!("finished");
        // History deliberately omits script text, raw argv, paths and finding literals.
        v["execution"] = json!({"entry":v["execution"]["entry"],"program_name":v["execution"]["program"].as_str().and_then(|s|Path::new(s).file_name()).and_then(|s|s.to_str())});
        if let Some(source) = v["source"].as_object_mut() {
            source.remove("chain");
        }
        if let Some(report) = v["report"].as_object_mut() {
            report.remove("sources");
            report.remove("targets");
            report.remove("summary");
            let limitation_count = report
                .get("limitations")
                .and_then(Value::as_array)
                .map_or(0, Vec::len);
            report.remove("limitations");
            report.insert("limitation_count".into(), json!(limitation_count));
            if let Some(rows) = report.get_mut("findings").and_then(Value::as_array_mut) {
                for r in rows {
                    if let Some(o) = r.as_object_mut() {
                        for key in ["source", "command", "targets", "reason"] {
                            o.remove(key);
                        }
                    }
                }
            }
        }
        atomic_json(&self.path("history", id)?, &v)?;
        for dir in ["pending", "content", "answers"] {
            let _ = fs::remove_file(self.path(dir, id)?);
        }
        self.prune_history()
    }
    fn prune_history(&self) -> Result<()> {
        let rows = self.records("history")?;
        for v in rows.iter().skip(MAX_HISTORY) {
            if let Some(id) = v["id"].as_str() {
                let _ = fs::remove_file(self.path("history", id)?);
            }
        }
        Ok(())
    }
    pub fn history(&self) -> Result<Vec<Value>> {
        self.records("history")
    }
    pub fn grant(&self, request: &Value, seconds: u64) -> Result<Publication> {
        let id = nonce()?;
        let t = now();
        publish_new_json(
            &self.path("grants", &id)?,
            &json!({"id":id,"kind":"temporary","uid":request["source"]["uid"],"digest":request["digest"],"created_at":t,"expires_at":t+seconds.min(3600)}),
        )
    }
    pub fn grants(&self) -> Result<Vec<Value>> {
        let mut out = Vec::new();
        for v in self.records("grants")? {
            if v["expires_at"].as_u64().is_some_and(|t| t > now()) {
                out.push(v);
            } else if let Some(id) = v["id"].as_str() {
                let _ = fs::remove_file(self.path("grants", id)?);
            }
        }
        Ok(out)
    }
    pub fn has_grant(&self, uid: Option<u64>, digest: &str) -> Result<bool> {
        Ok(uid.is_some()
            && self
                .grants()?
                .iter()
                .any(|v| v["uid"].as_u64() == uid && v["digest"].as_str() == Some(digest)))
    }
    pub fn revoke(&self, id: &str) -> Result<()> {
        fs::remove_file(self.path("grants", id)?).context("grant not found")
    }
    pub fn source_policy(&self, uid: u32, policy: &str) -> Result<()> {
        ensure!(
            super::process::external_uid(uid),
            "source policy requires an app or shell UID"
        );
        ensure!(
            matches!(policy, "ask" | "deny"),
            "source policy is ask or deny, never implicit allow"
        );
        let path = self.root.join("policies").join(format!("{uid}.json"));
        atomic_json(&path, &json!({"uid":uid,"policy":policy}))
    }
    pub fn denied_source(&self, uid: Option<u64>) -> Result<bool> {
        let Some(uid) = uid else {
            return Ok(false);
        };
        ensure!(u32::try_from(uid).is_ok(), "invalid UID");
        let path = self.root.join("policies").join(format!("{uid}.json"));
        if !path.exists() {
            return Ok(false);
        }
        Ok(read_json(&path)?["policy"].as_str() == Some("deny"))
    }
    pub fn sweep(&self) -> Result<()> {
        for request in self.records("pending")? {
            if (request["expires_at"].as_u64().is_none_or(|t| t <= now())
                || !super::process::request_process_alive(&request))
                && let Some(id) = request["id"].as_str()
            {
                self.finish(id, "deny", "expired_or_process_exited")?;
            }
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn identifiers_are_not_paths() {
        assert!(valid_id("1234567890abcdef1234567890abcdef"));
        assert!(!valid_id("../../etc/passwd"));
        assert!(!valid_id("1"));
    }
    #[test]
    fn private_config_roundtrip() {
        let d = tempfile::tempdir().unwrap();
        fs::set_permissions(d.path(), fs::Permissions::from_mode(0o700)).unwrap();
        let s = Store::open(d.path()).unwrap();
        let defaults = s.settings().unwrap();
        assert_eq!(defaults["direct_confirm"], false);
        assert_eq!(defaults["enabled"], false);
        assert_eq!(defaults["schema"], SETTINGS_SCHEMA);
        s.update(&["direct_confirm=true".into()]).unwrap();
        assert_eq!(s.settings().unwrap()["direct_confirm"], true);
        assert_eq!(s.settings().unwrap()["enabled"], false);
        assert!(s.update(&["timeout_secs=0".into()]).is_err());
    }
    #[test]
    fn legacy_enabled_config_requires_opt_in() {
        let d = tempfile::tempdir().unwrap();
        fs::set_permissions(d.path(), fs::Permissions::from_mode(0o700)).unwrap();
        let s = Store::open(d.path()).unwrap();
        let path = d.path().join("config.json");
        fs::write(
            &path,
            br#"{"enabled":true,"direct_confirm":true,"timeout_secs":45}"#,
        )
        .unwrap();
        fs::set_permissions(&path, fs::Permissions::from_mode(0o600)).unwrap();
        let migrated = s.settings().unwrap();
        assert_eq!(migrated["enabled"], false);
        assert_eq!(migrated["direct_confirm"], true);
        assert_eq!(migrated["timeout_secs"], 45);
        assert_eq!(migrated["schema"], SETTINGS_SCHEMA);
        s.update(&["enabled=1".into()]).unwrap();
        assert_eq!(s.settings().unwrap()["enabled"], true);
        assert_eq!(s.settings().unwrap()["schema"], SETTINGS_SCHEMA);
    }
    #[test]
    fn symlink_records_are_rejected() {
        let d = tempfile::tempdir().unwrap();
        let real = d.path().join("real");
        fs::write(&real, b"{}").unwrap();
        let link = d.path().join("link");
        std::os::unix::fs::symlink(&real, &link).unwrap();
        assert!(read_json(&link).is_err());
    }
    #[test]
    fn no_permanent_allow_policy() {
        let d = tempfile::tempdir().unwrap();
        fs::set_permissions(d.path(), fs::Permissions::from_mode(0o700)).unwrap();
        let s = Store::open(d.path()).unwrap();
        assert!(s.source_policy(10123, "allow").is_err());
        assert!(s.source_policy(0, "deny").is_err());
        s.source_policy(10123, "deny").unwrap();
        assert!(s.denied_source(Some(10123)).unwrap());
    }
    #[test]
    fn unpublished_failure_cannot_create_a_grant_record() {
        let d = tempfile::tempdir().unwrap();
        let parent = d.path().join("not-a-directory");
        fs::write(&parent, b"occupied").unwrap();
        let path = parent.join("grant.json");
        assert!(
            publish_new_json_with(&path, &json!({"kind":"temporary"}), |_| {
                panic!("a pre-publication failure cannot reach directory sync")
            })
            .is_err()
        );
        assert!(!path.exists());
    }
    #[test]
    fn post_rename_sync_failure_is_explicitly_already_published() {
        let d = tempfile::tempdir().unwrap();
        fs::set_permissions(d.path(), fs::Permissions::from_mode(0o700)).unwrap();
        let path = d.path().join("grant.json");
        let result = publish_new_json_with(&path, &json!({"kind":"temporary"}), |_| {
            Err(std::io::Error::other("injected directory sync failure"))
        })
        .unwrap();
        assert!(matches!(result, Publication::PublishedButNotDurable(_)));
        assert_eq!(read_json(&path).unwrap()["kind"], "temporary");
    }
    #[test]
    fn strategy_overrides_legacy_switch_and_travels_with_enabled() {
        let d = tempfile::tempdir().unwrap();
        fs::set_permissions(d.path(), fs::Permissions::from_mode(0o700)).unwrap();
        let s = Store::open(d.path()).unwrap();
        assert_eq!(s.settings().unwrap()["strategy"], "off");
        assert_eq!(s.settings().unwrap()["enabled"], false);
        s.update(&["strategy=observe".into()]).unwrap();
        let settings = s.settings().unwrap();
        assert_eq!(settings["strategy"], "observe");
        assert_eq!(settings["enabled"], true);
        // Older Manager builds can still turn the gate off and on again.
        s.update(&["enabled=0".into()]).unwrap();
        assert_eq!(s.settings().unwrap()["strategy"], "off");
        s.update(&["enabled=1".into()]).unwrap();
        assert_eq!(s.settings().unwrap()["strategy"], "smart");
        // The old hidden switch still moves between smart and strict only.
        s.update(&["auto_allow_safe=false".into()]).unwrap();
        assert_eq!(s.settings().unwrap()["strategy"], "strict");
        s.update(&["auto_allow_safe=true".into()]).unwrap();
        assert_eq!(s.settings().unwrap()["strategy"], "smart");
        assert!(s.update(&["strategy=bogus".into()]).is_err());
        s.update(&["strategy=strict".into()]).unwrap();
        s.update(&["auto_allow_safe=true".into()]).unwrap();
        assert_eq!(s.settings().unwrap()["strategy"], "smart");
        // Auto-allow does not touch the observing or the off strategies.
        s.update(&["strategy=observe".into()]).unwrap();
        s.update(&["auto_allow_safe=false".into()]).unwrap();
        assert_eq!(s.settings().unwrap()["strategy"], "observe");
    }
    #[test]
    fn legacy_configs_derive_strategy_from_enabled_and_auto_allow() {
        let d = tempfile::tempdir().unwrap();
        fs::set_permissions(d.path(), fs::Permissions::from_mode(0o700)).unwrap();
        let s = Store::open(d.path()).unwrap();
        let path = d.path().join("config.json");
        for (raw, expected) in [
            (
                r#"{"schema":2,"enabled":false,"direct_confirm":false,"timeout_secs":90}"#,
                "off",
            ),
            (
                r#"{"schema":2,"enabled":true,"direct_confirm":false,"timeout_secs":90}"#,
                "smart",
            ),
            (
                r#"{"schema":2,"enabled":true,"auto_allow_safe":true,"direct_confirm":false,"timeout_secs":90}"#,
                "smart",
            ),
            (
                r#"{"schema":2,"enabled":true,"auto_allow_safe":false,"direct_confirm":false,"timeout_secs":90}"#,
                "strict",
            ),
            (
                r#"{"schema":2,"enabled":false,"auto_allow_safe":false,"direct_confirm":false,"timeout_secs":90}"#,
                "off",
            ),
        ] {
            fs::write(&path, raw).unwrap();
            fs::set_permissions(&path, fs::Permissions::from_mode(0o600)).unwrap();
            let settings = s.settings().unwrap();
            assert_eq!(settings["strategy"], expected, "raw={raw}");
            assert_eq!(settings["enabled"], expected != "off", "raw={raw}");
        }
        fs::write(
            &path,
            r#"{"schema":2,"enabled":true,"strategy":"sideways","direct_confirm":false,"timeout_secs":90}"#,
        )
        .unwrap();
        fs::set_permissions(&path, fs::Permissions::from_mode(0o600)).unwrap();
        assert!(
            s.settings().is_err(),
            "an unknown stored strategy must not fall back to allow"
        );
    }
}
