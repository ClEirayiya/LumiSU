package me.weishu.claudsu.screenshot

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.io.File
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.LocalCsuAvailability
import me.weishu.claudsu.ui.component.rebootlistpopup.RebootSheetColors
import me.weishu.claudsu.ui.component.rebootlistpopup.RebootSheetOption
import me.weishu.claudsu.ui.component.rebootlistpopup.getRebootListOption
import me.weishu.claudsu.ui.component.rebootlistpopup.RebootSheetPanel
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The reboot sheet on a 424 x 2400 dp page, dark and light.
 *
 * Measured in [RebootSheetTest]; this class only produces the long screenshots the report quotes.
 * It captures at 1:1 (1272 x 7200 px) through Robolectric, because Paparazzi shrinks every snapshot
 * to a 1000 px long edge, which turned the 2400 dp page into a 176 px wide strip.
 *
 * The sheet is drawn with [RebootSheetPanel] instead of `Dialog`: a dialog window takes the device
 * screen height (900 dp), so the first attempt cut the Cancel card off the bottom.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w424dp-h2400dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RebootSheetLongImageTest {

    @get:Rule
    val compose = createComposeRule()


    private fun shot(light: Boolean) {
        compose.setContent {
            LumiSUTheme(
                appSettings = AppSettings(
                    colorMode = if (light) ColorMode.LIGHT else ColorMode.DARK,
                    keyColor = 0,
                    paletteStyle = PaletteStyle.TonalSpot,
                    colorSpec = ColorSpec.SpecVersion.SPEC_2021,
                ),
                uiMode = UiMode.Material,
                skin = UiSkin.Coui,
            ) {
                CompositionLocalProvider(LocalCsuAvailability provides true) {
                    val colors = COUITheme.colorScheme
                    // The production list, so the screenshot cannot invent a row that the phone
                    // will never show: labels come from the same resources the sheet resolves.
                    val context = LocalContext.current
                    val options = getRebootListOption().map { option ->
                        RebootSheetOption(context.getString(option.labelRes), option.reason)
                    }
                    Box(Modifier.fillMaxSize().background(colors.background)) {
                        RebootSheetPanel(
                            options = options,
                            colors = RebootSheetColors(
                                card = colors.card,
                                title = colors.labelPrimary,
                                label = colors.labelPrimary,
                                secondary = colors.labelSecondary,
                                danger = colors.error,
                                divider = colors.divider,
                                scrim = colors.mask,
                            ),
                            rowStyle = COUITheme.textStyles.bodyL,
                            onDismiss = {},
                            onPick = {},
                            animate = false,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val directory = RenderCanvas.outputDirectory()
        directory.mkdirs()
        val name = if (light) "reboot_coui_light_424_long" else "reboot_coui_dark_424_long"
        File(directory, "$name.png").outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        println("LONG|$name|${bitmap.width}x${bitmap.height}px")
    }

    @Test
    fun dark() = shot(light = false)

    @Test
    fun light() = shot(light = true)
}
