#include <linux/cache.h>
#include <linux/compiler.h>
#include <linux/compiler_types.h>

#include "feature/sulog.h"
#include "klog.h" // IWYU pragma: keep
#include "policy/feature.h"
#include "sulog/event.h"
#include "sulog/fd.h"

static bool csu_sulog_enabled __read_mostly = false;

static int sulog_feature_get(u64 *value)
{
    *value = READ_ONCE(csu_sulog_enabled) ? 1 : 0;
    return 0;
}

static int sulog_feature_set(u64 value)
{
    bool enable = value != 0;

    WRITE_ONCE(csu_sulog_enabled, enable);
    pr_info("sulog: set to %d\n", enable);
    return 0;
}

static const struct csu_feature_handler sulog_handler = {
    .feature_id = CSU_FEATURE_SULOG,
    .name = "sulog",
    .get_handler = sulog_feature_get,
    .set_handler = sulog_feature_set,
};

bool csu_sulog_is_enabled(void)
{
    return READ_ONCE(csu_sulog_enabled);
}

void __init csu_sulog_init(void)
{
    int ret;

    csu_sulog_enabled = false;

    ret = csu_register_feature_handler(&sulog_handler);
    if (ret) {
        pr_err("Failed to register sulog feature handler\n");
        return;
    }

    ret = csu_sulog_events_init();
    if (ret) {
        pr_err("Failed to initialize sulog events: %d\n", ret);
        csu_unregister_feature_handler(CSU_FEATURE_SULOG);
        return;
    }

    csu_sulog_fd_init();
}

void __exit csu_sulog_exit(void)
{
    csu_sulog_fd_exit();
    csu_sulog_events_exit();
    csu_unregister_feature_handler(CSU_FEATURE_SULOG);
}
