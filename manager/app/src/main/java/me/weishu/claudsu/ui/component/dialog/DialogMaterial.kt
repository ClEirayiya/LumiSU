package me.weishu.claudsu.ui.component.dialog

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.weishu.claudsu.data.registry.RegistryUrls
import me.weishu.claudsu.ui.component.markdown.MarkdownContent
import me.weishu.claudsu.ui.component.material.ExpressiveDialog
import me.weishu.claudsu.ui.component.material.ExpressiveLoadingIndicator
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton
import me.weishu.claudsu.ui.component.material.ExpressiveSurface

@Composable
fun LoadingDialogMaterial(
    showDialog: MutableState<Boolean>,
) {
    if (showDialog.value) {
        Dialog(
            onDismissRequest = { },
            // Keep the dialog non-dismissible
            properties = DialogProperties(
                dismissOnClickOutside = false,
                dismissOnBackPress = false,
            )
        ) {
            ExpressiveSurface(
                modifier = Modifier.size(100.dp), shape = MaterialTheme.shapes.extraLarge
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                ) {
                    ExpressiveLoadingIndicator()
                }
            }
        }
    }
}

@Composable
fun ConfirmDialogMaterial(
    visuals: ConfirmDialogVisuals,
    confirm: () -> Unit,
    dismiss: () -> Unit,
    showDialog: MutableState<Boolean>
) {
    if (showDialog.value) {
        ExpressiveDialog(
            onDismissRequest = {
                dismiss()
                showDialog.value = false
            },
            title = { Text(visuals.title) },
            text = visuals.content?.let { content ->
                {
                    when {
                        // Registry content (and any HTML, which only comes from the registry) is rendered locked down.
                    visuals.isRestricted || visuals.isHtml -> MarkdownContent(
                        content = content,
                        isMarkdown = !visuals.isHtml,
                        restrictedBaseUrl = RegistryUrls.DEFAULT_BASE_URL,
                    )
                    visuals.isMarkdown -> MarkdownContent(content = content, isMarkdown = true)
                    else -> Text(text = content)
                    }
                }
            },
            confirmButton = {
                ExpressiveTextButton(text = visuals.confirm ?: stringResource(id = android.R.string.ok), onClick = {
                        confirm()
                        showDialog.value = false
                    })
            },
            dismissButton = {
                ExpressiveTextButton(text = visuals.dismiss ?: stringResource(id = android.R.string.cancel), onClick = {
                        dismiss()
                        showDialog.value = false
                    })
            }
        )
    }
}
