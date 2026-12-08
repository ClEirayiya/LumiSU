package me.weishu.claudsu.screenshot

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import org.junit.Test

/**
 * The overview page at the widths the fleet actually runs.
 *
 * 424 dp is the user's own phone (1272×2800 @ density 3.0) and was missing from the old matrix,
 * which stopped at 411 and therefore never rendered the exact width the report came from.
 *
 * Every cell is audited, not just rendered: the picture is what a human looks at, the audit is
 * what fails the build.
 */
class HomeAuditRenderTest : RenderTestBase(widthDp = 424, heightDp = 900) {

    private fun density(fontScale: Float) = Density(RenderCanvas.DENSITY_SCALE.toFloat(), fontScale)

    private fun renderHome(
        skin: UiSkin,
        widthDp: Int,
        fontScale: Float = 1.0f,
        dark: Boolean = true,
        state: me.weishu.claudsu.ui.screen.home.HomeUiState = auditState,
    ): GeometryAudit {
        val suffix = (if (fontScale != 1.0f) "_font${(fontScale * 100).toInt()}" else "") +
            (if (dark) "" else "_light")
        val name = "home_${skin.value}_${widthDp}$suffix"
        val label = "${skin.value}-${widthDp}dp@$fontScale${if (dark) "" else "-light"}"
        val density = density(fontScale)
        val type = CapturedType()

        // Frame 1, the picture a human looks at: the page as it opens, which is also the state
        // that holds the hero, the two runtime cards, the device card and the toolkit rows.
        paparazzi.at(widthDp = widthDp, heightDp = 900, fontScale = fontScale)
        val top = AuditProbes(density)
        val topInsets = AuditInsets()
        var measurer: TextMeasurer? = null
        paparazzi.snapshot(name = name) {
            measurer = rememberTextMeasurer()
            HomeFrame(
                state = state,
                skin = skin,
                dark = dark,
                widthDp = widthDp,
                probes = top,
                type = type,
                insets = topInsets,
            )
        }
        val topAudit = GeometryAudit(widthDp.toFloat(), 900f)
        auditTop(topAudit, top, type, measurer!!, density, cardInset = if (skin == UiSkin.Coui) 16f else 18f,
            statusInsetDp = SafeStatusDp)
        auditLog("INSETS|HOME $label top|status=${topInsets.statusTop}|nav=${topInsets.navBottom} names=${top.names().size}")
        topAudit.assertCleanLogged("HOME $label top")

        // Frame 2, the picture the audit reads for D-05: scrolled to the end, which is the only
        // state where the last row and the floating capsule share a screen.
        paparazzi.at(widthDp = widthDp, heightDp = 900, fontScale = fontScale)
        val end = AuditProbes(density)
        val endInsets = AuditInsets()
        paparazzi.snapshot(name = "${name}_end") {
            HomeFrame(
                state = state,
                skin = skin,
                dark = dark,
                widthDp = widthDp,
                probes = end,
                type = type,
                scrolledToEnd = true,
                insets = endInsets,
            )
        }
        val audit = GeometryAudit(widthDp.toFloat(), 900f)
        auditBottom(audit, end)
        val last = end.box("home.last")
        val capsule = end.box("home.capsule")
        auditLog(
            "INSETS|HOME $label end|status=${endInsets.statusTop}|nav=${endInsets.navBottom}\n" +
                "HOME $label -> top ${topAudit.counts()} | end ${audit.counts()} | " +
                "last_item.bottom=${last.bottom} capsule.top=${capsule.y} gap=${capsule.y - last.bottom}")
        audit.assertCleanLogged("HOME $label end")
        return audit
    }

    private fun renderStudio(widthDp: Int, fontScale: Float = 1.0f, dark: Boolean = true) {
        val suffix = (if (fontScale != 1.0f) "_font${(fontScale * 100).toInt()}" else "") +
            (if (dark) "" else "_light")
        val name = "home_material_studio_${widthDp}$suffix"

        val density = density(fontScale)

        // Frame 1: the deck and the monitor, exactly as the page opens.
        paparazzi.at(widthDp = widthDp, heightDp = 900, fontScale = fontScale)
        val top = AuditProbes(density)
        val topInsets = AuditInsets()
        paparazzi.snapshot(name = name) { StudioFrame(auditState, dark, probes = top, insets = topInsets) }
        val topAudit = GeometryAudit(widthDp.toFloat(), 900f)
        val topPage = top.box("studio.page")
        listOf("studio.deck", "studio.monitor.card").forEach {
            topAudit.childInsideParent(top.box(it), topPage)
        }
        topAudit.touchTarget("power", top.box("studio.power"))
        topAudit.titleBar(top.box("studio.top_bar"), statusInsetDp = SafeStatusDp)
        auditLog("INSETS|STUDIO ${widthDp}dp@$fontScale top|status=${topInsets.statusTop}|nav=${topInsets.navBottom}")
        topAudit.assertCleanLogged("STUDIO ${widthDp}dp@$fontScale top")

        // Frame 2: scrolled, where the operations rail and the SYSTEM panel sit.
        paparazzi.at(widthDp = widthDp, heightDp = 900, fontScale = fontScale)
        val probes = AuditProbes(density)
        val insets = AuditInsets()
        paparazzi.snapshot(name = "${name}_end") {
            StudioFrame(auditState, dark, probes = probes, scrolledToEnd = true, insets = insets)
        }
        val audit = GeometryAudit(widthDp.toFloat(), 900f)
        val page = probes.box("studio.page")
        listOf("studio.operations", "studio.last").forEach {
            audit.childInsideParent(probes.box(it), page)
        }
        auditLog(
            "INSETS|STUDIO ${widthDp}dp@$fontScale end|status=${insets.statusTop}|nav=${insets.navBottom}\n" +
                "STUDIO $widthDp dp@$fontScale -> ${audit.counts()} ${audit.report()}"
        )
        audit.assertCleanLogged("STUDIO ${widthDp}dp@$fontScale")
    }

    @Test
    fun couiWidths() {
        for (width in listOf(320, 360, 411, 424, 480)) renderHome(UiSkin.Coui, width)
    }

    @Test
    fun materialWidths() {
        for (width in listOf(320, 360, 411, 424, 480)) renderHome(UiSkin.Classic, width)
    }

    @Test
    fun edgeType() {
        renderHome(UiSkin.Coui, 424, fontScale = 2.0f)
        renderHome(UiSkin.Coui, 320, fontScale = 2.0f)
        renderHome(UiSkin.Classic, 424, fontScale = 2.0f)
        renderHome(UiSkin.Classic, 320, fontScale = 2.0f)
        renderHome(UiSkin.Coui, 424, dark = false)
        renderHome(UiSkin.Classic, 424, dark = false)
    }

    @Test
    fun overlongContent() {
        // Every notice at once: the list is longer than the page, so the capsule meets content
        // that is mid-scroll rather than the end of the list.
        renderHome(UiSkin.Coui, 424, state = noisyState)
        renderHome(UiSkin.Classic, 424, state = noisyState)
        // The short page: one device, no update, empty mismatch - the state the capsule has to
        // clear when there is almost nothing to scroll.
        renderHome(UiSkin.Coui, 424, state = auditState.copy(environmentError = null, requiresNewKernel = false))
    }

    @Test
    fun studioPage() {
        for (width in listOf(320, 360, 411, 424, 480)) renderStudio(width)
        renderStudio(424, fontScale = 2.0f)
        renderStudio(424, dark = false)
    }
}
