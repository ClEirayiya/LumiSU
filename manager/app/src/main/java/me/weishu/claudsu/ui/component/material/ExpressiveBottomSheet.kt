package me.weishu.claudsu.ui.component.material

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.window.WindowBottomSheet
import kotlinx.coroutines.launch
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin

/**
 * A bottom sheet in whichever widget set the skin asks for.
 *
 * The callers own their content and get told once the sheet has left the screen, in both skins.
 * Material animates out through its own sheet state; COUI's sheet is a window, so it is kept
 * composed until the exit animation reports back.
 *
 * Two differences are absorbed here. COUI's sheet is a real window instead of an overlay in the
 * page's popup host, so it needs an explicit [show] flag. And it colours the card itself, so the
 * palette is read in this composition - inside the window COUI's theme accessor falls back to its
 * light default, which would paint a white sheet over a dark page.
 *
 * A caller-supplied [dragHandle] is drawn above the content in the COUI skin rather than forwarded:
 * COUI only takes a flag for its own handle, and the handle is a probed node that the geometry
 * audit measures, so it has to stay in the content tree.
 */
@Composable
fun ExpressiveBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    dragHandle: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        val scheme = COUITheme.colorScheme
        var show by remember { mutableStateOf(true) }
        WindowBottomSheet(
            show = show,
            modifier = modifier,
            backgroundColor = scheme.card,
            dragHandleColor = scheme.dragHandle,
            showDragHandle = false,
            cornerRadius = 26.dp,
            onDismissRequest = { show = false },
            onDismissFinished = { onDismissRequest() },
            content = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    dragHandle?.invoke()
                    content()
                }
            },
        )
        return
    }
    val sheetState = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    ModalBottomSheet(
        onDismissRequest = {
            scope.launch { sheetState.hide() }.invokeOnCompletion {
                if (!sheetState.isVisible) onDismissRequest()
            }
        },
        modifier = modifier,
        sheetState = sheetState,
        containerColor = containerColor,
        dragHandle = dragHandle,
        content = content,
    )
}
