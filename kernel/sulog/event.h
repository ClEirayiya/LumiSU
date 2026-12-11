#ifndef __CSU_H_SULOG_EVENT
#define __CSU_H_SULOG_EVENT

#include <linux/compiler_types.h>
#include <linux/gfp.h>
#include <linux/types.h>
#include "uapi/sulog.h" // IWYU pragma: keep

struct csu_event_queue;
struct csu_sulog_pending_event;

int csu_sulog_events_init(void);
void csu_sulog_events_exit(void);

struct csu_sulog_pending_event *csu_sulog_capture_root_execve(const char __user *filename_user,
                                                              const char __user *const __user *argv_user, gfp_t gfp);
struct csu_sulog_pending_event *csu_sulog_capture_sucompat(const char __user *filename_user,
                                                           const char __user *const __user *argv_user, gfp_t gfp);
void csu_sulog_emit_pending(struct csu_sulog_pending_event *pending, int retval, gfp_t gfp);
int csu_sulog_emit_grant_root(int retval, __u32 uid, __u32 euid, gfp_t gfp);

struct csu_event_queue *csu_sulog_get_queue(void);

#endif
