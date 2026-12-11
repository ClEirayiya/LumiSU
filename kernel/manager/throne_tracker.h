#ifndef __CSU_H_UID_OBSERVER
#define __CSU_H_UID_OBSERVER

#include <linux/types.h>
#ifdef CONFIG_CSU_DISABLE_MANAGER
static inline void csu_throne_tracker_init()
{
}

static inline void csu_throne_tracker_exit()
{
}

static inline void track_throne(bool prune_only)
{
    (void)prune_only;
}
#else
void csu_throne_tracker_init();

void csu_throne_tracker_exit();

void track_throne(bool prune_only);
#endif

#endif
