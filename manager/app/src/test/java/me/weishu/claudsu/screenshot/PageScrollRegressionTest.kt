package me.weishu.claudsu.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.suqi8.coui.kmp.squircle.LocalSquircleEnabled
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.navigation3.Route
import me.weishu.claudsu.ui.screen.about.AboutScreenActions
import me.weishu.claudsu.ui.screen.about.AboutScreenMaterial
import me.weishu.claudsu.ui.screen.about.AboutUiState
import me.weishu.claudsu.ui.screen.about.DeveloperInfo
import me.weishu.claudsu.ui.screen.about.LinkInfo
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection

/**
 * The real About page, made long by thirty links, mounted both bare and as the top NavDisplay
 * entry. The probe on the first link row reports its y: a vertical swipe must move it up.
 *
 * This is the page-level guard for the scroll regression: the synthetic checks in
 * [PageScrollBehaviorTest] prove the behaviour plumbing, this one proves a shipping screen uses it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h1000dp-xxhdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class PageScrollRegressionTest {
    @get:Rule val rule = createComposeRule()

    private val boxes = LinkedHashMap<String, Rect>()

    private val state = AboutUiState(
        title = "About",
        appName = "LumiSU",
        versionName = "1.0.32-test",
        links = (0 until 30).map { LinkInfo("Link " + it, "https://example.com/" + it) },
        developersTitle = "Developers",
        developers = listOf(DeveloperInfo("weishu")),
    )

    private val actions = AboutScreenActions(onBack = {}, onOpenLink = {})

    private fun page(skin: UiSkin, inNav: Boolean) {
        rule.setContent {
            CompositionLocalProvider(
                LocalSquircleEnabled provides false,
                LocalWorkspaceProbe provides { name: String, modifier: Modifier ->
                    modifier.then(Modifier.onGloballyPositioned { boxes[name] = it.boundsInRoot() })
                },
            ) {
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
                    if (inNav) {
                        NavDisplay(backStack = navBackStackOf(Route.Main, Route.About)) {
                            entry<Route.Main> { Box(Modifier.fillMaxSize()) {} }
                            entry<Route.About>(swipeDismiss = NavSwipeDirection.LeftToRight) {
                                AboutScreenMaterial(state, actions)
                            }
                        }
                    } else {
                        AboutScreenMaterial(state, actions)
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun probe(label: String) {
        val before = boxes["about.link_row_0"]
        rule.onRoot().performTouchInput { swipeUp(startY = 700f, endY = 150f) }
        rule.waitForIdle()
        val after = boxes["about.link_row_0"]
        println("ABOUTSCROLL|" + label + "|before=" + before + "|after=" + after)
        assertTrue(label + ": the row never moved", before != null && after != null && after.top < before.top - 1f)
    }

    @Test
    fun bareCouiAboutScrolls() {
        page(UiSkin.Coui, inNav = false)
        probe("bare_coui")
    }

    @Test
    fun navCouiAboutScrolls() {
        page(UiSkin.Coui, inNav = true)
        probe("nav_coui")
    }

    @Test
    fun navClassicAboutScrolls() {
        page(UiSkin.Classic, inNav = true)
        probe("nav_classic")
    }
}
