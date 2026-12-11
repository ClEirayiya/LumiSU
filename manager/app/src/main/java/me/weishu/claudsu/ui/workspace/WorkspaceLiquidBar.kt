package me.weishu.claudsu.ui.workspace

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.weishu.claudsu.ui.component.FloatingBottomBar
import me.weishu.claudsu.ui.component.FloatingBottomBarItem
import me.weishu.claudsu.ui.theme.isInDarkTheme
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.BadgedBox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.shader.isRenderEffectSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * The shell's liquid-glass navigation bar.
 *
 * [FloatingBottomBar] is a miuix component: it reads `MiuixTheme.colorScheme` and the miuix
 * `LocalContentColor`, and `LocalColors` defaults to all-zero outside a `MiuixTheme` — an
 * unthemed bar would render black-on-black. The shell itself is a Material 3 tree, so the
 * bar brings its own miuix scope built from the live Material palette. Only the handful of
 * roles the bar actually paints (`primary`, `onSurface`, `surfaceContainer`, the container
 * tones behind the badges) need mapping; the rest inherit from the miuix base scheme.
 *
 * The bar is always glass: `drawBackdrop` blurs and lenses whatever [backdrop] captured,
 * which is the whole point of the request. `isRenderEffectSupported()` is true from API 31
 * and the app's minSdk is 31, so the fallback pill path only matters for the record. The
 * AGSL lens inside the backdrop needs API 33 and degrades on its own.
 */
@Composable
internal fun WorkspaceLiquidBar(
    selectedIndex: Int,
    ready: Boolean,
    badges: Map<Int, Int>,
    tabWidth: Dp,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    onSelected: (Int) -> Unit,
) {
    val material = MaterialTheme.colorScheme
    val dark = isInDarkTheme()
    val colors = remember(material, dark) {
        val base = if (dark) darkColorScheme() else lightColorScheme()
        base.copy(
            primary = material.primary,
            onPrimary = material.onPrimary,
            primaryContainer = material.primaryContainer,
            onPrimaryContainer = material.onPrimaryContainer,
            surface = material.background,
            onSurface = material.onSurface,
            // The pill body is painted at 40% alpha over the blurred backdrop; a lifted
            // container tone keeps it readable on both light and dark wallpapers.
            surfaceContainer = material.surfaceContainerHigh,
            surfaceContainerHigh = material.surfaceContainerHighest,
            outline = material.outline,
            dividerLine = material.outlineVariant,
            error = material.error,
            onError = material.onError,
        )
    }
    MiuixTheme(colors = colors) {
        FloatingBottomBar(
            // The bar floats over the page instead of owning a row, so a tap that lands on
            // the pill but misses a tab would otherwise fall through to the list scrolling
            // underneath and select an item. Swallow it, exactly like BottomBarMiuix does.
            modifier = modifier.pointerInput(Unit) { detectTapGestures { } },
            selectedIndex = selectedIndex,
            onSelected = onSelected,
            backdrop = backdrop,
            tabsCount = WorkspaceDestination.entries.size,
            isBlurEnabled = isRenderEffectSupported(),
        ) { activateTab ->
            WorkspaceDestination.entries.forEachIndexed { index, destination ->
                val enabled = workspaceTabEnabled(destination, ready)
                val count = badges[index] ?: 0
                FloatingBottomBarItem(
                    selected = selectedIndex == index,
                    onClick = { if (enabled) activateTab(index) },
                    // Equal fixed widths make the pill's intrinsic width predictable: the bar
                    // wraps its content, so tab widths are the only lever on total width.
                    modifier = Modifier
                        .width(tabWidth)
                        .alpha(if (enabled) 1f else 0.38f),
                ) {
                    val icon: @Composable () -> Unit = {
                        Icon(
                            imageVector = WorkspaceTabIcons[index],
                            contentDescription = stringResource(destination.label),
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    if (count > 0) {
                        BadgedBox(
                            badge = {
                                Badge(
                                    containerColor = MiuixTheme.colorScheme.primaryContainer,
                                    contentColor = MiuixTheme.colorScheme.onPrimaryContainer,
                                ) {
                                    Text(if (count > 99) "99+" else count.toString())
                                }
                            },
                        ) { icon() }
                    } else {
                        icon()
                    }
                    Text(
                        text = stringResource(destination.label),
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Visible,
                    )
                }
            }
        }
    }
}