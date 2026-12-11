package me.weishu.claudsu.ui.component.glass

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.shapes.Capsule
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton

/**
 * The card of the glass skin.
 *
 * Same content contract as `WorkspacePanel` so screens do not have to know which skin is
 * running; only the surface underneath the content changes.
 */
@Composable
fun GlassPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val backdrop = LocalGlassBackdrop.current
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    val tint = colors.surfaceContainerLow.copy(alpha = .34f)
    Column(
        modifier
            .fillMaxWidth()
            .then(
                if (backdrop != null) {
                    Modifier.glassSurface(
                        backdrop = backdrop,
                        shape = shape,
                        tint = tint,
                        blurRadius = 12.dp,
                        shadowRadius = 18.dp,
                    )
                } else {
                    Modifier.background(tint, shape)
                }
            )
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/**
 * A row that does something.
 *
 * It stays flat inside its [GlassPanel] - stacking a second blurred layer on top of the first
 * would double the blur and make the text sit on milk - but a press adds a soft specular where
 * the finger is, which is what makes the surface feel wet rather than painted.
 */
@Composable
fun GlassAction(title: String, summary: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val glow by animateFloatAsState(if (pressed && enabled) 1f else 0f, spring(.7f, 900f), label = "glass_press")
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = .10f * glow))
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface.copy(alpha = if (enabled) 1f else .45f),
            )
            Text(summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Text(
            "›",
            Modifier.padding(start = 12.dp),
            style = MaterialTheme.typography.titleLarge,
            color = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else .45f),
        )
    }
}

@Composable
fun GlassToggle(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        GlassSwitch(checked = checked, enabled = enabled)
    }
}

/**
 * Track + knob, both cut from the same glass.
 *
 * The knob samples the wall directly rather than the track, because a layer that contains the
 * knob cannot be sampled by the knob.
 */
@Composable
private fun GlassSwitch(checked: Boolean, enabled: Boolean) {
    val backdrop = LocalGlassBackdrop.current
    val colors = MaterialTheme.colorScheme
    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(.75f, 700f),
        label = "glass_switch",
    )
    val trackWidth = 52.dp
    val knob = 26.dp
    val travel = trackWidth - knob - 6.dp
    val tint = if (checked) {
        colors.primary.copy(alpha = .55f)
    } else {
        colors.onSurface.copy(alpha = if (enabled) .18f else .10f)
    }
    Box(
        Modifier
            .size(trackWidth, 32.dp)
            .clip(Capsule())
            .background(tint)
            .padding(3.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .graphicsLayer { translationX = travel.toPx() * progress }
                .size(knob)
                .then(
                    if (backdrop != null) {
                        Modifier.glassSurface(
                            backdrop = backdrop,
                            shape = Capsule(),
                            tint = Color.White.copy(alpha = if (enabled) .72f else .45f),
                            blurRadius = 6.dp,
                            refractHeight = 4.dp,
                            refractAmount = 8.dp,
                            highlightAlpha = .8f,
                            shadowRadius = 6.dp,
                            innerShadowAlpha = .35f,
                        )
                    } else {
                        Modifier.background(Color.White.copy(alpha = .8f), Capsule())
                    }
                ),
        )
    }
}

/**
 * Segmented choice.
 *
 * The selected segment is the only part with its own lens, so the eye reads it as a physical
 * thumb resting in a groove instead of a highlighted rectangle.
 */
@Composable
fun GlassChoice(
    title: String,
    summary: String,
    choices: List<String>,
    selected: Int,
    enabled: Boolean = true,
    onSelect: (Int) -> Unit,
) {
    val backdrop = LocalGlassBackdrop.current
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(Capsule())
                .background(colors.onSurface.copy(alpha = .10f))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            choices.forEachIndexed { index, label ->
                val isSelected = index == selected
                Box(
                    Modifier
                        .weight(1f)
                        .clip(Capsule())
                        .then(
                            if (isSelected && backdrop != null) {
                                Modifier.glassSurface(
                                    backdrop = backdrop,
                                    shape = Capsule(),
                                    tint = colors.surfaceContainerLow.copy(alpha = .55f),
                                    blurRadius = 8.dp,
                                    refractHeight = 4.dp,
                                    refractAmount = 10.dp,
                                    highlightAlpha = .7f,
                                    innerShadowAlpha = .3f,
                                )
                            } else if (isSelected) {
                                Modifier.background(colors.primary.copy(alpha = .22f), Capsule())
                            } else {
                                Modifier
                            }
                        )
                        .clickable(enabled = enabled) { onSelect(index) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) colors.onSurface else colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else .45f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** A tinted glass banner. Errors keep the red edge; everything else keeps the accent one. */
@Composable
fun GlassNotice(message: String, error: Boolean = false, action: String? = null, onClick: (() -> Unit)? = null) {
    val backdrop = LocalGlassBackdrop.current
    val colors = MaterialTheme.colorScheme
    val tint = if (error) {
        colors.errorContainer.copy(alpha = .40f)
    } else {
        colors.surfaceContainerHigh.copy(alpha = .34f)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (backdrop != null) {
                    Modifier.glassSurface(
                        backdrop = backdrop,
                        shape = RoundedCornerShape(20.dp),
                        tint = tint,
                        blurRadius = 8.dp,
                        refractAmount = 10.dp,
                        highlightAlpha = .45f,
                    )
                } else {
                    Modifier.background(tint, RoundedCornerShape(20.dp))
                }
            )
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(5.dp, 32.dp)
                .background(if (error) colors.error else colors.primary, CircleShape)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            message,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = if (error) colors.onErrorContainer else colors.onSurface,
        )
        if (action != null && onClick != null) ExpressiveTextButton(text = action, onClick = onClick)
    }
}

/** Small capsule label, e.g. "kernel (forced by the patched image)". */
@Composable
fun GlassPill(text: String, accent: Boolean = false, error: Boolean = false) {
    val backdrop = LocalGlassBackdrop.current
    val colors = MaterialTheme.colorScheme
    val tint = when {
        error -> colors.errorContainer.copy(alpha = .55f)
        accent -> colors.primaryContainer.copy(alpha = .55f)
        else -> colors.surfaceContainerHigh.copy(alpha = .40f)
    }
    val fg = when {
        error -> colors.onErrorContainer
        accent -> colors.onPrimaryContainer
        else -> colors.onSurfaceVariant
    }
    Text(
        text,
        modifier = Modifier
            .then(
                if (backdrop != null) {
                    Modifier.glassSurface(
                        backdrop = backdrop,
                        shape = Capsule(),
                        tint = tint,
                        blurRadius = 6.dp,
                        refractAmount = 6.dp,
                        highlightAlpha = .5f,
                    )
                } else {
                    Modifier.background(tint, Capsule())
                }
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        style = MaterialTheme.typography.labelSmall,
        color = fg,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
