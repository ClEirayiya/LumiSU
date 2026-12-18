#!/usr/bin/env python3
"""Exercise the production queued-exec decision without loading a kernel module."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


def function(text, signature):
    begin = text.index(signature)
    brace = text.index("{", begin)
    depth = 1
    end = brace + 1
    while depth:
        depth += (text[end] == "{") - (text[end] == "}")
        end += 1
    return text[begin:end]


class ScriptDisableTest(unittest.TestCase):
    def test_waiter_observes_disabled_gate_not_cancelled_vote(self):
        source = (ROOT / "kernel/feature/script_guard.c").read_text()
        decision = function(source, "static int script_wait_result_locked(long waited, int state)")
        cancel = function(source, "static void script_cancel_locked(bool disabled)")
        harness = r'''
#include <assert.h>
#include <errno.h>
#include <stdbool.h>
#define SCRIPT_WAITING 0
#define SCRIPT_APPROVED 1
#define SCRIPT_REFUSED 2
#define SCRIPT_BYPASSED 3
#define WRITE_ONCE(target, value) ((target) = (value))
#define list_for_each_entry(entry, list, node) for ((entry) = (list)->first; (entry); (entry) = (entry)->next)
struct script_pending { int state; int wait; struct script_pending *next; };
static struct { struct script_pending *first; } script_requests;
static void wake_up_all(int *wait) { *wait += 1; }
static bool script_enabled, script_stopping, broker_live;
static bool script_broker_live_locked(void) { return broker_live; }
''' + cancel + '\n' + decision + r'''
int main(void) {
    script_enabled = true; broker_live = true;
    assert(script_wait_result_locked(1, SCRIPT_APPROVED) == 0);
    assert(script_wait_result_locked(1, SCRIPT_REFUSED) == -EACCES);
    assert(script_wait_result_locked(0, SCRIPT_WAITING) == -ETIMEDOUT);
    assert(script_wait_result_locked(-1, SCRIPT_WAITING) == -EINTR);
    broker_live = false;
    assert(script_wait_result_locked(1, SCRIPT_APPROVED) == -EACCES);
    struct script_pending waiting = { .state = SCRIPT_WAITING };
    struct script_pending denied = { .state = SCRIPT_REFUSED };
    struct script_pending allowed = { .state = SCRIPT_APPROVED };
    waiting.next = &denied; denied.next = &allowed;
    script_requests.first = &waiting;
    script_enabled = false;
    script_cancel_locked(true);
    assert(waiting.state == SCRIPT_BYPASSED);
    assert(denied.state == SCRIPT_REFUSED);
    assert(allowed.state == SCRIPT_APPROVED);
    assert(script_wait_result_locked(1, waiting.state) == 0);
    assert(script_wait_result_locked(1, denied.state) == -EACCES);
    assert(script_wait_result_locked(1, allowed.state) == 0);
    script_enabled = true; broker_live = true;
    script_cancel_locked(false);
    assert(waiting.state == SCRIPT_BYPASSED);
    assert(script_wait_result_locked(1, waiting.state) == 0);
    assert(script_wait_result_locked(1, denied.state) == -EACCES);
    assert(script_wait_result_locked(0, SCRIPT_REFUSED) == -ETIMEDOUT);
    assert(script_wait_result_locked(-1, SCRIPT_REFUSED) == -EINTR);
    script_stopping = true;
    assert(script_wait_result_locked(1, SCRIPT_REFUSED) == -EACCES);
    return 0;
}
'''
        with tempfile.TemporaryDirectory(prefix="csu-script-disable-") as d:
            src = Path(d) / "wait.c"
            exe = Path(d) / "wait"
            src.write_text(harness)
            subprocess.run(["cc", "-std=c11", "-Wall", "-Wextra", "-Werror", str(src), "-o", str(exe)], check=True, timeout=30)
            subprocess.run([str(exe)], check=True, timeout=10)

    def test_wait_path_uses_production_decision_under_lock(self):
        source = (ROOT / "kernel/feature/script_guard.c").read_text()
        body = function(source, "int csu_script_guard_exec(const struct pt_regs *regs, bool execveat)")
        wait = body.index("waited = wait_event_killable_timeout")
        locked = body.index("spin_lock_irqsave", wait)
        decision = body.index("script_wait_result_locked(waited, pending->state)", locked)
        unlock = body.index("spin_unlock_irqrestore", decision)
        self.assertLess(locked, decision)
        self.assertLess(decision, unlock)
        self.assertIn("script_recheck(regs, execveat", body[unlock:])


if __name__ == "__main__":
    unittest.main()
