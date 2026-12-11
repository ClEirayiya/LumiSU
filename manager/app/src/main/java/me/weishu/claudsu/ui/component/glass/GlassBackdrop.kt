package me.weishu.claudsu.ui.component.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin

/**
 * The layer the glass skin samples.
 *
 * It has to be a *sibling* of the controls that read it. A node cannot sample a layer it is
 * itself drawn into: `drawBackdrop` would recurse through RenderNode and take the process down.
 * That is why the wall below is a separate node from the page content, and why the page content
 * gets its own layer for the bar.
 */
val LocalGlassBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** Records a subtree so [glassSurface] can sample it. Must be placed behind its readers. */
@Composable
fun rememberGlassWall(): LayerBackdrop = rememberLayerBackdrop()

/**
 * Paints the wash the glass skin sits on and hands it to every control below.
 *
 * A screen that uses the glass controls but skips this still works - [LocalGlassBackdrop] stays
 * null and the controls fall back to plain translucent fills - it just has nothing to refract.
 * Use this on any screen that is not the workspace shell; the shell builds its own because it
 * needs a second layer for the bar.
 */
@Composable
fun GlassWall(content: @Composable () -> Unit) {
    val glass = LocalUiSkin.current == UiSkin.Glass
    val wall = rememberGlassWall()
    val palette = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize()) {
        if (glass) Box(
            Modifier.fillMaxSize().layerBackdrop(wall).drawBehind {
                // The gradient is translucent by design, so it needs an opaque floor: this
                // screen is pushed over the workspace, and without the fill the home page shows
                // straight through the "background".
                drawRect(palette.background)
                drawRect(
                    Brush.linearGradient(
                        0f to palette.primary.copy(alpha = .26f),
                        .55f to palette.tertiary.copy(alpha = .16f),
                        1f to palette.secondary.copy(alpha = .24f),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    )
                )
            }
        )
        CompositionLocalProvider(LocalGlassBackdrop provides if (glass) wall else null) { content() }
    }
}

/**
 * One recipe for every glass surface in the app.
 *
 * The four effects are the whole point of the library and each does something specific:
 * `vibrancy` restores saturation that the blur washes out, `blur` is the frost, `lens` bends the
 * backdrop at the edges (the "thick glass" look), and the highlight / inner shadow are what make
 * a flat rectangle read as a solid object with a lit rim.
 *
 * [tint] is drawn *on top of* the sampled backdrop, so it must stay translucent - an opaque tint
 * turns the whole thing back into a plain card.
 */
fun Modifier.glassSurface(
    backdrop: Backdrop,
    shape: Shape,
    tint: Color,
    blurRadius: Dp = 10.dp,
    refractHeight: Dp = 8.dp,
    refractAmount: Dp = 16.dp,
    highlightAlpha: Float = .55f,
    shadowRadius: Dp = 0.dp,
    innerShadowAlpha: Float = .28f,
): Modifier = drawBackdrop(
    backdrop = backdrop,
    shape = { shape },
    effects = {
        vibrancy()
        blur(blurRadius.toPx())
        if (refractAmount > 0.dp) {
            lens(refractHeight.toPx(), refractAmount.toPx())
        }
    },
    highlight = { Highlight.Ambient.copy(alpha = highlightAlpha) },
    shadow = if (shadowRadius > 0.dp) {
        { Shadow(radius = shadowRadius, color = Color.Black.copy(alpha = .10f)) }
    } else {
        null
    },
    innerShadow = { InnerShadow(radius = 6.dp, alpha = innerShadowAlpha) },
    onDrawSurface = { drawRect(tint) },
)
