package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.navigation3.Route
import me.weishu.claudsu.ui.navigation3.rememberNavigator
import me.weishu.claudsu.ui.screen.about.AboutScreenActions
import me.weishu.claudsu.ui.screen.about.AboutScreenMaterial
import me.weishu.claudsu.ui.screen.about.AboutScreenMiuix
import me.weishu.claudsu.ui.screen.about.AboutUiState
import me.weishu.claudsu.ui.screen.about.DeveloperInfo
import me.weishu.claudsu.ui.screen.about.LinkInfo
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * The about page, drawn by all four themes the picker offers.
 *
 * This is the sample the rest of the 1.0.20 matrix is measured against, so it renders the real
 * page (not a stand-in) at the user's own width: 424 dp, the 1272 px / 3.0 density phone that
 * produced the screenshots this rework started from.
 *
 * What is asserted, per cell:
 *
 *  * both developer rows exist and are 56–72 dp tall (m27581 item 5) — the height comes from
 *    the probe inside `AboutMaterial` / `AboutMiuix`, so a row that silently collapses fails;
 *  * the rows do not overlap and the second one is fully inside the page;
 *  * the developer name, measured with the same 16 sp the rows use, fits one line in the space
 *    left after the 40 dp avatar and its 12 dp gap;
 *  * the rendered PNG is fully opaque — a transparent page was D-04, the defect that let the
 *    previous screen's text show through.
 *
 * What is *not* asserted here: that tapping the group row opens the URL. Paparazzi has no input
 * injection, so that is checked as a resource fact in [AboutResourcesTest] plus the single
 * `actions.onOpenLink(...)` call in each renderer.
 */
class AboutAuditRenderTest : RenderTestBase(widthDp = WIDTH_DP, heightDp = HEIGHT_DP) {

    private enum class Style(val tag: String, val mode: UiMode, val skin: UiSkin) {
        Miuix("miuix", UiMode.Miuix, UiSkin.Classic),
        Material("material", UiMode.Material, UiSkin.Classic),
        FlClash("flclash", UiMode.Material, UiSkin.FlClash),
        Coui("coui", UiMode.Material, UiSkin.Coui),
    }

    private data class Capture(
        val probes: AuditProbes,
        val density: Density,
        val measurer: TextMeasurer,
    )

    /** The group label the strings carry; the row must be able to draw it whole. */
    private val groupLabel = "LumiSU 官方交流群"

    private val state = AboutUiState(
        title = "About",
        appName = "LumiSU",
        versionName = "1.0.20-test",
        links = listOf(
            LinkInfo("Source code at GitHub", "https://example.invalid/source"),
            LinkInfo("Telegram channel", "https://example.invalid/telegram"),
            LinkInfo(groupLabel, "https://example.invalid/group"),
        ),
        developersTitle = "开发者",
        developers = listOf(
            DeveloperInfo(name = "开发者", avatar = R.drawable.developer_one),
            DeveloperInfo(name = "开发者", avatar = R.drawable.developer_two),
        ),
    )

    private val actions = AboutScreenActions(onBack = {}, onOpenLink = {})

    @Composable
    private fun Frame(style: Style, dark: Boolean, onCapture: (Capture) -> Unit) {
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = style.mode,
            skin = style.skin,
        ) {
            val density = LocalDensity.current
            val probes = remember { AuditProbes(density) }
            val measurer = rememberTextMeasurer()
            val navigator = rememberNavigator(Route.Home)
            onCapture(Capture(probes, density, measurer))
            CompositionLocalProvider(
                LocalWorkspaceProbe provides { name, modifier -> modifier.then(probes.node(name)) },
                LocalNavigator provides navigator,
                LocalUiMode provides style.mode,
            ) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    when (style.mode) {
                        UiMode.Miuix -> AboutScreenMiuix(state = state, actions = actions)
                        UiMode.Material -> AboutScreenMaterial(state = state, actions = actions)
                    }
                }
            }
        }
    }

    private fun render(name: String, style: Style, dark: Boolean): String {
        var capture: Capture? = null
        paparazzi.at(WIDTH_DP, HEIGHT_DP)
        paparazzi.snapshot(name = name) {
            Frame(style, dark) { capture = it }
        }
        val c = requireNotNull(capture) { "$name produced no probes" }
        val summary = audit(name, c)
        assertOpaque(name)
        return summary
    }

    private fun audit(cell: String, capture: Capture): String {
        val rows = (0..1).map { index ->
            requireNotNull(capture.probes.box("about.dev_row_$index")) {
                "$cell: about.dev_row_$index was never composed — the developer section is below " +
                    "the fold or the row lost its probe"
            }
        }
        rows.forEachIndexed { index, row ->
            check(row.h in MIN_ROW - TOLERANCE..MAX_ROW + TOLERANCE) {
                "$cell: developer row $index is ${row.h} dp tall, must be $MIN_ROW..$MAX_ROW"
            }
            check(row.w > 0f) { "$cell: developer row $index has no width" }
            check(row.x >= -TOLERANCE && row.right <= WIDTH_DP + TOLERANCE) {
                "$cell: developer row $index sits at x ${row.x}..${row.right}, outside the $WIDTH_DP dp page"
            }
        }
        check(!rows[0].intersects(rows[1])) {
            "$cell: developer rows overlap — ${rows[0]} vs ${rows[1]}"
        }
        check(rows[1].bottom <= HEIGHT_DP + TOLERANCE) {
            "$cell: the second developer row ends at ${rows[1].bottom} dp, past the $HEIGHT_DP dp viewport"
        }

        // The avatar is 40 dp with a 12 dp gap and 16 dp of padding on each side; what is left is
        // what the name has to fit into, at the same 16 sp the rows draw it with.
        val nameWidthDp = rows[0].w - 16f * 2 - AVATAR_DP - AVATAR_GAP_DP
        val layout = capture.measurer.measure(
            text = AnnotatedString(state.developers[0].name),
            style = TextStyle(fontSize = 16.sp),
            maxLines = 1,
            constraints = Constraints(
                maxWidth = with(capture.density) { nameWidthDp.dp.roundToPx() },
            ),
        )
        check(!layout.hasVisualOverflow) {
            "$cell: the developer name needs ${layout.size.width / capture.density.density} dp but " +
                "only $nameWidthDp dp is left beside the avatar"
        }

        // The one group entry must be on screen and readable: three link rows, the last of which
        // is the official group. The label is measured at the 16 sp both link renderers use, and
        // the space it may take excludes the row's 16 dp of padding and 24 dp chevron area.
        val linkRows = (0..2).map { index ->
            requireNotNull(capture.probes.box("about.link_row_$index")) {
                "$cell: about.link_row_$index is missing — the group row fell out of the page"
            }
        }
        check(capture.probes.all().none { it.name == "about.link_row_3" }) {
            "$cell: a fourth link row exists; the group entry is supposed to be the only addition"
        }
        val groupRow = linkRows[2]
        check(groupRow.h >= TOUCH_DP - TOLERANCE) {
            "$cell: the group row is ${groupRow.h} dp tall, below the $TOUCH_DP dp touch floor"
        }
        check(groupRow.bottom <= HEIGHT_DP + TOLERANCE) {
            "$cell: the group row ends at ${groupRow.bottom} dp, past the $HEIGHT_DP dp viewport"
        }
        val groupWidthDp = groupRow.w - 16f * 2 - 24f
        val groupLayout = capture.measurer.measure(
            text = AnnotatedString(groupLabel),
            style = TextStyle(fontSize = 16.sp),
            maxLines = 1,
            constraints = Constraints(maxWidth = with(capture.density) { groupWidthDp.dp.roundToPx() }),
        )
        check(!groupLayout.hasVisualOverflow) {
            "$cell: \"$groupLabel\" needs ${groupLayout.size.width / capture.density.density} dp " +
                "but the row leaves $groupWidthDp dp"
        }
        return "rows=${"%.1f".format(rows[0].h)}/${"%.1f".format(rows[1].h)} " +
            "y=${"%.1f".format(rows[0].y)}/${"%.1f".format(rows[1].y)} " +
            "links=${"%.1f".format(groupRow.h)}@${"%.1f".format(groupRow.y)} " +
            "group=${"%.1f".format(groupLayout.size.width / capture.density.density)}/$groupWidthDp dp"
    }

    private fun assertOpaque(name: String) {
        val file = File(RenderCanvas.outputDirectory(), "$name.png")
        check(file.isFile) { "$name: no PNG at ${file.absolutePath}" }
        val image = ImageIO.read(file)
        var transparent = 0
        for (y in 0 until image.height step 7) {
            for (x in 0 until image.width step 7) {
                if (image.getRGB(x, y) ushr 24 and 0xFF < 255) transparent++
            }
        }
        check(transparent == 0) { "$name: $transparent sampled pixels are not opaque" }
    }

    @Test
    fun fourThemes() {
        for (style in Style.entries) {
            for (dark in listOf(true, false)) {
                val name = "about_${style.tag}_${if (dark) "dark" else "light"}_w$WIDTH_DP"
                val summary = render(name, style, dark)
                println("ABOUT|$name|$summary")
            }
        }
    }

    private companion object {
        const val WIDTH_DP = 424

        /** Tall enough that the Miuix logo block plus both cards fit without scrolling. */
        const val HEIGHT_DP = 1000

        const val MIN_ROW = 56f
        const val MAX_ROW = 72f
        const val AVATAR_DP = 40f
        const val AVATAR_GAP_DP = 12f
        const val TOUCH_DP = 48f
        const val TOLERANCE = 0.5f
    }
}
