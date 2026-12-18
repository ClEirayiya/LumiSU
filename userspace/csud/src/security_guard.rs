//! The policy half of the security console.
//!
//! Files live under `/data/adb/csu/`: `security.mode`, `security.rules` and `security.log`. The
//! kernel keeps the table in memory and a ring of decisions; every mutation here is pushed to it
//! and every read of the log first drains the ring, so what the manager prints is what the kernel
//! saw - not a copy of the request.
//!
//! `check` runs the same matching rules the kernel runs, so an operator can ask "would this load be
//! allowed" without attempting it. The enforcement itself happens in the kernel hook.

use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};

use anyhow::{Context, Result, anyhow, bail};
use sha256::digest_file;

use crate::csucalls;

pub const MODE_OBSERVE: u32 = 0;
pub const MODE_ENFORCE: u32 = 1;

pub const KIND_MODULE: u32 = 1;
pub const KIND_POWER: u32 = 2;
pub const KIND_BLOCK: u32 = 3;

const RULE_ONCE: u32 = 1 << 0;

pub const VERDICT_RECORD: u32 = 0;
pub const VERDICT_REFUSE: u32 = 1;
pub const VERDICT_TERMINATE: u32 = 2;

fn dir() -> PathBuf {
    PathBuf::from("/data/adb/csu")
}

fn mode_path() -> PathBuf {
    dir().join("security.mode")
}

fn rules_path() -> PathBuf {
    dir().join("security.rules")
}

fn log_path() -> PathBuf {
    dir().join("security.log")
}

#[derive(Clone, Debug)]
pub struct Rule {
    pub kind: u32,
    pub subject: String,
    pub sha256: Option<String>,
    pub allow: bool,
    pub once: bool,
    /// What a refusal costs the caller; 0 derives it from the class and the mode.
    pub verdict: u32,
}

impl Rule {
    fn to_json(&self) -> serde_json::Value {
        serde_json::json!({
            "kind": kind_tag(self.kind),
            "subject": self.subject,
            "sha256": self.sha256,
            "allow": self.allow,
            "once": self.once,
            "verdict": self.verdict,
        })
    }

    fn from_json(value: &serde_json::Value) -> Option<Rule> {
        let kind = match value.get("kind")?.as_str()? {
            "MODULE_LOAD" | "module" | "MODULE" => KIND_MODULE,
            "POWER" | "power" => KIND_POWER,
            "BLOCK" | "block" => KIND_BLOCK,
            _ => return None,
        };
        let subject = value.get("subject")?.as_str()?.to_string();
        if subject.is_empty() {
            return None;
        }
        Some(Rule {
            kind,
            subject,
            sha256: value
                .get("sha256")
                .and_then(|v| v.as_str())
                .map(|v| v.to_string())
                .filter(|v| !v.is_empty() && v != "null"),
            allow: value.get("allow").and_then(|v| v.as_bool()).unwrap_or(true),
            once: value.get("once").and_then(|v| v.as_bool()).unwrap_or(false),
            verdict: value.get("verdict").and_then(|v| v.as_u64()).unwrap_or(0) as u32,
        })
    }
}

pub fn load_mode() -> u32 {
    match fs::read_to_string(mode_path()) {
        Ok(text) if text.trim() == "enforce" => MODE_ENFORCE,
        _ => MODE_OBSERVE,
    }
}

pub fn load_rules() -> Vec<Rule> {
    let Ok(text) = fs::read_to_string(rules_path()) else {
        return Vec::new();
    };
    let Ok(value) = serde_json::from_str::<serde_json::Value>(&text) else {
        return Vec::new();
    };
    let Some(items) = value.as_array() else {
        return Vec::new();
    };
    items.iter().filter_map(Rule::from_json).collect()
}

fn save_rules(rules: &[Rule]) -> Result<()> {
    fs::create_dir_all(dir()).with_context(|| format!("mkdir {}", dir().display()))?;
    let items: Vec<serde_json::Value> = rules.iter().map(|rule| rule.to_json()).collect();
    let text = serde_json::to_string_pretty(&serde_json::Value::Array(items))?;
    fs::write(rules_path(), text + "\n").with_context(|| "write security.rules")?;
    Ok(())
}

fn save_mode(mode: u32) -> Result<()> {
    fs::create_dir_all(dir()).with_context(|| format!("mkdir {}", dir().display()))?;
    let text = if mode == MODE_ENFORCE {
        "enforce\n"
    } else {
        "observe\n"
    };
    fs::write(mode_path(), text).with_context(|| "write security.mode")?;
    Ok(())
}

fn hash_prefix(hex: &str) -> Option<[u8; 16]> {
    let hex = hex.trim();
    if hex.len() < 32 {
        return None;
    }
    let mut out = [0u8; 16];
    for (i, slot) in out.iter_mut().enumerate() {
        *slot = u8::from_str_radix(&hex[i * 2..i * 2 + 2], 16).ok()?;
    }
    Some(out)
}

fn to_kernel(rules: &[Rule]) -> Vec<csucalls::KernelRule> {
    rules
        .iter()
        .map(|rule| {
            let mut subject = [0u8; 64];
            for (i, b) in rule.subject.as_bytes().iter().take(63).enumerate() {
                subject[i] = *b;
            }
            csucalls::KernelRule {
                kind: rule.kind,
                flags: if rule.once { RULE_ONCE } else { 0 },
                allow: rule.allow,
                verdict: rule.verdict,
                hash: rule
                    .sha256
                    .as_deref()
                    .and_then(hash_prefix)
                    .unwrap_or([0u8; 16]),
                subject,
            }
        })
        .collect()
}

pub fn push(mode: u32, rules: &[Rule]) -> Result<()> {
    csucalls::security_push(mode, &to_kernel(rules))
}

/// Whether the block-device gate refuses, as `guard.conf` says it.
///
/// `ask` and `off` both land here as "do not refuse": the prompt needs a task it can wait on,
/// and a process that never passes through `su` cannot be asked. `block` and `kill` are the
/// owner saying "refuse even then", so only those two arm the kernel hook.
pub fn block_gate_enforcing() -> bool {
    matches!(
        crate::consent::mode(),
        crate::consent::Mode::Block | crate::consent::Mode::Terminate
    )
}

/// Make the two policy files the kernel's answer, not just this process's.
///
/// The kernel has no way to ask a person: it decides inside a syscall or an LSM hook. Gate one
/// is `security.mode`, which turns the table from record-only into refusing. Gate two is
/// `guard.conf`, which decides whether a block-device write is refused even when nobody could
/// be asked. The table is one, so the mode is the union: enforce if either gate asks for it.
///
/// A `"*"` block rule is pushed only while the block gate is armed. Without it an enforce table
/// with no block entry falls through to the mode default, which is a deny - and that would also
/// stop the daemon's own direct install.
pub fn sync_kernel() -> Result<()> {
    push_with_blocks(load_mode())
}

/// The same push, but with the mode handed in: `mode` re-reads its own state before writing it,
/// and a push that raced the file write would otherwise drop the block gate for a boot.
fn push_with_blocks(mode: u32) -> Result<()> {
    let gate = crate::consent::settings();
    let enforcing_blocks = block_gate_enforcing();
    let mut rules = load_rules();
    if enforcing_blocks
        && !rules
            .iter()
            .any(|rule| rule.kind == KIND_BLOCK && rule.subject == "*")
    {
        rules.push(Rule {
            kind: KIND_BLOCK,
            subject: "*".to_string(),
            sha256: None,
            allow: false,
            once: false,
            verdict: verdict_for(gate.mode),
        });
    }
    // The tunables travel with the table: a separate ioctl per field would let a policy land
    // half applied if the daemon died between them.
    csucalls::security_policy(
        csucalls::POLICY_GUARD_VERDICT
            | csucalls::POLICY_BLOCK_VERDICT
            | csucalls::POLICY_DISK_BUDGET
            | csucalls::POLICY_SPOOF,
        verdict_for(gate.mode),
        verdict_for(gate.mode),
        gate.zero_window_secs,
        gate.zero_budget,
        gate.spoof_mask,
        &[],
    )?;
    push(
        if mode == MODE_ENFORCE || enforcing_blocks {
            MODE_ENFORCE
        } else {
            MODE_OBSERVE
        },
        &rules,
    )
}

/// What the kernel does to the caller when the gate says no.
///
/// `ask` refuses and leaves the process alone: the card asked a question, and a program that
/// was denied is not the same as one that lied. `kill` carries the verdict, which is what makes
/// that setting mean something for a writer that never came through su as well.
fn verdict_for(mode: crate::consent::Mode) -> u32 {
    match mode {
        crate::consent::Mode::Terminate => VERDICT_TERMINATE,
        _ => VERDICT_REFUSE,
    }
}

/// Apply both gates and report which of them the kernel actually took. `status` prints this,
/// because a file that says enforce while the module is not reachable is not a policy.
pub fn apply_kernel() -> (bool, &'static str) {
    match sync_kernel() {
        Ok(()) => (load_mode() == MODE_ENFORCE, "ok"),
        Err(_) => (load_mode() == MODE_ENFORCE, "unavailable"),
    }
}

/// Whether a call would be allowed, with the same matching the kernel does.
pub fn decide(
    rules: &[Rule],
    mode: u32,
    kind: u32,
    subject: &str,
    sha256: Option<&str>,
) -> (bool, &'static str) {
    for rule in rules {
        if rule.kind != kind || rule.subject != subject {
            continue;
        }
        if let Some(want) = rule.sha256.as_deref() {
            let matches = sha256
                .map(|have| have.eq_ignore_ascii_case(want))
                .unwrap_or(false);
            if !matches {
                continue;
            }
        }
        return (
            rule.allow,
            if rule.once {
                "whitelisted-once"
            } else {
                "whitelisted"
            },
        );
    }
    (mode != MODE_ENFORCE, "not-whitelisted")
}

fn module_name(path: &str) -> String {
    let base = Path::new(path)
        .file_name()
        .and_then(|name| name.to_str())
        .unwrap_or(path);
    base.strip_suffix(".ko").unwrap_or(base).to_string()
}

fn append_events(events: &[csucalls::KernelEvent]) -> Result<usize> {
    if events.is_empty() {
        return Ok(0);
    }
    fs::create_dir_all(dir())?;
    let mut file = fs::OpenOptions::new()
        .create(true)
        .append(true)
        .open(log_path())
        .with_context(|| "open security.log")?;
    for event in events {
        let line = serde_json::json!({
            "at": event.ts_ns / 1_000_000,
            "kind": kind_tag(event.kind),
            "pid": event.pid,
            "uid": event.uid,
            "pkg": serde_json::Value::Null,
            "exe": serde_json::Value::Null,
            "sha256": serde_json::Value::Null,
            "comm": event.comm,
            "target": event.subject,
            "decision": if event.allow { "allow" } else { "deny" },
            "reason": event.reason,
            "flags": event.flags,
        });
        writeln!(file, "{line}")?;
    }
    Ok(events.len())
}

fn drain(n: u32) -> Result<usize> {
    let events = csucalls::security_pull(n)?;
    append_events(&events)
}

fn count_log_lines() -> usize {
    fs::read_to_string(log_path())
        .map(|text| text.lines().filter(|line| !line.trim().is_empty()).count())
        .unwrap_or(0)
}

fn kind_tag(kind: u32) -> &'static str {
    match kind {
        KIND_MODULE => "MODULE_LOAD",
        KIND_BLOCK => "BLOCK",
        _ => "POWER",
    }
}

fn describe(kind: u32) -> &'static str {
    match kind {
        KIND_MODULE => "module",
        KIND_BLOCK => "block",
        _ => "power",
    }
}

fn parse_kind(text: &str) -> Result<u32> {
    match text {
        "module" | "MODULE_LOAD" | "MODULE" => Ok(KIND_MODULE),
        "power" | "POWER" => Ok(KIND_POWER),
        "block" | "BLOCK" | "PARTITION" | "partition" => Ok(KIND_BLOCK),
        other => bail!("unknown kind {other}, expected module, power or block"),
    }
}

/// A pure read path for compatibility verification; status() intentionally reapplies rules.
fn peek() -> Result<i32> {
    let saved = match fs::read_to_string(mode_path()) {
        Ok(text) => match text.trim() {
            "observe" => "observe",
            "enforce" => "enforce",
            _ => bail!("invalid saved security mode"),
        },
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => "observe",
        Err(error) => return Err(error.into()),
    };
    let status = csucalls::security_status()?;
    println!("mode: {saved}");
    println!(
        "kernel_mode: {}",
        if status.mode == MODE_ENFORCE {
            "enforce"
        } else {
            "observe"
        }
    );
    println!("kernel_zero_budget: {}", status.zero_budget);
    println!("denied_rules: {}", status.denied_rules);
    println!("kernel: ok");
    Ok(0)
}

fn status() -> Result<i32> {
    let mode = load_mode();
    let rules = load_rules();
    let (_, kernel) = apply_kernel();
    // Draining here is what makes the numbers below the kernel's, not a remembered count.
    let drained = drain(64).unwrap_or(0);
    println!(
        "mode: {}",
        if mode == MODE_ENFORCE {
            "enforce"
        } else {
            "observe"
        }
    );
    println!("version: {}", crate::defs::FULL_VERSION);
    println!("rules: {}", rules.len());
    println!("events: {}", count_log_lines());
    println!("drained: {drained}");
    println!("kernel: {kernel}");
    for rule in &rules {
        println!(
            "rule: {} {} {} {}",
            describe(rule.kind),
            rule.subject,
            rule.sha256.as_deref().unwrap_or("-"),
            if rule.once { "once" } else { "always" }
        );
    }
    Ok(0)
}

fn events(args: &[String]) -> Result<i32> {
    let max = args
        .first()
        .and_then(|value| value.parse::<u32>().ok())
        .unwrap_or(64)
        .clamp(1, 256);
    let drained = drain(max)?;
    let text = fs::read_to_string(log_path()).unwrap_or_default();
    let lines: Vec<&str> = text
        .lines()
        .filter(|line| !line.trim().is_empty())
        .collect();
    println!("drained: {drained}");
    println!("events: {}", lines.len());
    for line in lines.iter().rev().take(max as usize) {
        println!("event: {line}");
    }
    Ok(0)
}

fn add(args: &[String]) -> Result<i32> {
    let kind = parse_kind(args.first().ok_or_else(|| anyhow!("add needs a kind"))?)?;
    let subject = args
        .get(1)
        .ok_or_else(|| anyhow!("add needs a subject (module name, power command or partition)"))?
        .clone();
    let hash = args.get(2).cloned().filter(|value| value != "-");

    if kind == KIND_MODULE && hash.is_none() {
        bail!("a module rule needs the file's sha256 (16 bytes is enough)");
    }
    if let Some(hash) = &hash {
        if hash_prefix(hash).is_none() {
            bail!("the hash must be at least 32 hex characters");
        }
    }

    let once = args.iter().any(|value| value == "--once");
    let mut rules = load_rules();
    rules.retain(|rule| !(rule.kind == kind && rule.subject == subject));
    rules.push(Rule {
        kind,
        subject: subject.clone(),
        sha256: hash.clone(),
        allow: true,
        once,
        verdict: 0,
    });
    save_rules(&rules)?;
    sync_kernel()?;
    println!("rules: {}", rules.len());
    println!(
        "added: {} {} {}",
        describe(kind),
        subject,
        if once { "once" } else { "always" }
    );
    Ok(0)
}

fn remove(args: &[String]) -> Result<i32> {
    let kind = parse_kind(args.first().ok_or_else(|| anyhow!("remove needs a kind"))?)?;
    let subject = args
        .get(1)
        .ok_or_else(|| anyhow!("remove needs a subject"))?;
    let mut rules = load_rules();
    let before = rules.len();
    rules.retain(|rule| !(rule.kind == kind && &rule.subject == subject));
    if rules.len() == before {
        println!("removed: 0");
        return Ok(1);
    }
    save_rules(&rules)?;
    sync_kernel()?;
    println!("rules: {}", rules.len());
    println!("removed: 1");
    Ok(0)
}

fn set_mode(args: &[String]) -> Result<i32> {
    let mode = match args.first().map(|value| value.as_str()) {
        Some("observe") => MODE_OBSERVE,
        Some("enforce") => MODE_ENFORCE,
        other => bail!("mode must be observe or enforce, got {other:?}"),
    };
    // Push first: if the kernel refuses, the file must not claim a mode that is not in effect.
    // The push is the union with guard.conf, so this line changes the module/power half only.
    push_with_blocks(mode)?;
    save_mode(mode)?;
    if load_mode() != mode {
        bail!("the mode file did not read back as written");
    }
    println!(
        "mode: {}",
        if mode == MODE_ENFORCE {
            "enforce"
        } else {
            "observe"
        }
    );
    println!("kernel: ok");
    Ok(0)
}

#[allow(deprecated)]
fn check(args: &[String]) -> Result<i32> {
    let kind = parse_kind(args.first().ok_or_else(|| anyhow!("check needs a kind"))?)?;
    let subject_arg = args
        .get(1)
        .ok_or_else(|| anyhow!("check needs a subject"))?;
    let mode = load_mode();
    let rules = load_rules();

    let (subject, hash) = if kind == KIND_MODULE {
        let file = Path::new(subject_arg);
        if !file.exists() {
            bail!("no such module image: {}", file.display());
        }
        let hash = digest_file(file).with_context(|| format!("hash {}", file.display()))?;
        (module_name(subject_arg), Some(hash))
    } else if kind == KIND_BLOCK {
        (subject_arg.to_string(), None)
    } else {
        let subject = match subject_arg.as_str() {
            "poweroff" | "halt" => "poweroff",
            _ => "reboot",
        };
        (subject.to_string(), None)
    };

    let (allow, reason) = decide(&rules, mode, kind, &subject, hash.as_deref());
    println!("verdict: {}", if allow { "allow" } else { "deny" });
    println!("reason: {reason}");
    println!("kind: {}", describe(kind));
    println!("subject: {subject}");
    println!("sha256: {}", hash.as_deref().unwrap_or("-"));
    println!(
        "mode: {}",
        if mode == MODE_ENFORCE {
            "enforce"
        } else {
            "observe"
        }
    );
    Ok(0)
}

fn clear() -> Result<i32> {
    let removed = count_log_lines();
    fs::create_dir_all(dir())?;
    fs::write(log_path(), "").with_context(|| "truncate security.log")?;
    println!("cleared: {removed}");
    println!("events: 0");
    Ok(0)
}

fn list() -> Result<i32> {
    let rules = load_rules();
    println!(
        "mode: {}",
        if load_mode() == MODE_ENFORCE {
            "enforce"
        } else {
            "observe"
        }
    );
    println!("rules: {}", rules.len());
    for rule in &rules {
        println!(
            "rule: {} {} {} {}",
            describe(rule.kind),
            rule.subject,
            rule.sha256.as_deref().unwrap_or("-"),
            if rule.once { "once" } else { "always" }
        );
    }
    Ok(0)
}

pub fn run(args: &[String]) -> Result<i32> {
    let Some(command) = args.first().map(|value| value.as_str()) else {
        return status();
    };
    match command {
        "status" => status(),
        "peek" => peek(),
        "list" => list(),
        "add" => add(&args[1..]),
        "remove" => remove(&args[1..]),
        "mode" => set_mode(&args[1..]),
        "check" => check(&args[1..]),
        "events" => events(&args[1..]),
        "clear" => clear(),
        other => bail!("unknown security command {other}"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rule(kind: u32, subject: &str, hash: Option<&str>, once: bool) -> Rule {
        Rule {
            kind,
            subject: subject.to_string(),
            sha256: hash.map(|value| value.to_string()),
            allow: true,
            once,
            verdict: 0,
        }
    }

    #[test]
    fn an_unlisted_module_is_refused_in_enforce_mode() {
        let rules = Vec::new();
        assert!(!decide(&rules, MODE_ENFORCE, KIND_MODULE, "evil", None).0);
        assert!(decide(&rules, MODE_OBSERVE, KIND_MODULE, "evil", None).0);
    }

    #[test]
    fn the_rule_matches_the_hash_and_not_only_the_name() {
        let hash = "9f2c".to_string() + &"0".repeat(60);
        let rules = vec![rule(KIND_MODULE, "evil", Some(&hash), false)];
        assert!(decide(&rules, MODE_ENFORCE, KIND_MODULE, "evil", Some(&hash)).0);
        let other = "a".repeat(64);
        assert!(!decide(&rules, MODE_ENFORCE, KIND_MODULE, "evil", Some(&other)).0);
    }

    #[test]
    fn the_power_rule_matches_the_command() {
        let rules = vec![rule(KIND_POWER, "poweroff", None, false)];
        assert!(decide(&rules, MODE_ENFORCE, KIND_POWER, "poweroff", None).0);
        assert!(!decide(&rules, MODE_ENFORCE, KIND_POWER, "reboot", None).0);
    }

    #[test]
    fn a_once_rule_is_reported_so_the_caller_can_drop_it() {
        let rules = vec![rule(KIND_POWER, "reboot", None, true)];
        let (allow, reason) = decide(&rules, MODE_ENFORCE, KIND_POWER, "reboot", None);
        assert!(allow);
        assert_eq!(reason, "whitelisted-once");
    }

    #[test]
    fn a_hash_shorter_than_sixteen_bytes_is_rejected() {
        assert!(hash_prefix("9f2c").is_none());
        assert!(hash_prefix(&"9f2c".repeat(8)).is_some());
    }
}
