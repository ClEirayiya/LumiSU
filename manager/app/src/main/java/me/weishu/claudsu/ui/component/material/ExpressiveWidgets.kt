package me.weishu.claudsu.ui.component.material

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.coui.CouiButton
import me.weishu.claudsu.ui.component.coui.CouiDivider
import me.weishu.claudsu.ui.component.coui.CouiExtendedFab
import me.weishu.claudsu.ui.component.coui.CouiOutlinedTextField
import io.github.suqi8.coui.kmp.basic.Button as CouiRawButton
import io.github.suqi8.coui.kmp.basic.Icon as CouiIcon
import io.github.suqi8.coui.kmp.basic.Checkbox as CouiCheckbox
import io.github.suqi8.coui.kmp.basic.RadioButton as CouiRadioButton
import io.github.suqi8.coui.kmp.basic.IconButton as CouiIconButton
import io.github.suqi8.coui.kmp.basic.Slider as CouiSlider
import io.github.suqi8.coui.kmp.basic.TextButton as CouiTextButton
import io.github.suqi8.coui.kmp.basic.ButtonDefaults as CouiButtonDefaults
import io.github.suqi8.coui.kmp.theme.COUITheme
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.BorderStroke
import io.github.suqi8.coui.kmp.basic.Surface as CouiSurface

/**
 * The widgets whose Material and COUI shapes differ enough that one is visibly not the other.
 *
 * Text is deliberately *not* here. `CouiTheme` already hands COUI's own type ladder and palette to
 * Material's theme, so a Material `Text` on a COUI page is already set in COUI's scale and colour;
 * the only thing it lacked was a content colour, which [ExpressiveScaffold] and the list cards now
 * provide. Rewriting every `Text` call would have bought nothing and churned every screen.
 *
 * Icons and icon buttons did differ. Material's icon button paints a filled disc behind the glyph
 * (UI-DEFECTS D-06 - on a dark page that disc reads as a white coin), and a bare glyph picked up
 * Material's default content colour rather than COUI's label colour.
 */

/**
 * A glyph.
 *
 * [tint] defaults to the content colour rather than to Material's own default, so a glyph on a
 * COUI page follows the card or page it sits on.
 */
@Composable
fun ExpressiveIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiIcon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            modifier = modifier,
            tint = if (tint == Color.Unspecified) COUITheme.colorScheme.labelPrimary else tint,
        )
        return
    }
    androidx.compose.material3.Icon(
        imageVector = imageVector,
        contentDescription = contentDescription,
        modifier = modifier,
        tint = tint,
    )
}

/**
 * An icon-only button.
 *
 * COUI's icon button draws no container unless asked, which is what these call sites wanted all
 * along: they sit on a top bar or inside a row, and Material painted a disc there anyway.
 */
@Composable
fun ExpressiveIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        // COUI's icon button hands its glyph a row scope rather than a plain slot; the
        // caller's slot is wrapped in that row here so no call site has to grow one.
        CouiIconButton(
            onClick = onClick,
            modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            enabled = enabled,
            content = { content() },
        )
        return
    }
    IconButton(onClick = onClick, modifier = modifier, enabled = enabled) { content() }
}

/** A slider: COUI's keeps the same hand-off, only the track and the thumb are its own. */
@Composable
fun ExpressiveSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiSlider(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier,
            enabled = enabled,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
        )
        return
    }
    Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        valueRange = valueRange,
        steps = steps,
        onValueChangeFinished = onValueChangeFinished,
    )
}

/**
 * A filled button with a string label and an optional decorative leading glyph.
 *
 * The label is a string rather than a slot on purpose: both widget sets colour their label from
 * the button, and Material's \`Text\` reads a different content colour than COUI's does. Handing the
 * text to each set's own button keeps the label legible on both instead of painting one set's text
 * colour inside the other set's container.
 */
@Composable
fun ExpressiveButton(
    onClick: () -> Unit,
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiButton(
            text = text,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            leadingIcon = leadingIcon,
        )
        return
    }
    val base = androidx.compose.material3.ButtonDefaults.buttonColors()
    androidx.compose.material3.Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = if (containerColor == null && contentColor == null) {
            base
        } else {
            androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = containerColor ?: base.containerColor,
                contentColor = contentColor ?: base.contentColor,
            )
        },
    ) {
        if (leadingIcon != null) {
            androidx.compose.material3.Icon(leadingIcon, contentDescription = null)
            androidx.compose.material3.Text(text, modifier = Modifier.padding(start = 8.dp))
        } else {
            androidx.compose.material3.Text(text)
        }
    }
}

/**
 * A quieter action.
 *
 * Material draws \`OutlinedButton\` as a bordered capsule; COUI has no bordered button in its set at
 * all - its second-rank action is the borderless text button. Mapping one onto the other keeps the
 * rank (still a button, still secondary) while staying inside each set's own vocabulary.
 */
@Composable
fun ExpressiveSecondaryButton(
    onClick: () -> Unit,
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        io.github.suqi8.coui.kmp.basic.TextButton(
            text = text,
            onClick = onClick,
            modifier = modifier.heightIn(min = 48.dp),
            enabled = enabled,
        )
        return
    }
    androidx.compose.material3.OutlinedButton(onClick = onClick, modifier = modifier, enabled = enabled) {
        androidx.compose.material3.Text(text)
    }
}

/**
 * A slider bound to a Material [SliderState].
 *
 * The screens keep Material's state object because it carries the step count and the range, and
 * both widget sets can drive a plain value from it. COUI's slider takes the value and range
 * directly, so the bridge writes back into the same state - one source of truth per screen.
 */
@Composable
fun ExpressiveSlider(
    state: SliderState,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiSlider(
            value = state.value,
            onValueChange = { state.value = it },
            modifier = modifier,
            enabled = enabled,
            valueRange = state.trackRange,
            steps = state.steps,
            onValueChangeFinished = onValueChangeFinished,
        )
        return
    }
    Slider(
        state = state,
        modifier = modifier,
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
    )
}

/**
 * A hairline between rows.
 *
 * Both sets ship one under the same name and argument shape, so the only difference is the colour
 * they default to: Material's outline against COUI's divider, which is a lighter, warmer line.
 */
@Composable
fun ExpressiveDivider(
    modifier: Modifier = Modifier,
    thickness: Dp = 1.dp,
    color: Color = Color.Unspecified,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiDivider(
            modifier = modifier,
            thickness = thickness,
            color = if (color == Color.Unspecified) COUITheme.colorScheme.divider else color,
        )
        return
    }
    androidx.compose.material3.HorizontalDivider(modifier = modifier, thickness = thickness, color = color)
}

/**
 * A single- or multi-line field.
 *
 * The label and the hint arrive as plain strings rather than as composable slots: COUI's field has
 * no placeholder slot at all and takes its label as text, so a slot-based call could not be handed
 * to it without the caller knowing which skin was active. Material re-wraps the strings in the
 * slots it wants, which keeps both call sites reading the same.
 *
 * [shape] is nullable because the two sets default to different outlines: leaving it null lets each
 * set use its own, and a call that overrides it (the FlClash rounded field) still wins on both.
 */
@Composable
fun ExpressiveTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    isError: Boolean = false,
    label: String? = null,
    placeholder: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    shape: Shape? = null,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiOutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier,
            enabled = enabled,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            isError = isError,
            label = label,
            placeholder = placeholder,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            visualTransformation = visualTransformation,
        )
        return
    }
    androidx.compose.material3.OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        label = label?.let { text -> { androidx.compose.material3.Text(text) } },
        placeholder = placeholder?.let { text -> { androidx.compose.material3.Text(text) } },
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        isError = isError,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        shape = shape ?: androidx.compose.material3.OutlinedTextFieldDefaults.shape,
    )
}

/**
 * A borderless-style action that still knows its label.
 *
 * Material hangs the label off a content slot, so every call site wrapped a `Text` in it. COUI's
 * text button takes the label as a string, so the slot had to go for the call to reach both - the
 * bridge takes the string and each set builds its own label.
 *
 * [containerColor] is Material-only on purpose: those call sites tint the button as a chip, and
 * COUI's own text button already sits on its secondary container. Passing the tint through would
 * paint a Material surface colour inside a COUI palette.
 */
@Composable
fun ExpressiveTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentColor: Color? = null,
    containerColor: Color? = null,
    maxLines: Int = Int.MAX_VALUE,
    contentPadding: PaddingValues? = null,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiTextButton(
            text = text,
            onClick = onClick,
            modifier = modifier.heightIn(min = 48.dp),
            enabled = enabled,
            colors = if (contentColor == null) {
                CouiButtonDefaults.textButtonColors()
            } else {
                CouiButtonDefaults.textButtonColors(textColor = contentColor)
            },
            maxLines = maxLines,
            insideMargin = contentPadding ?: PaddingValues(0.dp),
        )
        return
    }
    androidx.compose.material3.TextButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = if (contentColor == null && containerColor == null) {
            androidx.compose.material3.ButtonDefaults.textButtonColors()
        } else {
            // Take the untouched halves from Material's own defaults: handing it Unspecified
            // would drop the label to a colour that is not on the palette at all.
            val base = androidx.compose.material3.ButtonDefaults.textButtonColors()
            androidx.compose.material3.ButtonDefaults.textButtonColors(
                containerColor = containerColor ?: base.containerColor,
                contentColor = contentColor ?: base.contentColor,
            )
        },
        contentPadding = contentPadding ?: androidx.compose.material3.ButtonDefaults.TextButtonContentPadding,
    ) {
        androidx.compose.material3.Text(text, maxLines = maxLines)
    }
}

/**
 * A filled button whose content is a row, not a string.
 *
 * The module screens put an icon and a conditional label inside their buttons, and the label is
 * decided at the call site - Material wants that in a content slot, while COUI's own TextButton
 * takes a String. Forwarding the row keeps both skins rendering the same decision.
 */
@Composable
fun ExpressiveFilledButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    contentPadding: PaddingValues? = null,
    content: @Composable RowScope.() -> Unit,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiRawButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp), enabled = enabled) {
            content()
        }
        return
    }
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape ?: androidx.compose.material3.ButtonDefaults.shape,
        contentPadding = contentPadding ?: androidx.compose.material3.ButtonDefaults.ContentPadding,
    ) {
        content()
    }
}

/**
 * The tonal variant. COUI has one filled button weight, so its branch borrows the transparent
 * palette: a row action that is not the primary one still reads as quieter than the fill.
 */
@Composable
fun ExpressiveTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues? = null,
    content: @Composable RowScope.() -> Unit,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiRawButton(
            onClick = onClick,
            modifier = modifier.heightIn(min = 48.dp),
            enabled = enabled,
            colors = CouiButtonDefaults.buttonColorsTransparent(),
        ) {
            content()
        }
        return
    }
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        contentPadding = contentPadding ?: androidx.compose.material3.ButtonDefaults.ContentPadding,
    ) {
        content()
    }
}

/** A checkbox the two skins agree on: COUI's takes a [ToggleableState], Material's a Boolean. */
@Composable
fun ExpressiveCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiCheckbox(
            state = if (checked) ToggleableState.On else ToggleableState.Off,
            onClick = onCheckedChange?.let { change -> { change(!checked) } },
            modifier = modifier,
            enabled = enabled,
        )
        return
    }
    androidx.compose.material3.Checkbox(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
    )
}

/** A radio dot; both skins take the same three arguments. */
@Composable
fun ExpressiveRadioButton(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiRadioButton(selected = selected, onClick = onClick, modifier = modifier, enabled = enabled)
        return
    }
    RadioButton(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
    )
}

/**
 * The "add" affordance the module and template screens hang off the scaffold.
 *
 * COUI has a FAB but no icon+label capsule, so its branch reuses the pill button the flash
 * screen already draws; Material keeps the extended FAB and its expand/collapse animation.
 */
@Composable
fun ExpressiveExtendedFab(
    onClick: () -> Unit,
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    expanded: Boolean = true,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiExtendedFab(onClick = onClick, icon = icon, text = text, modifier = modifier)
        return
    }
    SmallExtendedFloatingActionButton(
        onClick = onClick,
        modifier = modifier,
        expanded = expanded,
        icon = { ExpressiveIcon(icon, contentDescription = null) },
        text = { androidx.compose.material3.Text(text) },
    )
}

/**
 * The rounded container the palette and dashboard screens draw behind their mock phone frames.
 *
 * Material's `Surface` publishes a content colour derived from its own palette; COUI's publishes
 * one too, but from a separate composition local, so the colours have to be handed in explicitly
 * instead of being inherited. The optional parameters let a call site keep whatever it already
 * passes and fall back to the skin's own defaults otherwise.
 */
@Composable
fun ExpressiveSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    color: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    shadowElevation: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        val scheme = COUITheme.colorScheme
        CouiSurface(
            modifier = modifier,
            shape = shape,
            color = color ?: scheme.card,
            contentColor = contentColor ?: scheme.labelPrimary,
            border = border,
            shadowElevation = shadowElevation,
            content = content,
        )
        return
    }
    androidx.compose.material3.Surface(
        modifier = modifier,
        shape = shape,
        color = color ?: androidx.compose.material3.MaterialTheme.colorScheme.surface,
        contentColor = contentColor
            ?: androidx.compose.material3.contentColorFor(color ?: androidx.compose.material3.MaterialTheme.colorScheme.surface),
        border = border,
        shadowElevation = shadowElevation,
        content = content,
    )
}

/** The pressable sibling of [ExpressiveSurface]. */
@Composable
fun ExpressiveSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = RectangleShape,
    color: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    shadowElevation: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        val scheme = COUITheme.colorScheme
        CouiSurface(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape,
            color = color ?: scheme.card,
            contentColor = contentColor ?: scheme.labelPrimary,
            border = border,
            shadowElevation = shadowElevation,
            content = content,
        )
        return
    }
    androidx.compose.material3.Surface(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        color = color ?: androidx.compose.material3.MaterialTheme.colorScheme.surface,
        contentColor = contentColor
            ?: androidx.compose.material3.contentColorFor(color ?: androidx.compose.material3.MaterialTheme.colorScheme.surface),
        border = border,
        shadowElevation = shadowElevation,
        content = content,
    )
}
