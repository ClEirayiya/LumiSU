#ifndef __CSU_H_CSUD_BOOT
#define __CSU_H_CSUD_BOOT

#include <linux/types.h>

void on_post_fs_data(void);
void on_module_mounted(void);
void on_boot_completed(void);

bool csu_is_safe_mode(void);

int nuke_ext4_sysfs(const char *mnt);

extern bool csu_module_mounted;
extern bool csu_boot_completed;

#endif // __CSU_H_CSUD_BOOT
