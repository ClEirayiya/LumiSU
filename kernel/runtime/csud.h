#ifndef __CSU_H_CSUD
#define __CSU_H_CSUD

#include <asm/syscall.h>

#define CSUD_PATH "/data/adb/csud"

void csu_csud_init();
void csu_csud_exit();

void csu_execve_hook_csud(const struct pt_regs *regs);
void csu_execveat_hook_csud(const struct pt_regs *regs);
void csu_stop_input_hook_runtime(void);

#endif
