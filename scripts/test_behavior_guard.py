#!/usr/bin/env python3
"""Bounded Linux host tests of production behavior_guard/consent/security.

No Android/Scene device claim. Only consent/security disk path literals are relocated;
the exact SHA256 and every textual substitution are retained alongside actual results.
"""
import hashlib
import json
import os
from pathlib import Path
import signal
import socket
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "diagnostics/scene-runtime-repro/task44"
CARGO = Path("/root/.cargo/bin/cargo")
HARNESS = r'''#![allow(dead_code)]
#[path = "@BEHAVIOR@"] mod behavior_guard;
#[path = "@BLOCK@"] mod block_guard;
mod consent;
mod security;
const CONFIG: &str = "@CONFIG@";
const DATA: &str = "@DATA@";
mod defs { pub const DEFAULT_PACKAGE_NAME: &str = "invalid.task44.fixture"; }
mod script_review { #[path = "@LAUNCHER@"] pub mod launcher; pub mod packages { pub fn is_manager_uid(_: u32) -> bool { false } } }
mod security_guard { pub fn sync_kernel() -> anyhow::Result<()> { Ok(()) } }
mod partitions {
    pub fn is_mismatch() -> bool { false }
    pub fn check_named(_: &str) -> anyhow::Result<Option<String>> { Ok(None) }
    pub fn mismatch_lines() -> Vec<String> { vec![] }
    pub fn write_state(_: bool, _: &[String]) -> anyhow::Result<()> { Ok(()) }
}
// Keep the real JSON crate in scope: its primitive PartialEq implementations
// expose ambiguous casts that a minimal three-dependency fixture misses.
use serde_json as _;
use anyhow::{Context, Result, bail, ensure};
use std::{ffi::CString, io, os::fd::AsRawFd, process::Command, time::{Duration, Instant}};
struct Logger;
impl log::Log for Logger {
    fn enabled(&self, _: &log::Metadata<'_>) -> bool {
        true
    }
    fn log(&self, record: &log::Record<'_>) {
        eprintln!("PRODUCTION_LOG {} {}", record.level(), record.args());
    }
    fn flush(&self) {}
}
static LOGGER: Logger = Logger;
fn errno() -> i32 {
    io::Error::last_os_error().raw_os_error().unwrap_or(-1)
}
fn nnp() -> i32 {
    unsafe { libc::prctl(libc::PR_GET_NO_NEW_PRIVS, 0, 0, 0, 0) }
}
fn emit(fd: i32, text: &str) {
    let mut bytes = text.as_bytes();
    while !bytes.is_empty() {
        let n = unsafe { libc::write(fd, bytes.as_ptr().cast(), bytes.len()) };
        if n < 0 && errno() == libc::EINTR {
            continue;
        }
        if n <= 0 {
            unsafe { libc::_exit(91) }
        }
        bytes = &bytes[n as usize..];
    }
}
fn pipe() -> Result<[i32; 2]> {
    let mut fds = [-1; 2];
    ensure!(
        unsafe { libc::pipe(fds.as_mut_ptr()) } == 0,
        "pipe: {}",
        io::Error::last_os_error()
    );
    Ok(fds)
}
fn byte(fd: i32) -> bool {
    let mut b = 0u8;
    loop {
        let rc = unsafe { libc::read(fd, (&mut b as *mut u8).cast(), 1) };
        if rc < 0 && errno() == libc::EINTR {
            continue;
        }
        return rc == 1;
    }
}
fn close(fd: i32) {
    unsafe {
        libc::close(fd);
    }
}

fn observe(fd: i32, phase: &str, path: &CString, preopened: i32, ioctl_fd: i32) {
    let opened = unsafe {
        libc::syscall(
            libc::SYS_openat,
            libc::AT_FDCWD,
            path.as_ptr(),
            libc::O_RDONLY,
            0,
        )
    };
    let open_errno = if opened < 0 { errno() } else { 0 };
    let mut buf = [0u8; 64];
    let read_rc = if opened >= 0 {
        let rc = unsafe { libc::read(opened as i32, buf.as_mut_ptr().cast(), buf.len()) };
        close(opened as i32);
        rc
    } else {
        -1
    };
    let mut available = -1i32;
    let ioctl_rc = unsafe { libc::ioctl(ioctl_fd, libc::FIONREAD, &mut available) };
    let ioctl_errno = if ioctl_rc < 0 { errno() } else { 0 };
    let pread_rc = unsafe { libc::pread(preopened, buf.as_mut_ptr().cast(), buf.len(), 0) };
    let pread_errno = if pread_rc < 0 { errno() } else { 0 };
    let pid = unsafe { libc::getpid() };
    let ppid = unsafe { libc::getppid() };
    let mut death = -1i32;
    unsafe {
        libc::prctl(libc::PR_GET_PDEATHSIG, &mut death, 0, 0, 0);
    }
    emit(
        fd,
        &format!(
            "{{\"event\":\"observation\",\"phase\":\"{phase}\",\"pid\":{pid},\"ppid\":{ppid},\"nnp\":{},\"pdeathsig\":{death},\"open_rc\":{opened},\"open_errno\":{open_errno},\"read_rc\":{read_rc},\"ioctl_rc\":{ioctl_rc},\"ioctl_errno\":{ioctl_errno},\"available\":{available},\"pread_rc\":{pread_rc},\"pread_errno\":{pread_errno}}}\n",
            nnp()
        ),
    );
}

fn target(args: &[String]) -> Result<()> {
    let path = CString::new(args[2].as_str())?;
    let report: i32 = args[3].parse()?;
    let gate: i32 = args[4].parse()?;
    let preopened: i32 = args[5].parse()?;
    let ioctl_fd: i32 = args[6].parse()?;
    let ready = pipe()?;
    let before = nnp();
    let clear_rc = unsafe { libc::prctl(libc::PR_SET_NO_NEW_PRIVS, 0, 0, 0, 0) };
    let clear_errno = if clear_rc < 0 { errno() } else { 0 };
    emit(
        report,
        &format!(
            "{{\"event\":\"direct_exec\",\"pid\":{},\"nnp_before\":{before},\"clear_rc\":{clear_rc},\"clear_errno\":{clear_errno},\"nnp_after\":{}}}\n",
            unsafe { libc::getpid() },
            nnp()
        ),
    );
    let child = unsafe { libc::fork() };
    ensure!(child >= 0, "fork: {}", io::Error::last_os_error());
    if child == 0 {
        close(ready[0]);
        observe(report, "before_direct_exit", &path, preopened, ioctl_fd);
        emit(ready[1], "R");
        close(ready[1]);
        if !byte(gate) {
            unsafe { libc::_exit(92) }
        }
        observe(report, "after_supervise_return", &path, preopened, ioctl_fd);
        close(gate);
        close(report);
        unsafe { libc::_exit(0) }
    }
    close(ready[1]);
    ensure!(
        byte(ready[0]),
        "descendant did not finish pre-exit observation"
    );
    close(ready[0]);
    emit(
        report,
        &format!(
            "{{\"event\":\"direct_exiting\",\"pid\":{},\"descendant_pid\":{child},\"exit_code\":23}}\n",
            unsafe { libc::getpid() }
        ),
    );
    // Deliberately leave the forked worker alive, as a background shell helper would.
    unsafe { libc::_exit(23) }
}

fn collect(fd: i32) -> Result<String> {
    let deadline = Instant::now() + Duration::from_secs(5);
    let mut bytes = Vec::new();
    loop {
        ensure!(Instant::now() < deadline, "report pipe timed out");
        let mut pfd = libc::pollfd {
            fd,
            events: libc::POLLIN | libc::POLLHUP,
            revents: 0,
        };
        let rc = unsafe { libc::poll(&mut pfd, 1, 100) };
        if rc < 0 && errno() == libc::EINTR {
            continue;
        }
        ensure!(rc >= 0, "poll failed: {}", io::Error::last_os_error());
        if rc == 0 {
            continue;
        }
        let mut buf = [0u8; 4096];
        let n = unsafe { libc::read(fd, buf.as_mut_ptr().cast(), buf.len()) };
        if n == 0 {
            break;
        }
        ensure!(n > 0, "report read failed: {}", io::Error::last_os_error());
        bytes.extend_from_slice(&buf[..n as usize]);
        ensure!(bytes.len() < 65536, "report too large");
    }
    Ok(String::from_utf8(bytes)?)
}

fn lifecycle(mode: &str, path: &str) -> Result<()> {
    ensure!(
        unsafe { libc::getuid() } == 0,
        "production active() requires root uid"
    );
    let initial_nnp = nnp();
    std::fs::write(CONFIG, format!("mode={mode}\ntimeout=5\n"))?;
    unsafe {

        ensure!(
            libc::prctl(libc::PR_SET_CHILD_SUBREAPER, 1, 0, 0, 0) == 0,
            "subreaper failed"
        );
    }
    let report = pipe()?;
    let gate = pipe()?;
    let payload = pipe()?;
    emit(payload[1], "X");
    let file = std::fs::File::open(path)?;
    let mut command = Command::new(std::env::current_exe()?);
    command.args([
        "target",
        path,
        &report[1].to_string(),
        &gate[0].to_string(),
        &file.as_raw_fd().to_string(),
        &payload[0].to_string(),
    ]);
    // Explicitly preserve this diagnostic data fd across exec.
    let flags = unsafe { libc::fcntl(file.as_raw_fd(), libc::F_GETFD) };
    ensure!(
        unsafe { libc::fcntl(file.as_raw_fd(), libc::F_SETFD, flags & !libc::FD_CLOEXEC) } == 0,
        "clear cloexec"
    );
    let start = Instant::now();
    let result = behavior_guard::supervise(&mut command)?;
    let direct_code = match result {
        Some(code) => code,
        None => command
            .status()?
            .code()
            .context("direct child was signalled")?,
    };
    let ms = start.elapsed().as_millis();
    ensure!(nnp() == initial_nnp, "supervisor changed NoNewPrivs");
    ensure!(
        direct_code == 23,
        "direct child code {direct_code}, expected 23"
    );
    ensure!(
        mode != "ask" || result == Some(23),
        "Ask did not activate production supervisor"
    );
    ensure!(
        mode != "off" || result.is_none(),
        "Off unexpectedly activated supervisor"
    );
    println!(
        "{{\"event\":\"supervise_return\",\"mode\":\"{mode}\",\"supervised\":{},\"direct_code\":{direct_code},\"elapsed_ms\":{ms},\"supervisor_pid\":{},\"supervisor_nnp\":{}}}",
        result.is_some(),
        unsafe { libc::getpid() },
        nnp()
    );
    // Release only after production supervise has returned and closed its listener.
    close(report[1]);
    close(gate[0]);
    emit(gate[1], "G");
    close(gate[1]);
    print!("{}", collect(report[0])?);
    close(report[0]);
    close(payload[0]);
    close(payload[1]);
    let mut status = 0;
    let child = unsafe { libc::waitpid(-1, &mut status, 0) };
    ensure!(
        child > 0 && libc::WIFEXITED(status) && libc::WEXITSTATUS(status) == 0,
        "descendant cleanup failed pid={child} status={status}"
    );
    let deadline = Instant::now() + Duration::from_secs(5);
    let mut reaped = 1;
    loop {
        let extra = unsafe { libc::waitpid(-1, &mut status, libc::WNOHANG) };
        if extra == -1 && errno() == libc::ECHILD { break; }
        ensure!(Instant::now() < deadline, "guardian did not exit after all filter users were reaped");
        if extra > 0 { ensure!(libc::WIFEXITED(status) && libc::WEXITSTATUS(status) == 0, "guardian failed"); reaped += 1; }
        std::thread::sleep(Duration::from_millis(10));
    }
    ensure!(reaped == if mode == "off" { 1 } else { 2 }, "wrong worker/guardian cleanup count");
    println!("{{\"event\":\"cleanup\",\"reaped\":{reaped},\"remaining_errno\":10}}");
    Ok(())
}


fn concurrent_target(saturated: bool) -> Result<()> {
    let mut risks = Vec::new();
    for _ in 0..if saturated {12} else {1} { risks.push(std::thread::spawn(|| {
        let path = CString::new("/dev/block/task44-fixture-never-exists").unwrap();
        let rc = unsafe { libc::syscall(libc::SYS_openat, libc::AT_FDCWD, path.as_ptr(), libc::O_RDONLY, 0) };
        println!("CONCURRENT_RISK rc={rc} errno={}", errno());
    })); }
    std::thread::sleep(Duration::from_millis(100));
    let pipe = pipe()?;
    emit(pipe[1], "X");
    let path = CString::new("/dev/null")?;
    let start = Instant::now();
    let fd = unsafe { libc::syscall(libc::SYS_openat, libc::AT_FDCWD, path.as_ptr(), libc::O_RDONLY, 0) };
    let mut available = 0i32;
    let rc = unsafe { libc::ioctl(pipe[0], libc::FIONREAD, &mut available) };
    println!("CONCURRENT_ORDINARY elapsed_ms={} open_rc={fd} ioctl_rc={rc} available={available}", start.elapsed().as_millis());
    ensure!(fd >= 0 && rc == 0 && available == 1, "ordinary concurrent I/O failed");
    close(fd as i32); close(pipe[0]); close(pipe[1]);
    for risk in risks { risk.join().unwrap(); }
    std::process::exit(23);
}

fn request_target(threaded: bool) -> Result<()> {
    let work = || {
        println!("REQUEST_SUBJECT pid={} tid={}", std::process::id(), unsafe {libc::syscall(libc::SYS_gettid)});
        let path = CString::new("/dev/block/task44-fixture-never-exists").unwrap();
        let rc = unsafe { libc::syscall(libc::SYS_openat, libc::AT_FDCWD, path.as_ptr(), libc::O_RDONLY, 0) };
        let err = if rc < 0 { errno() } else { 0 };
        println!("REQUEST_RESULT rc={rc} errno={err} nnp={}", nnp());
    };
    if threaded { std::thread::spawn(work).join().unwrap(); } else { work(); }
    std::process::exit(23);
}

fn request_case(mode: &str) -> Result<()> {
    unsafe { libc::prctl(libc::PR_SET_CHILD_SUBREAPER, 1, 0, 0, 0); }
    let base_mode = if mode == "kill" { "kill" } else { "ask" };
    std::fs::write(CONFIG, format!("mode={base_mode}\ntimeout=5\ntimeout_kills={}\n", u8::from(mode == "timeout-kill")))?;
    let mut sentinel = Command::new("/bin/sleep").arg("20").spawn()?;
    let controller = if mode == "kill" { None } else {
        let mode = mode.to_string();
        Some(std::thread::spawn(move || -> Result<()> {
            let deadline = Instant::now() + Duration::from_secs(8);
            let entry = loop {
                let entry = std::fs::read_dir(format!("{DATA}/consent"))?.filter_map(Result::ok)
                    .find(|entry| entry.path().extension().is_some_and(|e| e == "req"));
                if let Some(entry) = entry { break entry; }
                ensure!(Instant::now() < deadline, "runtime request did not appear");
                std::thread::sleep(Duration::from_millis(10));
            };
            let body = std::fs::read_to_string(entry.path())?;
            let field = |name: &str| -> Result<u64> {
                body.lines().find_map(|line| line.strip_prefix(name)).context("missing subject field")?
                    .parse().map_err(Into::into)
            };
            let pid = field("pid=")?;
            let tid = field("tid=")?;
            ensure!(pid != std::process::id() as u64 && field("uid=")? == 0, "wrong runtime request subject: {body}");
            ensure!(field("start_time=")? > 0, "missing subject start time");
            if mode == "threaded" { ensure!(pid != tid, "test expected a distinct notification thread"); }
            println!("REQUEST_FIELDS pid={pid} tid={tid} uid=0 start_time={}", field("start_time=")?);
            std::thread::sleep(Duration::from_millis(if mode == "concurrent" || mode == "saturation" { 1500 } else { 150 }));
            if mode == "off" || mode == "saturation" { consent::set_mode(consent::Mode::Off)?; }
            else if mode == "off-ask" {
                consent::set_mode(consent::Mode::Off)?;
                consent::set_mode(consent::Mode::Ask)?;
                let id = entry.path().file_stem().unwrap().to_str().unwrap().to_string();
                ensure!(consent::answer(&id, "session").is_err(), "cancelled card accepted a late session");
                println!("OFF_ASK_LATE_SESSION_REJECTED id={id}");
            }
            else if mode == "cancelled" { ensure!(unsafe {libc::kill(pid as i32, libc::SIGTERM)} == 0, "kill fixture target"); }
            else if mode != "timeout" && mode != "timeout-kill" {
                let id = entry.path().file_stem().unwrap().to_str().unwrap().to_string();
                let answer = if mode == "deny" { "deny" } else { "allow" };
                consent::answer(&id, answer)?;
            }
            Ok(())
        }))
    };
    let mut command = Command::new(std::env::current_exe()?);
    command.arg(if mode == "saturation" { "saturated-target" } else if mode == "concurrent" { "concurrent-target" } else if mode == "threaded" {"request-thread"} else {"request-target"});
    let started = Instant::now();
    let result = behavior_guard::supervise(&mut command)?;
    let decision_ms = started.elapsed().as_millis();
    ensure!(result == Some(if mode == "kill" || mode == "timeout-kill" { 137 } else if mode == "cancelled" {143} else { 23 }), "wrong request exit {result:?}");
    if let Some(controller) = controller { controller.join().unwrap()?; }
    if mode == "off-ask" { ensure!(!std::path::Path::new(&format!("{DATA}/consent/session")).exists(), "cancelled card populated session cache"); }
    ensure!(sentinel.try_wait()?.is_none(), "unrelated process was killed");
    sentinel.kill()?; sentinel.wait()?;
    let deadline = Instant::now() + Duration::from_secs(4);
    loop {
        let mut status = 0;
        let pid = unsafe { libc::waitpid(-1, &mut status, libc::WNOHANG) };
        if pid < 0 && errno() == libc::ECHILD { break; }
        ensure!(Instant::now() < deadline, "request guardian not reaped");
        std::thread::sleep(Duration::from_millis(10));
    }
    println!("REQUEST_CASE mode={mode} decision_ms={decision_ms} exit={} elapsed_ms={} sentinel_survived=true", result.unwrap(), started.elapsed().as_millis());
    Ok(())
}

fn subject_tests() -> Result<()> {
    let subject = consent::RuntimeSubject::capture(std::process::id() as i32)?;
    ensure!(subject.is_current(), "current subject missing");
    let mut wrong = subject.clone(); wrong.start_time += 1;
    ensure!(!wrong.is_current(), "recycled identity accepted");
    let verdict = block_guard::runtime_event("fixture".into(), block_guard::Impact::PartitionRead,
        Some("/dev/block/task44-fixture-never-exists"), None, "fixture".into());
    ensure!(consent::require_runtime(&verdict, &wrong, 10, &|| Ok(true)).is_err(), "changed subject accepted");
    ensure!(consent::require_runtime(&verdict, &subject, 11, &|| Ok(false)).is_err(), "expired notification accepted");
    ensure!(behavior_guard::run_guardian(0).is_err(), "invalid helper fd accepted");
    use std::os::fd::IntoRawFd;
    let fd = std::fs::File::open("/dev/null")?.into_raw_fd();
    ensure!(behavior_guard::run_guardian(fd).is_err(), "regular file accepted as control socket");
    let pipe = pipe()?;
    ensure!(behavior_guard::run_guardian(pipe[0]).is_err(), "pipe accepted as control socket");
    close(pipe[1]);
    let mut sockets = [0i32; 2];
    ensure!(unsafe {libc::socketpair(libc::AF_UNIX, libc::SOCK_STREAM, 0, sockets.as_mut_ptr())} == 0, "stream pair");
    ensure!(behavior_guard::run_guardian(sockets[0]).is_err(), "stream accepted as seqpacket control");
    close(sockets[1]);
    ensure!(unsafe {libc::socketpair(libc::AF_UNIX, libc::SOCK_SEQPACKET, 0, sockets.as_mut_ptr())} == 0, "packet pair");
    let bad = std::fs::File::open("/dev/null")?;
    let mut control = [0u64; 3];
    let mut marker = b'L';
    let mut iov = libc::iovec {iov_base: (&mut marker as *mut u8).cast(), iov_len:1};
    let mut msg: libc::msghdr = unsafe {std::mem::zeroed()};
    msg.msg_iov = &mut iov; msg.msg_iovlen=1;
    msg.msg_control = control.as_mut_ptr().cast(); msg.msg_controllen=std::mem::size_of_val(&control);
    unsafe {
        let header = libc::CMSG_FIRSTHDR(&msg);
        (*header).cmsg_level=libc::SOL_SOCKET; (*header).cmsg_type=libc::SCM_RIGHTS;
        (*header).cmsg_len=libc::CMSG_LEN(std::mem::size_of::<i32>() as u32) as usize;
        std::ptr::write(libc::CMSG_DATA(header).cast::<i32>(), bad.as_raw_fd());
        ensure!(libc::sendmsg(sockets[1], &msg, libc::MSG_NOSIGNAL) == 1, "send bad listener");
    }
    ensure!(behavior_guard::run_guardian(sockets[0]).is_err(), "nonlistener SCM_RIGHTS accepted");
    close(sockets[1]);
    println!("SUBJECT_IDENTITY_TESTS_OK fake_file_pipe_stream_listener_rejected");
    Ok(())
}

fn stdio_case() -> Result<()> {
    std::fs::write(CONFIG, "mode=ask\ntimeout=5\n")?;
    let mut command = Command::new("/bin/sh");
    command.args(["-c", "(exec >/dev/null 2>&1; sleep 1) & exit 23"]);
    let code = behavior_guard::supervise(&mut command)?.context("stdio was not supervised")?;
    println!("STDIO_CODE={code}");
    std::process::exit(code);
}


fn reap_fixture_helpers() -> Result<()> {
    let until = Instant::now() + Duration::from_secs(8);
    loop {
        let mut status = 0;
        let pid = unsafe { libc::waitpid(-1, &mut status, libc::WNOHANG) };
        if pid < 0 && errno() == libc::ECHILD { return Ok(()); }
        ensure!(Instant::now() < until, "fixture helper was not reaped");
        std::thread::sleep(Duration::from_millis(10));
    }
}

fn reset_case(mode: &str) -> Result<()> {
    use std::sync::{Arc, atomic::{AtomicBool, Ordering}};
    std::fs::write(CONFIG, "mode=ask\ntimeout=5\n")?;
    consent::reset()?;
    let subject=consent::RuntimeSubject::capture(std::process::id() as i32)?;
    let id=format!("{:010}{:020}{:020}",subject.tgid,subject.start_time,42u64);
    let req=format!("{DATA}/consent/{id}.req");
    let ans=format!("{DATA}/consent/{id}.ans");
    let signal=Arc::new(AtomicBool::new(false));
    let done=Arc::new(AtomicBool::new(false));
    let stop=Arc::new(AtomicBool::new(false));
    let resetter=if mode=="serialized" {
        let (signal,done,stop)=(signal.clone(),done.clone(),stop.clone());
        Some(std::thread::spawn(move || -> Result<()> {
            let deadline=Instant::now()+Duration::from_secs(6);
            while !signal.load(Ordering::SeqCst) {
                ensure!(!stop.load(Ordering::SeqCst) && Instant::now()<deadline,"reset synchronization not reached");
                std::thread::sleep(Duration::from_millis(1));
            }
            consent::reset()?;
            done.store(true,Ordering::SeqCst);
            Ok(())
        }))
    } else {None};
    let request=req.clone(); let answer_id=id.clone();
    let controller=std::thread::spawn(move || -> Result<()> {
        let deadline=Instant::now()+Duration::from_secs(4);
        while !std::path::Path::new(&request).exists() {
            ensure!(Instant::now()<deadline,"reset request missing");
            std::thread::sleep(Duration::from_millis(1));
        }
        consent::answer(&answer_id,"session")
    });
    let saw_answer=AtomicBool::new(false);
    let triggered=AtomicBool::new(false);
    let verdict=block_guard::runtime_event("reset regression".into(),block_guard::Impact::PartitionRead,
        Some("/dev/block/task44-reset-never-exists"),None,"test real consent terminal state".into());
    // Only the external notification-validity callback coordinates the test.
    // The production consent body is unmodified. Seeing an answer and then its
    // removal locates the final validation *after* it was read by production.
    let result=consent::require_runtime(&verdict,&subject,42,&|| {
        if std::path::Path::new(&ans).exists() {saw_answer.store(true,Ordering::SeqCst);}
        else if saw_answer.load(Ordering::SeqCst) && !triggered.swap(true,Ordering::SeqCst) {
            if mode=="missing" {std::fs::remove_file(&req)?;}
            else {
                signal.store(true,Ordering::SeqCst);
                std::thread::sleep(Duration::from_millis(100));
                ensure!(!done.load(Ordering::SeqCst),"reset crossed the terminal commit lock");
            }
        }
        Ok(true)
    });
    controller.join().unwrap()?;
    stop.store(true,Ordering::SeqCst);
    if let Some(resetter)=resetter {resetter.join().unwrap()?;}
    ensure!(triggered.load(Ordering::SeqCst),"did not test after answer read");
    ensure!(result.is_ok()==(mode=="serialized"),"unexpected terminal result {result:?}");
    ensure!(!std::path::Path::new(&format!("{DATA}/consent/session")).exists(),"reset/deleted request repopulated session");
    ensure!(consent::answer(&id,"session").is_err(),"late answer resurrected finished request");
    println!("RESET_AFTER_ANSWER_OK mode={mode} session_present=false");
    Ok(())
}

fn session_target() -> Result<()> {
    for round in 0..2 {
        let jobs: Vec<_> = (0..2).map(|i| std::thread::spawn(move || -> Result<()> {
            let path = CString::new(format!("/dev/block/task44-session-{i}"))?;
            let rc = unsafe {libc::syscall(libc::SYS_openat, libc::AT_FDCWD, path.as_ptr(), libc::O_RDONLY, 0)};
            ensure!(rc == -1 && errno() == libc::ENOENT, "session request did not continue");
            println!("PARALLEL_SESSION_ACCESS round={round} index={i}");
            Ok(())
        })).collect();
        for job in jobs { job.join().unwrap()?; }
    }
    std::process::exit(23)
}

fn session_case() -> Result<()> {
    unsafe {libc::prctl(libc::PR_SET_CHILD_SUBREAPER, 1, 0, 0, 0);}
    std::fs::write(CONFIG, "mode=ask\ntimeout=5\n")?;
    let controller = std::thread::spawn(|| -> Result<()> {
        let deadline = Instant::now()+Duration::from_secs(8);
        let entries = loop {
            let entries:Vec<_> = std::fs::read_dir(format!("{DATA}/consent"))?.filter_map(Result::ok)
                .filter(|e| e.path().extension().is_some_and(|x| x=="req")).collect();
            if entries.len()==2 {break entries;}
            ensure!(Instant::now()<deadline, "two session requests never appeared");
            std::thread::sleep(Duration::from_millis(10));
        };
        for entry in entries {
            let id=entry.path().file_stem().unwrap().to_str().unwrap().to_string();
            consent::answer(&id,"session")?;
        }
        Ok(())
    });
    let start=Instant::now();
    let mut cmd=Command::new(std::env::current_exe()?); cmd.arg("session-target");
    ensure!(behavior_guard::supervise(&mut cmd)?==Some(23),"session target exit");
    controller.join().unwrap()?;
    let keys=std::fs::read_to_string(format!("{DATA}/consent/session"))?;
    ensure!(keys.lines().count()==2,"lost parallel session cache update: {keys}");
    ensure!(start.elapsed()<Duration::from_secs(3),"cached repeat unexpectedly waited");
    reap_fixture_helpers()?;
    println!("PARALLEL_SESSION_OK unique_keys=2 repeated_accesses=2 elapsed_ms={}",start.elapsed().as_millis());
    Ok(())
}

fn capability_case(mode: &str, path: &str) -> Result<()> {
    // Drop the bounding-set bit as well: uid0 must not regain it during exec.
    #[repr(C)] struct Header { version: u32, pid: i32 }
    #[repr(C)] #[derive(Clone, Copy)] struct Data { effective: u32, permitted: u32, inheritable: u32 }
    let mut header = Header { version: 0x20080522, pid: 0 };
    let mut data = [Data { effective: 0, permitted: 0, inheritable: 0 }; 2];
    unsafe {
        ensure!(libc::syscall(libc::SYS_capget, &mut header, data.as_mut_ptr()) == 0, "capget");
        ensure!(libc::prctl(libc::PR_CAPBSET_DROP, 21, 0, 0, 0) == 0, "drop admin bounding set");
        let mask = !(1u32 << 21);
        data[0].effective &= mask;
        data[0].permitted &= mask;
        data[0].inheritable &= mask;
        ensure!(libc::syscall(libc::SYS_capset, &header, data.as_ptr()) == 0, "capset");
        ensure!(libc::prctl(libc::PR_CAPBSET_READ, 21, 0, 0, 0) == 0, "admin bounding bit remains");
        ensure!(libc::prctl(libc::PR_SET_CHILD_SUBREAPER, 1, 0, 0, 0) == 0, "subreaper");
    }
    if mode == "existing-nnp" {
        ensure!(unsafe { libc::prctl(libc::PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) } == 0, "set fixture NNP");
        lifecycle("ask", path)?;
        ensure!(nnp() == 1, "existing NNP changed");
        println!("CAPABILITY_EXISTING_NNP_OK cap_sys_admin=false nnp=1");
        return Ok(());
    }
    std::fs::write(CONFIG, "mode=ask\ntimeout=5\n")?;
    ensure!(nnp() == 0, "restricted case must start without NNP");
    let mut command = Command::new("/bin/true");
    let result = behavior_guard::supervise(&mut command);
    ensure!(result.is_err(), "missing capability must fail explicitly, not downgrade");
    let error = format!("{:#}", result.unwrap_err());
    ensure!(error.contains("Permission denied"), "unexpected install failure: {error}");
    ensure!(nnp() == 0, "failure changed NoNewPrivs");
    reap_fixture_helpers()?;
    println!("CAPABILITY_FAILURE_EXPLICIT_OK cap_sys_admin=false nnp=0 error={error}");
    Ok(())
}

// Test-only helper wrapper: no production branches or source patches. These
// faults cover transport EOF, an explicit failed ACK, and the bounded deadline.
fn guardian_fixture(socket: i32) -> Result<()> {
    let marker = format!("{DATA}/handoff-fault");
    let Ok(fault) = std::fs::read_to_string(marker) else { return behavior_guard::run_guardian(socket); };
    if fault == "ready" { bail!("fixture closes before hello"); }
    let hello = b'H';
    ensure!(unsafe { libc::send(socket, (&hello as *const u8).cast(), 1, libc::MSG_NOSIGNAL) } == 1, "hello");
    let mut payload = 0u8;
    // SCM_RIGHTS discarded by recv is closed by the kernel, rather than leaked.
    ensure!(unsafe { libc::recv(socket, (&mut payload as *mut u8).cast(), 1, 0) } == 1, "fixture recv");
    if fault == "timeout" { std::thread::sleep(Duration::from_secs(6)); }
    else {
        let failed = b'F';
        ensure!(unsafe { libc::send(socket, (&failed as *const u8).cast(), 1, libc::MSG_NOSIGNAL) } == 1, "failed ACK");
    }
    bail!("intentional handoff fixture failure")
}

fn handoff_fault_case(fault: &str) -> Result<()> {
    unsafe { libc::prctl(libc::PR_SET_CHILD_SUBREAPER, 1, 0, 0, 0); }
    std::fs::write(CONFIG, "mode=ask\ntimeout=5\n")?;
    let marker = format!("{DATA}/handoff-fault");
    let side_effect = format!("{DATA}/must-not-execute-{fault}");
    ensure!(!std::path::Path::new(&side_effect).exists(), "prior fault target side effect");
    std::fs::write(&marker, fault)?;
    let mut command = Command::new(std::env::current_exe()?);
    command.args(["side-effect-target", &side_effect]);
    let start = Instant::now();
    let result = behavior_guard::supervise(&mut command);
    std::fs::remove_file(marker)?;
    ensure!(result.is_err(), "handoff failure was silently accepted");
    ensure!(!std::path::Path::new(&side_effect).exists(), "target executed before ACK");
    ensure!(start.elapsed() < Duration::from_secs(7), "handoff deadline was not bounded");
    let error = format!("{:#}", result.unwrap_err());
    reap_fixture_helpers()?;
    println!("HANDOFF_FAULT_OK mode={fault} no_target_execution=true error={error}");
    Ok(())
}

fn main() -> Result<()> {
    log::set_logger(&LOGGER).map(|()| log::set_max_level(log::LevelFilter::Info)).ok();
    let args: Vec<String> = std::env::args().collect();
    match args.get(1).map(String::as_str) {
        Some("behavior-guardian") => guardian_fixture(args[2].parse()?),
        Some("capability-case") => capability_case(&args[2], &args[3]),
        Some("handoff-fault") => handoff_fault_case(&args[2]),
        Some("side-effect-target") => { std::fs::write(&args[2], "ran")?; Ok(()) },
        Some("target") => target(&args),
        Some("case") => lifecycle(&args[2], &args[3]),
        Some("request-target") => request_target(false),
        Some("concurrent-target") => concurrent_target(false),
        Some("saturated-target") => concurrent_target(true),
        Some("request-thread") => request_target(true),
        Some("request-case") => request_case(&args[2]),
        Some("subject-tests") => subject_tests(),
        Some("session-target") => session_target(),
        Some("reset-case") => reset_case(&args[2]),
        Some("session-case") => session_case(),
        Some("stdio") => stdio_case(),
        _ => bail!("unknown fixture case"),
    }
}
'''


def save(path, body):
    if path.exists():
        path.read_bytes()
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(body, encoding="utf-8")


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(name, argv, env, expected=0, timeout=90, pass_fds=()):
    started = time.monotonic()
    p = subprocess.Popen(argv, cwd=OUT, env=env, stdout=subprocess.PIPE,
                         stderr=subprocess.PIPE, text=True, start_new_session=True, pass_fds=pass_fds)
    try:
        out, err = p.communicate(timeout=timeout)
    except subprocess.TimeoutExpired:
        os.killpg(p.pid, signal.SIGKILL)
        out, err = p.communicate(timeout=5)
        save(OUT / (name + ".log"), out + err + "\nTIMED_OUT\n")
        raise
    result = dict(argv=list(map(str, argv)), exit_code=p.returncode,
                  elapsed=round(time.monotonic() - started, 3), stdout=out, stderr=err)
    save(OUT / (name + ".json"), json.dumps(result, indent=2) + "\n")
    save(OUT / (name + ".log"), out + "\n[stderr]\n" + err + f"\n[exit code: {p.returncode}]\n")
    print(name, p.returncode, flush=True)
    assert p.returncode == expected, result
    return result


def main():
    assert os.getuid() == 0, "test needs root for the production runtime activation path"
    OUT.mkdir(parents=True, exist_ok=True)
    data = OUT / "data"
    (data / "consent").mkdir(parents=True, exist_ok=True)
    bindings = {}
    for name in ("behavior_guard", "consent", "security", "block_guard"):
        source = ROOT / "userspace/csud/src" / (name + ".rs")
        record = dict(source=str(source), source_sha256=sha(source))
        if name in ("consent", "security"):
            text = source.read_text()
            count = text.count("/data/adb/csu")
            text = text.replace("/data/adb/csu", str(data))
            launch_replacements = {}
            if name == "consent":
                for old, new in (("/system/bin/cmd", str(data / "cmd")), ("/system/bin/am", str(data / "am"))):
                    launch_replacements[old] = dict(new=new, count=text.count(old))
                    text = text.replace(old, new)
            copy = OUT / "src" / (name + ".rs")
            save(copy, text)
            record.update(replacement={"/data/adb/csu": str(data)}, replacement_count=count,
                          copy_sha256=sha(copy), launch_replacements=launch_replacements)
        bindings[name] = record
    text = HARNESS.replace("@BEHAVIOR@", str(ROOT / "userspace/csud/src/behavior_guard.rs"))
    text = text.replace("@BLOCK@", str(ROOT / "userspace/csud/src/block_guard.rs"))
    launcher = ROOT / "userspace/csud/src/script_review/launcher.rs"
    text = text.replace("@LAUNCHER@", str(launcher))
    bindings["launcher"] = dict(source=str(launcher), source_sha256=sha(launcher))
    text = text.replace("@CONFIG@", str(data / "guard.conf")).replace("@DATA@", str(data))
    save(OUT / "src/main.rs", text)
    deps = {}
    for name, version in (("anyhow", "1.0.105"), ("libc", "0.2.191"), ("log", "0.4.35"), ("serde_json", "1.0.151")):
        paths = list(Path("/root/.cargo/registry/src").glob(f"*/{name}-{version}"))
        assert len(paths) == 1, paths
        deps[name] = str(paths[0])
    save(OUT / "Cargo.toml", '[package]\nname="behavior-guard-fixture"\nversion="0.1.0"\nedition="2024"\n[workspace]\n[dependencies]\n'
         + ''.join(f'{name}={{path={json.dumps(path)}}}\n' for name, path in deps.items()))
    # Retain the production lockfile pins, including already-cached yanked versions.
    save(OUT / "Cargo.lock", (ROOT / "Cargo.lock").read_text())
    env = os.environ.copy()
    env.update(CARGO_HOME=str(Path.home() / ".cargo"), CARGO_TARGET_DIR=str(OUT / "target"),
               CARGO_NET_OFFLINE="true")
    env.pop("CARGO_BUILD_TARGET", None)
    save(OUT / "source_binding.json", json.dumps(bindings, indent=2) + "\n")
    run("build", [CARGO, "build", "--offline"], env)
    binary = OUT / "target/debug/behavior-guard-fixture"
    save(OUT / "ordinary.txt", "SCENE_RUNTIME_REPRO\n")
    results = []
    if "--concurrent-baseline" in sys.argv:
        result = run("concurrent-baseline", [binary, "request-case", "concurrent"], env, timeout=15)
        elapsed = int(result["stdout"].split("CONCURRENT_ORDINARY elapsed_ms=")[1].split()[0])
        assert elapsed >= 1000, result
        save(OUT / "concurrent-baseline-binding.json", json.dumps(bindings, indent=2) + "\n")
        print(f"CONCURRENT_BLOCK_CONFIRMED elapsed_ms={elapsed}", flush=True)
        return
    results.append(run("subject-tests", [binary, "subject-tests"], env))
    left, right = socket.socketpair(socket.AF_UNIX, socket.SOCK_SEQPACKET)
    try:
        peer = run("helper-wrong-peer", [binary, "behavior-guardian", str(right.fileno())], env, expected=1, pass_fds=(right.fileno(),))
        assert "peer" in peer["stderr"], peer
        results.append(peer)
    finally:
        left.close()
        right.close()
    for repeat in range(3):
        for mode in ("ask", "off"):
            result = run(f"lifecycle-{mode}-{repeat+1}", [binary, "case", mode, OUT / "ordinary.txt"], env, timeout=15)
            events = [json.loads(line) for line in result["stdout"].splitlines() if line.startswith("{")]
            obs = [e for e in events if e["event"] == "observation"]
            assert len(obs) == 2, obs
            for e in obs:
                assert e["open_rc"] >= 0 and e["open_errno"] == 0 and e["read_rc"] == 20, e
                assert e["ioctl_rc"] == 0 and e["ioctl_errno"] == 0 and e["available"] == 1, e
                assert e["pread_rc"] == 20 and e["nnp"] == 0, e
            results.append(result)
    for mode in ("no-admin", "existing-nnp"):
        result = run("capability-" + mode, [binary, "capability-case", mode, OUT / "ordinary.txt"], env, timeout=16)
        if mode == "existing-nnp":
            events = [json.loads(line) for line in result["stdout"].splitlines() if line.startswith("{")]
            obs = [e for e in events if e["event"] == "observation"]
            assert len(obs) == 2 and all(e["nnp"] == 1 and e["read_rc"] == 20 and e["ioctl_rc"] == 0 for e in obs), obs
        results.append(result)
    for mode in ("ready", "ack", "timeout"):
        results.append(run("handoff-" + mode, [binary, "handoff-fault", mode], env, timeout=16))
    for mode in ("allow", "threaded", "deny", "off", "off-ask", "cancelled", "timeout", "timeout-kill", "kill", "concurrent", "saturation"):
        # Remove only this fixture's completed request/answer files, never production state.
        for path in (data / "consent").glob("*"):
            if path.is_file():
                assert path.parent == data / "consent"
                path.unlink()
        result = run("request-" + mode, [binary, "request-case", mode], env, timeout=15)
        expected = 2 if mode in ("allow", "threaded", "off", "off-ask") else 1
        if mode in ("concurrent", "saturation"):
            elapsed = int(result["stdout"].split("CONCURRENT_ORDINARY elapsed_ms=")[1].split()[0])
            assert elapsed < 500, result
            if mode == "saturation":
                assert result["stdout"].count("CONCURRENT_RISK") == 12 and "CONCURRENT_RISK rc=-1 errno=1" in result["stdout"], result
        elif mode not in ("kill", "timeout-kill", "cancelled"):
            assert f"REQUEST_RESULT rc=-1 errno={expected} nnp=0" in result["stdout"], result
        results.append(result)
    for path in (data / "consent").glob("*"):
        if path.is_file(): path.unlink()
    results.append(run("parallel-session", [binary, "session-case"], env, timeout=15))
    for mode in ("serialized", "missing"):
        results.append(run("reset-" + mode, [binary, "reset-case", mode], env, timeout=15))
    for variant in ("blocking", "pipe-holder"):
        marker = data / "prompt-pids"
        if marker.exists(): marker.unlink()
        text = f'#!/bin/sh\nprintf "%s\\n" "$$" >> "{marker}"\n'
        text += 'sleep 30 &\n' if variant == "blocking" else 'sleep 0.5 &\n'
        text += f'printf "%s\\n" "$!" >> "{marker}"\n'
        text += 'wait\n' if variant == "blocking" else 'exit 0\n'
        for name in ("cmd", "am"):
            save(data / name, text)
            (data / name).chmod(0o700)
        result = run("prompt-" + variant, [binary, "request-case", "off"], env, timeout=15)
        assert marker.exists(), "production launcher did not execute the fixture program"
        decision_ms = int(result["stdout"].split("decision_ms=")[1].split()[0])
        assert decision_ms < 1000, result
        for line in marker.read_text().splitlines():
            assert not Path(f"/proc/{int(line)}").exists(), f"launcher fixture process left behind: {line}"
        results.append(result)
        for name in ("cmd", "am"):
            (data / name).unlink()
    stdio = run("stdio", [binary, "stdio"], env, expected=23, timeout=0.8)
    assert "STDIO_CODE=23" in stdio["stdout"]
    # The detached helper intentionally outlives direct return by ~1s in this case.
    time.sleep(1.4)
    remaining = []
    for proc in Path("/proc").iterdir():
        if proc.name.isdigit():
            try:
                if (proc / "exe").resolve(strict=True) == binary:
                    remaining.append(int(proc.name))
            except (FileNotFoundError, ProcessLookupError, PermissionError):
                pass
    assert not remaining, remaining
    for rec in bindings.values():
        assert sha(Path(rec["source"])) == rec["source_sha256"], "production changed during test"
    save(OUT / "summary.json", json.dumps(dict(success=True, binary_sha256=sha(binary),
         results=len(results)+1, remaining_pids=remaining, bindings=bindings), indent=2) + "\n")
    print("BEHAVIOR_GUARD_HOST_REGRESSIONS_OK", flush=True)


if __name__ == "__main__":
    main()
