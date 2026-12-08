package me.weishu.claudsu.screenshot

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.cash.paparazzi.Snapshot
import app.cash.paparazzi.SnapshotHandler
import com.android.ide.common.rendering.api.SessionParams
import com.android.resources.Density
import com.android.resources.ScreenOrientation
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import org.junit.Rule

/**
 * Writes each snapshot as `<name>.png` instead of the content-hashed names the HTML report uses.
 *
 * Paparazzi's own report is still produced; this handler is only about having a stable path a
 * person (or a diff script) can point at: `render/<name>.png` at the repository root.
 */
class NamedSnapshotHandler(private val directory: File) : SnapshotHandler {

    override fun newFrameHandler(
        snapshot: Snapshot,
        frameCount: Int,
        fps: Int,
    ): SnapshotHandler.FrameHandler = object : SnapshotHandler.FrameHandler {
        override fun handle(image: BufferedImage) {
            directory.mkdirs()
            ImageIO.write(image, "png", File(directory, "${snapshot.name}.png"))
        }

        override fun close() = Unit
    }

    override fun close() = Unit
}

/**
 * The canvas every render is drawn on.
 *
 * Paparazzi is configured in pixels while a layout reasons in dp, so the two are converted in
 * exactly one place. Density is a constant three: a dp is three pixels, which keeps text
 * metrics close to a real phone. `fontScale` is the system font-size slider, and it has to be
 * applied here rather than by multiplying sp values by hand - that is the whole point of
 * testing a layout at 2.0.
 */
object RenderCanvas {

    const val DENSITY_SCALE = 3

    fun config(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float = 1.0f,
        landscape: Boolean = false,
    ): DeviceConfig {
        val width = widthDp * DENSITY_SCALE
        val height = heightDp * DENSITY_SCALE
        return DeviceConfig.NEXUS_5.copy(
            screenWidth = if (landscape) height else width,
            screenHeight = if (landscape) width else height,
            density = Density.XXHIGH,
            fontScale = fontScale,
            orientation = if (landscape) ScreenOrientation.LANDSCAPE else ScreenOrientation.PORTRAIT,
            softButtons = false,
        )
    }

    /** Where the named PNGs land: `E:\ClaudSU\render` for this checkout. */
    fun outputDirectory(): File {
        val override = System.getProperty("claudsu.render.out")
        if (!override.isNullOrBlank()) return File(override)
        return File("../../../../render").canonicalFile
    }
}

/**
 * Base class for offline renders.
 *
 * The rule starts on a 411 dp canvas (the common Android phone width), and a test that cares
 * about a different size calls [at] first: switching per snapshot is what makes one class able
 * to draw the same page at 320, 360, 411 and 480 dp without four copies of the test.
 */
abstract class RenderTestBase(
    widthDp: Int = 411,
    heightDp: Int = 900,
    fontScale: Float = 1.0f,
) {

    @get:Rule
    val paparazzi: Paparazzi = Paparazzi(
        deviceConfig = RenderCanvas.config(widthDp, heightDp, fontScale),
        theme = "android:Theme.Material.NoActionBar",
        snapshotHandler = NamedSnapshotHandler(RenderCanvas.outputDirectory()),
    )
}

/**
 * Redraws on a canvas of the given size.
 *
 * `RenderingMode.SHRINK` keeps the PNGs a few hundred pixels wide; the numbers that matter come
 * from [LayoutProbeTest], which measures real nodes, not from counting pixels here.
 */
fun Paparazzi.at(
    widthDp: Int,
    heightDp: Int = 900,
    fontScale: Float = 1.0f,
    landscape: Boolean = false,
) {
    unsafeUpdateConfig(
        RenderCanvas.config(widthDp, heightDp, fontScale, landscape),
        "android:Theme.Material.NoActionBar",
        SessionParams.RenderingMode.SHRINK,
    )
}

/**
 * Writes every frame of a Paparazzi GIF as `anim/<name>_000.png`, `_001.png`, ...
 *
 * `gif(name, start, end, fps)` re-renders the same composition once per frame with an advancing
 * frame clock, so an animation that only has a start and an end state can be caught mid-flight.
 * The default [NamedSnapshotHandler] would overwrite itself on every frame.
 */
class AnimatedSnapshotHandler(private val directory: File) : SnapshotHandler {

    override fun newFrameHandler(
        snapshot: Snapshot,
        frameCount: Int,
        fps: Int,
    ): SnapshotHandler.FrameHandler = object : SnapshotHandler.FrameHandler {
        private var index = 0

        override fun handle(image: BufferedImage) {
            directory.mkdirs()
            val name = String.format(java.util.Locale.ROOT, "%s_%03d.png", snapshot.name, index++)
            ImageIO.write(image, "png", File(directory, name))
        }

        override fun close() = Unit
    }

    override fun close() = Unit
}
