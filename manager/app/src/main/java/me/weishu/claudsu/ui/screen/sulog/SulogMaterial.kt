package me.weishu.claudsu.ui.screen.sulog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CheckableDropdownMenuItem
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.ScrollToTopOnChange
import me.weishu.claudsu.ui.component.material.ExpressiveScaffold
import me.weishu.claudsu.ui.component.material.LocalListItemShapes
import me.weishu.claudsu.ui.component.material.SegmentedColumn
import me.weishu.claudsu.ui.component.material.SegmentedDropdownItem
import me.weishu.claudsu.ui.component.material.SegmentedListItem
import me.weishu.claudsu.ui.component.material.TonalCard
import me.weishu.claudsu.ui.component.material.expressiveTopAppBarColors
import me.weishu.claudsu.ui.component.statustag.StatusTag
import me.weishu.claudsu.ui.util.SulogEntry
import me.weishu.claudsu.ui.util.SulogEventFilter
import me.weishu.claudsu.ui.workspace.probe

@Composable
fun SulogScreenMaterial(
    state: SulogScreenState,
    actions: SulogActions,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val pullToRefreshState = rememberPullToRefreshState()
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    val fileSelector = buildSulogFileSelector(state.files, state.selectedFilePath)
    var selectedEntry by remember { mutableStateOf<SulogEntry?>(null) }
    var showFilterMenu by remember { mutableStateOf(false) }
    var localSearchText by remember { mutableStateOf(state.searchText) }

    LaunchedEffect(state.searchText) {
        localSearchText = state.searchText
    }

    if (selectedEntry != null) {
        SulogDetailDialog(
            entry = selectedEntry!!,
            onDismiss = { selectedEntry = null },
        )
    }

    val snackbarHostState = remember { SnackbarHostState() }

    ExpressiveScaffold(
        // UI-DEFECTS D-04: the previous root had no background at all, so the page
        // inherited whatever the previous destination left on screen. Paint the theme
        // background ourselves *and* tell the Scaffold about it, so no code path can
        // produce a translucent SU log page again.
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.background)
            .then(probe("sulog.page")),
        topBar = {
            SulogTopBar(
                title = stringResource(R.string.settings_sulog),
                searchText = localSearchText,
                onSearchTextChange = {
                    localSearchText = it
                    actions.onSearchTextChange(it)
                },
                onClearClick = {
                    localSearchText = ""
                    actions.onSearchTextChange("")
                },
                onBack = actions.onBack,
                onClean = actions.onCleanFile,
                onFilters = { showFilterMenu = true },
                scrollBehavior = scrollBehavior,
                menu = {
                    DropdownMenuPopup(
                        expanded = showFilterMenu,
                        onDismissRequest = { showFilterMenu = false },
                    ) {
                        val filters = SulogEventFilter.entries
                        DropdownMenuGroup(shapes = MenuDefaults.groupShapes()) {
                            filters.forEachIndexed { index, filter ->
                                CheckableDropdownMenuItem(
                                    text = { Text(sulogFilterLabel(filter)) },
                                    checked = filter in state.selectedFilters,
                                    checkedLeadingIcon = {
                                        Icon(
                                            Icons.Filled.Check,
                                            modifier = Modifier.size(MenuDefaults.LeadingIconSize),
                                            contentDescription = null,
                                        )
                                    },
                                    onCheckedChange = {
                                        haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                                        actions.onToggleFilter(filter)
                                    },
                                    shapes = MenuDefaults.itemShape(index = index, count = filters.size),
                                )
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        containerColor = colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        PullToRefreshBox(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            isRefreshing = state.isLoading || state.isRefreshing,
            onRefresh = {
                haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                actions.onRefresh()
            },
            state = pullToRefreshState,
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(
                    modifier = Modifier.align(Alignment.TopCenter),
                    isRefreshing = state.isLoading || state.isRefreshing,
                    state = pullToRefreshState,
                )
            },
        ) {
            val latestEntries = rememberUpdatedState(state.visibleEntries)
            ScrollToTopOnChange(
                listState,
                state.selectedFilters,
                state.selectedFilePath,
            ) { latestEntries.value }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp),
            ) {
                item {
                    SulogStatusSection(state, actions)
                }

                item {
                    Box(modifier = Modifier.padding(bottom = 16.dp)) {
                        SegmentedColumn(
                            content = listOf {
                                SegmentedDropdownItem(
                                    title = stringResource(R.string.sulog_log_files),
                                    items = fileSelector.items,
                                    enabled = fileSelector.items.isNotEmpty(),
                                    selectedIndex = fileSelector.selectedIndex,
                                    onItemSelected = { index ->
                                        state.files.getOrNull(index)?.let { file ->
                                            actions.onSelectFile(file.path)
                                        }
                                    }
                                )
                            },
                        )
                    }
                }

                sulogEntriesSection(
                    entries = state.visibleEntries,
                    errorMessage = state.errorMessage,
                    onEntryClick = { selectedEntry = it },
                )

                item {
                    Spacer(
                        Modifier.height(
                            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
                                    WindowInsets.captionBar.asPaddingValues().calculateBottomPadding() +
                                    16.dp
                        )
                    )
                }
            }
        }
    }
}

/**
 * Corner geometry for one row of the log group.
 *
 * `SegmentedItem(index, count)` hands Material3's own `ListItemDefaults.segmentedShapes`,
 * and outside corners come from the active theme's shape scale. The COUI skin maps
 * `Shapes.extraSmall` and `Shapes.small` to a 100.dp pill, so a tall log row would be drawn
 * as a stadium: the pill's arc then clips the title's first glyph and the last badge, which
 * is exactly the "badge row is cut by the card edge" symptom reported on device. The
 * segmented list component in this app already describes the same group as 24.dp outside /
 * 6.dp inside (see its `SegmentedOuterRadius` / `SegmentedInnerRadius`), so the page pins
 * those values instead of inheriting a theme-dependent radius.
 */
@Composable
private fun sulogItemShapes(index: Int, count: Int): ListItemShapes {
    val outer = 24.dp
    val inner = 6.dp
    val first = index == 0
    val last = index == count - 1
    val shape = RoundedCornerShape(
        topStart = if (first) outer else inner,
        topEnd = if (first) outer else inner,
        bottomStart = if (last) outer else inner,
        bottomEnd = if (last) outer else inner,
    )
    return ListItemDefaults.segmentedShapes(index, count).copy(shape = shape)
}

private fun LazyListScope.sulogEntriesSection(
    entries: List<SulogEntry>,
    errorMessage: String?,
    onEntryClick: (SulogEntry) -> Unit,
) {
    when {
        errorMessage != null -> item {
            Box(modifier = probe("sulog.error")) {
                SulogMessageCard(
                    modifier = Modifier.fillParentMaxWidth(),
                    title = stringResource(R.string.sulog_failed_to_load),
                    summary = errorMessage,
                )
            }
        }

        // Nothing to show. A copy for "no entries" is still missing from res/values
        // (only sulog_failed_to_load / sulog_unsupported_title exist), so this branch
        // deliberately renders no card instead of inventing user-visible English.
        entries.isEmpty() -> Unit

        else -> {
            itemsIndexed(entries, key = { index, entry -> "$index-${entry.key}" }) { index, entry ->
                CompositionLocalProvider(
                    LocalListItemShapes provides sulogItemShapes(index, entries.size)
                ) {
                    SegmentedListItem(
                        // UI-DEFECTS D-02: the row height is *derived* from its slots
                        // (M3 SegmentedListItem measures headline + supporting), never
                        // pinned to a fixed value, so title, command, timestamp and the
                        // badge row stack instead of overlapping at any font scale.
                        modifier = probe("sulog.entry.$index.card").then(
                            if (index < entries.lastIndex) {
                                Modifier.padding(bottom = 2.dp)
                            } else {
                                Modifier
                            }
                        ),
                        onClick = { onEntryClick(entry) },
                        headlineContent = {
                            Box(modifier = probe("sulog.entry.$index.title")) {
                                // Gate 4: the row must be at least 1.2× its own font size.
                                // The COUI skin's list headline arrives 16 sp on an 18 sp line
                                // box, which measured 18.0 dp against the 19.2 dp floor, so the
                                // line height is lifted here instead of leaving the row tight.
                                val base = androidx.compose.material3.LocalTextStyle.current
                                val floor = if (base.fontSize.isSp) base.fontSize.value * 1.25f else 0f
                                val titleStyle = if (!base.lineHeight.isSp || base.lineHeight.value < floor) {
                                    base.copy(lineHeight = floor.sp)
                                } else {
                                    base
                                }
                                Text(
                                    text = sulogEntryTitle(entry),
                                    style = titleStyle,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        supportingContent = {
                            // 2 dp of real space between the headline slot and this column:
                            // M3 measures the two slots flush, so at fontScale 2.0 the title's
                            // bottom row and the command's top row touch (0.0 dp overlap).
                            Column(
                                modifier = Modifier.padding(top = 2.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                sulogEntryDescription(entry)?.let {
                                    Box(modifier = probe("sulog.entry.$index.desc")) {
                                        Text(
                                            it,
                                            style = typography.bodySmall,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                entry.timestampText?.let {
                                    Box(modifier = probe("sulog.entry.$index.meta")) {
                                        Text(
                                            it,
                                            style = typography.labelMediumEmphasized,
                                            color = colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                // D-03: FlowRow so a long badge set wraps onto a second
                                // line and grows the row instead of being clipped by the
                                // card's bottom edge (the old plain Row overflowed).
                                Box(modifier = probe("sulog.entry.$index.tags")) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        val colors = listOf(
                                            colorScheme.primary to colorScheme.onPrimary,
                                            colorScheme.secondary to colorScheme.onSecondary,
                                            colorScheme.tertiary to colorScheme.onTertiary,
                                        )
                                        sulogEntrySummaryTags(entry).forEachIndexed { tagIndex, tag ->
                                            val (bg, fg) = colors.getOrElse(tagIndex) { colors.last() }
                                            StatusTag(label = tag, backgroundColor = bg, contentColor = fg)
                                        }
                                    }
                                }
                            }
                        },
                        trailingContent = {
                            sulogEntryStatus(entry)?.let {
                                Text(text = it, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        },
                    )
                }
            }
        }
    }
}

/**
 * UI-DEFECTS D-06: the shared `SearchAppBar` InputField has no placeholder slot at all,
 * so the SU log search rendered as an empty white pill. The resource tree is owned
 * elsewhere and still has no `sulog_search_hint`, so the text lives here for now.
 *
 * TODO(res-owner): add `sulog_search_hint` to values/values-zh and swap this constant
 * for `stringResource`.
 */
private const val SulogSearchHint = "PID, UID or command"

@Composable
private fun SulogTopBar(
    title: String,
    searchText: String,
    onSearchTextChange: (String) -> Unit,
    onClearClick: () -> Unit,
    onBack: () -> Unit,
    onClean: () -> Unit,
    onFilters: () -> Unit,
    scrollBehavior: TopAppBarScrollBehavior,
    menu: @Composable () -> Unit,
) {
    Surface(color = colorScheme.surfaceContainer) {
        Column(modifier = Modifier.fillMaxWidth()) {
            TopAppBar(
                title = { Text(title) },
                modifier = probe("sulog.titlebar"),
                colors = expressiveTopAppBarColors(),
                navigationIcon = {
                    // UI-DEFECTS D-06: the shared TopBarBackButton fills its container
                    // with surfaceContainerHighest, which the COUI palette resolves to
                    // pure white -> the white disc in the user screenshot. A bare 48dp
                    // IconButton keeps the touch target and drops the disc.
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .then(probe("sulog.back")),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = null,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onClean,
                        modifier = probe("sulog.clean"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteSweep,
                            contentDescription = stringResource(R.string.sulog_clean_title),
                        )
                    }
                    IconButton(
                        onClick = onFilters,
                        modifier = probe("sulog.filter"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FilterList,
                            contentDescription = stringResource(R.string.sulog_filter_title),
                        )
                    }
                    menu()
                },
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                scrollBehavior = scrollBehavior,
            )
            SulogSearchField(
                value = searchText,
                onValueChange = onSearchTextChange,
                onClearClick = onClearClick,
            )
        }
    }
}

@Composable
private fun SulogSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    onClearClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp)
            .padding(bottom = 13.dp)
            .then(probe("sulog.search")),
        color = colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(28.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
            )
            Box(modifier = Modifier.weight(1f)) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = typography.bodyLarge.copy(color = colorScheme.onSurface),
                    singleLine = true,
                    cursorBrush = SolidColor(colorScheme.primary),
                    decorationBox = { innerTextField ->
                        if (value.isEmpty()) {
                            Box(modifier = probe("sulog.search_hint")) {
                                Text(
                                    text = SulogSearchHint,
                                    style = typography.bodyLarge,
                                    color = colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        innerTextField()
                    },
                )
            }
            if (value.isNotEmpty()) {
                IconButton(
                    onClick = onClearClick,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.close),
                    )
                }
            }
        }
    }
}

@Composable
private fun SulogStatusSection(
    state: SulogScreenState,
    actions: SulogActions,
) {
    when (state.sulogStatus) {
        "unsupported" -> {
            WarningCard(text = stringResource(R.string.sulog_unsupported_title))
        }

        "managed" -> {
            WarningCard(text = stringResource(R.string.feature_status_managed_summary))
        }

        "forced" -> {
            WarningCard(text = stringResource(R.string.feature_status_forced_summary))
        }

        // Not the same as "unsupported": the daemon never answered, so the Enable
        // button below would be a guess. Say which one it is.
        "unknown" -> {
            WarningCard(text = stringResource(R.string.feature_status_unknown_summary))
        }

        "supported" if !state.isSulogEnabled -> {
            WarningCard(
                text = stringResource(R.string.sulog_disabled_title),
                action = {
                    Button(
                        onClick = actions.onEnableSulog,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.error,
                            contentColor = colorScheme.onError,
                        ),
                    ) {
                        Text(stringResource(R.string.sulog_enable_action))
                    }
                },
            )
        }

        else -> Unit
    }
}

@Composable
private fun SulogMessageCard(
    modifier: Modifier,
    title: String,
    summary: String? = null,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = colorScheme.onSurfaceVariant)
            if (summary != null) {
                Text(
                    summary,
                    color = colorScheme.onSurfaceVariant,
                    fontSize = typography.bodySmall.fontSize,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun WarningCard(
    text: String,
    action: (@Composable () -> Unit)? = null,
) {
    TonalCard(
        modifier = Modifier.padding(bottom = 16.dp),
        containerColor = colorScheme.errorContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp, horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            action?.invoke()
        }
    }
}

@Composable
internal fun SulogDetailDialog(
    entry: SulogEntry,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.then(probe("sulog.detail")),
        title = {
            Box(modifier = probe("sulog.detail.title")) {
                Text(sulogEntryTitle(entry))
            }
        },
        text = {
            Box(modifier = probe("sulog.detail.text")) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    SelectionContainer {
                        Text(
                            text = sulogEntryDetailText(entry),
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Box(modifier = probe("sulog.detail.ok")) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        },
    )
}
