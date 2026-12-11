package me.weishu.claudsu.ui.component.bottombar

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.Natives
import me.weishu.claudsu.ui.LocalMainPagerState
import me.weishu.claudsu.ui.theme.LocalClaudMotion
import me.weishu.claudsu.ui.theme.LocalEnableFloatingBottomBar
import me.weishu.claudsu.ui.theme.claudPress
import me.weishu.claudsu.ui.component.material.ExpressiveSurface

/** One accessible dock shared by both renderers; badges and destinations stay intact. */
@Composable
fun AtelierNavigation(state: NavigationBadgeState, modifier: Modifier = Modifier) {
    if (!Natives.isFullFeatured()) return
    val main = LocalMainPagerState.current
    val colors = MaterialTheme.colorScheme
    val motion = LocalClaudMotion.current
    val floating = LocalEnableFloatingBottomBar.current
    Column(modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))) {
        ExpressiveSurface(
            modifier = Modifier.padding(horizontal = if (floating) 22.dp else 12.dp, vertical = 8.dp),
            shape = RoundedCornerShape(if (floating) 32.dp else 26.dp),
            color = colors.surfaceContainerLow,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.65f)),
            shadowElevation = if (floating) 5.dp else 0.dp,
        ) {
            Row(Modifier.fillMaxWidth().padding(6.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                BottomBarDestination.entries.forEachIndexed { index, item ->
                    val selected = main.selectedPage == index
                    val source = remember { MutableInteractionSource() }
                    val tint by animateColorAsState(
                        if (selected) colors.primaryContainer else Color.Transparent,
                        tween(motion.duration(180)), label = "atelier_dock_tint",
                    )
                    val scale by animateFloatAsState(
                        if (selected && motion.spatial) 1.06f else 1f,
                        motion.settle(620f), label = "atelier_dock_focus",
                    )
                    Column(
                        modifier = Modifier.weight(1f).heightIn(min = 58.dp)
                            .claudPress(source).clip(RoundedCornerShape(21.dp)).background(tint)
                            .selectable(selected, interactionSource = source, indication = null, role = Role.Tab, onClick = { main.animateToPage(index) })
                            .padding(vertical = 9.dp, horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides if (selected) colors.primary else colors.onSurfaceVariant) {
                            androidx.compose.foundation.layout.Box(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
                                NavigationIconWithBadge(item.icon, null, badgeFor(index, state))
                            }
                            Text(stringResource(item.label), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}