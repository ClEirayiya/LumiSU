#![allow(clippy::unreadable_literal)]
use anyhow::{Result, bail};

use crate::csu_uapi;
use std::cell::Cell;
use std::fs;
use std::io;
use std::os::fd::RawFd;
use std::sync::OnceLock;

// sigsys handler
std::thread_local! {
    #[allow(clippy::missing_const_for_thread_local)]
    static SVC_IN_FLIGHT: Cell<bool> = const { Cell::new(false) };
    #[allow(clippy::missing_const_for_thread_local)]
    static SIGSYS_OCCURRED: Cell<bool> = const { Cell::new(false) };
}

const SYS_SECCOMP: libc::c_int = 1;

fn with_svc_call<F, R>(call: F) -> R
where
    F: FnOnce() -> R,
{
    SVC_IN_FLIGHT.with(|in_flight| in_flight.set(true));
    let result = call();
    SVC_IN_FLIGHT.with(|in_flight| in_flight.set(false));
    result
}

fn take_sigsys_occurred() -> bool {
    SIGSYS_OCCURRED.with(|occurred| occurred.replace(false))
}

extern "C" fn sigsys_handler(
    _sig: libc::c_int,
    info: *mut libc::siginfo_t,
    ctx: *mut libc::c_void,
) {
    unsafe {
        if info.is_null() || ctx.is_null() || (*info).si_code != SYS_SECCOMP {
            return;
        }
        if SVC_IN_FLIGHT.with(Cell::get) {
            SIGSYS_OCCURRED.with(|occurred| occurred.set(true));
        }

        #[cfg(not(target_arch = "riscv64"))]
        let ucontext = ctx.cast::<libc::ucontext_t>();
        #[cfg(target_arch = "aarch64")]
        {
            (*ucontext).uc_mcontext.regs[0] = (-libc::EPERM) as u64;
        }
        #[cfg(target_arch = "x86_64")]
        {
            let rax = libc::REG_RAX as usize;
            (*ucontext).uc_mcontext.gregs[rax] = i64::from(-libc::EPERM);
        }
        #[cfg(target_arch = "riscv64")]
        {
            let ucontext = ctx.cast::<csu_uapi::ucontext_t>();
            (*ucontext).uc_mcontext.__gregs[csu_uapi::REG_A0 as usize] =
                (-libc::EPERM) as libc::c_ulong;
        }
    }
}

pub fn setup_sigsys_handler() {
    unsafe {
        let mut sa: libc::sigaction = std::mem::zeroed();
        sa.sa_flags = libc::SA_SIGINFO;
        sa.sa_sigaction = sigsys_handler as *const () as usize;
        libc::sigemptyset(std::ptr::addr_of_mut!(sa.sa_mask));
        if libc::sigaction(libc::SIGSYS, std::ptr::addr_of!(sa), std::ptr::null_mut()) != 0 {
            let error = std::io::Error::last_os_error();
            log::warn!("Failed to set SIGSYS handler: {error}");
        }
    }
}

const DRIVER_FD_NAME: &str = "anon_inode:[csu_driver]";
const SU_DRIVER_FD_NAME: &str = "anon_inode:[csu_driver_su]";

// Global driver fd cache
static DRIVER_FD: OnceLock<RawFd> = OnceLock::new();
static INFO_CACHE: OnceLock<csu_uapi::csu_get_info_cmd> = OnceLock::new();

fn scan_driver_fd() -> io::Result<Option<RawFd>> {
    let fd_dir = fs::read_dir("/proc/self/fd")?;
    let mut driver_fd = None;

    for entry in fd_dir.flatten() {
        if let Ok(fd_num) = entry.file_name().to_string_lossy().parse::<i32>() {
            let link_path = format!("/proc/self/fd/{fd_num}");
            if let Ok(target) = fs::read_link(&link_path) {
                let target_str = target.to_string_lossy();
                if target_str == SU_DRIVER_FD_NAME {
                    return Ok(Some(fd_num));
                }
                if target_str == DRIVER_FD_NAME {
                    driver_fd = Some(fd_num);
                }
            }
        }
    }

    Ok(driver_fd)
}

pub fn claim_inherited_driver_fd() -> io::Result<()> {
    if DRIVER_FD.get().is_none()
        && let Some(fd) = scan_driver_fd()?
    {
        let _ = DRIVER_FD.set(fd);
    }
    Ok(())
}

// Get cached driver fd
fn init_driver_fd() -> Option<RawFd> {
    let fd = scan_driver_fd().ok().flatten();
    if fd.is_none() {
        let mut fd = -1;
        with_svc_call(|| unsafe {
            libc::syscall(
                libc::SYS_reboot,
                csu_uapi::CSU_INSTALL_MAGIC1,
                csu_uapi::CSU_INSTALL_MAGIC2,
                0,
                &mut fd,
            )
        });
        if take_sigsys_occurred() {
            eprintln!("LumiSU driver install syscall was blocked by seccomp");
            log::error!("LumiSU driver install syscall was blocked by seccomp");
        }
        if fd >= 0 { Some(fd) } else { None }
    } else {
        fd
    }
}

// ioctl wrapper using libc
fn csuctl<T>(request: u32, arg: *mut T) -> Result<i32> {
    let fd = *DRIVER_FD.get_or_init(|| init_driver_fd().unwrap_or(-1));
    if fd < 0 {
        bail!("could not retrieve claudsu driver fd")
    }
    unsafe {
        let ret = libc::ioctl(fd as libc::c_int, request as i32, arg);
        if ret < 0 {
            bail!("csuctl failed: {}", io::Error::last_os_error())
        }
        Ok(ret)
    }
}

/// Script review uses its own versioned ABI without widening the existing UAPI structs.
pub(crate) fn script_review_ctl<T>(request: u32, arg: *mut T) -> Result<i32> {
    csuctl(request, arg)
}

// API implementations
pub fn get_info() -> csu_uapi::csu_get_info_cmd {
    *INFO_CACHE.get_or_init(|| {
        let mut cmd = csu_uapi::csu_get_info_cmd {
            version: 0,
            flags: 0,
            features: 0,
            uapi_version: 0,
        };
        if csuctl(csu_uapi::CSU_IOCTL_GET_INFO, &raw mut cmd).is_err() {
            let _ = csuctl(csu_uapi::CSU_IOCTL_GET_INFO_LEGACY, &raw mut cmd);
        }
        cmd
    })
}

/// The build identity of the running module.
///
/// Absent on a kernel that predates the ioctl: the caller prints nothing rather
/// than inventing a hash, and the manager falls back to comparing version codes.
pub fn get_build_info() -> Option<csu_uapi::csu_build_info_cmd> {
    let mut cmd = csu_uapi::csu_build_info_cmd {
        version: 0,
        uapi_version: 0,
        source_hash: [0; 65],
    };
    csuctl(csu_uapi::CSU_IOCTL_GET_BUILD_INFO, &raw mut cmd).ok()?;
    Some(cmd)
}

pub fn get_manager_appid() -> Result<u32> {
    let mut cmd = csu_uapi::csu_get_manager_appid_cmd { appid: u32::MAX };
    csuctl(csu_uapi::CSU_IOCTL_GET_MANAGER_APPID, &raw mut cmd)?;
    Ok(cmd.appid)
}

pub fn get_version() -> i32 {
    get_info().version as i32
}

/// Whether this daemon was started by a late load.
///
/// Always false now: late load was the adb-root jailbreak path, and this build has none.
/// The kernel flag can still be set by an older module, but there is no code behind it any
/// more, and reporting it would only send a person looking for a feature that is gone.
pub fn is_late_load() -> bool {
    false
}

pub fn is_lkm() -> bool {
    get_info().flags & csu_uapi::CSU_GET_INFO_FLAG_LKM != 0
}

/// Whether the kernel runs module preinit actions on boot.
pub fn is_preinit_supported() -> bool {
    get_info().flags & csu_uapi::CSU_GET_INFO_FLAG_PREINIT != 0
}

pub const fn uapi_version() -> u32 {
    csu_uapi::KERNEL_SU_UAPI_VERSION
}

pub fn runtime_mode() -> &'static str {
    if is_late_load() {
        "late-load"
    } else if is_lkm() {
        "lkm"
    } else {
        "built-in"
    }
}

/// The oldest kernel UAPI this csud can still drive.
///
/// The UAPI only ever grows: a later version adds ioctls and nothing else, so a
/// newer csud works fine against a kernel that reports an older number — the
/// calls that did not exist yet answer `unsupported` and every other call
/// behaves exactly as before. Treating that as a hard error skipped every boot
/// stage, which means updating the app before re-flashing the image silently
/// stopped modules from mounting.
const OLDEST_SUPPORTED_KERNEL_UAPI: u32 = 7;

pub fn ensure_uapi_version_matched() -> anyhow::Result<()> {
    let kernel_uapi = get_info().uapi_version;
    let userspace_uapi = uapi_version();
    if kernel_uapi == userspace_uapi {
        return Ok(());
    }
    if kernel_uapi >= OLDEST_SUPPORTED_KERNEL_UAPI && kernel_uapi <= userspace_uapi {
        log::warn!(
            "kernel UAPI {kernel_uapi} is older than csud {userspace_uapi}; \
             features added after {kernel_uapi} will report unsupported"
        );
        return Ok(());
    }
    bail!(
        "UAPI version mismatch: kernel={kernel_uapi}, csud={userspace_uapi}. Please update LumiSU!"
    )
}

pub fn grant_root() -> Result<()> {
    csuctl(csu_uapi::CSU_IOCTL_GRANT_ROOT, std::ptr::null_mut::<u8>())?;
    Ok(())
}

fn report_event(event: u32) {
    let mut cmd = csu_uapi::csu_report_event_cmd { event };
    let _ = csuctl(csu_uapi::CSU_IOCTL_REPORT_EVENT, &raw mut cmd);
}

pub fn report_post_fs_data() {
    report_event(csu_uapi::EVENT_POST_FS_DATA);
}

pub fn report_services() -> Result<bool> {
    let mut cmd = csu_uapi::csu_report_event_cmd {
        event: csu_uapi::EVENT_SERVICES,
    };
    Ok(csuctl(csu_uapi::CSU_IOCTL_REPORT_EVENT, &raw mut cmd)? == 1)
}

pub fn report_boot_complete() {
    report_event(csu_uapi::EVENT_BOOT_COMPLETED);
}

pub fn report_module_mounted() {
    report_event(csu_uapi::EVENT_MODULE_MOUNTED);
}

pub fn check_kernel_safemode() -> bool {
    let mut cmd = csu_uapi::csu_check_safemode_cmd { in_safe_mode: 0 };
    let _ = csuctl(csu_uapi::CSU_IOCTL_CHECK_SAFEMODE, &raw mut cmd);
    cmd.in_safe_mode != 0
}

pub fn set_sepolicy(payload: *const u8, payload_len: u64) -> Result<i32> {
    let mut ioctl_cmd = crate::csu_uapi::csu_set_sepolicy_cmd {
        data_len: payload_len,
        data: payload as u64,
    };

    csuctl(csu_uapi::CSU_IOCTL_SET_SEPOLICY, &raw mut ioctl_cmd)
}

#[derive(Debug, Clone, Copy, Default)]
pub struct FeatureState {
    pub value: u64,
    pub supported: bool,
    /// Forced by boot config (csu_config), the kernel refuses to change it
    pub forced: bool,
}

/// Get feature value and support status from kernel
pub fn get_feature(feature_id: u32) -> Result<FeatureState> {
    let mut cmd = csu_uapi::csu_get_feature_cmd {
        feature_id,
        value: 0,
        supported: 0,
    };
    csuctl(csu_uapi::CSU_IOCTL_GET_FEATURE, &raw mut cmd)?;
    let flags = u32::from(cmd.supported);
    Ok(FeatureState {
        value: cmd.value,
        // older kernels report 1 for supported, matching the flag
        supported: flags & csu_uapi::CSU_FEATURE_FLAG_SUPPORTED != 0,
        forced: flags & csu_uapi::CSU_FEATURE_FLAG_FORCED != 0,
    })
}

/// Set feature value in kernel
pub fn set_feature(feature_id: u32, value: u64) -> Result<()> {
    let mut cmd = csu_uapi::csu_set_feature_cmd { feature_id, value };
    csuctl(csu_uapi::CSU_IOCTL_SET_FEATURE, &raw mut cmd)?;
    Ok(())
}

pub fn get_wrapped_fd(fd: RawFd) -> Result<RawFd> {
    let mut cmd = csu_uapi::csu_get_wrapper_fd_cmd {
        fd: fd as u32,
        flags: 0,
    };
    let result = csuctl(csu_uapi::CSU_IOCTL_GET_WRAPPER_FD, &raw mut cmd)?;
    Ok(result)
}

pub fn get_sulog_fd() -> Result<RawFd> {
    let mut cmd = csu_uapi::csu_get_sulog_fd_cmd { flags: 0 };
    let result = csuctl(csu_uapi::CSU_IOCTL_GET_SULOG_FD, &raw mut cmd)?;
    Ok(result)
}

/// Get mark status for a process (pid=0 returns total marked count)
pub fn mark_get(pid: i32) -> Result<u32> {
    let mut cmd = csu_uapi::csu_manage_mark_cmd {
        operation: csu_uapi::CSU_MARK_GET,
        pid,
        result: 0,
    };
    csuctl(csu_uapi::CSU_IOCTL_MANAGE_MARK, &raw mut cmd)?;
    Ok(cmd.result)
}

/// Mark a process (pid=0 marks all processes)
pub fn mark_set(pid: i32) -> Result<()> {
    let mut cmd = csu_uapi::csu_manage_mark_cmd {
        operation: csu_uapi::CSU_MARK_MARK,
        pid,
        result: 0,
    };
    csuctl(csu_uapi::CSU_IOCTL_MANAGE_MARK, &raw mut cmd)?;
    Ok(())
}

/// Unmark a process (pid=0 unmarks all processes)
pub fn mark_unset(pid: i32) -> Result<()> {
    let mut cmd = csu_uapi::csu_manage_mark_cmd {
        operation: csu_uapi::CSU_MARK_UNMARK,
        pid,
        result: 0,
    };
    csuctl(csu_uapi::CSU_IOCTL_MANAGE_MARK, &raw mut cmd)?;
    Ok(())
}

/// Refresh mark for all running processes
pub fn mark_refresh() -> Result<()> {
    let mut cmd = csu_uapi::csu_manage_mark_cmd {
        operation: csu_uapi::CSU_MARK_REFRESH,
        pid: 0,
        result: 0,
    };
    csuctl(csu_uapi::CSU_IOCTL_MANAGE_MARK, &raw mut cmd)?;
    Ok(())
}

pub fn nuke_ext4_sysfs(mnt: &str) -> anyhow::Result<()> {
    let c_mnt = std::ffi::CString::new(mnt)?;
    let mut ioctl_cmd = csu_uapi::csu_nuke_ext4_sysfs_cmd {
        arg: c_mnt.as_ptr() as u64,
    };
    csuctl(csu_uapi::CSU_IOCTL_NUKE_EXT4_SYSFS, &raw mut ioctl_cmd)?;
    Ok(())
}

/// Wipe all entries from umount list
pub fn umount_list_wipe() -> Result<()> {
    let mut cmd = csu_uapi::csu_add_try_umount_cmd {
        arg: 0,
        flags: 0,
        mode: csu_uapi::CSU_UMOUNT_WIPE,
    };
    csuctl(csu_uapi::CSU_IOCTL_ADD_TRY_UMOUNT, &raw mut cmd)?;
    Ok(())
}

/// Add mount point to umount list
pub fn umount_list_add(path: &str, flags: u32) -> anyhow::Result<()> {
    let c_path = std::ffi::CString::new(path)?;
    let mut cmd = csu_uapi::csu_add_try_umount_cmd {
        arg: c_path.as_ptr() as u64,
        flags,
        mode: csu_uapi::CSU_UMOUNT_ADD,
    };
    csuctl(csu_uapi::CSU_IOCTL_ADD_TRY_UMOUNT, &raw mut cmd)?;
    Ok(())
}

/// Delete mount point from umount list
pub fn umount_list_del(path: &str) -> anyhow::Result<()> {
    let c_path = std::ffi::CString::new(path)?;
    let mut cmd = csu_uapi::csu_add_try_umount_cmd {
        arg: c_path.as_ptr() as u64,
        flags: 0,
        mode: csu_uapi::CSU_UMOUNT_DEL,
    };
    csuctl(csu_uapi::CSU_IOCTL_ADD_TRY_UMOUNT, &raw mut cmd)?;
    Ok(())
}

/// Set current process's process group to init_group (pgid = 0)
pub fn set_init_pgrp() -> Result<()> {
    csuctl(
        csu_uapi::CSU_IOCTL_SET_INIT_PGRP,
        std::ptr::null_mut::<u8>(),
    )?;
    Ok(())
}

/// Look up the addresses of kernel symbols, exported or not.
///
/// Returns one entry per name, `None` when the running kernel has no such
/// symbol.
pub fn lookup_symbols(names: &[&str]) -> Result<Vec<Option<u64>>> {
    let mut result = Vec::with_capacity(names.len());
    for chunk in names.chunks(csu_uapi::CSU_LOOKUP_SYMBOLS_MAX as usize) {
        let c_names = chunk
            .iter()
            .map(|name| std::ffi::CString::new(*name))
            .collect::<Result<Vec<_>, _>>()?;
        let ptrs: Vec<u64> = c_names.iter().map(|name| name.as_ptr() as u64).collect();
        let mut addrs = vec![0u64; chunk.len()];
        let mut cmd = csu_uapi::csu_lookup_symbols_cmd {
            names: ptrs.as_ptr() as u64,
            addrs: addrs.as_mut_ptr() as u64,
            count: chunk.len() as u32,
            flags: 0,
        };
        csuctl(csu_uapi::CSU_IOCTL_LOOKUP_SYMBOLS, &raw mut cmd)?;
        result.extend(addrs.into_iter().map(|addr| (addr != 0).then_some(addr)));
    }
    Ok(result)
}

pub fn set_csu_no_new_privs() -> anyhow::Result<()> {
    let result = csuctl(
        csu_uapi::CSU_IOCTL_DISABLE_ESCAPE_TO_ROOT,
        std::ptr::null_mut::<u8>(),
    )?;
    if result != 0 {
        bail!("unexpected result: {result}");
    }
    Ok(())
}

/// One whitelist entry as the kernel keeps it: a fixed-size subject plus the first 16 bytes of the
/// image hash. The kernel never reads user files, so everything it needs travels in this struct.
#[derive(Clone, Debug)]
pub struct KernelRule {
    pub kind: u32,
    pub flags: u32,
    pub allow: bool,
    /// CSU_SECURITY_VERDICT_*: what happens to the caller when this rule refuses it.
    pub verdict: u32,
    pub hash: [u8; 16],
    pub subject: [u8; 64],
}

/// One decision the kernel made, read back through the pulling ioctl.
#[derive(Clone, Debug)]
pub struct KernelEvent {
    pub ts_ns: u64,
    pub kind: u32,
    pub uid: u32,
    pub pid: u32,
    pub allow: bool,
    pub flags: u32,
    pub comm: String,
    pub subject: String,
    pub reason: String,
}

fn fixed_string(buf: &[u8]) -> String {
    let bytes: Vec<u8> = buf.iter().take_while(|c| **c != 0).copied().collect();
    String::from_utf8_lossy(&bytes).into_owned()
}

/// Which tunables [security_policy] is carrying. Only the named ones are changed.
pub const POLICY_GUARD_VERDICT: u32 = 1 << 0;
pub const POLICY_BLOCK_VERDICT: u32 = 1 << 1;
pub const POLICY_DISK_BUDGET: u32 = 1 << 2;
pub const POLICY_SPOOF: u32 = 1 << 3;
pub const POLICY_BLACKLIST: u32 = 1 << 4;

/// Read the effective policy without reapplying it or draining audit events.
pub fn security_status() -> Result<csu_uapi::csu_security_status_cmd> {
    let mut status: csu_uapi::csu_security_status_cmd = unsafe { std::mem::zeroed() };
    csuctl(csu_uapi::CSU_IOCTL_SECURITY_STATUS, &raw mut status)?;
    anyhow::ensure!(
        status.version == 1 && status.mode <= 1,
        "unknown security status ABI"
    );
    Ok(status)
}

/// Replace the kernel's in-memory table and set the mode in one call.
pub fn security_push(mode: u32, rules: &[KernelRule]) -> Result<()> {
    let mut raw: Vec<csu_uapi::csu_security_rule> = rules
        .iter()
        .map(|rule| csu_uapi::csu_security_rule {
            kind: rule.kind,
            flags: rule.flags,
            allow: u32::from(rule.allow),
            verdict: rule.verdict,
            hash: rule.hash,
            subject: rule.subject,
        })
        .collect();
    let mut cmd = csu_uapi::csu_security_push_cmd {
        mode,
        count: raw.len() as u32,
        rules: if raw.is_empty() {
            std::ptr::null::<csu_uapi::csu_security_rule>() as u64
        } else {
            raw.as_mut_ptr() as u64
        },
    };
    csuctl(csu_uapi::CSU_IOCTL_SECURITY_PUSH, &raw mut cmd)?;
    Ok(())
}

/// Drain up to `max` events. The kernel consumes what it hands out, so a second call returns only
/// what happened in between - which is what makes the manager's table a log rather than a cache.
/// Manage the kernel-side tunables that are not part of the rule table.
///
/// A field whose bit is not in `flags` keeps its current value, so the daemon changes exactly
/// what the owner touched and nothing else.
pub fn security_policy(
    flags: u32,
    guard_verdict: u32,
    block_verdict: u32,
    window: u32,
    budget: u64,
    spoof_mask: u32,
    blacklist: &[&str],
) -> Result<()> {
    let mut names: Vec<[u8; csu_uapi::CSU_BLACKLIST_NAME_MAX as usize]> = blacklist
        .iter()
        .map(|name| {
            let mut slot = [0u8; csu_uapi::CSU_BLACKLIST_NAME_MAX as usize];
            let bytes = name.as_bytes();
            let take = bytes.len().min(slot.len() - 1);
            slot[..take].copy_from_slice(&bytes[..take]);
            slot
        })
        .collect();
    let mut cmd = csu_uapi::csu_kernel_policy_cmd {
        flags,
        guard_verdict,
        block_verdict,
        disk_window_sec: window,
        disk_zero_budget: budget,
        spoof_mask,
        blacklist_count: names.len() as u32,
        blacklist: if names.is_empty() {
            0
        } else {
            names.as_mut_ptr() as u64
        },
    };
    csuctl(csu_uapi::CSU_IOCTL_KERNEL_POLICY, &raw mut cmd)?;
    Ok(())
}

/// Ask the kernel what the boot-state rewrite can reach *here*, before an image is patched.
///
/// The answer separates "this kernel lacks the buffer" (unreachable) from "this build never
/// handled a key this device reports" (unknown), which is the difference between a device that
/// cannot be helped and one that can be helped partially.
#[derive(Clone, Debug, Default)]
pub struct SpoofProbe {
    pub reachable: u32,
    pub present: u32,
    pub handled: u32,
    pub unknown: Vec<String>,
}

pub fn spoof_probe() -> Result<SpoofProbe> {
    let mut cmd: csu_uapi::csu_spoof_probe_cmd = unsafe { std::mem::zeroed() };
    csuctl(csu_uapi::CSU_IOCTL_SPOOF_PROBE, &raw mut cmd)?;
    let unknown = cmd
        .unknown
        .iter()
        .take(cmd.unknown_count.min(csu_uapi::CSU_SPOOF_UNKNOWN_MAX) as usize)
        .map(|name| fixed_string(name))
        .filter(|name| !name.is_empty())
        .collect();
    Ok(SpoofProbe {
        reachable: cmd.reachable,
        present: cmd.present,
        handled: cmd.handled,
        unknown,
    })
}

pub fn security_pull(max: u32) -> Result<Vec<KernelEvent>> {
    let max = max.clamp(1, 256);
    let mut raw: Vec<csu_uapi::csu_security_event> = (0..max)
        .map(|_| unsafe { std::mem::zeroed::<csu_uapi::csu_security_event>() })
        .collect();
    let mut cmd = csu_uapi::csu_security_pull_cmd {
        max,
        count: 0,
        events: raw.as_mut_ptr() as u64,
    };
    csuctl(csu_uapi::CSU_IOCTL_SECURITY_PULL, &raw mut cmd)?;
    let count = (cmd.count as usize).min(raw.len());
    Ok(raw
        .iter()
        .take(count)
        .map(|event| KernelEvent {
            ts_ns: event.ts_ns,
            kind: event.kind,
            uid: event.uid,
            pid: event.pid,
            allow: event.allow != 0,
            flags: event.flags,
            comm: fixed_string(&event.comm),
            subject: fixed_string(&event.subject),
            reason: fixed_string(&event.reason),
        })
        .collect())
}
