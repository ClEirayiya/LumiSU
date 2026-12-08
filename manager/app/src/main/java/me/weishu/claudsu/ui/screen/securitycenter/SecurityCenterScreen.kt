package me.weishu.claudsu.ui.screen.securitycenter

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.component.glass.GlassWall
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.workspace.BlockGuardSettings
import me.weishu.claudsu.ui.workspace.PartitionsPanel
import me.weishu.claudsu.ui.workspace.SecurityCenter
import me.weishu.claudsu.ui.workspace.WorkspaceLabel
import me.weishu.claudsu.ui.workspace.WorkspacePanel

/**
 * The security console lives in Settings now, not beside the app list.
 *
 * One page owns the three things that used to be scattered: the policy table the kernel
 * enforces (module loads, power commands, partition writes), the partition fingerprint
 * baseline, and the block-device gate. They share one daemon, one audit ring and one
 * vocabulary, so splitting them across pages only made the "which switch is real" problem
 * worse. The install page keeps a single SUSFS switch because that one is a boot-image
 * flag, decided while patching; everything else is here.
 */
@Composable
internal fun SecurityCenterScreen() {
    val navigator = LocalNavigator.current
    val title = stringResource(R.string.security_title)
    SecurityCenterBody(title = title, onBack = { navigator.pop() })
}

/**
 * The page without the navigation host, so a render test can mount it with any chrome.
 */
@Composable
internal fun SecurityCenterBody(
    title: String,
    onBack: () -> Unit,
) {
    GlassWall {
        when (LocalUiMode.current) {
            UiMode.Miuix -> SecurityCenterMiuix(title, onBack = onBack) {
                SecurityCenterContent()
            }

            UiMode.Material -> SecurityCenterMaterial(title, onBack = onBack) {
                SecurityCenterContent()
            }
        }
    }
}

/**
 * The order is deliberate: what the kernel decides first, what it compares second, what
 * the daemon gates third. Each section is a [WorkspaceLabel] over one [WorkspacePanel] so
 * every interface reports the same numbers in the same order.
 */
@Composable
private fun SecurityCenterContent() {
    WorkspaceLabel(
        label = stringResource(R.string.security_policy_label),
        detail = stringResource(R.string.security_policy_detail),
    )
    WorkspacePanel {
        SecurityCenter()
    }
    WorkspaceLabel(
        label = stringResource(R.string.partitions_title),
        detail = stringResource(R.string.security_partitions_detail),
    )
    WorkspacePanel {
        PartitionsPanel()
    }
    WorkspaceLabel(label = stringResource(R.string.block_guard_title))
    WorkspacePanel {
        BlockGuardSettings()
    }
}
