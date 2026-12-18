//! Bounded native activity launch with cancellation and no pipe-reader threads.
use std::io::{self, Read};
use std::os::fd::AsRawFd;
use std::os::unix::process::CommandExt;
use std::process::{Child, Command, Output, Stdio};
use std::time::{Duration, Instant};

const MAX_STREAM_BYTES: usize = 32 * 1024;

struct ReapOnDrop(Child, bool);

impl Drop for ReapOnDrop {
    fn drop(&mut self) {
        if !self.1 {
            return;
        }
        // The child creates its own group before exec, so unrelated app/system
        // processes are never selected by timeout cleanup.
        if let Ok(pid) = i32::try_from(self.0.id()) {
            unsafe { libc::kill(-pid, libc::SIGKILL) };
        }
        let _ = self.0.kill();
        let _ = self.0.wait();
    }
}

fn nonblocking(pipe: &impl AsRawFd) -> io::Result<()> {
    let fd = pipe.as_raw_fd();
    let flags = unsafe { libc::fcntl(fd, libc::F_GETFL) };
    if flags < 0 || unsafe { libc::fcntl(fd, libc::F_SETFL, flags | libc::O_NONBLOCK) } < 0 {
        return Err(io::Error::last_os_error());
    }
    Ok(())
}

fn drain(pipe: &mut impl Read, output: &mut Vec<u8>) -> io::Result<()> {
    let mut block = [0u8; 4096];
    // Check cancellation/deadline again even if an untrusted command produces
    // output continuously. Neither stream can starve the other.
    for _ in 0..16 {
        match pipe.read(&mut block) {
            Ok(0) => break,
            Ok(n) => {
                if output.len() + n > MAX_STREAM_BYTES {
                    return Err(io::Error::new(
                        io::ErrorKind::InvalidData,
                        "activity launch output exceeded 32 KiB per-stream bound",
                    ));
                }
                output.extend_from_slice(&block[..n]);
            }
            Err(error) if error.kind() == io::ErrorKind::Interrupted => {}
            Err(error) if error.kind() == io::ErrorKind::WouldBlock => break,
            Err(error) => return Err(error),
        }
    }
    Ok(())
}

fn require_waitable_children() -> io::Result<()> {
    let mut disposition: libc::sigaction = unsafe { std::mem::zeroed() };
    if unsafe { libc::sigaction(libc::SIGCHLD, std::ptr::null(), &raw mut disposition) } != 0 {
        return Err(io::Error::last_os_error());
    }
    if disposition.sa_sigaction == libc::SIG_IGN || disposition.sa_flags & libc::SA_NOCLDWAIT != 0 {
        return Err(io::Error::new(
            io::ErrorKind::Unsupported,
            "activity launch requires waitable children; SIGCHLD auto-reaping is enabled",
        ));
    }
    Ok(())
}

/// Reap the private launch group on timeout, cancellation or I/O error.
/// The timeout is a cooperative polling budget, not a bound on blocked kernel
/// exec/wait operations. No global signal disposition is changed. The caller
/// must not concurrently change SIGCHLD or reap this private child. An exited
/// launch process does not wait for pipe EOF from detached children.
pub fn output(
    command: &mut Command,
    timeout: Duration,
    mut cancelled: impl FnMut() -> bool,
) -> io::Result<Output> {
    if cancelled() {
        return Err(io::Error::new(
            io::ErrorKind::Interrupted,
            "activity launch cancelled",
        ));
    }
    require_waitable_children()?;
    let begin = Instant::now();
    command
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());
    unsafe {
        command.pre_exec(|| {
            if libc::setpgid(0, 0) != 0 {
                return Err(io::Error::last_os_error());
            }
            Ok(())
        });
    }
    let mut child = ReapOnDrop(command.spawn()?, true);
    let mut stdout = child
        .0
        .stdout
        .take()
        .ok_or_else(|| io::Error::other("missing activity stdout"))?;
    let mut stderr = child
        .0
        .stderr
        .take()
        .ok_or_else(|| io::Error::other("missing activity stderr"))?;
    nonblocking(&stdout)?;
    nonblocking(&stderr)?;
    let mut out = Vec::new();
    let mut err = Vec::new();
    loop {
        if cancelled() {
            return Err(io::Error::new(
                io::ErrorKind::Interrupted,
                "activity launch cancelled",
            ));
        }
        if begin.elapsed() >= timeout {
            return Err(io::Error::new(
                io::ErrorKind::TimedOut,
                "activity launch timed out",
            ));
        }
        drain(&mut stdout, &mut out)?;
        drain(&mut stderr, &mut err)?;
        let status = match child.0.try_wait() {
            Ok(status) => status,
            Err(error) if error.raw_os_error() == Some(libc::ECHILD) => {
                // An external reaper consumed it. Never signal a stale PID/PGID.
                child.1 = false;
                return Err(error);
            }
            Err(error) if error.kind() == io::ErrorKind::Interrupted => continue,
            Err(error) => return Err(error),
        };
        if let Some(status) = status {
            // Disarm before any fallible read: a reaped PID may now be reused.
            child.1 = false;
            drain(&mut stdout, &mut out)?;
            drain(&mut stderr, &mut err)?;
            return Ok(Output {
                status,
                stdout: out,
                stderr: err,
            });
        }
        std::thread::sleep(Duration::from_millis(10));
    }
}

#[cfg(all(test, not(target_os = "android")))]
mod tests {
    use super::*;

    #[test]
    fn rejects_automatically_reaped_children() {
        for mode in ["ignore", "nocldwait"] {
            let status = Command::new(std::env::current_exe().unwrap())
                .args(["automatic_reaping_subprocess", "--nocapture"])
                .env("CSU_LAUNCHER_REAP_PROBE", mode)
                .status()
                .unwrap();
            assert!(status.success());
        }
    }

    #[test]
    fn automatic_reaping_subprocess() {
        let Ok(mode) = std::env::var("CSU_LAUNCHER_REAP_PROBE") else {
            return;
        };
        let mut action: libc::sigaction = unsafe { std::mem::zeroed() };
        action.sa_sigaction = if mode == "ignore" {
            libc::SIG_IGN
        } else {
            libc::SIG_DFL
        };
        action.sa_flags = if mode == "nocldwait" {
            libc::SA_NOCLDWAIT
        } else {
            0
        };
        assert_eq!(
            unsafe { libc::sigaction(libc::SIGCHLD, &raw const action, std::ptr::null_mut()) },
            0
        );
        let mut command = Command::new("/bin/sh");
        command.args(["-c", "exit 73"]);
        let error = output(&mut command, Duration::from_secs(2), || false).unwrap_err();
        assert_eq!(error.kind(), io::ErrorKind::Unsupported);
        let mut retained: libc::sigaction = unsafe { std::mem::zeroed() };
        assert_eq!(
            unsafe { libc::sigaction(libc::SIGCHLD, std::ptr::null(), &raw mut retained) },
            0
        );
        assert_eq!(retained.sa_sigaction, action.sa_sigaction);
        assert_eq!(
            retained.sa_flags & libc::SA_NOCLDWAIT,
            action.sa_flags & libc::SA_NOCLDWAIT
        );
    }

    #[test]
    fn captures_both_streams_and_real_exit_status() {
        let mut command = Command::new("/bin/sh");
        command.args(["-c", "printf out; printf err >&2; exit 7"]);
        let result = output(&mut command, Duration::from_secs(2), || false).unwrap();
        assert_eq!(result.status.code(), Some(7));
        assert_eq!(result.stdout, b"out");
        assert_eq!(result.stderr, b"err");
    }

    #[test]
    fn timeout_is_bounded_and_child_is_reaped() {
        let begin = Instant::now();
        let mut command = Command::new("/bin/sh");
        command.args(["-c", "exec sleep 20"]);
        let error = output(&mut command, Duration::from_millis(50), || false).unwrap_err();
        assert_eq!(error.kind(), io::ErrorKind::TimedOut);
        assert!(begin.elapsed() < Duration::from_secs(2));
    }

    #[test]
    fn cancellation_interrupts_a_running_launch() {
        let begin = Instant::now();
        let mut command = Command::new("/bin/sh");
        command.args(["-c", "exec sleep 20"]);
        let error = output(&mut command, Duration::from_secs(5), || {
            begin.elapsed() >= Duration::from_millis(30)
        })
        .unwrap_err();
        assert_eq!(error.kind(), io::ErrorKind::Interrupted);
        assert!(begin.elapsed() < Duration::from_secs(2));
    }

    #[test]
    fn unlimited_output_cannot_starve_timeout_or_memory_bound() {
        let mut command = Command::new("/bin/sh");
        command.args([
            "-c",
            "while :; do printf 012345678901234567890123456789012345678901234567890123456789; done",
        ]);
        let error = output(&mut command, Duration::from_secs(2), || false).unwrap_err();
        assert_eq!(error.kind(), io::ErrorKind::InvalidData);
    }
}
