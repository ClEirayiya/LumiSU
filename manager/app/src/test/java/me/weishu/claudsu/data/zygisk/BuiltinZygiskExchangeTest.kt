package me.weishu.claudsu.data.zygisk

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.net.SocketTimeoutException
import org.junit.Assert.*
import org.junit.Test

/** In-memory transport only: no Android sockets, native calls, devices or process changes. */
class BuiltinZygiskExchangeTest {
    @Test fun fixedReplyUsesReadFullyAcrossShortReads() {
        val input = ChunkedInputStream(byteArrayOf(0, 1, 1, 0, 1))
        val connection = StubConnection(input)
        val request = BuiltinZygiskProtocol.request(0)
        val result = BuiltinZygiskExchange.exchange(request) { connection }

        assertEquals(BuiltinZygiskResult.Answered(BuiltinZygiskReply(0,
            BuiltinZygiskState(true, false, BuiltinZygiskRuntime.Pending))), result)
        assertArrayEquals(request, connection.sent.toByteArray())
        assertEquals(1500, connection.timeoutMillis)
        assertEquals(5, input.bulkReads)
        assertEquals(listOf("connect", "peer", "timeout", "output", "write", "flush", "input", "close"),
            connection.events)
    }

    @Test fun transportCreationFailureIsAConnectionFailure() {
        val result = BuiltinZygiskExchange.exchange(BuiltinZygiskProtocol.request(0)) {
            throw IOException("open failed")
        }
        assertBlocked(BuiltinZygiskBlocker.ConnectionFailed, result)
    }

    @Test fun connectionErrorsDoNotAssertThatTheDaemonIsAbsent() {
        for (message in listOf("Connection refused", "Permission denied", "Connection timed out")) {
            val connection = StubConnection().apply { connectFailure = IOException(message) }
            assertBlocked(BuiltinZygiskBlocker.ConnectionFailed, exchange(connection))
            assertEquals(listOf("connect", "close"), connection.events)
            assertEquals(0, connection.sent.size())
        }
    }

    @Test fun rejectedPeerNeverReadsOrWritesForAnyConfigurationOperation() {
        for (uid in listOf(1, 2000, 10234)) {
            for (request in listOf(BuiltinZygiskProtocol.request(0),
                BuiltinZygiskProtocol.request(1, true), BuiltinZygiskProtocol.request(2, true))) {
                val connection = StubConnection(uid = uid)
                assertBlocked(BuiltinZygiskBlocker.RejectedPeer,
                    BuiltinZygiskExchange.exchange(request) { connection })
                assertEquals(listOf("connect", "peer", "close"), connection.events)
                assertEquals(0, connection.sent.size())
            }
        }
    }

    @Test fun unreadablePeerCredentialsAreAnIoFailureAndDoNotSendARequest() {
        val connection = StubConnection().apply { peerFailure = IOException("credentials unavailable") }
        assertBlocked(BuiltinZygiskBlocker.CommunicationFailed, exchange(connection))
        assertEquals(listOf("connect", "peer", "close"), connection.events)
        assertEquals(0, connection.sent.size())
    }

    @Test fun timeoutSetupFailureDoesNotSendARequest() {
        val connection = StubConnection().apply { timeoutFailure = IOException("timeout unavailable") }
        assertBlocked(BuiltinZygiskBlocker.CommunicationFailed, exchange(connection))
        assertEquals(listOf("connect", "peer", "timeout", "close"), connection.events)
        assertEquals(0, connection.sent.size())
    }

    @Test fun eofAtEveryFixedHeaderPrefixIsAnIoFailure() {
        val reply = byteArrayOf(0, 1, 1, 0, 1)
        for (length in 0 until reply.size) {
            val connection = StubConnection(ChunkedInputStream(reply.copyOf(length)))
            assertBlocked(BuiltinZygiskBlocker.CommunicationFailed, exchange(connection))
            assertEquals("close", connection.events.last())
        }
    }

    @Test fun readTimeoutAfterConnectIsNotAConnectionOrPeerFailure() {
        val connection = StubConnection(timeoutInput())
        assertBlocked(BuiltinZygiskBlocker.CommunicationFailed, exchange(connection))
        assertEquals("close", connection.events.last())
    }

    @Test fun writeAndFlushFailuresArePostConnectIoFailures() {
        for (failWrite in listOf(true, false)) {
            val connection = StubConnection().apply {
                writeFailure = failWrite
                flushFailure = !failWrite
            }
            assertBlocked(BuiltinZygiskBlocker.CommunicationFailed, exchange(connection))
            assertFalse(connection.events.contains("input"))
            assertEquals("close", connection.events.last())
        }
    }

    @Test fun closeFailureAfterAnAnsweredWriteLeavesTheOutcomeUnconfirmed() {
        val request = BuiltinZygiskProtocol.request(1, true)
        val input = ByteArrayInputStream(byteArrayOf(0, 1, 1, 0, 1))
        val connection = StubConnection(input).apply { closeFailure = IOException("close failed") }

        assertBlocked(BuiltinZygiskBlocker.CommunicationFailed,
            BuiltinZygiskExchange.exchange(request) { connection })
        // The request and reply were transferred; this error does not prove the change failed.
        assertArrayEquals(request, connection.sent.toByteArray())
        assertEquals(0, input.available())
        assertEquals("close", connection.events.last())
    }

    @Test fun malformedAuthenticatedRepliesAreNotRejectedPeers() {
        for (reply in listOf(
            byteArrayOf(0, 2, 1, 0, 1), byteArrayOf(4, 1, 1, 0, 1),
            byteArrayOf(0, 1, 2, 0, 1), byteArrayOf(0, 1, 1, 2, 1),
            byteArrayOf(0, 1, 1, 0, 7), byteArrayOf(0, 1, 1, 0, -1),
        )) {
            assertBlocked(BuiltinZygiskBlocker.InvalidResponse,
                exchange(StubConnection(ByteArrayInputStream(reply))))
        }
    }

    @Test fun validServerErrorCodesRemainAnsweredProtocolReplies() {
        for (code in 1..3) {
            val result = exchange(StubConnection(ByteArrayInputStream(byteArrayOf(code.toByte(), 1, 0, 0, 0))))
            assertEquals(BuiltinZygiskResult.Answered(BuiltinZygiskReply(code,
                BuiltinZygiskState(false, false, BuiltinZygiskRuntime.Off))), result)
        }
    }

    @Test fun bodyQueriesRejectPeersBeforeAnyStreamAccess() {
        for (request in bodyRequests()) {
            val connection = StubConnection(uid = 2000)
            assertNull(BuiltinZygiskExchange.readBody(request) { connection })
            assertEquals(listOf("connect", "peer", "close"), connection.events)
            assertEquals(0, connection.sent.size())
        }
    }

    @Test fun bothBodyOperationsReadFragmentedUtf8Exactly() {
        val expected = "label=\u4e2d\u6587\ud83d\ude00\n"
        val body = expected.toByteArray(Charsets.UTF_8)
        for (request in bodyRequests()) {
            val input = ChunkedInputStream(bodyHeader(body.size) + body)
            val connection = StubConnection(input)
            assertEquals(expected, BuiltinZygiskExchange.readBody(request) { connection })
            assertArrayEquals(request, connection.sent.toByteArray())
            assertEquals(1500, connection.timeoutMillis)
            assertEquals(body.size + BuiltinZygiskProtocol.REPLY_SIZE, input.bulkReads)
            assertEquals("close", connection.events.last())
        }
    }

    @Test fun eofAtEveryBodyHeaderPrefixNeverBecomesAnEmptySuccess() {
        val header = bodyHeader(1)
        for (length in 0 until header.size) {
            assertNull(BuiltinZygiskExchange.readBody(BuiltinZygiskProtocol.detailRequest()) {
                StubConnection(ChunkedInputStream(header.copyOf(length)))
            })
        }
    }

    @Test fun aTruncatedBodyIsUnavailableRatherThanPartialText() {
        val body = "example".toByteArray()
        val connection = StubConnection(ChunkedInputStream(bodyHeader(body.size + 1) + body))
        assertNull(BuiltinZygiskExchange.readBody(BuiltinZygiskProtocol.detailRequest()) { connection })
        assertEquals("close", connection.events.last())
    }

    @Test fun aTimeoutAfterTheBodyHeaderIsUnavailable() {
        val input = SequenceInputStream(ByteArrayInputStream(bodyHeader(1)), timeoutInput())
        val connection = StubConnection(input)
        assertNull(BuiltinZygiskExchange.readBody(BuiltinZygiskProtocol.diagnosticsRequest()) { connection })
        assertEquals("close", connection.events.last())
    }

    @Test fun invalidBodyHeadersAreRejectedWithoutConsumingPayloadBytes() {
        for (header in listOf(
            bodyHeader(0), bodyHeader(BuiltinZygiskProtocol.MAX_DETAIL + 1),
            byteArrayOf(0, 2, 1, 0, 0), byteArrayOf(0, 1, 1, 0, 1),
            byteArrayOf(1, 1, 1, 0, 0), byteArrayOf(2, 1, 0, 0, 0),
        )) {
            val input = ByteArrayInputStream(header + byteArrayOf(0x55))
            assertNull(BuiltinZygiskExchange.readBody(BuiltinZygiskProtocol.detailRequest()) {
                StubConnection(input)
            })
            assertEquals(1, input.available())
        }
    }

    @Test fun theExactBodyLimitIsReadWithoutTruncation() {
        val text = "x".repeat(BuiltinZygiskProtocol.MAX_DETAIL)
        val connection = StubConnection(ChunkedInputStream(bodyHeader(text.length) + text.toByteArray(), 31))
        assertEquals(text, BuiltinZygiskExchange.readBody(BuiltinZygiskProtocol.diagnosticsRequest()) { connection })
    }

    @Test fun malformedUtf8RemainsUnavailable() {
        val connection = StubConnection(ChunkedInputStream(bodyHeader(2) + byteArrayOf(0xc3.toByte(), 0x28)))
        assertNull(BuiltinZygiskExchange.readBody(BuiltinZygiskProtocol.detailRequest()) { connection })
    }

    @Test fun failedBodyConnectionsKeepTheNullableApi() {
        val connection = StubConnection().apply { connectFailure = IOException("connection failed") }
        assertNull(BuiltinZygiskExchange.readBody(BuiltinZygiskProtocol.diagnosticsRequest()) { connection })
        assertEquals(listOf("connect", "close"), connection.events)
    }

    private fun bodyRequests() = listOf(BuiltinZygiskProtocol.detailRequest(), BuiltinZygiskProtocol.diagnosticsRequest())

    private fun bodyHeader(length: Int) = byteArrayOf(0, 1, (length and 0xff).toByte(), (length shr 8).toByte(), 0)

    private fun timeoutInput(): InputStream = object : InputStream() {
        override fun read(): Int = throw SocketTimeoutException("read timed out")
    }

    private fun exchange(connection: StubConnection) =
        BuiltinZygiskExchange.exchange(BuiltinZygiskProtocol.request(0)) { connection }

    private fun assertBlocked(expected: BuiltinZygiskBlocker, actual: BuiltinZygiskResult) {
        assertEquals(BuiltinZygiskResult.Blocked(expected), actual)
    }

    private class ChunkedInputStream(bytes: ByteArray, private val chunkSize: Int = 1) : ByteArrayInputStream(bytes) {
        var bulkReads = 0
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            bulkReads++
            return super.read(buffer, offset, minOf(length, chunkSize))
        }
    }

    private class StubConnection(
        private val incoming: InputStream = ByteArrayInputStream(byteArrayOf(0, 1, 1, 0, 1)),
        private val uid: Int = 0,
    ) : BuiltinZygiskConnection {
        val events = mutableListOf<String>()
        val sent = ByteArrayOutputStream()
        var timeoutMillis = 0
        var connectFailure: IOException? = null
        var peerFailure: IOException? = null
        var timeoutFailure: IOException? = null
        var closeFailure: IOException? = null
        var writeFailure = false
        var flushFailure = false

        override fun connect() {
            events += "connect"
            connectFailure?.let { throw it }
        }

        override val peerUid: Int get() {
            events += "peer"
            peerFailure?.let { throw it }
            return uid
        }

        override fun setReadTimeout(timeoutMillis: Int) {
            events += "timeout"
            timeoutFailure?.let { throw it }
            this.timeoutMillis = timeoutMillis
        }

        override val inputStream: InputStream get() {
            events += "input"
            return incoming
        }

        override val outputStream: OutputStream get() {
            events += "output"
            return object : OutputStream() {
                override fun write(value: Int) = write(byteArrayOf(value.toByte()), 0, 1)
                override fun write(bytes: ByteArray, offset: Int, length: Int) {
                    events += "write"
                    if (writeFailure) throw IOException("write failed")
                    sent.write(bytes, offset, length)
                }
                override fun flush() {
                    events += "flush"
                    if (flushFailure) throw IOException("flush failed")
                }
            }
        }

        override fun close() {
            events += "close"
            closeFailure?.let { throw it }
        }
    }
}
