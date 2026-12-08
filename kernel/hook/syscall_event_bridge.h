#ifndef __CSU_H_SYSCALL_EVENT_BRIDGE
#define __CSU_H_SYSCALL_EVENT_BRIDGE

#include <asm/ptrace.h>

long csu_hook_newfstatat(int orig_nr, const struct pt_regs *regs);
long csu_hook_faccessat(int orig_nr, const struct pt_regs *regs);
long csu_hook_execve(int orig_nr, const struct pt_regs *regs);
long csu_hook_execveat(int orig_nr, const struct pt_regs *regs);
long csu_hook_setresuid(int orig_nr, const struct pt_regs *regs);

void csu_stop_csud_execve_hook(void);

#endif // __CSU_H_SYSCALL_EVENT_BRIDGE
