#ifndef __CSU_MODULE_BLACKLIST_H
#define __CSU_MODULE_BLACKLIST_H

#include <linux/types.h>

// Block the modules named in the `block_modules` param from loading by merging
// them into the kernel's native `module_blacklist`. Call once at init, after
// the symbol resolver is up and before vendor modules are loaded.
void csu_module_blacklist_init(void);

// Merge more names into the same list at runtime, from the manager's policy ioctl.
// Idempotent per name; the merged string is rebuilt and published atomically, so a load
// racing the update sees either the old list or the new one, never a partial string.
void csu_module_blacklist_add(const char *const *names, u32 count);

// Teardown hook. Intentionally keeps the merged list installed; see the
// implementation for why the pointer is not restored.
void csu_module_blacklist_exit(void);

#endif
