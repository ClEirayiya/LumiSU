//! UID -> package / install-origin resolution against /data/system/packages.list.
//! The broker uses this to exempt the manager itself and system-installed
//! applications from interactive prompts (root-authorized whitelist).
//! Parsing tolerates the legacy 5-field format and per-user duplicate lines;
//! results are cached briefly so hot ask paths do not re-read the file.

use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use anyhow::{Context, Result};

pub const PACKAGES_LIST: &str = "/data/system/packages.list";
const CACHE_TTL: Duration = Duration::from_secs(30);
const SYSTEM_PREFIXES: &[&str] = &["/system/", "/product/", "/vendor/", "/odm/", "/system_ext/"];

#[derive(Clone)]
struct Entry {
    appid: u32,
    manager: bool,
    system: bool,
}

#[derive(Default)]
struct Cache {
    entries: Vec<Entry>,
    loaded: Option<Instant>,
}

static CACHE: Mutex<Option<HashMap<PathBuf, Cache>>> = Mutex::new(None);

fn cached(path: &Path) -> Result<Vec<Entry>> {
    {
        let guard = CACHE
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner);
        if let Some(c) = guard.as_ref().and_then(|m| m.get(path))
            && c.loaded.is_some_and(|t| t.elapsed() < CACHE_TTL)
        {
            return Ok(c.entries.clone());
        }
    }
    let entries = parse(path)?;
    let mut guard = CACHE
        .lock()
        .unwrap_or_else(std::sync::PoisonError::into_inner);
    guard.get_or_insert_with(HashMap::new).insert(
        path.to_path_buf(),
        Cache {
            entries: entries.clone(),
            loaded: Some(Instant::now()),
        },
    );
    Ok(entries)
}

fn parse(path: &Path) -> Result<Vec<Entry>> {
    let raw = fs::read_to_string(path).with_context(|| format!("read {}", path.display()))?;
    let manager = crate::defs::DEFAULT_PACKAGE_NAME;
    let mut out = Vec::new();
    for line in raw.lines() {
        let mut fields = line.split_whitespace();
        let Some(pkg) = fields.next() else { continue };
        let Some(uid) = fields.next().and_then(|f| f.parse::<u32>().ok()) else {
            continue;
        };
        // Remaining fields: debug dataDir seinfo [sdk installDir]. The install
        // dir is the only remaining token that is an absolute path outside /data.
        let rest: Vec<&str> = fields.collect();
        let install = rest
            .iter()
            .find(|f| f.starts_with('/') && !f.starts_with("/data/"));
        out.push(Entry {
            appid: uid % 100_000,
            manager: pkg == manager,
            system: install.is_some_and(|d| SYSTEM_PREFIXES.iter().any(|p| d.starts_with(p))),
        });
    }
    Ok(out)
}

pub fn is_manager_uid(uid: u32) -> bool {
    is_manager_uid_at(uid, Path::new(PACKAGES_LIST))
}

pub fn is_system_uid(uid: u32) -> bool {
    is_system_uid_at(uid, Path::new(PACKAGES_LIST))
}

pub fn is_manager_uid_at(uid: u32, path: &Path) -> bool {
    cached(path).is_ok_and(|entries| {
        entries
            .iter()
            .any(|e| e.appid == uid % 100_000 && e.manager)
    })
}

pub fn is_system_uid_at(uid: u32, path: &Path) -> bool {
    cached(path).is_ok_and(|entries| entries.iter().any(|e| e.appid == uid % 100_000 && e.system))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering};

    static SEQ: AtomicUsize = AtomicUsize::new(0);

    fn write_list(content: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "csud-packages-{}-{}",
            std::process::id(),
            SEQ.fetch_add(1, Ordering::SeqCst)
        ));
        std::fs::create_dir_all(&dir).unwrap();
        let p = dir.join("packages.list");
        std::fs::write(&p, content).unwrap();
        p
    }

    #[test]
    fn resolves_manager_and_system_entries() {
        let manager = crate::defs::DEFAULT_PACKAGE_NAME;
        let content = format!(
            "com.android.settings 1000 1 /data/user/0/com.android.settings default 35 /system/priv-app/Settings\n\
             {manager} 10123 0 /data/user/0/{manager} default 35 /data/app/~~x/{manager}-1/base.apk\n\
             com.google.android.gms 10217 0 /data/user/0/com.google.android.gms default 35 /product/app/GmsCore/GmsCore.apk\n\
             com.example.app 10345 0 /data/user/0/com.example.app default 35 /data/app/~~y/com.example.app-1/base.apk\n"
        );
        let p = write_list(&content);
        assert!(is_manager_uid_at(10123, &p));
        assert!(!is_manager_uid_at(10217, &p));
        assert!(is_system_uid_at(1000, &p));
        assert!(is_system_uid_at(10217, &p));
        assert!(!is_system_uid_at(10345, &p));
        // Secondary-user offset still matches by appid.
        assert!(is_manager_uid_at(1010123, &p));
        assert!(is_system_uid_at(2010217, &p));
        assert!(!is_manager_uid_at(2010124, &p));
    }

    #[test]
    fn missing_file_resolves_false() {
        let p = std::env::temp_dir().join(format!(
            "csud-packages-missing-{}-{}",
            std::process::id(),
            SEQ.fetch_add(1, Ordering::SeqCst)
        ));
        assert!(!is_manager_uid_at(10123, &p));
        assert!(!is_system_uid_at(10217, &p));
    }
}
