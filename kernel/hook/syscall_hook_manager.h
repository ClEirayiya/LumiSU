#ifndef __CSU_H_HOOK_MANAGER
#define __CSU_H_HOOK_MANAGER

#include <asm/ptrace.h>

// Hook manager initialization and cleanup
void csu_syscall_hook_manager_init(void);
void csu_syscall_hook_manager_exit(void);

#endif
