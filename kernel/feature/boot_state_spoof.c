// SPDX-License-Identifier: GPL-2.0
#include <linux/init.h>
#include <linux/kernel.h>
#include <linux/slab.h>
#include <linux/kallsyms.h>
#include <linux/static_key.h>
#include <linux/string.h>
#include <linux/types.h>
#include <linux/uaccess.h>

#include "feature/boot_state_spoof.h"
#include "feature/security_guard.h"
#include "infra/symbol_resolver.h"
#include "policy/feature.h"
#include "uapi/supercall.h"

#include "klog.h" // IWYU pragma: keep

// Android turns androidboot.* on the kernel command line into ro.boot.*
// properties during the first stage of init, long before any userspace piece
// of ours runs. Rewriting the command line buffer here - while the kernel is
// still running initcalls, i.e. before the init task exists - is the only way
// to make those properties come out clean from the very first read.
//
// Late load cannot use this: init has already parsed the original string. The
// userspace side covers that case by rewriting ro.boot.* directly.
//
// Off by default: spoofing the boot state changes what every app on the device
// sees, so it has to be asked for explicitly. force_feature=boot_state_spoof:1
// in the boot config turns it on before this initcall runs; the manager writes
// that, and userspace can also flip it later (which repairs the properties, see
// resetprop::spoof_boot_state).
DEFINE_STATIC_KEY_FALSE(csu_boot_state_spoof);

// Every entry carries the bit that arms it, so the manager can decide which
// properties are rewritten instead of taking all of them or none. Two entries
// with the same key but a different bad value belong to the same bit: a
// property is either handled or not.
struct spoof_entry {
	const char *key;
	const char *bad;
	const char *good;
	u32 mask;
};

// good must have the same length as bad: it is written into the kernel's own
// command line buffer, whose length init has already accounted for when it
// sized /proc/cmdline. Padding uses spaces, which terminate a value exactly
// like the separator that follows the token would.
static const struct spoof_entry spoof_entries[] = {
	{ "androidboot.verifiedbootstate=", "orange", "green ", CSU_SPOOF_VERIFIEDBOOTSTATE },
	{ "androidboot.verifiedbootstate=", "yellow", "green ", CSU_SPOOF_VERIFIEDBOOTSTATE },
	{ "androidboot.flash.locked=", "0", "1", CSU_SPOOF_FLASH_LOCKED },
	{ "androidboot.vbmeta.device_state=", "unlocked", "locked  ", CSU_SPOOF_VBMETA_STATE },
	{ "androidboot.warranty_bit=", "1", "0", CSU_SPOOF_WARRANTY_BIT },
	{ "androidboot.is_ever_orange=", "1", "0", CSU_SPOOF_EVER_ORANGE },
	{ "androidboot.realmebootstate=", "orange", "green ", CSU_SPOOF_REALMEBOOTSTATE },
};

#define SPOOF_ENTRIES ARRAY_SIZE(spoof_entries)

static unsigned int spoof_count;

// A key must start a token: either the very beginning of the buffer, or the
// character before it is a separator. Without this, strstr would also match
// the tail of an unrelated key that happens to end with the one we look for.
static bool at_token_start(const char *buf, const char *hit)
{
	if (hit == buf)
		return true;
	switch (hit[-1]) {
	case ' ':
	case '\t':
	case '\n':
		return true;
	default:
		return false;
	}
}

static bool spoof_armed(u32 mask)
{
	return !mask || (csu_security_guard_spoof_mask() & mask);
}

// Rewrite every occurrence of <key><bad> as <key><good> in place.
static void spoof_buffer(char *buf, const struct spoof_entry *entry)
{
	size_t key_len = strlen(entry->key);
	size_t bad_len = strlen(entry->bad);
	size_t good_len = strlen(entry->good);
	char *hit = buf;

	if (bad_len != good_len) {
		// Would change the buffer length; refuse rather than corrupt it.
		pr_err("boot_state_spoof: entry %s%s has mismatched length\n", entry->key, entry->bad);
		return;
	}

	while ((hit = strstr(hit, entry->key)) != NULL) {
		char *value = hit + key_len;

		if (!at_token_start(buf, hit)) {
			hit = value;
			continue;
		}
		if (!strncmp(value, entry->bad, bad_len)) {
			memcpy(value, entry->good, good_len);
			spoof_count++;
		}
		hit = value;
	}
}

// saved_command_line is a char * in .data..ro_after_init pointing at a
// memblock buffer. The pointer is read-only by then, the buffer is not.
static void spoof_saved_command_line(void)
{
	char **slot;
	char *buf;

	// The declaration lives in init/main.c and is not exported, so resolve it
	// through kallsyms. Missing means we simply cannot help on this kernel.
	slot = (char **)(uintptr_t)find_kernel_symbol_exact("saved_command_line");
	if (!slot) {
		pr_warn("boot_state_spoof: saved_command_line not found, skip\n");
		return;
	}

	buf = *slot;
	if (!buf || !*buf) {
		pr_warn("boot_state_spoof: command line is empty, skip\n");
		return;
	}

	for (size_t i = 0; i < SPOOF_ENTRIES; i++) {
		if (!spoof_armed(spoof_entries[i].mask))
			continue;
		spoof_buffer(buf, &spoof_entries[i]);
	}

	pr_info("boot_state_spoof: %u value(s) rewritten in the kernel command line\n", spoof_count);
}

// /proc/bootconfig is the second, independent copy of the same boot
// parameters, and Android init imports androidboot.* from it as well. The
// buffer is built by fs_initcall(proc_boot_config_init), i.e. before any
// module_init runs, so by the time we get here it already holds the original
// values and only an in-place rewrite is possible.
//
// Its format is key = "value", not key=value, hence the separate walker.
static void spoof_bootconfig_buffer(char *buf, const struct spoof_entry *entry)
{
	size_t name_len = strlen(entry->key) - 1; // drop the trailing '='
	size_t bad_len = strlen(entry->bad);
	size_t good_len = strlen(entry->good);
	char name[64];
	char *hit = buf;

	if (bad_len != good_len || name_len >= sizeof(name))
		return;

	memcpy(name, entry->key, name_len);
	name[name_len] = '\0';

	while ((hit = strstr(hit, name)) != NULL) {
		char *p = hit + name_len;

		if (!at_token_start(buf, hit)) {
			hit = p;
			continue;
		}
		while (*p == ' ' || *p == '\t')
			p++;
		if (*p != '=') {
			hit = p;
			continue;
		}
		p++;
		while (*p == ' ' || *p == '\t')
			p++;
		if (*p != '"') {
			hit = p;
			continue;
		}
		p++;
		if (!strncmp(p, entry->bad, bad_len)) {
			// good is padded with spaces so that it has the same length as
			// bad, but here the value is quoted: writing the padding inside
			// the quotes would make /proc/bootconfig report "green ", which
			// any parser comparing it against green would notice. Move the
			// closing quote up and leave the padding outside it instead.
			size_t core_len = good_len;

			while (core_len && entry->good[core_len - 1] == ' ')
				core_len--;

			memcpy(p, entry->good, core_len);
			p[core_len] = '"';
			memset(p + core_len + 1, ' ', good_len - core_len);
			spoof_count++;
		}
		hit = p;
	}
}

static void spoof_saved_boot_config(void)
{
	char **slot;
	char *buf;

	// File-static in fs/proc/bootconfig.c; only reachable through kallsyms.
	slot = (char **)(uintptr_t)find_kernel_symbol_exact("saved_boot_config");
	if (!slot) {
		pr_info("boot_state_spoof: no saved_boot_config, nothing to rewrite\n");
		return;
	}

	buf = *slot;
	if (!buf || !*buf) {
		// No bootconfig on this device: /proc/bootconfig is empty.
		pr_info("boot_state_spoof: bootconfig is empty, skip\n");
		return;
	}

	for (size_t i = 0; i < SPOOF_ENTRIES; i++) {
		if (!spoof_armed(spoof_entries[i].mask))
			continue;
		spoof_bootconfig_buffer(buf, &spoof_entries[i]);
	}
}

/* ------------------------------------------------------------------ probe */

// Is this name one of the keys this build can rewrite?
static bool spoof_key_known(const char *name, size_t len)
{
	for (size_t i = 0; i < SPOOF_ENTRIES; i++) {
		size_t key_len = strlen(spoof_entries[i].key) - 1;

		if (key_len == len && !strncmp(spoof_entries[i].key, name, len))
			return true;
	}
	return false;
}

// Which properties currently carry the value we would rewrite. A property that
// is already clean is not "present": patching it would change nothing.
static u32 spoof_present_mask(const char *buf)
{
	u32 present = 0;

	if (!buf)
		return 0;

	for (size_t i = 0; i < SPOOF_ENTRIES; i++) {
		char needle[96];
		size_t key_len = strlen(spoof_entries[i].key);
		char *hit;

		if (key_len + strlen(spoof_entries[i].bad) >= sizeof(needle))
			continue;
		memcpy(needle, spoof_entries[i].key, key_len);
		strcpy(needle + key_len, spoof_entries[i].bad);

		hit = strstr(buf, needle);
		while (hit) {
			if (at_token_start(buf, hit)) {
				present |= spoof_entries[i].mask;
				break;
			}
			hit = strstr(hit + key_len, needle);
		}
	}
	return present;
}

/*
 * Walk the command line for androidboot.* keys this build does not handle.
 *
 * The distinction the manager needs is between "this kernel lacks a buffer we
 * would need" (reachable bits) and "this kernel reports a property we never
 * taught this build about" (unknown names). The first cannot be fixed by
 * patching, the second can be patched around - the owner gets to choose
 * whether to give up that property or the boot.
 */
static void spoof_collect_unknown(const char *buf, struct csu_spoof_probe_cmd *out)
{
	const char *p = buf;

	while (p && *p && out->unknown_count < CSU_SPOOF_UNKNOWN_MAX) {
		const char *end = strchrnul(p, ' ');
		size_t len = (size_t)(end - p);

		if (len > 12 && !strncmp(p, "androidboot.", 12)) {
			const char *eq = memchr(p, '=', len);
			size_t name_len = eq ? (size_t)(eq - p) : len;

			if (!spoof_key_known(p, name_len) && name_len < CSU_SPOOF_UNKNOWN_NAME_MAX) {
				u32 i;
				bool seen = false;

				for (i = 0; i < out->unknown_count; i++) {
					if (strlen(out->unknown[i]) == name_len &&
					    !strncmp(out->unknown[i], p, name_len))
						seen = true;
				}
				if (!seen) {
					memcpy(out->unknown[out->unknown_count], p, name_len);
					out->unknown[out->unknown_count][name_len] = '\0';
					out->unknown_count++;
				}
			}
		}
		p = *end ? end + 1 : end;
	}
}

int csu_boot_state_spoof_probe_user(u64 uarg)
{
	struct csu_spoof_probe_cmd cmd;
	char **slot;
	char *buf;
	char *copy = NULL;
	u32 handled = 0;

	memset(&cmd, 0, sizeof(cmd));

	for (size_t i = 0; i < SPOOF_ENTRIES; i++)
		handled |= spoof_entries[i].mask;
	cmd.handled = handled & csu_security_guard_spoof_mask();

	slot = (char **)(uintptr_t)find_kernel_symbol_exact("saved_command_line");
	if (slot) {
		cmd.reachable |= CSU_SPOOF_PROBE_CMDLINE;
		buf = *slot;
		if (buf && *buf) {
			cmd.reachable |= CSU_SPOOF_PROBE_CMDLINE_KEYS;
			cmd.present = spoof_present_mask(buf);
			copy = kstrdup(buf, GFP_KERNEL);
		}
	}

	slot = (char **)(uintptr_t)find_kernel_symbol_exact("saved_boot_config");
	if (slot)
		cmd.reachable |= CSU_SPOOF_PROBE_BOOTCONFIG;

	if (copy) {
		// Only the command line is scanned for unknown keys: it is the copy
		// Android init reads first, and the bootconfig copy carries the same
		// names. Reporting the same name twice would only confuse the card.
		spoof_collect_unknown(copy, &cmd);
		kfree(copy);
	}

	if (copy_to_user((void __user *)(uintptr_t)uarg, &cmd, sizeof(cmd)))
		return -EFAULT;
	return 0;
}

/* ------------------------------------------------------------------ feature */

static int boot_state_spoof_feature_get(u64 *value)
{
	*value = static_key_enabled(&csu_boot_state_spoof) ? 1 : 0;
	return 0;
}

static int boot_state_spoof_feature_set(u64 value)
{
	bool enable = value != 0;

	if (enable) {
		static_key_enable(&csu_boot_state_spoof.key);
	} else {
		static_key_disable(&csu_boot_state_spoof.key);
	}
	// Switching this at runtime cannot undo the command line rewrite that
	// already happened, nor the ro.boot.* properties init derived from it.
	// The userspace side re-reads this value and repairs those properties.
	pr_info("boot_state_spoof: set to %d\n", enable);
	return 0;
}

/*
 * The mask is its own feature id rather than a second value behind
 * boot_state_spoof: the two answer different questions, and a page that reads the mask
 * needs to know whether this kernel has the notion at all.
 */
static int spoof_mask_feature_get(u64 *value)
{
	*value = csu_security_guard_spoof_mask();
	return 0;
}

static int spoof_mask_feature_set(u64 value)
{
	struct csu_kernel_policy_cmd cmd = {
		.flags = CSU_KERNEL_POLICY_SPOOF,
		.spoof_mask = (u32)value & CSU_SPOOF_ALL,
	};

	// The user-pointer flavour validates and copies exactly like the ioctl does; the
	// address is a kernel one here, and copy_from_user on kernel memory succeeds on
	// every tree this module supports.
	return csu_security_guard_policy_user((u64)(uintptr_t)&cmd);
}

static const struct csu_feature_handler boot_state_spoof_handler = {
	.feature_id = CSU_FEATURE_BOOT_STATE_SPOOF,
	.name = "boot_state_spoof",
	.get_handler = boot_state_spoof_feature_get,
	.set_handler = boot_state_spoof_feature_set,
};

static const struct csu_feature_handler spoof_mask_handler = {
	.feature_id = CSU_FEATURE_SPOOF_MASK,
	.name = "spoof_mask",
	.get_handler = spoof_mask_feature_get,
	.set_handler = spoof_mask_feature_set,
};

void __init csu_boot_state_spoof_init(void)
{
	u64 forced;

	if (csu_register_feature_handler(&boot_state_spoof_handler)) {
		pr_err("Failed to register boot_state_spoof feature handler\n");
		return;
	}
	if (csu_register_feature_handler(&spoof_mask_handler))
		pr_err("Failed to register spoof_mask feature handler\n");

	// The default is off. force_feature=boot_state_spoof:1 (module parameters
	// are parsed before any module_init runs) is what turns this on in time to
	// rewrite the command line. csu_feature_apply_forced() would be too late:
	// init parses the command line long before post-fs-data.
	//
	// Flip the static key here as well, so that csu_get_feature() reports what
	// actually happened instead of the compile-time default.
	if (csu_feature_get_forced(CSU_FEATURE_BOOT_STATE_SPOOF, &forced)) {
		if (forced)
			static_key_enable(&csu_boot_state_spoof.key);
		else
			static_key_disable(&csu_boot_state_spoof.key);
	}

	if (!static_branch_unlikely(&csu_boot_state_spoof)) {
		pr_info("boot_state_spoof: off, leaving the boot state untouched\n");
		return;
	}

	spoof_saved_command_line();
	spoof_saved_boot_config();
}

void __exit csu_boot_state_spoof_exit(void)
{
	csu_unregister_feature_handler(CSU_FEATURE_SPOOF_MASK);
	csu_unregister_feature_handler(CSU_FEATURE_BOOT_STATE_SPOOF);
}
