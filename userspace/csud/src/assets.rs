use anyhow::Result;
use rust_embed::RustEmbed;
include!(concat!(env!("OUT_DIR"), "/verified_lkm.rs"));

pub fn validate_module(data: &[u8]) -> Result<()> {
    validated_module_kmi(data).map(|_| ())
}

/// Resolve the KMI from the authenticated build manifest, never from a user-supplied filename.
/// # Errors
/// Rejects stale, unverified or malformed module metadata.
pub fn validated_module_kmi(data: &[u8]) -> Result<&'static str> {
    csuinit::validate_claudsu_module(data)?;
    let digest = sha256::digest(data);
    let (name, _) = VERIFIED_MODULES
        .iter()
        .find(|(_, hash)| *hash == digest)
        .ok_or_else(|| {
            anyhow::anyhow!("Unverified kernel module: rebuild all KMI modules from current source")
        })?;
    name.strip_suffix("_claudsu.ko")
        .filter(|kmi| !kmi.is_empty())
        .ok_or_else(|| anyhow::anyhow!("Invalid authenticated module KMI entry: {name}"))
}

#[cfg(target_os = "android")]
mod android {
    use crate::assets::Asset;
    use crate::defs::BINARY_DIR;
    use crate::utils::ensure_binary;
    use const_format::concatcp;

    pub const RESETPROP_PATH: &str = concatcp!(BINARY_DIR, "resetprop");
    pub const BUSYBOX_PATH: &str = concatcp!(BINARY_DIR, "busybox");
    pub const BOOTCTL_PATH: &str = concatcp!(BINARY_DIR, "bootctl");

    /// What this binary was built to speak. The kernel half is compiled from the same header, so a
    /// mismatch means one of the two halves is stale.
    pub const REQUIRED_UAPI: u32 = 11;

    fn rollback_root() -> String {
        use crate::defs::WORKING_DIR;
        format!("{}rollback/", WORKING_DIR)
    }

    /// Copies what is on disk right now into `rollback/`, keeping a single generation.
    fn backup_current() -> anyhow::Result<()> {
        let root = rollback_root();
        let _ = std::fs::remove_dir_all(&root);
        std::fs::create_dir_all(&root)?;
        for file in Asset::iter() {
            if file == "csuinit"
                || file == "waitsys"
                || file.ends_with(".ko")
                || file.starts_with("builtin-zygisk/")
            {
                continue;
            }
            let live = format!("{}{}", BINARY_DIR, file);
            if std::path::Path::new(&live).exists() {
                std::fs::copy(&live, format!("{}{}", root, file))?;
            }
        }
        Ok(())
    }

    /// Restores the previous generation. Returns the names it put back.
    pub fn rollback() -> anyhow::Result<Vec<String>> {
        let root = rollback_root();
        anyhow::ensure!(
            std::path::Path::new(&root).exists(),
            "no rollback copy on this device"
        );
        let mut restored = Vec::new();
        for entry in std::fs::read_dir(&root)? {
            let entry = entry?;
            let name = entry.file_name().to_string_lossy().to_string();
            std::fs::copy(entry.path(), format!("{}{}", BINARY_DIR, name))?;
            restored.push(name);
        }
        anyhow::ensure!(!restored.is_empty(), "the rollback copy is empty");
        Ok(restored)
    }

    pub fn ensure_binaries(ignore_if_exist: bool) -> anyhow::Result<()> {
        // Never replace a *working* daemon with one the running kernel cannot parse. But
        // `uapi_version == 0` is not "working and old": it is "no kernel answered" — the driver is
        // not loaded, or we are patching an image that is not running. Refusing to write there
        // produced images with no daemon: the device booted, had no root, and printed nothing.
        // Only a live kernel older than this daemon protects the binaries already on disk.
        let info = crate::csucalls::get_info();
        // A version check must never decide whether a device gets a daemon: refusing here is what
        // left 1.0.23 devices booting with no root and no message. Report the mismatch and install
        // anyway; the manager then shows restricted mode instead of a quiet "not rooted".
        if info.uapi_version < REQUIRED_UAPI {
            eprintln!(
                "kernel uapi_version {} < {}: installing anyway, security features stay off",
                info.uapi_version, REQUIRED_UAPI
            );
        }
        if !ignore_if_exist {
            // Best effort, never fatal: on a device that has no root yet, `/data/adb/csu` is not
            // writable and a failed backup used to abort the whole patch ("userspace preparation
            // failed"), which is how a rescue build blocked its own rescue.
            if let Err(error) = backup_current() {
                eprintln!("rollback copy skipped: {error:#}");
            }
        }
        for file in Asset::iter() {
            if file == "csuinit"
                || file == "waitsys"
                || file.ends_with(".ko")
                || file.starts_with("builtin-zygisk/")
            {
                // don't extract internal executables and kernel modules
                continue;
            }
            let asset =
                Asset::get(&file).ok_or_else(|| anyhow::anyhow!("asset not found: {file}"))?;
            ensure_binary(format!("{BINARY_DIR}{file}"), &asset.data, ignore_if_exist)?;
        }

        // Create resetprop -> csud symlink (resetprop is now built into csud)
        let resetprop_link = RESETPROP_PATH;
        let _ = std::fs::remove_file(resetprop_link);
        std::os::unix::fs::symlink("/data/adb/csud", resetprop_link)?;

        Ok(())
    }
}

#[cfg(target_os = "android")]
pub use android::*;

#[cfg(all(target_arch = "x86_64", target_os = "android"))]
#[derive(RustEmbed)]
#[folder = "bin/x86_64"]
#[compression = "zstd"]
struct Asset;

#[cfg(all(target_arch = "aarch64", target_os = "android"))]
#[derive(RustEmbed)]
#[folder = "bin/aarch64"]
#[compression = "zstd"]
struct Asset;

#[cfg(all(target_arch = "riscv64", target_os = "android"))]
#[derive(RustEmbed)]
#[folder = "bin/riscv64"]
#[compression = "zstd"]
struct Asset;

// If not Android, ie. macos, linux, windows, include all architectures.
#[cfg(not(target_os = "android"))]
#[derive(RustEmbed)]
#[folder = "bin"]
#[compression = "zstd"]
struct Asset;

#[allow(unused)]
pub fn get_asset_data(name: &str) -> Result<std::borrow::Cow<'static, [u8]>> {
    let asset = Asset::get(name).ok_or_else(|| anyhow::anyhow!("asset not found: {name}"))?;
    if std::path::Path::new(name)
        .extension()
        .is_some_and(|ext| ext.eq_ignore_ascii_case("ko"))
    {
        validate_module(asset.data.as_ref())?;
    }
    Ok(asset.data)
}

pub fn get_asset(name: &str) -> Result<Box<dyn AsRef<[u8]>>> {
    let asset = Asset::get(name).ok_or_else(|| anyhow::anyhow!("asset not found: {name}"))?;
    if std::path::Path::new(name)
        .extension()
        .is_some_and(|ext| ext.eq_ignore_ascii_case("ko"))
    {
        validate_module(asset.data.as_ref())?;
    }
    Ok(Box::new(asset.data))
}

/// Assets we did not build ourselves (SUSFS ships prebuilt modules) are not in
/// the LKM provenance list, so they must not go through `validate_module`.
pub fn get_foreign_asset_data(name: &str) -> Result<std::borrow::Cow<'static, [u8]>> {
    Asset::get(name)
        .map(|asset| asset.data)
        .ok_or_else(|| anyhow::anyhow!("asset not found: {name}"))
}
pub fn list_supported_kmi() -> std::vec::Vec<std::string::String> {
    let mut list = Vec::new();
    for file in Asset::iter() {
        // kmi_name = "xxx_claudsu.ko"
        if let Some(kmi) = file.strip_suffix("_claudsu.ko") {
            list.push(kmi.to_string());
        }
    }
    list
}
