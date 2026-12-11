package me.weishu.claudsu.ui.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.WarningLevel
import me.weishu.claudsu.ui.component.glass.GlassAction
import me.weishu.claudsu.ui.component.glass.GlassNotice
import me.weishu.claudsu.ui.component.glass.GlassPanel
import me.weishu.claudsu.ui.component.glass.GlassPill
import me.weishu.claudsu.ui.component.glass.GlassToggle
import me.weishu.claudsu.ui.component.miuix.WarningCard
import me.weishu.claudsu.ui.theme.ClaudMotion
import me.weishu.claudsu.ui.theme.FlClashCorners
import me.weishu.claudsu.ui.theme.FlClashTheme
import me.weishu.claudsu.ui.theme.InterfaceStyle
import me.weishu.claudsu.ui.theme.LocalClaudMotion
import me.weishu.claudsu.ui.theme.LocalInterfaceStyle
import me.weishu.claudsu.ui.theme.LocalThemeTokens
import me.weishu.claudsu.ui.theme.StudioCorners
import me.weishu.claudsu.ui.theme.claudPress
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CardDefaults as MiuixCardDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import me.weishu.claudsu.ui.component.material.ExpressiveTextField
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton
import me.weishu.claudsu.ui.component.material.ExpressiveIcon
import me.weishu.claudsu.ui.component.material.ExpressiveSurface
import me.weishu.claudsu.ui.component.material.ExpressiveSwitch

/*
 * The Workspace theme's component set.
 *
 * ## Information architecture
 *
 * Every page is now built from exactly five levels, and nothing skips one:
 *
 * ```
 * PageTitle        a screen's name, its number, one line of purpose
 *  SectionLabel    a group's name, optionally with a count
 *   Panel          the card that holds a group
 *    Row           a thing you can do, or a fact you can read
 *   Footnote       one line of guidance under a group
 * ```
 *
 * The old tree had `WorkspaceTitle`, `WorkspaceLabel`, `WorkspacePanel`, `WorkspacePill`,
 * `WorkspaceAction`, `WorkspaceToggle`, `WorkspaceNotice`, `WorkspaceCollapsible`,
 * `WorkspaceFact`, `WorkspaceSearch` and no consistent nesting rule - a label could sit
 * inside a panel, a panel could hold another panel's title, and three different pages put
 * their section headings in three different places. The names are kept (ninety call sites
 * depend on them) but their contracts are now defined:
 *
 *  * a **Panel** never contains another Panel, only Rows and Dividers;
 *  * a **Label** never sits inside a Panel - it labels the Panel below it;
 *  * a **Row** is the only thing that reacts to a touch inside a Panel;
 *  * a **Pill** is metadata, never interactive.
 *
 * ## Motion
 *
 * All of it runs on [me.weishu.claudsu.ui.theme.IOSMotion]: `.smooth` easing, a 0.32 s state
 * change, a 0.18 s touch answer, and springs described by SwiftUI's response/damping pair.
 * A press scales to 0.972 over a stiff spring; a fold opens on the same spring with `fadeIn`
 * + `expandVertically` so the content is legible before the frame has finished growing.
 */

/** Vertical rhythm shared by every Workspace page. */
private val PageGutter = 20.dp

/** The gap between two panels of the same group. */
private val PanelGap = 10.dp

/** The gap between two rows inside a panel. */
private val RowGap = 2.dp

/**
 * A screen's heading.
 *
 * [number] is drawn in the Workspace theme as a monospaced index (`01 / OVERVIEW`), which is
 * the one editorial touch the theme keeps at every width; the Studio theme replaces it with a
 * plain label because a console numbers its own panels.
 */
@Composable
fun WorkspaceTitle(
    title: String,
    subtitle: String,
    number: String,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val studio = LocalInterfaceStyle.current == InterfaceStyle.Studio
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    number,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = colors.primary.copy(alpha = 0.90f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    title,
                    style = if (studio) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                    fontWeight = if (studio) FontWeight.SemiBold else FontWeight.Normal,
                    color = colors.onSurface,
                )
            }
            if (actions != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) { actions.invoke(this) }
            }
        }
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
    }
}

/**
 * A group's heading, sitting above its panel.
 *
 * [detail] is right-aligned metadata: a count, a state, an "N of M". Passing it here instead
 * of building a row by hand is what keeps every section header the same height.
 */
@Composable
fun WorkspaceLabel(label: String, detail: String? = null) {
    if (LocalThemeTokens.current.isCoui) {
        CouiSectionLabel(label, detail)
        return
    }
    if (LocalUiMode.current == UiMode.Miuix) {
        // Miuix draws its own section title; a Material one beside a Miuix card is exactly
        // the mixture the mode setting promises not to produce.
        Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.Bottom) {
            SmallTitle(text = label)
            if (detail != null) {
                Spacer(Modifier.weight(1f))
                Text(
                    detail,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp, end = 4.dp),
                )
            }
        }
        return
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (detail != null) {
            Spacer(Modifier.weight(1f))
            Text(
                detail,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One line of guidance under a group; never interactive. */
@Composable
fun WorkspaceFootnote(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(top = 8.dp, start = 2.dp, end = 2.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
    )
}

/**
 * A group of rows.
 *
 * The panel is where a theme is most visible: Workspace draws a 24 dp card on
 * `surfaceContainerLow` with a hairline border, Studio draws a 10 dp panel with a flat fill
 * and a 2 dp accent rule on its leading edge, and FlClash draws a 20 dp card on its own
 * four-level surface ladder. All three share the same content padding so a row never shifts
 * when the theme changes.
 */
@Composable
fun WorkspacePanel(
    modifier: Modifier = Modifier,
    padded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    when {
        LocalUiSkin.current == UiSkin.Glass -> GlassPanel(modifier, content)
        LocalThemeTokens.current.isCoui -> CouiPanel(modifier, padded, content)
        LocalUiMode.current == UiMode.Miuix -> MiuixCard(
            modifier = modifier.fillMaxWidth(),
            colors = MiuixCardDefaults.defaultColors(color = MiuixTheme.colorScheme.surface),
        ) {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(RowGap),
                content = content,
            )
        }
        LocalThemeTokens.current.isFlClash -> FlClashPanel(modifier, content)
        LocalInterfaceStyle.current == InterfaceStyle.Studio -> StudioPanel(modifier, content)
        else -> WorkspaceCard(modifier, content)
    }
}

@Composable
private fun WorkspaceCard(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    ExpressiveSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.50f)),
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(RowGap),
            content = content,
        )
    }
}

/**
 * Studio's panel: a flat slab with a 2 dp accent rule down its leading edge.
 *
 * The rule is the whole idea of the theme - a console row is *marked*, not lifted - so the
 * panel has no border, no shadow and a 10 dp radius instead of the Workspace's 24.
 */
@Composable
private fun StudioPanel(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(StudioCorners.panel))) {
        Box(Modifier.width(2.dp).fillMaxHeight().heightIn(min = 48.dp).background(colors.primary.copy(alpha = 0.65f)))
        Column(
            Modifier
                .weight(1f)
                .background(colors.surfaceContainerLow)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(RowGap),
            content = content,
        )
    }
}

/**
 * FlClash's card: its own surface ladder, its own radius, and no border.
 *
 * Upstream never outlines a card - the jump from `page` to `card` is the outline - so adding
 * a hairline here would be the one thing that made the port look unlike the original.
 */
@Composable
private fun FlClashPanel(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val backdrop = FlClashTheme.pageTint(colors)
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FlClashCorners.lg))
            .background(backdrop)
            .padding(2.dp)
            .clip(RoundedCornerShape(FlClashCorners.lg - 2.dp))
            .background(FlClashTheme.cardTint(colors)),
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(RowGap),
            content = content,
        )
    }
}

/** Metadata, never a control. */
@Composable
fun WorkspacePill(text: String, accent: Boolean = false, error: Boolean = false) {
    if (LocalUiSkin.current == UiSkin.Glass) {
        GlassPill(text, accent, error)
        return
    }
    if (LocalThemeTokens.current.isCoui) {
        CouiPill(text, accent, error)
        return
    }
    val colors = MaterialTheme.colorScheme
    val flClash = LocalThemeTokens.current.isFlClash
    val (bg, fg) = when {
        error -> colors.errorContainer to colors.onErrorContainer
        accent -> colors.primaryContainer to colors.onPrimaryContainer
        flClash -> FlClashTheme.pillTint(colors) to colors.onSurfaceVariant
        else -> colors.surfaceContainerHigh to colors.onSurfaceVariant
    }
    Text(
        text,
        modifier = Modifier
            .clip(if (flClash) RoundedCornerShape(FlClashCorners.sm) else CircleShape)
            .background(bg)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelSmall,
        color = fg,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * A label/value pair.
 *
 * The value is monospaced when [selectable] is set (a fingerprint or a path, where character
 * alignment matters) and proportional otherwise (a version number, where it does not).
 */
@Composable
fun WorkspaceFact(label: String, value: String, selectable: Boolean = false) {
    if (LocalThemeTokens.current.isCoui) {
        CouiFact(label, value, selectable)
        return
    }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val style = MaterialTheme.typography.bodyMedium.copy(
            fontFamily = if (selectable) FontFamily.Monospace else FontFamily.Default,
        )
        if (selectable) {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(value, style = style, color = MaterialTheme.colorScheme.onSurface)
            }
        } else {
            Text(value, style = style, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/**
 * A row that does something.
 *
 * One press answer for all three themes: the whole row scales to the theme's depth, the
 * title dims a quarter, and the chevron travels 2 dp to the right. The travel is only 2 dp
 * because a chevron that moves far reads as a separate animation rather than as feedback.
 */
@Composable
fun WorkspaceAction(
    title: String,
    summary: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    if (LocalUiSkin.current == UiSkin.Glass) {
        GlassAction(title, summary, enabled, onClick)
        return
    }
    if (LocalThemeTokens.current.isCoui) {
        CouiArrowRow(title, summary, enabled, onClick)
        return
    }
    if (LocalUiMode.current == UiMode.Miuix) {
        ArrowPreference(
            title = title,
            summary = summary,
            onClick = { if (enabled) onClick() },
            modifier = Modifier.alpha(if (enabled) 1f else .45f),
        )
        return
    }
    val colors = MaterialTheme.colorScheme
    val motion = LocalClaudMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val chevronShift by animateFloatAsState(
        targetValue = if (pressed && enabled && motion.spatial) 3f else 0f,
        animationSpec = motion.settle(stiffness = 900f),
        label = "workspace_row_chevron",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .claudPress(interaction)
            .clip(RoundedCornerShape(12.dp))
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
            if (summary.isNotBlank()) {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else .45f),
                )
            }
        }
        ExpressiveIcon(
            Icons.Outlined.ChevronRight,
            contentDescription = null,
            modifier = Modifier
                .padding(start = 10.dp)
                .size(20.dp)
                .graphicsLayer { translationX = chevronShift * density },
            tint = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else .45f),
        )
    }
}

/**
 * A row that holds a switch.
 *
 * The whole row is the target (a 48 dp hit box), the switch itself is decorative, and the
 * label dims when the row is disabled - three things a `Row` + `Switch` pair gets wrong by
 * default and gets right here.
 */
@Composable
fun WorkspaceToggle(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    if (LocalUiSkin.current == UiSkin.Glass) {
        GlassToggle(title, summary, checked, enabled, onChange)
        return
    }
    if (LocalThemeTokens.current.isCoui) {
        CouiSwitchRow(title, summary, checked, enabled, onChange)
        return
    }
    if (LocalUiMode.current == UiMode.Miuix) {
        SwitchPreference(
            title = title,
            summary = summary,
            checked = checked,
            enabled = enabled,
            onCheckedChange = onChange,
        )
        return
    }
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onChange,
            )
            .padding(vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface.copy(alpha = if (enabled) 1f else .45f),
            )
            if (summary.isNotBlank()) {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else .45f),
                )
            }
        }
        // The row itself owns the toggle gesture, so the switch stays a display-only thumb.
        ExpressiveSwitch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            modifier = Modifier.graphicsLayer { alpha = if (enabled) 1f else .45f },
            showThumbIcon = false,
        )
    }
}

/**
 * A banner.
 *
 * The accent rule on the leading edge is the whole widget: it carries the severity without
 * needing an icon, which keeps the message the largest thing in the row.
 */
@Composable
fun WorkspaceNotice(
    message: String,
    error: Boolean = false,
    action: String? = null,
    onClick: (() -> Unit)? = null,
) {
    if (LocalUiSkin.current == UiSkin.Glass) {
        GlassNotice(message, error, action, onClick)
        return
    }
    if (LocalThemeTokens.current.isCoui) {
        CouiNotice(message, error, action, onClick)
        return
    }
    if (LocalUiMode.current == UiMode.Miuix) {
        val slot: (@Composable () -> Unit)? = if (action != null && onClick != null) {
            { MiuixTextButton(text = action, onClick = onClick) }
        } else {
            null
        }
        WarningCard(
            message = message,
            level = if (error) WarningLevel.Error else WarningLevel.Notice,
            onClick = onClick,
            action = slot,
        )
        return
    }
    val colors = MaterialTheme.colorScheme
    val container = if (error) colors.errorContainer else colors.surfaceContainerHigh
    val edge = if (error) colors.error else colors.primary
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(container)
            .padding(start = 14.dp, end = 6.dp, top = 13.dp, bottom = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 3.dp, height = 26.dp).clip(CircleShape).background(edge))
        Spacer(Modifier.width(12.dp))
        Text(
            message,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = if (error) colors.onErrorContainer else colors.onSurface,
        )
        if (action != null && onClick != null) {
            ExpressiveTextButton(text = action, onClick = onClick)
        } else {
            Spacer(Modifier.width(8.dp))
        }
    }
}

/**
 * One protection group, folded away until it is asked for.
 *
 * The fold runs on the same spring as a press, and the chevron rotates on the same curve as
 * the content grows, so the two always agree. Content appears with `fadeIn` *and*
 * `expandVertically` rather than either alone: the fade makes the first frame legible, the
 * expand makes the layout move, and doing only one of them is what makes a fold look either
 * teleported or blank for a frame.
 */
@Composable
fun WorkspaceCollapsible(
    title: String,
    summary: String,
    defaultExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable(title) { mutableStateOf(defaultExpanded) }
    val motion = LocalClaudMotion.current
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motion.settle(stiffness = 600f),
        label = "workspace_fold_chevron",
    )

    if (LocalThemeTokens.current.isCoui) {
        // COUI has no collapsible row of its own: `ArrowPreference` is the row (COUI's own
        // chevron, press layer and divider participation), and the fold is Compose's
        // `AnimatedVisibility`. Doing it this way keeps the row a real COUI component rather
        // than a Material row dressed in COUI colours.
        Column(Modifier.fillMaxWidth()) {
            CouiArrowRow(
                title = title,
                summary = summary,
                enabled = true,
                onClick = { expanded = !expanded },
            )
            androidx.compose.animation.AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(motion.glide(ClaudMotion.Normal)) + expandVertically(motion.settle(480f)),
                exit = fadeOut(motion.glide(ClaudMotion.Quick)) + shrinkVertically(motion.settle(560f)),
            ) {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(PanelGap),
                ) { content() }
            }
        }
        return
    }

    if (LocalUiMode.current == UiMode.Miuix) {
        Column(Modifier.fillMaxWidth()) {
            ArrowPreference(title = title, summary = summary, onClick = { expanded = !expanded })
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(motion.glide(ClaudMotion.Normal)) + expandVertically(motion.settle(500f)),
                exit = fadeOut(motion.glide(ClaudMotion.Quick)) + shrinkVertically(motion.settle(600f)),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(PanelGap),
                ) { content() }
            }
        }
        return
    }

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().animateContentSize(motion.settle(400f))) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(interactionSource = interaction, indication = null) { expanded = !expanded }
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            ExpressiveIcon(
                Icons.Outlined.ExpandLess,
                contentDescription = stringResource(
                    if (expanded) R.string.ws_collapse else R.string.ws_expand
                ),
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = rotation }
                    .graphicsLayer { alpha = if (pressed) 0.6f else 1f },
                tint = colors.onSurfaceVariant,
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(motion.glide(ClaudMotion.Normal)) + expandVertically(motion.settle(480f)),
            exit = fadeOut(motion.glide(ClaudMotion.Quick)) + shrinkVertically(motion.settle(560f)),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(PanelGap),
            ) { content() }
        }
    }
}

/** The search field every list page uses. */
@Composable
fun WorkspaceSearch(value: String, label: String, onChange: (String) -> Unit) {
    val tokens = LocalThemeTokens.current
    if (tokens.isCoui) {
        // COUI's `TextField` is a *settings row*: a label on the left and the value on the
        // right, with no field chrome. Dropped into a page as-is it renders as one line of
        // text over the page background, which is what the first render showed. A search box
        // on a list page needs the filled capsule ColorOS draws, so the field is hand-built
        // from COUI's own roles and type ramp, with COUI's own `BasicTextField` underneath.
        val colors = io.github.suqi8.coui.kmp.theme.COUITheme.colorScheme
        val styles = io.github.suqi8.coui.kmp.theme.COUITheme.textStyles
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = WorkspaceMetrics.TouchTarget)
                .clip(RoundedCornerShape(me.weishu.claudsu.ui.theme.CouiTheme.Corners.ROW.dp))
                .background(colors.container8)
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ExpressiveIcon(
                Icons.Outlined.Search,
                contentDescription = null,
                tint = colors.labelSecondary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(9.dp))
            BasicTextField(
                value = value,
                onValueChange = onChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                textStyle = styles.bodyM.copy(color = colors.labelPrimary),
                cursorBrush = SolidColor(colors.primary),
                decorationBox = { inner ->
                    if (value.isEmpty()) {
                        Text(label, style = styles.bodyM, color = colors.labelSecondary)
                    }
                    inner()
                },
            )
            if (value.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                ExpressiveIcon(
                    Icons.Outlined.Close,
                    contentDescription = null,
                    tint = colors.labelSecondary,
                    modifier = Modifier.size(16.dp).clickable { onChange("") },
                )
            }
        }
        return
    }
    val flClash = tokens.isFlClash
    ExpressiveTextField(
        value = value,
        onValueChange = onChange,
        label = label,
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        shape = if (flClash) RoundedCornerShape(FlClashCorners.sm) else RoundedCornerShape(16.dp),
    )
}

/**
 * A horizontal set of mutually exclusive choices, drawn inline.
 *
 * Segmented rather than dropped down: the glass theme already replaced the dropdown with a
 * segmented control because a popup cannot sample its backdrop, and the same reasoning holds
 * for the other two - a two- or four-way choice on a phone is one tap as segments and two as
 * a menu.
 */
@Composable
fun WorkspaceSegments(
    choices: List<String>,
    selected: Int,
    enabled: Boolean = true,
    onSelect: (Int) -> Unit,
) {
    if (LocalThemeTokens.current.isCoui) {
        // COUI's own `Chip` row. A single-choice group of chips is what ColorOS uses where
        // Material would draw a segmented button, and the chip carries the selected fill,
        // press layer and disabled tone from COUI rather than from Material defaults.
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            choices.forEachIndexed { index, label ->
                io.github.suqi8.coui.kmp.basic.Chip(
                    selected = index == selected,
                    onClick = { onSelect(index) },
                    label = label,
                    enabled = enabled,
                )
            }
        }
        return
    }
    if (LocalUiMode.current == UiMode.Miuix) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            choices.forEachIndexed { index, label ->
                val active = index == selected
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (active) MiuixTheme.colorScheme.primaryContainer
                            else MiuixTheme.colorScheme.surface
                        )
                        .clickable(enabled = enabled) { onSelect(index) }
                        .padding(vertical = 9.dp, horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active) {
                            MiuixTheme.colorScheme.onPrimaryContainer
                        } else {
                            MiuixTheme.colorScheme.onBackground
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }
        return
    }
    val colors = MaterialTheme.colorScheme
    val flClash = LocalThemeTokens.current.isFlClash
    val motion = LocalClaudMotion.current
    val trackShape = if (flClash) RoundedCornerShape(FlClashCorners.sm) else RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(trackShape)
            .background(colors.onSurface.copy(alpha = 0.06f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        choices.forEachIndexed { index, label ->
            val active = index == selected
            val weight by animateFloatAsState(
                targetValue = if (active) 1f else 0f,
                animationSpec = motion.settle(stiffness = 700f),
                label = "workspace_segment",
            )
            Box(
                Modifier
                    .weight(1f)
                    .clip(trackShape)
                    .background(colors.primary.copy(alpha = 0.16f * weight))
                    .clickable(enabled = enabled) { onSelect(index) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (weight > 0.5f) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) colors.onSurface else colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else .45f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

/** The vertical rhythm primitives, exported so pages line up without re-deriving numbers. */
object WorkspaceSpacing {
    val gutter = PageGutter
    val panelGap = PanelGap
    val rowGap = RowGap
    val sectionTop = 18.dp
    val bottomClearance = 24.dp
}

/**
 * A hairline between two rows.
 *
 * COUI's divider is a token with its own inset and alpha; Material's `outlineVariant` next to
 * a COUI card reads as a stray grey line, so the theme supplies its own.
 */
@Composable
fun WorkspaceDivider() {
    if (LocalThemeTokens.current.isCoui) {
        CouiDivider()
        return
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/** A text-only action, in whichever theme's button shape that theme uses. */
@Composable
fun WorkspaceTextAction(text: String, onClick: () -> Unit) {
    if (LocalThemeTokens.current.isCoui) {
        CouiTextAction(text, onClick)
        return
    }
    ExpressiveTextButton(text = text, onClick = onClick)
}

/** The "still waiting for the daemon" hairline. */
@Composable
fun WorkspaceProgress() {
    if (LocalThemeTokens.current.isCoui) {
        CouiProgress()
        return
    }
    LinearProgressIndicator(Modifier.fillMaxWidth())
}

/**
 * A chip that can be picked: a sort order, a filter, one of a few tags.
 *
 * Distinct from [WorkspaceSegments], which is one control split into N parts. A chip row is N
 * independent controls that happen to be mutually exclusive only because the caller says so.
 */
@Composable
fun WorkspaceChip(text: String, selected: Boolean, onClick: () -> Unit) {
    if (LocalThemeTokens.current.isCoui) {
        CouiSelectablePill(text, selected, onClick)
        return
    }
    FilterChip(selected = selected, onClick = onClick, label = { Text(text) })
}

/** Shared accent used by the Studio theme's rules and the Workspace theme's index labels. */
@Composable
internal fun workspaceAccent(): Color = MaterialTheme.colorScheme.primary