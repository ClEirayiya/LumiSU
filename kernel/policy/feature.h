#ifndef __CSU_H_FEATURE
#define __CSU_H_FEATURE

#include <linux/types.h>
#include "uapi/feature.h" // IWYU pragma: keep

typedef int (*csu_feature_get_t)(u64 *value);
typedef int (*csu_feature_set_t)(u64 value);

struct csu_feature_handler {
    u32 feature_id;
    const char *name;
    csu_feature_get_t get_handler;
    csu_feature_set_t set_handler;
};

int csu_register_feature_handler(const struct csu_feature_handler *handler);

int csu_unregister_feature_handler(u32 feature_id);

int csu_get_feature(u32 feature_id, u64 *value, bool *supported);

int csu_set_feature(u32 feature_id, u64 value);

// Whether the feature is forced by the force_feature module param, in which
// case csu_set_feature() refuses to change it.
bool csu_feature_is_forced(u32 feature_id);

// Value the boot config forced this feature to, if it was forced at all.
// Useful for handlers that must act before csu_feature_apply_forced() runs.
bool csu_feature_get_forced(u32 feature_id, u64 *value);

// Apply forced feature values not applied yet. Called at several boot stages
// since some handlers can only succeed late (e.g. selinux_hide needs the
// sepolicy backup).
void csu_feature_apply_forced(void);

void csu_feature_init(void);

void csu_feature_exit(void);

#endif // __CSU_H_FEATURE
