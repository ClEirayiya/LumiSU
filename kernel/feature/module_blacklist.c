#include <asm/barrier.h>
#include <linux/init.h>
#include <linux/moduleparam.h>
#include <linux/mutex.h>
#include <linux/slab.h>
#include <linux/smp.h>
#include <linux/string.h>

#include "feature/module_blacklist.h"
#include "infra/symbol_resolver.h"
#include "klog.h" // IWYU pragma: keep

// Block kernel modules from loading by reusing the kernel's native
// `module_blacklist` (consulted by blacklisted() before a module is laid out),
// instead of hooking init_module/finit_module. It is the standard mechanism and
// needs nothing maintained on our side.
//
// The list is supplied via the `block_modules=name1,name2,...` module param,
// which flows in through csu_config (boot-patch / boot-patch-v2) or the kernel
// cmdline (built-in). Names use the kernel form (underscores, e.g.
// `oplus_secure_guard`).
//
// Developer only: a blocked module fails to load with EPERM, which first stage
// init treats as fatal for anything in modules.load / modules.load.recovery
// that is not in modules.blocklist. Picking safe names is up to the user.

static char block_modules[256];

// The param may be parsed before the slab allocator is up (built-in), so copy
// into a static buffer instead of allocating. Truncate rather than fail: a
// param error would abort the whole ClaudSU load.
static int block_modules_param_set(const char *val, const struct kernel_param *kp)
{
    if (!val || !val[0])
        return 0;

    if (strscpy(block_modules, val, sizeof(block_modules)) < 0)
        pr_err("module_blacklist: block_modules too long, truncated — some modules will not be blocked\n");

    return 0;
}

static const struct kernel_param_ops block_modules_param_ops = {
    // A bare `block_modules` would otherwise fail parse_args() and the load
    .flags = KERNEL_PARAM_OPS_FL_NOARG,
    .set = block_modules_param_set,
};
module_param_cb(block_modules, &block_modules_param_ops, NULL, 0);

// The published string has to outlive the module: the loader reads it without a lock.
// Every rebuild leaks the previous one, which is the price of never handing a reader a
// pointer that is about to be freed.
static DEFINE_MUTEX(blacklist_lock);

static void blacklist_publish(const char *const *extra, u32 count)
{
    char **native_blacklist;
    const char *existing;
    char *merged;
    size_t existing_len;
    size_t extra_len = 0;
    u32 i;

    native_blacklist = (char **)find_kernel_symbol_exact("module_blacklist");
    if (!native_blacklist) {
        pr_warn("module_blacklist: symbol not found, cannot block modules\n");
        return;
    }

    if (!count)
        return;

    existing = *native_blacklist;
    existing_len = existing ? strlen(existing) : 0;
    for (i = 0; i < count; i++)
        extra_len += strlen(extra[i]) + 1;

    merged = kzalloc(existing_len + extra_len + 2, GFP_KERNEL);
    if (!merged) {
        pr_err("module_blacklist: cannot allocate blacklist\n");
        return;
    }
    if (existing_len)
        memcpy(merged, existing, existing_len);
    for (i = 0; i < count; i++) {
        // Names already in the list are not added twice: the merged string is rebuilt
        // from scratch on every call, and a duplicate would grow it without end.
        if (existing_len && strstr(merged, extra[i]))
            continue;
        if (merged[0])
            strcat(merged, ",");
        strcat(merged, extra[i]);
    }

    // Release-publish: pairs with the address dependency in the lockless
    // blacklisted() reader so it can never observe the new pointer before
    // the string contents are visible.
    smp_store_release(native_blacklist, merged);
    // Force every other CPU through a memory barrier so any module load already
    // in flight observes the new list right away (suggested by @backslashxx).
    kick_all_cpus_sync();
    pr_info("module_blacklist: blocking modules: %s\n", merged);
}

// Merge the configured names into the kernel's native module_blacklist.
void __init csu_module_blacklist_init(void)
{
    const char *list[1];
    char *copy;
    char *token;

    if (!block_modules[0])
        return;

    // The param is one comma-separated string; the publish routine wants names.
    copy = kstrdup(block_modules, GFP_KERNEL);
    if (!copy)
        return;
    mutex_lock(&blacklist_lock);
    for (token = strsep(&copy, ","); token; token = strsep(&copy, ",")) {
        if (!token[0])
            continue;
        list[0] = token;
        blacklist_publish(list, 1);
    }
    mutex_unlock(&blacklist_lock);
    kfree(copy);
}

void csu_module_blacklist_add(const char *const *names, u32 count)
{
    mutex_lock(&blacklist_lock);
    blacklist_publish(names, count);
    mutex_unlock(&blacklist_lock);
}

void __exit csu_module_blacklist_exit(void)
{
    // Intentionally does NOT restore the original module_blacklist pointer.
    // The module loader reads module_blacklist in blacklisted() without any
    // lock or READ_ONCE, testing it for NULL and then dereferencing it; swapping
    // the pointer back (especially to the common NULL) could race that reader
    // into a NULL dereference. The merged string already contains any
    // pre-existing entries and lives on the kernel heap, so leaving it installed
    // stays valid even after ClaudSU is unloaded. The one-time, bounded
    // allocation is deliberately leaked.
}
