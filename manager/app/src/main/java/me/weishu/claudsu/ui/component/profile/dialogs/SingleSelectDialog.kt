package me.weishu.claudsu.ui.component.profile.dialogs

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import me.weishu.claudsu.ui.component.material.ExpressiveDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.material.SegmentedColumn
import me.weishu.claudsu.ui.component.material.SegmentedRadioItem
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton

@Composable
fun <T> SingleSelectDialog(
    title: String,
    items: List<T>,
    selectedItem: T,
    itemTitle: (T) -> String,
    onConfirm: (T) -> Unit,
    onDismiss: () -> Unit
) {
    var selected by remember { mutableStateOf(selectedItem) }

    ExpressiveDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            SegmentedColumn(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                content = items.map { item ->
                    {
                        SegmentedRadioItem(
                            title = itemTitle(item),
                            selected = selected == item,
                            onClick = { selected = item }
                        )
                    }
                }
            )
        },
        confirmButton = {
            ExpressiveTextButton(text = stringResource(R.string.confirm), onClick = {
                    onConfirm(selected)
                    onDismiss()
                })
        },
        dismissButton = {
            ExpressiveTextButton(text = stringResource(android.R.string.cancel), onClick = onDismiss)
        }
    )
}
