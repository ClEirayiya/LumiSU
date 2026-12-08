package me.weishu.claudsu.ui.component.rebootlistpopup

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.CsuIsValid
import me.weishu.claudsu.ui.component.dialog.rememberConfirmDialog
import me.weishu.claudsu.ui.component.liquidmenu.LiquidMenu
import me.weishu.claudsu.ui.component.liquidmenu.LiquidMenuItem
import me.weishu.claudsu.ui.workspace.probe

/** [initiallyExpanded] is an audit seam only; production keeps the default. */
@Composable
fun RebootListPopupMiuix(
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    var requestedReason by remember { mutableStateOf("") }
    val restart = rememberRebootAction()
    val confirm = rememberConfirmDialog(onConfirm = { restart(requestedReason) })
    val title = stringResource(R.string.reboot_confirm_title)
    val summary = stringResource(R.string.reboot_confirm_summary)
    CsuIsValid {
        Box {
            IconButton(
                modifier = modifier.then(probe("menu.reboot.anchor")),
                onClick = { expanded = !expanded },
            ) {
                Icon(
                    imageVector = Icons.Filled.PowerSettingsNew,
                    contentDescription = stringResource(R.string.reboot),
                )
            }
            LiquidMenu(
                expanded = expanded,
                onDismiss = { expanded = false },
                items = getRebootListOption().map { option ->
                    val label = stringResource(option.labelRes)
                    LiquidMenuItem(
                        label = label,
                        onClick = {
                            expanded = false
                            requestedReason = option.reason
                            confirm.showConfirm(title = title, content = "$label\n\n$summary")
                        },
                    )
                },
                probePrefix = "menu.reboot",
            )
        }
    }
}
