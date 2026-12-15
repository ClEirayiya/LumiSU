package me.weishu.claudsu.ui.screen.zygisk

import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** One module enumerated by the engine; this is not evidence of a successful module callback. */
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
    /** Installed payload IDs absent from a complete module-enumeration report, when available. */
    val idleSection: String,
    val idleHint: String,
    val idleModules: List<String>,
    /** A missing diagnostics response is unavailable evidence, not proof of an outdated daemon. */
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

internal enum class ModuleReportAvailability { Missing, Invalid, Available }

/** Missing and invalid reports never imply that the engine enumerated zero modules. */
@Immutable
internal data class ZygiskModuleReport(
    val availability: ModuleReportAvailability,
    val modules: List<ZygiskModule> = emptyList(),
)

internal fun runtimeModuleReport(status: Map<String, String>): ZygiskModuleReport {
    val raw = status["modules_list"] ?: return ZygiskModuleReport(ModuleReportAvailability.Missing)
    val array = try {
        Json.parseToJsonElement(raw) as? JsonArray
    } catch (_: Exception) {
        null
    } ?: return ZygiskModuleReport(ModuleReportAvailability.Invalid)

    val modules = mutableListOf<ZygiskModule>()
    for (element in array) {
        val entry = element as? JsonObject ?: return ZygiskModuleReport(ModuleReportAvailability.Invalid)
        val name = (entry["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotBlank() } ?: return ZygiskModuleReport(ModuleReportAvailability.Invalid)
        val companion = if ("companion" in entry) {
            (entry["companion"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
                ?: return ZygiskModuleReport(ModuleReportAvailability.Invalid)
        } else false
        val target = if ("target" in entry) {
            (entry["target"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: return ZygiskModuleReport(ModuleReportAvailability.Invalid)
        } else "zygote"
        modules += ZygiskModule(name, target.ifBlank { "zygote" }, companion)
    }
    return ZygiskModuleReport(ModuleReportAvailability.Available, modules)
}

/** Compatibility projection; UI decisions must use [runtimeModuleReport] to retain availability. */
internal fun runtimeModules(status: Map<String, String>): List<ZygiskModule> = runtimeModuleReport(status).modules

/** A set difference describes enumeration only, never module load or callback success. */
internal fun idleModules(loaded: List<ZygiskModule>, installed: List<String>): List<String> {
    val enumerated = loaded.map { it.name }.toSet()
    return installed.filterNot { it in enumerated }
}

/** Do not classify installed modules when the report is unavailable or only partially valid. */
internal fun idleModules(report: ZygiskModuleReport, installed: List<String>): List<String> =
    if (report.availability == ModuleReportAvailability.Available) idleModules(report.modules, installed) else emptyList()

/** Ordered observations, including the raw stop/error text rather than a guessed cause. */
internal fun runtimeDiagnosticDetails(status: Map<String, String>): List<Pair<String, String>> =
    listOf("monitor_status", "monitor_stop_reason", "zygote_64_status", "daemon_64_status",
        "daemon_64_error", "root_implementation", "device_abi").mapNotNull { key ->
        status[key]?.takeIf { it.isNotBlank() }?.let { key to it }
    }

/** An attempt is a boot observation, not a failure indicator. Error details have their own rows. */
internal fun bootDiagnosticRows(
    diagnostics: Map<String, String>,
    lockedLabel: String,
    attemptedLabel: String,
    yes: String,
    no: String,
): List<ZygiskFactRow> = listOf("boot_locked" to lockedLabel, "boot_attempted" to attemptedLabel).mapNotNull { (key, label) ->
    diagnostics[key]?.let { value ->
        ZygiskFactRow(label, when (value) { "1" -> yes; "0" -> no; else -> value })
    }
}

/** Splits a flat `key=value` report into ordered pairs, dropping blanks. */
internal fun diagnosticsPairs(text: String?): Map<String, String> = runtimeStatus(text)
