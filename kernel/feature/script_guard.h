/* SPDX-License-Identifier: GPL-2.0 */
#ifndef __CSU_H_SCRIPT_GUARD
#define __CSU_H_SCRIPT_GUARD

#include <linux/types.h>

struct pt_regs;
struct task_struct;

void csu_script_guard_init(void);
void csu_script_guard_exit(void);
bool csu_script_guard_enabled(void);
/* Preserve every established external source chain across later UID changes. */
bool csu_script_guard_needs_mark(struct task_struct *task);
struct csu_script_origin;
/* Reserve before changing credentials; publish only after a successful commit. */
int csu_script_guard_prepare_grant(u32 source_uid, struct csu_script_origin **reserved);
void csu_script_guard_commit_grant(struct csu_script_origin *reserved);
void csu_script_guard_abort_grant(struct csu_script_origin *reserved);
/* The hook is a normal syscall body, never a tracepoint or kprobe callback. */
int csu_script_guard_exec(const struct pt_regs *regs, bool execveat);
long csu_script_guard_clone(int orig_nr, const struct pt_regs *regs);
long csu_script_guard_ioctl(unsigned int cmd, void __user *arg);

#endif /* __CSU_H_SCRIPT_GUARD */
