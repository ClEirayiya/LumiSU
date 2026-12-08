package me.weishu.claudsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** C2: the three kernel states the switch has to distinguish. */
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
            moduleStatus = "android15-6.6: not loaded",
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
            moduleStatus = "android15-6.6: loaded",
        )
        assertEquals(SusfsCapability.State.SUPPORTED_LOADED, cap.state)
        assertTrue(cap.canOfferSwitch)
        assertTrue(cap.moduleLoaded)
        assertTrue(cap.enabledAtBoot)
    }

    /** A disabled-but-supported kernel is offerable; it is a patching decision. */
    @Test
    fun aSupportedButDisabledKernelStaysOfferable() {
        val cap = parseSusfsCapability(
            featureStatus = "Feature: susfs (8)\nValue: 0\nStatus: disabled",
            moduleStatus = "android14-6.1: not loaded",
        )
        assertEquals(SusfsCapability.State.SUPPORTED_NOT_LOADED, cap.state)
        assertTrue(cap.canOfferSwitch)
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
    }

    /** `supported` on its own is a yes; `unsupported` is a no. */
    @Test
    fun theOneWordAnswersAreReadBothWays() {
        val yes = parseSusfsCapability("supported", "android16-6.12: not loaded")
        assertEquals(SusfsCapability.State.SUPPORTED_NOT_LOADED, yes.state)
        assertTrue(yes.canOfferSwitch)

        val no = parseSusfsCapability("unsupported", "")
        assertEquals(SusfsCapability.State.UNSUPPORTED, no.state)
        assertFalse(no.canOfferSwitch)
    }

    /** Neither probe answered: do not pretend either way. */
    @Test
    fun silenceStaysUnknownInsteadOfGuessing() {
        val cap = parseSusfsCapability("", "unsupported: no such command")
        assertEquals(SusfsCapability.State.UNKNOWN, cap.state)
        assertFalse(cap.canOfferSwitch)
    }
}
