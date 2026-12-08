package me.weishu.claudsu.ui.util

/**
 * Three-way version handshake between the manager, the daemon on disk and the kernel.
 *
 * A failed shell, missing userspace and an incompatible driver are different observations.
 * None of them, by itself, establishes why a device lost root after a previous boot.
 */
internal const val REQUIRED_KERNEL_UAPI = 11
internal const val MINIMUM_KERNEL_VERSION = 32740

internal enum class RootCause {
    OK,

    /** `su` ran and refused; the daemon answered. */
    SU_FAILED,

    /** The daemon never answered, but the kernel reported a modern protocol. */
    DAEMON_SILENT,

    /** The kernel answered `get_info` with something the daemon cannot parse. */
    PROTOCOL_REJECTED,

    /** A measured kernel version or protocol is below the supported minimum. */
    VERSION_MISMATCH,

    /** The on-disk CLI and the APK differ; this is not evidence that the kernel is old. */
    USERSPACE_MISMATCH,
}

internal data class KernelInfo(
    val version: Int? = null,
    val uapiVersion: Int? = null,
    val features: Int? = null,
    /** The source tree hash the running module was built from, when the kernel can report it. */
    val sourceHash: String? = null,
)

internal data class Handshake(
    val managerVersion: String,
    val daemonVersion: String? = null,
    val kernel: KernelInfo = KernelInfo(),
    val requiredUapi: Int = REQUIRED_KERNEL_UAPI,
    val minimumKernel: Int = MINIMUM_KERNEL_VERSION,
    val daemonAnswered: Boolean = daemonVersion != null,
    val suAnswered: Boolean = true,
) {
    val kernelTooOld: Boolean
        get() = (kernel.uapiVersion != null && kernel.uapiVersion in 1 until requiredUapi) ||
            (kernel.version != null && kernel.version in 1 until minimumKernel)

    val restricted: Boolean get() = cause != RootCause.OK

    val cause: RootCause
        get() = when {
            !suAnswered -> RootCause.SU_FAILED
            (kernel.version ?: 0) <= 0 || (kernel.uapiVersion ?: 0) <= 0 -> RootCause.PROTOCOL_REJECTED
            kernelTooOld -> RootCause.VERSION_MISMATCH
            kernel.uapiVersion != requiredUapi -> RootCause.PROTOCOL_REJECTED
            !daemonAnswered || daemonVersion == null -> RootCause.DAEMON_SILENT
            compareVersions(daemonVersion, managerVersion) != 0 -> RootCause.USERSPACE_MISMATCH
            else -> RootCause.OK
        }

    /** A missing on-disk CLI can be installed, but only with existing root and a verified kernel. */
    val mayReplaceBinaries: Boolean
        get() = suAnswered && (kernel.version ?: 0) >= minimumKernel && kernel.uapiVersion == requiredUapi
}

/** `1.0.23-test` and `v1.0.23` compare equal; a missing part counts as zero. */
internal fun compareVersions(left: String?, right: String?): Int {
    fun parts(value: String?): List<Int> {
        val cleaned = value?.trim()?.removePrefix("v")?.removeSuffix("-test").orEmpty()
        return cleaned.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    }
    val a = parts(left)
    val b = parts(right)
    for (index in 0 until maxOf(a.size, b.size)) {
        val diff = (a.getOrNull(index) ?: 0) - (b.getOrNull(index) ?: 0)
        if (diff != 0) return diff
    }
    return 0
}

internal data class HandshakeBanner(
    val title: String,
    val detail: String,
    val actionPatch: String,
    val actionLkm: String,
)

/** The text the user must see instead of a bare "not rooted". */
internal fun handshakeBanner(
    handshake: Handshake,
    title: String,
    detailFormat: String,
    patch: String,
    lkm: String,
): HandshakeBanner? = when (handshake.cause) {
    RootCause.OK -> null
    RootCause.VERSION_MISMATCH -> HandshakeBanner(
        title = title,
        detail = detailFormat.format(
            handshake.kernel.version ?: 0,
            handshake.kernel.uapiVersion ?: 0,
            handshake.requiredUapi,
            handshake.minimumKernel,
        ),
        actionPatch = patch,
        actionLkm = lkm,
    )
    // These are not grounds for recommending a kernel update. The UI supplies localized text.
    RootCause.PROTOCOL_REJECTED, RootCause.DAEMON_SILENT, RootCause.SU_FAILED,
    RootCause.USERSPACE_MISMATCH -> HandshakeBanner(title, detailFormat, "", "")
}

/** Read a complete field, never a substring of another key or a line of stderr. */
private fun String.infoField(key: String): String? = lineSequence().map { it.trim() }
    .filter { it.startsWith("$key:") }.map { it.substringAfter(':').trim() }.singleOrNull()

internal fun parseKernelInfo(text: String): KernelInfo = KernelInfo(
    version = text.infoField("version")?.toIntOrNull()?.takeIf { it > 0 },
    uapiVersion = text.infoField("uapi_version")?.toIntOrNull()?.takeIf { it > 0 },
    features = text.infoField("features")?.removePrefix("0x")?.toUIntOrNull(16)?.toInt(),
    sourceHash = text.infoField("kernel_source_hash")?.takeIf { it.isNotEmpty() && it != "unknown" },
)

internal data class ProbeOutput(val code: Int, val stdout: List<String>, val stderr: List<String>) {
    fun errorDetail(): String = stderr.filter { it.isNotBlank() }.takeLast(3)
        .joinToString(" | ").take(512).ifBlank { "no stderr" }
}
internal data class KernelProbe(val info: KernelInfo, val detail: String, val exitCode: Int)

internal fun parseKernelProbe(output: ProbeOutput): KernelProbe {
    val info = if (output.code == 0) parseKernelInfo(output.stdout.joinToString("\n")) else KernelInfo()
    val detail = "debug info exit=${output.code}; driver=${info.version ?: "?"}; " +
        "uapi=${info.uapiVersion ?: "?"}; ${output.errorDetail()}"
    return KernelProbe(info, detail, output.code)
}

/** `csud --version` reports the binary being executed, not a running service or a kernel. */
internal fun parseInstalledVersion(output: ProbeOutput): String? {
    if (output.code != 0) return null
    val line = output.stdout.map { it.trim() }.filter { it.isNotEmpty() }.singleOrNull() ?: return null
    return Regex("""^(?:\S+\s+)?v?(\d+\.\d+(?:\.\d+)+(?:-[A-Za-z0-9.-]+)?)(?:\s+\([^()]*\))?$""")
        .matchEntire(line)?.groupValues?.get(1)
}

internal data class InstallPreparation(val stage: String, val code: Int, val detail: String) {
    val ok: Boolean get() = stage == "ready" && code == 0
    val message: String get() = "[prepare/$stage] exit=$code: $detail"
}

/** The production gate, with replaceable I/O so tests can assert that blocked paths never write. */
internal fun checkInstallPreparation(
    manager: String, isRoot: Boolean, probe: () -> KernelProbe,
    deploy: () -> ProbeOutput, verify: () -> ProbeOutput,
): InstallPreparation {
    if (!isRoot) return InstallPreparation("shell", -1, "No existing root shell; direct install requires one")
    var stage = "kernel-info"
    return try {
        val p = probe()
        val h = Handshake(manager, kernel = p.info, suAnswered = true)
        if (!h.mayReplaceBinaries) {
            val s = if (p.info.version == null || p.info.uapiVersion == null) stage else "compatibility"
            return InstallPreparation(s, if (p.exitCode != 0) p.exitCode else -1, "${p.detail}; required driver >= ${h.minimumKernel}, UAPI = ${h.requiredUapi}")
        }
        stage = "deploy"
        val d = deploy()
        if (d.code != 0) return InstallPreparation(stage, d.code, d.errorDetail())
        stage = "readback"
        val r = verify()
        if (r.code != 0) return InstallPreparation(stage, r.code, "installed csud missing, unreadable, or different from APK; ${r.errorDetail()}")
        InstallPreparation("ready", 0, p.detail)
    } catch (e: Exception) {
        InstallPreparation(stage, -1, e.message ?: e.javaClass.simpleName)
    }
}

internal fun parseDaemonVersion(text: String): String? = text.lineSequence()
    .firstOrNull { it.startsWith("daemon_version:") }
    ?.substringAfter(':')?.trim()?.takeIf { it.isNotEmpty() }
