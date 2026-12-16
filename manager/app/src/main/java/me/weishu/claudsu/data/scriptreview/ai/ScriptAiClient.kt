package me.weishu.claudsu.data.scriptreview.ai

import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Independent transport: never derive this from the application's identity-bearing client. */
class ScriptAiClient internal constructor(private val calls: Call.Factory) {
    constructor() : this(isolatedClient())

    /** Only an already-previewed immutable request may cross this boundary. No authorization output. */
    suspend fun send(preview: ScriptAiPreview): String {
        preview.consume()
        val builder = Request.Builder()
            .url(preview.endpoint)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-store")
            .tag(ExchangeOnce::class.java, ExchangeOnce())
            .post(preview.body.toRequestBody("application/json; charset=utf-8".toMediaType()))
        when (preview.config.protocol) {
            ScriptAiProtocol.OPENAI -> builder.header("Authorization", "Bearer " + preview.config.apiKey)
            ScriptAiProtocol.ANTHROPIC -> builder
                .header("x-api-key", preview.config.apiKey)
                .header("anthropic-version", "2023-06-01")
            ScriptAiProtocol.GEMINI -> builder.header("x-goog-api-key", preview.config.apiKey)
        }
        val request = builder.build()
        return suspendCancellableCoroutine { continuation ->
            val call = calls.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            try {
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(safeFailure(e))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use {
                            if (!continuation.isActive) return
                            try {
                                val result = parseResponse(response, preview.config)
                                continuation.resume(result)
                            } catch (error: Exception) {
                                if (continuation.isActive) continuation.resumeWithException(safeFailure(error))
                            }
                        }
                    }
                })
            } catch (error: Exception) {
                if (continuation.isActive) continuation.resumeWithException(safeFailure(error))
            }
        }
    }

    private fun parseResponse(response: Response, config: ScriptAiConfig): String {
        if (!response.isSuccessful) {
            val problem = when (response.code) {
                401, 403 -> ScriptAiProblem.Authentication
                429 -> ScriptAiProblem.RateLimited
                else -> ScriptAiProblem.RemoteFailure
            }
            // Never read or display the error body, URL, reason phrase or server echo.
            throw ScriptAiException(problem)
        }
        val body = response.body
        if (body.contentLength() > ScriptAiLimits.RESPONSE_BYTES) {
            throw ScriptAiException(ScriptAiProblem.ResponseTooLarge)
        }
        val bytes = body.byteStream().use {
            ScriptAiJson.readBounded(it, ScriptAiLimits.RESPONSE_BYTES, ScriptAiProblem.ResponseTooLarge)
        }
        return ScriptAiResponse.parse(
            ScriptAiJson.utf8(bytes, ScriptAiProblem.InvalidResponse), config.apiKey, config.protocol,
        )
    }

    companion object {
        internal fun isolatedClient(): OkHttpClient = OkHttpClient.Builder()
            .cache(null)
            .cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            // Also prevent HTTP status follow-ups (for example 503 Retry-After: 0) from sending
            // a second copy, even if a future OkHttp version does not consult the retry flag.
            .addNetworkInterceptor { chain ->
                val once = chain.request().tag(ExchangeOnce::class.java)
                    ?: throw IOException("single_exchange_required")
                if (!once.started.compareAndSet(false, true)) throw IOException("single_exchange_only")
                chain.proceed(chain.request())
            }
            .build()

        private fun safeFailure(error: Exception): ScriptAiException = when (error) {
            is ScriptAiException -> error
            is InterruptedIOException -> ScriptAiException(ScriptAiProblem.Timeout)
            else -> ScriptAiException(ScriptAiProblem.Network)
        }
    }

    private class ExchangeOnce { val started = AtomicBoolean(false) }
}

internal object ScriptAiResponse {
    fun parse(
        text: String,
        apiKey: String,
        protocol: ScriptAiProtocol = ScriptAiProtocol.OPENAI,
    ): String {
        val problem = ScriptAiProblem.InvalidResponse
        val response = ScriptAiJson.objectFrom(text, ScriptAiLimits.RESPONSE_BYTES, problem)
        if (response["error"] != null && response["error"] != JsonNull) throw ScriptAiException(problem)
        val content = when (protocol) {
            ScriptAiProtocol.OPENAI -> openAiText(response)
            ScriptAiProtocol.ANTHROPIC -> anthropicText(response)
            ScriptAiProtocol.GEMINI -> geminiText(response)
        }
        if (content.isBlank()) throw ScriptAiException(problem)
        if (content.length > ScriptAiLimits.RESPONSE_TEXT_CHARS) {
            throw ScriptAiException(ScriptAiProblem.ResponseTooLarge)
        }
        return content.replace(apiKey, "[redacted]").filter { !it.isISOControl() || it == '\n' || it == '\t' }
    }

    private fun openAiText(response: JsonObject): String {
        val problem = ScriptAiProblem.InvalidResponse
        val choices = response["choices"] as? JsonArray ?: throw ScriptAiException(problem)
        val first = choices.firstOrNull() as? JsonObject ?: throw ScriptAiException(problem)
        val reason = (first["finish_reason"] as? JsonPrimitive)?.content
        if (reason == "length" || reason == "tool_calls" || reason == "function_call") {
            throw ScriptAiException(problem)
        }
        val message = first["message"] as? JsonObject ?: throw ScriptAiException(problem)
        val tools = message["tool_calls"]
        if (tools != null && tools != JsonNull && tools != JsonArray(emptyList())) throw ScriptAiException(problem)
        if (message["function_call"] != null && message["function_call"] != JsonNull) {
            throw ScriptAiException(problem)
        }
        return ScriptAiJson.string(message, "content", problem)
    }

    private fun anthropicText(response: JsonObject): String {
        val problem = ScriptAiProblem.InvalidResponse
        val reason = (response["stop_reason"] as? JsonPrimitive)?.content
        if (reason == "max_tokens" || reason == "tool_use") throw ScriptAiException(problem)
        val content = response["content"] as? JsonArray ?: throw ScriptAiException(problem)
        return content.joinToString("\n") { entry ->
            val part = entry as? JsonObject ?: throw ScriptAiException(problem)
            if (ScriptAiJson.string(part, "type", problem) != "text") throw ScriptAiException(problem)
            ScriptAiJson.string(part, "text", problem)
        }
    }

    private fun geminiText(response: JsonObject): String {
        val problem = ScriptAiProblem.InvalidResponse
        val feedback = response["promptFeedback"] as? JsonObject
        if (feedback?.get("blockReason") != null && feedback["blockReason"] != JsonNull) {
            throw ScriptAiException(problem)
        }
        val candidates = response["candidates"] as? JsonArray ?: throw ScriptAiException(problem)
        val first = candidates.firstOrNull() as? JsonObject ?: throw ScriptAiException(problem)
        val reason = (first["finishReason"] as? JsonPrimitive)?.content
        if (reason != null && reason != "STOP") throw ScriptAiException(problem)
        val content = first["content"] as? JsonObject ?: throw ScriptAiException(problem)
        val parts = content["parts"] as? JsonArray ?: throw ScriptAiException(problem)
        return parts.joinToString("\n") { entry ->
            val part = entry as? JsonObject ?: throw ScriptAiException(problem)
            if (part.keys.any { it != "text" }) throw ScriptAiException(problem)
            ScriptAiJson.string(part, "text", problem)
        }
    }
}
