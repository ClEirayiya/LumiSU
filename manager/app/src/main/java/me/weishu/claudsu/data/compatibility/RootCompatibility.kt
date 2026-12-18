package me.weishu.claudsu.data.compatibility

import android.content.SharedPreferences
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.weishu.claudsu.csuApp
import me.weishu.claudsu.data.scriptreview.ScriptReviewCommand
import me.weishu.claudsu.data.scriptreview.ScriptReviewStrategy
import me.weishu.claudsu.ui.util.getRootShell

@Serializable
internal data class CompatibilitySettings(
    val script: String,
    val block: String,
    val security: String,
    val su: Boolean,
    val persistedSu: Boolean?,
    val kernelSupported: Boolean,
    val kernelEnabled: Boolean?,
    val kernelMode: String = "observe",
    val zeroBudget: String = "0",
    val kernelZeroBudget: String = "0",
    val deniedRules: Int = 0,
) {
    fun validated(): CompatibilitySettings = apply {
        require(script in ScriptReviewStrategy.ALL && block in listOf("off", "ask", "block", "kill"))
        require(security in listOf("observe", "enforce") && kernelMode in listOf("observe", "enforce"))
        require(zeroBudget.toULongOrNull() != null && kernelZeroBudget.toULongOrNull() != null && deniedRules >= 0)
    }
    val compatible: Boolean get() = script == "off" && block == "off" && security == "observe" &&
        su && persistedSu != false && kernelEnabled == false && kernelMode == "observe" &&
        zeroBudget == "0" && kernelZeroBudget == "0" && deniedRules == 0

    // Restore saved configuration and reapply it, not a prior broken kernel/file drift.
    // A missing persisted value is preserved exactly, separate from runtime SU.
    fun samePolicy(other: CompatibilitySettings): Boolean = script == other.script && block == other.block &&
        security == other.security && su == other.su && persistedSu == other.persistedSu &&
        zeroBudget == other.zeroBudget && zeroBudget == other.kernelZeroBudget &&
        other.kernelMode == (if (security == "enforce" || block in listOf("block", "kill")) "enforce" else "observe") &&
        (script != "off" || other.kernelEnabled == false)
}

internal interface CompatibilityBackend {
    suspend fun read(): CompatibilitySettings
    suspend fun script(value: String)
    suspend fun block(value: String)
    suspend fun security(value: String)
    suspend fun su(value: Boolean, persist: Boolean)
    suspend fun clearSuConfig()
    suspend fun zeroBudget(value: String)
}

internal interface CompatibilityStore {
    var saved: CompatibilitySettings?
    var enabled: Boolean
}

internal class CompatibilityPreferences(private val prefs: SharedPreferences) : CompatibilityStore {
    override var saved: CompatibilitySettings?
        get() = prefs.getString("root_compatibility_saved", null)?.let {
            Json.decodeFromString<CompatibilitySettings>(it).validated()
        }
        set(value) {
            val edit = prefs.edit()
            if (value == null) edit.remove("root_compatibility_saved")
            else edit.putString("root_compatibility_saved", Json.encodeToString(value))
            check(edit.commit()) { "Could not save compatibility rollback settings" }
        }
    override var enabled: Boolean
        get() = prefs.getBoolean("root_compatibility_mode", false)
        set(value) { check(prefs.edit().putBoolean("root_compatibility_mode", value).commit()) }
}

internal data class CompatibilityState(
    val current: CompatibilitySettings? = null,
    val requested: Boolean = false,
    val canRestore: Boolean = false,
) {
    val active get() = requested && current?.compatible == true
}

/** Serializes explicit user actions; opening the panel never changes a policy. */
internal class RootCompatibilityController(
    private val backend: CompatibilityBackend,
    private val store: CompatibilityStore,
) {
    private val mutex = Mutex()
    suspend fun read(): CompatibilityState = mutex.withLock { state() }
    private suspend fun state() = CompatibilityState(backend.read().validated(), store.enabled, store.saved != null)
    fun recoveryState() = CompatibilityState(null, store.enabled, store.saved != null)

    suspend fun enable(): CompatibilityState = mutex.withLock {
        val before = backend.read().validated()
        val wasEnabled = store.enabled
        val hadSaved = store.saved != null
        if (!hadSaved) store.saved = before // Durable before the first device write.
        try {
            backend.script("off")
            backend.zeroBudget("0")
            backend.block("off")
            backend.security("observe")
            backend.su(true, persist = true)
            val actual = backend.read().validated()
            check(actual.compatible) { "Compatibility settings did not take effect: " + actual }
            store.enabled = true
            CompatibilityState(actual, requested = true, canRestore = true)
        } catch (error: Exception) {
            // A partial failure must not silently leave protection disabled. Preserve the
            // recovery snapshot if any rollback step fails, including coroutine cancellation.
            withContext(NonCancellable) {
                try {
                    apply(before)
                    check(before.samePolicy(backend.read().validated())) { "Rollback verification failed" }
                    store.enabled = wasEnabled
                    if (!hadSaved) store.saved = null
                } catch (rollback: Exception) { error.addSuppressed(rollback) }
            }
            throw error
        }
    }

    suspend fun restore(): CompatibilityState = mutex.withLock {
        val original = checkNotNull(store.saved) { "No saved compatibility settings" }.validated()
        apply(original)
        val actual = backend.read().validated()
        check(original.samePolicy(actual)) { "Original settings did not take effect: " + actual }
        store.enabled = false
        store.saved = null
        CompatibilityState(actual)
    }

    private suspend fun apply(settings: CompatibilitySettings) = withContext(NonCancellable) {
        val errors = ArrayList<Exception>()
        suspend fun attempt(action: suspend () -> Unit) {
            try { action() } catch (failure: Exception) { errors += failure }
        }
        // Restore protection independently: one rejected SU write must not leave
        // all three guards disabled. Keep the recovery journal until every step succeeds.
        attempt { backend.security(settings.security) }
        attempt { backend.zeroBudget(settings.zeroBudget) }
        attempt { backend.block(settings.block) }
        attempt { backend.script(settings.script) }
        attempt { backend.su(settings.persistedSu ?: true, persist = true) }
        if (settings.su != (settings.persistedSu ?: true)) attempt { backend.su(settings.su, persist = false) }
        if (settings.persistedSu == null) attempt { backend.clearSuConfig() }
        if (errors.isNotEmpty()) {
            val first = errors.first()
            errors.drop(1).forEach(first::addSuppressed)
            throw first
        }
    }
}

internal data class CompatibilityReply(val ok: Boolean, val out: String, val error: String = "")

/** Exact command arguments and strict parsing: an empty reply is never a disabled guard. */
internal class DaemonCompatibilityBackend(
    private val runner: suspend (List<String>) -> CompatibilityReply = { args ->
        withContext(Dispatchers.IO) {
            val out = ArrayList<String>()
            val err = ArrayList<String>()
            val executable = csuApp.applicationInfo.nativeLibraryDir + File.separator + "libcsud.so"
            val command = (listOf(executable) + args).joinToString(" ", transform = ScriptReviewCommand::quote)
            val result = getRootShell().newJob().add(command).to(out, err).exec()
            CompatibilityReply(result.isSuccess, out.joinToString("\n"), err.joinToString("\n"))
        }
    },
) : CompatibilityBackend {
    private suspend fun run(vararg args: String): String {
        val answer = runner(args.toList())
        if (!answer.ok) throw IOException(args.joinToString(" ") + ": " + answer.error.ifBlank { answer.out })
        return answer.out.trim()
    }

    override suspend fun read(): CompatibilitySettings {
        val review = Json.parseToJsonElement(run("script-review", "config")).jsonObject
        val script = review["strategy"]?.jsonPrimitive?.content
        require(script != null && script in ScriptReviewStrategy.ALL) { "Missing script review strategy" }
        val supported = requireNotNull(review["kernel_supported"]?.jsonPrimitive?.booleanOrNull) {
            "Missing script review kernel status"
        }
        val kernelEnabled = review["kernel_enabled"]?.jsonPrimitive?.booleanOrNull
        require(kernelEnabled != null) { "Script guard state unavailable: " + (review["kernel_detail"]?.jsonPrimitive?.content ?: "update the matching kernel module") }
        val blockReply = run("block-guard", "config")
        val block = field(blockReply, "mode")
        val budget = requireNotNull(field(blockReply, "zero_budget")) { "Missing disk budget" }
        require(block in listOf("off", "ask", "block", "kill")) { "Unknown partition guard mode" }
        val securityReply = run("security", "peek")
        require(field(securityReply, "kernel") == "ok") { "Kernel policy did not answer" }
        val security = field(securityReply, "mode")
        val su = feature(run("feature", "get", "su_compat"), allowUnset = false)!!
        val persisted = feature(run("feature", "get", "--config", "su_compat"), allowUnset = true)
        return CompatibilitySettings(requireNotNull(script), requireNotNull(block), requireNotNull(security),
            su, persisted, supported, kernelEnabled,
            kernelMode = requireNotNull(field(securityReply, "kernel_mode")),
            zeroBudget = budget,
            kernelZeroBudget = requireNotNull(field(securityReply, "kernel_zero_budget")),
            deniedRules = requireNotNull(field(securityReply, "denied_rules")?.toIntOrNull())).validated()
    }

    override suspend fun script(value: String) { require(value in ScriptReviewStrategy.ALL); run("script-review", "config", "strategy=" + value) }
    override suspend fun block(value: String) { require(value in listOf("off", "ask", "block", "kill")); run("block-guard", "mode", value) }
    override suspend fun security(value: String) { require(value in listOf("observe", "enforce")); run("security", "mode", value) }
    override suspend fun su(value: Boolean, persist: Boolean) {
        val current = feature(run("feature", "get", "su_compat"), allowUnset = false)
        if (current != value) run("feature", "set", "su_compat", if (value) "1" else "0")
        if (persist) run("feature", "save", "--only", "su_compat")
    }

    override suspend fun clearSuConfig() { run("feature", "save", "--only", "su_compat", "--clear") }
    override suspend fun zeroBudget(value: String) {
        require(value.toULongOrNull() != null)
        run("block-guard", "config", "zero_budget=" + value)
    }

    private fun field(text: String, key: String): String? = text.lineSequence()
        .filter { it.startsWith(key + ":") }.map { it.substringAfter(":").trim() }.singleOrNull()

    private fun feature(text: String, allowUnset: Boolean): Boolean? {
        val value = field(text, "Value")
        if (allowUnset && value == null && text.lineSequence().any { it.trim() == "Not set in config" }) return null
        require(value == "0" || value == "1") { "SU feature value unavailable: " + text }
        return value == "1"
    }
}
