package me.weishu.claudsu.ui.screen.zygisk

import androidx.compose.runtime.Immutable
import org.json.JSONArray

/** One module the engine loaded this boot, as the runtime status file reports it. */
@Immutable
internal data class ZygiskModule(
    val name: String,
    /** `zygote` for a normal module, the injected target for a companion. */
    val target: String,
    val companion: Boolean,
)

/** One read-only row. `problem` marks a value that stops the engine from working. */
@Immutable
internal data class ZygiskFactRow(
    val label: String,
    val value: String,
    val problem: Boolean = false,
)

@Immutable
internal data class ZygiskUiState(
    val title: String,
    val summary: String,
    val enabled: Boolean,
    val compatibility: Boolean,
    val toggleEnabled: Boolean,
    val saving: Boolean,
    val runtime: String,
    val runtimeIsProblem: Boolean,
    val facts: List<Pair<String, String>>,
    val modules: List<ZygiskModule>,
    val modulesSection: String,
    val modulesEmpty: String,
    val notice: String?,
    val noticeIsError: Boolean,
    /** Why the engine cannot start here: provider modules, Magisk, kernel, boot mode. */
    val environmentSection: String,
    val environment: List<ZygiskFactRow>,
    /** What is actually on disk for the engine, so "failed" has a name. */
    val engineSection: String,
    val engineFiles: List<ZygiskFactRow>,
    /** This boot's decision: locked in, attempted, and which PLT engine was written. */
    val bootSection: String,
    val bootFacts: List<ZygiskFactRow>,
    /** Modules with a zygisk payload that the runtime report did not list. */
    val idleSection: String,
    val idleHint: String,
    val idleModules: List<String>,
    /**
     * Set when the daemon answered the state query but not the diagnostics one:
     * the binary on disk is newer than the process still holding the socket from
     * boot. Without this line the missing sections read as "this build has no
     * diagnostics", which is the wrong conclusion and sends people hunting.
     */
    val staleHint: String? = null,
)

@Immutable
internal data class ZygiskScreenActions(
    val onBack: () -> Unit,
    val onEnabledChange: (Boolean) -> Unit,
    val onCompatibilityChange: (Boolean) -> Unit,
)

/**
 * Reads the runtime status file the daemon sends over the detail request. It is a
 * `key=value` file, so an unknown or missing key is simply absent rather than an
 * error: a device where the engine never started has almost none of them.
 */
internal fun runtimeStatus(text: String?): Map<String, String> {
    if (text.isNullOrBlank()) return emptyMap()
    return text.lineSequence()
        .mapNotNull { line ->
            val at = line.indexOf('=')
            if (at <= 0) null else line.substring(0, at).trim() to line.substring(at + 1).trim()
        }
        .toMap()
}

internal fun runtimeModules(status: Map<String, String>): List<ZygiskModule> {
    val raw = status["modules_list"] ?: return emptyList()
    return try {
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            val entry = array.optJSONObject(index) ?: return@mapNotNull null
            val name = entry.optString("name").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val companion = entry.optBoolean("companion", false)
            val target = entry.optString("target").takeIf { it.isNotEmpty() } ?: "zygote"
            ZygiskModule(name, target, companion)
        }
    } catch (_: Exception) {
        // A truncated or rewritten file must not take the screen down; the module
        // list is informative, not authoritative.
        emptyList()
    }
}

/**
 * Installed modules that carry a payload but never showed up in the runtime
 * report. An installed module that is not listed here either has no zygisk
 * payload, is disabled by a marker file, or never asked for the engine — the
 * idle list is the third case, and the one a user can act on by re-enabling it.
 */
internal fun idleModules(loaded: List<ZygiskModule>, installed: List<String>): List<String> {
    val running = loaded.map { it.name }.toSet()
    return installed.filterNot { it in running }
}

/** Splits a flat `key=value` report into ordered pairs, dropping blanks. */
internal fun diagnosticsPairs(text: String?): Map<String, String> = runtimeStatus(text)
