#ifndef __CSU_H_SELINUX_HIDE
#define __CSU_H_SELINUX_HIDE

void csu_selinux_hide_init();
void csu_selinux_hide_exit();
void csu_selinux_hide_drop_backup_if_unused();
void csu_selinux_hide_handle_second_stage();
void csu_selinux_hide_handle_post_fs_data();

#endif
