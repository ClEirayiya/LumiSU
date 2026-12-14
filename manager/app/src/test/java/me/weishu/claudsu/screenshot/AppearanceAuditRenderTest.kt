package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.colorpalette.ColorPaletteScreenActions
import me.weishu.claudsu.ui.screen.colorpalette.ColorPaletteUiState
import me.weishu.claudsu.ui.screen.settings.SettingsUiState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LocalColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import me.weishu.claudsu.ui.workspace.WorkspaceAppearance
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The appearance page, which is the only place the five themes are chosen from.
 *
 * Two details decide the harness. First, darkness is decided twice: LumiSUTheme reads
 * AppSettings.colorMode for the Material palette, while the page itself asks isInDarkTheme,
 * which reads LocalColorMode - a CompositionLocal only the two activities install. A test that
 * sets only the former renders a dark theme around light palette previews, so both are set here.
 *
 * Second, the page is a LazyColumn and therefore composes only what fits. The tall canvas keeps
 * every section in one frame so the audit can compare neighbours; the short cell then checks the
 * state a phone actually opens with, where most sections legitimately do not exist yet.
 */
class AppearanceAuditRenderTest : RenderTestBase(widthDp = 360, heightDp = HEIGHT) {

    private companion object {
        /** All sections need more than a phone; the tall frame is a ruler, not a viewport. */
        const val HEIGHT = 2600
        // At 2x font the navigation-position panel extends the measured content bottom to
        // 3747.7 dp. Keep a fixed ruler long enough to measure the whole page; the 900 dp
        // scrolling contract is independently exercised by AppearanceScrollRegressionTest.
        const val LARGE_FONT_HEIGHT = 4200

        val WIDTHS = listOf(320, 360, 411, 424, 480)

        /** Top to bottom, exactly the order the page composes them. */
        val ORDER = listOf(
            "appearance.title",
            "appearance.interface",
            "appearance.palettes",
            "appearance.color_mode",
            "appearance.motion",
            "appearance.colors",
            "appearance.color_generation",
            "appearance.navigation_position",
            "appearance.scale",
            "appearance.layout_notice",
            "appearance.gesture",
        )
    }

    // --- fixtures -------------------------------------------------------------------------

    private fun state(
        dark: Boolean = true,
        pageScale: Float = 1.0f,
        maxLines: Int = 4,
        keyColor: Int = 0,
        flClashSeed: Int = 0,
    ) = ColorPaletteUiState(
        uiState = SettingsUiState(
            keyColor = keyColor,
            pageScale = pageScale,
            moduleDescriptionMaxLines = maxLines,
            flClashSeed = flClashSeed,
        ),
        currentColorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
        currentPaletteStyle = PaletteStyle.TonalSpot,
        currentColorSpec = ColorSpec.SpecVersion.SPEC_2025,
    )

    private val actions = ColorPaletteScreenActions(
        onBack = {},
        onSetThemeMode = {},
        onSetMiuixMonet = {},
        onSetKeyColor = {},
        onSetFlClashSeed = {},
        onSetColorMode = {},
        onSetColorStyle = {},
        onSetColorSpec = {},
        onSetEnableBlur = {},
        onSetEnableFloatingBottomBar = {},
        onSetEnableFloatingBottomBarBlur = {},
        onSetEnableNavigationBadge = {},
        onSetEnablePredictiveBack = {},
        onSetEnableSwipeDismiss = {},
        onSetPagerInterceptionMode = {},
        onSetPageScale = {},
        onSetModuleDescriptionMaxLines = {},
    )

    // --- harness --------------------------------------------------------------------------

    private var scene: Scene? = null

    private class Scene(
        val probes: AuditProbes,
        val measurer: TextMeasurer,
        val density: Density,
    )

    @Composable
    private fun auditScope(content: @Composable () -> Unit) {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val probes = remember(density) { AuditProbes(density) }
        SideEffect { scene = Scene(probes, measurer, density) }
        CompositionLocalProvider(
            LocalWorkspaceProbe provides { name, modifier -> modifier.then(probes.node(name)) },
        ) {
            content()
        }
    }

    @Composable
    private fun Frame(skin: UiSkin, dark: Boolean, content: @Composable () -> Unit) {
        val mode = if (dark) ColorMode.DARK else ColorMode.LIGHT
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
            CompositionLocalProvider(
                LocalColorMode provides mode.value,
                // LumiSUTheme takes the skin as a parameter but never installs it; only MainActivity
                // does. Page code that reads LocalUiSkin directly (the FlClash seed row) would
                // otherwise always see Classic.
                LocalUiSkin provides skin,
            ) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    auditScope(content)
                }
            }
        }
    }

    private fun cell(
        name: String,
        widthDp: Int,
        skin: UiSkin,
        fontScale: Float = 1.0f,
        dark: Boolean = true,
        height: Int = HEIGHT,
        gates: (Cell) -> Unit,
        content: @Composable () -> Unit,
    ) {
        scene = null
        paparazzi.at(widthDp = widthDp, heightDp = height, fontScale = fontScale)
        paparazzi.snapshot(name = name) { Frame(skin, dark) { content() } }
        val produced = scene ?: error(name + " rendered without a probe scope")
        val names = produced.probes.names().toList()
        val audit = GeometryAudit(widthDp.toFloat(), height.toFloat())
        gates(Cell(audit, produced, widthDp, height, names))
        assertTrue(name + ": no probe node was recorded", names.isNotEmpty())
        // Under COUI every WorkspaceChoice shares the one choice.coui.trigger key, and this page
        // has four of them, so a duplicate is the component's naming, not a layout fault. The
        // gates below only ever look at appearance.* keys.
        println(
            "AUDIT|" + name + "|" + skin.value + "|" + widthDp + "|" + fontScale + "|" +
                audit.violations().size + "|dup=" + produced.probes.duplicateNames().size +
                "|present=" + names.size,
        )
        if (produced.probes.duplicateNames().isNotEmpty()) {
            println("DUP|" + name + "|" + produced.probes.duplicateNames().joinToString(","))
            println("NAMES|" + name + "|" + names.joinToString(","))
        }
        assertTrue(name + "\n" + audit.report(), !audit.failed())
    }

    private class Cell(
        val audit: GeometryAudit,
        val scene: Scene,
        val widthDp: Int,
        val heightDp: Int,
        private val names: Collection<String>,
    ) {
        val root = AuditBox("root", 0f, 0f, widthDp.toFloat(), heightDp.toFloat())

        fun has(name: String) = name in names

        fun box(name: String) = scene.probes.box(name)

        fun opt(name: String): AuditBox? = if (has(name)) scene.probes.box(name) else null

        fun nest(child: String, parent: String) {
            val outer = opt(parent) ?: return
            val inner = opt(child) ?: return
            audit.childInsideParent(inner, outer)
        }

        fun separate(first: String, second: String) {
            val a = opt(first) ?: return
            val b = opt(second) ?: return
            audit.siblingsDoNotOverlap(a, b)
        }

        fun tap(name: String) {
            val target = opt(name) ?: return
            audit.touchTarget(name, target)
        }

        fun line(name: String, fontSizeSp: Float, lineCount: Int = 1) {
            val target = opt(name) ?: return
            audit.rowHeightIsReadable(name, target, fontSizeSp, lineCount)
        }

        fun inside(vararg nodeNames: String) {
            for (node in nodeNames) {
                val target = opt(node) ?: continue
                if (target.y > heightDp || target.bottom > heightDp + 0.5f) continue
                audit.childInsideParent(target, root)
            }
        }

        fun breath(last: String, bottomBarTopDp: Float, navInsetDp: Float = 0f) {
            val target = opt(last) ?: return
            audit.bottomBreath(target, bottomBarTopDp, navInsetDp)
        }

        fun text(
            name: String,
            content: String,
            style: TextStyle,
            availableWidthDp: Float,
            ellipsized: Boolean = false,
        ) {
            if (!has(name)) return
            audit.textFits(
                name = name,
                text = content,
                style = style,
                measurer = scene.measurer,
                density = scene.density,
                availableWidthDp = availableWidthDp,
                ellipsized = ellipsized,
            )
        }

        fun pageBelowTopBar(pageName: String, barName: String) {
            val page = opt(pageName) ?: return
            val bar = opt(barName) ?: return
            assertTrue(
                pageName + " starts at " + fmt(page.y) + " dp, above the bar bottom " + fmt(bar.bottom) + " dp",
                page.y + 0.5f >= bar.bottom,
            )
            assertTrue(
                pageName + " is " + fmt(page.w) + " dp wide in a " + widthDp + " dp viewport",
                page.w + 0.5f >= widthDp - 0.5f && page.w <= widthDp + 0.5f,
            )
        }

        private fun fmt(value: Float) = "%.1f".format(value)
    }

    // --- gates ----------------------------------------------------------------------------

    /** Prints every measured section, present or missing, so a baseline is one run away. */
    private fun dump(c: Cell) {
        for (name in ORDER) {
            val box = c.opt(name) ?: continue
            println(
                "MEASURE|" + name + "|x=" + "%.1f".format(box.x) + "|y=" + "%.1f".format(box.y) +
                    "|w=" + "%.1f".format(box.w) + "|h=" + "%.1f".format(box.h),
            )
        }
        c.opt("appearance.flclash_seed")?.let {
            println(
                "MEASURE|appearance.flclash_seed|x=" + "%.1f".format(it.x) + "|y=" + "%.1f".format(it.y) +
                    "|w=" + "%.1f".format(it.w) + "|h=" + "%.1f".format(it.h),
            )
        }
        c.opt("appearance.page")?.let {
            println(
                "MEASURE|page|y=" + "%.1f".format(it.y) + "|w=" + "%.1f".format(it.w) +
                    "|h=" + "%.1f".format(it.h),
            )
        }
        c.opt("appearance.topbar")?.let {
            println(
                "MEASURE|topbar|y=" + "%.1f".format(it.y) + "|w=" + "%.1f".format(it.w) +
                    "|h=" + "%.1f".format(it.h),
            )
        }
    }

    private fun pageGates(): (Cell) -> Unit = { c ->
        c.pageBelowTopBar("appearance.page", "appearance.topbar")
        c.inside(*ORDER.toTypedArray())
        // Consecutive sections never grow into each other: the LazyColumn separates them by 14 dp
        // and every section is its own item.
        ORDER.zipWithNext().forEach { (first, second) -> c.separate(first, second) }
        // The FlClash seed row is an extra item between the swatches and the generation panel. It
        // exists only under that theme, so it is gated where it is and skipped where it is not.
        if (c.has("appearance.flclash_seed")) {
            c.separate("appearance.colors", "appearance.flclash_seed")
            c.separate("appearance.flclash_seed", "appearance.color_generation")
        }
        // The section titles are one text line above their control; a collapsed row would show up
        // here before it shows up in a screenshot.
        c.line("appearance.title", 14f, 1)
        c.line("appearance.palettes", 14f, 1)
        c.line("appearance.colors", 14f, 1)
        // The last card must still clear the bottom of the canvas at every width, including the
        // 2.0 font scale where the stack is at its tallest.
        c.breath("appearance.gesture", c.heightDp.toFloat())
        dump(c)
    }

    // --- tests ----------------------------------------------------------------------------

    @Test
    fun allWidths() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in WIDTHS) {
                cell(
                    name = "appearance_" + skin.value + "_" + width,
                    widthDp = width,
                    skin = skin,
                    gates = pageGates(),
                ) { WorkspaceAppearance(state(), actions) }
            }
        }
    }

    @Test
    fun phoneViewport() {
        // The real opening frame: only the top of the list is composed, and that is fine - the
        // gate skips a section that does not exist rather than inventing one.
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            cell(
                name = "appearance_phone_" + skin.value + "_411",
                widthDp = 411,
                skin = skin,
                height = 900,
                gates = pageGates(),
            ) { WorkspaceAppearance(state(), actions) }
        }
    }

    @Test
    fun edgeType() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            cell(
                name = "appearance_font200_" + skin.value + "_360",
                widthDp = 360,
                skin = skin,
                fontScale = 2.0f,
                height = LARGE_FONT_HEIGHT,
                gates = { c ->
                    ORDER.forEach { name ->
                        assertTrue("2x full-page ruler did not compose " + name, c.has(name))
                    }
                    pageGates()(c)
                },
            ) { WorkspaceAppearance(state(), actions) }
        }
    }

    @Test
    fun lightMode() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            cell(
                name = "appearance_light_" + skin.value + "_411",
                widthDp = 411,
                skin = skin,
                dark = false,
                gates = pageGates(),
            ) { WorkspaceAppearance(state(dark = false), actions) }
        }
    }

    @Test
    fun flClashSeedRow() {
        // The extra seed row exists only under the FlClash theme, which is a theme rather than a
        // skin: it installs its own palette, type scale and corners over the Material renderer.
        cell(
            name = "appearance_flclash_411",
            widthDp = 411,
            skin = UiSkin.FlClash,
            gates = { c ->
                pageGates()(c)
                assertTrue("the FlClash seed row is missing", c.has("appearance.flclash_seed"))
                c.inside("appearance.flclash_seed")
            },
        ) { WorkspaceAppearance(state(flClashSeed = 0), actions) }
    }
}
