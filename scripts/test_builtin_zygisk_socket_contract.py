#!/usr/bin/env python3
"""Regress the real daemon/boot-policy contract without touching device policy."""
import importlib.util
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("builtin_zygisk_verify", ROOT / "third_party/builtzygisk/verify.py")
VERIFY = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(VERIFY)
CONTRACT = {"engine_socket_file_context": "u:object_r:zygote_socket:s0"}
SOURCE = '''pub fn unix_listener_from_path(path: &str) -> Result<UnixListener> {
    Command::new("chcon").arg("u:object_r:zygote_socket:s0").arg(path).status()?;
}
'''
POLICY = "allow zygote zygote_socket sock_file { read write getattr open }\n"


class SocketPolicyContractTest(unittest.TestCase):
    def check(self, source=SOURCE, policy=POLICY):
        return VERIFY.socket_policy_contract(source, policy, CONTRACT)

    def test_current_boot_policy_matches_daemon(self):
        policy = (ROOT / "userspace/csud/src/builtin_zygisk_sepolicy.rule").read_text(encoding="utf-8")
        self.assertEqual(self.check(policy=policy), CONTRACT["engine_socket_file_context"])

    def test_previous_type_mismatch_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "expected zygote socket-file"):
            self.check(policy=POLICY.replace("zygote_socket", "zygisk_file"))

    def test_comments_cannot_supply_missing_rule(self):
        with self.assertRaises(ValueError):
            self.check(policy="# " + POLICY)

    def test_changed_daemon_label_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "daemon socket label differs"):
            self.check(source=SOURCE.replace("zygote_socket", "some_other_socket"))

    def test_missing_permission_is_rejected(self):
        with self.assertRaises(ValueError):
            self.check(policy=POLICY.replace("write ", ""))

    def test_wildcard_or_other_client_is_rejected(self):
        for domain in ("*", "appdomain", "system_server"):
            with self.subTest(domain=domain), self.assertRaises(ValueError):
                self.check(policy=POLICY.replace("allow zygote ", "allow " + domain + " "))

    def test_extra_client_rule_is_rejected(self):
        with self.assertRaises(ValueError):
            self.check(policy=POLICY + POLICY.replace("allow zygote ", "allow appdomain "))

    def test_whitespace_and_permission_order_are_irrelevant(self):
        self.assertEqual(self.check(policy="  allow zygote zygote_socket sock_file {open getattr write read} # current\n"), CONTRACT["engine_socket_file_context"])

    def test_wildcard_target_is_rejected(self):
        with self.assertRaises(ValueError):
            self.check(policy=POLICY + "allow appdomain * sock_file { write }\n")

    def test_wildcard_class_is_rejected(self):
        with self.assertRaises(ValueError):
            self.check(policy=POLICY + "allow appdomain zygote_socket * { write }\n")

    def test_bare_permission_is_rejected(self):
        with self.assertRaises(ValueError):
            self.check(policy=POLICY + "allow appdomain zygote_socket sock_file write\n")

    def test_client_set_is_rejected(self):
        with self.assertRaises(ValueError):
            self.check(policy=POLICY + "allow { appdomain system_server } zygote_socket sock_file { write }\n")

    def test_comment_cannot_replace_actual_command(self):
        for prefix in ('// Command::new("chcon").arg("u:object_r:zygote_socket:s0").arg(path).status()?;\n',
                       '/* Command::new("chcon").arg("u:object_r:zygote_socket:s0").arg(path).status()?; */\n'):
            with self.subTest(prefix=prefix), self.assertRaises(ValueError):
                self.check(source=SOURCE.replace('{\n', '{\n' + prefix).replace('Command::new("chcon").arg("u:object_r:zygote_socket:s0").arg(path).status()?;\n}', 'Command::new("chcon").arg("u:object_r:wrong:s0").arg(path).status()?;\n}'))

    def test_echo_is_not_relabel(self):
        with self.assertRaises(ValueError):
            self.check(source=SOURCE.replace('Command::new("chcon")', 'Command::new("echo")'))

    def test_duplicate_rule_is_rejected(self):
        with self.assertRaises(ValueError):
            self.check(policy=POLICY + POLICY)


if __name__ == "__main__":
    unittest.main()
