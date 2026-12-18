package me.weishu.claudsu.data.scriptreview

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.weishu.claudsu.csuApp
import me.weishu.claudsu.ui.util.getRootShell

/** Every dynamic value is one shell argument, including values received from the daemon. */
object ScriptReviewCommand {
    fun quote(value: String): String {
        require(!value.contains('\u0000')) { "NUL in script review argument" }
        return "'" + value.replace("'", "'\\''") + "'"
    }

    fun render(executable: String, arguments: List<String>): String =
        (listOf(executable, "script-review") + arguments).joinToString(" ", transform = ::quote)
}

data class ScriptReviewCommandResult(val success: Boolean, val stdout: String, val error: String = "")

internal data class ScriptReviewReadback(
    val config: ScriptReviewConfig?,
    val pending: List<ScriptReviewRequest>?,
    val history: List<ScriptReviewRequest>?,
    val grants: List<ScriptReviewGrant>?,
    val error: String?,
)

/** No polling, execution, uploads or local authorization cache are hidden in this repository. */
class ScriptReviewRepository(
    private val runner: suspend (List<String>) -> ScriptReviewCommandResult = { arguments ->
        withContext(Dispatchers.IO) {
            val out = ArrayList<String>()
            val err = ArrayList<String>()
            val path = csuApp.applicationInfo.nativeLibraryDir + File.separator + "libcsud.so"
            val result = getRootShell().newJob().add(ScriptReviewCommand.render(path, arguments)).to(out, err).exec()
            ScriptReviewCommandResult(result.isSuccess, out.joinToString("\n"), err.joinToString("\n"))
        }
    },
) {
    companion object {
        val shared: ScriptReviewRepository by lazy { ScriptReviewRepository() }
    }

    private suspend fun execute(vararg arguments: String): String {
        val result = runner(arguments.toList())
        if (!result.success) throw IOException(result.error.ifBlank { result.stdout }.ifBlank { "csud script-review failed" })
        return result.stdout.trim()
    }

    suspend fun pending(): List<ScriptReviewRequest> = ScriptReviewJson.requests(execute("pending"))
    suspend fun find(id: String): ScriptReviewRequest = ScriptReviewJson.request(execute("show", id))
    suspend fun config(): ScriptReviewConfig = ScriptReviewJson.config(execute("config"))
    suspend fun ensureDaemon(): ScriptReviewConfig = ScriptReviewJson.config(execute("ensure"))
    suspend fun history(): List<ScriptReviewRequest> = ScriptReviewJson.requests(execute("history"))
    suspend fun grants(): List<ScriptReviewGrant> = ScriptReviewJson.grants(execute("grants"))

    /** Called only from the explicit full-content preview, never while loading a card or history. */
    suspend fun content(id: String): String? = execute("content", id).takeIf { it.isNotBlank() && it != "null" }

    suspend fun answer(
        request: ScriptReviewRequest,
        choice: ScriptReviewChoice,
        acknowledged: Boolean = false,
        typed: String = "",
        seconds: Int = 300,
    ) {
        require(request.id.isNotBlank() && request.digest.isNotBlank()) { "Missing request identity or digest" }
        if (choice == ScriptReviewChoice.TEMPORARY) {
            require(request.allowsTemporary) { "Only complete low or medium risk reports support temporary authorization" }
        }
        if (choice != ScriptReviewChoice.DENY) {
            require(request.canAllow(typed, acknowledged, System.currentTimeMillis() / 1000L)) { "Request needs confirmation or has expired" }
        }
        require(seconds in 1..3600) { "Temporary authorization must be 1..3600 seconds" }
        val args = mutableListOf("answer", request.id, choice.wireValue, request.digest)
        if (choice == ScriptReviewChoice.TEMPORARY) args += listOf("--seconds", seconds.toString())
        if (acknowledged) args += "--acknowledged"
        execute(*args.toTypedArray())
    }

    suspend fun setEnabled(enabled: Boolean) {
        verifyConfiguration(execute("config", "enabled=" + if (enabled) "1" else "0"), enabled,
            if (enabled) null else ScriptReviewStrategy.OFF)
    }

    suspend fun setStrategy(strategy: String) {
        require(strategy in ScriptReviewStrategy.ALL) { "Unknown script review strategy" }
        verifyConfiguration(execute("config", "strategy=$strategy"), strategy != ScriptReviewStrategy.OFF, strategy)
    }

    private fun verifyConfiguration(text: String, enabled: Boolean, strategy: String?) {
        val actual = try { ScriptReviewJson.config(text) }
        catch (error: IllegalArgumentException) { throw IOException("Invalid script review configuration readback", error) }
        if (actual.settingsError != null) throw IOException("Script review configuration readback: ${actual.settingsError}")
        if (actual.strategy !in ScriptReviewStrategy.ALL || actual.enabled != enabled ||
            (strategy != null && actual.strategy != strategy)) {
            throw IOException("Script review configuration did not match the requested strategy")
        }
        if (!enabled && actual.kernelState != ScriptReviewKernelState.DISABLED) {
            throw IOException("Script review was saved as off, but kernel shutdown is not confirmed: " +
                actual.kernelDetail.ifBlank { actual.kernelState.name })
        }
    }

    /** Always read measured state after an explicit action, even when that action failed. */
    internal suspend fun readback(after: suspend () -> Unit = {}): ScriptReviewReadback {
        val errors = mutableListOf<String>()
        suspend fun <T> fetch(label: String, block: suspend () -> T): T? = try { block() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { errors += "$label: ${error.message ?: error.javaClass.simpleName}"; null }
        fetch("operation", after)
        val config = fetch("config") { config() }
        val pending = fetch("pending") { pending() }
        val history = fetch("history") { history() }
        val grants = fetch("grants") { grants() }
        return ScriptReviewReadback(config, pending, history, grants,
            errors.takeIf { it.isNotEmpty() }?.joinToString("\n"))
    }
    /** Third-party apps are whitelisted by appid so every user profile of the app matches. */
    private fun whitelistAppId(uid: Int): Int {
        require(uid > 0) { "Invalid whitelist uid" }
        val appId = uid % 100000
        require(appId in 10000..99999) { "Only third-party apps can be whitelisted" }
        return appId
    }
    suspend fun whitelistAdd(uid: Int) { execute("config", "allowlist=+" + whitelistAppId(uid)) }
    suspend fun whitelistRemove(uid: Int) { execute("config", "allowlist=-" + whitelistAppId(uid)) }
    suspend fun setAllowSystem(enabled: Boolean) { execute("config", "allow_system=" + if (enabled) "1" else "0") }
    suspend fun setDirectConfirm(enabled: Boolean) { execute("config", "direct_confirm=" + if (enabled) "1" else "0") }
    suspend fun setTimeout(seconds: Int) {
        require(seconds in 5..120) { "Review timeout must be 5..120 seconds" }
        execute("config", "timeout_secs=$seconds")
    }
    suspend fun revoke(id: String) { execute("revoke", id) }
    suspend fun sourcePolicy(uid: Int, policy: String) {
        require(uid >= 0 && policy in setOf("ask", "deny")) { "Invalid source policy" }
        execute("source-policy", uid.toString(), policy)
    }
}
