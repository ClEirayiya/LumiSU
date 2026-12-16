package me.weishu.claudsu.data.scriptreview.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** No preferences, backup/export hooks, analytics or log statements may be added here. */
class ScriptAiVault(context: Context) {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, "script-ai-v1.enc"))

    suspend fun load(): ScriptAiConfig? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            try {
                // openRead also recovers a failed atomic write, without accepting an unbounded file.
                val envelope = try {
                    file.openRead().use {
                        ScriptAiJson.readBounded(it, ScriptAiLimits.CONFIG_BYTES + 64, ScriptAiProblem.StorageUnavailable)
                    }
                } catch (_: java.io.FileNotFoundException) {
                    if (file.baseFile.exists()) throw ScriptAiException(ScriptAiProblem.StorageUnavailable)
                    return@synchronized null
                }
                val cleartext = ScriptAiCipher.decrypt(envelope, key(create = false))
                try {
                    ScriptAiConfig.decode(ScriptAiJson.utf8(cleartext, ScriptAiProblem.StorageUnavailable))
                } finally {
                    cleartext.fill(0)
                }
            } catch (_: Exception) {
                throw ScriptAiException(ScriptAiProblem.StorageUnavailable)
            }
        }
    }

    suspend fun save(config: ScriptAiConfig) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            var stream: FileOutputStream? = null
            val cleartext = config.encode().toByteArray(Charsets.UTF_8)
            try {
                val encrypted = ScriptAiCipher.encrypt(cleartext, key(create = true))
                stream = file.startWrite()
                stream.write(encrypted)
                file.finishWrite(stream)
                stream = null
                revision.value += 1
            } catch (_: Exception) {
                stream?.let { runCatching { file.failWrite(it) } }
                throw ScriptAiException(ScriptAiProblem.StorageUnavailable)
            } finally {
                cleartext.fill(0)
            }
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            try {
                file.delete()
                if (file.baseFile.exists()) throw ScriptAiException(ScriptAiProblem.StorageUnavailable)
                val store = keyStore()
                if (store.containsAlias(KEY_ALIAS)) store.deleteEntry(KEY_ALIAS)
                revision.value += 1
            } catch (_: Exception) {
                throw ScriptAiException(ScriptAiProblem.StorageUnavailable)
            }
        }
    }

    private fun key(create: Boolean): SecretKey {
        val store = keyStore()
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) throw ScriptAiException(ScriptAiProblem.StorageUnavailable)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    companion object {
        private const val KEY_ALIAS = "claudsu.script-ai.v1"
        private val lock = Any()
        private val revision = MutableStateFlow(0L)
        val changes = revision.asStateFlow()
    }
}
