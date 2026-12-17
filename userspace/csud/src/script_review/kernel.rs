//! Versioned, fixed-width script gate ABI. Keep in sync with uapi/script_guard.h.
use super::{
    model::Invocation,
    process::{self, ProcessSource},
};
use anyhow::{Result, ensure};
use serde_json::{Value, json};
use std::path::PathBuf;

const fn ioc(dir: u32, nr: u32, size: u32) -> u32 {
    (dir << 30) | (size << 16) | (b'K' as u32) << 8 | nr
}
const CONFIG: u32 = ioc(1, 0x60, 16);
const POLL: u32 = ioc(2, 0x61, 9280);
const ANSWER: u32 = ioc(1, 0x62, 16);
const STATUS: u32 = ioc(2, 0x63, 32);
#[repr(C)]
struct Config {
    version: u32,
    enabled: u32,
    timeout_ms: u32,
    flags: u32,
}
#[repr(C)]
#[derive(Default)]
pub struct Status {
    pub version: u32,
    pub enabled: u32,
    pub broker_online: u32,
    pub pending: u32,
    pub capacity: u32,
    pub timeout_ms: u32,
    pub coverage_flags: u32,
    pub reserved: u32,
}
#[repr(C)]
struct Answer {
    id: u64,
    decision: u32,
    reserved: u32,
}
#[repr(C)]
struct RawRequest {
    id: u64,
    start_time_ns: u64,
    pid: u32,
    tgid: u32,
    ppid: u32,
    uid: u32,
    euid: u32,
    origin_uid: u32,
    flags: u32,
    argc: u32,
    argv_len: u32,
    dirfd: i32,
    execveat_flags: u32,
    remaining_ms: u32,
    exe: [u8; 512],
    cwd: [u8; 512],
    argv: [u8; 8192],
}

pub struct Captured {
    pub id: u64,
    pub source: ProcessSource,
    pub invocation: Invocation,
    pub cwd: PathBuf,
    pub limitations: Vec<String>,
    pub kernel_metadata: Value,
    pub deadline: std::time::Instant,
}

pub fn status() -> Result<Status> {
    let mut s = Status::default();
    crate::csucalls::script_review_ctl(STATUS, &raw mut s)?;
    ensure!(s.version == 1, "unsupported script gate ABI");
    Ok(s)
}

pub fn configure(enabled: bool, timeout_seconds: u64) -> Result<()> {
    let mut c = Config {
        version: 1,
        enabled: u32::from(enabled),
        timeout_ms: timeout_seconds.clamp(5, 120) as u32 * 1000,
        flags: 0,
    };
    crate::csucalls::script_review_ctl(CONFIG, &raw mut c)?;
    Ok(())
}

fn text(bytes: &[u8]) -> Result<String> {
    let n = bytes.iter().position(|b| *b == 0).unwrap_or(bytes.len());
    Ok(std::str::from_utf8(&bytes[..n])?.to_owned())
}

fn kernel_identity_matches(
    start_ns: u64,
    proc_ticks: Option<u64>,
    hz: u64,
    offset_ns: i128,
) -> bool {
    let adjusted = i128::from(start_ns) + offset_ns;
    if start_ns == 0 || hz == 0 || adjusted < 0 {
        return false;
    }
    let expected = adjusted as u128 * u128::from(hz) / 1_000_000_000;
    proc_ticks.is_some_and(|ticks| expected == u128::from(ticks))
}

fn decode(raw: &RawRequest, observed_at: std::time::Instant) -> Result<Captured> {
    ensure!(
        raw.argv_len <= 8192 && raw.argc <= 256 && (1..=120_000).contains(&raw.remaining_ms),
        "invalid script gate record"
    );
    let mut limits = Vec::new();
    for (bit, why) in [
        (1, "Argument data was truncated"),
        (2, "Executable path is unknown"),
        (4, "Script content is unavailable"),
        (8, "Working directory is unknown"),
        (128, "Subsequent stdin content is not captured"),
        (256, "Argument memory was unreadable"),
    ] {
        if raw.flags & bit != 0 {
            limits.push(why.to_owned());
        }
    }
    let data = &raw.argv[..raw.argv_len as usize];
    let mut argv = Vec::new();
    let mut start = 0;
    for (n, b) in data.iter().enumerate() {
        if *b == 0 {
            argv.push(String::from_utf8(data[start..n].to_vec())?);
            start = n + 1;
        }
    }
    ensure!(
        start == data.len() && argv.len() == raw.argc as usize,
        "script argument framing mismatch"
    );
    let program = text(&raw.exe)?;
    let cwd = PathBuf::from(text(&raw.cwd)?);
    if !cwd.is_absolute() {
        limits.push("Working directory is not absolute".into());
    }
    let source = process::capture(raw.pid, Some(raw.origin_uid));
    let hz = unsafe { libc::sysconf(libc::_SC_CLK_TCK) };
    ensure!(
        hz > 0
            && kernel_identity_matches(
                raw.start_time_ns,
                source.start_ticks,
                hz as u64,
                process::boottime_offset_ns()?
            ),
        "kernel and proc process identity do not match"
    );
    if !source.complete {
        limits.push("Process ancestry or identity was only partially readable".into());
    }
    let arguments = argv.into_iter().skip(1).collect();
    Ok(Captured {
        id: raw.id,
        deadline: observed_at + std::time::Duration::from_millis(u64::from(raw.remaining_ms)),
        source,
        invocation: Invocation::Exec {
            program,
            args: arguments,
        },
        cwd,
        limitations: limits,
        kernel_metadata: json!({"id":raw.id,"start_time_ns":raw.start_time_ns,"flags":raw.flags,"pid":raw.pid,"tgid":raw.tgid,"ppid":raw.ppid,"uid":raw.uid,"euid":raw.euid,"dirfd":raw.dirfd,"execveat_flags":raw.execveat_flags}),
    })
}

pub fn poll() -> Result<Option<Captured>> {
    let mut raw: RawRequest = unsafe { std::mem::zeroed() };
    // Anchor before the ioctl: parsing /proc must not extend the kernel deadline.
    let observed_at = std::time::Instant::now();
    match crate::csucalls::script_review_ctl(POLL, &raw mut raw) {
        Ok(_) => {
            let id = raw.id;
            match decode(&raw, observed_at) {
                Ok(v) => Ok(Some(v)),
                Err(e) => {
                    let _ = answer(id, false);
                    log::warn!("Denied an invalid script gate record: {e}");
                    Ok(None)
                }
            }
        }
        Err(e) if e.to_string().contains("os error 11") => Ok(None),
        Err(e) => Err(e),
    }
}

pub fn answer(id: u64, allow: bool) -> Result<()> {
    let mut a = Answer {
        id,
        decision: u32::from(allow),
        reserved: 0,
    };
    crate::csucalls::script_review_ctl(ANSWER, &raw mut a)?;
    Ok(())
}

pub fn coverage() -> Vec<&'static str> {
    vec![
        "Root-involving execve/execveat of recognized interpreters and shebang scripts from tracked app/shell origins",
        "LumiSU su -c/direct execution fallback when the kernel gate is unavailable",
    ]
}
pub fn limitations() -> Vec<&'static str> {
    vec![
        "32-bit compatibility syscalls are not covered by this kernel dispatcher",
        "Already running shell builtins, source/eval and later stdin do not create exec events",
        "Renamed or embedded interpreters, in-process VMs and direct native writes may evade script classification",
        "Static analysis cannot predict downloaded/generated code, runtime expansions or every branch",
        "Arguments and captured files are rechecked; files or dependencies can still change after release (TOCTOU)",
        "Full-root code can alter the reviewer; this is not isolation against a root adversary",
        "A dead broker lets tracked scripts run unjudged (degraded) instead of blocking all exec; the manager still reports broker_online=0",
        "Non-root app scripts are never held; the gate only covers root-involving executions (euid 0)",
        "Manager processes are protected in the kernel: executions originating from the manager appid are never held in any strategy",
        "System-installed apps and whitelisted uids are auto-approved without prompting; the manager is never prompted",
        "An allowed exec handoff is not proof of the command's exit status or successful completion",
    ]
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn abi_sizes() {
        assert_eq!(std::mem::size_of::<RawRequest>(), 9280);
        assert_eq!(std::mem::size_of::<Config>(), 16);
        assert_eq!(std::mem::size_of::<Status>(), 32);
        assert_eq!(std::mem::size_of::<Answer>(), 16);
    }
    #[test]
    fn argument_boundaries_include_empty() {
        let mut r: RawRequest = unsafe { std::mem::zeroed() };
        r.pid = std::process::id();
        r.origin_uid = 10123;
        r.argc = 3;
        r.argv_len = 9;
        r.argv[..9].copy_from_slice(b"sh\0-c\0\0x\0");
        assert!(decode(&r, std::time::Instant::now()).is_err());
    }
}
