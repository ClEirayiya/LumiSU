package me.weishu.claudsu.ui.util

import java.io.File
import java.io.IOException
import java.io.InputStream

/** A selected document is either freshly and completely copied or is not an install input. */
internal fun stageInstallInput(cache: File, suffix: String, open: () -> InputStream?): File {
    val staged = File.createTempFile("csu-input-", suffix, cache)
    var complete = false
    try {
        val size = (open() ?: throw IOException("Document provider returned no stream")).use { input ->
            staged.outputStream().use { output -> input.copyTo(output) }
        }
        if (size == 0L) throw IOException("Selected document is empty")
        complete = true
        return staged
    } finally {
        if (!complete) staged.delete()
    }
}

/**
 * Everything the "direct install" path must prove before it is allowed to touch a partition.
 *
 * The reported post-reboot loss of root has no device trace identifying a partition. A policy
 * check is not evidence of which image previously booted or whether a module actually loaded.
 */
internal enum class PreflightBlocker { OK, PARTITION, KMI_UNPARSED, KMI_MISSING, VERMAGIC, SYMBOLS }

internal data class FlashTarget(
    /** What the user is about to write: `boot` or `init_boot`. */
    val partition: String,
    /** `uname -r` of the running kernel. */
    val release: String,
    /** KMIs this build carries a module for, e.g. `android13-5.10`. */
    val embeddedKmis: List<String>,
    /** Symbols `/proc/kallsyms` exposes; empty when it could not be read. */
    val kernelSymbols: Set<String> = emptySet(),
    /** True when the kernel half needs the security hooks compiled in. */
    val needsSecurityHooks: Boolean = false,
    val layout: BootTargetLayout? = null,
    val expectedSlot: String? = null,
    // An inactive slot may have a different release. Only its own kernel image is evidence.
    val checkRunningKmi: Boolean = true,
)

internal data class PreflightResult(val blocker: PreflightBlocker, val detail: String = "") {
    val allowed: Boolean get() = blocker == PreflightBlocker.OK
}

private val ANDROID_RELEASE = Regex("android(\\d+)-")
private val KERNEL_VERSION = Regex("^(\\d+\\.\\d+)")

/**
 * A real `uname -r` looks like `5.10.198-android13-8-g1234`: the KMI is the Android release plus
 * the kernel major.minor, not a literal `android13-5.10` substring.
 */
internal fun kmiFromRelease(release: String): String? {
    val android = ANDROID_RELEASE.find(release)?.groupValues?.get(1) ?: return null
    val version = KERNEL_VERSION.find(release)?.groupValues?.get(1) ?: return null
    return "android$android-$version"
}

/** One read-only csud observation. `single` is explicit, not a missing slot reply. */
internal data class BootTargetLayout(val slot: String, val default: String, val partitions: List<String>)

internal fun parseBootTargetLayout(code: Int, lines: List<String>, ota: Boolean): BootTargetLayout? {
    if (code != 0) return null
    val rows = lines.map(String::trim).filter(String::isNotEmpty)
    if (rows.any { !it.startsWith("slot:") && !it.startsWith("default:") && !it.startsWith("partition:") }) return null
    fun values(key: String) = rows.filter { it.startsWith(key) }.map { it.removePrefix(key) }
    val slot = values("slot:").singleOrNull() ?: return null
    if (slot !in setOf("_a", "_b", "single") || (ota && slot == "single")) return null
    val default = values("default:").singleOrNull() ?: return null
    val parts = values("partition:")
    if (parts.isEmpty() || parts.any { it !in setOf("boot", "init_boot", "vendor_boot") } ||
        parts.distinct().size != parts.size || default !in parts) return null
    return BootTargetLayout(slot, default, parts)
}

internal fun flashPreflight(target: FlashTarget): PreflightResult {
    val layout = target.layout ?: return PreflightResult(PreflightBlocker.PARTITION, "target slot layout unavailable")
    if (layout.slot != target.expectedSlot || target.partition !in layout.partitions) {
        return PreflightResult(PreflightBlocker.PARTITION,
            "selected ${target.partition} on ${target.expectedSlot}, observed ${layout.slot}: ${layout.partitions}")
    }
    if (target.checkRunningKmi) {
        val kmi = kmiFromRelease(target.release)
            ?: return PreflightResult(PreflightBlocker.KMI_UNPARSED, "cannot read a KMI from ${target.release}")
        if (kmi !in target.embeddedKmis) {
            return PreflightResult(PreflightBlocker.KMI_MISSING, "no module for $kmi in this build")
        }
    }
    // This is a policy/asset-name check, not a vermagic check: kmi was derived from this same
    // release. Only the native writer sees both the selected ELF and the final target image.
    if (target.needsSecurityHooks && target.kernelSymbols.isNotEmpty()) {
        val missing = listOf("csu_security_guard_module", "csu_security_guard_reboot")
            .filterNot { it in target.kernelSymbols }
        if (missing.isNotEmpty()) {
            return PreflightResult(
                PreflightBlocker.SYMBOLS,
                "kernel has no ${missing.joinToString()} (rebuild and flash the kernel half)",
            )
        }
    }
    return PreflightResult(PreflightBlocker.OK)
}

/** The KMIs this build carries, verified by counting the names inside libcsud.so. */
internal val EMBEDDED_KMIS = listOf(
    "android12-5.10", "android13-5.10", "android13-5.15", "android14-5.15",
    "android14-6.1", "android15-6.6", "android16-6.12", "android17-6.18",
)
