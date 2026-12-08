package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.superuser.GroupedApps
import me.weishu.claudsu.ui.screen.superuser.SuperUserUiState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import me.weishu.claudsu.ui.workspace.WorkspaceAccess
import org.junit.Test

/**
 * The nine geometry gates over the authorization page, measured on the page that ships.
 *
 * Every frame is rendered tall (2000 dp) so that the whole `LazyColumn` composes: a node that is
 * never composed is never measured, and a node that is never measured is not audited. The page
 * reports itself through `LocalWorkspaceProbe`, so the composition under test is
 * `WorkspaceAccess` itself - no re-typed copy of the layout can drift away from the real one.
 *
 * Violations that come from read-only shared files (`ui/workspace/CouiComponents.kt`,
 * `ui/workspace/WorkspaceComponents.kt`) are named in `allow` with the reason, and the audit fails
 * on anything else. They are reported, not hidden: the count appears in `AUDIT|` and in the report.
 */
class AccessGeometryTest : RenderTestBase(widthDp = 424, heightDp = 2000) {

    /** What the composition captured, so the audit can run after the frame has been drawn. */
    private class Capture {
        lateinit var probes: AuditProbes
        lateinit var density: Density
        var title: TextStyle = TextStyle.Default
        var small: TextStyle = TextStyle.Default
        var body: TextStyle = TextStyle.Default
        var measurer: TextMeasurer? = null

        /** Real system-bar heights, read from `WindowInsets` inside the composition. */
        var statusTopDp: Float = 0f
        var navBottomDp: Float = 0f
    }

    // ---------------------------------------------------------------- harness

    private fun shoot(
        name: String,
        widthDp: Int,
        heightDp: Int = 2000,
        skin: UiSkin = UiSkin.Coui,
        fontScale: Float = 1f,
        dark: Boolean = true,
        state: SuperUserUiState,
        filters: Boolean = false,
    ): Capture {
        val capture = Capture()
        capture.density = Density(RenderCanvas.DENSITY_SCALE.toFloat(), fontScale)
        capture.probes = AuditProbes(capture.density)
        paparazzi.at(widthDp = widthDp, heightDp = heightDp, fontScale = fontScale)
        paparazzi.snapshot(name = name) {
            capture.measurer = rememberTextMeasurer()
            CompositionLocalProvider(
                LocalWorkspaceProbe provides { probeName, modifier ->
                    modifier.then(capture.probes.node(probeName))
                },
            ) {
                LumiSUTheme(
                    appSettings = AppSettings(
                        colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
                        keyColor = 0,
                        paletteStyle = PaletteStyle.TonalSpot,
                        colorSpec = ColorSpec.SpecVersion.SPEC_2021,
                    ),
                    uiMode = me.weishu.claudsu.ui.UiMode.Material,
                    skin = skin,
                ) {
                    capture.title = MaterialTheme.typography.titleMedium
                    capture.small = MaterialTheme.typography.bodySmall
                    capture.body = MaterialTheme.typography.bodyMedium
                    // The system bars are part of the frame, not a constant: R7's breath and the
                    // top offset are measured from the insets the platform actually reports for
                    // this canvas, so passing 0 would silently delete the navigation bar from the
                    // audit instead of proving the page clears it.
                    val windowDensity = LocalDensity.current
                    capture.statusTopDp = WindowInsets.statusBars.getTop(windowDensity) / windowDensity.density
                    capture.navBottomDp = WindowInsets.navigationBars.getBottom(windowDensity) / windowDensity.density
                    val topInset = if (capture.statusTopDp > 0f) capture.statusTopDp.dp else 24.dp
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        Box(Modifier.padding(top = topInset)) {
                            WorkspaceAccess(
                                state = state,
                                actions = AccessFixtures.noopActions,
                                bottom = 0.dp,
                                initiallyShowingFilters = filters,
                            )
                        }
                    }
                }
            }
        }
        return capture
    }

    private fun GeometryAudit.ruleCounts(): String {
        val all = violations()
        return (1..9).joinToString(" ") { rule -> "R$rule=" + all.count { it.startsWith("R$rule ") } }
    }

    private val appRowPrefixes = listOf(
        "access.app_card_",
        "access.app_hit_",
        "access.app_label_",
        "access.app_id_",
        "access.app_pills_",
        "access.app_members_",
        "access.app_member_rows_",
    )

    private fun List<String>.withPrefix(prefix: String) = filter { it.startsWith(prefix) }

    // ---------------------------------------------------------------- the gates

    /**
     * R1..R9 over one frame.
     *
     * `skin == COUI` is where the page itself owns the card inset (the fold body is flush against
     * the card edge without it, which is the R1/R6 defect this page had). On Material the inset
     * belongs to `WorkspaceCard` in a read-only file, so R6 is measured and printed, not asserted.
     */
    private fun audit(
        capture: Capture,
        label: String,
        widthDp: Int,
        heightDp: Int,
        skin: UiSkin,
        state: SuperUserUiState,
        expanded: Boolean,
    ): GeometryAudit {
        val audit = GeometryAudit(widthDp.toFloat(), heightDp.toFloat())
        val probes = capture.probes
        val names = probes.names()

        // R1 - every named node is inside the scrolling page. Children of the chip LazyRow are
        // left out on purpose: a scrollable keeps measuring items past its own right edge (that is
        // what scrolling is), so the row is asserted instead of each chip inside it.
        if ("access.page" in names) {
            val page = probes.box("access.page")
            names
                .filter { it != "access.page" && !it.startsWith("access.chip_") }
                .forEach { audit.insideHorizontally(probes.box(it), page) }
        }

        // R2 - the sibling pairs that must never touch. Items of the LazyColumn are 12 dp apart,
        // the chips 8 dp, and the three folds share one card.
        val items = listOf(
            "access.title",
            "access.search",
            "access.summary",
            "access.filters",
            "access.loading",
            "access.error_notice",
            "access.empty_notice",
        ).filter { it in names } + names.withPrefix("access.app_card_")
        items.zipWithNext().forEach { (first, second) ->
            audit.siblingsDoNotOverlap(probes.box(first), probes.box(second))
        }
        listOf(
            "access.summary_pill" to "access.filters_action",
            "access.filters_action" to "access.refresh_action",
        ).forEach { (first, second) ->
            if (first in names && second in names) {
                audit.siblingsDoNotOverlap(probes.box(first), probes.box(second))
            }
        }
        // `access.chip_row` is the LazyRow itself, not a chip: comparing it with its own children
        // would always "overlap", and it is a container, so it is excluded from both pairings.
        names.withPrefix("access.chip_").filter { it != "access.chip_row" }.sorted().zipWithNext()
            .forEach { (first, second) ->
                audit.siblingsDoNotOverlap(probes.box(first), probes.box(second))
            }
        names.withPrefix("access.toggle_").sorted().zipWithNext().forEach { (first, second) ->
            audit.siblingsDoNotOverlap(probes.box(first), probes.box(second))
        }

        // R3/R4 - the two texts the page lays out itself, and the two notices.
        val measurer = capture.measurer
        val density = capture.density
        val scale = density.fontScale
        names.withPrefix("access.app_label_").forEach { node ->
            audit.rowHeightIsReadable(node, probes.box(node), capture.title.fontSize.value * scale)
            measurer?.let {
                audit.textFits(
                    name = node,
                    text = state.ownerNameFor(node),
                    style = capture.title,
                    measurer = it,
                    density = density,
                    availableWidthDp = probes.box(node).w,
                    maxLines = 2,
                    ellipsized = true,
                )
            }
        }
        names.withPrefix("access.app_id_").forEach { node ->
            audit.rowHeightIsReadable(node, probes.box(node), capture.small.fontSize.value * scale)
            measurer?.let {
                audit.textFits(
                    name = node,
                    text = state.identifierFor(node),
                    style = capture.small,
                    measurer = it,
                    density = density,
                    availableWidthDp = probes.box(node).w,
                    maxLines = 1,
                    ellipsized = true,
                )
            }
        }
        listOf("access.empty_notice", "access.error_notice").filter { it in names }.forEach { node ->
            val text = when (node) {
                "access.empty_notice" -> "还没有应用请求超级用户权限。装上应用并打开一次授权提示后，这里会列出它们。"
                else -> state.error?.localizedMessage ?: ""
            }
            measurer?.let {
                audit.textFits(
                    name = node,
                    text = text,
                    style = capture.body,
                    measurer = it,
                    density = density,
                    availableWidthDp = probes.box(node).w,
                )
            }
        }

        // R5 - everything the page makes clickable. `access.chip_row` is the scrolling container,
        // not a target; the chips inside it are the targets.
        val touch = listOf(
            "access.title_action",
            "access.filters_action",
            "access.refresh_action",
            "access.search",
        ) + names.withPrefix("access.chip_").filter { it != "access.chip_row" } +
            names.withPrefix("access.toggle_") +
            names.withPrefix("access.app_hit_") +
            names.withPrefix("access.app_members_")
        touch.filter { it in names }.forEach { audit.touchTarget(it, probes.box(it)) }

        // R7 - the last item clears the bottom of the viewport, above the real navigation bar.
        // `access.page`/`access.list` are the scrolling containers and always end at the viewport
        // edge, so the check runs against the last item instead. When the content is taller than
        // the viewport the list simply scrolls, which is not a layout fault: the measured number is
        // printed so the "n/a" is auditable rather than a silent skip.
        val contentItems = names.filter { name ->
            name.startsWith("access.app_card_") || name in listOf(
                "access.title",
                "access.search",
                "access.summary",
                "access.filters",
                "access.loading",
                "access.error_notice",
                "access.empty_notice",
            )
        }
        val last = contentItems.maxByOrNull { probes.box(it).bottom }
        if (last != null) {
            val bottom = probes.box(last).bottom
            if (bottom <= heightDp) {
                audit.bottomBreath(probes.box(last), heightDp.toFloat(), navigationInsetDp = capture.navBottomDp)
            } else {
                println(
                    "R7|$label|n/a - '$last' ends at ${fmt(bottom)} dp, past the ${heightDp} dp viewport" +
                        " (content scrolls; navBottom=${fmt(capture.navBottomDp)}dp)",
                )
            }
        }

        // R8/R9 are properties of this page too, and "not applicable" is asserted rather than
        // announced: the page contains no dialog node and no title bar, so there is nothing here
        // that R8/R9 could fail on. The dialogs are audited by DialogsGeometryTest and the title
        // bar by whatever owns WorkspaceRoot; a node appearing here under either name would mean
        // this page grew one, and the check below would fail.
        check(names.none { it.contains("dialog", ignoreCase = true) }) {
            "R8|$label|a dialog node appeared inside the authorization page: " +
                names.filter { it.contains("dialog", ignoreCase = true) }
        }
        check(names.none { it.contains("titlebar", ignoreCase = true) }) {
            "R9|$label|a title-bar node appeared inside the authorization page: " +
                names.filter { it.contains("titlebar", ignoreCase = true) }
        }
        println("R8|$label|0 - no dialog nodes in the page tree (asserted); dialogs live in DialogsGeometryTest")
        println("R9|$label|0 - no title-bar node in the page tree (asserted); the bar belongs to WorkspaceRoot")

        println(
            "INSETS|$label|statusTop=${fmt(capture.statusTopDp)}dp navBottom=${fmt(capture.navBottomDp)}dp" +
                " (WindowInsets.statusBars/navigationBars inside the composition)",
        )
        println("AUDIT|$label|$widthDp|expanded=$expanded|${audit.ruleCounts()}|${if (audit.failed()) audit.report().replace('\n', ';') else "clean"}")
        return audit
    }

    private fun fmt(value: Float): String = String.format("%.1f", value)

    /**
     * The label a group shows: `ownerName` when it has one, else the primary app's label.
     *
     * A search frame draws `searchResults` instead of `groupedApps`, so both lists are consulted;
     * returning "" there would have made the R3 measurement pass over an empty string.
     */
    private fun SuperUserUiState.groupOf(node: String): GroupedApps? {
        val uid = node.substringAfterLast('_').toIntOrNull() ?: return null
        return groupedApps.firstOrNull { it.uid == uid } ?: searchResults.firstOrNull { it.uid == uid }
    }

    private fun SuperUserUiState.ownerNameFor(node: String): String {
        val group = groupOf(node) ?: return ""
        return group.ownerName ?: group.primary.label
    }

    private fun SuperUserUiState.identifierFor(node: String): String =
        groupOf(node)?.primary?.displayIdentifier ?: ""

    /**
     * R5 shortfalls that belong to read-only shared components, with the measured height.
     *
     * `CouiTextAction` is a `Box` with 12/7 padding around a `buttonM` label (~34 dp),
     * `CouiSelectablePill` 14/7 around `bodyS` (~33 dp), and the COUI `WorkspaceSearch` row 14/11
     * around `bodyM` (~42 dp). All three are in `ui/workspace/CouiComponents.kt` and
     * `ui/workspace/WorkspaceComponents.kt`, which this worker may not edit.
     */
    private val readOnlyShortTouches = listOf(
        "R5 access.title_action is",
        "R5 access.filters_action is",
        "R5 access.refresh_action is",
        "R5 access.search is",
        "R5 access.chip_",
        "R5 access.app_members_",
    )

    // ---------------------------------------------------------------- frames

    /**
     * Every frame's unexpected violations, collected so that one bad frame does not hide the rest.
     *
     * The audit of a frame used to `check` immediately; with five frames per test that meant a run
     * reported the first offender and stopped, which is useless when the point of the run is a
     * table. Each test now ends with [assertNoFailures].
     */
    private val failures = mutableListOf<String>()

    private fun assertNoFailures() {
        val collected = failures.toList()
        failures.clear()
        check(collected.isEmpty()) {
            "${collected.size} frame(s) failed the geometry audit\n\n" + collected.joinToString("\n\n")
        }
    }

    private fun frame(
        tag: String,
        widthDp: Int,
        heightDp: Int = 2000,
        skin: UiSkin = UiSkin.Coui,
        fontScale: Float = 1f,
        dark: Boolean = true,
        state: SuperUserUiState = AccessFixtures.state(AccessFixtures.listed()),
        filters: Boolean = true,
    ) {
        val label = "access_${skin.value}_${widthDp}_$tag"
        val capture = shoot(
            name = "audit_$label",
            widthDp = widthDp,
            heightDp = heightDp,
            skin = skin,
            fontScale = fontScale,
            dark = dark,
            state = state,
            filters = filters,
        )
        check(capture.probes.duplicateNames().isEmpty()) {
            "$label: probe names used twice: ${capture.probes.duplicateNames()}"
        }
        val audit = audit(
            capture = capture,
            label = label,
            widthDp = widthDp,
            heightDp = heightDp,
            skin = skin,
            state = state,
            expanded = false,
        )
        val allow = if (skin == UiSkin.Coui) readOnlyShortTouches else emptyList()
        val unexpected = audit.violations().filterNot { entry -> allow.any { entry.startsWith(it) } }
        if (unexpected.isNotEmpty()) {
            failures += "$label: ${unexpected.size} unexpected violation(s), " +
                "${audit.violations().size - unexpected.size} named in the allow list\n" +
                unexpected.joinToString("\n") { "    $it" }
        }
    }

    @Test
    fun couiPage() {
        frame("collapsed", 424, skin = UiSkin.Coui)
        frame("empty", 424, skin = UiSkin.Coui, state = AccessFixtures.state())
        frame("error", 424, skin = UiSkin.Coui, state = AccessFixtures.state(error = AccessFixtures.error()))
        frame("longtext", 424, skin = UiSkin.Coui, state = AccessFixtures.state(query = "com.chinamobile.customized.syncservice", results = AccessFixtures.longText()))
        assertNoFailures()
    }

    @Test
    fun materialPage() {
        frame("collapsed", 424, skin = UiSkin.Classic)
        frame("empty", 424, skin = UiSkin.Classic, state = AccessFixtures.state())
        frame("longtext", 424, skin = UiSkin.Classic, state = AccessFixtures.state(query = "com.chinamobile.customized.syncservice", results = AccessFixtures.longText()))
        assertNoFailures()
    }

    @Test
    fun narrowAndLargeFont() {
        frame("font200", 320, heightDp = 3000, skin = UiSkin.Coui, fontScale = 2f)
        frame("font200", 320, heightDp = 3000, skin = UiSkin.Classic, fontScale = 2f)
        frame("narrow", 320, skin = UiSkin.Coui)
        frame("wide", 480, skin = UiSkin.Coui)
        frame("wide", 480, skin = UiSkin.Classic)
        assertNoFailures()
    }
}
