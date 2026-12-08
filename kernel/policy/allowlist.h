#ifndef __CSU_H_ALLOWLIST
#define __CSU_H_ALLOWLIST

#include <linux/types.h>
#include <linux/uidgid.h>
#include "uapi/app_profile.h"

#define PER_USER_RANGE 100000
#define WEBVIEW_ZYGOTE_UID 1053
#define FIRST_APPLICATION_UID 10000
#define LAST_APPLICATION_UID 19999
#define FIRST_ISOLATED_UID 99000
#define LAST_ISOLATED_UID 99999

void csu_allowlist_init(void);

void csu_allowlist_exit(void);

void csu_load_allow_list(void);

// Check if the uid is in allow list
bool __csu_is_allow_uid(uid_t uid);
#define csu_is_allow_uid(uid) unlikely(__csu_is_allow_uid(uid))

// Check if the uid is in allow list, or current is csu domain root.
// Only reflects the grant state, use csu_is_allow_uid_for_current() to
// authorize current.
bool csu_is_uid_granted_root(uid_t uid);

// csu_is_uid_granted_root() plus extra restrictions on current, e.g. shell
// may have to descend from adbd or a csu domain process
bool __csu_is_allow_uid_for_current(uid_t uid);
#define csu_is_allow_uid_for_current(uid) unlikely(__csu_is_allow_uid_for_current(uid))

bool csu_get_allow_list(int *array, u16 length, u16 *out_length, u16 *out_total, bool allow);

void csu_prune_allowlist(bool (*is_uid_exist)(uid_t, char *, void *), void *data);
void csu_persistent_allow_list();

// should be called with rcu read lock
struct app_profile *csu_get_app_profile(uid_t uid);
// only used to put the app_profile returned by csu_get_app_profile
void csu_put_app_profile(struct app_profile *);
int csu_set_app_profile(struct app_profile *);

bool csu_uid_should_umount(uid_t uid);
struct root_profile *csu_get_root_profile(uid_t uid);
// only used to put the root_profile returned by csu_get_root_profile
void csu_put_root_profile(struct root_profile *);

static inline bool is_appuid(uid_t uid)
{
    uid_t appid = uid % PER_USER_RANGE;
    return appid >= FIRST_APPLICATION_UID && appid <= LAST_APPLICATION_UID;
}

static inline bool is_isolated_process(uid_t uid)
{
    uid_t appid = uid % PER_USER_RANGE;
    return appid >= FIRST_ISOLATED_UID && appid <= LAST_ISOLATED_UID;
}
#endif
