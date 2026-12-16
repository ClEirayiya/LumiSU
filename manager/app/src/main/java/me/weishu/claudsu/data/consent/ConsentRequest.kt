package me.weishu.claudsu.data.consent

/**
 * One command that wants to read or write a partition, as `csud block-guard pending` prints it.
 *
 * The daemon owns the decision; this is only the shape the card is drawn from. Fields
 * the guard could not work out are empty rather than guessed — the card says "unknown"
 * instead of inventing an offset.
 */
data class ConsentRequest(
    val id: String,
    val tier: String,
    val command: String,
    val device: String,
    val partition: String,
    val offset: Long?,
    val length: Long?,
    val source: String,
    val impact: String,
    val reason: String,
    val scope: String,
    val uid: Int,
    val timeoutSeconds: Int,
    /** read or write. Older daemons did not send this key; those cards were all writes. */
    val operation: String = "write",
) {
    /** A fatal partition also needs its name typed out before it can be allowed. */
    val fatal: Boolean get() = tier == "T0" && !readOnly

    /** A read is asked about, but it is not a fatal write and needs no typed name. */
    val readOnly: Boolean get() = operation == "read"

    /** What the card calls the target. */
    val target: String get() = sequenceOf(partition, device).firstOrNull { it.isNotBlank() && it != "?" }.orEmpty()
    val confirmationToken: String get() = target.ifBlank { "ALLOW" }

    val range: String
        get() = when {
            offset != null && length != null -> "offset $offset, length $length"
            offset != null -> "offset $offset, length unknown"
            length != null -> "offset unknown, length $length"
            else -> "unknown"
        }

    companion object {
        /**
         * Parse the `request=<id>` blocks. Blank lines separate requests; a line without
         * `=` is ignored rather than failing the whole list, because a half-written
         * request must not hide the others.
         */
        fun parse(text: String): List<ConsentRequest> {
            val requests = mutableListOf<ConsentRequest>()
            var fields = mutableMapOf<String, String>()
            fun flush() {
                val id = fields["request"] ?: return
                requests += ConsentRequest(
                    id = id,
                    tier = fields["tier"].orEmpty(),
                    command = fields["command"].orEmpty(),
                    device = fields["device"].orEmpty(),
                    partition = fields["partition"].orEmpty(),
                    offset = fields["offset"]?.toLongOrNull(),
                    length = fields["length"]?.toLongOrNull(),
                    source = fields["source"].orEmpty(),
                    impact = fields["impact"].orEmpty(),
                    reason = fields["reason"].orEmpty(),
                    scope = fields["scope"].orEmpty(),
                    uid = fields["uid"]?.toIntOrNull() ?: 0,
                    timeoutSeconds = fields["timeout"]?.toIntOrNull() ?: 90,
                    operation = fields["operation"]?.takeIf { it == "read" } ?: "write",
                )
                fields = mutableMapOf()
            }
            for (line in text.lineSequence()) {
                if (line.isBlank()) {
                    flush()
                    continue
                }
                val split = line.indexOf('=')
                if (split <= 0) continue
                // Shell output arrives with CRLF, and an id with a trailing CR names a
                // different file than the one the daemon waits on. Trim every value here
                // so nothing downstream has to remember this.
                fields[line.substring(0, split).trim()] = line.substring(split + 1).trim()
            }
            flush()
            return requests
        }
    }
}
