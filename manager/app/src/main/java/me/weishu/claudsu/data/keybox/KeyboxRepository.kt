package me.weishu.claudsu.data.keybox

import android.content.Context
import android.net.Uri
import me.weishu.claudsu.ui.util.execCsud
import me.weishu.claudsu.ui.util.getRootShell
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Talks to `csud keybox` and to whatever URL the user points us at.
 *
 * The daemon owns the privileged half (writing `/data/adb/tricky_store/keybox.xml`
 * with 0600 and removing the staging copy); this side owns the untrusted half
 * (fetching bytes, validating them) so a broken download never reaches root.
 */
object KeyboxRepository {

    private const val DAEMON = "/data/adb/csud"
    private const val TIMEOUT_MS = 20_000
    private const val MAX_BYTES = 1 shl 20

    suspend fun status(): String = runCatching {
        val shell = getRootShell()
        val out = shell.newJob().add("$DAEMON keybox status").to(ArrayList<String>(), null).exec().out
        out.joinToString("\n") { it.trim() }.trim()
    }.getOrElse { "unavailable: ${it.message}" }

    fun readText(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
    }.getOrNull()

    fun download(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "LumiSU")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("HTTP $code")
            val bytes = connection.inputStream.use { stream ->
                val buffer = stream.readNBytes(MAX_BYTES + 1)
                if (buffer.size > MAX_BYTES) error("response larger than 1 MiB")
                buffer
            }
            return bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Hand a validated keybox to the daemon. The staging file lives in the app's
     * own cache: root can read it, no other app can, and csud deletes it once
     * the real file is in place.
     */
    fun install(context: Context, xml: String): Boolean = runCatching {
        val staging = File(context.cacheDir, "keybox.xml")
        staging.writeText(xml)
        val installed = execCsud("keybox install ${staging.absolutePath}", newShell = true)
        if (!installed) staging.delete()
        installed
    }.getOrDefault(false)

    fun remove(): Boolean = runCatching { execCsud("keybox remove", newShell = true) }
        .getOrDefault(false)
}
