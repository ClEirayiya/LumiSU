package me.weishu.claudsu.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.suqi8.coui.kmp.squircle.LocalSquircleEnabled
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.colorpalette.ColorPaletteScreenActions
import me.weishu.claudsu.ui.screen.colorpalette.ColorPaletteUiState
import me.weishu.claudsu.ui.screen.settings.SettingsUiState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LocalColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.theme.MotionPreset
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import me.weishu.claudsu.ui.workspace.WorkspaceAppearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The long-image ruler must not replace a real phone's ability to reach its last controls. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rUS-w360dp-h1000dp-xxhdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class AppearanceScrollRegressionTest {
    @get:Rule val rule = createComposeRule()

    private val bounds = mutableMapOf<String, Rect>()
    private var densityScale = 1f
    private val actions = ColorPaletteScreenActions(
        onBack = {}, onSetThemeMode = {}, onSetMiuixMonet = {}, onSetKeyColor = {},
        onSetFlClashSeed = {}, onSetColorMode = {}, onSetColorStyle = {}, onSetColorSpec = {},
        onSetEnableBlur = {}, onSetEnableFloatingBottomBar = {}, onSetEnableFloatingBottomBarBlur = {},
        onSetEnableNavigationBadge = {}, onSetEnablePredictiveBack = {}, onSetEnableSwipeDismiss = {},
        onSetPagerInterceptionMode = {}, onSetPageScale = {}, onSetModuleDescriptionMaxLines = {},
    )

    private fun checkPhone(skin: UiSkin) {
        rule.setContent {
            val density = LocalDensity.current
            densityScale = density.density
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, 2f),
                LocalColorMode provides ColorMode.LIGHT.value,
                LocalUiMode provides UiMode.Material,
                LocalSquircleEnabled provides false,
                LocalWorkspaceProbe provides { name, modifier ->
                    modifier.testTag(name).onGloballyPositioned { coordinates ->
                        // Capture un-clipped bounds: semantics clips an overflowing last row,
                        // which could otherwise make a covered control look fully contained.
                        bounds[name] = Rect(coordinates.positionInRoot(), coordinates.size.toSize())
                    }
                },
            ) {
                LumiSUTheme(
                    AppSettings(ColorMode.LIGHT, 0, PaletteStyle.TonalSpot,
                        ColorSpec.SpecVersion.SPEC_2021, motionPreset = MotionPreset.Off),
                    UiMode.Material, skin,
                ) {
                    Box(Modifier.requiredSize(360.dp, 900.dp).testTag("appearance.viewport")) {
                        WorkspaceAppearance(
                            ColorPaletteUiState(SettingsUiState(), ColorMode.LIGHT,
                                PaletteStyle.TonalSpot, ColorSpec.SpecVersion.SPEC_2021),
                            actions,
                        )
                    }
                }
            }
        }
        val viewport = rule.onNodeWithTag("appearance.viewport").fetchSemanticsNode().boundsInRoot
        assertEquals(900f * densityScale, viewport.height, 1f)
        val page = rule.onNodeWithTag("appearance.page")
        page.performScrollToKey("navigation_position")
        rule.onNodeWithTag("appearance.navigation_position").assertIsDisplayed()
        rule.runOnIdle {
            val navigation = bounds.getValue("appearance.navigation_position")
            val topBar = bounds.getValue("appearance.topbar")
            assertTrue("$skin navigation above the page top bar", navigation.top >= topBar.bottom - 1f)
            assertTrue("$skin navigation panel clipped", navigation.bottom <= viewport.bottom + 1f)
            assertTrue("$skin navigation extends left", navigation.left >= viewport.left - 1f)
            assertTrue("$skin navigation extends right", navigation.right <= viewport.right + 1f)
        }
        page.performScrollToKey("gesture")
        rule.onNodeWithTag("appearance.gesture").assertIsDisplayed()
        rule.runOnIdle {
            val gesture = bounds.getValue("appearance.gesture")
            val topBar = bounds.getValue("appearance.topbar")
            val breathDp = (viewport.bottom - gesture.bottom) / densityScale
            assertTrue("$skin final controls hidden by top bar", gesture.top >= topBar.bottom - 1f)
            assertTrue("$skin final controls need 16 dp bottom breath, measured $breathDp", breathDp >= 16f)
            println("APPEARANCE_SCROLL|$skin|viewport=360x900|font=2.0|gestureBottomDp=" +
                gesture.bottom / densityScale + "|bottomBreathDp=" + breathDp)
        }
    }

    @Test fun classicAtDoubleFontCanReachNavigationAndFinalControls() = checkPhone(UiSkin.Classic)
    @Test fun couiAtDoubleFontCanReachNavigationAndFinalControls() = checkPhone(UiSkin.Coui)
}
