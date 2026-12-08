package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.suqi8.coui.kmp.basic.FloatingNavigationBar
import io.github.suqi8.coui.kmp.basic.FloatingNavigationBarItem
import io.github.suqi8.coui.kmp.theme.COUITheme
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.CouiFloatingBar
import me.weishu.claudsu.ui.workspace.CouiNavItem
import me.weishu.claudsu.ui.workspace.CouiTabIcons
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * A: proof that the page's bar is COUI's bar and not a look-alike.
 *
 * The same four items, the same selection and the same frame are rendered twice: once through the
 * wrapper the page actually uses, once as a bare `FloatingNavigationBar`. If anyone re-introduces a
 * hand-drawn capsule, background or corner radius, the two pictures stop matching and this test
 * fails on the pixel count.
 */
class CouiBarPixelDiffTest : RenderTestBase(widthDp = 424, heightDp = 160) {
    private val labels = listOf("Home", "Access", "Modules", "Settings")

    private fun items(): List<CouiNavItem> = labels.mapIndexed { index, label ->
        CouiNavItem(icon = CouiTabIcons[index], label = label)
    }

    @Composable
    private fun frame(content: @Composable () -> Unit) {
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = ColorMode.DARK, keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = UiMode.Material,
            skin = UiSkin.Coui,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(COUITheme.colorScheme.backgroundWithCard)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                content()
            }
        }
    }

    @Test
    fun thePageBarIsPixelIdenticalToTheBareCouiBar() {
        paparazzi.at(424, 160)
        paparazzi.snapshot(name = "couibar_app_w424") {
            frame {
                CouiFloatingBar(
                    selectedIndex = 1,
                    items = items(),
                    onSelected = {},
                    materialEffect = false,
                )
            }
        }
        paparazzi.snapshot(name = "couibar_official_w424") {
            frame {
                // The bare component, called exactly the way COUI documents it.
                FloatingNavigationBar(modifier = Modifier.fillMaxWidth(), materialEffect = false) {
                    items().forEachIndexed { index, item ->
                        FloatingNavigationBarItem(
                            selected = index == 1,
                            onClick = {},
                            icon = item.icon,
                            label = item.label,
                        )
                    }
                }
            }
        }

        val app = waitFor("couibar_app_w424")
        val official = waitFor("couibar_official_w424")
        val a = ImageIO.read(app)
        val b = ImageIO.read(official)
        val diff = compare(a, b)
        println(
            "PIXELDIFF|couibar|size=${a.width}x${a.height}|different=${diff.pixels}" +
                "|ratio=${"%.6f".format(diff.ratio)}|max=${diff.maxChannel}",
        )
        assertTrue("the two renders have different sizes", a.width == b.width && a.height == b.height)
        assertTrue(
            "the page bar is not the COUI bar: ${diff.pixels} pixels differ (${diff.ratio})",
            diff.ratio <= 0.0005,
        )
    }

    private fun waitFor(name: String): File {
        val file = File(RenderCanvas.outputDirectory(), "$name.png")
        repeat(50) {
            if (file.isFile && file.length() > 0) return file
            Thread.sleep(100)
        }
        error("snapshot was not written: ${file.absolutePath}")
    }

    private data class Diff(val pixels: Int, val ratio: Double, val maxChannel: Int)

    private fun compare(a: BufferedImage, b: BufferedImage): Diff {
        if (a.width != b.width || a.height != b.height) return Diff(a.width * a.height, 1.0, 255)
        var differing = 0
        var max = 0
        val total = a.width * a.height
        for (y in 0 until a.height) {
            for (x in 0 until a.width) {
                val pa = a.getRGB(x, y)
                val pb = b.getRGB(x, y)
                if (pa == pb) continue
                val d = maxOf(
                    kotlin.math.abs((pa shr 16 and 0xFF) - (pb shr 16 and 0xFF)),
                    kotlin.math.abs((pa shr 8 and 0xFF) - (pb shr 8 and 0xFF)),
                    kotlin.math.abs((pa and 0xFF) - (pb and 0xFF)),
                )
                max = maxOf(max, d)
                // Antialiasing on identical geometry stays within one step; anything bigger is
                // a different drawing, not a rounding difference.
                if (d > 1) differing++
            }
        }
        return Diff(differing, differing.toDouble() / total, max)
    }
}
