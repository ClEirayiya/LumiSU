#ifndef __CSU_UAPI_FEATURE_H
#define __CSU_UAPI_FEATURE_H

enum csu_feature_id {
    CSU_FEATURE_SU_COMPAT = 0,
    CSU_FEATURE_KERNEL_UMOUNT = 1,
    CSU_FEATURE_SULOG = 2,
    CSU_FEATURE_ADB_ROOT = 3,
    CSU_FEATURE_SELINUX_HIDE = 4,
    // 5 was webview_zygote_umount (v3.3.0), keep it unused so stale configs don't apply
    CSU_FEATURE_SHELL_SU_ADB_ONLY = 6,
    CSU_FEATURE_BOOT_STATE_SPOOF = 7,
    CSU_FEATURE_SUSFS = 8,
    // 9 was app_hide, removed in v3.6.0; keep it unused so stale configs don't apply
    CSU_FEATURE_SPOOF_MASK = 10,

    CSU_FEATURE_MAX
};

#endif
