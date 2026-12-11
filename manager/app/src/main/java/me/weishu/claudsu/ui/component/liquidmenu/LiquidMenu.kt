package me.weishu.claudsu.ui.component.liquidmenu

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.glass.LocalGlassBackdrop
import me.weishu.claudsu.ui.component.glass.glassSurface
import me.weishu.claudsu.ui.workspace.probe
import me.weishu.claudsu.ui.component.material.ExpressiveIcon

/**
 * One entry in a [LiquidMenu].
 *
 * `destructive` only changes the colour, never the behaviour: a menu that quietly does
 * something different for red text is worse than one that looks the same.
 */
data class LiquidMenuItem(
    val label: String,
    val icon: ImageVector? = null,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * The expand-on-tap control, ported from the LiquidGlass-Web prototype.
 *
 * The prototype's numbers are kept: 236 dp wide, width and height on their own springs
 * (stiffness 150, damping 17 / 18), items appearing bottom-up 22 ms apart. What is *not*
 * ported is the WebGL refraction — on Android the same material comes from Kyant's backdrop
 * ([glassSurface]) when the glass skin is on, and from a solid surface otherwise, so the menu
 * is usable in every skin rather than only the glass one.
 *
 * It is a [Popup] rather than an inline layout because every caller hangs it off a
 * trigger in a top bar or a list row; growing the panel upward from that anchor is the
 * one behaviour that reads the same in all of them.
 *
 * [probePrefix] only feeds the audit probes so a caller such as the reboot menu can report
 * itself as `menu.reboot.*`; it changes nothing at runtime.
 */
@Composable
fun LiquidMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    items: List<LiquidMenuItem>,
    modifier: Modifier = Modifier,
    width: Dp = 236.dp,
    rowHeight: Dp = 48.dp,
    gap: Dp = 6.dp,
    probePrefix: String = "menu.liquid",
) {
    if (items.isEmpty()) return

    val density = LocalDensity.current
    // The surface has to hold every row, every inter-row gap and its own vertical padding;
    // it used to account for the rows only, so the bottom row of a full reboot menu was
    // clipped by 18 dp.
    val rowSpacing = 3.dp
    val surfaceInset = 6.dp
    val expandedHeight = rowHeight * items.size + rowSpacing * (items.size - 1) + surfaceInset * 2

    // Keep the popup alive while it shrinks, otherwise the collapse is a hard cut.
    var visible by remember { mutableStateOf(expanded) }
    val progress = remember { Animatable(if (expanded) 1f else 0f) }

    LaunchedEffect(expanded) {
        if (expanded) {
            visible = true
            progress.animateTo(1f, spring(stiffness = 150f, dampingRatio = 0.73f))
        } else {
            // Closing gets its own spring: stiffer and critically damped, because the soft
            // one spent half a second in the tail and that tail is what looked wrong.
            progress.animateTo(0f, spring(stiffness = 520f, dampingRatio = 1f))
            visible = false
        }
    }
    if (!visible) return

    val glass = LocalUiSkin.current == UiSkin.Glass
    val backdrop = LocalGlassBackdrop.current
    val p = progress.value.coerceIn(0f, 1f)

    // Two rules keep the collapse from leaving a pill on screen:
    //
    //  * the surface never shrinks to a single row. It used to animate all the way down to
    //    `collapsedHeight` (46 dp) while the corners were still round, so the last frames of
    //    every close were literally a capsule sitting there until the spring settled. It now
    //    keeps 55% of its height and fades instead.
    //  * alpha follows the same progress, so the final frame is fully transparent even if the
    //    popup window lives one frame longer than the animation.
    val alpha = p
    val shape = RoundedCornerShape(28.dp)
    val height = (expandedHeight.value * (0.55f + 0.45f * p)).dp

    val colors = MaterialTheme.colorScheme
    val provider = remember(gap, density) {
        AboveAnchorProvider(with(density) { gap.roundToPx() })
    }

    Popup(
        popupPositionProvider = provider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        val surface = Modifier
            .width(width)
            .height(height)
            .alpha(alpha)
            .then(
                if (glass && backdrop != null) {
                    Modifier.glassSurface(
                        backdrop = backdrop,
                        shape = shape,
                        tint = colors.surfaceContainerLow.copy(alpha = 0.55f),
                        blurRadius = 14.dp,
                        refractHeight = 10.dp,
                        refractAmount = 22.dp,
                        shadowRadius = 18.dp,
                    )
                } else {
                    Modifier
                        .background(colors.surfaceContainerHigh.copy(alpha = 0.97f), shape)
                        .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), shape)
                },
            )
            .padding(vertical = surfaceInset, horizontal = surfaceInset)

        Column(
            modifier = modifier
                .then(probe("$probePrefix.card"))
                .then(surface),
            verticalArrangement = Arrangement.spacedBy(rowSpacing),
        ) {
            items.forEachIndexed { index, item ->
                // Bottom-up: the last row is the first one in, exactly like the prototype.
                val order = items.lastIndex - index
                val appear = ((p - 0.15f) / 0.85f - order * 0.06f).coerceIn(0f, 1f)
                MenuRow(
                    item = item,
                    alpha = appear,
                    rowHeight = rowHeight,
                    probeName = "$probePrefix.item.$index",
                )
            }
        }
    }
}

@Composable
private fun MenuRow(item: LiquidMenuItem, alpha: Float, rowHeight: Dp, probeName: String) {
    val colors = MaterialTheme.colorScheme
    val content = when {
        !item.enabled -> colors.onSurface.copy(alpha = 0.38f)
        item.destructive -> colors.error
        else -> colors.onSurface
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .alpha(alpha)
            .clickable(enabled = item.enabled) { item.onClick() }
            .then(probe(probeName))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (item.icon != null) {
            ExpressiveIcon(item.icon, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
        } else {
            Spacer(Modifier.width(20.dp))
        }
        Text(text = item.label, color = content, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * Grows upward from the anchor and stays on screen when the anchor is near an edge.
 *
 * A trigger in the left half keeps its left edge, one in the right half keeps its right
 * edge, so the menu always hangs off the control that opened it. Aligning on the right
 * edge unconditionally was wrong for the settings rows: those buttons sit at the far left,
 * so the menu had to be clamped to x=8 and floated over unrelated cards.
 */
private class AboveAnchorProvider(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val anchorIsOnTheLeft = anchorBounds.left + anchorBounds.width / 2 < windowSize.width / 2
        val rawX = if (anchorIsOnTheLeft) {
            anchorBounds.left
        } else {
            anchorBounds.right - popupContentSize.width
        }
        val x = rawX.coerceIn(8, (windowSize.width - popupContentSize.width - 8).coerceAtLeast(8))
        val y = (anchorBounds.top - popupContentSize.height - gap).coerceAtLeast(8)
        return IntOffset(x, y)
    }
}

/** Unused constant kept as documentation of the prototype's spring tuning. */
internal val LiquidMenuSpring = spring<Float>(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.7f)
