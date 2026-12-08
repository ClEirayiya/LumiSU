package me.weishu.claudsu.ui.screen.zygisk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.material.ExpressiveScaffold
import me.weishu.claudsu.ui.component.material.TopBarBackButton
import me.weishu.claudsu.ui.component.material.expressiveTopAppBarColors
import me.weishu.claudsu.ui.workspace.probe

/**
 * Nodes are named through the shared [probe] seam (`WorkspaceMetrics.kt`), so the geometry
 * audit measures the page that ships instead of a re-typed copy of it.
 */
@Composable
internal fun ZygiskScreenMaterial(
    state: ZygiskUiState,
    actions: ZygiskScreenActions,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())

    ExpressiveScaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.title) },
                navigationIcon = { TopBarBackButton(onClick = actions.onBack) },
                colors = expressiveTopAppBarColors(),
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .then(probe("zygisk.list"))
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(state.summary, style = MaterialTheme.typography.bodyMedium, modifier = probe("zygisk.summary"))
            }
            item {
                Card(Modifier.fillMaxWidth().then(probe("zygisk.card_switch"))) {
                    Column(Modifier.padding(16.dp).then(probe("zygisk.inset_switch")), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().then(probe("zygisk.row_switch")),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    stringResource(R.string.builtin_zygisk_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(state.runtime, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = state.enabled,
                                enabled = state.toggleEnabled,
                                onCheckedChange = actions.onEnabledChange,
                                modifier = probe("zygisk.switch"),
                            )
                        }
                        if (state.enabled) {
                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth().then(probe("zygisk.row_compat")),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        stringResource(R.string.builtin_zygisk_compatibility),
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        stringResource(R.string.builtin_zygisk_compatibility_summary),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Switch(
                                    checked = state.compatibility,
                                    enabled = state.toggleEnabled,
                                    onCheckedChange = actions.onCompatibilityChange,
                                    modifier = probe("zygisk.switch_compat"),
                                )
                            }
                        }
                        state.notice?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.noticeIsError) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (state.facts.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth().then(probe("zygisk.card_facts"))) {
                        Column(Modifier.padding(16.dp).then(probe("zygisk.inset_facts")), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            state.facts.forEach { (label, value) ->
                                Row(Modifier.fillMaxWidth()) {
                                    Text(
                                        label,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(value, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
            }
            state.staleHint?.let { hint ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Text(
                            hint,
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item {
                Text(
                    state.modulesSection,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
            }
            item {
                Card(Modifier.fillMaxWidth().then(probe("zygisk.card_modules"))) {
                    Column(Modifier.padding(16.dp).then(probe("zygisk.inset_modules")), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.modules.isEmpty()) {
                            Text(
                                state.modulesEmpty,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            state.modules.forEach { module ->
                                Column {
                                    Text(module.name, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        if (module.companion) {
                                            "${stringResource(R.string.builtin_zygisk_module_companion)} · ${module.target}"
                                        } else {
                                            module.target
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (state.environment.isNotEmpty()) {
                item {
                    FactSection("environment", state.environmentSection, state.environment)
                }
            }
            if (state.engineFiles.isNotEmpty()) {
                item {
                    FactSection("engine", state.engineSection, state.engineFiles)
                }
            }
            if (state.bootFacts.isNotEmpty()) {
                item {
                    FactSection("boot", state.bootSection, state.bootFacts)
                }
            }
            item {
                Text(
                    state.idleSection,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
            }
            item {
                Card(Modifier.fillMaxWidth().then(probe("zygisk.card_idle"))) {
                    Column(Modifier.padding(16.dp).then(probe("zygisk.inset_idle")), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.idleModules.isEmpty()) {
                            Text(
                                state.idleHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            state.idleModules.forEach { name ->
                                Text(name, style = MaterialTheme.typography.bodyMedium)
                            }
                            Text(
                                state.idleHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            item {
                Spacer(
                    Modifier
                        .height(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
                        .then(probe("zygisk.last")),
                )
            }
        }
    }
}

/** A titled card of read-only rows; `problem` rows are the ones worth acting on. */
@Composable
private fun FactSection(key: String, title: String, rows: List<ZygiskFactRow>) {
    Text(
        title,
        modifier = probe("zygisk.$key.title"),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Medium,
    )
    Spacer(Modifier.height(6.dp))
    Card(Modifier.fillMaxWidth().then(probe("zygisk.card_$key"))) {
        Column(Modifier.padding(16.dp).then(probe("zygisk.inset_$key")), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEachIndexed { index, row ->
                Row(Modifier.fillMaxWidth().then(probe("zygisk.$key.row[$index]")), verticalAlignment = Alignment.Top) {
                    Text(
                        row.label,
                        modifier = Modifier.weight(1f).then(probe("zygisk.$key.label[$index]")),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // The value used to be unweighted, so one long monospace path could claim the
                    // whole row and squeeze the label to zero width. Half the row each keeps both
                    // readable and lets a long value wrap instead.
                    SelectionContainer(Modifier.weight(1f).then(probe("zygisk.$key.value[$index]"))) {
                        Text(
                            row.value,
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                            color = if (row.problem) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
            }
        }
    }
}
