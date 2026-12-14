package me.weishu.claudsu.ui

import me.weishu.claudsu.BuildConfig
import me.weishu.claudsu.KernelVersion
import me.weishu.claudsu.ui.screen.home.HomeUiState
import me.weishu.claudsu.ui.screen.home.SystemInfo
import me.weishu.claudsu.ui.util.module.LatestVersionInfo
import me.weishu.claudsu.ui.workspace.hasNewerBundledKernel
import me.weishu.claudsu.ui.workspace.WorkspaceDestination
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

class KernelPayloadUpdateTest {
    private fun state(manager: Long = 32735L, running: Int? = 32733, payload: Long? = 32733L) = HomeUiState(
        kernelVersion = KernelVersion(6, 6, 118), csuVersion = running,
        managerUAPIVersion = 6, kernelUAPIVersion = 6, lkmMode = true, isLkmBundled = true,
        isManager = true, isManagerPrBuild = false, isKernelPrBuild = false,
        requiresNewKernel = false, requiresNewManager = false, isRootAvailable = true,
        isSafeMode = false, isLateLoadMode = false, checkUpdateEnabled = false,
        latestVersionInfo = LatestVersionInfo(), currentManagerVersionCode = manager,
        embeddedKernelVersionCode = payload,
        systemInfo = SystemInfo("kernel", "manager", "device", "fingerprint", "Enforcing", 2),
    )
    @Test fun managerOnlyReleaseNeverRequestsTheSameKernelAgain() { assertFalse(state(manager = 32734).showLkmUpdate) }
    @Test fun workspaceReleaseDoesNotRequestTheSameKernelAgain() { assertFalse(state().showLkmUpdate) }
    @Test fun laterManagerVersionsAreIndependent() { assertFalse(state(manager = 99999).showLkmUpdate) }
    @Test fun genuinelyNewerPayloadIsOffered() { assertTrue(state(running = 32732).showLkmUpdate) }
    @Test fun newerRunningKernelIsNotDowngraded() { assertFalse(state(running = 40000).showLkmUpdate) }
    @Test fun unknownPayloadDoesNotMakeAnInstallClaim() { assertFalse(state(payload = null).showLkmUpdate) }
    @Test fun unknownRunningKernelIsNotAFalseUpdate() { assertFalse(state(running = null).showLkmUpdate) }
    @Test fun zeroVersionsAreUnavailable() { assertFalse(state(running = 0).showLkmUpdate); assertFalse(state(payload = 0).showLkmUpdate) }
    @Test fun customModulesDoNotOfferBundledUpdates() { assertFalse(state(running = 32732).copy(isLkmBundled = false).showLkmUpdate) }
    @Test fun gkiModeDoesNotOfferLkmInstall() { assertFalse(state(running = 32732).copy(lkmMode = false).showLkmUpdate) }
    @Test fun noManagerIsNotAnUpdate() { assertFalse(state(running = 32732).copy(isManager = false).showLkmUpdate) }
    @Test fun lateLoadMustNeverOfferPartitionUpdate() { assertFalse(state(running = 32732).copy(isLateLoadMode = true).showLkmUpdate) }
    @Test fun kernelUapiWarningIsNotHiddenOrDuplicated() {
        val s = state(running = 32732).copy(requiresNewKernel = true)
        assertTrue(s.requiresNewKernel); assertFalse(s.showLkmUpdate)
    }
    @Test fun managerUapiWarningIsNotHiddenOrDuplicated() {
        val s = state(running = 32732).copy(requiresNewManager = true)
        assertTrue(s.requiresNewManager); assertFalse(s.showLkmUpdate)
    }
    @Test fun generatedPayloadMatchesTheActualPinnedBootRelease() {
        val metadata = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .map { File(it, "claudsu-build.json") }.first { it.isFile }
        val pinned = Json.parseToJsonElement(metadata.readText()).jsonObject
            .getValue("kernel_version_code").jsonPrimitive.long
        assertEquals(pinned, BuildConfig.EMBEDDED_KERNEL_VERSION_CODE)
    }
    @Test fun negativeVersionsAreUnavailable() { assertFalse(state(running = -1).showLkmUpdate); assertFalse(state(payload = -1).showLkmUpdate) }
    @Test fun destinationStateRecoversToOverview() {
        assertEquals(WorkspaceDestination.Overview, WorkspaceDestination.fromIndex(-1))
        assertEquals(WorkspaceDestination.Overview, WorkspaceDestination.fromIndex(100))
    }
    @Test fun destinationOrderIsStableAndUnique() {
        assertEquals(4, WorkspaceDestination.entries.size)
        assertEquals(4, WorkspaceDestination.entries.map { it.indexLabel }.toSet().size)
        assertEquals(WorkspaceDestination.Modules, WorkspaceDestination.fromIndex(2))
    }
}