use super::journal::{
    PropertyJournal, cpu_mount_owned, fdinfo_mount_id, hardware_labels, hardware_matches,
};
use super::{Profile, cpuinfo_with_hardware};
use anyhow::{Context, Result, ensure};
use prop_rs_android::{resetprop::ResetProp, sys_prop};
use serde_json::{Value, json};
use std::collections::{BTreeMap, BTreeSet};
use std::ffi::CString;
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Write};
use std::os::fd::AsRawFd;
use std::os::unix::fs::{MetadataExt, OpenOptionsExt, PermissionsExt};
use std::path::Path;

const DIR: &str = "/data/adb/csu/identity";
const CONFIG: &str = "/data/adb/csu/identity/profile.conf";
const JOURNAL: &str = "/data/adb/csu/identity/runtime.json";
const ERROR: &str = "/data/adb/csu/identity/last_error";
const CPU_DIR: &str = "/dev/csu-identity";
const CPU_FILE: &str = "/dev/csu-identity/cpuinfo";
const CPU_TARGET: &str = "/proc/cpuinfo";

#[derive(Default)]
struct Runtime {
    boot_id: String,
    properties: PropertyJournal,
    cpu_source: Option<(u64, u64)>,
    cpu_hardware: Option<String>,
    mount_id: Option<u64>,
}

fn root() -> Result<()> {
    ensure!(unsafe { libc::geteuid() } == 0, "identity requires root");
    Ok(())
}

fn private_dir(path: &str, mode: u32) -> Result<()> {
    let created = if Path::new(path).exists() {
        false
    } else {
        fs::create_dir(path)?;
        true
    };
    let meta = fs::symlink_metadata(path)?;
    ensure!(
        meta.is_dir() && meta.uid() == 0 && meta.mode() & 0o022 == 0,
        "untrusted identity directory: {path}"
    );
    if created {
        fs::set_permissions(path, fs::Permissions::from_mode(mode))?;
    }
    Ok(())
}

fn lock() -> Result<File> {
    root()?;
    // Resolve both the lock and all subsequent paths in the same namespace.
    crate::utils::switch_mnt_ns(1)?;
    private_dir("/data/adb/csu", 0o700)?;
    private_dir(DIR, 0o700)?;
    let file = OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .mode(0o600)
        .custom_flags(libc::O_NOFOLLOW | libc::O_CLOEXEC)
        .open(format!("{DIR}/lock"))?;
    ensure!(
        unsafe { libc::flock(file.as_raw_fd(), libc::LOCK_EX | libc::LOCK_NB) } == 0,
        "identity operation already in progress"
    );
    Ok(file)
}

fn atomic(path: &str, data: &[u8]) -> Result<()> {
    let parent = Path::new(path).parent().context("missing parent")?;
    let mut temp = tempfile::NamedTempFile::new_in(parent)?;
    temp.as_file()
        .set_permissions(fs::Permissions::from_mode(0o600))?;
    temp.write_all(data)?;
    temp.as_file().sync_all()?;
    temp.persist(path).map_err(|e| e.error)?;
    File::open(parent)?.sync_all()?;
    Ok(())
}

fn read_optional(path: &str) -> Result<Option<String>> {
    match fs::read_to_string(path) {
        Ok(text) => {
            ensure!(text.len() <= 65536, "identity file too large: {path}");
            Ok(Some(text))
        }
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(e) => Err(e.into()),
    }
}

fn profile() -> Result<Profile> {
    read_optional(CONFIG)?.map_or_else(|| Ok(Profile::default()), |text| Profile::parse(&text))
}

fn boot_id() -> Result<String> {
    Ok(fs::read_to_string("/proc/sys/kernel/random/boot_id")?
        .trim()
        .into())
}

impl Runtime {
    fn load() -> Result<Self> {
        let boot = boot_id()?;
        let Some(text) = read_optional(JOURNAL)? else {
            return Ok(Self {
                boot_id: boot,
                ..Self::default()
            });
        };
        let value: Value = serde_json::from_str(&text)?;
        if value["boot_id"].as_str() != Some(&boot) {
            return Ok(Self {
                boot_id: boot,
                ..Self::default()
            });
        }
        Ok(Self {
            boot_id: boot,
            properties: PropertyJournal {
                originals: serde_json::from_value(value["originals"].clone())?,
                applied: serde_json::from_value(value["applied"].clone())?,
                pending: serde_json::from_value(
                    value.get("pending").cloned().unwrap_or_else(|| json!({})),
                )?,
            },
            cpu_source: serde_json::from_value(
                value.get("cpu_source").cloned().unwrap_or(Value::Null),
            )?,
            cpu_hardware: serde_json::from_value(
                value.get("cpu_hardware").cloned().unwrap_or(Value::Null),
            )?,
            mount_id: value["mount_id"].as_u64(),
        })
    }

    fn save(&self) -> Result<()> {
        atomic(
            JOURNAL,
            &serde_json::to_vec(&json!({
                "boot_id":self.boot_id,"originals":self.properties.originals,
                "applied":self.properties.applied,"pending":self.properties.pending,
                "cpu_source":self.cpu_source,"cpu_hardware":self.cpu_hardware,"mount_id":self.mount_id
            }))?,
        )
    }

    fn has_resources(&self) -> bool {
        !self.properties.keys().is_empty() || self.cpu_source.is_some() || self.mount_id.is_some()
    }

    fn clear_cpu(&mut self) {
        self.mount_id = None;
        self.cpu_source = None;
        self.cpu_hardware = None;
    }
}

fn prop_api() -> Result<ResetProp> {
    sys_prop::init().context("initialize identity properties")?;
    Ok(ResetProp {
        skip_svc: true,
        persistent: false,
        persist_only: false,
        verbose: false,
        show_context: false,
        rebuild: false,
    })
}

fn write_prop(rp: &ResetProp, key: &str, value: Option<&str>) -> Result<()> {
    match value {
        Some(text) => {
            let _ = rp.set(key, text).with_context(|| format!("write {key}"))?;
        }
        None => {
            if rp.get(key).is_some() {
                let _ = rp.delete(key)?;
            }
        }
    }
    ensure!(
        rp.get(key).as_deref() == value,
        "property read-back mismatch: {key}"
    );
    Ok(())
}

fn desired(profile: &Profile, rp: &ResetProp) -> BTreeMap<String, String> {
    profile
        .properties()
        .into_iter()
        .filter(|(key, _)| {
            // Do not invent partition-specific copies which this ROM never published.
            rp.get(key).is_some()
                || key == "ro.build.fingerprint"
                || key.starts_with("ro.soc.")
                || [
                    "ro.product.brand",
                    "ro.product.manufacturer",
                    "ro.product.model",
                    "ro.product.device",
                    "ro.product.name",
                ]
                .contains(&key.as_str())
        })
        .collect()
}

struct CpuObservation {
    source: (u64, u64),
    mount_id: u64,
    mounts_at_target: BTreeSet<u64>,
    text: String,
}

impl CpuObservation {
    fn read() -> Result<Self> {
        // fdinfo identifies the mount used by path lookup, including moved/stacked mounts.
        // The order of duplicate paths in mountinfo is not the stacking order.
        let mut file = File::open(CPU_TARGET)?;
        let metadata = file.metadata()?;
        let info = fs::read_to_string(format!("/proc/self/fdinfo/{}", file.as_raw_fd()))?;
        let mount_id = fdinfo_mount_id(&info).context("cpuinfo fdinfo has no mount ID")?;
        let mounts = fs::read_to_string("/proc/self/mountinfo")?;
        let mounts_at_target = mounts
            .lines()
            .filter_map(|line| {
                let parts: Vec<_> = line.split_whitespace().collect();
                if parts.get(4) == Some(&CPU_TARGET) {
                    parts.first()?.parse().ok()
                } else {
                    None
                }
            })
            .collect();
        let mut text = String::new();
        file.read_to_string(&mut text)?;
        Ok(Self {
            source: (metadata.dev(), metadata.ino()),
            mount_id,
            mounts_at_target,
            text,
        })
    }

    fn is_mount(&self) -> bool {
        self.mounts_at_target.contains(&self.mount_id)
    }

    fn owned(&self, runtime: &Runtime) -> bool {
        cpu_mount_owned(
            runtime.cpu_source,
            runtime.mount_id,
            self.source,
            self.is_mount().then_some(self.mount_id),
        )
    }
}

fn unmount_ours(runtime: &mut Runtime) -> Result<()> {
    if runtime.mount_id.is_none() && runtime.cpu_source.is_none() {
        return Ok(());
    }
    let current = CpuObservation::read()?;
    if !current.owned(runtime) {
        // A completed unmount may have preceded an interrupted journal commit.
        // Never pop an overlay just to reach our hidden mount.
        let own_still_present = runtime
            .mount_id
            .is_some_and(|id| current.mounts_at_target.contains(&id));
        ensure!(
            !own_still_present && (runtime.mount_id.is_some() || !current.is_mount()),
            "another cpuinfo mount covers ours; refusing to unmount it"
        );
        runtime.clear_cpu();
        runtime.save()?;
        return Ok(());
    }
    let target = CString::new(CPU_TARGET)?;
    ensure!(
        unsafe { libc::umount2(target.as_ptr(), 0) } == 0,
        "remove identity cpuinfo: {}",
        std::io::Error::last_os_error()
    );
    runtime.clear_cpu();
    runtime.save()?;
    Ok(())
}

fn copy_cpu_context() -> Result<()> {
    let target = CString::new(CPU_TARGET)?;
    let source = CString::new(CPU_FILE)?;
    let attr = CString::new("security.selinux")?;
    let mut label = [0u8; 256];
    let size = unsafe {
        libc::getxattr(
            target.as_ptr(),
            attr.as_ptr(),
            label.as_mut_ptr().cast(),
            label.len(),
        )
    };
    ensure!(
        size > 0,
        "read cpuinfo SELinux label: {}",
        std::io::Error::last_os_error()
    );
    let size = usize::try_from(size)?;
    if unsafe {
        libc::setxattr(
            source.as_ptr(),
            attr.as_ptr(),
            label.as_ptr().cast(),
            size,
            0,
        )
    } != 0
    {
        let error = std::io::Error::last_os_error();
        ensure!(
            error.kind() == std::io::ErrorKind::PermissionDenied,
            "set identity cpuinfo SELinux label: {error}"
        );
        let mut stat = std::mem::MaybeUninit::<libc::statfs>::uninit();
        ensure!(
            unsafe { libc::statfs(source.as_ptr(), stat.as_mut_ptr()) } == 0,
            "inspect cpuinfo source filesystem: {}",
            std::io::Error::last_os_error()
        );
        let stat = unsafe { stat.assume_init() };
        ensure!(
            stat.f_type == 0x0102_1994,
            "identity cpuinfo source is not on tmpfs"
        );
        let context = std::str::from_utf8(&label[..size])?.trim_end_matches('\0');
        let object_type = context
            .split(':')
            .nth(2)
            .context("invalid cpuinfo SELinux context")?;
        ensure!(
            !object_type.is_empty()
                && object_type
                    .bytes()
                    .all(|byte| byte.is_ascii_alphanumeric() || byte == b'_'),
            "invalid cpuinfo SELinux object type"
        );
        // This check uses the new inode SID, not the caller SID. A permissive
        // csu domain alone cannot associate a proc type with a tmpfs filesystem.
        crate::sepolicy::live_patch_strict(&format!(
            "allow {object_type} tmpfs filesystem associate"
        ))
        .context("allow cpuinfo label on identity tmpfs source")?;
        ensure!(
            unsafe {
                libc::setxattr(
                    source.as_ptr(),
                    attr.as_ptr(),
                    label.as_ptr().cast(),
                    size,
                    0,
                )
            } == 0,
            "set identity cpuinfo SELinux label after association: {}",
            std::io::Error::last_os_error()
        );
    }
    Ok(())
}

fn mount_cpu(profile: &Profile, runtime: &mut Runtime) -> Result<()> {
    unmount_ours(runtime)?;
    if !profile.enabled || !profile.cpuinfo_enabled {
        return Ok(());
    }
    let original = CpuObservation::read()?;
    ensure!(
        !original.is_mount(),
        "cpuinfo is already mounted by another component"
    );
    private_dir(CPU_DIR, 0o755)?;
    let text = cpuinfo_with_hardware(&original.text, &profile.cpu_hardware);
    atomic(CPU_FILE, text.as_bytes())?;
    fs::set_permissions(CPU_FILE, fs::Permissions::from_mode(0o444))?;
    copy_cpu_context()?;
    let metadata = fs::metadata(CPU_FILE)?;
    runtime.cpu_source = Some((metadata.dev(), metadata.ino()));
    runtime.cpu_hardware = Some(profile.cpu_hardware.clone());
    // Source identity is durable before bind, including the bind-to-journal gap.
    runtime.save()?;
    let source = CString::new(CPU_FILE)?;
    let target = CString::new(CPU_TARGET)?;
    ensure!(
        unsafe {
            libc::mount(
                source.as_ptr(),
                target.as_ptr(),
                std::ptr::null(),
                libc::MS_BIND,
                std::ptr::null(),
            )
        } == 0,
        "bind identity cpuinfo: {}",
        std::io::Error::last_os_error()
    );
    let visible = CpuObservation::read()?;
    ensure!(
        visible.owned(runtime),
        "cpuinfo mount ownership read-back mismatch"
    );
    runtime.mount_id = Some(visible.mount_id);
    runtime.save()?;
    let flags = libc::MS_BIND
        | libc::MS_REMOUNT
        | libc::MS_RDONLY
        | libc::MS_NOSUID
        | libc::MS_NODEV
        | libc::MS_NOEXEC;
    ensure!(
        unsafe {
            libc::mount(
                std::ptr::null(),
                target.as_ptr(),
                std::ptr::null(),
                flags,
                std::ptr::null(),
            )
        } == 0,
        "make identity cpuinfo read-only: {}",
        std::io::Error::last_os_error()
    );
    let visible = CpuObservation::read()?;
    ensure!(
        visible.owned(runtime) && visible.text == text,
        "cpuinfo read-back mismatch"
    );
    Ok(())
}

fn apply(profile: &Profile, runtime: &mut Runtime) -> Result<()> {
    profile.validate()?;
    let rp = prop_api()?;
    // Commit or discard an old intent before a second operation can replace it.
    runtime.properties.reconcile(|key| rp.get(key));
    runtime.save()?;
    let next = desired(profile, &rp);
    let mut errors = Vec::new();
    for key in runtime.properties.keys() {
        if next.contains_key(&key) {
            continue;
        }
        let current = rp.get(&key);
        if !runtime.properties.owns(&key, current.as_deref()) {
            runtime.properties.forget(&key);
            continue;
        }
        let original = runtime
            .properties
            .originals
            .get(&key)
            .context("identity original is missing")?;
        match write_prop(&rp, &key, original.as_deref()) {
            Ok(()) => runtime.properties.forget(&key),
            Err(e) => errors.push(format!("{e:#}")),
        }
        runtime.save()?;
    }
    for (key, value) in &next {
        runtime
            .properties
            .originals
            .entry(key.clone())
            .or_insert_with(|| rp.get(key));
        runtime
            .properties
            .pending
            .insert(key.clone(), value.clone());
        runtime.save()?;
        match write_prop(&rp, key, Some(value)) {
            Ok(()) => {
                runtime
                    .properties
                    .applied
                    .insert(key.clone(), value.clone());
                runtime.properties.pending.remove(key);
            }
            Err(e) => errors.push(format!("{e:#}")),
        }
        runtime.save()?;
    }
    if let Err(e) = mount_cpu(profile, runtime) {
        errors.push(format!("{e:#}"));
    }
    runtime.save()?;
    ensure!(errors.is_empty(), "{}", errors.join("; "));
    Ok(())
}

fn record_result(result: Result<()>) -> Result<()> {
    match result {
        Ok(()) => {
            atomic(ERROR, b"")?;
            Ok(())
        }
        Err(e) => {
            let _ = atomic(ERROR, format!("{e:#}").as_bytes());
            Err(e)
        }
    }
}

/// Save an explicit profile and apply it in init's mount namespace.
/// # Errors
/// Reports validation, persistence, permission, property or mount failures.
pub fn set(profile: &Profile) -> Result<()> {
    let _lock = lock()?;
    profile.validate()?;
    ensure!(profile.enabled, "set requires an enabled identity profile");
    ensure!(
        !profile.properties().is_empty() || profile.cpuinfo_enabled,
        "no identity override fields were supplied"
    );
    let mut runtime = Runtime::load()?;
    atomic(CONFIG, profile.encode().as_bytes())?;
    record_result(apply(profile, &mut runtime))
}

/// Stop replay and restore only values still owned by this feature.
/// # Errors
/// Reports persistence, permission or partial restoration failures.
pub fn disable() -> Result<()> {
    let _lock = lock()?;
    let mut profile = profile()?;
    profile.enabled = false;
    atomic(CONFIG, profile.encode().as_bytes())?;
    let mut runtime = Runtime::load()?;
    record_result(apply(&profile, &mut runtime))
}

/// Read saved configuration and independently verify runtime effects.
/// # Errors
/// Reports inaccessible or malformed configuration, journal or Android properties.
pub fn status() -> Result<String> {
    let _lock = lock()?;
    let profile = profile()?;
    let runtime = Runtime::load()?;
    let rp = prop_api()?;
    let mut desired = desired(&profile, &rp);
    let configured = profile.properties();
    for key in runtime.properties.keys() {
        if let Some(value) = configured.get(&key) {
            desired.insert(key, value.clone());
        }
    }
    let observed: BTreeMap<_, _> = runtime
        .properties
        .keys()
        .into_iter()
        .chain(desired.keys().cloned())
        .map(|key| {
            let value = rp.get(&key);
            (key, value)
        })
        .collect();
    let properties_active = runtime.properties.keys().iter().any(|key| {
        runtime
            .properties
            .owns(key, observed.get(key).and_then(|value| value.as_deref()))
    });
    let properties_residual = runtime.properties.keys().iter().any(|key| {
        let current = observed.get(key).and_then(|value| value.as_deref());
        runtime.properties.owns(key, current) && configured.get(key).map(String::as_str) != current
    });
    let properties_fully_applied = profile.enabled
        && !desired.is_empty()
        && desired.iter().all(|(key, value)| {
            observed.get(key).and_then(|text| text.as_deref()) == Some(value.as_str())
        });
    let cpu = CpuObservation::read()?;
    let cpuinfo_mounted = cpu.owned(&runtime);
    let expected_hardware = runtime
        .cpu_hardware
        .as_deref()
        .unwrap_or(&profile.cpu_hardware);
    let cpuinfo_active = cpuinfo_mounted && hardware_matches(&cpu.text, expected_hardware);
    let cpuinfo_fully_applied = profile.enabled
        && profile.cpuinfo_enabled
        && cpuinfo_mounted
        && hardware_matches(&cpu.text, &profile.cpu_hardware);
    let cpuinfo_hidden = runtime
        .mount_id
        .is_some_and(|id| cpu.mounts_at_target.contains(&id))
        && !cpuinfo_mounted;
    let cpuinfo_recovery_pending = runtime.cpu_source.is_some() && runtime.mount_id.is_none();
    let cpuinfo_residual =
        cpuinfo_hidden || cpuinfo_recovery_pending || (cpuinfo_mounted && !cpuinfo_fully_applied);
    let fully_applied = profile.enabled
        && (!desired.is_empty() || profile.cpuinfo_enabled)
        && (desired.is_empty() || properties_fully_applied)
        && (!profile.cpuinfo_enabled || cpuinfo_fully_applied)
        && !properties_residual
        && !cpuinfo_residual;
    let partially_applied = profile.enabled
        && !fully_applied
        && (properties_active || cpuinfo_mounted || cpuinfo_hidden);
    let mut value = json!({"configured":Path::new(CONFIG).is_file(),"enabled":profile.enabled,
        "cpuinfo_enabled":profile.cpuinfo_enabled,"properties_active":properties_active,
        "properties_fully_applied":properties_fully_applied,"properties_partial":properties_active && !properties_fully_applied,
        "properties_residual":properties_residual,"properties_observed":observed,
        "cpuinfo_active":cpuinfo_active,"cpuinfo_mounted":cpuinfo_mounted,"cpuinfo_fully_applied":cpuinfo_fully_applied,
        "cpuinfo_hidden":cpuinfo_hidden,"cpuinfo_recovery_pending":cpuinfo_recovery_pending,"cpuinfo_residual":cpuinfo_residual,
        "cpuinfo_observed_hardware":hardware_labels(&cpu.text),"fully_applied":fully_applied,"partially_applied":partially_applied,
        "last_error":read_optional(ERROR)?.unwrap_or_default()});
    for (key, text) in profile.fields() {
        value[key] = Value::String(text.into());
    }
    Ok(serde_json::to_string(&value)?)
}

pub fn apply_at_boot() {
    if crate::utils::is_safe_mode() {
        return;
    }
    let result = (|| -> Result<()> {
        let _lock = lock()?;
        let profile = profile()?;
        let mut runtime = Runtime::load()?;
        // A same-boot soft reboot must finish a previously interrupted disable.
        if !profile.enabled && !runtime.has_resources() {
            return Ok(());
        }
        record_result(apply(&profile, &mut runtime))
    })();
    if let Err(e) = result {
        log::warn!("device identity not fully applied: {e:#}");
    }
}
