package me.weishu.claudsu.ui.screen.colorpalette

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.bottombar.NavigationPosition
import me.weishu.claudsu.ui.workspace.WorkspaceChoice

/** One preference across all skins and both interface styles. */
@Composable
internal fun NavigationPositionPreference(position: NavigationPosition, onSelect: (NavigationPosition) -> Unit) {
    val positions = NavigationPosition.entries
    WorkspaceChoice(
        title = stringResource(R.string.settings_navigation_position),
        summary = stringResource(R.string.settings_navigation_position_summary),
        choices = listOf(
            stringResource(R.string.settings_navigation_position_auto),
            stringResource(R.string.settings_navigation_position_bottom),
            stringResource(R.string.settings_navigation_position_left),
            stringResource(R.string.settings_navigation_position_right),
        ),
        selected = positions.indexOf(position),
        onSelect = { onSelect(positions[it]) },
    )
}
