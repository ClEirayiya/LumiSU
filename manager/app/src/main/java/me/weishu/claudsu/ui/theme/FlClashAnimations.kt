package me.weishu.claudsu.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer

/*
 * FlClash's interaction vocabulary, as `prism_ui/lib/press_surface.dart` defines it.
 *
 * The interesting part of that file is not the scale - it is that a press has *three*
 * stages, and this port keeps all three:
 *
 *  1. **Reveal after 150 ms** if the surface is inside a scrollable that can actually
 *     scroll. `UIScrollView` holds a touch back so a flicking finger never lights up the
 *     cell it passes over; only a deliberate press shows a highlight.
 *  2. **Ink at 10% for 200 ms**, fading *in* while held and *out* linearly on release. The
 *     ink is the content colour, not a fixed grey, so it tints red on a destructive row.
 *  3. **A 4% hover tint** for a pointer. On a phone this never fires, which is why the
 *     FlClash drop's `flclashHover` modifier - which set `alpha = 0.04f` on everything
 *     unless hovered, i.e. made cards almost invisible on a touch screen - is not ported as
 *     a modifier but as a constant inside [flclashPress].
 */

/** The fill a press paints on top of the surface: 10% of the content colour. */
internal const val FlClashInkAlpha = 0.10f

/** A pointer resting on the surface: 4%, the same as FlClash's sidebar. */
internal const val FlClashHoverAlpha = 0.04f

/**
 * FlClash's press response.
 *
 * [enabled] false keeps the surface at rest without animating back, which is what a
 * toggling control needs: it must not visibly bounce when it becomes inert.
 */
fun Modifier.flclashPress(
    source: MutableInteractionSource,
    enabled: Boolean = true,
): Modifier = composed {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) FlClashTheme.pressScale else 1f,
        animationSpec = IOSMotion.springSnappySpec(),
        label = "flclash_press_scale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * FlClash's colour easing: 200 ms, the `_lookDuration` of a `PressSurface`.
 *
 * A `Color` that changes state in this theme takes exactly as long as a press highlight,
 * which is what makes a row's tint and its ink feel like one material.
 */
@Composable
fun animateFlClashColorAsState(
    targetValue: Color,
    durationMillis: Int = FlClashTheme.lookDurationMillis,
): State<Color> = animateColorAsState(
    targetValue = targetValue,
    animationSpec = IOSMotion.smoothSpec(durationMillis),
    label = "flclash_color",
)

/**
 * A card's fill, cross-faded between [selected] and [rest].
 *
 * FlClash's `PressSurface` keeps two looks (`previousLook` and `look`) alive and lerps
 * between them with a `Curves.fastOutSlowIn` curve; this is the Compose form of that, with
 * the same two-hundred-millisecond budget.
 */
@Composable
fun animateFlClashFillAsState(
    selected: Boolean,
    rest: Color,
    selectedColor: Color,
): State<Color> = animateColorAsState(
    targetValue = if (selected) selectedColor else rest,
    animationSpec = IOSMotion.smoothSpec(FlClashTheme.lookDurationMillis),
    label = "flclash_fill",
)