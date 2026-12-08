package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.WorkspaceAction
import me.weishu.claudsu.ui.workspace.WorkspaceCollapsible
import me.weishu.claudsu.ui.workspace.WorkspaceDivider
import me.weishu.claudsu.ui.workspace.WorkspaceFact
import me.weishu.claudsu.ui.workspace.WorkspaceFootnote
import me.weishu.claudsu.ui.workspace.WorkspaceLabel
import me.weishu.claudsu.ui.workspace.WorkspaceNotice
import me.weishu.claudsu.ui.workspace.WorkspacePanel
import me.weishu.claudsu.ui.workspace.WorkspacePill
import me.weishu.claudsu.ui.workspace.WorkspaceProgress
import me.weishu.claudsu.ui.workspace.WorkspaceSearch
import me.weishu.claudsu.ui.workspace.WorkspaceSegments
import me.weishu.claudsu.ui.workspace.WorkspaceTextAction
import me.weishu.claudsu.ui.workspace.WorkspaceTitle
import me.weishu.claudsu.ui.workspace.WorkspaceToggle
import org.junit.Test

/**
 * Every Workspace widget, per theme.
 *
 * The overview page only exercises the handful of widgets it happens to use; this is the other
 * direction. If a widget grows a theme-specific branch and that branch is wrong - a pill whose
 * text matches its fill, a notice with no accent, a search field still wearing Material
 * outlines inside a COUI page - it shows up here in one image instead of on a screen nobody
 * happened to open.
 *
 * Split in two: the whole set on one canvas is 1400 dp tall, and a snapshot that tall is
 * scaled down until the 12 sp footnotes are unreadable, which defeats the point.
 *
 * Deliberately unflattering content: a long summary that must wrap, a disabled row, a notice
 * with an action, a notice without one, a three-way segment group.
 */
class WidgetGalleryRenderTest : RenderTestBase(widthDp = 360, heightDp = 900) {

    @Composable
    private fun Frame(skin: UiSkin, dark: Boolean, content: @Composable () -> Unit) {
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
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) { content() }
            }
        }
    }

    /** Heading, state pills, key/value panel, and the row list with one disabled row. */
    @Composable
    private fun PageStructural() {
        WorkspaceTitle(
            title = "授权管理",
            subtitle = "决定哪些程序可以要 root，以及它们要的时候长什么样。",
            number = "02 / ACCESS",
        )
        WorkspaceLabel("状态", detail = "3 项")
        Column(horizontalAlignment = Alignment.Start) { WorkspacePill("已连接", accent = true) }
        Column(horizontalAlignment = Alignment.Start) { WorkspacePill("未连接", error = true) }
        Column(horizontalAlignment = Alignment.Start) { WorkspacePill("UAPI 9") }
        WorkspacePanel {
            WorkspaceFact("管理器版本", "1.0.18-test (1000018-9)")
            WorkspaceDivider()
            WorkspaceFact("指纹", "OnePlus/PLC110/OP5D2BL1:15/AP3A.240617.008/1735:user/release-keys", selectable = true)
            WorkspaceDivider()
            WorkspaceTextAction("展开设备档案") {}
        }
        WorkspaceLabel("防护", detail = "2")
        WorkspacePanel(padded = false) {
            WorkspaceAction(
                title = "写入分区",
                summary = "记录每一次对块设备的写入，并在它们偏离基线时拒绝重启。",
            ) {}
            WorkspaceDivider()
            WorkspaceAction(
                title = "安全中心",
                summary = "查看拦截记录、隔离区与最近的判定理由。",
            ) {}
            WorkspaceDivider()
            WorkspaceAction(
                title = "不可用的行",
                summary = "这一行是禁用的，颜色和箭头都要跟着变。",
                enabled = false,
            ) {}
        }
    }

    /** Toggle, notices, a fold, the search field, the segment group and the progress bar. */
    @Composable
    private fun PageInteractive() {
        WorkspaceLabel("写入时", detail = "询问")
        WorkspaceToggle(
            title = "重启前询问",
            summary = "关闭后，写入分区的程序会直接触发终止流程。",
            checked = true,
        ) {}
        WorkspaceNotice("有 4 个分区在本应用上次写入后发生了变化，重启已被拦住。", error = true, action = "查看", onClick = {})
        WorkspaceNotice("已记录基线。分区内容与基线一致。")
        WorkspaceCollapsible(title = "安全中心", summary = "事件: 2   隔离区: 0", defaultExpanded = true) {
            WorkspaceFact("最近一次", "1795326762 kill tier=T3 target=/dev/block/loop7")
            WorkspaceFootnote("终止发生在第一步之后，调用者的整棵进程树都算在这一步里。")
        }
        WorkspaceSearch(value = "", label = "搜索应用") {}
        WorkspaceSegments(choices = listOf("询问", "允许", "拒绝"), selected = 0) {}
        WorkspaceProgress()
        WorkspaceFootnote("脚注：这一行永远不会抢走点击。")
        WorkspaceTextAction("了解 LumiSU") {}
    }

    private fun shot(name: String, skin: UiSkin, widthDp: Int, dark: Boolean = true, interactive: Boolean) {
        paparazzi.at(widthDp = widthDp, heightDp = 900)
        paparazzi.snapshot(name = name) {
            Frame(skin, dark) { if (interactive) PageInteractive() else PageStructural() }
        }
    }

    @Test
    fun dark() {
        for (skin in listOf(UiSkin.Classic, UiSkin.FlClash, UiSkin.Coui)) {
            shot("widgets_${skin.value}_360_a", skin, 360, interactive = false)
            shot("widgets_${skin.value}_360_b", skin, 360, interactive = true)
        }
    }

    @Test
    fun light() {
        for (skin in listOf(UiSkin.Classic, UiSkin.FlClash, UiSkin.Coui)) {
            shot("widgets_${skin.value}_360_light_a", skin, 360, dark = false, interactive = false)
            shot("widgets_${skin.value}_360_light_b", skin, 360, dark = false, interactive = true)
        }
    }

    @Test
    fun narrow() {
        // 320 dp is where a three-way segment group and a two-column pill row run out of room.
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            shot("widgets_${skin.value}_320_a", skin, 320, interactive = false)
            shot("widgets_${skin.value}_320_b", skin, 320, interactive = true)
        }
    }
}
