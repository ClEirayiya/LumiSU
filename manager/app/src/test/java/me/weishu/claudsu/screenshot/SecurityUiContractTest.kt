package me.weishu.claudsu.screenshot

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import io.github.suqi8.coui.kmp.squircle.LocalSquircleEnabled
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.util.SecurityBlocker
import me.weishu.claudsu.ui.util.SecurityDiagnosis
import me.weishu.claudsu.ui.util.SecurityEventRow
import me.weishu.claudsu.ui.util.SecurityReport
import me.weishu.claudsu.ui.util.SecurityRuleRow
import me.weishu.claudsu.ui.util.SecurityVersions
import me.weishu.claudsu.ui.workspace.CouiChoice
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import me.weishu.claudsu.ui.workspace.SecurityCenterBody
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h1000dp-xxhdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SecurityUiContractTest {

    @get:Rule val rule = createComposeRule()

    private val boxes = LinkedHashMap<String, Rect>()

    private val report = SecurityReport(
        mode = "enforce",
        rules = listOf(SecurityRuleRow("module", "overlayfs", "9f2c1a4b5c6d7e8f", false)),
        events = 2,
        kernelOk = true,
        version = "1.0.22",
    )

    private val events = listOf(
        SecurityEventRow(1_000, "MODULE_LOAD", 100, 0, "insmod", "evil.ko", true, "whitelisted"),
        SecurityEventRow(2_000, "POWER", 0, 10123, "reboot", "reboot", false, "not-whitelisted"),
    )

    private val diagnoseNothing = SecurityDiagnosis(SecurityBlocker.NONE, SecurityVersions("1.0.22", "1.0.22"))

    private fun screen(fontScale: Float, diagnosis: SecurityDiagnosis) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                // Robolectric cannot compile the COUI squircle AGSL; the rounded fallback keeps
                // every box the same size, so only the corner rendering changes.
                LocalSquircleEnabled provides false,
                LocalWorkspaceProbe provides { name: String, modifier: Modifier ->
                    modifier.then(Modifier.onGloballyPositioned { boxes[name] = it.boundsInRoot() })
                },
                LocalDensity provides Density(density.density, fontScale),
            ) {
                LumiSUTheme(
                    AppSettings(
                        colorMode = ColorMode.LIGHT,
                        keyColor = 0,
                        PaletteStyle.TonalSpot,
                        ColorSpec.SpecVersion.SPEC_2021,
                    ),
                    UiMode.Material,
                    UiSkin.Coui,
                ) {
                    Box(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                        SecurityCenterBody(
                            report = report,
                            events = events,
                            loading = false,
                            busy = false,
                            filter = "all",
                            onFilter = {},
                            onMode = {},
                            onAdd = { _, _, _, _ -> },
                            onRemove = {},
                            onClear = {},
                            diagnosis = diagnosis,
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun capture(name: String) {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("E:/ClaudSU/render")
        dir.mkdirs()
        val file = File(dir, name)
        FileOutputStream(file).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        println("SHOT|$name|${bitmap.width}x${bitmap.height}|${file.length()}")
    }

    @Test
    fun theAuditHeaderAndTheFiltersDoNotShareARow() {
        screen(1f, diagnoseNothing)
        val title = boxes.getValue("sec.audit_title")
        val filters = boxes.getValue("sec.filters")
        val summary = boxes.getValue("sec.audit_summary")
        println("LAYOUT|fs=1.0|title=${title.width}x${title.height}|filters=${filters.width}x${filters.height}|summaryH=${summary.height}")
        assertTrue("filters must start below the header", filters.top >= title.bottom - 0.5f)
        assertTrue("summary must fit in two rows", summary.height <= 48f)
        capture("security_coui_light_w360_font100.png")
    }

    @Test
    fun theSameHoldsAtLargeFonts() {
        screen(1.3f, diagnoseNothing)
        val title = boxes.getValue("sec.audit_title")
        val filters = boxes.getValue("sec.filters")
        val summary = boxes.getValue("sec.audit_summary")
        println("LAYOUT|fs=1.3|title=${title.width}x${title.height}|filters=${filters.width}x${filters.height}|summaryH=${summary.height}")
        assertTrue(filters.top >= title.bottom - 0.5f)
        assertTrue(summary.height <= 64f)
        capture("security_coui_light_w360_font130.png")
    }

    @Test
    fun readOnlyModeHidesTheCounts() {
        screen(1f, SecurityDiagnosis(SecurityBlocker.KERNEL_HOOKS, SecurityVersions("1.0.22", null)))
        rule.onNodeWithText("Whitelist: —").assertExists()
        rule.onNodeWithText("Decisions: —").assertExists()
    }

    private fun pane(dark: Boolean): Float {
        var surfaceAlpha = -1f
        rule.setContent {
            CompositionLocalProvider(
                // Robolectric cannot compile the COUI squircle AGSL; the rounded fallback keeps
                // every box the same size, so only the corner rendering changes.
                LocalSquircleEnabled provides false,
                LocalWorkspaceProbe provides { name: String, modifier: Modifier ->
                    modifier.then(Modifier.onGloballyPositioned { boxes[name] = it.boundsInRoot() })
                },
            ) {
                LumiSUTheme(
                    AppSettings(
                        colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
                        keyColor = 0,
                        PaletteStyle.TonalSpot,
                        ColorSpec.SpecVersion.SPEC_2021,
                    ),
                    UiMode.Material,
                    UiSkin.Coui,
                ) {
                    CouiChoice(
                        title = "Mount method",
                        summary = "How modules are hidden",
                        choices = listOf("No mount redirect", "SUSFS mount hiding", "OverlayFS"),
                        selected = 0,
                        enabled = true,
                        onSelect = {},
                        initiallyExpanded = true,
                    )
                    surfaceAlpha = MaterialTheme.colorScheme.surface.alpha
                }
            }
        }
        return surfaceAlpha
    }

    @Test
    fun theCouiPaneIsOpaqueAnchoredAndClosesOnAnOutsideTap() {
        val surfaceAlpha = pane(dark = false)
        rule.waitForIdle()
        val panel = boxes.getValue("choice.coui.panel")
        val trigger = boxes.getValue("choice.coui.trigger")
        println("PANE|alpha=$surfaceAlpha|panel=$panel|trigger=$trigger")
        assertEquals(1f, surfaceAlpha, 0f)
        assertTrue("panel must not cover its trigger", panel.bottom <= trigger.top || panel.top >= trigger.bottom)
        assertTrue("panel stays inside the screen", panel.left >= 0f && panel.right <= 1080f)

        capture("choice_coui_light_w360_open.png")
        rule.onNodeWithTag("choice.coui.scrim").performTouchInput { click(Offset(4f, 4f)) }
        rule.waitForIdle()
        rule.onNodeWithTag("choice.coui.scrim").assertDoesNotExist()
    }

    @Test
    fun theDarkPaneLooksTheSameWay() {
        val alpha = pane(dark = true)
        rule.waitForIdle()
        val panel = boxes.getValue("choice.coui.panel")
        println("PANE|dark|alpha=$alpha|panel=$panel")
        assertEquals(1f, alpha, 0f)
        capture("choice_coui_dark_w360_open.png")
    }
}
