package me.weishu.claudsu.ui.component.choosekmidialog

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.material.SegmentedColumn
import me.weishu.claudsu.ui.component.material.SegmentedRadioItem
import me.weishu.claudsu.ui.util.getCurrentKmi
import me.weishu.claudsu.ui.util.getSupportedKmis
import me.weishu.claudsu.ui.workspace.probe

/**
 * The KMI list comes from `boot-info supported-kmis` through a root shell, which only exists on
 * a device. [supportedKmis] and [currentKmi] let a preview or a render test supply the two
 * values so the dialog can be laid out offline; production passes neither and the shell is
 * asked, once, exactly as before.
 */
@Composable
fun ChooseKmiDialogMaterial(
    show: Boolean,
    onDismissRequest: () -> Unit,
    onSelected: (String?) -> Unit,
    supportedKmis: List<String>? = null,
    currentKmi: String? = null,
) {
    if (!show) return

    val supportedKMIs = supportedKmis ?: rememberSupportedKmis()
    val currentKmiValue = currentKmi ?: rememberCurrentKmi()

    val selectedKmi = remember(currentKmiValue) { mutableStateOf(currentKmiValue) }

    AlertDialog(
        onDismissRequest = {
            onDismissRequest()
            selectedKmi.value = currentKmiValue
        },
        confirmButton = {
            TextButton(
                modifier = probe("dlg.choosekmi.action.1"),
                onClick = {
                    onSelected(selectedKmi.value)
                    onDismissRequest()
                },
                enabled = supportedKMIs.contains(selectedKmi.value)
            ) {
                Text(stringResource(id = R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(
                modifier = probe("dlg.choosekmi.action.0"),
                onClick = {
                    onDismissRequest()
                    selectedKmi.value = currentKmiValue
                },
            ) {
                Text(stringResource(id = android.R.string.cancel))
            }
        },
        title = {
            Text(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
                    .then(probe("dlg.choosekmi.title")),
                text = stringResource(R.string.select_kmi),
                textAlign = TextAlign.Center
            )
        },
        text = {
            SegmentedColumn(
                modifier = probe("dlg.choosekmi.body"),
                content = supportedKMIs.map { kmi ->
                    {
                        SegmentedRadioItem(
                            title = kmi,
                            summary = if (kmi == currentKmiValue) stringResource(R.string.current_device_kmi) else null,
                            selected = selectedKmi.value == kmi,
                            onClick = { selectedKmi.value = kmi }
                        )
                    }
                }
            )
        }
    )
}

@Composable
private fun rememberSupportedKmis(): List<String> {
    val supportedKMIs by produceState(initialValue = emptyList<String>()) {
        value = getSupportedKmis()
    }
    return supportedKMIs
}

@Composable
private fun rememberCurrentKmi(): String {
    val currentKmi by produceState(initialValue = "") {
        value = getCurrentKmi()
    }
    return currentKmi
}
