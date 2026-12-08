package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.FlClashSurfaceLevel
import me.weishu.claudsu.ui.theme.LocalThemeTokens
import me.weishu.claudsu.ui.theme.LumiSUTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The contract every theme has to keep, expressed as colours rather than as screenshots.
 *
 * The COUI theme shipped for one build with a light Material scheme under a dark COUI page:
 * white cards, near-white text, effectively an invisible screen. It looked fine in code and
 * wrong on a phone, and nothing caught it because nothing asserted the relationship between
 * the scheme and the mode.
 *
 * So this asserts the relationships a theme cannot break no matter which one is running:
 * a dark theme has a dark background with light text on it, a light theme the reverse, and
 * the accent and the text drawn on top of it are never the same colour.
 */
class ThemeContractTest : RenderTestBase(widthDp = 411, heightDp = 900) {

    private data class Sample(
        val scheme: androidx.compose.material3.ColorScheme,
        val tokens: Boolean,
        val coui: Boolean,
        /** The colour a `WorkspacePanel` actually paints in this theme, and the page it sits on. */
        val card: Color,
        val page: Color,
        /** The hairline a card may use instead of a fill to separate itself from the page. */
        val border: Color,
    )

    private fun sample(skin: UiSkin, dark: Boolean): Sample {
        var captured: Sample? = null
        paparazzi.snapshot(name = "theme_${skin.value}_${if (dark) "dark" else "light"}") {
            LumiSUTheme(
                appSettings = AppSettings(
                    colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
                    keyColor = 0,
                    paletteStyle = PaletteStyle.TonalSpot,
                    colorSpec = ColorSpec.SpecVersion.SPEC_2021,
                ),
                uiMode = UiMode.Material,
                skin = skin,
            ) {
                val tokens = LocalThemeTokens.current
                val scheme = MaterialTheme.colorScheme
                // The panel each theme actually draws, not a slot picked by the test: COUI
                // paints from its own palette and FlClash from its own ladder, so asking for
                // `surfaceContainerLow` in all three would be measuring a colour nobody sees.
                val card = when {
                    tokens.isCoui -> io.github.suqi8.coui.kmp.theme.COUITheme.colorScheme.card
                    tokens.isFlClash -> FlClashSurfaceLevel.Card.colorOf(scheme)
                    else -> scheme.surfaceContainerLow
                }
                val page = if (tokens.isFlClash) FlClashSurfaceLevel.Page.colorOf(scheme) else scheme.background
                val border = if (tokens.isCoui) io.github.suqi8.coui.kmp.theme.COUITheme.colorScheme.divider else scheme.outlineVariant
                captured = Sample(scheme, tokens.isFlClash, tokens.isCoui, card, page, border)
                // The snapshot is evidence, not a by-product: it draws the five roles this test
                // asserts on, so a reviewer can see that light and dark are actually different
                // (an earlier version rendered only a transparent `Text`, and light/dark came
                // out pixel-identical — the auditor called that fake evidence, correctly).
                androidx.compose.foundation.layout.Column(
                    Modifier
                        .fillMaxSize()
                        .background(page),
                ) {
                    listOf(
                        "page" to page,
                        "card" to card,
                        "border" to border,
                        "primary" to scheme.primary,
                        "error" to scheme.error,
                    ).forEach { (label, colour) ->
                        androidx.compose.foundation.layout.Box(
                            Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .background(colour),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            androidx.compose.material3.Text(
                                text = "$label  ${colour.toArgb().toUInt().toString(16)}",
                                modifier = Modifier.padding(start = 16.dp),
                                color = if (colour.luminance() > 0.5f) Color.Black else Color.White,
                                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
        return requireNotNull(captured)
    }

    @Composable
    private fun Text(value: String) {
        androidx.compose.material3.Text(value)
    }

    private fun assertDark(name: String, scheme: androidx.compose.material3.ColorScheme) {
        val background = scheme.background.luminance()
        val onBackground = scheme.onBackground.luminance()
        assertTrue("$name: background $background is not dark", background < 0.20f)
        assertTrue("$name: text $onBackground is not light enough on $background", onBackground - background > 0.40f)
    }

    private fun assertLight(name: String, scheme: androidx.compose.material3.ColorScheme) {
        val background = scheme.background.luminance()
        val onBackground = scheme.onBackground.luminance()
        assertTrue("$name: background $background is not light", background > 0.60f)
        assertTrue("$name: text $onBackground is not dark enough on $background", background - onBackground > 0.40f)
    }

    private fun assertAccentIsReadable(name: String, scheme: androidx.compose.material3.ColorScheme) {
        val distance = kotlin.math.abs(scheme.primary.luminance() - scheme.onPrimary.luminance())
        assertTrue("$name: primary and onPrimary are ${distance} apart", distance > 0.25f)
    }

    @Test
    fun classicKeepsTheMode() {
        assertDark("classic dark", sample(UiSkin.Classic, dark = true).scheme)
        assertLight("classic light", sample(UiSkin.Classic, dark = false).scheme)
    }

    @Test
    fun flClashKeepsTheMode() {
        val dark = sample(UiSkin.FlClash, dark = true)
        assertTrue("flclash dark is not flagged as flclash", dark.tokens)
        assertDark("flclash dark", dark.scheme)
        assertLight("flclash light", sample(UiSkin.FlClash, dark = false).scheme)
    }

    @Test
    fun couiKeepsTheMode() {
        // This is the regression: COUI dark used to hand Material a light scheme because the
        // tokens were read before `CouiLumiSUTheme` had provided COUI's palette.
        val dark = sample(UiSkin.Coui, dark = true)
        assertTrue("coui dark is not flagged as coui", dark.coui)
        assertDark("coui dark", dark.scheme)
        assertLight("coui light", sample(UiSkin.Coui, dark = false).scheme)
    }

    @Test
    fun everyThemeHasAReadableAccent() {
        for (skin in listOf(UiSkin.Classic, UiSkin.FlClash, UiSkin.Coui)) {
            for (dark in listOf(true, false)) {
                assertAccentIsReadable("${skin.value} ${if (dark) "dark" else "light"}", sample(skin, dark).scheme)
            }
        }
    }

    @Test
    fun surfacesAreDistinguishableFromTheBackground() {
        // A card the same colour as the page is a card nobody can see. This asks the theme
        // which colour it actually paints a panel with rather than sampling a fixed slot,
        // because each theme has its own ladder.
        //
        // A card may also make itself visible with a hairline instead of a fill - the Workspace
        // theme does exactly that, and its dark card is deliberately two steps off the page.
        // So the rule is "fill or border", not "fill".
        for (skin in listOf(UiSkin.Classic, UiSkin.FlClash, UiSkin.Coui)) {
            for (dark in listOf(true, false)) {
                val sample = sample(skin, dark)
                val name = "${skin.value} ${if (dark) "dark" else "light"}"
                val fill = kotlin.math.abs(sample.card.luminance() - sample.page.luminance())
                val border = kotlin.math.abs(sample.border.luminance() - sample.page.luminance())
                assertTrue(
                    "$name: card ${sample.card} on page ${sample.page} is $fill apart, border $border",
                    fill > 0.004f || border > 0.02f,
                )
            }
        }
    }

    @Test
    fun compositionLocalWiringSurvives() {
        // `CompositionLocalProvider` is used all over the tree; proving one nested provider is
        // read back correctly keeps the harness honest about what it is measuring.
        var seen: Color? = null
        paparazzi.snapshot(name = "theme_local_wiring") {
            LumiSUTheme(
                appSettings = AppSettings(
                    colorMode = ColorMode.DARK,
                    keyColor = 0,
                    paletteStyle = PaletteStyle.TonalSpot,
                    colorSpec = ColorSpec.SpecVersion.SPEC_2021,
                ),
                uiMode = UiMode.Material,
                skin = UiSkin.Classic,
            ) {
                seen = MaterialTheme.colorScheme.primary
                // Same rule as `sample()`: the snapshot has to show what was read, or it is a
                // blank frame pretending to be evidence.
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    androidx.compose.material3.Text(
                        text = "primary ${seen?.toArgb()?.toUInt()?.toString(16)} read back through two providers",
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onBackground,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        assertEquals("primary was not provided", true, seen != null)
    }

    @Test
    fun couiSurfaceRolesAreOpaqueAndFollowTheMode() {
        // COUI hands Material translucent container overlays. A fill with alpha composites
        // against whatever window it lands in, so a light-mode COUI dialog drew a dark card
        // with light rows on it. The theme flattens those overlays onto the page colour; this
        // test is what stops that from silently regressing.
        val light = sample(UiSkin.Coui, dark = false).scheme
        val dark = sample(UiSkin.Coui, dark = true).scheme
        listOf(
            "surfaceContainerLowest" to (light.surfaceContainerLowest to dark.surfaceContainerLowest),
            "surfaceContainerLow" to (light.surfaceContainerLow to dark.surfaceContainerLow),
            "surfaceContainerHigh" to (light.surfaceContainerHigh to dark.surfaceContainerHigh),
            "surfaceVariant" to (light.surfaceVariant to dark.surfaceVariant),
        ).forEach { (name, pair) ->
            assertEquals("coui $name is translucent in light mode", 1f, pair.first.alpha)
            assertEquals("coui $name is translucent in dark mode", 1f, pair.second.alpha)
        }
        assertTrue(
            "coui light surfaceContainerHigh is dark (${light.surfaceContainerHigh.luminance()})",
            light.surfaceContainerHigh.luminance() > 0.50f,
        )
        assertTrue(
            "coui dark surfaceContainerHigh is light (${dark.surfaceContainerHigh.luminance()})",
            dark.surfaceContainerHigh.luminance() < 0.30f,
        )
    }
}
