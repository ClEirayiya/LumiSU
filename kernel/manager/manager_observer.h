#ifndef __CSU_H_MANAGER_OBSERVER
#define __CSU_H_MANAGER_OBSERVER

#ifdef CONFIG_CSU_DISABLE_MANAGER
static inline int csu_observer_init(void)
{
    return 0;
}

static inline void csu_observer_exit(void)
{
}
#else
int csu_observer_init(void);
void csu_observer_exit(void);
#endif

#endif // __CSU_H_MANAGER_OBSERVER
