#ifndef __CSU_H_MANAGER_IDENTITY
#define __CSU_H_MANAGER_IDENTITY

#include <linux/cred.h>
#include <linux/types.h>

#define CSU_INVALID_APPID -1
#define CSU_PER_USER_RANGE 100000

#ifdef CONFIG_CSU_DISABLE_MANAGER
static inline bool csu_is_manager_appid_valid()
{
    return true;
}

static inline bool is_manager()
{
    return current_uid().val == 0;
}

static inline bool is_uid_manager(uid_t uid)
{
    return uid == 0;
}

static inline uid_t csu_get_manager_appid()
{
    return 0;
}

static inline void csu_set_manager_appid(uid_t appid)
{
    (void)appid;
}

static inline void csu_invalidate_manager_uid()
{
}
#else
extern uid_t csu_manager_appid; // DO NOT DIRECT USE

static inline bool csu_is_manager_appid_valid()
{
    return csu_manager_appid != CSU_INVALID_APPID;
}

static inline bool is_manager()
{
    return unlikely(csu_manager_appid == current_uid().val % CSU_PER_USER_RANGE);
}

static inline bool is_uid_manager(uid_t uid)
{
    return unlikely(csu_manager_appid == uid % CSU_PER_USER_RANGE);
}

static inline uid_t csu_get_manager_appid()
{
    return csu_manager_appid;
}

static inline void csu_set_manager_appid(uid_t appid)
{
    csu_manager_appid = appid;
}

static inline void csu_invalidate_manager_uid()
{
    csu_manager_appid = CSU_INVALID_APPID;
}
#endif

#endif // __CSU_H_MANAGER_IDENTITY
