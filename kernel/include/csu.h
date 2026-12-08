#ifndef __CSU_H_CSU
#define __CSU_H_CSU

#include <linux/types.h>
#include <linux/cred.h>
#include <linux/workqueue.h>

#define KERNEL_SU_VERSION CSU_VERSION

extern struct cred *csu_cred;
extern bool csu_late_loaded;
extern bool allow_shell;
#ifdef MODULE
extern bool csu_bundled;
#endif
extern struct selinux_policy *backup_sepolicy;
extern bool csu_no_custom_rc;

static inline int startswith(char *s, char *prefix)
{
    return strncmp(s, prefix, strlen(prefix));
}

static inline int endswith(const char *s, const char *t)
{
    size_t slen = strlen(s);
    size_t tlen = strlen(t);
    if (tlen > slen)
        return 1;
    return strcmp(s + slen - tlen, t);
}

#endif
