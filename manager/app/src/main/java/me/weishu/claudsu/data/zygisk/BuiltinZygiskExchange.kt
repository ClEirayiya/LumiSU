package me.weishu.claudsu.data.zygisk

import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Small transport seam for testing protocol reads without Android or a live socket. */
internal interface BuiltinZygiskConnection : Closeable {
    fun connect()
    val peerUid: Int
    val inputStream: InputStream
    val outputStream: OutputStream
    fun setReadTimeout(timeoutMillis: Int)
}

/** Preserves connection stage, peer requirements and complete-frame reads. */
internal object BuiltinZygiskExchange {
    const val READ_TIMEOUT_MILLIS = 1500

    fun exchange(
        request: ByteArray,
        open: () -> BuiltinZygiskConnection,
    ): BuiltinZygiskResult = withConnection<BuiltinZygiskResult>(
        open,
        { BuiltinZygiskResult.Blocked(it) },
    ) { connection ->
        connection.outputStream.run {
            write(request)
            flush()
        }
        val reply = ByteArray(BuiltinZygiskProtocol.REPLY_SIZE)
        DataInputStream(connection.inputStream).readFully(reply)
        val decoded = BuiltinZygiskProtocol.decode(reply)
        if (decoded == null) {
            BuiltinZygiskResult.Blocked(BuiltinZygiskBlocker.InvalidResponse)
        } else {
            BuiltinZygiskResult.Answered(decoded)
        }
    }

    /** Body queries keep their nullable API: a failed query is not an empty success. */
    fun readBody(
        request: ByteArray,
        open: () -> BuiltinZygiskConnection,
    ): String? = withConnection<String?>(open, { null }) { connection ->
        connection.outputStream.run {
            write(request)
            flush()
        }
        val input = DataInputStream(connection.inputStream)
        val header = ByteArray(BuiltinZygiskProtocol.REPLY_SIZE)
        input.readFully(header)
        val length = BuiltinZygiskProtocol.detailLength(header)
        if (length == 0) return@withConnection null
        val body = ByteArray(length)
        input.readFully(body)
        BuiltinZygiskProtocol.decodeDetail(header, body)
    }

    private inline fun <T> withConnection(
        open: () -> BuiltinZygiskConnection,
        failed: (BuiltinZygiskBlocker) -> T,
        exchange: (BuiltinZygiskConnection) -> T,
    ): T {
        var connected = false
        return try {
            open().use { connection ->
                connection.connect()
                connected = true
                // Check the peer before acquiring streams or writing any request bytes.
                if (connection.peerUid != 0) {
                    failed(BuiltinZygiskBlocker.RejectedPeer)
                } else {
                    connection.setReadTimeout(READ_TIMEOUT_MILLIS)
                    exchange(connection)
                }
            }
        } catch (_: IOException) {
            failed(if (connected) {
                BuiltinZygiskBlocker.CommunicationFailed
            } else {
                BuiltinZygiskBlocker.ConnectionFailed
            })
        }
    }
}
