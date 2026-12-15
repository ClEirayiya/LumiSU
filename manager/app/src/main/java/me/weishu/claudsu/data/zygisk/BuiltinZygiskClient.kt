package me.weishu.claudsu.data.zygisk

import android.net.LocalSocket
import android.net.LocalSocketAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.weishu.claudsu.Natives
import java.io.InputStream
import java.io.OutputStream

/** This client does not launch csud, su, shell commands, or module installation. */
internal class BuiltinZygiskClient {
    suspend fun read() = exchange(BuiltinZygiskProtocol.request(0))
    suspend fun setEnabled(value: Boolean) = exchange(BuiltinZygiskProtocol.request(1, value))
    suspend fun setCompatibility(value: Boolean) = exchange(BuiltinZygiskProtocol.request(2, value))

    /**
     * The runtime status file, which is what the settings screen shows. It is
     * root-owned, so the daemon reads it and sends the bytes; the manager never
     * gets a path it cannot open. Null means "not answered", which the caller
     * renders as an empty detail section rather than as "off".
     */
    suspend fun detail(): String? = readBody(BuiltinZygiskProtocol.detailRequest())

    /**
     * The daemon's own environment report. Separate from [detail] because none of
     * it is written by the engine: the blocking provider module, Magisk presence,
     * kernel version, boot-attempt flags and engine file modes are all computed
     * by the daemon and all live behind root-only paths.
     */
    suspend fun diagnostics(): String? = readBody(BuiltinZygiskProtocol.diagnosticsRequest())

    private suspend fun readBody(request: ByteArray): String? = withContext(Dispatchers.IO) {
        if (localBlocker() != null) return@withContext null
        BuiltinZygiskExchange.readBody(request, ::LocalConnection)
    }

    /**
     * Every local prerequisite is reported by name instead of collapsing into
     * null, so the UI can say which one is actually failing.
     */
    private fun localBlocker(): BuiltinZygiskBlocker? = when {
        !Natives.isManager -> BuiltinZygiskBlocker.NotManager
        Natives.version < MIN_KERNEL -> BuiltinZygiskBlocker.KernelTooOld
        false -> BuiltinZygiskBlocker.LateLoad
        Natives.kernelUAPIVersion != Natives.managerUAPIVersion -> BuiltinZygiskBlocker.UapiMismatch
        else -> null
    }

    private suspend fun exchange(request: ByteArray): BuiltinZygiskResult = withContext(Dispatchers.IO) {
        localBlocker()?.let { return@withContext BuiltinZygiskResult.Blocked(it) }
        BuiltinZygiskExchange.exchange(request, ::LocalConnection)
    }

    private class LocalConnection : BuiltinZygiskConnection {
        private val socket = LocalSocket()

        override fun connect() {
            socket.connect(
                LocalSocketAddress(
                    BuiltinZygiskProtocol.SOCKET,
                    LocalSocketAddress.Namespace.ABSTRACT,
                )
            )
        }

        override val peerUid: Int get() = socket.peerCredentials.uid
        override val inputStream: InputStream get() = socket.inputStream
        override val outputStream: OutputStream get() = socket.outputStream

        override fun setReadTimeout(timeoutMillis: Int) {
            socket.soTimeout = timeoutMillis
        }

        override fun close() = socket.close()
    }

    private companion object {
        /** Manager-side compatibility threshold, independent of the csud minimum. */
        const val MIN_KERNEL = 32740
    }
}
