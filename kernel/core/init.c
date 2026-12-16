#include <linux/export.h>
#include <linux/fs.h>
#include <linux/kobject.h>
#include <linux/module.h>
#include <linux/rcupdate.h>
#include <linux/sched.h>
#include <linux/workqueue.h>
#include <linux/moduleparam.h>

#include "policy/allowlist.h"
#include "policy/app_profile.h"
#include "policy/feature.h"
#include "klog.h" // IWYU pragma: keep
#include "manager/manager_observer.h"
#include "manager/throne_tracker.h"
#include "hook/syscall_hook_manager.h"
#include "hook/lsm_hook.h"
#include "runtime/csud.h"
#include "runtime/csud_boot.h"
#include "feature/sulog.h"
#include "supercall/supercall.h"
#include "csu.h"
#include "infra/file_wrapper.h"
#include "selinux/selinux.h"
#include "hook/syscall_hook.h"
#include "feature/adb_root.h"
#include "feature/selinux_hide.h"
#include "feature/module_blacklist.h"
#include "feature/shell_su_adb_only.h"
#include "feature/boot_state_spoof.h"
#include "feature/susfs_flag.h"
#include "feature/security_guard.h"
#include "feature/block_guard.h"
#include "feature/script_guard.h"
#include "infra/symbol_resolver.h"
#include "preinit/preinit.h"

#if defined(__x86_64__) && !defined(CONFIG_CSU_X86_PATCH_SYSCALL_DISPATCHER)
#include <asm/cpufeature.h>
#include <linux/version.h>
#ifndef X86_FEATURE_INDIRECT_SAFE
#error "FATAL: Your kernel is missing the indirect syscall bypass patches!"
#endif
#endif

// workaround for A12-5.10 kernel
// Some third-party kernel (e.g. linegaeOS) uses wrong toolchain, which supports
// CC_HAVE_STACKPROTECTOR_SYSREG while gki's toolchain doesn't.
// Therefore, csu lkm, which uses gki toolchain, requires this __stack_chk_guard,
// while those third-party kernel can't provide.
// Thus, we manually provide it instead of using kernel's
#if defined(CONFIG_STACKPROTECTOR) &&                                                                                  \
    (defined(CONFIG_ARM64) && defined(MODULE) && !defined(CONFIG_STACKPROTECTOR_PER_TASK))
#include <linux/stackprotector.h>
#include <linux/random.h>
unsigned long __stack_chk_guard __ro_after_init __attribute__((visibility("hidden")));

__attribute__((no_stack_protector)) void __init csu_setup_stack_chk_guard()
{
    unsigned long canary;

    /* Try to get a semi random initial value. */
    get_random_bytes(&canary, sizeof(canary));
    canary ^= LINUX_VERSION_CODE;
    canary &= CANARY_MASK;
    __stack_chk_guard = canary;
}

__attribute__((naked)) int __init claudsu_init_early(void)
{
    asm("mov x19, x30;\n"
        "bl csu_setup_stack_chk_guard;\n"
        "mov x30, x19;\n"
        "b claudsu_init;\n");
}
#define NEED_OWN_STACKPROTECTOR 1
#else
#define NEED_OWN_STACKPROTECTOR 0
#endif

struct cred *csu_cred;
bool csu_late_loaded;

#ifdef CONFIG_CSU_DEBUG
bool allow_shell = true;
#else
bool allow_shell = false;
#endif
module_param(allow_shell, bool, 0);

bool csu_no_custom_rc = false;
module_param_named(norc, csu_no_custom_rc, bool, 0);

#ifdef MODULE
bool csu_bundled = false;
module_param_named(bundled, csu_bundled, bool, 0);
#endif

int __init claudsu_init(void)
{
    int ret;

    pr_info("welcome to ClaudSU version " __stringify(KERNEL_SU_VERSION) ", package name " CSU_PACKAGE_NAME "\n");
#if defined(__x86_64__) && !defined(CONFIG_CSU_X86_PATCH_SYSCALL_DISPATCHER)
    // If the kernel has the hardening patch, X86_FEATURE_INDIRECT_SAFE must be set
    if (!boot_cpu_has(X86_FEATURE_INDIRECT_SAFE)) {
        pr_alert("*************************************************************");
        pr_alert("**     NOTICE NOTICE NOTICE NOTICE NOTICE NOTICE NOTICE    **");
        pr_alert("**                                                         **");
        pr_alert("**        X86_FEATURE_INDIRECT_SAFE is not enabled!        **");
        pr_alert("**      ClaudSU will abort initialization to prevent      **");
        pr_alert("**                     kernel panic.                       **");
        pr_alert("**                                                         **");
        pr_alert("**     NOTICE NOTICE NOTICE NOTICE NOTICE NOTICE NOTICE    **");
        pr_alert("*************************************************************");
        return -ENOSYS;
    }
#endif

#ifdef MODULE
    csu_late_loaded = (current->pid != 1);
#else
    csu_late_loaded = false;
#endif

#ifdef CONFIG_CSU_DEBUG
    pr_alert("*************************************************************");
    pr_alert("**     NOTICE NOTICE NOTICE NOTICE NOTICE NOTICE NOTICE    **");
    pr_alert("**                                                         **");
    pr_alert("**         You are running ClaudSU in DEBUG mode          **");
    pr_alert("**                                                         **");
    pr_alert("**     NOTICE NOTICE NOTICE NOTICE NOTICE NOTICE NOTICE    **");
    pr_alert("*************************************************************");
#endif
    if (allow_shell) {
        pr_alert("shell is allowed at init!");
    }

    csu_cred = prepare_creds();
    if (!csu_cred) {
        pr_err("prepare cred failed!\n");
        return -ENOSYS;
    }

    pr_info("initializing symbol resolver\n");
    csu_init_symbol_resolver();

    ret = csu_selinux_inode_init();
    if (ret) {
        put_cred(csu_cred);
        csu_cred = NULL;
        return ret;
    }

    csu_syscall_hook_init();
    csu_script_guard_init();

    // Block modules early, before vendor modules are loaded in second stage.
    csu_module_blacklist_init();

    csu_feature_init();
    csu_sulog_init();
    csu_adb_root_init();
    csu_lsm_hook_init();
    csu_selinux_hide_init();
    csu_shell_su_adb_only_init();
    // Must run before the init task starts: it rewrites the kernel command
    // line that Android init turns into ro.boot.* properties.
    csu_boot_state_spoof_init();
    csu_susfs_flag_init();

    csu_supercalls_init();
    csu_app_profile_init();

    if (csu_late_loaded) {
        pr_info("late load mode, skipping kprobe hooks\n");

        apply_claudsu_rules();
        cache_sid();
        setup_csu_cred();

        // Grant current process (csud late-load) root
        // with CSU SELinux domain before enforcing SELinux, so it
        // can continue to access /data/app etc. after enforcement.
        escape_to_root_for_init();

        csu_allowlist_init();
        csu_load_allow_list();

        csu_security_guard_init();
        csu_syscall_hook_manager_init();
        csu_block_guard_init();

        csu_throne_tracker_init();
        csu_observer_init();
        csu_file_wrapper_init();

        csu_boot_completed = true;
        track_throne(false);

        csu_feature_apply_forced();

        if (!getenforce()) {
            pr_info("Permissive SELinux, enforcing\n");
            setenforce(true);
        }

    } else {
        csu_security_guard_init();
        csu_syscall_hook_manager_init();
        csu_block_guard_init();

        csu_allowlist_init();

        csu_throne_tracker_init();

        csu_csud_init();

        csu_preinit_init();

        csu_file_wrapper_init();
    }

#ifdef MODULE
#ifndef CONFIG_CSU_DEBUG
    kobject_del(&THIS_MODULE->mkobj.kobj);
#endif
#endif
    return 0;
}

void __exit claudsu_exit(void)
{
    // Cancel consent waits before removing the syscall and lifetime hooks.
    csu_script_guard_exit();
    // Phase 1: Stop all hooks first to prevent new callbacks
    csu_syscall_hook_manager_exit();
    csu_security_guard_exit();
    csu_block_guard_exit();

    csu_supercalls_exit();

    if (!csu_late_loaded) {
        csu_csud_exit();
        csu_preinit_exit();
    }

    // Wait for any in-flight RCU readers (e.g. handler traversing allow_list)
    synchronize_rcu();

    // Phase 2: Now safe to release data structures
    csu_observer_exit();

    csu_throne_tracker_exit();

    csu_allowlist_exit();

    csu_shell_su_adb_only_exit();
    csu_boot_state_spoof_exit();
    csu_susfs_flag_exit();
    csu_selinux_hide_exit();
    csu_lsm_hook_exit();
    csu_adb_root_exit();
    csu_sulog_exit();
    csu_feature_exit();
    csu_module_blacklist_exit();

    put_cred(csu_cred);
}

#if NEED_OWN_STACKPROTECTOR
module_init(claudsu_init_early);
#else
module_init(claudsu_init);
#endif
module_exit(claudsu_exit);

MODULE_LICENSE("GPL");
MODULE_AUTHOR("weishu");
MODULE_DESCRIPTION("Android ClaudSU");
MODULE_INFO(claudsu_source_hash, CSU_SOURCE_HASH);
MODULE_INFO(claudsu_kmi, CSU_KMI);
MODULE_INFO(claudsu_version, __stringify(CSU_VERSION));
MODULE_INFO(claudsu_manager, CSU_PACKAGE_NAME);
MODULE_INFO(claudsu_certificate, EXPECTED_HASH);
#if LINUX_VERSION_CODE >= KERNEL_VERSION(6, 13, 0)
MODULE_IMPORT_NS("VFS_internal_I_am_really_a_filesystem_and_am_NOT_a_driver");
#else
MODULE_IMPORT_NS(VFS_internal_I_am_really_a_filesystem_and_am_NOT_a_driver);
#endif
