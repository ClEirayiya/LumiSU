package me.weishu.claudsu.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import org.junit.Test

/**
 * Prints what the render canvas actually resolved to.
 *
 * Paparazzi is configured in pixels while a layout reasons in dp, so a harness that passes
 * "360 dp" and silently gets 400 dp would produce screenshots that prove nothing. This test makes
 * the conversion observable: the numbers it prints are the ones every other render is drawn at.
 */
class CanvasProbeTest : RenderTestBase(widthDp = 360, heightDp = 900, fontScale = 1.3f) {

    @Test
    fun canvas() = paparazzi.snapshot(name = "probe_canvas") {
        Probe()
    }

    @Composable
    private fun Probe() {
        val density = LocalDensity.current
        val config = LocalConfiguration.current
        println(
            "CANVAS density=${density.density} fontScale=${density.fontScale} " +
                "screenWidthDp=${config.screenWidthDp} screenHeightDp=${config.screenHeightDp} " +
                "smallestWidthDp=${config.smallestScreenWidthDp} orientation=${config.orientation}",
        )
        Box(Modifier.fillMaxSize())
    }
}
