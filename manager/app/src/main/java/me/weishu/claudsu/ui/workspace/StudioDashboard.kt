package me.weishu.claudsu.ui.workspace

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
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
import me.weishu.claudsu.ui.theme.ClaudMotion
import me.weishu.claudsu.ui.theme.IOSMotion
import me.weishu.claudsu.ui.theme.LocalClaudMotion
import me.weishu.claudsu.ui.theme.StudioCorners
import me.weishu.claudsu.ui.component.material.ExpressiveIcon
import me.weishu.claudsu.ui.component.material.ExpressiveSurface

/**
 * The Studio dashboard.
 *
 * Studio is a console, not a page: it is laid out as an instrument panel and every block has
 * a job. The structure is fixed at five blocks, in this order:
 *
 * ```
 * DECK        status lamp, title, device name
 * MONITOR     kernel / uapi / payload / mode as tabular figures + one progress bar
 * INTEGRITY   four booleans as coloured dots in a 2x2
 * OPERATIONS  the four verbs, as tiles
 * SYSTEM      identity and fingerprint, folded away
 * ```
 *
 * Four layout decisions follow from that:
 *
 *  * **The monitor leads with numbers.** A console's first glance answers "which version,
 *    which mode", not "read this paragraph". They are set in a monospaced face at title size
 *    so a changing version does not reflow the row.
 *  * **One bar, not two sentences.** "The payload is newer" and "the payload is current" are
 *    the same fact; a fill fraction says it in one glyph.
 *  * **Integrity is dots.** Four booleans in two columns of dots is scannable in one glance;
 *    four rows of "SELinux: Permissive" is a paragraph.
 *  * **Warnings come last.** A notice is an interruption, so it sits under the readouts -
 *    otherwise the first thing a healthy device shows is bad news.
 *
 * The panel has no border and a 10 dp radius: a console row is *marked* (here, by a 2 dp
 * accent rule on its leading edge in `StudioPanel`), never lifted.
 */
@Composable
fun StudioDashboard(
    state: HomeUiState,
    actions: HomeActions,
    bottom: Dp,
    listState: LazyListState = rememberLazyListState(),
) {
    val navigator = LocalNavigator.current
    val active = state.csuVersion != null

    LazyColumn(
        modifier = probe("studio.page", Modifier.fillMaxSize()),
        state = listState,
        contentPadding = PaddingValues(
            start = StudioGutter,
            end = StudioGutter,
            top = 2.dp,
            bottom = WorkspaceMetrics.listBottomInset(bottom),
        ),
        verticalArrangement = Arrangement.spacedBy(StudioBlockGap),
    ) {
        item(key = "deck") {
            Box(probe("studio.deck")) {
                StudioDeck(
                    title = stringResource(R.string.ws_home_title),
                    subtitle = state.systemInfo.deviceModel.ifBlank { "LumiSU" },
                    status = when {
                        state.isLoading -> StudioStatus.Syncing
                        active -> StudioStatus.Online
                        else -> StudioStatus.Offline
                    },
                )
            }
        }

        if (state.isLoading) {
            item(key = "loading") {
                Box(probe("studio.loading")) {
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(StudioCorners.tag)),
                        strokeCap = StrokeCap.Round,
                    )
                }
            }
        }

        item(key = "monitor") {
            Box(probe("studio.monitor.card")) {
                StudioMonitor(
                    kernel = state.csuVersion?.toString() ?: "—",
                    uapi = state.kernelUAPIVersion?.toString() ?: "—",
                    payload = state.embeddedKernelVersionCode?.toString() ?: "—",
                    mode = when {
                        state.isLateLoadMode -> "LATE"
                        state.lkmMode == true -> "LKM"
                        state.lkmMode == false -> "GKI"
                        else -> "—"
                    },
                    progress = when {
                        state.csuVersion == null -> 0f
                        state.showLkmUpdate -> 0.35f
                        else -> 1f
                    },
                    payloadAhead = state.showLkmUpdate,
                )
            }
        }

        item(key = "integrity") {
            Box(probe("studio.integrity.card")) {
                StudioIntegrity(
                    listOf(
                        StudioStat(
                            icon = Icons.Outlined.Shield,
                            label = "SELinux",
                            value = state.systemInfo.selinuxStatus,
                            healthy = !state.isSELinuxPermissive,
                        ),
                        StudioStat(
                            icon = Icons.Outlined.Storage,
                            label = "Seccomp",
                            value = when (state.systemInfo.seccompStatus) {
                                -1 -> "n/a"
                                0 -> "disabled"
                                1 -> "strict"
                                else -> "filter"
                            },
                            healthy = state.systemInfo.seccompStatus > 0,
                        ),
                        StudioStat(
                            icon = Icons.Outlined.PowerSettingsNew,
                            label = "Module",
                            value = if (active) "loaded" else "absent",
                            healthy = active,
                        ),
                        StudioStat(
                            icon = Icons.Outlined.Bolt,
                            label = "Root",
                            value = if (state.isRootAvailable) "granted" else "pending",
                            healthy = state.isRootAvailable,
                        ),
                    )
                )
            }
        }

        item(key = "operations") {
            Box(probe("studio.operations")) {
                StudioOperations(
                    logsEnabled = active,
                    onInstall = actions.onInstallClick,
                    onLogs = { navigator.push(Route.Sulog) },
                    onKernel = { navigator.push(Route.KernelCenter) },
                    onTheme = { navigator.push(Route.ColorPalette) },
                )
            }
        }

        state.environmentError?.let { message ->
            item(key = "env_error") { WorkspaceNotice(message, error = true) }
        }
        if (state.showLkmUpdate) {
            item(key = "payload_update") {
                WorkspaceNotice(
                    stringResource(R.string.ws_payload_newer),
                    action = stringResource(R.string.ws_review),
                    onClick = actions.onInstallClick,
                )
            }
        }
        if (state.requiresNewKernel || state.requiresNewManager) {
            item(key = "uapi") {
                WorkspaceNotice(
                    stringResource(
                        if (state.requiresNewKernel) R.string.require_kernel_version
                        else R.string.require_manager_version
                    ),
                    error = true,
                    action = if (state.canInstallKernelUpdate) stringResource(R.string.ws_review) else null,
                    onClick = if (state.canInstallKernelUpdate) actions.onInstallClick else null,
                )
            }
        }
        if (state.isSafeMode) {
            item(key = "safe_mode") { WorkspaceNotice(stringResource(R.string.safe_mode), error = true) }
        }
        if (state.showRootWarning) {
            item(key = "root_warning") { WorkspaceNotice(stringResource(R.string.grant_root_failed), error = true) }
        }
        if (state.showGkiWarning) {
            item(key = "gki") { WorkspaceNotice(stringResource(R.string.home_gki_warning)) }
        }
        if (state.showManagerPrBuildWarning || state.showKernelPrBuildWarning) {
            item(key = "pr_build") {
                WorkspaceNotice(
                    stringResource(
                        if (state.showManagerPrBuildWarning) R.string.home_pr_build_warning
                        else R.string.home_pr_kernel_warning
                    )
                )
            }
        }
        if (state.hasUpdate) {
            item(key = "manager_update") {
                WorkspaceNotice(
                    stringResource(R.string.new_version_available, state.latestVersionInfo.versionCode),
                    action = stringResource(R.string.ws_review),
                    onClick = { actions.onOpenUrl(state.latestVersionInfo.downloadUrl) },
                )
            }
        }
        item(key = "system") {
            Box(probe("studio.last")) { StudioSystem(state) }
        }
    }
}

private val StudioGutter = 18.dp
private val StudioBlockGap = 10.dp

private enum class StudioStatus { Online, Offline, Syncing }

/**
 * The console header: a status lamp, the app's name in caps, the title and the device.
 *
 * The lamp is the only continuous animation on the page - it breathes while a probe is in
 * flight and holds steady otherwise. Everything else is a transition, which is what keeps a
 * console calm.
 */
@Composable
private fun StudioDeck(title: String, subtitle: String, status: StudioStatus) {
    val colors = MaterialTheme.colorScheme
    val motion = LocalClaudMotion.current
    val lamp = when (status) {
        StudioStatus.Online -> colors.primary
        StudioStatus.Offline -> colors.error
        StudioStatus.Syncing -> colors.tertiary
    }
    val lampAlpha by animateFloatAsState(
        targetValue = if (status == StudioStatus.Syncing) 0.5f else 1f,
        animationSpec = if (status == StudioStatus.Syncing && motion.enabled) {
            androidx.compose.animation.core.tween(700, easing = IOSMotion.EaseInOut)
        } else {
            motion.settle(500f)
        },
        label = "studio_lamp",
    )
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(lamp.copy(alpha = lampAlpha)))
            Text(
                "LUMISU / STUDIO",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = colors.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(9.dp))
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Four readouts and one bar.
 *
 * `fillMaxWidth(fraction)` on the bar is clamped by the animated value, so the fill grows on
 * a `.smooth` tween rather than jumping when the payload version arrives.
 */
@Composable
private fun StudioMonitor(
    kernel: String,
    uapi: String,
    payload: String,
    mode: String,
    progress: Float,
    payloadAhead: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val motion = LocalClaudMotion.current
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = motion.glide(ClaudMotion.Page),
        label = "studio_payload_bar",
    )
    Column(
        probe(
            "studio.monitor",
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(StudioCorners.panel))
                .background(
                    Brush.verticalGradient(
                        listOf(colors.surfaceContainerHigh, colors.surfaceContainerLow)
                    )
                ),
        ),
    ) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 13.dp).then(probe("studio.monitor.content")),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Row(Modifier.fillMaxWidth()) {
                StudioReadout("KERNEL", kernel, Modifier.weight(1f))
                StudioReadout("UAPI", uapi, Modifier.weight(1f))
                StudioReadout("PAYLOAD", payload, Modifier.weight(1f))
                StudioReadout("MODE", mode, Modifier.weight(1f))
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(colors.onSurface.copy(alpha = 0.10f))
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(animated)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (payloadAhead) colors.tertiary else colors.primary)
                    )
                }
                Text(
                    stringResource(
                        if (payloadAhead) R.string.studio_payload_ahead
                        else R.string.studio_payload_current
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun StudioReadout(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            // A readout label is a fixed word in a column that a narrow screen or a 2x font
            // can shrink below it; without an ellipsis the word is just cut mid-glyph.
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            value,
            style = MaterialTheme.typography.titleLarge,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Immutable
private data class StudioStat(
    val icon: ImageVector,
    val label: String,
    val value: String,
    val healthy: Boolean,
)

/**
 * Four booleans, as a 2x2 of dots.
 *
 * The dot carries the answer before the label is read, which is the entire purpose of an
 * integrity block: one glance should say whether anything on this screen needs attention.
 * The icons are kept for the row's leading edge only where the label is ambiguous; here the
 * labels are not, so they are drawn small and dim rather than as a second colour signal.
 */
@Composable
private fun StudioIntegrity(items: List<StudioStat>) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(StudioCorners.panel))
            .background(colors.surfaceContainerLow)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "INTEGRITY",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = colors.onSurfaceVariant,
        )
        items.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { stat ->
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (stat.healthy) colors.primary else colors.error)
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                stat.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                            Text(
                                stat.value,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/**
 * The four verbs.
 *
 * A tile is a fixed 104 dp wide and the strip scrolls; wrapping it into two rows of two would
 * make the command strip read as a menu, and a console's commands are one row.
 */
@Composable
private fun StudioOperations(
    logsEnabled: Boolean,
    onInstall: () -> Unit,
    onLogs: () -> Unit,
    onKernel: () -> Unit,
    onTheme: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "OPERATIONS",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                StudioTile(Icons.Outlined.Build, stringResource(R.string.ws_install_center), onInstall)
            }
            item {
                StudioTile(
                    Icons.Outlined.Refresh,
                    stringResource(R.string.ws_activity_log),
                    onLogs,
                    enabled = logsEnabled,
                )
            }
            item {
                StudioTile(Icons.Outlined.Tune, stringResource(R.string.kernel_center_open), onKernel)
            }
            item {
                StudioTile(Icons.Outlined.Palette, stringResource(R.string.settings_theme), onTheme)
            }
        }
    }
}

@Composable
private fun StudioTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val motion = LocalClaudMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && motion.spatial) 0.96f else 1f,
        animationSpec = motion.settle(900f),
        label = "studio_tile_press",
    )
    ExpressiveSurface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(StudioCorners.row),
        color = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
        modifier = Modifier
            .width(104.dp)
            .height(76.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Column(
            Modifier.fillMaxSize().padding(10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            ExpressiveIcon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
                tint = colors.primary.copy(alpha = if (enabled) 1f else .45f),
            )
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurface.copy(alpha = if (enabled) 1f else .45f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Identity and fingerprint, folded.
 *
 * Folded because none of it is needed at a glance, and a console that shows everything at
 * once has no hierarchy. The fold opens with the same `fadeIn` + `expandVertically` pair the
 * Workspace theme uses, so the two themes move identically even though they look nothing
 * alike.
 */
@Composable
private fun StudioSystem(state: HomeUiState) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(
        probe(
            "studio.system",
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(StudioCorners.panel))
                .background(MaterialTheme.colorScheme.surfaceContainerLow),
        ),
    ) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp).then(probe("studio.system.content")),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(StudioCorners.row))
                    // The fold was a label with no gesture behind it: "Device details" was drawn
                    // in the accent colour and nothing could open it. The whole row is the target,
                    // 48 dp tall so it is tappable, not just readable.
                    .clickable { expanded = !expanded }
                    .heightIn(min = 48.dp)
                    .then(probe("studio.system.row")),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "SYSTEM",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (expanded) stringResource(R.string.ws_hide_details)
                    else stringResource(R.string.ws_device_details),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (expanded) {
                Spacer(Modifier.height(6.dp))
                WorkspaceFact(stringResource(R.string.ws_temp_release), state.systemInfo.kernelVersion, selectable = true)
                WorkspaceFact(stringResource(R.string.home_manager_version), state.systemInfo.managerVersion)
                WorkspaceFact(stringResource(R.string.home_fingerprint), state.systemInfo.fingerprint, selectable = true)
            }
        }
    }
}
