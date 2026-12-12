package me.weishu.claudsu.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.suqi8.coui.kmp.squircle.LocalSquircleEnabled
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.material.ExpressiveScaffold
import me.weishu.claudsu.ui.component.material.PageScrollBehavior
import me.weishu.claudsu.ui.component.material.PageTopBar
import me.weishu.claudsu.ui.component.material.rememberPageScrollBehavior
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pins the shared [PageScrollBehavior] contract: a page hands the same object to its bar and to
 * its list, and the list must scroll whether the running bar is the Material3 one or the COUI one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h1000dp-xxhdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class PageScrollBehaviorTest {
    @get:Rule val rule = createComposeRule()

    private lateinit var listState: LazyListState
    private var behaviour: PageScrollBehavior? = null

    private fun page(skin: UiSkin, withBar: Boolean) {
        rule.setContent {
            CompositionLocalProvider(LocalSquircleEnabled provides false) {
                LumiSUTheme(
                    AppSettings(
                        colorMode = ColorMode.LIGHT,
                        keyColor = 0,
                        paletteStyle = PaletteStyle.TonalSpot,
                        colorSpec = ColorSpec.SpecVersion.SPEC_2021,
                    ),
                    UiMode.Material,
                    skin,
                ) {
                    val state = rememberLazyListState()
                    listState = state
                    val scrollBehavior = rememberPageScrollBehavior()
                    behaviour = scrollBehavior
                    ExpressiveScaffold(
                        topBar = { if (withBar) PageTopBar(title = "About", onBack = {}, scrollBehavior = scrollBehavior) },
                    ) { padding ->
                        LazyColumn(
                            state = state,
                            modifier = Modifier.fillMaxSize().padding(padding).nestedScroll(scrollBehavior.nestedScrollConnection),
                        ) {
                            items(60) { index ->
                                Box(Modifier.fillMaxWidth().height(56.dp)) { Text("Row " + index) }
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun probe(label: String) {
        val beforeIndex = listState.firstVisibleItemIndex
        val beforeOffset = listState.firstVisibleItemScrollOffset
        rule.onRoot().performTouchInput { swipeUp(startY = 700f, endY = 150f) }
        rule.waitForIdle()
        val afterIndex = listState.firstVisibleItemIndex
        val afterOffset = listState.firstVisibleItemScrollOffset
        val limit = behaviour?.coui?.state?.heightOffsetLimit
        val offset = behaviour?.coui?.state?.heightOffset
        println(
            "PAGESCROLL|" + label + "|couiLimit=" + limit + "|couiOffset=" + offset +
                "|before=" + beforeIndex + "/" + beforeOffset + "|after=" + afterIndex + "/" + afterOffset,
        )
        assertTrue(label + " did not scroll", afterIndex > beforeIndex || afterOffset > beforeOffset)
    }

    @Test
    fun couiBarScrolls() {
        page(UiSkin.Coui, withBar = true)
        probe("coui_bar")
    }

    @Test
    fun couiWithoutBarScrolls() {
        page(UiSkin.Coui, withBar = false)
        probe("coui_nobar")
    }

    @Test
    fun classicBarScrolls() {
        page(UiSkin.Classic, withBar = true)
        probe("classic_bar")
    }

    @Test
    fun flClashBarScrolls() {
        page(UiSkin.FlClash, withBar = true)
        probe("flclash_bar")
    }
}
