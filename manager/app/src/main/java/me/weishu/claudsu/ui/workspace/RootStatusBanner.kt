package me.weishu.claudsu.ui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.theme.LocalThemeTokens
import me.weishu.claudsu.ui.util.Handshake
import me.weishu.claudsu.ui.util.KernelInfo
import me.weishu.claudsu.ui.util.RootCause
import me.weishu.claudsu.ui.util.handshakeBanner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.weishu.claudsu.BuildConfig
import me.weishu.claudsu.ui.util.readKernelInfo
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text

/**
 * The banner that replaced a bare "not rooted". A kernel that is older than the manager is a
 * different failure from a refused `su`, and saying so is the whole point of this composable.
 */
@Composable
internal fun RootStatusBanner(handshake: Handshake, modifier: Modifier = Modifier) {
    val cause = handshake.cause
    val text = when (cause) {
        RootCause.OK -> return
        RootCause.VERSION_MISMATCH -> stringResource(R.string.root_status_kernel_detail)
        RootCause.SU_FAILED -> stringResource(R.string.root_probe_no_shell)
        RootCause.DAEMON_SILENT -> stringResource(R.string.root_probe_disk_unavailable)
        RootCause.PROTOCOL_REJECTED -> stringResource(
            R.string.root_probe_protocol, handshake.kernel.version?.toString() ?: "—",
            handshake.kernel.uapiVersion?.toString() ?: "—", handshake.requiredUapi.toString(),
        )
        RootCause.USERSPACE_MISMATCH -> stringResource(
            R.string.root_probe_userspace_versions, handshake.managerVersion, handshake.daemonVersion ?: "—",
        )
    }
    val banner = handshakeBanner(
        handshake = handshake,
        title = stringResource(if (cause == RootCause.VERSION_MISMATCH) R.string.root_status_kernel_title else R.string.root_probe_restricted),
        detailFormat = text,
        patch = stringResource(R.string.root_status_action_patch),
        lkm = stringResource(R.string.root_status_action_lkm),
    ) ?: return
    val tokens = LocalThemeTokens.current
    val danger = MaterialTheme.colorScheme.error
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(probe("root.banner"))
            .clip(RoundedCornerShape(16.dp))
            .background(danger.copy(alpha = if (tokens.isCoui) 0.10f else 0.08f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(banner.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = danger)
        Text(banner.detail, style = MaterialTheme.typography.bodySmall, modifier = Modifier.then(probe("root.banner.detail")))
        if (banner.actionPatch.isNotBlank()) Text(banner.actionPatch, style = MaterialTheme.typography.bodySmall)
        if (banner.actionLkm.isNotBlank()) Text(banner.actionLkm, style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * Reads the kernel's own idea of its version. Inspection-mode renders (Paparazzi) skip the shell
 * call: a static frame must not wait on a device.
 */
@Composable
internal fun rememberHandshake(): Handshake? {
    if (LocalInspectionMode.current) return null
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val state by produceState<Handshake?>(initialValue = null, owner) {
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            value = null
            value = withContext(Dispatchers.IO) { me.weishu.claudsu.ui.util.readInstallHandshake() }
        }
    }
    return state
}
