#include <linux/anon_inodes.h>
#include <linux/err.h>
#include <linux/fdtable.h>
#include <linux/file.h>
#include <linux/fs.h>
#include <linux/mutex.h>
#include <linux/poll.h>
#include <linux/sched.h>

#include "infra/event_queue.h"
#include "klog.h" // IWYU pragma: keep
#include "sulog/event.h"

static DEFINE_MUTEX(csu_sulog_fd_lock);
static bool csu_sulog_fd_active;

static ssize_t csu_sulog_read(struct file *file, char __user *buf, size_t count, loff_t *ppos)
{
    return csu_event_queue_read(csu_sulog_get_queue(), buf, count, file->f_flags);
}

static __poll_t csu_sulog_poll(struct file *file, poll_table *wait)
{
    return csu_event_queue_poll(csu_sulog_get_queue(), file, wait);
}

static int csu_sulog_release(struct inode *inode, struct file *file)
{
    mutex_lock(&csu_sulog_fd_lock);
    csu_sulog_fd_active = false;
    mutex_unlock(&csu_sulog_fd_lock);

    pr_info("sulog: fd released\n");
    return 0;
}

static const struct file_operations csu_sulog_fops = {
    .owner = THIS_MODULE,
    .read = csu_sulog_read,
    .poll = csu_sulog_poll,
    .release = csu_sulog_release,
    .llseek = noop_llseek,
};

int csu_install_sulog_fd(void)
{
    struct file *filp;
    int fd;

    mutex_lock(&csu_sulog_fd_lock);

    if (csu_sulog_fd_active) {
        fd = -EBUSY;
        goto out_unlock;
    }

    if (READ_ONCE(csu_sulog_get_queue()->closed)) {
        fd = -EPIPE;
        goto out_unlock;
    }

    fd = get_unused_fd_flags(O_CLOEXEC);
    if (fd < 0)
        goto out_unlock;

    filp = anon_inode_getfile("[csu_sulog]", &csu_sulog_fops, NULL, O_RDONLY | O_CLOEXEC);
    if (IS_ERR(filp)) {
        put_unused_fd(fd);
        fd = PTR_ERR(filp);
        goto out_unlock;
    }

    csu_sulog_fd_active = true;
    fd_install(fd, filp);
    pr_info("sulog: fd installed %d for pid %d\n", fd, current->pid);

out_unlock:
    mutex_unlock(&csu_sulog_fd_lock);
    return fd;
}

void __init csu_sulog_fd_init(void)
{
    mutex_lock(&csu_sulog_fd_lock);
    csu_sulog_fd_active = false;
    mutex_unlock(&csu_sulog_fd_lock);
}

void __exit csu_sulog_fd_exit(void)
{
    mutex_lock(&csu_sulog_fd_lock);
    csu_sulog_fd_active = false;
    mutex_unlock(&csu_sulog_fd_lock);

    csu_event_queue_close(csu_sulog_get_queue());
}
