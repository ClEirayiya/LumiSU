package me.weishu.claudsu.ui.workspace

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.FloatingNavigationBar
import io.github.suqi8.coui.kmp.basic.FloatingNavigationBarItem
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.SliderPreference
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import me.weishu.claudsu.ui.theme.CouiTheme

/*
 * The COUI theme's widget bindings.
 *
 * Every function here delegates to a real COUI component - nothing re-draws a row out of a
 * `Row` and a `Text`. That matters because COUI's rows do more than look a certain way:
 *
 *  * `Card` + `CardListGroup` decide each row's `CardListPosition`, which is what pads a
 *    group's outer corners and keeps its inner rows flush;
 *  * the group draws the row dividers itself, starting at each title so they clear a start
 *    icon - adding a `HorizontalDivider` on top would double them;
 *  * `PreferenceCategory` is COUI's section header, and it is deliberately not used here: it
 *    carries a settings-screen start margin, so inside a page that already has a gutter the
 *    heading ends up indented relative to its own cards. [CouiSectionLabel] draws it instead.
 *  * `FloatingNavigationBar` is the capsule, with slide-to-select and the capsule's springs.
 *
 * Signatures are taken from the 2.1.0 AAR, not from memory. The ones that matter:
 *
 * ```
 * Card(modifier, cornerRadius, contentPadding, colors, shadow, content)
 * CardListGroup(showDividers, content: CardListGroupScope.() -> Unit)
 * SwitchPreference(checked, onCheckedChange, title, modifier, titleColor, summary,
 *                  summaryColor, startAction, endActions, bottomAction, switchColors,
 *                  insideMargin, cardListPosition, holdDownState, enabled)
 * ArrowPreference(title, modifier, titleColor, summary, summaryColor, startAction,
 *                 endActions, bottomAction, insideMargin, cardListPosition, onClick,
 *                 holdDownState, enabled, selected, startBadge, endBadgeCount, endIcon)
 * SliderPreference(value, onValueChange, modifier, title, titleColor, summary, ...,
 *                  onValueChangeFinished, enabled, ..., valueRange, steps, ...)
 * FloatingNavigationBar(modifier, backgroundModifier, visible, expansionVisible,
 *                      materialEffect, showDivider, defaultWindowInsetsPadding, color,
 *                      cornerRadius, horizontalAlignment, horizontalOutSidePadding,
 *                      shadowElevation, expansion, content)
 * FloatingNavigationBarItem(selected, onClick, icon, label, modifier, enabled, largeIcon,
 *                           badge, colors)
 * ```
 */

/**
 * A group of COUI rows.
 *
 * Screens keep calling `WorkspacePanel { ... }`; this is what that call becomes when the
 * COUI theme is running.
 *
 * This deliberately does **not** go through [CardListGroup]. That group positions each item
 * for a COUI row, which brings its own `insideMargin`: handed a plain `Column` instead, the
 * item is placed at the group's origin without that margin, so the content sat flush with
 * the card's edge, its first lines were clipped by the card's shape, and the card measured
 * shorter than what it drew. A `Card` with one padded `Column` keeps the same surface,
 * corners and dark-mode alpha without inheriting a row layout that assumes a row.
 *
 * [CouiRowGroup] is still the right call for a flat list of real COUI rows.
 */
@Composable
internal fun CouiPanel(
    modifier: Modifier = Modifier,
    padded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                // COUI rows carry their own `insideMargin`; a panel made of them must not add
                // a second one, or every row sits 32 dp from the card edge.
                .then(if (padded) Modifier.padding(horizontal = WorkspaceMetrics.CardPaddingH, vertical = WorkspaceMetrics.CardPaddingV) else Modifier),
        ) {
            // A COUI `Card` does not publish a content colour, so a Material `Text` inside it
            // fell back to `Color.Black` and vanished on the dark card. Publishing COUI's own
            // primary label keeps shared components readable without every call site naming a
            // colour.
            CompositionLocalProvider(
                LocalContentColor provides COUITheme.colorScheme.labelPrimary,
            ) { content() }
        }
    }
}

/**
 * A group whose rows are enumerated, so COUI can give each one its corner treatment.
 *
 * Prefer this over [CouiPanel] for a flat list of rows, which is most panels: `CardListGroup`
 * numbers rows by declaration order and pads the first and last accordingly, while a single
 * `item` is `Full` for everything inside it.
 */
@Composable
internal fun CouiRowGroup(
    modifier: Modifier = Modifier,
    rows: List<@Composable () -> Unit>,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        CardListGroup {
            rows.forEachIndexed { index, row ->
                item(key = index) { row() }
            }
        }
    }
}

/**
 * A COUI section header, in COUI's own type.
 *
 * Drawn by hand instead of with `PreferenceCategory`: that component carries its own start
 * margin because it expects a full-bleed settings screen, and every Workspace page already
 * sits inside a 22 dp gutter. Nesting one inside the other indents the heading by ~14 dp
 * relative to the cards it belongs to, which reads as a misaligned page.
 */
@Composable
internal fun CouiSectionLabel(title: String, detail: String? = null) {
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

/** A COUI navigation row. */
@Composable
internal fun CouiArrowRow(
    title: String,
    summary: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ArrowPreference(
        title = title,
        summary = summary.ifBlank { null },
        onClick = if (enabled) onClick else null,
        enabled = enabled,
    )
}

/** A COUI switch row. */
@Composable
internal fun CouiSwitchRow(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    SwitchPreference(
        title = title,
        summary = summary.ifBlank { null },
        checked = checked,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
    )
}

/**
 * A COUI slider row.
 *
 * `SliderPreference` puts the track in the row's bottom action area, which is why the value
 * is not passed as a formatted string here: COUI draws its own readout on the track.
 */
@Composable
internal fun CouiSliderRow(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
) {
    SliderPreference(
        value = value,
        onValueChange = onValueChange,
        title = title,
        enabled = enabled,
        valueRange = range,
    )
}

/**
 * The COUI floating bottom navigation bar.
 *
 * The bar itself is the library's [FloatingNavigationBar] and [FloatingNavigationBarItem]: the
 * capsule, the item highlight and the springs behind them (`navigationItemStateMask`,
 * `BoundsSpring`) are COUI's, not ours. This function adds the one thing the library does not
 * have - a horizontal swipe that switches pages - on an outer gesture layer, so nothing inside
 * the component is replaced, re-coloured or re-drawn.
 *
 * Direction: dragging right adds a slot, dragging left subtracts one. More than half a slot, or a
 * flick faster than 400 dp/s, moves exactly one item; both ends clamp instead of wrapping.
 */
@Composable
internal fun CouiFloatingBar(
    selectedIndex: Int,
    items: List<CouiNavItem>,
    modifier: Modifier = Modifier,
    onSelected: (Int) -> Unit,
    /**
     * Passed straight to COUI. Tests set it to false because the material effect builds an AGSL
     * `RuntimeShader`, which Robolectric cannot compile; the shipping value stays true.
     */
    materialEffect: Boolean = true,
) {
    if (items.isEmpty()) return
    val density = LocalDensity.current
    var barWidthPx by remember { mutableFloatStateOf(0f) }
    var dragPx by remember { mutableFloatStateOf(0f) }
    var startedAt by remember { mutableLongStateOf(0L) }
    val dragState = rememberDraggableState { delta -> dragPx += delta }

    Box(
        modifier
            .fillMaxWidth()
            .onSizeChanged { barWidthPx = it.width.toFloat() }
            .testTag(CouiBarTag)
            .then(probe("couibar.bar"))
            .draggable(
                state = dragState,
                orientation = Orientation.Horizontal,
                onDragStarted = {
                    dragPx = 0f
                    startedAt = SystemClock.uptimeMillis()
                },
                onDragStopped = { velocity ->
                    val elapsed = (SystemClock.uptimeMillis() - startedAt).coerceAtLeast(1L)
                    val velocityDp = with(density) { (velocity / elapsed * 1000f).toDp().value }
                    val slotPx = barWidthPx / items.size
                    val steps = couiSwipeSteps(dragPx, slotPx, velocityDp)
                    if (steps != 0) onSelected((selectedIndex + steps).coerceIn(0, items.lastIndex))
                    dragPx = 0f
                },
            ),
    ) {
        FloatingNavigationBar(modifier = Modifier.fillMaxWidth(), materialEffect = materialEffect) {
            items.forEachIndexed { index, item ->
                FloatingNavigationBarItem(
                    selected = index == selectedIndex,
                    onClick = { onSelected(index) },
                    icon = item.icon,
                    label = item.label,
                    enabled = item.enabled,
                    badge = item.badge,
                )
            }
        }
    }
}

/** Test handle for the swipe layer; the render audits use `couibar.bar` as well. */
internal const val CouiBarTag = "couibar"

/**
 * How many slots a released drag moves.
 *
 * Distance: one slot per full slot width, rounded, so a drag past the half lands on the next item.
 * Speed: a drag shorter than half a slot still moves one item when it is faster than 400 dp/s -
 * that is a flick, not a nudge. Positive `dragPx` (to the right) moves forward: right → next page,
 * left → previous page, which is the direction asked for.
 */
internal fun couiSwipeSteps(dragPx: Float, slotPx: Float, velocityDp: Float): Int {
    if (slotPx <= 0f) return 0
    val byDistance = (dragPx / slotPx).roundToInt()
    if (byDistance != 0) return byDistance
    return when {
        velocityDp > 400f -> 1
        velocityDp < -400f -> -1
        else -> 0
    }
}

/** One tab of [CouiFloatingBar]: everything `FloatingNavigationBarItem` needs. */
internal data class CouiNavItem(
    val icon: ImageVector,
    val label: String,
    val enabled: Boolean = true,
    val badge: Int? = null,
)

/** Builds a [CouiNavItem] from a string resource, so call sites stay resource-based. */
@Composable
internal fun couiNavItem(
    icon: ImageVector,
    labelRes: Int,
    enabled: Boolean = true,
    badge: Int? = null,
): CouiNavItem = CouiNavItem(
    icon = icon,
    label = stringResource(labelRes),
    enabled = enabled,
    badge = badge,
)

/**
 * A COUI notice.
 *
 * COUI does not ship a banner component, so this is built from its own tokens: `Card` for
 * the surface (which gives the squircle corners and the dark-mode `card` alpha), the theme's
 * error colour for the accent, and COUI's own `bodyM` type and label colours for the text.
 * The accent is a full-height 3 dp bar rather than an icon, matching how ColorOS marks a
 * blocking condition in its own settings.
 */
@Composable
internal fun CouiNotice(
    message: String,
    error: Boolean,
    action: String?,
    onClick: (() -> Unit)?,
) {
    val colors = COUITheme.colorScheme
    val accent = if (error) colors.error else colors.primary
    // The action carries the same colour as the accent: a blue "View" inside a red banner
    // reads as a second, unrelated control. COUI's `errorTextBg` is the tinted plate the
    // ColorOS banner uses behind that action.
    val container = if (error) colors.errorTextBg.copy(alpha = 0.18f) else colors.container8
    val actionColor = if (error) colors.error else colors.labelTheme

    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(width = 3.dp, height = 26.dp)
                    .background(accent, androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
            )
            Text(
                text = message,
                modifier = Modifier.weight(1f),
                style = COUITheme.textStyles.bodyM,
                color = colors.labelPrimary,
            )
            if (action != null && onClick != null) {
                // A plain text button, matching ColorOS's inline "Settings" affordance on a
                // notice row.
                Box(
                    Modifier
                        .background(container, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                        .clickable(onClick = onClick)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = action,
                        style = COUITheme.textStyles.buttonM,
                        color = actionColor,
                    )
                }
            }
        }
    }
}
/** A COUI hairline. The group used to draw these itself; a panel needs its own. */
@Composable
internal fun CouiDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .height(1.dp)
            .background(COUITheme.colorScheme.divider)
    )
}

/** A COUI tag: a soft fill with the theme's own small type. */
@Composable
internal fun CouiPill(text: String, accent: Boolean, error: Boolean) {
    val colors = COUITheme.colorScheme
    // COUI's `containerTheme` and `labelTheme` resolve to the *same* colour (both are the
    // accent), so the obvious pair would draw blue text on a blue pill. A filled accent
    // therefore uses `primary` with `labelOnColor`, which is COUI's own "text on a coloured
    // fill" role; the tinted variants keep the subtle container plus the label ramp.
    val background = when {
        error -> colors.errorTextBg
        accent -> colors.primary
        else -> colors.container8
    }
    val foreground = when {
        error -> colors.labelOnColor
        accent -> colors.labelOnColor
        else -> colors.labelSecondary
    }
    Box(
        Modifier
            .background(background, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(text = text, style = COUITheme.textStyles.bodyXS, color = foreground)
    }
}

/**
 * A COUI chip that can be picked - the sort order, a filter, a tag the owner toggles.
 *
 * COUI's own `Chip` needs a `ChipGroup` parent to size itself, and a `ChipGroup` cannot sit in a
 * `LazyRow` that recycles items, so this draws the same shape by hand: the selected chip is the
 * filled accent, the rest are the subtle container.
 */
@Composable
internal fun CouiSelectablePill(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = COUITheme.colorScheme
    // The pill itself is 32 dp tall, which is the right look and the wrong touch target: the
    // geometry audit measured 32.0 dp against the 48 dp gate (R5). The hit area is therefore
    // the outer box, and the drawn pill stays where the eye expects it.
    Box(
        Modifier
            .heightIn(min = WorkspaceMetrics.TouchTarget)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .clip(RoundedCornerShape(CouiTheme.Corners.PILL.dp))
                .background(if (selected) colors.primary else colors.container8)
                .padding(horizontal = 14.dp, vertical = 7.dp)
        ) {
            Text(
                text = text,
                style = COUITheme.textStyles.bodyS,
                color = if (selected) colors.labelOnColor else colors.labelSecondary,
            )
        }
    }
}

/** A COUI label/value pair. */
@Composable
internal fun CouiFact(label: String, value: String, selectable: Boolean) {
    val colors = COUITheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(label, style = COUITheme.textStyles.bodyS, color = colors.labelSecondary)
        val style = COUITheme.textStyles.bodyM.copy(
            fontFamily = if (selectable) androidx.compose.ui.text.font.FontFamily.Monospace else androidx.compose.ui.text.font.FontFamily.Default,
        )
        if (selectable) {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(value, style = style, color = colors.labelPrimary)
            }
        } else {
            Text(value, style = style, color = colors.labelPrimary)
        }
    }
}

/** A COUI inline action: the theme's tinted text button, without Material chrome. */
@Composable
internal fun CouiTextAction(text: String, onClick: () -> Unit) {
    val colors = COUITheme.colorScheme
    // Same reason as `CouiSelectablePill`: the drawn chip is 34.3 dp tall, the gate wants 48,
    // so the clickable box is 48 and the paint is unchanged.
    Box(
        Modifier
            .heightIn(min = WorkspaceMetrics.TouchTarget)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .background(colors.container8, androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp)
        ) {
            Text(text, style = COUITheme.textStyles.buttonM, color = colors.labelTheme)
        }
    }
}

/**
 * The loading hairline.
 *
 * COUI's `ProgressIndicator` is a class of its own with no documented entry point in the
 * 2.1.0 AAR, so this draws the same thing from its tokens: a thin track with one tinted
 * segment sweeping across it.
 */
@Composable
internal fun CouiProgress() {
    val colors = COUITheme.colorScheme
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "coui_progress")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(
                durationMillis = 1200,
                easing = androidx.compose.animation.core.LinearEasing,
            ),
        ),
        label = "coui_progress_phase",
    )
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(3.dp)
            // The sweeping segment starts one segment-width to the left of the track and ends
            // one to the right; without this clip it paints into the page margin on the way in
            // and on the way out.
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
            .background(colors.fillThin)
    ) {
        val segment = maxWidth * 0.35f
        // Ping-pong instead of a one-way sweep: at phase = 0 a one-way sweep parks the segment
        // exactly one segment-width off the left edge, so a still frame (a Paparazzi snapshot,
        // a paused screen recording) shows an empty 3 dp track and the user sees no progress
        // at all. Bouncing keeps at least part of the segment on the track at every phase.
        val travel = if (phase < 0.5f) phase * 2f else (1f - phase) * 2f
        Box(
            Modifier
                .offset(x = (maxWidth - segment) * travel)
                .width(segment)
                .fillMaxHeight()
                .background(colors.primary, androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
        )
    }
}
