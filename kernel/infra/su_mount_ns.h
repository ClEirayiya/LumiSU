#ifndef __CSU_SU_MOUNT_NS_H
#define __CSU_SU_MOUNT_NS_H

#include <linux/types.h>

#define CSU_NS_INHERITED 0
#define CSU_NS_GLOBAL 1
#define CSU_NS_INDIVIDUAL 2

struct csu_mns_tw {
    struct callback_head cb;
    int32_t ns_mode;
};

void setup_mount_ns(int32_t ns_mode);

#endif
