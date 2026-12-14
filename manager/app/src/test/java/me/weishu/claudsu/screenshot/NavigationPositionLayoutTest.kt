package me.weishu.claudsu.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.bottombar.LocalNavigationPageScale
import me.weishu.claudsu.ui.component.bottombar.LocalNavigationPosition
import me.weishu.claudsu.ui.component.bottombar.NavigationPosition
import me.weishu.claudsu.ui.component.bottombar.SideNavigationLayout
import me.weishu.claudsu.ui.component.bottombar.resolvedNavigationPosition
import me.weishu.claudsu.ui.screen.colorpalette.NavigationPositionPreference
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.theme.MotionPreset
import me.weishu.claudsu.ui.workspace.WorkspaceNavigationRail
import me.weishu.claudsu.ui.workspace.navigationRailWidth
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercises the exact layout and rail shared by both production shells, without native VMs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rUS-w1200dp-h900dp-xxhdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class NavigationPositionLayoutTest {
    @get:Rule val rule = createComposeRule()

    private data class Cell(
        val width: Int = 600,
        val height: Int = 800,
        val position: NavigationPosition = NavigationPosition.Auto,
        val direction: LayoutDirection = LayoutDirection.Ltr,
        val skin: UiSkin = UiSkin.Classic,
        val mode: UiMode = UiMode.Material,
        val studio: Boolean = false,
        val fontScale: Float = 1f,
        val pageScale: Float = 1f,
    )

    private var cell by mutableStateOf(Cell())
    private var page by mutableStateOf(0)

    private fun content() {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalLayoutDirection provides cell.direction,
                LocalDensity provides Density(density.density * cell.pageScale, cell.fontScale),
                LocalNavigationPageScale provides cell.pageScale,
                LocalNavigationPosition provides cell.position,
                LocalUiMode provides cell.mode,
            ) {
                LumiSUTheme(
                    appSettings = AppSettings(ColorMode.LIGHT, 0, PaletteStyle.TonalSpot,
                        ColorSpec.SpecVersion.SPEC_2021, motionPreset = MotionPreset.Off),
                    uiMode = cell.mode,
                    skin = cell.skin,
                ) {
                    BoxWithConstraints(Modifier.requiredSize((cell.width / cell.pageScale).dp,
                        (cell.height / cell.pageScale).dp).testTag("navigation.frame")) {
                        val position = resolvedNavigationPosition(maxWidth)
                        val width = navigationRailWidth(maxWidth, cell.studio)
                        SideNavigationLayout(position, Modifier.fillMaxSize(), rail = {
                            WorkspaceNavigationRail(page, true, cell.studio, mapOf(1 to 3, 2 to 12), width,
                                onSelected = { page = it })
                        }) {
                            Text("Page $page", Modifier.testTag("navigation.page.label"))
                            if (!position.isRail) Box(Modifier.testTag("navigation.bottom"))
                        }
                    }
                }
            }
        }
    }

    private fun assertLayout(next: Cell) {
        rule.runOnIdle { cell = next }
        val root = rule.onNodeWithTag("navigation.frame").fetchSemanticsNode().boundsInRoot
        val page = rule.onNodeWithTag("navigation.content").fetchSemanticsNode().boundsInRoot
        val resolved = next.position.resolve(next.width.toFloat())
        if (!resolved.isRail) {
            rule.onNodeWithTag("navigation.bottom").assertExists()
            rule.onNodeWithTag("navigation.rail").assertDoesNotExist()
            assertEquals(root.left, page.left, 1f)
            assertEquals(root.right, page.right, 1f)
        } else {
            rule.onNodeWithTag("navigation.bottom").assertDoesNotExist()
            val rail = rule.onNodeWithTag("navigation.rail").fetchSemanticsNode().boundsInRoot
            assertTrue("$next rail has no width", rail.width > 0f)
            assertTrue("$next page has no width", page.width > 0f)
            assertEquals(root.width, rail.width + page.width, 1f)
            if (resolved == NavigationPosition.Left) {
                assertEquals("$next physical left", root.left, rail.left, 1f)
                assertEquals(rail.right, page.left, 1f)
                assertEquals(root.right, page.right, 1f)
            } else {
                assertEquals("$next physical right", root.right, rail.right, 1f)
                assertEquals(page.right, rail.left, 1f)
                assertEquals(root.left, page.left, 1f)
            }
        }
        assertEquals(root.top, page.top, 1f)
        assertEquals(root.bottom, page.bottom, 1f)
    }

    @Test fun automaticAndManualPlacementAt320600840And1200DpInBothDirections() {
        content()
        for (width in listOf(320, 600, 840, 1200)) {
            for (direction in LayoutDirection.entries) for (position in NavigationPosition.entries) {
                assertLayout(Cell(width = width, position = position, direction = direction))
            }
        }
    }

    @Test fun everySkinAndBothInterfaceStylesRespectThePhysicalSide() {
        content()
        val themes = listOf(UiMode.Miuix to UiSkin.Classic, UiMode.Material to UiSkin.Classic,
            UiMode.Material to UiSkin.Glass, UiMode.Material to UiSkin.FlClash, UiMode.Material to UiSkin.Coui)
        for ((mode, skin) in themes) for (studio in listOf(false, true)) {
            for (direction in LayoutDirection.entries) for (side in listOf(NavigationPosition.Left, NavigationPosition.Right)) {
                assertLayout(Cell(width = 840, position = side, direction = direction, skin = skin, mode = mode, studio = studio))
            }
        }
    }

    @Test fun autoTracksWindowResizeButDoesNotFollowAppPageZoom() {
        content()
        for (width in listOf(1200, 840, 600, 320, 600, 1200)) {
            for (zoom in listOf(.8f, 1f, 1.1f)) assertLayout(Cell(width = width, pageScale = zoom))
        }
    }

    @Test fun appearanceChoiceImmediatelyReportsAndDisplaysTheNewPosition() {
        var selected by mutableStateOf(NavigationPosition.Auto)
        rule.setContent {
            CompositionLocalProvider(LocalUiMode provides UiMode.Material) {
                LumiSUTheme(
                    appSettings = AppSettings(ColorMode.LIGHT, 0, PaletteStyle.TonalSpot,
                        ColorSpec.SpecVersion.SPEC_2021, motionPreset = MotionPreset.Off),
                    uiMode = UiMode.Material,
                    skin = UiSkin.Classic,
                ) {
                    Column(Modifier.requiredSize(320.dp, 600.dp)) {
                        NavigationPositionPreference(selected) { selected = it }
                    }
                }
            }
        }
        rule.onNodeWithText("Automatic").performClick()
        rule.onNodeWithText("Right").performClick()
        rule.runOnIdle { assertEquals(NavigationPosition.Right, selected) }
        rule.onNodeWithText("Right").assertIsDisplayed()
    }

    @Test fun doubleFontScaleAndShortWindowKeepTheLastTabScrollableAndSelectable() {
        content()
        for (skin in UiSkin.entries) for (side in listOf(NavigationPosition.Left, NavigationPosition.Right)) {
            assertLayout(Cell(width = 600, height = 300, position = side, skin = skin, fontScale = 2f))
            rule.onNodeWithTag("navigation.tab.3").performScrollTo().assertIsDisplayed().performClick()
            rule.onNodeWithTag("navigation.tab.3").assertIsSelected()
            rule.runOnIdle { assertEquals(3, page) }
            rule.onNodeWithTag("navigation.tab.0").performScrollTo().performClick()
            rule.runOnIdle { assertEquals(0, page) }
        }
    }
}
