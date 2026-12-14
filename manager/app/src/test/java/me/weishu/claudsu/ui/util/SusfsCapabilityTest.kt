package me.weishu.claudsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runtime observations stay independent from image-install eligibility. */
class SusfsCapabilityTest {

    /** An old/stock running kernel reports unsupported without classifying the new image. */
    @Test
    fun aKernelWithoutSusfsReportsRuntimeUnsupported() {
        val cap = parseSusfsCapability(
            featureStatus = "Feature 'susfs' is not supported by kernel",
            moduleStatus = "unsupported: android15-6.6 not in this build",
        )
        assertEquals(SusfsCapability.State.UNSUPPORTED, cap.state)
        assertFalse(cap.moduleLoaded)
    }

    /** The kernel knows the feature, but no module is in it: a failed load, not "off". */
    @Test
    fun aSupportedKernelWithoutTheModuleReportsInitFailureNotOff() {
        val cap = parseSusfsCapability(
            featureStatus = """
                Feature: susfs (8)
                Description: SUSFS
                Value: 1
                Status: enabled
            """.trimIndent(),
            moduleStatus = "android15-6.6: not loaded\nlegacy: enabled",
        )
        assertEquals(SusfsCapability.State.SUPPORTED_NOT_LOADED, cap.state)
        assertTrue(cap.enabledAtBoot)
        assertFalse(cap.moduleLoaded)
        assertEquals("android15-6.6", cap.kmi)
    }

    /** Both agree: the page can say enabled and loaded. */
    @Test
    fun aHealthyKernelReportsLoadedAndEnabled() {
        val cap = parseSusfsCapability(
            featureStatus = "Feature: susfs (8)\nValue: 1\nStatus: enabled",
            moduleStatus = "android15-6.6: loaded\nlegacy: enabled",
        )
        assertEquals(SusfsCapability.State.SUPPORTED_LOADED, cap.state)
        assertTrue(cap.moduleLoaded)
        assertTrue(cap.enabledAtBoot)
        assertTrue(cap.legacyEnabled)
    }

    /**
     * Supported but not running, with the old toggle on disk: keep both facts.
     * Historical configuration must not be mistaken for a loaded module.
     */
    @Test
    fun aSupportedButDisabledKernelKeepsTheLegacyRecordSeparate() {
        val cap = parseSusfsCapability(
            featureStatus = "Feature: susfs (8)\nValue: 0\nStatus: disabled",
            moduleStatus = "android14-6.1: not loaded\nlegacy: enabled",
        )
        assertEquals(SusfsCapability.State.SUPPORTED_NOT_LOADED, cap.state)
        assertFalse(cap.enabledAtBoot)
        assertTrue(cap.legacyEnabled)
    }

    /**
     * A first install has no boot flag or legacy file. It still has the same
     * runtime support state as an older device with SUSFS currently disabled.
     */
    @Test
    fun aKernelThatNeverEnabledSusfsKeepsSeparateRuntimeFacts() {
        val cap = parseSusfsCapability(
            featureStatus = "Feature: susfs (8)\nValue: 0\nStatus: disabled",
            moduleStatus = "android15-6.6: not loaded\nlegacy: disabled",
        )
        assertEquals(SusfsCapability.State.SUPPORTED_NOT_LOADED, cap.state)
        assertFalse(cap.legacyEnabled)
        assertFalse(cap.enabledAtBoot)
    }

    /** The install screen runs `feature check`, which answers one word and no value. */
    @Test
    fun aForcedKernelReportsTheBootFlagFromTheOneWordAnswer() {
        val cap = parseSusfsCapability(
            featureStatus = "forced",
            moduleStatus = "android15-6.6: loaded",
            featureValue = 1L,
        )
        assertEquals(SusfsCapability.State.SUPPORTED_LOADED, cap.state)
        assertTrue(cap.enabledAtBoot)
        assertFalse(cap.legacyEnabled)
    }

    /**
     * `supported` on its own says the kernel was built with it, not that it ever ran.
     * A legacy record does not turn that into an enabled/loaded current boot.
     */
    @Test
    fun theOneWordAnswersAreReadBothWays() {
        val yes = parseSusfsCapability(
            "supported",
            "android16-6.12: not loaded\nlegacy: enabled",
        )
        assertEquals(SusfsCapability.State.SUPPORTED_NOT_LOADED, yes.state)
        assertFalse(yes.enabledAtBoot)

        val bare = parseSusfsCapability("supported", "android16-6.12: not loaded")
        assertEquals(SusfsCapability.State.SUPPORTED_NOT_LOADED, bare.state)

        val no = parseSusfsCapability("unsupported", "")
        assertEquals(SusfsCapability.State.UNSUPPORTED, no.state)
    }

    /** The legacy line is a fact about this device, so only the exact word counts. */
    @Test
    fun theLegacyLineIsReadOnlyWhenExact() {
        val cases = listOf(
            "legacy: enabled" to true,
            "  legacy: enabled  " to true,
            "legacy: disabled" to false,
            "legacy:enabled" to false,
            "legacy: enabled-ish" to false,
            "legacy: disabled (re-patch)" to false,
        )
        for ((line, expected) in cases) {
            val cap = parseSusfsCapability("supported", "android15-6.6: loaded\n$line")
            assertEquals("line was <$line>", expected, cap.legacyEnabled)
        }
    }

    /** Neither probe answered: do not pretend either way. */
    @Test
    fun silenceStaysUnknownInsteadOfGuessing() {
        val cap = parseSusfsCapability("", "unsupported: no such command")
        assertEquals(SusfsCapability.State.UNKNOWN, cap.state)
    }
}
