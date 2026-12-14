package me.weishu.claudsu.ui

import me.weishu.claudsu.ui.screen.install.InstallMethod
import me.weishu.claudsu.ui.screen.install.susfsInstallTargetKmi
import me.weishu.claudsu.ui.util.LkmSelection
import me.weishu.claudsu.ui.util.SusfsCapability
import me.weishu.claudsu.ui.util.SusfsInstallCapability
import me.weishu.claudsu.ui.util.parseSusfsCapability
import me.weishu.claudsu.ui.util.parseSusfsSupportedKmis
import me.weishu.claudsu.ui.util.resolveSusfsInstallCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SusfsInstallCapabilityTest {
    private val bundled = listOf("android14-6.1", "android15-6.6")

    @Test
    fun firstEnableDoesNotRequireABootFlagOrLegacyFile() {
        val running = parseSusfsCapability("supported", "android15-6.6: not loaded\nlegacy: disabled", 0)
        assertFalse(running.enabledAtBoot)
        assertFalse(running.legacyEnabled)
        val target = resolveSusfsInstallCapability(bundled, "android15-6.6")
        assertEquals(SusfsInstallCapability.State.BUNDLED_SUPPORTED, target.state)
        assertTrue(target.canOfferSwitch)
    }

    @Test
    fun stockOrUnreachableRunningKernelDoesNotVetoANewImage() {
        for (runtime in listOf("unsupported", "unknown", "")) {
            val running = parseSusfsCapability(runtime, "")
            assertFalse(running.enabledAtBoot)
            assertTrue(resolveSusfsInstallCapability(bundled, "android15-6.6").canOfferSwitch)
        }
    }

    @Test
    fun loadedCurrentKernelDoesNotMakeAnUnsupportedTargetSupported() {
        val running = parseSusfsCapability("forced", "android15-6.6: loaded", 1)
        assertEquals(SusfsCapability.State.SUPPORTED_LOADED, running.state)
        val target = resolveSusfsInstallCapability(bundled, "android17-6.18")
        assertEquals(SusfsInstallCapability.State.UNSUPPORTED, target.state)
        assertFalse(target.canOfferSwitch)
    }

    @Test
    fun unknownCapabilityAndKnownMissingAssetsRemainDifferent() {
        val unknown = resolveSusfsInstallCapability(null, "android15-6.6")
        val missing = resolveSusfsInstallCapability(emptyList(), "android15-6.6")
        assertEquals(SusfsInstallCapability.State.UNKNOWN, unknown.state)
        assertEquals(SusfsInstallCapability.State.UNSUPPORTED, missing.state)
        assertFalse(unknown.canOfferSwitch)
        assertFalse(missing.canOfferSwitch)
    }

    @Test
    fun unresolvedImageIsAnOptInRequestNotAClaimOfSupport() {
        val target = resolveSusfsInstallCapability(bundled, null)
        assertEquals(SusfsInstallCapability.State.TARGET_UNRESOLVED, target.state)
        assertTrue(target.canOfferSwitch)
        assertNull(target.targetKmi)
    }

    @Test
    fun customModuleRequiresPreflightRatherThanUsingRuntimeHistory() {
        val target = resolveSusfsInstallCapability(bundled, null, customModule = true)
        assertEquals(SusfsInstallCapability.State.CUSTOM_REQUIRES_CHECK, target.state)
        assertTrue(target.canOfferSwitch)
        assertFalse(resolveSusfsInstallCapability(emptyList(), null, customModule = true).canOfferSwitch)
    }

    @Test
    fun fileDownloadAndInactiveSlotNeverUseTheRunningKmi() {
        val methods = listOf(
            null,
            InstallMethod.SelectFile(summary = null),
            InstallMethod.DownloadFile(summary = null),
            InstallMethod.DirectInstallToInactiveSlot,
        )
        for (method in methods) {
            assertNull(susfsInstallTargetKmi(method, LkmSelection.KmiNone, "android15-6.6"))
        }
        assertEquals("android15-6.6", susfsInstallTargetKmi(InstallMethod.DirectInstall, LkmSelection.KmiNone, "android15-6.6"))
    }

    @Test
    fun explicitKmiSelectionWinsOverTheCurrentKernel() {
        val kmi = susfsInstallTargetKmi(InstallMethod.DirectInstall, LkmSelection.KmiString("android14-6.1"), "android15-6.6")
        assertEquals("android14-6.1", kmi)
        assertTrue(resolveSusfsInstallCapability(bundled, kmi).canOfferSwitch)
    }

    @Test
    fun packagedCapabilityOutputKeepsFailureDistinctFromAnEmptyAssetSet() {
        assertNull(parseSusfsSupportedKmis(1, ""))
        assertNull(parseSusfsSupportedKmis(0, "permission denied"))
        assertEquals(emptyList<String>(), parseSusfsSupportedKmis(0, "\n"))
        assertEquals(listOf("android14-6.1", "android15-6.6"), parseSusfsSupportedKmis(
            0, " android15-6.6 \r\nandroid14-6.1\nandroid15-6.6\n",
        ))
    }

    @Test
    fun blankTargetRemainsUnresolved() {
        assertEquals(SusfsInstallCapability.State.TARGET_UNRESOLVED, resolveSusfsInstallCapability(bundled, "  ").state)
        assertEquals("android15-6.6", resolveSusfsInstallCapability(bundled, " android15-6.6 ").targetKmi)
    }

    @Test
    fun runtimeLoadFailureIsPreservedWithoutLeakingStatusLinesIntoTheReason() {
        val reason = "susfs module did not load (exit 1): missing symbol (target_fn)"
        val running = parseSusfsCapability(
            "forced",
            "android15-6.6: not loaded ($reason)\nboot: enabled\nsource: kernel (forced by the patched image)\nlegacy: disabled",
            1,
        )
        assertEquals(reason, running.failure)
        assertEquals(SusfsCapability.State.SUPPORTED_NOT_LOADED, running.state)
        assertTrue(resolveSusfsInstallCapability(bundled, "android15-6.6").canOfferSwitch)
    }
}
