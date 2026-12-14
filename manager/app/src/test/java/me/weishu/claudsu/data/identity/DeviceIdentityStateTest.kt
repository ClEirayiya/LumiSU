package me.weishu.claudsu.data.identity

import me.weishu.claudsu.ui.screen.deviceidentity.*
import org.junit.Assert.*
import org.junit.Test

class DeviceIdentityStateTest {
    private val status = DeviceIdentityProtocol.parseStatus(identityJson())
    @Test fun saveRequiresKnownIdleValidAndApplicableState() {
        val state = DeviceIdentityUiState(draft = status.config, status = status, busy = false)
        assertTrue(state.canSave)
        assertFalse(state.copy(busy = true).canSave)
        assertFalse(state.copy(status = null).canSave)
        assertFalse(state.copy(draft = DeviceIdentityConfig()).canSave)
        assertFalse(state.copy(draft = DeviceIdentityConfig(fingerprint = "bad")).canSave)
        assertFalse(state.copy(draft = DeviceIdentityConfig(model = "ok", cpuinfoEnabled = true)).canSave)
        assertTrue(state.copy(draft = DeviceIdentityConfig(fingerprint = "bad")).canRestore)
    }
    @Test fun globalReadbackVerdictOverridesLegacyFlags() {
        val legacyApplied = status.copy(propertiesActive = true, propertiesFullyApplied = true)
        assertEquals(DeviceIdentityNotice.RuntimeNotConfirmed,
            mutationNotice(false, status.config, legacyApplied.copy(fullyApplied = false)))
        assertEquals(DeviceIdentityNotice.SavedAndReadBack,
            mutationNotice(false, status.config, status.copy(fullyApplied = true)))
        assertEquals(DeviceIdentityNotice.RuntimeNotConfirmed,
            mutationNotice(false, status.config, legacyApplied.copy(fullyApplied = true, propertiesResidual = true)))
        val cpuOnly = DeviceIdentityConfig(cpuHardware = "Hardware", cpuinfoEnabled = true)
        assertEquals(DeviceIdentityNotice.RuntimeNotConfirmed,
            mutationNotice(false, cpuOnly, status.copy(config = cpuOnly, cpuinfoActive = true, cpuinfoFullyApplied = false)))
    }

    @Test fun eachResidualStateKeepsRestoreAvailableAndPreventsSuccess() {
        val cleared = status.copy(configured = false, enabled = false, propertiesActive = false, cpuinfoActive = false,
            propertiesResidual = false, cpuinfoMounted = false, cpuinfoHidden = false,
            cpuinfoRecoveryPending = false, cpuinfoResidual = false, fullyApplied = false)
        assertFalse(DeviceIdentityUiState(status = cleared, busy = false).canRestore)
        assertEquals(DeviceIdentityNotice.RestoredAndReadBack, mutationNotice(true, status.config, cleared))
        val residuals = listOf(cleared.copy(propertiesResidual = true), cleared.copy(cpuinfoMounted = true),
            cleared.copy(cpuinfoHidden = true), cleared.copy(cpuinfoRecoveryPending = true),
            cleared.copy(cpuinfoResidual = true))
        for (residual in residuals) {
            assertTrue(DeviceIdentityUiState(status = residual, busy = false).canRestore)
            assertEquals(DeviceIdentityNotice.RuntimeNotConfirmed, mutationNotice(true, status.config, residual))
            assertEquals(DeviceIdentityNotice.RuntimeNotConfirmed,
                mutationNotice(false, status.config, residual.copy(configured = true, enabled = true, fullyApplied = true)))
        }
    }

    @Test fun whitespaceDraftDisablesSaveButNotRestore() {
        val state = DeviceIdentityUiState(draft = DeviceIdentityConfig(model = " model "), status = status, busy = false)
        assertFalse(state.canSave)
        assertTrue(state.canRestore)
    }

    @Test fun exitSuccessCannotBecomeAppliedWithoutRuntimeConfirmation() {
        assertEquals(DeviceIdentityNotice.RuntimeNotConfirmed, mutationNotice(false, status.config, status))
        assertEquals(DeviceIdentityNotice.RuntimeNotConfirmed,
            mutationNotice(false, status.config, status.copy(propertiesActive = true)))
        assertEquals(DeviceIdentityNotice.RuntimeNotConfirmed,
            mutationNotice(false, status.config, status.copy(propertiesActive = true, propertiesFullyApplied = false)))
        assertEquals(DeviceIdentityNotice.RuntimeNotConfirmed,
            mutationNotice(false, status.config, status.copy(propertiesActive = true, propertiesFullyApplied = true, cpuinfoActive = true)))
        assertEquals(DeviceIdentityNotice.SavedAndReadBack,
            mutationNotice(false, status.config, status.copy(propertiesActive = true, propertiesFullyApplied = true)))
        assertEquals(DeviceIdentityNotice.RuntimeNotConfirmed,
            mutationNotice(false, status.config, status.copy(propertiesActive = true, lastError = "failed")))
        assertEquals(DeviceIdentityNotice.RestoredAndReadBack,
            mutationNotice(true, status.config, status.copy(enabled = false)))
        assertEquals(DeviceIdentityNotice.RuntimeNotConfirmed,
            mutationNotice(true, status.config, status.copy(enabled = false, cpuinfoActive = true)))
    }
}
