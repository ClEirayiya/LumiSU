//! Keybox installation for `tricky_store` and OhMyKeymint.
//!
//! A keybox is a private key plus the certificate chain that Google signed for
//! it. Verifying that chain is the whole point of the file, so the verification
//! runs where a real crypto stack already exists: the manager app parses the
//! XML with `CertificateFactory`, checks every certificate's validity window,
//! verifies each signature against its issuer and compares the leaf's public
//! key with the private key. Only a keybox that passes all of that reaches us.
//!
//! What is left here is the part that has to run as root: reading what is
//! currently installed, and putting a validated file where the keystore spoofer
//! of the moment expects it. Both readers take the same `<AndroidAttestation>`
//! document, so one validated file is written to every reader that is actually
//! installed — OhMyKeymint keeps its copy under `/data/misc/keystore/omk`, owned
//! by `keystore`, and a file it cannot read is a file it silently ignores.

use anyhow::{bail, Context, Result};
use std::fs;
use std::io::Write;
use std::os::unix::fs::{MetadataExt, PermissionsExt};
use std::path::Path;

/// One reader of the keybox. `dir` is the module's own directory; we only ever
/// write `keybox` inside it.
pub struct Backend {
    pub name: &'static str,
    pub dir: &'static str,
    pub keybox: &'static str,
}

pub const TRICKY: Backend = Backend {
    name: "tricky_store",
    dir: "/data/adb/tricky_store",
    keybox: "/data/adb/tricky_store/keybox.xml",
};

/// OhMyKeymint runs its keybox path as `keystore:keystore`, so the copy here has
/// to carry that ownership and label or the service will not read it.
pub const OMK: Backend = Backend {
    name: "omk",
    dir: "/data/misc/keystore/omk",
    keybox: "/data/misc/keystore/omk/keybox.xml",
};

/// Every reader we know how to write. `static`, not `const`, so [`existing`] can
/// hand out `&'static Backend` instead of borrowing a temporary.
pub static BACKENDS: [Backend; 2] = [TRICKY, OMK];

/// Every reader that is actually installed on this device.
pub fn existing() -> Vec<&'static Backend> {
    BACKENDS
        .iter()
        .filter(|backend| Path::new(backend.dir).is_dir())
        .collect()
}

#[derive(Debug, Default, PartialEq, Eq, Clone)]
pub struct Summary {
    pub keys: usize,
    pub algorithms: Vec<String>,
    pub bytes: u64,
}

impl Summary {
    pub fn describe(&self) -> String {
        if self.keys == 0 {
            return "no keybox installed".to_string();
        }
        let algorithms = if self.algorithms.is_empty() {
            "unknown algorithm".to_string()
        } else {
            self.algorithms.join(", ")
        };
        format!(
            "{} key(s), {}, {} bytes",
            self.keys,
            algorithms,
            self.bytes
        )
    }
}

/// Count the `<Key>` elements and collect their `algorithm` attributes. This is
/// deliberately not an XML parser: the file is machine generated, we only need
/// a summary, and a malformed file must not take the daemon down.
///
/// `<Keybox DeviceID="…">` also starts with `<Key`, so the character after the
/// name has to be checked — counting it as a key made every real keybox report
/// one key too many.
pub fn summarise(xml: &str) -> Summary {
    let mut summary = Summary {
        bytes: xml.len() as u64,
        ..Default::default()
    };
    for line in xml.lines() {
        let trimmed = line.trim_start();
        let Some(rest) = trimmed.strip_prefix("<Key") else {
            continue;
        };
        if !(rest.starts_with('>') || rest.starts_with(char::is_whitespace)) {
            continue;
        }
        summary.keys += 1;
        if let Some(rest) = trimmed.split_once("algorithm=\"").map(|(_, rest)| rest)
            && let Some((value, _)) = rest.split_once('"')
            && !value.is_empty()
            && !summary.algorithms.iter().any(|seen| seen == value)
        {
            summary.algorithms.push(value.to_string());
        }
    }
    summary
}

fn read(path: &str) -> Result<Summary> {
    match fs::read_to_string(path) {
        Ok(xml) => Ok(summarise(&xml)),
        Err(err) if err.kind() == std::io::ErrorKind::NotFound => Ok(Summary::default()),
        Err(err) => Err(err).with_context(|| format!("read {path}")),
    }
}

pub fn installed() -> Result<Summary> {
    read(TRICKY.keybox)
}

pub fn omk_installed() -> Result<Summary> {
    read(OMK.keybox)
}

/// Is `tricky_store` actually going to read this file on the next boot? The
/// daemon only starts when the module is enabled, and a keybox without the
/// daemon is decoration.
pub fn store_enabled() -> bool {
    Path::new("/data/adb/modules/tricky_store").is_dir()
        && !Path::new("/data/adb/modules/tricky_store/disable").exists()
}

/// OhMyKeymint ships as a keystore replacement rather than a module with a
/// `disable` flag, so the presence of its directory is the whole test.
pub fn omk_present() -> bool {
    Path::new(OMK.dir).is_dir()
}

/// Copy a validated keybox into every installed reader. `source` is removed
/// afterwards: it is a staging copy the manager made in its own cache, and
/// leaving keybox material lying around in a world-traversable directory is how
/// keyboxes leak.
pub fn install(source: &Path) -> Result<Vec<(&'static str, Summary)>> {
    let xml = fs::read_to_string(source).with_context(|| format!("read {}", source.display()))?;
    let summary = summarise(&xml);
    if summary.keys == 0 {
        bail!("{} does not contain any <Key> element", source.display());
    }
    let targets = existing();
    if targets.is_empty() {
        bail!(
            "neither {} nor {} exists: install Tricky Store or OhMyKeymint first",
            TRICKY.dir,
            OMK.dir
        );
    }

    let mut written = Vec::new();
    for backend in targets {
        write(backend, &xml)?;
        written.push((backend.name, summary.clone()));
    }
    let _ = fs::remove_file(source);
    Ok(written)
}

fn write(backend: &Backend, xml: &str) -> Result<()> {
    let target = Path::new(backend.keybox);
    let staged = target.with_extension("xml.staged");
    {
        let mut file =
            fs::File::create(&staged).with_context(|| format!("create {}", staged.display()))?;
        file.write_all(xml.as_bytes())?;
        file.sync_all()?;
    }
    fs::set_permissions(&staged, fs::Permissions::from_mode(0o600))
        .with_context(|| format!("chmod {}", staged.display()))?;

    if backend.name == OMK.name {
        // The service runs as `keystore`; a root-owned file here is invisible to it.
        let dir = fs::metadata(backend.dir).with_context(|| format!("stat {}", backend.dir))?;
        chown(&staged, dir.uid(), dir.gid())?;
        if let Ok(label) = crate::restorecon::lgetfilecon(backend.dir) {
            let _ = crate::restorecon::lsetfilecon(&staged, &label);
        }
    }

    fs::rename(&staged, backend.keybox)
        .with_context(|| format!("rename into {}", backend.keybox))?;
    Ok(())
}

fn chown(path: &Path, uid: u32, gid: u32) -> Result<()> {
    use std::ffi::CString;
    use std::os::unix::ffi::OsStrExt;
    let c_path = CString::new(path.as_os_str().as_bytes())
        .with_context(|| format!("path {} contains a NUL", path.display()))?;
    if unsafe { libc::chown(c_path.as_ptr(), uid, gid) } != 0 {
        return Err(std::io::Error::last_os_error())
            .with_context(|| format!("chown {} to {uid}:{gid}", path.display()));
    }
    Ok(())
}

/// Remove the keybox from every installed reader.
pub fn remove() -> Result<Vec<&'static str>> {
    let mut removed = Vec::new();
    for backend in existing() {
        match fs::remove_file(backend.keybox) {
            Ok(()) => removed.push(backend.name),
            Err(err) if err.kind() == std::io::ErrorKind::NotFound => {}
            Err(err) => {
                return Err(err).with_context(|| format!("remove {}", backend.keybox));
            }
        }
    }
    Ok(removed)
}

#[cfg(test)]
mod tests {
    use super::*;

    const SAMPLE: &str = r#"<?xml version="1.0"?>
<KeyBox>
  <DeviceID>1234567890</DeviceID>
  <Key algorithm="ecdsa">
    <PrivateKeyFormat>MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQg</PrivateKeyFormat>
    <CertificateFormat>-----BEGIN CERTIFICATE-----</CertificateFormat>
  </Key>
  <Key algorithm="ecdsa">
    <PrivateKeyFormat>MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQg</PrivateKeyFormat>
    <CertificateFormat>-----BEGIN CERTIFICATE-----</CertificateFormat>
  </Key>
</KeyBox>
"#;

    /// The shape Tricky Store and OhMyKeymint actually read.
    const ATTESTATION: &str = r#"<?xml version="1.0" encoding="UTF-8"?>
<AndroidAttestation>
    <NumberOfKeyboxes>1</NumberOfKeyboxes>
    <Keybox DeviceID="9307822e6c6f88cd2f1ab20c37afeb1">
        <Key algorithm="rsa">
            <PrivateKey format="pem">
                -----BEGIN RSA PRIVATE KEY-----
                MIIG5QIBAAKCAYEA0NrZ
                -----END RSA PRIVATE KEY-----
            </PrivateKey>
            <CertificateChain>
                <NumberOfCertificates>3</NumberOfCertificates>
                <Certificate format="pem">
                    -----BEGIN CERTIFICATE-----
                    MIIDazCCAlOgAwIBAgIU
                    -----END CERTIFICATE-----
                </Certificate>
            </CertificateChain>
        </Key>
    </Keybox>
</AndroidAttestation>
"#;

    #[test]
    fn counts_keys_and_dedupes_algorithms() {
        let summary = summarise(SAMPLE);
        assert_eq!(summary.keys, 2);
        assert_eq!(summary.algorithms, vec!["ecdsa".to_string()]);
        assert!(summary.describe().contains("2 key(s)"));
    }

    #[test]
    fn the_keybox_element_is_not_a_key() {
        let summary = summarise(ATTESTATION);
        assert_eq!(summary.keys, 1, "Keybox was counted as a key");
        assert_eq!(summary.algorithms, vec!["rsa".to_string()]);
    }

    #[test]
    fn an_empty_file_is_not_a_keybox() {
        let summary = summarise("<KeyBox></KeyBox>");
        assert_eq!(summary.keys, 0);
        assert_eq!(summary.describe(), "no keybox installed");
    }

    #[test]
    fn a_key_without_an_algorithm_still_counts() {
        let summary = summarise("<Key>\n</Key>");
        assert_eq!(summary.keys, 1);
        assert!(summary.algorithms.is_empty());
        assert!(summary.describe().contains("unknown algorithm"));
    }
}
