#ifndef __CSU_H_CSU_CORE
#define __CSU_H_CSU_CORE

#include <linux/init.h>
#include <linux/types.h>

void csu_setuid_hook_init(void);
void csu_setuid_hook_exit(void);

// Handler functions for hook_manager
int csu_handle_setresuid(uid_t old_uid, uid_t new_uid);

#endif
