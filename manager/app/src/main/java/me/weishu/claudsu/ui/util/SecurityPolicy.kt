package me.weishu.claudsu.ui.util

/**
 * D1 / D2: the decision half of the security centre.
 *
 * Everything here is pure: the kernel hook and `csud` both call [decide], and so do the
 * tests. The rules and the audit lines are the only state, and both are plain text so an
 * owner can read them without the app.
 *
 * The ordering in [decide] is the policy, not an implementation detail:
 * an unreadable policy allows, system components always allow, and only then do the
 * rules get a say. See `SECURITY-CENTER-DESIGN.md` §2.
 */
internal enum class SecurityMode { OBSERVE, ENFORCE }

internal enum class EventKind {
    MODULE_LOAD,
    POWER,
    ;

    companion object {
        fun parse(raw: String): EventKind? = entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
    }
}

internal data class Caller(
    val uid: Int,
    val pid: Int,
    val packageName: String? = null,
    val exe: String? = null,
    val sha256: String? = null,
    /** `task_struct.comm`, which is what the kernel hook can read cheaply. */
    val comm: String? = null,
)

internal data class PolicyRule(
    val kind: EventKind,
    /** Module name for [EventKind.MODULE_LOAD]; package name or executable path for [EventKind.POWER]. */
    val subject: String,
    /** Module file hash. Null means "any hash", which is only allowed for power rules. */
    val sha256: String? = null,
    val allow: Boolean = true,
    /** Removed from the file by whoever consumed it; the audit says `allowed-once`. */
    val once: Boolean = false,
)

internal data class Decision(
    val allow: Boolean,
    val reason: String,
    /** Set when a [PolicyRule.once] rule was hit, so the caller can delete it. */
    val consumed: PolicyRule? = null,
)

/** Components that must never be blocked, even with a broken policy file. */
internal object SystemComponents {
    val comms = setOf("init", "system_server", "update_engine", "ueventd", "logd", "vold")
    val packages = setOf("com.android.settings", "com.google.android.gms", "android")

    fun isSystem(caller: Caller): Boolean {
        if (caller.uid != 0 && caller.uid != 1000) return false
        if (caller.comm != null && caller.comm in comms) return true
        return caller.packageName != null && caller.packageName in packages
    }
}

/**
 * @param subject module name, or reboot/poweroff/shutdown for [EventKind.POWER]
 * @param sha256 the module's hash; null when it could not be computed
 * @param policyHealthy false when the rules file is missing, unparsable or unreadable
 */
internal fun decide(
    kind: EventKind,
    caller: Caller,
    subject: String,
    sha256: String?,
    rules: List<PolicyRule>,
    policyHealthy: Boolean,
    mode: SecurityMode = SecurityMode.ENFORCE,
): Decision {
    val raw = when {
        !policyHealthy -> Decision(allow = true, reason = "policy-unavailable")
        SystemComponents.isSystem(caller) -> Decision(allow = true, reason = "system")
        else -> matchRules(kind, subject, sha256, rules)
    }
    // Observe mode records what would have happened and blocks nothing.
    if (mode == SecurityMode.OBSERVE && !raw.allow) {
        return raw.copy(allow = true, reason = "observed:" + raw.reason)
    }
    return raw
}

private fun matchRules(kind: EventKind, subject: String, sha256: String?, rules: List<PolicyRule>): Decision {
    // Deny rules win over allow rules at the same specificity: a block an owner added on
    // purpose must not be undone by a broader allow entry.
    val candidates = rules.filter { it.kind == kind && it.subject == subject }
    val denying = candidates.firstOrNull { !it.allow && hashMatches(it, sha256) }
    if (denying != null) return Decision(allow = false, reason = "denied-by-rule")
    val allowing = candidates.firstOrNull { it.allow && hashMatches(it, sha256) }
    if (allowing != null) {
        return if (allowing.once) {
            Decision(allow = true, reason = "allowed-once", consumed = allowing)
        } else {
            Decision(allow = true, reason = "whitelisted")
        }
    }
    return Decision(allow = false, reason = "not-whitelisted")
}

private fun hashMatches(rule: PolicyRule, sha256: String?): Boolean =
    rule.sha256 == null || (sha256 != null && rule.sha256.equals(sha256, ignoreCase = true))

/** One audit line. Fixed field order, JSONL, appended by the daemon. */
internal data class SecurityEvent(
    val atMillis: Long,
    val kind: EventKind,
    val pid: Int,
    val uid: Int,
    val packageName: String?,
    val exe: String?,
    val sha256: String?,
    val target: String,
    val decision: Decision,
    /** Interpreter for script callers, e.g. `/system/bin/sh`; null for binaries. */
    val interpreter: String? = null,
) {
    fun toJson(): String = buildString {
        append('{')
        field("at", atMillis.toString())
        string("kind", kind.name)
        field("pid", pid.toString())
        field("uid", uid.toString())
        string("pkg", packageName)
        string("exe", exe)
        string("sha256", sha256)
        string("interp", interpreter)
        string("target", target)
        string("decision", if (decision.allow) "allow" else "deny")
        string("reason", decision.reason)
        append('}')
    }

    private fun StringBuilder.field(name: String, value: String) {
        append('"').append(name).append("\":").append(value).append(',')
    }

    private fun StringBuilder.string(name: String, value: String?) {
        append('"').append(name).append("\":")
        if (value == null) append("null") else append('"').append(escape(value)).append('"')
        append(',')
    }

    companion object {
        /** Tolerant: a bad line is skipped by the reader rather than breaking the page. */
        fun parse(line: String): SecurityEvent? {
            if (!line.trimStart().startsWith("{")) return null
            val map = parseFlatJson(line) ?: return null
            val kind = EventKind.parse(map["kind"] ?: return null) ?: return null
            return SecurityEvent(
                atMillis = map["at"]?.toLongOrNull() ?: return null,
                kind = kind,
                pid = map["pid"]?.toIntOrNull() ?: 0,
                uid = map["uid"]?.toIntOrNull() ?: -1,
                packageName = map["pkg"]?.takeIf { it != "null" },
                exe = map["exe"]?.takeIf { it != "null" },
                sha256 = map["sha256"]?.takeIf { it != "null" },
                target = map["target"] ?: return null,
                decision = Decision(
                    allow = map["decision"] != "deny",
                    reason = map["reason"] ?: "unknown",
                ),
                interpreter = map["interp"]?.takeIf { it != "null" },
            )
        }
    }
}

private fun escape(value: String): String = buildString {
    for (c in value) when (c) {
        '"' -> append("\\\"")
        '\\' -> append("\\\\")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        else -> append(c)
    }
}

/** Only the flat objects this file writes; anything nested is a corrupt line. */
private fun parseFlatJson(line: String): Map<String, String>? {
    val body = line.trim().removePrefix("{").removeSuffix("}")
    val out = LinkedHashMap<String, String>()
    var i = 0
    while (i < body.length) {
        while (i < body.length && (body[i] == ',' || body[i].isWhitespace())) i++
        if (i >= body.length) break
        if (body[i] != '"') return null
        val keyEnd = body.indexOf('"', i + 1)
        if (keyEnd < 0) return null
        val key = body.substring(i + 1, keyEnd)
        var j = keyEnd + 1
        while (j < body.length && body[j].isWhitespace()) j++
        if (j >= body.length || body[j] != ':') return null
        j++
        while (j < body.length && body[j].isWhitespace()) j++
        if (j >= body.length) return null
        if (body[j] == '"') {
            val sb = StringBuilder()
            var k = j + 1
            while (k < body.length && body[k] != '"') {
                if (body[k] == '\\' && k + 1 < body.length) {
                    when (body[k + 1]) {
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        else -> sb.append(body[k + 1])
                    }
                    k += 2
                } else {
                    sb.append(body[k])
                    k++
                }
            }
            out[key] = sb.toString()
            i = k + 1
        } else {
            var k = j
            while (k < body.length && body[k] != ',') k++
            out[key] = body.substring(j, k).trim()
            i = k
        }
    }
    return out
}

/**
 * D2: a script reaches `reboot` through an interpreter, so the audit has to name both
 * paths. `exists` is injected because the tests must not touch the filesystem.
 */
internal data class ScriptCall(
    val script: String,
    val interpreter: String?,
)

/**
 * Resolves the command the caller actually ran, following `PATH` for bare names and the
 * shebang for scripts. Returns null when nothing exists, which the caller records as
 * `exe=null` rather than guessing a path.
 */
internal fun resolveScript(
    command: String,
    pathDirs: List<String>,
    exists: (String) -> Boolean,
    readFirstLine: (String) -> String?,
): ScriptCall? {
    val resolved = when {
        command.contains('/') -> command.takeIf(exists)
        else -> pathDirs.map { dir -> dir.trimEnd('/') + "/" + command }.firstOrNull(exists)
    } ?: return null
    val shebang = readFirstLine(resolved)?.takeIf { it.startsWith("#!") }
    val interpreter = shebang
        ?.removePrefix("#!")
        ?.trim()
        ?.split(' ')
        ?.firstOrNull { it.isNotBlank() }
    return ScriptCall(script = resolved, interpreter = interpreter)
}

/** Keeps the page bounded: newest first, `limit` lines. */
internal fun List<SecurityEvent>.newestFirst(limit: Int = 200): List<SecurityEvent> =
    sortedByDescending { it.atMillis }.take(limit)

/** "近 24 小时：允许 N / 拒绝 M" - computed from the events, never from a counter file. */
internal fun summarize(events: List<SecurityEvent>): Pair<Int, Int> =
    events.count { it.decision.allow } to events.count { !it.decision.allow }
