use anyhow::{Context, Result, bail};
use clap::Parser;
use clap::error::ErrorKind;
use log::{info, warn};
use prop_rs_android::resetprop::ResetProp;
use prop_rs_android::sys_prop;
use std::fmt;
use std::fs::File;
use std::io::{BufRead, BufReader};
use std::path::Path;
use std::time::Duration;

#[derive(Debug)]
struct WaitTimeoutError {
    name: String,
}

impl fmt::Display for WaitTimeoutError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "timeout waiting for {}", self.name)
    }
}

impl std::error::Error for WaitTimeoutError {}

/// Magisk-compatible Android system property tool.
#[derive(Parser)]
#[command(
    name = "resetprop",
    version,
    about = "Magisk-compatible system property tool",
    disable_help_subcommand = true,
    after_help = "Arguments:\n  NAME   Property name.\n  VALUE  Property value (for set or wait-for-value)."
)]
#[allow(clippy::struct_excessive_bools)]
struct Args {
    /// Skip property_service (force direct mmap operation).
    #[arg(short = 'n', long = "skip-svc")]
    skip_svc: bool,

    /// Also operate on persistent property storage (persist.* files).
    #[arg(short = 'p', long = "persistent")]
    persistent: bool,

    /// Only read persistent properties from storage.
    #[arg(short = 'P')]
    persist_only: bool,

    /// Delete the named property.
    #[arg(short = 'd', long = "delete")]
    delete: bool,

    /// Verbose output.
    #[arg(short = 'v', long = "verbose")]
    verbose: bool,

    /// Wait for a property to exist or change from a given value to another value.
    #[arg(short = 'w', long = "wait")]
    wait: bool,

    /// Timeout in seconds for --wait (default: wait forever).
    #[arg(long = "timeout", value_parser = parse_timeout)]
    timeout: Option<Duration>,

    /// Load and set properties from FILE.
    #[arg(short = 'f', long = "file")]
    file: Option<String>,

    /// Rebuild a property area by SELinux context name, or all property areas if name is not given.
    #[arg(short = 'c', long = "rebuild", alias = "compact")]
    rebuild: bool,

    /// Show SELinux context when listing properties, or if -c is used, rebuild the property area containing the property NAME.
    #[arg(short = 'Z')]
    show_context: bool,

    /// Force rebuild all property areas, should be used with `-c` . Without this flag set, only abnormal property areas will be rebuilt.
    #[arg(long = "force")]
    force: bool,

    #[arg(
        allow_hyphen_values = true,
        trailing_var_arg = true,
        num_args = 0..=2,
        hide = true,
    )]
    arguments: Vec<String>,
}

fn parse_timeout(s: &str) -> Result<Duration> {
    let timeout: f64 = s.parse()?;
    Ok(Duration::try_from_secs_f64(timeout)?)
}

impl Args {
    fn name(&self) -> Option<&String> {
        self.arguments.first()
    }

    fn value(&self) -> Option<&String> {
        self.arguments.get(1)
    }
}

pub fn resetprop_main(args: &[String]) -> ! {
    if let Err(err) = run_from_args(args) {
        let code = if err.downcast_ref::<WaitTimeoutError>().is_some() {
            2
        } else {
            1
        };
        eprintln!("resetprop: {err:#}");
        std::process::exit(code);
    }
    std::process::exit(0);
}

/// Entry point for resetprop multicall and subcommand.
///
/// `args` should include argv[0] (the program name).
fn run_from_args(args: &[String]) -> Result<()> {
    let cli = match Args::try_parse_from(args) {
        Ok(cli) => cli,
        Err(err) => {
            if matches!(
                err.kind(),
                ErrorKind::DisplayHelp | ErrorKind::DisplayVersion
            ) {
                err.print()?;
                return Ok(());
            }
            return Err(anyhow::anyhow!("{err}"));
        }
    };

    sys_prop::init().context("Failed to initialize system property API")?;

    let rp = ResetProp {
        skip_svc: cli.skip_svc,
        persistent: cli.persistent,
        persist_only: cli.persist_only,
        verbose: cli.verbose,
        show_context: cli.show_context,
        rebuild: false,
    };

    // Validate: at most one special mode
    let special_modes = u8::from(cli.wait) + u8::from(cli.delete) + u8::from(cli.file.is_some());
    if special_modes > 1 {
        bail!("multiple operation modes detected");
    }

    if cli.rebuild && !(special_modes == 0 || cli.delete) {
        bail!("Only -d can be used with -c");
    }

    // -w: wait mode
    if cli.wait {
        let name = cli.name().context("--wait requires a property name")?;
        let ok = rp
            .wait(
                name,
                cli.value().map(std::string::String::as_str),
                cli.timeout,
            )
            .context("wait failed")?;
        if !ok {
            return Err(WaitTimeoutError {
                name: name.to_owned(),
            }
            .into());
        }
        return Ok(());
    }

    // -f: load from file
    if let Some(path) = &cli.file {
        let file = File::open(path).with_context(|| format!("Failed to open {path}"))?;
        let reader = BufReader::new(file);
        if rp
            .load_props(reader.lines())
            .context("Failed to load properties from file")?
        {
            eprintln!("resetprop: warning: rebuild is needed!");
        }
        return Ok(());
    }

    // -d: delete
    if cli.delete {
        let name = cli.name().context("--delete requires a property name")?;
        let deleted = rp.delete(name).context("delete failed")?;
        if !deleted {
            bail!("{name} not found");
        }
        if !cli.rebuild {
            return Ok(());
        }
    }

    if cli.rebuild {
        if let Some(name) = cli.name() {
            let ctx = if cli.show_context || cli.delete {
                sys_prop::get_context(name)?
            } else {
                name.to_owned()
            };
            rp.rebuild(&ctx)?;
        } else if !rp.rebuild_all(cli.force)? {
            eprintln!("Something wrong happened, see log for detail.");
            std::process::exit(1);
        }
        return Ok(());
    }

    let name = cli.name();
    let value = cli.value();

    match (name, value) {
        // resetprop name value (set)
        (Some(name), Some(value)) => {
            if rp
                .set(name, value)
                .with_context(|| format!("Failed to set {name}"))?
            {
                eprintln!("resetprop: warning: rebuild is needed!");
            }
        }

        // resetprop name (get)
        (Some(name), None) => match rp.get(name) {
            Some(val) => println!("{val}"),
            None => bail!("{name} not found"),
        },

        // resetprop (list all)
        (None, None) => {
            let props = rp.list_all().context("Failed to list properties")?;
            for (name, value) in &props {
                println!("[{name}]: [{value}]");
            }
        }

        // resetprop <no name> <value> — invalid
        (None, Some(_)) => {
            bail!("property name is required");
        }
    }

    Ok(())
}

/// Load system.prop file using internal resetprop API.
///
/// Equivalent to `resetprop -n --file <path>`.
pub fn load_system_prop_file(path: &Path) -> Result<()> {
    sys_prop::init().context("Failed to initialize system property API")?;

    let rp = ResetProp {
        skip_svc: true,
        persistent: false,
        persist_only: false,
        verbose: false,
        show_context: false,
        rebuild: false,
    };

    let file = File::open(path).with_context(|| format!("Failed to open {}", path.display()))?;
    let reader = BufReader::new(file);
    if rp
        .load_props(reader.lines())
        .with_context(|| format!("Failed to load properties from {}", path.display()))?
    {
        log::warn!(
            "warning: after loaded prop file from {}, rebuild is needed!",
            path.display()
        );
    }

    info!("Loaded system.prop from {}", path.display());
    Ok(())
}

/// Rewrite the ro.boot.* properties that report the bootloader state.
///
/// The kernel does the same on the command line (see
/// `kernel/feature/boot_state_spoof.c`), but that only works when LumiSU is
/// loaded from the ramdisk, before init parses the command line. In late-load,
/// or when the kernel did not see the original value, the properties are
/// already published and only the property area can be repaired.
///
/// Every entry lists the value we may see and the value we report instead. A
/// property that is absent is left alone: `ro.boot.*` is only created for
/// keys the bootloader actually passed, so inventing one is itself a signal.
pub fn spoof_boot_state() -> Result<()> {
    sys_prop::init().context("Failed to initialize system property API")?;

    let rp = ResetProp {
        skip_svc: true,
        persistent: false,
        persist_only: false,
        verbose: false,
        show_context: false,
        rebuild: false,
    };

    let mut rewritten = 0u32;
    for (name, bad, good) in BOOT_STATE_PROPERTIES {
        let Some(current) = rp.get(name) else {
            continue;
        };
        if !bad.contains(&current.as_str()) {
            continue;
        }
        match rp.set(name, good) {
            Ok(_) => {
                info!("boot state spoof: {name} {current} -> {good}");
                rewritten += 1;
            }
            Err(err) => warn!("boot state spoof: failed to set {name}: {err}"),
        }
    }

    if rewritten == 0 {
        info!("boot state spoof: nothing to rewrite");
    } else {
        info!("boot state spoof: rewrote {rewritten} propert(y/ies)");
    }
    Ok(())
}

/// `(property, current values to replace, value to report)`.
///
/// `spoof_boot_state` only rewrites a property that already exists and still
/// carries a bad value: `ro.boot.*` is created only for the keys the bootloader
/// actually passed, so inventing one is itself a signal.
///
/// The kernel rewrite of the command line covers `androidboot.*`, but it can
/// only run when the feature was forced at flash time. On late load - and on
/// devices whose bootloader never published a key on the command line - these
/// properties are the only copy we can reach.
const BOOT_STATE_PROPERTIES: [(&str, &[&str], &str); 11] = [
    ("ro.boot.verifiedbootstate", &["orange", "yellow"], "green"),
    ("ro.boot.flash.locked", &["0"], "1"),
    ("ro.boot.vbmeta.device_state", &["unlocked"], "locked"),
    ("ro.boot.warranty_bit", &["1"], "0"),
    ("ro.vendor.boot.warranty_bit", &["1"], "0"),
    ("ro.boot.realmebootstate", &["orange"], "green"),
    // "was this device ever booted unlocked" - it stays set after re-locking,
    // so it is a favourite of detection SDKs.
    ("ro.boot.is_ever_orange", &["1"], "0"),
    // The warranty bit is published twice by some vendors; we only handled the
    // `boot.` spelling above.
    ("ro.warranty_bit", &["1"], "0"),
    // A second, vendor-namespaced copy of the verified boot state.
    (
        "vendor.boot.verifiedbootstate",
        &["orange", "yellow"],
        "green",
    ),
    // dm-verity is off on a patched image, and `disabled` is louder than
    // `orange`: it says the system partition was modified, not just unlocked.
    ("ro.boot.veritymode", &["disabled", "logging"], "enforcing"),
    // The framework publishes this when the "OEM unlocking" developer switch is
    // turned on, and it is readable by every app.
    ("sys.oem_unlock_allowed", &["1"], "0"),
];
