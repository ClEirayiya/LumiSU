package me.weishu.claudsu.ui.screen.keybox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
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

@Composable
internal fun KeyboxScreenMaterial(state: KeyboxUiState, actions: KeyboxActions) {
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
                .then(probe("keybox.list"))
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(state.summary, style = MaterialTheme.typography.bodyMedium, modifier = probe("keybox.summary"))
            }

            item {
                Card(Modifier.fillMaxWidth().then(probe("keybox.card_status"))) {
                    Column(Modifier.padding(16.dp).then(probe("keybox.inset_status")), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            modifier = probe("keybox.status_label"),
                            text = state.statusLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        // Selectable: the status is the one thing here worth copying
                        // into a bug report.
                        SelectionContainer(Modifier.then(probe("keybox.status_text"))) {
                            Text(
                                state.status.ifEmpty { "…" },
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth().then(probe("keybox.card_import"))) {
                    Column(Modifier.padding(16.dp).then(probe("keybox.inset_import")), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            state.importTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(state.importSummary, style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth()) {
                            TextButton(onClick = actions.onPickFile, enabled = !state.busy, modifier = probe("keybox.import_action")) {
                                Text(stringResource(R.string.keybox_import_action))
                            }
                        }
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth().then(probe("keybox.card_url"))) {
                    Column(Modifier.padding(16.dp).then(probe("keybox.inset_url")), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            state.urlLabel,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        OutlinedTextField(
                            value = state.url,
                            onValueChange = actions.onUrlChange,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().then(probe("keybox.url_field")),
                            placeholder = { Text(stringResource(R.string.keybox_url_placeholder)) },
                        )
                        Row(Modifier.fillMaxWidth()) {
                            Button(onClick = actions.onFetch, enabled = state.canFetch, modifier = probe("keybox.fetch")) {
                                Text(state.fetchLabel)
                            }
                        }
                    }
                }
            }

            if (state.report.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Text(
                            state.report,
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.reportIsError) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth().then(probe("keybox.card_remove"))) {
                    Column(Modifier.padding(16.dp).then(probe("keybox.inset_remove")), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            state.removeTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                                .copy(alpha = if (state.canRemove) 1f else .45f),
                        )
                        Text(state.removeSummary, style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth()) {
                            TextButton(onClick = actions.onRemove, enabled = state.canRemove, modifier = probe("keybox.remove")) {
                                Text(stringResource(R.string.keybox_remove_action))
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    state.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            item {
                Spacer(
                    Modifier.height(
                        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    ).then(probe("keybox.last"))
                )
            }
        }
    }
}
