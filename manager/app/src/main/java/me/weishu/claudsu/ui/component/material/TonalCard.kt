package me.weishu.claudsu.ui.component.material

import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.theme.claudPress
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxWidth
import io.github.suqi8.coui.kmp.basic.Card as CouiCard
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TonalCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceBright,
    contentColor: Color = contentColorFor(containerColor),
    shape: Shape = MaterialTheme.shapes.large,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    content: @Composable () -> Unit,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        // COUI cards have no border: the tonal edge that separates a Material card from the page
        // is replaced by COUI's own shadow, and the container colour is ignored because a plain
        // COUI card takes its colour from the theme's card slot.
        val couiModifier = modifier.fillMaxWidth()
        // COUI's clickable Card has no `enabled` parameter; a disabled card simply gets no click.
        when {
            onLongClick != null -> CouiCard(
                modifier = couiModifier,
                onClick = if (enabled) (onClick ?: {}) else null,
                onLongPress = if (enabled) onLongClick else null,
            ) { content() }

            onClick != null && enabled -> CouiCard(
                modifier = couiModifier,
                onClick = onClick,
            ) { content() }

            else -> CouiCard(modifier = couiModifier) { content() }
        }
        return
    }

    val colors = CardDefaults.cardColors(
        containerColor = containerColor,
        contentColor = contentColor,
    )
    val cardModifier = modifier.claudPress(interactionSource)
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    when {
        onLongClick != null -> Card(
            modifier = cardModifier
                .clip(shape)
                .combinedClickable(
                    enabled = enabled,
                    onClick = onClick ?: {},
                    onLongClick = onLongClick,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                ),
            colors = colors,
            shape = shape,
            border = border,
        ) { content() }

        onClick != null -> Card(
            onClick = onClick,
            modifier = cardModifier,
            enabled = enabled,
            colors = colors,
            shape = shape,
            border = border,
            interactionSource = interactionSource,
        ) { content() }

        else -> Card(
            modifier = cardModifier,
            colors = colors,
            shape = shape,
            border = border,
        ) { content() }
    }
}
