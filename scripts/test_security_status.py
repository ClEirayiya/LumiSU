#!/usr/bin/env python3
"""Compile the actual read-only kernel snapshot body against its shared UAPI."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


def function(text, signature):
    begin = text.index(signature)
    pos = text.index("{", begin)
    depth = 1
    end = pos + 1
    while depth:
        depth += (text[end] == "{") - (text[end] == "}")
        end += 1
    return text[begin:end]


class SecurityStatusTest(unittest.TestCase):
    def test_production_snapshot_and_read_only_abi(self):
        body = function((ROOT / "kernel/feature/security_guard.c").read_text(),
                        "int csu_security_guard_status_user(u64 uarg)")
        harness = r'''
#include <assert.h>
#include <errno.h>
#include <stddef.h>
#include <stdint.h>
#include <stdbool.h>
#include <string.h>
#include "uapi/supercall.h"
typedef uint64_t u64;
typedef uint32_t u32;
#define __user
#define BUILD_BUG_ON(expr) _Static_assert(!(expr), "ABI size")
#define READ_ONCE(value) (value)
#define spin_lock_irqsave(lock, irq) do { (void)(lock); (irq)=0; } while(0)
#define spin_unlock_irqrestore(lock, irq) do { (void)(lock); (void)(irq); } while(0)
static int guard_rules_lock, guard_zero_lock;
static unsigned guard_mode=1, guard_module_verdict=1, guard_block_verdict=2;
static unsigned guard_rule_count=2;
static struct csu_security_rule guard_rules[2] = {{.allow=1}, {.allow=0}};
static u64 guard_zero_budget=123456;
static unsigned guard_zero_window=60;
static unsigned long copy_to_user(void *dst, const void *src, size_t n) {
    if (!dst) return n;
    memcpy(dst, src, n);
    return 0;
}
''' + body + r'''
int main(void) {
    struct csu_security_status_cmd out={0};
    assert(sizeof(out)==32);
    assert(offsetof(struct csu_security_status_cmd, zero_budget)==16);
    assert(_IOC_DIR(CSU_IOCTL_SECURITY_STATUS)==_IOC_READ);
    assert(_IOC_SIZE(CSU_IOCTL_SECURITY_STATUS)==32);
    assert(csu_security_guard_status_user((u64)(uintptr_t)&out)==0);
    assert(out.version==1 && out.mode==1 && out.guard_verdict==1 && out.block_verdict==2);
    assert(out.zero_budget==123456 && out.zero_window==60 && out.denied_rules==1);
    assert(guard_mode==1 && guard_zero_budget==123456 && guard_block_verdict==2);
    assert(csu_security_guard_status_user(0)==-EFAULT);
    return 0;
}
'''
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "snapshot.c"
            exe = Path(tmp) / "snapshot"
            source.write_text(harness)
            subprocess.run(["cc", "-std=c11", "-I", str(ROOT), str(source), "-o", str(exe)], check=True)
            subprocess.run([str(exe)], check=True)

    def test_daemon_peek_never_applies_or_drains(self):
        body = function((ROOT / "userspace/csud/src/security_guard.rs").read_text(), "fn peek()")
        self.assertIn("csucalls::security_status()?", body)
        for call in ("sync_kernel(", "apply_kernel(", "push(", "drain(", "save_mode("):
            self.assertNotIn(call, body)


if __name__ == "__main__":
    unittest.main()
