// SPDX-License-Identifier: GPL-2.0
/*
 * A pre-exec consent rendezvous, separate from the partition audit ring.
 * Only the syscall body waits. Tracepoint callbacks only copy origin metadata,
 * maintain syscall marks and cancel pending work when the broker exits.
 *
 * This is native-exec coverage, not an interpreter sandbox. Existing shells'
 * builtins, source/eval and later input do not necessarily perform execve. A
 * successful recheck narrows, but does not eliminate, the exec/file TOCTOU gap.
 */
#include <linux/compat.h>
#include <linux/cred.h>
#include <linux/dcache.h>
#include <linux/err.h>
#include <linux/errno.h>
#include <linux/fcntl.h>
#include <linux/fdtable.h>
#include <linux/file.h>
#include <linux/fs.h>
#include <linux/fs_struct.h>
#include <linux/hashtable.h>
#include <linux/jiffies.h>
#include <linux/kernel.h>
#include <linux/list.h>
#include <linux/module.h>
#include <linux/mm.h>
#include <linux/pid.h>
#include <linux/rcupdate.h>
#include <linux/sched.h>
#include <linux/sched/signal.h>
#include <linux/sched/task.h>
#include <linux/slab.h>
#include <linux/spinlock.h>
#include <linux/stat.h>
#include <linux/string.h>
#include <linux/tracepoint.h>
#include <linux/uaccess.h>
#include <linux/vmalloc.h>
#include <linux/wait.h>

#include "arch.h"
#include "feature/script_guard.h"
#include "hook/syscall_hook_manager.h"
#include "hook/syscall_hook.h"
#include "hook/tp_marker.h"
#include "manager/manager_identity.h"
#include "uapi/script_guard.h"

#define SCRIPT_ORIGIN_MAX 8192U
#define SCRIPT_WAITING 0
#define SCRIPT_APPROVED 1
#define SCRIPT_REFUSED 2
#define SCRIPT_BYPASSED 3
#define SCRIPT_COVERAGE (CSU_SCRIPT_C_NATIVE_ONLY | CSU_SCRIPT_C_ARGV_RECHECK_ONLY | \
                         CSU_SCRIPT_C_FILE_TOCTOU | CSU_SCRIPT_C_STREAM_UNOBSERVED | \
                         CSU_SCRIPT_C_INTERPRETER_HEURISTIC)

struct csu_script_origin {
    struct hlist_node node;
    struct task_struct *task; /* Stable across non-leader exec and PID reuse. */
    struct csu_script_origin *fork_reserved;
    u32 uid;
    bool inherited;
};

struct script_pending {
    struct list_head node;
    wait_queue_head_t wait;
    int state;
    bool delivered;
    unsigned long deadline;
    struct csu_script_request request;
};

struct script_image {
    char filename[CSU_SCRIPT_PATH_MAX];
    struct file *file;
    struct file *directory;
    struct kstat stat;
    bool have_stat;
};

static DEFINE_HASHTABLE(script_origins, 10);
static DEFINE_SPINLOCK(script_origin_lock);
static u32 script_origin_count;
static bool script_origin_degraded;
static struct tracepoint *script_fork_tp;
static struct tracepoint *script_exit_tp;
static bool script_tracking_ready;

static LIST_HEAD(script_requests);
static DEFINE_SPINLOCK(script_lock);
static struct pid *script_broker;
static bool script_broker_dead;
static bool script_enabled;
static bool script_stopping;
static u32 script_count;
static u32 script_timeout_ms = CSU_SCRIPT_TIMEOUT_DEFAULT_MS;
static u64 script_next_id;

static bool script_external_uid(u32 uid)
{
    /* Android userId must not turn another user's system UID into an app. */
    u32 appid = uid % 100000U;

    return appid == 2000U || appid >= 10000U;
}

static struct csu_script_origin *script_origin_find(struct task_struct *task)
{
    struct csu_script_origin *origin;

    hash_for_each_possible(script_origins, origin, node, (unsigned long)task) {
        if (origin->task == task)
            return origin;
    }
    return NULL;
}

static bool script_source(struct task_struct *task, u32 *uid, bool *inherited)
{
    struct csu_script_origin *origin;
    const struct cred *cred;
    unsigned long irq;

    cred = get_task_cred(task);
    *uid = cred->uid.val;
    put_cred(cred);
    *inherited = false;
    spin_lock_irqsave(&script_origin_lock, irq);
    origin = script_origin_find(task);
    if (origin) {
        *uid = origin->uid;
        *inherited = origin->inherited;
    }
    spin_unlock_irqrestore(&script_origin_lock, irq);
    return script_external_uid(*uid);
}

bool csu_script_guard_needs_mark(struct task_struct *task)
{
    unsigned long irq;
    bool needed;

    if (!READ_ONCE(script_tracking_ready))
        return false;
    spin_lock_irqsave(&script_origin_lock, irq);
    needed = script_origin_find(task) != NULL;
    spin_unlock_irqrestore(&script_origin_lock, irq);
    return needed;
}

static void script_origin_dispose(struct csu_script_origin *origin)
{
    if (!origin)
        return;
    if (origin->task)
        put_task_struct(origin->task);
    kfree(origin);
}

/* Count reservations and published entries together, before any grant/fork. */
static struct csu_script_origin *script_origin_reserve(struct task_struct *task, u32 uid,
                                                      bool inherited, gfp_t gfp)
{
    struct csu_script_origin *fresh;
    unsigned long irq;
    int error = 0;

    fresh = kzalloc(sizeof(*fresh), gfp);
    if (!fresh)
        return ERR_PTR(-ENOMEM);
    if (task)
        get_task_struct(task);
    fresh->task = task;
    fresh->uid = uid;
    fresh->inherited = inherited;
    spin_lock_irqsave(&script_origin_lock, irq);
    /* Recheck after the allocation: shutdown may have started meanwhile. */
    if (!script_tracking_ready || script_stopping)
        error = -ESHUTDOWN;
    else if (script_origin_count >= SCRIPT_ORIGIN_MAX)
        error = -ENOSPC;
    else
        script_origin_count++;
    spin_unlock_irqrestore(&script_origin_lock, irq);
    if (error) {
        script_origin_dispose(fresh);
        return ERR_PTR(error);
    }
    return fresh;
}

static void script_origin_release_reserved(struct csu_script_origin *origin)
{
    unsigned long irq;

    if (!origin)
        return;
    spin_lock_irqsave(&script_origin_lock, irq);
    script_origin_count--;
    spin_unlock_irqrestore(&script_origin_lock, irq);
    script_origin_dispose(origin);
}

int csu_script_guard_prepare_grant(u32 source_uid, struct csu_script_origin **reserved)
{
    struct csu_script_origin *fresh, *existing;
    unsigned long irq;
    int error;

    *reserved = NULL;
    if (!READ_ONCE(script_enabled) || !READ_ONCE(script_tracking_ready))
        return 0;
    spin_lock_irqsave(&script_origin_lock, irq);
    existing = script_origin_find(current);
    if (existing)
        source_uid = existing->uid;
    spin_unlock_irqrestore(&script_origin_lock, irq);
    if (!script_external_uid(source_uid))
        return 0;
    if (!try_module_get(THIS_MODULE))
        return -ESHUTDOWN;
    spin_lock_irqsave(&script_origin_lock, irq);
    error = !script_tracking_ready || script_stopping ? -ESHUTDOWN : 0;
    existing = error ? NULL : script_origin_find(current);
    if (existing)
        *reserved = existing; /* Pin existing provenance through the commit. */
    spin_unlock_irqrestore(&script_origin_lock, irq);
    if (error || existing) {
        if (error)
            module_put(THIS_MODULE);
        return error;
    }
    fresh = script_origin_reserve(current, source_uid, false, GFP_KERNEL);
    if (IS_ERR(fresh)) {
        module_put(THIS_MODULE);
        return PTR_ERR(fresh);
    }
    *reserved = fresh;
    return 0;
}

void csu_script_guard_commit_grant(struct csu_script_origin *reserved)
{
    unsigned long irq, mark_irq;
    bool discard = false;

    if (!reserved)
        return;
    spin_lock_irqsave(&script_origin_lock, irq);
    if (hlist_unhashed(&reserved->node)) {
        discard = !READ_ONCE(script_enabled) || !script_tracking_ready ||
                  script_stopping || script_origin_find(reserved->task) != NULL;
        if (discard)
            script_origin_count--;
        else
            hash_add(script_origins, &reserved->node, (unsigned long)reserved->task);
    }
    spin_unlock_irqrestore(&script_origin_lock, irq);
    if (discard)
        script_origin_dispose(reserved);
    /* Lock order matches the global marker sweep: marker, then origin. */
    csu_tp_marker_lock(&mark_irq);
    if (csu_script_guard_enabled() || csu_script_guard_needs_mark(current))
        csu_set_task_tracepoint_flag(current);
    csu_tp_marker_unlock(&mark_irq);
    module_put(THIS_MODULE);
}

void csu_script_guard_abort_grant(struct csu_script_origin *reserved)
{
    unsigned long irq;
    bool unpublished;

    if (!reserved)
        return;
    spin_lock_irqsave(&script_origin_lock, irq);
    unpublished = hlist_unhashed(&reserved->node);
    spin_unlock_irqrestore(&script_origin_lock, irq);
    if (unpublished)
        script_origin_release_reserved(reserved);
    module_put(THIS_MODULE);
}


static bool script_broker_live_locked(void)
{
    struct task_struct *task;
    bool live;

    if (!script_broker || script_broker_dead)
        return false;
    rcu_read_lock();
    task = pid_task(script_broker, PIDTYPE_TGID);
    live = task && pid_alive(task) && !(READ_ONCE(task->flags) & PF_EXITING);
    rcu_read_unlock();
    return live;
}

static bool script_is_broker_locked(void)
{
    return script_broker && task_tgid(current) == script_broker && script_broker_live_locked();
}

static void script_cancel_locked(bool disabled)
{
    struct script_pending *pending;

    list_for_each_entry(pending, &script_requests, node) {
        /* Off is terminal for still-waiting calls. A subsequent enable must not
         * turn that release into a denial; an explicit prior denial stays denied. */
        if (disabled) {
            if (pending->state == SCRIPT_WAITING)
                WRITE_ONCE(pending->state, SCRIPT_BYPASSED);
        } else if (pending->state != SCRIPT_BYPASSED) {
            WRITE_ONCE(pending->state, SCRIPT_REFUSED);
        }
        wake_up_all(&pending->wait);
    }
}

bool csu_script_guard_enabled(void)
{
    return READ_ONCE(script_enabled);
}

static void script_task_fork(void *unused, struct task_struct *parent, struct task_struct *child)
{
    struct csu_script_origin *source, *reserved = NULL;
    unsigned long irq;
    u32 uid;
    bool inherited;

    (void)unused;
    if (!READ_ONCE(script_enabled))
        return;
    if (!(child->flags & PF_KTHREAD) && script_source(parent, &uid, &inherited)) {
        spin_lock_irqsave(&script_origin_lock, irq);
        source = script_origin_find(parent);
        if (source && source->fork_reserved && script_tracking_ready && !script_stopping) {
            reserved = source->fork_reserved;
            source->fork_reserved = NULL;
            /* The native syscall reserved this slot, including the capacity. */
            get_task_struct(child);
            reserved->task = child;
            hash_add(script_origins, &reserved->node, (unsigned long)child);
        }
        spin_unlock_irqrestore(&script_origin_lock, irq);
        if (!reserved && READ_ONCE(script_tracking_ready)) {
            /* Compat and kernel-initiated forks are outside native guarantees. */
            reserved = script_origin_reserve(child, uid, true, GFP_ATOMIC);
            if (IS_ERR(reserved)) {
                WRITE_ONCE(script_origin_degraded, true);
            } else {
                bool discard;

                spin_lock_irqsave(&script_origin_lock, irq);
                discard = !script_tracking_ready || script_origin_find(child);
                if (discard)
                    script_origin_count--;
                else
                    hash_add(script_origins, &reserved->node, (unsigned long)child);
                spin_unlock_irqrestore(&script_origin_lock, irq);
                if (discard)
                    script_origin_dispose(reserved);
            }
        }
    }
    csu_tp_marker_lock(&irq);
    if (!(child->flags & PF_KTHREAD) &&
        (READ_ONCE(script_enabled) || csu_script_guard_needs_mark(child)))
        csu_set_task_tracepoint_flag(child);
    csu_tp_marker_unlock(&irq);
}

static void script_task_exit(void *unused, struct task_struct *task)
{
    struct csu_script_origin *origin, *reserved = NULL;
    unsigned long irq;

    (void)unused;
    spin_lock_irqsave(&script_origin_lock, irq);
    origin = script_origin_find(task);
    if (origin) {
        hash_del(&origin->node);
        script_origin_count--;
        reserved = origin->fork_reserved;
        if (reserved)
            script_origin_count--;
    }
    spin_unlock_irqrestore(&script_origin_lock, irq);
    script_origin_dispose(reserved);
    script_origin_dispose(origin);
    spin_lock_irqsave(&script_lock, irq);
    if (script_broker == task_pid(task)) {
        /* A dead broker must not leave a permanent fail-closed exec gate behind. */
        WRITE_ONCE(script_enabled, false);
        script_broker_dead = true;
        script_cancel_locked(true);
    }
    spin_unlock_irqrestore(&script_lock, irq);
}

long csu_script_guard_clone(int orig_nr, const struct pt_regs *regs)
{
    struct csu_script_origin *source, *parent_reserved = NULL, *child_reserved = NULL;
    unsigned long irq;
    u32 uid;
    bool inherited;
    long ret;

    if (!READ_ONCE(script_enabled) || !READ_ONCE(script_tracking_ready) ||
        (current->flags & PF_KTHREAD) ||
        !script_source(current, &uid, &inherited))
        return csu_syscall_table[orig_nr](regs);
    if (!try_module_get(THIS_MODULE))
        return csu_syscall_table[orig_nr](regs);
    ret = csu_script_guard_prepare_grant(uid, &parent_reserved);
    if (ret) {
        /* Capacity/tracking limits are observability limits, not clone failures. */
        WRITE_ONCE(script_origin_degraded, true);
        goto run;
    }
    csu_script_guard_commit_grant(parent_reserved);
    child_reserved = script_origin_reserve(NULL, uid, true, GFP_KERNEL);
    if (IS_ERR(child_reserved)) {
        child_reserved = NULL;
        WRITE_ONCE(script_origin_degraded, true);
        goto run;
    }
    spin_lock_irqsave(&script_origin_lock, irq);
    source = script_origin_find(current);
    if (source && !source->fork_reserved &&
        READ_ONCE(script_tracking_ready) && READ_ONCE(script_enabled)) {
        source->fork_reserved = child_reserved;
        child_reserved = NULL;
    } else {
        WRITE_ONCE(script_origin_degraded, true);
    }
    spin_unlock_irqrestore(&script_origin_lock, irq);
    if (child_reserved)
        script_origin_release_reserved(child_reserved);

run:
    /* No lock is held across clone/vfork. The child may exec and exit before
     * vfork returns: only the parent's unconsumed reservation is reclaimed. */
    ret = csu_syscall_table[orig_nr](regs);
    spin_lock_irqsave(&script_origin_lock, irq);
    source = script_origin_find(current);
    child_reserved = source ? source->fork_reserved : NULL;
    if (source)
        source->fork_reserved = NULL;
    spin_unlock_irqrestore(&script_origin_lock, irq);
    script_origin_release_reserved(child_reserved);
    module_put(THIS_MODULE);
    return ret;
}

static void script_find_tracepoint(struct tracepoint *tp, void *unused)
{
    (void)unused;
    if (!strcmp(tp->name, "sched_process_fork"))
        script_fork_tp = tp;
    else if (!strcmp(tp->name, "sched_process_exit"))
        script_exit_tp = tp;
}

static int script_copy_argv(const char __user *const __user *argv, struct csu_script_request *request)
{
    const char __user *arg;
    u32 i, used = 0;
    long len;

    if (!argv)
        return 0;
    for (i = 0; i < CSU_SCRIPT_ARGC_MAX; i++) {
        if (get_user(arg, argv + i))
            goto fault;
        if (!arg) {
            request->argc = i;
            request->argv_len = used;
            return 0;
        }
        if (used >= sizeof(request->argv))
            goto truncated;
        len = strncpy_from_user(request->argv + used,
                                (const char __user *)untagged_addr((unsigned long)arg),
                                sizeof(request->argv) - used);
        if (len < 0)
            goto fault;
        if (len >= sizeof(request->argv) - used)
            goto truncated;
        used += (u32)len + 1; /* Includes empty argv entries and their NUL. */
    }
    if (get_user(arg, argv + CSU_SCRIPT_ARGC_MAX))
        goto fault;
    if (!arg) {
        request->argc = CSU_SCRIPT_ARGC_MAX;
        request->argv_len = used;
        return 0;
    }
truncated:
    request->flags |= CSU_SCRIPT_F_ARG_TRUNCATED;
    return -E2BIG;
fault:
    request->flags |= CSU_SCRIPT_F_ARGV_FAULT;
    return -EFAULT;
}

static void script_capture_cwd(struct csu_script_request *request)
{
    struct path path;
    char *name;

    if (!current->fs) {
        request->flags |= CSU_SCRIPT_F_CWD_UNKNOWN;
        return;
    }
    get_fs_pwd(current->fs, &path);
    name = d_path(&path, request->cwd, sizeof(request->cwd));
    if (IS_ERR(name)) {
        request->cwd[0] = '\0';
        request->flags |= CSU_SCRIPT_F_CWD_UNKNOWN;
    } else {
        memmove(request->cwd, name, strlen(name) + 1);
    }
    path_put(&path);
}

static bool script_interpreter(const char *path)
{
    static const char *const names[] = {
        "sh", "bash", "dash", "mksh", "ksh", "zsh", "ash", "busybox", "toybox",
        "python", "python2", "python3", "perl", "ruby", "node", "nodejs", "lua"
    };
    const char *base = strrchr(path, '/');
    u32 i;

    base = base ? base + 1 : path;
    for (i = 0; i < ARRAY_SIZE(names); i++) {
        if (!strcmp(base, names[i]))
            return true;
    }
    /* A detection hint only; it is never a trusted-identity exemption. */
    return false;
}

static const char *script_argv_at(const struct csu_script_request *request, u32 index)
{
    const char *arg = request->argv;
    u32 i;

    for (i = 0; i < index && i < request->argc; i++)
        arg += strlen(arg) + 1;
    return index < request->argc ? arg : NULL;
}

static bool script_classify_interpreter(struct csu_script_request *request, const char *invocation)
{
    const char *arg;
    u32 i = 1;
    bool payload = false;
    const char *base = strrchr(invocation, '/');

    base = base ? base + 1 : invocation;
    if (!script_interpreter(invocation) || request->argc <= 1)
        return false; /* No payload yet; later stdin is an advertised coverage gap. */
    if (!strcmp(base, "busybox") || !strcmp(base, "toybox")) {
        arg = script_argv_at(request, 1);
        if (!arg || !script_interpreter(arg))
            return false; /* E.g. busybox ls is not a shell invocation. */
        i++;
    }
    request->flags |= CSU_SCRIPT_F_INTERPRETER;
    for (; i < request->argc; i++) {
        arg = script_argv_at(request, i);
        if (!strcmp(arg, "-c") || !strcmp(arg, "-lc") || !strcmp(arg, "-ec")) {
            request->flags |= CSU_SCRIPT_F_COMMAND_STRING;
            payload = true;
            break;
        }
        if (!strcmp(arg, "-s") || !strcmp(arg, "-")) {
            request->flags |= CSU_SCRIPT_F_STDIN | CSU_SCRIPT_F_CONTENT_UNKNOWN;
            payload = true;
            break;
        }
        if (arg[0] != '-') {
            payload = true;
            break;
        }
    }
    if (!payload)
        request->flags |= CSU_SCRIPT_F_STDIN | CSU_SCRIPT_F_CONTENT_UNKNOWN;
    return true;
}

static struct file *script_open_image(struct script_image *image,
                                      const struct csu_script_request *request)
{
    struct file *file;
    char *path;
    int len;

    if (!image->filename[0] && (request->execveat_flags & AT_EMPTY_PATH)) {
        file = fget(request->dirfd);
        return file ? file : ERR_PTR(-EBADF);
    }
    if (image->filename[0] == '/' || request->dirfd == AT_FDCWD)
        return filp_open(image->filename, O_RDONLY | O_LARGEFILE | O_NONBLOCK, 0);
    /* Keep the directory object alive and resolve in the caller's namespace. */
    image->directory = fget(request->dirfd);
    if (!image->directory)
        return ERR_PTR(-EBADF);
    path = kmalloc(CSU_SCRIPT_PATH_MAX + 48, GFP_KERNEL);
    if (!path)
        return ERR_PTR(-ENOMEM);
    len = snprintf(path, CSU_SCRIPT_PATH_MAX + 48, "/proc/self/fd/%d/%s",
                   request->dirfd, image->filename);
    if (len >= CSU_SCRIPT_PATH_MAX + 48) {
        kfree(path);
        return ERR_PTR(-ENAMETOOLONG);
    }
    file = filp_open(path, O_RDONLY | O_LARGEFILE | O_NONBLOCK, 0);
    kfree(path);
    return file;
}

static int script_snapshot(const struct pt_regs *regs, bool execveat,
                           struct csu_script_request *request, struct script_image *image)
{
    const char __user *filename;
    const char __user *const __user *argv;
    char header[4];
    char *resolved;
    loff_t pos = 0;
    long copied;
    ssize_t bytes = 0;
    int ret;
    bool interpreter, elf = false;

    filename = (const char __user *)(execveat ? PT_REGS_PARM2(regs) : PT_REGS_SYSCALL_PARM1(regs));
    argv = (const char __user *const __user *)(execveat ? PT_REGS_PARM3(regs) : PT_REGS_PARM2(regs));
    request->dirfd = execveat ? (int)PT_REGS_SYSCALL_PARM1(regs) : AT_FDCWD;
    request->execveat_flags = execveat ? (u32)PT_REGS_PARM5(regs) : 0;
    if (execveat)
        request->flags |= CSU_SCRIPT_F_EXECVEAT;
    if (request->execveat_flags & ~(AT_EMPTY_PATH | AT_SYMLINK_NOFOLLOW))
        return 0; /* The original syscall rejects these flags. */
    copied = strncpy_from_user(image->filename,
                               (const char __user *)untagged_addr((unsigned long)filename),
                               sizeof(image->filename));
    if (copied < 0)
        return -EFAULT;
    if (copied >= sizeof(image->filename))
        return -ENAMETOOLONG;
    if (!copied && !(request->execveat_flags & AT_EMPTY_PATH))
        return 0;
    strscpy(request->exe, image->filename, sizeof(request->exe));
    image->file = script_open_image(image, request);
    if (IS_ERR(image->file)) {
        long error = PTR_ERR(image->file);

        image->file = NULL;
        /*
         * A path that cannot be reached cannot name an executable: the original
         * execve returns the same error.  Defer to the remaining exec hooks so the
         * virtual sucompat path (/system/bin/su, which is intentionally absent) is
         * not queued as an unknown script.  Any other open error stays fail-closed:
         * an execute-only script can still be executed even when this read fails.
         */
        if (error == -ENOENT || error == -ENOTDIR ||
            error == -ENAMETOOLONG || error == -ELOOP)
            return 0;
        request->flags |= CSU_SCRIPT_F_PATH_UNKNOWN | CSU_SCRIPT_F_CONTENT_UNKNOWN;
    } else {
        if (!S_ISREG(file_inode(image->file)->i_mode))
            return 0; /* Never read a device/FIFO merely to classify an exec. */
        resolved = d_path(&image->file->f_path, request->exe, sizeof(request->exe));
        if (IS_ERR(resolved)) {
            strscpy(request->exe, image->filename, sizeof(request->exe));
            request->flags |= CSU_SCRIPT_F_PATH_UNKNOWN;
        } else {
            memmove(request->exe, resolved, strlen(resolved) + 1);
        }
        image->have_stat = !vfs_getattr(&image->file->f_path, &image->stat,
                                      STATX_BASIC_STATS, AT_STATX_SYNC_AS_STAT);
        bytes = kernel_read(image->file, header, sizeof(header), &pos);
        elf = bytes == sizeof(header) && !memcmp(header, "\177ELF", sizeof(header));
        /* Ordinary native tools do not incur the script argument-size limit. */
        if (elf && !script_interpreter(image->filename) && !script_interpreter(request->exe))
            return 0;
    }
    ret = script_copy_argv(argv, request);
    if (ret)
        return ret;
    script_capture_cwd(request);
    interpreter = script_classify_interpreter(request, image->filename);
    if (!interpreter && strcmp(image->filename, request->exe))
        interpreter = script_classify_interpreter(request, request->exe);
    if (bytes >= 2 && header[0] == '#' && header[1] == '!') {
        request->flags |= CSU_SCRIPT_F_SHEBANG | CSU_SCRIPT_F_CONTENT_UNKNOWN;
        return 1;
    }
    if (interpreter) {
        if (!(request->flags & CSU_SCRIPT_F_COMMAND_STRING))
            request->flags |= CSU_SCRIPT_F_CONTENT_UNKNOWN;
        return 1;
    }
    if (elf)
        return 0;
    request->flags |= CSU_SCRIPT_F_CONTENT_UNKNOWN;
    return 1;
}

static void script_image_put(struct script_image *image)
{
    if (image->file)
        fput(image->file);
    if (image->directory)
        fput(image->directory);
}

static bool script_stat_equal(const struct kstat *a, const struct kstat *b)
{
    return a->dev == b->dev && a->ino == b->ino && a->size == b->size &&
           a->mtime.tv_sec == b->mtime.tv_sec && a->mtime.tv_nsec == b->mtime.tv_nsec &&
           a->ctime.tv_sec == b->ctime.tv_sec && a->ctime.tv_nsec == b->ctime.tv_nsec;
}

/* Re-observe rather than execute from a lossy joined command line. This still
 * precedes the real exec's copy/open, so status explicitly reports the gap. */
static int script_recheck(const struct pt_regs *regs, bool execveat,
                          const struct csu_script_request *request, struct script_image *image)
{
    struct csu_script_request *again;
    struct script_image next = {};
    int ret;

    again = kvzalloc(sizeof(*again), GFP_KERNEL);
    if (!again)
        return -ENOMEM;
    ret = script_snapshot(regs, execveat, again, &next);
    if (ret >= 0) {
        if (strcmp(image->filename, next.filename) || strcmp(request->exe, again->exe) ||
            strcmp(request->cwd, again->cwd) || request->argc != again->argc ||
            request->argv_len != again->argv_len ||
            memcmp(request->argv, again->argv, request->argv_len) ||
            (!!image->file != !!next.file) ||
            (image->directory != next.directory) ||
            (image->file && file_inode(image->file) != file_inode(next.file)) ||
            (image->have_stat != next.have_stat) ||
            (image->have_stat && !script_stat_equal(&image->stat, &next.stat)))
            ret = -ESTALE;
        else
            ret = 0;
    }
    script_image_put(&next);
    kvfree(again);
    return ret;
}

/* Called under script_lock after the waiter wakes. Disabling the gate releases
 * queued calls too; cancelling a queue must not masquerade as a user refusal. */
static int script_wait_result_locked(long waited, int state)
{
    if (waited < 0)
        return -EINTR;
    if (!waited)
        return -ETIMEDOUT;
    if (script_stopping)
        return -EACCES;
    if (state == SCRIPT_BYPASSED)
        return 0;
    if (state != SCRIPT_APPROVED)
        return -EACCES;
    return !script_enabled || script_broker_live_locked() ? 0 : -EACCES;
}

int csu_script_guard_exec(const struct pt_regs *regs, bool execveat)
{
    struct script_pending *pending;
    struct script_image image = {};
    unsigned long irq, timeout;
    bool inherited;
    u32 source_uid;
    int ret;
    long waited;

    if (!READ_ONCE(script_enabled) || current->pid == 1 || (current->flags & PF_KTHREAD))
        return 0;
    if (!script_source(current, &source_uid, &inherited))
        return 0;
    /*
     * Only root-involving executions are held for review. Ordinary app
     * scripts and dex/interpreter launches (euid != 0) are never gated, so
     * enabling the strict strategy cannot break normal application activity.
     */
    if (current_euid().val != 0)
        return 0;
    /*
     * Manager process protection: every execution that originates from the
     * manager app (its root shell, the commands it starts and their scripts)
     * is exempt in every strategy. Strict review must never lock the owner
     * out of the manager UI, the security center or the manager's own
     * partition, module and restart actions.
     */
    if (is_uid_manager(source_uid))
        return 0;
    spin_lock_irqsave(&script_lock, irq);
    ret = script_is_broker_locked();
    spin_unlock_irqrestore(&script_lock, irq);
    if (ret)
        return 0; /* Exact controller task group only; no child exemption. */
    if (!try_module_get(THIS_MODULE))
        return -ESHUTDOWN;
    pending = kvzalloc(sizeof(*pending), GFP_KERNEL);
    if (!pending) {
        module_put(THIS_MODULE);
        return -ENOMEM;
    }
    ret = script_snapshot(regs, execveat, &pending->request, &image);
    if (ret <= 0)
        goto out;
    pending->request.pid = task_pid_nr(current);
    pending->request.tgid = task_tgid_nr(current);
    pending->request.ppid = task_ppid_nr(current);
    pending->request.uid = current_uid().val;
    pending->request.euid = current_euid().val;
    pending->request.origin_uid = source_uid;
    pending->request.start_time_ns = current->start_boottime;
    if (inherited)
        pending->request.flags |= CSU_SCRIPT_F_ORIGIN_INHERITED;
    init_waitqueue_head(&pending->wait);
    spin_lock_irqsave(&script_lock, irq);
    if (!script_enabled || script_stopping) {
        ret = 0;
        goto unlock;
    }
    if (!script_broker_live_locked()) {
        /*
         * Degraded mode: no broker is running so nothing can be judged.
         * Defer to the original syscall instead of blocking every script;
         * script_status() keeps reporting broker_online=0 so the manager can
         * surface that enforcement is currently unavailable.
         */
        ret = 0;
        goto unlock;
    }
    if (script_count >= CSU_SCRIPT_QUEUE_MAX || script_next_id == U64_MAX) {
        /* Queue capacity is observability, not authorization. */
        ret = 0;
        goto unlock;
    }
    pending->request.id = ++script_next_id;
    timeout = msecs_to_jiffies(script_timeout_ms);
    pending->deadline = jiffies + timeout;
    list_add_tail(&pending->node, &script_requests);
    script_count++;
    spin_unlock_irqrestore(&script_lock, irq);

    waited = wait_event_killable_timeout(pending->wait,
                                        READ_ONCE(pending->state) != SCRIPT_WAITING, timeout);
    spin_lock_irqsave(&script_lock, irq);
    ret = script_wait_result_locked(waited, pending->state);
    list_del(&pending->node);
    script_count--;
    spin_unlock_irqrestore(&script_lock, irq);
    if (!ret)
        ret = script_recheck(regs, execveat, &pending->request, &image);
    goto out;
unlock:
    spin_unlock_irqrestore(&script_lock, irq);
out:
    script_image_put(&image);
    kvfree(pending);
    module_put(THIS_MODULE);
    return ret;
}

static long script_config(void __user *arg)
{
    struct csu_script_config_cmd cmd;
    struct pid *old = NULL;
    unsigned long irq;
    int ret = 0;

    if (copy_from_user(&cmd, arg, sizeof(cmd)))
        return -EFAULT;
    if (cmd.version != CSU_SCRIPT_ABI_VERSION || cmd.enabled > 1 || cmd.flags)
        return -EINVAL;
    if (cmd.enabled && (!READ_ONCE(script_tracking_ready) || READ_ONCE(script_stopping) ||
                        !csu_syscall_hook_manager_ready()))
        return -EOPNOTSUPP;
    spin_lock_irqsave(&script_lock, irq);
    if (cmd.enabled) {
        if (script_broker_live_locked() && !script_is_broker_locked()) {
            ret = -EBUSY;
            goto out;
        }
        if (!script_is_broker_locked()) {
            script_cancel_locked(false);
            old = script_broker;
            script_broker = get_pid(task_tgid(current));
        }
        script_broker_dead = false;
        script_timeout_ms = cmd.timeout_ms ?
            clamp_t(u32, cmd.timeout_ms, CSU_SCRIPT_TIMEOUT_MIN_MS, CSU_SCRIPT_TIMEOUT_MAX_MS) :
            CSU_SCRIPT_TIMEOUT_DEFAULT_MS;
        WRITE_ONCE(script_enabled, true);
    } else {
        WRITE_ONCE(script_enabled, false);
        script_cancel_locked(true);
        old = script_broker;
        script_broker = NULL;
        script_broker_dead = false;
    }
out:
    spin_unlock_irqrestore(&script_lock, irq);
    put_pid(old);
    if (!ret)
        csu_mark_running_process(); /* Keeps existing root/zygote rules on disable. */
    return ret;
}

static long script_poll(void __user *arg)
{
    struct csu_script_request *copy;
    struct script_pending *pending;
    unsigned long irq;
    u64 id = 0;
    unsigned long now;
    int ret = -EAGAIN;

    copy = kvzalloc(sizeof(*copy), GFP_KERNEL);
    if (!copy)
        return -ENOMEM;
    spin_lock_irqsave(&script_lock, irq);
    if (!script_is_broker_locked()) {
        ret = -EPERM;
        goto unlock;
    }
    list_for_each_entry(pending, &script_requests, node) {
        now = jiffies;
        if (pending->state != SCRIPT_WAITING || pending->delivered ||
            time_after_eq(now, pending->deadline))
            continue;
        memcpy(copy, &pending->request, sizeof(*copy));
        copy->remaining_ms = min_t(u32, jiffies_to_msecs(pending->deadline - now),
                                    CSU_SCRIPT_TIMEOUT_MAX_MS);
        pending->delivered = true;
        id = copy->id;
        ret = 0;
        break;
    }
unlock:
    spin_unlock_irqrestore(&script_lock, irq);
    if (!ret && copy_to_user(arg, copy, sizeof(*copy))) {
        /* Failed copies never consume the request. It may have timed out. */
        spin_lock_irqsave(&script_lock, irq);
        list_for_each_entry(pending, &script_requests, node) {
            if (pending->request.id == id && pending->state == SCRIPT_WAITING) {
                pending->delivered = false;
                break;
            }
        }
        spin_unlock_irqrestore(&script_lock, irq);
        ret = -EFAULT;
    }
    kvfree(copy);
    return ret;
}

static long script_answer(void __user *arg)
{
    struct csu_script_answer_cmd cmd;
    struct script_pending *pending;
    unsigned long irq;
    int ret = -ENOENT;

    if (copy_from_user(&cmd, arg, sizeof(cmd)))
        return -EFAULT;
    if (!cmd.id || cmd.decision > CSU_SCRIPT_ALLOW || cmd.reserved)
        return -EINVAL;
    spin_lock_irqsave(&script_lock, irq);
    if (!script_is_broker_locked()) {
        ret = -EPERM;
        goto out;
    }
    list_for_each_entry(pending, &script_requests, node) {
        if (pending->request.id != cmd.id)
            continue;
        if (pending->state != SCRIPT_WAITING || !pending->delivered ||
            time_after_eq(jiffies, pending->deadline)) {
            ret = -ESTALE;
            break;
        }
        WRITE_ONCE(pending->state, cmd.decision == CSU_SCRIPT_ALLOW ? SCRIPT_APPROVED : SCRIPT_REFUSED);
        wake_up_all(&pending->wait);
        ret = 0;
        break;
    }
out:
    spin_unlock_irqrestore(&script_lock, irq);
    return ret;
}

static long script_status(void __user *arg)
{
    struct csu_script_status_cmd cmd = {
        .version = CSU_SCRIPT_ABI_VERSION,
        .capacity = CSU_SCRIPT_QUEUE_MAX,
        .coverage_flags = SCRIPT_COVERAGE,
    };
    unsigned long irq;

    spin_lock_irqsave(&script_lock, irq);
    cmd.enabled = script_enabled;
    cmd.broker_online = script_broker_live_locked();
    cmd.pending = script_count;
    cmd.timeout_ms = script_timeout_ms;
    spin_unlock_irqrestore(&script_lock, irq);
    if (READ_ONCE(script_origin_degraded))
        cmd.coverage_flags |= CSU_SCRIPT_C_ORIGIN_DEGRADED;
    return copy_to_user(arg, &cmd, sizeof(cmd)) ? -EFAULT : 0;
}

long csu_script_guard_ioctl(unsigned int cmd, void __user *arg)
{
    /* No su-session capability shortcut for broker control. */
    if (current_uid().val != 0)
        return -EPERM;
    switch (cmd) {
    case CSU_IOCTL_SCRIPT_CONFIG:
        return script_config(arg);
    case CSU_IOCTL_SCRIPT_POLL:
        return script_poll(arg);
    case CSU_IOCTL_SCRIPT_ANSWER:
        return script_answer(arg);
    case CSU_IOCTL_SCRIPT_STATUS:
        return script_status(arg);
    default:
        return -ENOTTY;
    }
}

void csu_script_guard_init(void)
{
    int ret;

    BUILD_BUG_ON(sizeof(struct csu_script_config_cmd) != 16);
    BUILD_BUG_ON(sizeof(struct csu_script_request) != 9280);
    BUILD_BUG_ON(offsetof(struct csu_script_request, remaining_ms) != 60);
    BUILD_BUG_ON(offsetof(struct csu_script_request, exe) != 64);
    BUILD_BUG_ON(offsetof(struct csu_script_request, argv) != 1088);
    BUILD_BUG_ON(sizeof(struct csu_script_answer_cmd) != 16);
    BUILD_BUG_ON(sizeof(struct csu_script_status_cmd) != 32);
    for_each_kernel_tracepoint(script_find_tracepoint, NULL);
    if (!script_fork_tp || !script_exit_tp) {
        WRITE_ONCE(script_origin_degraded, true);
        return;
    }
    ret = tracepoint_probe_register(script_fork_tp, (void *)script_task_fork, NULL);
    if (ret) {
        WRITE_ONCE(script_origin_degraded, true);
        return;
    }
    ret = tracepoint_probe_register(script_exit_tp, (void *)script_task_exit, NULL);
    if (ret) {
        WRITE_ONCE(script_origin_degraded, true);
        tracepoint_probe_unregister(script_fork_tp, (void *)script_task_fork, NULL);
        tracepoint_synchronize_unregister();
        return;
    }
    WRITE_ONCE(script_tracking_ready, true);
}

void csu_script_guard_exit(void)
{
    struct csu_script_origin *origin;
    struct hlist_node *tmp;
    struct pid *old;
    unsigned long irq;
    unsigned int bucket;
    bool tracking;
    HLIST_HEAD(retired);

    spin_lock_irqsave(&script_origin_lock, irq);
    WRITE_ONCE(script_stopping, true);
    tracking = script_tracking_ready;
    WRITE_ONCE(script_tracking_ready, false);
    spin_unlock_irqrestore(&script_origin_lock, irq);
    spin_lock_irqsave(&script_lock, irq);
    WRITE_ONCE(script_enabled, false);
    script_cancel_locked(false);
    old = script_broker;
    script_broker = NULL;
    spin_unlock_irqrestore(&script_lock, irq);
    put_pid(old);
    if (tracking) {
        tracepoint_probe_unregister(script_fork_tp, (void *)script_task_fork, NULL);
        tracepoint_probe_unregister(script_exit_tp, (void *)script_task_exit, NULL);
        tracepoint_synchronize_unregister();
    }
    /* Grant/clone reservations hold a module reference until consumed or
     * released. No such reservation can overlap normal module teardown. */
    spin_lock_irqsave(&script_origin_lock, irq);
    hash_for_each_safe(script_origins, bucket, tmp, origin, node) {
        hash_del(&origin->node);
        hlist_add_head(&origin->node, &retired);
    }
    script_origin_count = 0;
    spin_unlock_irqrestore(&script_origin_lock, irq);
    hlist_for_each_entry_safe(origin, tmp, &retired, node) {
        hlist_del(&origin->node);
        script_origin_dispose(origin->fork_reserved);
        script_origin_dispose(origin);
    }
}

