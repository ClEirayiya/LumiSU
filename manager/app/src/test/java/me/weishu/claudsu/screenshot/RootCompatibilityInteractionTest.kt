package me.weishu.claudsu.screenshot

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.suqi8.coui.kmp.squircle.LocalSquircleEnabled
import me.weishu.claudsu.R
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pure body fixtures; a plain Application deliberately leaves the root application uninitialized. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rUS-w320dp-h900dp-xxhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RootCompatibilityInteractionTest {
    @get:Rule val rule = createComposeRule()

    private var state by mutableStateOf<CompatibilityState?>(null)
    private var busy by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var mode by mutableStateOf(UiMode.Material)
    private var skin by mutableStateOf(UiSkin.Classic)
    private val actions = mutableListOf<String>()
    private val boxes = mutableMapOf<String, Rect>()

    private val compatible = CompatibilitySettings(
        script = "off", block = "off", security = "observe", su = true,
        persistedSu = true, kernelSupported = true, kernelEnabled = false,
    )
    private val original = compatible.copy(script = "smart", block = "ask", security = "enforce",
        su = false, persistedSu = false, kernelEnabled = true, kernelMode = "enforce")

    private fun text(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun show(
        initial: CompatibilityState? = null,
        failure: String? = null,
        working: Boolean = false,
        fontScale: Float = 1f,
    ) {
        state = initial
        error = failure
        busy = working
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalUiMode provides mode,
                LocalDensity provides Density(density.density, fontScale),
                LocalSquircleEnabled provides false,
                LocalWorkspaceProbe provides { name, modifier ->
                    modifier.testTag(name).onGloballyPositioned {
                        boxes[name] = Rect(it.positionInRoot(), it.size.toSize())
                    }
                },
            ) {
                LumiSUTheme(
                    AppSettings(ColorMode.LIGHT, 0, PaletteStyle.TonalSpot,
                        ColorSpec.SpecVersion.SPEC_2021, motionPreset = MotionPreset.Off),
                    uiMode = mode, skin = skin,
                ) {
                    Column(Modifier.fillMaxSize().padding(16.dp)
                        .verticalScroll(rememberScrollState())) {
                        RootCompatibilityPanelBody(state, busy, error,
                            onEnable = { actions += "enable" }, onRestore = { actions += "restore" },
                            onRefresh = { actions += "refresh" })
                    }
                }
            }
        }
        rule.waitForIdle()
        assertEquals("Composition must not perform actions", emptyList<String>(), actions)
    }

    private fun status(id: Int) {
        rule.onNodeWithTag("compatibility.status").assertTextEquals(text(id))
    }

    private fun tapDisabledEnable() {
        rule.onNodeWithTag("compatibility.enable").performScrollTo().assertIsNotEnabled()
            .performTouchInput { click() }
    }

    @Test fun unknownStateNeverEnablesCompatibilityOrInventsASnapshot() {
        show()
        status(R.string.root_compatibility_unknown)
        tapDisabledEnable()
        rule.onNodeWithTag("compatibility.restore").assertDoesNotExist()
        assertEquals(emptyList<String>(), actions)
        rule.onNodeWithText(text(R.string.root_compatibility_refresh)).performScrollTo()
            .assertIsEnabled().performClick()
        assertEquals(listOf("refresh"), actions)
    }

    @Test fun failedReadbackKeepsSavedRecoveryWithoutClaimingActive() {
        val failure = "Readback unavailable; saved configuration retained."
        show(CompatibilityState(requested = true, canRestore = true), failure)
        status(R.string.root_compatibility_unknown)
        rule.onNodeWithTag("compatibility.error").assertTextEquals(failure)
        tapDisabledEnable()
        assertEquals(emptyList<String>(), actions)
        rule.onNodeWithTag("compatibility.restore").performScrollTo()
            .assertTextEquals(text(R.string.root_compatibility_restore)).assertIsEnabled().performClick()
        assertEquals(listOf("restore"), actions)
        rule.onNodeWithText(text(R.string.root_compatibility_refresh)).performScrollTo().performClick()
        assertEquals(listOf("restore", "refresh"), actions)
    }

    @Test fun enableAndRestoreRequireExplicitClicksAndFollowSuppliedReadback() {
        show(CompatibilityState(original))
        status(R.string.root_compatibility_default)
        rule.onNodeWithTag("compatibility.restore").assertDoesNotExist()
        rule.onNodeWithTag("compatibility.enable").performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf("enable"), actions)
        rule.runOnIdle { state = CompatibilityState(compatible, requested = true, canRestore = true) }
        status(R.string.root_compatibility_active)
        tapDisabledEnable()
        assertEquals(listOf("enable"), actions)
        rule.onNodeWithTag("compatibility.restore").performScrollTo()
            .assertTextEquals(text(R.string.root_compatibility_restore)).assertIsEnabled().performClick()
        assertEquals(listOf("enable", "restore"), actions)
        rule.runOnIdle { state = CompatibilityState(original) }
        status(R.string.root_compatibility_default)
        rule.onNodeWithTag("compatibility.restore").assertDoesNotExist()
        rule.onNodeWithTag("compatibility.enable").assertIsEnabled()
        assertEquals(listOf("enable", "restore"), actions)
    }

    @Test fun driftedReadbackIsNotReportedAsActive() {
        show(CompatibilityState(original, requested = true, canRestore = true))
        status(R.string.root_compatibility_changed)
        rule.onNodeWithTag("compatibility.restore").assertExists()
        rule.onNodeWithTag("compatibility.enable").performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf("enable"), actions)
    }

    @Test fun busyDisablesEnableRestoreAndRefresh() {
        show(CompatibilityState(original, requested = true, canRestore = true), working = true)
        status(R.string.root_compatibility_working)
        tapDisabledEnable()
        rule.onNodeWithTag("compatibility.restore").performScrollTo().assertIsNotEnabled()
            .performTouchInput { click() }
        rule.onNodeWithText(text(R.string.root_compatibility_refresh)).performScrollTo().assertIsNotEnabled()
            .performTouchInput { click() }
        assertEquals(emptyList<String>(), actions)
    }

    @Test fun everyThemeKeepsTextAndSavedRecoveryReachableAt320AndDoubleFont() {
        show(CompatibilityState(original, requested = true, canRestore = true),
            failure = "Readback failed. The saved configuration is available for explicit recovery.", fontScale = 2f)
        val themes = listOf(UiMode.Material to UiSkin.Classic, UiMode.Material to UiSkin.FlClash,
            UiMode.Material to UiSkin.Coui, UiMode.Miuix to UiSkin.Classic)
        for ((uiMode, uiSkin) in themes) {
            rule.runOnIdle { mode = uiMode; skin = uiSkin }
            rule.onNodeWithTag("compatibility.restore").performScrollTo().assertIsDisplayed().assertIsEnabled()
            val label = "$uiMode/$uiSkin/320dp/2x"
            rule.runOnIdle {
                val panel = boxes.getValue("compatibility.panel")
                for (tag in listOf("compatibility.status", "compatibility.error", "compatibility.enable", "compatibility.restore")) {
                    val bounds = boxes.getValue(tag)
                    assertTrue("$label: $tag left overflow", bounds.left >= panel.left - 1f)
                    assertTrue("$label: $tag right overflow", bounds.right <= panel.right + 1f)
                    assertTrue("$label: $tag empty", bounds.width > 0f && bounds.height > 0f)
                }
                assertTrue("$label: actions overlap", boxes.getValue("compatibility.restore").top >=
                    boxes.getValue("compatibility.enable").bottom - 1f)
            }
            rule.onNodeWithText(text(R.string.root_compatibility_refresh)).performScrollTo().assertIsDisplayed()
            assertTextLayoutsFit(label)
        }
        assertEquals(emptyList<String>(), actions)
    }

    private fun assertTextLayoutsFit(label: String) {
        val nodes = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
            useUnmergedTree = true)
        val count = nodes.fetchSemanticsNodes().size
        assertTrue("$label: no production text was inspected", count > 0)
        for (index in 0 until count) {
            val layouts = mutableListOf<TextLayoutResult>()
            nodes[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue("$label: missing text layout #$index", layouts.isNotEmpty())
            layouts.forEach { layout ->
                val input = layout.layoutInput
                // Simple Text semantics can reconstruct a paragraph at the incoming max width,
                // although the node was drawn at its intrinsic width. Remeasure at that actual
                // width so blank paragraph space and centered/RTL alignment cannot fake overflow.
                val actual = if (kotlin.math.abs(layout.multiParagraph.width - layout.size.width) > 1f) {
                    TextMeasurer(input.fontFamilyResolver, input.density, input.layoutDirection).measure(
                        text = input.text, style = input.style, overflow = input.overflow,
                        softWrap = input.softWrap, maxLines = input.maxLines, placeholders = input.placeholders,
                        constraints = Constraints.fixedWidth(layout.size.width),
                    )
                } else layout
                val details = "$label: " + input.text.text + " size=" + layout.size
                assertTrue("$details: empty layout", layout.size.width > 0 && layout.size.height > 0)
                assertFalse("$details: omitted lines", actual.multiParagraph.didExceedMaxLines)
                for (line in 0 until actual.lineCount) {
                    assertFalse("$details: ellipsized line $line", actual.isLineEllipsized(line))
                    assertTrue("$details: left overflow", actual.getLineLeft(line) >= -1f)
                    assertTrue("$details: right overflow", actual.getLineRight(line) <= layout.size.width + 1f)
                    assertTrue("$details: top overflow", actual.getLineTop(line) >= -1f)
                    assertTrue("$details: bottom overflow", actual.getLineBottom(line) <= layout.size.height + 1f)
                }
            }
        }
    }
}
