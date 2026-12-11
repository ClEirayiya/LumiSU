package me.weishu.claudsu.ui.screen.home

import androidx.compose.runtime.Immutable
import me.weishu.claudsu.KernelVersion
import me.weishu.claudsu.ui.util.module.LatestVersionInfo

@Immutable
data class HomeUiState(
    val kernelVersion: KernelVersion,
    val csuVersion: Int?,
    val managerUAPIVersion: Int,
    val kernelUAPIVersion: Int?,
    val lkmMode: Boolean?,
    val isLkmBundled: Boolean,
    val isManager: Boolean,
    val isManagerPrBuild: Boolean,
    val isKernelPrBuild: Boolean,
    val requiresNewKernel: Boolean,
    val requiresNewManager: Boolean,
    val isRootAvailable: Boolean,
    val isSafeMode: Boolean,
    val isLateLoadMode: Boolean,
    val checkUpdateEnabled: Boolean,
    val latestVersionInfo: LatestVersionInfo,
    val currentManagerVersionCode: Long,
    val systemInfo: SystemInfo,
    val embeddedKernelVersionCode: Long? = null,
    val runningKernelSourceHash: String? = null,
    val embeddedKernelSourceHash: String? = null,
    val staleKernel: Boolean = false,
    val isLoading: Boolean = false,
    val environmentError: String? = null,
) {
    val isSELinuxPermissive: Boolean
        get() = systemInfo.selinuxStatus == "Permissive"

    val showGkiWarning: Boolean
        get() = csuVersion != null && lkmMode == false

    val showLkmUpdate: Boolean
        get() = me.weishu.claudsu.ui.workspace.hasNewerBundledKernel(
            isManager = isManager, lkmMode = lkmMode, bundled = isLkmBundled,
            runningVersion = csuVersion?.toLong(), embeddedVersion = embeddedKernelVersionCode,
            lateLoad = isLateLoadMode, uapiMismatch = requiresNewKernel || requiresNewManager,
            runningSourceHash = runningKernelSourceHash, embeddedSourceHash = embeddedKernelSourceHash,
        )

    // Jailbreak mode runs on locked bootloaders, so flashing a boot image would brick the device.
    val canInstallKernelUpdate: Boolean
        get() = lkmMode == true && !isLateLoadMode

    val showCustomLkmBadge: Boolean
        get() = lkmMode == true && !isLkmBundled

    val showRootWarning: Boolean
        get() = csuVersion != null && !isRootAvailable

    val showManagerPrBuildWarning: Boolean
        get() = isManager && isManagerPrBuild

    val showKernelPrBuildWarning: Boolean
        get() = isManager && !isManagerPrBuild && isKernelPrBuild

    val hasUpdate: Boolean
        get() = latestVersionInfo.versionCode > currentManagerVersionCode
}

@Immutable
data class HomeActions(
    val onInstallClick: () -> Unit,
    val onOpenUrl: (String) -> Unit,
)
