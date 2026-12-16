#ifndef __CSU_H_HOOK_MANAGER
#define __CSU_H_HOOK_MANAGER

#include <asm/ptrace.h>
#include <linux/types.h>

// Hook manager initialization and cleanup
void csu_syscall_hook_manager_init(void);
void csu_syscall_hook_manager_exit(void);
/* Registration state, not a promise of compat/interpreter coverage. */
bool csu_syscall_hook_manager_ready(void);

#endif
