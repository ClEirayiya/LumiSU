#ifndef __CSU_H_SECURITY_GUARD
#define __CSU_H_SECURITY_GUARD

#include <linux/ptrace.h>
#include <linux/types.h>

/*
 * Module loads, power commands and block-device writes, decided in the kernel.
 *
 * csud owns the policy files. It pushes the table, the tunables and drains the ring through the
 * three security ioctls; nothing here reads a file, because at early boot there is no VFS
 * context for one.
 *
 * Default until csud pushes anything: observe, i.e. allow and record. A wrong deny at this layer
 * means the device does not boot, so the safe direction is the default one.
 */
void csu_security_guard_init(void);
void csu_security_guard_exit(void);

/*
 * The syscall hooks run the original syscall themselves and return its result; a negative
 * errno refuses it. Returning 0 without calling the original would swallow the syscall.
 */
long csu_security_guard_module(int orig_nr, const struct pt_regs *regs);
long csu_security_guard_reboot(int orig_nr, const struct pt_regs *regs);

/* Whether this task is a system component that must never be refused. */
bool csu_security_guard_is_system_caller(void);

/*
 * A block-device write, decided with the same table and recorded in the same ring.
 * Returns true when the write may proceed. The kernel-side block guard calls this from
 * security_file_permission, where a refusal is -EPERM on the write itself.
 */
bool csu_security_guard_block_write(const char *name);

/*
 * The zero-fill budget: @bytes of zero-filled data heading for @name, counted against the
 * budget the manager set. Returns false when this write is over it; the caller then refuses
 * the bio. [csu_security_guard_zero_armed] lets the write path skip the accounting entirely
 * while the budget is 0, which is the default.
 */
bool csu_security_guard_zero_armed(void);
bool csu_security_guard_zero_write(const char *name, u64 bytes);

/* Which boot-state properties the kernel may rewrite, as CSU_SPOOF_* bits. */
u32 csu_security_guard_spoof_mask(void);

/* ioctl bodies: the caller's arguments are user addresses, validated here. */
int csu_security_guard_push_user(u32 mode, u64 urules, u32 count);
int csu_security_guard_pull_user(u64 uevents, u32 max, u32 *written);
int csu_security_guard_policy_user(u64 uarg);
int csu_security_guard_status_user(u64 uarg);
u32 csu_security_guard_mode(void);

#endif // __CSU_H_SECURITY_GUARD
