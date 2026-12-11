package me.weishu.claudsu.ui.component.uninstalldialog

import androidx.compose.runtime.Composable
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode

@Composable
fun UninstallDialog(
    show: Boolean,
    onDismissRequest: () -> Unit
) {
    when (LocalUiMode.current) {
        UiMode.Miuix -> UninstallDialogMiuix(show, onDismissRequest)
        UiMode.Material -> UninstallDialogMaterial(show, onDismissRequest)
    }
}
