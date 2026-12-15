package me.weishu.claudsu.ui

import me.weishu.claudsu.data.zygisk.BuiltinZygiskProtocol
import org.junit.Assert.*
import org.junit.Test

/** Read-only framing: invalid reports must not become an empty successful state. */
class ZygiskDetailProtocolTest {
    private fun header(size: Int, status: Int = 0, version: Int = 1, reserved: Int = 0) =
        byteArrayOf(status.toByte(), version.toByte(), (size and 255).toByte(),
            ((size ushr 8) and 255).toByte(), reserved.toByte())

    @Test fun acceptsCompleteUtf8Report() {
        val text = "daemon_64_error=连接被拒绝 (13)" + '\n'
        val body = text.encodeToByteArray()
        assertEquals(body.size, BuiltinZygiskProtocol.detailLength(header(body.size)))
        assertEquals(text, BuiltinZygiskProtocol.decodeDetail(header(body.size), body))
    }

    @Test fun rejectsMissingOrIncompleteHeader() {
        for (size in 0..4) {
            assertEquals(0, BuiltinZygiskProtocol.detailLength(ByteArray(size)))
            assertNull(BuiltinZygiskProtocol.decodeDetail(ByteArray(size), byteArrayOf(65)))
        }
    }

    @Test fun rejectsErrorStatusVersionAndReservedFields() {
        for (invalid in listOf(header(1, status = 2), header(1, version = 2),
            header(1, reserved = 1), header(1, status = 255))) {
            assertEquals(0, BuiltinZygiskProtocol.detailLength(invalid))
            assertNull(BuiltinZygiskProtocol.decodeDetail(invalid, byteArrayOf(65)))
        }
    }

    @Test fun acceptsLimitButRejectsLargerOrEmptyFrames() {
        val limit = BuiltinZygiskProtocol.MAX_DETAIL
        val body = ByteArray(limit) { 65 }
        assertEquals(limit, BuiltinZygiskProtocol.detailLength(header(limit)))
        assertEquals(limit, BuiltinZygiskProtocol.decodeDetail(header(limit), body)?.length)
        assertEquals(0, BuiltinZygiskProtocol.detailLength(header(limit + 1)))
        assertNull(BuiltinZygiskProtocol.decodeDetail(header(limit + 1), body))
        assertNull(BuiltinZygiskProtocol.decodeDetail(header(0), byteArrayOf()))
    }

    @Test fun rejectsLengthMismatchInsteadOfUsingPartialContent() {
        assertNull(BuiltinZygiskProtocol.decodeDetail(header(2), byteArrayOf(65)))
        assertNull(BuiltinZygiskProtocol.decodeDetail(header(1), byteArrayOf(65, 66)))
    }

    @Test fun rejectsMalformedUtf8InsteadOfReplacementCharacters() {
        val broken = byteArrayOf(0xc3.toByte(), 0x28)
        assertNull(BuiltinZygiskProtocol.decodeDetail(header(broken.size), broken))
    }
}
