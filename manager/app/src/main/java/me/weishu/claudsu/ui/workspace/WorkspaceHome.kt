package me.weishu.claudsu.ui.workspace

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.navigation3.Route
import me.weishu.claudsu.ui.screen.home.HomeActions
import me.weishu.claudsu.ui.screen.home.HomeUiState
import me.weishu.claudsu.ui.util.runPartitions

/**
 * The overview page.
 *
 * Everything that needs a live daemon, a navigator or a remember scope lives here; the page
 * itself is [WorkspaceHomeBody], which takes plain values and callbacks. That split is what lets
 * the offline render harness draw this screen at any width, font scale or skin without a phone.
 */
@Composable
fun WorkspaceHome(state: HomeUiState, actions: HomeActions, bottom: Dp) {
    val navigator = LocalNavigator.current
    var details by rememberSaveable { mutableStateOf(false) }
    val active = state.csuVersion != null
    // The daemon writes its verdict to a root-only file at boot; the manager can only read
    // it through the daemon, so this asks once per launch instead of in the state builder.
    var mismatch by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        val (_, status) = runPartitions("status")
        mismatch = if (status.lineSequence().any { it.trim() == "state: mismatch" }) {
            status.lineSequence()
                .dropWhile { !it.startsWith("mismatches:") }
                .drop(1)
                .takeWhile { it.startsWith("  ") }
                .map { it.trim() }
                .toList()
        } else {
            emptyList()
        }
    }
    WorkspaceHomeBody(
        state = state,
        actions = actions,
        bottom = bottom,
        mismatch = mismatch,
        details = details,
        onDetailsChange = { details = it },
        onOpenKernelCenter = { navigator.push(Route.KernelCenter) },
        onOpenSuperUser = { navigator.push(Route.SuperUser) },
        onOpenActivityLog = { navigator.push(Route.Sulog) },
        onOpenAppearance = { navigator.push(Route.ColorPalette) },
    )
}

@Composable
internal fun WorkspaceHomeBody(
    state: HomeUiState,
    actions: HomeActions,
    bottom: Dp,
    mismatch: List<String>,
    details: Boolean,
    onDetailsChange: (Boolean) -> Unit,
    onOpenKernelCenter: () -> Unit,
    onOpenSuperUser: () -> Unit,
    onOpenActivityLog: () -> Unit,
    onOpenAppearance: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
) {
    val active = state.csuVersion != null
    // `bottom` is the shell's clearance, not a page margin: it belongs in contentPadding and
    // nowhere else, so the last card stops above the floating capsule instead of behind it.
    // The fade that makes scrolled content disappear before it reaches the capsule is the
    // shell's (WorkspaceRoot.kt CouiBarScrim); a second gradient here would double-paint it.
    LazyColumn(
        modifier = probe("home.page", Modifier.fillMaxSize()),
        state = listState,
        contentPadding = PaddingValues(
            start = WorkspaceMetrics.Gutter,
            end = WorkspaceMetrics.Gutter,
            bottom = WorkspaceMetrics.listBottomInset(bottom),
        ),
        verticalArrangement = Arrangement.spacedBy(WorkspaceMetrics.Gap),
    ) {
        if (state.isLoading) item(key = "environment_loading") { Box(probe("home.loading")) { WorkspaceProgress() } }
        state.environmentError?.let { error -> item(key = "environment_error") { Box(probe("home.notice.error")) { WorkspaceNotice(error, error = true) } } }
        item(key = "heading") {
            Box(probe("home.hero")) { WorkspaceTitle(stringResource(R.string.ws_home_title), stringResource(R.string.ws_home_subtitle), "01 / OVERVIEW") }
        }
        item(key = "operating_state") {
            Box(probe("home.hero.pills")) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkspacePill(if (state.isLoading) "…" else stringResource(if (active) R.string.ws_connected else R.string.ws_not_connected), accent = active, error = !active && !state.isLoading)
                    WorkspacePill(if (state.isLateLoadMode) "LATE LOAD" else if (state.lkmMode == true) "LKM" else "GKI")
                    WorkspacePill("UAPI ${state.kernelUAPIVersion ?: "—"}")
                }
            }
        }
        if (state.showLkmUpdate) item(key = "payload_update") {
            Box(probe("home.notice.payload")) {
                WorkspaceNotice(stringResource(R.string.ws_payload_newer), action = stringResource(R.string.ws_review), onClick = actions.onInstallClick)
            }
        }
        if (state.requiresNewKernel) item(key = "kernel_uapi") {
            Box(probe("home.notice.kernel")) {
                WorkspaceNotice(stringResource(R.string.require_kernel_version), error = true,
                    action = if (state.canInstallKernelUpdate) stringResource(R.string.ws_review) else null,
                    onClick = if (state.canInstallKernelUpdate) actions.onInstallClick else null)
            }
        }
        if (state.requiresNewManager) item(key = "manager_uapi") { Box(probe("home.notice.manager")) { WorkspaceNotice(stringResource(R.string.require_manager_version), error = true) } }
        // The APK dropped app hiding; a kernel built before that still installs the
        // hooks, and only a re-flash removes them. Say so instead of staying silent.
        if (state.staleKernel && active) item(key = "stale_kernel") {
            Box(probe("home.notice.stale")) {
                WorkspaceNotice(stringResource(R.string.ws_stale_kernel), error = true,
                    action = stringResource(R.string.ws_stale_kernel_action),
                    onClick = onOpenKernelCenter)
            }
        }
        if (mismatch.isNotEmpty()) item(key = "partition_mismatch") {
            Box(probe("home.notice.mismatch")) {
                WorkspaceNotice(
                    stringResource(R.string.ws_partition_mismatch, mismatch.size) + "\n" +
                        mismatch.take(4).joinToString("\n"),
                    error = true,
                    action = stringResource(R.string.ws_partition_mismatch_action),
                    onClick = onOpenSuperUser,
                )
            }
        }
        if (state.showRootWarning) item(key = "root_unavailable") { Box(probe("home.notice.root")) { WorkspaceNotice(stringResource(R.string.grant_root_failed), error = true) } }
        if (state.isSafeMode) item(key = "safe_mode") { Box(probe("home.notice.safe_mode")) { WorkspaceNotice(stringResource(R.string.safe_mode), error = true) } }
        if (state.showGkiWarning) item { Box(probe("home.notice.gki")) { WorkspaceNotice(stringResource(R.string.home_gki_warning)) } }
        if (state.showManagerPrBuildWarning || state.showKernelPrBuildWarning) item {
            Box(probe("home.notice.pr")) {
                WorkspaceNotice(stringResource(if (state.showManagerPrBuildWarning) R.string.home_pr_build_warning else R.string.home_pr_kernel_warning))
            }
        }
        item(key = "version_label") { Box(probe("home.label.runtime")) { WorkspaceLabel(stringResource(R.string.ws_runtime)) } }
        item(key = "versions") {
            // The two panels share a height: at a large font one of them wraps onto four
            // label lines and the other onto two, and two cards of different heights in one
            // row read as a mistake rather than as two facts.
            Row(probe("home.versions", Modifier.height(IntrinsicSize.Min)), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                WorkspacePanel(probe("home.versions.kernel", Modifier.weight(1f).fillMaxHeight())) {
                    // Two lines plus an ellipsis: at fontScale 2.0 in a half-width card the label
                    // used to break inside the word ("Embedde / d kernel / payload") because
                    // Compose will hyphenate nowhere and break anywhere. Bounded lines make the
                    // cut deliberate instead of accidental.
                    Text(stringResource(R.string.ws_running_kernel), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = probe("home.versions.kernel.label"))
                    Text(state.csuVersion?.toString() ?: "—", style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = probe("home.versions.kernel.number"))
                    Text("${state.kernelUAPIVersion ?: "—"} / UAPI", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                WorkspacePanel(probe("home.versions.payload", Modifier.weight(1f).fillMaxHeight())) {
                    Text(stringResource(R.string.ws_embedded_payload), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = probe("home.versions.payload.label"))
                    Text(state.embeddedKernelVersionCode?.toString() ?: "—", style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = probe("home.versions.payload.number"))
                    Text(stringResource(if (state.showLkmUpdate) R.string.ws_update_available else R.string.ws_no_kernel_update), style = MaterialTheme.typography.bodySmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        item(key = "device") {
            WorkspacePanel(probe("home.device")) {
                Text(state.systemInfo.deviceModel, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = probe("home.device.name"))
                // The kernel string has no spaces to break at, so Compose splits it mid-token
                // ("...-ab / ogki537459655"). Two clipped lines keep the head, which is the part
                // that identifies the build.
                Text(state.systemInfo.kernelVersion, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = probe("home.device.kernel"))
                WorkspaceDivider()
                WorkspaceFact(stringResource(R.string.home_manager_version), state.systemInfo.managerVersion)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkspacePill("SELinux · ${state.systemInfo.selinuxStatus}", error = state.isSELinuxPermissive)
                    WorkspacePill("Seccomp · ${state.systemInfo.seccompStatus}")
                }
                WorkspaceTextAction(stringResource(if (details) R.string.ws_hide_details else R.string.ws_device_details)) { onDetailsChange(!details) }
                if (details) WorkspaceFact(stringResource(R.string.home_fingerprint), state.systemInfo.fingerprint, selectable = true)
            }
        }
        item(key = "tools_label") { Box(probe("home.label.tools")) { WorkspaceLabel(stringResource(R.string.ws_tools)) } }
        item(key = "tools") {
            WorkspacePanel(probe("home.tools"), padded = false) {
                Box(probe("home.tools.install")) {
                    WorkspaceAction(stringResource(R.string.ws_install_center), stringResource(R.string.ws_install_center_hint), !state.isLateLoadMode, actions.onInstallClick)
                }
                WorkspaceDivider()
                Box(probe("home.tools.audit")) {
                    WorkspaceAction(stringResource(R.string.ws_activity_log), stringResource(R.string.ws_activity_log_hint), active, onOpenActivityLog)
                }
                WorkspaceDivider()
                Box(probe("home.tools.theme")) {
                    WorkspaceAction(stringResource(R.string.settings_theme), stringResource(R.string.ws_appearance_hint), onClick = onOpenAppearance)
                }
            }
        }
        if (state.hasUpdate) item {
            Box(probe("home.notice.update")) {
                WorkspaceNotice(stringResource(R.string.new_version_available, state.latestVersionInfo.versionCode),
                    action = stringResource(R.string.ws_review), onClick = { actions.onOpenUrl(state.latestVersionInfo.downloadUrl) })
            }
        }
        item(key = "resources") {
            Box(probe("home.last")) {
                WorkspaceTextAction(stringResource(R.string.home_learn_claudsu)) { actions.onOpenUrl("https://kernelsu.org") }
            }
        }
    }
}
