package me.weishu.claudsu.ui.webui

import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import me.weishu.claudsu.ui.component.material.ExpressiveDialog
import me.weishu.claudsu.ui.component.material.ExpressiveTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton

@Composable
fun HandleWebUIEventMaterial(
    webUIState: WebUIState,
    fileLauncher: ActivityResultLauncher<Intent>
) {
    when (val event = webUIState.uiEvent) {
        is WebUIEvent.ShowAlert -> {
            val showDialog = remember(event) { mutableStateOf(true) }
            if (showDialog.value) {
                ExpressiveDialog(
                    onDismissRequest = {
                        webUIState.onAlertResult()
                        showDialog.value = false
                    },
                    confirmButton = {
                        ExpressiveTextButton(text = stringResource(R.string.confirm), onClick = {
                                webUIState.onAlertResult()
                                showDialog.value = false
                            })
                    },
                    text = {
                        Text(event.message)
                    }
                )
            }
        }

        is WebUIEvent.ShowConfirm -> {
            val showDialog = remember(event) { mutableStateOf(true) }
            if (showDialog.value) {
                ExpressiveDialog(
                    onDismissRequest = {
                        webUIState.onConfirmResult(false)
                        showDialog.value = false
                    },
                    confirmButton = {
                        ExpressiveTextButton(text = stringResource(R.string.confirm), onClick = {
                                webUIState.onConfirmResult(true)
                                showDialog.value = false
                            })
                    },
                    dismissButton = {
                        ExpressiveTextButton(text = stringResource(android.R.string.cancel), onClick = {
                                webUIState.onConfirmResult(false)
                                showDialog.value = false
                            })
                    },
                    text = {
                        Text(event.message)
                    }
                )
            }
        }

        is WebUIEvent.ShowPrompt -> {
            val showDialog = remember(event) { mutableStateOf(true) }
            val state = remember(event) { mutableStateOf(event.defaultValue) }
            if (showDialog.value) {
                ExpressiveDialog(
                    onDismissRequest = {
                        webUIState.onPromptResult(null)
                        showDialog.value = false
                    },
                    confirmButton = {
                        ExpressiveTextButton(text = stringResource(R.string.confirm), onClick = {
                                webUIState.onPromptResult(state.value)
                                showDialog.value = false
                            })
                    },
                    dismissButton = {
                        ExpressiveTextButton(text = stringResource(android.R.string.cancel), onClick = {
                                webUIState.onPromptResult(null)
                                showDialog.value = false
                            })
                    },
                    text = {
                        Column {
                            ExpressiveTextField(
                                label = event.message,
                                value = state.value,
                                onValueChange = { state.value = it },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                )
            }
        }

        is WebUIEvent.ShowFileChooser -> {
            LaunchedEffect(event) {
                try {
                    fileLauncher.launch(event.intent)
                } catch (_: Exception) {
                    webUIState.onFileChooserResult(null)
                }
            }
        }

        else -> {}
    }
}
