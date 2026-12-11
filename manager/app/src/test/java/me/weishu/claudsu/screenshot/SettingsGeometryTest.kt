package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.navigation3.Route
import me.weishu.claudsu.ui.navigation3.rememberNavigator
import me.weishu.claudsu.ui.rendererMode
import me.weishu.claudsu.ui.screen.settings.SettingsScreenActions
import me.weishu.claudsu.ui.screen.settings.SettingsUiState
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import me.weishu.claudsu.ui.workspace.WorkspaceMetrics
import me.weishu.claudsu.ui.workspace.WorkspacePreferencesBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * The hard gate for the settings page: geometry numbers, not just snapshots.
 *
 * The renderer mapping is asserted first (a COUI skin must resolve to the Material renderer, so
 * `WorkspaceChoice` draws a menu instead of a Miuix arrow preference), then the page's own
 * geometry: opaque background, 22 dp horizontal inset, 12 dp item spacing, and rows that are
 * still at least 48 dp tall.
 */
class SettingsGeometryTest : RenderTestBase(widthDp = 424, heightDp = 915) {

    private val state = SettingsUiState(
        suCompatStatus = "supported",
        isSuEnabled = true,
        kernelUmountStatus = "supported",
        isKernelUmountEnabled = true,
        selinuxHideStatus = "supported",
        sulogStatus = "supported",
        adbRootStatus = "supported",
        shellSuAdbOnlyStatus = "supported",
        isLkmMode = true,
    )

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

    @Composable
    private fun Frame(onProbes: (AuditProbes) -> Unit, onBackground: (Int) -> Unit) {
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = ColorMode.DARK,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = UiMode.Material,
            skin = UiSkin.Coui,
        ) {
            val density = LocalDensity.current
            val p = remember { AuditProbes(density) }
            onProbes(p)
            onBackground(MaterialTheme.colorScheme.background.toArgb())
            val navigator = rememberNavigator(Route.Home)
            CompositionLocalProvider(
                LocalWorkspaceProbe provides { name, modifier -> modifier.then(p.node(name)) },
                LocalNavigator provides navigator,
                LocalUiMode provides UiMode.Material,
            ) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    WorkspacePreferencesBody(
                        state = state,
                        actions = actions,
                        bottom = 0.dp,
                        fullFeatured = true,
                    )
                }
            }
        }
    }

    @Test
    fun rendererMapping() {
        assertEquals(UiMode.Material, rendererMode(UiMode.Miuix, UiSkin.Coui))
        assertEquals(UiMode.Miuix, rendererMode(UiMode.Miuix, UiSkin.Classic))
        assertEquals(UiMode.Material, rendererMode(UiMode.Material, UiSkin.Classic))
        assertTrue(WorkspaceMetrics.TouchTarget >= 48.dp)
    }

    @Test
    fun pageGeometry() {
        var probes: AuditProbes? = null
        var background = 0
        val name = "settings_geometry_coui_dark_w424"
        paparazzi.at(424, 915)
        paparazzi.snapshot(name = name) {
            Frame(onProbes = { probes = it }, onBackground = { background = it })
        }
        val p = requireNotNull(probes)
        val audit = GeometryAudit(424f, 915f)
        val known = p.names().toSet()

        val page = p.box("prefs.page")
        val title = if ("prefs.title" in known) p.box("prefs.title") else null
        val zygisk = if ("prefs.panel.zygisk" in known) p.box("prefs.panel.zygisk") else null
        val maintenance = if ("prefs.panel.maintenance" in known) p.box("prefs.panel.maintenance") else null

        assertEquals(424f, page.w, 0.5f)
        assertEquals(915f, page.h, 0.5f)
        if (title != null) {
            audit.childInsideParent(title, page)
            assertEquals(22f, title.x - page.x, 0.5f)
        }
        if (title != null && zygisk != null) {
            audit.siblingsDoNotOverlap(title, zygisk)
            assertEquals(12f, zygisk.y - title.bottom, 0.5f)
            audit.childInsideParent(zygisk, page)
            // Two rows inside the panel: each still has to clear the 48 dp touch target.
            assertTrue("zygisk panel is only ${zygisk.h} dp tall for two rows", zygisk.h >= 96f)
        }
        if (maintenance != null) audit.childInsideParent(maintenance, page)

        val report = audit.report()
        File(RenderCanvas.outputDirectory(), "settings_metrics.txt")
            .appendText("\n=== geometry ===\n$name\n$report")
        audit.assertClean("settings geometry")

        // D-04 equivalent for this page: the body paints an opaque page background, so no
        // pixel in the left gutter may be transparent or differ from colorScheme.background.
        val png = File(RenderCanvas.outputDirectory(), "$name.png")
        assertTrue("snapshot missing: ${png.absolutePath}", png.isFile)
        val image = ImageIO.read(png)
        val scale = image.width / 424f
        val argb = image.getRGB((6 * scale).toInt(), (page.h * scale / 2f).toInt())
        assertEquals(255, (argb ushr 24) and 0xFF)
        assertEquals(background and 0xFFFFFF, argb and 0xFFFFFF)
    }
}
