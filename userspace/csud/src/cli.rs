use anyhow::{Context, Ok, Result};
use clap::Parser;
use std::path::PathBuf;

use android_logger::Config;
use log::{LevelFilter, error, info};

use crate::boot_patch::{BootPatchArgs, BootRestoreArgs};
use crate::feature_id::FeatureId;
use crate::lkm_image::BootPatchV2Args;
use crate::module::regenerate_preinit;
use crate::{
    apk_sign, assets, csu_uapi, csucalls, debug, defs, init_event, module, module_config, sulog,
    utils,
};

/// LumiSU userspace cli
#[derive(Parser, Debug)]
#[command(author, version = defs::FULL_VERSION, about, long_about = None)]
struct Args {
    #[command(subcommand)]
    command: Commands,
}

#[derive(clap::Subcommand, Debug)]
enum Commands {
    /// Manage LumiSU modules
    Module {
        #[command(subcommand)]
        command: Module,
    },

    /// Trigger `post-fs-data` event
    PostFsData,

    #[command(hide = true)]
    AppSyncService,

    /// Internal runtime guard; accepts only its inherited private root socket.
    #[command(hide = true)]
    BehaviorGuardian { socket: i32 },

    /// Trigger `service` event
    Services,

    /// Run sulog reader daemon. Not for user. Use `csud debug sulogd` to launch daemon.
    #[command(hide = true)]
    Sulogd,

    /// Trigger `boot-complete` event
    BootCompleted,

    /// Emulate system reboot
    SoftReboot,

    /// Load a kernel module with kallsyms access
    Insmod {
        /// kernel module path
        module: PathBuf,
        /// module load parameters (e.g. key=val key2=val2)
        #[arg(trailing_var_arg = true, allow_hyphen_values = true, num_args = 0..)]
        params: Vec<String>,
    },

    /// Install LumiSU userspace component to system
    Install {
        #[arg(long, default_value = None)]
        libadbroot: Option<PathBuf>,

        #[arg(long, default_value = None)]
        data_path: Option<PathBuf>,
    },

    /// Unload LumiSU kernel module (LKM Only)
    Unload,

    /// Uninstall LumiSU modules and itself(LKM Only)
    Uninstall {
        #[arg(long, default_value_t = String::from(defs::DEFAULT_PACKAGE_NAME))]
        package_name: String,
    },

    /// SELinux policy Patch tool
    Sepolicy {
        #[command(subcommand)]
        command: Sepolicy,
    },

    /// Manage App Profiles
    Profile {
        #[command(subcommand)]
        command: Profile,
    },

    /// Manage kernel features
    Feature {
        #[command(subcommand)]
        command: Feature,
    },

    /// Install and inspect the tricky_store keybox
    Keybox {
        #[command(subcommand)]
        command: Keybox,
    },

    /// Redirect paths without creating a mount
    Nomount {
        #[command(subcommand)]
        command: Nomount,
    },

    /// Remove module-backed mounts that leak into every process's mountinfo
    MountClean {
        /// Only report what would be removed
        #[arg(long)]
        dry_run: bool,
    },

    /// Stop a command that writes a partition until the user says yes
    BlockGuard {
        #[command(subcommand)]
        command: BlockGuard,
    },
    /// The fingerprints of every partition, and what they looked like when we last
    /// wrote one ourselves
    Partitions {
        #[command(subcommand)]
        command: Partitions,
    },

    /// What the boot-state rewrite can reach on this kernel
    Spoof {
        #[command(subcommand)]
        command: Spoof,
    },
    /// What this kernel offers the protection, asked from /proc/kallsyms before patching
    Lsm {
        #[command(subcommand)]
        command: Lsm,
    },
    /// What the guard has stopped: the log, the quarantine, and how to empty them
    Security {
        #[command(subcommand)]
        command: Security,
    },

    /// SUSFS state and rules
    Susfs {
        #[command(subcommand)]
        command: Susfs,
    },

    /// Hide USB debugging and developer options from apps
    DebugHide {
        #[command(subcommand)]
        command: DebugHide,
    },

    /// Inspect and authorize third-party script execution without evaluating it
    ScriptReview {
        #[command(subcommand)]
        command: ScriptReview,
    },

    /// Read, apply or restore device identity display overrides
    Identity {
        #[command(subcommand)]
        command: Identity,
    },

    /// For developers
    Debug {
        #[command(subcommand)]
        command: Debug,
    },

    /// Patch boot or init_boot images to apply LumiSU
    BootPatch(BootPatchArgs),

    /// Restore boot or init_boot images patched by LumiSU
    BootRestore(BootRestoreArgs),

    /// Patch LumiSU into a boot image
    ///
    /// Always operates on a boot image; never selects init_boot or vendor_boot.
    BootPatchV2(BootPatchV2Args),

    /// Show boot information
    BootInfo {
        #[command(subcommand)]
        command: BootInfo,
    },

    /// Resetprop - Magisk-compatible system property tool
    #[command(disable_help_flag = true)]
    Resetprop {
        /// Arguments passed to resetprop
        #[arg(trailing_var_arg = true, allow_hyphen_values = true, num_args = 0..)]
        args: Vec<String>,
    },

    /// Kernel interface
    Kernel {
        #[command(subcommand)]
        command: Kernel,
    },

    /// Manage initrc injection
    Initrc {
        #[command(subcommand)]
        command: Initrc,
    },
}
#[derive(clap::Subcommand, Debug)]
enum BootInfo {
    /// show current kmi version
    CurrentKmi,

    /// show supported kmi versions
    SupportedKmis,

    /// check if device is A/B capable
    IsAbDevice,

    /// show auto-selected boot partition name
    DefaultPartition,

    /// List available partitions for the current slot (legacy display API).
    AvailablePartitions,

    /// Observe the slot and its boot partitions together. No writes and no uname fallback.
    TargetLayout {
        #[arg(long)]
        ota: bool,
    },

    /// show slot suffix for current or OTA toggled slot
    SlotSuffix {
        /// toggle to another slot
        #[arg(short = 'u', long, default_value = "false")]
        ota: bool,
    },
}

#[derive(clap::Subcommand, Debug)]
enum Debug {
    /// Set the manager app, kernel CONFIG_CSU_DEBUG should be enabled.
    SetManager {
        /// manager package name
        #[arg(default_value_t = String::from(defs::DEFAULT_PACKAGE_NAME))]
        apk: String,
    },

    /// Get apk size and hash
    GetSign {
        /// apk path
        apk: String,
    },

    /// Root Shell
    Su {
        /// switch to gloabl mount namespace
        #[arg(short, long, default_value = "false")]
        global_mnt: bool,
    },

    /// Get kernel version
    Version,

    /// For testing
    Test,

    /// Extract an embedded binary to a specified path
    ExtractBinary {
        /// binary name (e.g. busybox, resetprop, bootctl)
        name: String,
        /// destination file path
        path: PathBuf,
    },

    /// Process mark management
    Mark {
        #[command(subcommand)]
        command: MarkCommand,
    },

    /// Launch sulogd daemon manually
    Sulogd,

    /// Get kernel info
    Info,

    /// Print default package name
    Package,

    /// Put back the binaries saved before the last upgrade
    Rollback,
}

#[derive(clap::Subcommand, Debug)]
enum MarkCommand {
    /// Get mark status for a process (or all)
    Get {
        /// target pid (0 for total count)
        #[arg(default_value = "0")]
        pid: i32,
    },

    /// Mark a process
    Mark {
        /// target pid (0 for all processes)
        #[arg(default_value = "0")]
        pid: i32,
    },

    /// Unmark a process
    Unmark {
        /// target pid (0 for all processes)
        #[arg(default_value = "0")]
        pid: i32,
    },

    /// Refresh mark for all running processes
    Refresh,
}

#[derive(clap::Subcommand, Debug)]
enum Sepolicy {
    /// Patch sepolicy
    Patch {
        /// sepolicy statements
        sepolicy: String,
    },

    /// Apply sepolicy from file
    Apply {
        /// sepolicy file path
        file: String,
    },

    /// Check if sepolicy statement is supported/valid
    Check {
        /// sepolicy statements
        sepolicy: String,
    },
}

#[derive(clap::Subcommand, Debug)]
enum Module {
    /// Install module <ZIP>
    Install {
        /// module zip file path
        zip: String,
    },

    /// Undo module uninstall mark <id>
    UndoUninstall {
        /// module id
        id: String,
    },

    /// Uninstall module <id>
    Uninstall {
        /// module id
        id: String,
    },

    /// enable module <id>
    Enable {
        /// module id
        id: String,
    },

    /// disable module <id>
    Disable {
        // module id
        id: String,
    },

    /// run action for module <id>
    Action {
        // module id
        id: String,
    },

    /// list all modules
    List,

    /// preinit actions run before SELinux policy is loaded
    Preinit {
        #[command(subcommand)]
        command: PreinitCmd,
    },

    /// manage module configuration
    Config {
        /// target internal module name (resolved as internal.<name>)
        #[arg(long)]
        internal: Option<String>,
        #[command(subcommand)]
        command: ModuleConfigCmd,
    },
}

#[derive(clap::Subcommand, Debug)]
enum PreinitCmd {
    /// show per-module preinit state for the next boot
    Status,
    /// re-enable preinit after it was disabled by repeated failed boots
    Reset,
}

#[derive(clap::Subcommand, Debug)]
enum ModuleConfigCmd {
    /// Get a config value
    Get {
        /// config key
        key: String,
    },

    /// Set a config value
    Set {
        /// config key
        key: String,
        /// config value (omit to read from stdin)
        value: Option<String>,
        /// read value from stdin (default if value not provided)
        #[arg(long)]
        stdin: bool,
        /// use temporary config (cleared on reboot)
        #[arg(short, long)]
        temp: bool,
    },

    /// List all config entries
    List,

    /// Delete a config entry
    Delete {
        /// config key
        key: String,
        /// delete from temporary config
        #[arg(short, long)]
        temp: bool,
    },

    /// Clear all config entries
    Clear {
        /// clear temporary config
        #[arg(short, long)]
        temp: bool,
    },
}

#[derive(clap::Subcommand, Debug)]
enum Profile {
    /// get root profile's selinux policy of <package-name>
    GetSepolicy {
        /// package name
        package: String,
    },

    /// set root profile's selinux policy of <package-name> to <profile>
    SetSepolicy {
        /// package name
        package: String,
        /// policy statements
        policy: String,
    },

    /// get template of <id>
    GetTemplate {
        /// template id
        id: String,
    },

    /// set template of <id> to <template string>
    SetTemplate {
        /// template id
        id: String,
        /// template string
        template: String,
    },

    /// delete template of <id>
    DeleteTemplate {
        /// template id
        id: String,
    },

    /// list all templates
    ListTemplates,
}

#[derive(clap::Subcommand, Debug)]
enum Feature {
    /// Get feature value and support status
    Get {
        /// Feature ID or name (su_compat, kernel_umount, sulog, adb_root, selinux_hide, shell_su_adb_only, boot_state_spoof)
        id: String,
        /// Read from config file
        #[arg(long, default_value_t = false)]
        config: bool,
    },

    /// Set feature value
    Set {
        /// Feature ID or name
        id: String,
        /// Feature value (0=disable, 1=enable)
        value: u64,
    },

    /// List all available features
    List,

    /// Check feature status (supported/unsupported/managed/forced)
    Check {
        /// Feature ID or name (su_compat, kernel_umount, sulog, adb_root, selinux_hide, shell_su_adb_only, boot_state_spoof)
        id: String,
    },

    /// Load configuration from file and apply to kernel
    Load,

    /// Save current kernel feature states to file, or only one selected feature
    Save {
        #[arg(long)]
        only: Option<String>,
        /// Remove only the selected saved value and retain the runtime setting
        #[arg(long, requires = "only")]
        clear: bool,
    },
}

#[derive(clap::Subcommand, Debug)]
enum DebugHide {
    /// show the current flags and what the settings database reports
    Status,

    /// turn hiding on or off
    Set {
        /// hide USB debugging (adb_enabled)
        #[arg(long, default_value_t = false)]
        adb: bool,
        /// hide developer options (development_settings_enabled)
        #[arg(long, default_value_t = false)]
        developer_options: bool,
    },

    /// apply the saved flags to the settings database right now
    Apply,
}

#[derive(clap::Subcommand, Debug)]
enum Keybox {
    /// what Tricky Store and OhMyKeymint would read right now
    Status,

    /// copy a validated keybox into every installed reader
    Install {
        /// path to a keybox.xml already validated by the manager
        file: String,
    },

    /// delete the installed keybox from every reader
    Remove,
}

#[derive(clap::Subcommand, Debug)]
enum Nomount {
    /// whether the module is in the kernel and what it is redirecting
    Status,

    /// which hiding method is in charge: nomount (redirect, no mounts) or susfs
    Mode {
        /// nomount or susfs; omit to print the current one
        value: Option<String>,
    },

    /// load the module now (it also loads at boot when a rule file exists)
    Load,

    /// unload it; every redirect disappears with it
    Unload,

    /// every live redirect, as the kernel reports it
    List,

    /// answer `target` with `source`, without creating a mount
    Add {
        /// the path apps look for, e.g. /system/etc/hosts
        target: String,
        /// the file whose bytes it should answer with
        source: String,
    },

    /// make `target` disappear
    Whiteout {
        /// the path to hide
        target: String,
    },

    /// hide everything in a directory unless it was injected
    Opaque {
        /// the directory
        target: String,
    },

    /// remove one redirect
    Del {
        /// the target path
        target: String,
    },

    /// a uid that sees the stock filesystem, ignoring every rule
    Uid {
        /// uid, or the start of a range
        uid: u32,
        /// last uid of the range, 0 for a single uid
        #[arg(default_value_t = 0)]
        end: u32,
    },

    /// let a uid see the stock filesystem again
    UidDel {
        /// uid, or the start of a range
        uid: u32,
        /// last uid of the range, 0 for a single uid
        #[arg(default_value_t = 0)]
        end: u32,
    },

    /// drop rules, uids or both
    Clear {
        /// rules | uids | all
        #[arg(default_value = "all")]
        what: String,
    },

    /// replay the rule file into the kernel now
    Apply,
}

#[derive(clap::Subcommand, Debug)]
enum Susfs {
    /// Embedded SUSFS target KMIs; this query never requires root
    SupportedKmis,

    /// which KMI we would load and whether it is in the kernel now
    Status,

    /// every runtime fact as key=value lines, for the settings screen
    State,

    /// explain how to turn it on (it is decided when the image is patched)
    Enable,

    /// explain how to turn it off (it is decided when the image is patched)
    Disable,

    /// load the module into the running kernel now, without touching boot
    Load,

    /// replay the rule file into the module now, without rebooting
    Apply,

    /// module names to drop from /proc/modules and /sys/module
    Module {
        #[command(subcommand)]
        command: RuleOp,
    },

    /// mount prefixes whose contents disappear from app processes
    Mount {
        #[command(subcommand)]
        command: RuleOp,
    },

    /// absolute paths that answer ENOENT for app processes
    Path {
        #[command(subcommand)]
        command: RuleOp,
    },

    /// forward the module's messages to the kernel log
    Log {
        /// on or off
        #[arg(action = clap::ArgAction::Set, value_parser = clap::builder::BoolishValueParser::new())]
        on: bool,
    },

    /// deny-by-default AVC for app processes
    Avc {
        /// on or off
        #[arg(action = clap::ArgAction::Set, value_parser = clap::builder::BoolishValueParser::new())]
        on: bool,
    },
}

#[derive(clap::Subcommand, Debug)]
enum Identity {
    /// Read saved settings and independently verified runtime state as JSON
    Status,
    /// Replace the saved profile, apply it now and replay on normal boot
    Set(Box<IdentitySet>),
    /// Disable boot replay and restore this boot's original values
    Disable,
}

#[derive(clap::Args, Debug)]
struct IdentitySet {
    #[arg(long, default_value = "")]
    fingerprint: String,
    #[arg(long, default_value = "")]
    brand: String,
    #[arg(long, default_value = "")]
    manufacturer: String,
    #[arg(long, default_value = "")]
    model: String,
    #[arg(long, default_value = "")]
    device: String,
    #[arg(long, default_value = "")]
    product: String,
    #[arg(long, default_value = "")]
    cpu_hardware: String,
    #[arg(long, default_value = "")]
    soc_manufacturer: String,
    #[arg(long, default_value = "")]
    soc_model: String,
    /// Override only /proc/cpuinfo's Hardware display label
    #[arg(long)]
    cpuinfo: bool,
}

#[derive(clap::Subcommand, Debug)]
enum RuleOp {
    /// add one entry
    Add {
        /// module name, mount prefix or absolute path, depending on the parent
        value: String,
    },
    /// remove one entry
    Del {
        /// module name, mount prefix or absolute path, depending on the parent
        value: String,
    },
    /// drop every entry (module list only)
    Clear,
}

#[derive(clap::Subcommand, Debug)]
enum Kernel {
    /// Nuke ext4 sysfs
    NukeExt4Sysfs {
        /// mount point
        mnt: String,
    },
    /// Manage umount list
    Umount {
        #[command(subcommand)]
        command: UmountOp,
    },
    /// Notify that module is mounted
    NotifyModuleMounted,
}

#[derive(clap::Subcommand, Debug)]
enum UmountOp {
    /// Add mount point to umount list
    Add {
        /// mount point path
        mnt: String,
        /// umount flags (default: 0, MNT_DETACH: 2)
        #[arg(short, long, default_value = "0")]
        flags: u32,
    },
    /// Delete mount point from umount list
    Del {
        /// mount point path
        mnt: String,
    },
    /// Wipe all entries from umount list
    Wipe,
}

#[derive(clap::Subcommand, Debug)]
enum Initrc {
    /// Regenerate preinit rc file and preinit dirs
    Refresh,
}

#[derive(clap::Subcommand, Debug)]
enum ScriptReview {
    Pending,
    Show {
        id: String,
    },
    Content {
        id: String,
    },
    Answer {
        id: String,
        choice: String,
        digest: String,
        #[arg(long, default_value_t = 300)]
        seconds: u64,
        #[arg(long)]
        acknowledged: bool,
    },
    Config {
        #[arg(trailing_var_arg = true, allow_hyphen_values = true)]
        set: Vec<String>,
    },
    /// Reconcile an enabled request with a running kernel broker
    Ensure,
    History,
    Grants,
    Revoke {
        id: String,
    },
    SourcePolicy {
        uid: u32,
        policy: String,
    },
    Check {
        command: String,
    },
    #[command(hide = true)]
    Daemon,
}

#[derive(clap::Subcommand, Debug)]
enum BlockGuard {
    /// The pending requests, one block per waiting command
    Pending,
    /// What is waiting and what this boot already approved
    Status,
    /// Ask what the guard would do with a command, without running it
    Check {
        /// The command to inspect
        #[arg(trailing_var_arg = true, allow_hyphen_values = true)]
        command: Vec<String>,
    },
    /// Answer a pending request
    Answer {
        /// Request id from status
        id: String,
        /// allow, session or deny
        word: String,
    },
    /// Forget every session approval and drop the pending requests
    Reset,
    /// Read or change whether the gate asks, refuses, or stands aside
    Mode {
        /// ask, block, kill or off; omit to print the current mode
        value: Option<String>,
    },
    /// The tunables behind the gate: timeout, zero budget, spoof mask
    Config {
        /// key=value to change; omit to print everything
        #[arg(trailing_var_arg = true, allow_hyphen_values = true)]
        set: Vec<String>,
    },
}

#[derive(clap::Subcommand, Debug)]
enum Lsm {
    /// Read /proc/kallsyms and say, per hook, exact / renamed / absent
    Probe {
        /// Treat these hook names as accepted, so they are not reported again
        #[arg(long, value_delimiter = ',')]
        accept: Vec<String>,
    },
}

#[derive(clap::Subcommand, Debug)]
enum Spoof {
    /// Ask the running kernel what the boot-state rewrite can reach here
    Probe {
        /// Also print the masked force_feature value for boot-patch
        #[arg(long)]
        force_feature: bool,
        /// Treat these androidboot.* names as accepted, so they are not reported again
        #[arg(long, value_delimiter = ',')]
        ignore: Vec<String>,
    },
    /// Ask a boot image on disk, before it is patched
    Image {
        /// The boot / init_boot image to read
        #[arg(short = 'b', long)]
        image: PathBuf,
        /// Treat these androidboot.* names as accepted, so they are not reported again
        #[arg(long, value_delimiter = ',')]
        ignore: Vec<String>,
        /// Also print the masked force_feature value for boot-patch
        #[arg(long)]
        force_feature: bool,
    },
    /// Show or set the mask of properties the kernel may rewrite (0x3f is all of them)
    Mask {
        /// 0x3f, 0x1f, ...; omit to print the current value
        value: Option<String>,
    },
}

#[derive(clap::Subcommand, Debug)]
enum Partitions {
    /// The baseline, the last verdict, and every partition as it looks now
    Status,
    /// Record what is on the disk now as the new baseline
    Baseline,
    /// Compare the disk against the baseline and report every difference
    Verify,
    /// Drop the baseline; the next install records a fresh one
    Forget,
}

#[derive(clap::Subcommand, Debug)]
enum Security {
    /// How many events, how many quarantined files, and the last five lines
    Status,
    /// The newest log lines, oldest first
    Events {
        /// how many lines to print
        #[arg(default_value_t = 20)]
        limit: usize,
    },
    /// Files the guard moved out of the way
    Quarantine,
    /// Empty the log and the quarantine
    Clear,
    /// The module/power whitelist and the mode currently in effect
    Rules,
    /// Read saved and effective guard modes without reapplying rules
    Peek,
    /// Allow one module image or one power command
    Add {
        /// module or power
        kind: String,
        /// module name, or reboot/poweroff
        subject: String,
        /// sha256 of the image (required for modules, at least 32 hex characters)
        hash: Option<String>,
        /// consume the rule after the first match
        #[arg(long)]
        once: bool,
    },
    /// Drop a rule
    Remove { kind: String, subject: String },
    /// observe or enforce
    Mode { value: String },
    /// Ask the kernel-side rules what would happen, without attempting it
    Check { kind: String, subject: String },
    /// Drain the kernel's decision ring into the audit log
    Pull {
        #[arg(default_value_t = 64)]
        limit: u32,
    },
}
/// Hand a guard subcommand its own words, and turn the module's exit code into ours.
fn guard(words: &[&str]) -> Result<()> {
    let owned: Vec<String> = words.iter().map(|word| (*word).to_string()).collect();
    let code = crate::security_guard::run(&owned)?;
    if code != 0 {
        anyhow::bail!("security guard exited with {code}");
    }
    Ok(())
}

pub fn run() -> Result<()> {
    android_logger::init_once(
        Config::default()
            .with_max_level(crate::debug_select!(LevelFilter::Trace, LevelFilter::Info))
            .with_tag("LumiSU"),
    );

    csucalls::setup_sigsys_handler();

    // the kernel executes su with argv[0] = "su" and replace it with us
    let arg0 = std::env::args().next().unwrap_or_default();
    if arg0 == "su" || arg0.ends_with("/su") {
        return crate::su::root_shell();
    }

    if arg0.ends_with("resetprop") {
        let all_args: Vec<String> = std::env::args().collect();
        crate::resetprop::resetprop_main(&all_args)
    }

    let cli = Args::parse();

    log::info!("command: {:?}", cli.command);

    let result = match cli.command {
        Commands::PostFsData => init_event::on_post_fs_data(),
        Commands::AppSyncService => crate::builtin_zygisk::serve_configuration(),
        Commands::BehaviorGuardian { socket } => crate::behavior_guard::run_guardian(socket),
        Commands::BootCompleted => {
            init_event::on_boot_completed();
            Ok(())
        }

        Commands::SoftReboot => crate::soft_reboot::soft_reboot(),

        Commands::Insmod { module, params } => debug::insmod(&module, &params),

        Commands::Module { command } => {
            utils::switch_mnt_ns(1)?;
            match command {
                Module::Install { zip } => module::install_module(&zip),
                Module::UndoUninstall { id } => module::undo_uninstall_module(&id),
                Module::Uninstall { id } => module::uninstall_module(&id),
                Module::Enable { id } => module::enable_module(&id),
                Module::Disable { id } => module::disable_module(&id),
                Module::Action { id } => module::run_action(&id),
                Module::List => module::list_modules(),
                Module::Preinit { command } => match command {
                    PreinitCmd::Status => {
                        crate::preinit::print_status();
                        Ok(())
                    }
                    PreinitCmd::Reset => crate::preinit::reset_bootcount(),
                },
                Module::Config { internal, command } => {
                    let module_id = match internal {
                        Some(internal_name) => format!("internal.{internal_name}"),
                        None => std::env::var("CSU_MODULE").map_err(|_| {
                            anyhow::anyhow!(
                                "This command must be run in the context of a module or passed --internal <name>"
                            )
                        })?,
                    };
                    crate::module::validate_module_id(&module_id)?;

                    match command {
                        ModuleConfigCmd::Get { key } => {
                            // Use merge_configs to respect priority (temp overrides persist)
                            let config = module_config::merge_configs(&module_id)?;
                            match config.get(&key) {
                                Some(value) => {
                                    println!("{value}");
                                    Ok(())
                                }
                                None => anyhow::bail!("Key '{key}' not found"),
                            }
                        }
                        ModuleConfigCmd::Set {
                            key,
                            value,
                            stdin,
                            temp,
                        } => {
                            // Validate key at CLI layer for better user experience
                            module_config::validate_config_key(&key)?;

                            // Read value from stdin or argument
                            let value_str = match value {
                                Some(v) if !stdin => v,
                                _ => {
                                    // Read from stdin
                                    use std::io::Read;
                                    let mut buffer = String::new();
                                    std::io::stdin()
                                        .read_to_string(&mut buffer)
                                        .context("Failed to read from stdin")?;
                                    buffer
                                }
                            };

                            // Validate value
                            module_config::validate_config_value(&value_str)?;

                            let config_type = if temp {
                                module_config::ConfigType::Temp
                            } else {
                                module_config::ConfigType::Persist
                            };
                            module_config::set_config_value(
                                &module_id,
                                &key,
                                &value_str,
                                config_type,
                            )
                        }
                        ModuleConfigCmd::List => {
                            let config = module_config::merge_configs(&module_id)?;
                            if config.is_empty() {
                                println!("No config entries found");
                            } else {
                                for (key, value) in config {
                                    println!("{key}={value}");
                                }
                            }
                            Ok(())
                        }
                        ModuleConfigCmd::Delete { key, temp } => {
                            let config_type = if temp {
                                module_config::ConfigType::Temp
                            } else {
                                module_config::ConfigType::Persist
                            };
                            module_config::delete_config_value(&module_id, &key, config_type)
                        }
                        ModuleConfigCmd::Clear { temp } => {
                            let config_type = if temp {
                                module_config::ConfigType::Temp
                            } else {
                                module_config::ConfigType::Persist
                            };
                            module_config::clear_config(&module_id, config_type)
                        }
                    }
                }
            }
        }
        Commands::Install {
            libadbroot,
            data_path,
        } => {
            let result = utils::install(libadbroot, data_path);
            if result.is_ok() {
                // The owner asked for the fingerprints to be captured by a plain install,
                // so the disk as it is right now - not as it shipped - becomes the state a
                // later boot is compared against.
                if let Err(e) = crate::partitions::baseline() {
                    log::warn!("could not record the partition fingerprints: {e:#}");
                }
            }
            result
        }
        Commands::Unload => crate::unload::unload(),
        Commands::Uninstall { package_name } => utils::uninstall(&package_name),
        Commands::Sepolicy { command } => match command {
            Sepolicy::Patch { sepolicy } => crate::sepolicy::live_patch(&sepolicy),
            Sepolicy::Apply { file } => crate::sepolicy::apply_file(file),
            Sepolicy::Check { sepolicy } => crate::sepolicy::check_rule(&sepolicy),
        },
        Commands::Services => {
            if csucalls::get_version() <= 0 {
                info!("LumiSU not available, exiting services");
                std::process::exit(0);
            }
            init_event::on_services();
            Ok(())
        }
        Commands::Sulogd => sulog::run_sulogd(),
        Commands::Profile { command } => match command {
            Profile::GetSepolicy { package } => crate::profile::get_sepolicy(&package),
            Profile::SetSepolicy { package, policy } => {
                crate::profile::set_sepolicy(&package, policy)
            }
            Profile::GetTemplate { id } => crate::profile::get_template(&id),
            Profile::SetTemplate { id, template } => crate::profile::set_template(&id, template),
            Profile::DeleteTemplate { id } => crate::profile::delete_template(&id),
            Profile::ListTemplates => crate::profile::list_templates(),
        },

        Commands::Feature { command } => match command {
            Feature::Get { id, config } => {
                if config {
                    crate::feature::get_feature_config(&id)
                } else {
                    crate::feature::get_feature(&id)
                }
            }
            Feature::Set { id, value } => crate::feature::set_feature(&id, value),
            Feature::List => {
                crate::feature::list_features();
                Ok(())
            }
            Feature::Check { id } => crate::feature::check_feature(&id),
            Feature::Load => crate::feature::load_config_and_apply(),
            Feature::Save { only, clear } => only.map_or_else(crate::feature::save_config, |id| {
                crate::feature::save_feature_config(&id, clear)
            }),
        },

        Commands::Keybox { command } => match command {
            Keybox::Status => {
                println!(
                    "tricky_store keybox: {}",
                    crate::keybox::installed()?.describe()
                );
                println!(
                    "tricky_store module: {}",
                    if crate::keybox::store_enabled() {
                        "enabled"
                    } else {
                        "missing or disabled"
                    }
                );
                println!("omk keybox: {}", crate::keybox::omk_installed()?.describe());
                println!(
                    "omk service: {}",
                    if crate::keybox::omk_present() {
                        "present"
                    } else {
                        "missing"
                    }
                );
                Ok(())
            }
            Keybox::Install { file } => {
                let written = crate::keybox::install(std::path::Path::new(&file))?;
                for (name, summary) in written {
                    println!("installed into {name}: {}", summary.describe());
                }
                Ok(())
            }
            Keybox::Remove => {
                let removed = crate::keybox::remove()?;
                if removed.is_empty() {
                    println!("no keybox to remove");
                } else {
                    println!("keybox removed from {}", removed.join(", "));
                }
                Ok(())
            }
        },

        Commands::Nomount { command } => match command {
            Nomount::Status => {
                crate::nomount::print_status();
                Ok(())
            }
            Nomount::Mode { value } => match value {
                None => {
                    println!("method: {}", crate::nomount::method().label());
                    Ok(())
                }
                Some(value) => match crate::nomount::Method::parse(&value) {
                    Some(method) => crate::nomount::set_method(method),
                    None => anyhow::bail!("say nomount or susfs, not {value:?}"),
                },
            },
            Nomount::Load => crate::nomount::load(),
            Nomount::Unload => crate::nomount::unload(),
            Nomount::List => {
                print!("{}", crate::nomount::list()?);
                Ok(())
            }
            Nomount::Add { target, source } => crate::nomount::add(&target, &source),
            Nomount::Whiteout { target } => crate::nomount::whiteout(&target),
            Nomount::Opaque { target } => crate::nomount::opaque(&target),
            Nomount::Del { target } => crate::nomount::del(&target),
            Nomount::Uid { uid, end } => crate::nomount::add_uid_rule(uid, end),
            Nomount::UidDel { uid, end } => crate::nomount::del_uid_rule(uid, end),
            Nomount::Clear { what } => crate::nomount::clear(&what),
            Nomount::Apply => {
                let failures = crate::nomount::apply_rules();
                for failure in &failures {
                    eprintln!("nomount: {failure}");
                }
                if !failures.is_empty() {
                    anyhow::bail!("{} rule(s) did not apply", failures.len());
                }
                Ok(())
            }
        },

        Commands::Lsm { command } => match command {
            Lsm::Probe { accept } => {
                let report = crate::lsm::probe()?;
                let mut report = report;
                if !accept.is_empty() {
                    report
                        .members
                        .retain(|(member, _)| !accept.iter().any(|a| a == member));
                }
                print!("{}", report.describe());
                Ok(())
            }
        },
        Commands::Spoof { command } => match command {
            Spoof::Probe {
                force_feature,
                ignore,
            } => {
                let mut probe = crate::spoof::probe_kernel().unwrap_or_default();
                if !ignore.is_empty() {
                    probe.unknown.retain(|name| !ignore.contains(name));
                }
                print!("{}", probe.describe());
                if force_feature {
                    let mask = probe.present & probe.handled;
                    println!("force_feature: {}", crate::spoof::force_feature_value(mask));
                }
                Ok(())
            }
            Spoof::Image {
                image,
                ignore,
                force_feature,
            } => {
                let mut probe = crate::spoof::probe_image(&image)?;
                if !ignore.is_empty() {
                    probe.unknown.retain(|name| !ignore.contains(name));
                }
                print!("{}", probe.describe());
                if force_feature {
                    println!(
                        "force_feature: {}",
                        crate::spoof::force_feature_value(probe.mask())
                    );
                }
                Ok(())
            }
            Spoof::Mask { value } => match value {
                None => {
                    println!(
                        "spoof_mask: 0x{:02x}",
                        crate::consent::settings().spoof_mask
                    );
                    Ok(())
                }
                Some(text) => {
                    let mask = text
                        .trim()
                        .strip_prefix("0x")
                        .and_then(|hex| u32::from_str_radix(hex, 16).ok())
                        .or_else(|| text.trim().parse().ok())
                        .ok_or_else(|| anyhow::anyhow!("say a mask like 0x3f"))?;
                    crate::consent::apply_setting(&format!("spoof_mask={mask}"))?;
                    println!(
                        "spoof_mask: 0x{:02x}",
                        crate::consent::settings().spoof_mask
                    );
                    Ok(())
                }
            },
        },
        Commands::ScriptReview { command } => {
            use crate::script_review as review;
            let value = match command {
                ScriptReview::Pending => review::pending()?,
                ScriptReview::Show { id } => review::show(&id)?,
                ScriptReview::Content { id } => review::content(&id)?,
                ScriptReview::Config { set } => {
                    if set.is_empty() {
                        review::config()?
                    } else {
                        review::configure(&set)?
                    }
                }
                ScriptReview::Ensure => review::ensure()?,
                ScriptReview::History => review::history()?,
                ScriptReview::Grants => review::grants()?,
                ScriptReview::Check { command } => review::inspect(&command)?,
                ScriptReview::Answer {
                    id,
                    choice,
                    digest,
                    seconds,
                    acknowledged,
                } => {
                    review::answer(&id, &choice, &digest, seconds, acknowledged)?;
                    serde_json::json!({"ok":true})
                }
                ScriptReview::Revoke { id } => {
                    review::revoke(&id)?;
                    serde_json::json!({"ok":true})
                }
                ScriptReview::SourcePolicy { uid, policy } => {
                    review::source_policy(uid, &policy)?;
                    serde_json::json!({"ok":true})
                }
                ScriptReview::Daemon => return review::run_daemon(),
            };
            println!("{}", serde_json::to_string(&value)?);
            Ok(())
        }
        Commands::BlockGuard { command } => match command {
            BlockGuard::Pending => {
                print!("{}", crate::consent::pending_text());
                Ok(())
            }
            BlockGuard::Status => {
                print!("{}", crate::consent::status());
                Ok(())
            }
            BlockGuard::Check { command } => {
                let text = command.join(" ");
                if let Some(verdict) = crate::block_guard::inspect(&text) {
                    print!("{}", crate::consent::card(&verdict));
                    Ok(())
                } else {
                    println!("clear");
                    Ok(())
                }
            }
            BlockGuard::Answer { id, word } => crate::consent::answer(&id, &word),
            BlockGuard::Reset => {
                let removed = crate::consent::reset()?;
                println!("forgot {removed} item(s)");
                Ok(())
            }
            BlockGuard::Config { set } => {
                if set.is_empty() {
                    print!("{}", crate::consent::settings_text());
                } else {
                    crate::consent::apply_setting(&set.join(" "))?;
                    print!("{}", crate::consent::settings_text());
                }
                Ok(())
            }
            BlockGuard::Mode { value } => {
                match value {
                    None => println!("mode: {}", crate::consent::mode().label()),
                    Some(text) => {
                        let mode = match text.trim() {
                            "ask" => crate::consent::Mode::Ask,
                            "block" => crate::consent::Mode::Block,
                            "off" => crate::consent::Mode::Off,
                            "kill" | "terminate" => crate::consent::Mode::Terminate,
                            other => {
                                anyhow::bail!("say ask, block, kill or off, not {other:?}")
                            }
                        };
                        crate::consent::set_mode(mode)?;
                        println!("mode: {}", mode.label());
                    }
                }
                Ok(())
            }
        },
        Commands::MountClean { dry_run } => {
            print!("{}", crate::mount_clean::status());
            let removed = crate::mount_clean::clean(dry_run)?;
            if dry_run {
                println!("dry run: {} mount(s) would be removed", removed.len());
            } else {
                println!("removed {} mount(s)", removed.len());
            }
            Ok(())
        }

        Commands::Partitions { command } => match command {
            Partitions::Status => {
                crate::partitions::print_status();
                Ok(())
            }
            Partitions::Baseline => {
                let count = crate::partitions::baseline()?;
                println!("recorded {count} fingerprint(s)");
                Ok(())
            }
            Partitions::Verify => {
                crate::partitions::print_verify()?;
                Ok(())
            }
            Partitions::Forget => {
                crate::partitions::forget()?;
                println!("baseline dropped");
                Ok(())
            }
        },

        Commands::Security { command } => match command {
            Security::Status => {
                print!("{}", crate::security::status());
                Ok(())
            }
            Security::Events { limit } => {
                let lines = crate::security::events(limit)?;
                if lines.is_empty() {
                    println!("no events");
                }
                for line in lines {
                    println!("{line}");
                }
                Ok(())
            }
            Security::Quarantine => {
                let files = crate::security::quarantine_list()?;
                if files.is_empty() {
                    println!("nothing quarantined");
                }
                for file in files {
                    println!("{file}");
                }
                Ok(())
            }
            Security::Clear => {
                println!("{}", crate::security::clear()?);
                Ok(())
            }
            Security::Rules => guard(&["status"]),
            Security::Peek => guard(&["peek"]),
            Security::Add {
                kind,
                subject,
                hash,
                once,
            } => {
                let mut words: Vec<String> = vec!["add".into(), kind, subject];
                if let Some(hash) = hash {
                    words.push(hash);
                }
                if once {
                    words.push("--once".into());
                }
                guard(&words.iter().map(String::as_str).collect::<Vec<_>>())
            }
            Security::Remove { kind, subject } => {
                let words: Vec<String> = vec!["remove".into(), kind, subject];
                guard(&words.iter().map(String::as_str).collect::<Vec<_>>())
            }
            Security::Mode { value } => guard(&["mode", &value]),
            Security::Check { kind, subject } => guard(&["check", &kind, &subject]),
            Security::Pull { limit } => guard(&["events", &limit.to_string()]),
        },
        Commands::Identity { command } => {
            match command {
                Identity::Status => {}
                Identity::Set(identity) => {
                    let IdentitySet {
                        fingerprint,
                        brand,
                        manufacturer,
                        model,
                        device,
                        product,
                        cpu_hardware,
                        soc_manufacturer,
                        soc_model,
                        cpuinfo,
                    } = *identity;
                    crate::device_identity::set(&crate::device_identity::Profile {
                        enabled: true,
                        fingerprint,
                        brand,
                        manufacturer,
                        model,
                        device,
                        product,
                        cpu_hardware,
                        soc_manufacturer,
                        soc_model,
                        cpuinfo_enabled: cpuinfo,
                    })?;
                }
                Identity::Disable => crate::device_identity::disable()?,
            }
            println!("{}", crate::device_identity::status()?);
            Ok(())
        }
        Commands::Susfs { command } => match command {
            Susfs::SupportedKmis => {
                for kmi in crate::susfs::supported_kmis() {
                    println!("{kmi}");
                }
                Ok(())
            }
            Susfs::Status => {
                println!("{}", crate::susfs::status());
                println!(
                    "boot: {}",
                    if crate::susfs::enabled() {
                        "enabled"
                    } else {
                        "disabled"
                    }
                );
                // Keep the three lines above stable - the manager parses them
                // verbatim - and explain the provenance and the raw legacy
                // flag here.
                println!("source: {}", crate::susfs::decision_source());
                println!("legacy: {}", crate::susfs::legacy_state());
                Ok(())
            }
            Susfs::Enable => {
                // Needs a re-patched image on kernels that know the feature;
                // only the legacy kernels still accept a file.
                crate::susfs::set_enabled(true)?;
                println!("SUSFS will be loaded on the next boot");
                Ok(())
            }
            Susfs::Disable => {
                crate::susfs::set_enabled(false)?;
                println!("SUSFS will no longer be loaded at boot");
                Ok(())
            }
            Susfs::Load => {
                crate::susfs::start_at_boot()?;
                println!("{}", crate::susfs::status());
                Ok(())
            }
            Susfs::Apply => {
                let failures = crate::susfs::apply_rules();
                println!("{}", crate::susfs::state()?);
                if !failures.is_empty() {
                    for failure in &failures {
                        eprintln!("susfs: {failure}");
                    }
                    anyhow::bail!("{} rule(s) did not apply", failures.len());
                }
                Ok(())
            }
            Susfs::State => {
                println!("{}", crate::susfs::state()?);
                Ok(())
            }
            Susfs::Module { command } => {
                match command {
                    RuleOp::Add { value } => crate::susfs::add_module(&value)?,
                    RuleOp::Del { value } => crate::susfs::del_module(&value)?,
                    RuleOp::Clear => crate::susfs::clear_modules()?,
                }
                println!("{}", crate::susfs::state()?);
                Ok(())
            }
            Susfs::Mount { command } => {
                match command {
                    RuleOp::Add { value } => crate::susfs::add_mount(&value)?,
                    RuleOp::Del { value } => crate::susfs::del_mount(&value)?,
                    RuleOp::Clear => {
                        anyhow::bail!("mount prefixes have no bulk clear; delete them one by one")
                    }
                }
                println!("{}", crate::susfs::state()?);
                Ok(())
            }
            Susfs::Path { command } => {
                match command {
                    RuleOp::Add { value } => crate::susfs::add_path(&value)?,
                    RuleOp::Del { value } => crate::susfs::del_path(&value)?,
                    RuleOp::Clear => {
                        anyhow::bail!("hidden paths have no bulk clear; delete them one by one")
                    }
                }
                println!("{}", crate::susfs::state()?);
                Ok(())
            }
            Susfs::Log { on } => {
                crate::susfs::set_log(on)?;
                println!("logging {}", if on { "on" } else { "off" });
                Ok(())
            }
            Susfs::Avc { on } => {
                crate::susfs::set_avc(on)?;
                println!("avc spoof {}", if on { "on" } else { "off" });
                Ok(())
            }
        },

        Commands::DebugHide { command } => match command {
            DebugHide::Status => crate::debug_hide::print_status(),
            DebugHide::Set {
                adb,
                developer_options,
            } => crate::debug_hide::set_config(crate::debug_hide::Config {
                hide_adb: adb,
                hide_developer_options: developer_options,
            }),
            DebugHide::Apply => {
                crate::debug_hide::apply_at_boot().and_then(|()| crate::debug_hide::apply_live())
            }
        },

        Commands::Debug { command } => match command {
            Debug::SetManager { apk } => debug::set_manager(&apk),
            Debug::GetSign { apk } => {
                let sign = apk_sign::get_apk_signature(&apk)?;
                println!("size: {:#x}, hash: {}", sign.0, sign.1);
                Ok(())
            }
            Debug::Version => {
                println!("Kernel Version: {}", csucalls::get_version());
                Ok(())
            }
            Debug::Su { global_mnt } => crate::su::grant_root(global_mnt),
            Debug::Test => assets::ensure_binaries(false),
            Debug::ExtractBinary { name, path } => {
                let data = assets::get_asset_data(&name)?;
                utils::ensure_binary(&path, &data, false)
            }
            Debug::Mark { command } => match command {
                MarkCommand::Get { pid } => debug::mark_get(pid),
                MarkCommand::Mark { pid } => debug::mark_set(pid),
                MarkCommand::Unmark { pid } => debug::mark_unset(pid),
                MarkCommand::Refresh => debug::mark_refresh(),
            },
            Debug::Sulogd => sulog::ensure_sulogd_running(),
            Debug::Info => {
                let info = csucalls::get_info();
                println!("daemon_version: {}", crate::defs::FULL_VERSION);
                println!("version: {}", info.version);
                println!("flags: 0x{:x}", info.flags);
                println!("uapi_version: {}", info.uapi_version);
                println!("features: 0x{:x}", info.features);
                println!("lkm: {}", csucalls::is_lkm());
                println!(
                    "bundled: {}",
                    (info.flags & csu_uapi::CSU_GET_INFO_FLAG_BUNDLED) != 0
                );
                println!("late_load: false");
                println!("runtime_mode: {}", csucalls::runtime_mode());
                println!(
                    "pr_build: {}",
                    (info.flags & csu_uapi::CSU_GET_INFO_FLAG_PR_BUILD) != 0
                );
                if let Some(build) = csucalls::get_build_info() {
                    // SAFETY: the kernel writes a NUL-terminated string into a 65-byte field.
                    let hash = unsafe {
                        // SAFETY: the kernel writes a NUL-terminated string into a 65-byte field.
                        // The bindgen output types the field byte-sized; c_uchar is u8 on both
                        // targets, so cast the pointer back to c_char for CStr::from_ptr.
                        std::ffi::CStr::from_ptr(
                            build.source_hash.as_ptr().cast::<std::os::raw::c_char>(),
                        )
                    };
                    println!("kernel_source_hash: {}", hash.to_string_lossy());
                }
                Ok(())
            }
            Debug::Rollback => {
                let restored = assets::rollback()?;
                for name in restored {
                    println!("restored: {name}");
                }
                Ok(())
            }
            Debug::Package => {
                println!("{}", defs::DEFAULT_PACKAGE_NAME);
                Ok(())
            }
        },

        Commands::BootPatch(boot_patch) => crate::boot_patch::patch(boot_patch),

        Commands::BootInfo { command } => match command {
            BootInfo::CurrentKmi => {
                let kmi = crate::boot_patch::get_current_kmi()?;
                println!("{kmi}");
                // return here to avoid printing the error message
                return Ok(());
            }
            BootInfo::SupportedKmis => {
                eprintln!("LumiSU source: {}", crate::assets::BUILD_FINGERPRINT);
                let kmi = crate::assets::list_supported_kmi();
                for kmi in &kmi {
                    println!("{kmi}");
                }
                return Ok(());
            }
            BootInfo::IsAbDevice => {
                let val = crate::utils::getprop("ro.build.ab_update")
                    .unwrap_or_else(|| String::from("false"));
                let is_ab = val.trim().to_lowercase() == "true";
                println!("{}", if is_ab { "true" } else { "false" });
                return Ok(());
            }
            BootInfo::DefaultPartition => {
                let (_, parts) = crate::boot_patch::slot_layout(false)?;
                println!(
                    "{}",
                    crate::boot_patch::select_layout_partition(&parts, false, None)?
                );
                return Ok(());
            }
            BootInfo::SlotSuffix { ota } => {
                let suffix = crate::boot_patch::get_slot_suffix(ota)?;
                println!("{suffix}");
                return Ok(());
            }
            BootInfo::TargetLayout { ota } => {
                let (slot, parts) = crate::boot_patch::slot_layout(ota)?;
                let default = crate::boot_patch::select_layout_partition(&parts, false, None)?;
                println!("slot:{}", if slot.is_empty() { "single" } else { slot });
                println!("default:{default}");
                for p in parts {
                    println!("partition:{p}");
                }
                return Ok(());
            }
            BootInfo::AvailablePartitions => {
                let (_, parts) = crate::boot_patch::slot_layout(false)?;
                for p in &parts {
                    println!("{p}");
                }
                return Ok(());
            }
        },
        Commands::BootRestore(boot_restore) => crate::boot_patch::restore(boot_restore),
        Commands::BootPatchV2(patch) => crate::lkm_image::patch_boot(&patch),
        Commands::Resetprop { args } => {
            let mut full_args = vec!["resetprop".to_string()];
            full_args.extend(args);
            crate::resetprop::resetprop_main(&full_args)
        }

        Commands::Kernel { command } => match command {
            Kernel::NukeExt4Sysfs { mnt } => csucalls::nuke_ext4_sysfs(&mnt),
            Kernel::Umount { command } => match command {
                UmountOp::Add { mnt, flags } => csucalls::umount_list_add(&mnt, flags),
                UmountOp::Del { mnt } => csucalls::umount_list_del(&mnt),
                UmountOp::Wipe => csucalls::umount_list_wipe(),
            },
            Kernel::NotifyModuleMounted => {
                csucalls::report_module_mounted();
                Ok(())
            }
        },
        Commands::Initrc { command } => match command {
            Initrc::Refresh => regenerate_preinit(),
        },
    };

    if let Err(e) = &result {
        log::error!("Error: {e:?}");
    }
    result
}
