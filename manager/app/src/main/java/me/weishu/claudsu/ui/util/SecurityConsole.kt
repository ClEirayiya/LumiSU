package me.weishu.claudsu.ui.util

/**
 * B: the files the console edits.
 *
 * The daemon owns these three files; the app reads and rewrites them through [SecurityIo], which a
 * test can back with a map and the device backs with a root shell. Every write is followed by a read
 * back - the console shows what the file says, not what it just asked for. See
 * `SECURITY-CENTER-DESIGN.md` §3 and §4.
 */
internal const val SECURITY_MODE_FILE = "security.mode"
internal const val SECURITY_RULES_FILE = "security.rules"
internal const val SECURITY_LOG_FILE = "security.log"

internal interface SecurityIo {
    fun read(name: String): String?
    fun write(name: String, text: String): Boolean
    fun append(name: String, line: String): Boolean
}

internal data class SecuritySnapshot(
    val mode: SecurityMode = SecurityMode.OBSERVE,
    val rules: List<PolicyRule> = emptyList(),
    val events: List<SecurityEvent> = emptyList(),
    /**
     * False when the rules file exists but cannot be parsed. The page says so and the engine
     * fails open, so a corrupt file does not brick module loading.
     */
    val rulesHealthy: Boolean = true,
    /** False when the mode file is missing or unreadable; observe is the safe default. */
    val modeHealthy: Boolean = true,
) {
    fun decide(
        kind: EventKind,
        caller: Caller,
        subject: String,
        sha256: String?,
    ): Decision = decide(kind, caller, subject, sha256, rules, rulesHealthy, mode)
}

/**
 * Reads, writes and reads again. No method returns a snapshot it did not obtain from [SecurityIo]
 * after the write, so a failed write shows up as "the file still says the old thing" rather than as
 * a success message.
 */
internal class SecurityConsole(private val io: SecurityIo) {
    fun snapshot(): SecuritySnapshot {
        val modeRaw = io.read(SECURITY_MODE_FILE)
        val rulesRaw = io.read(SECURITY_RULES_FILE)
        val parsedMode = parseSecurityMode(modeRaw)
        val parsedRules = parsePolicyRules(rulesRaw)
        return SecuritySnapshot(
            mode = parsedMode ?: SecurityMode.OBSERVE,
            modeHealthy = parsedMode != null,
            rules = parsedRules ?: emptyList(),
            rulesHealthy = parsedRules != null,
            events = io.read(SECURITY_LOG_FILE)
                ?.lineSequence()
                ?.mapNotNull { SecurityEvent.parse(it) }
                ?.toList()
                ?.newestFirst()
                ?: emptyList(),
        )
    }

    fun setMode(mode: SecurityMode): SecuritySnapshot {
        io.write(SECURITY_MODE_FILE, formatSecurityMode(mode))
        return snapshot()
    }

    /** Refuses a rule without a subject, and a module rule without a hash. */
    fun addRule(rule: PolicyRule): SecuritySnapshot {
        require(rule.subject.isNotBlank()) { "a rule needs a subject" }
        require(rule.kind != EventKind.MODULE_LOAD || !rule.sha256.isNullOrBlank()) {
            "a module rule needs the file hash"
        }
        val current = parsePolicyRules(io.read(SECURITY_RULES_FILE)) ?: emptyList()
        val merged = current.filterNot { it.kind == rule.kind && it.subject == rule.subject } + rule
        io.write(SECURITY_RULES_FILE, formatPolicyRules(merged))
        return snapshot()
    }

    fun removeRule(rule: PolicyRule): SecuritySnapshot {
        val current = parsePolicyRules(io.read(SECURITY_RULES_FILE)) ?: emptyList()
        val merged = current.filterNot { it.kind == rule.kind && it.subject == rule.subject }
        io.write(SECURITY_RULES_FILE, formatPolicyRules(merged))
        return snapshot()
    }

    /** Deletes the log; the rules and the mode are untouched. */
    fun clearAudit(): SecuritySnapshot {
        io.write(SECURITY_LOG_FILE, "")
        return snapshot()
    }

    fun record(event: SecurityEvent): SecuritySnapshot {
        io.append(SECURITY_LOG_FILE, event.toJson())
        return snapshot()
    }
}

internal fun parseSecurityMode(raw: String?): SecurityMode? = when (raw?.trim()?.lowercase()) {
    "enforce" -> SecurityMode.ENFORCE
    "observe" -> SecurityMode.OBSERVE
    else -> null
}

internal fun formatSecurityMode(mode: SecurityMode): String =
    if (mode == SecurityMode.ENFORCE) "enforce\n" else "observe\n"

internal fun formatPolicyRules(rules: List<PolicyRule>): String = buildString {
    append('[')
    rules.forEachIndexed { index, rule ->
        if (index > 0) append(',')
        append('{')
        append("\"kind\":\"").append(rule.kind.name).append("\",")
        append("\"subject\":\"").append(jsonEscape(rule.subject)).append("\",")
        append("\"sha256\":")
        if (rule.sha256 == null) append("null") else append('"').append(jsonEscape(rule.sha256)).append('"')
        append(",\"allow\":").append(rule.allow)
        if (rule.once) append(",\"once\":true")
        append('}')
    }
    append(']')
    append('\n')
}

/** Null means "the file exists but is not a rule list"; the caller treats that as unhealthy. */
internal fun parsePolicyRules(raw: String?): List<PolicyRule>? {
    if (raw == null) return emptyList()
    val text = raw.trim()
    if (text.isEmpty()) return emptyList()
    if (!text.startsWith("[") || !text.endsWith("]")) return null
    val body = text.substring(1, text.length - 1).trim()
    if (body.isEmpty()) return emptyList()
    val chunks = splitTopLevelObjects(body) ?: return null
    val rules = chunks.mapNotNull { parseRuleObject(it) }
    return if (rules.size == chunks.size) rules else null
}

private fun splitTopLevelObjects(body: String): List<String>? {
    val out = mutableListOf<String>()
    var depth = 0
    var start = -1
    var inString = false
    var escaped = false
    body.forEachIndexed { index, c ->
        when {
            escaped -> escaped = false
            c == '\\' && inString -> escaped = true
            c == '"' -> inString = !inString
            inString -> Unit
            c == '{' -> {
                if (depth == 0) start = index
                depth++
            }
            c == '}' -> {
                depth--
                if (depth == 0 && start >= 0) {
                    out += body.substring(start, index + 1)
                    start = -1
                }
                if (depth < 0) return null
            }
        }
    }
    return if (depth == 0) out else null
}

private fun parseRuleObject(text: String): PolicyRule? {
    val kind = fieldOf(text, "kind")?.let { EventKind.parse(it) } ?: return null
    val subject = fieldOf(text, "subject") ?: return null
    val sha = fieldOf(text, "sha256")?.takeIf { it != "null" && it.isNotBlank() }
    val allow = fieldOf(text, "allow")?.toBooleanStrictOrNull() ?: true
    val once = fieldOf(text, "once")?.toBooleanStrictOrNull() ?: false
    return PolicyRule(kind, subject, sha, allow, once)
}

private fun fieldOf(text: String, name: String): String? {
    val key = "\"$name\""
    val at = text.indexOf(key)
    if (at < 0) return null
    val colon = text.indexOf(':', at + key.length)
    if (colon < 0) return null
    var i = colon + 1
    while (i < text.length && text[i].isWhitespace()) i++
    if (i >= text.length) return null
    if (text[i] == '"') {
        val sb = StringBuilder()
        var j = i + 1
        while (j < text.length && text[j] != '"') {
            if (text[j] == '\\' && j + 1 < text.length) {
                sb.append(text[j + 1]); j += 2
            } else {
                sb.append(text[j]); j++
            }
        }
        return sb.toString()
    }
    var j = i
    while (j < text.length && text[j] != ',' && text[j] != '}') j++
    return text.substring(i, j).trim()
}

private fun jsonEscape(value: String): String = value.replace("\\", "\\\\").replace("\"", "\\\"")
