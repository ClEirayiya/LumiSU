package me.weishu.claudsu.ui.util

/**
 * Whether the running kernel can do SUSFS at all, and if it can, whether the
 * module actually came up.
 *
 * Two existing probes answer this, and neither of them is a local preference:
 *  - `csud feature check susfs` asks the kernel feature table and answers one
 *    word: `supported`, `forced`, `managed` or `unsupported`. A kernel built
 *    without the feature answers `Feature 'susfs' is not supported by kernel`.
 *  - `csud susfs status` asks `/sys/module/susfs_guard_lkm` for the module and
 *    reports the historical toggle on a fourth line (`legacy: enabled|disabled`).
 *
 * The three outcomes the UI has to tell apart:
 *  - [State.UNSUPPORTED]: the kernel was never built with it. Offering the switch
 *    would let the owner patch an image for a feature that cannot run.
 *  - [State.SUPPORTED_NOT_LOADED]: the kernel knows the feature but no module is
 *    in it — a load that failed, or a boot that never reached the loader.
 *  - [State.SUPPORTED_LOADED]: both facts agree.
 */
data class SusfsCapability(
    /** null when neither probe gave a usable answer. */
    val supported: Boolean?,
    /** The patching decision, read from the kernel feature table. */
    val enabledAtBoot: Boolean,
    val moduleLoaded: Boolean,
    /** e.g. `android15-6.6`, empty when the probe failed. */
    val kmi: String,
    val featureRaw: String,
    val moduleRaw: String,
    /**
     * Whether this device carries the toggle older builds wrote, before the feature
     * moved into the kernel. It is the only evidence left on a device that ran SUSFS
     * before the switch became a patching decision, so it is what lets that device
     * turn the feature back on. A device that never wrote the file never had it on.
     */
    val legacyEnabled: Boolean = false,
    /**
     * Why the daemon could not bring the module up on this boot, when it said so.
     *
     * The daemon keeps the first line of the failure in `/data/adb/csu/susfs.last_error` and
     * appends it to `susfs status` as `not loaded (...)`. Without it the page could only repeat
     * "not loaded", which is the sentence that sends people to the wrong layer.
     */
    val failure: String? = null,
) {
    enum class State { UNSUPPORTED, SUPPORTED_NOT_LOADED, SUPPORTED_LOADED, UNKNOWN }

    val state: State
        get() = when {
            supported == false -> State.UNSUPPORTED
            supported == null -> State.UNKNOWN
            moduleLoaded -> State.SUPPORTED_LOADED
            else -> State.SUPPORTED_NOT_LOADED
        }

    /**
     * The switch is opt-in only for a device that already had SUSFS on.
     *
     * A kernel that was built with the feature is not permission by itself: on a
     * device that never enabled it the answer stays locked, because enabling is a
     * boot-image decision that cannot be undone from the manager. Two facts count as
     * "already had it on": the running kernel reports the feature forced, or the
     * legacy toggle written by an older build says so.
     */
    val canOfferSwitch: Boolean
        get() = supported == true && (enabledAtBoot || legacyEnabled)
}

/**
 * Combines the two probe outputs. Pure so the three states can be asserted
 * offline; [probeSusfsCapability] is the suspend wrapper that runs them.
 */
fun parseSusfsCapability(
    featureStatus: String,
    moduleStatus: String,
    featureValue: Long? = null,
): SusfsCapability {
    val feature = featureStatus.trim()
    val module = moduleStatus.trim()

    // `feature check` answers one word; `feature get` answers a small report.
    // Both shapes are accepted so the probe can stay a single round trip.
    val firstLine = feature.lineSequence().firstOrNull()?.trim().orEmpty()
    val supported: Boolean? = when {
        feature.contains("is not supported by kernel", ignoreCase = true) -> false
        feature.contains("Feature: susfs", ignoreCase = true) -> true
        firstLine.equals("supported", ignoreCase = true) -> true
        firstLine.equals("forced", ignoreCase = true) -> true
        firstLine.startsWith("supported ", ignoreCase = true) -> true
        firstLine.equals("unsupported", ignoreCase = true) -> false
        firstLine.equals("managed", ignoreCase = true) -> null
        firstLine.equals("unknown", ignoreCase = true) -> null
        firstLine.isEmpty() -> null
        else -> null
    }
    val enabled = feature.lineSequence()
        .firstOrNull { it.startsWith("Value:") }
        ?.substringAfter(":")?.trim()
        ?.let { it != "0" && it.isNotEmpty() }
        ?: featureValue?.let { it != 0L }
        // No value line and no separate read: only a `forced` answer still says the feature
        // is on this boot. A bare `supported` only says the kernel was built with it, and
        // that must not count as "this device had it on".
        ?: firstLine.equals("forced", ignoreCase = true)

    // `susfs status` prints `legacy: enabled` on a device that carries the old toggle.
    // It is separate from `boot:` on purpose: the kernel line says what this boot runs,
    // this one says what the device used to run.
    val legacy = module.lineSequence().any { it.trim().equals("legacy: enabled", ignoreCase = true) }
    val loaded = module.contains(": loaded") && !module.contains("not loaded")
    val kmi = module.substringBefore(':', "").trim().takeIf { it.startsWith("android") }.orEmpty()
    // `android15-6.6: not loaded (susfs module did not load (exit 1): ...)`
    val failure = module.substringAfter("not loaded (", "").substringBeforeLast(')').trim()
        .takeIf { it.isNotEmpty() }

    return SusfsCapability(
        supported = supported,
        enabledAtBoot = enabled,
        moduleLoaded = loaded,
        kmi = kmi,
        featureRaw = feature,
        moduleRaw = module,
        legacyEnabled = legacy,
        failure = failure,
    )
}

/** Runs both probes; any failure is an answer too, and lands in [SusfsCapability.featureRaw]. */
suspend fun probeSusfsCapability(): SusfsCapability {
    val feature = runCatching { getFeatureStatus("susfs") }.getOrElse { "feature status failed: ${it.message ?: it::class.simpleName}" }
    val module = runCatching { getSusfsStatus() }.getOrElse { "unsupported: ${it.message ?: it::class.simpleName}" }
    // The one-word check cannot carry the value; read it separately when the
    // kernel answers the feature table at all. Old kernels simply return null.
    val value = runCatching { getFeatureValue("susfs") }.getOrNull()
    return parseSusfsCapability(feature, module, value)
}
