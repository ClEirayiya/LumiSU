package me.weishu.claudsu.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * FlClash's corner scale, taken from `prism_ui/lib/shape.dart` (`AppCorner`).
 *
 * The upstream values are: `xs 4`, `sm 8`, `md 16`, `lg 20`, `xl 24`, `xxl 28`,
 * `listGroup 26`, `alert 34`, `full 1000`. They are not a linear ramp - 8 to 16 is a jump
 * of two steps and 20 to 24 is deliberately tight - because iOS groups a list at 26 dp and
 * an alert at 34 dp and leaves the values between them unused. Copying the numbers exactly
 * is what makes a card here read like a card in FlClash instead of "Material with bigger
 * corners".
 *
 * Compose's [Shapes] only has five slots, so the two extra sizes FlClash needs (the grouped
 * list section and the alert) are exposed as named constants below rather than being
 * squeezed into `extraLarge`.
 */
object FlClashCorners {
    val none = 0.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 16.dp
    val lg = 20.dp
    val xl = 24.dp
    val xxl = 28.dp

    /** An inset grouped list's section, as iOS 27 rounds it. */
    val listGroup = 26.dp

    /** `UIAlertController`'s corner on iOS 27: rounder than a sheet's. */
    val alert = 34.dp
    val full = 1000.dp

    /** The radius that still fits inside a box of [shortestSide], the way FlClash fits it. */
    fun fit(shortestSideDp: Float): Float = when {
        shortestSideDp / 3 >= 28f -> 28f
        shortestSideDp / 3 >= 24f -> 24f
        shortestSideDp / 3 >= 20f -> 20f
        shortestSideDp / 3 >= 16f -> 16f
        shortestSideDp / 3 >= 8f -> 8f
        shortestSideDp / 3 >= 4f -> 4f
        else -> 0f
    }
}

/**
 * Shape constructors for the FlClash theme.
 *
 * Kept as functions rather than a bag of constants so a screen can ask for `FlClashShapes.card`
 * and get the shape FlClash uses for a card, not "whatever `medium` happens to be".
 */
object FlClashShape {
    val xs: Shape = RoundedCornerShape(FlClashCorners.xs)
    val sm: Shape = RoundedCornerShape(FlClashCorners.sm)
    val md: Shape = RoundedCornerShape(FlClashCorners.md)
    val lg: Shape = RoundedCornerShape(FlClashCorners.lg)
    val xl: Shape = RoundedCornerShape(FlClashCorners.xl)
    val xxl: Shape = RoundedCornerShape(FlClashCorners.xxl)
    val listGroup: Shape = RoundedCornerShape(FlClashCorners.listGroup)
    val alert: Shape = RoundedCornerShape(FlClashCorners.alert)
    val full: Shape = RoundedCornerShape(FlClashCorners.full)
    val circle: Shape = CircleShape

    /** The container a settings row group sits in. */
    val card: Shape get() = lg

    /** A row inside a card: only the outer corners of the group are rounded. */
    val row: Shape = RoundedCornerShape(FlClashCorners.sm)

    /** A pill: chips, switches, small buttons. */
    val pill: Shape get() = full
}

/**
 * The five slots Compose's `Shapes` provides, mapped onto FlClash's scale.
 *
 * `extraSmall` is the 4 dp of a compact control, `small` the 8 dp of a chip, `medium` the
 * 16 dp of a dialog, `large` the 20 dp of a card and `extraLarge` the 28 dp of a floating
 * panel. That ordering matters: Compose's components reach for `medium` on dialogs and
 * `large` on cards, so this is the mapping that makes stock Material components look like
 * FlClash without wrapping each one.
 */
val FlClashShapes = Shapes(
    extraSmall = RoundedCornerShape(FlClashCorners.xs),
    small = RoundedCornerShape(FlClashCorners.sm),
    medium = RoundedCornerShape(FlClashCorners.md),
    large = RoundedCornerShape(FlClashCorners.lg),
    extraLarge = RoundedCornerShape(FlClashCorners.xxl),
)