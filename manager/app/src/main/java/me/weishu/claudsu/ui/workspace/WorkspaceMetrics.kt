package me.weishu.claudsu.ui.workspace

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The page-level measurements every workspace screen shares.
 *
 * These were literals scattered across the overview, the authorization page and the panels
 * (`22.dp` here, `22.dp` there, `12.dp` in four places). Literals cannot be audited: nothing
 * fails when one page keeps a stale gutter after the others change, and a tablet pass has to
 * hunt for every copy. One object means the gutter is a decision recorded once.
 *
 * Only *page* measurements live here. A control's own padding stays inside that control, where
 * it is visible next to the shape it insets - hoisting `2.dp` from a chip into a global table
 * would make both harder to read.
 *
 * Values are dp, never px: a dp is resolved by the device density and the user's display-size
 * setting, so nothing here can produce the "everything is tiny on a 480 dpi screen" class of bug.
 */
internal object WorkspaceMetrics {

    /** Left and right page margin. Wide enough for a 22 dp optical alignment with card corners. */
    val Gutter = 22.dp

    /** The space between two sibling panels, and between a label and the panel under it. */
    val Gap = 12.dp

    /** Space below the last item, on top of whatever the bottom bar already reserves. */
    val BottomBreath = 24.dp

    /** Inside a card: horizontal inset for free-form content. */
    val CardPaddingH = 16.dp

    /**
     * Inside a card: vertical inset for free-form content.
     *
     * 14 dp, not 12: the 320 dp render put the right runtime card's last line 12.6 dp above the
     * card's bottom edge - inside the 12 dp floor by a descender. Two more dp keep the line off
     * the edge after the font's own leading is accounted for.
     */
    val CardPaddingV = 14.dp

    /**
     * The smallest a tappable row may be, in dp.
     *
     * 48 dp is the Material minimum and iOS's 44 pt rounded up; COUI rows measure taller than
     * both on a phone, so this is a floor rather than a target.
     */
    val TouchTarget = 48.dp

    /**
     * What a pager hands its `LazyColumn` as the bottom content inset.
     *
     * [bottom] is the shell's clearance: 88 dp under the floating capsule, 12 dp under a docked
     * bar. A page adds its own breath on top of that, so the last card clears the bar instead of
     * stopping exactly where the bar's fade begins. One function, because a page computing this
     * by hand is how the Studio dashboard grew a `bottom + 28.dp` that no other page shared and
     * no audit could see.
     */
    fun listBottomInset(bottom: Dp): Dp = BottomBreath + bottom
}

/**
 * How the screenshot audit names the blocks of a real page.
 *
 * The geometry tests under `app/src/test/.../screenshot` have to measure the page that ships,
 * not a re-typed copy of it, so the page asks this local for a modifier instead of exposing a
 * test-only composition. Production provides nothing: the default returns the modifier
 * untouched, and the seam costs one `CompositionLocal` read per named block.
 */
internal val LocalWorkspaceProbe = staticCompositionLocalOf<(String, Modifier) -> Modifier> { { _, modifier ->
    modifier
} }

/** Tags [modifier] as [name] for the geometry audit; a no-op outside the audit. */
@Composable
internal fun probe(name: String, modifier: Modifier = Modifier): Modifier = LocalWorkspaceProbe.current(name, modifier)
