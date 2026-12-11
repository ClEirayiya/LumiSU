package me.weishu.claudsu.ui.component.material

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FabPosition
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import io.github.suqi8.coui.kmp.basic.Scaffold as CouiScaffold
import io.github.suqi8.coui.kmp.theme.COUITheme

/**
 * The page shell.
 *
 * On Material it is exactly the Material `Scaffold` it always was - every argument is forwarded
 * untouched. On COUI it becomes COUI's own `Scaffold` for one reason that is not cosmetic: the
 * COUI scaffold owns the `popupHost` that every COUI `Overlay*` component renders into. Without
 * it those components silently draw nothing, so a COUI page cannot simply borrow Material's
 * shell and paint COUI widgets inside.
 *
 * The floating action button keeps its placement by being laid over the content instead of
 * being handed to COUI's scaffold: COUI models the position as its own value class, and the
 * four pages that use one all want it in the bottom-end corner anyway.
 *
 * One more thing the COUI branch has to replace by hand: Material's `Scaffold` publishes
 * `LocalContentColor`, and `MaterialTheme` alone does not - its default is black. COUI's
 * scaffold publishes COUI's own content colour, which Material's `Text` and `Icon` never read.
 * Without the provider below every Material text left on a COUI page would paint black on a dark
 * background. Pages are converted widget by widget, so the leftovers still have to be readable.
 */
@Composable
fun ExpressiveScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    floatingActionButtonPosition: FabPosition = FabPosition.End,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor: Color = contentColorFor(containerColor),
    contentWindowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
    content: @Composable (PaddingValues) -> Unit,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiScaffold(
            modifier = modifier,
            topBar = topBar,
            bottomBar = bottomBar,
            snackbarHost = snackbarHost,
            containerColor = containerColor,
            contentWindowInsets = contentWindowInsets,
        ) { innerPadding ->
            // `contentColorFor` answers [Color.Unspecified] for the transparent container some pages
            // ask for, and an unspecified content colour paints black. COUI always knows its label
            // colour, so fall back to it rather than to Material's default.
            val couiContentColor =
                if (contentColor == Color.Unspecified) COUITheme.colorScheme.labelPrimary else contentColor
            CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides couiContentColor) {
                Box(Modifier.fillMaxSize()) {
                    content(innerPadding)
                    Box(Modifier.align(Alignment.BottomEnd).padding(16.dp)) { floatingActionButton() }
                }
            }
        }
        return
    }
    Scaffold(
        modifier = modifier,
        topBar = topBar,
        bottomBar = bottomBar,
        snackbarHost = snackbarHost,
        floatingActionButton = floatingActionButton,
        floatingActionButtonPosition = floatingActionButtonPosition,
        containerColor = containerColor,
        contentColor = contentColor,
        contentWindowInsets = contentWindowInsets,
        content = content,
    )
}

@Composable
fun expressiveTopAppBarColors(
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    scrolledContainerColor: Color = containerColor,
): TopAppBarColors = TopAppBarDefaults.topAppBarColors(
    containerColor = containerColor,
    scrolledContainerColor = scrolledContainerColor,
)
