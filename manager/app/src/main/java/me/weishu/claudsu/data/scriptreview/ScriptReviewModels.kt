package me.weishu.claudsu.data.scriptreview

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

@Serializable
data class ScriptReviewConfig(
    val enabled: Boolean = false,
    val strategy: String = "",
    val allowlist: List<Int> = emptyList(),
    @SerialName("allow_system") val allowSystem: Boolean = true,
    @SerialName("direct_confirm") val directConfirm: Boolean = false,
    @SerialName("timeout_secs") val timeoutSeconds: Int = 90,
    @SerialName("kernel_supported") val kernelSupported: Boolean = false,
    @SerialName("kernel_active") val kernelActive: Boolean = false,
    val coverage: List<String> = emptyList(),
    val limitations: List<String> = emptyList(),
    @SerialName("source_policies") val sourcePolicies: List<ScriptReviewSourcePolicy> = emptyList(),
    @SerialName("settings_error") val settingsError: String? = null,
    @SerialName("kernel_detail") val kernelDetail: String = "",
    @SerialName("kernel_enabled") val kernelEnabled: Boolean? = null,
) {
    val effectiveStrategy: String
        get() = strategy.takeIf { it in ScriptReviewStrategy.ALL }
            ?: if (enabled) ScriptReviewStrategy.SMART else ScriptReviewStrategy.OFF

    /** An inactive broker is not proof that the kernel gate was disabled. */
    val kernelState: ScriptReviewKernelState
        get() = when (kernelEnabled) {
            null -> ScriptReviewKernelState.UNKNOWN
            false -> if (kernelActive) ScriptReviewKernelState.UNKNOWN else ScriptReviewKernelState.DISABLED
            true -> if (kernelActive) ScriptReviewKernelState.ACTIVE else ScriptReviewKernelState.BROKER_OFFLINE
        }

    /** Whitelist entries are appids, so one entry covers every user profile of the app. */
    fun whitelists(uid: Int): Boolean = allowlist.any { it % 100000 == uid % 100000 }
}

enum class ScriptReviewKernelState { UNKNOWN, DISABLED, ACTIVE, BROKER_OFFLINE }

/** Off and observe never block; smart auto-allows complete safe/low reports; strict asks every time. */
object ScriptReviewStrategy {
    const val OFF = "off"
    const val OBSERVE = "observe"
    const val SMART = "smart"
    const val STRICT = "strict"
    val ALL = listOf(OFF, OBSERVE, SMART, STRICT)
}

@Serializable
data class ScriptReviewSourcePolicy(val uid: Int = -1, val policy: String = "ask")

@Serializable
data class ScriptReviewProcess(
    val pid: Int = -1,
    val ppid: Int = -1,
    val uid: Int = -1,
    val executable: String = "",
)

@Serializable
data class ScriptReviewSource(
    val kind: String = "unknown",
    val uid: Int = -1,
    @SerialName("effective_uid") val effectiveUid: Int? = null,
    val pid: Int = -1,
    val ppid: Int = -1,
    val chain: List<ScriptReviewProcess> = emptyList(),
)

@Serializable
data class ScriptReviewExecution(
    val program: String = "",
    val args: List<String>? = null,
    val cwd: String = "",
    val entry: String = "",
)

@Serializable
data class ScriptReviewTarget(val kind: String = "unknown", val value: String = "")

@Serializable
data class ScriptReviewFinding(
    val kind: String = "unknown",
    val risk: String = "unknown",
    val source: String = "",
    val line: Int? = null,
    val command: String = "",
    val targets: List<String> = emptyList(),
    val reason: String = "",
    val scope: String = "",
)

@Serializable
data class ScriptReviewFile(
    val path: String = "",
    val kind: String = "unknown",
    val digest: String = "",
    val status: String = "unknown",
    val bytes: Long? = null,
)

@Serializable
data class ScriptReviewReport(
    val risk: String = "unknown",
    val complete: Boolean = false,
    val summary: String = "",
    val findings: List<ScriptReviewFinding> = emptyList(),
    val targets: List<ScriptReviewTarget> = emptyList(),
    val scopes: List<String> = emptyList(),
    val sources: List<ScriptReviewFile> = emptyList(),
    val limitations: List<String> = emptyList(),
) {
    /** Unknown future risk labels and incomplete analysis require an explicit acknowledgement. */
    val requiresAcknowledgement: Boolean
        get() = !complete || risk !in setOf("safe", "low", "medium") ||
            findings.any { it.risk !in setOf("safe", "low", "medium") }
}

@Serializable
data class ScriptReviewRequest(
    val schema: Int = 0,
    val id: String = "",
    @SerialName("created_at") val createdAt: JsonElement = JsonNull,
    @SerialName("expires_at") val expiresAt: JsonElement = JsonNull,
    val digest: String = "",
    val source: ScriptReviewSource = ScriptReviewSource(),
    val execution: ScriptReviewExecution = ScriptReviewExecution(),
    val report: ScriptReviewReport = ScriptReviewReport(),
    @SerialName("direct_confirm") val directConfirm: Boolean = false,
    val status: String = "",
    val decision: String = "",
    val outcome: String = "",
    @SerialName("finished_at") val finishedAt: JsonElement = JsonNull,
    @Transient val reportJson: String = "{}",
) {
    val canAnswer: Boolean get() = schema == 1 && status == "pending" && id.isNotBlank() && digest.isNotBlank()
    val confirmationToken: String get() = report.targets.firstOrNull { it.value.isNotBlank() }?.value ?: "ALLOW"
    val allowsTemporary: Boolean get() = !report.requiresAcknowledgement

    fun expired(nowSeconds: Long): Boolean {
        val raw = (expiresAt as? JsonPrimitive)?.content?.toLongOrNull() ?: return false
        val seconds = if (raw > 10_000_000_000L) raw / 1000L else raw
        return seconds > 0 && nowSeconds >= seconds
    }

    fun canAllow(typed: String, acknowledged: Boolean, nowSeconds: Long): Boolean =
        canAnswer && !expired(nowSeconds) &&
            (!report.requiresAcknowledgement || acknowledged) &&
            (!report.requiresAcknowledgement || directConfirm || typed.trim() == confirmationToken)
}

@Serializable
data class ScriptReviewGrant(
    val id: String = "",
    val kind: String = "",
    val uid: Int = -1,
    val digest: String = "",
    @SerialName("expires_at") val expiresAt: JsonElement = JsonNull,
)

enum class ScriptReviewChoice(val wireValue: String) {
    ALLOW("allow"), DENY("deny"), TEMPORARY("temporary"),
}

/** Parsing is side-effect-free; the original report object is retained for the explicit AI preview. */
object ScriptReviewJson {
    val format = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    fun request(text: String): ScriptReviewRequest = request(format.parseToJsonElement(text))

    private fun request(element: JsonElement): ScriptReviewRequest {
        require(element is JsonObject) { "Expected a script review object" }
        val parsed = format.decodeFromJsonElement<ScriptReviewRequest>(element)
        return parsed.copy(reportJson = element["report"]?.toString() ?: "{}")
    }

    fun requests(text: String): List<ScriptReviewRequest> {
        val array = format.parseToJsonElement(text) as? JsonArray
            ?: throw IllegalArgumentException("Expected a script review array")
        return array.map(::request)
    }

    fun config(text: String): ScriptReviewConfig = format.decodeFromString(text)
    fun grants(text: String): List<ScriptReviewGrant> = format.decodeFromString(text)

    /** Null means omitted (for example in history), while [] and an empty argument remain distinct. */
    fun argumentsText(arguments: List<String>?): String? = arguments?.mapIndexed { index, argument ->
        "[$index] ${JsonPrimitive(argument)}"
    }?.joinToString("\n")?.ifEmpty { "[]" }

    fun timestampText(value: JsonElement, zone: ZoneId = ZoneId.systemDefault()): String {
        val raw = (value as? JsonPrimitive)?.content.orEmpty()
        val seconds = raw.toLongOrNull() ?: return raw
        val local = runCatching {
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss z").format(Instant.ofEpochSecond(seconds).atZone(zone))
        }.getOrNull() ?: return raw
        return "$local (Unix: $raw)"
    }
}
