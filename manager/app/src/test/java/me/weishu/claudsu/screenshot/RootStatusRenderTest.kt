package me.weishu.claudsu.screenshot

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.util.Handshake
import me.weishu.claudsu.ui.util.KernelInfo
import me.weishu.claudsu.ui.workspace.RootStatusBanner
import org.junit.Test

/**
 * The restricted-mode banner in the two shells that can carry it.
 *
 * The fixture is the exact shape the user hit: a 1.0.24 manager over a kernel whose driver is one
 * protocol behind. What the pictures answer is whether the banner is visible at all, whether it
 * names the versions rather than saying "not rooted", and whether dark and light differ.
 */
class RootStatusRenderTest : RenderTestBase(widthDp = 424, heightDp = 1000) {

    private val stale = Handshake(
        managerVersion = "1.0.24-test",
        daemonVersion = "1.0.22-test",
        kernel = KernelInfo(version = 1000022, uapiVersion = 8, features = 0),
        daemonAnswered = true,
        suAnswered = true,
    )

    @Composable
    private fun Frame(skin: UiSkin, mode: ColorMode) {
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = mode,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = UiMode.Material,
            skin = skin,
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                RootStatusBanner(stale)
            }
        }
    }

    @Test
    fun coui() {
        paparazzi.snapshot("root_banner_coui_dark_w424") { Frame(UiSkin.Coui, ColorMode.DARK) }
        paparazzi.snapshot("root_banner_coui_light_w424") { Frame(UiSkin.Coui, ColorMode.LIGHT) }
    }

    @Test
    fun material() {
        paparazzi.snapshot("root_banner_material_dark_w424") { Frame(UiSkin.Classic, ColorMode.DARK) }
        paparazzi.snapshot("root_banner_material_light_w424") { Frame(UiSkin.Classic, ColorMode.LIGHT) }
    }
}
