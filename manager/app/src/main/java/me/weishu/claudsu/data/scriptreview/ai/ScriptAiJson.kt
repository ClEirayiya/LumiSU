package me.weishu.claudsu.data.scriptreview.ai

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal object ScriptAiJson {
    private val parser = Json { isLenient = false }

    fun objectFrom(text: String, maxBytes: Int, problem: ScriptAiProblem): JsonObject =
        elementFrom(text, maxBytes, problem) as? JsonObject ?: throw ScriptAiException(problem)

    fun elementFrom(text: String, maxBytes: Int, problem: ScriptAiProblem): JsonElement {
        if (text.length > maxBytes || text.toByteArray(Charsets.UTF_8).size > maxBytes) {
            throw ScriptAiException(problem)
        }
        // Bound nesting before entering the recursive JSON parser. Braces in strings are data.
        var depth = 0
        var quoted = false
        var escaped = false
        text.forEach { c ->
            if (quoted) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') quoted = false
            } else {
                when (c) {
                    '"' -> quoted = true
                    '{', '[' -> if (++depth > ScriptAiLimits.JSON_DEPTH) throw ScriptAiException(problem)
                    '}', ']' -> if (--depth < 0) throw ScriptAiException(problem)
                }
            }
        }
        if (depth != 0 || quoted) throw ScriptAiException(problem)
        return try {
            parser.parseToJsonElement(text)
        } catch (_: Exception) {
            throw ScriptAiException(problem)
        }
    }

    fun string(obj: JsonObject, key: String, problem: ScriptAiProblem): String {
        val value = obj[key] as? JsonPrimitive
        if (value?.isString != true) throw ScriptAiException(problem)
        return value.content
    }

    fun optionalString(obj: JsonObject, key: String, problem: ScriptAiProblem): String? {
        val value = obj[key] ?: return null
        val primitive = value as? JsonPrimitive
        if (primitive?.isString != true) throw ScriptAiException(problem)
        return primitive.content
    }

    fun array(obj: JsonObject, key: String, problem: ScriptAiProblem): JsonArray {
        val value = obj[key] as? JsonArray ?: throw ScriptAiException(problem)
        if (value.size > ScriptAiLimits.ARRAY_ENTRIES) throw ScriptAiException(problem)
        return value
    }

    fun readBounded(input: InputStream, maxBytes: Int, problem: ScriptAiProblem): ByteArray {
        val output = ByteArrayOutputStream(minOf(maxBytes, 8192))
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, maxBytes - output.size() + 1))
            if (count < 0) return output.toByteArray()
            if (count == 0) {
                val one = input.read()
                if (one < 0) return output.toByteArray()
                output.write(one)
            } else output.write(buffer, 0, count)
            if (output.size() > maxBytes) throw ScriptAiException(problem)
        }
    }

    fun utf8(bytes: ByteArray, problem: ScriptAiProblem): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: Exception) {
        throw ScriptAiException(problem)
    }
}
