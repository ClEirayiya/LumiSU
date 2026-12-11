package me.weishu.claudsu.ui.screen.template

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.ui.component.material.ExpressiveIcon
import me.weishu.claudsu.ui.component.material.ExpressiveIconButton
import me.weishu.claudsu.R
import me.weishu.claudsu.data.model.TemplateInfo
import me.weishu.claudsu.ui.component.material.ExpressivePullToRefresh
import me.weishu.claudsu.ui.component.material.PageTopBar
import me.weishu.claudsu.ui.component.material.ExpressiveScaffold
import me.weishu.claudsu.ui.component.material.SegmentedItem
import me.weishu.claudsu.ui.component.material.SegmentedListItem
import me.weishu.claudsu.ui.component.material.SnackBarHost
import me.weishu.claudsu.ui.component.statustag.StatusTag
import me.weishu.claudsu.ui.workspace.probe
import me.weishu.claudsu.ui.component.material.ExpressiveLoadingIndicator
import me.weishu.claudsu.ui.component.material.ExpressiveButton
import me.weishu.claudsu.ui.component.material.ExpressiveExtendedFab
import me.weishu.claudsu.ui.component.material.ExpressiveDropdownMenu
import me.weishu.claudsu.ui.component.material.ExpressiveMenuItem

/**
 * @author weishu
 * @date 2023/10/20.
 */

@Composable
fun AppProfileTemplateScreenMaterial(
    state: TemplateUiState,
    actions: TemplateActions,
    snackBarHost: SnackbarHostState,
) {
    val haptic = LocalHapticFeedback.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val pullToRefreshState = rememberPullToRefreshState()
    val listState = rememberLazyListState()
    val threshold = with(LocalDensity.current) { 100.dp.toPx() }
    val fabExpanded by remember {
        var lastIndex = 0
        var lastOffset = 0
        var scrollDelta = 0f
        var expanded = true
        derivedStateOf {
            val currentIndex = listState.firstVisibleItemIndex
            val currentOffset = listState.firstVisibleItemScrollOffset
            val delta = if (currentIndex == lastIndex) {
                (currentOffset - lastOffset).toFloat()
            } else if (currentIndex > lastIndex) {
                100f
            } else {
                -100f
            }
            scrollDelta = (scrollDelta + delta).coerceIn(-threshold, threshold)
            lastIndex = currentIndex
            lastOffset = currentOffset
            if (currentIndex == 0) {
                expanded = true
                scrollDelta = 0f
            } else if (expanded && scrollDelta >= threshold) {
                expanded = false
                scrollDelta = 0f
            } else if (!expanded && scrollDelta <= -threshold) {
                expanded = true
                scrollDelta = 0f
            }
            expanded
        }
    }

    ExpressiveScaffold(
        topBar = {
            TopBar(
                onBack = actions.onBack,
                onImport = actions.onImport,
                onExport = actions.onExport,
                scrollBehavior = scrollBehavior
            )
        },
        snackbarHost = { SnackBarHost(hostState = snackBarHost) },
        floatingActionButton = {
            ExpressiveExtendedFab(
                expanded = fabExpanded,
                onClick = actions.onCreateTemplate,
                icon = Icons.Filled.Add,
                text = stringResource(id = R.string.app_profile_template_create),
                modifier = probe("tpl.fab").padding(
                    bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
                            WindowInsets.captionBar.asPaddingValues().calculateBottomPadding(),
                ),
            )
        },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)
    ) { innerPadding ->
        ExpressivePullToRefresh(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            isRefreshing = state.isRefreshing,
            onRefresh = {
                haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                actions.onRefresh(true)
            },
            state = pullToRefreshState,
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(
                    modifier = Modifier.align(Alignment.TopCenter),
                    isRefreshing = state.isRefreshing,
                    state = pullToRefreshState,
                )
            },
        ) {
            val isLoading = state.templateList.isEmpty()

            if (isLoading && !state.isRefreshing) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    if (state.offline) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(text = stringResource(R.string.network_offline), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(12.dp))
                            ExpressiveButton(
                                text = stringResource(R.string.network_retry),
                                onClick = { actions.onRefresh(false) },
                            )
                        }
                    } else {
                        ExpressiveLoadingIndicator()
                    }
                }
            } else {
                val templateList = state.templateList
                val navBars = WindowInsets.navigationBars.asPaddingValues()
                val captionBar = WindowInsets.captionBar.asPaddingValues()
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(probe("tpl.list"))
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    state = listState,
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = 16.dp + 56.dp + 16.dp + navBars.calculateBottomPadding() + captionBar.calculateBottomPadding()
                    ),
                ) {
                    itemsIndexed(templateList) { index, template ->
                        Box(Modifier.then(probe("tpl.item[$index]"))) {
                        SegmentedItem(index = index, count = templateList.size) {
                            TemplateItem(
                                template = template,
                                index = index,
                                onClick = { actions.onOpenTemplate(template) },
                            )
                        }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TemplateItem(
    template: TemplateInfo,
    index: Int,
    onClick: () -> Unit,
) {
    SegmentedListItem(
        onClick = onClick,
        headlineContent = { Text(template.name) },
        supportingContent = {
            Column {
                Text(
                    text = "${template.id}${if (template.author.isEmpty()) "" else "@${template.author}"}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                )
                Text(template.description, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(
                    modifier = Modifier.padding(top = 4.dp).then(probe("tpl.tags[$index]")),
                    // Tags used to butt against each other with zero gap (no arrangement set).
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                ) {
                    StatusTag(
                        label = "UID: ${template.uid}",
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        backgroundColor = MaterialTheme.colorScheme.primary
                    )
                    StatusTag(
                        label = "GID: ${template.gid}",
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        backgroundColor = MaterialTheme.colorScheme.primary
                    )
                    StatusTag(
                        label = template.context,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        backgroundColor = MaterialTheme.colorScheme.primary
                    )
                    if (template.local) {
                        StatusTag(
                            label = "local",
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            backgroundColor = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        StatusTag(
                            label = "remote",
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            backgroundColor = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun TopBar(
    onBack: () -> Unit,
    onImport: () -> Unit = {},
    onExport: () -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null
) {
    val haptic = LocalHapticFeedback.current
    PageTopBar(
        title = stringResource(R.string.settings_profile_template),
        onBack = onBack,
        actions = {
            val menuItems = listOf(
                R.string.app_profile_import_from_clipboard to onImport,
                R.string.app_profile_export_to_clipboard to onExport,
            )

            ExpressiveDropdownMenu(
                items = menuItems.map { (resId, action) ->
                    ExpressiveMenuItem(text = stringResource(id = resId)) {
                        haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                        action()
                    }
                },
            ) {
                ExpressiveIcon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = stringResource(id = R.string.app_profile_import_export)
                )
            }
        },
        scrollBehavior = scrollBehavior,
    )
}
