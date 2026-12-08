package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LiquidBarTabWidth
import me.weishu.claudsu.ui.workspace.WorkspaceLiquidBar
import org.junit.Test
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop

/**
 * The shared liquid bar, which Classic, Miuix, Material and FlClash all draw.
 *
 * The COUI rework replaced only `CouiFloatingBar`; this class records what the other skins draw so a
 * later change to the shared bar has a baseline to fail against. Rendered by Paparazzi: the bar's
 * PressHighlight builds an AGSL `RuntimeShader`, which Robolectric's native runtime rejects
 * ("'color' is not a valid layout qualifier") before a single pixel is drawn.
 *
 * The page is square (424 x 424 dp) on purpose - Paparazzi shrinks the long edge to 1000 px, so a
 * 120 dp strip came out 360 px wide and unreadable.
 */
class BarRegressionRenderTest : RenderTestBase(widthDp = 424, heightDp = 424) {

    private fun shot(tag: String, mode: UiMode, skin: UiSkin, light: Boolean) {
        paparazzi.at(widthDp = 424, heightDp = 424)
        paparazzi.snapshot(name = "bar_${tag}_${if (light) "light" else "dark"}_w424") {
            LumiSUTheme(
                appSettings = AppSettings(
                    colorMode = if (light) ColorMode.LIGHT else ColorMode.DARK,
                    keyColor = 0,
                    paletteStyle = PaletteStyle.TonalSpot,
                    colorSpec = ColorSpec.SpecVersion.SPEC_2021,
                ),
                uiMode = mode,
                skin = skin,
            ) {
                val backdrop = rememberLayerBackdrop()
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                    contentAlignment = Alignment.Center,
                ) {
                    WorkspaceLiquidBar(
                        selectedIndex = 1,
                        ready = true,
                        badges = emptyMap(),
                        tabWidth = LiquidBarTabWidth,
                        backdrop = backdrop,
                        onSelected = {},
                    )
                }
            }
        }
    }

    @Test
    fun classicDark() = shot("classic", UiMode.Material, UiSkin.Classic, light = false)

    @Test
    fun miuixDark() = shot("miuix", UiMode.Miuix, UiSkin.Classic, light = false)

    @Test
    fun flclashDark() = shot("flclash", UiMode.Material, UiSkin.FlClash, light = false)

    @Test
    fun classicLight() = shot("classic", UiMode.Material, UiSkin.Classic, light = true)

    @Test
    fun flclashLight() = shot("flclash", UiMode.Material, UiSkin.FlClash, light = true)
}
