package me.weishu.claudsu.ui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.Natives
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.glass.GlassChoice
import me.weishu.claudsu.ui.component.liquidmenu.LiquidMenu
import me.weishu.claudsu.ui.component.liquidmenu.LiquidMenuItem
import me.weishu.claudsu.ui.component.material.SendLogBottomSheet
import me.weishu.claudsu.ui.component.uninstalldialog.UninstallDialog
import me.weishu.claudsu.ui.icon.IconPickerDialog
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.navigation3.Route
import me.weishu.claudsu.ui.screen.settings.SettingsScreenActions
import me.weishu.claudsu.ui.screen.settings.SettingsUiState
import me.weishu.claudsu.ui.component.material.ExpressiveDivider
import me.weishu.claudsu.ui.component.material.ExpressiveSecondaryButton

@Composable
fun WorkspacePreferences(state: SettingsUiState, actions: SettingsScreenActions, bottom: Dp) {
    // Natives.isFullFeatured() reads two JNI properties, so it stays outside the body: the
    // render harness has no native library to answer it, while every row below only needs
    // the resulting boolean.
    WorkspacePreferencesBody(state, actions, bottom, fullFeatured = Natives.isFullFeatured(),
        compatibilityContent = { RootCompatibilityPanel() })
}

/** The preferences page without any JNI or ViewModel dependency, so it can be rendered. */
@Composable
internal fun WorkspacePreferencesBody(
    state: SettingsUiState,
    actions: SettingsScreenActions,
    bottom: Dp,
    fullFeatured: Boolean,
    compatibilityContent: @Composable () -> Unit = { RootCompatibilityPanelBody() },
) {
    var logs by rememberSaveable { mutableStateOf(false) }
    var uninstall by rememberSaveable { mutableStateOf(false) }
    var iconPicker by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val navigator = LocalNavigator.current
    val valid = fullFeatured
    UninstallDialog(uninstall, onDismissRequest = { uninstall = false })
    if (iconPicker) {
        IconPickerDialog(
            selected = state.appIcon,
            onDismiss = { iconPicker = false },
            onPick = {
                actions.onSetAppIcon(it)
                iconPicker = false
            },
        )
    }
    if (logs) SendLogBottomSheet(onDismiss = { logs = false }, snackbarHostState = snackbar)
    Box(Modifier.fillMaxSize().then(probe("prefs.page"))) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 22.dp, end = 22.dp, bottom = bottom + 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "title") { Box(Modifier.then(probe("prefs.title"))) { WorkspaceTitle(stringResource(R.string.ws_preferences_title), stringResource(R.string.ws_preferences_hint), "04 / PREFERENCES") } }
            item(key = "builtin_zygisk") {
                Box(Modifier.then(probe("prefs.panel.zygisk"))) {
                    WorkspacePanel {
                    // The engine has its own page now: toggles, runtime rows and the
                    // modules it loaded this boot do not fit in a preferences row.
                    WorkspaceAction(
                        stringResource(R.string.builtin_zygisk_title),
                        stringResource(R.string.builtin_zygisk_page_summary),
                    ) { navigator.push(Route.Zygisk) }
                    ExpressiveDivider()
                    WorkspaceAction(
                        stringResource(R.string.keybox_title),
                        stringResource(R.string.keybox_summary),
                    ) { navigator.push(Route.Keybox) }
                    }
                }
            }

            item(key = "root_compatibility") {
                WorkspacePanel {
                    WorkspaceCollapsible(stringResource(R.string.root_compatibility_title),
                        stringResource(R.string.root_compatibility_short)) { compatibilityContent() }
                }
            }
            item(key = "appearance") {
                WorkspacePanel {
                    // The picker offers the renderers and the themes in one row, exactly as
                    // the settings screen does: storage indices never move, so `choiceOf`
                    // decides what is highlighted and `PICKER_INDICES` decides what is shown.
                    // Offering only Miuix/Material here (as this row used to) made the
                    // FlClash theme unreachable from the page that actually renders.
                    val labels = listOf(
                        UiMode.Miuix.name,
                        UiMode.Material.name,
                        stringResource(R.string.settings_ui_mode_glass),
                        stringResource(R.string.settings_ui_mode_flclash),
                        stringResource(R.string.settings_ui_mode_coui),
                    )
                    val offered = UiSkin.PICKER_INDICES
                    WorkspaceChoice(
                        stringResource(R.string.settings_ui_mode),
                        stringResource(R.string.settings_ui_mode_summary),
                        offered.map { labels[it] },
                        offered.indexOf(UiSkin.choiceOf(state.uiMode, state.uiSkin)).coerceAtLeast(0),
                        true,
                    ) { position -> actions.onSetUiModeIndex(offered[position]) }
                    ExpressiveDivider()
                    WorkspaceAction(stringResource(R.string.settings_theme), stringResource(R.string.ws_appearance_hint), onClick = actions.onOpenTheme)
                    ExpressiveDivider()
                    // Fifteen icons ship inside the app; the launcher entry is what changes,
                    // not the artwork in the title bar. See ui/icon/AppIcons.kt.
                    WorkspaceAction(
                        stringResource(R.string.settings_app_icon),
                        stringResource(R.string.settings_app_icon_summary),
                    ) { iconPicker = true }
                    ExpressiveDivider()
                    WorkspaceAction(stringResource(R.string.settings_profile_template), stringResource(R.string.settings_profile_template_summary), valid, actions.onOpenProfileTemplate)
                }
            }
            item(key = "updates_label") { WorkspaceLabel(stringResource(R.string.ws_update_settings)) }
            item(key = "updates") {
                WorkspacePanel {
                    WorkspaceToggle(stringResource(R.string.settings_check_update), stringResource(R.string.settings_check_update_summary), state.checkUpdate, onChange = actions.onSetCheckUpdate)
                    ExpressiveDivider()
                    WorkspaceToggle(stringResource(R.string.settings_module_check_update), stringResource(R.string.settings_check_update_summary), state.checkModuleUpdate, valid, actions.onSetCheckModuleUpdate)
                }
            }
            if (valid) {
                item(key = "root_label") { WorkspaceLabel(stringResource(R.string.ws_root_features)) }
                item(key = "root_features") {
                    WorkspacePanel {
                        val modes = listOf(stringResource(R.string.settings_mode_enable_by_default), stringResource(R.string.settings_mode_disable_until_reboot), stringResource(R.string.settings_mode_disable_always))
                        WorkspaceChoice(stringResource(R.string.settings_sucompat), featureSummary(state.suCompatStatus, stringResource(R.string.settings_sucompat_summary)), modes, state.suCompatMode, state.suCompatStatus == "supported", actions.onSetSuCompatMode)
                        ExpressiveDivider()
                        WorkspaceFeature(stringResource(R.string.settings_kernel_umount), stringResource(R.string.settings_kernel_umount_summary), state.kernelUmountStatus, state.isKernelUmountEnabled, actions.onSetKernelUmountEnabled)
                        ExpressiveDivider()
                        WorkspaceFeature(stringResource(R.string.settings_selinux_hide), stringResource(R.string.settings_selinux_hide_summary), state.selinuxHideStatus, state.isSelinuxHideEnabled, actions.onSetSelinuxHideEnabled)
                        ExpressiveDivider()
                        WorkspaceFeature(stringResource(R.string.settings_sulog), stringResource(R.string.settings_sulog_summary), state.sulogStatus, state.isSulogEnabled, actions.onSetSulogEnabled)
                    }
                }
                item(key = "kernel_center") {
                    // One door for every kernel-side extension: SUSFS, the boot-state
                    // spoof, the concealment list and the debug switches all live there
                    // now. Keeping copies here meant two switches for one value, and the
                    // copy on this page was the one that could not see the kernel's
                    // answer.
                    WorkspacePanel {
                        WorkspaceAction(
                            stringResource(R.string.kernel_center_open),
                            stringResource(R.string.kernel_center_open_summary),
                        ) { navigator.push(Route.KernelCenter) }
                    }
                }
                item(key = "security_center") {
                    // The console used to sit in the access page, next to the app list, which
                    // is not where a policy is decided. Policies and the partition baseline
                    // live here; what a patch may write is decided on the install page.
                    WorkspacePanel {
                        WorkspaceAction(
                            stringResource(R.string.security_center_open),
                            stringResource(R.string.security_center_open_summary),
                        ) { navigator.push(Route.SecurityCenter) }
                    }
                }
                item(key = "bridge_label") { WorkspaceLabel(stringResource(R.string.ws_bridge)) }
                item(key = "bridge") {
                    WorkspacePanel {
                        WorkspaceFeature(stringResource(R.string.settings_adb_root), stringResource(R.string.settings_adb_root_summary), state.adbRootStatus, state.isAdbRootEnabled, actions.onSetAdbRootEnabled)
                        ExpressiveDivider()
                        WorkspaceFeature(stringResource(R.string.settings_shell_su_adb_only), stringResource(R.string.settings_shell_su_adb_only_summary), state.shellSuAdbOnlyStatus, state.isShellSuAdbOnlyEnabled, actions.onSetShellSuAdbOnlyEnabled)
                        ExpressiveDivider()
                        WorkspaceToggle(stringResource(R.string.settings_umount_modules_default), stringResource(R.string.settings_umount_modules_default_summary), state.isDefaultUmountModules, onChange = actions.onSetDefaultUmountModules)
                    }
                }
                item(key = "advanced_label") { WorkspaceLabel(stringResource(R.string.ws_advanced)) }
                item(key = "advanced") {
                    WorkspacePanel {
                        WorkspaceToggle(stringResource(R.string.enable_web_debugging), stringResource(R.string.enable_web_debugging_summary), state.enableWebDebugging, onChange = actions.onSetEnableWebDebugging)
                        ExpressiveDivider()
                        WorkspaceToggle(stringResource(R.string.settings_soft_reboot), stringResource(R.string.settings_soft_reboot_summary), state.isLateLoadMode || state.useSoftReboot, !state.isLateLoadMode, actions.onSetUseSoftReboot)
                    }
                }
            } else item(key = "no_root") { WorkspaceNotice(stringResource(R.string.ws_controls_unavailable)) }
            item(key = "maintenance_label") { WorkspaceLabel(stringResource(R.string.ws_maintenance)) }
            item(key = "maintenance") {
                Box(Modifier.then(probe("prefs.panel.maintenance"))) {
                    WorkspacePanel {
                    WorkspaceAction(stringResource(R.string.send_log), stringResource(R.string.ws_log_export_hint)) { logs = true }
                    ExpressiveDivider()
                    WorkspaceAction(stringResource(R.string.about), stringResource(R.string.ws_about_hint), onClick = actions.onOpenAbout)
                    if (state.isLkmMode) {
                        ExpressiveDivider()
                        WorkspaceAction(stringResource(R.string.settings_uninstall), stringResource(R.string.ws_uninstall_hint), !state.isLateLoadMode) { uninstall = true }
                    }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.padding(bottom = bottom))
    }
}

@Composable
fun WorkspaceChoice(title: String, summary: String, choices: List<String>, selected: Int, enabled: Boolean = true, onSelect: (Int) -> Unit) {
    // A dropdown menu is drawn by the platform popup, which cannot be made of glass - it would
    // float outside the sampled layer. The glass skin shows the same choice as a segmented
    // control instead: same callback, same selection, one tap fewer.
    if (LocalUiSkin.current == UiSkin.Glass) {
        GlassChoice(title, summary, choices, selected, enabled, onSelect)
        return
    }
    // COUI draws its own menu. LiquidMenu is the glass skin's surface: it has no backdrop and
    // its pane is translucent, so under COUI the list underneath showed through and the menu
    // landed on top of the card. This branch is anchored to the trigger and opaque.
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiChoice(title, summary, choices, selected, enabled, onSelect)
        return
    }
    // Do not use Miuix's OverlayDropdownPreference here. It is rendered by the screen-level
    // popupHost, and a number of the workspace scaffolds intentionally have no host. Keeping
    // the choices in the layout makes the control work on every Miuix screen and avoids a
    // tap target that changes state without showing its menu.
    if (LocalUiMode.current == UiMode.Miuix) {
        var expanded by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            top.yukonga.miuix.kmp.preference.ArrowPreference(
                title = title,
                summary = "${summary}\n${choices.getOrElse(selected) { "—" }}",
                onClick = { if (enabled) expanded = !expanded },
                modifier = Modifier.alpha(if (enabled) 1f else .45f),
            )
            if (expanded) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 4.dp)) {
                    choices.forEachIndexed { index, choice ->
                        top.yukonga.miuix.kmp.preference.ArrowPreference(
                            title = choice,
                            summary = if (index == selected) "✓" else "",
                            onClick = { if (enabled) { expanded = false; onSelect(index) } },
                            modifier = Modifier.alpha(if (enabled) 1f else .45f),
                        )
                    }
                }
            }
        }
        return
    }
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            // ButtonDefaults.MinHeight is 40 dp, which is below the 48 dp touch-target gate
            // this project audits every clickable element against, so the floor is raised here.
            ExpressiveSecondaryButton(
                text = choices.getOrElse(selected) { "—" },
                onClick = { expanded = true },
                modifier = Modifier.heightIn(min = 48.dp),
                enabled = enabled,
            )
            // Every expand-on-tap control in the app is this one menu, so the fold and unfold
            // behave the same wherever it appears. The trigger stays a plain button: the menu
            // is a popup that grows out of it.
            LiquidMenu(
                expanded = expanded,
                onDismiss = { expanded = false },
                items = choices.mapIndexed { index, choice ->
                    LiquidMenuItem(
                        label = choice,
                        enabled = enabled,
                        onClick = { expanded = false; onSelect(index) },
                    )
                },
            )
        }
    }
}

@Composable
private fun WorkspaceFeature(title: String, summary: String, status: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    WorkspaceToggle(title, featureSummary(status, summary), checked, status == "supported", onChange)
}

@Composable
private fun featureSummary(status: String, fallback: String): String = when (status) {
    "unsupported" -> stringResource(R.string.feature_status_unsupported_summary)
    "managed" -> stringResource(R.string.feature_status_managed_summary)
    "forced" -> stringResource(R.string.feature_status_forced_summary)
    "supported" -> fallback
    // The daemon never answered. Saying so is better than an endless "Loading…":
    // one of these two tells the user to do something, the other does not.
    "unknown" -> stringResource(R.string.feature_status_unknown_summary)
    else -> stringResource(R.string.ws_feature_loading)
}

/**
 * The COUI answer to "pick one of these": a trigger button and an opaque pane that opens on the
 * side of the button with room for it.
 *
 * The pane is a dialog because that is the only way to get a scrim and an outside tap in Compose
 * without a popup host. Its position comes from the trigger's own bounds, so it can be placed
 * above the button when the list is near the bottom of the screen - never on top of it.
 */
@Composable
internal fun CouiChoice(
    title: String,
    summary: String,
    choices: List<String>,
    selected: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    initiallyExpanded: Boolean = false,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    var triggerTop by remember { mutableStateOf(0f) }
    var triggerBottom by remember { mutableStateOf(0f) }
    val density = LocalDensity.current

    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ExpressiveSecondaryButton(
            text = choices.getOrElse(selected) { "—" },
            onClick = { expanded = true },
            modifier = Modifier
                .heightIn(min = 48.dp)
                .onGloballyPositioned {
                    val origin = it.positionInRoot()
                    triggerTop = origin.y
                    triggerBottom = origin.y + it.size.height
                }
                .then(probe("choice.coui.trigger")),
            enabled = enabled,
        )
    }

    if (!expanded) return
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val gap = 8.dp
    val panelHeight = (48.dp * choices.size + 16.dp).coerceAtMost(screenHeight * 0.5f)
    val top = with(density) { triggerTop.toDp() }
    val bottom = with(density) { triggerBottom.toDp() }
    val above = top - gap - panelHeight
    val y = if (bottom + gap + panelHeight <= screenHeight) bottom + gap else above.coerceAtLeast(16.dp)

    Dialog(
        onDismissRequest = { expanded = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.32f))
                    .testTag("choice.coui.scrim")
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { expanded = false },
            )
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset { IntOffset(24.dp.roundToPx(), y.roundToPx()) }
                    .width(screenWidth - 48.dp)
                    .heightIn(max = panelHeight)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .verticalScroll(rememberScrollState())
                    .then(probe("choice.coui.panel")),
            ) {
                choices.forEachIndexed { index, choice ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable {
                                expanded = false
                                onSelect(index)
                            }
                            .then(probe("choice.coui.row_$index"))
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = choice,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                        )
                        if (index == selected) Text("✓", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
