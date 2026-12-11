#ifndef __CSU_H_SEPOLICY
#define __CSU_H_SEPOLICY

#include <linux/types.h>

#include "ss/policydb.h"

struct selinux_policy *csu_dup_sepolicy(struct selinux_policy *old_pol);

void csu_destroy_sepolicy(struct selinux_policy *orig);

// Operation on types
bool csu_type(struct policydb *db, const char *name, const char *attr);
bool csu_attribute(struct policydb *db, const char *name);
bool csu_permissive(struct policydb *db, const char *type);
bool csu_enforce(struct policydb *db, const char *type);
bool csu_typeattribute(struct policydb *db, const char *type, const char *attr);
bool csu_exists(struct policydb *db, const char *type);

// Return 1 when the type value is from the initial policy, 0 when it is not, and -1 when metadata is unavailable
int csu_type_is_original(struct policydb *db, u32 policy_generation, u32 type_value);
bool csu_set_original_types(struct policydb *db, struct policydb *orig_db, u32 policy_generation);
bool csu_advance_original_types(struct policydb *db, struct policydb *old_db, u32 old_policy_generation,
                                u32 policy_generation);

// Access vector rules
bool csu_allow(struct policydb *db, const char *src, const char *tgt, const char *cls, const char *perm);
bool csu_deny(struct policydb *db, const char *src, const char *tgt, const char *cls, const char *perm);
bool csu_auditallow(struct policydb *db, const char *src, const char *tgt, const char *cls, const char *perm);
bool csu_dontaudit(struct policydb *db, const char *src, const char *tgt, const char *cls, const char *perm);

// Extended permissions access vector rules
bool csu_allowxperm(struct policydb *db, const char *src, const char *tgt, const char *cls, const char *range);
bool csu_auditallowxperm(struct policydb *db, const char *src, const char *tgt, const char *cls, const char *range);
bool csu_dontauditxperm(struct policydb *db, const char *src, const char *tgt, const char *cls, const char *range);

// Type rules
bool csu_type_transition(struct policydb *db, const char *src, const char *tgt, const char *cls, const char *def,
                         const char *obj);
bool csu_type_change(struct policydb *db, const char *src, const char *tgt, const char *cls, const char *def);
bool csu_type_member(struct policydb *db, const char *src, const char *tgt, const char *cls, const char *def);

// File system labeling
bool csu_genfscon(struct policydb *db, const char *fs_name, const char *path, const char *ctx);

#endif
