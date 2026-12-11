package me.weishu.claudsu.ui.component.choosekmidialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.util.getCurrentKmi
import me.weishu.claudsu.ui.util.getSupportedKmis
import me.weishu.claudsu.ui.workspace.probe
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.CheckboxLocation
import top.yukonga.miuix.kmp.preference.CheckboxPreference

/**
 * Offline seam, mirroring [ChooseKmiDialogMaterial]: the KMI list normally comes from a root
 * shell, so a preview or snapshot may hand over [supportedKmis] and [currentKmi] instead.
 */
@Composable
fun ChooseKmiDialogMiuix(
    show: Boolean,
    onDismissRequest: () -> Unit,
    onSelected: (String?) -> Unit,
    supportedKmis: List<String>? = null,
    currentKmi: String? = null,
) {
    val supportedKMIs = supportedKmis ?: rememberSupportedKmis()
    val currentKmiValue = currentKmi ?: rememberCurrentKmi()
    val currentSelection = rememberSaveable(currentKmiValue) { mutableStateOf(currentKmiValue) }
    OverlayDialog(
        show = show,
        title = stringResource(R.string.select_kmi),
        summary = stringResource(R.string.current_kmi, currentKmiValue.let { it.ifBlank { "Unknown" } }),
        onDismissRequest = {
            onDismissRequest()
            currentSelection.value = currentKmiValue
        },
        insideMargin = DpSize(0.dp, 24.dp),
        content = {
            Column(modifier = Modifier.heightIn(max = 500.dp)) {
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false).then(probe("dlg.choosekmi.body")),
                ) {
                    items(supportedKMIs) { kmi ->
                        CheckboxPreference(
                            title = kmi,
                            summary = if (kmi == currentKmiValue) stringResource(R.string.current_device_kmi) else null,
                            insideMargin = PaddingValues(horizontal = 30.dp, vertical = 16.dp),
                            checkboxLocation = CheckboxLocation.End,
                            checked = currentSelection.value == kmi,
                            holdDownState = currentSelection.value == kmi,
                            onCheckedChange = { _ ->
                                currentSelection.value = kmi
                            }
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(
                        onClick = {
                            onDismissRequest()
                            currentSelection.value = currentKmiValue
                        },
                        text = stringResource(android.R.string.cancel),
                        modifier = Modifier.weight(1f).then(probe("dlg.choosekmi.action.0")),
                    )
                    Spacer(modifier = Modifier.width(20.dp))
                    TextButton(
                        enabled = supportedKMIs.contains(currentSelection.value),
                        onClick = {
                            onSelected(currentSelection.value)
                            onDismissRequest()
                        },
                        text = stringResource(R.string.confirm),
                        modifier = Modifier.weight(1f).then(probe("dlg.choosekmi.action.1")),
                        colors = ButtonDefaults.textButtonColorsPrimary()
                    )
                }
            }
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
