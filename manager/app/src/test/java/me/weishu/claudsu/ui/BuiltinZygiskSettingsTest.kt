package me.weishu.claudsu.ui

import me.weishu.claudsu.data.zygisk.BuiltinZygiskProtocol
import me.weishu.claudsu.data.zygisk.BuiltinZygiskRuntime
import org.junit.Assert.*
import org.junit.Test

class BuiltinZygiskSettingsTest {
    @Test fun configIsHiddenWhenDisabledEvenIfLoaderStillRunning() {
        val state = BuiltinZygiskProtocol.decode(byteArrayOf(0, 1, 0, 0, 3))!!.state
        assertFalse(state.showsConfiguration)
        assertEquals(BuiltinZygiskRuntime.LoaderReported, state.runtime)
    }

    @Test fun configAppearsAfterAcknowledgedEnableWhilePendingRestart() {
        val state = BuiltinZygiskProtocol.decode(byteArrayOf(0, 1, 1, 0, 1))!!.state
        assertTrue(state.showsConfiguration)
        assertEquals(BuiltinZygiskRuntime.Pending, state.runtime)
    }

    @Test fun configRetainsTheSavedCompatibilitySetting() {
        assertTrue(BuiltinZygiskProtocol.decode(byteArrayOf(0, 1, 1, 1, 2))!!.state.compatibilityMode)
    }

    @Test fun malformedOrUnversionedStateNeverEnablesUi() {
        for (bad in listOf(byteArrayOf(0, 1, 1), byteArrayOf(0, 2, 1, 0, 1),
            byteArrayOf(0, 1, 2, 0, 1), byteArrayOf(0, 1, 1, 0, 7), byteArrayOf(4, 1, 1, 0, 1))) {
            assertNull(BuiltinZygiskProtocol.decode(bad))
        }
    }

    @Test fun conflictAndSafeModePreventEnabling() {
        for (runtime in listOf(4, 5)) {
            assertFalse(BuiltinZygiskProtocol.decode(byteArrayOf(0, 1, 0, 0, runtime.toByte()))!!.state.canEnable)
        }
    }

    @Test fun serverErrorIsPreservedWithoutOptimisticState() {
        val response = BuiltinZygiskProtocol.decode(byteArrayOf(2, 1, 0, 0, 4))!!
        assertEquals(2, response.code)
        assertFalse(response.state.showsConfiguration)
    }

    @Test fun requestMatchesTheFixedRustContract() {
        assertArrayEquals(byteArrayOf(1, 0, 0, 0), BuiltinZygiskProtocol.request(0))
        assertArrayEquals(byteArrayOf(1, 1, 1, 0), BuiltinZygiskProtocol.request(1, true))
        assertArrayEquals(byteArrayOf(1, 2, 0, 0), BuiltinZygiskProtocol.request(2, false))
    }

    @Test fun detailAndDiagnosticsHaveTheirOwnOperations() {
        // 3 was once reserved; it now carries the runtime-detail reply and 4 the diagnostics
        // report, so the guard has to stay above the highest operation in use.
        assertArrayEquals(byteArrayOf(1, 3, 0, 0), BuiltinZygiskProtocol.detailRequest())
        assertArrayEquals(byteArrayOf(1, 4, 0, 0), BuiltinZygiskProtocol.diagnosticsRequest())
    }

    @Test fun outOfRangeOperationHasNoRequest() {
        for (operation in listOf(-1, 5, 255)) {
            assertThrows(IllegalArgumentException::class.java) { BuiltinZygiskProtocol.request(operation) }
        }
    }
}