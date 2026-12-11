package me.weishu.claudsu.ui.component.coui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardDefaults
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.HorizontalDivider
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.LinearProgressIndicator
import io.github.suqi8.coui.kmp.basic.PullToRefresh
import io.github.suqi8.coui.kmp.basic.rememberPullToRefreshState
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextButton
import io.github.suqi8.coui.kmp.basic.TextField
import io.github.suqi8.coui.kmp.theme.COUITheme

/**
 * The hand-written bridges between COUI and the handful of Material widgets this app uses
 * in page bodies.
 *
 * They exist because COUI's own signatures are narrower than Material's in the places we
 * depend on: TextButton takes a plain string instead of a content slot, TextField has no
 * placeholder of its own, and a card that is not inside COUITheme's own scaffold has to be
 * given its colours explicitly. Wrapping here keeps those asymmetries out of the screens.
 *
 * Every button here also carries a 48 dp minimum: COUI draws its buttons 44 dp tall and its icon
 * buttons 40 dp square, which is below the 48 dp touch target an Android control has to offer.
 * The floor is applied on the layout node, so the glyph and the label stay the same size.
 */

@Composable
fun CouiDivider(
    modifier: Modifier = Modifier,
    thickness: Dp = 1.dp,
    color: Color = COUITheme.colorScheme.divider,
) {
    HorizontalDivider(modifier = modifier, thickness = thickness, color = color)
}

/** A filled button with a string label and an optional decorative leading glyph. */
@Composable
fun CouiButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
) {
    Button(onClick = onClick, modifier = modifier.heightIn(min = 48.dp), enabled = enabled) {
        if (leadingIcon == null) {
            Text(text)
        } else {
            Icon(imageVector = leadingIcon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text)
        }
    }
}

/**
 * COUI's icon button has no container colour argument, which is exactly what a bare toolbar
 * action wants: the icon sits on the bar, not on a disc. Material's default disc was the reason
 * the sulog toolbar looked like a white circle on a dark page (UI-DEFECTS D-06).
 */
@Composable
fun CouiIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = COUITheme.colorScheme.labelPrimary,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        enabled = enabled,
    ) {
        Icon(imageVector = icon, contentDescription = contentDescription, tint = tint)
    }
}

/** COUI's text button takes the label directly; there is no content slot to hang icons on. */
@Composable
fun CouiTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    TextButton(text = text, onClick = onClick, modifier = modifier.heightIn(min = 48.dp), enabled = enabled)
}

/**
 * COUI has no placeholder slot. A field with no floating label borrows the placeholder text
 * as its label so the hint still appears before typing; a field that has one keeps it.
 */
@Composable
fun CouiOutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    isError: Boolean = false,
    label: String? = null,
    placeholder: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    // COUI's label is not nullable: an empty one means "no label at all". A field that only
    // carried a Material placeholder keeps that text, promoted to the label and drawn in place.
    val labelText = label ?: placeholder ?: ""
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = labelText,
        useLabelAsPlaceholder = label == null,
        enabled = enabled,
        isError = isError,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        visualTransformation = visualTransformation,
    )
}

/** A card whose colours are passed in, for use outside COUITheme's scaffold (dialogs). */
@Composable
fun CouiTintedCard(
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 26.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = cornerRadius,
        colors = CardDefaults.defaultColors(
            color = containerColor,
            contentColor = contentColor,
        ),
        content = content,
    )
}

/** The indeterminate hairline the workspace pages use while the daemon answers. */
@Composable
fun CouiLinearProgress(modifier: Modifier = Modifier) {
    LinearProgressIndicator(modifier = modifier.fillMaxWidth())
}

@Composable
fun CouiLoadingIndicator(modifier: Modifier = Modifier) {
    CircularProgressIndicator(modifier = modifier)
}

/** COUI's determinate ring; a null fraction would be the indefinite one. */
@Composable
fun CouiProgressIndicator(progress: Float, modifier: Modifier = Modifier) {
    CircularProgressIndicator(modifier = modifier, progress = progress)
}

/**
 * COUI's pull-to-refresh: it owns the nested scroll and the header, so unlike Material's box it
 * has no indicator slot and no alignment to hand it. The content is a plain slot, not a box scope.
 */
@Composable
fun CouiPullToRefresh(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val pullState = rememberPullToRefreshState()
    PullToRefresh(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        pullToRefreshState = pullState,
        content = { content() },
    )
}

/**
 * COUI has no extended floating action button. Its buttons already round to a capsule once the
 * corner radius passes the button height, so a pill-shaped button with an icon and a label is
 * the same control, drawn with the same colours and the same press animation.
 */
@Composable
fun CouiExtendedFab(
    onClick: () -> Unit,
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        cornerRadius = 100.dp,
        minHeight = 48.dp,
    ) {
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text)
    }
}

/** Padding used by the list cards this app draws by hand. */
internal val CouiCardInsets = PaddingValues(16.dp)
