package me.weishu.claudsu.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * The Studio theme's corner scale.
 *
 * Studio is a console, not a page: its controls are drawn as instrument panels, so the radii
 * are *tight* on purpose - 3 dp on a chip, 6 dp on a row, 10 dp on a panel, 14 dp on a dialog.
 * A 24 dp card in a console reads as a phone app trying to look like a terminal; a 10 dp
 * panel reads as a panel.
 *
 * This is the deliberate opposite of the Workspace scale (6/10/18/24/32) and of FlClash's
 * iOS scale (4/8/16/20/28), which is the point: picking a theme should change the *feel*, not
 * just the hue.
 */
val StudioShapes = Shapes(
    extraSmall = RoundedCornerShape(3.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(18.dp),
)

/** The named sizes the Studio layout uses directly, beyond the five Material slots. */
object StudioCorners {
    /** A tag or a status chip. */
    val tag = 3.dp

    /** A console row, a table cell. */
    val row = 6.dp

    /** A panel: the container of a console section. */
    val panel = 10.dp

    /** A dialog or a bottom sheet. */
    val overlay = 14.dp

    /** A pill: a filter chip, a segmented control's thumb. */
    val pill = 1000.dp
}