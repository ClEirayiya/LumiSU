//! Runtime behaviour guard for commands started through su.
//!
//! The command line alone cannot tell what a script will do: "sh /data/local/tmp/x.sh"
//! names no partition, and a loop that walks /dev/block/by-name/* is invisible to a
//! text classifier. This module puts the decision where the action happens instead:
//! the child process installs, just before exec, a seccomp user-notification filter.
//! Every open of a block device (read or write), destructive block ioctl, kernel
//! module load and restart syscall made by the script or by any of its children stops
//! in the kernel and is handed to a detached, re-executed guardian. The su parent
//! still returns the direct command status; the guardian owns the listener until
//! every filtered descendant has exited and been reaped. It resolves /proc/<pid>/root,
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
    use std::os::fd::{AsRawFd, FromRawFd, OwnedFd};
    use std::os::unix::fs::FileTypeExt;
    use std::os::unix::process::CommandExt;
    use std::os::unix::process::ExitStatusExt;

    const SECCOMP_SET_MODE_FILTER: libc::c_long = 1;
    const SECCOMP_GET_ACTION_AVAIL: libc::c_long = 2;
    const SECCOMP_FILTER_FLAG_NEW_LISTENER: libc::c_long = 0x8;
    const SECCOMP_RET_ALLOW: u32 = 0x7fff_0000;
    const SECCOMP_RET_USER_NOTIF: u32 = 0x7fc0_0000;
    const SECCOMP_USER_NOTIF_FLAG_CONTINUE: u32 = 1;

    const SECCOMP_IOCTL_NOTIF_RECV: libc::Ioctl = libc::_IOWR::<Notif>(0x21, 0);
    const SECCOMP_IOCTL_NOTIF_SEND: libc::Ioctl = libc::_IOWR::<NotifResp>(0x21, 1);

    const PR_SET_PDEATHSIG: libc::c_int = 1;
    const SECCOMP_IOCTL_NOTIF_ID_VALID: libc::Ioctl = libc::_IOW::<u64>(0x21, 2);

    const O_ACCMODE: u64 = 3;
    const O_TRUNC: u64 = 0x200;
    const O_PATH: u64 = 0x20_0000;

    /// CMSG_SPACE(4) and CMSG_LEN(4) on a 64-bit kernel; data starts at 16.
    const CMSG_SPACE_FD: usize = 24;
    const CMSG_LEN_FD: usize = 20;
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
        let mut byte = *b"L";
        let mut iov = libc::iovec {
            iov_base: byte.as_mut_ptr().cast(),
            iov_len: 1,
        };
        let mut control = [0u64; 4];
        let mut msg: libc::msghdr = unsafe { std::mem::zeroed() };
        msg.msg_iov = &mut iov;
        msg.msg_iovlen = 1;
        msg.msg_control = control.as_mut_ptr().cast();
        msg.msg_controllen = CMSG_SPACE_FD;
        unsafe {
            let cmsg = control.as_mut_ptr().cast::<libc::cmsghdr>();
            (*cmsg).cmsg_level = libc::SOL_SOCKET;
            (*cmsg).cmsg_type = libc::SCM_RIGHTS;
            (*cmsg).cmsg_len = CMSG_LEN_FD;
            std::ptr::copy_nonoverlapping(
                (&raw const fd).cast::<u8>(),
                control.as_mut_ptr().cast::<u8>().add(CMSG_DATA_OFFSET),
                std::mem::size_of::<libc::c_int>(),
            );
        }
        if unsafe { libc::sendmsg(sock, &raw const msg, libc::MSG_NOSIGNAL) } != 1 {
            return Err(io::Error::last_os_error());
        }
        Ok(())
    }

    fn wait_readable(sock: i32) -> io::Result<()> {
        let deadline = std::time::Instant::now() + std::time::Duration::from_secs(5);
        loop {
            let mut pfd = libc::pollfd {
                fd: sock,
                events: libc::POLLIN,
                revents: 0,
            };
            let rc = unsafe { libc::poll(&mut pfd, 1, 100) };
            if rc > 0 {
                return Ok(());
            }
            if rc < 0 && io::Error::last_os_error().raw_os_error() != Some(libc::EINTR) {
                return Err(io::Error::last_os_error());
            }
            if std::time::Instant::now() >= deadline {
                return Err(io::Error::new(
                    io::ErrorKind::TimedOut,
                    "behavior guardian handshake timed out",
                ));
            }
        }
    }

    fn receive_listener(sock: i32) -> io::Result<OwnedFd> {
        wait_readable(sock)?;
        let mut byte = [0u8];
        let mut iov = libc::iovec {
            iov_base: byte.as_mut_ptr().cast(),
            iov_len: 1,
        };
        let mut control = [0u64; 4];
        let mut msg: libc::msghdr = unsafe { std::mem::zeroed() };
        msg.msg_iov = &mut iov;
        msg.msg_iovlen = 1;
        msg.msg_control = control.as_mut_ptr().cast();
        msg.msg_controllen = CMSG_SPACE_FD;
        let n = unsafe { libc::recvmsg(sock, &raw mut msg, libc::MSG_CMSG_CLOEXEC) };
        let header = unsafe { &*control.as_ptr().cast::<libc::cmsghdr>() };
        if n != 1
            || byte[0] != b'L'
            || msg.msg_flags & (libc::MSG_TRUNC | libc::MSG_CTRUNC) != 0
            || msg.msg_controllen != CMSG_SPACE_FD
            || header.cmsg_len != CMSG_LEN_FD
            || header.cmsg_level != libc::SOL_SOCKET
            || header.cmsg_type != libc::SCM_RIGHTS
        {
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                "invalid guardian listener message",
            ));
        }
        let mut fd = 0i32;
        unsafe {
            std::ptr::copy_nonoverlapping(
                control.as_ptr().cast::<u8>().add(CMSG_DATA_OFFSET),
                (&raw mut fd).cast::<u8>(),
                std::mem::size_of::<i32>(),
            );
        }
        if fd < 0 {
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                "invalid listener fd",
            ));
        }
        Ok(unsafe { OwnedFd::from_raw_fd(fd) })
    }

    fn socket_pair() -> io::Result<(OwnedFd, OwnedFd)> {
        let mut pair = [-1; 2];
        if unsafe {
            libc::socketpair(
                libc::AF_UNIX,
                libc::SOCK_SEQPACKET | libc::SOCK_CLOEXEC,
                0,
                pair.as_mut_ptr(),
            )
        } != 0
        {
            return Err(io::Error::last_os_error());
        }
        Ok(unsafe { (OwnedFd::from_raw_fd(pair[0]), OwnedFd::from_raw_fd(pair[1])) })
    }

    fn send_status(sock: i32, status: u8) -> io::Result<()> {
        if unsafe { libc::send(sock, (&raw const status).cast(), 1, libc::MSG_NOSIGNAL) } != 1 {
            return Err(io::Error::last_os_error());
        }
        Ok(())
    }

    fn expect_status(sock: i32, expected: u8) -> Result<()> {
        wait_readable(sock)?;
        let mut status = 0u8;
        anyhow::ensure!(
            unsafe { libc::recv(sock, (&raw mut status).cast(), 1, 0) } == 1 && status == expected,
            "behavior guardian did not acknowledge readiness"
        );
        Ok(())
    }

    /// Exec a fresh helper after an async-signal-safe double fork. No Rust I/O,
    /// allocator or logger runs between fork and exec in the grandchild.
    fn start_guardian() -> Result<OwnedFd> {
        let (parent, child) = socket_pair()?;
        let socket = child.as_raw_fd();
        let mut command = Command::new(std::env::current_exe()?);
        command
            .arg0("csud")
            .args(["behavior-guardian", &socket.to_string()])
            .env_clear()
            .current_dir("/")
            .stdin(std::process::Stdio::null())
            .stdout(std::process::Stdio::null())
            .stderr(std::process::Stdio::null());
        // Snapshot before fork for old kernels without close_range(CLOEXEC).
        let inherited: Vec<i32> = std::fs::read_dir("/proc/self/fd")?
            .filter_map(|e| e.ok()?.file_name().to_str()?.parse().ok())
            .collect();
        unsafe {
            command.pre_exec(move || {
                if libc::setsid() < 0 {
                    return Err(io::Error::last_os_error());
                }
                let pid = libc::fork();
                if pid < 0 {
                    return Err(io::Error::last_os_error());
                }
                if pid > 0 {
                    libc::_exit(0);
                }
                // Do not leak caller pipes/files or the inherited listener into
                // the helper. CLOEXEC preserves Rust's spawn error pipe contract.
                if libc::syscall(libc::SYS_close_range, 3u32, u32::MAX, 4u32) < 0 {
                    for &fd in &inherited {
                        if fd > 2 {
                            libc::fcntl(fd, libc::F_SETFD, libc::FD_CLOEXEC);
                        }
                    }
                }
                if libc::fcntl(socket, libc::F_SETFD, 0) < 0 {
                    return Err(io::Error::last_os_error());
                }
                Ok(())
            });
        }
        let mut middle = command.spawn()?;
        drop(child);
        anyhow::ensure!(
            middle.wait()?.success(),
            "behavior guardian detachment failed"
        );
        expect_status(parent.as_raw_fd(), b'H')?;
        Ok(parent)
    }

    /// True when the runtime guard should own the command: root caller, an enforcing
    /// consent mode, and a kernel that offers seccomp user notification.
    fn active() -> bool {
        (unsafe { libc::getuid() }) == 0
            && !crate::security::ancestor_is_manager()
            && crate::consent::mode() != crate::consent::Mode::Off
            && user_notif_available()
    }

    // pre_exec counterpart of expect_status: libc calls only, no allocation or
    // wall-clock refresh on EINTR, so a signal storm cannot extend the deadline.
    fn wait_ack_raw(socket: i32) -> io::Result<()> {
        let mut start: libc::timespec = unsafe { std::mem::zeroed() };
        if unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC, &raw mut start) } != 0 {
            return Err(io::Error::last_os_error());
        }
        loop {
            let mut now: libc::timespec = unsafe { std::mem::zeroed() };
            if unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC, &raw mut now) } != 0 {
                return Err(io::Error::last_os_error());
            }
            let remaining = 5_000
                - ((now.tv_sec - start.tv_sec) * 1_000 + (now.tv_nsec - start.tv_nsec) / 1_000_000);
            if remaining <= 0 {
                return Err(io::Error::from_raw_os_error(libc::ETIMEDOUT));
            }
            let mut poll = libc::pollfd {
                fd: socket,
                events: libc::POLLIN,
                revents: 0,
            };
            let rc = unsafe { libc::poll(&raw mut poll, 1, remaining as i32) };
            if rc < 0 && io::Error::last_os_error().raw_os_error() == Some(libc::EINTR) {
                continue;
            }
            if rc < 0 {
                return Err(io::Error::last_os_error());
            }
            if rc == 0 {
                return Err(io::Error::from_raw_os_error(libc::ETIMEDOUT));
            }
            let mut status = 0u8;
            if unsafe { libc::recv(socket, (&raw mut status).cast(), 1, 0) } == 1 && status == b'A'
            {
                return Ok(());
            }
            return Err(io::Error::from_raw_os_error(libc::EPROTO));
        }
    }

    pub fn supervise(command: &mut Command) -> Result<Option<i32>> {
        if !active() {
            return Ok(None);
        }
        let guardian = start_guardian()?;
        let (parent, child_socket) = socket_pair()?;
        let socket = child_socket.as_raw_fd();
        let guardian_socket = guardian.as_raw_fd();
        let prog = build_filter();
        unsafe {
            command.pre_exec(move || {
                let fprog = SockFprog {
                    len: prog.len() as u16,
                    filter: prog.as_ptr(),
                };
                // CAP_SYS_ADMIN may install without changing NoNewPrivs. Never
                // irreversibly set NNP behind the caller's back for compatibility.
                let fd = libc::syscall(
                    libc::SYS_seccomp,
                    SECCOMP_SET_MODE_FILTER,
                    SECCOMP_FILTER_FLAG_NEW_LISTENER,
                    &fprog as *const SockFprog,
                );
                if fd < 0 {
                    return Err(io::Error::last_os_error());
                }
                let _ = libc::prctl(PR_SET_PDEATHSIG, libc::SIGKILL as libc::c_ulong, 0, 0, 0);
                // Queue a backup for the su parent, then hand ownership to the
                // helper. Do not exec even an unfiltered instruction until ACK.
                let result = (|| {
                    send_listener(socket, fd as i32)?;
                    send_listener(guardian_socket, fd as i32)?;
                    wait_ack_raw(guardian_socket)
                })();
                libc::close(socket);
                libc::close(guardian_socket);
                libc::close(fd as i32);
                result
            });
        }
        let mut child = command.spawn().map_err(|error| anyhow::anyhow!(
            "could not start guarded command without changing NoNewPrivs (CAP_SYS_ADMIN or pre-existing NoNewPrivs required): {error}"))?;
        drop(child_socket);
        let handoff = (|| -> Result<OwnedFd> {
            let listener = receive_listener(parent.as_raw_fd())?;
            // spawn returned only after the pre_exec sender received ACK; its
            // original listener stayed open throughout the bounded handoff.
            Ok(listener)
        })();
        let listener = match handoff {
            Ok(listener) => listener,
            Err(error) => {
                let _ = child.kill();
                let _ = child.wait();
                return Err(error.context("behavior guardian handoff failed; command stopped"));
            }
        };
        drop(parent);
        log::info!("behavior guardian owns command pid {}", child.id());
        // Keep a backup FD while the direct child lives, so helper failure is
        // reported and the direct child stopped rather than silently returning.
        loop {
            if let Some(status) = child.try_wait()? {
                drop(listener);
                return Ok(Some(exit_code(status)));
            }
            let mut pfd = libc::pollfd {
                fd: guardian.as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            };
            let rc = unsafe { libc::poll(&raw mut pfd, 1, 100) };
            if rc < 0 && io::Error::last_os_error().raw_os_error() == Some(libc::EINTR) {
                continue;
            }
            if rc != 0 {
                let mut status = 0u8;
                let n = unsafe {
                    libc::recv(
                        guardian.as_raw_fd(),
                        (&raw mut status).cast(),
                        1,
                        libc::MSG_DONTWAIT,
                    )
                };
                if n == 1 && status == b'D' {
                    return Ok(Some(exit_code(child.wait()?)));
                }
                let _ = child.kill();
                let _ = child.wait();
                anyhow::bail!("behavior guardian failed while the command was running");
            }
        }
    }

    pub fn run_guardian(socket: i32) -> Result<()> {
        use std::os::unix::fs::MetadataExt;
        anyhow::ensure!(
            socket > 2 && (unsafe { libc::getuid() }) == 0 && unsafe { libc::geteuid() } == 0,
            "behavior guardian requires root and a private socket"
        );
        let control = unsafe { OwnedFd::from_raw_fd(socket) };
        let mut kind = 0i32;
        let mut size = std::mem::size_of_val(&kind) as libc::socklen_t;
        anyhow::ensure!(
            unsafe {
                libc::getsockopt(
                    socket,
                    libc::SOL_SOCKET,
                    libc::SO_TYPE,
                    (&raw mut kind).cast(),
                    &raw mut size,
                )
            } == 0
                && kind == libc::SOCK_SEQPACKET,
            "behavior guardian requires a private seqpacket socket"
        );
        let mut peer: libc::ucred = unsafe { std::mem::zeroed() };
        let mut length = std::mem::size_of_val(&peer) as libc::socklen_t;
        anyhow::ensure!(
            unsafe {
                libc::getsockopt(
                    socket,
                    libc::SOL_SOCKET,
                    libc::SO_PEERCRED,
                    (&raw mut peer).cast(),
                    &raw mut length,
                )
            } == 0
                && peer.uid == 0,
            "behavior guardian peer is not root"
        );
        let own = std::fs::metadata("/proc/self/exe")?;
        let source = std::fs::metadata(format!("/proc/{}/exe", peer.pid))?;
        anyhow::ensure!(
            source.dev() == own.dev() && source.ino() == own.ino(),
            "behavior guardian peer executable does not match"
        );
        send_status(socket, b'H')?;
        let listener = receive_listener(socket)?;
        let mut nonexistent_id = 0u64;
        let rc = unsafe {
            libc::ioctl(
                listener.as_raw_fd(),
                SECCOMP_IOCTL_NOTIF_ID_VALID,
                &mut nonexistent_id,
            )
        };
        anyhow::ensure!(
            rc < 0 && io::Error::last_os_error().raw_os_error() == Some(libc::ENOENT),
            "received fd is not a seccomp listener"
        );
        send_status(socket, b'A')?;
        let result = supervise_listener(&std::sync::Arc::new(listener));
        let _ = send_status(
            control.as_raw_fd(),
            if result.is_ok() { b'D' } else { b'F' },
        );
        if let Err(error) = &result {
            log::error!("behavior guardian fatal error: {error:#}");
        }
        result
    }

    fn supervise_listener(owner: &std::sync::Arc<OwnedFd>) -> Result<()> {
        // Never queue the receive thread behind an approval. Bounded workers own
        // their listener reference; excess risky requests fail, ordinary I/O does not.
        const MAX_IN_FLIGHT: usize = 8;
        let listener = owner.as_raw_fd();
        let mut workers: Vec<std::thread::JoinHandle<Result<()>>> = Vec::new();
        loop {
            let mut index = 0;
            while index < workers.len() {
                if workers[index].is_finished() {
                    workers
                        .swap_remove(index)
                        .join()
                        .map_err(|_| anyhow::anyhow!("runtime worker panicked"))??;
                } else {
                    index += 1;
                }
            }
            let mut pfd = libc::pollfd {
                fd: listener,
                events: libc::POLLIN,
                revents: 0,
            };
            let rc = unsafe { libc::poll(&mut pfd, 1, 100) };
            if rc < 0 {
                if io::Error::last_os_error().raw_os_error() == Some(libc::EINTR) {
                    continue;
                }
                return Err(io::Error::last_os_error().into());
            }
            // HUP means all filter users are terminated AND reaped, including
            // background descendants. Direct-child exit alone is not enough.
            if pfd.revents & libc::POLLHUP != 0 {
                for worker in workers {
                    worker
                        .join()
                        .map_err(|_| anyhow::anyhow!("runtime worker panicked"))??;
                }
                return Ok(());
            }
            anyhow::ensure!(
                pfd.revents & (libc::POLLNVAL | libc::POLLERR) == 0,
                "listener poll error"
            );
            if pfd.revents & libc::POLLIN == 0 {
                continue;
            }
            let mut notif = Notif::default();
            if unsafe { libc::ioctl(listener, SECCOMP_IOCTL_NOTIF_RECV, &raw mut notif) } < 0 {
                if matches!(
                    io::Error::last_os_error().raw_os_error(),
                    Some(libc::EINTR | libc::ENOENT)
                ) {
                    continue;
                }
                return Err(io::Error::last_os_error().into());
            }
            if !notification_valid(listener, notif.id)? {
                continue;
            }
            if crate::consent::mode() == crate::consent::Mode::Off {
                reply(listener, notif.id, Action::Continue)?;
                continue;
            }
            let Some(verdict) = decide(&notif) else {
                reply(listener, notif.id, Action::Continue)?;
                continue;
            };
            if workers.len() >= MAX_IN_FLIGHT {
                log::warn!(
                    "runtime approval capacity reached; refusing notification {}",
                    notif.id
                );
                reply(listener, notif.id, Action::Refuse)?;
                continue;
            }
            let owner = std::sync::Arc::clone(owner);
            match std::thread::Builder::new()
                .name("runtime-approval".into())
                .spawn(move || handle(owner.as_raw_fd(), &notif, &verdict))
            {
                Ok(worker) => workers.push(worker),
                Err(error) => {
                    log::error!("could not start runtime approval worker: {error}");
                    reply(listener, notif.id, Action::Refuse)?;
                }
            }
        }
    }

    fn notification_valid(listener: i32, id: u64) -> Result<bool> {
        loop {
            if unsafe { libc::ioctl(listener, SECCOMP_IOCTL_NOTIF_ID_VALID, &id) } == 0 {
                return Ok(true);
            }
            match io::Error::last_os_error().raw_os_error() {
                Some(libc::EINTR) => {}
                Some(libc::ENOENT) => return Ok(false),
                _ => return Err(io::Error::last_os_error().into()),
            }
        }
    }

    fn handle(listener: i32, notif: &Notif, verdict: &Verdict) -> Result<()> {
        if !notification_valid(listener, notif.id)? {
            return Ok(());
        }
        let result =
            crate::consent::RuntimeSubject::capture(notif.pid as i32).and_then(|subject| {
                crate::consent::require_runtime(verdict, &subject, notif.id, &|| {
                    notification_valid(listener, notif.id)
                })
            });
        match result {
            Ok(()) => reply(listener, notif.id, Action::Continue),
            Err(error) => {
                log::warn!("behavior guard refused: {error:#}");
                reply(listener, notif.id, Action::Refuse)
            }
        }
    }

    fn reply(listener: i32, id: u64, action: Action) -> Result<()> {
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
        loop {
            if unsafe { libc::ioctl(listener, SECCOMP_IOCTL_NOTIF_SEND, &raw const resp) } == 0 {
                return Ok(());
            }
            match io::Error::last_os_error().raw_os_error() {
                Some(libc::EINTR) => {}
                Some(libc::ENOENT) => return Ok(()),
                _ => return Err(io::Error::last_os_error().into()),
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

#[cfg(any(target_arch = "aarch64", target_arch = "x86_64"))]
pub fn run_guardian(socket: i32) -> Result<()> {
    imp::run_guardian(socket)
}

#[cfg(not(any(target_arch = "aarch64", target_arch = "x86_64")))]
pub fn run_guardian(_socket: i32) -> Result<()> {
    anyhow::bail!("runtime guardian is unsupported on this architecture")
}

#[cfg(not(any(target_arch = "aarch64", target_arch = "x86_64")))]
pub fn supervise(command: &mut Command) -> Result<Option<i32>> {
    let _ = command;
    Ok(None)
}
