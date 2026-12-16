package me.weishu.claudsu.data.consent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.weishu.claudsu.ui.util.runBlockGuard
import me.weishu.claudsu.data.scriptreview.ScriptReviewCommand

/**
 * The manager's side of the block-write gate.
 *
 * Everything goes through `csud block-guard`: the daemon reads and writes the request
 * files, so the app never needs to know where they live and cannot answer one by
 * accident with a stale path.
 */
object ConsentRepository {

    suspend fun pending(): List<ConsentRequest> = withContext(Dispatchers.IO) {
        val (ok, text) = runBlockGuard("pending")
        if (!ok) return@withContext emptyList()
        ConsentRequest.parse(text)
    }

    suspend fun find(id: String): ConsentRequest? = pending().firstOrNull { it.id == id }

    /**
     * Answer one request. Returns false when the daemon refused the word, which is worth
     * surfacing: an answer that silently did nothing would leave the caller hanging
     * until its timeout.
     */
    suspend fun answer(id: String, word: String): Boolean = withContext(Dispatchers.IO) {
        if (word !in setOf("allow", "deny", "session") || id.isBlank()) return@withContext false
        runBlockGuard("answer ${ScriptReviewCommand.quote(id)} ${ScriptReviewCommand.quote(word)}").first
    }
}
