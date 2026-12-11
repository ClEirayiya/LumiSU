package me.weishu.claudsu.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.CouiFloatingBar
import me.weishu.claudsu.ui.workspace.CouiNavItem
import me.weishu.claudsu.ui.workspace.CouiTabIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A (this round): the bottom bar is COUI's component and swipes move the page.
 *
 * Direction is the owner's: dragging right moves to the next item (index +1), dragging left to the
 * previous one (-1), and a vertical drag belongs to the page, so the index does not change.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w424dp-h900dp-xxhdpi", application = android.app.Application::class)
// COUI's bar builds an AGSL RuntimeShader; Robolectric's native graphics cannot compile it,
// so these tests run on the legacy canvas - semantics and touch work the same.
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class CouiBarGestureTest {
    @get:Rule
    val rule = createComposeRule()

    private val labels = listOf("Home", "Access", "Modules", "Settings")

    private fun bar(current: Int, onSelected: (Int) -> Unit): List<CouiNavItem> =
        labels.mapIndexed { index, label ->
            CouiNavItem(icon = CouiTabIcons[index], label = label, enabled = true)
        }

    @Test
    fun swipeRightMovesForwardSwipeLeftMovesBackAndSwipeUpDoesNothing() {
        var index by mutableIntStateOf(1)
        rule.setContent {
            LumiSUTheme(
                appSettings = AppSettings(
                    colorMode = ColorMode.DARK, keyColor = 0,
                    paletteStyle = com.materialkolor.PaletteStyle.TonalSpot,
                    colorSpec = com.materialkolor.dynamiccolor.ColorSpec.SpecVersion.SPEC_2021,
                ),
                uiMode = UiMode.Material,
                skin = UiSkin.Coui,
            ) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp)) {
                    CouiFloatingBar(
                        selectedIndex = index,
                        items = bar(index) { index = it },
                        onSelected = { index = it },
                        materialEffect = false,
                    )
                }
            }
        }

        val bar = rule.onNodeWithTag("couibar")
        val before = index
        bar.performTouchInput { swipeRight(startX = 80f, endX = 260f) }
        rule.waitForIdle()
        val afterRight = index
        println("SWIPE|right|before=$before|after=$afterRight")

        bar.performTouchInput { swipeLeft(startX = 340f, endX = 160f) }
        rule.waitForIdle()
        val afterLeft = index
        println("SWIPE|left|before=$afterRight|after=$afterLeft")

        bar.performTouchInput { swipeUp(startY = 260f, endY = 40f) }
        rule.waitForIdle()
        val afterUp = index
        println("SWIPE|up|before=$afterLeft|after=$afterUp")

        assertEquals("right drag must add one", before + 1, afterRight)
        assertEquals("left drag must subtract one", afterRight - 1, afterLeft)
        assertEquals("a vertical drag belongs to the page", afterLeft, afterUp)
    }

    @Test
    fun theBarIsTheCouiComponentAndHasNoHandDrawnCapsule() {
        rule.setContent {
            LumiSUTheme(
                appSettings = AppSettings(
                    colorMode = ColorMode.DARK, keyColor = 0,
                    paletteStyle = com.materialkolor.PaletteStyle.TonalSpot,
                    colorSpec = com.materialkolor.dynamiccolor.ColorSpec.SpecVersion.SPEC_2021,
                ),
                uiMode = UiMode.Material,
                skin = UiSkin.Coui,
            ) {
                CouiFloatingBar(selectedIndex = 1, items = bar(1) {}, onSelected = {}, materialEffect = false)
            }
        }

        // COUI's items are the clickable nodes; our own pill had no click action at all.
        // COUI merges the selected item into the bar's own semantics, so four items expose three
        // clickable nodes; the hand-drawn version exposed none of them as clickable.
        val clickables = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size
        println("SEMANTICS|clickables=$clickables")
        assertTrue("expected COUI's items, found $clickables", clickables >= labels.size - 1)

        // The fake capsule carried this tag; it must not exist any more.
        val pill = rule.onAllNodes(androidx.compose.ui.test.hasTestTag("couibar.pill")).fetchSemanticsNodes()
        assertTrue("a hand-drawn capsule is still in the tree", pill.isEmpty())
    }
}
