package me.weishu.claudsu.ui.workspace

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.weishu.claudsu.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlockGuardSettingsTest {
    @Test
    fun acceptsOnlyConfirmedModes() {
        for (mode in listOf("ask", "block", "kill", "off")) {
            assertEquals(mode, parseBlockGuardMode(true, "  mode: $mode\r\n"))
            assertNull(parseBlockGuardMode(false, "mode: $mode"))
        }
    }

    @Test
    fun rejectsMissingMalformedOrAmbiguousReplies() {
        for (text in listOf(
            "", "  ", "no output (exit 0)", "off", "mode:", "mode: terminate", "mode: OFF",
            "mode: off (default)", "error: mode: off", "mode: off\nmode: ask", "mode:\noff",
            "warning\nmode: off", "mode: off\nwarning",
        )) {
            assertNull(text, parseBlockGuardMode(true, text))
        }
    }

    @Test
    fun installReadFailureStaysUnknownAndRetryOnlyReads() = runBlocking {
        val calls = mutableListOf<String>()
        val fail = readBlockGuard(false) { calls += it; error("root unavailable") }
        assertNull(fail.mode)
        assertEquals(R.string.block_guard_read_failed, fail.failure)
        assertEquals("root unavailable", fail.detail)
        val retry = readBlockGuard(false) { calls += it; true to "mode: kill" }
        assertEquals("kill", retry.mode)
        assertNull(retry.failure)
        assertEquals(listOf("mode", "mode"), calls)
    }

    @Test
    fun failedWriteIsReportedEvenWhenReadbackSucceeds() = runBlocking {
        val state = readBlockGuard(false, listOf("mode off")) {
            if (it == "mode") true to "mode: block" else false to "denied"
        }
        assertEquals("block", state.mode)
        assertEquals(R.string.block_guard_write_failed, state.failure)
        assertEquals("denied", state.detail)
    }

    @Test
    fun setterEchoDoesNotOverrideFailedOrDifferentReadback() = runBlocking {
        val missing = readBlockGuard(false, listOf("mode off")) {
            if (it == "mode") true to "no output (exit 0)" else true to "mode: off"
        }
        assertNull(missing.mode)
        assertEquals(R.string.block_guard_read_failed, missing.failure)
        val mismatch = readBlockGuard(false, listOf("mode off")) {
            if (it == "mode") true to "mode: ask" else true to "mode: off"
        }
        assertEquals("ask", mismatch.mode)
        assertEquals(R.string.block_guard_mode_mismatch, mismatch.failure)
    }

    @Test
    fun failedStatusDoesNotEraseConfirmedModeOrInventTunables() = runBlocking {
        for (reply in listOf(false to "pending: 0", true to "", true to "no output (exit 0)")) {
            val result = readBlockGuard(true) { if (it == "mode") true to "mode: kill" else reply }
            assertEquals("kill", result.mode)
            assertEquals("", result.status)
            assertEquals(R.string.block_guard_status_failed, result.failure)
        }
    }

    @Test
    fun pairedSettingsStopAfterFirstFailureAndStillReadBack() = runBlocking {
        val calls = mutableListOf<String>()
        val result = readBlockGuard(true, listOf("config zero_budget=10", "config zero_window=20")) {
            calls += it
            when (it) {
                "mode" -> true to "mode: block"
                "status" -> true to "pending: 0\nsession: 0"
                else -> false to "denied"
            }
        }
        assertEquals(listOf("config zero_budget=10", "mode", "status"), calls)
        assertEquals(R.string.block_guard_write_failed, result.failure)
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNotConvertedToAReadError() {
        runBlocking { readBlockGuard(false) { throw CancellationException() } }
    }
}
