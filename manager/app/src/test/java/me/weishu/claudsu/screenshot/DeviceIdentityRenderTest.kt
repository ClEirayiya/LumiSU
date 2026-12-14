package me.weishu.claudsu.screenshot

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.suqi8.coui.kmp.squircle.LocalSquircleEnabled
import me.weishu.claudsu.data.identity.DeviceIdentityConfig
import me.weishu.claudsu.data.identity.DeviceIdentityStatus
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.deviceidentity.DeviceIdentityBody
import me.weishu.claudsu.ui.screen.deviceidentity.DeviceIdentityUiState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DeviceIdentityRenderTest : RenderTestBase(widthDp = 320, heightDp = 1000) {
    @Test fun classicAndCouiNarrowTabletAndLargeText() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for ((width, scale) in listOf(320 to 1f, 768 to 1f, 320 to 2f)) {
                paparazzi.at(widthDp = width, heightDp = 1000, fontScale = scale)
                for (bottom in listOf(false, true)) {
                    val name = "identity_" + skin.name.lowercase() + "_w" + width + "_f" + scale + if (bottom) "_actions" else "_fields"
                    paparazzi.snapshot(name = name) {
                        LumiSUTheme(
                            appSettings = AppSettings(colorMode = ColorMode.LIGHT, keyColor = 0,
                                paletteStyle = PaletteStyle.TonalSpot, colorSpec = ColorSpec.SpecVersion.SPEC_2021),
                            uiMode = UiMode.Material, skin = skin,
                        ) {
                            CompositionLocalProvider(LocalSquircleEnabled provides false) {
                                val draft = DeviceIdentityConfig(model = "User supplied model")
                                Column(Modifier.fillMaxSize().verticalScroll(ScrollState(if (bottom) Int.MAX_VALUE else 0))) {
                                    DeviceIdentityBody(
                                        DeviceIdentityUiState(draft, DeviceIdentityStatus(true, true, draft, false, false, ""), busy = false),
                                        {}, {}, {}, {},
                                    )
                                }
                            }
                        }
                    }
                    val file = File(RenderCanvas.outputDirectory(), "$name.png")
                    assertTrue("Missing or empty $name", file.isFile && file.length() > 4000)
                    println("RENDER|$name|bytes=" + file.length())
                }
            }
        }
    }
}
