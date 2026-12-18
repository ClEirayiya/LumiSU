//! What happens when the owner chooses the harshest setting: the write is not refused and
//! left to run again, it is stopped at the source.
//!
//! `consent` asks a question; this module answers it without asking. Two actions, in
//! this order:
//!
//! 1. Kill the process that asked and everything it started, deepest first, so a shell
//!    waiting on a pipeline cannot leave a writer behind. Our own process survives -
//!    it is the one that has to report what happened.
//! 2. Move the program that issued the write out of the way. Quarantine, not delete: the
//!    file is copied to a root-only directory and only then unlinked, so a mistake is
//!    recoverable and the log says where it went. System binaries (`/system`, `/vendor`,
//!    `/product`, `/apex`) are never touched - removing `dd` would break the device for
//!    everything, not just for this write.
//!
//! Every action appends one line to the security log, because "the manager killed my
//! script" needs an answer that survives the reboot.

use std::collections::HashMap;
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use anyhow::{Context, Result};

use crate::block_guard::Verdict;

/// Quarantined programs. Root-only, same reasoning as the consent directory: anything
/// that can read this can already read the partition.
const QUARANTINE: &str = "/data/adb/csu/quarantine";
const LOG: &str = "/data/adb/csu/security.log";
/// Keep the log readable rather than unbounded; trimmed by rewriting the tail.
const LOG_MAX: u64 = 256 * 1024;
/// Never killed, whatever the tree walk says: these are the processes whose death takes
/// the device with it, and none of them is the thing that opened the partition.
const PROTECTED_COMM: [&str; 7] = [
    "init",
    "system_server",
    "zygote",
    "zygote64",
    "adbd",
    "vold",
    "keystore2",
];

/// A program is only moved if it lives somewhere a person put it. System partitions are
/// read-only in practice, but checking costs nothing and a wrong unlink there is fatal.
const REMOVABLE_PREFIXES: [&str; 4] = ["/data/local/tmp/", "/sdcard/", "/storage/", "/data/media/"];

/// One line of the log, and one row in the manager's security panel.
pub fn log_line(kind: &str, verdict: &Verdict, detail: &str) -> String {
    let at = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    format!(
        "{at} {kind} tier={} target={} detail={detail}",
        verdict.tier.label(),
        verdict
            .partition
            .as_deref()
            .or(verdict.device.as_deref())
            .unwrap_or("?")
    )
}

fn append_log(line: &str) {
    let _ = fs::create_dir_all("/data/adb/csu");
    if let Ok(meta) = fs::metadata(LOG) {
        if meta.len() > LOG_MAX {
            if let Ok(text) = fs::read_to_string(LOG) {
                let keep = text.len().saturating_sub((LOG_MAX as usize) / 2);
                let tail = text.split_at(keep).1;
                let _ = fs::write(LOG, tail);
            }
        }
    }
    if let Ok(mut file) = fs::OpenOptions::new().create(true).append(true).open(LOG) {
        let _ = writeln!(file, "{line}");
    }
}

/// pid -> ppid for everything visible in /proc.
fn parents() -> HashMap<i32, i32> {
    let mut map = HashMap::new();
    let Ok(entries) = fs::read_dir("/proc") else {
        return map;
    };
    for entry in entries.flatten() {
        let name = entry.file_name();
        let Some(name) = name.to_str() else { continue };
        let Ok(pid) = name.parse::<i32>() else {
            continue;
        };
        let Ok(stat) = fs::read_to_string(format!("/proc/{pid}/stat")) else {
            continue;
        };
        // The second field is the command in parentheses and may contain spaces, so the
        // ppid is read after the closing parenthesis rather than by splitting the line.
        let Some(close) = stat.rfind(')') else {
            continue;
        };
        let rest: Vec<&str> = stat[close + 1..].split_whitespace().collect();
        if let Some(ppid) = rest.get(1).and_then(|value| value.parse::<i32>().ok()) {
            map.insert(pid, ppid);
        }
    }
    map
}

/// Every descendant of `root`, deepest last.
fn subtree(root: i32, map: &HashMap<i32, i32>) -> Vec<i32> {
    let mut children: HashMap<i32, Vec<i32>> = HashMap::new();
    for (pid, ppid) in map {
        children.entry(*ppid).or_default().push(*pid);
    }
    let mut order = Vec::new();
    let mut stack = vec![root];
    while let Some(pid) = stack.pop() {
        if pid <= 0 || order.contains(&pid) {
            continue;
        }
        order.push(pid);
        if let Some(kids) = children.get(&pid) {
            stack.extend(kids.iter().copied());
        }
    }
    order.reverse();
    order
}

fn cmdline(pid: i32) -> String {
    fs::read(format!("/proc/{pid}/cmdline"))
        .map(|bytes| {
            String::from_utf8_lossy(&bytes)
                .replace('\0', " ")
                .trim()
                .to_string()
        })
        .unwrap_or_default()
}

/// Identity is the uid resolved through packages.list, not the process name:
/// any app can put "me.weishu.claudsu" in its own command line, and only the
/// real manager uid is exempt from the behaviour guard and protected from kills.
fn is_manager(pid: i32) -> bool {
    uid_of(pid).is_some_and(crate::script_review::packages::is_manager_uid)
}

fn comm_of(pid: i32) -> String {
    fs::read_to_string(format!("/proc/{pid}/comm"))
        .map(|text| text.trim().to_string())
        .unwrap_or_default()
}

fn uid_of(pid: i32) -> Option<u32> {
    let status = fs::read_to_string(format!("/proc/{pid}/status")).ok()?;
    status
        .lines()
        .find_map(|line| line.strip_prefix("Uid:"))
        .and_then(|rest| rest.split_whitespace().next())
        .and_then(|value| value.parse().ok())
}

/// Kill the caller's tree, and the app that asked for root when there is one.
///
/// Two rules keep this from turning into a device-wide `kill -9`:
///
/// * The climb upwards stops at an app (`uid >= 10000`). From an `adb shell` the parent
///   is `adbd`, and killing its tree would end every shell on the phone.
/// * A root process is only killed when it is part of the shell the command came from.
///   `system_server`, `zygote` and friends are named explicitly, but the uid rule is the
///   one that matters: a root daemon that happens to be nearby is not the offender.
fn kill_tree(caller: i32, map: &HashMap<i32, i32>) -> Vec<i32> {
    let me = std::process::id() as i32;
    // `getppid()` is 1 once the shell that started this process is gone. Walking from
    // init is the whole device, which is not what "stop the process behind this write"
    // means.
    if caller <= 2 {
        return Vec::new();
    }
    let own = subtree(caller, map);
    let mut victims = own.clone();
    if let Some(parent) = map.get(&caller).copied() {
        if uid_of(parent).is_some_and(|uid| uid >= 10_000) {
            for pid in subtree(parent, map) {
                if !victims.contains(&pid) {
                    victims.push(pid);
                }
            }
        }
    }
    let mut killed = Vec::new();
    for pid in victims {
        if pid <= 2
            || pid == me
            || PROTECTED_COMM.contains(&comm_of(pid).as_str())
            || is_manager(pid)
        {
            continue;
        }
        if uid_of(pid) == Some(0) && !own.contains(&pid) {
            continue;
        }
        // SIGKILL: a script that traps SIGTERM is exactly the script this mode exists
        // for.
        if unsafe { libc::kill(pid, libc::SIGKILL) } == 0 {
            killed.push(pid);
        }
    }
    killed
}

/// Kill every process whose command line names one of the targets.
///
/// A batch write is one script driving several partitions, and each step is its own `su`
/// child: killing only the caller's tree leaves the next step running. Matching on the
/// target string is narrow on purpose - the shell that opened `/dev/block/loop6` is the
/// offender, `adbd` is not.
fn kill_matching(targets: &[String]) -> Vec<i32> {
    let me = std::process::id() as i32;
    let mut killed = Vec::new();
    // Our own ancestors are off limits: killing the shell we are running under turns the
    // process into an orphan, and an orphan's parent is init.
    let mut ancestors = std::collections::HashSet::new();
    let mut walk = me;
    for _ in 0..8 {
        let Some(parent) = fs::read_to_string(format!("/proc/{walk}/stat"))
            .ok()
            .and_then(|text| text.rsplit(')').next().map(str::to_string))
            .and_then(|rest| {
                rest.split_whitespace()
                    .next()
                    .and_then(|v| v.parse::<i32>().ok())
            })
        else {
            break;
        };
        if parent <= 1 || !ancestors.insert(parent) {
            break;
        }
        walk = parent;
    }
    let Ok(entries) = fs::read_dir("/proc") else {
        return killed;
    };
    for entry in entries.flatten() {
        let name = entry.file_name();
        let Ok(pid) = name.to_string_lossy().parse::<i32>() else {
            continue;
        };
        if pid <= 2
            || pid == me
            || ancestors.contains(&pid)
            || PROTECTED_COMM.contains(&comm_of(pid).as_str())
            || is_manager(pid)
        {
            continue;
        }
        let line = cmdline(pid);
        if line.is_empty() {
            continue;
        }
        if targets.iter().any(|target| line.contains(target.as_str()))
            && unsafe { libc::kill(pid, libc::SIGKILL) } == 0
        {
            killed.push(pid);
        }
    }
    killed
}

/// The file a person would point at: the first token that names one, skipping runners
/// and their options. `bash /data/local/tmp/flash.sh` yields the script, `dd of=...`
/// yields nothing.
fn program_of(command: &str) -> Option<PathBuf> {
    let tokens: Vec<&str> = command.split_whitespace().collect();
    for token in tokens {
        if token.starts_with('-') || token.contains('=') {
            continue;
        }
        if token.starts_with('/') {
            return Some(PathBuf::from(token));
        }
    }
    None
}

fn removable(path: &Path) -> bool {
    let text = path.to_string_lossy();
    if !REMOVABLE_PREFIXES
        .iter()
        .any(|prefix| text.starts_with(prefix))
    {
        return false;
    }
    match fs::symlink_metadata(path) {
        Ok(meta) => meta.file_type().is_file(),
        Err(_) => false,
    }
}

fn quarantine(path: &Path) -> Result<PathBuf> {
    fs::create_dir_all(QUARANTINE).with_context(|| format!("create {QUARANTINE}"))?;
    let _ = fs::set_permissions(
        QUARANTINE,
        std::os::unix::fs::PermissionsExt::from_mode(0o700),
    );
    let stamp = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    let name = path
        .file_name()
        .map(|n| n.to_string_lossy().to_string())
        .unwrap_or_else(|| "program".to_string());
    let target = PathBuf::from(format!("{QUARANTINE}/{stamp}-{name}"));
    fs::copy(path, &target).with_context(|| format!("copy {path:?}"))?;
    let _ = fs::set_permissions(&target, std::os::unix::fs::PermissionsExt::from_mode(0o400));
    fs::remove_file(path).with_context(|| format!("remove {path:?}"))?;
    Ok(target)
}

/// The whole response to one write, returning the sentences the manager shows.
pub fn terminate(verdict: &Verdict) -> Result<Vec<String>> {
    let mut notes = Vec::new();
    let me = std::process::id() as i32;
    let caller = unsafe { libc::getppid() } as i32;
    let map = parents();
    let killed = kill_tree(caller, &map);
    notes.push(if killed.is_empty() {
        "no process was still running".to_string()
    } else {
        format!(
            "terminated {} process(es): {}",
            killed.len(),
            killed
                .iter()
                .map(|p| p.to_string())
                .collect::<Vec<_>>()
                .join(" ")
        )
    });

    let mut removed = String::from("none");
    if let Some(program) = program_of(&verdict.command) {
        if removable(&program) {
            match quarantine(&program) {
                Ok(target) => {
                    removed = target.display().to_string();
                    notes.push(format!("quarantined {}", program.display()));
                }
                Err(e) => {
                    removed = format!("failed: {e:#}");
                    notes.push(format!("could not quarantine {}: {e:#}", program.display()));
                }
            }
        } else {
            removed = format!("kept {}", program.display());
            notes.push(format!(
                "{} was left alone: only files under /data/local/tmp, /sdcard and /storage are removable",
                program.display()
            ));
        }
    } else {
        notes.push("no program to quarantine: the command was built from a shell".to_string());
    }

    let detail = format!("pid={caller} killed={} removed={removed}", killed.len());
    append_log(&log_line("kill", verdict, &detail));
    let _ = me;
    Ok(notes)
}

/// Runtime kill decisions use the notification subject, never getppid() of the
/// detached guardian. Open pidfds before signalling and recheck start times so
/// a recycled numeric PID cannot select an unrelated process.
pub fn terminate_runtime(
    verdict: &Verdict,
    subject: &crate::consent::RuntimeSubject,
    targets: &[String],
) -> Result<Vec<String>> {
    use std::os::fd::{AsRawFd, FromRawFd, OwnedFd};
    anyhow::ensure!(subject.is_current(), "runtime kill subject expired");
    // Capture identity with topology, not a later recycled PID from parents().
    let mut map = HashMap::new();
    let mut identities = HashMap::new();
    for entry in fs::read_dir("/proc")?.flatten() {
        let Some(pid) = entry
            .file_name()
            .to_str()
            .and_then(|s| s.parse::<i32>().ok())
        else {
            continue;
        };
        let Ok(identity) = crate::consent::RuntimeSubject::capture(pid) else {
            continue;
        };
        let Ok(stat) = fs::read_to_string(format!("/proc/{pid}/stat")) else {
            continue;
        };
        let Some(parent_id) = stat
            .rsplit_once(')')
            .and_then(|(_, rest)| rest.split_whitespace().nth(1))
            .and_then(|s| s.parse::<i32>().ok())
        else {
            continue;
        };
        if identity.is_current() {
            map.insert(pid, parent_id);
            identities.insert(pid, identity);
        }
    }
    let ids = subtree(subject.tgid, &map);

    let mut pinned = Vec::new();
    for pid in ids {
        if pid <= 2
            || pid == std::process::id() as i32
            || PROTECTED_COMM.contains(&comm_of(pid).as_str())
            || is_manager(pid)
        {
            continue;
        }
        let Some(identity) = identities.get(&pid) else {
            continue;
        };
        let raw = unsafe { libc::syscall(libc::SYS_pidfd_open, pid, 0) };
        if raw < 0 {
            return Err(std::io::Error::last_os_error())
                .context("pin runtime kill target with pidfd");
        }
        let fd = unsafe { OwnedFd::from_raw_fd(raw as i32) };
        if identity.is_current() {
            pinned.push((pid, fd));
        }
    }
    anyhow::ensure!(
        subject.is_current(),
        "runtime kill subject changed before signalling"
    );
    let mut killed = Vec::new();
    for (pid, fd) in pinned {
        let rc = unsafe {
            libc::syscall(
                libc::SYS_pidfd_send_signal,
                fd.as_raw_fd(),
                libc::SIGKILL,
                std::ptr::null::<libc::siginfo_t>(),
                0,
            )
        };
        if rc == 0 {
            killed.push(pid);
        } else if std::io::Error::last_os_error().raw_os_error() != Some(libc::ESRCH) {
            return Err(std::io::Error::last_os_error())
                .context("signal pinned runtime kill target");
        }
    }
    let mut notes = vec![format!(
        "terminated notification pid {} tree: {killed:?}",
        subject.tgid
    )];
    if !targets.is_empty() {
        // No process is selected just because its argv happens to contain a
        // partition name. Other sessions still refuse their own batch requests.
        notes.push(
            "batch refusal retained; only verified subject descendants were signalled".into(),
        );
    }
    // A runtime notification proves a process, not a stable pathname. Do not
    // delete a potentially replaced file or mistake an interpreter for a script.
    notes.push("runtime executable not quarantined: pathname identity is not pinned".into());
    append_log(&log_line("runtime-kill", verdict, &notes.join("; ")));
    Ok(notes)
}

/// Stop a batch: every process still working on one of the targets, then the caller.
///
/// The other steps are killed first on purpose - the caller's tree dies last, so the
/// shells that were waiting for a card cannot outlive the decision that stopped them.
pub fn terminate_batch(verdict: &Verdict, targets: &[String]) -> Result<Vec<String>> {
    // The caller's tree first, while its parent is still known, then the other steps.
    let mut notes = terminate(verdict)?;
    let extra = kill_matching(targets);
    notes.push(if extra.is_empty() {
        format!(
            "no other step of this batch was still running ({} target(s) recorded)",
            targets.len()
        )
    } else {
        format!(
            "stopped {} other process(es) working on the same targets: {}",
            extra.len(),
            extra
                .iter()
                .map(|p| p.to_string())
                .collect::<Vec<_>>()
                .join(" ")
        )
    });
    append_log(&log_line(
        "batch",
        verdict,
        &format!("killed={}", extra.len()),
    ));
    Ok(notes)
}

/// Re-check the target of a command the gate just refused or killed.
///
/// A refusal stops the command we could see; it does not undo bytes that were already
/// on the disk. When the partition no longer matches the baseline, that is recorded as
/// a mismatch, which is what makes the manager warn and what stops a reboot.
pub fn recheck(verdict: &Verdict) {
    let Some(name) = verdict.partition.as_deref() else {
        return;
    };
    match crate::partitions::check_named(name) {
        Ok(None) => log::info!("after the refusal, {name} still matches the baseline"),
        Ok(Some(line)) => {
            log::warn!("after the refusal, {line}");
            let mut lines = crate::partitions::mismatch_lines();
            if !lines.iter().any(|seen| seen == &line) {
                lines.push(line.clone());
            }
            if let Err(e) = crate::partitions::write_state(false, &lines) {
                log::warn!("could not record the mismatch: {e:#}");
            }
            append_log(&log_line("recheck", verdict, &line));
        }
        Err(e) => log::warn!("could not re-check {name}: {e:#}"),
    }
}

/// Whether this command came from the manager itself.
///
/// The gate runs inside a `su` child, so the manager is never the direct parent: it is
/// one of the first few ancestors. Four levels covers `app -> su -> sh -> csud` and
/// stops before reaching `zygote`, which would make every app look like the manager.
pub fn ancestor_is_manager() -> bool {
    let mut pid = unsafe { libc::getppid() } as i32;
    for _ in 0..4 {
        if pid <= 1 {
            return false;
        }
        if is_manager(pid) {
            return true;
        }
        pid = parents().get(&pid).copied().unwrap_or(0);
    }
    false
}

/// The last `limit` log lines, newest last.
pub fn events(limit: usize) -> Result<Vec<String>> {
    let text = match fs::read_to_string(LOG) {
        Ok(text) => text,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(Vec::new()),
        Err(e) => return Err(e).with_context(|| format!("read {LOG}")),
    };
    let lines: Vec<&str> = text
        .lines()
        .filter(|line| !line.trim().is_empty())
        .collect();
    let start = lines.len().saturating_sub(limit);
    Ok(lines[start..]
        .iter()
        .map(|line| (*line).to_string())
        .collect())
}

/// One screenful for the manager's security panel.
pub fn status() -> String {
    let count = events(usize::MAX).map(|all| all.len()).unwrap_or(0);
    let quarantined = fs::read_dir(QUARANTINE)
        .map(|entries| entries.flatten().count())
        .unwrap_or(0);
    let mut out =
        format!("events: {count}\nquarantine: {quarantined}\nlog: {LOG}\ndir: {QUARANTINE}\n");
    for line in events(5).unwrap_or_default() {
        out.push_str(&format!("  {line}\n"));
    }
    out
}

/// Empty the log and the quarantine. The files are gone on purpose: a person who clears
/// the panel is saying they have read it.
pub fn clear() -> Result<String> {
    let mut removed = 0;
    if let Ok(entries) = fs::read_dir(QUARANTINE) {
        for entry in entries.flatten() {
            if fs::remove_file(entry.path()).is_ok() {
                removed += 1;
            }
        }
    }
    let _ = fs::remove_file(LOG);
    Ok(format!("forgot {removed} quarantined file(s) and the log"))
}

/// Put one quarantined file back where it came from is not attempted: the name carries
/// the timestamp, not the path. The manager offers the listing instead.
pub fn quarantine_list() -> Result<Vec<String>> {
    let mut out = Vec::new();
    if let Ok(entries) = fs::read_dir(QUARANTINE) {
        for entry in entries.flatten() {
            if let Ok(meta) = entry.metadata() {
                out.push(format!(
                    "{} {} bytes",
                    entry.file_name().to_string_lossy(),
                    meta.len()
                ));
            }
        }
    }
    out.sort();
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_program_is_the_first_path_on_the_line() {
        assert_eq!(
            program_of("bash /data/local/tmp/flash.sh --force"),
            Some(PathBuf::from("/data/local/tmp/flash.sh"))
        );
        assert_eq!(
            program_of("dd if=/dev/zero of=/dev/block/by-name/boot_a bs=512"),
            None
        );
        assert_eq!(
            program_of("sh -c '/data/local/tmp/x.sh'"),
            Some(PathBuf::from("/data/local/tmp/x.sh"))
        );
    }

    #[test]
    fn a_tree_walks_down_not_up() {
        let mut map = HashMap::new();
        map.insert(10, 1);
        map.insert(11, 10);
        map.insert(12, 11);
        map.insert(13, 1);
        let order = subtree(10, &map);
        assert_eq!(order, vec![12, 11, 10]);
    }
}
