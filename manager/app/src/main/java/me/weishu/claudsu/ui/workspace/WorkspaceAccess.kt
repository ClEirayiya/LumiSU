package me.weishu.claudsu.ui.workspace

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.AppIconImage
import me.weishu.claudsu.ui.screen.superuser.SuperUserActions
import me.weishu.claudsu.ui.screen.superuser.SuperUserUiState
import me.weishu.claudsu.ui.screen.superuser.GroupedApps
import me.weishu.claudsu.ui.theme.InterfaceStyle
import me.weishu.claudsu.ui.theme.LocalInterfaceStyle
import me.weishu.claudsu.ui.theme.LocalThemeTokens
import me.weishu.claudsu.ui.viewmodel.AppSortType

@Composable
fun WorkspaceAccess(
    state: SuperUserUiState,
    actions: SuperUserActions,
    bottom: Dp,
    initiallyShowingFilters: Boolean = false,
) {
    // The filter card is behind a disclosure; `initiallyShowingFilters` is how a render opens it
    // without a pointer.
    var filters by rememberSaveable { mutableStateOf(initiallyShowingFilters) }
    val query = state.searchStatus.searchText
    val groups = if (query.isBlank()) state.groupedApps else state.searchResults
    Box(Modifier.fillMaxSize().then(probe("access.page"))) {
        LazyColumn(Modifier.fillMaxSize().then(probe("access.list")), contentPadding = PaddingValues(start = WorkspaceMetrics.Gutter, end = WorkspaceMetrics.Gutter, bottom = bottom + WorkspaceMetrics.BottomBreath),
            verticalArrangement = Arrangement.spacedBy(WorkspaceMetrics.Gap)) {
            item(key = "title") {
                Box(Modifier.fillMaxWidth().then(probe("access.title"))) {
                    WorkspaceTitle(stringResource(R.string.ws_access_title), stringResource(R.string.ws_access_hint), "02 / ACCESS") {
                        Box(Modifier.then(probe("access.title_action"))) {
                            WorkspaceTextAction(stringResource(R.string.ws_activity_log)) { actions.onOpenSulog() }
                        }
                    }
                }
            }
            item(key = "search") {
                Box(Modifier.fillMaxWidth().then(probe("access.search"))) {
                    WorkspaceSearch(query, stringResource(R.string.ws_search_apps), actions.onSearchTextChange)
                }
            }
            item(key = "summary") {
                Row(Modifier.fillMaxWidth().then(probe("access.summary")), verticalAlignment = Alignment.CenterVertically) {
                    // `WorkspacePill` takes no modifier, so the box around it does the constraining:
                    // with a plain Spacer(weight) the pill kept its intrinsic width and at 320 dp /
                    // 2.0x it measured past the filters button. weight(fill = false) caps it at the
                    // leftover space and lets the pill ellipsize instead of pushing the actions out.
                    Box(Modifier.weight(1f, fill = false).then(probe("access.summary_pill"))) {
                        WorkspacePill("${state.groupedApps.count { it.anyAllowSu }} · ROOT", accent = true)
                    }
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.then(probe("access.filters_action"))) {
                        WorkspaceTextAction(stringResource(R.string.ws_filters)) { filters = !filters }
                    }
                    Box(Modifier.then(probe("access.refresh_action"))) {
                        WorkspaceTextAction(stringResource(R.string.ws_refresh)) { if (!state.isRefreshing) actions.onRefresh() }
                    }
                }
            }
            if (filters) item(key = "filters") {
                WorkspacePanel(Modifier.then(probe("access.filters")), padded = false) {
                    Box(Modifier.fillMaxWidth().then(probe("access.toggle_system"))) {
                        WorkspaceToggle(stringResource(R.string.ws_system_apps), stringResource(R.string.ws_system_apps_hint), state.showSystemApps, onChange = { actions.onToggleShowSystemApps() })
                    }
                    Box(Modifier.fillMaxWidth().then(probe("access.toggle_primary"))) {
                        WorkspaceToggle(stringResource(R.string.ws_primary_user), stringResource(R.string.ws_primary_user_hint), state.showOnlyPrimaryUserApps, onChange = { actions.onToggleShowOnlyPrimaryUserApps() })
                    }
                    LazyRow(Modifier.fillMaxWidth().then(probe("access.chip_row")), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppSortType.entries.forEach { type ->
                            item(key = type.name) {
                                val label = when (type) {
                                    AppSortType.NAME -> R.string.ws_sort_name
                                    AppSortType.PACKAGE_NAME -> R.string.ws_sort_package
                                    AppSortType.INSTALL_TIME -> R.string.ws_sort_install
                                    AppSortType.UPDATE_TIME -> R.string.ws_sort_update
                                }
                                Box(Modifier.then(probe("access.chip_${type.name.lowercase()}"))) {
                                    WorkspaceChip(text = stringResource(label), selected = state.sortConfig.sortType == type) { actions.onUpdateSortConfig(state.sortConfig.withType(type)) }
                                }
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().then(probe("access.toggle_reverse"))) {
                        WorkspaceToggle(stringResource(R.string.ws_reverse), "", state.sortConfig.reversed, onChange = { actions.onUpdateSortConfig(state.sortConfig.toggleReversed()) })
                    }
                }
            }
            if (state.isRefreshing) item(key = "loading") {
                Box(Modifier.fillMaxWidth().then(probe("access.loading"))) { WorkspaceProgress() }
            }
            state.error?.let { error ->
                item(key = "error") {
                    Box(Modifier.fillMaxWidth().then(probe("access.error_notice"))) {
                        WorkspaceNotice(error.localizedMessage ?: stringResource(R.string.ws_load_error), error = true)
                    }
                }
            }
            if (groups.isEmpty() && state.hasLoaded) item(key = "empty") {
                Box(Modifier.fillMaxWidth().then(probe("access.empty_notice"))) {
                    WorkspaceNotice(stringResource(R.string.ws_empty_apps))
                }
            }
            items(groups, key = { it.uid }, contentType = { "workspace-app" }) { group ->
                WorkspaceAppGroup(group, actions)
            }
        }
    }
}

@Composable
private fun WorkspaceAppGroup(group: GroupedApps, actions: SuperUserActions) {
    var expanded by rememberSaveable(group.uid) { mutableStateOf(false) }
    val uid = group.uid
    WorkspacePanel(Modifier.then(probe("access.app_card_$uid"))) {
        Row(
            Modifier
                .fillMaxWidth()
                // The row's height used to be whatever the 44 dp icon asked for, which the audit
                // measured as 45.3 dp on COUI and 44.0 dp on Material — under the 48 dp minimum a
                // tap target has to meet. The icon stays 44 dp; the row grows to the target.
                .heightIn(min = WorkspaceMetrics.TouchTarget)
                .then(probe("access.app_hit_$uid"))
                .clickable { actions.onOpenProfile(group) },
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (LocalInterfaceStyle.current == InterfaceStyle.Studio) {
                Column(Modifier.width(46.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    AppIconImage(packageInfo = group.primary.packageInfo, label = group.primary.label, modifier = Modifier.size(34.dp))
                    Text(group.uid.toString(), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                }
            } else AppIconImage(packageInfo = group.primary.packageInfo, label = group.primary.label, modifier = Modifier.size(44.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.fillMaxWidth().then(probe("access.app_label_$uid"))) {
                    // A UID can own several apps with a long Chinese owner name; without a cap the
                    // label wrapped to three lines and shoved the pill row down, so the cap is part
                    // of the contract the audit checks (2 lines, ellipsized — the alternative is a
                    // card that grows without bound at 320 dp / 2.0x).
                    Text(
                        group.ownerName ?: group.primary.label,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(Modifier.fillMaxWidth().then(probe("access.app_id_$uid"))) {
                    // Gate 4 again: at fontScale 2.0 this line measured 30.0 dp against the
                    // 31.2 dp floor (26 sp of text on a 15 sp line box), so the line height is
                    // pinned to a ratio here rather than trusting the inherited style.
                    val idBase = MaterialTheme.typography.bodySmall
                    Text(
                        group.primary.displayIdentifier,
                        style = idBase.copy(lineHeight = (idBase.fontSize.value * 1.25f).sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text("↗", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        }
        // `WorkspacePill` takes no modifier, so a pill that does not fit cannot be told to shrink.
        // Three intrinsic-width pills in a plain Row measured the third one past the card at
        // 320 dp / 2.0x (the same failure `WorkspaceInstall` recorded for its own pill row);
        // FlowRow wraps them instead of letting them leave the card.
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            Modifier.fillMaxWidth().then(probe("access.app_pills_$uid")),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WorkspacePill("UID ${group.uid}")
            if (group.anyAllowSu) WorkspacePill("ROOT", accent = true)
            if (group.shouldUmount) WorkspacePill(stringResource(R.string.ws_isolated))
            if (group.anyCustom) WorkspacePill(stringResource(R.string.ws_custom))
        }
        if (group.apps.size > 1) {
            Box(Modifier.then(probe("access.app_members_$uid"))) {
                WorkspaceTextAction(stringResource(R.string.ws_uid_members, group.apps.size)) { expanded = !expanded }
            }
            if (expanded) Column(Modifier.fillMaxWidth().then(probe("access.app_member_rows_$uid")), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                group.apps.forEach { app -> Text("${app.label} · ${app.displayIdentifier}", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}
