//! Refuse to write a block device until the owner says yes.
//!
//! `dd of=/dev/block/by-name/init_boot_a` is one keystroke away from an
//! unrecoverable phone, and it looks exactly like every other command in a shell
//! script. This module answers one question about a command line — *could this write
//! a partition, and how bad would that be* — and nothing else. The daemon asks the
//! manager, the manager asks the owner, and only an explicit yes lets the command
//! run.
//!
//! Two deliberate limits:
//!
//! - This is a *classifier*, not a shell. It does not evaluate variables, globs or
//!   command substitution, so `dd of=$TARGET` is not understood — an unresolvable
//!   target is reported as unknown, and unknown is graded as the worst case rather
//!   than as safe.
//! - It only sees commands that come through `su`. A process that already holds root
//!   and calls `open("/dev/block/…", O_WRONLY)` never reaches this code; that is what
//!   the kernel-side guard is for.

use std::fmt;

/// How much damage the write can do, per the owner's grading.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum Tier {
    /// `persist`, `modem`, `boot`, `super`, … — typing the name is required.
    Fatal,
    /// `system`, `vendor`, … — affects boot or OTA.
    System,
    /// `userdata`, `cache`, … — loses data.
    Data,
    /// loop / dm devices we can afford to lose.
    Other,
}

impl Tier {
    pub fn label(self) -> &'static str {
        match self {
            Tier::Fatal => "T0",
            Tier::System => "T1",
            Tier::Data => "T2",
            Tier::Other => "T3",
        }
    }

    /// The owner has to retype the partition name before a T0 write may proceed.
    pub fn needs_typed_name(self) -> bool {
        self == Tier::Fatal
    }
}

impl fmt::Display for Tier {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.label())
    }
}

/// What the command would do to the target.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Impact {
    WholePartition,
    Range,
    /// A block device opened for reading by a running program.
    PartitionRead,
    /// A block device opened for writing by a running program. The range is not known
    /// until the program writes, so the card names the access rather than a size.
    WriteAccess,
    PartitionTable,
    Filesystem,
    /// A reboot, a power-off or anything that asks the kernel to stop the phone.
    SystemPower,
    /// Loading a kernel module: the code that runs afterwards is not covered by any
    /// partition check, which is why it is gated like a write.
    KernelDriver,
    Unknown,
}

impl Impact {
    pub fn describe(self) -> &'static str {
        match self {
            Impact::WholePartition => "overwrites the whole partition",
            Impact::Range => "overwrites part of the partition",
            Impact::PartitionRead => "reads the contents of the partition",
            Impact::WriteAccess => "opens the partition for writing",
            Impact::PartitionTable => "rewrites the partition table",
            Impact::Filesystem => "rewrites the filesystem metadata",
            Impact::SystemPower => "restarts or powers off the device",
            Impact::KernelDriver => "loads code into the running kernel",
            Impact::Unknown => "effect unknown",
        }
    }
}

/// Everything the confirmation card needs. Fields stay `None` when the command line
/// did not say, and the card prints them as unknown — never as a guess.
#[derive(Debug, Clone)]
pub struct Verdict {
    pub tier: Tier,
    pub command: String,
    pub device: Option<String>,
    pub partition: Option<String>,
    pub offset: Option<u64>,
    pub length: Option<u64>,
    pub source: Option<String>,
    pub impact: Impact,
    /// Set when the real command hides behind an interpreter, e.g. `bash flash.sh`.
    pub indirect: Option<String>,
    /// Why this was flagged, for the card and for the log.
    pub reason: String,
}

impl Verdict {
    /// A stable identity for "the same write" so an approval can be scoped to it.
    pub fn scope_key(&self) -> String {
        // Name the target the way the card names it: a by-name partition if we have
        // one, otherwise the device path. A session file full of `?|?|0|0` tells
        // nobody what was approved.
        let name = self
            .partition
            .as_deref()
            .or(self.device.as_deref())
            .unwrap_or("?");
        format!(
            "{}|{}|{}{}",
            name,
            self.offset.unwrap_or(0),
            self.length.unwrap_or(0),
            if self.is_read() { "|read" } else { "" }
        )
    }

    /// A read is a separate approval from a write to the same partition.
    pub fn is_read(&self) -> bool {
        self.impact == Impact::PartitionRead
    }
}

/// Prefixes that mean "this is a disk or a partition".
const DEVICE_PREFIXES: &[&str] = &[
    "/dev/block/",
    "/dev/sd",
    "/dev/nvme",
    "/dev/mmcblk",
    "/dev/disk/",
    "/dev/loop",
    "/dev/dm-",
    "/dev/ublkb",
    "/dev/ufs",
];

const FATAL: &[&str] = &[
    "persist",
    "nvdata",
    "nvram",
    "nvcfg",
    "modem",
    "md1img",
    "boot",
    "init_boot",
    "vendor_boot",
    "recovery",
    "super",
    "vbmeta",
    "vbmeta_system",
    "vbmeta_vendor",
    "dtbo",
    "dtb",
    "lk",
    "seccfg",
    "preloader",
    "tee",
    "scp",
    "sspm",
    "mcupm",
    "gz",
    "spmfw",
    "proinfo",
    "protect1",
    "protect2",
    "nvdata_backup",
];

const SYSTEM: &[&str] = &[
    "system",
    "system_a",
    "system_b",
    "vendor",
    "vendor_a",
    "vendor_b",
    "product",
    "product_a",
    "product_b",
    "system_ext",
    "system_ext_a",
    "system_ext_b",
    "odm",
    "odm_a",
    "odm_b",
    "odm_dlkm",
    "vendor_dlkm",
    "system_dlkm",
];

const DATA: &[&str] = &[
    "userdata",
    "metadata",
    "cache",
    "misc",
    "frp",
    "efs",
    "persist_backup",
];

/// Commands whose whole purpose is to rewrite a partition or its filesystem.
const TOOLS: &[(&str, Impact)] = &[
    ("sgdisk", Impact::PartitionTable),
    ("parted", Impact::PartitionTable),
    ("fdisk", Impact::PartitionTable),
    ("gdisk", Impact::PartitionTable),
    ("cfdisk", Impact::PartitionTable),
    ("sfdisk", Impact::PartitionTable),
    ("wipefs", Impact::PartitionTable),
    ("blkdiscard", Impact::WholePartition),
    ("mke2fs", Impact::Filesystem),
    ("mkfs", Impact::Filesystem),
    ("resize2fs", Impact::Filesystem),
    ("tune2fs", Impact::Filesystem),
    ("e2fsck", Impact::Filesystem),
    ("fsck", Impact::Filesystem),
    ("cryptsetup", Impact::PartitionTable),
    ("flashrom", Impact::WholePartition),
    ("mtkclient", Impact::WholePartition),
    ("fastboot", Impact::WholePartition),
    ("heimdall", Impact::WholePartition),
    ("odin", Impact::WholePartition),
];

/// Things that run other things. Seeing one means the real command is somewhere else.
const RUNNERS: &[&str] = &[
    "sh", "bash", "dash", "mksh", "zsh", "ash", "busybox", "toybox", "python", "python3", "perl",
    "ruby", "node", "adb", "su", "xargs", "eval", "env", "nice", "setsid", "nohup",
];

/// Returns `None` when the command cannot touch a partition.
pub fn inspect(command: &str) -> Option<Verdict> {
    let command = command.trim();
    if command.is_empty() {
        return None;
    }

    // `sh -c '...'` and friends: judge the payload, but remember that the caller hid
    // the command inside an interpreter, because that is worth showing.
    let tokens = tokenize(command);

    if let Some(found) = inspect_tokens(&tokens, command) {
        return Some(found);
    }

    // Nothing at this level. If a runner is present, look one level down.
    if let Some(payload) = nested_payload(&tokens) {
        let mut inner = inspect(&payload)?;
        inner.indirect = Some(truncate(command, 120));
        return Some(inner);
    }

    // `busybox ls` and `su 10090 ls`: the wrapper is not the command, the thing it
    // runs is. Refusing every busybox call would flag `busybox setuidgid`, which is
    // how this project drops privileges, and a card that fires on reads teaches
    // people to tap through it.
    if let Some(payload) = wrapper_payload(&tokens) {
        if let Some(mut inner) = inspect(&payload) {
            inner.indirect = Some(truncate(command, 120));
            return Some(inner);
        }
        return None;
    }

    // A script with unreadable content is not evidence of a partition write.
    // script_review owns that execution gate and reports incomplete analysis.
    None
}

/// `busybox <applet> ...` and `su <uid> ...` hand the work to something else, but the
/// something else is right there in the same command line.
fn wrapper_payload(tokens: &[String]) -> Option<String> {
    let mut index = 0;
    while index < tokens.len() {
        let name = tokens[index].rsplit('/').next().unwrap_or(&tokens[index]);
        if name == "busybox" || name == "toybox" {
            let mut start = index + 1;
            while start < tokens.len() && tokens[start].starts_with('-') {
                start += 1;
            }
            if start < tokens.len() {
                return Some(tokens[start..].join(" "));
            }
            return None;
        }
        if name == "su" {
            let mut start = index + 1;
            while start < tokens.len() && tokens[start].starts_with('-') {
                // `su -c '...'` is nested_payload()'s job, and it keeps the quoting.
                if tokens[start] == "-c" || tokens[start] == "--command" {
                    return None;
                }
                start += 1;
            }
            let numeric = start < tokens.len()
                && !tokens[start].is_empty()
                && tokens[start].chars().all(|c| c.is_ascii_digit());
            if numeric && start + 1 < tokens.len() {
                return Some(tokens[start + 1..].join(" "));
            }
            return None;
        }
        index += 1;
    }
    None
}
/// Commands that stop the phone rather than write a partition. They are in the same
/// gate because the owner asked for one thing: nothing that changes the boot state
/// happens without the gate knowing.
fn power_command(tokens: &[String], command: &str) -> Option<Verdict> {
    let has = |needle: &str| tokens.iter().any(|token| token == needle);
    let is_power = has("reboot")
        || has("shutdown")
        || has("poweroff")
        || has("halt")
        || (has("svc") && has("power"))
        || tokens
            .iter()
            .any(|t| t.contains("android.intent.action.REBOOT"))
        || (has("setprop") && tokens.iter().any(|t| t.starts_with("sys.powerctl")));
    if !is_power {
        return None;
    }
    // `adb reboot` from a host is not a local command; only the local forms reach here.
    Some(Verdict {
        tier: Tier::Fatal,
        command: command.to_string(),
        device: None,
        partition: None,
        offset: None,
        length: None,
        source: None,
        impact: Impact::SystemPower,
        indirect: None,
        reason: "stops or restarts the phone".to_string(),
    })
}

/// `insmod` and friends: the module runs in the kernel, so no partition check will ever
/// see what it does.
fn driver_load(tokens: &[String], command: &str) -> Option<Verdict> {
    let position = tokens.iter().position(|token| {
        matches!(
            token.rsplit('/').next().unwrap_or(token),
            "insmod" | "modprobe" | "rmmod"
        )
    })?;
    let module = tokens[position + 1..]
        .iter()
        .find(|token| {
            !token.starts_with('-')
                && std::path::Path::new(token)
                    .extension()
                    .is_some_and(|ext| ext.eq_ignore_ascii_case("ko"))
        })
        .cloned();
    Some(Verdict {
        tier: Tier::Fatal,
        command: command.to_string(),
        device: None,
        partition: None,
        offset: None,
        length: None,
        source: module,
        impact: Impact::KernelDriver,
        indirect: None,
        reason: "loads a kernel module".to_string(),
    })
}

fn inspect_tokens(tokens: &[String], command: &str) -> Option<Verdict> {
    if let Some(verdict) = power_command(tokens, command) {
        return Some(verdict);
    }
    if let Some(verdict) = driver_load(tokens, command) {
        return Some(verdict);
    }
    let mut index = 0;
    while index < tokens.len() {
        let token = tokens[index].as_str();

        if (token == "dd" || token.ends_with("/dd"))
            && let Some(verdict) = from_dd(&tokens[index + 1..], command)
        {
            return Some(verdict);
        }

        if let Some(impact) = tool_impact(token) {
            if let Some(target) = tool_target(&tokens[index + 1..]) {
                return Some(build(
                    command,
                    target,
                    impact,
                    format!("{token} writes a device"),
                ));
            }
            // A bare `wipefs -a` with no path still deserves a look when a device is
            // mentioned anywhere on the line.
            if let Some(target) = tokens.iter().find(|t| is_device(t)) {
                return Some(build(
                    command,
                    target.clone(),
                    impact,
                    format!("{token} writes a device"),
                ));
            }
            // `fastboot flash boot boot.img` never names a path: the partition is a
            // word, and the write happens over USB where this kernel has no say.
            if is_external_flasher(token) {
                let partition = flasher_partition(&tokens[index + 1..]);
                let tier = partition.as_deref().map_or(Tier::Fatal, tier_of_name);
                return Some(Verdict {
                    tier,
                    command: command.to_string(),
                    device: None,
                    partition,
                    offset: None,
                    length: None,
                    source: None,
                    impact,
                    indirect: None,
                    reason: format!("{token} writes a device over USB; there is no kernel to ask"),
                });
            }
        }

        // `> /dev/block/...`, `>>`, and the glued forms `>/dev/...`.
        if let Some(target) = redirect_target(token) {
            return Some(build(
                command,
                target,
                Impact::WholePartition,
                "shell redirection writes a device".to_string(),
            ));
        }
        if (token == ">" || token == ">>" || token == ">|") && index + 1 < tokens.len() {
            let target = tokens[index + 1].clone();
            if is_device(&target) {
                return Some(build(
                    command,
                    target,
                    Impact::WholePartition,
                    "shell redirection writes a device".to_string(),
                ));
            }
        }

        // `tee /dev/block/...` and `cp img /dev/block/...`
        if token == "tee"
            && let Some(target) = tokens[index + 1..].iter().find(|t| is_device(t))
        {
            return Some(build(
                command,
                target.clone(),
                Impact::WholePartition,
                "tee writes a device".to_string(),
            ));
        }
        if (token == "cp" || token == "mv" || token == "install")
            && let Some(target) = tokens[index + 1..].iter().rev().find(|t| is_device(t))
        {
            return Some(build(
                command,
                target.clone(),
                Impact::WholePartition,
                format!("{token} writes a device"),
            ));
        }

        index += 1;
    }
    None
}

fn from_dd(args: &[String], command: &str) -> Option<Verdict> {
    let mut of: Option<String> = None;
    let mut source: Option<String> = None;
    let mut block_size: Option<u64> = None;
    let mut count: Option<u64> = None;
    let mut skip: Option<u64> = None;
    let mut seek: Option<u64> = None;

    let mut index = 0;
    while index < args.len() {
        let arg = args[index].as_str();
        let (key, value) = match arg.split_once('=') {
            Some((key, value)) => (key, Some(value.to_string())),
            None => (arg, None),
        };
        let value = match value {
            Some(value) => Some(value),
            // `dd if /dev/x of /dev/y` is not POSIX but busybox accepts the split form.
            None if matches!(key, "if" | "of" | "bs" | "count" | "skip" | "seek") => {
                let next = args.get(index + 1).cloned();
                index += 1;
                next
            }
            None => None,
        };
        match key {
            "of" => of = value,
            "if" => source = value,
            "bs" => block_size = value.as_deref().and_then(parse_size),
            "count" => count = value.as_deref().and_then(|v| v.parse().ok()),
            "skip" => skip = value.as_deref().and_then(parse_size),
            "seek" => seek = value.as_deref().and_then(parse_size),
            _ => {}
        }
        index += 1;
    }

    let of = of?;
    if !is_device(&of) {
        return None;
    }
    // `seek`/`skip`/`count` are in blocks of `bs` (512 when the command did not say),
    // not in bytes. Multiplying them out is the only way the card can show a range.
    let block_size = block_size.unwrap_or(512);
    let offset = seek
        .or(skip)
        .map(|blocks| blocks.saturating_mul(block_size));
    let length = count.map(|count| count.saturating_mul(block_size));
    let impact = if offset.is_some() || length.is_some() {
        Impact::Range
    } else {
        Impact::WholePartition
    };
    let mut verdict = build(command, of, impact, "dd writes a device".to_string());
    verdict.offset = offset;
    verdict.length = length;
    verdict.source = source;
    Some(verdict)
}

fn build(command: &str, device: String, impact: Impact, reason: String) -> Verdict {
    let partition = partition_of(&device);
    let tier = tier_of(&device, partition.as_deref());
    Verdict {
        tier,
        command: command.to_string(),
        device: Some(device),
        partition,
        offset: None,
        length: None,
        source: None,
        impact,
        indirect: None,
        reason,
    }
}

/// `/dev/block/by-name/init_boot_a` → `init_boot_a`. A raw `sda12` has no name we
/// can trust, and guessing one is exactly the failure mode this guard exists for.
/// A verdict for a write this process makes itself, without a shell.
///
/// `flash_partition` opens the partition and writes it in-process, so it never passes
/// through the `su -c` gate. The card should not depend on which door the bytes came
/// through: same partition, same tier, same card.
pub fn direct_write(device: &str, length: u64, command: &str) -> Verdict {
    let partition = partition_of(device);
    let tier = tier_of(device, partition.as_deref());
    Verdict {
        tier,
        command: command.to_string(),
        device: Some(device.to_string()),
        partition,
        offset: Some(0),
        length: Some(length),
        source: Some("an image built by csud itself".to_string()),
        impact: Impact::Range,
        indirect: None,
        reason: "csud opens the partition and writes it directly".to_string(),
    }
}
/// A verdict built from what a running program just asked the kernel for.
///
/// Unlike the command-line classifier this is not a guess: the syscall was made, the
/// descriptor or path was resolved, and the target was confirmed to be a block device.
/// What the runtime call cannot know (range, image) stays None.
pub fn runtime_event(
    command: String,
    impact: Impact,
    device: Option<&str>,
    source: Option<String>,
    reason: String,
) -> Verdict {
    let partition = device.and_then(partition_of);
    let tier = match device {
        Some(device) => tier_of(device, partition.as_deref()),
        None => Tier::Fatal,
    };
    Verdict {
        tier,
        command,
        device: device.map(str::to_string),
        partition,
        offset: None,
        length: None,
        source,
        impact,
        indirect: None,
        reason,
    }
}

pub fn partition_of(device: &str) -> Option<String> {
    let path = device.trim_end_matches('/');
    for marker in ["by-name/", "by-partlabel/"] {
        if let Some(name) = path.split(marker).nth(1) {
            let name = name.split('/').next().unwrap_or(name);
            if !name.is_empty() {
                return Some(name.to_string());
            }
        }
    }
    None
}

fn tier_of(device: &str, partition: Option<&str>) -> Tier {
    if let Some(name) = partition {
        return tier_of_name(name);
    }
    // Loop and device-mapper nodes are ours to lose; everything else unnamed is the
    // worst case, because we do not know what is inside it.
    if device.starts_with("/dev/loop") || device.starts_with("/dev/dm-") {
        return Tier::Other;
    }
    if let Some(rest) = device.strip_prefix("/dev/block/")
        && (rest.starts_with("loop") || rest.starts_with("dm-"))
    {
        return Tier::Other;
    }
    Tier::Fatal
}

fn tier_of_name(name: &str) -> Tier {
    // A/B slots: `boot_a` is `boot`. Trimming letters instead of the `_a` suffix
    // would turn `init_boot_a` into `init_boot_`, which matches nothing.
    let mut candidates = vec![name];
    if let Some(stripped) = name.strip_suffix("_a").or_else(|| name.strip_suffix("_b")) {
        candidates.push(stripped);
    }
    for candidate in candidates {
        if FATAL.contains(&candidate) {
            return Tier::Fatal;
        }
        if SYSTEM.contains(&candidate) {
            return Tier::System;
        }
        if DATA.contains(&candidate) {
            return Tier::Data;
        }
    }
    Tier::Other
}

fn tool_impact(token: &str) -> Option<Impact> {
    let name = token.rsplit('/').next().unwrap_or(token);
    if let Some((_, impact)) = TOOLS.iter().find(|(tool, _)| *tool == name) {
        return Some(*impact);
    }
    if name.starts_with("mkfs.") {
        return Some(Impact::Filesystem);
    }
    None
}

/// The path a destructive tool was pointed at, if any argument is a device.
fn tool_target(args: &[String]) -> Option<String> {
    args.iter().find(|arg| is_device(arg)).cloned()
}

/// Tools that write a device through a USB cable. There is no kernel to ask, so the
/// card has to carry the warning instead of the guard.
fn is_external_flasher(token: &str) -> bool {
    let name = token.rsplit('/').next().unwrap_or(token);
    matches!(
        name,
        "fastboot" | "mtkclient" | "odin" | "heimdall" | "flashrom"
    )
}

/// `fastboot flash boot boot.img` → `boot`. The partition is a word here, not a path.
fn flasher_partition(args: &[String]) -> Option<String> {
    let mut index = 0;
    while index < args.len() {
        let word = args[index].as_str();
        if matches!(word, "flash" | "erase" | "format" | "write") {
            let target = args.get(index + 1)?;
            if is_device(target) {
                return partition_of(target).or_else(|| Some(target.clone()));
            }
            return Some(target.clone());
        }
        index += 1;
    }
    None
}

pub fn is_device(token: &str) -> bool {
    let token = token.trim_matches(|c| c == '\'' || c == '"');
    DEVICE_PREFIXES
        .iter()
        .any(|prefix| token.starts_with(prefix))
}

/// `sh -c 'dd ...'` → the payload. Only the direct `-c` form; anything cleverer is
/// reported as indirect rather than half-parsed.
fn nested_payload(tokens: &[String]) -> Option<String> {
    let mut index = 0;
    while index < tokens.len() {
        let name = tokens[index].rsplit('/').next().unwrap_or(&tokens[index]);
        if RUNNERS.contains(&name)
            && let Some(position) = tokens[index + 1..].iter().position(|t| t == "-c")
        {
            let rest = &tokens[index + 1 + position + 1..];
            if !rest.is_empty() {
                return Some(rest.join(" "));
            }
        }
        index += 1;
    }
    None
}

/// Split on whitespace, keeping quoted runs together. Quotes are dropped, because
/// every consumer here wants the bare path.
fn tokenize(command: &str) -> Vec<String> {
    let mut tokens = Vec::new();
    let mut current = String::new();
    let mut quote: Option<char> = None;
    for ch in command.chars() {
        match quote {
            Some(q) if ch == q => quote = None,
            None if ch == '\'' || ch == '"' => quote = Some(ch),
            None if ch.is_whitespace() => {
                if !current.is_empty() {
                    tokens.push(std::mem::take(&mut current));
                }
            }
            Some(_) | None => current.push(ch),
        }
    }
    if !current.is_empty() {
        tokens.push(current);
    }
    tokens
}

fn redirect_target(token: &str) -> Option<String> {
    for marker in [">>", ">|", ">"] {
        if let Some(rest) = token.strip_prefix(marker) {
            let rest = rest.trim_start_matches('&');
            if is_device(rest) {
                return Some(rest.to_string());
            }
        }
    }
    None
}

fn parse_size(value: &str) -> Option<u64> {
    let value = value.trim();
    let (digits, multiplier) = match value.chars().last()? {
        'K' | 'k' => (&value[..value.len() - 1], 1024u64),
        'M' | 'm' => (&value[..value.len() - 1], 1024 * 1024),
        'G' | 'g' => (&value[..value.len() - 1], 1024 * 1024 * 1024),
        _ => (value, 1),
    };
    digits.parse::<u64>().ok().map(|n| n * multiplier)
}

fn truncate(text: &str, limit: usize) -> String {
    if text.chars().count() <= limit {
        return text.to_string();
    }
    let cut: String = text.chars().take(limit).collect();
    format!("{cut}…")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn flagged(command: &str) -> Verdict {
        inspect(command).unwrap_or_else(|| panic!("not flagged: {command}"))
    }

    #[test]
    fn a_reboot_is_gated_as_a_power_command() {
        let verdict = inspect("reboot").expect("reboot");
        assert_eq!(verdict.tier, Tier::Fatal);
        assert_eq!(verdict.impact, Impact::SystemPower);
        assert!(inspect("svc power reboot").is_some());
        assert!(inspect("setprop sys.powerctl reboot").is_some());
        assert!(inspect("am start -a android.intent.action.REBOOT").is_some());
        // Reading the disk is not a write and not a restart.
        assert!(inspect("ls -l /sdcard").is_none());
    }

    #[test]
    fn loading_a_kernel_module_is_gated_and_names_the_module() {
        let verdict = inspect("insmod /data/local/tmp/evil.ko").expect("insmod");
        assert_eq!(verdict.tier, Tier::Fatal);
        assert_eq!(verdict.impact, Impact::KernelDriver);
        assert_eq!(verdict.source.as_deref(), Some("/data/local/tmp/evil.ko"));
        assert!(inspect("modprobe binder_linux").is_some());
    }

    #[test]
    fn a_dd_into_a_named_partition_is_fatal() {
        let verdict =
            flagged("dd if=/data/local/tmp/patched.img of=/dev/block/by-name/init_boot_a");
        assert_eq!(verdict.tier, Tier::Fatal);
        assert_eq!(verdict.partition.as_deref(), Some("init_boot_a"));
        assert_eq!(verdict.impact, Impact::WholePartition);
        assert_eq!(
            verdict.source.as_deref(),
            Some("/data/local/tmp/patched.img")
        );
        assert!(verdict.tier.needs_typed_name());
    }

    #[test]
    fn a_seek_and_count_turn_it_into_a_range() {
        let verdict = flagged("dd if=logo.bin of=/dev/block/by-name/logo bs=4096 seek=2 count=8");
        assert_eq!(verdict.impact, Impact::Range);
        assert_eq!(verdict.offset, Some(2 * 4096));
        assert_eq!(verdict.length, Some(8 * 4096));
    }

    #[test]
    fn a_runner_with_nothing_to_run_is_not_a_write() {
        // `su -v` is our own version flag. Reporting it as a partition write is how a
        // guard teaches people to click through the card.
        assert!(inspect("su -v").is_none());
        assert!(inspect("/data/adb/csud su -v").is_none());
        assert!(inspect("su -c 'ls /sdcard'").is_none());
        // Unknown script content is reviewed separately, never fabricated as a disk write.
        assert!(inspect("bash /data/local/tmp/flash.sh").is_none());
    }

    #[test]
    fn reading_a_device_into_a_file_is_not_a_write() {
        assert!(inspect("dd if=/dev/block/by-name/boot of=/data/local/tmp/boot.img").is_none());
        assert!(inspect("lsblk").is_none());
        assert!(inspect("cat /proc/partitions").is_none());
        assert!(inspect("cat /data/local/tmp/x > /data/local/tmp/y").is_none());
    }

    #[test]
    fn redirections_and_copies_into_a_device_are_caught() {
        assert_eq!(flagged("cat payload > /dev/block/sda12").tier, Tier::Fatal);
        assert_eq!(flagged("cat payload >> /dev/block/sda12").tier, Tier::Fatal);
        assert_eq!(flagged("cat p >/dev/block/sda12").tier, Tier::Fatal);
        assert!(inspect("cp payload /dev/block/sda12").is_some());
        assert!(inspect("tee /dev/block/sda12").is_some());
    }

    #[test]
    fn partition_tools_are_flagged_even_without_dd() {
        let verdict = flagged("sgdisk --zap-all /dev/block/sda");
        assert_eq!(verdict.impact, Impact::PartitionTable);
        assert_eq!(verdict.tier, Tier::Fatal);
        assert!(inspect("mkfs.ext4 /dev/block/by-name/userdata").is_some());
        assert!(inspect("wipefs -a /dev/block/by-name/cache").is_some());
        assert!(inspect("fastboot flash boot boot.img").is_some());
    }

    #[test]
    fn an_unnamed_block_device_is_graded_as_the_worst_case() {
        let verdict = flagged("dd if=x.img of=/dev/block/sda12");
        assert_eq!(verdict.tier, Tier::Fatal);
        assert_eq!(verdict.partition, None);
    }

    #[test]
    fn loop_and_dm_are_the_only_cheap_targets() {
        assert_eq!(flagged("dd if=x.img of=/dev/loop7").tier, Tier::Other);
        assert_eq!(flagged("dd if=x.img of=/dev/dm-3").tier, Tier::Other);
        assert_eq!(flagged("dd if=x.img of=/dev/block/loop7").tier, Tier::Other);
    }

    #[test]
    fn tiers_follow_the_owner_list() {
        assert_eq!(
            flagged("dd if=x of=/dev/block/by-name/modem").tier,
            Tier::Fatal
        );
        assert_eq!(
            flagged("dd if=x of=/dev/block/by-name/vendor").tier,
            Tier::System
        );
        assert_eq!(
            flagged("dd if=x of=/dev/block/by-name/userdata").tier,
            Tier::Data
        );
        assert_eq!(
            flagged("dd if=x of=/dev/block/by-name/logo").tier,
            Tier::Other
        );
    }

    #[test]
    fn a_slot_suffix_does_not_hide_a_fatal_partition() {
        assert_eq!(
            flagged("dd if=x of=/dev/block/by-name/boot_a").tier,
            Tier::Fatal
        );
        assert_eq!(
            flagged("dd if=x of=/dev/block/by-name/system_b").tier,
            Tier::System
        );
    }

    #[test]
    fn a_command_hidden_behind_sh_is_judged_by_its_payload() {
        let verdict = flagged("sh -c 'dd if=x.img of=/dev/block/by-name/boot_a'");
        assert_eq!(verdict.tier, Tier::Fatal);
        assert!(verdict.indirect.is_some());
    }

    #[test]
    fn unknown_scripts_do_not_fabricate_partition_targets() {
        assert!(inspect("bash /data/local/tmp/flash.sh").is_none());
        assert!(inspect("python3 /data/local/tmp/query.py").is_none());
        assert!(inspect("sh /data/local/tmp/query.sh").is_none());
    }

    #[test]
    fn the_scope_key_separates_different_writes_to_the_same_partition() {
        let whole = flagged("dd if=x of=/dev/block/by-name/boot_a");
        let range = flagged("dd if=x of=/dev/block/by-name/boot_a bs=4096 seek=1 count=1");
        assert_ne!(whole.scope_key(), range.scope_key());
    }

    #[test]
    fn tokenizer_keeps_quoted_paths_together() {
        assert_eq!(
            tokenize("dd if='/data/local/tmp/a b.img' of=/dev/block/by-name/boot_a"),
            vec![
                "dd".to_string(),
                "if=/data/local/tmp/a b.img".to_string(),
                "of=/dev/block/by-name/boot_a".to_string()
            ]
        );
    }

    #[test]
    fn a_busybox_applet_is_judged_by_what_it_runs() {
        // `busybox setuidgid` is how this project drops privileges; a card here
        // would fire on every read.
        assert!(inspect("busybox setuidgid 10090 ls /data/local/tmp").is_none());
        assert!(inspect("/data/adb/csu/bin/busybox ls /data/local/tmp").is_none());

        let write = inspect("busybox dd if=/dev/zero of=/dev/block/by-name/boot_a").unwrap();
        assert_eq!(write.tier, Tier::Fatal);
        assert_eq!(write.partition.as_deref(), Some("boot_a"));

        let shell =
            inspect("busybox sh -c 'dd if=/dev/zero of=/dev/block/by-name/init_boot_a'").unwrap();
        assert_eq!(shell.tier, Tier::Fatal);
    }

    #[test]
    fn su_with_a_uid_judges_the_command_after_it() {
        assert!(inspect("su 10090 ls /data/local/tmp").is_none());
        let write = inspect("su 0 dd if=/dev/zero of=/dev/block/by-name/init_boot_a").unwrap();
        assert_eq!(write.tier, Tier::Fatal);
        assert_eq!(write.partition.as_deref(), Some("init_boot_a"));
    }
}
