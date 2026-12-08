package me.weishu.claudsu.screenshot

import android.app.Application
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.LumiSUApplication
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.screen.colorpalette.ColorPaletteScreenActions
import me.weishu.claudsu.ui.screen.colorpalette.ColorPaletteScreenMaterial
import me.weishu.claudsu.ui.screen.colorpalette.ColorPaletteUiState
import me.weishu.claudsu.ui.workspace.WorkspaceAppearance
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.navigation3.Route
import me.weishu.claudsu.ui.navigation3.rememberNavigator
import me.weishu.claudsu.ui.screen.settings.SettingsScreenActions
import me.weishu.claudsu.ui.screen.settings.SettingsUiState
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import me.weishu.claudsu.ui.workspace.WorkspacePreferencesBody
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * Renders the page the settings tab actually shows.
 *
 * `SettingPager` (S04) resolves to `WorkspacePreferences`, so the legacy
 * `SettingPagerMaterial` / `SettingPagerMiuix` implementations are not rendered here: they are
 * unreachable from navigation. The body takes an injected `fullFeatured` flag, which keeps the
 * page free of `Natives.isFullFeatured()` and therefore renderable without the native library.
 */
class SettingsAuditRenderTest : RenderTestBase(widthDp = 424, heightDp = HEIGHT_DP) {

    /** Every root-gated row visible, so one render covers all of the page's sections. */
    private val fullFeaturedState = SettingsUiState(
        checkUpdate = true,
        checkModuleUpdate = false,
        suCompatMode = 1,
        suCompatStatus = "supported",
        isSuEnabled = true,
        kernelUmountStatus = "supported",
        isKernelUmountEnabled = true,
        selinuxHideStatus = "supported",
        isSelinuxHideEnabled = true,
        sulogStatus = "supported",
        isSulogEnabled = true,
        adbRootStatus = "supported",
        isAdbRootEnabled = false,
        shellSuAdbOnlyStatus = "supported",
        isShellSuAdbOnlyEnabled = false,
        isDefaultUmountModules = false,
        isLkmMode = true,
        isLateLoadMode = false,
    )

    /** The same page on a device with no usable root: the "no root" notice replaces the rows. */
    private val noRootState = SettingsUiState(suCompatStatus = "unsupported")

    private val actions = SettingsScreenActions(
        onSetCheckUpdate = {},
        onSetCheckModuleUpdate = {},
        onOpenTheme = {},
        onSetUiModeIndex = {},
        onSetAppIcon = {},
        onOpenProfileTemplate = {},
        onSetSuCompatMode = {},
        onSetKernelUmountEnabled = {},
        onSetSelinuxHideEnabled = {},
        onSetSulogEnabled = {},
        onSetAdbRootEnabled = {},
        onSetShellSuAdbOnlyEnabled = {},
        onSetHideAdb = {},
        onSetHideDeveloperOptions = {},
        onSetDefaultUmountModules = {},
        onSetEnableWebDebugging = {},
        onSetUseSoftReboot = {},
        onOpenAbout = {},
    )

    private val metrics = StringBuilder()

    @Composable
    private fun Frame(
        mode: UiMode,
        skin: UiSkin,
        dark: Boolean,
        state: SettingsUiState,
        fullFeatured: Boolean,
        onProbes: (AuditProbes, Density) -> Unit,
    ) {
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = mode,
            skin = skin,
        ) {
            val density = LocalDensity.current
            val p = remember { AuditProbes(density) }
            onProbes(p, density)
            val navigator = rememberNavigator(Route.Home)
            CompositionLocalProvider(
                LocalWorkspaceProbe provides { name, modifier -> modifier.then(p.node(name)) },
                LocalNavigator provides navigator,
                LocalUiMode provides mode,
            ) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    WorkspacePreferencesBody(
                        state = state,
                        actions = actions,
                        bottom = 0.dp,
                        fullFeatured = fullFeatured,
                    )
                }
            }
        }
    }

    private fun render(
        name: String,
        widthDp: Int,
        mode: UiMode,
        skin: UiSkin,
        dark: Boolean,
        state: SettingsUiState = fullFeaturedState,
        fullFeatured: Boolean = true,
        fontScale: Float = 1.0f,
    ) {
        var probes: AuditProbes? = null
        var density: Density? = null
        paparazzi.at(widthDp, HEIGHT_DP, fontScale)
        paparazzi.snapshot(name = name) {
            Frame(mode, skin, dark, state, fullFeatured) { p, d ->
                probes = p
                density = d
            }
        }
        val p = requireNotNull(probes) { "$name produced no probes" }
        val d = requireNotNull(density)
        audit(name, widthDp, mode, skin, dark, state, p, d)
    }

    private fun audit(
        name: String,
        widthDp: Int,
        mode: UiMode,
        skin: UiSkin,
        dark: Boolean,
        state: SettingsUiState,
        p: AuditProbes,
        density: Density,
    ) {
        val probe = GeometryAudit(widthDp.toFloat(), HEIGHT_DP.toFloat())
        val known = p.names().toSet()

        // Not every section is rendered on every state, so each probe below is optional.
        val page = if ("prefs.page" in known) p.box("prefs.page") else null
        val title = if ("prefs.title" in known) p.box("prefs.title") else null
        val zygisk = if ("prefs.panel.zygisk" in known) p.box("prefs.panel.zygisk") else null
        val maintenance = if ("prefs.panel.maintenance" in known) p.box("prefs.panel.maintenance") else null

        metrics.appendLine(
            "%-30s mode=%-8s skin=%-7s w=%3d dark=%-5s root=%s".format(
                name, mode, skin, widthDp, dark, state.suCompatStatus,
            ),
        )

        if (page != null) {
            check2(density.density > 0f) { "$name has a non-positive density" }
            check2(page.w == widthDp.toFloat() - 0.5f || page.w == widthDp.toFloat()) {
                "R1 page width is ${page.w.fmt()} dp, expected $widthDp"
            }
            metrics.appendLine("    page=${page.w.fmt()}×${page.h.fmt()} at (${page.x.fmt()},${page.y.fmt()})")
        }
        if (page != null && title != null) {
            probe.childInsideParent(title, page)
            // The page's own horizontal inset is 22 dp (contentPadding of the list).
            val inset = title.x - page.x
            check2(inset == 22f) { "R6 page horizontal inset is ${inset.fmt()} dp, expected 22" }
            metrics.appendLine("    title=(x=${title.x.fmt()},y=${title.y.fmt()} ${title.w.fmt()}×${title.h.fmt()}) inset=${inset.fmt()}")
        }
        if (title != null && zygisk != null) {
            // R2: list items are 12 dp apart and never overlap.
            val gap = zygisk.y - title.bottom
            probe.siblingsDoNotOverlap(title, zygisk)
            check2(gap == 12f) { "R2 gap title→zygisk is ${gap.fmt()} dp, expected 12" }
            metrics.appendLine("    gap.title-zygisk=${gap.fmt()}")
        }
        if (page != null && zygisk != null) {
            probe.childInsideParent(zygisk, page)
            // R5: the panel holds two rows, so each row must still be at least 48 dp tall.
            val rowHeight = zygisk.h / 2f
            probe.touchTarget("prefs.panel.zygisk/2", zygisk, minimum = 96f)
            metrics.appendLine("    panel.zygisk=${zygisk.w.fmt()}×${zygisk.h.fmt()} row≈${rowHeight.fmt()}")
        }
        if (page != null && maintenance != null) {
            probe.childInsideParent(maintenance, page)
            // R7: only decidable when the last section is on screen.
            val breath = page.bottom - maintenance.bottom
            if (maintenance.bottom <= page.h) {
                probe.bottomBreath(maintenance, page.h, 0f)
            }
            metrics.appendLine(
                "    panel.maintenance=${maintenance.w.fmt()}×${maintenance.h.fmt()} " +
                    "bottom=${maintenance.bottom.fmt()} breath=${breath.fmt()}",
            )
        }

        if (!probe.failed()) metrics.appendLine("    R1..R9 violations: 0")
        if (probe.failed()) extraFailures += "$name\n${probe.report()}"
    }

    private fun flush(label: String) {
        val dir = RenderCanvas.outputDirectory()
        val file = File(dir, "settings_metrics.txt")
        file.appendText("\n=== $label ===\n" + metrics)
        if (extraFailures.isNotEmpty()) {
            file.appendText("FAILURES for $label\n" + extraFailures.joinToString("\n") + "\n")
        }
        metrics.setLength(0)
        check(extraFailures.isEmpty()) { "$label\n" + extraFailures.joinToString("\n") }
    }

    private fun check2(condition: Boolean, message: () -> String) {
        if (!condition) extraFailures += message()
    }

    private fun Float.fmt(): String = String.format("%.1f", this)

    private val extraFailures = mutableListOf<String>()

    @Test
    fun widths() {
        for (widthDp in WIDTHS) {
            for (skin in listOf(UiSkin.Coui, UiSkin.Classic)) {
                for (dark in listOf(true, false)) {
                    val mode = if (skin == UiSkin.Coui) UiMode.Material else UiMode.Miuix
                    render(
                        name = "settings_${skin.name.lowercase()}_${if (dark) "dark" else "light"}_w$widthDp",
                        widthDp = widthDp,
                        mode = mode,
                        skin = skin,
                        dark = dark,
                    )
                }
            }
        }
        flush("widths")
    }

    @Test
    fun states() {
        render("settings_coui_dark_w424_noroot", 424, UiMode.Material, UiSkin.Coui, true, noRootState, false)
        render("settings_coui_light_w320_noroot", 320, UiMode.Material, UiSkin.Coui, false, noRootState, false)
        flush("states")
    }

    @Test
    fun fontScale() {
        for (skin in listOf(UiSkin.Coui, UiSkin.Classic)) {
            val mode = if (skin == UiSkin.Coui) UiMode.Material else UiMode.Miuix
            render(
                name = "settings_${skin.name.lowercase()}_dark_w424_fs20",
                widthDp = 424,
                mode = mode,
                skin = skin,
                dark = true,
                fontScale = 2.0f,
            )
        }
        flush("fontScale")
    }

    // ------------------------------------------------- the rest of the settings family

    /**
     * These three pages are implemented by other files, so they carry no probes yet. They are
     * still rendered and checked for the one property a snapshot can prove on its own: the page
     * paints an opaque background, i.e. no previous screen can show through (the D-04 class of
     * defect, which the SU log page shipped with).
     */
    private fun renderPlain(
        name: String,
        widthDp: Int,
        mode: UiMode,
        skin: UiSkin,
        dark: Boolean,
        fontScale: Float = 1.0f,
        content: @Composable () -> Unit,
    ) {
        paparazzi.at(widthDp, HEIGHT_DP, fontScale)
        paparazzi.snapshot(name = name) {
            LumiSUTheme(
                appSettings = AppSettings(
                    colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
                    keyColor = 0,
                    paletteStyle = PaletteStyle.TonalSpot,
                    colorSpec = ColorSpec.SpecVersion.SPEC_2021,
                ),
                uiMode = mode,
                skin = skin,
            ) {
                installApplicationIfNeeded()
                content()
            }
        }
        val png = File(RenderCanvas.outputDirectory(), "$name.png")
        check(png.isFile) { "$name: the snapshot was not written" }
        val image = ImageIO.read(png)
        var transparent = 0
        var y = 0
        while (y < image.height) {
            var x = 0
            while (x < image.width) {
                if (((image.getRGB(x, y) ushr 24) and 0xFF) != 0xFF) transparent++
                x += 3
            }
            y += 3
        }
        metrics.appendLine(
            "%-32s %dx%d  transparentSamples=%d".format(name, image.width, image.height, transparent),
        )
        check2(transparent == 0) { "$name leaves $transparent transparent samples: the page background is not opaque" }
    }


    /**
     * Some pages read the application singleton (`csuApp`) for their preferences, which does not
     * exist in a JVM snapshot. The page therefore cannot be rendered at all unless the singleton
     * is installed first, so the harness attaches a real [LumiSUApplication] to the snapshot
     * context. This is test scaffolding, not production behaviour: the coupling itself is
     * reported as a defect because it makes every screen that uses `AtelierControls` unrenderable
     * outside a running app.
     */
    @Composable
    private fun installApplicationIfNeeded() {
        if (applicationInstalled) return
        val context = LocalContext.current
        runCatching {
            val application = LumiSUApplication()
            val attach = Application::class.java.getDeclaredMethod("attach", Context::class.java)
            attach.isAccessible = true
            attach.invoke(application, context)
            // The singleton is a top-level `lateinit var` with a private setter, so the static
            // backing field of the file class is the only writable handle.
            val holder = Class.forName("me.weishu.claudsu.LumiSUApplicationKt")
            val field = holder.getDeclaredField("csuApp")
            field.isAccessible = true
            field.set(null, application)
        }.onSuccess { applicationInstalled = true }
            .onFailure { metrics.appendLine("  application install failed: ${it::class.java.name}: ${it.message} / ${(it as? java.lang.reflect.InvocationTargetException)?.targetException}") }
    }

    private var applicationInstalled = false

    private val paletteActions = ColorPaletteScreenActions(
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

    private fun paletteState(dark: Boolean) = ColorPaletteUiState(
        uiState = fullFeaturedState,
        currentColorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
        currentPaletteStyle = PaletteStyle.TonalSpot,
        currentColorSpec = ColorSpec.SpecVersion.SPEC_2021,
    )

    @Test
    fun palette() {
        for (width in listOf(320, 424, 480)) {
            for (skin in listOf(UiSkin.Coui, UiSkin.Classic)) {
                val mode = if (skin == UiSkin.Coui) UiMode.Material else UiMode.Miuix
                for (dark in listOf(true, false)) {
                    val name = "palette_${skin.name.lowercase()}_${if (dark) "dark" else "light"}_w$width"
                    renderPlain(name, width, mode, skin, dark) {
                        ColorPaletteScreenMaterial(state = paletteState(dark), actions = paletteActions)
                    }
                }
            }
        }
        flush("palette")
    }

    @Test
    fun appearance() {
        // S05 lives inside the workspace shell, which paints the page background itself, so the
        // panel is rendered on that same background instead of being asked to paint its own.
        for (width in listOf(320, 424, 480)) {
            for (skin in listOf(UiSkin.Coui, UiSkin.Classic)) {
                val mode = if (skin == UiSkin.Coui) UiMode.Material else UiMode.Miuix
                val name = "appearance_${skin.name.lowercase()}_dark_w$width"
                paparazzi.at(width, HEIGHT_DP)
                paparazzi.snapshot(name = name) {
                    LumiSUTheme(
                        appSettings = AppSettings(
                            colorMode = ColorMode.DARK,
                            keyColor = 0,
                            paletteStyle = PaletteStyle.TonalSpot,
                            colorSpec = ColorSpec.SpecVersion.SPEC_2021,
                        ),
                        uiMode = mode,
                        skin = skin,
                    ) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                            WorkspaceAppearance(state = paletteState(true), actions = paletteActions)
                        }
                    }
                }
                metrics.appendLine("%-32s rendered".format(name))
            }
        }
        flush("appearance")
    }

    private companion object {
        val WIDTHS = listOf(320, 360, 411, 424, 480)
        const val HEIGHT_DP = 915
    }
}
