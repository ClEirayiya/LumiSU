package me.weishu.claudsu.ui.screen.settings

import androidx.compose.runtime.Immutable
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.component.bottombar.NavigationPosition
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin

@Immutable
data class SettingsUiState(
    val uiMode: String = UiMode.DEFAULT_VALUE,
    val uiSkin: String = UiSkin.DEFAULT_VALUE,
    /** Which launcher icon is on the home screen; see `ui/icon/AppIcons.kt`. */
    val appIcon: String = "icon_variant_00",
    val checkUpdate: Boolean = true,
    val checkModuleUpdate: Boolean = true,
    val themeMode: Int = 0,
    val miuixMonet: Boolean = false,
    val keyColor: Int = 0,

    /**
     * The FlClash theme's seed, as ARGB; `0` means "not chosen", which the theme resolves to
     * iOS system blue. Kept on the state so a swatch can draw its own selection ring.
     */
    val flClashSeed: Int = 0,
    val colorStyle: String = PaletteStyle.TonalSpot.name,
    val colorSpec: String = ColorSpec.SpecVersion.SPEC_2025.name,
    val enablePredictiveBack: Boolean = false,
    val enableSwipeDismiss: Boolean = true,
    val pagerInterceptionMode: Int = 1,
    val enableBlur: Boolean = true,
    val enableFloatingBottomBar: Boolean = false,
    val enableFloatingBottomBarBlur: Boolean = false,
    val enableNavigationBadge: Boolean = true,
    val pageScale: Float = 1.0f,
    val moduleDescriptionMaxLines: Int = 4,
    val enableWebDebugging: Boolean = false,

    // Su Compat
    val suCompatStatus: String = "",
    val suCompatMode: Int = 0, // 0: enable default, 1: disable until reboot, 2: disable always
    val isSuEnabled: Boolean = false,

    // Kernel Umount
    val kernelUmountStatus: String = "",
    val isKernelUmountEnabled: Boolean = false,

    // SELinux Hide
    val selinuxHideStatus: String = "",
    val isSelinuxHideEnabled: Boolean = false,

    // SU Log
    val sulogStatus: String = "",
    val isSulogEnabled: Boolean = false,

    // Umount Modules
    val isDefaultUmountModules: Boolean = false,

    // ADB Root
    val adbRootStatus: String = "",
    val isAdbRootEnabled: Boolean = false,

    // Shell SU ADB Only
    val shellSuAdbOnlyStatus: String = "",
    val isShellSuAdbOnlyEnabled: Boolean = false,

    // Boot State Spoof: read-only here. The switch that turns it on lives on the
    // install screen, because the kernel has to rewrite the command line while
    // the image is patched. The status is kept next to the value so the row can say
    // "forced by the boot config" instead of drawing a switch that cannot move.
    val bootStateSpoofStatus: String = "",
    val isBootStateSpoofEnabled: Boolean = false,

    // Debug Hiding (settings database rows, not properties)
    val hideAdb: Boolean = false,
    val hideDeveloperOptions: Boolean = false,
    // False when the daemon never answered, so the two switches above are showing a
    // default rather than a reading. The rows say so instead of looking switched off.
    val debugHideKnown: Boolean = true,

    // SUSFS: the module only loads during post-fs-data, so the switch writes the
    // configuration and the status text says what this boot actually has.
    val susfsStatus: String = "",
    val isSusfsEnabled: Boolean = false,

    val isLkmMode: Boolean = false,
    val isLateLoadMode: Boolean = false,

    // Auto Jailbreak

    // Soft Reboot
    val useSoftReboot: Boolean = false,
    val navigationPosition: NavigationPosition = NavigationPosition.Auto
)

@Immutable
data class SettingsScreenActions(
    val onSetCheckUpdate: (Boolean) -> Unit,
    val onSetCheckModuleUpdate: (Boolean) -> Unit,
    val onOpenTheme: () -> Unit,
    val onSetUiModeIndex: (Int) -> Unit,
    val onSetAppIcon: (String) -> Unit,
    val onOpenProfileTemplate: () -> Unit,
    val onSetSuCompatMode: (Int) -> Unit,
    val onSetKernelUmountEnabled: (Boolean) -> Unit,
    val onSetSelinuxHideEnabled: (Boolean) -> Unit,
    val onSetSulogEnabled: (Boolean) -> Unit,
    val onSetAdbRootEnabled: (Boolean) -> Unit,
    val onSetShellSuAdbOnlyEnabled: (Boolean) -> Unit,
    val onSetHideAdb: (Boolean) -> Unit,
    val onSetHideDeveloperOptions: (Boolean) -> Unit,
    val onSetDefaultUmountModules: (Boolean) -> Unit,
    val onSetEnableWebDebugging: (Boolean) -> Unit,
    val onSetUseSoftReboot: (Boolean) -> Unit,
    val onOpenAbout: () -> Unit,
)