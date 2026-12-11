package me.weishu.claudsu.ui.component.material

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.coui.CouiPullToRefresh

/**
 * Pull-to-refresh, drawn by whichever widget set is running.
 *
 * The Material branch is the existing box, indicator slot and all, so a Material or Miuix build
 * keeps its own spinner and its own alignment. COUI's version owns the whole gesture - it wires
 * the nested scroll itself and draws its own header - so it takes no indicator slot and the
 * caller's one is simply unused there. The content stays box-scoped on both sides so a page can
 * still align something over the list.
 */
@Composable
fun ExpressivePullToRefresh(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    state: PullToRefreshState,
    indicator: @Composable BoxScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiPullToRefresh(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = modifier,
        ) {
            Box(Modifier.fillMaxSize()) { content() }
        }
        return
    }
    PullToRefreshBox(
        modifier = modifier,
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = state,
        indicator = indicator,
        content = content,
    )
}
