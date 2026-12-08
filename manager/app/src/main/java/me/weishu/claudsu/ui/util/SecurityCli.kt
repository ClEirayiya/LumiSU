package me.weishu.claudsu.ui.util

/**
 * What `csud security …` prints, parsed into rows.
 *
 * The manager does not keep its own policy: every value here came out of the daemon in this
 * request, and `kernel:` says whether the daemon could reach the kernel table at all. A render test
 * hands [parseSecurityReport] a captured transcript, which is why parsing is a pure function.
 */
internal data class SecurityRuleRow(
    val kind: String,
    val subject: String,
    val hash: String?,
    val once: Boolean,
)

internal data class SecurityEventRow(
    val at: Long,
    val kind: String,
    val pid: Int,
    val uid: Int,
    val comm: String,
    val target: String,
    val allow: Boolean,
    val reason: String,
)

internal data class SecurityReport(
    val mode: String = MODE_OBSERVE,
    val rules: List<SecurityRuleRow> = emptyList(),
    val events: Int = 0,
    val drained: Int = 0,
    val kernelOk: Boolean = false,
    val version: String? = null,
    val error: String? = null,
) {
    val enforcing: Boolean get() = mode == MODE_ENFORCE

    companion object {
        const val MODE_OBSERVE = "observe"
        const val MODE_ENFORCE = "enforce"
    }
}

internal fun parseSecurityReport(text: String): SecurityReport {
    var mode = SecurityReport.MODE_OBSERVE
    var events = 0
    var drained = 0
    var kernelOk = false
    var version: String? = null
    var sawAnything = false
    val rules = ArrayList<SecurityRuleRow>()
    for (line in text.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        when {
            trimmed.startsWith("mode:") -> {
                mode = trimmed.substringAfter(":").trim()
                sawAnything = true
            }
            trimmed.startsWith("events:") -> {
                events = trimmed.substringAfter(":").trim().toIntOrNull() ?: 0
                sawAnything = true
            }
            trimmed.startsWith("drained:") -> drained = trimmed.substringAfter(":").trim().toIntOrNull() ?: 0
            trimmed.startsWith("version:") -> version = trimmed.substringAfter(":").trim()
            trimmed.startsWith("kernel:") -> {
                kernelOk = trimmed.substringAfter(":").trim() == "ok"
                sawAnything = true
            }
            trimmed.startsWith("rule:") -> {
                // rule: module <subject> <hash|-> once|always
                val parts = trimmed.substringAfter(":").trim().split(" ")
                if (parts.size >= 3) {
                    rules += SecurityRuleRow(
                        kind = parts[0],
                        subject = parts[1],
                        hash = parts[2].takeUnless { it == "-" },
                        once = parts.getOrNull(3) == "once",
                    )
                }
            }
        }
    }
    return SecurityReport(
        mode = if (mode == SecurityReport.MODE_ENFORCE) SecurityReport.MODE_ENFORCE else SecurityReport.MODE_OBSERVE,
        rules = rules,
        events = events,
        drained = drained,
        kernelOk = kernelOk,
        version = version,
        error = if (sawAnything) null else "no answer from csud",
    )
}

internal fun parseSecurityEvents(text: String): List<SecurityEventRow> {
    val rows = ArrayList<SecurityEventRow>()
    for (line in text.lineSequence()) {
        val trimmed = line.trim()
        if (!trimmed.startsWith("event:")) continue
        val json = trimmed.substringAfter("event:").trim()
        val at = json.number("at")
        rows += SecurityEventRow(
            at = at,
            kind = json.text("kind"),
            pid = json.number("pid").toInt(),
            uid = json.number("uid").toInt(),
            comm = json.text("comm"),
            target = json.text("target"),
            allow = json.text("decision") != "deny",
            reason = json.text("reason"),
        )
    }
    return rows.sortedByDescending { it.at }
}

private fun String.number(key: String): Long =
    Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(this)?.groupValues?.get(1)?.toLongOrNull() ?: 0L

private fun String.text(key: String): String =
    Regex("\"$key\"\\s*:\\s*\"([^\"]*)\"").find(this)?.groupValues?.get(1) ?: ""

/**
 * Ask the daemon for the mode, the rules and whatever the kernel queued since the last pull.
 *
 * `security rules` re-pushes the table and reports `kernel: ok|unavailable`, so its answer already
 * tells us whether the kernel side is reachable; `security pull` drains the ring into the log and
 * prints the newest events.
 */
internal suspend fun loadSecurityReport(): SecurityReport {
    val (ok, text) = runSecurity("rules")
    if (!ok) {
        return SecurityReport(error = text.lineSequence().firstOrNull { it.isNotBlank() } ?: "csud did not answer")
    }
    val report = parseSecurityReport(text)
    val (eventOk, eventText) = runSecurity("pull 64")
    val events = if (eventOk) parseSecurityEvents(eventText) else emptyList()
    return report.copy(events = events.size, error = report.error)
}

internal suspend fun loadSecurityEvents(): List<SecurityEventRow> {
    val (ok, text) = runSecurity("pull 64")
    return if (ok) parseSecurityEvents(text) else emptyList()
}
