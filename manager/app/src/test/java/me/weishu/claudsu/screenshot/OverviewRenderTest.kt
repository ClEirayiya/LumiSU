package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.KernelVersion
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.home.HomeActions
import me.weishu.claudsu.ui.screen.home.HomeUiState
import me.weishu.claudsu.ui.screen.home.SystemInfo
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.WorkspaceHomeBody
import org.junit.Test

/**
 * The overview page, drawn offline at the widths and font scales that break real layouts.
 *
 * The canvas *is* the phone: [at] resizes it per snapshot, so a 320 dp render is a 320 dp
 * render rather than a 320 dp box floating in a wider canvas. The fixture is deliberately the
 * awkward one - four-digit version codes, a long Chinese device name, a 55-character kernel
 * string - because short placeholder text hides exactly the clipping this is looking for.
 */
class OverviewRenderTest : RenderTestBase(widthDp = 360, heightDp = 900) {

    private val state = HomeUiState(
        kernelVersion = KernelVersion(6, 6, 118),
        csuVersion = 32738,
        managerUAPIVersion = 9,
        kernelUAPIVersion = 9,
        lkmMode = true,
        isLkmBundled = true,
        isManager = true,
        isManagerPrBuild = false,
        isKernelPrBuild = false,
        requiresNewKernel = false,
        requiresNewManager = false,
        isRootAvailable = true,
        isSafeMode = false,
        isLateLoadMode = false,
        checkUpdateEnabled = false,
        latestVersionInfo = me.weishu.claudsu.ui.util.module.LatestVersionInfo(),
        currentManagerVersionCode = 1000018L,
        systemInfo = SystemInfo(
            kernelVersion = "6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k",
            managerVersion = "1.0.18-test (1000018-9)",
            deviceModel = "一加 Ace 5 至尊版",
            fingerprint = "OnePlus/PLC110/OP5D2BL1:15/AP3A.240617.008/1735:user/release-keys",
            selinuxStatus = "Enforcing",
            seccompStatus = 2,
        ),
        embeddedKernelVersionCode = 32738,
    )

    private val actions = HomeActions(onInstallClick = {}, onOpenUrl = {})

    @Composable
    private fun Page(skin: UiSkin, dark: Boolean = true) {
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = UiMode.Material,
            skin = skin,
        ) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                WorkspaceHomeBody(
                    state = state,
                    actions = actions,
                    bottom = 88.dp,
                    mismatch = emptyList(),
                    details = false,
                    onDetailsChange = {},
                    onOpenKernelCenter = {},
                    onOpenSuperUser = {},
                    onOpenActivityLog = {},
                    onOpenAppearance = {},
                )
            }
        }
    }

    private fun shot(name: String, widthDp: Int, skin: UiSkin, fontScale: Float = 1.0f, landscape: Boolean = false, dark: Boolean = true) {
        // A landscape phone is the same device turned on its side: [at] swaps the pair, so the
        // 411 dp width becomes the height and the canvas is 900 x 411 rather than a square.
        paparazzi.at(widthDp = widthDp, heightDp = 900, fontScale = fontScale, landscape = landscape)
        paparazzi.snapshot(name = name) { Page(skin, dark) }
    }

    @Test
    fun widths() {
        // The four widths the brief names: a small phone, a common phone, a large phone and a
        // tablet-ish canvas. Everything else (font scale, orientation, light) varies one axis.
        for (skin in listOf(UiSkin.Classic, UiSkin.FlClash, UiSkin.Coui)) {
            for (width in listOf(320, 360, 411, 480)) {
                shot("overview_${skin.value}_${width}", width, skin)
            }
        }
    }

    @Test
    fun largeFont() {
        // 2.0 is the accessibility ceiling in Settings; a layout that survives 1.3 and dies at
        // 2.0 is a layout that dies for the people who need it.
        for (skin in listOf(UiSkin.Classic, UiSkin.FlClash, UiSkin.Coui)) {
            shot("overview_${skin.value}_360_font200", 360, skin, fontScale = 2.0f)
        }
    }

    @Test
    fun landscape() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            shot("overview_${skin.value}_411_land", 411, skin, landscape = true)
        }
    }

    @Test
    fun light() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            shot("overview_${skin.value}_360_light", 360, skin, dark = false)
        }
    }
}
