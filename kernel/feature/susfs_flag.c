#include <linux/init.h>
#include <linux/kernel.h>
#include <linux/static_key.h>
#include <linux/types.h>

#include "feature/susfs_flag.h"
#include "policy/feature.h"

#include "klog.h" // IWYU pragma: keep

// SUSFS is an out-of-tree kernel module loaded from userspace, so this feature
// is only a switch: it records whether the boot image was patched with the
// intent to load it. There is nothing for the kernel to do at init time, which
// is why the handler has no side effects beyond the static key - the daemon
// reads the flag during post-fs-data and decides whether to call susfs_insmod.
//
// The value is forced from the command line (`force_feature=susfs=1`, written by
// `csud boot-patch --susfs`), so userspace can read it but never flip it: a
// patched boot image is the only thing that can turn this on, exactly like
// boot_state_spoof. That is also why the key is FALSE by default - an image that
// was never patched must not try to load a module that is not there.
static DEFINE_STATIC_KEY_FALSE(csu_susfs_flag);

static int susfs_flag_feature_get(u64 *value)
{
    *value = static_key_enabled(&csu_susfs_flag) ? 1 : 0;
    return 0;
}

static int susfs_flag_feature_set(u64 value)
{
    bool enable = value != 0;

    if (enable) {
        static_key_enable(&csu_susfs_flag.key);
    } else {
        static_key_disable(&csu_susfs_flag.key);
    }

    pr_info("susfs_flag: set to %d\n", enable);
    return 0;
}

static const struct csu_feature_handler susfs_flag_handler = {
    .feature_id = CSU_FEATURE_SUSFS,
    .name = "susfs",
    .get_handler = susfs_flag_feature_get,
    .set_handler = susfs_flag_feature_set,
};

void __init csu_susfs_flag_init(void)
{
    u64 forced;

    if (csu_register_feature_handler(&susfs_flag_handler)) {
        pr_err("Failed to register susfs feature handler\n");
        return;
    }

    // Read the forced value here instead of waiting for csu_feature_apply_forced():
    // the daemon asks during post-fs-data, which is before the usual apply point
    // on the bundled-load path.
    if (csu_feature_get_forced(CSU_FEATURE_SUSFS, &forced)) {
        if (forced) {
            static_key_enable(&csu_susfs_flag.key);
        } else {
            static_key_disable(&csu_susfs_flag.key);
        }
        pr_info("susfs_flag: forced to %llu by the boot config\n", forced);
    }
}

void __exit csu_susfs_flag_exit(void)
{
    csu_unregister_feature_handler(CSU_FEATURE_SUSFS);
}
