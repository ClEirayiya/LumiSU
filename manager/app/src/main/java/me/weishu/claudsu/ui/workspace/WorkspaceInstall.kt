package me.weishu.claudsu.ui.workspace

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.BuildConfig
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.dialog.rememberConfirmDialog
import me.weishu.claudsu.ui.component.material.TopBarBackButton
import me.weishu.claudsu.ui.component.material.ExpressiveDialog
import me.weishu.claudsu.ui.screen.install.InstallMethod
import me.weishu.claudsu.ui.screen.install.InstallScreenActions
import me.weishu.claudsu.ui.screen.install.InstallUiState
import me.weishu.claudsu.ui.util.Handshake
import me.weishu.claudsu.ui.util.KernelFacts
import me.weishu.claudsu.ui.util.LkmSelection
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton
import me.weishu.claudsu.ui.component.material.ExpressiveButton
import me.weishu.claudsu.ui.component.material.ExpressiveRadioButton

/** New presentation around the unchanged, validated image/partition controller. */
@Composable
internal fun WorkspaceInstall(state: InstallUiState, actions: InstallScreenActions, snackbar: SnackbarHostState, handshake: Handshake?) {
    InstallManagerWarning()
    val inactiveWarning = stringResource(R.string.install_inactive_slot_warning)
    val confirmTitle = stringResource(android.R.string.dialog_alert_title)
    val confirm = rememberConfirmDialog(onConfirm = { actions.onSelectMethod(InstallMethod.DirectInstallToInactiveSlot) })
    val directConfirm = rememberConfirmDialog(onConfirm = { actions.onSelectMethod(InstallMethod.DirectInstall) })
    val directWarning = stringResource(R.string.install_direct_warning)
    // Direct install writes a boot partition with no second chance: losing root means no su to
    // reflash from. The confirm names that, and the preflight in installBoot refuses to write
    // when the target or the module does not match the device.
    val onConfirmDirectInstall = { directConfirm.showConfirm(confirmTitle, directWarning) }
    WorkspaceInstallBody(
        state = state,
        actions = actions,
        snackbar = snackbar,
        onConfirmInactiveSlot = { confirm.showConfirm(confirmTitle, inactiveWarning) },
        onConfirmDirectInstall = onConfirmDirectInstall,
        handshake = handshake,
    )
}

/**
 * The install centre without the two things that made it unrenderable: the confirm-dialog
 * handle (needs a dialog host) and the navigator (needs the nav host). Both arrive as
 * callbacks, so a test can draw the exact composition the device draws.
 *
 * [probe] names the nodes the geometry audit measures; it defaults to a no-op so production
 * callers never see it.
 */
@Composable
internal fun WorkspaceInstallBody(
    state: InstallUiState,
    actions: InstallScreenActions,
    snackbar: SnackbarHostState,
    onConfirmInactiveSlot: () -> Unit = {},
    onConfirmDirectInstall: () -> Unit = {},
    handshake: Handshake? = null,
) {
    Scaffold(
        topBar = {
            Box(Modifier.then(probe("install.titleBar"))) {
                TopAppBar(title = { Text(stringResource(R.string.ws_install_center)) }, navigationIcon = { TopBarBackButton(actions.onBack) })
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { insets ->
        LazyColumn(
            Modifier.fillMaxSize().padding(insets).then(probe("install.page")),
            contentPadding = PaddingValues(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                WorkspaceTitle(stringResource(R.string.ws_install_prepare), stringResource(R.string.ws_install_prepare_hint), "TOOLS / IMAGES")
            }
            if (handshake != null && handshake.restricted) {
                item { RootStatusBanner(handshake) }
            }
            item {
                // A plain Row held three intrinsic-width pills, so at 320 dp / 2.0x the third
                // one was measured outside the row and painted over the screen edge. FlowRow
                // keeps them inside at any width: they wrap instead of overflowing.
                FlowRow(
                    modifier = Modifier.fillMaxWidth().then(probe("install.pills")),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.then(probe("install.pill.lkm"))) { WorkspacePill("LKM ${BuildConfig.EMBEDDED_KERNEL_VERSION_CODE}", accent = true) }
                    Box(Modifier.then(probe("install.pill.kmi"))) { WorkspacePill(state.currentKmi.ifBlank { "—" }) }
                    Box(Modifier.then(probe("install.pill.slot"))) { WorkspacePill(state.slotSuffix.ifBlank { "—" }) }
                }
            }
            item { WorkspaceLabel(stringResource(R.string.ws_install_method)) }
            state.installMethodOptions.forEachIndexed { index, option ->
                item(key = "method_$index") {
                    val select = {
                        when (option) {
                            is InstallMethod.SelectFile -> actions.onSelectBootImage()
                            is InstallMethod.DownloadFile -> actions.onDownloadFile()
                            InstallMethod.DirectInstall -> onConfirmDirectInstall()
                            InstallMethod.DirectInstallToInactiveSlot -> onConfirmInactiveSlot()
                        }
                    }
                    WorkspacePanel(Modifier.then(probe("install.card.step.$index"))) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.then(probe("install.step.$index")),
                        ) {
                            ExpressiveRadioButton(selected = option.javaClass == state.installMethod?.javaClass, onClick = select)
                            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                ExpressiveTextButton(text = stringResource(option.label), onClick = select)
                                option.summary?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                }
            }
            item {
                WorkspacePanel(Modifier.then(probe("install.card.pick"))) {
                    Column(Modifier.then(probe("install.card.pick.body"))) {
                        val download = state.installMethod is InstallMethod.DownloadFile
                        val partitions = if (download) state.remoteDisplayPartitions else state.displayPartitions
                        val selected = if (download) state.remotePartitionSelectionIndex else state.partitionSelectionIndex
                        if (partitions.isNotEmpty()) {
                            WorkspaceChoice(stringResource(R.string.install_select_partition), state.slotSuffix, partitions, selected, state.canSelectPartition, actions.onSelectPartition)
                        } else if (state.installMethod == InstallMethod.DirectInstall || state.installMethod == InstallMethod.DirectInstallToInactiveSlot) {
                            WorkspaceNotice(stringResource(R.string.install_target_unverified))
                        }
                        // This row is also the ChooseKmiDialog trigger when the picked payload
                        // has no KMI yet, so it is the 48 dp target the audit checks.
                        Box(Modifier.then(probe("install.card.pick.lkm"))) {
                            WorkspaceAction(stringResource(R.string.install_upload_lkm_file), installPayloadLabel(state.lkmSelection, stringResource(R.string.ws_use_bundled)), onClick = actions.onUploadLkm)
                        }
                        if (state.lkmSelection != LkmSelection.KmiNone) {
                            ExpressiveTextButton(text = stringResource(R.string.ws_use_bundled), onClick = actions.onClearLkm, modifier = Modifier.heightIn(min = 48.dp))
                        }
                        if (state.canForceBackup) WorkspaceToggle(stringResource(R.string.install_force_backup), stringResource(R.string.install_force_backup_summary), state.forceBackup, onChange = actions.onSelectForceBackup)
                    }
                }
            }
            item {
                WorkspacePanel(Modifier.then(probe("install.card.adv"))) {
                    Column(Modifier.then(probe("install.card.adv.body"))) {
                        WorkspaceAction(stringResource(R.string.advanced_options), stringResource(R.string.ws_advanced_image_hint), onClick = actions.onAdvancedOptionsClicked)
                        if (state.advancedOptionsShown) {
                            WorkspaceToggle(stringResource(R.string.allow_shell), stringResource(R.string.allow_shell_summary), state.allowShell, onChange = actions.onSelectAllowShell)
                            WorkspaceToggle(stringResource(R.string.enable_adb), stringResource(R.string.enable_adb_summary), state.enableAdb, onChange = actions.onSelectEnableAdb)
                            // The partition gate is a setting the owner looks for here, next to the
                            // other switches. It was dropped from this list when the security console
                            // moved to Settings, and with it went the only way to turn the guard on
                            // from the install flow.
                            BlockGuardToggle()
                            WorkspaceToggle(stringResource(R.string.settings_boot_state_spoof), stringResource(R.string.install_hide_boot_state_summary), state.hideBootState, onChange = actions.onSelectHideBootState)
                            if (state.hideBootState) SpoofProbeBlock(state, actions)
                            if (state.hideBootState) LsmProbeBlock(state, actions)
                            // Some devices genuinely cannot boot with the boot state rewritten. One line
                            // here, next to the switch, is cheaper than a device that will not start.
                            if (state.hideBootState) WorkspaceNotice(stringResource(R.string.install_boot_risk_warning), error = true)
                            // Patching-time like the boot state: SUSFS is a module we
                            // insmod before post-fs-data, so the choice has to be in
                            // the image rather than a switch we flip later.
                            SusfsInstallOption(state, actions.onSelectSusfs)
                            state.kernelFacts?.let { KernelFactsPanel(it) }
                        }
                    }
                }
            }
            item {
                // Material's Button bottoms out at 40 dp; the tap target has to stay 48.
                ExpressiveButton(
                    text = stringResource(R.string.install_next),
                    onClick = actions.onNext,
                    // A remembered selection can outlive its eligibility after resume or a slot change.
                    enabled = state.installMethodOptions.any { it.javaClass == state.installMethod?.javaClass } &&
                        (state.installMethod !is InstallMethod.DirectInstall && state.installMethod !is InstallMethod.DirectInstallToInactiveSlot ||
                            state.displayPartitions.isNotEmpty()),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).then(probe("install.next")),
                )
            }
            // The list used to end on the button itself, so on a phone with a gesture bar the
            // last row sat under it. One breath of the shared bottom inset fixes it.
            item(key = "bottom_breath") {
                Spacer(Modifier.fillMaxWidth().height(WorkspaceMetrics.BottomBreath).then(probe("install.bottom")))
            }
        }
    }
}

/** A page-entry notice, not a permanent warning block in the image-patching form. */
@Composable
internal fun InstallManagerWarning() {
    var visible by rememberSaveable { mutableStateOf(true) }
    if (visible) InstallManagerWarningDialog(onDismiss = { visible = false })
}

@Composable
internal fun InstallManagerWarningDialog(onDismiss: () -> Unit) {
    ExpressiveDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.install_manager_warning_title)) },
        text = {
            Column(
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(stringResource(R.string.ws_install_ui_warning))
                Text(stringResource(R.string.install_custom_kernel_warning))
                Text(stringResource(R.string.install_known_issue_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.install_known_issue))
            }
        },
        confirmButton = {
            ExpressiveTextButton(text = stringResource(R.string.install_manager_warning_ack), onClick = onDismiss)
        },
        dismissButton = {
            ExpressiveTextButton(text = stringResource(R.string.install_manager_warning_close), onClick = onDismiss)
        },
    )
}

/** The exact switch/diagnostic composition is also exercised without any root probes. */
@Composable
internal fun SusfsInstallOption(state: InstallUiState, onSelect: (Boolean) -> Unit) {
    WorkspaceToggle(
        title = stringResource(R.string.install_susfs),
        summary = stringResource(R.string.install_susfs_patch_summary),
        checked = state.susfs,
        // A restored checked choice can always be turned off, even if a fresh
        // packaging query failed. Only enabling needs an affirmative eligibility.
        enabled = state.susfsSupported || state.susfs,
        onChange = onSelect,
    )
    state.susfsNote?.let { WorkspaceNotice(it, error = !state.susfsSupported) }
}

/**
 * What the picked image can do with the boot-state rewrite, answered before anything is
 * written.
 *
 * Three outcomes, and the sheet must not flatten them into one: a complete image needs no
 * word, a partial image needs the owner's acknowledgement (those names stay visible), and an
 * image with no command line cannot be rewritten at all - the switch would only pretend.
 */
@Composable
private fun SpoofProbeBlock(state: InstallUiState, actions: InstallScreenActions) {
    if (state.spoofRemote) {
        WorkspaceNotice(stringResource(R.string.install_spoof_unprobed))
        return
    }
    val probe = state.spoofProbe
    if (probe == null) return
    val detail = stringResource(R.string.install_spoof_probe_detail)
    when (probe.adaptation) {
        "absent" -> WorkspaceNotice(stringResource(R.string.install_spoof_absent), error = true)
        "partial" -> {
            val names = probe.unknown.joinToString(", ")
            WorkspaceNotice(
                stringResource(R.string.install_spoof_partial, probe.unknown.size, names),
                error = !state.spoofAcknowledged,
                action = if (state.spoofAcknowledged) null else stringResource(R.string.install_spoof_confirm),
                onClick = if (state.spoofAcknowledged) null else (actions.onConfirmSpoofPartial),
            )
            if (state.spoofAcknowledged) WorkspaceNotice(stringResource(R.string.install_spoof_ack))
        }
        else -> WorkspaceNotice(detail + " " + stringResource(R.string.install_spoof_complete))
    }
}

/**
 * The kernel half of the same question: which hooks are actually registered here.
 *
 * Three outcomes again, and only one of them is a decision. `exact` needs no word. `absent` is a
 * fact about the kernel - reported, not negotiated. `renamed` is the case this sheet exists for:
 * the kernel has the hook, this build has no mapping for its name, and the owner chooses whether
 * to patch the rest anyway.
 */
@Composable
private fun LsmProbeBlock(state: InstallUiState, actions: InstallScreenActions) {
    val probe = state.lsmProbe ?: return
    if (probe.needsChoice) {
        val names = probe.renamed.joinToString(", ") { "${it.first} (${it.second})" }
        WorkspaceNotice(
            stringResource(R.string.install_lsm_renamed, probe.renamed.size, names),
            error = !state.lsmAccepted,
            action = if (state.lsmAccepted) null else stringResource(R.string.install_lsm_confirm),
            onClick = if (state.lsmAccepted) null else actions.onConfirmLsmPartial,
        )
        if (state.lsmAccepted) WorkspaceNotice(stringResource(R.string.install_lsm_accepted))
        return
    }
    if (probe.absent.isNotEmpty()) {
        WorkspaceNotice(
            stringResource(R.string.install_lsm_absent, probe.absent.joinToString(", ")),
            error = true,
        )
        return
    }
    WorkspaceNotice(stringResource(R.string.install_lsm_complete))
}

/**
 * A picked payload is identified by its file name, and a real one is 60–90 characters
 * (`LKM_android15-6.6.118-g9bc34d5b0c79-abogki537459655-2026…zip`). Printed in full it makes
 * the row taller than three lines on a 320 dp screen, so it is cut in the middle where the
 * informative part (the tail, which carries the kernel build) survives.
 */
private fun installPayloadLabel(selection: LkmSelection, bundled: String): String {
    val name = (selection as? LkmSelection.LkmUri)?.uri?.lastPathSegment
    if (name == null) return bundled
    return middleEllipsis(name, 40)
}

private fun middleEllipsis(text: String, keep: Int): String {
    if (text.length <= keep) return text
    val head = keep / 2
    val tail = keep - head - 1
    return text.take(head) + "…" + text.takeLast(tail)
}

/**
 * C4: kernel facts as a block an owner can audit - each row is followed by the file
 * or probe it came from, so "SUSFS: loaded" can be checked instead of trusted.
 */
@Composable
internal fun KernelFactsPanel(facts: KernelFacts, modifier: Modifier = Modifier) {
    WorkspacePanel(modifier) {
        WorkspaceLabel(
            stringResource(R.string.install_kernel_facts),
            stringResource(R.string.install_kernel_facts_detail),
        )
        facts.rows().forEach { fact ->
            WorkspaceFact(fact.label, fact.value, selectable = true)
            Text(
                fact.source,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
