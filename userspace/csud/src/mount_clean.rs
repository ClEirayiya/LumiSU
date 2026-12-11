//! Remove module-backed mounts that leak into every process's mountinfo.
//!
//! LSPosed's dex2oat wrapper bind-mounts `bin/dex2oat64` and `bin/dex2oat32` from
//! `/data/adb/modules/zygisk_lsposed/` onto `/apex/com.android.art/bin/`, in the
//! root mount namespace. Every process therefore sees a `/data/adb` source sitting
//! on an `/apex` mount point, and integrity probes that read
//! `/proc/<pid>/mountinfo` report it as `suspicious mount entry` — the exact line
//! that started this file.
//!
//! SUSFS is the tool that is supposed to hide such entries, and it cannot here:
//! `/sys/module/susfs_guard_lkm/parameters/mount_stat` reports
//! `show_probes=0/3 (show_vfsstat/show_mountinfo/show_vfsmnt)` and `hide=0`, i.e.
//! none of the three proc-show hooks installed, so the prefix list never filters
//! anything. Its other path — marking mounts by id — only considers ids at or above
//! `min_mnt_id` (2000000000 by default), and these mounts are 828 and 829.
//!
//! That leaves removing the mount. The wrapper is an optimisation: LSPosed keeps
//! running without it (the daemon, the modules and the system_server hook are all
//! independent of it), it only loses its injection into the compiler. So the trade
//! is "no bind mount in anyone's mountinfo" for "apps are compiled by the stock
//! dex2oat", which is the trade the user asked for.
//!
//! The scope is deliberately narrow — mount point under `/apex/` **and** root under
//! `/data/adb/`. Systemless hosts (`/data/adb/modules/hosts/system/etc/hosts` over
//! `/system/etc/hosts`) and the other module bind mounts stay untouched, because
//! removing those would silently disable the module.

use anyhow::Result;
use std::fs;

/// Mount points below this prefix belong to the platform, so a module sitting on
/// one of them is what a probe calls suspicious.
const MOUNT_PREFIX: &str = "/apex/";
/// The root field of mountinfo is relative to the *source* filesystem, not the
/// absolute path that was bind-mounted. A bind mount of
/// `/data/adb/modules/zygisk_lsposed/bin/dex2oat64` therefore shows up as
/// `/adb/modules/zygisk_lsposed/bin/dex2oat64`, because `/data` is the filesystem
/// and `/adb/...` is the path inside it. Both spellings are accepted so the rule
/// survives a device that mounts data somewhere else.
const ROOT_MARKERS: [&str; 2] = ["/adb/modules/", "/data/adb/"];

const MOUNTINFO: &str = "/proc/self/mountinfo";

/// One bind mount that names a module in a platform directory.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Leak {
    /// The mount point, i.e. the `/apex/...` path a probe reads.
    pub mount_point: String,
    /// The mount root, i.e. the `/data/adb/...` path that gives the module away.
    pub root: String,
}

/// Every leaking mount in our own namespace, which is the one init and every
/// service started from it share.
pub fn scan() -> Vec<Leak> {
    scan_from(MOUNTINFO)
}

fn scan_from(path: &str) -> Vec<Leak> {
    let Ok(text) = fs::read_to_string(path) else {
        // No mountinfo means no evidence either way; reporting leaks we cannot see
        // would be worse than reporting none.
        return Vec::new();
    };
    text.lines().filter_map(parse_line).collect()
}

/// `id parent major:minor root mount_point options [optional...] - fstype source opts`
///
/// Only the fourth and fifth fields matter, and they are the only ones that can be
/// read without understanding the optional-field list that follows them.
fn parse_line(line: &str) -> Option<Leak> {
    let mut fields = line.split(' ');
    let root = fields.nth(3)?;
    let mount_point = fields.next()?;
    if !mount_point.starts_with(MOUNT_PREFIX) {
        return None;
    }
    if !ROOT_MARKERS.iter().any(|marker| root.starts_with(marker)) {
        return None;
    }
    Some(Leak {
        mount_point: mount_point.to_owned(),
        root: root.to_owned(),
    })
}

/// Unmount every leak and report what actually went away.
///
/// A mount that refuses to go is reported on stderr and left out of the result: the
/// caller prints the list, and a mount that is still there has no business being in
/// it.
pub fn clean(dry_run: bool) -> Result<Vec<Leak>> {
    let leaks = scan();
    if dry_run {
        return Ok(leaks);
    }
    let mut removed = Vec::new();
    for leak in leaks {
        match unmount(&leak.mount_point) {
            Ok(()) => removed.push(leak),
            Err(e) => eprintln!("mount-clean: {} stays: {e}", leak.mount_point),
        }
    }
    Ok(removed)
}

/// toybox `umount`, so this file stays free of a platform-only dependency and its
/// parsing can be tested on the host.
fn unmount(path: &str) -> std::io::Result<()> {
    let output = std::process::Command::new("/system/bin/umount")
        .arg(path)
        .output()?;
    if output.status.success() {
        return Ok(());
    }
    let reason = String::from_utf8_lossy(&output.stderr).trim().to_owned();
    Err(std::io::Error::other(if reason.is_empty() {
        format!("umount exited with {}", output.status)
    } else {
        reason
    }))
}

/// `leaks=N` followed by one `leak=<mount point> <- <root>` line each.
///
/// Flat `key=value` like the rest of the daemon's reports, so the manager parses it
/// with the same one-line-at-a-time reader.
pub fn status() -> String {
    let leaks = scan();
    let mut out = format!("leaks={}\n", leaks.len());
    for leak in &leaks {
        out.push_str(&format!("leak={} <- {}\n", leak.mount_point, leak.root));
    }
    out
}

/// Boot-time pass: run after the modules have mounted, which is `boot-completed`
/// and not `post-fs-data` — LSPosed's daemon mounts these from `service.sh`.
pub fn clean_at_boot() {
    match clean(false) {
        Ok(removed) if removed.is_empty() => {
            log::info!("mount-clean: no module-backed /apex mount to remove");
        }
        Ok(removed) => {
            for leak in removed {
                log::info!(
                    "mount-clean: removed {} (was {})",
                    leak.mount_point,
                    leak.root
                );
            }
        }
        Err(e) => log::warn!("mount-clean failed: {e:#}"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const SAMPLE: &str = "\
828 112 254:38 /adb/modules/zygisk_lsposed/bin/dex2oat64 /apex/com.android.art/bin/dex2oat64 ro,noatime shared:58 - f2fs /dev/block/dm-38 rw,lazytime
25 1 253:2 / / rw,relatime - ext4 /dev/block/dm-2 ro
900 25 253:2 /modules/hosts/system/etc/hosts /system/etc/hosts rw,relatime - ext4 /dev/block/dm-2 rw
";

    #[test]
    fn only_apex_mounts_with_a_module_root_count() {
        let leaks: Vec<_> = SAMPLE.lines().filter_map(parse_line).collect();
        assert_eq!(leaks.len(), 1);
        assert_eq!(leaks[0].mount_point, "/apex/com.android.art/bin/dex2oat64");
        assert_eq!(leaks[0].root, "/adb/modules/zygisk_lsposed/bin/dex2oat64");
    }

    #[test]
    fn systemless_hosts_is_not_ours_to_remove() {
        // It has a /data/adb-shaped root in real life, but its mount point is under
        // /system, so the rule above must leave it alone. Removing it would disable
        // the user's ad blocking without a word.
        let line = "900 25 253:2 /modules/hosts/system/etc/hosts /system/etc/hosts rw - ext4 /dev/block/dm-2 rw";
        assert_eq!(parse_line(line), None);
    }
}
