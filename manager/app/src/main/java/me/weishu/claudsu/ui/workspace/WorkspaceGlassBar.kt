package me.weishu.claudsu.ui.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.shapes.Capsule
import me.weishu.claudsu.ui.component.glass.glassSurface
import me.weishu.claudsu.ui.component.material.ExpressiveIcon

/**
 * The glass skin's navigation bar.
 *
 * It samples [backdrop] - the layer the page content is recorded into - so the pill genuinely
 * refracts the rows sliding underneath it. It has to be a sibling of that layer, never a child:
 * a node that samples a layer it is drawn into recurses through RenderNode and kills the process.
 *
 * The selected tab gets its own lens on top of the pill, which is what makes it read as a thumb
 * pressed into the bar rather than a coloured rectangle.
 */
@Composable
internal fun WorkspaceGlassBar(
    selectedIndex: Int,
    ready: Boolean,
    badges: Map<Int, Int>,
    tabWidth: Dp,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    onSelected: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .glassSurface(
                backdrop = backdrop,
                shape = Capsule(),
                tint = colors.surfaceContainerLow.copy(alpha = .52f),
                blurRadius = 16.dp,
                refractHeight = 12.dp,
                refractAmount = 26.dp,
                highlightAlpha = .70f,
                shadowRadius = 20.dp,
            )
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        WorkspaceDestination.entries.forEach { destination ->
            val selected = destination.ordinal == selectedIndex
            val enabled = workspaceTabEnabled(destination, ready)
            val badge = badges[destination.ordinal] ?: 0
            Column(
                Modifier
                    .width(tabWidth)
                    .clip(Capsule())
                    .then(
                        if (selected) {
                            Modifier.glassSurface(
                                backdrop = backdrop,
                                shape = Capsule(),
                                tint = colors.primary.copy(alpha = .34f),
                                blurRadius = 8.dp,
                                refractHeight = 6.dp,
                                refractAmount = 14.dp,
                                highlightAlpha = .75f,
                                innerShadowAlpha = .30f,
                            )
                        } else {
                            Modifier
                        }
                    )
                    .selectable(selected, enabled = enabled, role = Role.Tab) { onSelected(destination.ordinal) }
                    .heightIn(min = 50.dp)
                    .padding(horizontal = 6.dp, vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                BadgedBox(badge = { if (badge > 0) Badge(containerColor = colors.error) { Text(if (badge > 99) "99+" else badge.toString()) } }) {
                    ExpressiveIcon(
                        WorkspaceTabIcons[destination.ordinal],
                        null,
                        Modifier.size(20.dp),
                        tint = (if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant)
                            .copy(alpha = if (enabled) 1f else .40f),
                    )
                }
                Text(
                    stringResource(destination.label),
                    style = MaterialTheme.typography.labelSmall,
                    color = (if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant)
                        .copy(alpha = if (enabled) 1f else .40f),
                    maxLines = 1,
                )
            }
        }
    }
}
