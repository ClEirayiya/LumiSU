use crate::module::{ScriptWait, handle_updated_modules, prune_modules};
use crate::utils::is_safe_mode;
use crate::{
    assets, csucalls, defs, metamodule, restorecon,
    utils::{self},
};
use anyhow::{Context, Result};
use log::{error, info, warn};
use std::{path::Path, time::Instant};

pub fn on_post_fs_data() -> Result<()> {
    // A uapi mismatch used to end this function here, which meant a manager newer than the
    // kernel silently skipped the security push *and* the SUSFS load: the page then showed
    // SUSFS as "requested but not loaded" with no reason. The mismatch is still reported, but
    // the steps that can work across versions are attempted first.
    let uapi_matched = match csucalls::ensure_uapi_version_matched() {
        Ok(()) => true,
        Err(e) => {
            error!("{e:#}, continuing with the steps that do not need the new protocol");
            false
        }
    };

    // SUSFS is a module load, not an ioctl: an older kernel can still take it, so it does not
    // wait behind the version gate.
    if !is_safe_mode() && crate::susfs::enabled() {
        if let Err(e) = crate::susfs::start_at_boot() {
            warn!("SUSFS not loaded: {e:#}");
        }
    }

    csucalls::report_post_fs_data();

    // The kernel table starts in observe and knows nothing until someone pushes it. Doing it
    // here means `guard.conf` and `security.mode` are in effect from this boot, not only after
    // the owner opens the manager; a failure is a warning, because a policy that cannot be
    // pushed must not stop the boot.
    if uapi_matched && let Err(e) = crate::security_guard::sync_kernel() {
        warn!("security policy not pushed to the kernel: {e:#}");
    }

    utils::umask(0);

    // Clear all temporary module configs early
    if let Err(e) = crate::module_config::clear_all_temp_configs() {
        warn!("clear temp configs failed: {e}");
    }

    let _ = catch_bootlog("logcat", &["logcat", "-b", "all"]);
    let _ = catch_bootlog("dmesg", &["dmesg", "-w", "-r"]);

    if utils::has_magisk() {
        warn!(
            "Magisk detected ({}), skip post-fs-data!",
            utils::magisk_version().unwrap_or_default()
        );
        return Ok(());
    }

    let safe_mode = crate::utils::is_safe_mode();
    let wait = ScriptWait::Until(Instant::now() + defs::BOOT_STAGE_TIMEOUT);

    if safe_mode {
        // we should still ensure module directory exists in safe mode
        // because we may need to operate the module dir in safe mode
        warn!("safe mode, skip common post-fs-data.d scripts");
    } else {
        // Then exec common post-fs-data scripts
        if let Err(e) = crate::module::exec_common_scripts("post-fs-data.d", wait) {
            warn!("exec common post-fs-data scripts failed: {e}");
        }
    }

    let module_dir = defs::MODULE_DIR;

    assets::ensure_binaries(true).with_context(|| "Failed to extract bin assets")?;

    crate::hot_install::clean_trash();

    // if we are in safe mode, we should disable all modules
    if safe_mode {
        warn!("safe mode, skip post-fs-data scripts and disable all modules!");
        if let Err(e) = crate::module::disable_all_modules() {
            warn!("disable all modules failed: {e}");
        }
        return Ok(());
    }

    if let Err(e) = handle_updated_modules() {
        warn!("handle updated modules failed: {e}");
    }

    if let Err(e) = prune_modules() {
        warn!("prune modules failed: {e}");
    }

    // Refresh /metadata/watchdog/csu/{modules.rc,preinit/} so the next boot's kernel hook sees the
    // current module set. Acts as a safety net when state was changed outside
    // of csud's normal mutation commands.
    if let Err(e) = crate::module::regenerate_preinit() {
        warn!("regenerate preinit failed: {e:#}");
    }

    if let Err(e) = restorecon::restorecon() {
        warn!("restorecon failed: {e}");
    }

    // load sepolicy.rule
    if crate::module::load_sepolicy_rule().is_err() {
        warn!("load sepolicy.rule failed");
    }

    if let Err(e) = crate::profile::apply_sepolies() {
        warn!("apply root profile sepolicy failed: {e}");
    }

    crate::feature::init_forced_features();

    // load feature config
    if is_safe_mode() {
        warn!("safe mode, skip load feature config");
    } else if let Err(e) = crate::feature::init_features() {
        warn!("init features failed: {e}");
    }

    // execute metamodule post-fs-data script first (priority)
    if let Err(e) = metamodule::exec_stage_script("post-fs-data", wait) {
        warn!("exec metamodule post-fs-data script failed: {e}");
    }

    // exec modules post-fs-data scripts
    if let Err(e) = crate::module::exec_stage_script("post-fs-data", wait) {
        warn!("exec post-fs-data scripts failed: {e}");
    }

    // load system.prop
    if let Err(e) = crate::module::load_system_prop() {
        warn!("load system.prop failed: {e}");
    }

    // Modules win: this only fills in what the kernel could not rewrite.
    if crate::feature::boot_state_spoof_enabled()
        && let Err(e) = crate::resetprop::spoof_boot_state()
    {
        warn!("spoof boot state failed: {e}");
    }

    // The settings database is still a plain XML file here; system_server has
    // not read it yet, so this is the only window where it can be changed.
    if let Err(e) = crate::debug_hide::apply_at_boot() {
        warn!("hide debug state failed: {e}");
    }

    // NoMount redirects are RAM-only too, and they must be in place before any
    // app can read the paths they change.
    crate::nomount::apply_at_boot();

    // execute metamodule mount script
    if let Err(e) = metamodule::exec_mount_script(module_dir) {
        warn!("execute metamodule mount failed: {e}");
    }

    run_stage("post-mount", wait);

    // Apply explicit identity overrides before Zygisk starts app processes; safe mode is checked inside.
    crate::device_identity::apply_at_boot();

    // The normal init event owns the embedded engine. No manager-side deployment.
    if let Err(error) = crate::builtin_zygisk::start_at_boot() {
        warn!("Built-in Zygisk skipped for this boot: {error:#}");
    }

    std::env::set_current_dir("/").with_context(|| "failed to chdir to /")?;

    Ok(())
}

pub fn run_stage(stage: &str, wait: ScriptWait) {
    utils::umask(0);

    if utils::has_magisk() {
        warn!(
            "Magisk detected ({}), skip {stage}",
            utils::magisk_version().unwrap_or_default()
        );
        return;
    }

    if crate::utils::is_safe_mode() {
        warn!("safe mode, skip {stage} scripts");
        return;
    }

    if let Err(e) = crate::module::exec_common_scripts(&format!("{stage}.d"), wait) {
        warn!("Failed to exec common {stage} scripts: {e}");
    }

    // execute metamodule stage script first (priority)
    if let Err(e) = metamodule::exec_stage_script(stage, wait) {
        warn!("Failed to exec metamodule {stage} script: {e}");
    }

    // execute regular modules stage scripts
    if let Err(e) = crate::module::exec_stage_script(stage, wait) {
        warn!("Failed to exec {stage} scripts: {e}");
    }
}

pub fn on_services() {
    if let Err(e) = csucalls::ensure_uapi_version_matched() {
        error!("{e:#}, skip on_services");
        return;
    }

    match csucalls::report_services() {
        Ok(true) => {}
        Ok(false) => {
            info!("services already started, skipping");
            return;
        }
        Err(e) => {
            error!("Failed to report services: {e:#}");
            return;
        }
    }

    info!("on_services triggered!");
    run_stage("service", ScriptWait::NoWait);
}

pub fn on_boot_completed() {
    if let Err(e) = csucalls::ensure_uapi_version_matched() {
        error!("{e:#}, skip on_boot_completed");
        return;
    }

    csucalls::report_boot_complete();
    info!("on_boot_completed triggered!");

    crate::preinit::on_boot_completed();

    // system_server publishes sys.oem_unlock_allowed (and some vendors re-derive
    // their own ro.boot copies) after post-fs-data, so the write we did there can
    // be overwritten. Re-assert once the boot has settled: spoof_boot_state only
    // touches values that are still wrong, so a second pass is a no-op otherwise.
    if crate::feature::boot_state_spoof_enabled()
        && let Err(e) = crate::resetprop::spoof_boot_state()
    {
        warn!("spoof boot state failed: {e}");
    }

    // Same reasoning for the two debug switches. The post-fs-data pass rewrites
    // `settings_global.xml` before `system_server` reads it, but that write can
    // be refused, or the framework can re-set the row while it brings USB up.
    // `apply_live` asks the provider what it actually serves and only writes
    // when the answer is still "on", so a first pass that worked costs nothing.
    if let Err(e) = crate::debug_hide::apply_live() {
        warn!("hide debug state (live) failed: {e:#}");
    }

    // LSPosed's daemon bind-mounts its dex2oat wrapper from /data/adb onto /apex
    // from `service.sh`, so this is the first stage that runs after the mount
    // exists. SUSFS cannot hide it here (its three proc-show hooks fail to install
    // on this kernel), which leaves removing it — see mount_clean for the trade.
    crate::mount_clean::clean_at_boot();

    // The first stage where /dev/block is fully populated and the owner can still be
    // told: compare every partition against the fingerprints we recorded the last time
    // we were the ones writing. A mismatch is written to the state file, which is what
    // the manager reads and what the reboot gate consults.
    crate::partitions::verify_at_boot();

    run_stage("boot-completed", ScriptWait::NoWait);

    // Arm only after normal boot; never hold init/OTA/boot maintenance behind a UI.
    if let Err(error) = crate::script_review::ensure_daemon() {
        warn!("script review broker start failed: {error:#}");
    }
}

fn catch_bootlog(logname: &str, command: &[&str]) -> Result<()> {
    use std::os::unix::process::CommandExt;
    use std::process::Stdio;

    let logdir = Path::new(defs::LOG_DIR);
    utils::ensure_dir_exists(logdir)?;
    let bootlog = logdir.join(format!("{logname}.log"));
    let oldbootlog = logdir.join(format!("{logname}.old.log"));

    if bootlog.exists() {
        std::fs::rename(&bootlog, oldbootlog)?;
    }

    let bootlog = std::fs::File::create(bootlog)?;

    let mut args = vec!["-s", "9", defs::BOOTLOG_TIMEOUT];
    args.extend_from_slice(command);
    // timeout -s 9 30s logcat > boot.log
    let result = unsafe {
        std::process::Command::new("timeout")
            .process_group(0)
            .pre_exec(|| {
                utils::switch_cgroups();
                Ok(())
            })
            .args(args)
            .stdout(Stdio::from(bootlog))
            .spawn()
    };

    if let Err(e) = result {
        warn!("Failed to start logcat: {e:#}");
    }

    Ok(())
}
