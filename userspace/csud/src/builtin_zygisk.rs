// SPDX-License-Identifier: GPL-3.0-only
//! Boot-owned Zygisk integration, following the upstream built-in architecture.
//! The manager can read/change two validated settings over an authenticated local
//! socket. Only normal boot starts the verified engine. No module is installed.

use crate::builtin_zygisk_protocol::{
    Config, MAX_DETAIL, REQUEST_SIZE, Request, Runtime, STATUS_INVALID, STATUS_IO, STATUS_OK,
    STATUS_UNAVAILABLE, detail_header, peer_matches_manager, response,
};
use crate::{assets, csucalls, defs, restorecon, sepolicy, utils};
use anyhow::{Context, Result, ensure};
use rustix::net::sockopt::socket_peercred;
use rustix::net::{
    AddressFamily, SocketAddrUnix, SocketFlags, SocketType, bind, listen, socket_with,
};
use std::fs::{self, File, OpenOptions, Permissions};
use std::io::{self, Read, Write};
use std::os::unix::fs::{MetadataExt, OpenOptionsExt, PermissionsExt};
use std::os::unix::net::{UnixDatagram, UnixListener, UnixStream};
use std::os::unix::process::CommandExt;
use std::path::Path;
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

const CONFIG: &str = "/data/adb/csu/builtin-zygisk.conf";
const PRIVATE_DIR: &str = "/data/adb/csu/builtin-zygisk";
const RUNTIME_DIR: &str = "/data/system/app_cache";
const RUNTIME_STATUS_FILE: &str = "runtime_status";
const CONFIG_SOCKET: &[u8] = b"app.sync.config.v1";
const BOOT_LOCK: &str = "/data/adb/csu/builtin-zygisk.boot";
const BOOT_ATTEMPT: &str = "/data/adb/csu/builtin-zygisk.starting";
const MIN_KERNEL: i32 = 32738;
const ENGINE_ID: &str = "Built-in Zygisk v2.7-1bb0d70 (LumiSU)";
const TRACER_ASSET: &str = "builtin-zygisk/zygisk-ptrace64";
const DAEMON_ASSET: &str = "builtin-zygisk/zygiskd64";
const LIBRARY_ASSET: &str = "builtin-zygisk/libandroid_runtime_ext.so";
const BRIDGE_ASSET: &str = "builtin-zygisk/libsys_bridge.so";
const ENGINE_PROP: &str = "id=claudsu_builtin_zygisk\nname=LumiSU Built-in Zygisk\nversion=v2.7-1bb0d70-claudsu\nversionCode=439\nauthor=LumiSU\ndescription=Boot-integrated Zygisk\n";
const POLICY: &str = include_str!("builtin_zygisk_sepolicy.rule");
/// Grants that depend on a policy class the device may not declare. A kernel
/// without the class rejects every atom, so these must stay out of the strict
/// batch: one unsupported class used to disable the whole engine for the boot.
const OPTIONAL_POLICY: &str = include_str!("builtin_zygisk_sepolicy_optional.rule");

/// Write only inside a checked, root-owned directory. No in-place mutation of
/// mapped executables or data, and no reliance on the caller's umask.
fn write_atomic(path: &Path, contents: &[u8], mode: u32, system_label: bool) -> Result<()> {
    let parent = path.parent().context("missing parent directory")?;
    let metadata = fs::symlink_metadata(parent)?;
    ensure!(
        metadata.is_dir() && metadata.uid() == 0 && metadata.mode() & 0o022 == 0,
        "unsafe Zygisk parent directory"
    );
    let mut file = tempfile::Builder::new()
        .prefix(".csu-")
        .tempfile_in(parent)?;
    file.write_all(contents)?;
    file.as_file()
        .set_permissions(Permissions::from_mode(mode))?;
    if system_label {
        restorecon::setsyscon(file.path())?;
    }
    file.as_file().sync_all()?;
    file.persist(path).map_err(|e| e.error)?;
    File::open(parent)?.sync_all()?;
    Ok(())
}

fn checked_dir(path: &Path, mode: u32, system_label: bool) -> Result<()> {
    match fs::create_dir(path) {
        Ok(()) => {}
        Err(e) if e.kind() == io::ErrorKind::AlreadyExists => {}
        Err(e) => return Err(e.into()),
    }
    // The boot daemon runs with umask(0), so a directory it just created is 0777.
    // Check ownership and then tighten the mode *before* looking at it: doing it
    // the other way round rejects every directory this function made itself and
    // aborts the whole start-at-boot sequence at the first one.
    let metadata = fs::symlink_metadata(path)?;
    ensure!(
        metadata.is_dir() && metadata.uid() == 0,
        "unsafe runtime directory"
    );
    fs::set_permissions(path, Permissions::from_mode(mode))?;
    if system_label {
        restorecon::setsyscon(path)?;
    }
    Ok(())
}

fn read_limited(path: &Path, limit: u64) -> Result<Vec<u8>> {
    let file = OpenOptions::new()
        .read(true)
        .custom_flags(libc::O_NOFOLLOW | libc::O_NONBLOCK)
        .open(path)?;
    let metadata = file.metadata()?;
    ensure!(
        metadata.is_file() && metadata.uid() == 0 && metadata.mode() & 0o022 == 0,
        "unsafe Zygisk data file"
    );
    ensure!(metadata.len() <= limit, "Zygisk data file too long");
    let mut bytes = Vec::new();
    file.take(limit + 1).read_to_end(&mut bytes)?;
    ensure!(
        u64::try_from(bytes.len())? <= limit,
        "Zygisk data file grew"
    );
    Ok(bytes)
}

// v2.7 publishes observations separately from the static module descriptor.
// Both read-only manager endpoints must use this file; never fall back to
// module.prop, which can describe an installed engine that is not running.
fn read_runtime_status(runtime_dir: &Path) -> Result<Vec<u8>> {
    read_limited(&runtime_dir.join(RUNTIME_STATUS_FILE), MAX_DETAIL as u64)
}

// Diagnostic output is a fixed schema, not a copy of a configuration file.
// Bound the read before allocating and reuse the regular-file/owner/no-follow
// checks. Only the two values written by this daemon may enter the report.
fn diagnostic_plt_line(runtime_dir: &Path) -> String {
    let text = read_limited(&runtime_dir.join("config.prop"), 64)
        .ok()
        .and_then(|bytes| String::from_utf8(bytes).ok());
    match text.as_deref().map(str::trim) {
        Some("plt_engine=bytehook") => "plt_engine=bytehook",
        Some("plt_engine=lsplt") => "plt_engine=lsplt",
        _ => "plt_engine_error=unavailable",
    }
    .to_owned()
}

fn config() -> Result<Config> {
    let bytes = match read_limited(Path::new(CONFIG), 4) {
        Ok(bytes) => bytes,
        Err(e)
            if e.downcast_ref::<io::Error>()
                .is_some_and(|e| e.kind() == io::ErrorKind::NotFound) =>
        {
            return Ok(Config::default());
        }
        Err(e) => return Err(e),
    };
    Config::decode(bytes.as_slice().try_into()?).context("invalid built-in Zygisk config")
}

fn read_proc_name(path: &Path) -> Option<Vec<u8>> {
    let mut data = Vec::with_capacity(65);
    File::open(path)
        .ok()?
        .take(65)
        .read_to_end(&mut data)
        .ok()?;
    data.truncate(data.iter().position(|byte| *byte == 0)?);
    Some(data)
}

fn boot_id() -> Result<String> {
    let id = fs::read_to_string("/proc/sys/kernel/random/boot_id")?;
    let id = id.trim();
    ensure!(
        id.len() == 36 && id.bytes().all(|b| b.is_ascii_hexdigit() || b == b'-'),
        "invalid boot id"
    );
    Ok(id.to_owned())
}

fn same_boot(path: &str, id: &str) -> bool {
    read_limited(Path::new(path), 36).is_ok_and(|bytes| bytes == id.as_bytes())
}

fn provider_id(id: &str) -> bool {
    matches!(
        id.trim().to_ascii_lowercase().as_str(),
        "zygisksu"
            | "zygisknext"
            | "zygisk_next"
            | "rezygisk"
            | "neozygisk"
            | "nyazygisk"
            | "yukizygisk"
            | "zygisk"
            | "zygisksu_next"
    )
}

fn providers_in(dir: &str) -> Result<bool> {
    Ok(!provider_names(dir)?.is_empty())
}

/// The same scan `providers_in` does, but keeping the names. A settings screen
/// that only says "another provider was detected" leaves the user hunting
/// through a module list; the directory name is the one thing they can act on.
fn provider_names(dir: &str) -> Result<Vec<String>> {
    let entries = match fs::read_dir(dir) {
        Ok(entries) => entries,
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(Vec::new()),
        Err(e) => return Err(e.into()),
    };
    let mut names = Vec::new();
    for entry in entries {
        let entry = entry?;
        if !entry.file_type()?.is_dir()
            || entry.path().join(defs::DISABLE_FILE_NAME).exists()
            || entry.path().join(defs::REMOVE_FILE_NAME).exists()
        {
            continue;
        }
        let name = entry.file_name().to_string_lossy().into_owned();
        if provider_id(&name) {
            names.push(name);
            continue;
        }
        if read_limited(&entry.path().join("module.prop"), 8192).is_ok_and(|bytes| {
            std::str::from_utf8(&bytes).is_ok_and(|s| {
                s.lines()
                    .filter_map(|l| l.strip_prefix("id="))
                    .any(provider_id)
            })
        }) {
            names.push(name);
        }
    }
    Ok(names)
}

/// Diagnostic scans are separate from boot-time conflict decisions. Never report
/// a complete empty inventory after a directory, entry or metadata read failed.
fn diagnostic_modules_from(
    entries: impl IntoIterator<Item = io::Result<fs::DirEntry>>,
) -> Result<Vec<fs::DirEntry>> {
    let mut modules = Vec::new();
    for entry in entries {
        let entry = entry?;
        if !entry.file_type()?.is_dir()
            || entry.path().join(defs::DISABLE_FILE_NAME).try_exists()?
            || entry.path().join(defs::REMOVE_FILE_NAME).try_exists()?
        {
            continue;
        }
        modules.push(entry);
    }
    Ok(modules)
}

fn diagnostic_module_entries(dir: &Path) -> Result<Vec<fs::DirEntry>> {
    match fs::read_dir(dir) {
        Ok(entries) => diagnostic_modules_from(entries),
        Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(Vec::new()),
        Err(error) => Err(error.into()),
    }
}

fn diagnostic_module_id(entry: &fs::DirEntry) -> Result<String> {
    let id = entry
        .file_name()
        .into_string()
        .map_err(|_| anyhow::anyhow!("non-UTF-8 module ID"))?;
    ensure!(
        !id.is_empty()
            && id
                .bytes()
                .all(|byte| byte.is_ascii_alphanumeric() || b"_.-".contains(&byte)),
        "invalid module ID in diagnostics"
    );
    Ok(id)
}

/// Only the read-only report uses this strict provider scan. Boot policy retains
/// its existing provider_names path and behavior.
fn diagnostic_provider_names(dir: &Path) -> Result<Vec<String>> {
    let mut names = Vec::new();
    for entry in diagnostic_module_entries(dir)? {
        let name = diagnostic_module_id(&entry)?;
        if provider_id(&name) {
            names.push(name);
            continue;
        }
        let bytes = match read_limited(&entry.path().join("module.prop"), 8192) {
            Ok(bytes) => bytes,
            Err(error)
                if error
                    .downcast_ref::<io::Error>()
                    .is_some_and(|e| e.kind() == io::ErrorKind::NotFound) =>
            {
                continue;
            }
            Err(error) => return Err(error),
        };
        if std::str::from_utf8(&bytes)?
            .lines()
            .filter_map(|line| line.strip_prefix("id="))
            .any(provider_id)
        {
            names.push(name);
        }
    }
    Ok(names)
}

fn diagnostic_provider_inventory(primary: &Path, pending: &Path) -> Result<Vec<String>> {
    let mut names = diagnostic_provider_names(primary)?;
    names.extend(diagnostic_provider_names(pending)?);
    Ok(names)
}

/// Installed payloads are inventory, not evidence of module callbacks.
fn installed_zygisk_modules(dir: &Path) -> Result<Vec<String>> {
    let mut names = Vec::new();
    for entry in diagnostic_module_entries(dir)? {
        let metadata = match fs::metadata(entry.path().join("zygisk")) {
            Ok(metadata) => metadata,
            Err(error) if error.kind() == io::ErrorKind::NotFound => continue,
            Err(error) => return Err(error.into()),
        };
        if metadata.is_dir() {
            names.push(diagnostic_module_id(&entry)?);
        }
    }
    Ok(names)
}

/// An error produces no authoritative inventory key, so old clients also keep
/// the result unknown instead of treating a partial/failed scan as an empty set.
fn diagnostic_inventory_line(key: &str, result: Result<Vec<String>>) -> String {
    match result {
        Ok(mut names) => {
            names.sort();
            names.dedup();
            format!("{key}={}", names.join(" "))
        }
        Err(_) => format!("{key}_error=unavailable"),
    }
}

fn describe_file(path: &Path) -> String {
    match fs::symlink_metadata(path) {
        Ok(meta) if meta.is_file() => {
            format!("{} bytes, mode {:o}", meta.len(), meta.mode() & 0o7777)
        }
        Ok(_) => "not a regular file".to_owned(),
        Err(e) if e.kind() == io::ErrorKind::NotFound => "missing".to_owned(),
        Err(e) => format!("unreadable: {}", e.kind()),
    }
}

fn conflict() -> Result<bool> {
    Ok(utils::has_magisk()
        || providers_in(defs::MODULE_DIR)?
        || providers_in(defs::MODULE_UPDATE_DIR)?)
}

fn monitor_ready() -> bool {
    UnixDatagram::unbound()
        .and_then(|socket| socket.connect(Path::new(RUNTIME_DIR).join("app_sync")))
        .is_ok()
}

fn config_address() -> Result<SocketAddrUnix> {
    Ok(SocketAddrUnix::new_abstract_name(CONFIG_SOCKET)?)
}

fn config_listener() -> Result<UnixListener> {
    let fd = socket_with(
        AddressFamily::UNIX,
        SocketType::STREAM,
        SocketFlags::CLOEXEC,
        None,
    )?;
    let address = config_address()?;
    bind(&fd, &address)?;
    listen(&fd, 4)?;
    Ok(UnixListener::from(fd))
}

fn runtime(desired: Config) -> Runtime {
    if monitor_ready() {
        let reported = read_runtime_status(Path::new(RUNTIME_DIR))
            .ok()
            .and_then(|data| String::from_utf8(data).ok())
            .is_some_and(|text| {
                text.lines().any(|l| l == "monitor_status=tracing")
                    && text.lines().any(|l| l == "zygote_64_status=injected")
                    && text.lines().any(|l| l == "daemon_64_status=running")
            });
        if reported {
            Runtime::LoaderReported
        } else {
            Runtime::MonitorReady
        }
    } else if false || utils::is_safe_mode() {
        Runtime::Skipped
    } else if conflict().unwrap_or(true) {
        Runtime::Conflict
    } else if !desired.enabled {
        Runtime::Off
    } else if boot_id().is_ok_and(|id| same_boot(BOOT_ATTEMPT, &id)) {
        Runtime::Failed
    } else {
        Runtime::Pending
    }
}

/// Everything the daemon knows about why the engine is or is not running, as
/// flat `key=value` lines. The settings screen cannot compute any of it: the
/// files are root-only, and "another provider is in the way" is a directory
/// scan, not a field in the runtime status file.
///
/// Unknown values are omitted rather than sent as `0`, so the screen can tell
/// "this build does not report it" from "it is off".
fn diagnostics(desired: Config) -> String {
    let mut lines: Vec<String> = Vec::new();
    let boot = boot_id().ok();

    lines.push(format!("requested_enabled={}", u8::from(desired.enabled)));
    lines.push(format!("requested_lsplt={}", u8::from(desired.lsplt)));
    lines.push(format!("kernel_version={}", csucalls::get_version()));
    lines.push(format!("min_kernel={MIN_KERNEL}"));
    lines.push(format!("safe_mode={}", u8::from(utils::is_safe_mode())));
    lines.push(format!("magisk={}", u8::from(utils::has_magisk())));

    let providers = diagnostic_provider_inventory(
        Path::new(defs::MODULE_DIR),
        Path::new(defs::MODULE_UPDATE_DIR),
    );
    lines.push(diagnostic_inventory_line("providers", providers));
    lines.push(diagnostic_inventory_line(
        "installed",
        installed_zygisk_modules(Path::new(defs::MODULE_DIR)),
    ));

    let engine_files = [
        ("tracer", Path::new(PRIVATE_DIR).join("bin/zygisk-ptrace64")),
        ("daemon", Path::new(PRIVATE_DIR).join("bin/zygiskd64")),
        (
            "library",
            Path::new(RUNTIME_DIR).join("lib64/libandroid_runtime_ext.so"),
        ),
        (
            "bridge",
            Path::new(RUNTIME_DIR).join("lib64/libsys_bridge.so"),
        ),
    ];
    for (key, path) in engine_files {
        lines.push(format!("{key}={}", describe_file(&path)));
    }

    lines.push(diagnostic_plt_line(Path::new(RUNTIME_DIR)));

    if let Some(id) = boot.as_deref() {
        lines.push(format!(
            "boot_locked={}",
            u8::from(same_boot(BOOT_LOCK, id))
        ));
        lines.push(format!(
            "boot_attempted={}",
            u8::from(same_boot(BOOT_ATTEMPT, id))
        ));
    }
    lines.join("\n")
}

// Diagnostics are one complete snapshot, never a prefix of a larger report.
fn write_diagnostics_reply(writer: &mut impl Write, body: &[u8]) -> Result<()> {
    if body.len() > MAX_DETAIL {
        writer.write_all(&detail_header(STATUS_UNAVAILABLE, 0))?;
        return Ok(());
    }
    writer.write_all(&detail_header(STATUS_OK, body.len()))?;
    writer.write_all(body)?;
    Ok(())
}

fn serve_one(mut stream: UnixStream) -> Result<()> {
    let peer = socket_peercred(&stream)?.uid.as_raw();
    let appid = csucalls::get_manager_appid()?;
    ensure!(peer_matches_manager(peer, appid), "not the LumiSU manager");
    stream.set_read_timeout(Some(Duration::from_millis(750)))?;
    stream.set_write_timeout(Some(Duration::from_millis(750)))?;
    let mut bytes = [0; REQUEST_SIZE];
    stream.read_exact(&mut bytes)?;
    let request = Request::decode(bytes);
    if matches!(request, Some(Request::ReadDetail)) {
        // The settings screen wants the module list, which only the runtime
        // status file knows. It is root-readable, so the daemon reads it here
        // instead of handing out a path the manager cannot open.
        // Oversized or unsafe files are unavailable, never partially valid JSON.
        let detail = read_runtime_status(Path::new(RUNTIME_DIR));
        return match detail {
            Ok(bytes) => {
                stream.write_all(&detail_header(STATUS_OK, bytes.len()))?;
                stream.write_all(&bytes)?;
                Ok(())
            }
            Err(_) => {
                stream.write_all(&detail_header(STATUS_UNAVAILABLE, 0))?;
                Ok(())
            }
        };
    }
    if matches!(request, Some(Request::ReadDiagnostics)) {
        let text = diagnostics(config().unwrap_or_default());
        return write_diagnostics_reply(&mut stream, text.as_bytes());
    }
    let mut desired = match config() {
        Ok(config) => config,
        // A damaged config starts disabled. Allow the manager to save a fresh value.
        Err(e) => {
            log::warn!("Ignoring invalid built-in Zygisk config: {e:#}");
            Config::default()
        }
    };
    let status = match request {
        None => STATUS_INVALID,
        Some(Request::Read) => STATUS_OK,
        Some(Request::SetEnabled(true) | Request::SetCompatibility(_))
            if false || utils::is_safe_mode() || conflict().unwrap_or(true) =>
        {
            STATUS_UNAVAILABLE
        }
        Some(request) => desired.apply(request).map_or(STATUS_INVALID, |next| {
            match write_atomic(Path::new(CONFIG), &next.encode(), 0o600, false) {
                Ok(()) => {
                    desired = next;
                    STATUS_OK
                }
                Err(e) => {
                    log::warn!("Can't save built-in Zygisk setting: {e:#}");
                    STATUS_IO
                }
            }
        }),
    };
    stream.write_all(&response(status, desired, runtime(desired)))?;
    Ok(())
}

pub fn serve_configuration() -> Result<()> {
    ensure!(
        rustix::process::getuid().is_root(),
        "boot daemon must own configuration"
    );
    csucalls::ensure_uapi_version_matched()?;
    ensure!(
        csucalls::get_version() >= MIN_KERNEL && !false,
        "normal LumiSU boot required"
    );
    let listener = config_listener()?;
    log::info!("Built-in Zygisk settings ready");
    for stream in listener.incoming() {
        let stream = match stream {
            Ok(stream) => stream,
            Err(error) if error.kind() == io::ErrorKind::Interrupted => continue,
            Err(error) => return Err(error).context("accept built-in settings request"),
        };
        if let Err(error) = serve_one(stream) {
            log::debug!("Built-in Zygisk request rejected: {error:#}");
        }
    }
    Ok(())
}

/// Called once after ordinary post-fs-data module promotion and mount setup,
/// before init resumes normal boot. A missed/failed start is never a live attach.
pub fn start_at_boot() -> Result<()> {
    if csucalls::get_version() < MIN_KERNEL || false || utils::is_safe_mode() {
        return Ok(());
    }
    ensure!(
        rustix::process::getuid().is_root(),
        "boot daemon must own runtime"
    );
    let id = boot_id()?;
    if same_boot(BOOT_LOCK, &id) {
        return Ok(());
    }
    // Mark even a disabled boot so an emulated reboot does not change this boot's
    // decision; a normal reboot is required for on/off and compatibility changes.
    write_atomic(Path::new(BOOT_LOCK), id.as_bytes(), 0o600, false)?;
    let desired = config()?;
    if !desired.enabled || conflict()? {
        return Ok(());
    }
    write_atomic(Path::new(BOOT_ATTEMPT), id.as_bytes(), 0o600, false)?;
    // Do not attach to an already running Zygote, including on a soft reboot.
    let found_zygote = fs::read_dir("/proc")?.flatten().any(|entry| {
        if !entry
            .file_name()
            .to_string_lossy()
            .bytes()
            .all(|byte| byte.is_ascii_digit())
        {
            return false;
        }
        read_proc_name(&entry.path().join("cmdline")).is_some_and(|name| {
            matches!(
                name.as_slice(),
                b"zygote"
                    | b"zygote64"
                    | b"zygote32"
                    | b"/system/bin/app_process64"
                    | b"/system/bin/app_process32"
            )
        })
    });
    ensure!(
        !found_zygote && utils::getprop("sys.boot_completed").as_deref() != Some("1"),
        "Zygote already started"
    );
    let engine = [
        (TRACER_ASSET, assets::get_asset_data(TRACER_ASSET)?),
        (DAEMON_ASSET, assets::get_asset_data(DAEMON_ASSET)?),
        (LIBRARY_ASSET, assets::get_asset_data(LIBRARY_ASSET)?),
        (BRIDGE_ASSET, assets::get_asset_data(BRIDGE_ASSET)?),
    ];
    let manifest: serde_json::Value = serde_json::from_str(include_str!(
        "../../../third_party/builtzygisk/manifest.json"
    ))?;
    for (name, bytes) in &engine {
        let expected = manifest["embedded"][std::env::consts::ARCH][*name]
            .as_str()
            .context("missing engine asset attestation")?;
        ensure!(
            sha256::digest(bytes.as_ref()) == expected,
            "embedded asset digest mismatch: {name}"
        );
    }
    let base = Path::new(PRIVATE_DIR);
    let runtime = Path::new(RUNTIME_DIR);
    checked_dir(base, 0o700, false)?;
    checked_dir(&base.join("bin"), 0o700, false)?;
    checked_dir(runtime, 0o555, true)?;
    checked_dir(&runtime.join("lib64"), 0o555, true)?;
    write_atomic(
        &base.join("module.prop"),
        ENGINE_PROP.as_bytes(),
        0o600,
        false,
    )?;
    write_atomic(
        &runtime.join("config.prop"),
        if desired.lsplt {
            b"plt_engine=lsplt\n"
        } else {
            b"plt_engine=bytehook\n"
        },
        0o644,
        true,
    )?;
    for ((_, bytes), (path, mode, system_label)) in engine.into_iter().zip([
        (base.join("bin/zygisk-ptrace64"), 0o700, false),
        (base.join("bin/zygiskd64"), 0o700, false),
        (runtime.join("lib64/libandroid_runtime_ext.so"), 0o644, true),
        (runtime.join("lib64/libsys_bridge.so"), 0o644, true),
    ]) {
        write_atomic(&path, &bytes, mode, system_label)?;
    }
    sepolicy::live_patch_strict(POLICY).context("apply built-in Zygisk boot policy")?;
    sepolicy::live_patch_lenient(OPTIONAL_POLICY)
        .context("apply optional built-in Zygisk policy")?;
    let mut command = Command::new(base.join("bin/zygisk-ptrace64"));
    command
        .arg("monitor")
        .current_dir(base)
        .process_group(0)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null());
    // Android init reclaims the cgroup of an `exec` stage when it exits.
    // Migrate this normal boot child using LumiSU's existing boot-daemon helper.
    // The parent is a single-threaded init stage; this does not launch a shell.
    unsafe {
        command.pre_exec(|| {
            utils::switch_cgroups();
            Ok(())
        });
    }
    let mut child = command.spawn().context("start embedded Zygisk monitor")?;
    let deadline = Instant::now() + Duration::from_millis(1500);
    while Instant::now() < deadline {
        if monitor_ready() {
            log::info!("Embedded {ENGINE_ID} monitor ready");
            return Ok(());
        }
        if let Some(status) = child.try_wait()? {
            anyhow::bail!("embedded monitor exited: {status}");
        }
        std::thread::sleep(Duration::from_millis(20));
    }
    // Before normal boot resumes, fail closed rather than leave a late starter.
    child.kill().ok();
    child.wait().ok();
    anyhow::bail!("embedded monitor did not become ready before boot deadline")
}
