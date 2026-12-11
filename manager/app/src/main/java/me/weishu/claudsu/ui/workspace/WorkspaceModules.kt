package me.weishu.claudsu.ui.workspace

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import me.weishu.claudsu.R
import me.weishu.claudsu.data.model.Module
import me.weishu.claudsu.data.model.ModuleUpdateInfo
import me.weishu.claudsu.data.repository.isSoftRebootPreferred
import me.weishu.claudsu.ui.component.ObserveAsEvents
import me.weishu.claudsu.ui.component.dialog.rememberConfirmDialog
import me.weishu.claudsu.ui.screen.module.*
import me.weishu.claudsu.ui.theme.LocalModuleDescriptionMaxLines
import me.weishu.claudsu.ui.util.RootImpl
import me.weishu.claudsu.ui.util.reboot
import me.weishu.claudsu.ui.component.material.ExpressiveTextField
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton
import me.weishu.claudsu.ui.component.material.ExpressiveButton
import me.weishu.claudsu.ui.component.material.ExpressiveDialog
import me.weishu.claudsu.ui.component.material.ExpressiveDivider
import me.weishu.claudsu.ui.component.material.ExpressiveSecondaryButton
import me.weishu.claudsu.ui.component.material.ExpressiveSwitch

@Composable
fun WorkspaceModules(state: ModuleUiState, actions: ModuleActions, events: Flow<ModuleEffect>, bottom: Dp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var snackbarJob by remember { mutableStateOf<Job?>(null) }
    val shortcut = rememberModuleShortcutState(context)
    var shortcutVisible by remember { mutableStateOf(false) }
    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { shortcut.updateIconUri(it?.toString()) }
    val installer = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty() && state.installButtonVisible) actions.onOpenFlash(uris)
    }
    val confirmState = state.confirmDialogState
    val confirm = rememberConfirmDialog(
        onConfirm = {
            when (val request = confirmState?.request) {
                is ModuleConfirmRequest.Uninstall -> actions.onUninstallModule(request.module)
                is ModuleConfirmRequest.Update -> actions.onConfirmUpdate(request)
                null -> Unit
            }
        }, onDismiss = actions.onDismissConfirmRequest,
    )
    LaunchedEffect(confirmState) {
        confirmState?.let { confirm.showConfirm(it.title, it.content, it.markdown, it.html, it.confirm, it.dismiss, it.restricted) }
    }
    val rebootLabel = stringResource(R.string.reboot)
    ObserveAsEvents(events) { event ->
        when (event) {
            is ModuleEffect.Toast -> Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
            is ModuleEffect.SnackBar -> {
                snackbarJob?.cancel()
                snackbar.currentSnackbarData?.dismiss()
                snackbarJob = scope.launch {
                    if (snackbar.showSnackbar(event.message, rebootLabel, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                        reboot(if (isSoftRebootPreferred()) "soft_reboot" else "")
                    }
                }
            }
        }
    }

    WorkspaceModulesBody(
        state = state,
        actions = actions,
        bottom = bottom,
        snackbar = snackbar,
        onInstall = { installer.launch("application/zip") },
        onUpdate = { module, info -> actions.onRequestUpdateConfirmation(module, info) },
        onShortcut = { module, type ->
            shortcut.bindModule(module)
            shortcut.selectType(type)
            shortcutVisible = true
        },
    )

    if (shortcutVisible) {
        ExpressiveDialog(onDismissRequest = { shortcutVisible = false }, title = { Text(stringResource(R.string.module_shortcut_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpressiveTextField(value = shortcut.name, onValueChange = shortcut::updateName, label = stringResource(R.string.module_shortcut_name_label), singleLine = true)
                    ExpressiveTextButton(text = stringResource(R.string.module_shortcut_icon_pick), onClick = { iconPicker.launch("image/*") })
                    ExpressiveTextButton(text = stringResource(R.string.atelier_background_reset), onClick = shortcut::resetIconToDefault)
                    ExpressiveTextButton(text = stringResource(R.string.module_shortcut_copy_scheme), onClick = {
                        shortcut.buildShortcutUrl()?.let { uri ->
                            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("LumiSU", uri))
                            Toast.makeText(context, R.string.module_shortcut_scheme_copied, Toast.LENGTH_SHORT).show()
                        }
                    })
                    if (shortcut.hasExistingShortcut) ExpressiveTextButton(text = stringResource(R.string.module_shortcut_delete), onClick = { shortcut.deleteShortcut(context); shortcutVisible = false })
                }
            },
            confirmButton = { ExpressiveTextButton(text = stringResource(android.R.string.ok), onClick = { shortcut.createShortcut(context); shortcutVisible = false }, enabled = shortcut.name.isNotBlank()) },
            dismissButton = { ExpressiveTextButton(text = stringResource(android.R.string.cancel), onClick = { shortcutVisible = false }) })
    }
}

/**
 * The module list without the activity launchers, the clipboard, the toasts and the dialogs.
 *
 * The split exists so the page can be rendered and measured offline (see
 * `ModulesAuditRenderTest`): everything that needs a real `Activity` - the ZIP picker, the
 * shortcut sheet, the confirm dialog - stays in [WorkspaceModules], and the layout that the
 * geometry gates look at lives here.
 *
 * [probe] names the nodes the audit measures; it defaults to a no-op, so production pays
 * nothing for it.
 */
@Composable
internal fun WorkspaceModulesBody(
    state: ModuleUiState,
    actions: ModuleActions,
    bottom: Dp,
    onInstall: () -> Unit = {},
    onUpdate: (Module, ModuleUpdateInfo) -> Unit = { module, info -> actions.onRequestUpdateConfirmation(module, info) },
    onShortcut: (Module, ShortcutType) -> Unit = { _, _ -> },
    /** Drawn over the list by [WorkspaceModules]; null in a pure layout render. */
    snackbar: SnackbarHostState? = null,
) {
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().then(probe("modules.list")),
            contentPadding = PaddingValues(
                start = WorkspaceMetrics.Gutter,
                end = WorkspaceMetrics.Gutter,
                bottom = bottom + WorkspaceMetrics.BottomBreath + 12.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "title") {
                Box(probe("modules.title")) {
                    WorkspaceTitle(stringResource(R.string.ws_module_title), stringResource(R.string.ws_module_hint), "03 / MODULES") {
                        ExpressiveTextButton(text = stringResource(R.string.ws_catalog), onClick = actions.onOpenRepo)
                    }
                }
            }

            item(key = "toolbar") {
                Row(
                    Modifier.fillMaxWidth().then(probe("modules.toolbar")),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(probe("modules.count")) { WorkspacePill("${state.modules.count { it.enabled }} / ${state.modules.size}", accent = true) }
                    Spacer(Modifier.weight(1f))
                    Box(probe("modules.refresh")) {
                        ExpressiveTextButton(text = stringResource(R.string.ws_refresh), onClick = actions.onRefresh, enabled = !state.isRefreshing)
                    }
                    Box(probe("modules.add")) {
                        ExpressiveButton(text = stringResource(R.string.ws_add_zip), onClick = onInstall, enabled = state.installButtonVisible)
                    }
                }
            }
            if (!state.installButtonVisible) item(key = "blocked") {
                Box(probe("modules.blocked")) {
                    // Three reasons can hide the install button, and they are not the
                    // same reason. Safe mode is ours; a real Magisk is a coexistence
                    // limit; "could not tell which root implementation this is" is a
                    // blind spot in the probe and must not be reported as Magisk.
                    val explained = when {
                        state.isSafeMode -> stringResource(R.string.ws_safe_mode_install)
                        state.rootImpl == RootImpl.Magisk -> stringResource(R.string.ws_magisk_install)
                        else -> stringResource(R.string.ws_unknown_root_install)
                    }
                    WorkspaceNotice(explained, error = true)
                }
            }
            item(key = "search") {
                Box(probe("modules.search")) {
                    WorkspaceSearch(state.searchStatus.searchText, stringResource(R.string.ws_search_modules), actions.onSearchTextChange)
                }
            }
            item(key = "sort") {
                // Two 32 dp M3 chips do not clear the 48 dp touch gate; the row is a scroll strip,
                // not a control, so the chips carry the minimum interactive size instead.
                LazyRow(Modifier.then(probe("modules.sort")), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Box(Modifier.minimumInteractiveComponentSize().then(probe("modules.chip_enabled"))) {
                            FilterChip(state.sortEnabledFirst, actions.onToggleSortEnabledFirst, label = { Text(stringResource(R.string.module_sort_enabled_first)) }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    item {
                        Box(Modifier.minimumInteractiveComponentSize().then(probe("modules.chip_action"))) {
                            FilterChip(state.sortActionFirst, actions.onToggleSortActionFirst, label = { Text(stringResource(R.string.module_sort_action_first)) }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            if (state.isRefreshing) item(key = "loading") {
                Box(Modifier.fillMaxWidth().then(probe("modules.loading"))) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
            val modules = if (state.searchStatus.searchText.isBlank()) state.moduleList else state.searchResults
            if (modules.isEmpty() && state.hasLoaded) item(key = "empty") {
                Box(probe("modules.empty")) { WorkspaceNotice(stringResource(R.string.ws_empty_modules)) }
            }
            itemsIndexed(modules, key = { _, module -> module.id }, contentType = { _, _ -> "workspace-module" }) { index, module ->
                WorkspaceModuleEntry(
                    module = module,
                    updateAvailable = state.updateInfo[module.id]?.downloadUrl.orEmpty().isNotBlank(),
                    actions = actions,
                    index = index,
                    onUpdate = { state.updateInfo[module.id]?.let { onUpdate(module, it) } },
                    onShortcut = { type -> onShortcut(module, type) },
                )
            }
        }
        if (snackbar != null) {
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkspaceModuleEntry(
    module: Module,
    updateAvailable: Boolean,
    actions: ModuleActions,
    index: Int,
    onUpdate: () -> Unit,
    onShortcut: (ShortcutType) -> Unit,
) {
    var expanded by rememberSaveable(module.id) { mutableStateOf(false) }
    var canExpand by remember(module.id) { mutableStateOf(false) }
    val active = module.enabled && !module.remove && !module.update
    WorkspacePanel(Modifier.then(probe("modules.item[$index]"))) {
        ModuleArtworkFrame(module.id) {
            // fillMaxWidth is load-bearing: a wrapping column left a ragged right inset (56 dp measured
            // at 320 dp), so the card's padding was only symmetric by accident.
            Column(
                Modifier.fillMaxWidth().then(probe("modules.item[$index].content")),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (me.weishu.claudsu.ui.theme.LocalInterfaceStyle.current == me.weishu.claudsu.ui.theme.InterfaceStyle.Studio) {
                    Text("EXT / ${module.id}", style = MaterialTheme.typography.labelSmall,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                }
                Row(
                    Modifier.then(probe("modules.item[$index].head")),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.defaultMinSize(minHeight = 28.dp).then(probe("modules.item[$index].name"))) {
                            // Some titleLarge line boxes measure 25.7 dp (1.17×) for 22 sp, under the 1.2×
                            // floor R4 enforces, so the name row reserves 28 dp explicitly.
                            Text(module.name, style = MaterialTheme.typography.titleLarge,
                                textDecoration = if (module.remove) TextDecoration.LineThrough else null)
                        }
                        Box(Modifier.then(probe("modules.item[$index].meta"))) {
                            Text("${module.version} · ${module.author}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Box(Modifier.then(probe("modules.item[$index].switch"))) {
                        ExpressiveSwitch(checked = module.enabled, onCheckedChange = { if (it != module.enabled) actions.onToggleModule(module) }, enabled = !module.update && !module.remove)
                    }
                }
                FlowRow(
                    Modifier.then(probe("modules.item[$index].pills")),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WorkspacePill(module.id)
                    if (module.metamodule) WorkspacePill("META", accent = true)
                    if (module.remove) WorkspacePill(stringResource(R.string.ws_removal_pending), error = true)
                    if (module.update) WorkspacePill(stringResource(R.string.ws_reboot_pending))
                    module.preinitWarning()?.let { WorkspacePill(stringResource(it), error = true) }
                }
                if (module.description.isNotBlank()) {
                    Box(Modifier.then(probe("modules.item[$index].desc"))) {
                        ExpandableDescriptionText(module.description, expanded, LocalModuleDescriptionMaxLines.current,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            onCanExpandChange = { canExpand = it })
                    }
                    // Only a description that was actually cut gets a "more" affordance, and the
                    // affordance keeps a 48 dp touch target even though the text is only 20 dp.
                    if (canExpand) {
                        Box(Modifier.then(probe("modules.item[$index].more"))) {
                            ExpressiveTextButton(text = stringResource(if (expanded) R.string.ws_less else R.string.ws_more), onClick = { expanded = !expanded }, modifier = Modifier.minimumInteractiveComponentSize(), contentPadding = PaddingValues(0.dp))
                        }
                    }
                }
                ExpressiveDivider()
                FlowRow(
                    Modifier.then(probe("modules.item[$index].actions")),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (module.hasWebUi) ExpressiveSecondaryButton(text = "WebUI", onClick = { actions.onOpenWebUi(module) }, enabled = active)
                    if (module.hasActionScript) ExpressiveSecondaryButton(text = stringResource(R.string.action), onClick = { actions.onExecuteModuleAction(module) }, enabled = active)
                    if (updateAvailable) ExpressiveButton(text = stringResource(R.string.module_update), onClick = onUpdate, enabled = !module.remove)
                    ExpressiveTextButton(text = stringResource(if (module.remove) R.string.ws_restore else R.string.ws_remove), onClick = { if (module.remove) actions.onUndoUninstallModule(module) else actions.onRequestUninstallConfirmation(module) }, contentColor = MaterialTheme.colorScheme.error)
                }
                if (module.hasWebUi || module.hasActionScript) FlowRow(Modifier.then(probe("modules.item[$index].shortcuts")), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (module.hasWebUi) ExpressiveTextButton(text = stringResource(R.string.ws_shortcut_web), onClick = { onShortcut(ShortcutType.WebUI) })
                    if (module.hasActionScript) ExpressiveTextButton(text = stringResource(R.string.ws_shortcut_action), onClick = { onShortcut(ShortcutType.Action) })
                }
            }
        }
    }
}
