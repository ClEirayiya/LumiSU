//! What this kernel offers the parts of the protection that are patched in, asked before the
//! image is written rather than discovered at boot.
//!
//! Two different failures look the same from a boot log that only says "the hook did not
//! install", and the difference decides what the owner can do about it:
//!
//! * the kernel registers that hook under a name this build never adapted - the hook exists,
//!   we are the ones missing a mapping, and the rest of the protection can still be patched in;
//! * the kernel has no such hook at all - nothing to adapt, and no patch will bring it back.
//!
//! `/proc/kallsyms` answers both without loading anything: the names are readable by root even
//! where the addresses are zeroed. The daemon runs as root, and the module is not yet in the
//! kernel at the moment this question matters most.
//!
//! One more question belongs here: the boot-state rewrite finds its two buffers by symbol.
//! A kernel that exports neither cannot have its command line rewritten, no matter what the
//! image says - which is why [Report.boot_state] is read together with the image probe.
use anyhow::{Context, Result};
use std::collections::BTreeSet;

/// One LSM hook this build knows how to patch, and how to recognize it when it moved.
pub struct Member {
    /// The `security_hook_heads` member, which is also the name the report uses.
    pub member: &'static str,
    /// The function this build patches in, e.g. `selinux_file_permission`.
    pub target: &'static str,
    /// The tail every implementation of that hook ends with. Used only to tell "renamed" from
    /// "absent": a symbol ending like the target but not equal to it is an implementation this
    /// build has no mapping for, not a hook the kernel lacks.
    pub suffix: &'static str,
}

pub const MEMBERS: &[Member] = &[
    Member {
        member: "file_permission",
        target: "selinux_file_permission",
        suffix: "_file_permission",
    },
    Member {
        member: "file_ioctl",
        target: "selinux_file_ioctl",
        suffix: "_file_ioctl",
    },
    Member {
        member: "mmap_file",
        target: "selinux_mmap_file",
        suffix: "_mmap_file",
    },
];

/// Symbols the boot-state rewrite resolves at runtime. Both are file-static in init/main.c and
/// fs/proc/bootconfig.c, so `find_kernel_symbol_exact` is the only way to them.
pub const BOOT_STATE_SYMBOLS: &[&str] = &["saved_command_line", "saved_boot_config"];

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum State {
    /// The exact symbol this build patches is there.
    Exact,
    /// Something implementing that hook is there, under a name this build never learned.
    Renamed(String),
    /// The kernel has no implementation of that hook at all.
    Absent,
}

impl State {
    pub fn label(&self) -> &'static str {
        match self {
            State::Exact => "exact",
            State::Renamed(_) => "renamed",
            State::Absent => "absent",
        }
    }
}

#[derive(Debug, Clone, Default)]
pub struct Report {
    pub symbol_count: usize,
    /// Command line and bootconfig buffers were both found.
    pub boot_state: bool,
    pub boot_state_found: Vec<String>,
    pub boot_state_missing: Vec<String>,
    pub members: Vec<(&'static str, State)>,
}

impl Report {
    /// Hooks the kernel has under another name: our mapping is what is missing.
    pub fn renamed(&self) -> Vec<(&'static str, String)> {
        self.members
            .iter()
            .filter_map(|(member, state)| match state {
                State::Renamed(name) => Some((*member, name.clone())),
                _ => None,
            })
            .collect()
    }

    /// Hooks this kernel simply does not have.
    pub fn absent(&self) -> Vec<&'static str> {
        self.members
            .iter()
            .filter(|(_, state)| *state == State::Absent)
            .map(|(member, _)| *member)
            .collect()
    }

    /// Nothing to ask the owner about: every hook is where this build expects it.
    pub fn clean(&self) -> bool {
        self.renamed().is_empty()
    }

    pub fn describe(&self) -> String {
        let mut out = String::new();
        out.push_str(&format!("symbols: {}\n", self.symbol_count));
        out.push_str(&format!(
            "boot_state: {}\n",
            if self.boot_state { "found" } else { "missing" }
        ));
        for name in &self.boot_state_found {
            out.push_str(&format!("  {name}: found\n"));
        }
        for name in &self.boot_state_missing {
            out.push_str(&format!("  {name}: missing\n"));
        }
        for (member, state) in &self.members {
            match state {
                State::Renamed(name) => out.push_str(&format!("{member}: {name}\n")),
                _ => out.push_str(&format!("{member}: {}\n", state.label())),
            }
        }
        out.push_str(&format!(
            "adaptation: {}\n",
            if self.clean() { "complete" } else { "gaps" }
        ));
        out
    }
}

/// `ffffffff81000000 T saved_command_line` -> the name, or None for a malformed line.
///
/// The shape is checked, not assumed: an address of hex digits and a one-letter type is what
/// kallsyms prints, and requiring both is what keeps a stray log line from counting as a symbol.
fn symbol_of(line: &str) -> Option<&str> {
    let mut parts = line.split_whitespace();
    let address = parts.next()?;
    if address.is_empty() || !address.bytes().all(|b| b.is_ascii_hexdigit()) {
        return None;
    }
    let kind = parts.next()?;
    if kind.len() != 1 || !kind.as_bytes()[0].is_ascii_alphabetic() {
        return None;
    }
    parts.next()
}

/// Assess one kernel from the set of symbol names `/proc/kallsyms` carries.
///
/// Pure on purpose: the whole judgement is testable without a kernel, and the caller only has to
/// read one file.
pub fn assess(names: &BTreeSet<String>, symbol_count: usize) -> Report {
    let mut report = Report {
        symbol_count,
        ..Default::default()
    };
    for name in BOOT_STATE_SYMBOLS {
        if names.contains(*name) {
            report.boot_state_found.push((*name).to_string());
        } else {
            report.boot_state_missing.push((*name).to_string());
        }
    }
    report.boot_state = report.boot_state_missing.is_empty();
    for member in MEMBERS {
        let state = if names.contains(member.target) {
            State::Exact
        } else {
            // Any implementation of that hook ends with the same tail. `bpf_lsm_file_permission`
            // and a vendor-renamed `selinux_file_permission_v2` both land here, and both mean the
            // same thing to the owner: the hook exists, our table does not know it.
            match names
                .iter()
                .find(|name| name.ends_with(member.suffix) && !name.starts_with("bpf_trampoline"))
            {
                Some(other) => State::Renamed(other.clone()),
                None => State::Absent,
            }
        };
        report.members.push((member.member, state));
    }
    report
}

#[cfg(target_os = "android")]
pub fn probe() -> Result<Report> {
    let text = std::fs::read_to_string("/proc/kallsyms")
        .context("read /proc/kallsyms (this has to run as root)")?;
    let mut names = BTreeSet::new();
    let mut count = 0usize;
    for line in text.lines() {
        if let Some(name) = symbol_of(line) {
            count += 1;
            names.insert(name.to_string());
        }
    }
    Ok(assess(&names, count))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn set(names: &[&str]) -> BTreeSet<String> {
        names.iter().map(|n| (*n).to_string()).collect()
    }

    #[test]
    fn an_adapted_kernel_is_clean() {
        let report = assess(
            &set(&[
                "selinux_file_permission",
                "selinux_file_ioctl",
                "selinux_mmap_file",
                "saved_command_line",
                "saved_boot_config",
            ]),
            5,
        );
        assert!(report.clean());
        assert!(report.absent().is_empty());
        assert!(report.boot_state);
        assert_eq!(report.renamed(), Vec::<(&'static str, String)>::new());
    }

    #[test]
    fn another_implementation_of_the_same_hook_is_a_mapping_gap_not_a_missing_hook() {
        let report = assess(&set(&["bpf_lsm_file_permission"]), 1);
        // The hook is registered by BPF LSM instead: the kernel has it, our table does not.
        assert_eq!(
            report.renamed(),
            vec![("file_permission", "bpf_lsm_file_permission".to_string())]
        );
        // The other two hooks really are missing here; the report must not blur the two reasons.
        assert_eq!(report.absent(), vec!["file_ioctl", "mmap_file"]);
        assert!(!report.clean());
    }

    #[test]
    fn a_kernel_without_the_hook_is_reported_as_absent_not_as_a_gap() {
        let report = assess(&set(&["something_else"]), 1);
        assert_eq!(
            report.absent(),
            vec!["file_permission", "file_ioctl", "mmap_file"]
        );
        // Absent means nothing to adapt: asking the owner to accept a gap would be wrong.
        assert!(report.clean());
    }

    #[test]
    fn the_boot_state_answer_names_which_buffer_is_missing() {
        let report = assess(&set(&["saved_command_line"]), 1);
        assert!(!report.boot_state);
        assert_eq!(report.boot_state_missing, vec!["saved_boot_config"]);
    }

    #[test]
    fn malformed_lines_are_skipped_rather_than_counted_as_symbols() {
        assert_eq!(
            symbol_of("ffffffff81000000 T saved_command_line"),
            Some("saved_command_line")
        );
        assert_eq!(
            symbol_of("0000000000000000 t saved_boot_config"),
            Some("saved_boot_config")
        );
        assert_eq!(symbol_of(""), None);
        assert_eq!(symbol_of("only one field"), None);
    }

    #[test]
    fn a_trampoline_is_not_mistaken_for_an_implementation() {
        let report = assess(&set(&["bpf_trampoline_6442526964_file_permission"]), 1);
        assert_eq!(
            report.absent(),
            vec!["file_permission", "file_ioctl", "mmap_file"]
        );
    }
}
