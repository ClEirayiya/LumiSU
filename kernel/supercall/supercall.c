#include <linux/anon_inodes.h>
#include <linux/err.h>
#include <linux/fdtable.h>
#include <linux/file.h>
#include <linux/fs.h>
#include <linux/kprobes.h>
#include <linux/pid.h>
#include <linux/slab.h>
#include <linux/syscalls.h>
#include <linux/task_work.h>
#include <linux/uaccess.h>
#include <linux/version.h>

#include "uapi/supercall.h"
#include "supercall/internal.h"
#include "arch.h"
#include "util.h"
#include "klog.h" // IWYU pragma: keep

#define CSU_DRIVER_PERMISSION_SU_SESSION (1UL << 0)

struct csu_driver_context {
    unsigned long permissions;
};

struct csu_install_fd_tw {
    struct callback_head cb;
    int __user *outp;
};

static int anon_csu_release(struct inode *inode, struct file *filp)
{
    kfree(filp->private_data);
    pr_info("csu fd released\n");
    return 0;
}

static long anon_csu_ioctl(struct file *filp, unsigned int cmd, unsigned long arg)
{
    return csu_supercall_handle_ioctl(filp, cmd, (void __user *)arg);
}

static const struct file_operations anon_csu_fops = {
    .owner = THIS_MODULE,
    .unlocked_ioctl = anon_csu_ioctl,
    .compat_ioctl = anon_csu_ioctl,
    .release = anon_csu_release,
};

static int csu_install_fd_with_permissions(unsigned int fd_flags, unsigned long permissions)
{
    struct csu_driver_context *context;
    struct file *filp;
    const char *name;
    int fd;

    context = kzalloc(sizeof(*context), GFP_KERNEL);
    if (!context)
        return -ENOMEM;

    context->permissions = permissions;
    name = permissions & CSU_DRIVER_PERMISSION_SU_SESSION ? "[csu_driver_su]" : "[csu_driver]";

    fd = get_unused_fd_flags(fd_flags);
    if (fd < 0) {
        pr_err("csu_install_fd: failed to get unused fd\n");
        kfree(context);
        return fd;
    }

    filp = anon_inode_getfile(name, &anon_csu_fops, context, O_RDWR);
    if (IS_ERR(filp)) {
        pr_err("csu_install_fd: failed to create anon inode file\n");
        put_unused_fd(fd);
        kfree(context);
        return PTR_ERR(filp);
    }

    fd_install(fd, filp);
    pr_info("csu fd installed: %d for pid %d\n", fd, current->pid);
    return fd;
}

int csu_install_fd(void)
{
    return csu_install_fd_with_permissions(O_CLOEXEC, 0);
}

int csu_install_su_fd(void)
{
    // This descriptor must be installed after the exec into csud.
    return csu_install_fd_with_permissions(O_CLOEXEC, CSU_DRIVER_PERMISSION_SU_SESSION);
}

bool csu_is_su_session_fd(const struct file *filp)
{
    const struct csu_driver_context *context = filp->private_data;

    return context && (context->permissions & CSU_DRIVER_PERMISSION_SU_SESSION);
}

static void csu_install_fd_tw_func(struct callback_head *cb)
{
    struct csu_install_fd_tw *tw = container_of(cb, struct csu_install_fd_tw, cb);
    int fd = csu_install_fd();

    pr_info("[%d] install csu fd: %d\n", current->pid, fd);
    if (copy_to_user(tw->outp, &fd, sizeof(fd))) {
        pr_err("install csu fd reply err\n");
        csu_close_fd(fd);
    }

    kfree(tw);
}

static int reboot_handler_pre(struct kprobe *p, struct pt_regs *regs)
{
    struct pt_regs *real_regs = PT_REAL_REGS(regs);
    int magic1 = (int)PT_REGS_SYSCALL_PARM1(real_regs);
    int magic2 = (int)PT_REGS_PARM2(real_regs);

    if (magic1 == CSU_INSTALL_MAGIC1 && magic2 == CSU_INSTALL_MAGIC2) {
        struct csu_install_fd_tw *tw;
        unsigned long arg4 = (unsigned long)PT_REGS_SYSCALL_PARM4(real_regs);

        tw = kzalloc(sizeof(*tw), GFP_ATOMIC);
        if (!tw)
            return 0;

        tw->outp = (int __user *)arg4;
        tw->cb.func = csu_install_fd_tw_func;

        if (task_work_add(current, &tw->cb, TWA_RESUME)) {
            kfree(tw);
            pr_warn("install fd add task_work failed\n");
        }
    }

    return 0;
}

static struct kprobe reboot_kp = {
    .symbol_name = REBOOT_SYMBOL,
    .pre_handler = reboot_handler_pre,
};

void __init csu_supercalls_init(void)
{
    int rc;

    csu_supercall_dump_commands();

    rc = register_kprobe(&reboot_kp);
    if (rc) {
        pr_err("reboot kprobe failed: %d\n", rc);
    } else {
        pr_info("reboot kprobe registered successfully\n");
    }
}

void __exit csu_supercalls_exit(void)
{
    unregister_kprobe(&reboot_kp);
    csu_supercall_cleanup_state();
}
