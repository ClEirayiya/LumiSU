#ifndef __CSU_H_SUPERCALL
#define __CSU_H_SUPERCALL

#include <linux/fs.h>
#include <linux/types.h>
#include <linux/uaccess.h>

// IOCTL handler types
typedef int (*csu_ioctl_handler_t)(void __user *arg);
typedef bool (*csu_perm_check_t)(void);

// IOCTL command mapping
struct csu_ioctl_cmd_map {
    unsigned int cmd;
    const char *name;
    csu_ioctl_handler_t handler;
    csu_perm_check_t perm_check; // Permission check function
    bool allow_su_session;
};

// Install CSU fd to current process
int csu_install_fd(void);
// Install a CSU fd that authorizes operations required while starting su.
int csu_install_su_fd(void);
bool csu_is_su_session_fd(const struct file *filp);

void csu_supercalls_init(void);
void csu_supercalls_exit(void);
#endif // __CSU_H_SUPERCALL
