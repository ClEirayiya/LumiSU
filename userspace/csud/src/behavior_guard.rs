//! Runtime behaviour guard for commands started through su.
//!
//! The command line alone cannot tell what a script will do: "sh /data/local/tmp/x.sh"
//! names no partition, and a loop that walks /dev/block/by-name/* is invisible to a
//! text classifier. This module puts the decision where the action happens instead:
//! the child process installs, just before exec, a seccomp user-notification filter.
//! Every open of a block device (read or write), destructive block ioctl, kernel
//! module load and restart syscall made by the script or by any of its children stops
//! in the kernel and is handed to the supervisor - this su process, which stays alive
//! as the parent. The supervisor resolves the real path through /proc/<pid>/root,
//! grades it with the same tiers and cards as the command-line guard, and is what
//! decides whether the syscall continues or answers EPERM.
//!
//! Only open/openat/openat2/ioctl, the module syscalls and the restart syscalls are
//! intercepted, so ordinary file reads never wait on the supervisor for more than a
//! quick path check. What this cannot see: anything that already holds root without
//! going through su (the kernel LSM guard covers writes there), and a second thread
//! that rewrites the path buffer between our read and the kernel's own (the classic
//! user-notification TOCTOU window). When seccomp user notification is unavailable
//! (old kernel, non-root caller) the caller falls back to classifying the command
//! line, exactly as before.

use anyhow::Result;
use std::process::Command;

use crate::block_guard::{Impact, Verdict, runtime_event};

/// Classify a command line and ask the owner when it names a block-device write.
/// Used when the runtime guard is not active (guard off, non-root caller, old kernel).
pub fn static_fallback(executable: &str, args: &[String]) -> Result<()> {
    let mut line = String::from(executable);
    for arg in args {
        line.push(' ');
        line.push_str(arg);
    }
    if let Some(verdict) = crate::block_guard::inspect(&line) {
        crate::consent::require(&verdict)?;
    }
    Ok(())
}

#[cfg(any(target_arch = "aarch64", target_arch = "x86_64"))]
mod imp {
    use super::*;
    use std::io;
    use std::os::unix::fs::FileTypeExt;
    use std::os::unix::process::CommandExt;
    use std::os::unix::process::ExitStatusExt;

    const SECCOMP_SET_MODE_FILTER: libc::c_long = 1;
    const SECCOMP_GET_ACTION_AVAIL: libc::c_long = 2;
    const SECCOMP_FILTER_FLAG_NEW_LISTENER: libc::c_long = 0x8;
    const SECCOMP_RET_ALLOW: u32 = 0x7fff_0000;
    const SECCOMP_RET_USER_NOTIF: u32 = 0x7fc0_0000;
    const SECCOMP_USER_NOTIF_FLAG_CONTINUE: u32 = 1;

    const SECCOMP_IOCTL_NOTIF_RECV: u32 = 0xC050_2100;
    const SECCOMP_IOCTL_NOTIF_SEND: u32 = 0xC018_2101;

    const PR_SET_PDEATHSIG: libc::c_int = 1;
    const PR_SET_NO_NEW_PRIVS: libc::c_int = 38;

    const O_ACCMODE: u64 = 3;
    const O_TRUNC: u64 = 0x200;
    const O_PATH: u64 = 0x20_0000;

    /// CMSG_SPACE(4) and CMSG_LEN(4) on a 64-bit kernel; data starts at 16.
    const CMSG_SPACE_FD: usize = 24;
    const CMSG_LEN_FD: u64 = 20;
    const CMSG_DATA_OFFSET: usize = 16;

    #[cfg(target_arch = "aarch64")]
    const ARCH_NATIVE: u32 = 0xC000_00B7;
    #[cfg(target_arch = "x86_64")]
    const ARCH_NATIVE: u32 = 0xC000_003E;

    #[cfg(target_arch = "aarch64")]
    const SYS_OPENAT: i32 = 56;
    #[cfg(target_arch = "x86_64")]
    const SYS_OPENAT: i32 = 257;
    #[cfg(target_arch = "aarch64")]
    const SYS_KEXEC_FILE_LOAD: i32 = 294;
    #[cfg(target_arch = "x86_64")]
    const SYS_KEXEC_FILE_LOAD: i32 = 320;

    #[repr(C)]
    #[derive(Clone, Copy)]
    struct SockFilter {
        code: u16,
        jt: u8,
        jf: u8,
        k: u32,
    }

    #[repr(C)]
    struct SockFprog {
        len: u16,
        filter: *const SockFilter,
    }

    #[repr(C)]
    #[derive(Clone, Copy, Default)]
    struct Notif {
        id: u64,
        pid: u32,
        flags: u32,
        nr: i32,
        arch: u32,
        ip: u64,
        args: [u64; 6],
    }

    #[repr(C)]
    struct NotifResp {
        id: u64,
        val: i64,
        error: i32,
        flags: u32,
    }

    #[derive(Clone, Copy)]
    enum Action {
        Continue,
        Refuse,
    }

    fn stmt(code: u16, k: u32) -> SockFilter {
        SockFilter {
            code,
            jt: 0,
            jf: 0,
            k,
        }
    }

    fn jump(code: u16, jt: u8, k: u32) -> SockFilter {
        SockFilter { code, jt, jf: 0, k }
    }

    fn user_notif_available() -> bool {
        let action: u32 = SECCOMP_RET_USER_NOTIF;
        let rc = unsafe {
            libc::syscall(
                libc::SYS_seccomp,
                SECCOMP_GET_ACTION_AVAIL,
                0 as libc::c_long,
                &action as *const u32,
            )
        };
        rc == 0
    }

    fn interesting_syscalls() -> Vec<i32> {
        let mut nrs = vec![
            SYS_OPENAT,
            libc::SYS_openat2 as i32,
            libc::SYS_ioctl as i32,
            libc::SYS_init_module as i32,
            libc::SYS_finit_module as i32,
            libc::SYS_delete_module as i32,
            libc::SYS_reboot as i32,
            libc::SYS_kexec_load as i32,
            SYS_KEXEC_FILE_LOAD,
        ];
        #[cfg(target_arch = "x86_64")]
        {
            nrs.push(libc::SYS_open as i32);
            nrs.push(libc::SYS_creat as i32);
        }
        nrs
    }

    /// LD abs(arch); JEQ native -> continue; RET allow; LD abs(nr); one JEQ per
    /// interesting syscall jumping to RET user-notif; RET allow; RET user-notif.
    fn build_filter() -> Vec<SockFilter> {
        let nrs = interesting_syscalls();
        let n = nrs.len();
        let mut prog = Vec::with_capacity(4 + n + 1);
        prog.push(stmt(0x20, 4));
        prog.push(jump(0x15, 1, ARCH_NATIVE));
        prog.push(stmt(0x06, SECCOMP_RET_ALLOW));
        prog.push(stmt(0x20, 0));
        for (i, nr) in nrs.iter().enumerate() {
            prog.push(jump(0x15, (n - i) as u8, *nr as u32));
        }
        prog.push(stmt(0x06, SECCOMP_RET_ALLOW));
        prog.push(stmt(0x06, SECCOMP_RET_USER_NOTIF));
        prog
    }

    fn exit_code(status: std::process::ExitStatus) -> i32 {
        status
            .code()
            .unwrap_or_else(|| 128 + status.signal().unwrap_or(0))
    }

    fn send_listener(sock: libc::c_int, fd: libc::c_int) -> io::Result<()> {
        let mut byte = [0u8; 1];
        let mut iov = libc::iovec {
            iov_base: byte.as_mut_ptr() as *mut libc::c_void,
            iov_len: 1,
        };
        let mut control = [0u64; 4];
        let mut msg: libc::msghdr = unsafe { std::mem::zeroed() };
        msg.msg_iov = &mut iov;
        msg.msg_iovlen = 1;
        msg.msg_control = control.as_mut_ptr() as *mut libc::c_void;
        msg.msg_controllen = CMSG_SPACE_FD as _;
        unsafe {
            let cmsg = control.as_mut_ptr() as *mut libc::cmsghdr;
            (*cmsg).cmsg_level = libc::SOL_SOCKET;
            (*cmsg).cmsg_type = libc::SCM_RIGHTS;
            (*cmsg).cmsg_len = CMSG_LEN_FD as _;
            std::ptr::copy_nonoverlapping(
                &fd as *const libc::c_int as *const u8,
                (control.as_mut_ptr() as *mut u8).add(CMSG_DATA_OFFSET),
                std::mem::size_of::<libc::c_int>(),
            );
        }
        let n = unsafe { libc::sendmsg(sock, &msg, 0) };
        if n < 0 {
            return Err(io::Error::last_os_error());
        }
        Ok(())
    }

    fn receive_listener(sock: libc::c_int) -> io::Result<libc::c_int> {
        let deadline = std::time::Instant::now() + std::time::Duration::from_secs(5);
        loop {
            let mut pfd = libc::pollfd {
                fd: sock,
                events: libc::POLLIN,
                revents: 0,
            };
            let rc = unsafe { libc::poll(&mut pfd, 1, 100) };
            if rc > 0 {
                break;
            }
            if rc < 0 {
                let e = io::Error::last_os_error();
                if e.raw_os_error() != Some(libc::EINTR) {
                    return Err(e);
                }
            }
            if std::time::Instant::now() >= deadline {
                return Err(io::Error::new(
                    io::ErrorKind::TimedOut,
                    "the guarded child never sent its listener",
                ));
            }
        }
        let mut byte = [0u8; 1];
        let mut iov = libc::iovec {
            iov_base: byte.as_mut_ptr() as *mut libc::c_void,
            iov_len: 1,
        };
        let mut control = [0u64; 4];
        let mut msg: libc::msghdr = unsafe { std::mem::zeroed() };
        msg.msg_iov = &mut iov;
        msg.msg_iovlen = 1;
        msg.msg_control = control.as_mut_ptr() as *mut libc::c_void;
        msg.msg_controllen = CMSG_SPACE_FD as _;
        let n = unsafe { libc::recvmsg(sock, &mut msg, 0) };
        if n <= 0 {
            return Err(io::Error::last_os_error());
        }
        if msg.msg_controllen < CMSG_LEN_FD as _ {
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                "no descriptor arrived from the guarded child",
            ));
        }
        let fd = unsafe {
            let base = control.as_ptr() as *const u8;
            let cmsg = base.add(CMSG_DATA_OFFSET) as *const libc::c_int;
            *cmsg
        };
        if fd < 0 {
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                "the guarded child sent no listener",
            ));
        }
        Ok(fd)
    }

    /// True when the runtime guard should own the command: root caller, an enforcing
    /// consent mode, and a kernel that offers seccomp user notification.
    fn active() -> bool {
        if unsafe { libc::getuid() } != 0 {
            return false;
        }
        // Manager process protection: the manager's own su children are never
        // supervised, so its scripts and helper commands cannot be held even
        // when a strict consent mode is active for third-party apps.
        if crate::security::ancestor_is_manager() {
            return false;
        }
        if crate::consent::mode() == crate::consent::Mode::Off {
            return false;
        }
        user_notif_available()
    }

    pub fn supervise(command: &mut Command) -> Result<Option<i32>> {
        if !active() {
            return Ok(None);
        }
        let mut pair = [0 as libc::c_int; 2];
        let rc = unsafe {
            libc::socketpair(
                libc::AF_UNIX,
                libc::SOCK_SEQPACKET | libc::SOCK_CLOEXEC,
                0,
                pair.as_mut_ptr(),
            )
        };
        if rc != 0 {
            log::warn!(
                "behavior guard unavailable: socketpair failed: {}",
                io::Error::last_os_error()
            );
            return Ok(None);
        }
        let parent_sock = pair[0];
        let child_sock = pair[1];
        let prog = build_filter();
        unsafe {
            command.pre_exec(move || {
                if libc::prctl(PR_SET_NO_NEW_PRIVS, 1 as libc::c_ulong, 0, 0, 0) != 0 {
                    return Err(io::Error::last_os_error());
                }
                let fprog = SockFprog {
                    len: prog.len() as u16,
                    filter: prog.as_ptr(),
                };
                let fd = libc::syscall(
                    libc::SYS_seccomp,
                    SECCOMP_SET_MODE_FILTER as libc::c_long,
                    SECCOMP_FILTER_FLAG_NEW_LISTENER as libc::c_long,
                    &fprog as *const SockFprog,
                );
                if fd < 0 {
                    return Err(io::Error::last_os_error());
                }
                let _ = libc::prctl(PR_SET_PDEATHSIG, libc::SIGKILL as libc::c_ulong, 0, 0, 0);
                let sent = send_listener(child_sock, fd as libc::c_int);
                libc::close(child_sock);
                libc::close(fd as libc::c_int);
                sent
            });
        }
        let mut child = match command.spawn() {
            Ok(child) => child,
            Err(e) => {
                unsafe {
                    libc::close(parent_sock);
                    libc::close(child_sock);
                }
                return Err(anyhow::anyhow!("could not start the command: {e}"));
            }
        };
        unsafe {
            libc::close(child_sock);
        }
        let listener = match receive_listener(parent_sock) {
            Ok(fd) => fd,
            Err(e) => {
                log::warn!("behavior guard did not engage: {e}");
                unsafe {
                    libc::close(parent_sock);
                }
                let status = child.wait()?;
                return Ok(Some(exit_code(status)));
            }
        };
        unsafe {
            libc::close(parent_sock);
        }
        log::info!("behavior guard supervising command pid {}", child.id());
        let code = supervise_child(&mut child, listener);
        unsafe {
            libc::close(listener);
        }
        code.map(Some)
    }

    fn supervise_child(child: &mut std::process::Child, listener: libc::c_int) -> Result<i32> {
        loop {
            if let Some(status) = child.try_wait()? {
                return Ok(exit_code(status));
            }
            let mut pfd = libc::pollfd {
                fd: listener,
                events: libc::POLLIN,
                revents: 0,
            };
            let rc = unsafe { libc::poll(&mut pfd, 1, 100) };
            if rc < 0 {
                let e = io::Error::last_os_error();
                if e.raw_os_error() == Some(libc::EINTR) {
                    continue;
                }
                log::warn!("behavior guard: poll failed: {e}");
                break;
            }
            if rc == 0 {
                continue;
            }
            let mut notif = Notif::default();
            let rc = unsafe {
                libc::ioctl(
                    listener,
                    SECCOMP_IOCTL_NOTIF_RECV as _,
                    &mut notif as *mut Notif,
                )
            };
            if rc < 0 {
                let e = io::Error::last_os_error();
                if e.raw_os_error() == Some(libc::EINTR) || e.raw_os_error() == Some(libc::ENOENT) {
                    continue;
                }
                log::warn!("behavior guard: RECV failed: {e}");
                break;
            }
            handle(listener, &notif);
        }
        let status = child.wait()?;
        Ok(exit_code(status))
    }

    fn handle(listener: libc::c_int, notif: &Notif) {
        let Some(verdict) = decide(notif) else {
            reply(listener, notif.id, Action::Continue);
            return;
        };
        match crate::consent::require(&verdict) {
            Ok(()) => reply(listener, notif.id, Action::Continue),
            Err(e) => {
                log::warn!("behavior guard refused: {e:#}");
                eprintln!("{e:#}");
                reply(listener, notif.id, Action::Refuse);
            }
        }
    }

    fn reply(listener: libc::c_int, id: u64, action: Action) {
        let resp = match action {
            Action::Continue => NotifResp {
                id,
                val: 0,
                error: 0,
                flags: SECCOMP_USER_NOTIF_FLAG_CONTINUE,
            },
            Action::Refuse => NotifResp {
                id,
                val: 0,
                error: -libc::EPERM,
                flags: 0,
            },
        };
        let rc = unsafe {
            libc::ioctl(
                listener,
                SECCOMP_IOCTL_NOTIF_SEND as _,
                &resp as *const NotifResp,
            )
        };
        if rc < 0 {
            let e = io::Error::last_os_error();
            if e.raw_os_error() != Some(libc::ENOENT) {
                log::warn!("behavior guard: SEND failed: {e}");
            }
        }
    }

    fn decide(notif: &Notif) -> Option<Verdict> {
        let nr = notif.nr;
        let pid = notif.pid as i32;
        if nr == libc::SYS_reboot as i32 {
            let reason = "a script asked the kernel to restart or power off the phone".to_string();
            return Some(runtime_event(
                process_command(pid),
                Impact::SystemPower,
                None,
                None,
                reason,
            ));
        }
        if nr == libc::SYS_init_module as i32
            || nr == libc::SYS_finit_module as i32
            || nr == libc::SYS_delete_module as i32
        {
            let reason = "a script asked the kernel to load or unload a module".to_string();
            return Some(runtime_event(
                process_command(pid),
                Impact::KernelDriver,
                None,
                None,
                reason,
            ));
        }
        if nr == libc::SYS_kexec_load as i32 || nr == SYS_KEXEC_FILE_LOAD {
            let reason = "a script asked the kernel to load different boot code".to_string();
            return Some(runtime_event(
                process_command(pid),
                Impact::KernelDriver,
                None,
                None,
                reason,
            ));
        }
        if nr == libc::SYS_ioctl as i32 {
            return decide_ioctl(notif);
        }
        let (dirfd, path_ptr, flags) = open_arguments(notif)?;
        if flags & O_PATH != 0 {
            return None;
        }
        let raw = remote_string(pid, path_ptr, 4096)?;
        if raw.is_empty() || raw.contains('\n') {
            return None;
        }
        let resolved = resolve_path(pid, dirfd, &raw);
        let block = match std::fs::metadata(&resolved) {
            Ok(meta) => meta.file_type().is_block_device(),
            Err(_) => crate::block_guard::is_device(&raw),
        };
        if !block {
            return None;
        }
        let reading = flags & O_ACCMODE == 0 && flags & O_TRUNC == 0;
        let (impact, verb) = if reading {
            (Impact::PartitionRead, "reading")
        } else {
            (Impact::WriteAccess, "writing")
        };
        let reason = format!("the running program opened {raw} for {verb}");
        Some(runtime_event(
            process_command(pid),
            impact,
            Some(&raw),
            None,
            reason,
        ))
    }

    fn open_arguments(notif: &Notif) -> Option<(i32, u64, u64)> {
        let nr = notif.nr;
        if nr == SYS_OPENAT {
            return Some((notif.args[0] as i32, notif.args[1], notif.args[2]));
        }
        #[cfg(target_arch = "x86_64")]
        {
            if nr == libc::SYS_open as i32 {
                return Some((libc::AT_FDCWD, notif.args[0], notif.args[1]));
            }
            if nr == libc::SYS_creat as i32 {
                return Some((libc::AT_FDCWD, notif.args[0], 0o241));
            }
        }
        if nr == libc::SYS_openat2 as i32 {
            let bytes = read_remote(notif.pid as i32, notif.args[2], 8)?;
            if bytes.len() < 8 {
                return None;
            }
            let flags = u64::from_le_bytes(bytes[..8].try_into().ok()?);
            return Some((notif.args[0] as i32, notif.args[1], flags));
        }
        None
    }

    fn decide_ioctl(notif: &Notif) -> Option<Verdict> {
        let pid = notif.pid as i32;
        let fd = notif.args[0] as i32;
        let request = notif.args[1] as u32;
        let (impact, what) = match request {
            0x1277 => (Impact::WriteAccess, "discarding a block device"),
            0x127d => (Impact::WriteAccess, "securely discarding a block device"),
            0x127f => (Impact::WriteAccess, "zeroing a block device"),
            0x1261 => (Impact::WriteAccess, "flushing a block device"),
            0x125f => (Impact::PartitionTable, "rereading the partition table"),
            0x1269 => (Impact::PartitionTable, "changing the partition table"),
            _ => return None,
        };
        let link = format!("/proc/{pid}/fd/{fd}");
        let block = std::fs::metadata(&link)
            .map(|meta| meta.file_type().is_block_device())
            .unwrap_or(false);
        if !block {
            return None;
        }
        let path = std::fs::read_link(&link)
            .map(|target| target.to_string_lossy().to_string())
            .unwrap_or_else(|_| format!("fd {fd}"));
        let reason = format!("the running program is {what}");
        Some(runtime_event(
            process_command(pid),
            impact,
            Some(&path),
            None,
            reason,
        ))
    }

    fn read_remote(pid: i32, addr: u64, len: usize) -> Option<Vec<u8>> {
        use std::os::unix::fs::FileExt;
        if addr == 0 {
            return None;
        }
        let file = std::fs::File::open(format!("/proc/{pid}/mem")).ok()?;
        let mut buf = vec![0u8; len];
        let mut done = 0usize;
        while done < len {
            let at = addr.checked_add(done as u64)?;
            // Never read across a page boundary: a pathname on the initial argv stack
            // can end right at the top of its mapping, and a cross-page read fails as a
            // whole. One page at a time keeps the bytes already read.
            let page_left = 4096usize - (at as usize & 4095);
            let want = (len - done).min(page_left);
            match file.read_at(&mut buf[done..done + want], at) {
                Ok(0) => break,
                Ok(n) => done += n,
                Err(_) if done > 0 => break,
                Err(_) => return None,
            }
        }
        buf.truncate(done);
        if buf.is_empty() { None } else { Some(buf) }
    }

    fn remote_string(pid: i32, addr: u64, max: usize) -> Option<String> {
        let mut out = Vec::new();
        let mut done = 0usize;
        while done < max {
            let want = (max - done).min(4096);
            let chunk = read_remote(pid, addr.checked_add(done as u64)?, want)?;
            if chunk.is_empty() {
                return None;
            }
            if let Some(pos) = chunk.iter().position(|byte| *byte == 0) {
                out.extend_from_slice(&chunk[..pos]);
                break;
            }
            out.extend_from_slice(&chunk);
            done += chunk.len();
        }
        if out.is_empty() {
            return None;
        }
        Some(String::from_utf8_lossy(&out).to_string())
    }

    fn resolve_path(pid: i32, dirfd: i32, raw: &str) -> String {
        let mapped = if let Some(rest) = raw.strip_prefix("/proc/self/") {
            format!("/proc/{pid}/{rest}")
        } else if raw == "/proc/self" {
            format!("/proc/{pid}")
        } else {
            raw.to_string()
        };
        let absolute = if mapped.starts_with('/') {
            mapped
        } else {
            let base = if dirfd == libc::AT_FDCWD {
                std::fs::read_link(format!("/proc/{pid}/cwd"))
            } else {
                std::fs::read_link(format!("/proc/{pid}/fd/{dirfd}"))
            };
            match base {
                Ok(dir) => {
                    let dir = dir.to_string_lossy();
                    format!("{}/{}", dir.trim_end_matches('/'), mapped)
                }
                Err(_) => mapped,
            }
        };
        format!("/proc/{pid}/root{absolute}")
    }

    fn process_command(pid: i32) -> String {
        let raw = match std::fs::read(format!("/proc/{pid}/cmdline")) {
            Ok(bytes) => bytes,
            Err(_) => return format!("pid {pid}"),
        };
        let parts: Vec<String> = raw
            .split(|byte| *byte == 0)
            .filter(|part| !part.is_empty())
            .map(|part| String::from_utf8_lossy(part).to_string())
            .collect();
        if parts.is_empty() {
            return format!("pid {pid}");
        }
        let joined = parts.join(" ");
        if joined.chars().count() <= 120 {
            return joined;
        }
        let cut: String = joined.chars().take(120).collect();
        format!("{cut}...")
    }
}

#[cfg(any(target_arch = "aarch64", target_arch = "x86_64"))]
pub fn supervise(command: &mut Command) -> Result<Option<i32>> {
    imp::supervise(command)
}

#[cfg(not(any(target_arch = "aarch64", target_arch = "x86_64")))]
pub fn supervise(command: &mut Command) -> Result<Option<i32>> {
    let _ = command;
    Ok(None)
}
