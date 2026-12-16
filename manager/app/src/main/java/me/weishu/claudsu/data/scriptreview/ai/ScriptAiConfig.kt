package me.weishu.claudsu.data.scriptreview.ai

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Safe error codes only: never retain a server response, credential, URL or exception cause. */
enum class ScriptAiProblem {
    InvalidConfig, StorageUnavailable, InvalidReport, ContentUnavailable, ContentChanged,
    RequestTooLarge, ResponseTooLarge, InvalidResponse, Authentication, RateLimited,
    RemoteFailure, Network, Timeout, PreviewChanged,
}

class ScriptAiException(val problem: ScriptAiProblem) : Exception(problem.name)

enum class ScriptAiProtocol(val id: String, val defaultProvider: String, val defaultModel: String) {
    OPENAI("openai", "OpenAI", "gpt-4.1-mini"),
    ANTHROPIC("anthropic", "Anthropic", "claude-sonnet-4-5"),
    GEMINI("gemini", "Gemini", "gemini-2.5-flash");

    fun defaultEndpoint(model: String = defaultModel): String = when (this) {
        OPENAI -> "https://api.openai.com/v1/chat/completions"
        ANTHROPIC -> "https://api.anthropic.com/v1/messages"
        GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent"
    }

    companion object {
        internal fun parse(value: String, problem: ScriptAiProblem): ScriptAiProtocol =
            entries.firstOrNull { it.id == value } ?: throw ScriptAiException(problem)
    }
}

/** Not a data class: generated toString/copy/component methods must not expose the API key. */
class ScriptAiConfig private constructor(
    val protocol: ScriptAiProtocol,
    val provider: String,
    val endpoint: String,
    val model: String,
    internal val apiKey: String,
) {
    override fun toString(): String = "ScriptAiConfig(<redacted>)"

    internal fun encode(): String = buildJsonObject {
        put("protocol", protocol.id)
        put("provider", provider)
        put("endpoint", endpoint)
        put("model", model)
        put("api_key", apiKey)
    }.toString()

    companion object {
        /** Old callers and configurations are OpenAI-compatible unless they explicitly select a protocol. */
        fun create(provider: String, endpoint: String, model: String, apiKey: String): ScriptAiConfig =
            create(ScriptAiProtocol.OPENAI, provider, endpoint, model, apiKey)

        fun create(
            protocol: ScriptAiProtocol,
            provider: String,
            endpoint: String,
            model: String,
            apiKey: String,
        ): ScriptAiConfig {
            val label = provider.trim().ifEmpty { protocol.defaultProvider }
            val selectedModel = model.trim()
            val address = endpoint.trim().ifEmpty { protocol.defaultEndpoint(selectedModel) }
            if (label.length > 64 || label.any(Char::isISOControl) ||
                selectedModel.isEmpty() || selectedModel.length > 128 || selectedModel.any(Char::isISOControl) ||
                address.length > 2048 || address.any(Char::isISOControl) ||
                apiKey.isEmpty() || apiKey.length > 4096 || apiKey.any { it.code !in 33..126 }
            ) throw ScriptAiException(ScriptAiProblem.InvalidConfig)
            val url = address.toHttpUrlOrNull() ?: throw ScriptAiException(ScriptAiProblem.InvalidConfig)
            if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
                url.fragment != null || url.encodedPath == "/" || url.queryParameter("key") != null
            ) throw ScriptAiException(ScriptAiProblem.InvalidConfig)
            return ScriptAiConfig(protocol, label, url.toString(), selectedModel, apiKey)
        }

        internal fun decode(text: String): ScriptAiConfig {
            val json = ScriptAiJson.objectFrom(text, ScriptAiLimits.CONFIG_BYTES, ScriptAiProblem.StorageUnavailable)
            val protocol = ScriptAiJson.optionalString(json, "protocol", ScriptAiProblem.StorageUnavailable)
                ?.let { ScriptAiProtocol.parse(it, ScriptAiProblem.StorageUnavailable) }
                ?: ScriptAiProtocol.OPENAI
            return create(
                protocol,
                ScriptAiJson.string(json, "provider", ScriptAiProblem.StorageUnavailable),
                ScriptAiJson.string(json, "endpoint", ScriptAiProblem.StorageUnavailable),
                ScriptAiJson.string(json, "model", ScriptAiProblem.StorageUnavailable),
                ScriptAiJson.string(json, "api_key", ScriptAiProblem.StorageUnavailable),
            )
        }
    }
}

object ScriptAiLimits {
    const val CONFIG_BYTES = 16 * 1024
    const val REPORT_BYTES = 512 * 1024
    const val CONTENT_BYTES = 512 * 1024
    const val REQUEST_BYTES = 768 * 1024
    const val RESPONSE_BYTES = 128 * 1024
    const val RESPONSE_TEXT_CHARS = 32 * 1024
    const val JSON_DEPTH = 32
    const val ARRAY_ENTRIES = 4096
}
