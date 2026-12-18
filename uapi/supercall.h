#ifndef __CSU_UAPI_SUPERCALL_H
#define __CSU_UAPI_SUPERCALL_H

#include <linux/ioctl.h>
#include <linux/types.h>

#include "uapi/app_profile.h"

// 2: allowlist v4 root profile flags
// 3: scoped su-session driver fd
// 4: add CSU_GET_INFO_FLAG_BUNDLED
// 5: add EVENT_SERVICES with a start/skip result
// 6: add CSU_IOCTL_LOOKUP_SYMBOLS and CSU_GET_INFO_FLAG_PREINIT; modules.rc and preinit may live under /metadata/vold/csu
// 7: install magic is ClaudSU-specific; upstream KernelSU's 0xDEADBEEF/0xCAFEBABE
//    made ClaudSU detection succeed on a device that only had KernelSU loaded
// 8: add CSU_IOCTL_DUMP_HIDE_RULES and the app_hide feature (both removed later)
// 9: add CSU_IOCTL_SET_HIDE_RULES so the concealment list is editable at runtime
//    (also removed; the feature was dropped, so 23 and 24 are unused)
// 10: csu_security_rule gained a verdict field, so a rule can refuse instead of only naming what is allowed
// 11: rules carry a verdict, and CSU_IOCTL_KERNEL_POLICY carries the tunables the manager edits
//     (verdicts, zero-write budget, spoof targets, module blacklist): policy stops being compiled in
static const __u32 KERNEL_SU_UAPI_VERSION = 11;

/* Magic numbers for reboot hook to install fd.
 * These must never equal upstream KernelSU's 0xDEADBEEF/0xCAFEBABE: the reboot
 * and prctl probes are indistinguishable when both implementations answer the
 * same magic, which makes a KernelSU-only device report "ClaudSU already loaded". */
static const __u32 CSU_INSTALL_MAGIC1 = 0x43535501; /* 'C' 'S' 'U' 0x01 */
static const __u32 CSU_INSTALL_MAGIC2 = 0x43535502; /* 'C' 'S' 'U' 0x02 */

struct csu_become_daemon_cmd {
    __u8 token[65]; /* Input: daemon token (null-terminated) */
};

static const __u32 EVENT_POST_FS_DATA = 1;
static const __u32 EVENT_BOOT_COMPLETED = 2;
static const __u32 EVENT_MODULE_MOUNTED = 3;
static const __u32 EVENT_SERVICES = 4;

static const __u32 CSU_GET_INFO_FLAG_LKM = (1U << 0);
static const __u32 CSU_GET_INFO_FLAG_MANAGER = (1U << 1);
static const __u32 CSU_GET_INFO_FLAG_LATE_LOAD = (1U << 2);
static const __u32 CSU_GET_INFO_FLAG_PR_BUILD = (1U << 3);
static const __u32 CSU_GET_INFO_FLAG_BUNDLED = (1U << 4);
/* The preinit runner will run module preinit actions on boot */
static const __u32 CSU_GET_INFO_FLAG_PREINIT = (1U << 5);
/* The kernel was built after the concealment feature was dropped (3.6.0). A
 * kernel without this bit still installs the app_hide syscall hooks, and the
 * manager asks the owner to flash the current boot image. */
static const __u32 CSU_GET_INFO_FLAG_NO_CONCEALMENT = (1U << 6);

struct csu_get_info_cmd {
    __u32 version; /* Output: KERNEL_SU_VERSION */
    __u32 flags; /* Output: CSU_GET_INFO_FLAG_* bits */
    __u32 features; /* Output: max feature ID supported */
    __u32 uapi_version; /* Output: KERNEL_SU_UAPI_VERSION */
};

struct csu_get_info_legacy_cmd {
    __u32 version; /* Output: KERNEL_SU_VERSION */
    __u32 flags; /* Output: CSU_GET_INFO_FLAG_* bits */
    __u32 features; /* Output: max feature ID supported */
};

struct csu_report_event_cmd {
    __u32 event; /* Input: EVENT_POST_FS_DATA, EVENT_BOOT_COMPLETED, etc. */
};

struct csu_set_sepolicy_cmd {
    __u64 data_len; /* Input: bytes of serialized command payload */
    __aligned_u64 data; /* Input: pointer to serialized payload */
};

struct csu_sepolicy_cmd_hdr {
    __u32 cmd; /* Input: command type, CMD_* */
    __u32 subcmd; /* Input: command subtype */
};
/*
 * After each csu_sepolicy_cmd_hdr, command arguments are encoded sequentially as:
 * [u32 len][len bytes][\0], where len excludes the trailing '\0'.
 * len == 0 represents ALL.
 * Argument count is derived from cmd:
 * CSU_SEPOLICY_CMD_NORMAL_PERM=4, CSU_SEPOLICY_CMD_XPERM=5,
 * CSU_SEPOLICY_CMD_TYPE_STATE=1, CSU_SEPOLICY_CMD_TYPE=2,
 * CSU_SEPOLICY_CMD_TYPE_ATTR=2, CSU_SEPOLICY_CMD_ATTR=1,
 * CSU_SEPOLICY_CMD_TYPE_TRANSITION=5, CSU_SEPOLICY_CMD_TYPE_CHANGE=4,
 * CSU_SEPOLICY_CMD_GENFSCON=3.
 */

struct csu_check_safemode_cmd {
    __u8 in_safe_mode; /* Output: true if in safe mode, false otherwise */
};

/* deprecated */
struct csu_get_allow_list_cmd {
    __u32 uids[128]; /* Output: array of allowed/denied UIDs */
    __u32 count; /* Output: number of UIDs in array */
    __u8 allow; /* Input: true for allow list, false for deny list */
};

struct csu_new_get_allow_list_cmd {
    __u16 count; /* Input / Output: number of UIDs in array */
    __u16 total_count; /* Output: total number of UIDs in requested list */
    __u32 uids[0]; /* Output: array of allowed/denied UIDs */
};

struct csu_uid_granted_root_cmd {
    __u32 uid; /* Input: target UID to check */
    __u8 granted; /* Output: true if granted, false otherwise */
};

struct csu_uid_should_umount_cmd {
    __u32 uid; /* Input: target UID to check */
    __u8 should_umount; /* Output: true if should umount, false otherwise */
};

struct csu_get_manager_appid_cmd {
    __u32 appid; /* Output: manager app id */
};

struct csu_get_app_profile_cmd {
    struct app_profile profile; /* Input/Output: app profile structure */
};

struct csu_set_app_profile_cmd {
    struct app_profile profile; /* Input: app profile structure */
};

struct csu_get_feature_cmd {
    __u32 feature_id; /* Input: feature ID (enum csu_feature_id) */
    __u64 value; /* Output: feature value/state */
    __u8 supported; /* Output: CSU_FEATURE_FLAG_* bits, 0 if feature is not supported */
};

#define CSU_FEATURE_FLAG_SUPPORTED (1 << 0)
/* Value is forced by boot config (force_feature param), SET_FEATURE is refused */
#define CSU_FEATURE_FLAG_FORCED (1 << 1)

struct csu_set_feature_cmd {
    __u32 feature_id; /* Input: feature ID (enum csu_feature_id) */
    __u64 value; /* Input: feature value/state to set */
};

struct csu_get_wrapper_fd_cmd {
    __u32 fd; /* Input: userspace fd */
    __u32 flags; /* Input: flags of userspace fd */
};

struct csu_manage_mark_cmd {
    __u32 operation; /* Input: CSU_MARK_* */
    __s32 pid; /* Input: target pid (0 for all processes) */
    __u32 result; /* Output: for get operation - mark status or reg_count */
};

static const __u32 CSU_MARK_GET = 1;
static const __u32 CSU_MARK_MARK = 2;
static const __u32 CSU_MARK_UNMARK = 3;
static const __u32 CSU_MARK_REFRESH = 4;

struct csu_nuke_ext4_sysfs_cmd {
    __aligned_u64 arg; /* Input: mnt pointer */
};

struct csu_add_try_umount_cmd {
    __aligned_u64 arg; /* char ptr, this is the mountpoint */
    __u32 flags; /* this is the flag we use for it */
    __u8 mode; /* denotes what to do with it 0:wipe_list 1:add_to_list 2:delete_entry */
};

struct csu_get_sulog_fd_cmd {
    __u32 flags; /* Input: reserved for future use, must be 0 */
};

/*
 * Batch kernel image symbol lookup. Returns the number of symbols found; the
 * address of a symbol that does not exist in the running kernel is set to 0.
 * Matches like csuinit's /proc/kallsyms walk: a kernel symbol name is cut at
 * its first '$', else at ".llvm.", and the first match in kallsyms order wins.
 * Module symbols are never returned.
 */
struct csu_lookup_symbols_cmd {
    __aligned_u64 names; /* Input: user pointer to `count` user pointers to null-terminated names */
    __aligned_u64 addrs; /* Output: user pointer to `count` __u64 symbol addresses */
    __u32 count; /* Input: number of symbols, at most CSU_LOOKUP_SYMBOLS_MAX */
    __u32 flags; /* Input: reserved for future use, must be 0 */
};

static const __u32 CSU_LOOKUP_SYMBOLS_MAX = 1024;

static const __u8 CSU_UMOUNT_WIPE = 0; /* ignore everything and wipe list */
static const __u8 CSU_UMOUNT_ADD = 1; /* add entry (path + flags) */
static const __u8 CSU_UMOUNT_DEL = 2; /* delete entry, strcmp */

/* IOCTL command definitions */
static const __u32 CSU_IOCTL_GRANT_ROOT = _IOC(_IOC_NONE, 'K', 1, 0);
static const __u32 CSU_IOCTL_GET_INFO = _IOR('K', 2, struct csu_get_info_cmd);
/* deprecated */
static const __u32 CSU_IOCTL_GET_INFO_LEGACY = _IOC(_IOC_READ, 'K', 2, 0);
static const __u32 CSU_IOCTL_REPORT_EVENT = _IOC(_IOC_WRITE, 'K', 3, 0);
static const __u32 CSU_IOCTL_SET_SEPOLICY = _IOC(_IOC_READ | _IOC_WRITE, 'K', 4, 0);
static const __u32 CSU_IOCTL_CHECK_SAFEMODE = _IOC(_IOC_READ, 'K', 5, 0);
/* deprecated */
static const __u32 CSU_IOCTL_GET_ALLOW_LIST = _IOC(_IOC_READ | _IOC_WRITE, 'K', 6, 0);
/* deprecated */
static const __u32 CSU_IOCTL_GET_DENY_LIST = _IOC(_IOC_READ | _IOC_WRITE, 'K', 7, 0);
static const __u32 CSU_IOCTL_NEW_GET_ALLOW_LIST = _IOWR('K', 6, struct csu_new_get_allow_list_cmd);
static const __u32 CSU_IOCTL_NEW_GET_DENY_LIST = _IOWR('K', 7, struct csu_new_get_allow_list_cmd);
static const __u32 CSU_IOCTL_UID_GRANTED_ROOT = _IOC(_IOC_READ | _IOC_WRITE, 'K', 8, 0);
static const __u32 CSU_IOCTL_UID_SHOULD_UMOUNT = _IOC(_IOC_READ | _IOC_WRITE, 'K', 9, 0);
static const __u32 CSU_IOCTL_GET_MANAGER_APPID = _IOC(_IOC_READ, 'K', 10, 0);
static const __u32 CSU_IOCTL_GET_APP_PROFILE = _IOC(_IOC_READ | _IOC_WRITE, 'K', 11, 0);
static const __u32 CSU_IOCTL_SET_APP_PROFILE = _IOC(_IOC_WRITE, 'K', 12, 0);
static const __u32 CSU_IOCTL_GET_FEATURE = _IOC(_IOC_READ | _IOC_WRITE, 'K', 13, 0);
static const __u32 CSU_IOCTL_SET_FEATURE = _IOC(_IOC_WRITE, 'K', 14, 0);
static const __u32 CSU_IOCTL_GET_WRAPPER_FD = _IOC(_IOC_WRITE, 'K', 15, 0);
static const __u32 CSU_IOCTL_MANAGE_MARK = _IOC(_IOC_READ | _IOC_WRITE, 'K', 16, 0);
static const __u32 CSU_IOCTL_NUKE_EXT4_SYSFS = _IOC(_IOC_WRITE, 'K', 17, 0);
static const __u32 CSU_IOCTL_ADD_TRY_UMOUNT = _IOC(_IOC_WRITE, 'K', 18, 0);
static const __u32 CSU_IOCTL_SET_INIT_PGRP = _IO('K', 19);
static const __u32 CSU_IOCTL_GET_SULOG_FD = _IOW('K', 20, struct csu_get_sulog_fd_cmd);
static const __u32 CSU_IOCTL_DISABLE_ESCAPE_TO_ROOT = _IO('K', 21);
static const __u32 CSU_IOCTL_LOOKUP_SYMBOLS = _IOW('K', 22, struct csu_lookup_symbols_cmd);

/*
 * Security console (module loads and power commands).
 *
 * The kernel keeps an in-memory table and a ring of decisions; csud pushes the table and drains
 * the ring through the two ioctls below. The kernel never reads a policy file: at early boot there
 * is no VFS context for it.
 *
 * default: until csud pushes anything the kernel runs in observe mode, i.e. it allows and records.
 * That is deliberate - a wrong deny here means the device does not boot.
 */
#define CSU_SECURITY_KIND_MODULE 1
#define CSU_SECURITY_KIND_POWER 2
#define CSU_SECURITY_KIND_BLOCK 3

#define CSU_SECURITY_MODE_OBSERVE 0
#define CSU_SECURITY_MODE_ENFORCE 1

#define CSU_SECURITY_RULE_MAX 64
#define CSU_SECURITY_SUBJECT_MAX 64
#define CSU_SECURITY_HASH_LEN 16
#define CSU_SECURITY_EVENT_SUBJECT_MAX 160
#define CSU_SECURITY_EVENT_REASON_MAX 32
#define CSU_SECURITY_EVENT_COMM_MAX 16

/* The rule only matches one call; the kernel clears it when it is used. */
#define CSU_SECURITY_RULE_ONCE (1U << 0)
/* The event could not hash the module image (anonymous fd on a kernel without kernel_read). */
#define CSU_SECURITY_EVENT_NO_HASH (1U << 0)
/* The event consumed a once rule. */
#define CSU_SECURITY_EVENT_ONCE (1U << 1)

/*
 * What to do when this rule matches. A verdict is a stronger answer than `allow`: `allow`
 * says whether the call may run, a verdict says what happens to the caller when it may not.
 * Record is the default and the only one a stock policy uses.
 */
#define CSU_SECURITY_VERDICT_RECORD 0
#define CSU_SECURITY_VERDICT_REFUSE 1
#define CSU_SECURITY_VERDICT_TERMINATE 2

struct csu_security_rule {
    __u32 kind;
    __u32 flags;
    /* 1 whitelists, 0 refuses. A table of allow-only rules could not express the block
     * gate: `block` has to refuse a write, and a mode flag cannot say that for a class
     * that never passes through su. */
    __u32 allow;
    /* CSU_SECURITY_VERDICT_*; RECORD means derive the action from allow and the class. */
    __u32 verdict;
    __u8 hash[CSU_SECURITY_HASH_LEN];
    char subject[CSU_SECURITY_SUBJECT_MAX];
};

struct csu_security_push_cmd {
    __u32 mode; /* CSU_SECURITY_MODE_* */
    __u32 count;
    __aligned_u64 rules; /* struct csu_security_rule[count] */
};

struct csu_security_event {
    __u64 ts_ns;
    __u32 kind;
    __u32 uid;
    __u32 pid;
    __u32 allow;
    __u32 flags;
    char comm[CSU_SECURITY_EVENT_COMM_MAX];
    char subject[CSU_SECURITY_EVENT_SUBJECT_MAX];
    char reason[CSU_SECURITY_EVENT_REASON_MAX];
};

struct csu_security_pull_cmd {
    __u32 max;   /* in: capacity of the events array */
    __u32 count; /* out: events written, oldest first */
    __aligned_u64 events; /* struct csu_security_event[max] */
};

static const __u32 CSU_IOCTL_SECURITY_PUSH = _IOW('K', 25, struct csu_security_push_cmd);
static const __u32 CSU_IOCTL_SECURITY_PULL = _IOWR('K', 26, struct csu_security_pull_cmd);

/*
 * Build identity of the running kernel module.
 *
 * GET_INFO answers what the module can do; this answers which build it is. The
 * manager compares this hash with the hash of the module bundled in its APK:
 * the version code is bumped by hand and can lag behind a rebuild of the hooks,
 * while the source hash cannot.
 */
struct csu_build_info_cmd {
    __u32 version;
    __u32 uapi_version;
    char source_hash[65]; /* NUL-terminated hex sha256 of the source tree */
};

static const __u32 CSU_IOCTL_GET_BUILD_INFO = _IOR('K', 27, struct csu_build_info_cmd);

/*
 * Runtime tunables for the kernel-side guard.
 *
 * Everything the manager shows as a switch has to reach the kernel before it means anything:
 * the module half decides with a table held in memory, and the boot-state rewrite and the
 * module blacklist come from parameters fixed when the image was patched. This ioctl is the
 * channel that lets a running kernel change its mind without a rebuild - that is what makes
 * the policy configurable instead of compiled in.
 *
 * A field whose CSU_KERNEL_POLICY_ bit is not set is left at its build default, so a caller
 * changing one switch does not have to know the rest.
 */
#define CSU_KERNEL_POLICY_GUARD_VERDICT (1U << 0)
#define CSU_KERNEL_POLICY_BLOCK_VERDICT (1U << 1)
#define CSU_KERNEL_POLICY_DISK_BUDGET (1U << 2)
#define CSU_KERNEL_POLICY_SPOOF (1U << 3)
#define CSU_KERNEL_POLICY_BLACKLIST (1U << 4)

/* Boot-state properties the kernel can still rewrite in its own copy of the command line. */
#define CSU_SPOOF_VERIFIEDBOOTSTATE (1U << 0)
#define CSU_SPOOF_FLASH_LOCKED (1U << 1)
#define CSU_SPOOF_VBMETA_STATE (1U << 2)
#define CSU_SPOOF_WARRANTY_BIT (1U << 3)
#define CSU_SPOOF_EVER_ORANGE (1U << 4)
#define CSU_SPOOF_REALMEBOOTSTATE (1U << 5)
#define CSU_SPOOF_ALL 0x3fU

#define CSU_BLACKLIST_NAME_MAX 64
#define CSU_BLACKLIST_MAX 32

struct csu_kernel_policy_cmd {
    __u32 flags; /* Input: CSU_KERNEL_POLICY_* bits; unset groups keep their build default */
    __u32 guard_verdict; /* Input: CSU_SECURITY_VERDICT_* for module loads and power commands */
    __u32 block_verdict; /* Input: CSU_SECURITY_VERDICT_* for block-device writes */
    __u32 disk_window_sec; /* Input: accounting window for disk_zero_budget */
    __u64 disk_zero_budget; /* Input: zero-filled block bytes allowed inside one window */
    __u32 spoof_mask; /* Input: CSU_SPOOF_* properties to rewrite */
    __u32 blacklist_count; /* Input: number of null-terminated names behind `blacklist` */
    __aligned_u64 blacklist; /* Input: char[CSU_BLACKLIST_NAME_MAX] * blacklist_count */
};

static const __u32 CSU_IOCTL_KERNEL_POLICY = _IOW('K', 28, struct csu_kernel_policy_cmd);

/*
 * What the boot-state rewrite can reach on THIS kernel, asked before an image is patched.
 *
 * The rewrite works on two buffers (`saved_command_line` and `saved_boot_config`) that the
 * kernel exports only through kallsyms. A kernel where one of them is gone is not a kernel
 * we can hide anything on, and a build that never handled a property the device actually
 * reports has to say so instead of patching past it: that is the difference between
 * "we lack the adapter" and "the kernel lacks the hook".
 */
#define CSU_SPOOF_PROBE_CMDLINE (1U << 0) /* saved_command_line was resolved */
#define CSU_SPOOF_PROBE_BOOTCONFIG (1U << 1) /* saved_boot_config was resolved */
#define CSU_SPOOF_PROBE_CMDLINE_KEYS (1U << 2) /* the command line is non-empty and was walked */

#define CSU_SPOOF_UNKNOWN_MAX 8
#define CSU_SPOOF_UNKNOWN_NAME_MAX 64

struct csu_spoof_probe_cmd {
    __u32 reachable; /* Output: CSU_SPOOF_PROBE_* bits */
    __u32 present; /* Output: CSU_SPOOF_* bits whose unhealthy value is on this device */
    __u32 handled; /* Output: CSU_SPOOF_* bits this build can rewrite */
    __u32 unknown_count; /* Output: androidboot.* keys seen but not handled */
    char unknown[CSU_SPOOF_UNKNOWN_MAX][CSU_SPOOF_UNKNOWN_NAME_MAX]; /* Output: their names */
};

static const __u32 CSU_IOCTL_SPOOF_PROBE = _IOR('K', 29, struct csu_spoof_probe_cmd);



/* Additive read-only status. Unknown on old modules: never infer "off" from an error. */
struct csu_security_status_cmd {
    __u32 version; /* Output: 1 */
    __u32 mode;
    __u32 guard_verdict;
    __u32 block_verdict;
    __u64 zero_budget;
    __u32 zero_window;
    __u32 denied_rules;
};
static const __u32 CSU_IOCTL_SECURITY_STATUS = _IOR('K', 30, struct csu_security_status_cmd);

/* 23 and 24 were the app_hide ioctls; the feature is gone and the numbers are free. */


#endif
