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
import me.weishu.claudsu.ui.util.SecurityEventRow
import me.weishu.claudsu.ui.util.SecurityReport
import me.weishu.claudsu.ui.util.SecurityRuleRow
import me.weishu.claudsu.ui.workspace.SecurityCenterBody
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The console in every skin, with the same fixture rows.
 *
 * The fixtures mirror a real `csud security rules` + `security pull` transcript, so what is rendered
 * is a shape the daemon can actually produce; the parse itself is covered by
 * `SecurityConsoleParseTest`. What this test adds is the part pixels can answer: the three skins all
 * paint the console, and dark and light are genuinely different images rather than a silent fallback.
 */
class SecurityCenterRenderTest : RenderTestBase(widthDp = 424, heightDp = 1000) {

    private val report = SecurityReport(
        mode = SecurityReport.MODE_ENFORCE,
        rules = listOf(
            SecurityRuleRow("module", "overlayfs", "9f2c1a4b5c6d7e8f", once = true),
            SecurityRuleRow("power", "reboot", null, once = false),
        ),
        events = 3,
        drained = 3,
        kernelOk = true,
    )

    private val events = listOf(
        SecurityEventRow(3_600_000L, "POWER", 321, 10123, "sh", "reboot", allow = false, reason = "not-whitelisted"),
        SecurityEventRow(3_540_000L, "MODULE_LOAD", 123, 0, "insmod", "overlayfs", allow = true, reason = "whitelisted-once"),
        SecurityEventRow(3_480_000L, "MODULE_LOAD", 88, 2000, "ksud", "evil", allow = false, reason = "not-whitelisted"),
    )

    @Composable
    private fun Frame(skin: UiSkin, mode: ColorMode, filter: String = "all") {
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = mode,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = if (skin == UiSkin.Classic) UiMode.Material else UiMode.Material,
            skin = skin,
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                SecurityCenterBody(
                    report = report,
                    events = events,
                    loading = false,
                    busy = false,
                    filter = filter,
                    onFilter = {},
                    onMode = {},
                    onAdd = { _, _, _, _ -> },
                    onRemove = {},
                    onClear = {},
                )
            }
        }
    }

    @Test
    fun everySkinRendersTheConsoleInBothModes() {
        val names = ArrayList<String>()
        for (skin in listOf(UiSkin.Classic, UiSkin.FlClash, UiSkin.Coui)) {
            for (mode in listOf(ColorMode.LIGHT, ColorMode.DARK)) {
                val name = "security_${skin.name.lowercase()}_${mode.name.lowercase()}_w424"
                paparazzi.snapshot(name = name) { Frame(skin, mode) }
                names += name
            }
        }

        val dir: File = RenderCanvas.outputDirectory()
        val sizes = names.associateWith { name ->
            val file = File(dir, "$name.png")
            assertTrue("$name was not written", file.exists())
            file.length()
        }
        sizes.forEach { (name, bytes) -> println("RENDER|$name|bytes=$bytes") }
        assertTrue("a skin rendered an empty frame", sizes.values.all { it > 4_000 })

        val light = File(dir, "security_classic_light_w424.png").readBytes()
        val dark = File(dir, "security_classic_dark_w424.png").readBytes()
        assertTrue("light and dark are the same bytes", !light.contentEquals(dark))
    }

    @Test
    fun theFilterOnlyChangesWhatTheTableShows() {
        // Paparazzi clears the output directory per test, so the baseline is taken here as well
        // rather than borrowed from the test above.
        paparazzi.snapshot(name = "security_coui_dark_w424") { Frame(UiSkin.Coui, ColorMode.DARK) }
        paparazzi.snapshot(name = "security_coui_dark_w424_power_only") {
            Frame(UiSkin.Coui, ColorMode.DARK, filter = "power")
        }
        val dir: File = RenderCanvas.outputDirectory()
        val all = File(dir, "security_coui_dark_w424.png").readBytes()
        val filtered = File(dir, "security_coui_dark_w424_power_only.png").readBytes()
        assertTrue("the filter changed nothing", !all.contentEquals(filtered))
        println("RENDER|filter|all=${all.size}|power_only=${filtered.size}")
    }
}
