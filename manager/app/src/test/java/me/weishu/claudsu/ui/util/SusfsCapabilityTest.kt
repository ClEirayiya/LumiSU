package me.weishu.claudsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** C2: the kernel states the switch has to distinguish, and who may turn SUSFS on. */
class SusfsCapabilityTest {

    /** A kernel built without SUSFS: the switch must not be offered at all. */
    @Test
    fun aKernelWithoutSusfsCannotOfferTheSwitch() {
        val cap = parseSusfsCapability(
            featureStatus = "Feature 'susfs' is not supported by kernel",
            moduleStatus = "unsupported: android15-6.6 not in this build",
        )
        assertEquals(SusfsCapability.State.UNSUPPORTED, cap.state)
        assertFalse(cap.canOfferSwitch)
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
        assertTrue(cap.canOfferSwitch)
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
        assertTrue(cap.canOfferSwitch)
        assertTrue(cap.moduleLoaded)
        assertTrue(cap.enabledAtBoot)
        assertTrue(cap.legacyEnabled)
    }

    /**
     * Supported but not running, with the old toggle on disk: the one shape that may
     * be turned back on from the manager, because the device already ran SUSFS once.
     */
    @Test
    fun aSupportedButDisabledKernelIsOfferableOnTheLegacyRecord() {
        val cap = parseSusfsCapability(
            featureStatus = "Feature: susfs (8)\nValue: 0\nStatus: disabled",
            moduleStatus = "android14-6.1: not loaded\nlegacy: enabled",
        )
        assertEquals(SusfsCapability.State.SUPPORTED_NOT_LOADED, cap.state)
        assertTrue(cap.canOfferSwitch)
        assertFalse(cap.enabledAtBoot)
        assertTrue(cap.legacyEnabled)
    }

    /**
     * The case this gate exists for: a kernel that was built with SUSFS on a device
     * that never turned it on. Support is not permission - the switch stays locked.
     */
    @Test
    fun aKernelThatNeverEnabledSusfsKeepsTheSwitchLocked() {
        val cap = parseSusfsCapability(
            featureStatus = "Feature: susfs (8)\nValue: 0\nStatus: disabled",
            moduleStatus = "android15-6.6: not loaded\nlegacy: disabled",
        )
        assertEquals(SusfsCapability.State.SUPPORTED_NOT_LOADED, cap.state)
        assertFalse(cap.canOfferSwitch)
        assertFalse(cap.legacyEnabled)
        assertFalse(cap.enabledAtBoot)
    }

    /** The install screen runs `feature check`, which answers one word and no value. */
    @Test
    fun aForcedKernelOffersTheSwitchFromTheOneWordAnswer() {
        val cap = parseSusfsCapability(
            featureStatus = "forced",
            moduleStatus = "android15-6.6: loaded",
            featureValue = 1L,
        )
        assertEquals(SusfsCapability.State.SUPPORTED_LOADED, cap.state)
        assertTrue(cap.canOfferSwitch)
        assertTrue(cap.enabledAtBoot)
        assertFalse(cap.legacyEnabled)
    }

    /**
     * `supported` on its own says the kernel was built with it, not that it ever ran.
     * Only the legacy line turns that into an offer; `unsupported` is a no either way.
     */
    @Test
    fun theOneWordAnswersAreReadBothWays() {
        val yes = parseSusfsCapability(
            "supported",
            "android16-6.12: not loaded\nlegacy: enabled",
        )
        assertEquals(SusfsCapability.State.SUPPORTED_NOT_LOADED, yes.state)
        assertTrue(yes.canOfferSwitch)
        assertFalse(yes.enabledAtBoot)

        val bare = parseSusfsCapability("supported", "android16-6.12: not loaded")
        assertEquals(SusfsCapability.State.SUPPORTED_NOT_LOADED, bare.state)
        assertFalse(bare.canOfferSwitch)

        val no = parseSusfsCapability("unsupported", "")
        assertEquals(SusfsCapability.State.UNSUPPORTED, no.state)
        assertFalse(no.canOfferSwitch)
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
        assertFalse(cap.canOfferSwitch)
    }
}
