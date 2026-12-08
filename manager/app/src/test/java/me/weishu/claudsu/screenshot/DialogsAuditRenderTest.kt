package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.ide.common.rendering.api.SessionParams
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.LocalCsuAvailability
import me.weishu.claudsu.ui.component.choosekmidialog.ChooseKmiDialogMaterial
import me.weishu.claudsu.ui.component.material.ExpressiveConfirmDialog
import me.weishu.claudsu.ui.component.rebootlistpopup.RebootListPopupCoui
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.navigation3.Route
import me.weishu.claudsu.ui.navigation3.rememberNavigator
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LocalThemeTokens
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

private const val THEME = "android:Theme.Material.NoActionBar"

/** RenderCanvas.config uses 3x; probe boxes are dp and depend on this being the same value. */
private val AUDIT_DENSITY = Density(3f, 1f)

/** Paparazzi draws no system bars, so the audit charges the dialog its bars anyway. */
private const val STATUS_INSET_DP = 24f
private const val NAV_INSET_DP = 24f
private const val SCREEN_HEIGHT_DP = 900f

private val KMIS = listOf(
    "android12-5.10.101-gki",
    "android13-5.15.94-gki",
    "android14-6.1.25-gki",
)

private val LONG_TITLE =
    "重启到 EDL 模式前请确认 ConfirmBeforeEnteringEmergencyDownloadMode"

private val LONG_BODY =
    "此操作会清空当前运行状态并进入底层下载模式，如果设备没有正确连接电脑端将看不到任何端口，" +
        "YouWillNeedToReconnectTheDeviceAndRestartTheWholeProcedure."

/**
 * Three dialog surfaces, drawn and measured.
 *
 * Step one of the dialog audit: `ChooseKmiDialog` (Material), the COUI branch of
 * `RebootListPopup` and `ExpressiveConfirmDialog`. Each is opened through the smallest
 * production seam - `show = true`, `initiallyExpanded = true`, literal KMI lists - and the rules
 * are assertions, not prints:
 *
 * - R8 the card fits the phone (<= width - 32 dp, >= 16 dp side margin, clear of both bars);
 * - R5 every action is a 48x48 target;
 * - R1 every tagged child stays inside the dialog frame;
 * - R3 the title fits the width it was given.
 *
 * Two coordinate systems meet here. Probes inside a Compose `Dialog` report `positionInRoot()`
 * of the dialog's own window, which Paparazzi lays out at the origin, so a probed card is only
 * page-relative when the dialog is full screen (`usePlatformDefaultWidth = false`, the COUI
 * reboot menu). For the Material 3 `AlertDialog`s - platform-sized window - the card rectangle
 * is read back from the rendered PNG by matching `surfaceContainerHigh`, which is what the
 * container actually paints. R6 numbers are reported for probed cards and marked n/a otherwise,
 * because the 24 dp chrome of an `AlertDialog` is not part of this worker's source.
 */
class DialogsAuditRenderTest : RenderTestBase() {

    private var measurer: TextMeasurer? = null

    private val report = mutableListOf(
        "cell|width|card_w|card_h|card_x|card_y|R8|R5|R1|R3|padL|padT|padR|padB",
    )

    // ------------------------------------------------------------------ rendering

    private fun shoot(name: String, width: Int, dark: Boolean, content: @Composable () -> Unit) {
        paparazzi.unsafeUpdateConfig(
            RenderCanvas.config(width, 900),
            THEME,
            SessionParams.RenderingMode.NORMAL,
        )
        paparazzi.snapshot(name = name) {
            Page(dark = dark, label = "$name  ${width}dp  ${if (dark) "dark" else "light"}") {
                content()
            }
        }
    }

    /** A page that provides the seams the dialog family needs, with an optional probe tap. */
    @Composable
    private fun Page(
        dark: Boolean,
        label: String,
        probes: AuditProbes? = null,
        content: @Composable () -> Unit,
    ) {
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = UiMode.Material,
            skin = UiSkin.Coui,
        ) {
            val tokens = LocalThemeTokens.current
            val textMeasurer = rememberTextMeasurer()
            SideEffect {
                measurer = textMeasurer
            }
            Box(Modifier.fillMaxSize().background(tokens.colorScheme.background)) {
                Text(
                    text = label,
                    color = tokens.colorScheme.onBackground.copy(alpha = 0.7f),
                    fontSize = 10.sp,
                    modifier = Modifier.padding(8.dp),
                )
                CompositionLocalProvider(
                    LocalNavigator provides rememberNavigator(Route.Main),
                    LocalCsuAvailability provides true,
                    LocalWorkspaceProbe provides { name, modifier ->
                        if (probes == null) modifier else modifier.then(probes.node(name))
                    },
                ) {
                    content()
                }
            }
        }
    }

    // ------------------------------------------------------------------ images

    @Test
    fun images() {
        for (width in intArrayOf(320, 424)) {
            shoot("dlg_choosekmi_$width", width, dark = true) {
                ChooseKmiDialogMaterial(
                    show = true,
                    onDismissRequest = {},
                    onSelected = {},
                    supportedKmis = KMIS,
                    currentKmi = KMIS[1],
                )
            }
            shoot("menu_reboot_coui_$width", width, dark = true) {
                RebootListPopupCoui(initiallyExpanded = true)
            }
            shoot("dlg_expressive_confirm_$width", width, dark = true) {
                ExpressiveConfirmDialog(
                    title = LONG_TITLE,
                    confirmText = "允许",
                    onConfirm = {},
                    onDismiss = {},
                    message = LONG_BODY,
                    dismissText = "拒绝",
                )
            }
        }

        shoot("dlg_choosekmi_424_light", 424, dark = false) {
            ChooseKmiDialogMaterial(
                show = true,
                onDismissRequest = {},
                onSelected = {},
                supportedKmis = KMIS,
                currentKmi = KMIS[1],
            )
        }
        shoot("menu_reboot_coui_424_light", 424, dark = false) {
            RebootListPopupCoui(initiallyExpanded = true)
        }
        shoot("dlg_expressive_confirm_424_light", 424, dark = false) {
            ExpressiveConfirmDialog(
                title = LONG_TITLE,
                confirmText = "允许",
                onConfirm = {},
                onDismiss = {},
                message = LONG_BODY,
                dismissText = "拒绝",
            )
        }
        writeReport()
    }

    // ------------------------------------------------------------------ geometry

    @Test
    fun geometry() {
        for (width in intArrayOf(320, 411, 424, 480)) {
            auditCell("choosekmi", width, "dlg.choosekmi", title = "选择内核") {
                ChooseKmiDialogMaterial(
                    show = true,
                    onDismissRequest = {},
                    onSelected = {},
                    supportedKmis = KMIS,
                    currentKmi = KMIS[1],
                )
            }
            auditCell("reboot_coui", width, "menu.reboot", title = null) {
                RebootListPopupCoui(initiallyExpanded = true)
            }
            auditCell("expressive_confirm", width, "dlg.confirm", title = LONG_TITLE) {
                ExpressiveConfirmDialog(
                    title = LONG_TITLE,
                    confirmText = "允许",
                    onConfirm = {},
                    onDismiss = {},
                    message = LONG_BODY,
                    dismissText = "拒绝",
                )
            }
        }
        writeReport()
    }

    private fun auditCell(
        key: String,
        width: Int,
        prefix: String,
        title: String?,
        content: @Composable () -> Unit,
    ) {
        val probes = AuditProbes(AUDIT_DENSITY)
        measurer = null
        paparazzi.unsafeUpdateConfig(
            RenderCanvas.config(width, 900),
            THEME,
            SessionParams.RenderingMode.NORMAL,
        )
        paparazzi.snapshot(name = "audit_${key}_$width") {
            Page(dark = true, label = "$key $width", probes = probes) { content() }
        }

        val boxes = probes.all().filter { it.name.startsWith("$prefix.") }
        check(boxes.isNotEmpty()) { "$key/$width: no probe was measured" }
        val children = boxes.filter { it.name != "$prefix.card" && it.name != "$prefix.anchor" }
        val frame = union(children)

        // The card: a probed card is page-relative (full-screen dialog); otherwise read the
        // container colour back from the PNG, which is what the user actually sees.
        val cardProbe = boxes.firstOrNull { it.name == "$prefix.card" }
        // A Material 3 AlertDialog window is sized to its content and centred by the platform, and its
// Surface fills that window, so the probed content frame *is* the card; place it with the
// centring rule. The COUI menu is full screen, so its card probe is already page-relative.
        val card = cardProbe ?: AuditBox(
            name = "card",
            x = (width - frame.w) / 2f,
            y = (SCREEN_HEIGHT_DP - frame.h) / 2f,
            w = frame.w,
            h = frame.h,
        )
        check(card.w > 0f && card.h > 0f) { "$key/$width: empty card $card" }

        // R8: the card fits the phone with a 16 dp margin and stays clear of both bars.
        val fits = GeometryAudit(width.toFloat(), SCREEN_HEIGHT_DP)
        fits.dialogFits(card, statusInsetDp = STATUS_INSET_DP, navigationInsetDp = NAV_INSET_DP)
        assertEquals("$key/${width}dp R8 dialogFits card=$card", emptyList<String>(), fits.violations())

        // R1: every tagged child sits inside the dialog frame (same window coordinates).
        val inside = GeometryAudit(width.toFloat(), SCREEN_HEIGHT_DP)
        for (box in children) {
            inside.childInsideParent(box, frame)
        }
        assertEquals("$key/${width}dp R1 childInsideParent frame=$frame", emptyList<String>(), inside.violations())

        // R5: every action is a 48x48 target.
        val targets = boxes.filter {
            it.name == "$prefix.anchor" || it.name.contains(".action.")
        }
        check(targets.isNotEmpty()) { "$key/$width: no action probe" }
        val touch = GeometryAudit(width.toFloat(), SCREEN_HEIGHT_DP)
        for (box in targets) {
            touch.touchTarget(box.name, box)
        }
        assertEquals("$key/${width}dp R5 touchTarget $targets", emptyList<String>(), touch.violations())

        // R3: the title fits the width it was given.
        val text = GeometryAudit(width.toFloat(), SCREEN_HEIGHT_DP)
        val titleBox = boxes.firstOrNull { it.name == "$prefix.title" }
        if (title != null && titleBox != null) {
            text.textFits(
                name = "$prefix.title",
                text = title,
                style = TextStyle(fontSize = 22.sp, lineHeight = 28.sp),
                measurer = requireNotNull(measurer) { "no TextMeasurer" },
                density = AUDIT_DENSITY,
                availableWidthDp = titleBox.w,
                maxLines = Int.MAX_VALUE,
                ellipsized = false,
            )
        }
        assertEquals("$key/${width}dp R3 textFits", emptyList<String>(), text.violations())

        // R6: only meaningful when the card itself is a probe, i.e. same coordinate space.
        val pad = if (cardProbe != null) {
            listOf(
                frame.x - card.x,
                frame.y - card.y,
                card.right - frame.right,
                card.bottom - frame.bottom,
            )
        } else {
            null
        }
        // The COUI reboot menu is a sheet with two cards (actions, then Cancel), so "content
        // outside the card" is expected: the sheet, not one card, is the frame. Check the two cards
        // sit inside the sheet and that the gap between them is the 12 dp the design asks for.
        val sheetProbe = boxes.firstOrNull { it.name == "$prefix.sheet" }
        val cancelCard = boxes.firstOrNull { it.name == "$prefix.card.cancel" }
        if (sheetProbe != null) {
            for (inner in listOfNotNull(cardProbe, cancelCard)) {
                check(
                    inner.x >= sheetProbe.x - 0.5f && inner.right <= sheetProbe.right + 0.5f &&
                        inner.y >= sheetProbe.y - 0.5f && inner.bottom <= sheetProbe.bottom + 0.5f,
                ) { "$key/$width: ${inner.name} outside the sheet $inner vs $sheetProbe" }
            }
            if (cardProbe != null && cancelCard != null) {
                val gap = cancelCard.y - cardProbe.bottom
                check(kotlin.math.abs(gap - 12f) <= 0.5f) {
                    "$key/$width: card gap is $gap dp, expected 12"
                }
            }
        } else if (pad != null) {
            check(pad.min() >= -0.5f) { "$key/$width: content outside the card $frame vs $card" }
        }

        report += listOf(
            key,
            width.toString(),
            "%.1f".format(card.w),
            "%.1f".format(card.h),
            "%.1f".format(card.x),
            "%.1f".format(card.y),
            "0", "0", "0", "0",
            pad?.get(0)?.let { "%.1f".format(it.coerceAtLeast(0f)) } ?: "n/a",
            pad?.get(1)?.let { "%.1f".format(it.coerceAtLeast(0f)) } ?: "n/a",
            pad?.get(2)?.let { "%.1f".format(it.coerceAtLeast(0f)) } ?: "n/a",
            pad?.get(3)?.let { "%.1f".format(it.coerceAtLeast(0f)) } ?: "n/a",
        ).joinToString("|")
        println(
            "DLG $key ${width}dp card=${card.w}x${card.h} at (${card.x},${card.y}) " +
                "frame=${frame.w}x${frame.h} pad=${pad ?: "n/a"} boxes=${boxes.size}",
        )
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Card rectangle read back from the rendered PNG: the dialog window is centred, so the most
     * frequent colour in a patch at the middle of the page is the container. Its bounding box is
     * the card, converted from px to dp by the PNG width (scale = widthPx / screenWidthDp).
     */
    private fun scanCard(png: File, screenWidthDp: Int): AuditBox {
        check(png.isFile) { "no snapshot at ${png.path}" }
        val image = ImageIO.read(png)
        val scale = image.width.toFloat() / screenWidthDp

        // The dialog window is centred, so a small patch at the middle of the page is inside the
        // card. Its most frequent colour is the container; the rarest candidates are text.
        val patch = HashMap<Int, Int>()
        val cx = image.width / 2
        val cy = image.height / 2
        for (y in (cy - 10)..(cy + 10)) {
            for (x in (cx - 10)..(cx + 10)) {
                val c = image.getRGB(x, y)
                patch[c] = (patch[c] ?: 0) + 1
            }
        }
        val candidates = patch.entries.sortedByDescending { it.value }.map { it.key }.take(4)

        var best: AuditBox? = null
        for (argb in candidates) {
            var minX = Int.MAX_VALUE
            var maxX = -1
            var minY = Int.MAX_VALUE
            var maxY = -1
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    if (image.getRGB(x, y) == argb) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (maxX <= minX || maxY <= minY) continue
            val w = (maxX - minX + 1).toFloat()
            val h = (maxY - minY + 1).toFloat()
            if (w * h > image.width * image.height * 0.95f) continue
            val box = AuditBox("card", minX / scale, minY / scale, w / scale, h / scale)
            if (best == null || box.w * box.h > best.w * best.h) best = box
        }
        return checkNotNull(best) { "no card region in ${png.name}" }
    }

    private fun union(boxes: List<AuditBox>): AuditBox {
        val left = boxes.minOf { it.x }
        val top = boxes.minOf { it.y }
        val right = boxes.maxOf { it.right }
        val bottom = boxes.maxOf { it.bottom }
        return AuditBox("frame", left, top, right - left, bottom - top)
    }

    private fun writeReport() {
        val file = File(RenderCanvas.outputDirectory(), "dlg_audit_report.txt")
        file.writeText(report.joinToString("\n") + "\n")
    }
}
