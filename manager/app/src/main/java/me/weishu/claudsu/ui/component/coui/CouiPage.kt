package me.weishu.claudsu.ui.component.coui

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.ScrollBehavior
import io.github.suqi8.coui.kmp.basic.SmallTopAppBar
import io.github.suqi8.coui.kmp.basic.TopAppBar
import io.github.suqi8.coui.kmp.theme.COUITheme

/**
 * The COUI title bars.
 *
 * Two shapes only: [CouiTopBar] for a page that scrolls a long way (COUI's bar collapses its
 * large title into a small one), and [CouiSmallTopBar] for a page whose title is a label rather
 * than a hero. Both take the title as a **String** - COUI lays it out itself so it can animate
 * that transition, so there is no title slot to fill.
 *
 * [CouiBackButton] exists because the Material back button paints itself with
 * `surfaceContainerHighest`, which COUI maps to a flat card fill: a white disc on a white bar.
 * COUI's own IconButton has no container and inherits the bar's tint.
 */
@Composable
fun CouiBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = contentDescription,
        )
    }
}

@Composable
fun CouiTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    navigationIcon: (@Composable () -> Unit)? = null,
    containerColor: Color = COUITheme.colorScheme.backgroundWithCard,
    scrollBehavior: ScrollBehavior? = null,
) {
    TopAppBar(
        title = title,
        modifier = modifier,
        color = containerColor,
        subtitle = subtitle ?: "",
        navigationIcon = { if (navigationIcon != null) navigationIcon() else if (onBack != null) CouiBackButton(onBack) },
        actions = actions,
        scrollBehavior = scrollBehavior,
    )
}

@Composable
fun CouiSmallTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    navigationIcon: (@Composable () -> Unit)? = null,
    containerColor: Color = COUITheme.colorScheme.backgroundWithCard,
    scrollBehavior: ScrollBehavior? = null,
) {
    SmallTopAppBar(
        title = title,
        modifier = modifier,
        color = containerColor,
        subtitle = subtitle ?: "",
        navigationIcon = { if (navigationIcon != null) navigationIcon() else if (onBack != null) CouiBackButton(onBack) },
        actions = actions,
        scrollBehavior = scrollBehavior,
    )
}
