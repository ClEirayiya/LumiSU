//! Boot-ramdisk contracts for stock -> LumiSU, KernelSU -> LumiSU and upgrades.
//! Pure in-memory functions: no module loading, partition writes or SELinux changes.
use android_bootimg::cpio::{Cpio, CpioEntry};
use anyhow::{Context, Result, bail, ensure};
use goblin::elf::{Elf, header};

pub const MODULE: &str = "claudsu.ko";
pub const CONFIG: &str = "csu_config";
pub const MANIFEST: &str = "claudsu_boot_contract";
pub const CONTRACT: &str = "LumiSU-init-v2";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Origin {
    Stock,
    KernelSu,
    ClaudSu,
}

/// Recognize boot wrappers, including forks which retained KernelSU ramdisk names.
/// The real Android init must never be another root loader.
pub fn is_root_wrapper(data: &[u8]) -> bool {
    let contains = |needle: &[u8]| data.windows(needle.len()).any(|w| w == needle);
    contains(b"/init.real")
        && [
            b"kernelsu.ko".as_slice(),
            b"claudsu.ko".as_slice(),
            b"Hello, KernelSU!".as_slice(),
        ]
        .iter()
        .any(|n| contains(n))
}

/// Only Android's canonical init link or a real ELF executable is acceptable.
pub fn validate_android_init(data: &[u8], machine: u16) -> Result<()> {
    ensure!(
        !is_root_wrapper(data),
        "init.real contains a root loader, not Android init; restore a known original boot image"
    );
    if matches!(data, b"/system/bin/init" | b"system/bin/init") {
        return Ok(());
    }
    let elf = Elf::parse(data)
        .context("Android init is neither an ELF nor a canonical /system/bin/init link")?;
    ensure!(
        matches!(elf.header.e_type, header::ET_EXEC | header::ET_DYN),
        "invalid Android init ELF type"
    );
    ensure!(
        elf.header.e_machine == machine,
        "Android init and selected module architecture differ"
    );
    Ok(())
}

pub fn detect(cpio: &Cpio) -> Result<Origin> {
    ensure!(
        !cpio.is_magisk_patched(),
        "Magisk-patched images cannot be migrated"
    );
    let old = cpio.exists("kernelsu.ko");
    let new = cpio.exists(MODULE);
    ensure!(
        !(old && new),
        "mixed KernelSU/LumiSU modules in ramdisk; restore a known original image first"
    );
    if new {
        Ok(Origin::ClaudSu)
    } else if old {
        Ok(Origin::KernelSu)
    } else {
        ensure!(
            !cpio.exists("ksu_config") && !cpio.exists(CONFIG) && !cpio.exists(MANIFEST),
            "orphan root configuration without module; refusing ambiguous migration"
        );
        Ok(Origin::Stock)
    }
}

fn entry_data<'a>(cpio: &'a Cpio, name: &str) -> Result<&'a [u8]> {
    cpio.entry_by_name(name)
        .and_then(CpioEntry::data)
        .with_context(|| format!("missing ramdisk entry {name}"))
}

fn load_config(cpio: &Cpio, name: &str) -> Result<Vec<String>> {
    let Some(entry) = cpio.entry_by_name(name) else {
        return Ok(Vec::new());
    };
    let bytes = entry.data().unwrap_or_default();
    ensure!(
        bytes.len() <= 4096 && !bytes.contains(&0),
        "invalid {name}: oversized or interior NUL"
    );
    let text = std::str::from_utf8(bytes).with_context(|| format!("invalid UTF-8 in {name}"))?;
    Ok(text.split_whitespace().map(str::to_owned).collect())
}

/// Reject unsupported inherited options rather than silently dropping features
/// or passing unknown parameters which would prevent the module loading.
pub fn validate_parameters(parameters: &[String], supported: &[String]) -> Result<()> {
    for p in parameters {
        if let Some(list) = p.strip_prefix("force_feature=") {
            for item in list.split(',') {
                let (feature, value) = item
                    .split_once(':')
                    .context("force_feature needs feature:value")?;
                ensure!(
                    matches!(
                        feature,
                        "su_compat"
                            | "kernel_umount"
                            | "sulog"
                            | "adb_root"
                            | "selinux_hide"
                            | "shell_su_adb_only"
                            | "boot_state_spoof"
                            | "susfs"
                            | "spoof_mask"
                            | "0"
                            | "1"
                            | "2"
                            | "3"
                            | "4"
                            | "6"
                            | "7"
                            | "8"
                            | "9"
                            | "10"
                    ),
                    "inherited feature {feature} is not implemented by this kernel; refusing incomplete conversion"
                );
                ensure!(value.parse::<u64>().is_ok(), "invalid forced feature value");
            }
        }
        let (key, value) = p
            .split_once('=')
            .context("kernel parameters must use key=value")?;
        ensure!(
            supported.iter().any(|s| s == key),
            "kernel module does not implement boot option {key}; use a compatible build, not a partial migration"
        );
        match key {
            "allow_shell" | "norc" | "bundled" | "preinit" => ensure!(
                matches!(value, "0" | "1" | "y" | "n" | "Y" | "N"),
                "invalid boolean boot option: {p}"
            ),
            "force_feature" => ensure!(
                !value.is_empty()
                    && value.len() <= 512
                    && value
                        .bytes()
                        .all(|b| b.is_ascii_alphanumeric() || b"_:,".contains(&b)),
                "invalid force_feature"
            ),
            "block_modules" => ensure!(
                value.len() <= 255
                    && !value.is_empty()
                    && value
                        .bytes()
                        .all(|b| b.is_ascii_alphanumeric() || b"_,".contains(&b)),
                "invalid block_modules"
            ),
            _ => bail!("unreviewed boot parameter: {key}"),
        }
    }
    Ok(())
}

/// Inspect and return existing parameters before changing any ramdisk entry.
pub fn inherited_config(cpio: &Cpio, origin: Origin) -> Result<Vec<String>> {
    let mut values = match origin {
        Origin::Stock => Vec::new(),
        Origin::KernelSu => load_config(cpio, "ksu_config")?,
        Origin::ClaudSu => load_config(cpio, CONFIG)?,
    };
    if cpio.exists("allow_shell") && !values.iter().any(|v| v.starts_with("allow_shell=")) {
        values.push("allow_shell=1".to_owned());
    }
    Ok(values)
}

/// Replace a root wrapper in-place without ever overwriting true init.real.
/// Validation is completed before mutation. Repeated upgrades are idempotent.
pub fn prepare(cpio: &mut Cpio, machine: u16) -> Result<Origin> {
    let origin = detect(cpio)?;
    if let Some(real) = cpio.entry_by_name("init.real") {
        validate_android_init(real.data().context("empty init.real")?, machine)?;
    } else if origin == Origin::Stock
        && let Some(init) = cpio.entry_by_name("init")
    {
        validate_android_init(init.data().context("empty stock init")?, machine)?;
    }
    if origin != Origin::Stock {
        // No backup is legitimate on system-as-root ramdisks only when the
        // existing /init is recognizably a root wrapper, not an unknown ELF.
        ensure!(
            is_root_wrapper(entry_data(cpio, "init")?),
            "module marker exists but /init is not a recognized root loader"
        );
        if !cpio.exists("init.real") {
            ensure!(
                cpio.exists("system/bin/init"),
                "root wrapper has no preserved Android init; provide the original stock image instead of guessing"
            );
        }
    }
    if origin == Origin::Stock && cpio.exists("init") {
        ensure!(
            !cpio.exists("init.real"),
            "stock image unexpectedly has init.real; refusing to overwrite it"
        );
        cpio.mv("init", "init.real")?;
    }
    // Legacy and new config/module/init are one transaction: the old loader
    // must not remain in init.real, and two modules must never load together.
    cpio.rm("kernelsu.ko", false);
    cpio.rm("ksu_config", false);
    cpio.rm("ksuinit", false);
    Ok(origin)
}

pub fn write_contract(cpio: &mut Cpio, fingerprint: &str) -> Result<()> {
    let text = format!(
        "{CONTRACT}\nsource={fingerprint}\nmodule=/{MODULE}\nconfig=/{CONFIG}\ndaemon=/data/adb/csud\n"
    );
    cpio.add(MANIFEST, CpioEntry::regular(0o644, Box::new(text)))
}

/// Final invariant check, run both before serialization and after repacking.
pub fn validate(cpio: &Cpio, fingerprint: &str, machine: u16) -> Result<()> {
    ensure!(
        detect(cpio)? == Origin::ClaudSu,
        "missing LumiSU module after patch"
    );
    ensure!(
        !cpio.exists("ksu_config") && !cpio.exists("ksuinit"),
        "legacy KernelSU boot entries remain"
    );
    let init = entry_data(cpio, "init")?;
    let elf = Elf::parse(init).context("invalid boot loader")?;
    ensure!(
        elf.header.e_machine == machine
            && !elf
                .program_headers
                .iter()
                .any(|p| p.p_type == goblin::elf::program_header::PT_INTERP),
        "boot loader must be a matching static ELF"
    );
    ensure!(is_root_wrapper(init), "boot /init is not a LumiSU wrapper");
    ensure!(
        init.windows(fingerprint.len())
            .any(|b| b == fingerprint.as_bytes()),
        "boot loader source mismatch"
    );
    if let Some(real) = cpio.entry_by_name("init.real") {
        let bytes = real.data().context("empty init.real")?;
        validate_android_init(bytes, machine)?;
        ensure!(
            bytes != init,
            "init and init.real are identical: recursion would occur"
        );
    }
    let manifest = std::str::from_utf8(entry_data(cpio, MANIFEST)?)?;
    ensure!(
        manifest.starts_with(CONTRACT) && manifest.contains(&format!("source={fingerprint}\n")),
        "boot contract mismatch"
    );
    Ok(())
}

pub fn remove(cpio: &mut Cpio, machine: u16) -> Result<()> {
    ensure!(detect(cpio)? == Origin::ClaudSu, "not a LumiSU image");
    if let Some(real) = cpio.entry_by_name("init.real") {
        validate_android_init(real.data().context("empty init.real")?, machine)?;
    }
    for name in [MODULE, CONFIG, MANIFEST, "allow_shell"] {
        cpio.rm(name, false);
    }
    if cpio.exists("init.real") {
        cpio.mv("init.real", "init")?;
    } else {
        cpio.add("init", CpioEntry::symlink(0o777, "system/bin/init"))?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    fn elf(machine: u16, suffix: &[u8]) -> Vec<u8> {
        let mut b = vec![0; 64];
        b[..7].copy_from_slice(b"\x7fELF\x02\x01\x01");
        b[16..18].copy_from_slice(&2u16.to_le_bytes());
        b[18..20].copy_from_slice(&machine.to_le_bytes());
        b[20..24].copy_from_slice(&1u32.to_le_bytes());
        b[52..54].copy_from_slice(&64u16.to_le_bytes());
        b.extend_from_slice(suffix);
        b
    }
    fn old_image() -> Cpio {
        let mut c = Cpio::new();
        c.add(
            "init",
            CpioEntry::regular(0o755, Box::new(elf(183, b"/init.real /kernelsu.ko"))),
        )
        .unwrap();
        c.add(
            "init.real",
            CpioEntry::regular(0o750, Box::new(elf(183, b"android first stage"))),
        )
        .unwrap();
        c.add(
            "kernelsu.ko",
            CpioEntry::regular(0o755, Box::new(vec![1, 2, 3])),
        )
        .unwrap();
        c.add(
            "ksu_config",
            CpioEntry::regular(0o644, Box::new(b"bundled=1".to_vec())),
        )
        .unwrap();
        c
    }
    #[test]
    fn original_migration_preserves_real_init() {
        let mut c = old_image();
        let real = entry_data(&c, "init.real").unwrap().to_vec();
        assert_eq!(detect(&c).unwrap(), Origin::KernelSu);
        assert_eq!(prepare(&mut c, 183).unwrap(), Origin::KernelSu);
        assert_eq!(entry_data(&c, "init.real").unwrap(), real);
        assert!(!c.exists("kernelsu.ko"));
        assert!(!c.exists("ksu_config"));
    }
    #[test]
    fn corrupted_nested_loader_rejected_before_changes() {
        let mut c = old_image();
        let init = entry_data(&c, "init").unwrap().to_vec();
        c.add("init.real", CpioEntry::regular(0o755, Box::new(init)))
            .unwrap();
        assert!(prepare(&mut c, 183).is_err());
        assert!(c.exists("kernelsu.ko"));
    }
    #[test]
    fn stock_preserves_executable_and_can_restore() {
        let mut c = Cpio::new();
        let real = elf(183, b"android init");
        c.add("init", CpioEntry::regular(0o750, Box::new(real.clone())))
            .unwrap();
        assert_eq!(prepare(&mut c, 183).unwrap(), Origin::Stock);
        assert_eq!(entry_data(&c, "init.real").unwrap(), real);
        c.add(MODULE, CpioEntry::regular(0o755, Box::new(vec![1])))
            .unwrap();
        remove(&mut c, 183).unwrap();
        assert_eq!(entry_data(&c, "init").unwrap(), real);
        assert!(!c.exists(CONFIG));
    }
    #[test]
    fn mixed_modules_rejected() {
        let mut c = old_image();
        c.add(MODULE, CpioEntry::regular(0o755, Box::new(vec![1])))
            .unwrap();
        assert!(prepare(&mut c, 183).is_err());
    }
    #[test]
    fn unknown_parameters_are_not_silently_dropped() {
        assert!(validate_parameters(&["susfs=1".into()], &["bundled".into()]).is_err());
        assert!(validate_parameters(&["bundled=1".into()], &["bundled".into()]).is_ok());
    }
    #[test]
    fn all_inherited_options_preserved_until_explicit_override() {
        let mut c = old_image();
        c.add(
            "ksu_config",
            CpioEntry::regular(
                0o644,
                Box::new(
                    b"norc=1 allow_shell=1 preinit=0 force_feature=su_compat:0 block_modules=test"
                        .to_vec(),
                ),
            ),
        )
        .unwrap();
        let p = inherited_config(&c, Origin::KernelSu).unwrap();
        assert_eq!(p.len(), 5);
        assert!(p.iter().any(|p| p == "force_feature=su_compat:0"));
    }
    #[test]
    fn symlink_loop_rejected() {
        assert!(validate_android_init(b"init.real", 183).is_err());
        assert!(validate_android_init(b"/init", 183).is_err());
    }
    #[test]
    fn wrong_architecture_rejected() {
        assert!(validate_android_init(&elf(62, b"init"), 183).is_err());
    }
    #[test]
    fn upgrade_does_not_replace_original_again() {
        let mut c = old_image();
        prepare(&mut c, 183).unwrap();
        let real = entry_data(&c, "init.real").unwrap().to_vec();
        c.add(
            "init",
            CpioEntry::regular(0o755, Box::new(elf(183, b"/init.real /claudsu.ko"))),
        )
        .unwrap();
        c.add(MODULE, CpioEntry::regular(0o755, Box::new(vec![1])))
            .unwrap();
        assert_eq!(prepare(&mut c, 183).unwrap(), Origin::ClaudSu);
        assert_eq!(entry_data(&c, "init.real").unwrap(), real);
    }
    #[test]
    fn magisk_rejected() {
        let mut c = old_image();
        c.add(
            ".backup/.magisk",
            CpioEntry::regular(0o600, Box::new(vec![1])),
        )
        .unwrap();
        assert!(prepare(&mut c, 183).is_err());
    }
    #[test]
    fn nul_config_rejected() {
        let mut c = old_image();
        c.add(
            "ksu_config",
            CpioEntry::regular(0o644, Box::new(b"bundled=1\0evil".to_vec())),
        )
        .unwrap();
        assert!(inherited_config(&c, Origin::KernelSu).is_err());
    }
}
