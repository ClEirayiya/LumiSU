#ifndef __CSU_H_SUCOMPAT
#define __CSU_H_SUCOMPAT
#include <asm/ptrace.h>
#include <linux/types.h>

extern bool csu_su_compat_enabled;

void csu_sucompat_init(void);
void csu_sucompat_exit(void);

// Handler functions exported for hook_manager
long csu_handle_faccessat_sucompat(int orig_nr, struct pt_regs *regs);
long csu_handle_stat_sucompat(int orig_nr, struct pt_regs *regs);
long csu_handle_execve_sucompat(const char __user **filename_user, int orig_nr, struct pt_regs *regs);
long csu_handle_execveat_sucompat(const char __user **filename_user, int orig_nr, struct pt_regs *regs);

#endif
