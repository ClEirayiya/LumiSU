package me.weishu.claudsu.ui.viewmodel

import android.os.Build
import android.os.SystemClock
import android.system.Os
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.weishu.claudsu.BuildConfig
import me.weishu.claudsu.KernelVersion
import me.weishu.claudsu.ui.theme.RefreshWindow
import me.weishu.claudsu.Natives
import me.weishu.claudsu.data.repository.SettingsRepository
import me.weishu.claudsu.data.repository.SettingsRepositoryImpl
import me.weishu.claudsu.getKernelVersion
import me.weishu.claudsu.csuApp
import me.weishu.claudsu.ui.screen.home.HomeUiState
import me.weishu.claudsu.ui.screen.home.SystemInfo
import me.weishu.claudsu.ui.screen.home.getManagerVersion
import me.weishu.claudsu.ui.util.checkNewVersion
import me.weishu.claudsu.ui.util.ensureUserspaceInstalled
import me.weishu.claudsu.ui.util.getSELinuxStatusRaw
import me.weishu.claudsu.ui.util.readKernelInfo
import me.weishu.claudsu.ui.util.module.LatestVersionInfo
import me.weishu.claudsu.ui.util.resolveDeviceName
import me.weishu.claudsu.ui.util.rootAvailable

class HomeViewModel(
    private val settingsRepo: SettingsRepository = SettingsRepositoryImpl()
) : ViewModel() {

    private val refreshWindow = RefreshWindow()
    private var refreshJob: Job? = null
    private val _uiState = MutableStateFlow(initialState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init { refresh() }

    fun refresh(force: Boolean = false) {
        if (refreshJob?.isActive == true || !refreshWindow.acquire(SystemClock.elapsedRealtime(), force)) return
        refreshJob = viewModelScope.launch {
            try {
                val base = withContext(Dispatchers.IO) { buildState() }
                _uiState.value = base
                if (base.checkUpdateEnabled) {
                    val latest = withContext(Dispatchers.IO) { checkNewVersion() }
                    _uiState.update { it.copy(latestVersionInfo = latest) }
                }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                _uiState.update { it.copy(isLoading = false, environmentError = error.localizedMessage) }
            }
        }
    }

    private fun initialState() = HomeUiState(
        kernelVersion = KernelVersion(-1, -1, -1), csuVersion = null,
        managerUAPIVersion = 0, kernelUAPIVersion = null, lkmMode = null,
        isLkmBundled = false, isManager = false, isManagerPrBuild = BuildConfig.IS_PR_BUILD,
        isKernelPrBuild = false, requiresNewKernel = false, requiresNewManager = false,
        isRootAvailable = false, isSafeMode = false, isLateLoadMode = false,
        checkUpdateEnabled = false, latestVersionInfo = LatestVersionInfo(),
        currentManagerVersionCode = BuildConfig.VERSION_CODE.toLong(),
        embeddedKernelVersionCode = BuildConfig.EMBEDDED_KERNEL_VERSION_CODE,
        embeddedKernelSourceHash = BuildConfig.EMBEDDED_KERNEL_SOURCE_HASH,
        systemInfo = SystemInfo("—", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", Build.MODEL, Build.FINGERPRINT, "—", -1),
        isLoading = true,
    )

    private fun buildState(): HomeUiState {
        val kernelVersion = getKernelVersion()
        val isManager = Natives.isManager
        val csuVersion = if (isManager) Natives.version else null
        val kernelUAPIVersion = if (isManager) Natives.kernelUAPIVersion else null
        val managerUAPIVersion = Natives.managerUAPIVersion
        val lkmMode = csuVersion?.let { if (kernelVersion.isGKI()) Natives.isLkmMode else null }
        val isRootAvailable = rootAvailable()
        // Flashing an image patched from a file, or wiping data, can leave the
        // kernel running with no /data/adb/csud to exec. Redeploy it as soon as
        // we have a root shell so modules/su/zygisk stop failing silently.
        if (isRootAvailable) ensureUserspaceInstalled()
        val managerVersion = getManagerVersion(csuApp)
        // The version code is bumped by hand; after a hooks-only rebuild it still says the
        // same number, so the update banner needs the source hash the module was built from.
        // Only an LKM on a device we can reach with su can answer the question.
        val runningSourceHash = if (isManager && lkmMode == true) {
            runCatching { readKernelInfo().sourceHash }.getOrNull()
        } else {
            null
        }

        return HomeUiState(
            kernelVersion = kernelVersion,
            csuVersion = csuVersion,
            lkmMode = lkmMode,
            isLkmBundled = lkmMode == true && Natives.isLkmBundled,
            isManager = isManager,
            isManagerPrBuild = BuildConfig.IS_PR_BUILD,
            isKernelPrBuild = Natives.isPrBuild,
            requiresNewKernel = isManager && Natives.managerUAPIVersion > Natives.kernelUAPIVersion,
            requiresNewManager = isManager && Natives.managerUAPIVersion < Natives.kernelUAPIVersion,
            // The flag is a build marker, not a version comparison: a kernel built
            // before the concealment feature was dropped cannot answer it.
            staleKernel = isManager && runCatching { Natives.isStaleKernel }.getOrDefault(false),
            kernelUAPIVersion = kernelUAPIVersion,
            managerUAPIVersion = managerUAPIVersion,
            isRootAvailable = isRootAvailable,
            isSafeMode = Natives.isSafeMode,
            isLateLoadMode = false,
            checkUpdateEnabled = settingsRepo.checkUpdate,
            latestVersionInfo = LatestVersionInfo(),
            currentManagerVersionCode = managerVersion.versionCode,
            embeddedKernelVersionCode = BuildConfig.EMBEDDED_KERNEL_VERSION_CODE,
            runningKernelSourceHash = runningSourceHash,
            embeddedKernelSourceHash = BuildConfig.EMBEDDED_KERNEL_SOURCE_HASH,
            systemInfo = SystemInfo(
                kernelVersion = Os.uname().release,
                managerVersion = "${managerVersion.versionName} (${managerVersion.versionCode}-${managerUAPIVersion})",
                deviceModel = resolveDeviceName(),
                fingerprint = Build.FINGERPRINT,
                selinuxStatus = getSELinuxStatusRaw(),
                seccompStatus = runCatching {
                    Os.prctl(21 /* PR_GET_SECCOMP */, 0, 0, 0, 0)
                }.getOrDefault(-1),
            ),
        )
    }
}
