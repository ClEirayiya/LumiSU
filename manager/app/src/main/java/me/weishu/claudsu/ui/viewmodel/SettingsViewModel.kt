package me.weishu.claudsu.ui.viewmodel

import android.system.OsConstants
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.weishu.claudsu.Natives
import me.weishu.claudsu.R
import me.weishu.claudsu.data.repository.SettingsRepository
import me.weishu.claudsu.data.repository.SettingsRepositoryImpl
import me.weishu.claudsu.csuApp
import me.weishu.claudsu.ui.screen.settings.SettingsUiState
import me.weishu.claudsu.ui.component.bottombar.NavigationPosition
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.icon.AppIcons
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.theme.ColorMode

class SettingsViewModel(
    private val repo: SettingsRepository = SettingsRepositoryImpl()
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    /**
     * A switch that flips back without a word is indistinguishable from a broken app.
     *
     * Every setter below only updates the UI after the write succeeded — the kernel is
     * the source of truth, so pretending is worse — but that also means a refused write
     * looked exactly like a dead control. Say it out loud instead.
     */
    private fun reportWriteFailure(titleRes: Int) {
        viewModelScope.launch(Dispatchers.Main) {
            Toast.makeText(
                csuApp,
                csuApp.getString(R.string.settings_feature_write_failed, csuApp.getString(titleRes)),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val checkUpdate = repo.checkUpdate
            val checkModuleUpdate = repo.checkModuleUpdate
            val themeMode = repo.themeMode
            val miuixMonet = repo.miuixMonet
            val keyColor = repo.keyColor
            val flClashSeed = repo.flClashSeed
            val enablePredictiveBack = repo.enablePredictiveBack
            val enableSwipeDismiss = repo.enableSwipeDismiss
            val pagerInterceptionMode = repo.pagerInterceptionMode
            val enableBlur = repo.enableBlur
            val enableFloatingBottomBar = repo.enableFloatingBottomBar
            val enableFloatingBottomBarBlur = repo.enableFloatingBottomBarBlur
            val enableNavigationBadge = repo.enableNavigationBadge
            val navigationPosition = NavigationPosition.fromValue(repo.navigationPosition)
            val pageScale = repo.pageScale
            val moduleDescriptionMaxLines = repo.moduleDescriptionMaxLines
            val enableWebDebugging = repo.enableWebDebugging
            val colorStyle = repo.colorStyle
            val colorSpec = repo.colorSpec
            val isLkmMode = repo.isLkmMode()

            // Async loading for natives/features
            val suCompatStatus = repo.getSuCompatStatus()
            val suCompatPersistValue = repo.getSuCompatPersistValue()
            val isSuEnabled = repo.isSuEnabled()

            // Forced features show the value in effect, the persisted one is ignored
            val suCompatMode = when {
                suCompatStatus == "forced" -> if (isSuEnabled) 0 else 2
                suCompatPersistValue == 0L -> 2
                !isSuEnabled -> 1
                else -> 0
            }

            val kernelUmountStatus = repo.getKernelUmountStatus()
            val isKernelUmountEnabled = repo.isKernelUmountEnabled()
            val selinuxHideStatus = repo.getSelinuxHideStatus()
            val isSelinuxHideEnabled = repo.isSelinuxHideEnabled()
            val sulogStatus = repo.getSulogStatus()
            val isSulogEnabled = if (sulogStatus == "forced") {
                repo.getSulogValue() == 1L
            } else {
                repo.getSulogPersistValue() == 1L
            }
            val adbRootStatus = repo.getAdbRootStatus()
            val isAdbRootEnabled = if (adbRootStatus == "forced") {
                repo.getAdbRootValue() == 1L
            } else {
                repo.getAdbRootPersistValue() == 1L
            }
            val shellSuAdbOnlyStatus = repo.getShellSuAdbOnlyStatus()
            val isShellSuAdbOnlyEnabled = if (shellSuAdbOnlyStatus == "forced") {
                repo.getShellSuAdbOnlyValue() == 1L
            } else {
                repo.getShellSuAdbOnlyPersistValue() == 1L
            }
            // Read-only: this one is decided when the image is patched. A forced
            // value means the kernel rewrote the command line at boot, otherwise
            // the saved flag is the best answer available.
            val bootStateSpoofStatus = repo.getBootStateSpoofStatus()
            val isBootStateSpoofEnabled = if (bootStateSpoofStatus == "forced") {
                repo.getBootStateSpoofValue() == 1L
            } else {
                repo.getBootStateSpoofPersistValue() == 1L
            }
            // No "forced" case here: these are plain files on disk, not kernel
            // features, and the daemon reports the saved flags directly. `null` means
            // it never answered, which is not the same as "both off".
            val debugHide = repo.getDebugHideStateOrNull()
            val (hideAdb, hideDeveloperOptions) = debugHide ?: (false to false)
            // Two lines: "{kmi}: loaded|not loaded" for this boot and
            // "boot: enabled|disabled" for what the next boot will do. Only the
            // second one belongs on the switch.
            val susfsStatus = repo.getSusfsStatus()
            // Second line only: the third (`source:`) is prose, not state.
            val isSusfsEnabled = susfsStatus.lineSequence()
                .firstOrNull { it.startsWith("boot:") }
                ?.trim() == "boot: enabled"
            val isDefaultUmountModules = repo.isDefaultUmountModules()
            val uiMode = repo.uiMode
            val uiSkin = repo.uiSkin
            val appIcon = repo.appIconId
            val useSoftReboot = repo.useSoftReboot
            // Late load no longer exists: the embedded kernel is the only root path this build
            // supports, and a setting that can never be on is a lie on the page.
            val isLateLoadMode = false

            _uiState.update {
                it.copy(
                    uiMode = uiMode,
                    uiSkin = uiSkin,
                    appIcon = appIcon,
                    checkUpdate = checkUpdate,
                    checkModuleUpdate = checkModuleUpdate,
                    themeMode = themeMode,
                    miuixMonet = miuixMonet,
                    keyColor = keyColor,
                    flClashSeed = flClashSeed,
                    enablePredictiveBack = enablePredictiveBack,
                    enableSwipeDismiss = enableSwipeDismiss,
                    pagerInterceptionMode = pagerInterceptionMode,
                    enableBlur = enableBlur,
                    enableFloatingBottomBar = enableFloatingBottomBar,
                    enableFloatingBottomBarBlur = enableFloatingBottomBarBlur,
                    enableNavigationBadge = enableNavigationBadge,
                    navigationPosition = navigationPosition,
                    pageScale = pageScale,
                    moduleDescriptionMaxLines = moduleDescriptionMaxLines,
                    enableWebDebugging = enableWebDebugging,
                    colorStyle = colorStyle,
                    colorSpec = colorSpec,
                    suCompatStatus = suCompatStatus,
                    suCompatMode = suCompatMode,
                    isSuEnabled = isSuEnabled,
                    adbRootStatus = adbRootStatus,
                    isAdbRootEnabled = isAdbRootEnabled,
                    shellSuAdbOnlyStatus = shellSuAdbOnlyStatus,
                    isShellSuAdbOnlyEnabled = isShellSuAdbOnlyEnabled,
                    bootStateSpoofStatus = bootStateSpoofStatus,
                    isBootStateSpoofEnabled = isBootStateSpoofEnabled,
                    hideAdb = hideAdb,
                    hideDeveloperOptions = hideDeveloperOptions,
                    debugHideKnown = debugHide != null,
                    susfsStatus = susfsStatus,
                    isSusfsEnabled = isSusfsEnabled,
                    kernelUmountStatus = kernelUmountStatus,
                    isKernelUmountEnabled = isKernelUmountEnabled,
                    selinuxHideStatus = selinuxHideStatus,
                    isSelinuxHideEnabled = isSelinuxHideEnabled,
                    sulogStatus = sulogStatus,
                    isSulogEnabled = isSulogEnabled,
                    isDefaultUmountModules = isDefaultUmountModules,
                    isLkmMode = isLkmMode,
                    useSoftReboot = useSoftReboot,
                    isLateLoadMode = isLateLoadMode,
                )
            }
        }
    }

    fun setCheckUpdate(enabled: Boolean) {
        repo.checkUpdate = enabled
        _uiState.update { it.copy(checkUpdate = enabled) }
    }

    /**
     * Write the choice, then move the launcher entry.
     *
     * The write comes first: AppIcons.apply disables fourteen aliases, and if this process
     * were killed in the middle the next launch would still show the icon that was chosen.
     */
    fun setAppIcon(id: String) {
        repo.appIconId = id
        AppIcons.apply(csuApp, id)
        _uiState.update { it.copy(appIcon = id) }
    }

    fun setUiMode(mode: String) {
        val oldMode = repo.uiMode
        val currentThemeMode = repo.themeMode

        val newThemeMode = when (oldMode) {
            "material" if mode == "miuix" -> {
                val colorMode = ColorMode.fromValue(currentThemeMode)
                val baseMode = if (colorMode == ColorMode.DARK_AMOLED) 2 else currentThemeMode
                if (repo.miuixMonet && !colorMode.isMonet) {
                    ColorMode.fromValue(baseMode).toMonetMode()
                } else if (!repo.miuixMonet && colorMode.isMonet) {
                    ColorMode.fromValue(baseMode).toNonMonetMode()
                } else baseMode
            }

            "miuix" if mode == "material" -> {
                val colorMode = ColorMode.fromValue(currentThemeMode)
                if (colorMode.isMonet) {
                    colorMode.toNonMonetMode()
                } else currentThemeMode
            }

            else -> currentThemeMode
        }

        repo.uiMode = mode
        repo.themeMode = newThemeMode
        _uiState.update { it.copy(uiMode = mode, themeMode = newThemeMode) }
    }

    /**
     * One row, four interfaces, two stored fields.
     *
     * A skin is paint and a mode is structure, so "Liquid glass" and "FlClash" are the Material
     * tree wearing different type, corner and motion tokens rather than a third [UiMode] - adding
     * an enum value there would break the 23 exhaustive `when (LocalUiMode.current)` blocks for a
     * difference that never changes which widgets draw a screen.
     */
    fun setInterfaceChoice(index: Int) {
        repo.uiSkin = when (index) {
            2 -> UiSkin.Glass.value
            3 -> UiSkin.FlClash.value
            4 -> UiSkin.Coui.value
            else -> UiSkin.Classic.value
        }
        // COUI and FlClash both replace the widget set outright; the Miuix renderer would
        // draw its own cards underneath them, so both run on the Material tree.
        setUiMode(if (index == 0) UiMode.Miuix.value else UiMode.Material.value)
        _uiState.update { it.copy(uiSkin = repo.uiSkin) }
    }

    fun setCheckModuleUpdate(enabled: Boolean) {
        repo.checkModuleUpdate = enabled
        _uiState.update { it.copy(checkModuleUpdate = enabled) }
    }

    fun setThemeMode(mode: Int) {
        val currentUiMode = repo.uiMode
        val effectiveMode = if (currentUiMode == "miuix" && _uiState.value.miuixMonet) {
            mode + 3
        } else {
            mode
        }
        repo.themeMode = effectiveMode
        _uiState.update { it.copy(themeMode = effectiveMode) }
    }

    fun setColorMode(mode: ColorMode) {
        repo.themeMode = mode.value
        _uiState.update { it.copy(themeMode = mode.value) }
    }

    fun setMiuixMonet(enabled: Boolean) {
        repo.atelierPaletteId = me.weishu.claudsu.ui.theme.AtelierPalette.Custom.id
        val currentThemeMode = repo.themeMode
        val colorMode = ColorMode.fromValue(currentThemeMode)
        val newThemeMode = if (enabled) {
            if (!colorMode.isMonet) colorMode.toMonetMode() else currentThemeMode
        } else {
            if (colorMode.isMonet) colorMode.toNonMonetMode() else currentThemeMode
        }
        repo.miuixMonet = enabled
        repo.themeMode = newThemeMode
        _uiState.update { it.copy(miuixMonet = enabled, themeMode = newThemeMode) }
    }

    fun setKeyColor(color: Int) {
        repo.atelierPaletteId = me.weishu.claudsu.ui.theme.AtelierPalette.Custom.id
        repo.keyColor = color
        _uiState.update { it.copy(keyColor = color) }
    }

    /**
     * The FlClash theme's seed.
     *
     * Written straight to the preference; the theme host watches `flclash_seed` and rebuilds
     * the scheme, so nothing else has to be invalidated here. The state copy is kept so a
     * swatch can draw itself as selected without re-reading prefs.
     */
    fun setFlClashSeed(color: Int) {
        repo.flClashSeed = color
        _uiState.update { it.copy(flClashSeed = color) }
    }

    fun setColorStyle(style: String) {
        repo.atelierPaletteId = me.weishu.claudsu.ui.theme.AtelierPalette.Custom.id
        repo.colorStyle = style
        _uiState.update { it.copy(colorStyle = style) }
    }

    fun setColorSpec(spec: String) {
        repo.atelierPaletteId = me.weishu.claudsu.ui.theme.AtelierPalette.Custom.id
        repo.colorSpec = spec
        _uiState.update { it.copy(colorSpec = spec) }
    }

    fun setEnablePredictiveBack(enabled: Boolean) {
        repo.enablePredictiveBack = enabled
        _uiState.update { it.copy(enablePredictiveBack = enabled) }
    }

    fun setEnableSwipeDismiss(enabled: Boolean) {
        repo.enableSwipeDismiss = enabled
        _uiState.update { it.copy(enableSwipeDismiss = enabled) }
    }

    fun setPagerInterceptionMode(mode: Int) {
        repo.pagerInterceptionMode = mode
        _uiState.update { it.copy(pagerInterceptionMode = mode.coerceIn(0, 2)) }
    }

    fun setEnableBlur(enabled: Boolean) {
        repo.enableBlur = enabled
        _uiState.update { it.copy(enableBlur = enabled) }
    }

    fun setEnableFloatingBottomBar(enabled: Boolean) {
        repo.enableFloatingBottomBar = enabled
        _uiState.update { it.copy(enableFloatingBottomBar = enabled) }
    }

    fun setEnableFloatingBottomBarBlur(enabled: Boolean) {
        repo.enableFloatingBottomBarBlur = enabled
        _uiState.update { it.copy(enableFloatingBottomBarBlur = enabled) }
    }

    fun setEnableNavigationBadge(enabled: Boolean) {
        repo.enableNavigationBadge = enabled
        _uiState.update { it.copy(enableNavigationBadge = enabled) }
    }

    fun setNavigationPosition(position: NavigationPosition) {
        repo.navigationPosition = position.value
        _uiState.update { it.copy(navigationPosition = position) }
    }

    fun setPageScale(scale: Float) {
        repo.pageScale = scale
        _uiState.update { it.copy(pageScale = scale) }
    }

    fun setModuleDescriptionMaxLines(lines: Int) {
        repo.moduleDescriptionMaxLines = lines
        _uiState.update { it.copy(moduleDescriptionMaxLines = lines) }
    }

    fun setEnableWebDebugging(enabled: Boolean) {
        repo.enableWebDebugging = enabled
        _uiState.update { it.copy(enableWebDebugging = enabled) }
    }

    fun setSuCompatMode(mode: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            when (mode) {
                0 -> if (repo.setSuEnabled(true)) {
                    repo.execCsudFeatureSave()
                    repo.setSuCompatModePref(0)
                    _uiState.update { it.copy(suCompatMode = 0, isSuEnabled = true) }
                } else {
                    reportWriteFailure(R.string.settings_sucompat)
                }

                1 -> if (repo.setSuEnabled(true)) {
                    repo.execCsudFeatureSave()
                    if (repo.setSuEnabled(false)) {
                        // "Disable until reboot" implies it should be enabled on next boot.
                        // We set the preference to 0 (Enabled) to match the persistent state.
                        repo.setSuCompatModePref(0)
                        _uiState.update { it.copy(suCompatMode = 1, isSuEnabled = false) }
                    } else {
                        reportWriteFailure(R.string.settings_sucompat)
                    }
                } else {
                    reportWriteFailure(R.string.settings_sucompat)
                }

                2 -> if (repo.setSuEnabled(false)) {
                    repo.execCsudFeatureSave()
                    repo.setSuCompatModePref(2)
                    _uiState.update { it.copy(suCompatMode = 2, isSuEnabled = false) }
                } else {
                    reportWriteFailure(R.string.settings_sucompat)
                }
            }
        }
    }

    fun setKernelUmountEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (repo.setKernelUmountEnabled(enabled)) {
                repo.execCsudFeatureSave()
                _uiState.update { it.copy(isKernelUmountEnabled = enabled) }
            } else {
                reportWriteFailure(R.string.settings_kernel_umount)
            }
        }
    }

    fun setSelinuxHideEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val status = repo.setSelinuxHideEnabled(enabled)
            repo.execCsudFeatureSave()
            _uiState.update { it.copy(isSelinuxHideEnabled = enabled) }
            when (status) {
                0 -> {}
                -OsConstants.EAGAIN -> {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(csuApp, R.string.settings_selinux_hide_reboot_required,
                            Toast.LENGTH_LONG).show()
                    }
                }
                else -> {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(csuApp, csuApp.getString(R.string.settings_selinux_hide_failed, status),
                            Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    fun setUseSoftReboot(enabled: Boolean) {
        repo.useSoftReboot = enabled
        _uiState.update { it.copy(useSoftReboot = enabled) }
    }

    fun setSulogEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (repo.setSulogEnabled(enabled)) {
                repo.execCsudFeatureSave()
                _uiState.update { it.copy(isSulogEnabled = enabled) }
            } else {
                reportWriteFailure(R.string.settings_sulog)
            }
        }
    }

    fun setShellSuAdbOnlyEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (repo.setShellSuAdbOnlyEnabled(enabled)) {
                repo.execCsudFeatureSave()
                _uiState.update { it.copy(isShellSuAdbOnlyEnabled = enabled) }
            } else {
                reportWriteFailure(R.string.settings_shell_su_adb_only)
            }
        }
    }


    fun setHideAdb(enabled: Boolean) {
        val state = _uiState.value
        viewModelScope.launch(Dispatchers.IO) {
            if (repo.setDebugHideState(enabled, state.hideDeveloperOptions)) {
                _uiState.update { it.copy(hideAdb = enabled) }
            } else {
                reportWriteFailure(R.string.settings_hide_adb)
            }
        }
    }

    fun setHideDeveloperOptions(enabled: Boolean) {
        val state = _uiState.value
        viewModelScope.launch(Dispatchers.IO) {
            if (repo.setDebugHideState(state.hideAdb, enabled)) {
                _uiState.update { it.copy(hideDeveloperOptions = enabled) }
            } else {
                reportWriteFailure(R.string.settings_hide_developer_options)
            }
        }
    }

    fun setAdbRootEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (repo.setAdbRootEnabled(enabled)) {
                repo.execCsudFeatureSave()
                _uiState.update { it.copy(isAdbRootEnabled = enabled) }
            } else {
                reportWriteFailure(R.string.settings_adb_root)
            }
        }
    }

    fun setDefaultUmountModules(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (repo.setDefaultUmountModules(enabled)) {
                _uiState.update { it.copy(isDefaultUmountModules = enabled) }
            } else {
                reportWriteFailure(R.string.settings_umount_modules_default)
            }
        }
    }
}