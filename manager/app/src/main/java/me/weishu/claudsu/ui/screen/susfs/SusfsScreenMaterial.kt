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
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.coui.CouiOutlinedTextField
import me.weishu.claudsu.ui.component.material.ConsoleAction
import me.weishu.claudsu.ui.component.material.ConsoleCard
import me.weishu.claudsu.ui.component.material.ConsoleDivider
import me.weishu.claudsu.ui.component.material.ConsoleText
import me.weishu.claudsu.ui.component.material.ConsoleTint
import me.weishu.claudsu.ui.component.material.ConsoleTone
import me.weishu.claudsu.ui.component.material.ExpressiveScaffold
import me.weishu.claudsu.ui.component.material.ExpressiveSwitch
import me.weishu.claudsu.ui.component.material.PageTopBar
import me.weishu.claudsu.ui.workspace.WorkspaceNotice
import me.weishu.claudsu.ui.workspace.probe

/**
 * The SUSFS console.
 *
 * Unlike the other pages this one never went through `SegmentedColumn`: every card is drawn by
 * hand because each one carries a probe the geometry audits measure. The [ConsoleCard] family
 * takes the skin branch once, so the structure, the probe tree and the audit numbers are the same
 * on COUI as they are on Material.
 */
@Composable
internal fun SusfsScreenMaterial(state: SusfsUiState, actions: SusfsActions) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())

    ExpressiveScaffold(
        topBar = {
            PageTopBar(
                title = state.title,
                onBack = actions.onBack,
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
            item { ConsoleText(state.summary, modifier = probe("susfs.summary")) }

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

            item { ConsoleText(state.note, ConsoleTone.Small, ConsoleTint.Secondary) }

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
    ConsoleCard(spacing = 6.dp, insetProbe = "susfs.inset_status", modifier = probe("susfs.card_status")) {
        FactRow("susfs.status", state.statusLabel, state.status, mono = false)
        FactRow("susfs.boot", state.bootLabel, state.boot, mono = false)
        if (state.source.isNotBlank()) {
            FactRow("susfs.source", state.sourceLabel, state.source, mono = false)
        }
        FactRow("susfs.module", state.moduleLabel, state.module, mono = true)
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
    ConsoleCard {
        ConsoleText(title, ConsoleTone.Title)
        ConsoleText(summary, ConsoleTone.Small, ConsoleTint.Secondary)
        ConsoleAction(title, onClick, enabled = enabled)
    }
}

@Composable
private fun SectionCard(section: SusfsSection, actions: SusfsActions) {
    ConsoleCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ConsoleText(section.title, ConsoleTone.Title, modifier = Modifier.weight(1f))
            if (section.usage != null) {
                ConsoleText(section.usage, ConsoleTone.Label, ConsoleTint.Secondary, mono = true)
            }
        }
        ConsoleText(section.summary, ConsoleTone.Small, ConsoleTint.Secondary)

        if (section.editable) {
            if (LocalUiSkin.current == UiSkin.Coui) {
                CouiOutlinedTextField(
                    value = section.draft,
                    onValueChange = { actions.onDraftChange(section.list, it) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = section.addLabel,
                    placeholder = section.addHint,
                )
            } else {
                androidx.compose.material3.OutlinedTextField(
                    value = section.draft,
                    onValueChange = { actions.onDraftChange(section.list, it) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { androidx.compose.material3.Text(section.addHint) },
                    label = { androidx.compose.material3.Text(section.addLabel) },
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                ConsoleAction(section.addAction, { actions.onAdd(section.list) }, enabled = section.canAdd)
                if (section.clearLabel != null) {
                    Spacer(Modifier.width(8.dp))
                    ConsoleAction(section.clearLabel, { actions.onClear(section.list) }, enabled = section.clearEnabled)
                }
            }
        }

        if (section.entries.isEmpty()) {
            ConsoleText(section.emptyText, ConsoleTone.Small, ConsoleTint.Secondary)
        } else {
            section.entries.forEach { entry ->
                ConsoleDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SelectionContainer(modifier = Modifier.weight(1f)) {
                        ConsoleText(entry, ConsoleTone.Small, mono = true)
                    }
                    ConsoleAction(section.removeAction, { actions.onRemove(section.list, entry) }, enabled = section.editable)
                }
            }
        }
    }
}

@Composable
private fun SwitchesCard(state: SusfsUiState, actions: SusfsActions) {
    ConsoleCard(spacing = 8.dp, insetProbe = "susfs.inset_switches", modifier = probe("susfs.card_switches")) {
        ConsoleText(state.togglesSection, ConsoleTone.Title)
        ToggleRow(
            name = "logging",
            title = state.loggingLabel,
            summary = state.loggingSummary,
            checked = state.logging,
            enabled = state.controlsEnabled,
            onChange = actions.onToggleLogging,
        )
        ConsoleDivider()
        ToggleRow(
            name = "avc",
            title = state.avcLabel,
            summary = state.avcSummary,
            checked = state.avc,
            enabled = state.avcEnabled,
            onChange = actions.onToggleAvc,
        )
        if (state.avcDetail.isNotBlank()) {
            ConsoleText(state.avcDetail, ConsoleTone.Small, ConsoleTint.Secondary, mono = true)
        }
        state.avcBlockedHint?.let {
            WorkspaceNotice(it, error = true)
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
            ConsoleText(title)
            ConsoleText(summary, ConsoleTone.Small, ConsoleTint.Secondary)
        }
        Spacer(Modifier.width(12.dp))
        // showThumbIcon = false keeps the Material side exactly the bare switch it drew before;
        // COUI ignores every thumbnail parameter it does not have.
        ExpressiveSwitch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            modifier = probe("susfs.switch_$name"),
            showThumbIcon = false,
        )
    }
}

@Composable
private fun FactsCard(state: SusfsUiState) {
    ConsoleCard(spacing = 6.dp, modifier = probe("susfs.card_facts")) {
        ConsoleText(state.factsSection, ConsoleTone.Title)
        state.facts.forEachIndexed { index, fact ->
            FactRow("susfs.fact[$index]", fact.label, fact.value, mono = true)
        }
    }
}

@Composable
private fun ReportCard(state: SusfsUiState) {
    ConsoleCard(spacing = 6.dp) {
        state.report?.let {
            ConsoleText(it, ConsoleTone.Small)
        }
        state.error?.let {
            ConsoleText(it, ConsoleTone.Small, ConsoleTint.Error, mono = true)
        }
    }
}

@Composable
private fun FactRow(name: String, label: String, value: String, mono: Boolean) {
    Row(Modifier.then(probe(name)), verticalAlignment = Alignment.Top) {
        ConsoleText(
            label,
            ConsoleTone.Small,
            ConsoleTint.Secondary,
            modifier = Modifier.weight(1f).then(probe("$name.label")),
        )
        Spacer(Modifier.width(12.dp))
        // Both halves are weighted so one over-long value cannot squeeze the label to zero
        // width; the value wraps inside its own half instead of pushing past the card.
        if (mono) {
            SelectionContainer(Modifier.weight(1f).then(probe("$name.value"))) {
                ConsoleText(value, ConsoleTone.Small, mono = true)
            }
        } else {
            ConsoleText(value, ConsoleTone.Small, modifier = Modifier.weight(1f).then(probe("$name.value")))
        }
    }
}
