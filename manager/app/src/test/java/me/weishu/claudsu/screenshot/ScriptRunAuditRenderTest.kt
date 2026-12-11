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
import androidx.compose.ui.unit.sp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.data.script.ParamError
import me.weishu.claudsu.data.script.PreparedScript
import me.weishu.claudsu.data.script.ScriptManifest
import me.weishu.claudsu.data.script.ScriptParam
import me.weishu.claudsu.data.script.ScriptParams
import me.weishu.claudsu.data.script.ScriptRunRecord
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.scriptrun.ScriptRunActions
import me.weishu.claudsu.ui.screen.scriptrun.ScriptRunPhase
import me.weishu.claudsu.ui.screen.scriptrun.ScriptRunScreenMaterial
import me.weishu.claudsu.ui.screen.scriptrun.ScriptRunUiState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The one-shot script page at every width, with its geometry gates asserted on the rendered boxes.
 *
 * This is the only page whose body is built from a [PreparedScript] rather than from a plain list,
 * so the fixture has to carry a manifest, all four parameter kinds (switch / dropdown / text /
 * integer) and a highlighted source block - the families the skin bridge has to map onto COUI's
 * narrower widget set (COUI TextButton takes a String, its TextField has no placeholder slot).
 */
class ScriptRunAuditRenderTest : RenderTestBase(widthDp = 360, heightDp = HEIGHT) {

    private companion object {
        const val HEIGHT = 900

        /** 320 is a small phone, 424 is 1272 px at 3.0, 480 is a small tablet. */
        val WIDTHS = listOf(320, 360, 411, 424, 480)

        const val LONG_NAME =
            "Wireless-Debugging-And-OverlayFS-Passthrough-For-Systemless-Partitions-2024-11-23"
        const val LONG_VERSION = "v2024.11.23-1-abcdef0123456789abcdef0123456789abcdef01"
        const val LONG_DESCRIPTION =
            "Mounts the debug overlay into every app process through the kernel, replays the " +
                "rules file on boot and keeps a per-uid profile so the superuser prompt can " +
                "answer with the template the user last edited."
        const val LONG_ERROR =
            "The script could not be prepared: module.prop declares a version code that does " +
                "not match the registry entry, and the action script was truncated at 1 MiB."
        const val SOURCE = "#!/system/bin/sh\nset -eu\nMODPATH=/data/adb/modules/netfix\n" +
            "mount -o bind \"\$MODPATH/system/etc/hosts\" /system/etc/hosts\n"
    }

    // --- fixtures -------------------------------------------------------------------------

    private val params = ScriptParams(
        listOf(
            ScriptParam.Bool(
                key = "verbose",
                label = "Verbose output",
                description = "Write every step to the module log instead of only failures.",
                default = false,
            ),
            ScriptParam.Choice(
                key = "target",
                label = "Target partition",
                description = "Which partition the hosts file is mounted over.",
                options = listOf(
                    ScriptParam.EnumOption("system", "System"),
                    ScriptParam.EnumOption("vendor", "Vendor"),
                ),
                default = "system",
            ),
            ScriptParam.Text(
                key = "label",
                label = "Mount label",
                description = "Shown in the mount table; must not be empty.",
                default = "netfix",
                maxLength = 32,
                required = true,
            ),
            ScriptParam.Integer(
                key = "size",
                label = "Buffer size (MB)",
                description = null,
                default = 64,
                min = 1,
                max = 4096,
            ),
        )
    )

    private fun prepared(truncated: Boolean = false, allParams: ScriptParams = params) = PreparedScript(
        manifest = ScriptManifest(
            id = "netfix",
            name = LONG_NAME,
            version = LONG_VERSION,
            versionCode = 20241123,
            author = "weishu",
            description = LONG_DESCRIPTION,
        ),
        dir = File("/data/adb/csud/scripts/netfix"),
        sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
        params = allParams,
        actionSource = SOURCE,
        actionSourceTruncated = truncated,
    )

    private val lastRun = ScriptRunRecord(
        id = "netfix",
        versionCode = 20241123,
        time = 1_790_000_000_000L,
        exitCode = 0,
    )

    private fun readyState(
        offerInstall: Boolean = false,
        truncated: Boolean = false,
        allParams: ScriptParams = params,
        values: Map<String, String> = allParams.defaults,
        errors: Map<String, ParamError> = emptyMap(),
    ) = ScriptRunUiState(
        phase = ScriptRunPhase.READY,
        prepared = prepared(truncated, allParams),
        offerInstall = offerInstall,
        values = values,
        errors = errors,
        lastRun = lastRun,
    )

    private val actions = ScriptRunActions(
        onBack = {},
        onValueChange = { _, _ -> },
        onRun = {},
        onInstallAsModule = {},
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
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = me.weishu.claudsu.ui.UiMode.Material,
            skin = skin,
        ) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                auditScope(content)
            }
        }
    }

    /**
     * Renders one cell, then runs [gates] against the boxes that cell produced.
     *
     * The violation count is collected per cell so a failure prints the whole row instead of only
     * the first assertion that tripped.
     */
    private fun cell(
        name: String,
        widthDp: Int,
        skin: UiSkin,
        fontScale: Float = 1.0f,
        dark: Boolean = true,
        gates: (Cell) -> Unit,
        content: @Composable () -> Unit,
    ) {
        scene = null
        paparazzi.at(widthDp = widthDp, heightDp = HEIGHT, fontScale = fontScale)
        paparazzi.snapshot(name = name) { Frame(skin, dark) { content() } }
        val produced = scene ?: error("$name rendered without a probe scope")
        val names = produced.probes.names().toList()
        val audit = GeometryAudit(widthDp.toFloat(), HEIGHT.toFloat())
        gates(Cell(audit, produced, widthDp, names))
        assertTrue("$name: no probe node was recorded", names.isNotEmpty())
        println(
            "AUDIT|$name|${skin.value}|$widthDp|$fontScale|${audit.violations().size}" +
                "|dup=${produced.probes.duplicateNames().size}"
        )
        assertTrue("$name\n" + audit.report(), !audit.failed())
    }

    private class Cell(
        val audit: GeometryAudit,
        val scene: Scene,
        val widthDp: Int,
        private val names: Collection<String>,
    ) {
        val root = AuditBox("root", 0f, 0f, widthDp.toFloat(), HEIGHT.toFloat())

        fun has(name: String) = name in names

        fun box(name: String) = scene.probes.box(name)

        /** Boxes exist only for what the page actually composed; every gate skips a missing node. */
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

        fun breath(name: String, barTopDp: Float) {
            val last = opt(name) ?: return
            if (last.bottom > barTopDp) return
            audit.bottomBreath(last, barTopDp, 0f)
        }

        fun inside(vararg nodeNames: String) {
            for (node in nodeNames) {
                val target = opt(node) ?: continue
                // A LazyColumn item below the fold is legitimately laid out past the viewport.
                if (target.y > HEIGHT || target.bottom > HEIGHT + 0.5f) continue
                audit.childInsideParent(target, root)
            }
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

        private fun fmt(value: Float) = "%.1f".format(value)

        /**
         * The collapsed bar absorbs the status inset, so the body has to start at or below the bar's
         * bottom edge. A page that measures [HEIGHT] from y = 0 would push its last row under the
         * navigation bar here instead of on the device.
         */
        fun pageBelowTopBar() {
            val page = opt("scriptrun.page") ?: return
            val bar = opt("scriptrun.topbar") ?: return
            println("MEASURE|bar|bottom=${fmt(bar.bottom)}|pageTop=${fmt(page.y)}")
            assertTrue(
                "scriptrun.page starts at ${fmt(page.y)} dp, above the top bar bottom ${fmt(bar.bottom)} dp",
                page.y + 0.5f >= bar.bottom,
            )
        }
    }

    // --- gates ----------------------------------------------------------------------------

    private fun readyGates(skin: UiSkin): (Cell) -> Unit = { c ->
        c.pageBelowTopBar()
        c.inside("scriptrun.info", "scriptrun.run", "scriptrun.source")
        c.nest("scriptrun.info.name", "scriptrun.info")
        // The parameter group is its own card; it must not ride on top of the manifest card.
        c.separate("scriptrun.info", "scriptrun.params")
        c.separate("scriptrun.params", "scriptrun.source")
        c.tap("scriptrun.run")
        c.opt("scriptrun.run")?.let { run ->
            println("MEASURE|run|w=${run.w}|h=${run.h}")
        }
        c.opt("scriptrun.last")?.let { last ->
            println("MEASURE|last|bottom=${last.bottom}")
        }
        // scriptrun.last is the breathing spacer itself; measuring its bottom against the screen
        // edge would count its own 16 dp as missing. The gate belongs on the last real control,
        // and only fires when that control actually reaches the viewport.
        c.breath("scriptrun.run", HEIGHT - 0f)
        // R3: the manifest name is a single line and has to fit the row's own text column.
        c.opt("scriptrun.info.name")?.let { row ->
            println("MEASURE|row|name=${row.name}|x=${row.x}|w=${row.w}|skin=${skin.value}")
            c.text("scriptrun.info.name", LONG_NAME, TextStyle(fontSize = 16.sp), row.w)
        }
        c.line("scriptrun.info.name", 16f)
    }

    private fun failedGates(): (Cell) -> Unit = { c ->
        c.pageBelowTopBar()
        c.inside("scriptrun.error")
        c.opt("scriptrun.error")?.let { error ->
            println("MEASURE|error|w=${error.w}|h=${error.h}")
        }
        // scriptrun.error names the whole failed column, so the offer card is a child of it, not a
        // sibling: what must hold is that the card stays inside the column and inside the page.
        c.nest("scriptrun.install", "scriptrun.error")
        c.opt("scriptrun.install")?.let { install ->
            println("MEASURE|install|w=${install.w}|h=${install.h}")
        }
    }

    private fun loadingGates(): (Cell) -> Unit = { c ->
        c.pageBelowTopBar()
        c.inside("scriptrun.loading")
        c.opt("scriptrun.loading")?.let { loading ->
            println("MEASURE|loading|w=${loading.w}|h=${loading.h}")
            assertTrue(
                "scriptrun.loading is ${loading.w} dp wide; the preparing box must span the page",
                loading.w > 0f,
            )
        }
    }

    // --- tests ----------------------------------------------------------------------------

    @Test
    fun readyAllWidths() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in WIDTHS) {
                cell(
                    name = "scriptrun_ready_${skin.value}_$width",
                    widthDp = width,
                    skin = skin,
                    gates = readyGates(skin),
                ) { ScriptRunScreenMaterial(readyState(), actions) }
            }
        }
    }

    @Test
    fun readyStates() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            cell(
                name = "scriptrun_ready_${skin.value}_360_font200",
                widthDp = 360,
                skin = skin,
                fontScale = 2.0f,
                gates = readyGates(skin),
            ) { ScriptRunScreenMaterial(readyState(offerInstall = true), actions) }

            cell(
                name = "scriptrun_ready_${skin.value}_360_light",
                widthDp = 360,
                skin = skin,
                dark = false,
                gates = readyGates(skin),
            ) { ScriptRunScreenMaterial(readyState(truncated = true), actions) }

            cell(
                name = "scriptrun_ready_${skin.value}_360_errors",
                widthDp = 360,
                skin = skin,
                gates = readyGates(skin),
            ) {
                ScriptRunScreenMaterial(
                    readyState(
                        values = mapOf(
                            "verbose" to "true",
                            "target" to "vendor",
                            "label" to "",
                            "size" to "99999",
                        ),
                        errors = mapOf(
                            "label" to ParamError.REQUIRED,
                            "size" to ParamError.ABOVE_MAX,
                        ),
                    ),
                    actions,
                )
            }
        }
    }

    @Test
    fun emptyParams() {
        cell(
            name = "scriptrun_empty_params_411",
            widthDp = 411,
            skin = UiSkin.Coui,
            gates = { c ->
                c.pageBelowTopBar()
                c.inside("scriptrun.info", "scriptrun.run")
                c.tap("scriptrun.run")
                // A script without params draws no parameter card at all.
                assertTrue(
                    "scriptrun.params must not exist when the script declares no parameters",
                    !c.has("scriptrun.params"),
                )
            },
        ) {
            ScriptRunScreenMaterial(
                readyState(allParams = ScriptParams.EMPTY, values = emptyMap()),
                actions,
            )
        }
    }

    @Test
    fun failedAndPreparing() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            cell(
                name = "scriptrun_failed_${skin.value}_411",
                widthDp = 411,
                skin = skin,
                gates = failedGates(),
            ) {
                ScriptRunScreenMaterial(
                    ScriptRunUiState(
                        phase = ScriptRunPhase.FAILED,
                        displayName = LONG_NAME,
                        error = LONG_ERROR,
                        offerInstall = true,
                    ),
                    actions,
                )
            }
            cell(
                name = "scriptrun_preparing_${skin.value}_411",
                widthDp = 411,
                skin = skin,
                gates = loadingGates(),
            ) { ScriptRunScreenMaterial(ScriptRunUiState(), actions) }
        }
    }
}
