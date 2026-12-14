//! SUSFS as a loadable module.
//!
//! Upstream SUSFS is a kernel patch, but a patched kernel image is not something
//! we can ship: the GKI images we run pair with a signed `vendor_dlkm` whose
//! module CRCs only match a kernel built from the exact same config and
//! toolchain. Rebuilding one image per KMI would break every vendor module and
//! take the device down with it.
//!
//! `susfs4ksu-lkm` (GPL-2.0) publishes the same feature as a module for exactly
//! the eight KMIs we already ship `claudsu.ko` for, so we load that instead. The
//! module is inert until rules are written to `/proc/susfs_*`, and `rmmod`
//! removes it.
//!
//! Whether we load it at boot is a *patching* decision, not a runtime toggle:
//! `csud boot-patch --susfs` writes `force_feature=susfs=1` into the ramdisk,
//! the kernel parses that before any module_init and locks the value, so
//! userspace can only read it back. Flipping anything here at runtime could not
//! reach that decision point, which is why [set_enabled] refuses instead of
//! pretending to work.

use anyhow::{Context, Result, bail, ensure};
use std::fs;
use std::io::Write;
use std::os::unix::fs::PermissionsExt;
use std::path::{Path, PathBuf};
use std::process::Command;

/// Where the extracted module and its loader live.
const DIR: &str = "/data/adb/csu/susfs";
/// The toggle older builds wrote. Nothing writes it any more; see [legacy_enabled].
const LEGACY_CONFIG: &str = "/data/adb/csu/susfs.conf";
/// `/sys/module/<name>` exists exactly when the module is loaded.
const MODULE: &str = "susfs_guard_lkm";
/// Loader shipped by the project: `insmod` cannot resolve the module's 116
/// non-exported symbols, this one absolutizes them through kallsyms first.
const LOADER_ASSET: &str = "susfs/susfs_insmod";
/// `expose_proc=1` creates the `/proc/susfs_*` control nodes.
///
/// The three context parameters are not optional on this tree. The module
/// resolves its `su` side *by name* at load time, and its defaults are the
/// KernelSU ones: `avc_su_ctx` is `u:r:ksu:s0` and `su_ctx` / `or_su_ctx` are
/// `u:r:su:s0`. LumiSU runs root in `u:r:csu:s0` (`KERNEL_SU_DOMAIN`), so all
/// three lookups come back empty - that is why `su_sid` reads 0 and why
/// `/proc/susfs_avc_spoof` refuses to be switched on with "both contexts must
/// resolve against this device's policy". `avc_priv_app_ctx` is left alone: the
/// default `u:r:priv_app:s0:c512,c768` does resolve here.
const PARAMS: &str = "expose_proc=1 avc_su_ctx=u:r:csu:s0 su_ctx=u:r:csu:s0 or_su_ctx=u:r:csu:s0";
/// The rule table we replay on every boot.
///
/// The module keeps its rules in RAM: `rmmod` drops them and so does a reboot.
/// A rule written once from the settings screen would therefore be gone the next
/// morning, which is exactly the kind of silent regression nobody can debug
/// later. This file is the durable copy, and [start_at_boot] replays it.
const RULES: &str = "/data/adb/csu/susfs.rules";
/// Why the last boot failed to bring the module up, one line, kept for the settings screen.
///
/// A warning in logcat is invisible a week later: the owner ticks the box, flashes, reboots, and
/// the page says "not loaded" with no reason. Writing the reason here is what makes the next
/// refresh able to say what refused instead of repeating the same silence.
const LAST_ERROR: &str = "/data/adb/csu/susfs.last_error";

/// What a device gets before anyone edits a rule.
///
/// * `module susfs_guard_lkm` - the module must not show up in `/proc/modules`
///   or `/sys/module`; leaving it visible is worse than not hiding anything else.
/// * `mount /data/adb/` - every module mount.
/// * `mount /apex/com.android.art/bin/` - where the LSPosed dex2oat shims are
///   bind-mounted. An integrity probe reading its own mountinfo reports exactly
///   those two entries (`dex2oat64`, `dex2oat32`) as a suspicious mount, and
///   hiding them costs nothing: SUSFS filters the listing, not the resolution,
///   so apps still exec the shim.
/// * `log 1` - the module's own log lines, so a rule that does not bite is
///   visible in `dmesg` instead of failing silently.
const DEFAULT_RULES: &str = "\
# Replayed on every boot, in file order. One rule per line: <kind> <value>.
# Kinds: module <name>, mount <prefix>, path <absolute path>, log <0|1>, avc <0|1>.
module susfs_guard_lkm
mount /data/adb/
mount /apex/com.android.art/bin/
log 1
";

/// The KMIs the project publishes modules for, newest last.
const KNOWN_KMIS: [&str; 8] = [
    "android12-5.10",
    "android13-5.10",
    "android13-5.15",
    "android14-5.15",
    "android14-6.1",
    "android15-6.6",
    "android16-6.12",
    "android17-6.18",
];

/// `6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k` -> `android15-6.6`.
///
/// Android does not expose its own KMI name, so it is reconstructed from the
/// release string: the API level after `android`, and the kernel major.minor at
/// the front. Both are stable across GKI builds.
pub fn kmi() -> Result<&'static str> {
    let release = fs::read_to_string("/proc/sys/kernel/osrelease")
        .context("read /proc/sys/kernel/osrelease")?;
    kmi_from_release(&release)
}

pub(crate) fn kmi_from_release(release: &str) -> Result<&'static str> {
    let release = release.trim();
    let mut parts = release.split('.');
    let major: u32 = parts
        .next()
        .and_then(|v| v.parse().ok())
        .with_context(|| format!("no kernel major in {release:?}"))?;
    let minor: u32 = parts
        .next()
        .and_then(|v| v.parse().ok())
        .with_context(|| format!("no kernel minor in {release:?}"))?;

    let api = release
        .split("android")
        .nth(1)
        .and_then(|rest| {
            let digits: String = rest.chars().take_while(|c| c.is_ascii_digit()).collect();
            digits.parse::<u32>().ok()
        })
        .with_context(|| format!("no android API level in {release:?}"))?;

    let wanted = format!("android{api}-{major}.{minor}");
    KNOWN_KMIS
        .iter()
        .find(|kmi| **kmi == wanted)
        .copied()
        .with_context(|| format!("{release:?} is not one of the supported KMIs"))
}

fn asset_name(kmi: &str) -> String {
    format!("susfs/susfs_guard_lkm-{kmi}.ko")
}

/// Read-only packaging capability, independent of root and the running kernel.
/// A release label alone is not support: both the loader and module must exist.
pub fn supported_kmis() -> Vec<String> {
    kmis_with_assets(|name| crate::assets::get_foreign_asset_data(name).is_ok())
}

fn kmis_with_assets(mut has_asset: impl FnMut(&str) -> bool) -> Vec<String> {
    if !has_asset(LOADER_ASSET) {
        return Vec::new();
    }
    let mut kmis: Vec<String> = KNOWN_KMIS
        .iter()
        .filter(|kmi| has_asset(&asset_name(kmi)))
        .map(|kmi| (*kmi).to_owned())
        .collect();
    kmis.sort();
    kmis.dedup();
    kmis
}

/// Check the target payload, never the running kernel's enabled/legacy state.
pub fn require_patch_support(kmi: &str, machine: u16) -> Result<()> {
    ensure!(
        machine == 183,
        "[preflight/susfs] SUSFS assets require an arm64 target; nothing written"
    );
    ensure!(
        supported_kmis().iter().any(|supported| supported == kmi),
        "[preflight/susfs] no bundled SUSFS loader/module for target KMI {kmi:?}; nothing written"
    );
    Ok(())
}

/// Used after config migration too, so inherited and numeric forced values are checked.
pub fn requested_in_config(config: &[String]) -> bool {
    config
        .iter()
        .filter_map(|line| line.strip_prefix("force_feature="))
        .any(|list| {
            list.split(',')
                .filter_map(|entry| entry.split_once(':'))
                .any(|(name, value)| {
                    matches!(name, "susfs" | "8") && value.parse::<u64>().is_ok_and(|v| v != 0)
                })
        })
}

pub fn loaded() -> bool {
    Path::new("/sys/module").join(MODULE).exists()
}

/// Enabled means "load this at boot". The value comes from the kernel, not from
/// a file: `csud boot-patch --susfs` writes `force_feature=susfs=1` into the
/// ramdisk, the kernel parses it before any module_init runs, and from then on
/// userspace can only read it. Patching the image is therefore the only way to
/// turn this on, and a build that was never patched answers false no matter what
/// the user did in the manager.
///
/// Kernels built before the feature existed report it as unsupported. Those
/// images can still carry a toggle written by an older csud, so we read that
/// file there - a migration path for already-flashed devices, not a second
/// source of truth: as soon as the kernel knows the feature, the kernel wins.
///
/// A module loaded by hand is a separate fact - that is [loaded] - and a failed
/// boot load must not silently flip this.
pub fn enabled() -> bool {
    match crate::csucalls::get_feature(crate::feature_id::FeatureId::Susfs as u32) {
        Ok(state) if state.supported => state.value != 0,
        // Feature unknown to this kernel: fall back to what an older build wrote.
        _ => legacy_enabled(),
    }
}

/// Reads the pre-feature toggle left behind by a csud that could still write it.
/// New builds never create this file, so it only ever shrinks.
pub fn legacy_enabled() -> bool {
    fs::read_to_string(LEGACY_CONFIG)
        .map(|text| text.lines().any(|line| line.trim() == "enabled=1"))
        .unwrap_or(false)
}

/// Not a toggle any more: the answer is fixed when the image is patched, so
/// writing it here would either be a lie (kernel keeps the forced value) or a
/// silent no-op. `csud boot-patch --susfs` is the only writer - except on a
/// kernel that predates the feature, where the legacy file is still the only
/// channel and refusing would strand devices that already have it enabled.
pub fn set_enabled(on: bool) -> Result<()> {
    if let Ok(state) = crate::csucalls::get_feature(crate::feature_id::FeatureId::Susfs as u32)
        && state.supported
    {
        bail!("SUSFS is a patching decision: re-patch the image with `csud boot-patch --susfs`");
    }
    let body = if on { "enabled=1\n" } else { "enabled=0\n" };
    write_atomic(Path::new(LEGACY_CONFIG), body.as_bytes(), 0o600)
        .context("write the legacy SUSFS toggle")
}

/// One line for the UI: what we would load, and whether it is in the kernel now.
pub fn status() -> String {
    let kmi = match kmi() {
        Ok(kmi) => kmi,
        Err(err) => return format!("unsupported: {err:#}"),
    };
    match loaded() {
        true => format!("{kmi}: loaded"),
        false => match last_error() {
            Some(err) => format!("{kmi}: not loaded ({err})"),
            None => format!("{kmi}: not loaded"),
        },
    }
}

/// Whether this device carries the pre-feature toggle, as one word for the CLI.
///
/// [enabled] only reports it on a kernel that does not know the feature. Keep
/// the raw historical fact for diagnostics, not as a prerequisite for enabling
/// SUSFS in a newly patched image.
pub fn legacy_state() -> &'static str {
    if legacy_enabled() {
        "enabled"
    } else {
        "disabled"
    }
}

/// The first line of the last boot-time failure, if one was recorded.
pub fn last_error() -> Option<String> {
    let text = fs::read_to_string(LAST_ERROR).ok()?;
    let line = text.lines().next()?.trim().to_string();
    (!line.is_empty()).then_some(line)
}

fn record_error(message: &str) {
    // One line: the file is read by a UI row, not by a person with an editor.
    let body = message.replace('\n', " ").trim().to_string();
    let _ = write_atomic(Path::new(LAST_ERROR), body.as_bytes(), 0o600);
}

fn clear_error() {
    let _ = fs::remove_file(LAST_ERROR);
}

/// Where [enabled] got its answer, so the UI can say why it cannot be changed.
pub fn decision_source() -> &'static str {
    match crate::csucalls::get_feature(crate::feature_id::FeatureId::Susfs as u32) {
        Ok(state) if state.supported => "kernel (forced by the patched image)",
        _ => "legacy toggle (this kernel predates the feature; re-patch to move it)",
    }
}

fn write_atomic(path: &Path, bytes: &[u8], mode: u32) -> Result<()> {
    let staged = path.with_extension("staged");
    {
        let mut file =
            fs::File::create(&staged).with_context(|| format!("create {}", staged.display()))?;
        file.write_all(bytes)?;
        file.sync_all()?;
        fs::set_permissions(&staged, fs::Permissions::from_mode(mode))?;
    }
    fs::rename(&staged, path).with_context(|| format!("rename into {}", path.display()))?;
    Ok(())
}

fn extract(name: &str, dest: &Path, mode: u32) -> Result<()> {
    if dest.exists() {
        return Ok(());
    }
    let data = crate::assets::get_foreign_asset_data(name)?;
    write_atomic(dest, data.as_ref(), mode)
        .with_context(|| format!("extract {name} to {}", dest.display()))
}

/// Load the module if it is not already there, then replay the rule file.
///
/// Safe to call on every boot, and idempotent on a module that is already in the
/// kernel - which makes `susfs load` double as "re-apply the rules now" after a
/// rule was edited by hand.
pub fn start_at_boot() -> Result<()> {
    if !loaded()
        && let Err(err) = load_module()
    {
        // Keep the reason: "not loaded" alone sent people looking at the wrong layer.
        record_error(&format!("{err:#}"));
        return Err(err);
    }
    clear_error();
    // The module holds its rules in RAM, so they have to be replayed every boot.
    // A rule the kernel refuses is reported but never fatal: a `path` that no
    // longer exists must not cost the user the mount hides behind it.
    for failure in apply_rules() {
        eprintln!("susfs: could not re-apply {failure}");
    }
    Ok(())
}

fn load_module() -> Result<()> {
    let kmi = kmi()?;
    let dir = PathBuf::from(DIR);
    fs::create_dir_all(&dir).with_context(|| format!("create {}", dir.display()))?;
    fs::set_permissions(&dir, fs::Permissions::from_mode(0o700))?;

    let loader = dir.join("susfs_insmod");
    extract(LOADER_ASSET, &loader, 0o700)?;
    let module = dir.join(format!("susfs_guard_lkm-{kmi}.ko"));
    extract(&asset_name(kmi), &module, 0o600)?;

    let output = Command::new(&loader)
        .arg(&module)
        .arg(PARAMS)
        .output()
        .with_context(|| format!("run {}", loader.display()))?;
    let stdout = String::from_utf8_lossy(&output.stdout);
    let stderr = String::from_utf8_lossy(&output.stderr);

    if !loaded() {
        bail!(
            "susfs module did not load ({}): {}{}",
            output.status,
            stdout.trim(),
            stderr.trim()
        );
    }
    Ok(())
}

// ---------------------------------------------------------------------------
// Runtime rules
//
// Everything below writes to `/proc/susfs_*`, which the module creates only with
// `expose_proc=1` (we always pass it). The nodes are mode 0777 and take a small
// text command; the module answers with a human-readable dump we parse back.
//
// These are real rules, not decorations: `add <name>` makes `/proc/modules` and
// `/sys/module` stop reporting a module, `add <prefix>` hides every mount under
// it from app processes, `add <path>` makes the path answer ENOENT. They vanish
// with `rmmod`, so nothing here needs to be undoable across a reboot.
// ---------------------------------------------------------------------------

/// Prefix of every control node: `/proc/susfs` + `_<name>`.
const PROC: &str = "/proc/susfs";

fn proc_node(name: &str) -> String {
    format!("{PROC}_{name}")
}

/// Refuse early with something the UI can show, instead of an ENOENT from
/// `/proc` that reads like a broken install.
fn ensure_loaded() -> Result<()> {
    ensure!(
        loaded(),
        "the SUSFS module is not loaded; patch the image with `csud boot-patch --susfs` and reboot"
    );
    Ok(())
}

fn read_node(name: &str) -> Result<String> {
    let path = proc_node(name);
    fs::read_to_string(&path).with_context(|| format!("read {path}"))
}

/// The module reads one command per `write()`. `O_TRUNC` is deliberately left
/// out: procfs ignores truncation, and asking for it has caused `EINVAL` on
/// some kernels.
fn write_node(name: &str, command: &str) -> Result<()> {
    let path = proc_node(name);
    let mut file = fs::OpenOptions::new()
        .write(true)
        .open(&path)
        .with_context(|| format!("open {path} (is the SUSFS module loaded?)"))?;
    file.write_all(command.as_bytes())
        .with_context(|| format!("write {command:?} to {path}"))
}

// ---------------------------------------------------------------------------
// The durable rule file
//
// Every mutator below writes the kernel first and the file second: a rule the
// module refused must never be remembered as if it had applied.
// ---------------------------------------------------------------------------

/// One rule per line, `<kind> <value>`. Blank lines and `#` comments are skipped.
fn parse_rule(line: &str) -> Option<(&str, &str)> {
    let line = line.trim();
    if line.is_empty() || line.starts_with('#') {
        return None;
    }
    let (kind, value) = line.split_once(char::is_whitespace)?;
    let value = value.trim();
    (!value.is_empty()).then_some((kind, value))
}

/// The file, or the built-in seed when nobody has written one yet.
fn rules_text() -> String {
    fs::read_to_string(RULES).unwrap_or_else(|_| DEFAULT_RULES.to_string())
}

/// How many rules the next boot will replay.
pub fn rule_count() -> usize {
    rules_text()
        .lines()
        .filter(|line| parse_rule(line).is_some())
        .count()
}

fn store_rules(lines: Vec<String>) -> Result<()> {
    let mut body = lines.join("\n");
    body.push('\n');
    write_atomic(Path::new(RULES), body.as_bytes(), 0o600).context("write the SUSFS rule file")
}

/// Add (`present`) or drop one exact `kind value` pair, keeping everything else.
///
/// Matching is on the whole line, so `mount /data/adb/` and
/// `mount /data/adb/modules/` stay two independent entries.
fn remember(kind: &str, value: &str, present: bool) -> Result<()> {
    let wanted = format!("{kind} {value}");
    let mut lines: Vec<String> = rules_text()
        .lines()
        .filter(|line| parse_rule(line).map(|(k, v)| format!("{k} {v}")) != Some(wanted.clone()))
        .map(str::to_string)
        .collect();
    if present {
        lines.push(wanted);
    }
    store_rules(lines)
}

/// Toggles replace their previous line instead of stacking up.
fn remember_setting(kind: &str, value: &str) -> Result<()> {
    let mut lines: Vec<String> = rules_text()
        .lines()
        .filter(|line| parse_rule(line).map(|(k, _)| k) != Some(kind))
        .map(str::to_string)
        .collect();
    lines.push(format!("{kind} {value}"));
    store_rules(lines)
}

/// Replay the file into the module and report what did not bite.
///
/// Returns one message per rule the kernel refused; an empty vector means every
/// rule is live. Nothing here aborts on the first failure: a `path` that no
/// longer exists must not cost the user the mount hides listed behind it.
pub fn apply_rules() -> Vec<String> {
    if !loaded() {
        return vec!["the module is not loaded".to_string()];
    }
    let text = rules_text();
    let mut failures = Vec::new();
    for line in text.lines() {
        let Some((kind, value)) = parse_rule(line) else {
            continue;
        };
        let result = match kind {
            "module" => write_node("hide_modules", &format!("add {value}")),
            "mount" => write_node("hide_mounts", &format!("add {value}")),
            "path" => write_node("path", &format!("add {value}")),
            "log" => write_node("enable_log", if value == "1" { "1" } else { "0" }),
            "avc" => write_node("avc_spoof", if value == "1" { "1" } else { "0" }),
            other => {
                failures.push(format!("{other}: unknown rule kind"));
                continue;
            }
        };
        if let Err(err) = result {
            failures.push(format!("{kind} {value}: {err:#}"));
        }
    }
    failures
}

/// `hide_modules: 1/16 name(s), ...` / `names: susfs_guard_lkm foo`
fn parse_modules(text: &str) -> (Option<usize>, Option<usize>, Vec<String>) {
    let mut used = None;
    let mut capacity = None;
    let mut names = Vec::new();
    for line in text.lines() {
        if let Some(rest) = line.strip_prefix("hide_modules: ") {
            if let Some((count, size)) = rest.split_once('/') {
                used = count.trim().parse().ok();
                capacity = size.split_whitespace().next().and_then(|v| v.parse().ok());
            }
        } else if let Some(rest) = line.strip_prefix("names:") {
            names = rest.split_whitespace().map(str::to_string).collect();
        }
    }
    (used, capacity, names)
}

/// `mount prefixes: 1/64, rescans=0, ...` / `prefixes: /data/adb/`
///
/// The run is `1/64,` — a comma follows the size here but not in the module
/// list's `1/16 name(s)`, so the number cannot be cut on whitespace alone.
fn parse_mounts(text: &str) -> (Option<usize>, Option<usize>, Vec<String>) {
    let mut used = None;
    let mut capacity = None;
    let mut prefixes = Vec::new();
    for line in text.lines() {
        if let Some(rest) = line.strip_prefix("mount prefixes: ") {
            if let Some((count, size)) = rest.split_once('/') {
                used = count.trim().parse().ok();
                capacity = size
                    .split(|c: char| !c.is_ascii_digit())
                    .next()
                    .filter(|v| !v.is_empty())
                    .and_then(|v| v.parse().ok());
            }
        } else if let Some(rest) = line.strip_prefix("prefixes:") {
            prefixes = rest.split_whitespace().map(str::to_string).collect();
        }
    }
    (used, capacity, prefixes)
}

/// The `path=` lines are the whole rule table, and it also lists the module's own
/// control nodes. Those are tagged `[ours: clear/del refuse it]` and cannot be
/// removed, so the UI must not offer a delete button for them.
fn parse_paths(text: &str) -> Vec<String> {
    text.lines()
        .filter_map(|line| line.strip_prefix("path="))
        .filter(|line| !line.contains("[ours:"))
        .filter_map(|line| line.split_whitespace().next())
        .map(str::to_string)
        .collect()
}

fn parse_avc(text: &str) -> (bool, String) {
    let mut parts = text.splitn(2, '(');
    let on = parts.next().unwrap_or("0").trim() == "1";
    // The node ends with ")\n"; trim the newline first, or the closing paren
    // survives into the detail line the settings screen shows verbatim.
    let detail = parts
        .next()
        .map(|rest| rest.trim().trim_end_matches(')').trim().to_string())
        .unwrap_or_default();
    (on, detail)
}

/// `hooks: forward=1 dpath=0 statfs=0 maps=0 fdinfo=0 | rev hits: ...`
fn parse_hooks(text: &str) -> String {
    text.lines()
        .find_map(|line| line.strip_prefix("hooks:"))
        .and_then(|rest| rest.split('|').next())
        .map(|hooks| hooks.trim().to_string())
        .unwrap_or_default()
}

fn read_bool_param(name: &str) -> String {
    let path = Path::new("/sys/module/susfs_guard_lkm/parameters").join(name);
    fs::read_to_string(&path)
        .map(|text| text.trim().to_string())
        .unwrap_or_default()
}

/// The `version=` module parameter is empty on this build, so the only place the
/// real string survives is the module's own `.modinfo`. One 3 MB read per
/// refresh is cheap next to the seven `/proc` reads beside it.
fn module_version(kmi: &str) -> String {
    let path = PathBuf::from(DIR).join(format!("susfs_guard_lkm-{kmi}.ko"));
    let Ok(data) = fs::read(&path) else {
        return String::new();
    };
    let needle = b"description=SUSFS";
    let Some(at) = data.windows(needle.len()).position(|w| w == needle) else {
        return String::new();
    };
    let Some(len) = data[at..].iter().position(|&byte| byte == 0) else {
        return String::new();
    };
    String::from_utf8_lossy(&data[at..at + len])
        .trim_start_matches("description=")
        .to_string()
}

/// One `key=value` line per fact, for the settings screen.
///
/// Flat and unambiguous on purpose: the alternative is the module's own prose,
/// which changes between releases. Unknown keys stay absent rather than empty,
/// so the UI can tell "this build does not have it" from "it is off".
pub fn state() -> Result<String> {
    let mut lines: Vec<String> = Vec::new();
    let kmi = kmi().unwrap_or_default();
    lines.push(format!("kmi={kmi}"));
    lines.push(format!("loaded={}", u8::from(loaded())));
    lines.push(format!(
        "boot={}",
        if enabled() { "enabled" } else { "disabled" }
    ));
    lines.push(format!("source={}", decision_source()));
    if !kmi.is_empty() {
        lines.push(format!("module={}", module_version(kmi)));
    }
    for param in ["expose_proc", "hide_from_apps", "no_extra", "min_mnt_id"] {
        let value = read_bool_param(param);
        if !value.is_empty() {
            lines.push(format!("{param}={value}"));
        }
    }
    if !loaded() {
        return Ok(lines.join("\n"));
    }

    let modules = read_node("hide_modules")?;
    let (used, capacity, names) = parse_modules(&modules);
    if let Some(used) = used {
        lines.push(format!("modules_used={used}"));
    }
    if let Some(capacity) = capacity {
        lines.push(format!("modules_capacity={capacity}"));
    }
    lines.push(format!("module_names={}", names.join(" ")));

    let mounts = read_node("hide_mounts")?;
    let (used, capacity, prefixes) = parse_mounts(&mounts);
    if let Some(used) = used {
        lines.push(format!("mounts_used={used}"));
    }
    if let Some(capacity) = capacity {
        lines.push(format!("mounts_capacity={capacity}"));
    }
    lines.push(format!("mount_prefixes={}", prefixes.join(" ")));

    // Rules in the file, not in the kernel: the two differ only between a write
    // the module refused and the next boot, and seeing both is how that is found.
    lines.push(format!("rules={}", rule_count()));

    let paths = parse_paths(&read_node("path")?);
    lines.push(format!("paths={}", paths.len()));
    lines.push(format!("path_list={}", paths.join(" ")));

    let log = read_node("enable_log")?;
    lines.push(format!("log={}", log.trim()));

    let (on, detail) = parse_avc(&read_node("avc_spoof")?);
    lines.push(format!("avc={}", u8::from(on)));
    lines.push(format!("avc_detail={detail}"));

    lines.push(format!(
        "hooks={}",
        parse_hooks(&read_node("open_redirect")?)
    ));
    Ok(lines.join("\n"))
}

pub fn add_module(name: &str) -> Result<()> {
    ensure_loaded()?;
    ensure!(
        !name.is_empty() && !name.contains(char::is_whitespace),
        "a module name has no spaces"
    );
    write_node("hide_modules", &format!("add {name}"))?;
    remember("module", name, true)
}

pub fn del_module(name: &str) -> Result<()> {
    ensure_loaded()?;
    write_node("hide_modules", &format!("del {name}"))?;
    remember("module", name, false)
}

/// Drop every module rule, in the kernel and in the file.
///
/// This includes the `susfs_guard_lkm` entry the seed ships with: the module is
/// then visible in `/proc/modules` again until someone adds it back.
pub fn clear_modules() -> Result<()> {
    ensure_loaded()?;
    write_node("hide_modules", "clear")?;
    let lines = rules_text()
        .lines()
        .filter(|line| parse_rule(line).map(|(kind, _)| kind) != Some("module"))
        .map(str::to_string)
        .collect();
    store_rules(lines)
}

pub fn add_mount(prefix: &str) -> Result<()> {
    ensure_loaded()?;
    ensure!(
        prefix.starts_with('/'),
        "a mount prefix is an absolute path"
    );
    ensure!(
        !prefix.contains(char::is_whitespace),
        "a mount prefix has no spaces"
    );
    write_node("hide_mounts", &format!("add {prefix}"))?;
    remember("mount", prefix, true)
}

pub fn del_mount(prefix: &str) -> Result<()> {
    ensure_loaded()?;
    write_node("hide_mounts", &format!("del {prefix}"))?;
    remember("mount", prefix, false)
}

pub fn add_path(path: &str) -> Result<()> {
    ensure_loaded()?;
    ensure!(path.starts_with('/'), "a hidden path is absolute");
    ensure!(
        !path.contains(char::is_whitespace),
        "a hidden path has no spaces"
    );
    // The module resolves the path the moment it is added and refuses anything
    // it cannot see, so a typo would surface as a silent no-op later.
    ensure!(
        Path::new(path).exists(),
        "{path} does not exist on this device"
    );
    write_node("path", &format!("add {path}"))?;
    remember("path", path, true)
}

pub fn del_path(path: &str) -> Result<()> {
    ensure_loaded()?;
    write_node("path", &format!("del {path}"))?;
    remember("path", path, false)
}

pub fn set_log(on: bool) -> Result<()> {
    ensure_loaded()?;
    write_node("enable_log", if on { "1" } else { "0" })?;
    remember_setting("log", if on { "1" } else { "0" })
}

pub fn set_avc(on: bool) -> Result<()> {
    ensure_loaded()?;
    let command = if on { "1" } else { "0" };
    if write_node("avc_spoof", command).is_ok() {
        return remember_setting("avc", command);
    }
    // A `1` is normally refused because `su_sid=0`: the module could not resolve the
    // root domain, because its default is KernelSU's `u:r:ksu:s0` and this tree runs
    // in `u:r:csu:s0`. If this build exports the parameters writable we can fix that
    // right now instead of asking for a reboot, so try once more before giving up.
    if on && nudge_contexts() && write_node("avc_spoof", command).is_ok() {
        return remember_setting("avc", command);
    }
    let detail = read_node("avc_spoof").unwrap_or_default();
    bail!("the module refused avc_spoof={command}: {}", detail.trim())
}

/// `/sys/module/susfs_guard_lkm/parameters/<name>`. Only writable on a build that
/// exported the parameters that way, so every failure here is expected and ignored.
const PARAM_DIR: &str = "/sys/module/susfs_guard_lkm/parameters";

/// The root domain this tree uses (`KERNEL_SU_DOMAIN "csu"`). The module's defaults
/// are KernelSU's names, which do not resolve against this policy.
const ROOT_CTX: &str = "u:r:csu:s0";

/// Best effort: point the module at the real root domain without reloading it.
/// Returns whether anything was written, so the caller knows a retry is worth it.
fn nudge_contexts() -> bool {
    let mut wrote = false;
    for name in ["avc_su_ctx", "su_ctx", "or_su_ctx"] {
        if fs::write(format!("{PARAM_DIR}/{name}"), ROOT_CTX).is_ok() {
            wrote = true;
        }
    }
    wrote
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn patch_capability_requires_the_loader_and_matching_assets() {
        let no_loader = kmis_with_assets(|name| name != LOADER_ASSET);
        assert!(no_loader.is_empty());
        let one =
            kmis_with_assets(|name| name == LOADER_ASSET || name == asset_name("android15-6.6"));
        assert_eq!(one, ["android15-6.6"]);
        let none = kmis_with_assets(|name| name == LOADER_ASSET);
        assert!(none.is_empty());
        let all = kmis_with_assets(|_| true);
        assert_eq!(all.len(), KNOWN_KMIS.len());
        assert!(all.windows(2).all(|pair| pair[0] < pair[1]));
    }

    #[test]
    fn forced_susfs_check_handles_migration_and_numeric_ids() {
        for value in [
            "force_feature=susfs:1",
            "force_feature=su_compat:0,susfs:1",
            "force_feature=8:2",
        ] {
            assert!(requested_in_config(&[value.to_owned()]), "{value}");
        }
        for value in [
            "force_feature=susfs:0",
            "force_feature=18:1",
            "force_feature=susfs:bad",
            "force_feature=susfs",
            "force_feature=su_compat:1",
            "bundled=1",
        ] {
            assert!(!requested_in_config(&[value.to_owned()]), "{value}");
        }
        assert!(!requested_in_config(&[]));
    }

    #[test]
    fn unsupported_target_architecture_and_kmi_stop_patching() {
        let arch = require_patch_support("android15-6.6", 62)
            .unwrap_err()
            .to_string();
        assert!(arch.contains("arm64"), "{arch}");
        let missing = require_patch_support("android99-9.9", 183)
            .unwrap_err()
            .to_string();
        assert!(missing.contains("android99-9.9"), "{missing}");
        assert!(missing.contains("nothing written"), "{missing}");
    }

    #[test]
    fn maps_the_release_strings_we_ship_for() {
        assert_eq!(
            kmi_from_release("6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k\n").unwrap(),
            "android15-6.6"
        );
        assert_eq!(
            kmi_from_release("5.10.209-android12-9-00001-g1234abcd-ab12345678").unwrap(),
            "android12-5.10"
        );
        assert_eq!(
            kmi_from_release("6.18.0-android17-8-gdeadbeef").unwrap(),
            "android17-6.18"
        );
        assert_eq!(
            kmi_from_release("6.1.99-android14-11-gabc").unwrap(),
            "android14-6.1"
        );
    }

    #[test]
    fn rejects_kernels_we_have_no_module_for() {
        assert!(kmi_from_release("6.2.0-android14-8-gabc").is_err());
        assert!(kmi_from_release("6.6.118-vendor-8").is_err());
    }

    #[test]
    fn legacy_toggle_only_counts_the_exact_line() {
        // The old format was one `key=value` line; anything else must not turn
        // the module on, so a stray comment can never load a kernel module.
        let parse = |text: &str| text.lines().any(|line| line.trim() == "enabled=1");
        assert!(parse("enabled=1\n"));
        assert!(parse("  enabled=1  \r\n"));
        assert!(!parse("enabled=0\n"));
        assert!(!parse("enabled=10\n"));
        assert!(!parse("# enabled=1\n"));
        assert!(!parse(""));
    }

    #[test]
    fn rule_lines_need_a_kind_and_a_value() {
        assert_eq!(
            parse_rule("mount /data/adb/"),
            Some(("mount", "/data/adb/"))
        );
        assert_eq!(
            parse_rule("  module susfs_guard_lkm  "),
            Some(("module", "susfs_guard_lkm"))
        );
        // A commented-out rule is the shape a user leaves behind while testing;
        // replaying it would silently re-arm what they just disabled.
        assert_eq!(parse_rule("# mount /data/adb/"), None);
        assert_eq!(parse_rule(""), None);
        assert_eq!(parse_rule("mount"), None);
        assert_eq!(parse_rule("mount   "), None);
    }

    #[test]
    fn the_seed_hides_the_module_and_the_dex2oat_shims() {
        // Without its own name the module would hide everything except itself,
        // and without the apex prefix the LSPosed dex2oat binds stay visible to
        // an integrity probe reading its own mountinfo.
        let rules: Vec<(&str, &str)> = DEFAULT_RULES.lines().filter_map(parse_rule).collect();
        assert!(rules.contains(&("module", "susfs_guard_lkm")));
        assert!(rules.contains(&("mount", "/apex/com.android.art/bin/")));
        assert!(rules.contains(&("mount", "/data/adb/")));
    }
}
