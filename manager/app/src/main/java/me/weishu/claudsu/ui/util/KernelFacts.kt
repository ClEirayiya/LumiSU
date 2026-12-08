package me.weishu.claudsu.ui.util

/**
 * C4: the install page has to answer "what is this kernel, and does it already do
 * what LumiSU needs" with facts an owner can check themselves. Every row carries the
 * file or probe it came from, because a row that cannot be checked is decoration.
 *
 * The builder is pure: the page feeds it raw probe output, the tests feed it fixtures.
 */
internal data class KernelFact(
    val label: String,
    val value: String,
    val source: String,
)

/** What the boot image situation is, derived only from what the kernel reports. */
internal enum class RepatchAdvice {
    /** `claudsu` is loaded: the running kernel already carries LumiSU. */
    RUNNING,

    /** No `claudsu` in `/proc/modules`: the image on disk is not this kernel, or not patched. */
    REPATCH,
}

internal data class KernelFacts(
    val release: String,
    val kmi: String,
    val gki: Boolean,
    val moduleLoaded: Boolean,
    val susfs: SusfsCapability?,
    val nomount: NomountStatus?,
) {
    val repatch: RepatchAdvice
        get() = if (moduleLoaded) RepatchAdvice.RUNNING else RepatchAdvice.REPATCH

    fun rows(): List<KernelFact> = listOf(
        KernelFact("Kernel", release.ifBlank { "—" }, "/proc/version"),
        KernelFact("KMI", kmi.ifBlank { "—" }, "/proc/version → androidNN-major.minor"),
        KernelFact("GKI", if (gki) "yes" else "no", "kernel release + GKI check"),
        KernelFact(
            "LumiSU module",
            if (moduleLoaded) "loaded" else "not loaded",
            "/proc/modules (^claudsu)",
        ),
        KernelFact("SUSFS", susfsValue(susfs), "feature status susfs / susfs status"),
        KernelFact("NoMount", nomountValue(nomount), "nomount status (effective:, /sys/module/nomount)"),
        KernelFact(
            "Boot / init_boot",
            when (repatch) {
                RepatchAdvice.RUNNING -> "no repatch needed"
                RepatchAdvice.REPATCH -> "repatch required"
            },
            "/proc/modules (^claudsu)",
        ),
    )

    private fun susfsValue(capability: SusfsCapability?): String = when (capability?.state) {
        null -> "unknown"
        SusfsCapability.State.UNSUPPORTED -> "not built in"
        SusfsCapability.State.SUPPORTED_NOT_LOADED -> "supported, not loaded"
        SusfsCapability.State.SUPPORTED_LOADED -> "loaded"
        SusfsCapability.State.UNKNOWN -> "unknown"
    }

    private fun nomountValue(status: NomountStatus?): String = when {
        status == null -> "unknown"
        status.inconsistent -> "${status.effectiveMethod} (requested ${status.method})"
        status.effectiveMethod.isBlank() -> "unknown"
        else -> status.effectiveMethod
    }
}
