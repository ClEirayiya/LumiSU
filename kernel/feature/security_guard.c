// SPDX-License-Identifier: GPL-2.0
/*
 * The kernel half of the security console.
 *
 * Three kinds of calls are decided here: whether a module image may be loaded, whether this
 * task may reboot or power off the device, and whether a write may reach a block device.
 * Every answer, allowed or refused, is recorded, because "nothing happened" is not a useful
 * thing to show a person.
 *
 * The table and the audit ring live in memory. csud pushes the table and drains the ring; the
 * kernel never opens a policy file (no VFS at early boot). Until the first push the mode is
 * observe: allow and record.
 *
 * What a refusal costs is a verdict carried by the rule (CSU_SECURITY_VERDICT_*), and how much
 * zero-filled data counts as too much is a budget the manager sets at runtime, so behaviour is
 * policy rather than a compile-time constant.
 */

#include <linux/dcache.h>
#include <linux/errno.h>
#include <linux/fdtable.h>
#include <linux/file.h>
#include <linux/fs.h>
#include <linux/kernel.h>
#include <linux/ktime.h>
#include <linux/limits.h>
#include <linux/reboot.h>
#include <linux/sched.h>
#include <linux/sched/signal.h>
#include <linux/slab.h>
#include <linux/spinlock.h>
#include <linux/string.h>
#include <linux/time64.h>
#include <linux/uaccess.h>
#include <linux/version.h>

#include "arch.h" // IWYU pragma: keep
#include "feature/module_blacklist.h"
#include "feature/security_guard.h"
#include "hook/syscall_hook.h"
#include "klog.h" // IWYU pragma: keep
#include "uapi/supercall.h"

/*
 * struct fd stopped exposing its file pointer directly in 6.12: from then on
 * it is a single word and fd_file() masks the flags out.  The helper is safe
 * to use on every tree we build against, so use it everywhere instead of
 * growing an #if ladder.
 */
#ifndef fd_file
#define fd_file(f) ((f).file)
#endif

#define GUARD_RING_SIZE 256

static struct csu_security_rule guard_rules[CSU_SECURITY_RULE_MAX];
static u32 guard_rule_count;
static u32 guard_mode = CSU_SECURITY_MODE_OBSERVE;
static DEFINE_SPINLOCK(guard_rules_lock);

static struct csu_security_event guard_ring[GUARD_RING_SIZE];
static u32 guard_ring_head; // next slot to write
static u32 guard_ring_count;
static DEFINE_SPINLOCK(guard_ring_lock);

/* How a refusal is carried out when the matching rule did not name a verdict. */
static u32 guard_module_verdict = CSU_SECURITY_VERDICT_RECORD;
static u32 guard_block_verdict = CSU_SECURITY_VERDICT_RECORD;

/*
 * Zero-filled writes. A program that fills a partition with zeroes is not flashing an image,
 * it is turning the phone into one; the only signature that survives renaming is volume, so
 * this counts bytes instead of looking for a particular tool.
 *
 * The budget is off (0) until the manager sets one: a kernel that refuses writes by default
 * is a kernel that cannot be repaired.
 */
static u64 guard_zero_budget;
static u32 guard_zero_window = 60;
static DEFINE_SPINLOCK(guard_zero_lock);
static u64 guard_zero_bytes;
static u64 guard_zero_window_start;

/* Boot-state properties this build is allowed to rewrite. */
static u32 guard_spoof_mask = CSU_SPOOF_ALL;

/* ------------------------------------------------------------------ sha256 */

struct guard_sha256 {
    u32 state[8];
    u64 bits;
    u8 block[64];
    u32 used;
};

static const u32 guard_k[64] = {
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
};

#define GUARD_ROTR(x, n) (((x) >> (n)) | ((x) << (32 - (n))))

static void guard_sha256_block(struct guard_sha256 *c, const u8 *p)
{
    u32 w[64];
    u32 a, b, d, e, f, g, h, cc, s0, s1, t1, t2;
    int i;

    for (i = 0; i < 16; i++)
        w[i] = (u32)p[i * 4] << 24 | (u32)p[i * 4 + 1] << 16 | (u32)p[i * 4 + 2] << 8 | p[i * 4 + 3];

    for (i = 16; i < 64; i++) {
        s0 = GUARD_ROTR(w[i - 15], 7) ^ GUARD_ROTR(w[i - 15], 18) ^ (w[i - 15] >> 3);
        s1 = GUARD_ROTR(w[i - 2], 17) ^ GUARD_ROTR(w[i - 2], 19) ^ (w[i - 2] >> 10);
        w[i] = w[i - 16] + s0 + w[i - 7] + s1;
    }

    a = c->state[0];
    b = c->state[1];
    cc = c->state[2];
    d = c->state[3];
    e = c->state[4];
    f = c->state[5];
    g = c->state[6];
    h = c->state[7];

    for (i = 0; i < 64; i++) {
        s1 = GUARD_ROTR(e, 6) ^ GUARD_ROTR(e, 11) ^ GUARD_ROTR(e, 25);
        t1 = h + s1 + ((e & f) ^ (~e & g)) + guard_k[i] + w[i];
        s0 = GUARD_ROTR(a, 2) ^ GUARD_ROTR(a, 13) ^ GUARD_ROTR(a, 22);
        t2 = s0 + ((a & b) ^ (a & cc) ^ (b & cc));
        h = g;
        g = f;
        f = e;
        e = d + t1;
        d = cc;
        cc = b;
        b = a;
        a = t1 + t2;
    }

    c->state[0] += a;
    c->state[1] += b;
    c->state[2] += cc;
    c->state[3] += d;
    c->state[4] += e;
    c->state[5] += f;
    c->state[6] += g;
    c->state[7] += h;
}

static void guard_sha256_init(struct guard_sha256 *c)
{
    c->state[0] = 0x6a09e667;
    c->state[1] = 0xbb67ae85;
    c->state[2] = 0x3c6ef372;
    c->state[3] = 0xa54ff53a;
    c->state[4] = 0x510e527f;
    c->state[5] = 0x9b05688c;
    c->state[6] = 0x1f83d9ab;
    c->state[7] = 0x5be0cd19;
    c->bits = 0;
    c->used = 0;
}

static void guard_sha256_update(struct guard_sha256 *c, const u8 *p, u32 len)
{
    c->bits += (u64)len * 8;
    while (len) {
        u32 take = 64 - c->used;
        if (take > len)
            take = len;
        memcpy(c->block + c->used, p, take);
        c->used += take;
        p += take;
        len -= take;
        if (c->used == 64) {
            guard_sha256_block(c, c->block);
            c->used = 0;
        }
    }
}

static void guard_sha256_final(struct guard_sha256 *c, u8 out[32])
{
    u64 bits = c->bits;
    u32 i = c->used;
    int j;

    c->block[i++] = 0x80;
    if (i > 56) {
        memset(c->block + i, 0, 64 - i);
        guard_sha256_block(c, c->block);
        i = 0;
    }
    memset(c->block + i, 0, 56 - i);
    for (j = 0; j < 8; j++)
        c->block[56 + j] = (u8)(bits >> (56 - j * 8));
    guard_sha256_block(c, c->block);

    for (j = 0; j < 8; j++) {
        out[j * 4] = (u8)(c->state[j] >> 24);
        out[j * 4 + 1] = (u8)(c->state[j] >> 16);
        out[j * 4 + 2] = (u8)(c->state[j] >> 8);
        out[j * 4 + 3] = (u8)c->state[j];
    }
}

/* ------------------------------------------------------------------ ring */

static void guard_record(u32 kind, const char *comm, const char *subject, bool allow, const char *reason,
                         u32 flags)
{
    unsigned long irq;
    struct csu_security_event *slot;

    spin_lock_irqsave(&guard_ring_lock, irq);
    slot = &guard_ring[guard_ring_head];
    memset(slot, 0, sizeof(*slot));
    slot->ts_ns = ktime_get_ns();
    slot->kind = kind;
    slot->uid = current_uid().val;
    slot->pid = current->pid;
    slot->allow = allow ? 1 : 0;
    slot->flags = flags;
    strscpy(slot->comm, comm ? comm : "?", sizeof(slot->comm));
    strscpy(slot->subject, subject ? subject : "?", sizeof(slot->subject));
    strscpy(slot->reason, reason ? reason : "?", sizeof(slot->reason));
    guard_ring_head = (guard_ring_head + 1) % GUARD_RING_SIZE;
    if (guard_ring_count < GUARD_RING_SIZE)
        guard_ring_count++;
    spin_unlock_irqrestore(&guard_ring_lock, irq);
}

int csu_security_guard_pull_user(u64 uevents, u32 max, u32 *written)
{
    struct csu_security_event *batch;
    unsigned long irq;
    u32 n, i, done = 0;

    if (!max)
        return 0;
    if (max > GUARD_RING_SIZE)
        max = GUARD_RING_SIZE;

    batch = kcalloc(max, sizeof(*batch), GFP_KERNEL);
    if (!batch)
        return -ENOMEM;

    spin_lock_irqsave(&guard_ring_lock, irq);
    n = guard_ring_count < max ? guard_ring_count : max;
    for (i = 0; i < n; i++) {
        u32 tail = (guard_ring_head + GUARD_RING_SIZE - guard_ring_count) % GUARD_RING_SIZE;
        batch[i] = guard_ring[tail];
        guard_ring_count--;
    }
    spin_unlock_irqrestore(&guard_ring_lock, irq);

    for (i = 0; i < n; i++) {
        if (copy_to_user((void __user *)(uintptr_t)(uevents + (u64)i * sizeof(*batch)), &batch[i],
                         sizeof(*batch))) {
            kfree(batch);
            *written = done;
            return -EFAULT;
        }
        done++;
    }

    kfree(batch);
    *written = done;
    return 0;
}

/* ------------------------------------------------------------------ rules */

static bool guard_verdict_valid(u32 verdict)
{
    return verdict == CSU_SECURITY_VERDICT_RECORD || verdict == CSU_SECURITY_VERDICT_REFUSE ||
           verdict == CSU_SECURITY_VERDICT_TERMINATE;
}

int csu_security_guard_push_user(u32 mode, u64 urules, u32 count)
{
    struct csu_security_rule *in;
    unsigned long irq;
    u32 i;

    if (count > CSU_SECURITY_RULE_MAX)
        return -EINVAL;
    if (mode != CSU_SECURITY_MODE_OBSERVE && mode != CSU_SECURITY_MODE_ENFORCE)
        return -EINVAL;

    in = kcalloc(count ? count : 1, sizeof(*in), GFP_KERNEL);
    if (!in)
        return -ENOMEM;

    if (count && copy_from_user(in, (void __user *)(uintptr_t)urules, count * sizeof(*in))) {
        kfree(in);
        return -EFAULT;
    }

    for (i = 0; i < count; i++) {
        if (!in[i].subject[0] || in[i].subject[CSU_SECURITY_SUBJECT_MAX - 1]) {
            kfree(in);
            return -EINVAL;
        }
        in[i].subject[CSU_SECURITY_SUBJECT_MAX - 1] = '\0';
        if (!guard_verdict_valid(in[i].verdict)) {
            kfree(in);
            return -EINVAL;
        }
    }

    spin_lock_irqsave(&guard_rules_lock, irq);
    memset(guard_rules, 0, sizeof(guard_rules));
    memcpy(guard_rules, in, count * sizeof(*in));
    guard_rule_count = count;
    guard_mode = mode;
    spin_unlock_irqrestore(&guard_rules_lock, irq);

    kfree(in);
    pr_info("security_guard: %u rules, mode %s\n", count,
            mode == CSU_SECURITY_MODE_ENFORCE ? "enforce" : "observe");
    return 0;
}

int csu_security_guard_status_user(u64 uarg)
{
    struct csu_security_status_cmd cmd = { .version = 1 };
    unsigned long irq;
    u32 i;

    BUILD_BUG_ON(sizeof(cmd) != 32);
    spin_lock_irqsave(&guard_rules_lock, irq);
    cmd.mode = guard_mode;
    cmd.guard_verdict = READ_ONCE(guard_module_verdict);
    cmd.block_verdict = READ_ONCE(guard_block_verdict);
    for (i = 0; i < guard_rule_count; i++)
        if (!guard_rules[i].allow)
            cmd.denied_rules++;
    spin_unlock_irqrestore(&guard_rules_lock, irq);
    spin_lock_irqsave(&guard_zero_lock, irq);
    cmd.zero_budget = guard_zero_budget;
    cmd.zero_window = guard_zero_window;
    spin_unlock_irqrestore(&guard_zero_lock, irq);
    return copy_to_user((void __user *)(uintptr_t)uarg, &cmd, sizeof(cmd)) ? -EFAULT : 0;
}

u32 csu_security_guard_mode(void)
{
    return READ_ONCE(guard_mode);
}

u32 csu_security_guard_spoof_mask(void)
{
    return READ_ONCE(guard_spoof_mask);
}

/*
 * Everything the manager can tune, in one ioctl.
 *
 * None of these are compile-time any more: the module blacklist is merged into the kernel's
 * own list on the spot, the verdicts decide what a refusal costs, and the spoof mask says
 * which boot-state properties the kernel may rewrite. A field whose bit is not set keeps its
 * current value, so a caller changing one switch does not have to know the rest.
 */
int csu_security_guard_policy_user(u64 uarg)
{
    struct csu_kernel_policy_cmd cmd;
    char *names = NULL;
    const char *list[CSU_BLACKLIST_MAX];
    unsigned long irq;
    u32 i;

    if (copy_from_user(&cmd, (void __user *)(uintptr_t)uarg, sizeof(cmd)))
        return -EFAULT;

    if (cmd.flags & ~(CSU_KERNEL_POLICY_GUARD_VERDICT | CSU_KERNEL_POLICY_BLOCK_VERDICT |
                      CSU_KERNEL_POLICY_DISK_BUDGET | CSU_KERNEL_POLICY_SPOOF |
                      CSU_KERNEL_POLICY_BLACKLIST))
        return -EINVAL;

    if (cmd.flags & CSU_KERNEL_POLICY_GUARD_VERDICT) {
        if (!guard_verdict_valid(cmd.guard_verdict))
            return -EINVAL;
        WRITE_ONCE(guard_module_verdict, cmd.guard_verdict);
    }
    if (cmd.flags & CSU_KERNEL_POLICY_BLOCK_VERDICT) {
        if (!guard_verdict_valid(cmd.block_verdict))
            return -EINVAL;
        WRITE_ONCE(guard_block_verdict, cmd.block_verdict);
    }
    if (cmd.flags & CSU_KERNEL_POLICY_DISK_BUDGET) {
        WRITE_ONCE(guard_zero_window, cmd.disk_window_sec ? cmd.disk_window_sec : 60);
        WRITE_ONCE(guard_zero_budget, cmd.disk_zero_budget);
        // The counters belong to the old budget; start the new one clean.
        spin_lock_irqsave(&guard_zero_lock, irq);
        guard_zero_bytes = 0;
        guard_zero_window_start = 0;
        spin_unlock_irqrestore(&guard_zero_lock, irq);
        pr_info("security_guard: zero budget %llu bytes per %u s\n", cmd.disk_zero_budget,
                READ_ONCE(guard_zero_window));
    }
    if (cmd.flags & CSU_KERNEL_POLICY_SPOOF) {
        WRITE_ONCE(guard_spoof_mask, cmd.spoof_mask & CSU_SPOOF_ALL);
        pr_info("security_guard: spoof mask 0x%x\n", cmd.spoof_mask & CSU_SPOOF_ALL);
    }
    if (cmd.flags & CSU_KERNEL_POLICY_BLACKLIST) {
        if (cmd.blacklist_count > CSU_BLACKLIST_MAX)
            return -EINVAL;
        if (cmd.blacklist_count) {
            names = kcalloc(cmd.blacklist_count, CSU_BLACKLIST_NAME_MAX, GFP_KERNEL);
            if (!names)
                return -ENOMEM;
            if (copy_from_user(names, (void __user *)(uintptr_t)cmd.blacklist,
                               (size_t)cmd.blacklist_count * CSU_BLACKLIST_NAME_MAX)) {
                kfree(names);
                return -EFAULT;
            }
            for (i = 0; i < cmd.blacklist_count; i++) {
                char *name = names + (size_t)i * CSU_BLACKLIST_NAME_MAX;

                name[CSU_BLACKLIST_NAME_MAX - 1] = '\0';
                if (!name[0]) {
                    kfree(names);
                    return -EINVAL;
                }
                list[i] = name;
            }
        }
        csu_module_blacklist_add(list, cmd.blacklist_count);
        kfree(names);
    }

    return 0;
}

static bool guard_hash_is_set(const u8 *hash)
{
    u32 i;

    for (i = 0; i < CSU_SECURITY_HASH_LEN; i++)
        if (hash[i])
            return true;
    return false;
}

static u32 guard_default_verdict(u32 kind)
{
    if (kind == CSU_SECURITY_KIND_BLOCK)
        return READ_ONCE(guard_block_verdict);
    return READ_ONCE(guard_module_verdict);
}

/*
 * Killing the caller is the whole difference between "refused" and "terminate": the call fails
 * either way, but the program behind it does not get to come back through another door. The
 * signal is delivered asynchronously, so it is queued here rather than waited for.
 */
static void guard_apply_verdict(u32 verdict)
{
    if (verdict != CSU_SECURITY_VERDICT_TERMINATE)
        return;
    send_sig(SIGKILL, current, 1);
}

/*
 * @param name module name (basename without .ko), the power command, or the partition
 * @param hash sha256 prefix, or NULL when it could not be computed
 * @param out_reason the rule that decided, for the audit line
 * @param consumed set when a once rule was used up
 * @param out_verdict CSU_SECURITY_VERDICT_* to carry out when the answer is "no"
 */
static bool guard_decide(u32 kind, const char *name, const u8 *hash, const char **out_reason,
                         bool *consumed, u32 *out_verdict)
{
    unsigned long irq;
    bool allow;
    u32 i;

    *out_reason = "observe";
    *consumed = false;
    *out_verdict = guard_default_verdict(kind);

    // A module load, a power command or a partition write issued by the system itself must never
    // be refused here: a wrong deny during boot is a brick, not a security win. This is answered
    // before the table is consulted, otherwise a deny-all block rule would also refuse vold.
    if ((kind == CSU_SECURITY_KIND_POWER || kind == CSU_SECURITY_KIND_BLOCK) &&
        csu_security_guard_is_system_caller()) {
        *out_reason = "system";
        return true;
    }

    spin_lock_irqsave(&guard_rules_lock, irq);
    for (i = 0; i < guard_rule_count; i++) {
        struct csu_security_rule *rule = &guard_rules[i];

        if (rule->kind != kind)
            continue;
        // "*" is the whole-class subject: it matches every partition, so one rule can close
        // block-device writes without naming each one.
        if (rule->subject[0] && strcmp(rule->subject, "*") != 0 && strcmp(rule->subject, name) != 0)
            continue;
        if (guard_hash_is_set(rule->hash)) {
            if (!hash || memcmp(rule->hash, hash, CSU_SECURITY_HASH_LEN) != 0)
                continue;
        }
        if (rule->flags & CSU_SECURITY_RULE_ONCE) {
            // Consume it here: the next call has to be decided again, from what is left.
            memset(rule->subject, 0, sizeof(rule->subject));
            memset(rule->hash, 0, sizeof(rule->hash));
            rule->kind = 0;
            *consumed = true;
        }
        allow = rule->allow;
        if (rule->verdict)
            *out_verdict = rule->verdict;
        *out_reason = allow ? (*consumed ? "whitelisted-once" : "whitelisted") : "blocked";
        spin_unlock_irqrestore(&guard_rules_lock, irq);
        return allow;
    }
    // Module loads and power commands default to the table mode: observe lets everything
    // through, enforce refuses what the whitelist does not name. A block-device write is a
    // different question - the mode has nothing to ask a caller that never came through su -
    // so it defaults to allowed and is refused only by a block rule that says so. Arming the
    // gate therefore adds such a rule instead of flipping the mode the module half uses.
    if (kind == CSU_SECURITY_KIND_BLOCK) {
        spin_unlock_irqrestore(&guard_rules_lock, irq);
        return true;
    }
    allow = guard_mode != CSU_SECURITY_MODE_ENFORCE;
    if (!allow)
        *out_reason = "not-whitelisted";
    spin_unlock_irqrestore(&guard_rules_lock, irq);
    return allow;
}

bool csu_security_guard_is_system_caller(void)
{
    static const char *const comms[] = { "init", "system_server", "update_engine", "vold", "ueventd", "logd" };
    char comm[TASK_COMM_LEN];
    u32 i;

    get_task_comm(comm, current);
    for (i = 0; i < ARRAY_SIZE(comms); i++)
        if (strcmp(comm, comms[i]) == 0)
            return true;

    // A renamed task (e.g. "main" inside init) still has the executable path.
    if (current->mm && current->mm->exe_file) {
        char *path = kmalloc(PATH_MAX, GFP_ATOMIC);
        char *p;

        if (path) {
            p = d_path(&current->mm->exe_file->f_path, path, PATH_MAX);
            if (!IS_ERR(p)) {
                bool system = !strncmp(p, "/system/bin/init", 16) || !strncmp(p, "/system/bin/vold", 16) ||
                              !strncmp(p, "/system/bin/update_engine", 25);
                kfree(path);
                if (system)
                    return true;
            } else {
                kfree(path);
            }
        }
    }
    return false;
}

/* ------------------------------------------------------------------ hashing */

static bool guard_hash_user(const void __user *umod, unsigned long len, u8 out[CSU_SECURITY_HASH_LEN])
{
    struct guard_sha256 c;
    u8 chunk[1024];
    u8 digest[32];
    unsigned long left = len;
    unsigned long off = 0;

    if (!umod || !len)
        return false;

    guard_sha256_init(&c);
    while (left) {
        u32 take = left > sizeof(chunk) ? sizeof(chunk) : (u32)left;
        if (copy_from_user(chunk, (const u8 __user *)umod + off, take))
            return false;
        guard_sha256_update(&c, chunk, take);
        off += take;
        left -= take;
    }
    guard_sha256_final(&c, digest);
    memcpy(out, digest, CSU_SECURITY_HASH_LEN);
    return true;
}

static bool guard_hash_file(struct file *file, u8 out[CSU_SECURITY_HASH_LEN])
{
    struct guard_sha256 c;
    u8 chunk[1024];
    u8 digest[32];
    loff_t pos = 0;
    ssize_t n;

    if (!file)
        return false;

    guard_sha256_init(&c);
    for (;;) {
        n = kernel_read(file, chunk, sizeof(chunk), &pos);
        if (n <= 0)
            break;
        guard_sha256_update(&c, chunk, (u32)n);
        if (n < (ssize_t)sizeof(chunk))
            break;
    }
    if (pos == 0)
        return false;
    guard_sha256_final(&c, digest);
    memcpy(out, digest, CSU_SECURITY_HASH_LEN);
    return true;
}

static void guard_module_name(const char *path, const char __user *uargs, char out[CSU_SECURITY_SUBJECT_MAX])
{
    char args[128];
    const char *base;
    size_t len;

    out[0] = '\0';
    if (uargs && !strncpy_from_user(args, uargs, sizeof(args)) && strstr(args, "name=")) {
        const char *name = strstr(args, "name=") + 5;
        const char *end = name;

        while (*end && *end != ',' && *end != ' ')
            end++;
        len = (size_t)(end - name);
        if (len && len < CSU_SECURITY_SUBJECT_MAX) {
            memcpy(out, name, len);
            out[len] = '\0';
            return;
        }
    }
    if (!path || !path[0])
        return;

    base = strrchr(path, '/');
    base = base ? base + 1 : path;
    strscpy(out, base, CSU_SECURITY_SUBJECT_MAX);
    len = strlen(out);
    if (len > 3 && !strcmp(out + len - 3, ".ko"))
        out[len - 3] = '\0';
}

/* ------------------------------------------------------------------ hooks */

long csu_security_guard_module(int orig_nr, const struct pt_regs *regs)
{
    char *path;
    char name[CSU_SECURITY_SUBJECT_MAX];
    char comm[TASK_COMM_LEN];
    u8 hash[CSU_SECURITY_HASH_LEN];
    const char *reason;
    bool have_hash = false;
    bool allow, consumed;
    u32 verdict;
    u32 flags = 0;
    long ret;

    path = kzalloc(PATH_MAX, GFP_KERNEL);
    if (!path)
        return -ENOMEM;
    memset(hash, 0, sizeof(hash));

    if (orig_nr == __NR_finit_module) {
        int fd = (int)PT_REGS_SYSCALL_PARM1(regs);
        const char __user *uargs = (const char __user *)PT_REGS_PARM2(regs);
        struct fd f = fdget(fd);
        struct file *file = fd_file(f);

        if (file) {
            char *p = d_path(&file->f_path, path, PATH_MAX);
            if (!IS_ERR(p))
                memmove(path, p, strlen(p) + 1);
            else
                path[0] = '\0';
            if (!csu_security_guard_is_system_caller())
                have_hash = guard_hash_file(file, hash);
            fdput(f);
        }
        guard_module_name(path, uargs, name);
    } else {
        const void __user *umod = (const void __user *)PT_REGS_SYSCALL_PARM1(regs);
        unsigned long len = (unsigned long)PT_REGS_PARM2(regs);
        const char __user *uargs = (const char __user *)PT_REGS_PARM3(regs);

        have_hash = guard_hash_user(umod, len, hash);
        guard_module_name(NULL, uargs, name);
        if (!name[0])
            strscpy(name, "init_module", sizeof(name));
    }

    if (!have_hash)
        flags |= CSU_SECURITY_EVENT_NO_HASH;

    get_task_comm(comm, current);
    allow = guard_decide(CSU_SECURITY_KIND_MODULE, name, have_hash ? hash : NULL, &reason, &consumed,
                         &verdict);
    guard_record(CSU_SECURITY_KIND_MODULE, comm, name[0] ? name : path, allow, reason,
                 flags | (consumed ? CSU_SECURITY_EVENT_ONCE : 0));

    if (allow) {
        kfree(path);
        return csu_syscall_table[orig_nr](regs);
    }

    pr_info("security_guard: refused module %s from %s\n", name, comm);
    guard_apply_verdict(verdict);
    ret = -EPERM;
    kfree(path);
    return ret;
}

long csu_security_guard_reboot(int orig_nr, const struct pt_regs *regs)
{
    unsigned int magic1 = (unsigned int)PT_REGS_SYSCALL_PARM1(regs);
    unsigned int magic2 = (unsigned int)PT_REGS_PARM2(regs);
    unsigned int cmd = (unsigned int)PT_REGS_PARM3(regs);
    const char *subject;
    const char *reason;
    char comm[TASK_COMM_LEN];
    bool allow, consumed;
    u32 verdict;

    // The fd-installation supercall is not a reboot; the kprobe has already queued the descriptor
    // install, so the syscall still has to run (and reject the magic arguments) as it always did.
    if (magic1 == CSU_INSTALL_MAGIC1 && magic2 == CSU_INSTALL_MAGIC2)
        return csu_syscall_table[orig_nr](regs);

    subject = (cmd == LINUX_REBOOT_CMD_POWER_OFF || cmd == LINUX_REBOOT_CMD_HALT) ? "poweroff" : "reboot";

    get_task_comm(comm, current);
    allow = guard_decide(CSU_SECURITY_KIND_POWER, subject, NULL, &reason, &consumed, &verdict);
    guard_record(CSU_SECURITY_KIND_POWER, comm, subject, allow, reason,
                 consumed ? CSU_SECURITY_EVENT_ONCE : 0);

    if (allow)
        return csu_syscall_table[orig_nr](regs);

    pr_info("security_guard: refused %s from %s\n", subject, comm);
    guard_apply_verdict(verdict);
    return -EPERM;
}

/*
 * Block-device writes. The LSM hook asks here, so a partition stays protected even when the
 * writer never passes through su: the table, the mode and the audit ring are the same ones the
 * module and power paths use.
 */
bool csu_security_guard_block_write(const char *name)
{
    const char *reason;
    char comm[TASK_COMM_LEN];
    bool allow, consumed;
    u32 verdict;

    if (!name || !name[0])
        return true;

    get_task_comm(comm, current);
    allow = guard_decide(CSU_SECURITY_KIND_BLOCK, name, NULL, &reason, &consumed, &verdict);
    guard_record(CSU_SECURITY_KIND_BLOCK, comm, name, allow, reason,
                 consumed ? CSU_SECURITY_EVENT_ONCE : 0);
    if (!allow) {
        pr_info("security_guard: refused write to %s from %s\n", name, comm);
        guard_apply_verdict(verdict);
    }
    return allow;
}

/* ------------------------------------------------------------------ zero budget */

bool csu_security_guard_zero_armed(void)
{
    return READ_ONCE(guard_zero_budget) != 0;
}

/*
 * @param name the partition the bytes are going to
 * @param bytes zero-filled bytes this task is about to write
 *
 * The window is a plain bucket: it starts at the first counted write after it expired. A
 * budget of 0 disarms the whole check, which is the default.
 */
bool csu_security_guard_zero_write(const char *name, u64 bytes)
{
    unsigned long irq;
    u64 now, start, used, budget;
    bool allow = true;

    if (!name || !name[0] || !bytes)
        return true;

    budget = READ_ONCE(guard_zero_budget);
    if (!budget)
        return true;

    if (csu_security_guard_is_system_caller())
        return true;

    now = ktime_get_ns();
    spin_lock_irqsave(&guard_zero_lock, irq);
    start = guard_zero_window_start;
    if (!start || now - start > (u64)READ_ONCE(guard_zero_window) * NSEC_PER_SEC) {
        guard_zero_window_start = now;
        guard_zero_bytes = 0;
    }
    used = guard_zero_bytes + bytes;
    if (used <= budget)
        guard_zero_bytes = used;
    else
        allow = false;
    spin_unlock_irqrestore(&guard_zero_lock, irq);

    if (!allow) {
        char comm[TASK_COMM_LEN];
        u32 verdict = guard_default_verdict(CSU_SECURITY_KIND_BLOCK);

        get_task_comm(comm, current);
        guard_record(CSU_SECURITY_KIND_BLOCK, comm, name, false, "zero-budget", 0);
        pr_info("security_guard: %s wrote %llu zero bytes to %s, over the %llu byte budget\n", comm,
                bytes, name, budget);
        guard_apply_verdict(verdict);
    }

    return allow;
}

/* ------------------------------------------------------------------ init */

void __init csu_security_guard_init(void)
{
    memset(guard_rules, 0, sizeof(guard_rules));
    guard_rule_count = 0;
    guard_mode = CSU_SECURITY_MODE_OBSERVE;
    guard_zero_budget = 0;
    guard_zero_window = 60;
    guard_zero_bytes = 0;
    guard_zero_window_start = 0;
    guard_module_verdict = CSU_SECURITY_VERDICT_RECORD;
    guard_block_verdict = CSU_SECURITY_VERDICT_RECORD;
    guard_spoof_mask = CSU_SPOOF_ALL;
    pr_info("security_guard: observe until csud pushes a policy\n");
}

void __exit csu_security_guard_exit(void)
{
    memset(guard_rules, 0, sizeof(guard_rules));
    guard_rule_count = 0;
}
