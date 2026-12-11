#ifndef __CSU_H_BOOT_STATE_SPOOF
#define __CSU_H_BOOT_STATE_SPOOF

#include <linux/types.h>

void csu_boot_state_spoof_init(void);
void csu_boot_state_spoof_exit(void);

// Fill a struct csu_spoof_probe_cmd for user space: which buffers this kernel
// still exposes, which properties currently carry their unhealthy value, which
// of them this build can rewrite, and the androidboot.* keys it has never seen.
// Returns 0 or a negative errno; the argument is a user pointer.
int csu_boot_state_spoof_probe_user(u64 uarg);

#endif
