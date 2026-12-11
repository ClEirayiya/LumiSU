package me.weishu.claudsu.ui.component.rebootlistpopup

import android.content.Context
import android.os.PowerManager
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import me.weishu.claudsu.Natives
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.dialog.rememberConfirmDialog
import me.weishu.claudsu.ui.util.reboot

data class RebootListOption(
    @param:StringRes val labelRes: Int,
    val reason: String,
)

@Composable
fun getRebootListOption(): List<RebootListOption> {
    val pm = LocalContext.current.getSystemService(Context.POWER_SERVICE) as PowerManager?

    @Suppress("DEPRECATION")
    val isRebootingUserspaceSupported = pm?.isRebootingUserspaceSupported == true

    return buildList {
        add(RebootListOption(R.string.reboot, ""))
        if (isRebootingUserspaceSupported) {
            add(RebootListOption(R.string.reboot_userspace, "userspace"))
        }
        add(RebootListOption(R.string.reboot_soft, "soft_reboot"))
        add(RebootListOption(R.string.reboot_recovery, "recovery"))
        add(RebootListOption(R.string.reboot_bootloader, "bootloader"))
        add(RebootListOption(R.string.reboot_download, "download"))
        add(RebootListOption(R.string.reboot_edl, "edl"))
    }
}

/**
 * Reboots on selection.
 *
 * This used to confirm first when a plain reboot would drop a jailbreak, which was a real
 * loss of root. Embedded kernels keep root across a reboot, so there is nothing to confirm.
 */
@Composable
fun rememberRebootAction(): (String) -> Unit {
    return remember { { reason: String -> reboot(reason) } }
}

/**
 * The reboot menu wherever the workspace shell draws its header.
 *
 * This used to dispatch on `LocalUiMode`, which meant the Miuix variant could be picked
 * inside a Material composition: that variant renders through `OverlayListPopup`, and an
 * overlay host only exists inside the Miuix home. In the workspace the button then drew
 * an X (Miuix's Close2 icon) and tapping it opened nothing at all. The workspace header is
 * Material in every skin, so the menu that belongs to it is the Material one; the Miuix
 * home keeps calling `RebootListPopupMiuix` directly.
 *
 * [initiallyExpanded] is forwarded to the chosen variant so the render and geometry audits can
 * snapshot the open menu; production and every existing call site keep the default.
 */
@Composable
fun RebootListPopup(initiallyExpanded: Boolean = false) {
    // The header belongs to the workspace shell, so the menu follows the workspace skin:
    // COUI gets COUI's card and rows, every other skin keeps the liquid capsule. Miuix is
    // not dispatched here because the Miuix home draws its own header and its own menu.
    if (LocalUiSkin.current == UiSkin.Coui) {
        RebootListPopupCoui(initiallyExpanded = initiallyExpanded)
        return
    }
    RebootListPopupMaterial(initiallyExpanded = initiallyExpanded)
}
