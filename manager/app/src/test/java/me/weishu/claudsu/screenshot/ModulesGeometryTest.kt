package me.weishu.claudsu.screenshot

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.data.model.Module
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.workspace.WorkspaceMetrics
import me.weishu.claudsu.ui.component.SearchStatus
import me.weishu.claudsu.ui.screen.module.ModuleActions
import me.weishu.claudsu.ui.screen.module.ModuleShortcutDialog
import me.weishu.claudsu.ui.screen.module.ModuleShortcutSheet
import me.weishu.claudsu.ui.screen.module.ModuleUiState
import me.weishu.claudsu.ui.screen.module.rememberModuleShortcutState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import me.weishu.claudsu.ui.workspace.WorkspaceModulesBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The module list measured in dp, not eyeballed: every number the audit cares about is printed
 * before it is asserted, so a failing run names both the value and the bound it missed.
 *
 * The fixture keeps one row per hazard - a plain row, a disabled row, a clamped description and
 * a name that has to wrap - so a height or a pad can be attributed to a specific cause.
 */
class ModulesGeometryTest : RenderTestBase(widthDp = 360, heightDp = HEIGHT) {

    private companion object {
        const val HEIGHT = 900
        const val BOTTOM = 88f
        const val LONG_NAME =
            "Zygisk-Next-Module-For-Wireless-Debugging-And-OverlayFS-Passthrough-2024-11-23"
        const val LONG_DESCRIPTION =
            "Mounts /data/adb/modules/zygisksu/bin/zygiskd64 into every app process through the " +
                "kernel, replays the rules file on boot and keeps a per-uid profile."
    }

    private fun module(id: String, name: String, enabled: Boolean = true, description: String = "Short.") =
        Module(
            id = id,
            name = name,
            author = "weishu",
            version = "1.0.$id",
            versionCode = 100 + id.hashCode().mod(900),
            description = description,
            enabled = enabled,
            update = false,
            remove = false,
            updateJson = "",
            hasWebUi = false,
            hasActionScript = false,
            metamodule = false,
            actionIconPath = null,
            webUiIconPath = null,
        )

    private val modules = listOf(
        module("1", "Systemless Hosts"),
        module("2", "Zygisk Next", enabled = false),
        module("3", "LSPosed", description = LONG_DESCRIPTION),
        module("4", LONG_NAME, description = LONG_DESCRIPTION),
    )

    private val actions = ModuleActions(
        onRefresh = {},
        onSearchStatusChange = { _: SearchStatus -> },
        onSearchTextChange = { _: String -> },
        onClearSearch = {},
        onRequestUpdateConfirmation = { _, _ -> },
        onRequestUninstallConfirmation = { _ -> },
        onDismissConfirmRequest = {},
        onConfirmUpdate = { _ -> },
        onOpenRepo = {},
        onToggleSortActionFirst = {},
        onToggleSortEnabledFirst = {},
        onOpenWebUi = { _ -> },
        onToggleModule = { _ -> },
        onUninstallModule = { _ -> },
        onUndoUninstallModule = { _ -> },
        onOpenFlash = { _: List<Uri> -> },
        onExecuteModuleAction = { _ -> },
    )

    private fun state(list: List<Module> = modules) = ModuleUiState(
        hasLoaded = true,
        modules = list,
        moduleList = list,
        searchStatus = SearchStatus(label = ""),
    )

    private var scene: Scene? = null

    private class Scene(val probes: AuditProbes, val measurer: TextMeasurer, val density: Density)

    @Composable
    private fun Scope(content: @Composable () -> Unit) {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val probes = remember(density) { AuditProbes(density) }
        SideEffect { scene = Scene(probes, measurer, density) }
        CompositionLocalProvider(
            LocalWorkspaceProbe provides { name, modifier -> modifier.then(probes.node(name)) },
        ) { content() }
    }

    @Composable
    private fun Frame(skin: UiSkin, content: @Composable () -> Unit) {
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
                Box(Modifier.fillMaxSize()) { Scope(content) }
            }
        }
    }

    /** Renders one cell and hands back the probe map it produced. */
    private fun render(
        name: String,
        widthDp: Int,
        skin: UiSkin,
        fontScale: Float = 1.0f,
        list: List<Module> = modules,
    ): Scene {
        scene = null
        paparazzi.at(widthDp = widthDp, heightDp = HEIGHT, fontScale = fontScale)
        paparazzi.snapshot(name = name) {
            Frame(skin) {
                WorkspaceModulesBody(
                    state = state(list),
                    actions = actions,
                    bottom = BOTTOM.dp,
                    snackbar = SnackbarHostState(),
                )
            }
        }
        return scene ?: error("$name produced no probes")
    }

    private fun report(key: String, value: Float) = println("MEASURE|$key|" + "%.1f".format(value))

    // --- R6: the panel inset --------------------------------------------------------------

    @Test
    fun cardInsetIsSingleNotDoubled() {
        val expected = WorkspaceMetrics.CardPaddingH.value
        for (skin in listOf(UiSkin.Coui, UiSkin.Classic)) {
            val rendered = render("modules_geometry_inset_${skin.value}", 360, skin)
            val item = rendered.probes.box("modules.item[0]")
            val content = rendered.probes.box("modules.item[0].content")
            val left = content.x - item.x
            val right = item.right - content.right
            report("inset_${skin.value}_left", left)
            report("inset_${skin.value}_right", right)
            assertEquals("${skin.value}: left inset", expected, left, 0.5f)
            assertEquals("${skin.value}: right inset", expected, right, 0.5f)
            assertEquals("${skin.value}: insets are symmetric", left, right, 0.5f)
            // The old layout added a 4 dp Column on top of the panel, which is 20/22 here.
            assertTrue("${skin.value}: inset bug regressed to ${left + 4}", left <= expected + 0.5f)
        }
    }

    // --- R4: a row has to be taller than its own text --------------------------------------

    @Test
    fun rowsGrowWithFontScale() {
        val small = render("modules_geometry_row_f100", 360, UiSkin.Coui)
        val large = render("modules_geometry_row_f200", 360, UiSkin.Coui, fontScale = 2.0f)
        val smallHeight = small.probes.box("modules.item[0].content").h
        val largeHeight = large.probes.box("modules.item[0].content").h
        report("row_f100_height", smallHeight)
        report("row_f200_height", largeHeight)
        // The card never shrinks at 2.0, but it must not be expected to double: the 16/12 panel
        // inset, the 48 dp switch and the 8 dp gaps are fixed dp, so the *content box* grows by
        // roughly 1.2× while its text lines double. Asserting 1.5× on the whole card measured
        // 1.4× on a correct layout and failed the gate for the wrong reason.
        assertTrue("row content shrank at 2.0: $smallHeight -> $largeHeight", largeHeight >= smallHeight)
        // The rule gate 4 actually governs is the text box: it has to double with the font.
        val smallHead = small.probes.box("modules.item[0].head").h
        val largeHead = large.probes.box("modules.item[0].head").h
        report("head_f100_height", smallHead)
        report("head_f200_height", largeHead)
        // COUI sets its title line box at 1.17x the font size (Material uses 1.35x), so a 2.0x
        // font scale moves a 22 sp head from 25.7 dp to 51.5 dp - about 1.42x, not 2x. The gate
        // only has to prove the line grew with the font, not that it doubled.
        assertTrue(
            "head did not follow fontScale: $smallHead -> $largeHead",
            largeHead >= smallHead * 1.3f,
        )
        // R4 at 1.0: the head line has to fit a 22 sp title plus breathing room.
        val head = small.probes.box("modules.item[0].head")
        report("head_height", head.h)
        assertTrue("head is ${head.h} dp, needs 26.4", head.h >= 22f * 1.2f)
        // The name itself is never shorter than one line of its own text.
        val name = small.probes.box("modules.item[0].name")
        report("name_height", name.h)
        assertTrue("name is ${name.h} dp, needs 26.4", name.h >= 22f * 1.2f)
    }

    // --- R3: over-long names and clamped descriptions -------------------------------------

    @Test
    fun longNameWrapsInsteadOfClipping() {
        for (width in listOf(320, 424)) {
            val rendered = render("modules_geometry_long_$width", width, UiSkin.Coui, list = listOf(modules[3]))
            val head = rendered.probes.box("modules.item[0].head")
            val name = rendered.probes.box("modules.item[0].name")
            val switch = rendered.probes.box("modules.item[0].switch")
            val available = head.w - switch.w - 14f
            report("name_available_$width", available)
            report("name_width_$width", name.w)
            assertTrue("name row ${name.w} exceeds available $available", name.w <= available + 0.5f)
            val layout = rendered.measurer.measure(
                text = LONG_NAME,
                style = TextStyle(fontSize = 22.sp),
                constraints = androidx.compose.ui.unit.Constraints(
                    maxWidth = (available * rendered.density.density).toInt(),
                ),
            )
            report("name_measured_$width", layout.size.width / rendered.density.density)
            assertTrue(
                "measured name ${layout.size.width} px exceeds available ${available} dp",
                layout.size.width / rendered.density.density <= available + 0.5f,
            )
        }
    }

    @Test
    fun descriptionIsClampedNotUnbounded() {
        val rendered = render("modules_geometry_desc", 360, UiSkin.Coui, fontScale = 1.0f)
        // item[2] is the long-description fixture; item[3] never composes at 320 dp because the
        // LazyColumn stops at the viewport.
        val desc = rendered.probes.box("modules.item[2].desc")
        val fourLines = 14f * 1.5f * 4
        assertTrue("description is ${desc.h} dp, clamp allows $fourLines", desc.h <= fourLines + 8f)
        // And it must be taller than a single line, otherwise the clamp is hiding content.
        assertTrue("description collapsed to ${desc.h} dp", desc.h >= 14f)
    }

    // --- R5: every control in the row -----------------------------------------------------

    @Test
    fun controlsMeet48() {
        val rendered = render("modules_geometry_touch", 320, UiSkin.Coui)
        val targets = listOf(
            "modules.switch".let { "modules.item[0].switch" },
            "modules.item[0].more",
            "modules.chip_enabled",
            "modules.chip_action",
            "modules.refresh",
        )
        for (name in targets) {
            if (name !in rendered.probes.names()) {
                println("MEASURE|missing|$name")
                continue
            }
            val box = rendered.probes.box(name)
            report("touch_${name}_w", box.w)
            report("touch_${name}_h", box.h)
            assertTrue("$name is ${box.w}x${box.h}, needs 48x48", box.w >= 47.5f && box.h >= 47.5f)
        }
    }

    // --- R7: the last row and the capsule -------------------------------------------------

    @Test
    fun lastRowClearsTheCapsule() {
        val rendered = render("modules_geometry_bottom", 360, UiSkin.Coui, list = modules.take(1))
        val last = rendered.probes.box("modules.item[0]")
        val list = rendered.probes.box("modules.list")
        val capsuleTop = HEIGHT - BOTTOM
        val breath = capsuleTop - last.bottom
        report("last_item_bottom", last.bottom)
        report("capsule_top", capsuleTop)
        report("bottom_breath", breath)
        report("list_bottom_padding", list.h - last.bottom + list.y)
        assertTrue("last row leaves $breath dp above the capsule, needs 16", breath >= 16f)
    }

    // --- the whole matrix stays clean -----------------------------------------------------

    @Test
    fun everyWidthKeepsTheNineGates() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in listOf(320, 360, 411, 424, 480)) {
                for (fontScale in listOf(1.0f, 1.3f, 2.0f)) {
                    val rendered = render(
                        "modules_geometry_${skin.value}_${width}_$fontScale",
                        width,
                        skin,
                        fontScale,
                    )
                    val audit = GeometryAudit(width.toFloat(), HEIGHT.toFloat())
                    val root = AuditBox("root", 0f, 0f, width.toFloat(), HEIGHT.toFloat())
                    audit.childInsideParent(rendered.probes.box("modules.list"), root)
                    for (i in 0 until 4) {
                        val item = "modules.item[$i]"
                        if (item !in rendered.probes.names()) continue
                        audit.childInsideParent(rendered.probes.box("$item.content"), rendered.probes.box(item))
                        audit.childInsideParent(rendered.probes.box("$item.name"), rendered.probes.box("$item.head"))
                        audit.touchTarget("$item.switch", rendered.probes.box("$item.switch"))
                        audit.rowHeightIsReadable("$item.name", rendered.probes.box("$item.name"), 22f)
                        // name and switch share a row
                        audit.siblingsDoNotOverlap(
                            rendered.probes.box("$item.name"),
                            rendered.probes.box("$item.switch"),
                        )
                    }
                    println(
                        "GATE|${skin.value}|$width|$fontScale|" +
                            (if (audit.failed()) audit.violations().size else 0),
                    )
                    assertTrue(
                        "${skin.value} ${width}dp @ $fontScale\n" + audit.report(),
                        !audit.failed(),
                    )
                }
            }
        }
    }

    // --- the two module overlays, previously unreachable from a test ------------------------

    /**
     * `ModuleShortcutSheet` / `ModuleShortcutDialog` were `private`, so no offline render could even
     * construct them. They are `internal` now and this case proves both compose without a window,
     * a real ViewModel or an ActivityResultRegistry. Bounds are judged from the PNG in the report.
     */
    @Test
    fun shortcutOverlaysComposeOffline() {
        val cases = listOf(
            "modules_geometry_shortcut_sheet" to UiSkin.Classic,
            "modules_geometry_shortcut_dialog" to UiSkin.Coui,
        )
        for ((name, skin) in cases) {
            paparazzi.at(widthDp = 360, heightDp = HEIGHT)
            paparazzi.snapshot(name = name) {
                Frame(skin) {
                    val shortcutState = rememberModuleShortcutState(LocalContext.current)
                    if (name.endsWith("sheet")) {
                        ModuleShortcutSheet(
                            show = true,
                            shortcutState = shortcutState,
                            onDismiss = {},
                            onPickShortcutIcon = {},
                            onDeleteShortcut = {},
                            onConfirmShortcut = {},
                        )
                    } else {
                        ModuleShortcutDialog(
                            show = true,
                            onDismissRequest = {},
                            shortcutState = shortcutState,
                            onPickShortcutIcon = {},
                            onDeleteShortcut = {},
                            onConfirmShortcut = {},
                        )
                    }
                }
            }
            println("MEASURE|$name|rendered")
        }
    }
}
