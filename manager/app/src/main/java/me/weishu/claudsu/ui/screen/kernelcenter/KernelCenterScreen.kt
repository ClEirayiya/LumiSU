package me.weishu.claudsu.ui.screen.kernelcenter

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.weishu.claudsu.R
import me.weishu.claudsu.data.susfs.SusfsRepository
import me.weishu.claudsu.data.susfs.SusfsState
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.component.glass.GlassWall
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.navigation3.Route
import me.weishu.claudsu.ui.util.getFeatureStatus
import me.weishu.claudsu.ui.util.readDebugHideFlags
import me.weishu.claudsu.ui.util.parseNomountStatus
import me.weishu.claudsu.ui.util.runNomount
import me.weishu.claudsu.ui.util.writeDebugHideFlags
import me.weishu.claudsu.ui.workspace.probe
import me.weishu.claudsu.ui.workspace.WorkspaceAction
import me.weishu.claudsu.ui.workspace.WorkspaceChoice
import me.weishu.claudsu.ui.workspace.WorkspaceFact
import me.weishu.claudsu.ui.workspace.WorkspaceLabel
import me.weishu.claudsu.ui.workspace.WorkspaceNotice
import me.weishu.claudsu.ui.util.parseSecurityReport
import me.weishu.claudsu.ui.util.runBlockGuard
import me.weishu.claudsu.ui.util.runSecurity
import me.weishu.claudsu.ui.workspace.WorkspacePanel
import me.weishu.claudsu.ui.workspace.WorkspaceToggle
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton
import me.weishu.claudsu.ui.component.material.ExpressiveDivider

/**
 * One page that answers "what is the kernel actually doing", instead of making the
 * user remember which switch lives on which screen.
 *
 * Everything here is a read-back of kernel state, not a wish: `getFeatureStatus`
 * reports `supported` / `forced` / `unsupported` straight from the module, and the
 * SUSFS facts come from `/proc/susfs_*`. That is why the page can say "forced by the
 * boot config" without guessing.
 */
@Composable
internal fun KernelCenterScreen() {
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()

    var susfs by remember { mutableStateOf<SusfsState?>(null) }
    var susfsError by remember { mutableStateOf(false) }
    var nomountMismatch by remember { mutableStateOf(false) }
    var bootState by remember { mutableStateOf("") }
    var nomountLoaded by remember { mutableStateOf(false) }
    var nomountMethod by remember { mutableStateOf("susfs") }
    var nomountVersion by remember { mutableStateOf("") }
    var nomountRules by remember { mutableStateOf<List<String>>(emptyList()) }
    var nomountRequest by remember { mutableStateOf("") }
    var nomountSusfsEnabled by remember { mutableStateOf<Boolean?>(null) }
    var nomountSusfsLoaded by remember { mutableStateOf<Boolean?>(null) }
    var nomountMessage by remember { mutableStateOf<String?>(null) }
    var hideAdb by remember { mutableStateOf(false) }
    var hideDeveloper by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var securityKernelOk by remember { mutableStateOf<Boolean?>(null) }
    var spoofMask by remember { mutableStateOf("") }

    suspend fun reload() {
        val result = SusfsRepository.state()
        susfs = result.getOrNull()
        susfsError = result.isFailure
        bootState = getFeatureStatus("boot_state_spoof")
        val (_, nomount) = runNomount("status")
        val nomountStatus = parseNomountStatus(nomount)
        // The page shows the *kernel* state. `method:` is only the request in
        // /data/adb/csu/nomount.mode, and echoing it back was how "toggle does
        // nothing" stayed invisible: the file changed, the module did not.
        nomountLoaded = nomountStatus.loaded
        nomountMethod = nomountStatus.effectiveMethod
        nomountMismatch = nomountStatus.inconsistent
        nomountVersion = nomountStatus.version
        nomountRules = nomountStatus.rules
        nomountRequest = nomountStatus.method
        nomountSusfsEnabled = nomountStatus.susfsEnabled
        nomountSusfsLoaded = nomountStatus.susfsLoaded
        val (adb, developer) = readDebugHideFlags()
        hideAdb = adb
        hideDeveloper = developer
        // Ask the guard itself instead of reading /proc/kallsyms with the app's uid: that file
        // is root-only, and the failed read used to be reported as "this kernel has no hooks".
        val (_, security) = runSecurity("rules")
        securityKernelOk = parseSecurityReport(security).let { report ->
            if (report.error != null) null else report.kernelOk
        }
        spoofMask = runBlockGuard("status").second
            .lineSequence()
            .firstOrNull { it.startsWith("spoof_mask:") }
            ?.substringAfter(":")
            ?.trim()
            .orEmpty()
    }

    LaunchedEffect(Unit) { reload() }

    val state = KernelCenterState(
        susfs = susfs,
        susfsError = susfsError,
        bootState = bootState,
        nomountLoaded = nomountLoaded,
        nomountMismatch = nomountMismatch,
        nomountMethod = nomountMethod,
        nomountVersion = nomountVersion,
        nomountRules = nomountRules,
        nomountRequest = nomountRequest,
        nomountSusfsEnabled = nomountSusfsEnabled,
        nomountSusfsLoaded = nomountSusfsLoaded,
        nomountMessage = nomountMessage,
        hideAdb = hideAdb,
        hideDeveloper = hideDeveloper,
        busy = busy,
        message = message,
        securityKernelOk = securityKernelOk,
        spoofMask = spoofMask,
    )

    val actions = KernelCenterActions(
        onOpenSusfs = { navigator.push(Route.Susfs) },
        onRepatch = { navigator.push(Route.Install) },
        onRefresh = { scope.launch { reload() } },
        onAvc = { next ->
            scope.launch {
                busy = true
                SusfsRepository.setAvc(next)
                    .onSuccess { susfs = it }
                    .onFailure { message = it.message }
                busy = false
            }
        },

        onNomountLoad = {
            scope.launch {
                busy = true
                val (ok, text) = runNomount("load")
                if (ok) {
                    nomountMessage = null
                    reload()
                } else {
                    nomountMessage = text.ifBlank { "nomount load failed" }
                }
                busy = false
            }
        },
        onNomountMethod = { value ->
            scope.launch {
                busy = true
                val (ok, text) = runNomount("mode $value")
                if (ok) {
                    nomountMessage = null
                    reload()
                } else {
                    nomountMessage = text.ifBlank { "nomount mode failed" }
                }
                busy = false
            }
        },
        onSusfsLoad = {
            scope.launch {
                busy = true
                SusfsRepository.loadNow()
                    .onSuccess { susfs = it }
                    .onFailure {
                        message = it.message
                        nomountMessage = it.message
                    }
                reload()
                busy = false
            }
        },
        onHideAdb = { next ->
            scope.launch {
                busy = true
                val ok = withContext(Dispatchers.IO) { writeDebugHideFlags(next, hideDeveloper) }
                if (ok) {
                    hideAdb = next
                } else {
                    message = "debug-hide set failed"
                }
                busy = false
            }
        },
        onHideDeveloper = { next ->
            scope.launch {
                busy = true
                val ok = withContext(Dispatchers.IO) { writeDebugHideFlags(next, next) }
                if (ok) {
                    hideDeveloper = next
                } else {
                    message = "debug-hide set failed"
                }
                busy = false
            }
        },
    )

    val title = stringResource(R.string.kernel_center_title)
    KernelCenterBody(
        title = title, state = state, actions = actions, onBack = { navigator.pop() },
        identityPanel = { me.weishu.claudsu.ui.screen.deviceidentity.DeviceIdentityPanel() },
    )
}

/**
 * The page without the repository reads: [KernelCenterScreen] loads SUSFS state, the nomount
 * daemon and the debug-hide flags, and hands the answer here as [KernelCenterState]. Splitting
 * there is what makes the page renderable offline.
 *
 * [probe] names the nodes the geometry audit measures; it defaults to a no-op.
 */
@Composable
internal fun KernelCenterBody(
    title: String,
    state: KernelCenterState,
    actions: KernelCenterActions,
    onBack: () -> Unit,
    identityPanel: @Composable () -> Unit = {},
) {
    // GlassWall is a no-op for the other two interfaces: it only provides the sampled layer,
    // and the controls fall back to plain fills when there is none.
    GlassWall {
        when (LocalUiMode.current) {
            UiMode.Miuix -> KernelCenterMiuix(title, onBack = onBack) {
                KernelCenterContent(state, actions, identityPanel)
            }

            UiMode.Material -> KernelCenterMaterial(title, onBack = onBack, ) {
                KernelCenterContent(state, actions, identityPanel)
            }
        }
    }
}

@Immutable
internal data class KernelCenterState(
    val susfs: SusfsState?,
    val susfsError: Boolean,
    val bootState: String,
    val nomountLoaded: Boolean,
    /** The mode file asks for one method and the kernel runs the other. */
    val nomountMismatch: Boolean = false,
    val nomountMethod: String,
    val nomountVersion: String,
    val nomountRules: List<String>,
    /** The method saved in `/data/adb/csu/nomount.mode`: what the next boot will try. */
    val nomountRequest: String = "",
    /** The patched image was built with `--susfs`. Null when the daemon is too old to answer. */
    val nomountSusfsEnabled: Boolean? = null,
    /** The SUSFS kernel module is live right now. Null when the daemon is too old to answer. */
    val nomountSusfsLoaded: Boolean? = null,
    /** The last `nomount` failure, kept on the card instead of a one-shot snackbar. */
    val nomountMessage: String? = null,
    val hideAdb: Boolean,
    val hideDeveloper: Boolean,
    val busy: Boolean,
    val message: String?,
    /** The guard's own answer: true when the kernel table is reachable, null when unknown. */
    val securityKernelOk: Boolean? = null,
    val spoofMask: String = "",
)

internal class KernelCenterActions(
    val onOpenSusfs: () -> Unit,
    val onRepatch: () -> Unit,
    val onRefresh: () -> Unit,
    val onAvc: (Boolean) -> Unit,
    val onNomountLoad: () -> Unit,
    val onNomountMethod: (String) -> Unit,
    val onSusfsLoad: () -> Unit,
    val onHideAdb: (Boolean) -> Unit,
    val onHideDeveloper: (Boolean) -> Unit,
)

/**
 * A section heading whose detail cannot squeeze the title off the line.
 *
 * `WorkspaceLabel` measures the detail first and hands the title whatever width is left, so at
 * fontScale 2.0 on a 320 dp page "SUSFS" collapsed to one letter per line and the NoMount heading
 * lost the method name entirely. Above 1.3x the detail drops to its own line, where it can wrap.
 */
@Composable
private fun KernelLabel(title: String, detail: String?) {
    if (detail == null || LocalDensity.current.fontScale < 1.3f) {
        WorkspaceLabel(title, detail)
        return
    }
    Column(Modifier.fillMaxWidth()) {
        WorkspaceLabel(title, null)
        Text(
            text = detail,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun KernelCenterContent(
    state: KernelCenterState,
    actions: KernelCenterActions,
    identityPanel: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val susfs = state.susfs
        WorkspacePanel(Modifier.then(probe("kernel.card.susfs"))) {
            Column(Modifier.then(probe("kernel.card.susfs.body"))) {
            KernelLabel(
                title = stringResource(R.string.kernel_center_susfs),
                detail = if (susfs?.loaded == true) {
                    stringResource(R.string.kernel_center_susfs_loaded)
                } else {
                    stringResource(R.string.kernel_center_susfs_idle)
                },
            )
            if (susfs == null) {
                WorkspaceNotice(
                    message = if (state.susfsError) {
                        stringResource(R.string.kernel_center_unreachable)
                    } else {
                        stringResource(R.string.kernel_center_reading)
                    },
                    error = state.susfsError,
                )
            } else {
                WorkspaceFact(stringResource(R.string.kernel_center_kmi), susfs.kmi.ifBlank { "—" })
                val capacity = susfs.mountsCapacity
                if (capacity != null) {
                    WorkspaceFact(
                        stringResource(R.string.kernel_center_mounts),
                        "${susfs.mountsUsed ?: 0} / $capacity",
                    )
                }
                susfs.ruleCount?.let { WorkspaceFact(stringResource(R.string.kernel_center_rules), it.toString()) }
                ExpressiveDivider()
                WorkspaceToggle(
                    title = stringResource(R.string.kernel_center_avc),
                    summary = stringResource(R.string.kernel_center_avc_summary),
                    checked = susfs.avc,
                    // `su_sid=0` means the module never resolved the root domain, so the
                    // kernel refuses to arm the spoof. A switch that cannot move is a lie.
                    enabled = susfs.loaded && !state.busy && !susfs.avcDetail.contains("su_sid=0"),
                    onChange = actions.onAvc,
                )
                if (susfs.avcDetail.isNotBlank()) {
                    Text(
                        text = susfs.avcDetail,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (susfs.avcDetail.contains("su_sid=0")) {
                    WorkspaceNotice(stringResource(R.string.kernel_center_avc_no_domain), error = true)
                }
                ExpressiveDivider()
                // The module can be down while the image is perfectly able to run it
                // (the image carries --susfs but the module was never inserted, or it
                // failed to insert at boot). Offer the insertion here instead of making
                // the owner dig for it.
                if (!susfs.loaded && susfs.boot) {
                    WorkspaceAction(
                        title = stringResource(R.string.kernel_center_nomount_susfs_load),
                        summary = stringResource(R.string.kernel_center_nomount_susfs_load_summary),
                        enabled = !state.busy,
                        onClick = actions.onSusfsLoad,
                    )
                }
                if (!susfs.boot) {
                    WorkspaceAction(
                        title = stringResource(R.string.kernel_center_nomount_susfs_off_action),
                        summary = stringResource(R.string.kernel_center_nomount_susfs_off_summary),
                        onClick = actions.onRepatch,
                    )
                }
                WorkspaceAction(
                    title = stringResource(R.string.kernel_center_susfs_open),
                    summary = stringResource(R.string.kernel_center_susfs_open_summary),
                    onClick = actions.onOpenSusfs,
                )
            }
            }
        }

        WorkspacePanel(Modifier.then(probe("kernel.card.boot"))) {
            KernelLabel(
                title = stringResource(R.string.kernel_center_boot_state),
                detail = featureLabel(state.bootState),
            )
            Text(
                text = stringResource(R.string.kernel_center_boot_state_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.bootState == "forced") {
                WorkspaceNotice(stringResource(R.string.feature_status_forced_summary))
                WorkspaceAction(
                    title = stringResource(R.string.kernel_center_repatch),
                    summary = stringResource(R.string.kernel_center_repatch_summary),
                    onClick = actions.onRepatch,
                )
            }
        }




        WorkspacePanel(Modifier.then(probe("kernel.card.nomount"))) {
            KernelLabel(
                title = stringResource(R.string.kernel_center_nomount),
                // The card says what the *kernel* is doing. In SUSFS mode the nomount
                // module is unloaded on purpose, so reporting "not loaded" here read as
                // "the feature is broken" while the hide was fine.
                detail = when {
                    state.nomountRequest == "nomount" && state.nomountLoaded ->
                        stringResource(R.string.kernel_center_nomount_loaded, state.nomountVersion.ifBlank { "—" })
                    state.nomountRequest == "nomount" ->
                        stringResource(R.string.kernel_center_nomount_idle)
                    state.nomountSusfsLoaded == true ->
                        stringResource(R.string.kernel_center_nomount_via_susfs)
                    state.nomountSusfsEnabled == false && state.nomountRequest == "susfs" ->
                        stringResource(R.string.kernel_center_nomount_susfs_off)
                    else ->
                        stringResource(R.string.kernel_center_nomount_idle)
                },
            )
            Text(
                text = stringResource(R.string.kernel_center_nomount_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // One of the two has to be in charge. Switching writes
            // /data/adb/csu/nomount.mode first and then makes the kernel match, so
            // the next boot does what this screen shows.
            WorkspaceChoice(
                title = stringResource(R.string.kernel_center_nomount_method),
                summary = stringResource(R.string.kernel_center_nomount_method_summary),
                choices = listOf(
                    stringResource(R.string.kernel_center_nomount_method_nomount),
                    stringResource(R.string.kernel_center_nomount_method_susfs),
                ),
                // The selection is what is *saved*, because that is what the switch
                // writes and what the next boot replays. What the kernel is doing is
                // the detail line above; the two are not the same fact, and the old
                // expression conflated them by deriving the selection from the live
                // method (a kernel that answered "none" still showed SUSFS selected
                // with no explanation next to it).
                selected = if (state.nomountRequest == "susfs") 1 else 0,
                enabled = !state.busy,
                onSelect = { index -> actions.onNomountMethod(if (index == 0) "nomount" else "susfs") },
            )
            ExpressiveDivider()
            if (state.nomountRules.isNotEmpty()) {
                WorkspaceFact(
                    stringResource(R.string.kernel_center_nomount_rules),
                    state.nomountRules.size.toString(),
                )
                Column(Modifier.fillMaxWidth().then(probe("kernel.card.nomount.rules"))) {
                    state.nomountRules.forEach {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (!state.nomountLoaded && state.nomountRequest == "nomount") {
                WorkspaceAction(
                    title = stringResource(R.string.kernel_center_nomount_load),
                    summary = stringResource(R.string.kernel_center_nomount_load_summary),
                    enabled = !state.busy,
                    onClick = actions.onNomountLoad,
                )
            }
            if (state.nomountRequest == "susfs" && state.nomountSusfsEnabled == true && state.nomountSusfsLoaded == false) {
                WorkspaceAction(
                    title = stringResource(R.string.kernel_center_nomount_susfs_load),
                    summary = stringResource(R.string.kernel_center_nomount_susfs_load_summary),
                    enabled = !state.busy,
                    onClick = actions.onSusfsLoad,
                )
            }
            if (state.nomountRequest == "susfs" && state.nomountSusfsEnabled == false) {
                WorkspaceAction(
                    title = stringResource(R.string.kernel_center_nomount_susfs_off_action),
                    summary = stringResource(R.string.kernel_center_nomount_susfs_off_summary),
                    onClick = actions.onRepatch,
                )
            }
            if (state.nomountMismatch) {
                WorkspaceNotice(
                    stringResource(R.string.kernel_center_nomount_mismatch),
                    error = true,
                )
            }
            // A switch that failed used to show only a snackbar, so the card still looked
            // healthy. Keep the reason on the card until the next successful switch.
            state.nomountMessage?.let {
                WorkspaceNotice(it, error = true)
            }
            WorkspaceNotice(stringResource(R.string.kernel_center_nomount_hint))
            // Whether the security console can do anything at all is a property of this kernel,
            // not of the app. /proc/kallsyms is mode 0400 root: an app that reads it with its
            // own uid always fails, and the notice below then said "recompile the kernel" on
            // kernels that had the hooks all along. The daemon runs as root, so it is the one
            // that answers - and its answer also proves the guard ioctl exists.
            val securityHooks = state.securityKernelOk
            // This file imports Miuix's Text, which wants an AnnotatedString; the capability row
            // is plain text, so it asks Material for its own.
            WorkspaceNotice(
                stringResource(
                    if (securityHooks == true) R.string.kernel_center_security_supported
                    else R.string.kernel_center_security_unsupported,
                ),
                error = securityHooks == false,
            )
        }

        WorkspacePanel(Modifier.then(probe("kernel.card.debug"))) {
            WorkspaceLabel(stringResource(R.string.kernel_center_debug), null)
            Text(
                text = stringResource(R.string.kernel_center_debug_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // One switch, because there is one row left to hide. The old "hide USB
            // debugging" toggle wrote `adb_enabled=0`, which stopped adbd for real and
            // left the phone unreachable after every reboot.
            WorkspaceToggle(
                title = stringResource(R.string.settings_hide_developer_options),
                summary = stringResource(R.string.kernel_center_hide_developer_summary),
                checked = state.hideDeveloper || state.hideAdb,
                enabled = !state.busy,
                onChange = actions.onHideDeveloper,
            )
            WorkspaceNotice(stringResource(R.string.kernel_center_debug_notice))
        }

        identityPanel()

        state.message?.let { WorkspaceNotice(it, error = true) }

        ExpressiveTextButton(text = stringResource(R.string.ws_refresh), onClick = actions.onRefresh, enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp).then(probe("kernel.refresh")))
    }
}

@Composable
private fun featureLabel(status: String): String = when (status) {
    "supported" -> stringResource(R.string.kernel_center_status_supported)
    "forced" -> stringResource(R.string.kernel_center_status_forced)
    "unsupported" -> stringResource(R.string.kernel_center_status_unsupported)
    "unknown" -> stringResource(R.string.kernel_center_status_unknown)
    else -> status.ifBlank { "—" }
}
