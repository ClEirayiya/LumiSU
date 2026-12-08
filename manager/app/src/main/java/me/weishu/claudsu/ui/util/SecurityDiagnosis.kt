package me.weishu.claudsu.ui.util

/**
 * Why the security console cannot act, in the order the answer must be produced.
 *
 * Three failures look identical from the outside ("the daemon did not answer") but need three
 * different next steps. The order is fixed: the kernel's hooks first, because nothing below them
 * can work without them; the daemon second; versions last. A read-only console that says exactly
 * which layer is missing is more useful than a console that silently shows zeros.
 */
internal enum class SecurityBlocker { NONE, KERNEL_HOOKS, DAEMON, VERSION }

/** What each layer reports about itself. Null means "it did not tell us". */
internal data class SecurityVersions(
    val app: String,
    val daemon: String? = null,
    val kernel: String? = null,
)

internal data class SecurityDiagnosis(
    val blocker: SecurityBlocker,
    val versions: SecurityVersions,
    val detail: String? = null,
) {
    val readOnly: Boolean get() = blocker != SecurityBlocker.NONE
    val hooksMissing: Boolean get() = blocker == SecurityBlocker.KERNEL_HOOKS
    val daemonDown: Boolean get() = blocker == SecurityBlocker.DAEMON
    val versionMismatch: Boolean get() = blocker == SecurityBlocker.VERSION
}

/**
 * The kernel keeps its guard symbols in kallsyms when it was compiled with
 * `CONFIG_KALLSYMS`, which every supported GKI build has. Names are visible without an address,
 * so this answers "are the hooks in this kernel" without asking the daemon.
 */
internal fun parseSecurityKernelHooks(kallsyms: String): Boolean =
    kallsyms.contains("csu_security_guard_module") || kallsyms.contains("csu_security_guard_reboot")

/**
 * True when this kernel exposes the guard symbols. `/proc/kallsyms` hides addresses from
 * unprivileged readers but keeps the names, so this works before the daemon exists.
 */
internal fun readKernelHooks(path: String = "/proc/kallsyms"): Boolean? = runCatching {
    val file = java.io.File(path)
    if (!file.canRead()) return@runCatching null
    file.bufferedReader().useLines { lines ->
        lines.any { it.contains("csu_security_guard_module") || it.contains("csu_security_guard_reboot") }
    }
}.getOrNull()

/** `v1.0.22-test` and `1.0.22` are the same build; a suffix is not a version. */
internal fun normalizedVersion(raw: String?): String? {
    val text = raw?.trim()?.removePrefix("v") ?: return null
    // csud answers with "1.0.28-test (uapi: 9)": the parenthesised part is the UAPI level it
    // speaks, not a second version. Comparing the whole line made every stock build disagree with
    // itself, which turned the console read-only - the mode buttons and every add/remove were
    // disabled by a version mismatch that did not exist.
    val token = text.substringBefore(' ').substringBefore('(').trim()
    return token.removeSuffix("-test").trim().takeIf { it.isNotEmpty() }
}

internal fun versionsDisagree(app: String, daemon: String?): Boolean {
    val left = normalizedVersion(app) ?: return false
    val right = normalizedVersion(daemon) ?: return false
    return left != right
}

internal fun diagnoseSecurity(
    kernelHooks: Boolean?,
    daemonAnswered: Boolean,
    daemonKernelOk: Boolean?,
    versions: SecurityVersions,
    detail: String? = null,
): SecurityDiagnosis {
    if (kernelHooks == false) return SecurityDiagnosis(SecurityBlocker.KERNEL_HOOKS, versions, detail)
    if (!daemonAnswered) return SecurityDiagnosis(SecurityBlocker.DAEMON, versions, detail)
    if (daemonKernelOk == false) return SecurityDiagnosis(SecurityBlocker.KERNEL_HOOKS, versions, detail)
    if (versionsDisagree(versions.app, versions.daemon)) {
        return SecurityDiagnosis(SecurityBlocker.VERSION, versions, detail)
    }
    return SecurityDiagnosis(SecurityBlocker.NONE, versions, detail)
}
