package me.weishu.claudsu.ui.util

/**
 * What `csud nomount status` said, split into "what the mode file asks for" and
 * "what the kernel is actually doing".
 *
 * The two used to be the same line, so a switch that wrote
 * `/data/adb/csu/nomount.mode` and then failed to load (or unload) the module
 * looked successful: the page re-read the file it had just written and showed the
 * requested value back. [effectiveMethod] is the only field the UI may present as
 * the live state; [inconsistent] is true when the request and the kernel disagree.
 */
data class NomountStatus(
    /** The value written to `/data/adb/csu/nomount.mode`; what the next boot will try. */
    val method: String,
    /** What the kernel is running right now: `nomount`, `susfs`, or `none`. */
    val effectiveMethod: String,
    val loaded: Boolean,
    val version: String,
    /** Rules the module holds, read back out of it. Null when the module is not loaded. */
    val kernelRules: Int?,
    /** Rules in `/data/adb/csu/nomount.rules`, which is a plan for the next boot. */
    val configRules: Int?,
    /** The `  add …` lines the daemon echoes, for the list on the page. */
    val rules: List<String>,
    /** The patched image was built with `--susfs`, so the hide may be handed to SUSFS. Null on an old daemon. */
    val susfsEnabled: Boolean? = null,
    /** The SUSFS kernel module is live right now. Null on an old daemon. */
    val susfsLoaded: Boolean? = null,
) {
    /** The file and the kernel disagree: the switch did not take effect. */
    val inconsistent: Boolean
        get() = method.isNotBlank() &&
            effectiveMethod.isNotBlank() &&
            effectiveMethod != "none" &&
            method != effectiveMethod
}

/**
 * Parses the status block. Unknown keys are ignored on purpose: the daemon speaks
 * first, and a newer daemon must not break an older page.
 *
 * A daemon that predates `effective:` printed only `method:` + `loaded:`, so the
 * fallback reconstructs the same fact from the module presence rather than
 * pretending the file was the truth.
 */
fun parseNomountStatus(text: String): NomountStatus {
    fun field(key: String): String? = text.lineSequence()
        .firstOrNull { it.startsWith("$key:") }
        ?.substringAfter(":")
        ?.trim()

    val loaded = field("loaded") == "1"
    val method = field("method").orEmpty()
    val effective = field("effective")
        ?: if (loaded) "nomount" else "susfs"
    return NomountStatus(
        method = method,
        effectiveMethod = effective,
        loaded = loaded,
        version = field("version").orEmpty(),
        kernelRules = field("kernel_rules")?.toIntOrNull() ?: field("rules")?.toIntOrNull()?.takeIf { loaded },
        configRules = field("config_rules")?.toIntOrNull() ?: field("rules_file")?.toIntOrNull(),
        rules = text.lineSequence()
            .filter { it.startsWith("  ") }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList(),
        susfsEnabled = field("susfs_enabled")?.let { it == "1" },
        susfsLoaded = field("susfs_loaded")?.let { it == "1" },
    )
}
