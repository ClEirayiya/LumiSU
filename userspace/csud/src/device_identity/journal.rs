//! Pure ownership bookkeeping shared by Android operations and host-side tests.
use std::collections::{BTreeMap, BTreeSet};

#[derive(Debug, Default)]
pub(super) struct PropertyJournal {
    pub originals: BTreeMap<String, Option<String>>,
    pub applied: BTreeMap<String, String>,
    pub pending: BTreeMap<String, String>,
}

impl PropertyJournal {
    pub fn keys(&self) -> BTreeSet<String> {
        self.applied
            .keys()
            .chain(self.pending.keys())
            .cloned()
            .collect()
    }

    pub fn owns(&self, key: &str, current: Option<&str>) -> bool {
        self.applied
            .get(key)
            .is_some_and(|value| current == Some(value.as_str()))
            || self
                .pending
                .get(key)
                .is_some_and(|value| current == Some(value.as_str()))
    }

    pub fn forget(&mut self, key: &str) {
        self.originals.remove(key);
        self.applied.remove(key);
        self.pending.remove(key);
    }

    // Resolve the previous intent before replacing it with another intent. A failed
    // second write must not lose ownership of the first write's visible value.
    pub fn reconcile(&mut self, mut read: impl FnMut(&str) -> Option<String>) {
        // Backups without a published intent never owned a property mutation.
        let owned = self.keys();
        self.originals.retain(|key, _| owned.contains(key));
        for key in owned {
            let current = read(&key);
            if !self.owns(&key, current.as_deref()) {
                self.forget(&key);
                continue;
            }
            if let Some(value) = self
                .pending
                .remove(&key)
                .filter(|value| current.as_ref() == Some(value))
            {
                self.applied.insert(key, value);
            }
        }
    }
}

pub(super) fn fdinfo_mount_id(text: &str) -> Option<u64> {
    text.lines().find_map(|line| {
        let (key, value) = line.split_once(':')?;
        if key == "mnt_id" {
            value.trim().parse().ok()
        } else {
            None
        }
    })
}

pub(super) fn hardware_labels(text: &str) -> Vec<&str> {
    text.lines()
        .filter_map(|line| {
            let (key, value) = line.split_once(':')?;
            (key.trim() == "Hardware").then(|| value.trim())
        })
        .collect()
}

pub(super) fn hardware_matches(text: &str, expected: &str) -> bool {
    let labels = hardware_labels(text);
    !labels.is_empty() && labels.iter().all(|value| *value == expected)
}

pub(super) fn cpu_mount_owned(
    source: Option<(u64, u64)>,
    saved_mount: Option<u64>,
    visible_source: (u64, u64),
    visible_mount: Option<u64>,
) -> bool {
    source == Some(visible_source)
        && visible_mount.is_some()
        && (saved_mount.is_none() || visible_mount == saved_mount)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn journal() -> PropertyJournal {
        PropertyJournal {
            originals: BTreeMap::from([("model".into(), Some("O".into()))]),
            applied: BTreeMap::from([("model".into(), "A".into())]),
            pending: BTreeMap::new(),
        }
    }

    #[test]
    fn interrupted_write_before_and_after_mutation_preserves_original() {
        for visible in ["A", "B"] {
            let mut state = journal();
            state.pending.insert("model".into(), "B".into());
            state.reconcile(|_| Some(visible.into()));
            assert!(state.owns("model", Some(visible)));
            assert_eq!(state.originals["model"].as_deref(), Some("O"));
            assert!(state.pending.is_empty());
        }
    }

    #[test]
    fn successive_interrupted_writes_keep_last_visible_value() {
        let mut state = journal();
        state.pending.insert("model".into(), "B".into());
        state.reconcile(|_| Some("B".into()));
        state.pending.insert("model".into(), "C".into());
        state.reconcile(|_| Some("B".into()));
        assert!(state.owns("model", Some("B")));
        assert_eq!(state.originals["model"].as_deref(), Some("O"));
    }

    #[test]
    fn third_party_change_or_delete_is_not_ours() {
        for visible in [Some("C"), None] {
            let mut state = journal();
            assert!(!state.owns("model", visible));
            state.reconcile(|_| visible.map(str::to_owned));
            assert!(state.keys().is_empty());
            assert!(state.originals.is_empty());
        }
    }

    #[test]
    fn originally_absent_and_empty_properties_stay_distinct() {
        for original in [None, Some(String::new())] {
            let mut state = journal();
            state.originals.insert("model".into(), original.clone());
            state.reconcile(|_| Some("A".into()));
            assert_eq!(state.originals["model"], original);
        }
    }

    #[test]
    fn backup_without_published_intent_does_not_capture_later_module_update() {
        let mut state = PropertyJournal::default();
        state.originals.insert("model".into(), Some("O".into()));
        state.reconcile(|_| Some("Third Party".into()));
        assert!(state.originals.is_empty());
    }

    #[test]
    fn completed_restore_before_journal_commit_is_idempotent() {
        let mut state = journal();
        state.reconcile(|_| Some("O".into()));
        assert!(state.keys().is_empty());
        assert!(!state.owns("model", Some("O")));
    }

    #[test]
    fn visible_mount_id_not_mountinfo_order_decides_ownership() {
        assert_eq!(
            fdinfo_mount_id("pos:\t0\nflags:\t0100000\nmnt_id:\t42\n"),
            Some(42)
        );
        assert_eq!(fdinfo_mount_id("pos:\t0\n"), None);
        assert!(cpu_mount_owned(Some((1, 2)), Some(42), (1, 2), Some(42)));
        assert!(!cpu_mount_owned(Some((1, 2)), Some(42), (1, 2), Some(41)));
        assert!(!cpu_mount_owned(Some((1, 2)), Some(42), (1, 3), Some(42)));
        assert!(cpu_mount_owned(Some((1, 2)), None, (1, 2), Some(42)));
        assert!(!cpu_mount_owned(None, None, (1, 2), Some(42)));
    }

    #[test]
    fn cpu_hardware_readback_checks_every_display_line() {
        assert!(hardware_matches(
            "processor: 0\nHardware\t: Label\n",
            "Label"
        ));
        assert!(!hardware_matches("processor: 0\n", "Label"));
        assert!(!hardware_matches(
            "Hardware: Label\nHardware: Other\n",
            "Label"
        ));
    }
}
