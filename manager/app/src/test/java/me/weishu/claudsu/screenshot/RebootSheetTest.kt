package me.weishu.claudsu.screenshot

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.LocalCsuAvailability
import io.github.suqi8.coui.kmp.squircle.LocalSquircleEnabled
import me.weishu.claudsu.ui.component.rebootlistpopup.RebootAnchorTag
import me.weishu.claudsu.ui.component.rebootlistpopup.RebootListPopupCoui
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * The reboot menu under COUI, opened the way a finger opens it.
 *
 * The previous revision was checked with `initiallyExpanded = true`, which proves what the card
 * looks like but not that the icon still opens it - and it could not catch the failure the phone
 * showed, because the audit composited inside the themed tree while the real menu composites into
 * its own dialog window. This test taps the icon, then measures the window it produced:
 *
 *  * the sheet is at most `screen - 48 dp` wide and `60 %` of the page tall (m28347);
 *  * every row is 48-56 dp, so no row can collapse or grow into a banner;
 *  * the two groups are separate cards with a 12 dp gap;
 *  * the card's own pixels are dark in the dark theme and light in the light theme, which is the
 *    check that would have failed on the phone's white card;
 *  * `EDL` and `Download` are drawn in the error colour, by counting reddish pixels in those rows;
 *  * the label colour has a WCAG contrast above 4.5 against the card it sits on.
 *
 * The 424 x 2400 long screenshots quoted in the report are produced by
 * `render/reboot_coui_{dark,light}_424_sheet.png` plus the measured numbers printed here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w424dp-h900dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RebootSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private val boxes = mutableMapOf<String, Rect>()

    private fun open(light: Boolean) {
        compose.setContent {
            LumiSUTheme(
                appSettings = AppSettings(
                    colorMode = if (light) ColorMode.LIGHT else ColorMode.DARK,
                    keyColor = 0,
                    paletteStyle = PaletteStyle.TonalSpot,
                    colorSpec = ColorSpec.SpecVersion.SPEC_2021,
                ),
                uiMode = UiMode.Material,
                skin = UiSkin.Coui,
            ) {
                CompositionLocalProvider(
                    // Robolectric cannot compile the COUI squircle AGSL; the rounded fallback keeps
                    // every box the same size, so only the corner rendering changes.
                    LocalSquircleEnabled provides false,
                    LocalCsuAvailability provides true,
                    LocalWorkspaceProbe provides { name, modifier ->
                        modifier.onGloballyPositioned { boxes[name] = it.boundsInRoot() }
                    },
                ) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        RebootListPopupCoui()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun density(): Float = compose.density.density

    private fun dp(px: Float): Float = px / density()

    private fun box(name: String): Rect =
        boxes[name] ?: error("no node named $name; known: ${boxes.keys.sorted()}")

    private fun itemNames(): List<String> =
        boxes.keys.filter { it.startsWith("menu.reboot.item.") }
            .sortedBy { it.substringAfterLast('.').toInt() }

    private fun screenshot(name: String): Bitmap {
        val directory = File("E:\\ClaudSU\\render").apply { mkdirs() }
        val bitmap = compose.onRoot(useUnmergedTree = true).captureToImage().asAndroidBitmap()
        FileOutputStream(File(directory, "$name.png")).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        return bitmap
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /**
     * The card's own colour (its most frequent pixel) and the pixel that differs from it most in
     * luminance - the text, in both themes: dark text on a light card, light text on a dark one.
     */
    private fun cardColors(bitmap: Bitmap, area: Rect): Pair<Color, Color> {
        val counts = HashMap<Int, Int>()
        for (y in area.top.toInt() until area.bottom.toInt()) {
            for (x in area.left.toInt() until area.right.toInt()) {
                val pixel = bitmap.getPixel(x, y)
                counts[pixel] = (counts[pixel] ?: 0) + 1
            }
        }
        val backgroundArgb = counts.maxByOrNull { it.value }?.key ?: 0
        val background = Color(backgroundArgb)
        var extreme = background
        var extremeDistance = -1f
        for (argb in counts.keys) {
            val color = Color(argb)
            val distance = kotlin.math.abs(color.luminance() - background.luminance())
            if (distance > extremeDistance) {
                extremeDistance = distance
                extreme = color
            }
        }
        return background to extreme
    }

    private fun reddishPixels(bitmap: Bitmap, area: Rect): Int {
        val pixels = IntArray(bitmap.width)
        var count = 0
        for (y in area.top.toInt() until area.bottom.toInt()) {
            bitmap.getPixels(pixels, 0, bitmap.width, 0, y, bitmap.width, 1)
            for (x in area.left.toInt() until area.right.toInt()) {
                val color = pixels[x]
                val red = (color shr 16) and 0xFF
                val blue = color and 0xFF
                if (red - blue > 40 && red > 120) count++
            }
        }
        return count
    }

    @Test
    fun theIconOpensTheSheetAndItFitsThePhone() {
        open(light = false)
        assertTrue(
            "the sheet must not exist before the icon is tapped: ${boxes.keys}",
            boxes.keys.none { it.startsWith("menu.reboot.card") },
        )

        compose.onNodeWithTag(RebootAnchorTag).performClick()
        compose.waitForIdle()

        val sheet = box("menu.reboot.sheet")
        val card = box("menu.reboot.card")
        val cancel = box("menu.reboot.card.cancel")
        val items = itemNames()
        assertTrue("no rows were measured: ${boxes.keys}", items.isNotEmpty())

        val widthDp = dp(card.width)
        val heightDp = dp(sheet.height)
        println(
            "SHEET|width=${widthDp}dp|height=${heightDp}dp|card=${dp(card.width)}x${dp(card.height)}dp" +
                "|cancel=${dp(cancel.width)}x${dp(cancel.height)}dp|gap=${dp(cancel.top - card.bottom)}dp" +
                "|rows=${items.map { dp(box(it).height) }}|window=${dp(sheet.width)}x${dp(sheet.height)}dp"
        )

        assertTrue("sheet is wider than screen-48dp: $widthDp", widthDp <= 424f - 48f + 0.5f)
        assertTrue("sheet is taller than 60% of the page: $heightDp", heightDp <= 900f * 0.6f + 0.5f)
        assertTrue("sheet is not at the bottom: ${dp(sheet.bottom)}", dp(sheet.bottom) in 830f..900f)

        items.forEach { name ->
            val row = dp(box(name).height)
            assertTrue("$name is ${row}dp tall", row >= 48f - 0.5f)
            assertTrue("$name is ${row}dp tall", row <= 56f + 0.5f)
        }

        val gap = dp(cancel.top - card.bottom)
        assertEquals("the two groups must read as two cards", 12.0, gap.toDouble(), 0.6)

        // R6 on a two-card sheet: the padding belongs to the card, not to the rows inside it.
        val topGap = dp(box(items.first()).top - card.top)
        val bottomGap = dp(card.bottom - box(items.last()).bottom)
        val cancelGap = dp(box("menu.reboot.card.cancel").bottom - box("menu.reboot.action.cancel").bottom)
        println("SHEET|top_gap=${topGap}dp|bottom_gap=${bottomGap}dp|cancel_bottom_gap=${cancelGap}dp")
        assertTrue("card top padding is ${topGap}dp", topGap >= 12f - 0.5f)
        assertTrue("card bottom padding is ${bottomGap}dp", bottomGap >= 12f - 0.5f)
        assertTrue("cancel card bottom padding is ${cancelGap}dp", cancelGap >= 12f - 0.5f)

        val bitmap = screenshot("reboot_coui_dark_424_sheet")
        val (darkCard, darkText) = cardColors(bitmap, card)
        println(
            "SHEET|card=${darkCard.toArgb().toUInt().toString(16)}|text=${darkText.toArgb().toUInt().toString(16)}" +
                "|luminance=${darkCard.luminance()}|contrast=${contrast(darkCard, darkText)}"
        )
        assertTrue("the dark sheet must be dark: ${darkCard.luminance()}", darkCard.luminance() < 0.20f)
        assertTrue("label contrast ${contrast(darkCard, darkText)}", contrast(darkCard, darkText) > 4.5)

        val danger = items.filter { it.endsWith(".4") || it.endsWith(".5") }
        val redCounts = danger.map { reddishPixels(bitmap, box(it)) }
        println("SHEET|danger rows=$danger red pixels=$redCounts")
        assertTrue("EDL/Download must be drawn in the error colour: $redCounts", redCounts.all { it > 30 })
    }

    @Test
    fun theLightSheetIsLightAndStillReadable() {
        open(light = true)
        compose.onNodeWithTag(RebootAnchorTag).performClick()
        compose.waitForIdle()

        val card = box("menu.reboot.card")
        val bitmap = screenshot("reboot_coui_light_424_sheet")
        val (lightCard, lightText) = cardColors(bitmap, card)
        println(
            "SHEET|light card=${lightCard.toArgb().toUInt().toString(16)}|text=${lightText.toArgb().toUInt().toString(16)}" +
                "|luminance=${lightCard.luminance()}|contrast=${contrast(lightCard, lightText)}"
        )
        assertTrue("the light sheet must be light: ${lightCard.luminance()}", lightCard.luminance() > 0.80f)
        assertTrue("label contrast ${contrast(lightCard, lightText)}", contrast(lightCard, lightText) > 4.5)
    }
}
