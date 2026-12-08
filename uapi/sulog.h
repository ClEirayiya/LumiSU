#ifndef __CSU_UAPI_SULOG_H
#define __CSU_UAPI_SULOG_H

#include <linux/sched.h>
#include <linux/types.h>

#define CSU_SULOG_EVENT_VERSION 1
#ifndef TASK_COMM_LEN
#define TASK_COMM_LEN 16
#endif

enum csu_sulog_event_type {
    CSU_SULOG_EVENT_ROOT_EXECVE = 1,
    CSU_SULOG_EVENT_SUCOMPAT = 2,
    CSU_SULOG_EVENT_IOCTL_GRANT_ROOT = 3,
};

struct csu_sulog_event {
    __u16 version;
    __u16 event_type;
    __s32 retval;
    __u32 pid;
    __u32 tgid;
    __u32 ppid;
    __u32 uid;
    __u32 euid;
    char comm[TASK_COMM_LEN];
    __u32 filename_len;
    __u32 argv_len;
} __packed;

#endif
