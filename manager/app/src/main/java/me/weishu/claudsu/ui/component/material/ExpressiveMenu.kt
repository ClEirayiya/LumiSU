package me.weishu.claudsu.ui.component.material

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import io.github.suqi8.coui.kmp.basic.DropdownEntry
import io.github.suqi8.coui.kmp.basic.DropdownItem
import io.github.suqi8.coui.kmp.menu.OverlayIconDropdownMenu

/**
 * One row of an anchored drop-down menu. The two skins share this model so that a screen
 * only describes *what* the menu offers, never how it is drawn.
 *
 * [grouped] marks the first row of a following group; the Material skin separates groups
 * with MenuDefaults.GroupSpacing, COUI renders one flat list (its dropdown has no group
 * gap), so the flag is simply ignored there.
 */
data class ExpressiveMenuItem(
    val text: String,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val grouped: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * A drop-down menu anchored to the 48 dp action button that draws [content].
 *
 * The bridge owns both the anchor and the open state, because the two widget sets disagree
 * about who does. Material's DropdownMenuPopup is anchor relative and takes `expanded`,
 * while COUI's OverlayIconDropdownMenu lives in the root scaffold's popup queue and owns the
 * state itself, reporting it through `onExpandedChange`. Keeping the state here means a
 * screen no longer threads its own `showMenu` boolean through the top bar, and both skins
 * still dismiss on the same events.
 *
 * [collapseOnSelection] mirrors COUI's parameter of the same name: when true a row click
 * also dismisses the menu. Checkable menus that let the user toggle several rows in one
 * visit pass false, exactly like the hand written menus they replace.
 *
 * [grouped] on the first row of a group starts a new Material DropdownMenuGroup (visible
 * rounded separation); COUI's dropdown is a flat list and simply ignores the flag.
 */
@Composable
fun ExpressiveDropdownMenu(
    items: List<ExpressiveMenuItem>,
    modifier: Modifier = Modifier,
    collapseOnSelection: Boolean = true,
    content: @Composable () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    if (LocalUiSkin.current == UiSkin.Coui) {
        OverlayIconDropdownMenu(
            entry = DropdownEntry(
                items = items.map { item ->
                    DropdownItem(
                        text = item.text,
                        enabled = item.enabled,
                        selected = item.selected,
                        onClick = item.onClick,
                        icon = {},
                        summary = null,
                        children = emptyList(),
                        hint = {},
                        alert = false,
                        stateIcon = null,
                    )
                },
            ),
            modifier = modifier,
            minHeight = 48.dp,
            minWidth = 48.dp,
            collapseOnSelection = collapseOnSelection,
            onExpandedChange = { open -> expanded = open },
            content = { content() },
        )
        return
    }

    // A grouped row starts a new DropdownMenuGroup so the Material skin keeps the rounded
    // separation the old hand written menus had.
    val groups = items.fold(mutableListOf<MutableList<ExpressiveMenuItem>>()) { acc, item ->
        if (item.grouped && acc.isNotEmpty()) acc.add(mutableListOf())
        acc.lastOrNull()?.add(item)
        acc
    }

    Box {
        // The modifier rides on the 48 dp anchor rather than on the box, so a probe that a
        // screen attaches to this menu measures the button the user actually touches.
        ExpressiveIconButton(onClick = { expanded = true }, modifier = modifier) { content() }
        DropdownMenuPopup(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                groups.forEachIndexed { groupIndex, group ->
                    if (groupIndex > 0) {
                        Spacer(Modifier.height(MenuDefaults.GroupSpacing))
                    }
                    DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = groupIndex, count = groups.size)) {
                        group.forEachIndexed { index, item ->
                            SelectableDropdownMenuItem(
                                selected = item.selected,
                                onClick = {
                                    item.onClick()
                                    if (collapseOnSelection) expanded = false
                                },
                                text = { Text(item.text) },
                                enabled = item.enabled,
                                shapes = MenuDefaults.itemShape(index = index, count = group.size),
                                selectedLeadingIcon = if (item.selected) {
                                    {
                                        ExpressiveIcon(
                                            Icons.Filled.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(MenuDefaults.LeadingIconSize),
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun OffsetAnchoredExpressiveMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    anchorOffset: IntOffset = IntOffset.Zero,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(Constraints())
            val width = if (constraints.hasBoundedWidth) constraints.maxWidth else 0
            layout(width, 0) {
                placeable.place(anchorOffset.x, anchorOffset.y)
            }
        }
    ) {
        DropdownMenuPopup(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
        ) {
            DropdownMenuGroup(
                shapes = MenuDefaults.groupShape(index = 0, count = 1),
                modifier = Modifier.verticalScroll(rememberScrollState()),
                content = content,
            )
        }
    }
}

fun Modifier.trackPressPosition(onPress: (Offset) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        onPress(down.position)
    }
}
