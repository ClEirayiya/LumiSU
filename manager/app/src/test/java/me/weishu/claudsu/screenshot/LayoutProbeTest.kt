package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.WorkspaceAction
import me.weishu.claudsu.ui.workspace.WorkspaceDivider
import me.weishu.claudsu.ui.workspace.WorkspacePanel
import me.weishu.claudsu.ui.workspace.WorkspacePill
import me.weishu.claudsu.ui.workspace.WorkspaceSearch
import me.weishu.claudsu.ui.workspace.WorkspaceSegments
import me.weishu.claudsu.ui.workspace.WorkspaceToggle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Measured layout assertions, not pixels compared by eye.
 *
 * Two failures this file exists to catch, both of which shipped once:
 *
 *  * a panel that drew its content outside its own bounds - the size here comes from the
 *    layout node, so a panel whose children overflow it is caught by [fillsWidth] and by the
 *    minimum heights below;
 *  * a row that collapsed - the numbers are compared against dp targets, so a row that
 *    measures 18 dp because its font resolved to something smaller fails the test rather than
 *    looking "a bit tight" in a screenshot.
 *
 * The density is fixed by [RenderCanvas] at three, so a measured pixel is a third of a dp.
 */
class LayoutProbeTest : RenderTestBase(widthDp = 360, heightDp = 900) {

    private companion object {
        const val DENSITY = 3f
        const val GUTTER_DP = 22f
    }

    private val sizes = mutableMapOf<String, IntSize>()

    private fun widthDp(name: String): Float = sizes.getValue(name).width / DENSITY

    private fun heightDp(name: String): Float = sizes.getValue(name).height / DENSITY

    /** Wraps a widget and records the size the layout engine actually gave it. */
    @Composable
    private fun Measure(name: String, content: @Composable () -> Unit) {
        Box(Modifier.onGloballyPositioned { sizes[name] = it.size }) { content() }
    }

    @Composable
    private fun Probe(skin: UiSkin, widthDp: Int) {
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = ColorMode.DARK,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = UiMode.Material,
            skin = skin,
        ) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = GUTTER_DP.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Measure("panel") {
                        WorkspacePanel {
                            Measure("panel_text") {
                                androidx.compose.material3.Text("运行中的内核模块", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    Measure("rows") {
                        WorkspacePanel(padded = false) {
                            Measure("action_enabled") {
                                WorkspaceAction("写入分区", "记录每一次对块设备的写入，并在它们偏离基线时拒绝重启。") {}
                            }
                            WorkspaceDivider()
                            Measure("action_disabled") {
                                WorkspaceAction("不可用的行", "这一行是禁用的。", enabled = false) {}
                            }
                        }
                    }
                    Measure("toggle") {
                        WorkspaceToggle("重启前询问", "关闭后直接终止。", checked = true) {}
                    }
                    Measure("search") {
                        WorkspaceSearch(value = "", label = "搜索应用") {}
                    }
                    Measure("segments") {
                        WorkspaceSegments(choices = listOf("询问", "允许", "拒绝"), selected = 0) {}
                    }
                    Measure("pill") { WorkspacePill("已连接", accent = true) }
                    Measure("pill_error") { WorkspacePill("未连接", error = true) }
                    Measure("pill_plain") { WorkspacePill("UAPI 9") }
                    Measure("progress") {
                        Box(Modifier.fillMaxWidth()) {
                            me.weishu.claudsu.ui.workspace.WorkspaceProgress()
                        }
                    }
                }
            }
        }
        // The width the probe page itself was given, used as the expected content width.
        assertTrue("probe width $widthDp", widthDp > 0)
    }

    private fun probe(name: String, skin: UiSkin, widthDp: Int, fontScale: Float = 1.0f) {
        sizes.clear()
        paparazzi.at(widthDp = widthDp, heightDp = 900, fontScale = fontScale)
        paparazzi.snapshot(name = name) { Probe(skin, widthDp) }
        val content = widthDp - 2 * GUTTER_DP

        // Every widget spans the content width. A panel 20 dp short is a panel that will look
        // ragged next to its neighbours, and it means a padding was applied twice.
        for (key in listOf("panel", "rows", "toggle", "search", "segments")) {
            assertEquals("$name: $key width", content, widthDp(key), 1.0f)
        }
        assertEquals("$name: pill does not fill", true, widthDp("pill") <= content)

        // Touch targets. 44 dp is below Material's 48 and above nothing that should ship.
        assertTrue("$name: action_enabled ${heightDp("action_enabled")} dp", heightDp("action_enabled") >= 44f)
        assertTrue("$name: action_disabled ${heightDp("action_disabled")} dp", heightDp("action_disabled") >= 44f)
        assertTrue("$name: toggle ${heightDp("toggle")} dp", heightDp("toggle") >= 44f)
        assertTrue("$name: search ${heightDp("search")} dp", heightDp("search") >= 36f)
        assertTrue("$name: segments ${heightDp("segments")} dp", heightDp("segments") >= 28f)
        // A pill grows with its text, so the ceiling is per font scale rather than absolute.
        assertTrue("$name: pill ${heightDp("pill")} dp", heightDp("pill") >= 18f)
        assertTrue("$name: pill grew too far ${heightDp("pill")} dp", heightDp("pill") <= 44f * fontScale)

        // A wrapped two-line summary must still fit inside a row that does not run away. The
        // ceiling follows the font scale: at 2.0 the same summary legitimately needs four
        // lines, and a fixed ceiling would fail a layout that is behaving correctly.
        assertTrue(
            "$name: action ran away ${heightDp("action_enabled")} dp",
            heightDp("action_enabled") <= 140f * fontScale,
        )
        // The panel that holds one label must be taller than that label plus its padding.
        assertTrue("$name: panel collapsed", heightDp("panel") >= heightDp("panel_text") + 12f)
    }

    @Test
    fun classic() = probe("layout_classic_360", UiSkin.Classic, 360)

    @Test
    fun flclash() = probe("layout_flclash_360", UiSkin.FlClash, 360)

    @Test
    fun coui() = probe("layout_coui_360", UiSkin.Coui, 360)

    @Test
    fun couiNarrow() = probe("layout_coui_320", UiSkin.Coui, 320)

    @Test
    fun classicWide() = probe("layout_classic_480", UiSkin.Classic, 480)

    @Test
    fun couiLargeFont() = probe("layout_coui_360_font200", UiSkin.Coui, 360, fontScale = 2.0f)

    @Test
    fun classicLargeFont() = probe("layout_classic_360_font200", UiSkin.Classic, 360, fontScale = 2.0f)
}
