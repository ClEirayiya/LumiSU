//! Asking a boot image, before it is patched, what the boot-state rewrite can do with it.
//!
//! The kernel half rewrites two buffers it owns: the copy of the command line and the copy of
//! /proc/bootconfig. Whether it may is decided when the image is patched, and the answer has
//! two parts that must not be confused:
//!
//! * the device reports an androidboot.* property this build has never handled - patching can
//!   still proceed, the property simply stays visible. The owner chooses;
//! * the command line cannot be read at all - we are patching blind, and the card says so.
//!
//! The probe is pure: the caller hands it the command line it extracted from the image (or
//! from /proc/cmdline on a device that is already running one), and it returns a [Probe].

use anyhow::{Context, Result};
use std::path::Path;

use crate::csucalls;

/// One rewrite this build knows how to perform. Same table as the kernel's, kept here because
/// the host side runs boot-patch on a PC where no LumiSU kernel is loaded.
pub struct Entry {
    pub key: &'static str,
    pub bad: &'static str,
    pub mask: u32,
}

pub const VERIFIEDBOOTSTATE: u32 = 1 << 0;
pub const FLASH_LOCKED: u32 = 1 << 1;
pub const VBMETA_STATE: u32 = 1 << 2;
pub const WARRANTY_BIT: u32 = 1 << 3;
pub const EVER_ORANGE: u32 = 1 << 4;
pub const REALMEBOOTSTATE: u32 = 1 << 5;
pub const ALL: u32 = 0x3f;

pub const ENTRIES: &[Entry] = &[
    Entry {
        key: "androidboot.verifiedbootstate",
        bad: "orange",
        mask: VERIFIEDBOOTSTATE,
    },
    Entry {
        key: "androidboot.verifiedbootstate",
        bad: "yellow",
        mask: VERIFIEDBOOTSTATE,
    },
    Entry {
        key: "androidboot.flash.locked",
        bad: "0",
        mask: FLASH_LOCKED,
    },
    Entry {
        key: "androidboot.vbmeta.device_state",
        bad: "unlocked",
        mask: VBMETA_STATE,
    },
    Entry {
        key: "androidboot.warranty_bit",
        bad: "1",
        mask: WARRANTY_BIT,
    },
    Entry {
        key: "androidboot.is_ever_orange",
        bad: "1",
        mask: EVER_ORANGE,
    },
    Entry {
        key: "androidboot.realmebootstate",
        bad: "orange",
        mask: REALMEBOOTSTATE,
    },
];

pub fn label(mask: u32) -> &'static str {
    match mask {
        VERIFIEDBOOTSTATE => "verifiedbootstate",
        FLASH_LOCKED => "flash.locked",
        VBMETA_STATE => "vbmeta.device_state",
        WARRANTY_BIT => "warranty_bit",
        EVER_ORANGE => "is_ever_orange",
        REALMEBOOTSTATE => "realmebootstate",
        _ => "unknown",
    }
}

#[derive(Debug, Clone, Default)]
pub struct Probe {
    /// The command line was found and walked.
    pub found_cmdline: bool,
    /// Bootconfig was found too - the second copy the kernel rewrites.
    pub found_bootconfig: bool,
    /// Properties currently carrying an unhealthy value, as mask bits.
    pub present: u32,
    /// Properties this build can rewrite, as mask bits.
    pub handled: u32,
    /// androidboot.* keys the build has never seen.
    pub unknown: Vec<String>,
    /// True when the running kernel answered the probe; false when this describes an image.
    pub from_kernel: bool,
}

impl Probe {
    pub fn describe(&self) -> String {
        let mut out = String::new();
        out.push_str(&format!(
            "source: {}\n",
            if self.from_kernel {
                "running kernel"
            } else {
                "boot image"
            }
        ));
        out.push_str(&format!(
            "cmdline: {}\n",
            if self.found_cmdline {
                "found"
            } else {
                "missing"
            }
        ));
        out.push_str(&format!(
            "bootconfig: {}\n",
            if self.found_bootconfig {
                "found"
            } else {
                "missing"
            }
        ));
        out.push_str(&format!("handled: 0x{:02x}\n", self.handled));
        out.push_str(&format!("present: 0x{:02x}\n", self.present));
        out.push_str(&format!("unknown: {}\n", self.unknown.len()));
        for name in &self.unknown {
            out.push_str(&format!("  {name}\n"));
        }
        // Two lines the manager reads as plain words rather than re-deriving them: the
        // three answers (absent/partial/complete) are the difference between "this kernel
        // cannot be patched" and "patch it, but these names stay visible".
        out.push_str(&format!("adaptation: {}\n", self.adaptation()));
        out.push_str(&format!("mask: 0x{:02x}\n", self.mask()));
        out
    }

    /// The bits this patch should ask the kernel to rewrite: everything that is currently
    /// dirty and that this build knows how to fix. A bit left out is a property the owner
    /// keeps as it is.
    pub fn mask(&self) -> u32 {
        self.present & self.handled
    }

    /// Which of the three answers the manager has to tell apart.
    ///
    /// * `absent` - no command line was found, so there is no buffer to rewrite. That is the
    ///   kernel half missing, not a property we failed to learn.
    /// * `partial` - the buffer is there but reports `androidboot.*` names this build has
    ///   never handled. Patching still hides everything else; the unknown names stay visible.
    /// * `complete` - every property the device reports is one we can rewrite.
    pub fn adaptation(&self) -> &'static str {
        if !self.found_cmdline {
            "absent"
        } else if !self.unknown.is_empty() {
            "partial"
        } else {
            "complete"
        }
    }
}

/// Does the command line hold key=bad as a whole token?
fn holds(cmdline: &str, key: &str, bad: &str) -> bool {
    let needle = format!("{key}={bad}");
    cmdline
        .split([' ', '\t', '\n'])
        .any(|token| token == needle || token.starts_with(&format!("{needle} ")))
}

/// Walk a command line for androidboot.* names this build does not handle.
fn unknown_keys(cmdline: &str) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for token in cmdline.split([' ', '\t', '\n']) {
        let Some(rest) = token.strip_prefix("androidboot.") else {
            continue;
        };
        let name = rest.split('=').next().unwrap_or(rest);
        if name.is_empty() {
            continue;
        }
        let handled = ENTRIES
            .iter()
            .any(|entry| entry.key.strip_prefix("androidboot.") == Some(name));
        if handled {
            continue;
        }
        let full = format!("androidboot.{name}");
        if !out.iter().any(|seen| *seen == full) {
            out.push(full);
        }
    }
    out
}

/// Probe a command line as it came out of a boot image.
pub fn probe_cmdline(cmdline: &str, bootconfig: Option<&str>) -> Probe {
    let mut present = 0;
    for entry in ENTRIES {
        if holds(cmdline, entry.key, entry.bad) {
            present |= entry.mask;
        }
    }
    Probe {
        found_cmdline: !cmdline.trim().is_empty(),
        found_bootconfig: bootconfig.is_some_and(|text| !text.trim().is_empty()),
        present,
        handled: ALL,
        unknown: unknown_keys(cmdline),
        from_kernel: false,
    }
}

/// Probe a boot image on disk.
///
/// This is the path that runs *before* anything is flashed: the command line inside the image
/// is the one the patched kernel will rewrite, so a stock kernel that answers no ioctl can
/// still be patched knowingly instead of blindly.
pub fn probe_image(path: &Path) -> Result<Probe> {
    use std::io::{Seek, SeekFrom};

    let mut file = std::fs::File::open(path).with_context(|| format!("open {}", path.display()))?;
    let len = file
        .seek(SeekFrom::End(0))
        .with_context(|| format!("seek end of {}", path.display()))? as usize;
    let mmap = unsafe { memmap2::MmapOptions::new().len(len).map(&file)? };
    let image = android_bootimg::parser::BootImage::parse(&mmap)
        .with_context(|| format!("unpack {}", path.display()))?;
    let cmdline = String::from_utf8_lossy(image.get_header().get_cmdline()).to_string();
    let mut probe = probe_cmdline(&cmdline, None);
    probe.from_kernel = false;
    Ok(probe)
}

/// Ask the running kernel. Reachability is the kernel's answer, and its copy of the command
/// line is the one that will actually be rewritten.
#[cfg(target_os = "android")]
pub fn probe_kernel() -> Option<Probe> {
    let answer = csucalls::spoof_probe().ok()?;
    Some(Probe {
        found_cmdline: answer.reachable & 0b100 != 0,
        found_bootconfig: answer.reachable & 0b10 != 0,
        present: answer.present,
        handled: answer.handled,
        unknown: answer.unknown,
        from_kernel: true,
    })
}

/// The force_feature value a patch should carry for this mask.
///
/// hide-boot-state already writes force_feature=boot_state_spoof:1; this adds the mask the page
/// chose, so a device that reports a property we cannot fix still gets the ones we can.
pub fn force_feature_value(mask: u32) -> String {
    format!("boot_state_spoof:1,spoof_mask:{}", mask & ALL)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_locked_device_reports_nothing_present() {
        let probe = probe_cmdline(
            "androidboot.verifiedbootstate=green androidboot.flash.locked=1",
            None,
        );
        assert!(probe.found_cmdline);
        assert_eq!(probe.present, 0);
    }

    #[test]
    fn an_unlocked_device_reports_the_properties_it_would_rewrite() {
        let probe = probe_cmdline(
            "androidboot.verifiedbootstate=orange androidboot.flash.locked=0 androidboot.warranty_bit=1",
            Some("androidboot.flash.locked = 0"),
        );
        assert!(probe.present & FLASH_LOCKED != 0);
        assert!(probe.present & VERIFIEDBOOTSTATE != 0);
        assert!(probe.present & WARRANTY_BIT != 0);
        assert!(probe.found_bootconfig);
    }

    #[test]
    fn an_unknown_property_is_named_not_ignored() {
        let probe = probe_cmdline(
            "androidboot.some_vendor_flag=1 androidboot.flash.locked=0",
            None,
        );
        assert_eq!(
            probe.unknown,
            vec!["androidboot.some_vendor_flag".to_string()]
        );
        assert!(probe.present & FLASH_LOCKED != 0);
    }

    #[test]
    fn a_property_that_is_already_clean_is_not_present() {
        let probe = probe_cmdline("androidboot.flash.locked=1", None);
        assert_eq!(probe.present & FLASH_LOCKED, 0);
    }

    #[test]
    fn no_command_line_is_reported_as_missing_rather_than_clean() {
        let probe = probe_cmdline("", None);
        assert!(!probe.found_cmdline);
        assert_eq!(probe.present, 0);
    }

    #[test]
    fn adaptation_separates_a_missing_buffer_from_an_unlearned_name() {
        // No command line at all: the kernel half is absent, not incomplete.
        assert_eq!(probe_cmdline("", None).adaptation(), "absent");
        // A buffer with a name we never learned: patchable, that name stays visible.
        let partial = probe_cmdline("androidboot.vendor_flag=1 androidboot.flash.locked=0", None);
        assert_eq!(partial.adaptation(), "partial");
        assert_eq!(partial.mask(), FLASH_LOCKED);
        // Everything the device reports is known and dirty.
        let complete = probe_cmdline("androidboot.flash.locked=0", None);
        assert_eq!(complete.adaptation(), "complete");
    }

    #[test]
    fn the_mask_only_asks_for_properties_that_are_both_dirty_and_known() {
        let probe = probe_cmdline(
            "androidboot.flash.locked=0 androidboot.warranty_bit=0 androidboot.vendor_flag=1",
            None,
        );
        // warranty_bit=0 is already clean, vendor_flag is unknown: neither may be rewritten.
        assert_eq!(probe.mask(), FLASH_LOCKED);
    }

    #[test]
    fn the_force_feature_value_carries_the_mask() {
        assert_eq!(
            force_feature_value(FLASH_LOCKED | VERIFIEDBOOTSTATE),
            "boot_state_spoof:1,spoof_mask:3"
        );
    }
}
