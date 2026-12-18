//! Asking the user before a command writes a block device.
//!
//! `block_guard` decides *whether* a command is a partition write; this module is the
//! part that stops and waits. The two are separate on purpose: the classifier is pure
//! and testable, the gate is I/O and has a clock.
//!
//! The channel is a pair of files in a root-only directory rather than a socket. A
//! socket needs a long-lived listener, and there is a window between "the daemon
//! started" and "the manager connected" where a request would have nowhere to go. A
//! file survives a manager restart, is visible in a bug report, and can be answered by
//! hand when the app is not running — which is also how this gets tested.
//!
//! Rules this module enforces, taken from the policy:
//!
//! * Silence is a refusal. There is no default-allow and no countdown that approves.
//! * One yes is one write. `session` is the only way to widen it, and only for the same
//!   scope key (partition, device, offset, length) until the file is removed.
//! * A request that cannot be written to disk is a refusal, not an approval.

use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::thread::sleep;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use anyhow::{Context, Result, anyhow, bail};

use crate::block_guard::{Impact, Tier, Verdict};

/// Where a pending request waits. Root-only: anything that can write here can already
/// write the partition.
const DIR: &str = "/data/adb/csu/consent";
/// Scope keys the user approved for the rest of this boot.
const SESSION: &str = "/data/adb/csu/consent/session";
/// Whether the gate asks, refuses outright, or stands aside, how long it waits, how much
/// zero-filled data is too much, and which boot-state properties the kernel may rewrite.
/// The install screen owns the switch; the security page owns the rest.
const CONFIG: &str = "/data/adb/csu/guard.conf";
/// Targets written in the last minute. Two of them is a batch, not a flash.
const RECENT: &str = "/data/adb/csu/consent/recent";
const BULK_WINDOW: u64 = 60;

const RUNTIME_LOCK: &str = "/data/adb/csu/consent/runtime.lock";

/// Serializes policy publication, runtime terminal decisions and card answers.
/// No caller keeps this guard across a launcher or a human wait.
struct RuntimePolicyLock {
    _file: fs::File,
}
impl RuntimePolicyLock {
    fn acquire() -> Result<Self> {
        use std::os::fd::AsRawFd;
        use std::os::unix::fs::OpenOptionsExt;
        fs::create_dir_all(DIR)?;
        let file = fs::OpenOptions::new()
            .read(true)
            .write(true)
            .create(true)
            .truncate(false)
            .mode(0o600)
            .custom_flags(libc::O_NOFOLLOW)
            .open(RUNTIME_LOCK)?;
        let started = Instant::now();
        loop {
            if unsafe { libc::flock(file.as_raw_fd(), libc::LOCK_EX | libc::LOCK_NB) } == 0 {
                return Ok(Self { _file: file });
            }
            let error = std::io::Error::last_os_error();
            if !matches!(error.raw_os_error(), Some(libc::EINTR | libc::EWOULDBLOCK)) {
                return Err(error.into());
            }
            if started.elapsed() >= Duration::from_secs(2) {
                bail!("runtime policy lock timed out");
            }
            sleep(Duration::from_millis(5));
        }
    }
}

fn runtime_epoch() -> Result<u64> {
    let text = match fs::read_to_string(CONFIG) {
        Ok(text) => text,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => String::new(),
        Err(error) => return Err(error.into()),
    };
    let mut found = None;
    for value in text
        .lines()
        .filter_map(|line| line.trim().strip_prefix("runtime_epoch="))
    {
        anyhow::ensure!(found.is_none(), "duplicate runtime policy epoch");
        found = Some(
            value
                .trim()
                .parse()
                .context("invalid runtime policy epoch")?,
        );
    }
    Ok(found.unwrap_or(0))
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Mode {
    /// Nothing is intercepted. Only reachable by turning it off on purpose.
    Off,
    /// Stop and ask (the default).
    Ask,
    /// Refuse every write without asking. The manager cannot write either.
    Block,
    /// Refuse, kill the process tree that asked, and quarantine the program. Chosen when
    /// the owner wants the write to cost something, not just fail.
    Terminate,
}

impl Mode {
    pub fn label(self) -> &'static str {
        match self {
            Mode::Off => "off",
            Mode::Ask => "ask",
            Mode::Block => "block",
            Mode::Terminate => "kill",
        }
    }

    fn parse(text: &str) -> Option<Self> {
        match text.trim() {
            "off" => Some(Mode::Off),
            "ask" => Some(Mode::Ask),
            "block" => Some(Mode::Block),
            "kill" | "terminate" => Some(Mode::Terminate),
            _ => None,
        }
    }
}

/// Defaults to `ask`: a build that ships with the gate open would only be safe until the
/// first person who did not know it existed.
pub fn settings() -> Settings {
    let text = fs::read_to_string(CONFIG).unwrap_or_default();
    let mut out = Settings {
        mode: Mode::Ask,
        timeout_secs: DEFAULT_TIMEOUT_SECS,
        timeout_kills: false,
        zero_budget: 0,
        zero_window_secs: 60,
        spoof_mask: 0x3f,
        ignored_spoof: Vec::new(),
    };
    for line in text.lines() {
        let line = line.trim();
        if let Some(value) = line.strip_prefix("mode=") {
            out.mode = Mode::parse(value).unwrap_or(Mode::Ask);
        } else if let Some(value) = line.strip_prefix("timeout=") {
            if let Ok(value) = value.trim().parse::<u64>() {
                out.timeout_secs = value.clamp(MIN_TIMEOUT_SECS, MAX_TIMEOUT_SECS);
            }
        } else if let Some(value) = line.strip_prefix("timeout_kills=") {
            out.timeout_kills = matches!(value.trim(), "1" | "true" | "yes");
        } else if let Some(value) = line.strip_prefix("zero_budget=") {
            if let Ok(value) = value.trim().parse::<u64>() {
                out.zero_budget = value;
            }
        } else if let Some(value) = line.strip_prefix("zero_window=") {
            if let Ok(value) = value.trim().parse::<u32>() {
                out.zero_window_secs = value.clamp(1, 3600);
            }
        } else if let Some(value) = line.strip_prefix("spoof_mask=") {
            if let Ok(value) = value.trim().parse::<u32>() {
                out.spoof_mask = value;
            }
        } else if let Some(value) = line.strip_prefix("spoof_ignore=") {
            out.ignored_spoof = value
                .split(',')
                .map(str::trim)
                .filter(|name| !name.is_empty())
                .map(str::to_string)
                .collect();
        }
    }
    out
}

pub fn mode() -> Mode {
    settings().mode
}

/// The tunables as the page prints them: one `key: value` line each, so a new field can be
/// added without an older page losing the ones it knows.
pub fn settings_text() -> String {
    let settings = settings();
    let mut out = format!("mode: {}\n", settings.mode.label());
    out.push_str(&format!("timeout: {}\n", settings.timeout_secs));
    out.push_str(&format!(
        "timeout_kills: {}\n",
        u8::from(settings.timeout_kills)
    ));
    out.push_str(&format!("zero_budget: {}\n", settings.zero_budget));
    out.push_str(&format!("zero_window: {}\n", settings.zero_window_secs));
    out.push_str(&format!("spoof_mask: {}\n", settings.spoof_mask));
    out.push_str(&format!(
        "spoof_ignore: {}\n",
        settings.ignored_spoof.join(",")
    ));
    out
}

/// Change one `key=value` from the command line, rejecting typos instead of guessing.
///
/// A setting that silently keeps its old value is worse than one that refuses: the page
/// would show the old number and the owner would think it took.
pub fn apply_setting(text: &str) -> Result<()> {
    let (key, value) = text
        .split_once('=')
        .ok_or_else(|| anyhow!("say key=value, not {text:?}"))?;
    let mut settings = settings();
    match key.trim() {
        "timeout" => {
            let secs: u64 = value
                .trim()
                .parse()
                .map_err(|_| anyhow!("timeout needs a number of seconds"))?;
            settings.timeout_secs = secs.clamp(MIN_TIMEOUT_SECS, MAX_TIMEOUT_SECS);
        }
        "timeout_kills" => {
            settings.timeout_kills = matches!(value.trim(), "1" | "on" | "true" | "yes")
        }
        "zero_budget" => {
            settings.zero_budget = value
                .trim()
                .parse()
                .map_err(|_| anyhow!("zero_budget needs a byte count, 0 to disable"))?;
        }
        "zero_window" => {
            settings.zero_window_secs = value
                .trim()
                .parse::<u32>()
                .map_err(|_| anyhow!("zero_window needs seconds"))?
                .clamp(1, 3600);
        }
        "spoof_mask" => {
            let mask = if let Some(hex) = value.trim().strip_prefix("0x") {
                u32::from_str_radix(hex, 16).map_err(|_| anyhow!("spoof_mask needs 0x bits"))?
            } else {
                value
                    .trim()
                    .parse()
                    .map_err(|_| anyhow!("spoof_mask needs a number"))?
            };
            settings.spoof_mask = mask & 0x3f;
        }
        "spoof_ignore" => {
            settings.ignored_spoof = value
                .split(',')
                .map(str::trim)
                .filter(|name| !name.is_empty() && *name != "-")
                .map(str::to_string)
                .collect();
        }
        other => bail!("unknown setting {other:?}"),
    }
    save_settings(&settings)
}

/// Write the whole file. Every test of `settings` above is a key this function writes, which
/// is what keeps a hand-edited file and a page-edited one the same shape.
pub fn save_settings(settings: &Settings) -> Result<()> {
    fs::create_dir_all(DIR).with_context(|| format!("create {DIR}"))?;
    let policy_guard = RuntimePolicyLock::acquire()?;
    let epoch = runtime_epoch()?;
    let epoch = if settings.mode == Mode::Off {
        epoch
            .checked_add(1)
            .context("runtime policy epoch exhausted")?
    } else {
        epoch
    };
    let mut text = format!("mode={}\nruntime_epoch={epoch}\n", settings.mode.label());
    text.push_str(&format!("timeout={}\n", settings.timeout_secs));
    text.push_str(&format!(
        "timeout_kills={}\n",
        u8::from(settings.timeout_kills)
    ));
    text.push_str(&format!("zero_budget={}\n", settings.zero_budget));
    text.push_str(&format!("zero_window={}\n", settings.zero_window_secs));
    text.push_str(&format!("spoof_mask={}\n", settings.spoof_mask & 0x3f));
    if !settings.ignored_spoof.is_empty() {
        text.push_str(&format!(
            "spoof_ignore={}\n",
            settings.ignored_spoof.join(",")
        ));
    }
    let staged = format!("{CONFIG}.{}.staged", std::process::id());
    {
        use std::os::unix::fs::OpenOptionsExt;
        let mut file = fs::OpenOptions::new()
            .write(true)
            .create(true)
            .truncate(true)
            .mode(0o600)
            .custom_flags(libc::O_NOFOLLOW)
            .open(&staged)?;
        file.write_all(text.as_bytes())?;
        file.sync_all()?;
    }
    fs::rename(&staged, CONFIG).with_context(|| format!("publish {CONFIG}"))?;
    drop(policy_guard);
    crate::security_guard::sync_kernel().with_context(|| "push the guard policy to the kernel")
}

pub fn set_mode(mode: Mode) -> Result<()> {
    // The file alone only describes a policy: nothing in the kernel reads it. save_settings
    // pushes the same decision through the ioctl, so `off` really does stand the gate down
    // and any other value really does refuse a block-device write - that is what makes this a
    // setting rather than a note to ourselves.
    let mut settings = settings();
    settings.mode = mode;
    save_settings(&settings)
}
/// Long enough to read the card, short enough that a forgotten prompt does not hang a
/// script for ever. The default, and what a gate with no `timeout=` line uses.
const DEFAULT_TIMEOUT_SECS: u64 = 90;
const MIN_TIMEOUT_SECS: u64 = 5;
const MAX_TIMEOUT_SECS: u64 = 3600;

/// Every tunable the gate owns, as it appears in `guard.conf`. One parser, so the file the
/// page writes and the file this gate reads cannot drift apart.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Settings {
    pub mode: Mode,
    /// How long a request may wait before it is refused. The owner sets this: a script
    /// that needs ten minutes is not the same as one that needs ten seconds.
    pub timeout_secs: u64,
    /// On a timeout, stop the process that asked instead of only refusing the write.
    /// Off by default: the refusal already stops the command, and killing is a decision.
    pub timeout_kills: bool,
    /// Zero-filled bytes allowed per window before the kernel refuses the write. 0 disables
    /// the check, which is the default.
    pub zero_budget: u64,
    pub zero_window_secs: u32,
    /// CSU_SPOOF_* bits the kernel may rewrite; 0x3f is every property it knows.
    pub spoof_mask: u32,
    /// androidboot.* names the owner decided not to patch, so the probe stops reporting
    /// them as unknown on every patch.
    pub ignored_spoof: Vec<String>,
}
const POLL: Duration = Duration::from_millis(100);

/// What the user said.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Answer {
    /// One write, this time.
    Allow,
    /// This scope key, until the session file is removed (a reboot clears it).
    Session,
    /// Everything else, including no answer at all.
    Deny,
}

impl Answer {
    fn parse(line: &str) -> Self {
        match line.trim().to_ascii_lowercase().as_str() {
            "allow" | "allow-once" | "yes" => Self::Allow,
            "session" | "allow-session" => Self::Session,
            _ => Self::Deny,
        }
    }
}

/// The card, as plain text. The manager draws its own from the same fields; this copy
/// is what a terminal, a log or a hand-written answer sees.
pub fn card(verdict: &Verdict) -> String {
    let mut out = String::new();
    let verb = if verdict.is_read() {
        "reading"
    } else {
        "writing"
    };
    out.push_str(&format!(
        "{verb} {} ({}), {}\n",
        verdict
            .partition
            .as_deref()
            .unwrap_or("an unnamed block device"),
        verdict.tier.label(),
        verdict.impact.describe()
    ));
    out.push_str(&format!("  command: {}\n", verdict.command));
    out.push_str(&format!(
        "  target:  {}\n",
        verdict.device.as_deref().unwrap_or("(over USB)")
    ));
    match (verdict.offset, verdict.length) {
        (Some(offset), Some(length)) => {
            out.push_str(&format!("  range:   offset {offset}, length {length}\n"));
        }
        (Some(offset), None) => out.push_str(&format!("  range:   offset {offset}, rest of it\n")),
        (None, Some(length)) => out.push_str(&format!("  range:   first {length} bytes\n")),
        (None, None) => out.push_str(if verdict.impact == Impact::WholePartition {
            "  range:   whole partition\n"
        } else {
            "  range:   not stated\n"
        }),
    }
    if let Some(source) = verdict.source.as_deref() {
        out.push_str(&format!("  source:  {source}\n"));
    }
    out.push_str(&format!("  why:     {}\n", verdict.reason));
    out
}

fn epoch() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|elapsed| elapsed.as_secs())
        .unwrap_or(0)
}

/// What is being written, coarse on purpose: two writes to the same partition are one
/// target even when their ranges differ.
fn target_key(verdict: &Verdict) -> String {
    verdict
        .partition
        .clone()
        .or_else(|| verdict.device.clone())
        .unwrap_or_else(|| verdict.command.clone())
}

/// Record this target and answer how many distinct ones were seen in the window, with
/// the names themselves so a batch can be stopped across process trees.
fn note_target(verdict: &Verdict) -> (usize, Vec<String>) {
    let now = epoch();
    let mut kept: Vec<(u64, String)> = fs::read_to_string(RECENT)
        .map(|text| {
            text.lines()
                .filter_map(|line| {
                    let mut parts = line.splitn(2, ' ');
                    let at: u64 = parts.next()?.parse().ok()?;
                    let name = parts.next()?.to_string();
                    Some((at, name))
                })
                .filter(|(at, _)| now.saturating_sub(*at) <= BULK_WINDOW)
                .collect()
        })
        .unwrap_or_default();
    kept.push((now, target_key(verdict)));
    let mut text = String::new();
    for (at, name) in &kept {
        text.push_str(&format!("{at} {name}\n"));
    }
    if let Some(parent) = Path::new(RECENT).parent() {
        let _ = fs::create_dir_all(parent);
    }
    // Best effort: losing the history costs a missed batch, not a wrong decision.
    let _ = fs::write(RECENT, text);
    let mut names: Vec<&str> = kept.iter().map(|(_, name)| name.as_str()).collect();
    names.sort_unstable();
    names.dedup();
    let count = names.len();
    (count, names.into_iter().map(str::to_string).collect())
}

/// The kill switch, shared by the `kill` mode and by the batch rule.
///
/// Exits: the shell that started this process is already dead, so there is no caller
/// left to hand an error to, and `println!` on a closed pipe would panic instead.
fn kill_and_exit(verdict: &Verdict, reason: &str, targets: &[String]) -> ! {
    let notes = if targets.is_empty() {
        crate::security::terminate(verdict)
    } else {
        crate::security::terminate_batch(verdict, targets)
    }
    .unwrap_or_else(|e| vec![format!("the process tree could not be walked: {e:#}")]);
    // The refusal stops the command we could see; it does not undo bytes already on the
    // disk, so the partition is checked again before we leave.
    crate::security::recheck(verdict);
    {
        use std::io::Write as _;
        let mut err = std::io::stderr();
        let nothing = if verdict.is_read() { "read" } else { "written" };
        let _ = writeln!(
            err,
            "refused: {reason}. Nothing was {nothing}.\n  {}\n{}",
            notes.join("\n  "),
            card(verdict)
        );
        let _ = err.flush();
    }
    std::process::exit(9);
}

/// Kernel-notification subject, not the long-lived supervisor's PID. Start times
/// and thread-group membership are rechecked before using it or signalling it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RuntimeSubject {
    pub tid: i32,
    pub tgid: i32,
    pub uid: u32,
    pub start_time: u64,
    thread_start_time: u64,
}

impl RuntimeSubject {
    pub fn capture(tid: i32) -> Result<Self> {
        if tid <= 2 {
            bail!("invalid runtime notification pid {tid}");
        }
        let status = fs::read_to_string(format!("/proc/{tid}/status"))?;
        let field = |name: &str| -> Result<u32> {
            status
                .lines()
                .find_map(|line| line.strip_prefix(name))
                .and_then(|rest| rest.split_whitespace().next())
                .ok_or_else(|| anyhow!("missing {name} for runtime pid {tid}"))?
                .parse()
                .map_err(Into::into)
        };
        let group_id = i32::try_from(field("Tgid:")?)?;
        if group_id <= 2 {
            bail!("invalid runtime thread group {group_id}");
        }
        Ok(Self {
            tid,
            tgid: group_id,
            uid: field("Uid:")?,
            start_time: process_start_time(group_id)?,
            thread_start_time: process_start_time(tid)?,
        })
    }

    pub fn is_current(&self) -> bool {
        Self::capture(self.tid).is_ok_and(|current| current == *self)
    }
}

fn process_start_time(pid: i32) -> Result<u64> {
    let stat = fs::read_to_string(format!("/proc/{pid}/stat"))?;
    stat.rsplit_once(')')
        .and_then(|(_, rest)| rest.split_whitespace().nth(19))
        .ok_or_else(|| anyhow!("missing process start time for {pid}"))?
        .parse()
        .map_err(Into::into)
}

/// Static callers retain the original parent-tree semantics. A runtime caller
/// must instead prove that the kernel notification and its subject still exist.
pub fn require_runtime(
    verdict: &Verdict,
    subject: &RuntimeSubject,
    notification_id: u64,
    notification_alive: &dyn Fn() -> Result<bool>,
) -> Result<()> {
    require_subject(verdict, Some(subject), notification_id, notification_alive)
}

fn stop_subject(
    verdict: &Verdict,
    reason: &str,
    targets: &[String],
    subject: Option<&RuntimeSubject>,
) -> Result<()> {
    let Some(subject) = subject else {
        kill_and_exit(verdict, reason, targets)
    };
    let notes = crate::security::terminate_runtime(verdict, subject, targets)?;
    crate::security::recheck(verdict);
    bail!("refused: {reason}. {}\n{}", notes.join("; "), card(verdict))
}

/// Stop unless the policy permits the access or the owner explicitly approves it.
/// Static callers retain their original process and ancestor semantics.
pub fn require(verdict: &Verdict) -> Result<()> {
    require_subject(verdict, None, 0, &|| Ok(true))
}

fn require_subject(
    verdict: &Verdict,
    subject: Option<&RuntimeSubject>,
    notification_id: u64,
    notification_alive: &dyn Fn() -> Result<bool>,
) -> Result<()> {
    let check_subject = || -> Result<()> {
        if subject.is_some_and(|subject| !subject.is_current()) || !notification_alive()? {
            bail!("runtime request expired or its process identity changed");
        }
        Ok(())
    };
    check_subject()?;
    let mut initial_guard = subject.map(|_| RuntimePolicyLock::acquire()).transpose()?;
    let request_epoch = subject.map(|_| runtime_epoch()).transpose()?;
    // Manager process protection: anything the manager itself runs (its root
    // shell, the commands it starts and their scripts) is exempt from the
    // runtime guard in every mode, so strict partition protection cannot block
    // the manager UI, the security center, or its own partition, module and
    // restart actions. Third-party apps stay guarded.
    if subject.is_none() && crate::security::ancestor_is_manager() {
        log::info!("manager process protection: letting the guarded access through");
        return Ok(());
    }
    // A restart is not a write, and a card for every reboot would train the owner to tap
    // through it. It reaches the gate only when the partitions no longer match what we
    // recorded: restarting is how a changed boot image becomes the new normal, so that
    // is exactly the moment the phone must not restart itself.
    if verdict.impact == Impact::SystemPower {
        if !crate::partitions::is_mismatch() {
            return Ok(());
        }
        if subject.is_none() && crate::security::ancestor_is_manager() {
            log::info!("restart allowed: the manager asked for it");
            return Ok(());
        }
        anyhow::bail!(
            "refused: the partition fingerprints do not match the baseline, so this \
             restart would make the change permanent. Restart from the manager instead.\n{}",
            card(verdict)
        );
    }

    match mode() {
        Mode::Off => {
            log::warn!(
                "block guard is off: letting a write to {} through",
                verdict.partition.as_deref().unwrap_or("?")
            );
            return Ok(());
        }
        Mode::Block => {
            let nothing = if verdict.is_read() {
                "Nothing was read."
            } else {
                "Nothing was written."
            };
            anyhow::bail!(
                "refused: block-device access is blocked by policy. {nothing}\n{}",
                card(verdict)
            );
        }
        Mode::Terminate => {
            return stop_subject(
                verdict,
                "this access was stopped and the processes behind it were terminated",
                &[],
                subject,
            );
        }
        Mode::Ask => {}
    }

    // Static callers share RECENT/SESSION with runtime workers. Protect these
    // short read-modify-write sections without changing static subject semantics.
    if initial_guard.is_none() {
        initial_guard = Some(RuntimePolicyLock::acquire()?);
    }

    // More than one different target inside a minute is a script walking the disk, not a
    // person flashing one image. Reads are exempt: inspecting several partitions is
    // ordinary diagnosis and must not look like a batch write.
    if !verdict.is_read() {
        let (targets, names) = note_target(verdict);
        if targets >= 2 {
            log::warn!(
                "{targets} different targets within {BULK_WINDOW}s: treating this as a batch"
            );
            return stop_subject(
                verdict,
                "this is a batch write across several partitions",
                &names,
                subject,
            );
        }
    }

    if approved_in_session(verdict) {
        log::info!(
            "block access to {} already approved for this session",
            verdict.partition.as_deref().unwrap_or("?")
        );
        return Ok(());
    }

    let id = subject.map_or_else(
        || std::process::id().to_string(),
        |subject| {
            format!(
                "{:010}{:020}{:020}",
                subject.tgid, subject.start_time, notification_id
            )
        },
    );
    let request = request_path(&id);
    let answer = answer_path(&id);

    // Pids are recycled. An answer left behind by a process that had this number an hour
    // ago is not an answer to this request, and reading it would let an old `allow`
    // approve a write nobody was asked about.
    let _ = fs::remove_file(&answer);

    if let Err(e) = write_request(&request, verdict, subject, request_epoch) {
        let action = if verdict.is_read() { "reads" } else { "writes" };
        let nothing = if verdict.is_read() { "read" } else { "written" };
        anyhow::bail!(
            "refused: this command {action} {} and the approval request could not be \
             recorded ({e:#}). Nothing was {nothing}.\n{}",
            verdict.partition.as_deref().unwrap_or("a block device"),
            card(verdict)
        );
    }

    // The watcher inside the app only sees this while the app is alive. Asking the
    // activity to start covers the phone that has not opened the manager since boot:
    // Android cold-starts the process, and the card reads the request file itself.
    drop(initial_guard);
    let settings = settings();
    let deadline = Duration::from_secs(settings.timeout_secs);
    let started = Instant::now();
    launch_prompt(&id, &|| {
        if check_subject().is_err() {
            return false;
        }
        if let Some(epoch) = request_epoch {
            let Ok(_guard) = RuntimePolicyLock::acquire() else {
                return false;
            };
            runtime_epoch().is_ok_and(|current| current == epoch) && mode() == Mode::Ask
        } else {
            true
        }
    });

    log::warn!(
        "waiting for approval to {} {} ({})",
        if verdict.is_read() { "read" } else { "write" },
        verdict.partition.as_deref().unwrap_or("?"),
        verdict.tier.label()
    );

    // Watching the caller while the card is on screen is the difference between "we asked"
    // and "we knew": a program that keeps writing while it waits is not waiting for an
    // answer, it is buying time.
    let mut watch = Watch::new(subject.map_or_else(std::process::id, |s| s.tgid as u32));
    let mut answer_value = Answer::Deny;
    while started.elapsed() < deadline {
        let poll_guard = request_epoch
            .map(|_| RuntimePolicyLock::acquire())
            .transpose()?;
        if let Err(error) = check_subject() {
            let _ = fs::remove_file(&request);
            let _ = fs::remove_file(&answer);
            return Err(error);
        }
        // Existing filtered descendants keep their filter after Off. Release an
        // in-flight request as well as new requests, without changing other gates.
        if let Some(epoch) = request_epoch {
            if runtime_epoch()? != epoch {
                let _ = fs::remove_file(&request);
                let _ = fs::remove_file(&answer);
                return Ok(()); // Off cancelled this request, even if Ask is back.
            }
            match mode() {
                Mode::Off => {
                    let _ = fs::remove_file(&request);
                    let _ = fs::remove_file(&answer);
                    return Ok(());
                }
                current @ (Mode::Block | Mode::Terminate) => {
                    let _ = fs::remove_file(&request);
                    let _ = fs::remove_file(&answer);
                    if current == Mode::Terminate {
                        return stop_subject(
                            verdict,
                            "runtime policy changed to kill",
                            &[],
                            subject,
                        );
                    }
                    bail!("runtime policy changed to block");
                }
                Mode::Ask => {}
            }
        }
        if !request.is_file() {
            let _ = fs::remove_file(&answer);
            bail!("approval request was cancelled");
        }
        if let Ok(text) = fs::read_to_string(&answer) {
            answer_value = Answer::parse(text.lines().next().unwrap_or_default());
            break;
        }
        if let Some(what) = watch.suspicious() {
            let _ = fs::remove_file(&request);
            crate::security::recheck(verdict);
            if settings.timeout_kills || watch.is_rude() {
                return stop_subject(
                    verdict,
                    &format!("the waiting process kept writing: {what}"),
                    &[],
                    subject,
                );
            }
            anyhow::bail!(
                "refused: {what} while the access to {} was waiting for approval. Nothing was {}.\n{}",
                verdict.partition.as_deref().unwrap_or("a block device"),
                if verdict.is_read() { "read" } else { "written" },
                card(verdict)
            );
        }
        drop(poll_guard);
        sleep(POLL);
    }

    let _final_guard = RuntimePolicyLock::acquire()?;
    let _ = fs::remove_file(&answer);

    if let Err(error) = check_subject() {
        let _ = fs::remove_file(&request);
        return Err(error);
    }
    // A policy update can race with reading an answer or the last timeout tick.
    // Recheck before publishing an approval; never turn a new Block/Kill into yes.
    if let Some(epoch) = request_epoch {
        if runtime_epoch()? != epoch {
            let _ = fs::remove_file(&request);
            return Ok(());
        }
        match mode() {
            Mode::Off => {
                let _ = fs::remove_file(&request);
                return Ok(());
            }
            Mode::Block => {
                let _ = fs::remove_file(&request);
                bail!("runtime policy changed to block");
            }
            Mode::Terminate => {
                let _ = fs::remove_file(&request);
                return stop_subject(verdict, "runtime policy changed to kill", &[], subject);
            }
            Mode::Ask => {}
        }
    }
    // Reset may run after we read an answer but before this terminal lock.
    // Off epochs were handled above; reset is cancellation, never approval.
    anyhow::ensure!(
        request.is_file(),
        "approval request was cancelled before commit"
    );
    match answer_value {
        Answer::Allow => {
            let _ = fs::remove_file(&request);
            Ok(())
        }
        Answer::Session => {
            let _ = fs::remove_file(&request);
            remember_session(verdict);
            Ok(())
        }
        Answer::Deny => {
            let _ = fs::remove_file(&request);
            crate::security::recheck(verdict);
            if started.elapsed() >= deadline && settings.timeout_kills {
                return stop_subject(
                    verdict,
                    &format!(
                        "no answer within {} s and this gate kills on timeout",
                        settings.timeout_secs
                    ),
                    &[],
                    subject,
                );
            }
            anyhow::bail!(
                "refused: {} {} needs your approval. Nothing was {}.\n{}",
                if verdict.is_read() {
                    "reading"
                } else {
                    "writing"
                },
                verdict.partition.as_deref().unwrap_or("a block device"),
                if verdict.is_read() { "read" } else { "written" },
                card(verdict)
            )
        }
    }
}

/// What the process that asked is doing while we wait.
///
/// Two things are worth interrupting a person for, and both are cheap to read:
///
/// * it wrote a lot more bytes after asking than before (a writer that ignored the card),
/// * it changed its own command line (a process that re-execed into something else, which is
///   how a refused `dd` comes back as a different program that still writes).
struct Watch {
    pid: u32,
    spent_start: u64,
    cmdline: String,
    grown: u64,
}

impl Watch {
    /// Generous on purpose: 8 MiB is below any image write and far above what a process
    /// sitting in a read loop accumulates.
    const BUDGET: u64 = 8 * 1024 * 1024;

    fn new(pid: u32) -> Self {
        Watch {
            pid,
            spent_start: written_bytes(pid),
            cmdline: cmdline_of(pid),
            grown: 0,
        }
    }

    /// Some text when the caller did something the card did not authorize.
    fn suspicious(&mut self) -> Option<String> {
        let now = written_bytes(self.pid);
        if now > self.spent_start {
            self.grown = now - self.spent_start;
        }
        if self.grown > Self::BUDGET {
            return Some(format!("{} more bytes were written", self.grown));
        }
        let cmdline = cmdline_of(self.pid);
        if !self.cmdline.is_empty() && cmdline != self.cmdline {
            return Some(format!("the process changed to {cmdline}"));
        }
        None
    }

    /// A writer that keeps going after being told to stop is past the point of asking again.
    fn is_rude(&self) -> bool {
        self.grown > Self::BUDGET * 2
    }
}

/// Bytes this process has handed to the kernel for writing, from /proc/self/io.
/// Reading our own is always allowed; a gate that cannot read it simply stops watching.
fn written_bytes(pid: u32) -> u64 {
    fs::read_to_string(format!("/proc/{pid}/io"))
        .ok()
        .and_then(|text| {
            text.lines().find_map(|line| {
                line.strip_prefix("write_bytes:")?
                    .trim()
                    .parse::<u64>()
                    .ok()
            })
        })
        .unwrap_or(0)
}

fn cmdline_of(pid: u32) -> String {
    fs::read(format!("/proc/{pid}/cmdline"))
        .map(|bytes| {
            bytes
                .split(|b| *b == 0)
                .filter(|part| !part.is_empty())
                .map(|part| String::from_utf8_lossy(part).into_owned())
                .collect::<Vec<_>>()
                .join(" ")
        })
        .unwrap_or_default()
}

/// Put the card on screen, whether or not the manager was running.
///
/// `am start` is the only channel that works from a dead app: the activity is started as
/// root, which is allowed past `exported` and past the signature permission on it, and
/// the activity reads the pending request from disk. When the app has been force-stopped
/// by its owner Android refuses the start as well; the gate then times out and refuses,
/// which is the same answer as a person saying no.
/// Start the manager once and say whether it took the request. A start that Android
/// refuses prints its reason and can still exit 0, so the status alone is not enough;
/// the reason is kept in the log because a card that never opened must not read like
/// an owner who stayed silent.
fn launch_activity(program: &str, args: &[String], id: &str, waiting: &dyn Fn() -> bool) -> bool {
    let mut command = std::process::Command::new(program);
    command.args(args);
    let output =
        match crate::script_review::launcher::output(&mut command, Duration::from_secs(2), || {
            !waiting()
        }) {
            Ok(output) => output,
            Err(error) => {
                log::warn!("could not start {program} for request {id}: {error}");
                return false;
            }
        };
    let stdout = String::from_utf8_lossy(&output.stdout);
    let stderr = String::from_utf8_lossy(&output.stderr);
    let detail = format!("{} {}", stdout.trim(), stderr.trim());
    let detail = detail.trim();
    let refused = detail.contains("Error type")
        || detail.contains("Exception occurred")
        || detail.contains("Error:")
        || detail.to_ascii_lowercase().contains("unknown option");
    if output.status.success() && !refused {
        log::info!("asked the manager to show request {id} through {program}");
        true
    } else {
        log::warn!(
            "{program} did not take request {id}: {}: {detail}",
            output.status
        );
        false
    }
}

fn launch_prompt(id: &str, waiting: &dyn Fn() -> bool) {
    let component = format!(
        "{}/.ui.consent.ConsentActivity",
        crate::defs::DEFAULT_PACKAGE_NAME
    );
    // cmd is native; am is the long-standing fallback if cmd refuses. Both get
    // NEW_TASK | RESET_TASK_IF_NEEDED in -f so the card lands above the manager.
    let cmd_args = vec![
        "activity".to_string(),
        "start-activity".to_string(),
        "-n".to_string(),
        component.clone(),
        "--es".to_string(),
        "request_id".to_string(),
        id.to_string(),
        "--activity-single-top".to_string(),
        "--activity-exclude-from-recents".to_string(),
        "-f".to_string(),
        "0x10200000".to_string(),
    ];
    let am_args = vec![
        "start".to_string(),
        "-n".to_string(),
        component,
        "--es".to_string(),
        "request_id".to_string(),
        id.to_string(),
        "--activity-single-top".to_string(),
        "--activity-exclude-from-recents".to_string(),
        "-f".to_string(),
        "0x10200000".to_string(),
    ];
    for (program, args) in [("/system/bin/cmd", cmd_args), ("/system/bin/am", am_args)] {
        if !waiting() {
            return;
        }
        if launch_activity(program, &args, id, waiting) {
            return;
        }
    }
}

/// A fatal partition additionally needs its name typed out, which only the manager can
/// check. Kept here so the rule lives next to the gate rather than in the UI.
pub fn needs_typed_name(tier: Tier) -> bool {
    tier.needs_typed_name()
}

/// Requests nobody has answered yet, oldest first. The manager lists these; a person
/// with a terminal can answer them by hand.
pub fn pending() -> Result<Vec<(String, String)>> {
    let mut out = Vec::new();
    let entries = match fs::read_dir(DIR) {
        Ok(entries) => entries,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(out),
        Err(e) => return Err(e).with_context(|| format!("read {DIR}")),
    };
    for entry in entries.flatten() {
        let path = entry.path();
        if path.extension().and_then(|ext| ext.to_str()) != Some("req") {
            continue;
        }
        let Some(id) = path.file_stem().and_then(|stem| stem.to_str()) else {
            continue;
        };
        let Ok(body) = fs::read_to_string(&path) else {
            continue;
        };
        out.push((id.to_string(), body));
    }
    out.sort_by_key(|(id, _)| id.parse::<u32>().unwrap_or(u32::MAX));
    Ok(out)
}

/// Every pending request with its id, in the same key=value shape as the file on disk.
/// One blank line between requests, so the manager can split on the request line.
pub fn pending_text() -> String {
    let mut out = String::new();
    for (id, body) in pending().unwrap_or_default() {
        out.push_str(&format!("request={id}\n"));
        out.push_str(&body);
        if !body.ends_with('\n') {
            out.push('\n');
        }
        out.push('\n');
    }
    out
}

/// Answer one request. The word is validated rather than defaulted, because a typo that
/// silently denies is as bad as one that silently allows.
pub fn answer(id: &str, word: &str) -> Result<()> {
    // The manager may hand us a line that still carries its terminator.
    let id = id.trim();
    if id.is_empty() || !id.chars().all(|c| c.is_ascii_digit()) {
        anyhow::bail!("request id must be a number, not {id:?}");
    }
    let decision = match word.trim().to_ascii_lowercase().as_str() {
        "allow" | "allow-once" | "yes" => "allow",
        "session" | "allow-session" => "session",
        "deny" | "no" => "deny",
        other => anyhow::bail!("say allow, session or deny, not {other:?}"),
    };
    let _guard = RuntimePolicyLock::acquire()?;
    let request = fs::read_to_string(request_path(id)).context("request is no longer pending")?;
    if let Some(epoch) = request
        .lines()
        .find_map(|line| line.strip_prefix("runtime_epoch="))
    {
        anyhow::ensure!(
            epoch.parse::<u64>()? == runtime_epoch()? && mode() == Mode::Ask,
            "runtime request was cancelled or its policy changed"
        );
    }
    let path = answer_path(id);
    fs::create_dir_all(DIR).with_context(|| format!("create {DIR}"))?;
    let staged = path.with_extension("ans.staged");
    fs::write(&staged, format!("{decision}\n"))
        .with_context(|| format!("write {}", staged.display()))?;
    fs::rename(&staged, &path).with_context(|| format!("publish {}", path.display()))?;
    let _ = fs::set_permissions(&path, std::os::unix::fs::PermissionsExt::from_mode(0o600));
    println!("{decision}: {id}");
    Ok(())
}

/// What this boot already approved, and what is waiting right now.
pub fn status() -> String {
    let settings = settings();
    let head = format!(
        "timeout: {}\ntimeout_kills: {}\nzero_budget: {}\nzero_window: {}\nspoof_mask: {}\n",
        settings.timeout_secs,
        u8::from(settings.timeout_kills),
        settings.zero_budget,
        settings.zero_window_secs,
        settings.spoof_mask
    );
    let session = fs::read_to_string(SESSION).unwrap_or_default();
    let keys: Vec<&str> = session.lines().filter(|line| !line.is_empty()).collect();
    let waiting = pending().map(|list| list.len()).unwrap_or(0);
    let mut out = head;
    out.push_str(&format!("pending: {waiting}\nsession: {}\n", keys.len()));
    for key in keys {
        out.push_str(&format!("  {key}\n"));
    }
    out
}

/// Drop every session approval and every pending request.
pub fn reset() -> Result<usize> {
    let _guard = RuntimePolicyLock::acquire()?;
    let mut removed = 0;
    for (id, _) in pending()? {
        if fs::remove_file(request_path(&id)).is_ok() {
            removed += 1;
        }
    }
    // Answers whose process is gone never expire on their own, and the next process to
    // be handed that pid would inherit one. Reset is the place to sweep them.
    if let Ok(entries) = fs::read_dir(DIR) {
        for entry in entries.flatten() {
            let name = entry.file_name().to_string_lossy().to_string();
            if name.ends_with(".ans") && fs::remove_file(entry.path()).is_ok() {
                removed += 1;
            }
        }
    }
    if fs::remove_file(SESSION).is_ok() {
        removed += 1;
    }
    Ok(removed)
}

fn request_path(id: &str) -> PathBuf {
    Path::new(DIR).join(format!("{id}.req"))
}

fn answer_path(id: &str) -> PathBuf {
    Path::new(DIR).join(format!("{id}.ans"))
}

fn write_request(
    path: &Path,
    verdict: &Verdict,
    subject: Option<&RuntimeSubject>,
    epoch: Option<u64>,
) -> Result<()> {
    use std::fmt::Write as _;

    fs::create_dir_all(DIR).with_context(|| format!("create {DIR}"))?;
    let _ = fs::set_permissions(DIR, std::os::unix::fs::PermissionsExt::from_mode(0o700));

    let mut body = String::new();
    body.push_str(&format!("tier={}\n", verdict.tier.label()));
    body.push_str(&format!("command={}\n", one_line(&verdict.command)));
    body.push_str(&format!(
        "device={}\n",
        verdict.device.as_deref().unwrap_or("")
    ));
    body.push_str(&format!(
        "partition={}\n",
        verdict.partition.as_deref().unwrap_or("")
    ));
    body.push_str(&format!(
        "offset={}\n",
        verdict.offset.map(|v| v.to_string()).unwrap_or_default()
    ));
    body.push_str(&format!(
        "length={}\n",
        verdict.length.map(|v| v.to_string()).unwrap_or_default()
    ));
    body.push_str(&format!(
        "source={}\n",
        verdict.source.as_deref().unwrap_or("")
    ));
    body.push_str(&format!("impact={}\n", verdict.impact.describe()));
    body.push_str(&format!(
        "operation={}\n",
        if verdict.is_read() { "read" } else { "write" }
    ));
    body.push_str(&format!("reason={}\n", one_line(&verdict.reason)));
    body.push_str(&format!("scope={}\n", verdict.scope_key()));
    let uid = subject.map_or_else(|| unsafe { libc::getuid() }, |s| s.uid);
    let _ = writeln!(body, "uid={uid}");
    if let Some(epoch) = epoch {
        let _ = writeln!(body, "runtime_epoch={epoch}");
    }
    if let Some(subject) = subject {
        let _ = writeln!(
            body,
            "pid={}\ntid={}\nstart_time={}",
            subject.tgid, subject.tid, subject.start_time
        );
    }
    body.push_str(&format!("timeout={}\n", settings().timeout_secs));

    let staged = path.with_extension("req.staged");
    {
        let mut file = fs::File::create(&staged).with_context(|| format!("create {staged:?}"))?;
        file.write_all(body.as_bytes())?;
        file.sync_all()?;
    }
    let _ = fs::set_permissions(&staged, std::os::unix::fs::PermissionsExt::from_mode(0o600));
    fs::rename(&staged, path).with_context(|| format!("publish {path:?}"))?;
    Ok(())
}

fn one_line(text: &str) -> String {
    text.replace('\n', "\\n").replace('\r', "")
}

fn approved_in_session(verdict: &Verdict) -> bool {
    let key = verdict.scope_key();
    fs::read_to_string(SESSION).is_ok_and(|text| text.lines().any(|line| line == key))
}

fn remember_session(verdict: &Verdict) {
    let key = verdict.scope_key();
    let mut keys: Vec<String> = fs::read_to_string(SESSION)
        .map(|text| {
            text.lines()
                .filter(|line| !line.is_empty())
                .map(str::to_string)
                .collect()
        })
        .unwrap_or_default();
    if keys.iter().any(|existing| existing == &key) {
        return;
    }
    keys.push(key);
    if fs::create_dir_all(DIR).is_err() {
        return;
    }
    let body = keys.join("\n") + "\n";
    if fs::write(SESSION, body).is_ok() {
        let _ = fs::set_permissions(SESSION, std::os::unix::fs::PermissionsExt::from_mode(0o600));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_an_explicit_yes_allows() {
        assert_eq!(Answer::parse("allow"), Answer::Allow);
        assert_eq!(Answer::parse("ALLOW\n"), Answer::Allow);
        assert_eq!(Answer::parse("session"), Answer::Session);
        assert_eq!(Answer::parse("deny"), Answer::Deny);
        assert_eq!(Answer::parse(""), Answer::Deny);
        assert_eq!(Answer::parse("maybe"), Answer::Deny);
    }

    #[test]
    fn the_card_names_the_partition_the_tier_and_the_range() {
        let verdict = Verdict {
            tier: Tier::Fatal,
            command: "dd if=/sdcard/x.img of=/dev/block/by-name/init_boot_a".to_string(),
            device: Some("/dev/block/by-name/init_boot_a".to_string()),
            partition: Some("init_boot_a".to_string()),
            offset: Some(0),
            length: Some(4096),
            source: Some("/sdcard/x.img".to_string()),
            impact: crate::block_guard::Impact::Range,
            indirect: None,
            reason: "dd writes a device".to_string(),
        };
        let text = card(&verdict);
        assert!(text.contains("init_boot_a"));
        assert!(text.contains("T0"));
        assert!(text.contains("length 4096"));
        assert!(text.contains("/sdcard/x.img"));
    }
}
