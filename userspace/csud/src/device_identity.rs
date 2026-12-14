//! Explicit, reversible device identity overrides. No ABI, core count or frequency changes.
use anyhow::{Result, bail, ensure};
use std::collections::BTreeMap;
use std::fmt::Write as _;

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Profile {
    pub enabled: bool,
    pub fingerprint: String,
    pub brand: String,
    pub manufacturer: String,
    pub model: String,
    pub device: String,
    pub product: String,
    pub cpu_hardware: String,
    pub soc_manufacturer: String,
    pub soc_model: String,
    pub cpuinfo_enabled: bool,
}

impl Profile {
    /// Check field bounds and syntax.
    /// # Errors
    /// Returns an error for control characters, oversized fields or invalid fingerprints.
    pub fn validate(&self) -> Result<()> {
        for (key, value) in self.fields() {
            let limit = if key == "fingerprint" { 240 } else { 90 };
            ensure!(value.len() <= limit, "{key} exceeds {limit} UTF-8 bytes");
            ensure!(
                !value
                    .chars()
                    .any(|c| c.is_control() || matches!(c, '\u{2028}' | '\u{2029}')),
                "{key} contains control characters"
            );
            ensure!(
                value.trim() == value,
                "{key} has leading or trailing whitespace"
            );
        }
        if !self.fingerprint.is_empty() {
            let parts: Vec<_> = self.fingerprint.split(':').collect();
            ensure!(
                parts.len() == 3,
                "fingerprint must be brand/product/device:release/id/incremental:type/tags"
            );
            ensure!(
                parts[0].split('/').count() == 3
                    && parts[1].split('/').count() == 3
                    && parts[2].split('/').count() == 2,
                "fingerprint must be brand/product/device:release/id/incremental:type/tags"
            );
            ensure!(
                parts.iter().all(|p| p
                    .split('/')
                    .all(|s| !s.is_empty() && !s.chars().any(char::is_whitespace))),
                "fingerprint contains an empty or whitespace segment"
            );
        }
        ensure!(
            !self.cpuinfo_enabled || !self.cpu_hardware.is_empty(),
            "cpuinfo requires a CPU Hardware label"
        );
        Ok(())
    }

    #[must_use]
    pub fn fields(&self) -> [(&'static str, &str); 9] {
        [
            ("fingerprint", &self.fingerprint),
            ("brand", &self.brand),
            ("manufacturer", &self.manufacturer),
            ("model", &self.model),
            ("device", &self.device),
            ("product", &self.product),
            ("cpu_hardware", &self.cpu_hardware),
            ("soc_manufacturer", &self.soc_manufacturer),
            ("soc_model", &self.soc_model),
        ]
    }

    /// Parse a saved profile without silently accepting unknown or repeated keys.
    /// # Errors
    /// Returns an error for malformed entries or invalid field values.
    pub fn parse(text: &str) -> Result<Self> {
        ensure!(text.len() <= 16384, "identity profile is too large");
        let mut profile = Self::default();
        let mut seen = std::collections::BTreeSet::new();
        for line in text
            .lines()
            .filter(|line| !line.is_empty() && !line.starts_with('#'))
        {
            let (key, value) = line
                .split_once('=')
                .ok_or_else(|| anyhow::anyhow!("invalid identity entry"))?;
            ensure!(seen.insert(key), "duplicate identity key: {key}");
            match key {
                "enabled" => profile.enabled = parse_bool(value)?,
                "cpuinfo_enabled" => profile.cpuinfo_enabled = parse_bool(value)?,
                "fingerprint" => profile.fingerprint = value.into(),
                "brand" => profile.brand = value.into(),
                "manufacturer" => profile.manufacturer = value.into(),
                "model" => profile.model = value.into(),
                "device" => profile.device = value.into(),
                "product" => profile.product = value.into(),
                "cpu_hardware" => profile.cpu_hardware = value.into(),
                "soc_manufacturer" => profile.soc_manufacturer = value.into(),
                "soc_model" => profile.soc_model = value.into(),
                _ => bail!("unknown identity field: {key}"),
            }
        }
        profile.validate()?;
        Ok(profile)
    }

    #[must_use]
    pub fn encode(&self) -> String {
        let mut text = format!(
            "enabled={}\ncpuinfo_enabled={}\n",
            u8::from(self.enabled),
            u8::from(self.cpuinfo_enabled)
        );
        for (key, value) in self.fields() {
            let _ = writeln!(text, "{key}={value}");
        }
        text
    }

    #[must_use]
    pub fn properties(&self) -> BTreeMap<String, String> {
        let mut values = BTreeMap::new();
        if !self.enabled {
            return values;
        }
        for partition in [
            "",
            "system.",
            "vendor.",
            "product.",
            "odm.",
            "system_ext.",
            "bootimage.",
        ] {
            if !self.fingerprint.is_empty() {
                values.insert(
                    format!("ro.{partition}build.fingerprint"),
                    self.fingerprint.clone(),
                );
            }
        }
        for partition in ["", "system.", "vendor.", "product.", "odm.", "system_ext."] {
            for (key, value) in [
                ("brand", &self.brand),
                ("manufacturer", &self.manufacturer),
                ("model", &self.model),
                ("device", &self.device),
                ("name", &self.product),
            ] {
                if !value.is_empty() {
                    values.insert(format!("ro.product.{partition}{key}"), value.clone());
                }
            }
        }
        // ro.hardware selects HAL implementations; never rewrite it to a cosmetic CPU name.
        for (key, value) in [
            ("ro.soc.manufacturer", &self.soc_manufacturer),
            ("ro.soc.model", &self.soc_model),
        ] {
            if !value.is_empty() {
                values.insert(key.into(), value.clone());
            }
        }
        values
    }
}

fn parse_bool(value: &str) -> Result<bool> {
    match value {
        "1" => Ok(true),
        "0" => Ok(false),
        _ => bail!("boolean must be 0 or 1"),
    }
}

/// Preserve topology, features, implementer, part, clock and every non-display line.
fn cpuinfo_with_hardware(original: &str, hardware: &str) -> String {
    let mut found = false;
    let mut text = String::new();
    for line in original.lines() {
        if line
            .split_once(':')
            .is_some_and(|(key, _)| key.trim() == "Hardware")
        {
            let _ = writeln!(text, "Hardware\t: {hardware}");
            found = true;
        } else {
            text.push_str(line);
            text.push('\n');
        }
    }
    if !found {
        let _ = writeln!(text, "Hardware\t: {hardware}");
    }
    text
}

#[path = "device_identity/journal.rs"]
mod journal;

#[cfg(target_os = "android")]
#[path = "device_identity/android.rs"]
mod android;
#[cfg(target_os = "android")]
pub use android::{apply_at_boot, disable, set, status};

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn profile_round_trip_and_unknown_keys() {
        let p = Profile {
            enabled: true,
            model: "Test Model".into(),
            fingerprint: "brand/product/device:17/ID/42:user/release-keys".into(),
            ..Profile::default()
        };
        assert_eq!(Profile::parse(&p.encode()).unwrap(), p);
        assert!(Profile::parse("enabled=1\nenabled=0\n").is_err());
        assert!(Profile::parse("ro.debuggable=0\n").is_err());
    }
    #[test]
    fn controls_overlong_and_bad_fingerprints_are_rejected() {
        for value in ["a\nb", "a\rb", "a\0b", " a", "a "] {
            assert!(
                Profile {
                    model: value.into(),
                    ..Profile::default()
                }
                .validate()
                .is_err()
            );
        }
        for value in [
            "brand/device:17/ID/42:user/tags",
            "a//c:1/2/3:user/tags",
            "a/b/c:1/2/3:user/a b",
        ] {
            assert!(
                Profile {
                    fingerprint: value.into(),
                    ..Profile::default()
                }
                .validate()
                .is_err()
            );
        }
        assert!(
            Profile {
                model: "界".repeat(31),
                ..Profile::default()
            }
            .validate()
            .is_err()
        );
    }
    #[test]
    fn cpu_only_changes_display_identity() {
        let p = Profile {
            enabled: true,
            cpu_hardware: "CPU Label".into(),
            ..Profile::default()
        };
        let values = p.properties();
        assert!(values.is_empty());
        assert!(!values.contains_key("ro.hardware"));
        assert!(!values.contains_key("ro.product.cpu.abi"));
        let original =
            "processor\t: 0\nFeatures\t: fp asimd\nHardware\t: Original\nCPU part\t: 0xd05\n";
        assert_eq!(
            cpuinfo_with_hardware(original, "CPU Label"),
            "processor\t: 0\nFeatures\t: fp asimd\nHardware\t: CPU Label\nCPU part\t: 0xd05\n"
        );
    }
    #[test]
    fn empty_or_disabled_fields_never_invent_properties() {
        assert!(Profile::default().properties().is_empty());
        assert!(
            Profile {
                model: "Test".into(),
                ..Profile::default()
            }
            .properties()
            .is_empty()
        );
        assert_eq!(
            cpuinfo_with_hardware("processor: 0\n", "Label"),
            "processor: 0\nHardware\t: Label\n"
        );
        assert!(
            Profile {
                cpuinfo_enabled: true,
                ..Profile::default()
            }
            .validate()
            .is_err()
        );
    }
}
