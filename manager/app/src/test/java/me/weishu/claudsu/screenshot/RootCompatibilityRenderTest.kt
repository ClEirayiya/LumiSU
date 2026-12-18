package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.suqi8.coui.kmp.squircle.LocalSquircleEnabled
import java.io.File
import me.weishu.claudsu.data.compatibility.CompatibilitySettings
import me.weishu.claudsu.data.compatibility.CompatibilityState
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.theme.MotionPreset
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import me.weishu.claudsu.ui.workspace.RootCompatibilityPanelBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Renders only the production body: no app singleton, controller, shell or native calls. */
class RootCompatibilityRenderTest : RenderTestBase() {
    private enum class Theme(val mode: UiMode, val skin: UiSkin) {
        Material(UiMode.Material, UiSkin.Classic),
        FlClash(UiMode.Material, UiSkin.FlClash),
        Coui(UiMode.Material, UiSkin.Coui),
        Miuix(UiMode.Miuix, UiSkin.Classic),
    }

    private val compatible = CompatibilitySettings(
        script = "off", block = "off", security = "observe", su = true,
        persistedSu = true, kernelSupported = true, kernelEnabled = false,
    )

    private fun render(
        name: String,
        theme: Theme,
        width: Int,
        height: Int,
        scale: Float,
        state: CompatibilityState?,
        error: String? = null,
        dark: Boolean = false,
    ) {
        val boxes = mutableMapOf<String, AuditBox>()
        var callbacks = 0
        paparazzi.at(widthDp = width, heightDp = height, fontScale = scale)
        paparazzi.snapshot(name = name) {
            val density = LocalDensity.current
            fun measured(name: String, modifier: Modifier) = modifier.onGloballyPositioned {
                val position = it.positionInRoot()
                boxes[name] = AuditBox(name, position.x / density.density, position.y / density.density,
                    it.size.width / density.density, it.size.height / density.density)
            }
            CompositionLocalProvider(
                LocalUiMode provides theme.mode,
                LocalSquircleEnabled provides false,
                LocalWorkspaceProbe provides { tag, modifier -> measured(tag, modifier) },
            ) {
                LumiSUTheme(
                    AppSettings(if (dark) ColorMode.DARK else ColorMode.LIGHT, 0,
                        PaletteStyle.TonalSpot, ColorSpec.SpecVersion.SPEC_2021,
                        motionPreset = MotionPreset.Off),
                    uiMode = theme.mode, skin = theme.skin,
                ) {
                    Box(measured("fixture.viewport", Modifier.fillMaxSize())
                        .background(MaterialTheme.colorScheme.background)) {
                        Column(Modifier.fillMaxSize().padding(16.dp)
                            .verticalScroll(rememberScrollState())) {
                            RootCompatibilityPanelBody(state = state, error = error,
                                onEnable = { callbacks++ }, onRestore = { callbacks++ },
                                onRefresh = { callbacks++ })
                        }
                    }
                }
            }
        }
        assertEquals("Rendering must not perform a compatibility action", 0, callbacks)
        val panel = boxes.getValue("compatibility.panel")
        val audit = GeometryAudit(width.toFloat(), height.toFloat())
        audit.insideHorizontally(panel, boxes.getValue("fixture.viewport"))
        val required = mutableListOf("compatibility.status", "compatibility.enable")
        if (state?.canRestore == true) required += "compatibility.restore"
        if (error != null) required += "compatibility.error"
        required.forEach { tag ->
            val box = boxes.getValue(tag)
            assertTrue("$name: empty $tag", box.w > 0f && box.h > 0f)
            audit.childInsideParent(box, panel)
        }
        audit.siblingsDoNotOverlap(boxes.getValue("compatibility.status"), boxes.getValue("compatibility.enable"))
        if (state?.canRestore == true) {
            audit.siblingsDoNotOverlap(boxes.getValue("compatibility.enable"), boxes.getValue("compatibility.restore"))
        }
        if (error != null) {
            audit.siblingsDoNotOverlap(boxes.getValue("compatibility.error"), boxes.getValue("compatibility.enable"))
        }
        audit.assertClean(name)
        val image = File(RenderCanvas.outputDirectory(), "$name.png")
        assertTrue("Missing or empty $name", image.isFile && image.length() > 4000)
        println("ROOT_COMPATIBILITY_RENDER|$name|bytes=" + image.length() + "|" + audit.report())
    }

    @Test fun allThemesAt320411And840WithDoubleSizeText() {
        for (theme in Theme.entries) {
            for ((width, height) in listOf(320 to 1800, 411 to 1500, 840 to 1100)) {
                render("compatibility_${theme.name.lowercase()}_w${width}_f2", theme, width, height, 2f,
                    CompatibilityState(compatible, requested = true, canRestore = true))
            }
        }
    }

    @Test fun defaultIdentityAtRegularSizeInEveryTheme() {
        for (theme in Theme.entries) {
            render("compatibility_${theme.name.lowercase()}_w411_default", theme, 411, 1100, 1f,
                CompatibilityState(compatible.copy(script = "smart", block = "ask", su = false,
                    persistedSu = false, kernelEnabled = true)))
        }
    }

    @Test fun unknownFailureStillDisplaysSavedConfigurationRecovery() {
        render("compatibility_coui_w320_unknown_recovery_dark", Theme.Coui, 320, 1800, 2f,
            CompatibilityState(requested = true, canRestore = true),
            error = "Readback unavailable. The saved configuration remains available for recovery.", dark = true)
    }
}
