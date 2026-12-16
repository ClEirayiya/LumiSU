package me.weishu.claudsu.data.scriptreview.ai

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Versioned authenticated envelope; production keys are non-exportable AndroidKeyStore keys. */
internal object ScriptAiCipher {
    private val aad = "ClaudSU.ScriptAiConfig.v1".toByteArray(Charsets.UTF_8)
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val HEADER_BYTES = 2

    fun encrypt(cleartext: ByteArray, key: SecretKey): ByteArray {
        if (cleartext.size > ScriptAiLimits.CONFIG_BYTES) throw ScriptAiException(ScriptAiProblem.StorageUnavailable)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // Let AndroidKeyStore choose a fresh randomized nonce for every write.
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad)
        val iv = cipher.iv
        if (iv.size != IV_BYTES) throw ScriptAiException(ScriptAiProblem.StorageUnavailable)
        return byteArrayOf(1, IV_BYTES.toByte()) + iv + cipher.doFinal(cleartext)
    }

    fun decrypt(envelope: ByteArray, key: SecretKey): ByteArray {
        if (envelope.size !in (HEADER_BYTES + IV_BYTES + TAG_BITS / 8)..(ScriptAiLimits.CONFIG_BYTES + 64) ||
            envelope[0] != 1.toByte() || envelope[1] != IV_BYTES.toByte()
        ) throw ScriptAiException(ScriptAiProblem.StorageUnavailable)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val start = HEADER_BYTES + IV_BYTES
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, envelope.copyOfRange(HEADER_BYTES, start)))
        cipher.updateAAD(aad)
        return cipher.doFinal(envelope, start, envelope.size - start)
    }
}
