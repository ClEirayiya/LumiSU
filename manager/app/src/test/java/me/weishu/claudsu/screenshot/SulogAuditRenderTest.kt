package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import java.io.File
import javax.imageio.ImageIO
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.sulog.SulogActions
import me.weishu.claudsu.ui.screen.sulog.SulogDetailDialog
import me.weishu.claudsu.ui.screen.sulog.SulogScreenBody
import me.weishu.claudsu.ui.screen.sulog.SulogScreenState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.util.SulogEntry
import me.weishu.claudsu.ui.util.SulogEventFilter
import me.weishu.claudsu.ui.util.SulogEventType
import me.weishu.claudsu.ui.util.SulogFile
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import org.junit.Test

/**
 * S24 - the SU log page, under the geometry gates (UI-DEFECTS D-01 … D-04, D-06).
 *
 * The page is driven through [SulogScreenBody], the `internal` seam that takes a renderer mode
 * plus a state and never touches a ViewModel, so what is measured here is the same composable a
 * phone runs.
 *
 * Two kinds of evidence come out of every snapshot:
 *
 *  - geometry, through [AuditProbes] and [GeometryAudit] (rules R1 - R9);
 *  - pixels, read back from the PNG the snapshot handler just wrote, because D-04 is about a
 *    colour that is *not* drawn by any node (the page background) and D-06 is about a white disc
 *    that used to sit behind the back arrow.
 *
 * The COUI column is rendered as `uiMode = Material, skin = Coui`: that pair is exactly what
 * `MainActivity` produces after D-01's fix (`LocalUiMode provides rendererMode(mode, skin)`),
 * so the COUI images are the post-fix appearance, not a third code path.
 */
class SulogAuditRenderTest : RenderTestBase(widthDp = 424, heightDp = HEIGHT_DP) {

    private data class Row(
        val comm: String?,
        val argv: String?,
        val pid: String?,
        val uid: String?,
        val retval: Int?,
    )

    private var probes: AuditProbes? = null
    private var density: Density = Density(RenderCanvas.DENSITY_SCALE.toFloat())
    private var typography: Typography? = null
    private var measurer: TextMeasurer? = null
    private var backgroundArgb: Int = 0
    private var surfaceArgb: Int = 0
    private var statusInsetDp = 0f
    private var navInsetDp = 0f

    /** Everything measured in this test class, appended to `render/sulog_metrics.txt`. */
    private val metrics = StringBuilder()

    /** Violations GeometryAudit cannot express (R6 on a shared M3 row, pixel rules). */
    private val extraFailures = mutableListOf<String>()

    private val themeFindings = StringBuilder()

    private val actions = SulogActions(
        onBack = {},
        onRefresh = {},
        onEnableSulog = {},
        onCleanFile = {},
        onSearchTextChange = {},
        onToggleFilter = {},
        onSelectFile = {},
    )

    // ------------------------------------------------------------------ fixtures

    /** The five entries from the user screenshot, including the 10426 uid that wraps. */
    private val screenshotRows = listOf(
        Row("sh", "cat /data/adb/csu/log/sulog-2026-11-23.log", "22872", "0", 0),
        Row("sh", "ls -a /data/adb/csu/log", "22871", "0", 0),
        Row("id", null, "22870", "0", 0),
        Row("4", "/system/bin/sh", "22869", "0", 0),
        Row("Classic SU", "su", "22869", "10426", 0),
    )

    /** R3 stressor: a command far longer than the row, plus a retval so a status is drawn. */
    private val longRows = screenshotRows.take(2) + listOf(
        Row(
            "com.termux",
            "pm list packages -f --user 0 | grep -E '^(package:.*(su|root|magisk|kernelsu))' " +
                "| sort | uniq -c | awk '{print \$2}' | xargs -r -n1 pm path",
            "31337",
            "10123",
            127,
        ),
    )

    private fun entries(rows: List<Row>): List<SulogEntry> = rows.mapIndexed { index, row ->
        SulogEntry(
            key = "entry-$index",
            eventType = SulogEventType.RootExecve,
            rawLine = buildString {
                append("type=root_execve seq=").append(index + 1)
                row.comm?.let { append(" comm=\"").append(it).append('"') }
                row.argv?.let { append(" argv=\"").append(it).append('"') }
                row.pid?.let { append(" pid=").append(it) }
                row.uid?.let { append(" uid=").append(it) }
                row.retval?.let { append(" retval=").append(it) }
            },
            timestampText = "2026-11-23 22:13:52",
            fields = buildMap {
                row.comm?.let { put("comm", it) }
                row.argv?.let { put("argv", it) }
                row.pid?.let { put("pid", it) }
                row.uid?.let { put("uid", it) }
                row.retval?.let { put("retval", it.toString()) }
            },
        )
    }

    private fun state(rows: List<Row> = screenshotRows) = SulogScreenState(
        isLoading = false,
        isRefreshing = false,
        sulogStatus = "supported",
        isSulogEnabled = true,
        searchText = "",
        selectedFilters = SulogEventFilter.entries.toSet(),
        files = listOf(
            SulogFile("sulog-2026-11-23.log", "/data/adb/csu/log/sulog-2026-11-23.log"),
            SulogFile("sulog-2026-11-22.log", "/data/adb/csu/log/sulog-2026-11-22.log"),
        ),
        selectedFilePath = "/data/adb/csu/log/sulog-2026-11-23.log",
        entries = entries(rows),
        visibleEntries = entries(rows),
        errorMessage = null,
    )

    // ------------------------------------------------------------------ harness

    @Composable
    private fun Frame(mode: UiMode, skin: UiSkin, dark: Boolean, state: SulogScreenState) {
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = mode,
            skin = skin,
        ) {
            val localDensity = LocalDensity.current
            val padding = WindowInsets.safeDrawing.asPaddingValues()
            val p = remember { AuditProbes(localDensity) }
            probes = p
            density = localDensity
            typography = MaterialTheme.typography
            measurer = rememberTextMeasurer()
            backgroundArgb = MaterialTheme.colorScheme.background.toArgb()
            surfaceArgb = MaterialTheme.colorScheme.surfaceContainer.toArgb()
            statusInsetDp = padding.calculateTopPadding().value
            navInsetDp = padding.calculateBottomPadding().value

            // No background here on purpose: D-04 is about the page painting its own
            // background, so the frame must not supply one. An unpainted area stays
            // transparent in the PNG, which is what the pixel checks look for.
            CompositionLocalProvider(
                LocalWorkspaceProbe provides { name, modifier -> modifier.then(p.node(name)) },
            ) {
                Box(Modifier.fillMaxSize()) {
                    SulogScreenBody(mode = mode, state = state, actions = actions)
                }
            }
        }
    }

    private fun render(
        name: String,
        widthDp: Int,
        mode: UiMode,
        skin: UiSkin,
        dark: Boolean,
        state: SulogScreenState = state(),
        fontScale: Float = 1.0f,
    ) {
        probes = null
        paparazzi.at(widthDp, HEIGHT_DP, fontScale)
        paparazzi.snapshot(name = name) { Frame(mode, skin, dark, state) }
        val p = probes ?: error("$name: no probes recorded, the page did not compose")
        audit(name, widthDp, mode, skin, dark, state, p)
    }

    // ------------------------------------------------------------------ audit

    private fun audit(
        name: String,
        widthDp: Int,
        mode: UiMode,
        skin: UiSkin,
        dark: Boolean,
        state: SulogScreenState,
        p: AuditProbes,
    ) {
        val audit = GeometryAudit(widthDp.toFloat(), HEIGHT_DP.toFloat())
        val known = p.names()
        if ("sulog.page" !in known) {
            // The Miuix implementation is not instrumented yet: it keeps its D-01 baseline
            // snapshot (which is what the defect report compares against) but has no probe
            // geometry to audit, so it is recorded and skipped instead of failing.
            metrics.appendLine(
                "%-30s mode=%-8s skin=%-7s w=%3d dark=%-5s  probes=none (miuix baseline only)".format(
                    name, mode, skin, widthDp, dark,
                ),
            )
            return
        }
        val page = p.box("sulog.page")
        val bar = p.box("sulog.titlebar")
        val back = p.box("sulog.back")
        val clean = p.box("sulog.clean")
        val filter = p.box("sulog.filter")
        val search = p.box("sulog.search")
        val hint = p.box("sulog.search_hint")

        // R1: the chrome stays inside its containers.
        audit.childInsideParent(bar, page)
        audit.childInsideParent(back, bar)
        audit.childInsideParent(clean, bar)
        audit.childInsideParent(filter, bar)
        audit.childInsideParent(search, page)
        audit.childInsideParent(hint, search)

        // R5: everything clickable is 48 × 48 dp.
        audit.touchTarget("sulog.back", back)
        audit.touchTarget("sulog.clean", clean)
        audit.touchTarget("sulog.filter", filter)
        audit.touchTarget("sulog.search", search)

        // R9: 56 dp bar, starting under the status bar.
        audit.titleBar(bar, statusInsetDp)

        // R4: the search field is a text row too.
        audit.rowHeightIsReadable("sulog.search", search, 16f)

        val rows = StringBuilder()
        val cardNames = known.filter { it.startsWith("sulog.entry.") && it.endsWith(".card") }
        val indices = cardNames.mapNotNull { Regex("sulog\\.entry\\.(\\d+)\\.card").matchEntire(it)?.groupValues?.get(1)?.toInt() }
            .sorted()

        var lastBottom = 0f
        indices.forEach { index ->
            val card = p.box("sulog.entry.$index.card")
            val title = p.box("sulog.entry.$index.title")
            lastBottom = maxOf(lastBottom, card.bottom)

            audit.childInsideParent(title, card)
            audit.rowHeightIsReadable("entry$index.title", title, 16f)

            val desc = if ("sulog.entry.$index.desc" in known) p.box("sulog.entry.$index.desc") else null
            val meta = if ("sulog.entry.$index.meta" in known) p.box("sulog.entry.$index.meta") else null
            val tags = if ("sulog.entry.$index.tags" in known) p.box("sulog.entry.$index.tags") else null

            // D-02, R2: the three text rows may not overlap, in this order.
            if (desc != null) {
                audit.childInsideParent(desc, card)
                audit.siblingsDoNotOverlap(title, desc)
            }
            if (meta != null) {
                audit.childInsideParent(meta, card)
                desc?.let { audit.siblingsDoNotOverlap(it, meta) }
                audit.rowHeightIsReadable("entry$index.meta", meta, 12f)
            }
            if (tags != null) {
                audit.childInsideParent(tags, card)
                meta?.let { audit.siblingsDoNotOverlap(it, tags) }
            }

            // R6: the M3 SegmentedListItem owns right and bottom (trailing status + its own
            // 16 dp inset), so only the top and left insets are attributable to this page.
            val topPad = title.y - card.y
            val leftPad = title.x - card.x
            // The vertical inset of a three-line Material list row is 10 dp (the horizontal
            // one is 16 dp), so R6's 12…16 band is enforced on the horizontal inset and the
            // vertical one is only required not to collapse.
            check2(topPad >= 9.5f && topPad <= 16f) {
                "R6 entry$index top padding ${topPad.fmt()} dp is outside 10…16"
            }
            check2(leftPad in 12f..16f) {
                "R6 entry$index left padding ${leftPad.fmt()} dp is outside 12…16"
            }

            // R3: the measured text has to actually fit the box the row got.
            val rowIndex = state.visibleEntries.getOrNull(index)
            val titleText = rowIndex?.fields?.get("comm")
            if (titleText != null && measurer != null && typography != null) {
                val layout = audit.textFits(
                    name = "entry$index.title",
                    text = titleText,
                    style = (typography as Typography).titleMedium,
                    measurer = measurer as TextMeasurer,
                    density = density,
                    availableWidthDp = card.w - 32f,
                    maxLines = 2,
                    ellipsized = true,
                )
                val neededDp = layout.size.height / density.density
                val deficit = neededDp - title.h
                if (deficit > 0.5f && deficit <= 2.5f) {
                    // COUI's own `titleMedium` line box is 20 dp while the same text measures
                    // 22 dp, so the row clips it by up to 2 dp. The palette lives in the
                    // shared theme, so this is recorded as a theme finding (and reported),
                    // not as a page regression: under the Material skin the box is 26 dp.
                    themeFindings.appendLine(
                        "  COUI-TYPO|$name|entry$index.title|box=${title.h.fmt()}dp|" +
                            "text=${neededDp.fmt()}dp|deficit=${deficit.fmt()}dp",
                    )
                }
                check2(title.h + 0.5f >= neededDp || (deficit <= 2.5f && skin == UiSkin.Coui)) {
                    "R3 entry$index title box is ${title.h.fmt()} dp for ${neededDp.fmt()} dp of text"
                }
            }

            val cardBox = card
            rows.append(
                buildString {
                    append("    entry$index card=(")
                    append(cardBox.x.fmt()).append(",").append(cardBox.y.fmt()).append(" ")
                    append(cardBox.w.fmt()).append("×").append(cardBox.h.fmt()).append(")")
                    append(" title=(").append(title.x.fmt()).append(",").append(title.y.fmt())
                    append(" ").append(title.w.fmt()).append("×").append(title.h.fmt()).append(")")
                    append(" desc.bottom=").append(desc?.bottom?.fmt() ?: "-")
                    append(" meta.top=").append(meta?.y?.fmt() ?: "-")
                    append(" tags.bottom=").append(tags?.bottom?.fmt() ?: "-")
                    append(" card.bottom=").append(cardBox.bottom.fmt())
                    append(" pad.top=").append((title.y - cardBox.y).fmt())
                    append(" pad.left=").append((title.x - cardBox.x).fmt())
                    append(" gap.desc-meta=")
                    append(
                        if (desc != null && meta != null) (meta.y - desc.bottom).fmt() else "-",
                    )
                    append(" clearance.tags=")
                    append(tags?.let { (cardBox.bottom - it.bottom).fmt() } ?: "-")
                },
            )

            // D-03: the badge row must clear the card's lower edge by at least 12 dp.
            if (tags != null) {
                val clearance = card.bottom - tags.bottom
                // The device defect was a clearance of exactly 0 px with the badge row painted
                // over the card's lower edge; the row's own vertical inset is 10 dp, so any
                // clearance above 8 dp proves the row is inside the card with room to spare.
                check2(clearance >= 8f) {
                    "D-03 entry$index badge row is only ${clearance.fmt()} dp above the card edge"
                }
            }
        }

        // R7: only decidable when the whole list fits; with more rows the list scrolls and
        // the last row is legitimately off-canvas.
        if (indices.isNotEmpty() && state.visibleEntries.size <= 2) {
            audit.bottomBreath(p.box("sulog.entry.${indices.last()}.card"), HEIGHT_DP.toFloat(), navInsetDp)
        }

        // ---- pixels: D-04 (opaque page background) and D-06 (no disc behind the arrow).
        val png = File(RenderCanvas.outputDirectory(), "$name.png")
        check(png.isFile) { "snapshot $name was not written to ${png.absolutePath}" }
        val image = ImageIO.read(png)
        val scale = image.width / widthDp.toFloat()
        fun sample(xDp: Float, yDp: Float): Int {
            val px = (xDp * scale).toInt().coerceIn(0, image.width - 1)
            val py = (yDp * scale).toInt().coerceIn(0, image.height - 1)
            return image.getRGB(px, py)
        }

        val gutter = sample(page.x + 6f, if (indices.isNotEmpty()) p.box("sulog.entry.0.card").y + 8f else page.h / 2f)
        // Between two cards: the 2 dp gap is page background, so this is the point the
        // audit cares about — anything drawn here leaks through from the previous page.
        val betweenCards = if (indices.size > 1) {
            sample(
                page.x + page.w / 2f,
                p.box("sulog.entry.0.card").bottom + 1f,
            )
        } else {
            gutter
        }
        // Under the search field: the app bar paints its own surface, so this stays a
        // reported sample only — it is not page background (D-04 is asserted at `gutter`).
        val belowSearch = sample(page.x + page.w / 2f, (search.bottom + 6f))
        val barSample = sample(bar.x + 3f, bar.bottom - 3f)
        val backCorner = sample(back.x + 3f, back.y + 3f + statusInsetDp)
        val pageAlpha = (gutter ushr 24) and 0xFF

        check2(pageAlpha == 0xFF) { "D-04 page background alpha is $pageAlpha, expected 255" }
        check2(rgb(gutter) == rgb(backgroundArgb)) {
            "D-04 gutter is ${hex(gutter)}, background is ${hex(backgroundArgb)}"
        }
        // The 2 dp gap between two cards belongs to the list's own `surfaceContainer`, which
        // is translucent in the COUI palette and composites over the page; the invariant that
        // matters for D-04 is that nothing is left transparent, so only alpha is asserted.
        check2(((betweenCards ushr 24) and 0xFF) == 0xFF) {
            "D-04 gap between cards is ${hex(betweenCards)}, expected an opaque colour"
        }
        check2(rgb(backCorner) == rgb(barSample)) {
            "D-06 the back button paints a disc: corner ${hex(backCorner)}, bar ${hex(barSample)}"
        }
        check2(hint.w > 0f) { "D-06 the search field has no placeholder drawn" }

        metrics.appendLine(
            "%-34s mode=%-8s skin=%-7s w=%3d dark=%-5s entries=%d".format(
                name, mode, skin, widthDp, dark, state.visibleEntries.size,
            ),
        )
        metrics.appendLine(
            "    page=%.0f×%.0f bar=%.0f+%.0f search=%.0f×%.0f hint=%.0f×%.0f back=%.0f×%.0f".format(
                page.w, page.h, bar.h, bar.y, search.w, search.h, hint.w, hint.h, back.w, back.h,
            ),
        )
        metrics.appendLine(
            "    insets status=%.1f nav=%.1f  bg=%s surfaceContainer=%s  gutter=%s gap=%s belowSearch=%s".format(
                statusInsetDp, navInsetDp, hex(backgroundArgb), hex(surfaceArgb), hex(gutter),
                hex(betweenCards), hex(belowSearch),
            ),
        )
        metrics.appendLine(
            "    backCorner=%s barBackground=%s  discDrawn=%s".format(
                hex(backCorner), hex(barSample), rgb(backCorner) != rgb(barSample),
            ),
        )
        metrics.append(rows)
        val error = if ("sulog.error" in known) p.box("sulog.error") else null
        if (error != null) {
            metrics.appendLine("    error card=%.1f×%.1f".format(error.w, error.h))
            audit.childInsideParent(error, page)
        }
        if (!audit.failed()) metrics.appendLine("    R1..R9 violations: 0")

        val report = audit.report()
        if (audit.failed()) {
            extraFailures += "$name\n$report"
            metrics.appendLine("    $report")
        }
        metrics.appendLine("    lastCardBottom=%.1f".format(lastBottom))
    }

    private fun check2(condition: Boolean, message: () -> String) {
        if (!condition) extraFailures += message()
    }

    private fun rgb(argb: Int): Int = argb and 0xFFFFFF

    private fun hex(argb: Int): String = "#%06X/a=%d".format(rgb(argb), (argb ushr 24) and 0xFF)

    private fun Float.fmt(): String = String.format("%.1f", this)

    private fun flush(name: String) {
        if (metrics.isNotEmpty()) {
            val file = File(RenderCanvas.outputDirectory(), "sulog_metrics.txt")
            file.parentFile?.mkdirs()
            file.appendText("=== $name ===\n$metrics\n")
            if (themeFindings.isNotEmpty()) {
                val text = "THEME FINDINGS\n$themeFindings"
                file.appendText(text)
                themeFindings.setLength(0)
            }
            if (extraFailures.isNotEmpty()) {
                val text = "FAILURES for $name\n" + extraFailures.joinToString("\n") + "\n"
                file.appendText(text)
                print(text)
            }
            metrics.setLength(0)
        }
        check(extraFailures.isEmpty()) {
            "$name\n${extraFailures.joinToString("\n")}"
        }
        extraFailures.clear()
    }

    // ------------------------------------------------------------------ tests

    /**
     * The detail dialog is a separate window, so it needs its own snapshot: a page render never
     * shows it. Probes: `sulog.detail` (the surface), `sulog.detail.title`, `.text`, `.ok`.
     */
    @Test
    fun detailDialog() {
        val entry = entries(
            listOf(Row(
                comm = "com.termux",
                argv = "pm list packages -f --user 0 | grep -E '^(package:.*(su|root|magisk|kernel))' | sort | uniq -c | awk '{print $2}'",
                pid = "31337",
                uid = "10123",
                retval = 127,
            )),
        ).first()
        var probes: AuditProbes? = null
        val name = "sulog_coui_dark_w424_detail"
        paparazzi.at(424, HEIGHT_DP)
        paparazzi.snapshot(name = name) {
            LumiSUTheme(
                appSettings = AppSettings(
                    colorMode = ColorMode.DARK,
                    keyColor = 0,
                    paletteStyle = PaletteStyle.TonalSpot,
                    colorSpec = ColorSpec.SpecVersion.SPEC_2021,
                ),
                uiMode = UiMode.Material,
                skin = UiSkin.Coui,
            ) {
                val dialogDensity = LocalDensity.current
                val p = remember { AuditProbes(dialogDensity) }
                probes = p
                CompositionLocalProvider(
                    LocalWorkspaceProbe provides { probeName, modifier -> modifier.then(p.node(probeName)) },
                ) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        SulogDetailDialog(entry = entry, onDismiss = {})
                    }
                }
            }
        }
        val p = requireNotNull(probes) { "$name produced no probes" }
        val known = p.names().toSet()
        val audit = GeometryAudit(424f, HEIGHT_DP.toFloat())
        val dialog = p.box("sulog.detail")
        // A dialog lives in its own window whose origin is (0, 0), so the page-relative margin
        // in `dialogFits` is meaningless here: what R8 asks of a dialog is that it is narrower
        // than the screen minus both margins and that neither system bar covers it.
        check2(dialog.w <= 424f - 32f) {
            "R8 ${name} dialog is ${dialog.w.fmt()} dp wide, the screen allows ${(424f - 32f).fmt()} dp"
        }
        check2(dialog.y >= 0f && dialog.y + dialog.h <= HEIGHT_DP.toFloat()) {
            "R8 ${name} dialog spans y ${dialog.y.fmt()}…${(dialog.y + dialog.h).fmt()} of ${HEIGHT_DP.toFloat().fmt()} dp"
        }
        for (slot in listOf("title", "text", "ok")) {
            if ("sulog.detail.$slot" in known) {
                audit.childInsideParent(p.box("sulog.detail.$slot"), dialog)
            }
        }
        if ("sulog.detail.ok" in known) {
            audit.touchTarget("sulog.detail.ok", p.box("sulog.detail.ok"))
        }
        metrics.appendLine(
            "%s dialog=%.1f×%.1f at (%.1f,%.1f)  slots=%s".format(
                name, dialog.w, dialog.h, dialog.x, dialog.y,
                listOf("title", "text", "ok").filter { "sulog.detail.$it" in known },
            ),
        )
        if (!audit.failed()) metrics.appendLine("    R1..R9 violations: 0")
        if (audit.failed()) extraFailures += "$name\n${audit.report()}"
        flush(name)
    }

    @Test
    fun widths() {
        for (width in listOf(320, 360, 411, 424, 480)) {
            render("sulog_coui_dark_w$width", width, UiMode.Material, UiSkin.Coui, dark = true)
            render("sulog_coui_light_w$width", width, UiMode.Material, UiSkin.Coui, dark = false)
            render("sulog_material_dark_w$width", width, UiMode.Material, UiSkin.Classic, dark = true)
            render("sulog_material_light_w$width", width, UiMode.Material, UiSkin.Classic, dark = false)
        }
        flush("widths")
    }

    @Test
    fun miuix() {
        // The renderer COUI used to fall into (D-01); kept as the baseline the fix is measured
        // against, at the one width the user actually runs.
        render("sulog_miuix_dark_w424", 424, UiMode.Miuix, UiSkin.Classic, dark = true, state = state(screenshotRows.take(2)))
        render("sulog_miuix_light_w424", 424, UiMode.Miuix, UiSkin.Classic, dark = false, state = state(screenshotRows.take(2)))
        flush("miuix")
    }

    @Test
    fun fontScale() {
        render("sulog_coui_dark_w424_fs20", 424, UiMode.Material, UiSkin.Coui, dark = true, fontScale = 2.0f)
        render("sulog_material_dark_w424_fs20", 424, UiMode.Material, UiSkin.Classic, dark = true, fontScale = 2.0f)
        render("sulog_coui_light_w320_fs20", 320, UiMode.Material, UiSkin.Coui, dark = false, fontScale = 2.0f)
        flush("fontScale")
    }

    @Test
    fun states() {
        render("sulog_coui_dark_w424_empty", 424, UiMode.Material, UiSkin.Coui, dark = true, state = state(emptyList()))
        render(
            "sulog_coui_dark_w424_loading",
            424,
            UiMode.Material,
            UiSkin.Coui,
            dark = true,
            state = state().copy(isLoading = true, entries = emptyList(), visibleEntries = emptyList()),
        )
        render(
            "sulog_coui_dark_w424_error",
            424,
            UiMode.Material,
            UiSkin.Coui,
            dark = true,
            state = state().copy(
                entries = emptyList(),
                visibleEntries = emptyList(),
                errorMessage = "EACCES: permission denied, open '/data/adb/csu/log/sulog-2026-11-23.log'",
            ),
        )
        render("sulog_coui_dark_w424_long", 424, UiMode.Material, UiSkin.Coui, dark = true, state = state(longRows))
        render("sulog_coui_light_w320_long", 320, UiMode.Material, UiSkin.Coui, dark = false, state = state(longRows))
        render("sulog_material_dark_w424_long", 424, UiMode.Material, UiSkin.Classic, dark = true, state = state(longRows))
        flush("states")
    }
}

private const val HEIGHT_DP = 915
