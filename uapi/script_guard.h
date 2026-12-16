/* SPDX-License-Identifier: GPL-2.0 WITH Linux-syscall-note */
#ifndef __CSU_UAPI_SCRIPT_GUARD_H
#define __CSU_UAPI_SCRIPT_GUARD_H

#include <linux/ioctl.h>
#include <linux/types.h>

/* Independent of the existing supercall ABI. No pointers or native longs. */
#define CSU_SCRIPT_ABI_VERSION 1U
#define CSU_SCRIPT_QUEUE_MAX 32U
#define CSU_SCRIPT_PATH_MAX 512U
#define CSU_SCRIPT_ARGV_MAX 8192U
#define CSU_SCRIPT_ARGC_MAX 256U
#define CSU_SCRIPT_TIMEOUT_MIN_MS 5000U
#define CSU_SCRIPT_TIMEOUT_MAX_MS 120000U
#define CSU_SCRIPT_TIMEOUT_DEFAULT_MS 90000U

#define CSU_SCRIPT_F_ARG_TRUNCATED (1U << 0)
#define CSU_SCRIPT_F_PATH_UNKNOWN (1U << 1)
#define CSU_SCRIPT_F_CONTENT_UNKNOWN (1U << 2)
#define CSU_SCRIPT_F_CWD_UNKNOWN (1U << 3)
#define CSU_SCRIPT_F_SHEBANG (1U << 4)
#define CSU_SCRIPT_F_INTERPRETER (1U << 5)
#define CSU_SCRIPT_F_COMMAND_STRING (1U << 6)
#define CSU_SCRIPT_F_STDIN (1U << 7)
#define CSU_SCRIPT_F_ARGV_FAULT (1U << 8)
#define CSU_SCRIPT_F_EXECVEAT (1U << 9)
#define CSU_SCRIPT_F_ORIGIN_INHERITED (1U << 10)

/* Coverage limitations, not assertions of end-to-end enforcement. */
#define CSU_SCRIPT_C_NATIVE_ONLY (1U << 0)
#define CSU_SCRIPT_C_ARGV_RECHECK_ONLY (1U << 1)
#define CSU_SCRIPT_C_FILE_TOCTOU (1U << 2)
#define CSU_SCRIPT_C_STREAM_UNOBSERVED (1U << 3)
#define CSU_SCRIPT_C_INTERPRETER_HEURISTIC (1U << 4)
#define CSU_SCRIPT_C_ORIGIN_DEGRADED (1U << 5)

#define CSU_SCRIPT_DENY 0U
#define CSU_SCRIPT_ALLOW 1U

struct csu_script_config_cmd {
    __u32 version;
    __u32 enabled;
    __u32 timeout_ms;
    __u32 flags; /* Must be zero. Disable cancels, never approves, pending calls. */
};

struct csu_script_request {
    __u64 id;
    __u64 start_time_ns; /* Task start, CLOCK_BOOTTIME nanoseconds. */
    __u32 pid;
    __u32 tgid;
    __u32 ppid;
    __u32 uid;
    __u32 euid;
    __u32 origin_uid;
    __u32 flags;
    __u32 argc;
    __u32 argv_len;
    __s32 dirfd;
    __u32 execveat_flags;
    __u32 remaining_ms; /* Filled by POLL from the kernel deadline, not a new timeout. */
    char exe[CSU_SCRIPT_PATH_MAX];
    char cwd[CSU_SCRIPT_PATH_MAX];
    /* Exactly argc NUL-terminated byte strings, including empty arguments. */
    char argv[CSU_SCRIPT_ARGV_MAX];
};

struct csu_script_answer_cmd {
    __u64 id;
    __u32 decision;
    __u32 reserved;
};

struct csu_script_status_cmd {
    __u32 version;
    __u32 enabled;
    __u32 broker_online;
    __u32 pending;
    __u32 capacity;
    __u32 timeout_ms;
    __u32 coverage_flags;
    __u32 reserved;
};

/* POLL is nonblocking: -EAGAIN means no undelivered request. */
#define CSU_IOCTL_SCRIPT_CONFIG _IOW('K', 0x60, struct csu_script_config_cmd)
#define CSU_IOCTL_SCRIPT_POLL _IOR('K', 0x61, struct csu_script_request)
#define CSU_IOCTL_SCRIPT_ANSWER _IOW('K', 0x62, struct csu_script_answer_cmd)
#define CSU_IOCTL_SCRIPT_STATUS _IOR('K', 0x63, struct csu_script_status_cmd)

#endif /* __CSU_UAPI_SCRIPT_GUARD_H */
