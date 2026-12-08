package me.weishu.claudsu.data.zygisk

import android.net.LocalSocket
import android.net.LocalSocketAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.weishu.claudsu.Natives
import java.io.DataInputStream
import java.io.IOException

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
        try {
            LocalSocket().use { socket ->
                try {
                    socket.connect(
                        LocalSocketAddress(
                            BuiltinZygiskProtocol.SOCKET,
                            LocalSocketAddress.Namespace.ABSTRACT,
                        )
                    )
                } catch (_: IOException) {
                    return@withContext null
                }
                if (socket.peerCredentials.uid != 0) return@withContext null
                socket.soTimeout = 1500
                socket.outputStream.write(request)
                socket.outputStream.flush()
                val input = DataInputStream(socket.inputStream)
                val header = ByteArray(BuiltinZygiskProtocol.REPLY_SIZE)
                input.readFully(header)
                if (header[0].toInt() != BuiltinZygiskProtocol.STATUS_OK) return@withContext null
                val length = BuiltinZygiskProtocol.detailLength(header)
                if (length <= 0) return@withContext null
                val body = ByteArray(length)
                input.readFully(body)
                body.toString(Charsets.UTF_8)
            }
        } catch (_: IOException) {
            null
        }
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
        try {
            LocalSocket().use { socket ->
                try {
                    socket.connect(
                        LocalSocketAddress(
                            BuiltinZygiskProtocol.SOCKET,
                            LocalSocketAddress.Namespace.ABSTRACT,
                        )
                    )
                } catch (_: IOException) {
                    // Nothing bound: userspace is absent or still booting. This is
                    // distinguishable from a rejected peer, and it is the case the
                    // missing /data/adb/csud used to produce.
                    return@withContext BuiltinZygiskResult.Blocked(BuiltinZygiskBlocker.NoService)
                }
                // SO_PEERCRED is checked on both ends. A fake listener can't set state.
                if (socket.peerCredentials.uid != 0) {
                    return@withContext BuiltinZygiskResult.Blocked(BuiltinZygiskBlocker.RejectedPeer)
                }
                socket.soTimeout = 1500
                socket.outputStream.write(request)
                socket.outputStream.flush()
                val reply = ByteArray(BuiltinZygiskProtocol.REPLY_SIZE)
                DataInputStream(socket.inputStream).readFully(reply)
                val decoded = BuiltinZygiskProtocol.decode(reply)
                    ?: return@withContext BuiltinZygiskResult.Blocked(BuiltinZygiskBlocker.RejectedPeer)
                BuiltinZygiskResult.Answered(decoded)
            }
        } catch (_: IOException) {
            BuiltinZygiskResult.Blocked(BuiltinZygiskBlocker.NoService)
        }
    }

    private companion object {
        /** First kernel version with the built-in engine (`MIN_KERNEL` in csud). */
        const val MIN_KERNEL = 32740
    }
}