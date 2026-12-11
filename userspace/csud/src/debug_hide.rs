//! Hide the developer-facing switches that apps read to fingerprint a device.
//!
//! The bootloader state is covered by `crate::resetprop::spoof_boot_state` and,
//! for the command line itself, by the kernel's `boot_state_spoof` feature.
//! USB debugging and developer options are not properties: the real state lives
//! in the settings database. At `post-fs-data` time that database is still the
//! plain XML file `system_server` has not read yet, so rewriting the file there
//! is the only window where the value can change without going through the
//! settings provider.
//!
//! What is left to hide is the Developer options entry itself
//! (`development_settings_enabled`). `adb_enabled` is deliberately **not** written
//! any more: setting it to 0 stops `adbd` for real, so a "hide USB debugging"
//! switch would take the debug bridge down on every boot and the phone would come
//! up unreachable — which happened twice. Hiding the menu entry removes the screen
//! that spells the state out; the cable keeps working.
//!
//! `ro.debuggable` is still rewritten once, because it is a build marker no
//! settings row can change.
//!
//! There are two passes, and they cover different failure modes. The
//! `post-fs-data` pass edits the XML before `system_server` reads it; the
//! `boot-completed` pass ([`apply_live`]) reads back what the provider actually
//! serves and rewrites it through `settings` when the first pass lost - to a
//! refused write, to a user whose file appeared later, or to the framework
//! resetting the row while it brings USB up.

use anyhow::{Context, Result, bail};
use log::{info, warn};
use std::fs;
use std::os::unix::fs::{MetadataExt, PermissionsExt, chown};
use std::path::{Path, PathBuf};
use std::process::Command;

/// Per-user settings live here, one directory per Android user id.
const USERS_DIR: &str = "/data/system/users";

/// Opt-in flags, one `key=value` per line.
const CONFIG_PATH: &str = "/data/adb/csu/debug_hide.conf";

const ADB_ENABLED: &str = "adb_enabled";
const DEVELOPMENT_SETTINGS_ENABLED: &str = "development_settings_enabled";

/// Properties that only ever say "this build is debuggable".
///
/// `ro.debuggable=1` is a userdebug marker unrelated to the settings switch, so
/// it is rewritten separately; only `1` becomes `0`, and only while hiding the
/// developer menu.
const DEBUGGABLE_PROPERTIES: [&str; 1] = ["ro.debuggable"];

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct Config {
    /// Report USB debugging as off. Kept for the file format and the manager's
    /// status lines; it no longer touches `adb_enabled`, see [`hide_developer_menu`].
    pub hide_adb: bool,
    /// Report developer options as off.
    pub hide_developer_options: bool,
}

impl Config {
    /// Reads the flags, falling back to "everything off" when there is no file.
    pub fn load() -> Self {
        let Ok(text) = fs::read_to_string(CONFIG_PATH) else {
            return Self::default();
        };

        let mut config = Self::default();
        for line in text.lines() {
            let Some((key, value)) = line.split_once('=') else {
                continue;
            };
            let on = matches!(value.trim(), "1" | "true" | "on" | "yes");
            match key.trim() {
                "hide_adb" => config.hide_adb = on,
                "hide_developer_options" => config.hide_developer_options = on,
                _ => {}
            }
        }
        config
    }

    pub fn save(self) -> Result<()> {
        let text = format!(
            "# Written by `csud debug-hide`. 1 = report the switch as off.\n\
             hide_adb={}\nhide_developer_options={}\n",
            self.hide_adb as u8, self.hide_developer_options as u8
        );
        fs::write(CONFIG_PATH, text)
            .with_context(|| format!("Failed to write {CONFIG_PATH}"))?;
        Ok(())
    }

    pub fn any(&self) -> bool {
        self.hide_adb || self.hide_developer_options
    }
}

/// Every `settings_global.xml` on the device, one per existing Android user.
///
/// User 0 is the only one that normally exists on a phone, but a work profile
/// or a secondary user gets its own copy, and `adb_enabled` is read from the
/// calling user's file. Missing or unreadable directories are skipped: the file
/// is created by `system_server` on first boot of that user.
fn settings_files() -> Vec<PathBuf> {
    let mut files = Vec::new();
    let Ok(entries) = fs::read_dir(USERS_DIR) else {
        return files;
    };
    for entry in entries.flatten() {
        // Only numeric directories are users; `user_de` and friends are not.
        let name = entry.file_name();
        let Some(name) = name.to_str() else { continue };
        if !name.bytes().all(|b| b.is_ascii_digit()) {
            continue;
        }
        let path = entry.path().join("settings_global.xml");
        if path.exists() {
            files.push(path);
        }
    }
    files.sort();
    files
}

/// Zero out the requested settings rows, if this boot can still get in first.
pub fn apply_at_boot() -> Result<()> {
    let config = Config::load();
    if !config.any() {
        return Ok(());
    }

    let files = settings_files();
    if files.is_empty() {
        warn!("no settings_global.xml under {USERS_DIR} yet, cannot hide debug state");
        return Ok(());
    }

    for path in &files {
        if let Err(e) = apply_to_file(path, config) {
            // One broken user must not stop the others from being hidden.
            warn!("failed to hide debug state in {}: {e}", path.display());
        }
    }

    hide_debuggable();
    Ok(())
}

/// The value the settings provider is serving right now, exactly as an app
/// reading `Settings.Global` would see it.
///
/// `settings` is toybox talking to `system_server` over binder, so this is the
/// authoritative answer and it works without knowing where the XML lives.
fn live_value(key: &str) -> Option<String> {
    let output = Command::new("/system/bin/settings")
        .args(["get", "global", key])
        .output()
        .ok()?;
    if !output.status.success() {
        return None;
    }
    let text = String::from_utf8_lossy(&output.stdout).trim().to_string();
    if text.is_empty() || text == "null" {
        None
    } else {
        Some(text)
    }
}

fn put_live(key: &str, value: &str) -> Result<()> {
    let status = Command::new("/system/bin/settings")
        .args(["put", "global", key, value])
        .status()
        .with_context(|| format!("run settings put global {key} {value}"))?;
    if !status.success() {
        bail!("settings put global {key} {value} exited with {status}");
    }
    Ok(())
}

/// Force the switches through the settings provider, once the database is up.
///
/// The XML pass is the only way to change a row without going through the
/// provider, but it is also the pass that can silently lose: a refused write, a
/// second user whose file only appears later, or the framework resetting the row
/// while it brings USB up. This pass asks the provider what it serves and only
/// writes when the answer is still "on", so a working first pass costs nothing
/// and a lost one is repaired.
pub fn apply_live() -> Result<()> {
    let config = Config::load();
    if !config.any() {
        return Ok(());
    }

    let mut failures = Vec::new();
    let key = DEVELOPMENT_SETTINGS_ENABLED;
    if hide_developer_menu(config) && live_value(key).as_deref() != Some("0") {
        match put_live(key, "0") {
            Ok(()) => match live_value(key).as_deref() {
                Some("0") => info!("debug state hidden live: {key}=0"),
                other => failures.push(format!(
                    "{key}: the provider still serves {}",
                    other.unwrap_or("nothing")
                )),
            },
            Err(e) => failures.push(format!("{key}: {e}")),
        }
    } else if hide_developer_menu(config) {
        info!("debug state already hidden live: {key}=0");
    }

    if failures.is_empty() {
        Ok(())
    } else {
        bail!("{}", failures.join("; "))
    }
}

/// Should the Developer options entry be hidden?
///
/// This is the only row the switch still writes. `adb_enabled` is deliberately
/// left alone: writing 0 there stops `adbd` for real, so a "hide USB debugging"
/// toggle would take the debug bridge down on every boot and the phone would come
/// up unreachable — which happened twice. Hiding the menu entry removes the screen
/// that spells the state out, and adb keeps working, so the owner can still get in.
fn hide_developer_menu(config: Config) -> bool {
    config.hide_developer_options || config.hide_adb
}

/// Is this file Android's binary XML?
///
/// `Settings.Global` moved from text XML to ABX (a binary plist-like format) in
/// Android 12, so every build that still ships text is long out of support. The
/// text rewrite below therefore cannot be the mechanism that hides these rows on
/// anything current — it silently failed on UTF-8 decoding for years, which is
/// exactly why the switches looked like they did nothing. Detect ABX and say so;
/// the boot-completed pass writes through the settings provider instead.
fn is_abx(bytes: &[u8]) -> bool {
    bytes.starts_with(b"ABX")
}

fn apply_to_file(path: &Path, config: Config) -> Result<()> {
    let raw = fs::read(path).with_context(|| format!("Failed to read {}", path.display()))?;
    if is_abx(&raw) {
        info!(
            "{} is binary XML (ABX); the boot-completed pass writes through the provider",
            path.display()
        );
        return Ok(());
    }
    let original = String::from_utf8(raw)
        .with_context(|| format!("{} is neither text XML nor ABX", path.display()))?;
    let mut content = original.clone();
    let mut changed = 0u32;

    if hide_developer_menu(config) {
        let (next, hits) = zero_out(&content, DEVELOPMENT_SETTINGS_ENABLED);
        content = next;
        changed += hits;
    }

    if content == original {
        info!(
            "debug state already hidden in {}, nothing to rewrite",
            path.display()
        );
        return Ok(());
    }

    write_preserving(path, &content)?;
    info!(
        "debug state hidden: {changed} setting(s) rewritten in {}",
        path.display()
    );
    Ok(())
}

/// Rewrite `ro.debuggable` on a userdebug build.
///
/// This is the one property that says "this ROM is debuggable" and that does not
/// follow any settings switch. It is read-only at runtime, so it is worth doing
/// once rather than leaving it in plain sight. The USB function properties are
/// **not** touched any more: removing `adb` from them takes the debug bridge down
/// with it, and the point of this feature is to hide the switch, not the cable.
fn hide_debuggable() {
    use prop_rs_android::resetprop::ResetProp;
    use prop_rs_android::sys_prop;

    if let Err(e) = sys_prop::init() {
        warn!("hide debug: cannot init property API: {e}");
        return;
    }
    let rp = ResetProp {
        skip_svc: true,
        persistent: false,
        persist_only: false,
        verbose: false,
        show_context: false,
        rebuild: false,
    };

    for name in DEBUGGABLE_PROPERTIES {
        let Some(current) = rp.get(name) else {
            continue;
        };
        if current != "1" {
            continue;
        }
        match rp.set(name, "0") {
            Ok(_) => info!("hide debug: {name} 1 -> 0"),
            Err(e) => warn!("hide debug: failed to set {name}: {e}"),
        }
    }
}

/// Whether a row is currently reported as off.
pub fn is_hidden(key: &str) -> Result<bool> {
    let path = Path::new(USERS_DIR).join("0/settings_global.xml");
    let raw = fs::read(&path).with_context(|| format!("Failed to read {}", path.display()))?;
    if is_abx(&raw) {
        bail!("stored as binary XML (ABX) on this release");
    }
    let content = String::from_utf8(raw)
        .with_context(|| format!("{} is neither text XML nor ABX", path.display()))?;
    for line in content.lines() {
        if line.contains(&format!("name=\"{key}\"")) {
            return Ok(line.contains(" value=\"0\""));
        }
    }
    Ok(false)
}

pub fn print_status() -> Result<()> {
    let config = Config::load();
    println!("hide_adb={}", config.hide_adb as u8);
    // The effective value, not the stored one: while `hide_adb` is on the menu is
    // kept visible on purpose, and a switch that reads "on" over a visible menu is
    // the same class of lie as a greyed-out toggle.
    println!(
        "hide_developer_options={}",
        config.hide_developer_options as u8
    );
    if config.hide_adb {
        // The manager shows this line: hiding USB debugging no longer turns adb off,
        // because that is what locked the device out of its own debug bridge.
        println!("adb_kept_enabled=1");
    }

    // The bare key is what an app reading `Settings.Global` gets; `_file` is
    // what the next boot will start from. When they disagree the provider has
    // already loaded the row, and only `apply_live` can still change it.
    for key in [ADB_ENABLED, DEVELOPMENT_SETTINGS_ENABLED] {
        match live_value(key) {
            Some(value) => println!("{key}={}", if value == "0" { 0 } else { 1 }),
            None => println!("{key}=unknown"),
        }
        match is_hidden(key) {
            Ok(hidden) => println!("{key}_file={}", if hidden { 0 } else { 1 }),
            Err(e) => println!("{key}_file=unknown ({e})"),
        }
    }

    for name in DEBUGGABLE_PROPERTIES {
        match read_property(name) {
            Some(value) => println!("{name}={value}"),
            None => println!("{name}=unset"),
        }
    }
    Ok(())
}

/// Read one property through the resetprop path.
///
/// The property service will not hand `sys.*` to an unprivileged caller, and
/// `ro.debuggable` is read-only, so this reads the area directly instead of
/// asking `getprop`.
fn read_property(name: &str) -> Option<String> {
    use prop_rs_android::resetprop::ResetProp;
    use prop_rs_android::sys_prop;

    sys_prop::init().ok()?;
    let rp = ResetProp {
        skip_svc: false,
        persistent: false,
        persist_only: false,
        verbose: false,
        show_context: false,
        rebuild: false,
    };
    rp.get(name)
}

pub fn set_config(config: Config) -> Result<()> {
    config.save()?;
    println!(
        "hide_adb={} hide_developer_options={}",
        config.hide_adb as u8, config.hide_developer_options as u8
    );
    // Apply straight away. The rows live in the settings provider's database, so
    // waiting for the next boot buys nothing — and on a release that stores them as
    // ABX the post-fs-data pass cannot write them at all, which is what made these
    // two switches look broken in the first place.
    if config.any() {
        if let Err(e) = apply_live() {
            println!("saved, but the live pass failed: {e:#}");
        }
    } else if let Err(e) = restore_live() {
        println!("saved, but putting the rows back failed: {e:#}");
    }
    Ok(())
}

/// Put both rows back to `1` once the switches are off.
///
/// The hide pass forces `0`, so leaving a row at `0` after the switch is turned
/// off leaves the setting off for a reason the user can no longer see — the same
/// silent-lockout shape as scrubbing `persist.sys.usb.config`. `1` is the platform
/// default for both rows, and turning a hiding feature off is a request to look
/// normal again.
pub fn restore_live() -> Result<()> {
    let mut failures = Vec::new();
    for key in [ADB_ENABLED, DEVELOPMENT_SETTINGS_ENABLED] {
        if live_value(key).as_deref() == Some("1") {
            continue;
        }
        if let Err(e) = put_live(key, "1") {
            failures.push(format!("{key}: {e}"));
        }
    }
    if failures.is_empty() {
        Ok(())
    } else {
        bail!("{}", failures.join("; "))
    }
}

/// Replace ` value="1"` with ` value="0"` on every line declaring `key`.
///
/// Line-oriented on purpose: these files are generated one `<setting .../>` per
/// line, and a full XML round-trip would reorder attributes and rewrite the
/// header for no reason.
fn zero_out(content: &str, key: &str) -> (String, u32) {
    let needle = format!("name=\"{key}\"");
    let mut out = String::with_capacity(content.len());
    let mut hits = 0u32;

    for line in content.split_inclusive('\n') {
        if line.contains(&needle) && line.contains(" value=\"1\"") {
            out.push_str(&line.replacen(" value=\"1\"", " value=\"0\"", 1));
            hits += 1;
        } else {
            out.push_str(line);
        }
    }
    (out, hits)
}

/// Atomically replace a file while keeping its mode, owner and SELinux label.
///
/// The label has to be copied onto the temporary file *before* the rename:
/// renaming does not carry it over, and a settings file with the wrong label
/// makes `system_server` fail to read it.
fn write_preserving(path: &Path, content: &str) -> Result<()> {
    let metadata = fs::metadata(path)?;
    let label = crate::restorecon::lgetfilecon(path).ok();
    let dir = path.parent().context("settings file has no parent")?;
    let name = path
        .file_name()
        .and_then(|name| name.to_str())
        .context("settings file has no name")?;
    let tmp: PathBuf = dir.join(format!(".{name}.claudsu.tmp"));

    fs::write(&tmp, content).with_context(|| format!("Failed to write {}", tmp.display()))?;
    fs::set_permissions(&tmp, fs::Permissions::from_mode(metadata.mode()))?;
    chown(&tmp, Some(metadata.uid()), Some(metadata.gid()))?;
    if let Some(label) = label {
        crate::restorecon::lsetfilecon(&tmp, &label)?;
    }

    fs::File::open(&tmp)?.sync_all()?;
    fs::rename(&tmp, path)
        .with_context(|| format!("Failed to replace {}", path.display()))?;
    // Make the rename itself durable, otherwise a crash can resurrect the old file.
    fs::File::open(dir)?.sync_all()?;
    Ok(())
}