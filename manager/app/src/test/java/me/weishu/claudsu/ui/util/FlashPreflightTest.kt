package me.weishu.claudsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlashPreflightTest {
    private val gki13 = "5.10.198-android13-8-00003-g1234abcd-ab123"
    private val slotB = BootTargetLayout("_b", "init_boot", listOf("boot", "init_boot"))
    private fun observed(target: FlashTarget) = flashPreflight(target.copy(layout = slotB, expectedSlot = "_b"))

    @Test
    fun selectedImagesAreFreshPrivateCopies() {
        val dir = java.nio.file.Files.createTempDirectory("install-inputs").toFile()
        try {
            val first = stageInstallInput(dir, ".img") { byteArrayOf(1, 2).inputStream() }
            val second = stageInstallInput(dir, ".img") { byteArrayOf(3).inputStream() }
            assertFalse(first == second)
            org.junit.Assert.assertArrayEquals(byteArrayOf(1, 2), first.readBytes())
            org.junit.Assert.assertArrayEquals(byteArrayOf(3), second.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun missingEmptyAndInterruptedInputsLeaveNoImage() {
        val dir = java.nio.file.Files.createTempDirectory("install-reject").toFile()
        try {
            fun rejected(open: () -> java.io.InputStream?) {
                val failure = runCatching { stageInstallInput(dir, ".img", open) }.exceptionOrNull()
                assertTrue("expected an input I/O failure, got $failure", failure is java.io.IOException)
                assertEquals(0, requireNotNull(dir.listFiles()).size)
            }
            rejected { null }
            rejected { byteArrayOf().inputStream() }
            var closed = false
            rejected {
                object : java.io.InputStream() {
                    private var first = true
                    override fun read(): Int {
                        if (!first) throw java.io.IOException("provider disconnected")
                        first = false
                        return 42
                    }
                    override fun close() { closed = true }
                }
            }
            assertTrue("partially read provider stream must be closed", closed)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun sameReleaseDifferentSlotLayouts() {
        val a = BootTargetLayout("_a", "boot", listOf("boot"))
        val t = FlashTarget("boot", gki13, EMBEDDED_KMIS, layout = a, expectedSlot = "_a")
        assertTrue(flashPreflight(t).allowed)
        assertEquals(PreflightBlocker.PARTITION, flashPreflight(t.copy(partition = "init_boot")).blocker)
        assertTrue(flashPreflight(t.copy(partition = "init_boot", layout = slotB, expectedSlot = "_b")).allowed)
        assertFalse(flashPreflight(t.copy(layout = slotB)).allowed)
        assertFalse(flashPreflight(t.copy(layout = null)).allowed)
    }

    @Test
    fun layoutParserRejectsAmbiguousMissingAndFailedObservations() {
        val lines = listOf("slot:_b", "default:init_boot", "partition:boot", "partition:init_boot")
        assertEquals(slotB, parseBootTargetLayout(0, lines, true))
        assertEquals(null, parseBootTargetLayout(1, lines, true))
        assertEquals(null, parseBootTargetLayout(0, lines + "slot:_a", true))
        assertEquals(null, parseBootTargetLayout(0, lines + "partition:boot", true))
        assertEquals(null, parseBootTargetLayout(0, lines - "partition:init_boot", false))
        assertEquals(null, parseBootTargetLayout(0, listOf("slot:single") + lines.drop(1), true))
        assertEquals(null, parseBootTargetLayout(0, lines + "unexpected", false))
        assertTrue(flashPreflight(FlashTarget("boot", "unknown-active-kernel", emptyList(),
            layout = slotB, expectedSlot = "_b", checkRunningKmi = false)).allowed)
    }

    @Test
    fun anUnknownReleaseIsUnparsedRatherThanOptimistic() {
        val result = observed(FlashTarget("init_boot", "6.1.75-custom", EMBEDDED_KMIS))
        assertEquals(PreflightBlocker.KMI_UNPARSED, result.blocker)
        assertFalse(result.allowed)
    }

    @Test
    fun aMissingModuleStopsTheFlash() {
        val result = observed(FlashTarget("init_boot", gki13, EMBEDDED_KMIS - "android13-5.10"))
        assertEquals(PreflightBlocker.KMI_MISSING, result.blocker)
    }

    @Test
    fun theKmiComesFromTheReleaseNotFromALiteralSubstring() {
        assertEquals("android13-5.10", kmiFromRelease("5.10.198-android13-8-00003-g1234abcd"))
        assertEquals("android12-5.10", kmiFromRelease("5.10.101-android12-9-00001-gdeadbeef"))
        assertEquals("android15-6.6", kmiFromRelease("6.6.30-android15-8-00001"))
    }

    @Test
    fun aKernelWithoutTheSecurityHooksIsNamedNotBlamedOnRoot() {
        val symbols = setOf("csu_security_guard_module")
        val result = observed(FlashTarget("init_boot", gki13, EMBEDDED_KMIS, symbols, needsSecurityHooks = true))
        assertEquals(PreflightBlocker.SYMBOLS, result.blocker)
        assertTrue(result.detail.contains("csu_security_guard_reboot"))
        println("GATE|symbols|${result.blocker}|${result.detail}")
    }

    @Test
    fun bothHooksPresentLetsTheFlashThrough() {
        val symbols = setOf("csu_security_guard_module", "csu_security_guard_reboot")
        assertTrue(observed(FlashTarget("init_boot", gki13, EMBEDDED_KMIS, symbols, needsSecurityHooks = true)).allowed)
    }

    @Test
    fun anEmptyKallsymsDoesNotBlockOnAGuess() {
        assertTrue(observed(FlashTarget("init_boot", gki13, EMBEDDED_KMIS, emptySet(), needsSecurityHooks = true)).allowed)
    }
}
