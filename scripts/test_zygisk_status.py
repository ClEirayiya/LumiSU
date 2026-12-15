#!/usr/bin/env python3
"""Check the read-only runtime-status contract without loading an engine or device."""
from pathlib import Path
import os
import re
import subprocess
import tempfile
import textwrap
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "userspace/csud/src/builtin_zygisk.rs"


def rust_function(source, name):
    start = source.index("fn " + name + "(")
    body = source.index("{", start)
    depth = 1
    end = body + 1
    while depth:
        depth += (source[end] == "{") - (source[end] == "}")
        end += 1
    return source[start:end]


class RuntimeStatusTests(unittest.TestCase):
    def test_reader_and_writer_agree(self):
        source = SOURCE.read_text(encoding="utf-8")
        filename = re.search(r'const RUNTIME_STATUS_FILE: &str = "([^"]+)";', source)
        self.assertIsNotNone(filename)
        endpoint = rust_function(source, "serve_one")
        self.assertNotIn("truncate(MAX_DETAIL)", endpoint)
        self.assertNotIn(".min(MAX_DETAIL)", endpoint)
        self.assertIn("write_diagnostics_reply(&mut stream, text.as_bytes())", endpoint)
        self.assertEqual(filename.group(1), "runtime_status")
        patch = (ROOT / "third_party/builtzygisk/claudsu.patch").read_text(encoding="utf-8")
        self.assertIn('+    prop_path_ = zygiskd::GetTmpPath() + "/runtime_status";', patch)
        for name in ("runtime", "serve_one"):
            with self.subTest(endpoint=name):
                function = rust_function(source, name)
                self.assertIn("read_runtime_status(Path::new(RUNTIME_DIR))", function)
                self.assertNotIn('join("module.prop")', function)

    def test_plt_diagnostics_uses_bounded_canonical_input(self):
        source = SOURCE.read_text(encoding="utf-8")
        reader = rust_function(source, "diagnostic_plt_line")
        report = rust_function(source, "diagnostics")
        self.assertIn('read_limited(&runtime_dir.join("config.prop"), 64)', reader)
        self.assertNotIn("read_to_string", reader)
        self.assertIn("lines.push(diagnostic_plt_line(Path::new(RUNTIME_DIR)))", report)
        self.assertNotIn('join("config.prop")', report)

    def test_production_readers_on_local_fixtures(self):
        source = SOURCE.read_text(encoding="utf-8")
        constant = re.search(r'^const RUNTIME_STATUS_FILE:.*;$', source, re.MULTILINE).group(0)
        protocol = (ROOT / "userspace/csud/src/builtin_zygisk_protocol.rs").read_text(encoding="utf-8")
        for name in ("MAX_DETAIL", "PROTOCOL_VERSION", "RESPONSE_SIZE", "STATUS_OK", "STATUS_UNAVAILABLE"):
            constant += "\n" + re.search(r"^pub const " + name + r":.*;$", protocol, re.MULTILINE).group(0)
        functions = "\n\n".join(rust_function(source, n) for n in ("read_limited", "read_runtime_status", "diagnostic_plt_line", "write_diagnostics_reply"))
        functions += "\n\n" + rust_function(protocol, "detail_header")
        prelude = """
            use anyhow::{ensure, Result};
            use std::fs::OpenOptions;
            use std::io::{Read, Write};
            use std::os::unix::fs::{MetadataExt, OpenOptionsExt};
            use std::path::Path;
        """
        tests = r'''
#[cfg(test)]
mod tests {
    use super::*;
    use std::fs::{self, Permissions};
    use std::os::unix::fs::{symlink, PermissionsExt};
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU64, Ordering};
    static NEXT: AtomicU64 = AtomicU64::new(0);
    struct Fixture(PathBuf);
    impl Fixture {
        fn new() -> Self {
            assert_eq!(unsafe { libc::geteuid() }, 0, "root-owned fixtures require WSL root");
            let path = std::env::temp_dir().join(format!("csu-status-test-{}-{}", std::process::id(), NEXT.fetch_add(1, Ordering::Relaxed)));
            fs::create_dir(&path).unwrap();
            Self(path)
        }
        fn put(&self, name: &str, bytes: &[u8]) {
            let path = self.0.join(name);
            fs::write(&path, bytes).unwrap();
            fs::set_permissions(&path, Permissions::from_mode(0o644)).unwrap();
        }
    }
    impl Drop for Fixture {
        fn drop(&mut self) { let _ = fs::remove_dir_all(&self.0); }
    }
    #[test]
    fn current_status_wins_over_old_descriptor() {
        let f = Fixture::new();
        f.put("module.prop", b"name=old descriptor\nmonitor_status=stale\n");
        let expected = b"monitor_status=tracing\nzygote_64_status=injected\ndaemon_64_status=running\nmodules_list=fixture\n";
        f.put("runtime_status", expected);
        assert_eq!(read_runtime_status(&f.0).unwrap(), expected);
    }
    #[test]
    fn descriptor_alone_is_not_runtime_evidence() {
        let f = Fixture::new();
        f.put("module.prop", b"monitor_status=tracing\n");
        assert!(read_runtime_status(&f.0).is_err());
    }
    #[test]
    fn missing_file_is_an_error() {
        let f = Fixture::new();
        assert!(read_runtime_status(&f.0).is_err());
    }
    #[test]
    fn empty_file_stays_empty() {
        let f = Fixture::new();
        f.put("runtime_status", b"");
        assert!(read_runtime_status(&f.0).unwrap().is_empty());
    }
    #[test]
    fn maximum_size_is_accepted() {
        let f = Fixture::new();
        f.put("runtime_status", &vec![b'a'; MAX_DETAIL]);
        assert_eq!(read_runtime_status(&f.0).unwrap().len(), MAX_DETAIL);
    }
    #[test]
    fn oversized_file_is_rejected_not_truncated() {
        let f = Fixture::new();
        f.put("runtime_status", &vec![b'a'; MAX_DETAIL + 1]);
        assert!(read_runtime_status(&f.0).is_err());
    }
    #[test]
    fn symlink_is_rejected() {
        let f = Fixture::new();
        f.put("other", b"status");
        symlink(f.0.join("other"), f.0.join("runtime_status")).unwrap();
        assert!(read_runtime_status(&f.0).is_err());
    }
    #[test]
    fn writable_or_non_regular_file_is_rejected() {
        let f = Fixture::new();
        f.put("runtime_status", b"status");
        fs::set_permissions(f.0.join("runtime_status"), Permissions::from_mode(0o666)).unwrap();
        assert!(read_runtime_status(&f.0).is_err());
        fs::remove_file(f.0.join("runtime_status")).unwrap();
        fs::create_dir(f.0.join("runtime_status")).unwrap();
        assert!(read_runtime_status(&f.0).is_err());
    }
    #[test]
    fn plt_diagnostic_accepts_only_normalized_known_values() {
        let f = Fixture::new();
        for engine in ["bytehook", "lsplt"] {
            for ending in ["", "\n", "\r\n"] {
                f.put("config.prop", format!("plt_engine={engine}{ending}").as_bytes());
                assert_eq!(diagnostic_plt_line(&f.0), format!("plt_engine={engine}"));
            }
        }
    }
    #[test]
    fn plt_diagnostic_missing_file_is_unavailable() {
        let f = Fixture::new();
        assert_eq!(diagnostic_plt_line(&f.0), "plt_engine_error=unavailable");
    }
    #[test]
    fn plt_diagnostic_rejects_unknown_empty_or_multiline_content() {
        let f = Fixture::new();
        for text in ["", "plt_engine=unknown", "extra=field", "plt_engine=bytehook\nextra=field\n"] {
            f.put("config.prop", text.as_bytes());
            assert_eq!(diagnostic_plt_line(&f.0), "plt_engine_error=unavailable");
        }
    }
    #[test]
    fn plt_diagnostic_rejects_invalid_utf8() {
        let f = Fixture::new();
        f.put("config.prop", &[0xff, 0xfe]);
        assert_eq!(diagnostic_plt_line(&f.0), "plt_engine_error=unavailable");
    }
    #[test]
    fn plt_diagnostic_rejects_oversized_input() {
        let f = Fixture::new();
        f.put("config.prop", &[b'a'; 65]);
        assert_eq!(diagnostic_plt_line(&f.0), "plt_engine_error=unavailable");
    }
    #[test]
    fn plt_diagnostic_does_not_follow_symlinks() {
        let f = Fixture::new();
        f.put("other", b"plt_engine=bytehook\n");
        symlink(f.0.join("other"), f.0.join("config.prop")).unwrap();
        assert_eq!(diagnostic_plt_line(&f.0), "plt_engine_error=unavailable");
    }
    #[test]
    fn plt_diagnostic_rejects_writable_or_non_regular_input() {
        let f = Fixture::new();
        f.put("config.prop", b"plt_engine=lsplt\n");
        fs::set_permissions(f.0.join("config.prop"), Permissions::from_mode(0o666)).unwrap();
        assert_eq!(diagnostic_plt_line(&f.0), "plt_engine_error=unavailable");
        fs::remove_file(f.0.join("config.prop")).unwrap();
        fs::create_dir(f.0.join("config.prop")).unwrap();
        assert_eq!(diagnostic_plt_line(&f.0), "plt_engine_error=unavailable");
    }
    #[test]
    fn diagnostics_reply_preserves_complete_snapshot() {
        let body = b"installed=first second\nboot_locked=1\n";
        let mut wire = Vec::new();
        write_diagnostics_reply(&mut wire, body).unwrap();
        assert_eq!(&wire[..RESPONSE_SIZE], &detail_header(STATUS_OK, body.len()));
        assert_eq!(&wire[RESPONSE_SIZE..], body);
    }
    #[test]
    fn diagnostics_reply_accepts_exact_byte_limit() {
        let body = vec![b'a'; MAX_DETAIL];
        let mut wire = Vec::new();
        write_diagnostics_reply(&mut wire, &body).unwrap();
        assert_eq!(&wire[..RESPONSE_SIZE], &detail_header(STATUS_OK, MAX_DETAIL));
        assert_eq!(&wire[RESPONSE_SIZE..], &body);
    }
    #[test]
    fn diagnostics_reply_rejects_ascii_overflow_without_a_prefix() {
        let body = vec![b'a'; MAX_DETAIL + 1];
        let mut wire = Vec::new();
        write_diagnostics_reply(&mut wire, &body).unwrap();
        assert_eq!(wire, detail_header(STATUS_UNAVAILABLE, 0));
    }
    #[test]
    fn diagnostics_reply_rejects_multibyte_overflow_without_splitting_utf8() {
        let body = format!("{}é", "a".repeat(MAX_DETAIL - 1));
        let mut wire = Vec::new();
        write_diagnostics_reply(&mut wire, body.as_bytes()).unwrap();
        assert_eq!(wire, detail_header(STATUS_UNAVAILABLE, 0));
    }
}
'''
        with tempfile.TemporaryDirectory(prefix="csu-status-harness-") as tmp:
            path = Path(tmp)
            (path / "src").mkdir()
            (path / "Cargo.toml").write_text(
                '[package]\nname="csu-status-harness"\nversion="0.0.0"\nedition="2024"\n'
                '[lib]\ndoctest=false\n[dependencies]\nanyhow="1"\nlibc="0.2"\n', encoding="utf-8")
            (path / "src/lib.rs").write_text(textwrap.dedent(prelude) + constant + "\n" + functions + tests, encoding="utf-8")
            subprocess.run(["cargo", "test", "--offline", "--quiet", "--lib"], cwd=path, check=True, timeout=120)
            if os.environ.get("CSU_TEST_ANDROID_CHECK") == "1":
                for action in ("check", "clippy"):
                    command = ["cargo", "ndk", "-t", "arm64-v8a", action, "--offline", "--tests"]
                    if action == "clippy":
                        command += ["--", "-D", "warnings"]
                    subprocess.run(command, cwd=path, check=True, timeout=180)


    def test_production_scanners_on_local_fixtures(self):
        source = SOURCE.read_text(encoding="utf-8")
        report = rust_function(source, "diagnostics")
        inventory = report.split("let providers =", 1)[1].split("let engine_files =", 1)[0]
        self.assertNotIn("unwrap_or_default", inventory)
        self.assertIn('diagnostic_inventory_line("providers", providers)', report)
        self.assertIn('"installed",', report)
        names = ("read_limited", "provider_id", "diagnostic_modules_from", "diagnostic_module_entries",
                 "diagnostic_module_id", "diagnostic_provider_names", "diagnostic_provider_inventory", "installed_zygisk_modules",
                 "diagnostic_inventory_line")
        functions = "\n\n".join(rust_function(source, n) for n in names)
        prelude = r'''
use anyhow::{ensure, Result};
use std::fs::{self, OpenOptions};
use std::io::{self, Read};
use std::os::unix::fs::{MetadataExt, OpenOptionsExt};
use std::path::Path;
mod defs {
    pub const DISABLE_FILE_NAME: &str = "disable";
    pub const REMOVE_FILE_NAME: &str = "remove";
}
'''
        tests = r'''
#[cfg(test)]
mod tests {
    use super::*;
    use std::os::unix::fs::{symlink, PermissionsExt};
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU64, Ordering};
    static NEXT: AtomicU64 = AtomicU64::new(0);
    struct Fixture(PathBuf);
    impl Fixture {
        fn new() -> Self {
            assert_eq!(unsafe { libc::geteuid() }, 0, "read_limited fixtures require WSL root");
            let path = std::env::temp_dir().join(format!("csu-scan-test-{}-{}", std::process::id(), NEXT.fetch_add(1, Ordering::Relaxed)));
            fs::create_dir(&path).unwrap();
            Self(path)
        }
        fn module(&self, name: &str, payload: bool) -> PathBuf {
            let path = self.0.join(name);
            fs::create_dir(&path).unwrap();
            if payload { fs::create_dir(path.join("zygisk")).unwrap(); }
            fs::write(path.join("module.prop"), format!("id={name}\n")).unwrap();
            fs::set_permissions(path.join("module.prop"), fs::Permissions::from_mode(0o644)).unwrap();
            path
        }
    }
    impl Drop for Fixture {
        fn drop(&mut self) { let _ = fs::remove_dir_all(&self.0); }
    }
    #[test]
    fn empty_and_absent_roots_are_complete_empty_inventories() {
        let f = Fixture::new();
        assert!(installed_zygisk_modules(&f.0).unwrap().is_empty());
        assert!(installed_zygisk_modules(&f.0.join("absent")).unwrap().is_empty());
        assert!(diagnostic_provider_names(&f.0).unwrap().is_empty());
        assert!(diagnostic_provider_names(&f.0.join("absent")).unwrap().is_empty());
        assert_eq!(diagnostic_inventory_line("installed", Ok(vec![])), "installed=");
    }
    #[test]
    fn a_file_instead_of_a_directory_is_unavailable_not_empty() {
        let f = Fixture::new();
        let path = f.0.join("file");
        fs::write(&path, b"not a directory").unwrap();
        assert!(installed_zygisk_modules(&path).is_err());
        assert!(diagnostic_provider_names(&path).is_err());
    }
    #[test]
    fn complete_payload_inventory_is_sorted_and_deduplicated() {
        let f = Fixture::new();
        f.module("zulu", true);
        f.module("alpha", true);
        f.module("no_payload", false);
        let mut names = installed_zygisk_modules(&f.0).unwrap();
        names.push("alpha".into());
        assert_eq!(diagnostic_inventory_line("installed", Ok(names)), "installed=alpha zulu");
    }
    #[test]
    fn disabled_and_removed_modules_are_excluded() {
        let f = Fixture::new();
        let disabled = f.module("zygisknext", true);
        let removed = f.module("rezygisk", true);
        fs::write(disabled.join("disable"), b"").unwrap();
        fs::write(removed.join("remove"), b"").unwrap();
        assert!(installed_zygisk_modules(&f.0).unwrap().is_empty());
        assert!(diagnostic_provider_names(&f.0).unwrap().is_empty());
    }
    #[test]
    fn a_mid_iteration_error_never_yields_a_partial_list() {
        let f = Fixture::new();
        f.module("first", true);
        let first = fs::read_dir(&f.0).unwrap().next().unwrap();
        let rows = vec![first, Err(io::Error::new(io::ErrorKind::PermissionDenied, "fixture"))];
        assert!(diagnostic_modules_from(rows).is_err());
    }
    #[test]
    fn unreadable_marker_metadata_is_not_treated_as_enabled() {
        let f = Fixture::new();
        let path = f.module("test", true).join("disable");
        symlink("disable", &path).unwrap();
        assert!(installed_zygisk_modules(&f.0).is_err());
        assert!(diagnostic_provider_names(&f.0).is_err());
    }
    #[test]
    fn unreadable_payload_metadata_is_not_treated_as_absent() {
        let f = Fixture::new();
        let path = f.module("test", false).join("zygisk");
        symlink("zygisk", &path).unwrap();
        assert!(installed_zygisk_modules(&f.0).is_err());
    }
    #[test]
    fn module_root_symlinks_are_not_traversed() {
        let f = Fixture::new();
        let other = Fixture::new();
        other.module("zygisknext", true);
        symlink(other.0.join("zygisknext"), f.0.join("zygisknext")).unwrap();
        assert!(installed_zygisk_modules(&f.0).unwrap().is_empty());
        assert!(diagnostic_provider_names(&f.0).unwrap().is_empty());
    }
    #[test]
    fn line_breaks_in_payload_ids_cannot_forge_inventory_fields() {
        let f = Fixture::new();
        f.module("bad\nproviders=", true);
        assert_eq!(diagnostic_inventory_line("installed", installed_zygisk_modules(&f.0)), "installed_error=unavailable");
    }
    #[test]
    fn providers_are_found_by_folder_or_valid_property_id() {
        let f = Fixture::new();
        f.module("zygisknext", false);
        let alias = f.module("custom", false);
        fs::write(alias.join("module.prop"), b"id=rezygisk\n").unwrap();
        assert_eq!(diagnostic_inventory_line("providers", diagnostic_provider_names(&f.0)), "providers=custom zygisknext");
    }
    #[test]
    fn invalid_provider_property_does_not_silently_become_no_provider() {
        let f = Fixture::new();
        let alias = f.module("custom", false);
        fs::write(alias.join("module.prop"), [0xff, 0xfe]).unwrap();
        assert_eq!(diagnostic_inventory_line("providers", diagnostic_provider_names(&f.0)), "providers_error=unavailable");
    }
    #[test]
    fn unsafe_provider_property_is_reported_unavailable() {
        let f = Fixture::new();
        let alias = f.module("custom", false);
        fs::set_permissions(alias.join("module.prop"), fs::Permissions::from_mode(0o666)).unwrap();
        assert!(diagnostic_provider_names(&f.0).is_err());
    }
    #[test]
    fn a_missing_optional_property_is_not_a_provider() {
        let f = Fixture::new();
        let alias = f.module("custom", false);
        fs::remove_file(alias.join("module.prop")).unwrap();
        assert!(diagnostic_provider_names(&f.0).unwrap().is_empty());
    }
    #[test]
    fn provider_inventory_discards_primary_result_when_pending_scan_fails() {
        let primary = Fixture::new();
        primary.module("zygisknext", false);
        let pending = primary.0.join("not_a_directory");
        fs::write(&pending, b"fixture").unwrap();
        assert_eq!(diagnostic_inventory_line("providers", diagnostic_provider_inventory(&primary.0, &pending)), "providers_error=unavailable");
    }
    #[test]
    fn provider_inventory_combines_both_complete_directories() {
        let primary = Fixture::new();
        let pending = Fixture::new();
        primary.module("zygisknext", false);
        pending.module("rezygisk", false);
        pending.module("zygisknext", false);
        assert_eq!(diagnostic_inventory_line("providers", diagnostic_provider_inventory(&primary.0, &pending.0)), "providers=rezygisk zygisknext");
    }
    #[test]
    fn failed_inventory_omits_the_authoritative_key() {
        let line = diagnostic_inventory_line("providers", Err(anyhow::anyhow!("fixture")));
        assert_eq!(line, "providers_error=unavailable");
        assert!(!line.starts_with("providers="));
        assert_eq!(diagnostic_inventory_line("installed", Err(anyhow::anyhow!("fixture"))), "installed_error=unavailable");
    }
}
'''
        with tempfile.TemporaryDirectory(prefix="csu-scan-harness-") as tmp:
            path = Path(tmp)
            (path / "src").mkdir()
            (path / "Cargo.toml").write_text(
                '[package]\nname="csu-scan-harness"\nversion="0.0.0"\nedition="2024"\n'
                '[lib]\ndoctest=false\n[dependencies]\nanyhow="1"\nlibc="0.2"\n', encoding="utf-8")
            (path / "src/lib.rs").write_text(prelude + functions + tests, encoding="utf-8")
            subprocess.run(["cargo", "test", "--offline", "--quiet", "--lib"], cwd=path, check=True, timeout=120)
            if os.environ.get("CSU_TEST_ANDROID_CHECK") == "1":
                for action in ("check", "clippy"):
                    command = ["cargo", "ndk", "-t", "arm64-v8a", action, "--offline", "--tests"]
                    if action == "clippy":
                        command += ["--", "-D", "warnings"]
                    subprocess.run(command, cwd=path, check=True, timeout=180)


if __name__ == "__main__":
    unittest.main()
