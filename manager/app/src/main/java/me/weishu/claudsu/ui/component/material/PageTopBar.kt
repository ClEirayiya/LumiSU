package me.weishu.claudsu.ui.component.material

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.coui.CouiSmallTopBar
import me.weishu.claudsu.ui.component.coui.CouiTopBar

/**
 * One title bar for every page, drawn by the widget set that is actually running.
 *
 * The Material side is the existing `TopAppBar` with the app's own colours, so a Material or
 * Miuix build sees exactly what it saw before. The COUI side is COUI's own bar, which needs the
 * title as a plain String: it lays the title out itself so it can animate the large-title
 * collapse, so there is no title slot to fill.
 *
 * A page that needs the compact shape passes [small]; COUI then keeps the title on one line and
 * drops the large-title behaviour, which is what a page with a search field directly underneath
 * expects. A page whose Material bar is the expansive large-title variant passes [large] so the
 * Material branch keeps that look instead of silently flattening to the plain bar.
 */
@Composable
fun PageTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    scrollBehavior: PageScrollBehavior? = null,
    containerColor: Color? = null,
    windowInsets: WindowInsets? = null,
    small: Boolean = false,
    large: Boolean = false,
) {
    DisposableEffect(scrollBehavior) {
        scrollBehavior?.attachBar()
        onDispose { scrollBehavior?.detachBar() }
    }
    if (LocalUiSkin.current == UiSkin.Coui) {
        val barColor = containerColor ?: MaterialTheme.colorScheme.surfaceContainer
        if (small) {
            CouiSmallTopBar(
                title = title,
                modifier = modifier,
                subtitle = subtitle,
                onBack = onBack,
                navigationIcon = navigationIcon,
                actions = actions,
                containerColor = barColor,
                scrollBehavior = scrollBehavior?.coui,
            )
        } else {
            CouiTopBar(
                title = title,
                modifier = modifier,
                subtitle = subtitle,
                onBack = onBack,
                navigationIcon = navigationIcon,
                actions = actions,
                containerColor = barColor,
                scrollBehavior = scrollBehavior?.coui,
            )
        }
        return
    }
    val navSlot: @Composable () -> Unit = { if (navigationIcon != null) navigationIcon() else if (onBack != null) TopBarBackButton(onBack) }
    val titleSlot: @Composable () -> Unit = {
        if (subtitle == null) {
            Text(title)
        } else {
            Column {
                Text(title)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    val barColors = expressiveTopAppBarColors(containerColor = containerColor ?: MaterialTheme.colorScheme.surfaceContainer)
    val barInsets = windowInsets ?: TopAppBarDefaults.windowInsets
    if (large) {
        LargeFlexibleTopAppBar(
            title = titleSlot,
            modifier = modifier,
            navigationIcon = navSlot,
            actions = actions,
            colors = barColors,
            scrollBehavior = scrollBehavior?.material,
            windowInsets = barInsets,
        )
        return
    }
    TopAppBar(
        title = titleSlot,
        modifier = modifier,
        navigationIcon = navSlot,
        actions = actions,
        colors = barColors,
        scrollBehavior = scrollBehavior?.material,
        windowInsets = barInsets,
    )
}
