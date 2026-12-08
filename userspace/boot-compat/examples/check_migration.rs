//! Offline regression on a COPY of a real KernelSU cpio. No device interaction.
use android_bootimg::cpio::{Cpio, CpioEntry};
use anyhow::{Context, Result, ensure};
use claudsu_boot_compat::{Origin, detect, inherited_config, prepare, remove};

fn main() -> Result<()> {
    let input = std::env::args()
        .nth(1)
        .context("supply saved init_boot cpio file")?;
    let data = std::fs::read(input)?;
    let mut cpio = Cpio::load_from_data(&data)?;
    ensure!(
        detect(&cpio)? == Origin::KernelSu,
        "fixture must be KernelSU patched"
    );
    let original = cpio
        .entry_by_name("init.real")
        .and_then(CpioEntry::data)
        .context("no original init")?
        .to_vec();
    let wrapper = cpio
        .entry_by_name("init")
        .and_then(CpioEntry::data)
        .context("no old loader")?
        .to_vec();
    let config = inherited_config(&cpio, Origin::KernelSu)?;
    ensure!(
        original != wrapper,
        "fixture already has recursive init chain"
    );
    // Reproduce the OLD bug on an isolated in-memory object. This proves what
    // happens when only claudsu.ko is checked in an original KernelSU ramdisk.
    let mut broken = Cpio::load_from_data(&data)?;
    if !broken.exists("claudsu.ko") && broken.exists("init") {
        broken.mv("init", "init.real")?;
    }
    ensure!(
        broken.entry_by_name("init.real").and_then(CpioEntry::data) == Some(wrapper.as_slice()),
        "old bug not reproduced"
    );
    ensure!(
        prepare(&mut broken, 183).is_err(),
        "corrupted nested loader was not blocked"
    );
    ensure!(
        prepare(&mut cpio, 183)? == Origin::KernelSu,
        "migration source mismatch"
    );
    ensure!(
        cpio.entry_by_name("init.real").and_then(CpioEntry::data) == Some(original.as_slice()),
        "true Android init was overwritten"
    );
    ensure!(
        !cpio.exists("kernelsu.ko") && !cpio.exists("ksu_config"),
        "legacy boot components remain"
    );
    // Test serialization round trip and restore while retaining the actual init.
    cpio.add("claudsu.ko", CpioEntry::regular(0o755, Box::new(vec![1])))?;
    let mut output = Vec::new();
    cpio.dump(&mut output)?;
    let mut serialized = Cpio::load_from_data(&output)?;
    remove(&mut serialized, 183)?;
    ensure!(
        serialized.entry_by_name("init").and_then(CpioEntry::data) == Some(original.as_slice()),
        "restore did not recover Android init"
    );
    println!("OLD_BUG_REPRODUCED=true");
    println!(
        "MIGRATION_PRESERVES_REAL_INIT=true ({} bytes)",
        original.len()
    );
    println!("CONFIG_PRESERVED={config:?}");
    println!("CORRUPT_NESTED_WRAPPER_REJECTED=true");
    println!("RESTORE_RETURNS_TRUE_ANDROID_INIT=true");
    println!("PARTITION_WRITES=0; MODULE_LOADS=0; REBOOTS=0");
    Ok(())
}
