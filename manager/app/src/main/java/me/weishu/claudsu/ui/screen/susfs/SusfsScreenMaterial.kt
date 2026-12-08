package me.weishu.claudsu.ui.screen.susfs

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import me.weishu.claudsu.ui.workspace.WorkspaceNotice
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.ui.component.material.ExpressiveScaffold
import me.weishu.claudsu.ui.component.material.TopBarBackButton
import me.weishu.claudsu.ui.component.material.expressiveTopAppBarColors
import me.weishu.claudsu.ui.workspace.probe

@Composable
internal fun SusfsScreenMaterial(state: SusfsUiState, actions: SusfsActions) {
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
                .then(probe("susfs.list"))
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text(state.summary, style = MaterialTheme.typography.bodyMedium, modifier = probe("susfs.summary")) }

            item { StatusCard(state) }

            if (state.loadNow != null) {
                item { LoadNowCard(state, actions) }
            }

            if (state.applyRules != null) {
                item { ApplyRulesCard(state, actions) }
            }

            state.sections.forEach { section ->
                item { SectionCard(section, actions) }
            }

            item { SwitchesCard(state, actions) }

            if (state.facts.isNotEmpty()) {
                item { FactsCard(state) }
            }

            if (state.report != null || state.error != null) {
                item { ReportCard(state) }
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
                    ).then(probe("susfs.last"))
                )
            }
        }
    }
}

@Composable
private fun StatusCard(state: SusfsUiState) {
    Card(Modifier.fillMaxWidth().then(probe("susfs.card_status"))) {
        Column(
            Modifier.padding(16.dp).then(probe("susfs.inset_status")),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FactRow("susfs.status", state.statusLabel, state.status, mono = false)
            FactRow("susfs.boot", state.bootLabel, state.boot, mono = false)
            if (state.source.isNotBlank()) {
                FactRow("susfs.source", state.sourceLabel, state.source, mono = false)
            }
            FactRow("susfs.module", state.moduleLabel, state.module, mono = true)
        }
    }
}

@Composable
private fun LoadNowCard(state: SusfsUiState, actions: SusfsActions) {
    OneShotCard(state.loadNow.orEmpty(), state.loadNowSummary, state.controlsEnabled, actions.onLoadNow)
}

@Composable
private fun ApplyRulesCard(state: SusfsUiState, actions: SusfsActions) {
    OneShotCard(state.applyRules.orEmpty(), state.applyRulesSummary, state.controlsEnabled, actions.onApplyRules)
}

/**
 * Both one-shot actions are the same shape - what it does, why, one button - so
 * they are the same card. Two copies would drift the moment one gets a detail
 * line and the other does not.
 */
@Composable
private fun OneShotCard(
    title: String,
    summary: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
            Text(
                summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onClick, enabled = enabled) {
                Text(title)
            }
        }
    }
}

@Composable
private fun SectionCard(section: SusfsSection, actions: SusfsActions) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    section.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                if (section.usage != null) {
                    Text(
                        section.usage,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                section.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (section.editable) {
                OutlinedTextField(
                    value = section.draft,
                    onValueChange = { actions.onDraftChange(section.list, it) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(section.addHint) },
                    label = { Text(section.addLabel) },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { actions.onAdd(section.list) },
                        enabled = section.canAdd,
                    ) {
                        Text(section.addAction)
                    }
                    if (section.clearLabel != null) {
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = { actions.onClear(section.list) },
                            enabled = section.clearEnabled,
                        ) {
                            Text(section.clearLabel)
                        }
                    }
                }
            }

            if (section.entries.isEmpty()) {
                Text(
                    section.emptyText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                section.entries.forEach { entry ->
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SelectionContainer(modifier = Modifier.weight(1f)) {
                            Text(
                                entry,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        TextButton(
                            onClick = { actions.onRemove(section.list, entry) },
                            enabled = section.editable,
                        ) {
                            Text(section.removeAction)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwitchesCard(state: SusfsUiState, actions: SusfsActions) {
    Card(Modifier.fillMaxWidth().then(probe("susfs.card_switches"))) {
        Column(
            Modifier.padding(16.dp).then(probe("susfs.inset_switches")),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                state.togglesSection,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
            ToggleRow(
                name = "logging",
                title = state.loggingLabel,
                summary = state.loggingSummary,
                checked = state.logging,
                enabled = state.controlsEnabled,
                onChange = actions.onToggleLogging,
            )
            HorizontalDivider()
            ToggleRow(
                name = "avc",
                title = state.avcLabel,
                summary = state.avcSummary,
                checked = state.avc,
                enabled = state.avcEnabled,
                onChange = actions.onToggleAvc,
            )
            if (state.avcDetail.isNotBlank()) {
                Text(
                    state.avcDetail,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.avcBlockedHint?.let {
                WorkspaceNotice(it, error = true)
            }
        }
    }
}

@Composable
private fun ToggleRow(
    name: String,
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(Modifier.then(probe("susfs.row_$name")), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled, modifier = probe("susfs.switch_$name"))
    }
}

@Composable
private fun FactsCard(state: SusfsUiState) {
    Card(Modifier.fillMaxWidth().then(probe("susfs.card_facts"))) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                state.factsSection,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
            state.facts.forEachIndexed { index, fact -> FactRow("susfs.fact[$index]", fact.label, fact.value, mono = true) }
        }
    }
}

@Composable
private fun ReportCard(state: SusfsUiState) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            state.report?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            state.error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun FactRow(name: String, label: String, value: String, mono: Boolean) {
    Row(Modifier.then(probe(name)), verticalAlignment = Alignment.Top) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).then(probe("$name.label")),
        )
        Spacer(Modifier.width(12.dp))
        // Both halves are weighted so one over-long value cannot squeeze the label to zero
        // width; the value wraps inside its own half instead of pushing past the card.
        if (mono) {
            SelectionContainer(Modifier.weight(1f).then(probe("$name.value"))) {
                Text(
                    value,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        } else {
            Text(value, modifier = Modifier.weight(1f).then(probe("$name.value")), style = MaterialTheme.typography.bodySmall)
        }
    }
}
