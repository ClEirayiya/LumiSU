//
// Created by weishu on 2022/12/9.
//

#ifndef CLAUDSU_CSU_H
#define CLAUDSU_CSU_H

#include <cstdint>
#include <sys/ioctl.h>
#include <sys/prctl.h>
#include <utility>

#include "uapi/csu.h"

uint32_t get_kernel_uapi_version();

uint32_t get_manager_uapi_version();

uint32_t get_version();

bool uid_should_umount(int uid);

bool is_safe_mode();

bool is_lkm_mode();

bool is_lkm_bundled();

bool is_late_load_mode();

bool is_manager();

bool is_pr_build();

// True while the running kernel still carries the concealment feature that was
// removed in 3.6.0. The manager shows a "update the kernel" notice for it.
bool kernel_has_concealment();

using p_key_t = char[CSU_MAX_PACKAGE_NAME];

bool set_app_profile(const app_profile *profile);

int get_app_profile(app_profile *profile);

// Su compat
bool set_su_enabled(bool enabled);

bool is_su_enabled();

// Kernel umount
bool set_kernel_umount_enabled(bool enabled);

bool is_kernel_umount_enabled();

// SELinux hide
int set_selinux_hide_enabled(bool enabled);

bool is_selinux_hide_enabled();

bool get_allow_list(struct csu_new_get_allow_list_cmd *);

// ClaudSU never implemented the prctl-based probe that upstream KernelSU answers,
// so there is no legacy channel to fall back to: on a KernelSU-only device that
// probe reports a positive version and makes the manager believe ClaudSU is loaded.

#endif //CLAUDSU_CSU_H
