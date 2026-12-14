#![allow(clippy::ref_option, clippy::needless_pass_by_value)]

use std::fs::File;
use std::io::{Cursor, Seek, SeekFrom};
use std::path::Path;
use std::path::PathBuf;

use android_bootimg::cpio::{Cpio, CpioEntry};
use android_bootimg::parser::{BootImage, BootImageVersion, RamdiskImage};
use android_bootimg::patcher::BootImagePatchOption;
use anyhow::Context;
use anyhow::Result;
use anyhow::anyhow;
use anyhow::bail;
use anyhow::ensure;
use memmap2::{Mmap, MmapOptions};
use regex_lite::Regex;

use crate::assets;
use crate::feature_id::{FeatureId, parse_feature_id};

#[cfg(target_os = "android")]
mod android {
    use super::Result;
    pub(super) use crate::defs::{BACKUP_FILENAME, CSU_BACKUP_DIR, CSU_BACKUP_FILE_PREFIX};
    use crate::defs::{CSU_TEMP_BACKUP_DIR_NAME, DEFAULT_PACKAGE_NAME};
    use android_bootimg::cpio::{Cpio, CpioEntry};
    use anyhow::{Context, anyhow, bail, ensure};
    use regex_lite::Regex;
    use rustix::process::getuid;
    use std::fs::{File, OpenOptions};
    use std::io::Write;
    use std::os::fd::AsRawFd;
    use std::os::unix::fs::PermissionsExt;
    use std::path::{Path, PathBuf};
    use std::process::Command;

    use crate::utils;

    pub(super) fn ensure_gki_kernel() -> Result<()> {
        let version = get_kernel_version()?;
        let is_gki = version.0 == 5 && version.1 >= 10 || version.2 > 5;
        ensure!(is_gki, "only support GKI kernel");
        Ok(())
    }

    pub fn get_kernel_version() -> Result<(i32, i32, i32)> {
        let uname = rustix::system::uname();
        let version = uname.release().to_string_lossy();
        let re = Regex::new(r"(\d+)\.(\d+)\.(\d+)")?;
        if let Some(captures) = re.captures(&version) {
            let major = captures
                .get(1)
                .and_then(|m| m.as_str().parse::<i32>().ok())
                .ok_or_else(|| anyhow!("Major version parse error"))?;
            let minor = captures
                .get(2)
                .and_then(|m| m.as_str().parse::<i32>().ok())
                .ok_or_else(|| anyhow!("Minor version parse error"))?;
            let patch = captures
                .get(3)
                .and_then(|m| m.as_str().parse::<i32>().ok())
                .ok_or_else(|| anyhow!("Patch version parse error"))?;
            Ok((major, minor, patch))
        } else {
            Err(anyhow!("Invalid kernel version string"))
        }
    }

    fn parse_kmi(version: &str) -> Result<String> {
        let re = Regex::new(r"(.* )?(\d+\.\d+)(\S+)?(android\d+)(.*)")?;
        let cap = re
            .captures(version)
            .ok_or_else(|| anyhow::anyhow!("Failed to get KMI from boot/modules"))?;
        let android_version = cap.get(4).map_or("", |m| m.as_str());
        let kernel_version = cap.get(2).map_or("", |m| m.as_str());
        Ok(format!("{android_version}-{kernel_version}"))
    }

    fn parse_kmi_from_uname() -> Result<String> {
        let uname = rustix::system::uname();
        let version = uname.release().to_string_lossy();
        parse_kmi(&version)
    }

    fn parse_kmi_from_modules() -> Result<String> {
        use std::io::BufRead;
        // find a *.ko in /vendor/lib/modules
        let modfile = std::fs::read_dir("/vendor/lib/modules")?
            .filter_map(Result::ok)
            .find(|entry| entry.path().extension().is_some_and(|ext| ext == "ko"))
            .map(|entry| entry.path())
            .ok_or_else(|| anyhow!("No kernel module found"))?;
        let output = Command::new("modinfo").arg(modfile).output()?;
        for line in output.stdout.lines().map_while(Result::ok) {
            if line.starts_with("vermagic") {
                return parse_kmi(&line);
            }
        }
        bail!("Parse KMI from modules failed")
    }

    pub fn get_current_kmi() -> Result<String> {
        parse_kmi_from_uname().or_else(|_| parse_kmi_from_modules())
    }

    fn calculate_sha1(file_path: impl AsRef<Path>) -> Result<String> {
        use sha1::Digest;
        use std::io::Read;
        let mut file = std::fs::File::open(file_path.as_ref())?;
        let mut hasher = sha1::Sha1::new();
        let mut buffer = [0; 1024];

        loop {
            let n = file.read(&mut buffer)?;
            if n == 0 {
                break;
            }
            hasher.update(&buffer[..n]);
        }

        let result = hasher.finalize();
        Ok(base16ct::lower::encode_string(&result))
    }

    fn find_backup_location(sha1: &String) -> Result<(File, String)> {
        let filename = format!("{CSU_BACKUP_FILE_PREFIX}{sha1}");
        let target = format!("{CSU_BACKUP_DIR}{filename}");
        if let Ok(target_file) = OpenOptions::new()
            .create(true)
            .truncate(true)
            .write(true)
            .open(&target)
        {
            return Ok((target_file, target));
        }

        // We have no permission to access /data/adb
        // Save it to /data/user_de/$USER/$PKG/boot_backup
        let user_id = getuid().as_raw() / 100_000;

        let backup_dir =
            format!("/data/user_de/{user_id}/{DEFAULT_PACKAGE_NAME}/{CSU_TEMP_BACKUP_DIR_NAME}");
        std::fs::remove_dir_all(&backup_dir).ok();
        std::fs::create_dir(&backup_dir)?;
        let backup_file = format!("{backup_dir}/{filename}");
        if let Ok(file) = OpenOptions::new()
            .create(true)
            .truncate(true)
            .write(true)
            .open(&backup_file)
        {
            return Ok((file, backup_file));
        }

        bail!("Both /data/adb/csu and {backup_dir} are not accessible!")
    }

    pub(super) fn do_backup(cpio: &mut Cpio, image: &Path) -> Result<()> {
        let sha1 = calculate_sha1(image)?;
        let (mut target_file, target) = find_backup_location(&sha1)?;
        println!("- Backup stock boot image");
        let mut source = OpenOptions::new()
            .create(false)
            .truncate(false)
            .read(true)
            .write(false)
            .open(image)?;

        // Use io::copy instead of fs::copy to allow copy block device
        std::io::copy(&mut source, &mut target_file)
            .with_context(|| format!("failed to backup to {target}"))?;
        target_file
            .sync_all()
            .context("flush boot backup before flashing")?;

        let backup_file = CpioEntry::regular(0o755, Box::new(sha1));
        cpio.add(BACKUP_FILENAME, backup_file)?;
        println!("- Stock image has been backup to");
        println!("- {target}");
        Ok(())
    }

    pub(super) fn clean_backup(sha1: &str) -> Result<()> {
        println!("- Clean up backup");
        let backup_name = format!("{CSU_BACKUP_FILE_PREFIX}{sha1}");
        let dir = std::fs::read_dir(CSU_BACKUP_DIR)?;
        for entry in dir.flatten() {
            let path = entry.path();
            if !path.is_file() {
                continue;
            }
            if let Some(name) = path.file_name() {
                let name = name.to_string_lossy().to_string();
                if name != backup_name
                    && name.starts_with(CSU_BACKUP_FILE_PREFIX)
                    && std::fs::remove_file(path).is_ok()
                {
                    println!("- removed {name}");
                }
            }
        }
        Ok(())
    }

    pub(super) fn flash_partition(partition: &str, data: &[u8]) -> Result<()> {
        // The same gate the shell path goes through. A direct install is still a
        // partition write, and the card has to say so before the first byte.
        // A file target is not a partition: `boot-patch -b image.img --flash` writes the
        // repacked image back over that file, which needs no card. Only a real block
        // device goes through the gate.
        #[cfg(target_os = "android")]
        if crate::block_guard::is_device(partition) {
            crate::consent::require(&crate::block_guard::direct_write(
                partition,
                data.len() as u64,
                &format!("csud flash {partition}"),
            ))?;
        }

        let mut blk = std::fs::OpenOptions::new()
            .write(true)
            .truncate(false)
            .create(false)
            .open(partition)
            .with_context(|| {
                format!(
                    "[pre-write/open] {partition}: could not open target; no image bytes written"
                )
            })?;
        unsafe {
            const BLKROSET: i32 = libc::_IO(0x12, 93);
            let mut val: libc::c_int = 0;
            if libc::ioctl(blk.as_raw_fd(), BLKROSET, &raw mut val) != 0 {
                bail!(
                    "[pre-write/writable] {partition}: target not writable; no image bytes written: {}",
                    std::io::Error::last_os_error()
                );
            }
        }
        super::write_and_sync_target(partition, &mut blk, data, File::sync_all)?;

        // This write is the one event that must never look like tampering. The
        // fingerprints are refreshed from the disk we just wrote, so the next boot
        // compares against the new state instead of the one we replaced. A file
        // target changes no partition, so it refreshes nothing.
        #[cfg(target_os = "android")]
        if crate::block_guard::is_device(partition)
            && let Err(e) = crate::partitions::baseline()
        {
            log::warn!("could not refresh the partition fingerprints: {e:#}");
        }
        Ok(())
    }

    /// Observe only the requested slot. Permission errors and dangling aliases are not absence.
    pub(crate) fn slot_layout(ota: bool) -> Result<(&'static str, Vec<&'static str>)> {
        use std::io::ErrorKind;
        use std::os::unix::fs::FileTypeExt;

        let slot = get_slot_suffix(ota)?;
        let mut parts = Vec::new();
        for name in ["boot", "init_boot", "vendor_boot"] {
            let path = PathBuf::from(format!("/dev/block/by-name/{name}{slot}"));
            match std::fs::symlink_metadata(&path) {
                Ok(_) => {
                    let meta = std::fs::metadata(&path).with_context(|| {
                        format!("[preflight/layout] cannot resolve {}", path.display())
                    })?;
                    ensure!(
                        meta.file_type().is_block_device(),
                        "[preflight/layout] {} is not a block device",
                        path.display()
                    );
                    parts.push(name);
                }
                Err(e) if e.kind() == ErrorKind::NotFound => (),
                Err(e) => {
                    return Err(e).with_context(|| {
                        format!("[preflight/layout] cannot inspect {}", path.display())
                    });
                }
            }
        }
        ensure!(
            !parts.is_empty(),
            "[preflight/layout] no verified boot partitions on slot {slot:?}"
        );
        Ok((slot, parts))
    }

    pub(crate) fn get_slot_suffix(ota: bool) -> Result<&'static str> {
        let active = utils::getprop("ro.boot.slot_suffix").unwrap_or_default();
        let single = active.is_empty() && !ota && super::verified_single_slot_layout()?;
        super::verified_flash_slot(&active, ota, single)
    }

    pub(super) fn auto_boot_partition_path(
        ota: bool,
        is_replace_kernel: bool,
        partition: Option<&str>,
    ) -> Result<PathBuf> {
        let (slot, parts) = slot_layout(ota)?;
        let name = super::select_layout_partition(&parts, is_replace_kernel, partition)?;
        Ok(PathBuf::from(format!("/dev/block/by-name/{name}{slot}")))
    }

    pub(super) fn checked_bootctl(args: &[&str]) -> Result<String> {
        let out = Command::new(crate::assets::BOOTCTL_PATH)
            .args(args)
            .output()
            .with_context(|| format!("could not start bootctl {args:?}"))?;
        ensure!(
            out.status.success(),
            "bootctl {args:?}: {}: {}",
            out.status,
            String::from_utf8_lossy(&out.stderr).trim()
        );
        String::from_utf8(out.stdout).context("bootctl returned invalid UTF-8")
    }

    pub(super) fn post_ota(plan: super::OtaPlan) -> Result<()> {
        use crate::assets::BOOTCTL_PATH;
        use crate::defs::ADB_DIR;
        plan.activate(&mut checked_bootctl)?;
        let target_slot = plan.target;

        let post_fs_data = Path::new(ADB_DIR).join("post-fs-data.d");
        utils::ensure_dir_exists(&post_fs_data)?;
        let post_ota_sh = post_fs_data.join("post_ota.sh");

        let sh_content = format!(
            r#"#!/system/bin/sh
slot=$({BOOTCTL_PATH} get-current-slot) || exit 1
[ "$slot" = "{target_slot}" ] || exit 1
{BOOTCTL_PATH} mark-boot-successful || exit 1
rm -f /data/adb/post-fs-data.d/post_ota.sh
"#
        );

        std::fs::write(&post_ota_sh, sh_content)?;
        std::fs::set_permissions(post_ota_sh, std::fs::Permissions::from_mode(0o755))?;

        Ok(())
    }
}

#[cfg(target_os = "android")]
pub use android::*;

fn map_file(file: &Path) -> Result<Mmap> {
    let mut f = File::open(file).with_context(|| format!("open {}", file.display()))?;
    let len = f
        .seek(SeekFrom::End(0))
        .with_context(|| format!("seek end of {}", file.display()))? as usize;
    let mmap = unsafe { MmapOptions::new().len(len).map(&f)? };
    Ok(mmap)
}

pub fn parse_kmi(buffer: &[u8]) -> Result<String> {
    let re = Regex::new(r"(\d+\.\d+)(?:\S+)?(android\d+)").context("Failed to compile regex")?;
    buffer
        .windows(4)
        .enumerate()
        .filter(|(_, x)| {
            x[1] == b'.'
                && x[2].is_ascii_digit()
                && match x[0] {
                    b'5' => x[3].is_ascii_digit(),
                    b'6'..=b'9' => true,
                    _ => false,
                }
        })
        .find_map(|(i, _)| {
            let a = &buffer[i..buffer.len().min(i + 100)];
            if let Some(e) = a.iter().position(|c| *c == 0)
                && let Ok(s) = std::str::from_utf8(&a[..e])
                && let Some(caps) = re.captures(s)
                && let (Some(kernel_version), Some(android_version)) = (caps.get(1), caps.get(2))
            {
                Some(format!(
                    "{}-{}",
                    android_version.as_str(),
                    kernel_version.as_str()
                ))
            } else {
                None
            }
        })
        .ok_or_else(|| {
            println!("- Failed to get KMI version");
            anyhow!("Try to choose LKM manually")
        })
}

fn parse_kmi_from_kernel(kernel: &Path) -> Result<String> {
    let data = std::fs::read(kernel).context("Failed to read kernel file")?;
    parse_kmi(&data)
}

fn parse_kmi_from_boot(image: &Path) -> Result<String> {
    let data = map_file(image)?;
    let boot = BootImage::parse(&data)?;
    if let Some(kernel) = boot.get_blocks().get_kernel() {
        let mut output = Vec::<u8>::new();
        kernel.dump(&mut output, false)?;
        parse_kmi(&output)
    } else {
        bail!("no kernel found in boot image")
    }
}

/// For vendor boot, prefer the `init_boot` ramdisk entry over the one with empty name,
/// matching the original magiskboot lookup order (init_boot.cpio before ramdisk.cpio).
fn extract_ramdisk(ramdisk_image: &RamdiskImage) -> Result<(Cpio, Option<usize>)> {
    if ramdisk_image.is_vendor_ramdisk() {
        let (pos, target) = ramdisk_image
            .iter_vendor_ramdisk()
            .enumerate()
            .find(|e| e.1.get_name_raw() == b"init_boot")
            .or_else(|| {
                ramdisk_image
                    .iter_vendor_ramdisk()
                    .enumerate()
                    .find(|e| e.1.get_name_raw() == b"")
            })
            .ok_or_else(|| anyhow!("No suitable vendor ramdisk entry found"))?;
        let mut buf = Vec::<u8>::new();
        target.dump(&mut buf, false)?;
        Ok((Cpio::load_from_data(&buf)?, Some(pos)))
    } else {
        let mut buf = Vec::<u8>::new();
        ramdisk_image.dump(&mut buf, false)?;
        Ok((Cpio::load_from_data(&buf)?, None))
    }
}

// A short or failed write is not a rollback. Keep the OS error as the cause and
// distinguish it from a complete write whose persistence could not be confirmed.
#[cfg(any(target_os = "android", test))]
fn write_and_sync_target<W: std::io::Write>(
    target: &str,
    writer: &mut W,
    image: &[u8],
    sync: impl FnOnce(&W) -> std::io::Result<()>,
) -> Result<()> {
    writer.write_all(image).with_context(|| format!(
        "[write/data] {target}: write failed; the target may be partially written. Do not reboot."
    ))?;
    sync(writer).with_context(|| format!(
        "[write/sync] {target}: all {} bytes were submitted but persistence is unconfirmed. Do not reboot.", image.len()
    ))?;
    Ok(())
}

// A current-slot query is never a readback of the next active slot. Keep the exact
// destination used by the writer; after an uncertain setter result never retry it here.
#[cfg(any(target_os = "android", test))]
#[derive(Clone, Copy, Debug)]
struct OtaPlan {
    target: u8,
}

#[cfg(any(target_os = "android", test))]
impl OtaPlan {
    fn slot(text: &str) -> Result<u8> {
        match text.trim() {
            "0" => Ok(0),
            "1" => Ok(1),
            other => bail!("bootctl returned an invalid A/B slot: {other:?}"),
        }
    }

    fn preflight(
        target_suffix: &str,
        run: &mut impl FnMut(&[&str]) -> Result<String>,
    ) -> Result<Self> {
        let target = match target_suffix {
            "_a" => 0,
            "_b" => 1,
            other => bail!("unverified OTA destination {other:?}"),
        };
        run(&["hal-info"])?;
        ensure!(
            run(&["get-number-slots"])?.trim() == "2",
            "expected exactly two boot slots"
        );
        let plan = Self { target };
        plan.check_current(run)?;
        // Prove this HAL supports an active-slot read before modifying the image.
        Self::slot(&run(&["get-active-boot-slot"])?)?;
        Ok(plan)
    }

    fn check_current(self, run: &mut impl FnMut(&[&str]) -> Result<String>) -> Result<()> {
        let current = Self::slot(&run(&["get-current-slot"])?)?;
        ensure!(
            current != self.target,
            "bootctl current slot {current} is the proposed OTA target"
        );
        Ok(())
    }

    fn activate(self, run: &mut impl FnMut(&[&str]) -> Result<String>) -> Result<()> {
        self.check_current(run)?;
        run(&[
            "set-active-boot-slot",
            if self.target == 0 { "0" } else { "1" },
        ])?;
        let actual = Self::slot(&run(&["get-active-boot-slot"])?)?;
        ensure!(
            actual == self.target,
            "next active slot readback {actual}, expected {}",
            self.target
        );
        Ok(())
    }
}

/// Choose from measured block devices; a release string is not a partition table.
#[cfg(any(target_os = "android", test))]
pub(crate) fn select_layout_partition<'a>(
    parts: &[&'a str],
    replace_kernel: bool,
    requested: Option<&str>,
) -> Result<&'a str> {
    validate_direct_partition_override(requested)?;
    let wanted = requested.unwrap_or_else(|| {
        if !replace_kernel && parts.contains(&"init_boot") {
            "init_boot"
        } else {
            "boot"
        }
    });
    ensure!(
        !replace_kernel || wanted == "boot",
        "[preflight/layout] kernel replacement requires boot"
    );
    parts
        .iter()
        .copied()
        .find(|p| *p == wanted)
        .with_context(|| {
            format!("[preflight/layout] {wanted} absent on target slot (observed {parts:?})")
        })
}

#[cfg(any(target_os = "android", test))]
fn validate_direct_partition_override(partition: Option<&str>) -> Result<()> {
    match partition {
        None | Some("boot" | "init_boot" | "vendor_boot") => Ok(()),
        Some(value) => bail!(
            "[preflight/partition] unknown partition {value:?}; refusing to substitute boot; nothing flashed"
        ),
    }
}

// Only known slot suffixes are accepted. An empty property is not evidence of a
// single-slot device: the caller must also verify its actual partition layout.
#[cfg(any(target_os = "android", test))]
fn verified_flash_slot(
    active: &str,
    inactive: bool,
    single_slot_layout: bool,
) -> Result<&'static str> {
    match (active, inactive) {
        ("_a", false) | ("_b", true) => Ok("_a"),
        ("_b", false) | ("_a", true) => Ok("_b"),
        ("", false) if single_slot_layout => Ok(""),
        _ => bail!(
            "[preflight/slot] active={active:?}, inactive_requested={inactive}: target slot not verified; nothing flashed"
        ),
    }
}

#[cfg(target_os = "android")]
fn verified_single_slot_layout() -> Result<bool> {
    use std::os::unix::fs::FileTypeExt;
    let dir = Path::new("/dev/block/by-name");
    if !matches!(
        crate::utils::getprop("ro.build.ab_update").as_deref(),
        None | Some("") | Some("false")
    ) {
        return Ok(false);
    }
    for name in [
        "boot_a",
        "boot_b",
        "init_boot_a",
        "init_boot_b",
        "vendor_boot_a",
        "vendor_boot_b",
    ] {
        match std::fs::symlink_metadata(dir.join(name)) {
            Ok(_) => return Ok(false), // Even a dangling suffixed alias contradicts a clean single-slot layout.
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => (),
            Err(e) => return Err(e).context("[preflight/slot] partition layout unreadable"),
        }
    }
    Ok(std::fs::metadata(dir.join("boot"))
        .context("[preflight/slot] unsuffixed boot not verified")?
        .file_type()
        .is_block_device())
}

// A KMI label is not a complete kernel release, and a vendor UTS release embeds a git
// hash and build suffix that no reproducible module build can predict. The kernel itself
// does not require equality when __versions exists (kernel/module/version.c same_magic()
// compares only the tail after the first space), and csuinit rewrites the module's
// vermagic in .modinfo from the fatal kmsg line before retrying insmod. What actually
// has to agree at load time is the KMI major.minor, so that is what we verify here.
#[cfg(any(target_os = "android", test))]
fn release_kmi(release: &str) -> Option<String> {
    let token = release.split_ascii_whitespace().next()?;
    let mut parts = token.split('.');
    let major = parts.next()?;
    let minor = parts.next()?;
    if major.is_empty()
        || minor.is_empty()
        || !major.bytes().all(|b| b.is_ascii_digit())
        || !minor.bytes().all(|b| b.is_ascii_digit())
    {
        return None;
    }
    Some(format!("{major}.{minor}"))
}

#[cfg(any(target_os = "android", test))]
fn require_module_kmi(magic: &str, target: &str) -> Result<()> {
    let module = magic
        .split_ascii_whitespace()
        .next()
        .context("[preflight/vermagic] missing module release")?;
    ensure!(
        !target.is_empty() && target.split_ascii_whitespace().eq(std::iter::once(target)),
        "[preflight/vermagic] unknown target release; nothing flashed"
    );
    let module_kmi = release_kmi(module).with_context(|| {
        format!("[preflight/vermagic] unparsable module release {module:?}; nothing flashed")
    })?;
    let target_kmi = release_kmi(target).with_context(|| {
        format!("[preflight/vermagic] unparsable target release {target:?}; nothing flashed")
    })?;
    ensure!(
        module_kmi == target_kmi,
        "[preflight/vermagic] module={module}, target={target}; KMI {module_kmi} vs {target_kmi} differ; nothing flashed"
    );
    Ok(())
}

// Search a decoded kernel stream for a unique Linux banner. Keep at most one 64-byte UTS
// token plus the result, including when the prefix or its value crosses a write boundary.
#[cfg(any(target_os = "android", test))]
#[derive(Default)]
struct KernelReleaseScan {
    prefix: usize,
    reading: bool,
    token: Vec<u8>,
    found: Option<String>,
    bytes: u64,
}
#[cfg(any(target_os = "android", test))]
impl std::io::Write for KernelReleaseScan {
    fn flush(&mut self) -> std::io::Result<()> {
        Ok(())
    }
    fn write(&mut self, data: &[u8]) -> std::io::Result<usize> {
        use std::io::{Error, ErrorKind};
        const PREFIX: &[u8] = b"Linux version ";
        self.bytes = self.bytes.saturating_add(data.len() as u64);
        if self.bytes > 512 * 1024 * 1024 {
            return Err(Error::new(
                ErrorKind::InvalidData,
                "kernel release scan exceeds limit",
            ));
        }
        for &b in data {
            if self.reading {
                if b.is_ascii_alphanumeric() || b"._-+~".contains(&b) {
                    if self.token.len() < 64 {
                        self.token.push(b);
                        continue;
                    }
                } else if b == b' '
                    && self.token.first().is_some_and(u8::is_ascii_digit)
                    && self.token.contains(&b'.')
                {
                    let value = std::str::from_utf8(&self.token)
                        .map_err(|e| Error::new(ErrorKind::InvalidData, e))?;
                    if self.found.as_deref().is_some_and(|old| old != value) {
                        return Err(Error::new(
                            ErrorKind::InvalidData,
                            "ambiguous kernel release banners",
                        ));
                    }
                    if self.found.is_none() {
                        self.found = Some(value.to_owned());
                    }
                }
                self.reading = false;
            }
            if b == PREFIX[self.prefix] {
                self.prefix += 1;
            } else {
                self.prefix = if b == PREFIX[0] { 1 } else { 0 };
            }
            if self.prefix == PREFIX.len() {
                self.prefix = 0;
                self.token.clear();
                self.reading = true;
            }
        }
        Ok(data.len())
    }
}
#[cfg(target_os = "android")]
fn boot_kernel_release(boot: &BootImage<'_>) -> Result<String> {
    let kernel = boot
        .get_blocks()
        .get_kernel()
        .context("[preflight/vermagic] target image has no kernel")?;
    let mut scan = KernelReleaseScan::default();
    kernel
        .dump(&mut scan, false)
        .context("[preflight/vermagic] could not decode target kernel")?;
    scan.found
        .context("[preflight/vermagic] full target kernel release unavailable; nothing flashed")
}

fn require_certified_module_kmi(module_kmi: &str, target_kmi: &str) -> Result<()> {
    ensure!(
        module_kmi == target_kmi,
        "[preflight/kmi] certified module={module_kmi}, target kernel={target_kmi}; nothing written"
    );
    Ok(())
}

fn enforce_bootimage_version(boot: &BootImage<'_>) -> Result<()> {
    if let BootImageVersion::Android(ver) = boot.get_header().get_version()
        && ver < 3
    {
        bail!("bootimage version {ver} is not supported!")
    }
    Ok(())
}

#[allow(clippy::struct_excessive_bools)]
#[derive(clap::Args, Debug)]
pub struct BootPatchArgs {
    /// boot image path, if not specified, will try to find the boot image automatically
    #[arg(short, long)]
    pub boot: Option<PathBuf>,

    /// kernel image path to replace
    #[arg(short, long)]
    pub kernel: Option<PathBuf>,

    /// LKM module path to replace, if not specified, will use the builtin one
    #[arg(short, long)]
    pub module: Option<PathBuf>,

    /// init to be replaced
    #[arg(short, long)]
    pub init: Option<PathBuf>,

    /// will use another slot when boot image is not specified
    #[cfg(target_os = "android")]
    #[arg(short = 'u', long, default_value = "false")]
    pub ota: bool,

    /// Flash it to boot partition after patch
    #[cfg(target_os = "android")]
    #[arg(short, long, default_value = "false")]
    pub flash: bool,

    /// Force backup source image as stock image
    #[cfg(target_os = "android")]
    #[arg(long, default_value = "false")]
    pub backup: bool,

    /// Output path. If not specified, will use current directory.
    /// If specified, the boot image will be written to the directory
    /// even if --flash is specified.
    #[cfg(target_os = "android")]
    #[arg(short, long, default_value = None)]
    pub out: Option<PathBuf>,

    /// Output path. If not specified, will use current directory.
    #[cfg(not(target_os = "android"))]
    #[arg(short, long, default_value = None)]
    pub out: Option<PathBuf>,

    /// KMI version, if specified, will use the specified KMI
    #[arg(long, default_value = None)]
    pub kmi: Option<String>,

    /// target partition override (init_boot | boot | vendor_boot)
    #[cfg(target_os = "android")]
    #[arg(long, default_value = None)]
    pub partition: Option<String>,

    /// Target slot observed when the user chose the partition (single, _a or _b).
    #[cfg(target_os = "android")]
    #[arg(long)]
    pub expected_slot: Option<String>,

    /// File name of the output. If specified, the boot image will be
    /// written to the output directory even if --flash is specified.
    #[cfg(target_os = "android")]
    #[arg(long, default_value = None)]
    pub out_name: Option<String>,

    /// File name of the output.
    #[cfg(not(target_os = "android"))]
    #[arg(long, default_value = None)]
    pub out_name: Option<String>,

    /// Extra cmdline to append to boot image header
    #[arg(long, default_value = None)]
    pub cmdline: Option<String>,

    #[command(flatten)]
    config: CsuConfigArgs,

    /// Force enable adbd and disable adbd auth
    #[arg(long, default_value = "false")]
    enable_adbd: bool,

    /// Add more adb_debug prop
    #[arg(long, required = false)]
    adb_debug_prop: Option<String>,

    /// Do not (re-)install claudsu, only modify configs (allow_shell, etc.)
    #[arg(long, default_value = "false")]
    no_install: bool,

    #[cfg(not(target_os = "android"))]
    #[arg(long, default_value = "aarch64")]
    arch: String,

    /// Patching ramdisk instead of boot image. This is used for AVD ramdisk
    #[arg(long, default_value = "false")]
    ramdisk: bool,
}

/// LumiSU module params, stored in ramdisk `/csu_config` (boot-patch) or the
/// injected capsule (boot-patch-v2).
#[derive(clap::Args, Debug, Default)]
pub struct CsuConfigArgs {
    /// Always allow shell to get root permission
    #[arg(long, default_value = "false")]
    allow_shell: bool,

    /// Do not load custom rc
    #[arg(long, default_value = "false")]
    no_custom_rc: bool,

    /// Do not run module preinit actions
    #[arg(long, default_value = "false")]
    no_preinit: bool,

    /// Force a kernel feature to a value at boot, e.g. `su_compat=0`.
    /// Forced features can not be changed or loaded by userspace. Can be repeated.
    #[arg(long, value_name = "FEATURE=VALUE", value_parser = parse_force_feature)]
    force_feature: Vec<(FeatureId, u64)>,

    /// Report a locked bootloader with a verified boot chain, hiding the unlock
    /// state and the warranty bit. Equivalent to
    /// `--force-feature boot_state_spoof=1`.
    ///
    /// This works by rewriting the kernel command line, which has to happen
    /// before init reads it, so it only takes effect after the patched image is
    /// flashed and the device reboots. Toggling the feature at runtime cannot
    /// reach the command line - the kernel only repairs the published
    /// properties then.
    #[arg(long, default_value = "false")]
    hide_boot_state: bool,

    /// CSU_SPOOF_* bits the kernel may rewrite, chosen after the probe. 0 means "every
    /// property this build knows", which is what a device with no unknown keys gets.
    #[arg(long, default_value_t = 0)]
    spoof_mask: u32,

    /// Load SUSFS on every boot. Equivalent to `--force-feature susfs=1`.
    ///
    /// SUSFS ships as a module we `insmod` ourselves, so the decision has to be
    /// made before userspace starts - the kernel reads this value out of the
    /// command line and refuses any later change to it. Without this flag the
    /// module is never loaded at boot, no matter what the manager shows.
    #[arg(long, default_value = "false")]
    susfs: bool,

    /// [Developer only] Block a kernel module from loading at boot by name, e.g.
    /// `oplus_secure_guard`. Comma-separated and/or repeated. Omitting clears it.
    /// Blocked modules fail to load with EPERM; blocking one that first stage
    /// init loads (modules.load / modules.load.recovery) or that others depend
    /// on can bootloop the device. You are on your own.
    #[arg(long = "block-module", value_name = "NAME", value_delimiter = ',', value_parser = parse_block_module)]
    block_module: Vec<String>,
}

/// Max length of the `block_modules=` value. The kernel copies it into a
/// 256-byte buffer, leaving 255 bytes for the value; anything longer is
/// silently truncated there, so reject it on the host instead.
const MAX_BLOCK_MODULES_LEN: usize = 255;

// Merge by feature identity, not the entire force_feature line. The generated
// current entries override aliases in inherited entries without dropping siblings.
fn merge_forced_features(inherited: &[String], config: &mut Vec<String>) {
    let mut merged: Vec<(String, String)> = Vec::new();
    for line in inherited.iter().chain(config.iter()) {
        let Some(list) = line.strip_prefix("force_feature=") else {
            continue;
        };
        for entry in list.split(',') {
            let Some((name, value)) = entry.split_once(':') else {
                continue;
            };
            let canonical = FeatureId::ALL
                .iter()
                .find(|id| id.name() == name || name.parse::<u32>().ok() == Some(**id as u32))
                .map_or(name, |id| id.name());
            if let Some(existing) = merged.iter_mut().find(|(id, _)| id == canonical) {
                value.clone_into(&mut existing.1);
            } else {
                merged.push((canonical.to_owned(), value.to_owned()));
            }
        }
    }
    config.retain(|line| !line.starts_with("force_feature="));
    if !merged.is_empty() {
        let values = merged
            .iter()
            .map(|(id, value)| format!("{id}:{value}"))
            .collect::<Vec<_>>();
        config.push(format!("force_feature={}", values.join(",")));
    }
}

impl CsuConfigArgs {
    /// Validate options whose full value is only known after joining. Call
    /// before `apply` so the user gets an error instead of the kernel silently
    /// truncating an over-long list (which would leave some modules unblocked).
    pub fn validate(&self) -> Result<()> {
        if !self.block_module.is_empty() {
            let len = self.block_module.join(",").len();
            ensure!(
                len <= MAX_BLOCK_MODULES_LEN,
                "block-module list is too long ({len} bytes, max {MAX_BLOCK_MODULES_LEN}); block fewer modules"
            );
        }
        Ok(())
    }

    /// An unchecked UI option is not permission to silently erase an inherited
    /// original-kernel feature during migration. Explicit enabling/list options
    /// override, otherwise preserve the old feature's value.
    pub fn apply_migration(&self, config: &mut Vec<String>) {
        let inherited_forced = config
            .iter()
            .filter(|value| value.starts_with("force_feature="))
            .cloned()
            .collect::<Vec<_>>();
        let mut keep = Vec::new();
        for value in config.iter() {
            let preserve = (value.starts_with("norc=") && !self.no_custom_rc)
                || (value.starts_with("allow_shell=") && !self.allow_shell)
                || (value.starts_with("preinit=") && !self.no_preinit)
                || (value.starts_with("block_modules=") && self.block_module.is_empty());
            if preserve {
                keep.push(value.clone());
            }
        }
        self.apply(config);
        merge_forced_features(&inherited_forced, config);
        for old in keep {
            let key = old.split_once('=').map_or("", |x| x.0);
            config.retain(|v| !v.starts_with(&format!("{key}=")));
            config.push(old);
        }
    }
    /// Set the full state of these options in `config`, other entries are kept.
    pub fn apply(&self, config: &mut Vec<String>) {
        set_config_flag(config, "no custom rc", "norc=1", self.no_custom_rc);
        set_config_flag(config, "allow shell", "allow_shell=1", self.allow_shell);
        set_config_flag(config, "no preinit", "preinit=0", self.no_preinit);

        // `--hide-boot-state` is the same knob as `--force-feature
        // boot_state_spoof=1`, spelled the way it appears in the UI. An explicit
        // `--force-feature` wins, so the two never fight over the same entry.
        let mut forced: Vec<(FeatureId, u64)> = self.force_feature.clone();
        if self.hide_boot_state
            && !forced
                .iter()
                .any(|(id, _)| *id == FeatureId::BootStateSpoof)
        {
            forced.push((FeatureId::BootStateSpoof, 1));
        }
        // The mask rides in a second entry rather than in the same value: the kernel reads
        // boot_state_spoof as on/off, and a combined value would make an older kernel refuse
        // the whole force_feature list. Unknown ids are skipped there by design.
        if self.spoof_mask != 0 && !forced.iter().any(|(id, _)| *id == FeatureId::SpoofMask) {
            forced.push((
                FeatureId::SpoofMask,
                u64::from(self.spoof_mask & crate::spoof::ALL),
            ));
        }
        if self.susfs && !forced.iter().any(|(id, _)| *id == FeatureId::Susfs) {
            forced.push((FeatureId::Susfs, 1));
        }

        config.retain(|v| !v.starts_with("force_feature="));
        if !forced.is_empty() {
            let mut entries = Vec::with_capacity(forced.len());
            for (feature_id, value) in &forced {
                println!("- Forcing feature {} to {value}", feature_id.name());
                entries.push(format!("{}:{value}", feature_id.name()));
            }
            config.push(format!("force_feature={}", entries.join(",")));
        }

        config.retain(|v| !v.starts_with("block_modules="));
        if !self.block_module.is_empty() {
            let list = self.block_module.join(",");
            println!("- Blocking modules: {list}");
            config.push(format!("block_modules={list}"));
        }
    }
}

/// Validate a single module name for the `--block-module` option. The kernel
/// `block_modules` buffer holds 255 bytes, so keep names well within that.
fn parse_block_module(s: &str) -> Result<String> {
    ensure!(!s.is_empty(), "module name must not be empty");
    ensure!(
        s.len() <= 64,
        "module name '{s}' is too long (max 64 bytes)"
    );
    ensure!(
        s.bytes().all(|ch| ch.is_ascii_alphanumeric() || ch == b'_'),
        "invalid module name '{s}': only letters, digits and '_' are allowed"
    );
    Ok(s.to_owned())
}

fn set_config_flag(config: &mut Vec<String>, name: &str, value: &str, add: bool) {
    let has_value = config.iter().any(|v| v == value);

    if add {
        println!("- Adding {name} config");
        if !has_value {
            config.push(value.to_owned());
        }
    } else if has_value {
        println!("- Removing {name} config");
        config.retain(|v| v != value);
    }
}

pub(crate) fn parse_force_feature(s: &str) -> Result<(FeatureId, u64)> {
    let (name, value) = s
        .split_once('=')
        .context("expected FEATURE=VALUE, e.g. su_compat=0")?;
    let value = value
        .parse()
        .with_context(|| format!("invalid value for feature {name}: {value}"))?;
    Ok((parse_feature_id(name)?, value))
}

pub fn patch(args: BootPatchArgs) -> Result<()> {
    let inner = move || {
        let BootPatchArgs {
            boot: image,
            init,
            kernel,
            module: kmod,
            out,
            kmi,
            out_name,
            cmdline,
            config,
            enable_adbd,
            adb_debug_prop,
            no_install,
            #[cfg(target_os = "android")]
            ota,
            #[cfg(target_os = "android")]
            flash,
            #[cfg(target_os = "android")]
            backup,
            #[cfg(target_os = "android")]
            partition,
            #[cfg(target_os = "android")]
            expected_slot,
            #[cfg(not(target_os = "android"))]
            arch,
            ramdisk,
        } = args;

        println!(include_str!("banner"));

        #[cfg(target_os = "android")]
        let patch_file = image.is_some();
        #[cfg(target_os = "android")]
        if flash && !patch_file {
            // The legacy selector falls back to boot for an unrecognised override. A typo
            // in a write request must never be silently converted into a different target.
            validate_direct_partition_override(partition.as_deref())?;
        }

        #[cfg(target_os = "android")]
        if !patch_file {
            ensure_gki_kernel()?;
        }

        let is_replace_kernel = kernel.is_some();

        if ramdisk && is_replace_kernel {
            bail!("incompatiable option: --ramdisk and --kernel")
        }

        #[cfg(target_os = "android")]
        if ramdisk && flash {
            bail!("incompatiable option: --ramdisk and --flash")
        }

        if is_replace_kernel {
            ensure!(
                init.is_none() && kmod.is_none(),
                "init and module must not be specified."
            );
        }

        // None means --no-install: preserve the marker for the existing LKM.
        let bundled_lkm = (!no_install).then_some(kmod.is_none());

        let explicit_kmi = kmi.is_some();
        let kmi = kmi.map_or_else(
            || -> Result<_> {
                if kmod.is_some() || (no_install && image.is_some()) {
                    return Ok(String::new());
                }
                #[cfg(target_os = "android")]
                if ota {
                    let (slot_suffix, _) = slot_layout(true)?;
                    println!("- Trying to auto detect KMI version from boot");
                    return parse_kmi_from_boot(Path::new(&format!(
                        "/dev/block/by-name/boot{slot_suffix}"
                    )));
                }
                #[cfg(target_os = "android")]
                match get_current_kmi() {
                    Ok(value) => {
                        return Ok(value);
                    }
                    Err(e) => {
                        println!("- {e}");
                    }
                }
                Ok(if ramdisk {
                    bail!("please specify kmi manually")
                } else if let Some(image_path) = &image {
                    println!(
                        "- Trying to auto detect KMI version for {}",
                        image_path.display()
                    );
                    parse_kmi_from_boot(image_path)?
                } else if let Some(kernel_path) = &kernel {
                    println!(
                        "- Trying to auto detect KMI version for {}",
                        kernel_path.display()
                    );
                    parse_kmi_from_kernel(kernel_path)?
                } else {
                    String::new()
                })
            },
            Ok,
        )?;

        let boot_image_file = if let Some(image) = image {
            ensure!(image.exists(), "boot image not found");
            std::fs::canonicalize(image)?
        } else {
            #[cfg(target_os = "android")]
            {
                auto_boot_partition_path(ota, is_replace_kernel, partition.as_deref())?
            }
            #[cfg(not(target_os = "android"))]
            {
                bail!("Please specify a boot image");
            }
        };

        #[cfg(target_os = "android")]
        println!("- Bootdevice: {}", boot_image_file.display());

        // Do not deploy live binaries while inspecting or exporting an image. The flash
        // branch below performs the checked userspace installation before a partition write.

        println!("- Preparing assets");
        println!("- Unpacking boot image");
        let boot_image_data = map_file(&boot_image_file)?;
        let boot_image = if ramdisk {
            BootImage::parse_raw_ramdisk(&boot_image_data)?
        } else {
            BootImage::parse(&boot_image_data)?
        };
        enforce_bootimage_version(&boot_image)?;

        let mut patcher = BootImagePatchOption::new(&boot_image);

        if let Some(cmdline_value) = &cmdline {
            patcher.override_cmdline(cmdline_value.as_bytes());
            println!("- Set cmdline to: {cmdline_value}");
        }

        if let Some(kernel_path) = kernel {
            println!("- Adding Kernel");
            let kernel_data = map_file(&kernel_path)?;
            patcher.replace_kernel(Box::new(Cursor::new(kernel_data)), false);
        }

        let module_source = if no_install {
            "ramdisk:claudsu.ko".to_owned()
        } else if let Some(path) = kmod.as_ref() {
            format!("file:{}", path.display())
        } else {
            format!("{kmi}_claudsu.ko")
        };
        let claudsu_ko: Box<dyn AsRef<[u8]>> = if no_install {
            Box::new(Vec::<u8>::new())
        } else if let Some(kmod_path) = kmod {
            let data = map_file(&kmod_path)?;
            assets::validate_module(&data)?;
            Box::new(data)
        } else {
            #[cfg(target_os = "android")]
            {
                println!("- KMI: {kmi}");
                let name = format!("{kmi}_claudsu.ko");
                assets::get_asset(&name).with_context(|| format!("Failed to load {name}"))?
            }
            #[cfg(not(target_os = "android"))]
            {
                println!("- KMI: {kmi}");
                println!("- Arch: {arch}");
                let name = format!("{arch}/{kmi}_claudsu.ko");
                assets::get_asset(&name).with_context(|| format!("Failed to load {name}"))?
            }
        };

        let csu_init: Box<dyn AsRef<[u8]>> = if no_install {
            Box::new(Vec::<u8>::new())
        } else if let Some(init_path) = init {
            Box::new(map_file(&init_path)?)
        } else {
            #[cfg(not(target_os = "android"))]
            {
                assets::get_asset(&format!("{arch}/csuinit")).context("Failed to load csuinit")?
            }
            #[cfg(target_os = "android")]
            {
                assets::get_asset("csuinit").context("Failed to load csuinit")?
            }
        };

        let (mut cpio, vendor_ramdisk_idx) = if let Some(ramdisk_image) =
            boot_image.get_blocks().get_ramdisk()
        {
            extract_ramdisk(ramdisk_image)?
        } else {
            #[cfg(target_os = "android")]
            if flash {
                bail!(
                    "[preflight/ramdisk] {} contains no ramdisk; refusing to flash. No partition was written.",
                    boot_image_file.display()
                );
            }
            println!(
                "- Input has no ramdisk; creating one for file output only (not verified as a boot target)"
            );
            (Cpio::new(), None)
        };

        let origin = claudsu_boot_compat::detect(&cpio)?;
        ensure!(
            !no_install || origin == claudsu_boot_compat::Origin::ClaudSu,
            "--no-install requires an existing LumiSU boot chain; cannot partially convert KernelSU"
        );
        let mut csu_config = claudsu_boot_compat::inherited_config(&cpio, origin)?;
        // Validate inherited options before apply() can override anything.
        let module_bytes = if no_install {
            cpio.entry_by_name("claudsu.ko")
                .and_then(CpioEntry::data)
                .context("missing installed module")?
        } else {
            claudsu_ko.as_ref().as_ref()
        };
        let certified_module_kmi = assets::validated_module_kmi(module_bytes)?;
        let magic = csuinit::module_vermagic(module_bytes)
            .with_context(|| format!("[preflight/module] invalid metadata in {module_source}"))?;
        println!(
            "- Module: {module_source}; bytes={}; vermagic={magic}",
            module_bytes.len()
        );
        let supported = csuinit::module_parameters(module_bytes)?;
        claudsu_boot_compat::validate_parameters(&csu_config, &supported)?;
        let machine = csuinit::module_machine(module_bytes)?;
        if !no_install {
            println!("- Existing boot chain: {origin:?}");
            // Retain Android's init.real. Never save the old root wrapper over it.
            claudsu_boot_compat::prepare(&mut cpio, machine)?;
            cpio.add("init", CpioEntry::regular(0o755, csu_init))?;
            cpio.add("claudsu.ko", CpioEntry::regular(0o755, claudsu_ko))?;
            claudsu_boot_compat::write_contract(&mut cpio, assets::BUILD_FINGERPRINT)?;
            #[cfg(target_os = "android")]
            if flash || backup {
                // Mandatory for direct installation; failure aborts BEFORE writes.
                do_backup(&mut cpio, &boot_image_file)
                    .context("boot backup is required before direct install")?;
            }
        }
        config.validate()?;
        if origin == claudsu_boot_compat::Origin::KernelSu {
            config.apply_migration(&mut csu_config);
        } else {
            config.apply(&mut csu_config);
        }
        if let Some(bundled) = bundled_lkm {
            set_config_flag(&mut csu_config, "bundled LKM", "bundled=1", bundled);
        }

        claudsu_boot_compat::validate_parameters(&csu_config, &supported)?;
        let susfs_requested = crate::susfs::requested_in_config(&csu_config);
        if susfs_requested && !kmi.is_empty() {
            crate::susfs::require_patch_support(&kmi, machine)?;
            println!(
                "- [preflight/susfs] bundled loader/module available for selected {kmi}; runtime load is verified after reboot"
            );
        }
        if csu_config.is_empty() {
            cpio.rm("csu_config", false);
        } else {
            let data = csu_config.join(" ").into_bytes();
            cpio.add("csu_config", CpioEntry::regular(0o644, Box::new(data)))?;
        }

        // remove legacy config file
        cpio.rm("allow_shell", false);

        if enable_adbd || adb_debug_prop.is_some() {
            println!("- Adding adb_debug props");
            cpio.add(
                "force_debuggable",
                CpioEntry::regular(0o644, Box::new(Vec::<u8>::new())),
            )?;

            let mut prop = Vec::<u8>::new();
            if enable_adbd {
                println!("- Adding props to enable adbd");
                prop.extend_from_slice(
                    b"ro.debuggable=1\nro.force.debuggable=1\nro.adb.secure=0\n",
                );
            }
            if let Some(extra) = adb_debug_prop {
                println!("- Adding custom props");
                prop.extend_from_slice(extra.as_bytes());
            }
            cpio.add("adb_debug.prop", CpioEntry::regular(0o644, Box::new(prop)))?;
        } else {
            if cpio.exists("force_debuggable") {
                println!("- Removing /force_debuggable");
                cpio.rm("force_debuggable", false);
            }
            if cpio.exists("adb_debug.prop") {
                println!("- Removing /adb_debug.prop");
                cpio.rm("adb_debug.prop", false);
            }
        }

        claudsu_boot_compat::validate(&cpio, assets::BUILD_FINGERPRINT, machine)?;
        let mut new_cpio = Vec::<u8>::new();
        cpio.dump(&mut new_cpio)?;
        let serialized = Cpio::load_from_data(&new_cpio)?;
        claudsu_boot_compat::validate(&serialized, assets::BUILD_FINGERPRINT, machine)?;

        if let Some(idx) = vendor_ramdisk_idx {
            patcher.replace_vendor_ramdisk(idx, Box::new(Cursor::new(new_cpio)), false);
        } else {
            patcher.replace_ramdisk(Box::new(Cursor::new(new_cpio)), false);
        }

        println!("- Repacking boot image");
        let mut new_boot_buf = Cursor::new(Vec::<u8>::with_capacity(boot_image.get_size()));
        patcher.patch(&mut new_boot_buf)?;
        let new_boot_bytes = new_boot_buf.into_inner();

        // Check the FINAL image even for exports and custom certified LKMs. The
        // certified identity includes the Android KMI absent from many vermagics.
        let mut image_kmi = None;
        if !ramdisk {
            let checked = BootImage::parse(&new_boot_bytes)?;
            if let Some(kernel) = checked.get_blocks().get_kernel() {
                let mut data = Vec::new();
                kernel.dump(&mut data, false)?;
                let target_kmi = parse_kmi(&data).context(
                    "[preflight/kmi] cannot determine image kernel KMI; nothing written",
                )?;
                let final_ramdisk = checked
                    .get_blocks()
                    .get_ramdisk()
                    .context("[preflight/module] final image has no ramdisk; nothing written")?;
                let (final_cpio, _) = extract_ramdisk(final_ramdisk)?;
                let final_module = final_cpio
                    .entry_by_name("claudsu.ko")
                    .and_then(CpioEntry::data)
                    .context("[preflight/module] final image has no module; nothing written")?;
                let final_kmi = assets::validated_module_kmi(final_module)?;
                require_certified_module_kmi(final_kmi, &target_kmi)?;
                if susfs_requested {
                    crate::susfs::require_patch_support(&target_kmi, machine)?;
                }
                image_kmi = Some(target_kmi);
            }
        }
        if susfs_requested && image_kmi.is_none() {
            #[cfg(target_os = "android")]
            let check_companion = flash && !patch_file;
            #[cfg(not(target_os = "android"))]
            let check_companion = false;
            if !check_companion {
                ensure!(
                    explicit_kmi,
                    "[preflight/susfs] kernel-less file needs an explicit --kmi; nothing written"
                );
                require_certified_module_kmi(certified_module_kmi, &kmi)?;
                crate::susfs::require_patch_support(&kmi, machine).context(
                    "[preflight/susfs] kernel-less file needs a supported --kmi selection",
                )?;
            }
        }

        // Free the source mmap so the boot partition is no longer mapped read-only,
        // otherwise some kernels reject the subsequent write.
        drop(boot_image);
        drop(boot_image_data);

        #[cfg(target_os = "android")]
        if flash {
            // Ensure the *repacked image*, boot loader, module and config form
            // the exact same contract before any partition can be opened RW.
            let checked_image = BootImage::parse(&new_boot_bytes)?;
            let ramdisk = checked_image
                .get_blocks()
                .get_ramdisk()
                .context("missing repacked ramdisk")?;
            let (checked_cpio, _) = extract_ramdisk(ramdisk)?;
            claudsu_boot_compat::validate(&checked_cpio, assets::BUILD_FINGERPRINT, machine)?;
            // Verify the module extracted from the FINAL image, not just the KMI in its filename.
            let final_module = checked_cpio
                .entry_by_name("claudsu.ko")
                .and_then(CpioEntry::data)
                .context("[preflight/module] final ramdisk has no claudsu.ko; nothing flashed")?;
            let final_magic = csuinit::module_vermagic(final_module)
                .context("[preflight/vermagic] final module metadata")?;
            let uname = rustix::system::uname();
            let running = uname
                .release()
                .to_str()
                .context("[preflight/vermagic] unreadable uname release")?;
            let slot = if patch_file {
                None
            } else {
                Some(get_slot_suffix(ota)?)
            };
            if let Some(s) = slot {
                use std::os::unix::fs::FileTypeExt;
                if let Some(expected) = expected_slot.as_deref() {
                    let observed = if s.is_empty() { "single" } else { s };
                    ensure!(
                        expected == observed,
                        "[preflight/slot] selected {expected:?}, observed {observed:?}; nothing flashed"
                    );
                }
                ensure!(
                    ["boot", "init_boot", "vendor_boot"].iter().any(|name| {
                        boot_image_file == PathBuf::from(format!("/dev/block/by-name/{name}{s}"))
                    }),
                    "[preflight/partition] unexpected target {} for slot {s:?}; nothing flashed",
                    boot_image_file.display()
                );
                ensure!(
                    std::fs::metadata(&boot_image_file)?
                        .file_type()
                        .is_block_device(),
                    "[preflight/partition] {} is not a block device; nothing flashed",
                    boot_image_file.display()
                );
            }
            let (target_release, release_source) = if checked_image
                .get_blocks()
                .get_kernel()
                .is_some()
            {
                (
                    boot_kernel_release(&checked_image)?,
                    boot_image_file.clone(),
                )
            } else {
                // init_boot/vendor_boot do not contain the kernel. Use boot of the SAME slot,
                // never uname of the running slot in place of an inactive or unknown target.
                let s = slot.context("[preflight/vermagic] file has no kernel and no verified companion slot; nothing flashed")?;
                let companion = PathBuf::from(format!("/dev/block/by-name/boot{s}"));
                let data = map_file(&companion).with_context(|| {
                    format!("[preflight/vermagic] cannot read {}", companion.display())
                })?;
                let boot = BootImage::parse(&data)
                    .context("[preflight/vermagic] invalid companion boot image")?;
                (boot_kernel_release(&boot)?, companion)
            };
            println!(
                "- [preflight] target={} kernel_source={} running_release={} target_release={} module={} bytes={} vermagic={}",
                boot_image_file.display(),
                release_source.display(),
                running,
                target_release,
                module_source,
                final_module.len(),
                final_magic
            );
            require_module_kmi(final_magic, &target_release)?;
            if susfs_requested {
                let target_kmi = crate::susfs::kmi_from_release(&target_release)
                    .context("[preflight/susfs] unsupported destination kernel; nothing flashed")?;
                require_certified_module_kmi(
                    assets::validated_module_kmi(final_module)?,
                    target_kmi,
                )?;
                crate::susfs::require_patch_support(target_kmi, machine)?;
            }
            if !patch_file && !ota && !is_replace_kernel {
                require_module_kmi(final_magic, running)?;
            }
            println!("- Installing matching userspace before partition write");
            crate::utils::install(None, None)
                .context("userspace preparation failed; boot partition was NOT written")?;
            let ota_plan = if ota {
                let suffix = slot.context("[pre-write/ota] no verified destination slot")?;
                Some(OtaPlan::preflight(suffix, &mut checked_bootctl).context(
                    "[pre-write/ota] boot control preflight failed; no partition written",
                )?)
            } else {
                None
            };
            println!("- Flashing new boot image");
            let bootdevice = boot_image_file.display().to_string();
            flash_partition(&bootdevice, &new_boot_bytes)?;
            if let Some(plan) = ota_plan {
                post_ota(plan).with_context(|| format!(
                    "[post-write/ota] {bootdevice}: image write and sync completed, but the OTA handoff failed. Do not reboot."
                ))?;
            }
        }

        #[cfg(target_os = "android")]
        let should_write_output = patch_file || !flash || out_name.is_some() || out.is_some();
        #[cfg(not(target_os = "android"))]
        let should_write_output = true;

        if should_write_output {
            let output_image = resolve_output_path(out, out_name, || {
                let now = chrono::Utc::now();
                format!("claudsu_patched_{}.img", now.format("%Y%m%d_%H%M%S"))
            })?;
            std::fs::write(&output_image, &new_boot_bytes).context("write out new boot failed")?;
            println!("- Output file is written to");
            println!("- {}", output_image.display().to_string().trim_matches('"'));
        }

        println!("- Done!");
        Ok(())
    };

    let result = inner();
    if let Err(ref e) = result {
        println!("- Patch Error: {e}");
    }
    result
}

#[derive(clap::Args, Debug)]
pub struct BootRestoreArgs {
    /// boot image path, if not specified, will try to find the boot image automatically
    #[arg(short, long)]
    pub boot: Option<PathBuf>,

    /// Flash it to boot partition after restore
    #[cfg(target_os = "android")]
    #[arg(short, long, default_value = "false")]
    pub flash: bool,

    /// Output path. If not specified, will use current directory.
    /// If specified, the boot image will be written to the directory
    /// even if --flash is specified.
    #[cfg(target_os = "android")]
    #[arg(short, long, default_value = None)]
    pub out: Option<PathBuf>,

    /// Output path. If not specified, will use current directory.
    #[cfg(not(target_os = "android"))]
    #[arg(short, long, default_value = None)]
    pub out: Option<PathBuf>,

    /// File name of the output. If specified, the boot image will be
    /// written to the output directory even if --flash is specified.
    #[cfg(target_os = "android")]
    #[arg(long, default_value = None)]
    pub out_name: Option<String>,

    /// File name of the output.
    #[cfg(not(target_os = "android"))]
    #[arg(long, default_value = None)]
    pub out_name: Option<String>,
}

/// Interpret `--out`.
///
/// The option used to mean "output *directory*" only: the path was always
/// joined with the file name, so `-o out.img` tried to write into a file named
/// `out.img/` and failed with `write out new boot failed`. Accept both shapes:
///
/// * an existing directory, or a path without an extension → directory
///   (created if missing), file name from `--out-name` or the default;
/// * a path with an extension → the output file itself.
fn resolve_output_path(
    out: Option<PathBuf>,
    out_name: Option<String>,
    default_name: impl FnOnce() -> String,
) -> Result<PathBuf> {
    let Some(path) = out else {
        return Ok(std::env::current_dir()?.join(default_name()));
    };

    if path.is_dir() {
        let name = out_name.unwrap_or_else(default_name);
        return Ok(path.join(name));
    }

    if path.extension().is_some() {
        // Looks like a file. An explicit --out-name still wins for the name,
        // but then the directory has to be the parent.
        let file = match out_name {
            Some(name) => path.with_file_name(name),
            None => path,
        };
        // `fs::write` does not create missing parents, and failing here would look
        // exactly like the old bug to the caller.
        if let Some(parent) = file.parent()
            && !parent.as_os_str().is_empty()
            && !parent.exists()
        {
            std::fs::create_dir_all(parent)
                .with_context(|| format!("cannot create output directory {}", parent.display()))?;
        }
        return Ok(file);
    }

    std::fs::create_dir_all(&path)
        .with_context(|| format!("cannot create output directory {}", path.display()))?;
    let name = out_name.unwrap_or_else(default_name);
    Ok(path.join(name))
}

pub fn restore(args: BootRestoreArgs) -> Result<()> {
    let BootRestoreArgs {
        boot: image,
        out_name,
        out,
        #[cfg(target_os = "android")]
        flash,
    } = args;

    #[cfg(target_os = "android")]
    let image_supplied = image.is_some();

    let boot_image_file = if let Some(image) = image {
        ensure!(image.exists(), "boot image not found");
        std::fs::canonicalize(image)?
    } else {
        #[cfg(target_os = "android")]
        {
            auto_boot_partition_path(false, false, None)?
        }
        #[cfg(not(target_os = "android"))]
        {
            bail!("Please specify a boot image");
        }
    };

    #[cfg(target_os = "android")]
    println!("- Bootdevice: {}", boot_image_file.display());

    println!("- Unpacking boot image");
    let bootimage_data = map_file(&boot_image_file)?;
    let boot_image = BootImage::parse(&bootimage_data)?;
    enforce_bootimage_version(&boot_image)?;

    let (mut cpio, vendor_ramdisk_idx) =
        if let Some(ramdisk_image) = boot_image.get_blocks().get_ramdisk() {
            extract_ramdisk(ramdisk_image)?
        } else {
            bail!("No compatible ramdisk found.")
        };

    ensure!(
        cpio.exists("claudsu.ko"),
        "boot image is not patched by LumiSU"
    );

    #[cfg(target_os = "android")]
    let mut stock_boot: Option<PathBuf> = None;

    #[cfg(target_os = "android")]
    if let Some(backup_file) = cpio.entry_by_name(BACKUP_FILENAME) {
        let sha = String::from_utf8(backup_file.data().unwrap_or_default().to_vec())?;
        let sha = sha.trim();
        let backup_path =
            PathBuf::from(CSU_BACKUP_DIR).join(format!("{CSU_BACKUP_FILE_PREFIX}{sha}"));
        if backup_path.is_file() {
            println!("- Using backup file {}", backup_path.display());
            stock_boot = Some(backup_path);
        } else {
            println!("- Warning: no backup {} found!", backup_path.display());
        }
        if let Err(e) = clean_backup(sha) {
            println!("- Warning: Cleanup backup image failed: {e}");
        }
    } else {
        println!("- Backup info is absent!");
    }

    #[cfg(target_os = "android")]
    let mut stock_source: Option<PathBuf> = None;

    let new_boot_bytes: Vec<u8> = {
        #[cfg(target_os = "android")]
        {
            if let Some(stock_path) = stock_boot {
                let bytes = std::fs::read(&stock_path)
                    .with_context(|| format!("read stock boot {}", stock_path.display()))?;
                stock_source = Some(stock_path);
                bytes
            } else {
                rebuild_without_csu(&boot_image, &mut cpio, vendor_ramdisk_idx)?
            }
        }
        #[cfg(not(target_os = "android"))]
        {
            rebuild_without_csu(&boot_image, &mut cpio, vendor_ramdisk_idx)?
        }
    };

    drop(boot_image);
    drop(bootimage_data);

    #[cfg(target_os = "android")]
    if flash {
        if let Some(ref source) = stock_source {
            println!("- Flashing new boot image from {}", source.display());
        } else {
            println!("- Flashing new boot image");
        }
        let bootdevice = boot_image_file.display().to_string();
        flash_partition(&bootdevice, &new_boot_bytes)?;
    }

    #[cfg(target_os = "android")]
    let should_write_output = image_supplied || !flash || out_name.is_some() || out.is_some();
    #[cfg(not(target_os = "android"))]
    let should_write_output = true;

    if should_write_output {
        let output_image = resolve_output_path(out, out_name, || {
            let now = chrono::Utc::now();
            format!("claudsu_restore_{}.img", now.format("%Y%m%d_%H%M%S"))
        })?;
        std::fs::write(&output_image, &new_boot_bytes).context("copy out new boot failed")?;
        println!("- Output file is written to");
        println!("- {}", output_image.display().to_string().trim_matches('"'));
    }

    println!("- Done!");
    Ok(())
}

fn rebuild_without_csu(
    boot_image: &BootImage<'_>,
    cpio: &mut Cpio,
    vendor_ramdisk_idx: Option<usize>,
) -> Result<Vec<u8>> {
    println!("- Removing LumiSU from boot image");
    let module = cpio
        .entry_by_name("claudsu.ko")
        .and_then(CpioEntry::data)
        .context("missing module")?;
    let machine = csuinit::module_machine(module)?;
    claudsu_boot_compat::remove(cpio, machine)?;

    let mut new_cpio = Vec::<u8>::new();
    cpio.dump(&mut new_cpio)?;

    println!("- Repacking boot image");
    let mut patcher = BootImagePatchOption::new(boot_image);
    if let Some(idx) = vendor_ramdisk_idx {
        patcher.replace_vendor_ramdisk(idx, Box::new(Cursor::new(new_cpio)), false);
    } else {
        patcher.replace_ramdisk(Box::new(Cursor::new(new_cpio)), false);
    }

    let mut buf = Cursor::new(Vec::<u8>::with_capacity(boot_image.get_size()));
    patcher.patch(&mut buf)?;
    Ok(buf.into_inner())
}

#[cfg(test)]
mod write_phase_tests {
    use super::write_and_sync_target;
    use std::io::{self, Write};

    #[derive(Default)]
    struct FailsAfterPrefix(Vec<u8>);

    impl Write for FailsAfterPrefix {
        fn write(&mut self, bytes: &[u8]) -> io::Result<usize> {
            if !self.0.is_empty() {
                return Err(io::Error::new(
                    io::ErrorKind::BrokenPipe,
                    "injected write error",
                ));
            }
            let n = bytes.len().min(2);
            self.0.extend_from_slice(&bytes[..n]);
            Ok(n)
        }
        fn flush(&mut self) -> io::Result<()> {
            Ok(())
        }
    }

    #[test]
    fn partial_write_reports_data_and_skips_sync() {
        let mut target = FailsAfterPrefix::default();
        let err = write_and_sync_target("fixture", &mut target, b"abcde", |_| {
            panic!("sync must not run after a write failure")
        })
        .unwrap_err();
        assert_eq!(target.0.as_slice(), b"ab");
        assert!(err.to_string().starts_with("[write/data] fixture:"));
        assert!(format!("{err:#}").contains("injected write error"));
    }

    #[test]
    fn sync_failure_reports_uncertain_persistence_and_keeps_cause() {
        let mut target = Vec::new();
        let err = write_and_sync_target("fixture", &mut target, b"abcde", |bytes| {
            assert_eq!(bytes.as_slice(), b"abcde");
            Err(io::Error::new(
                io::ErrorKind::BrokenPipe,
                "injected sync error",
            ))
        })
        .unwrap_err();
        assert!(err.to_string().starts_with("[write/sync] fixture:"));
        assert!(format!("{err:#}").contains("injected sync error"));
    }

    #[test]
    fn successful_write_waits_for_sync() {
        let mut target = Vec::new();
        let mut synced = false;
        write_and_sync_target("fixture", &mut target, b"abcde", |bytes| {
            assert_eq!(bytes.as_slice(), b"abcde");
            synced = true;
            Ok(())
        })
        .unwrap();
        assert!(synced);
    }
}

#[cfg(test)]
mod direct_install_preflight_tests {
    use super::{
        KernelReleaseScan, OtaPlan, require_module_kmi, select_layout_partition,
        validate_direct_partition_override, verified_flash_slot,
    };

    #[test]
    fn partition_choice_uses_only_the_target_layout() {
        assert_eq!(
            select_layout_partition(&["boot"], false, None).unwrap(),
            "boot"
        );
        assert_eq!(
            select_layout_partition(&["boot", "init_boot"], false, None).unwrap(),
            "init_boot"
        );
        assert!(select_layout_partition(&["boot"], false, Some("init_boot")).is_err());
        assert!(select_layout_partition(&[], false, None).is_err());
        assert!(select_layout_partition(&["boot", "init_boot"], true, Some("init_boot")).is_err());
    }

    // Only the injected function is called. No bootctl executable, file or device is opened.
    fn replay(
        steps: &[(&[&str], Option<&str>)],
        apply: impl FnOnce(&mut dyn FnMut(&[&str]) -> anyhow::Result<String>) -> anyhow::Result<()>,
    ) -> anyhow::Result<()> {
        let mut steps = steps.iter();
        let mut run = |args: &[&str]| {
            let (expected, reply) = steps.next().expect("unexpected bootctl invocation");
            assert_eq!(args, *expected);
            reply
                .map(str::to_owned)
                .ok_or_else(|| anyhow::anyhow!("fixture: nonzero exit"))
        };
        let result = apply(&mut run);
        assert!(steps.next().is_none(), "missing bootctl invocation");
        result
    }

    #[test]
    fn ota_preflight_never_sets_a_slot_and_rejects_an_unreadable_hal() {
        let preflight = |run: &mut dyn FnMut(&[&str]) -> anyhow::Result<String>| {
            OtaPlan::preflight("_b", &mut |args| run(args)).map(|_| ())
        };
        assert!(replay(&[(&["hal-info"], None)], preflight).is_err());
        assert!(
            replay(
                &[
                    (&["hal-info"], Some("ok")),
                    (&["get-number-slots"], Some("2")),
                    (&["get-current-slot"], Some("garbage"))
                ],
                preflight
            )
            .is_err()
        );
        assert!(
            replay(
                &[
                    (&["hal-info"], Some("ok")),
                    (&["get-number-slots"], Some("2")),
                    (&["get-current-slot"], Some("1"))
                ],
                preflight
            )
            .is_err()
        );
        assert!(
            replay(
                &[
                    (&["hal-info"], Some("ok")),
                    (&["get-number-slots"], Some("2")),
                    (&["get-current-slot"], Some("0")),
                    (&["get-active-boot-slot"], None)
                ],
                preflight
            )
            .is_err()
        );
    }

    #[test]
    fn ota_requires_setter_success_and_exact_next_slot_readback() {
        for (suffix, current, target) in [("_b", "0", "1"), ("_a", "1", "0")] {
            for (setter, readback, success) in [
                (None, None, false),
                (Some(""), None, false),
                (Some(""), Some(current), false),
                (Some(""), Some(target), true),
            ] {
                let set_args = ["set-active-boot-slot", target];
                let mut steps: Vec<(&[&str], Option<&str>)> = vec![
                    (&["hal-info"], Some("ok")),
                    (&["get-number-slots"], Some("2")),
                    (&["get-current-slot"], Some(current)),
                    (&["get-active-boot-slot"], Some(current)),
                    (&["get-current-slot"], Some(current)),
                    (&set_args, setter),
                ];
                if setter.is_some() {
                    steps.push((&["get-active-boot-slot"], readback));
                }
                let result = replay(&steps, |run| {
                    let plan = OtaPlan::preflight(suffix, &mut |args| run(args))?;
                    plan.activate(&mut |args| run(args))
                });
                assert_eq!(result.is_ok(), success, "{suffix} {setter:?} {readback:?}");
            }
        }
    }
    use std::io::Write;

    #[test]
    fn a_typo_must_not_select_boot() {
        assert!(validate_direct_partition_override(None).is_ok());
        assert!(validate_direct_partition_override(Some("init_boot")).is_ok());
        for name in [
            "",
            "int_boot",
            "boot_b",
            "../boot",
            "/dev/block/by-name/boot",
        ] {
            assert!(
                validate_direct_partition_override(Some(name)).is_err(),
                "{name:?}"
            );
        }
    }

    #[test]
    fn ota_requires_a_proven_active_slot() {
        assert_eq!(verified_flash_slot("_a", true, false).unwrap(), "_b");
        assert_eq!(verified_flash_slot("_b", true, false).unwrap(), "_a");
        assert_eq!(verified_flash_slot("_a", false, false).unwrap(), "_a");
        assert_eq!(verified_flash_slot("", false, true).unwrap(), "");
        assert!(verified_flash_slot("", false, false).is_err());
        assert!(verified_flash_slot("", true, true).is_err());
        assert!(verified_flash_slot("_x", true, false).is_err());
    }

    #[test]
    fn same_kmi_with_vendor_release_suffix_is_a_match() {
        // Reproduces the PLC110 case: module built from an AOSP 6.6.144 tree, device
        // running an OPPO 6.6.118 fork whose UTS carries its own git hash.
        let magic = "6.6.144-4k-g9e7deb2ef421 SMP preempt mod_unload modversions aarch64";
        assert!(
            require_module_kmi(
                magic,
                "6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k"
            )
            .is_ok()
        );
        assert!(require_module_kmi(magic, "6.6.118-android15-8-g9bc34d5b0c79").is_ok());
        assert!(require_module_kmi(magic, "6.6.144-4k-g9e7deb2ef421").is_ok());
        assert!(require_module_kmi(magic, "").is_err());
        assert!(require_module_kmi("", "6.6.118-android15-8").is_err());
        assert!(require_module_kmi(magic, "6.6.118 extra").is_err());
        assert!(require_module_kmi(magic, "5.10.198-android13-8-build1").is_err());
        assert!(
            require_module_kmi(
                "5.10.198-android13-8-build1 SMP preempt mod_unload aarch64",
                "5.15.220-android14-4-build"
            )
            .is_err()
        );
    }

    #[test]
    fn split_banner_is_read_but_two_distinct_releases_are_ambiguous() {
        let mut scan = KernelReleaseScan::default();
        for b in b"prefix\0Linux version 6.1.75-android14-4-test (builder)\0" {
            scan.write_all(&[*b]).unwrap();
        }
        assert_eq!(scan.found.as_deref(), Some("6.1.75-android14-4-test"));
        scan.write_all(b"Linux version 6.1.75-android14-4-test (again)")
            .unwrap();
        assert!(
            scan.write_all(b"Linux version 6.1.76-android14-4-test (other)")
                .is_err()
        );
        let mut partial = KernelReleaseScan::default();
        partial.write_all(b"Linux version 6.1.75").unwrap();
        assert!(partial.found.is_none());
    }
}

#[cfg(test)]
mod resolve_output_path_tests {
    use super::*;

    fn default_name() -> String {
        "claudsu_patched_default.img".to_owned()
    }

    #[test]
    fn explicit_file_path_is_used_verbatim() {
        // `-o out.img` must write to `out.img`, not `out.img/*.img`. This was
        // the original bug: it failed with "No such file or directory".
        let dir = tempfile::tempdir().unwrap();
        let out = dir.path().join("out.img");
        assert_eq!(
            resolve_output_path(Some(out.clone()), None, default_name).unwrap(),
            out
        );
    }

    #[test]
    fn explicit_file_path_creates_missing_parents() {
        let dir = tempfile::tempdir().unwrap();
        let out = dir.path().join("nested/deeper/out.img");
        let resolved = resolve_output_path(Some(out.clone()), None, default_name).unwrap();
        assert_eq!(resolved, out);
        assert!(out.parent().unwrap().is_dir());
    }

    #[test]
    fn out_name_renames_within_the_same_parent() {
        let dir = tempfile::tempdir().unwrap();
        let out = dir.path().join("out.img");
        let resolved =
            resolve_output_path(Some(out), Some("named.img".to_owned()), default_name).unwrap();
        assert_eq!(resolved, dir.path().join("named.img"));
    }

    #[test]
    fn existing_directory_joins_the_default_name() {
        let dir = tempfile::tempdir().unwrap();
        assert_eq!(
            resolve_output_path(Some(dir.path().to_path_buf()), None, default_name).unwrap(),
            dir.path().join("claudsu_patched_default.img")
        );
    }

    #[test]
    fn existing_directory_prefers_out_name() {
        let dir = tempfile::tempdir().unwrap();
        assert_eq!(
            resolve_output_path(
                Some(dir.path().to_path_buf()),
                Some("named.img".to_owned()),
                default_name
            )
            .unwrap(),
            dir.path().join("named.img")
        );
    }

    #[test]
    fn missing_extensionless_path_is_created_as_directory() {
        let dir = tempfile::tempdir().unwrap();
        let target = dir.path().join("outdir");
        assert_eq!(
            resolve_output_path(Some(target.clone()), None, default_name).unwrap(),
            target.join("claudsu_patched_default.img")
        );
        assert!(target.is_dir());
    }
}

#[cfg(test)]
mod block_modules_tests {
    use super::*;

    #[test]
    fn parse_block_module_accepts_valid_names() {
        assert_eq!(
            parse_block_module("oplus_secure_guard").unwrap(),
            "oplus_secure_guard"
        );
        assert_eq!(parse_block_module("vr").unwrap(), "vr");
        assert_eq!(parse_block_module("mkp0").unwrap(), "mkp0");
    }

    #[test]
    fn parse_block_module_rejects_invalid_names() {
        assert!(parse_block_module("").is_err());
        assert!(parse_block_module("bad-name").is_err());
        assert!(parse_block_module("a b").is_err());
        assert!(parse_block_module(&"a".repeat(65)).is_err());
    }

    #[test]
    fn apply_writes_and_clears_block_modules() {
        let args = CsuConfigArgs {
            block_module: vec!["vr".to_owned(), "vklp".to_owned()],
            ..Default::default()
        };
        // Unrelated entries are preserved; apply() only owns the keys it manages.
        let mut config = vec!["bundled=1".to_owned()];
        args.apply(&mut config);
        assert!(config.contains(&"block_modules=vr,vklp".to_owned()));
        assert!(config.contains(&"bundled=1".to_owned()));

        // Omitting the option removes a previously written entry.
        let empty = CsuConfigArgs::default();
        empty.apply(&mut config);
        assert!(!config.iter().any(|v| v.starts_with("block_modules=")));
    }

    #[test]
    fn apply_replaces_existing_block_modules() {
        let args = CsuConfigArgs {
            block_module: vec!["vr".to_owned()],
            ..Default::default()
        };
        let mut config = vec!["block_modules=old,stale".to_owned()];
        args.apply(&mut config);
        assert_eq!(
            config
                .iter()
                .filter(|v| v.starts_with("block_modules="))
                .count(),
            1
        );
        assert!(config.contains(&"block_modules=vr".to_owned()));
    }

    #[test]
    fn apply_keeps_sibling_keys_with_shared_prefix() {
        // A key that merely starts with "block_modules" but is not the exact
        // "block_modules=" entry must not be dropped by retain().
        let args = CsuConfigArgs {
            block_module: vec!["vr".to_owned()],
            ..Default::default()
        };
        let mut config = vec!["block_modules_foo=1".to_owned()];
        args.apply(&mut config);
        assert!(config.contains(&"block_modules_foo=1".to_owned()));
        assert!(config.contains(&"block_modules=vr".to_owned()));
    }

    #[test]
    fn susfs_flag_writes_force_feature_entry() {
        // `--susfs` must land in the same `force_feature=` entry the kernel
        // parses before module_init; a stray config file would be too late.
        let args = CsuConfigArgs {
            susfs: true,
            ..Default::default()
        };
        let mut config = Vec::new();
        args.apply(&mut config);
        assert!(
            config.contains(&"force_feature=susfs:1".to_owned()),
            "{config:?}"
        );

        // Turning it off removes the entry again.
        CsuConfigArgs::default().apply(&mut config);
        assert!(
            !config.iter().any(|v| v.starts_with("force_feature=")),
            "{config:?}"
        );
    }

    #[test]
    fn susfs_flag_combines_with_hide_boot_state() {
        // Both UI options map onto one comma-separated entry; an explicit
        // --force-feature for either one still wins over the shorthand.
        let args = CsuConfigArgs {
            hide_boot_state: true,
            susfs: true,
            ..Default::default()
        };
        let mut config = Vec::new();
        args.apply(&mut config);
        let entry = config
            .iter()
            .find(|v| v.starts_with("force_feature="))
            .expect("force_feature entry");
        assert!(entry.contains("boot_state_spoof:1"), "{entry}");
        assert!(entry.contains("susfs:1"), "{entry}");
        assert_eq!(entry.matches("boot_state_spoof:").count(), 1, "{entry}");
        assert_eq!(entry.matches("susfs:").count(), 1, "{entry}");
    }

    #[test]
    fn susfs_flag_preserves_inherited_force_feature_when_absent() {
        // Migration of an existing image: leaving the option unchecked must not
        // erase features the previous patch forced.
        let mut config = vec!["force_feature=su_compat:0".to_owned()];
        CsuConfigArgs::default().apply_migration(&mut config);
        assert!(
            config.contains(&"force_feature=su_compat:0".to_owned()),
            "{config:?}"
        );
    }

    #[test]
    fn susfs_migration_preserves_unrelated_forced_features() {
        let mut config = vec!["force_feature=su_compat:0".to_owned()];
        CsuConfigArgs {
            susfs: true,
            ..Default::default()
        }
        .apply_migration(&mut config);
        assert!(
            config.contains(&"force_feature=su_compat:0,susfs:1".to_owned()),
            "{config:?}"
        );
    }

    #[test]
    fn boot_state_migration_preserves_inherited_susfs() {
        let mut config = vec!["force_feature=susfs:1,su_compat:0".to_owned()];
        CsuConfigArgs {
            hide_boot_state: true,
            ..Default::default()
        }
        .apply_migration(&mut config);
        assert!(
            config.contains(&"force_feature=susfs:1,su_compat:0,boot_state_spoof:1".to_owned()),
            "{config:?}"
        );
        assert!(crate::susfs::requested_in_config(&config));
    }

    #[test]
    fn explicit_feature_id_overrides_alias_and_shorthand_without_dropping_siblings() {
        let mut config = vec!["force_feature=8:1,0:0,7:1,10:63".to_owned()];
        CsuConfigArgs {
            susfs: true,
            hide_boot_state: true,
            force_feature: vec![(FeatureId::Susfs, 0), (FeatureId::BootStateSpoof, 0)],
            ..Default::default()
        }
        .apply_migration(&mut config);
        assert!(
            config.contains(
                &"force_feature=susfs:0,su_compat:0,boot_state_spoof:0,spoof_mask:63".to_owned()
            ),
            "{config:?}"
        );
        assert_eq!(
            config
                .iter()
                .filter(|line| line.starts_with("force_feature="))
                .count(),
            1
        );
        assert!(!crate::susfs::requested_in_config(&config));
    }

    #[test]
    fn certified_module_kmi_matches_without_an_android_tag_in_vermagic() {
        // The identity comes from the digest-verified manifest, not a UTS release
        // such as 6.6.144-4k-g9e7deb2ef421, which lacks the Android generation.
        assert!(require_certified_module_kmi("android15-6.6", "android15-6.6").is_ok());
        assert!(require_certified_module_kmi("android14-6.1", "android15-6.6").is_err());
        // Equal kernel major/minor does not make different Android KMIs compatible.
        assert!(require_certified_module_kmi("android12-5.10", "android13-5.10").is_err());
    }

    #[test]
    fn validate_rejects_overlong_list() {
        // Many valid names whose joined length exceeds the kernel's 255-byte
        // value budget must be rejected rather than silently truncated.
        let names: Vec<String> = (0..30).map(|i| format!("module_name_{i:03}")).collect();
        assert!(names.join(",").len() > MAX_BLOCK_MODULES_LEN);
        let args = CsuConfigArgs {
            block_module: names,
            ..Default::default()
        };
        assert!(args.validate().is_err());

        // A short list is accepted.
        let ok = CsuConfigArgs {
            block_module: vec!["vr".to_owned(), "mkp".to_owned()],
            ..Default::default()
        };
        assert!(ok.validate().is_ok());
        assert!(CsuConfigArgs::default().validate().is_ok());
    }
}
