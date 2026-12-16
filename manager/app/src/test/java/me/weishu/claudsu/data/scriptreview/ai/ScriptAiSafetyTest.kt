package me.weishu.claudsu.data.scriptreview.ai

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptAiSafetyTest {
    private val key = "sk-example-SECRET-123"
    private val privateMarker = "PRIVATE-path-device-token-7819"
    private val script = "echo hello\n"
    private val digest = MessageDigest.getInstance("SHA-256").digest(script.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun config() = ScriptAiConfig.create("Provider", "https://api.example.test/v1/chat/completions", "test-model", key)
    private fun source(text: Boolean = false) = buildJsonObject {
        put("path", "/private/" + privateMarker)
        put("kind", "script")
        put("digest", digest)
        put("status", "ok")
        put("bytes", script.toByteArray().size)
        put("identity", buildJsonObject { put("dev", privateMarker) })
        if (text) put("text", script)
    }
    private fun report() = buildJsonObject {
        put("risk", "low")
        put("complete", false)
        put("summary", privateMarker)
        put("device", privateMarker)
        put("findings", buildJsonArray {
            add(buildJsonObject {
                put("kind", "query"); put("risk", "low"); put("source", privateMarker)
                put("line", 1); put("command", privateMarker); put("reason", privateMarker)
                put("scope", privateMarker)
                put("targets", buildJsonArray { add(JsonPrimitive(privateMarker)) })
                put("extra_secret", "EXTRA-SECRET-should-never-appear")
            })
        })
        put("targets", buildJsonArray { add(buildJsonObject { put("kind", "query"); put("value", privateMarker) }) })
        put("scopes", buildJsonArray { add(JsonPrimitive(privateMarker)) })
        put("sources", buildJsonArray { add(source()) })
        put("limitations", buildJsonArray { add(JsonPrimitive(privateMarker)) })
    }
    private fun content() = JsonArray(listOf(source(text = true))).toString()
    private fun payloadData(preview: ScriptAiPreview): JsonObject {
        val messages = Json.parseToJsonElement(preview.body).jsonObject["messages"] as JsonArray
        return Json.parseToJsonElement(messages[1].jsonObject["content"]!!.jsonPrimitive.content).jsonObject
    }
    private fun expect(problem: ScriptAiProblem, block: () -> Unit) {
        try { block(); throw AssertionError("Expected " + problem.name) }
        catch (error: ScriptAiException) { assertEquals(problem, error.problem); assertEquals(problem.name, error.message) }
    }
    private fun changedReport(key: String, value: kotlinx.serialization.json.JsonElement): String =
        JsonObject(report().toMutableMap().apply { put(key, value) }).toString()

    @Test fun defaultPayloadHasOnlyCategoryRiskCompletenessAndCounts() {
        val preview = ScriptAiPayload.preview(config(), report().toString())
        val data = payloadData(preview)
        assertEquals(setOf("local_analysis"), data.keys)
        assertEquals(setOf("risk", "complete", "categories", "statistics"), data["local_analysis"]!!.jsonObject.keys)
        assertFalse(preview.body.contains(privateMarker))
        assertFalse(preview.body.contains(key))
        assertFalse(preview.body.contains(digest))
        assertFalse(preview.body.contains("identity"))
        assertFalse(preview.body.contains("EXTRA-SECRET"))
        assertEquals("false", data["local_analysis"]!!.jsonObject["complete"].toString())
    }
    @Test fun defaultIgnoresEvenMalformedProvidedContent() {
        val preview = ScriptAiPayload.preview(config(), report().toString(), contentJson = "not JSON " + privateMarker)
        assertFalse(preview.body.contains(privateMarker))
    }
    @Test fun unknownRiskIsNotAnExfiltrationChannel() {
        val preview = ScriptAiPayload.preview(config(), changedReport("risk", JsonPrimitive(privateMarker)))
        assertEquals("unknown", payloadData(preview)["local_analysis"]!!.jsonObject["risk"]!!.jsonPrimitive.content)
        assertFalse(preview.body.contains(privateMarker))
    }
    @Test fun unknownCategoryIsNotAnExfiltrationChannel() {
        val finding = report()["findings"]!!.let { it as JsonArray }[0].jsonObject.toMutableMap()
        finding["kind"] = JsonPrimitive(privateMarker)
        val preview = ScriptAiPayload.preview(config(), changedReport("findings", JsonArray(listOf(JsonObject(finding)))))
        assertFalse(preview.body.contains(privateMarker))
        assertTrue(payloadData(preview)["local_analysis"]!!.jsonObject["categories"]!!.jsonObject.containsKey("unknown"))
    }
    @Test fun detailedOptInStillRejectsDeviceAndUnknownFields() {
        val preview = ScriptAiPayload.preview(config(), report().toString(), ScriptAiDisclosure(details = true))
        assertTrue(preview.body.contains(privateMarker))
        assertFalse(preview.body.contains("identity"))
        assertFalse(preview.body.contains("EXTRA-SECRET"))
        assertFalse(preview.body.contains("device\""))
        assertFalse(payloadData(preview).containsKey("untrusted_source_text"))
    }
    @Test fun sourceTextOptInDoesNotImplicitlySendPathOrMetadata() {
        val preview = ScriptAiPayload.preview(config(), report().toString(), ScriptAiDisclosure(fullText = true), content())
        assertFalse(preview.body.contains(privateMarker))
        assertFalse(preview.body.contains(digest))
        val entry = (payloadData(preview)["untrusted_source_text"] as JsonArray)[0].jsonObject
        assertEquals(setOf("source_index", "text"), entry.keys)
        assertEquals(script, entry["text"]!!.jsonPrimitive.content)
    }
    @Test fun combinedOptInsDoNotMoveUntrustedTextIntoSystemPrompt() {
        val preview = ScriptAiPayload.preview(config(), report().toString(), ScriptAiDisclosure(true, true), content())
        val messages = Json.parseToJsonElement(preview.body).jsonObject["messages"] as JsonArray
        assertEquals(2, messages.size)
        assertEquals("system", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertFalse(messages[0].jsonObject["content"]!!.jsonPrimitive.content.contains(privateMarker))
        assertEquals("user", messages[1].jsonObject["role"]!!.jsonPrimitive.content)
    }
    @Test fun missingTextIsExplicitlyUnavailable() = expect(ScriptAiProblem.ContentUnavailable) {
        ScriptAiPayload.preview(config(), report().toString(), ScriptAiDisclosure(fullText = true), JsonArray(listOf(source())).toString())
    }
    @Test fun missingContentIsExplicitlyUnavailable() = expect(ScriptAiProblem.ContentUnavailable) {
        ScriptAiPayload.preview(config(), report().toString(), ScriptAiDisclosure(fullText = true))
    }
    @Test fun changedTextCannotReuseOldDigest() = expect(ScriptAiProblem.ContentChanged) {
        val changed = JsonObject(source(true).toMutableMap().apply { put("text", JsonPrimitive("changed")) })
        ScriptAiPayload.preview(config(), report().toString(), ScriptAiDisclosure(fullText = true), JsonArray(listOf(changed)).toString())
    }
    @Test fun changedPathCannotReuseOldDigest() = expect(ScriptAiProblem.ContentChanged) {
        val changed = JsonObject(source(true).toMutableMap().apply { put("path", JsonPrimitive("another-path")) })
        ScriptAiPayload.preview(config(), report().toString(), ScriptAiDisclosure(fullText = true), JsonArray(listOf(changed)).toString())
    }
    @Test fun nonOkSourceCannotSupplyText() = expect(ScriptAiProblem.ContentUnavailable) {
        val changed = JsonObject(source(true).toMutableMap().apply { put("status", JsonPrimitive("changed")) })
        ScriptAiPayload.preview(config(), report().toString(), ScriptAiDisclosure(fullText = true), JsonArray(listOf(changed)).toString())
    }
    @Test fun additionalContentSourcesAreNotSent() = expect(ScriptAiProblem.ContentUnavailable) {
        ScriptAiPayload.preview(config(), report().toString(), ScriptAiDisclosure(fullText = true), JsonArray(listOf(source(true), source(true))).toString())
    }
    @Test fun contentObjectFormIsAlsoAccepted() {
        val wrapped = buildJsonObject { put("sources", JsonArray(listOf(source(true)))) }
        ScriptAiPayload.preview(config(), report().toString(), ScriptAiDisclosure(fullText = true), wrapped.toString())
    }
    @Test fun malformedAndOversizeReportsFailClosed() {
        expect(ScriptAiProblem.InvalidReport) { ScriptAiPayload.preview(config(), "{") }
        expect(ScriptAiProblem.InvalidReport) { ScriptAiPayload.preview(config(), " ".repeat(ScriptAiLimits.REPORT_BYTES + 1)) }
        expect(ScriptAiProblem.InvalidReport) { ScriptAiPayload.preview(config(), changedReport("complete", JsonPrimitive("true"))) }
    }
    @Test fun deeplyNestedJsonIsRejectedBeforeRecursiveParsing() = expect(ScriptAiProblem.InvalidReport) {
        ScriptAiJson.objectFrom("[".repeat(100) + "0" + "]".repeat(100), ScriptAiLimits.REPORT_BYTES, ScriptAiProblem.InvalidReport)
    }
    @Test fun quotedBracesDoNotCountAsNesting() {
        assertEquals("[[[[", ScriptAiJson.objectFrom("{\"x\":\"[[[[\"}", 100, ScriptAiProblem.InvalidReport)["x"]!!.jsonPrimitive.content)
    }
    @Test fun binaryReadAcceptsExactLimitButRejectsOneMoreByte() {
        assertEquals(8, ScriptAiJson.readBounded(ByteArrayInputStream(ByteArray(8)), 8, ScriptAiProblem.ResponseTooLarge).size)
        expect(ScriptAiProblem.ResponseTooLarge) { ScriptAiJson.readBounded(ByteArrayInputStream(ByteArray(9)), 8, ScriptAiProblem.ResponseTooLarge) }
    }
    @Test fun malformedUtf8IsNotSilentlyReplaced() = expect(ScriptAiProblem.InvalidResponse) {
        ScriptAiJson.utf8(byteArrayOf(0xc3.toByte(), 0x28), ScriptAiProblem.InvalidResponse)
    }
    @Test fun configEnforcesHttpsAndHidesKey() {
        assertFalse(config().toString().contains(key))
        assertEquals(config().endpoint, ScriptAiConfig.decode(config().encode()).endpoint)
        for (url in listOf("http://example.test/chat", "https://user:pass@example.test/chat", "https://example.test/chat#secret", "https://example.test")) {
            expect(ScriptAiProblem.InvalidConfig) { ScriptAiConfig.create("p", url, "m", key) }
        }
        expect(ScriptAiProblem.InvalidConfig) { ScriptAiConfig.create("p", config().endpoint, "m", "key\nheader") }
    }
    @Test fun previewIsSingleUseAndRedacted() {
        val preview = ScriptAiPayload.preview(config(), report().toString())
        assertFalse(preview.toString().contains(privateMarker))
        preview.consume()
        expect(ScriptAiProblem.PreviewChanged) { preview.consume() }
    }
    @Test fun cipherRoundTripUsesFreshNonceAndRejectsTampering() {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cleartext = config().encode().toByteArray()
        val first = ScriptAiCipher.encrypt(cleartext, secret)
        val second = ScriptAiCipher.encrypt(cleartext, secret)
        assertNotEquals(first.toList(), second.toList())
        assertEquals(cleartext.toList(), ScriptAiCipher.decrypt(first, secret).toList())
        assertFalse(String(first, Charsets.ISO_8859_1).contains(key))
        first[first.lastIndex] = (first.last().toInt() xor 1).toByte()
        try { ScriptAiCipher.decrypt(first, secret); throw AssertionError("Tampering accepted") }
        catch (_: javax.crypto.AEADBadTagException) { }
    }
    @Test fun cipherRejectsWrongVersionAndWrongKey() {
        val generator = KeyGenerator.getInstance("AES").apply { init(256) }
        val keyA = generator.generateKey()
        val encrypted = ScriptAiCipher.encrypt(byteArrayOf(1, 2), keyA)
        try { ScriptAiCipher.decrypt(encrypted, generator.generateKey()); throw AssertionError("Wrong key accepted") }
        catch (_: javax.crypto.AEADBadTagException) { }
        encrypted[0] = 2
        expect(ScriptAiProblem.StorageUnavailable) { ScriptAiCipher.decrypt(encrypted, keyA) }
    }
    @Test fun responseAllowsPlainAdviceAndRedactsCredentialEcho() {
        val response = "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"Advice " + key + "\"}}]}"
        assertEquals("Advice [redacted]", ScriptAiResponse.parse(response, key))
    }
    @Test fun toolCallAndTruncatedResponseAreRejected() {
        for (reason in listOf("length", "tool_calls", "function_call")) {
            val response = "{\"choices\":[{\"finish_reason\":\"" + reason + "\",\"message\":{\"content\":\"ignored\"}}]}"
            expect(ScriptAiProblem.InvalidResponse) { ScriptAiResponse.parse(response, key) }
        }
        expect(ScriptAiProblem.InvalidResponse) { ScriptAiResponse.parse("{\"error\":\"" + key + "\"}", key) }
    }
    @Test fun isolatedTransportHasNoSharedCacheCookiesOrRetries() {
        val client = ScriptAiClient.isolatedClient()
        assertEquals(null, client.cache)
        assertEquals(CookieJar.NO_COOKIES, client.cookieJar)
        assertTrue(client.interceptors.isEmpty())
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertFalse(client.retryOnConnectionFailure)
        assertEquals(10000, client.connectTimeoutMillis)
        assertEquals(30000, client.readTimeoutMillis)
        assertEquals(15000, client.writeTimeoutMillis)
        assertEquals(45000, client.callTimeoutMillis)
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }
    @Test fun clientSendsExactPreviewBodyOnceWithoutDeviceHeaders() = runBlocking {
        val calls = RecordingCalls(200, "{\"choices\":[{\"message\":{\"content\":\"reference\"}}]}")
        val client = ScriptAiClient(calls)
        val preview = ScriptAiPayload.preview(config(), report().toString())
        assertEquals("reference", client.send(preview))
        val request = calls.requests.single()
        assertEquals("Bearer " + key, request.header("Authorization"))
        assertEquals(setOf("Authorization", "Accept", "Cache-Control"), request.headers.names())
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        assertEquals(preview.body, buffer.readUtf8())
        expect(ScriptAiProblem.PreviewChanged) { runBlocking { client.send(preview) } }
        assertEquals(1, calls.requests.size)
    }
    @Test fun errorResponsesNeverSurfaceServerEcho() = runBlocking {
        for ((status, problem) in listOf(302 to ScriptAiProblem.RemoteFailure, 401 to ScriptAiProblem.Authentication,
            429 to ScriptAiProblem.RateLimited, 500 to ScriptAiProblem.RemoteFailure)) {
            val calls = RecordingCalls(status, key + privateMarker)
            expect(problem) { runBlocking { ScriptAiClient(calls).send(ScriptAiPayload.preview(config(), report().toString())) } }
            assertEquals(1, calls.requests.size)
        }
    }

    @Test fun protocolConfigurationIsBackwardCompatibleAndBound() {
        val legacy = config().encode().replace("\"protocol\":\"openai\",", "")
        assertEquals(ScriptAiProtocol.OPENAI, ScriptAiConfig.decode(legacy).protocol)
        for (protocol in ScriptAiProtocol.entries) {
            val value = ScriptAiConfig.create(protocol, "", "", protocol.defaultModel, key)
            assertEquals(protocol, ScriptAiConfig.decode(value.encode()).protocol)
            assertEquals(protocol.defaultEndpoint(), value.endpoint)
        }
        expect(ScriptAiProblem.StorageUnavailable) {
            ScriptAiConfig.decode(config().encode().replace("\"openai\"", "\"unknown\""))
        }
        expect(ScriptAiProblem.InvalidConfig) {
            ScriptAiConfig.create(ScriptAiProtocol.GEMINI, "", "https://example.test/v1?key=" + key, "m", key)
        }
    }

    @Test fun anthropicAndGeminiPayloadsUseTheirNativeShapes() {
        val anthropic = ScriptAiConfig.create(
            ScriptAiProtocol.ANTHROPIC, "", "", "claude-test", key,
        )
        val a = Json.parseToJsonElement(ScriptAiPayload.preview(anthropic, report().toString()).body).jsonObject
        assertEquals("claude-test", a["model"]!!.jsonPrimitive.content)
        assertTrue(a["system"]!!.jsonPrimitive.content.contains("untrusted"))
        assertEquals(1, (a["messages"] as JsonArray).size)
        assertTrue((a["messages"] as JsonArray)[0].jsonObject["content"]!!.jsonPrimitive.content.contains("local_analysis"))

        val gemini = ScriptAiConfig.create(ScriptAiProtocol.GEMINI, "", "", "gemini-test", key)
        val preview = ScriptAiPayload.preview(gemini, report().toString())
        val g = Json.parseToJsonElement(preview.body).jsonObject
        assertTrue(g["system_instruction"]!!.jsonObject.toString().contains("untrusted"))
        assertTrue(g["contents"]!!.toString().contains("local_analysis"))
        assertEquals("gemini-test", gemini.model)
        assertTrue(preview.endpoint.contains("gemini-test:generateContent"))
        assertFalse(preview.endpoint.contains(key))
    }

    @Test fun anthropicAndGeminiResponsesArePlainTextOnly() {
        val anthropic = "{\"content\":[{\"type\":\"text\",\"text\":\"advice " + key + "\"}],\"stop_reason\":\"end_turn\"}"
        assertEquals("advice [redacted]", ScriptAiResponse.parse(anthropic, key, ScriptAiProtocol.ANTHROPIC))
        expect(ScriptAiProblem.InvalidResponse) {
            ScriptAiResponse.parse("{\"content\":[{\"type\":\"tool_use\"}]}", key, ScriptAiProtocol.ANTHROPIC)
        }
        val gemini = "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"reference\"}]}}]}"
        assertEquals("reference", ScriptAiResponse.parse(gemini, key, ScriptAiProtocol.GEMINI))
        for (body in listOf(
            "{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\",\"content\":{\"parts\":[{\"text\":\"partial\"}]}}]}",
            "{\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"run\"}}]}}]}",
        )) expect(ScriptAiProblem.InvalidResponse) {
            ScriptAiResponse.parse(body, key, ScriptAiProtocol.GEMINI)
        }
    }

    @Test fun protocolCredentialsUseHeadersAndNeverTheUrl() = runBlocking {
        val cases = listOf(
            Triple(
                ScriptAiConfig.create(ScriptAiProtocol.ANTHROPIC, "", "", "claude-test", key),
                "{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}",
                "x-api-key",
            ),
            Triple(
                ScriptAiConfig.create(ScriptAiProtocol.GEMINI, "", "", "gemini-test", key),
                "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"ok\"}]}}]}",
                "x-goog-api-key",
            ),
        )
        for ((config, body, header) in cases) {
            val calls = RecordingCalls(200, body)
            assertEquals("ok", ScriptAiClient(calls).send(ScriptAiPayload.preview(config, report().toString())))
            val request = calls.requests.single()
            assertEquals(key, request.header(header))
            assertEquals(null, request.header("Authorization"))
            assertFalse(request.url.toString().contains(key))
            assertEquals(null, request.url.queryParameter("key"))
        }
    }

    private class RecordingCalls(private val status: Int, private val body: String) : Call.Factory {
        val requests = mutableListOf<Request>()
        override fun newCall(request: Request): Call {
            requests.add(request)
            val delegate = ScriptAiClient.isolatedClient().newCall(request)
            return object : Call by delegate {
                private var cancelled = false
                private var executed = false
                override fun request(): Request = request
                override fun execute(): Response = throw UnsupportedOperationException()
                override fun enqueue(responseCallback: Callback) {
                    executed = true
                    responseCallback.onResponse(this, Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .code(status).message("untrusted").body(body.toResponseBody()).build())
                }
                override fun cancel() { cancelled = true }
                override fun isExecuted(): Boolean = executed
                override fun isCanceled(): Boolean = cancelled
                override fun timeout(): Timeout = Timeout.NONE
                override fun clone(): Call = newCall(request)
            }
        }
    }

    companion object {
        /** Standalone runner for environments where Gradle execution is intentionally deferred. */
        @JvmStatic fun main(args: Array<String>) {
            val tests = ScriptAiSafetyTest::class.java.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }.sortedBy { it.name }
            for (test in tests) {
                try { test.invoke(ScriptAiSafetyTest()) }
                catch (error: java.lang.reflect.InvocationTargetException) { throw AssertionError(test.name, error.cause) }
                println("PASS " + test.name)
            }
            println("ScriptAiSafetyTest: " + tests.size + " passed")
        }
    }
}
