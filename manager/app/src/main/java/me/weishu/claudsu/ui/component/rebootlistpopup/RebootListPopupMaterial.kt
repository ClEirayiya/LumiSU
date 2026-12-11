package me.weishu.claudsu.ui.component.rebootlistpopup

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import me.weishu.claudsu.ui.component.material.ExpressiveIcon
import me.weishu.claudsu.ui.component.material.ExpressiveIconButton
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.CsuIsValid
import me.weishu.claudsu.ui.component.dialog.rememberConfirmDialog
import me.weishu.claudsu.ui.component.liquidmenu.LiquidMenu
import me.weishu.claudsu.ui.component.liquidmenu.LiquidMenuItem
import me.weishu.claudsu.ui.workspace.probe

/**
 * The reboot menu, as the liquid capsule from LiquidGlass-Web rather than a Material
 * dropdown.
 *
 * One Box anchors the menu to its own top-right icon, not the surrounding Row: the popup
 * grows upward from the icon's top edge, which is what makes it read as the same glass
 * rather than as a list floating somewhere below.
 *
 * [initiallyExpanded] exists for the render and geometry audits: the capsule is otherwise only
 * reachable by tapping the icon, which a snapshot cannot do. Production keeps the default.
 */
@Composable
fun RebootListPopupMaterial(initiallyExpanded: Boolean = false) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    var requestedReason by remember { mutableStateOf("") }
    val restart = rememberRebootAction()
    val confirm = rememberConfirmDialog(onConfirm = { restart(requestedReason) })
    val title = stringResource(R.string.reboot_confirm_title)
    val summary = stringResource(R.string.reboot_confirm_summary)

    CsuIsValid {
        Box {
            ExpressiveIconButton(
                onClick = { expanded = !expanded },
                modifier = probe("menu.reboot.anchor")
            ) {
                ExpressiveIcon(Icons.Filled.PowerSettingsNew, contentDescription = stringResource(R.string.reboot))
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
                modifier = Modifier,
                probePrefix = "menu.reboot",
            )
        }
    }
}

