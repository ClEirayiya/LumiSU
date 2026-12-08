package me.weishu.claudsu.screenshot

import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.rendererMode
import me.weishu.claudsu.ui.workspace.WorkspaceMetrics
import me.weishu.claudsu.ui.theme.ColorMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plain JVM tests for the mappings the UI is built on.
 *
 * No renderer, no device: these are the pure functions that decide what a screen *will* be,
 * and a wrong answer here is wrong on every screen at once regardless of theme. They run in
 * milliseconds, so there is no excuse for not having them.
 */
class LogicTest {

    @Test
    fun storedThemeValueSurvivesTheGlassSwitch() {
        // Glass is hidden, not deleted. A phone that stored `glass` must land on Classic
        // rather than on a theme that no longer has an entry in the picker.
        assertFalse("glass should stay hidden", UiSkin.GLASS_AVAILABLE)
        assertEquals(UiSkin.Classic, UiSkin.fromValue("glass"))
        assertEquals(UiSkin.Coui, UiSkin.fromValue("coui"))
        assertEquals(UiSkin.FlClash, UiSkin.fromValue("flclash"))
        assertEquals(UiSkin.Classic, UiSkin.fromValue("classic"))
        // An unknown value is the default, not a crash on launch.
        assertEquals(UiSkin.Classic, UiSkin.fromValue("some-future-theme"))
    }

    @Test
    fun thePickerOffersEveryThemeButGlass() {
        assertEquals(listOf(0, 1, 3, 4), UiSkin.PICKER_INDICES)
        // The indices are storage indices: they must not be renumbered when glass comes back,
        // because a stored choice is one of them.
        assertTrue("glass index reserved", !UiSkin.PICKER_INDICES.contains(2))
    }

    @Test
    fun thePickerHighlightsTheRunningTheme() {
        assertEquals(0, UiSkin.choiceOf(UiMode.Miuix.value, UiSkin.Classic.value))
        assertEquals(1, UiSkin.choiceOf(UiMode.Material.value, UiSkin.Classic.value))
        assertEquals(3, UiSkin.choiceOf(UiMode.Material.value, UiSkin.FlClash.value))
        assertEquals(4, UiSkin.choiceOf(UiMode.Material.value, UiSkin.Coui.value))
        // A theme outranks the renderer: picking COUI while the Miuix renderer is on must
        // still highlight COUI, otherwise the picker shows a blank selection.
        assertEquals(4, UiSkin.choiceOf(UiMode.Miuix.value, UiSkin.Coui.value))
    }

    @Test
    fun unknownRendererFallsBackToMiuix() {
        // `UiMode.fromValue` treats anything that is not `material` as Miuix; this is the
        // historical behaviour and the settings picker depends on it for index 0.
        assertEquals(UiMode.Miuix, UiMode.fromValue(""))
        assertEquals(UiMode.Miuix, UiMode.fromValue("glass"))
        assertEquals(UiMode.Material, UiMode.fromValue("material"))
        assertEquals(UiMode.Material, UiMode.DEFAULT_VALUE.let { UiMode.fromValue(it) })
    }

    @Test
    fun darkIsTheOnlythingThatDecidesBlack() {
        assertFalse(ColorMode.SYSTEM.isDark)
        assertFalse(ColorMode.LIGHT.isDark)
        assertTrue(ColorMode.DARK.isDark)
        assertTrue(ColorMode.MONET_DARK.isDark)
        assertTrue(ColorMode.DARK_AMOLED.isDark)
        assertFalse(ColorMode.MONET_LIGHT.isDark)
        // AMOLED is dark *and* pure black; pure black is not its own colour mode family.
        assertTrue(ColorMode.DARK_AMOLED.isAmoled)
        assertFalse(ColorMode.DARK.isAmoled)
        assertFalse(ColorMode.DARK_AMOLED.isMonet)
    }

    @Test
    fun monetAndPlainModesConvertBothWays() {
        // Turning wallpaper colour off must land on a mode with the same light/dark answer.
        assertEquals(0, ColorMode.MONET_SYSTEM.toNonMonetMode())
        assertEquals(1, ColorMode.MONET_LIGHT.toNonMonetMode())
        assertEquals(2, ColorMode.MONET_DARK.toNonMonetMode())
        assertEquals(2, ColorMode.DARK_AMOLED.toNonMonetMode())
        // Turning it on keeps the light/dark answer too.
        assertEquals(3, ColorMode.SYSTEM.toMonetMode())
        assertEquals(4, ColorMode.LIGHT.toMonetMode())
        assertEquals(5, ColorMode.DARK.toMonetMode())
        // And a mode already in the Monet family is left alone.
        assertEquals(5, ColorMode.MONET_DARK.toMonetMode())
    }

    @Test
    fun storedColourModeOutOfRangeIsSystem() {
        // An out-of-range integer is possible after a downgrade; it must not crash.
        assertEquals(ColorMode.SYSTEM, ColorMode.fromValue(-1))
        assertEquals(ColorMode.SYSTEM, ColorMode.fromValue(99))
        assertEquals(ColorMode.DARK_AMOLED, ColorMode.fromValue(6))
    }

    // --- page measurements -------------------------------------------------------------

    @Test
    fun pageMeasurementsStayInsideUsableRanges() {
        // These are the numbers every list page reads. A gutter that collapses to 8 dp makes a
        // card touch the status bar; one that grows to 40 dp leaves 280 dp of content on a
        // 360 dp phone. The bounds are deliberately loose - they catch a typo, not a taste.
        val gutter = WorkspaceMetrics.Gutter.value
        assertTrue("gutter $gutter outside 16..32", gutter in 16f..32f)
        assertTrue(
            "card padding ${WorkspaceMetrics.CardPaddingH.value} must sit inside the gutter",
            WorkspaceMetrics.CardPaddingH.value <= gutter,
        )
        assertTrue("gap ${WorkspaceMetrics.Gap.value} below 8", WorkspaceMetrics.Gap.value >= 8f)
        assertTrue(
            "touch target ${WorkspaceMetrics.TouchTarget.value} below the 44 dp floor",
            WorkspaceMetrics.TouchTarget.value >= 44f,
        )
    }

    @Test
    fun contentWidthAtEachSupportedBreakpointIsPositive() {
        // 320 dp is the narrowest supported width. If gutter + both card paddings ever exceed it,
        // text is measured against a negative constraint, which Compose clamps to zero and the
        // page renders as an empty scroll - the failure mode is silent, so it is asserted here.
        for (width in listOf(320, 360, 411, 480)) {
            val content = width - 2 * WorkspaceMetrics.Gutter.value
            assertTrue("content width $content at $width dp", content > 200f)
        }
    }

    @Test
    fun couiNeverReachesAScreenThatOnlyHasMiuixWidgets() {
        // Only the workspace shell has COUI widgets. Every other screen has a Material and a
        // Miuix implementation and nothing else, so a COUI theme must hand them the Material
        // one - see RendererMode.kt and UI-DEFECTS D-01 (the log page in screenshot A, where
        // Miuix cards were painted with COUI colours and came out as clipped pills).
        assertEquals(UiMode.Material, rendererMode(UiMode.Miuix, UiSkin.Coui))
        assertEquals(UiMode.Material, rendererMode(UiMode.Material, UiSkin.Coui))
        // The other themes keep whatever renderer the user picked.
        assertEquals(UiMode.Miuix, rendererMode(UiMode.Miuix, UiSkin.Classic))
        assertEquals(UiMode.Miuix, rendererMode(UiMode.Miuix, UiSkin.FlClash))
        assertEquals(UiMode.Material, rendererMode(UiMode.Material, UiSkin.FlClash))
    }
}