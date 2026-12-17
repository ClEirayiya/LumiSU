//! UID -> package / install-origin resolution against /data/system/packages.list.
//! The broker uses this to exempt the manager itself and system-installed
//! applications from interactive prompts (root-authorized whitelist).
//! A row ends with the reason Android recorded for the package: "@system" or
//! "@product" for system images, otherwise the installer package or "@null".
//! Parsing also tolerates older rows that carry an install path instead of the
//! marker, plus per-user duplicate lines; results are cached briefly so hot ask
//! paths do not re-read the file.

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
        // Real rows written by Settings.writePackageListLPrInternal end with the
        // package installer field: "@system", "@product", the installer package or
        // "@null". Older fixtures/rows put an install path there instead, so accept
        // both forms; the data path itself lives under /data and never matches.
        let rest: Vec<&str> = fields.collect();
        let marker = rest.last().copied().unwrap_or("");
        let marker_system = marker == "@system" || marker == "@product";
        let install = rest
            .iter()
            .find(|f| f.starts_with('/') && !f.starts_with("/data/"));
        out.push(Entry {
            appid: uid % 100_000,
            manager: pkg == manager,
            system: marker_system
                || install.is_some_and(|d| SYSTEM_PREFIXES.iter().any(|p| d.starts_with(p))),
        });
    }
    Ok(out)
}

#[cfg(test)]
static MANAGER_OVERRIDE: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);

/// Test hook: pin the manager appid so host fixtures can exercise manager
/// protection without a device packages.list. Returns the previous value.
#[cfg(test)]
pub fn override_manager_appid(appid: u32) -> u32 {
    MANAGER_OVERRIDE.swap(appid, std::sync::atomic::Ordering::SeqCst)
}

#[cfg(test)]
fn manager_override() -> Option<u32> {
    let value = MANAGER_OVERRIDE.load(std::sync::atomic::Ordering::SeqCst);
    (value != 0).then_some(value)
}

pub fn is_manager_uid(uid: u32) -> bool {
    #[cfg(test)]
    if let Some(appid) = manager_override() {
        return uid % 100_000 == appid % 100_000;
    }
    is_manager_uid_at(uid, Path::new(PACKAGES_LIST))
}

/// Appid of the manager package from the cached packages.list snapshot.
pub fn manager_appid_at(path: &Path) -> Option<u32> {
    cached(path)
        .ok()?
        .into_iter()
        .find(|e| e.manager)
        .map(|e| e.appid)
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
        // Ten fields as written by Settings.writePackageListLPrInternal: package,
        // uid, debug flag, data path, seinfo, gids, profileableFromShell flag,
        // long version code, profileable flag, package installer marker.
        let content = format!(
            "com.android.settings 1000 0 /data/user/0/com.android.settings default 35 0 true @system\n\
             {manager} 10123 0 /data/user/0/{manager} default 35 0 true @null\n\
             com.google.android.gms 10217 0 /data/user/0/com.google.android.gms default 35 0 true @product\n\
             com.example.app 10345 0 /data/user/0/com.example.app default 35 0 true com.android.vending\n"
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
        assert_eq!(manager_appid_at(&p), Some(10123));
    }

    #[test]
    fn legacy_install_paths_still_mark_system_packages() {
        let p = write_list(
            "com.android.settings 1000 1 /data/user/0/com.android.settings default 35 /system/priv-app/Settings\n\
             com.example.app 10345 0 /data/user/0/com.example.app default 35 /data/app/~~y/com.example.app-1/base.apk\n",
        );
        assert!(is_system_uid_at(1000, &p));
        assert!(!is_system_uid_at(10345, &p));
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
        assert_eq!(manager_appid_at(&p), None);
    }
}
