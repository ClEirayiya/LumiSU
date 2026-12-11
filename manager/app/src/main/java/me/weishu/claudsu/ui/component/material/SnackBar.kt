package me.weishu.claudsu.ui.component.material

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.coui.CouiTextButton
import me.weishu.claudsu.ui.component.coui.CouiTintedCard
import io.github.suqi8.coui.kmp.basic.Text as CouiText
import io.github.suqi8.coui.kmp.theme.COUITheme

/**
 * The one snackbar host every page uses.
 *
 * The queue itself stays Material's `SnackbarHostState`: twelve screens and a dozen render tests
 * hold one of those, and the Material and Miuix branches both drive it, so swapping the state type
 * for COUI's own same-named class would ripple through all of them for no gain. Only the drawing
 * changes - the slot the host asks us to fill is replaced with a COUI card, and the actions still
 * call [SnackbarData.performAction] / [SnackbarData.dismiss] on the Material object, which is what
 * actually drains the queue.
 */
@Composable
fun SnackBarHost(
    modifier: Modifier = Modifier,
    hostState: SnackbarHostState,
    snackBar: @Composable (SnackbarData) -> Unit = { Snackbar(it) },
) {
    val state = rememberSwipeToDismissBoxState()
    val coui = LocalUiSkin.current == UiSkin.Coui
    SwipeToDismissBox(
        state = state,
        backgroundContent = {},
        onDismiss = {
            hostState.currentSnackbarData?.dismiss()
        }
    ) {
        SnackbarHost(
            modifier = modifier,
            hostState = hostState,
            snackbar = if (coui) { data -> CouiSnackbar(data) } else snackBar,
        )
    }
    LaunchedEffect(hostState.currentSnackbarData) {
        if (hostState.currentSnackbarData == null) return@LaunchedEffect
        state.snapTo(SwipeToDismissBoxValue.Settled)
    }
}

/**
 * COUI draws its snackbar as a floating card rather than a full-width bar: a pill of label text
 * with the action on the right, capped so it never spans a tablet. Everything it needs is on the
 * Material [SnackbarData] it is handed, so it does not depend on COUI's own queue at all.
 */
@Composable
private fun CouiSnackbar(data: SnackbarData) {
    val scheme = COUITheme.colorScheme
    val scope = rememberCoroutineScope()
    CouiTintedCard(
        containerColor = scheme.card,
        contentColor = scheme.labelPrimary,
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .widthIn(max = 520.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CouiText(
                text = data.visuals.message,
                style = COUITheme.textStyles.bodyM,
                color = scheme.labelPrimary,
                modifier = Modifier.weight(1f),
            )
            data.visuals.actionLabel?.let { label ->
                CouiTextButton(
                    text = label,
                    onClick = { scope.launch { data.performAction() } },
                )
            }
        }
    }
}
