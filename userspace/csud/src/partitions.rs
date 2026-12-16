//! Partition fingerprints: what the disk looked like the last time we were the
//! ones who changed it.
//!
//! This is not a factory check. There is no vendor reference anywhere in it, and
//! that is deliberate: the phone is expected to run a boot image we patched, so
//! comparing against the image that shipped would report tampering after every
//! legitimate install. The baseline belongs to this daemon. It is captured when
//! the daemon is installed, and again by every write this daemon performs
//! itself, so our own flashing never looks like somebody else's.
//!
//! The identity of a partition is its AVB metadata: a `HASH` descriptor covers every
//! byte of the image, and a `HASHTREE` descriptor is the root of the dm-verity tree the
//! vendor built over it. Partitions without AVB metadata - the OPPO reserves, `md_sec`,
//! `protect1`, `oplusreserve2` - have no stable identity to compare, so they are
//! recorded and never compared. The old fingerprint (size plus the first and last
//! megabyte) did the opposite: it missed the middle of an image and it sampled
//! partitions the vendor rewrites on every boot, which is why every reboot reported a
//! mismatch on those four and blocked the restart.
//!
//! A `HASH` partition we wrote ourselves no longer matches the digest stored in its
//! vbmeta (we do not re-sign), so the recorded digest is recomputed from the bytes on
//! the disk. That keeps our own flash the normal state, which is the whole point.

use std::fs::{self, File};
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};

use anyhow::{Context, Result};

use crate::avb;

const BASELINE: &str = "/data/adb/csu/partitions.baseline";
const STATE: &str = "/data/adb/csu/partitions.state";
const BY_NAME: &str = "/dev/block/by-name";
const MAX_ENTRIES: usize = 160;
/// Bumped when the meaning of a line changes; an older file is discarded rather than
/// compared, because its digests cannot be compared with the new ones.
const FORMAT: &str = "v2";

/// Partitions that change while the phone is simply running.
///
/// `nvcfg` is rewritten by the radio on every boot, `userdata` gets a new
/// superblock on every mount, and `persist` is touched by sensors and
/// calibration. Recording them is fine - the file is the record of what we saw -
/// but comparing them would report tampering every single boot, and a warning
/// that is always on is a warning nobody reads.
const VOLATILE: &[&str] = &[
    "userdata", "metadata", "persist", "misc", "frp", "ssd", "devinfo", "keystore", "logfs",
    "expdb",
];

fn volatile(name: &str) -> bool {
    name.starts_with("nv") || VOLATILE.contains(&name)
}

/// One partition as the daemon remembers it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Entry {
    pub name: String,
    pub size: u64,
    /// `avb-hash`, `avb-hashtree`, `vbmeta`, or `none`.
    pub kind: String,
    pub digest: String,
}

impl Entry {
    fn line(&self) -> String {
        format!("{} {} {} {}", self.name, self.size, self.kind, self.digest)
    }

    /// Whether this entry is compared on every boot. Entries that are not are still
    /// part of the record and are marked `(volatile)` in the status output.
    fn watched(&self) -> bool {
        !volatile(&self.name) && self.kind != "none"
    }
}

fn fingerprint(path: &Path) -> Result<Entry> {
    let name = path
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .unwrap_or_default();
    let mut file = File::open(path).with_context(|| format!("open {}", path.display()))?;
    let size = file.seek(SeekFrom::End(0))?;
    let reference = avb::read_reference(&mut file, size, &name)?;
    let (kind, digest) = match reference {
        Some(reference) => {
            let kind = reference.kind.as_str().to_string();
            // A HASH partition we patched carries a digest that no longer describes the
            // bytes; recompute it so our own flash is the baseline, not a mismatch.
            let digest = match avb::content_digest(&mut file, size, &reference)? {
                Some(digest) => digest,
                None => reference.digest,
            };
            (kind, digest)
        }
        None => ("none".to_string(), "-".to_string()),
    };
    Ok(Entry {
        name,
        size,
        kind,
        digest,
    })
}

/// Every distinct partition behind `/dev/block/by-name`.
///
/// The directory has one entry per slot (`boot_a`, `boot_b`) and several
/// aliases can point at the same device node, so the real path is the identity
/// and the first name seen wins.
///
/// The cap is applied after the sort, never during the scan. It used to break out
/// of the loop at 96 entries, and on a 102-partition phone that silently dropped
/// exactly the six names the directory happened to list last - `boot_a`,
/// `vbmeta_a`, `vbmeta_system_a` and `vbmeta_vendor_a` among them. The active
/// slot is the one worth watching, and it was the one missing.
pub fn current() -> Result<Vec<Entry>> {
    let mut seen: Vec<PathBuf> = Vec::new();
    let mut entries: Vec<Entry> = Vec::new();
    let dir = fs::read_dir(BY_NAME).with_context(|| format!("read {BY_NAME}"))?;
    for item in dir {
        let item = item?;
        let path = item.path();
        let real = fs::canonicalize(&path).unwrap_or_else(|_| path.clone());
        if seen.contains(&real) {
            continue;
        }
        seen.push(real);
        match fingerprint(&path) {
            Ok(entry) => entries.push(entry),
            Err(e) => log::warn!("partitions: {} unreadable: {e}", path.display()),
        }
    }
    entries.sort_by(|a, b| a.name.cmp(&b.name));
    if entries.len() > MAX_ENTRIES {
        log::warn!(
            "partitions: {} partitions found, recording the first {MAX_ENTRIES}",
            entries.len()
        );
        entries.truncate(MAX_ENTRIES);
    }
    Ok(entries)
}

fn render(entries: &[Entry]) -> String {
    let mut out = format!("# claudsu partition fingerprints {FORMAT}\n# name size kind digest\n");
    for entry in entries {
        out.push_str(&entry.line());
        out.push('\n');
    }
    out
}

fn parse(text: &str) -> Vec<Entry> {
    let mut entries: Vec<Entry> = Vec::new();
    for line in text.lines().map(str::trim) {
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let mut parts = line.split_whitespace();
        let (Some(name), Some(size), Some(kind), Some(digest), None) = (
            parts.next(),
            parts.next(),
            parts.next(),
            parts.next(),
            parts.next(),
        ) else {
            // An older three-field line: its digest is not comparable with this format.
            return Vec::new();
        };
        let Ok(size) = size.parse() else {
            return Vec::new();
        };
        entries.push(Entry {
            name: name.to_string(),
            size,
            kind: kind.to_string(),
            digest: digest.to_string(),
        });
    }
    entries
}

pub fn load_baseline() -> Vec<Entry> {
    fs::read_to_string(BASELINE)
        .map(|t| parse(&t))
        .unwrap_or_default()
}

fn write_atomic(path: &str, text: &str) -> Result<()> {
    if let Some(parent) = Path::new(path).parent() {
        fs::create_dir_all(parent)?;
    }
    let staged = format!("{path}.staged");
    let mut file = File::create(&staged)?;
    file.write_all(text.as_bytes())?;
    file.sync_all()?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        fs::set_permissions(&staged, fs::Permissions::from_mode(0o600))?;
    }
    fs::rename(&staged, path)?;
    Ok(())
}

/// Capture what is on the disk now. Called by `install` and by every write this
/// daemon makes, which is why a fresh flash of our own never reports tampering.
pub fn baseline() -> Result<usize> {
    let entries = current()?;
    write_atomic(BASELINE, &render(&entries))?;
    write_state(true, &[])?;
    log::info!("partitions: {} fingerprint(s) recorded", entries.len());
    Ok(entries.len())
}

/// Compare the disk against the baseline. An empty baseline is not a match: it
/// means nobody ever told us what "normal" is, and the caller prints that
/// differently from a real mismatch.
pub fn verify() -> Result<Vec<String>> {
    let base = load_baseline();
    if base.is_empty() {
        return Ok(vec!["no baseline recorded yet".to_string()]);
    }
    let now = current()?;
    let mut out = Vec::new();
    for old in &base {
        if !old.watched() {
            continue;
        }
        match now.iter().find(|e| e.name == old.name) {
            None => out.push(format!("{}: missing", old.name)),
            Some(entry) if entry.size != old.size => {
                out.push(format!("{}: size {} -> {}", old.name, old.size, entry.size))
            }
            Some(entry) if entry.digest != old.digest => {
                out.push(format!("{}: contents changed", old.name))
            }
            Some(_) => {}
        }
    }
    for entry in &now {
        if !entry.watched() {
            continue;
        }
        if !base.iter().any(|e| e.name == entry.name) {
            out.push(format!("{}: new partition", entry.name));
        }
    }
    Ok(out)
}

pub fn write_state(ok: bool, mismatches: &[String]) -> Result<()> {
    let mut text = String::new();
    text.push_str(if ok { "ok\n" } else { "mismatch\n" });
    for line in mismatches {
        text.push_str(line);
        text.push('\n');
    }
    write_atomic(STATE, &text)
}

/// True when the last verification found a partition that does not match the
/// baseline. Anything that would reboot the phone asks this first.
pub fn is_mismatch() -> bool {
    match fs::read_to_string(STATE) {
        Ok(text) => text.lines().next().map(str::trim) == Some("mismatch"),
        Err(_) => false,
    }
}

pub fn mismatch_lines() -> Vec<String> {
    fs::read_to_string(STATE)
        .map(|t| t.lines().skip(1).map(str::to_string).collect())
        .unwrap_or_default()
}

/// The boot hook: verify, remember the answer, and say it once in the log.
pub fn verify_at_boot() {
    if load_baseline().is_empty() {
        log::info!("partitions: no baseline yet; nothing to compare");
        return;
    }
    match verify() {
        Ok(found) => {
            let ok = found.is_empty();
            if let Err(e) = write_state(ok, &found) {
                log::warn!("partitions: could not record state: {e}");
                return;
            }
            if ok {
                log::info!("partitions: all fingerprints match");
            } else {
                log::warn!(
                    "partitions: {} fingerprint(s) differ from the baseline",
                    found.len()
                );
                for line in &found {
                    log::warn!("partitions:   {line}");
                }
            }
        }
        Err(e) => log::warn!("partitions: verification failed: {e}"),
    }
}

/// Re-check one partition against the baseline.
///
/// This is what runs right after the gate refused a command: the refusal stops the
/// command we saw, but the bytes may already be on the disk. `Some(line)` means they
/// are, and the caller turns that into a mismatch the manager will show.
pub fn check_named(name: &str) -> Result<Option<String>> {
    let base = load_baseline();
    let Some(old) = base.iter().find(|entry| entry.name == name) else {
        return Ok(None);
    };
    if !old.watched() {
        return Ok(None);
    }
    let path = Path::new(BY_NAME).join(name);
    let now = fingerprint(&path)?;
    if now.size != old.size {
        return Ok(Some(format!("{name}: size {} -> {}", old.size, now.size)));
    }
    if now.digest != old.digest {
        return Ok(Some(format!("{name}: contents changed")));
    }
    Ok(None)
}

pub fn forget() -> Result<()> {
    let _ = fs::remove_file(BASELINE);
    let _ = fs::remove_file(STATE);
    Ok(())
}

pub fn print_status() {
    println!(
        "baseline: {}",
        if load_baseline().is_empty() {
            "none"
        } else {
            BASELINE
        }
    );
    println!("state: {}", if is_mismatch() { "mismatch" } else { "ok" });
    let lines = mismatch_lines();
    if !lines.is_empty() {
        println!("mismatches: {}", lines.len());
        for line in lines {
            println!("  {line}");
        }
    }
    match current() {
        Ok(entries) => {
            let unwatched = entries.iter().filter(|e| !e.watched()).count();
            println!("partitions: {}", entries.len());
            println!("watched: {}", entries.len().saturating_sub(unwatched));
            println!("volatile: {unwatched} (recorded, never compared)");
            for entry in entries {
                let mark = if entry.watched() { "" } else { " (volatile)" };
                println!("  {} {} {}{mark}", entry.name, entry.size, entry.digest);
            }
        }
        Err(e) => println!("partitions: unreadable ({e})"),
    }
}

pub fn print_verify() -> Result<bool> {
    let found = verify()?;
    if found.is_empty() {
        println!("ok: every fingerprint matches the baseline");
        write_state(true, &[])?;
        return Ok(true);
    }
    println!("mismatch: {} fingerprint(s) differ", found.len());
    for line in &found {
        println!("  {line}");
    }
    write_state(false, &found)?;
    Ok(false)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entry(name: &str, kind: &str, digest: &str) -> Entry {
        Entry {
            name: name.into(),
            size: 8_388_608,
            kind: kind.into(),
            digest: digest.into(),
        }
    }

    #[test]
    fn a_line_survives_a_round_trip() {
        let entries = vec![entry("init_boot_a", "avb-hash", &"ab".repeat(32))];
        assert_eq!(parse(&render(&entries)), entries);
    }

    #[test]
    fn comments_and_blank_lines_are_not_entries() {
        let text = "# header\n\ninit_boot_a 8388608 avb-hash abcd\n";
        let entries = parse(text);
        assert_eq!(entries.len(), 1);
        assert_eq!(entries[0].name, "init_boot_a");
        assert_eq!(entries[0].kind, "avb-hash");
    }

    #[test]
    fn an_old_three_field_baseline_is_discarded() {
        assert!(parse("init_boot_a 8388608 abcd\n").is_empty());
    }

    #[test]
    fn what_the_system_rewrites_is_recorded_but_not_compared() {
        assert!(!entry("nvcfg", "none", "-").watched());
        assert!(!entry("nvdata", "none", "-").watched());
        assert!(!entry("userdata", "avb-hashtree", "00").watched());
        assert!(!entry("persist", "none", "-").watched());
        assert!(!entry("md_sec", "none", "-").watched());
        assert!(!entry("oplusreserve2", "none", "-").watched());
        assert!(!entry("protect1", "none", "-").watched());
        assert!(entry("boot_a", "avb-hash", "00").watched());
        assert!(entry("init_boot_a", "avb-hash", "00").watched());
        assert!(entry("vbmeta_system_b", "vbmeta", "00").watched());
        assert!(entry("super", "avb-hashtree", "00").watched());
    }
}
