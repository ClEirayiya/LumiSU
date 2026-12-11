package me.weishu.claudsu.ui.component.coui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Switch
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

/**
 * The COUI bindings every page-level list uses.
 *
 * A screen should not have to know which widget set is running: [CouiListCard] paints COUI's own
 * card, [CouiGroupCard] paints a card whose children are enumerated rows, and every row delegates
 * to COUI's own [BasicComponent] so it owns its inside margin, its press layer and its divider.
 *
 * This is not cosmetic. COUI's rows are not restyled Material rows: the row owns its inside
 * margin, and the group decides every child's corner from its index. Drawing a Material row inside
 * a COUI card produced a first line clipped by the corner and a last row sitting flush against the
 * edge.
 *
 * COUI cards do not publish a content colour, so every card here installs
 * [COUITheme.colorScheme].labelPrimary as the local content colour; without it a Material [Text]
 * inside a dark card stays black and disappears.
 */

/**
 * A COUI card holding free-form content.
 *
 * Deliberately [Card] + one [Column] rather than [CardListGroup]: the group positions every child
 * as a COUI row and brings an inside margin that free-form page content does not expect. A card
 * whose children really are enumerated rows should use [CouiGroupCard].
 */
@Composable
fun CouiListCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(contentPadding)) {
            CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides COUITheme.colorScheme.labelPrimary,
            ) {
                content()
            }
        }
    }
}

/** A COUI card whose children are enumerated rows, so they get COUI's corner ladder. */
@Composable
fun CouiGroupCard(
    modifier: Modifier = Modifier,
    rows: List<@Composable () -> Unit>,
) {
    if (rows.isEmpty()) return
    Card(modifier = modifier.fillMaxWidth()) {
        // A row's body is written by the screen, and the screens still hand Material `Text` and
        // `Icon` into these slots. Those read material3's LocalContentColor, whose default is
        // black: on a dark COUI card the title and the summary vanished. COUI's own components do
        // not publish an Material content colour, so the group installs one for the whole card.
        CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides COUITheme.colorScheme.labelPrimary,
        ) {
            CardListGroup {
                rows.forEachIndexed { index, row ->
                    item(key = index) { row() }
                }
            }
        }
    }
}

/**
 * The section heading a COUI page uses above a card.
 *
 * Drawn by hand rather than with COUI's `PreferenceCategory`: that component carries the start
 * margin of a full-bleed settings screen, and these pages already sit inside their own gutter, so
 * nesting one in the other indented the heading away from the cards it belongs to.
 */
@Composable
fun CouiSectionLabel(title: String, detail: String? = null) {
    if (title.isEmpty()) return
    val colors = COUITheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, end = 2.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            text = title,
            style = COUITheme.textStyles.headlineXS,
            color = colors.labelPrimary,
            modifier = Modifier.weight(1f),
        )
        if (detail != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = detail,
                style = COUITheme.textStyles.bodyS,
                color = colors.labelSecondary,
                textAlign = TextAlign.End,
            )
        }
    }
}

/**
 * One COUI row: title, optional summary, optional leading icon and trailing content.
 *
 * Built on [BasicComponent], COUI's own row: it owns the minimum height, the press layer and the
 * placement of the start / end slots.
 */
@Composable
fun CouiRow(
    title: String,
    summary: String? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
    leadingIcon: ImageVector? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    BasicComponent(
        modifier = modifier.fillMaxWidth(),
        title = title,
        summary = summary?.takeIf { it.isNotBlank() },
        startAction = leadingIcon?.let {
            { Icon(imageVector = it, contentDescription = null) }
        },
        endActions = trailing,
        onClick = onClick,
        enabled = enabled,
        selected = selected,
    )
}

/** A COUI row whose body is a composable rather than a title / summary pair. */
@Composable
fun CouiContentRow(
    enabled: Boolean = true,
    selected: Boolean = false,
    leadingIcon: ImageVector? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BasicComponent(
        modifier = modifier.fillMaxWidth(),
        startAction = leadingIcon?.let {
            { Icon(imageVector = it, contentDescription = null) }
        },
        endActions = trailing,
        onClick = onClick,
        enabled = enabled,
        selected = selected,
        content = content,
    )
}

/** A COUI switch row: the whole row toggles, exactly like COUI's own `SwitchPreference`. */
@Composable
fun CouiSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    summary: String? = null,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    modifier: Modifier = Modifier,
) {
    BasicComponent(
        modifier = modifier.fillMaxWidth(),
        title = title,
        summary = summary?.takeIf { it.isNotBlank() },
        startAction = leadingIcon?.let {
            { Icon(imageVector = it, contentDescription = null) }
        },
        endActions = {
            Switch(
                checked = checked,
                onCheckedChange = { if (enabled) onCheckedChange(it) },
                enabled = enabled,
            )
        },
        onClick = { if (enabled) onCheckedChange(!checked) },
        enabled = enabled,
    )
}

/** A full-width COUI text button used where a Material `TextButton` used to sit. */
@Composable
fun CouiTextActionRow(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    BasicComponent(
        modifier = modifier.fillMaxWidth(),
        title = text,
        onClick = onClick,
        enabled = enabled,
    )
}
