package me.weishu.claudsu.ui.screen.susfs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
internal fun SusfsScreenMiuix(state: SusfsUiState, actions: SusfsActions) {
    val scrollBehavior = MiuixScrollBehavior()

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = state.title,
                scrollBehavior = scrollBehavior,
                color = colorScheme.surface,
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(
                            imageVector = MiuixIcons.Back,
                            contentDescription = null,
                            tint = colorScheme.onBackground,
                        )
                    }
                },
            )
        },
        popupHost = { top.yukonga.miuix.kmp.utils.MiuixPopupUtils.MiuixPopupHost() },
        contentWindowInsets = WindowInsets.systemBars
            .add(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .padding(horizontal = 20.dp),
            contentPadding = innerPadding,
            overscrollEffect = null,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Body(state.summary) }

            item { StatusCardMiuix(state) }

            if (state.loadNow != null) {
                item {
                    OneShotCardMiuix(
                        title = state.loadNow.orEmpty(),
                        summary = state.loadNowSummary,
                        enabled = state.controlsEnabled,
                        onClick = actions.onLoadNow,
                    )
                }
            }

            if (state.applyRules != null) {
                item {
                    OneShotCardMiuix(
                        title = state.applyRules.orEmpty(),
                        summary = state.applyRulesSummary,
                        enabled = state.controlsEnabled,
                        onClick = actions.onApplyRules,
                    )
                }
            }

            state.sections.forEach { section ->
                item { SectionCardMiuix(section, actions) }
            }

            item { SwitchesCardMiuix(state, actions) }

            if (state.facts.isNotEmpty()) {
                item {
                    Panel {
                        Title(state.factsSection)
                        state.facts.forEach { fact -> FactRowMiuix(fact.label, fact.value) }
                    }
                }
            }

            if (state.report != null || state.error != null) {
                item {
                    Panel {
                        state.report?.let { Body(it) }
                        state.error?.let { ErrorBody(it) }
                    }
                }
            }

            item { Body(state.note) }
        }
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun Title(text: String) {
    Text(
        text = text,
        fontSize = MiuixTheme.textStyles.title4.fontSize,
        color = colorScheme.onSurface,
    )
}

@Composable
private fun Body(text: String) {
    Text(
        text = text,
        fontSize = MiuixTheme.textStyles.body2.fontSize,
        color = colorScheme.onSurfaceVariantSummary,
    )
}

/** Both one-shot actions are the same shape, so they share one card. */
@Composable
private fun OneShotCardMiuix(
    title: String,
    summary: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Panel {
        Title(title)
        Body(summary)
        TextButton(
            text = title,
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.textButtonColorsPrimary(),
        )
    }
}

@Composable
private fun ErrorBody(text: String) {
    Text(
        text = text,
        fontSize = MiuixTheme.textStyles.footnote1.fontSize,
        fontFamily = FontFamily.Monospace,
        color = colorScheme.error,
    )
}

@Composable
private fun StatusCardMiuix(state: SusfsUiState) {
    Panel {
        FactRowMiuix(state.statusLabel, state.status)
        FactRowMiuix(state.bootLabel, state.boot)
        if (state.source.isNotBlank()) FactRowMiuix(state.sourceLabel, state.source)
        FactRowMiuix(state.moduleLabel, state.module)
    }
}

@Composable
private fun SectionCardMiuix(section: SusfsSection, actions: SusfsActions) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = section.title,
                fontSize = MiuixTheme.textStyles.title4.fontSize,
                color = colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (section.usage != null) {
                Text(
                    text = section.usage,
                    fontSize = MiuixTheme.textStyles.footnote1.fontSize,
                    fontFamily = FontFamily.Monospace,
                    color = colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        Body(section.summary)

        if (section.editable) {
            TextField(
                value = section.draft,
                onValueChange = { actions.onDraftChange(section.list, it) },
                label = section.addHint,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    text = section.addAction,
                    onClick = { actions.onAdd(section.list) },
                    enabled = section.canAdd,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
                if (section.clearLabel != null) {
                    Spacer(Modifier.width(12.dp))
                    TextButton(
                        text = section.clearLabel,
                        onClick = { actions.onClear(section.list) },
                        enabled = section.clearEnabled,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (section.entries.isEmpty()) {
            Body(section.emptyText)
        } else {
            section.entries.forEach { entry ->
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = entry,
                        fontSize = MiuixTheme.textStyles.footnote1.fontSize,
                        fontFamily = FontFamily.Monospace,
                        color = colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = section.removeAction,
                        onClick = { actions.onRemove(section.list, entry) },
                        enabled = section.editable,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SwitchesCardMiuix(state: SusfsUiState, actions: SusfsActions) {
    Panel {
        Title(state.togglesSection)
        ToggleRowMiuix(
            title = state.loggingLabel,
            summary = state.loggingSummary,
            checked = state.logging,
            enabled = state.controlsEnabled,
            onChange = actions.onToggleLogging,
        )
        HorizontalDivider()
        ToggleRowMiuix(
            title = state.avcLabel,
            summary = state.avcSummary,
            checked = state.avc,
            enabled = state.avcEnabled,
            onChange = actions.onToggleAvc,
        )
        if (state.avcDetail.isNotBlank()) {
            Text(
                text = state.avcDetail,
                fontSize = MiuixTheme.textStyles.footnote1.fontSize,
                fontFamily = FontFamily.Monospace,
                color = colorScheme.onSurfaceVariantSummary,
            )
        }
        state.avcBlockedHint?.let {
            Text(
                text = it,
                fontSize = MiuixTheme.textStyles.footnote1.fontSize,
                color = colorScheme.error,
            )
        }
    }
}

@Composable
private fun ToggleRowMiuix(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = colorScheme.onSurface,
            )
            Text(
                text = summary,
                fontSize = MiuixTheme.textStyles.footnote1.fontSize,
                color = colorScheme.onSurfaceVariantSummary,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun FactRowMiuix(label: String, value: String) {
    Row(verticalAlignment = Alignment.Top) {
        Text(
            text = label,
            fontSize = MiuixTheme.textStyles.footnote1.fontSize,
            color = colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            fontSize = MiuixTheme.textStyles.footnote1.fontSize,
            fontFamily = FontFamily.Monospace,
            color = colorScheme.onSurface,
        )
    }
}
