use std::ffi::CString;
use std::io::{ErrorKind, Write};

use anyhow::{Context, Result};
use rustix::fs::Mode;
use rustix::{
    fd::AsFd,
    fs::{Access, CWD, FileType, access, makedev, mkdir, mknodat},
    mount::{
        FsMountFlags, FsOpenFlags, MountAttrFlags, MoveMountFlags, UnmountFlags, fsconfig_create,
        fsmount, fsopen, move_mount, unmount,
    },
};

struct AutoUmount {
    mountpoints: Vec<String>,
}

impl Drop for AutoUmount {
    fn drop(&mut self) {
        for mountpoint in self.mountpoints.iter().rev() {
            if let Err(e) = unmount(mountpoint.as_str(), UnmountFlags::DETACH) {
                log::error!("Cannot umount {}: {}", mountpoint, e)
            }
        }
    }
}

fn mount_filesystem(name: &str, mountpoint: &str) -> Result<()> {
    mkdir(mountpoint, Mode::from_raw_mode(0o755)).or_else(|err| match err.kind() {
        ErrorKind::AlreadyExists => Ok(()),
        _ => Err(err),
    })?;
    let fs_fd = fsopen(name, FsOpenFlags::FSOPEN_CLOEXEC)?;
    fsconfig_create(fs_fd.as_fd())?;
    let mount_fd = fsmount(
        fs_fd.as_fd(),
        FsMountFlags::FSMOUNT_CLOEXEC,
        MountAttrFlags::empty(),
    )?;
    move_mount(
        mount_fd.as_fd(),
        "",
        CWD,
        mountpoint,
        MoveMountFlags::MOVE_MOUNT_F_EMPTY_PATH,
    )?;
    Ok(())
}

fn prepare_mount() -> AutoUmount {
    let mut mountpoints = vec![];

    // mount procfs
    match mount_filesystem("proc", "/proc") {
        Ok(_) => mountpoints.push("/proc".to_string()),
        Err(e) => log::error!("Cannot mount procfs: {:?}", e),
    }

    AutoUmount { mountpoints }
}

fn setup_kmsg() {
    const KMSG: &str = "/dev/kmsg";
    let device = match access(KMSG, Access::EXISTS) {
        Ok(_) => KMSG,
        Err(_) => {
            // try to create it
            mknodat(
                CWD,
                "/kmsg",
                FileType::CharacterDevice,
                0o666.into(),
                makedev(1, 11),
            )
            .ok();
            "/kmsg"
        }
    };

    let _ = kernlog::init_with_device(device);
}

fn unlimit_kmsg() {
    // Disable kmsg rate limiting
    if let Ok(mut rate) = std::fs::File::options()
        .write(true)
        .open("/proc/sys/kernel/printk_devkmsg")
    {
        writeln!(rate, "on").ok();
    }
}

pub fn init() -> Result<()> {
    // Setup kernel log first
    setup_kmsg();

    log::info!("Hello, LumiSU!");

    // mount /proc to access kernel interface
    let _dontdrop = prepare_mount();

    // This relies on the fact that we have /proc mounted
    unlimit_kmsg();

    if csuinit::has_claudsu() {
        log::info!("LumiSU may be already loaded in kernel, skip!");
    } else {
        log::info!("Loading claudsu.ko..");
        if let Err(e) = load_module_from_path("/claudsu.ko") {
            log::error!("Cannot load claudsu.ko: {:?}", e);
        }
    }

    // Handoff is performed directly by main() even if module loading fails.
    // Do not unlink /init or create a symlink during a failure path.
    Ok(())
}

fn load_module_from_path(path: &str) -> Result<()> {
    anyhow::ensure!(rustix::process::getpid().is_init(), "Invalid process");
    let buffer = std::fs::read(path).with_context(|| format!("Cannot read file {}", path))?;
    let params = std::fs::read("/csu_config").unwrap_or_default();
    let text = std::str::from_utf8(&params).context("invalid boot config UTF-8")?;
    let options = text
        .split_whitespace()
        .map(str::to_owned)
        .collect::<Vec<_>>();
    claudsu_boot_compat::validate_parameters(&options, &csuinit::module_parameters(&buffer)?)?;
    let params = CString::new(params).context("invalid boot config: interior NUL")?;
    log::info!("load claudsu with params {params:?}");
    csuinit::load_module(&buffer, &params)
}

/// Atomically replace the ramdisk wrapper path only after target validation.
pub fn point_to_android_init(target: &str) -> Result<()> {
    csuinit::safe_android_init(target)?;
    let temporary = "/.claudsu-init-handoff";
    let _ = std::fs::remove_file(temporary);
    std::os::unix::fs::symlink(target, temporary)?;
    std::fs::rename(temporary, "/init")?;
    Ok(())
}
