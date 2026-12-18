#!/usr/bin/env python3
"""Test the production su argument module in an isolated host crate (no root/device)."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import subprocess
import tempfile
import tomllib

ROOT = Path(__file__).resolve().parents[1]
MODULE = ROOT / "userspace/csud/src/su/arguments.rs"

TESTS = r'''
#[cfg(test)]
mod tests {
    use super::arguments::{self, ParsedArgs};

    fn parse(input: &[&str]) -> ParsedArgs {
        let argv: Vec<String> = input.iter().map(|arg| (*arg).to_owned()).collect();
        arguments::parse(&argv, &arguments::options()).unwrap()
    }

    fn fails(input: &[&str]) {
        let argv: Vec<String> = input.iter().map(|arg| (*arg).to_owned()).collect();
        assert!(arguments::parse(&argv, &arguments::options()).is_err(), "{input:?}");
    }

    #[test]
    fn no_arguments_does_not_invent_an_identity_or_command() {
        let parsed = parse(&["su"]);
        assert_eq!(parsed.matches.free, Vec::<String>::new());
        assert!(parsed.executable.is_none());
        assert!(parsed.exec_args.is_none());
        assert!(parsed.matches.opt_str("s").is_none());
        assert!(parsed.matches.opt_str("c").is_none());
        assert!(parsed.matches.opt_str("Z").is_none());
        assert!(!parsed.matches.opt_present("p"));
        assert!(!parsed.matches.opt_present("k"));
        assert!(!parsed.matches.opt_present("M"));
    }

    #[test]
    fn separated_long_values_are_not_users_or_executables() {
        for (long, short, value) in [
            ("--shell", "s", "/system/bin/sh"),
            ("--context", "Z", "u:r:csu:s0"),
            ("--supp-group", "G", "3003"),
            ("--group", "g", "0"),
        ] {
            let parsed = parse(&["su", long, value, "0"]);
            assert_eq!(parsed.matches.opt_str(short).as_deref(), Some(value));
            assert_eq!(parsed.matches.free, ["0"]);
            assert!(parsed.executable.is_none(), "{long}");
            assert!(parsed.exec_args.is_none(), "{long}");
        }
    }

    #[test]
    fn separated_short_values_have_the_same_boundaries() {
        for (option, value) in [
            ("-s", "/system/bin/sh"),
            ("-Z", "u:r:csu:s0"),
            ("-G", "3003"),
            ("-g", "0"),
        ] {
            let parsed = parse(&["su", option, value, "10001"]);
            assert_eq!(parsed.matches.free, ["10001"]);
            assert!(parsed.executable.is_none());
        }
    }

    #[test]
    fn attached_values_do_not_consume_the_identity() {
        let parsed = parse(&[
            "su", "--shell=/system/bin/sh", "--context=u:r:csu:s0",
            "--supp-group=3003", "--group=0", "10001",
        ]);
        assert_eq!(parsed.matches.opt_str("s").as_deref(), Some("/system/bin/sh"));
        assert_eq!(parsed.matches.opt_str("Z").as_deref(), Some("u:r:csu:s0"));
        assert_eq!(parsed.matches.opt_strs("G"), ["3003"]);
        assert_eq!(parsed.matches.opt_str("g").as_deref(), Some("0"));
        assert_eq!(parsed.matches.free, ["10001"]);
        assert!(parsed.executable.is_none());
        let parsed = parse(&["su", "-s/system/bin/sh", "-Zu:r:csu:s0", "-G3003", "-g0", "10001"]);
        assert_eq!(parsed.matches.free, ["10001"]);
        assert_eq!(parsed.matches.opt_str("Z").as_deref(), Some("u:r:csu:s0"));
    }

    #[test]
    fn direct_execution_preserves_all_child_arguments() {
        let parsed = parse(&[
            "su", "--shell", "/system/bin/sh", "--context", "u:r:csu:s0",
            "--supp-group", "3003", "10001", "/system/bin/printf",
            "%s", "-cn", "-mm", "-k", "-c", "", "--context",
        ]);
        assert_eq!(parsed.matches.free, ["10001"]);
        assert_eq!(parsed.executable.as_deref(), Some("/system/bin/printf"));
        assert_eq!(parsed.exec_args.unwrap(), ["%s", "-cn", "-mm", "-k", "-c", "", "--context"]);
        assert!(!parsed.matches.opt_present("M"));
        assert!(!parsed.matches.opt_present("k"));
        assert!(parsed.matches.opt_str("c").is_none());
    }

    #[test]
    fn legacy_context_and_mount_aliases_are_real_options() {
        let parsed = parse(&["su", "-cn", "u:r:csu:s0", "-mm", "-c", "id"]);
        assert_eq!(parsed.matches.opt_str("Z").as_deref(), Some("u:r:csu:s0"));
        assert!(parsed.matches.opt_present("M"));
        assert_eq!(parsed.matches.opt_str("c").as_deref(), Some("id"));
        assert_eq!(parsed.matches.free, Vec::<String>::new());
    }

    #[test]
    fn keep_environment_alias_is_explicit_in_the_help_and_matches() {
        for flag in ["-p", "--preserve-environment", "-k"] {
            let parsed = parse(&["su", flag, "-c", "id"]);
            assert!(parsed.matches.opt_present("p") || parsed.matches.opt_present("k"));
        }
        let help = arguments::options().usage("su");
        assert!(help.contains("-k"));
        assert!(help.contains("alias for -p"));
    }

    #[test]
    fn literal_short_command_keeps_legacy_tail_joining() {
        let parsed = parse(&["su", "0", "-c", "printf", "%s", "-cn", "-mm", "-k", "--", "-M"]);
        assert_eq!(parsed.matches.free, ["0"]);
        assert_eq!(parsed.matches.opt_str("c").as_deref(), Some("printf %s -cn -mm -k -- -M"));
        assert!(parsed.executable.is_none());
        assert!(!parsed.matches.opt_present("M"));
        assert!(!parsed.matches.opt_present("k"));
        assert!(parsed.matches.opt_str("Z").is_none());
    }

    #[test]
    fn short_command_preserves_empty_and_quoted_payloads() {
        let parsed = parse(&["su", "-c", ""]);
        assert_eq!(parsed.matches.opt_str("c").as_deref(), Some(""));
        let command = "printf '%s\\n' 'a b'; getprop ro.serialno";
        let parsed = parse(&["su", "-c", command]);
        assert_eq!(parsed.matches.opt_str("c").as_deref(), Some(command));
    }

    #[test]
    fn long_command_retains_its_single_operand_semantics() {
        let command = "printf '%s\\n' 'a b'";
        let parsed = parse(&["su", "--command", command, "-M", "0"]);
        assert_eq!(parsed.matches.opt_str("c").as_deref(), Some(command));
        assert_eq!(parsed.matches.free, ["0"]);
        assert!(parsed.matches.opt_present("M"));
        assert!(parsed.executable.is_none());
        let parsed = parse(&["su", "--command=id", "-k"]);
        assert_eq!(parsed.matches.opt_str("c").as_deref(), Some("id"));
        assert!(parsed.matches.opt_present("k"));
        let parsed = parse(&["su", "-cid", "-M"]);
        assert_eq!(parsed.matches.opt_str("c").as_deref(), Some("id"));
        assert!(parsed.matches.opt_present("M"));
    }

    #[test]
    fn option_values_are_never_compatibility_rewritten() {
        for value in ["-cn", "-mm", "-k", "-c", "--", "-Z"] {
            let parsed = parse(&["su", "--shell", value, "0"]);
            assert_eq!(parsed.matches.opt_str("s").as_deref(), Some(value));
            assert_eq!(parsed.matches.free, ["0"]);
            assert!(!parsed.matches.opt_present("M"));
            assert!(parsed.matches.opt_str("c").is_none());
        }
        let parsed = parse(&["su", "--command", "-cn"]);
        assert_eq!(parsed.matches.opt_str("c").as_deref(), Some("-cn"));
        assert!(parsed.matches.opt_str("Z").is_none());
    }

    #[test]
    fn terminator_stops_options_and_aliases_before_a_user() {
        let parsed = parse(&["su", "--", "0", "-cn", "-mm", "-k", "-c", "id"]);
        assert_eq!(parsed.matches.free, ["0"]);
        assert_eq!(parsed.executable.as_deref(), Some("-cn"));
        assert_eq!(parsed.exec_args.unwrap(), ["-mm", "-k", "-c", "id"]);
        assert!(parsed.matches.opt_str("Z").is_none());
        assert!(parsed.matches.opt_str("c").is_none());
        assert!(!parsed.matches.opt_present("M"));
        assert!(!parsed.matches.opt_present("k"));
    }

    #[test]
    fn terminator_preserves_the_requested_identity_verbatim() {
        for user in ["-k", "-cn", "--shell", "--", "", "10001", "root"] {
            let parsed = parse(&["su", "--", user]);
            assert_eq!(parsed.matches.free, [user]);
            assert!(parsed.executable.is_none());
            assert!(!parsed.matches.opt_present("k"));
            assert!(parsed.matches.opt_str("Z").is_none());
        }
        let parsed = parse(&["su", "10001", "--", "-c", "id"]);
        assert_eq!(parsed.executable.as_deref(), Some("-c"));
        assert_eq!(parsed.exec_args.unwrap(), ["id"]);
        assert_eq!(parsed.matches.free, ["10001"]);
    }

    #[test]
    fn login_marker_and_options_after_user_are_preserved() {
        let parsed = parse(&["su", "-", "10001", "--shell", "/system/bin/sh", "-c", "id"]);
        assert_eq!(parsed.matches.free, ["-", "10001"]);
        assert_eq!(parsed.matches.opt_str("s").as_deref(), Some("/system/bin/sh"));
        assert_eq!(parsed.matches.opt_str("c").as_deref(), Some("id"));
        let parsed = parse(&["su", "-", "10001", "/system/bin/id", "-u"]);
        assert_eq!(parsed.matches.free, ["-", "10001"]);
        assert_eq!(parsed.executable.as_deref(), Some("/system/bin/id"));
        assert_eq!(parsed.exec_args.unwrap(), ["-u"]);
    }

    #[test]
    fn grouped_short_options_respect_attached_and_separate_values() {
        let parsed = parse(&["su", "-lps", "/system/bin/sh", "10001"]);
        assert!(parsed.matches.opt_present("l"));
        assert!(parsed.matches.opt_present("p"));
        assert_eq!(parsed.matches.opt_str("s").as_deref(), Some("/system/bin/sh"));
        assert_eq!(parsed.matches.free, ["10001"]);
        let parsed = parse(&["su", "-ks/system/bin/sh", "10001"]);
        assert!(parsed.matches.opt_present("k"));
        assert_eq!(parsed.matches.free, ["10001"]);
        let parsed = parse(&["su", "-pc", "id", "-M"]);
        assert_eq!(parsed.matches.opt_str("c").as_deref(), Some("id"));
        assert!(parsed.matches.opt_present("M"));
    }

    #[test]
    fn multiple_groups_and_explicit_gid_reach_the_existing_identity_logic() {
        let parsed = parse(&["su", "--supp-group", "3003", "-G", "3004", "-g", "0", "10001"]);
        assert_eq!(parsed.matches.opt_strs("G"), ["3003", "3004"]);
        assert_eq!(parsed.matches.opt_str("g").as_deref(), Some("0"));
        assert_eq!(parsed.matches.free, ["10001"]);
    }

    #[test]
    fn invalid_or_missing_options_remain_errors_not_root_defaults() {
        for args in [
            vec!["su", "-c"], vec!["su", "--command"], vec!["su", "-cn"],
            vec!["su", "--shell"], vec!["su", "--context"], vec!["su", "-G"],
            vec!["su", "-z", "id"], vec!["su", "--unknown", "0", "/system/bin/id"],
        ] { fails(&args); }
        fails(&["su", "--shell", "/system/bin/sh", "--shell", "/bin/sh"]);
        let parsed = parse(&["su", "--shell=", "10001"]);
        assert_eq!(parsed.matches.opt_str("s").as_deref(), Some(""));
        assert_eq!(parsed.matches.free, ["10001"]);
    }

    #[test]
    fn existing_control_flags_remain_registered() {
        for flag in ["h", "l", "p", "k", "v", "V", "M", "W"] {
            let option = format!("-{flag}");
            let parsed = parse(&["su", &option]);
            assert!(parsed.matches.opt_present(flag));
        }
        let parsed = parse(&["su", "--csu-no-new-privs"]);
        assert!(parsed.matches.opt_present("csu-no-new-privs"));
    }

    #[cfg(unix)]
    #[test]
    fn separated_shell_and_identity_run_a_read_only_host_probe() {
        let parsed = parse(&["su", "--shell", "/bin/sh", "0", "-c", "printf su-arguments-ok"]);
        assert_eq!(parsed.matches.free, ["0"]);
        let shell = parsed.matches.opt_str("s").unwrap();
        let executable = parsed.executable.as_deref().unwrap_or(&shell);
        let output = std::process::Command::new(executable)
            .args(["-c", parsed.matches.opt_str("c").as_deref().unwrap()])
            .output().unwrap();
        assert!(output.status.success());
        assert_eq!(output.stdout, b"su-arguments-ok");
        assert_eq!(output.stderr, Vec::<u8>::new());
    }
}
'''


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--clippy", action="store_true", help="also lint the isolated host crate")
    args = parser.parse_args()
    lock = tomllib.loads((ROOT / "Cargo.lock").read_text(encoding="utf-8"))
    version = next(p["version"] for p in lock["package"] if p["name"] == "getopts")
    print("SU_ARGUMENTS_SOURCE_SHA256=" + hashlib.sha256(MODULE.read_bytes()).hexdigest(), flush=True)
    with tempfile.TemporaryDirectory(prefix="csu-su-arguments-") as directory:
        path = Path(directory)
        (path / "src").mkdir()
        manifest = (
            '[package]\nname="su-arguments-fixture"\nversion="0.1.0"\nedition="2024"\n'
            '[dependencies]\ngetopts="=' + version + '"\n'
        )
        (path / "Cargo.toml").write_text(manifest, encoding="utf-8")
        source = (
            '#![deny(clippy::all, clippy::pedantic)]\n'
            '#![warn(clippy::nursery)]\n'
            '#[cfg(test)]\nmod host_su {\n'
            '#[path=' + json.dumps(str(MODULE)) + ']\nmod arguments;\n' + TESTS + '\n}\n'
        )
        (path / "src/lib.rs").write_text(source, encoding="utf-8")
        env = os.environ.copy()
        env["PATH"] = str(Path.home() / ".cargo/bin") + os.pathsep + env.get("PATH", "")
        env["CARGO_TARGET_DIR"] = str(path / "target")
        env.pop("CARGO_BUILD_TARGET", None)
        subprocess.run(
            ["cargo", "test", "--offline", "--lib", "--", "--nocapture"],
            cwd=path, env=env, check=True, timeout=180,
        )
        if args.clippy:
            subprocess.run(
                ["cargo", "clippy", "--offline", "--all-targets", "--", "-D", "warnings"],
                cwd=path, env=env, check=True, timeout=180,
            )


if __name__ == "__main__":
    main()
