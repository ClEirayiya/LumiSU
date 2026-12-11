package me.weishu.claudsu.ui.screen.zygisk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
internal fun ZygiskScreenMiuix(state: ZygiskUiState, actions: ZygiskScreenActions) {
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
            item {
                Text(
                    text = state.summary,
                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                    color = colorScheme.onSurfaceVariantSummary,
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.builtin_zygisk_title),
                                    fontSize = MiuixTheme.textStyles.title4.fontSize,
                                )
                                Text(
                                    text = state.runtime,
                                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                                    color = colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            Switch(
                                checked = state.enabled,
                                enabled = state.toggleEnabled,
                                onCheckedChange = actions.onEnabledChange,
                            )
                        }
                        if (state.enabled) {
                            HorizontalDivider(Modifier.padding(vertical = 6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.builtin_zygisk_compatibility),
                                        fontSize = MiuixTheme.textStyles.title4.fontSize,
                                    )
                                    Text(
                                        text = stringResource(R.string.builtin_zygisk_compatibility_summary),
                                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                                        color = colorScheme.onSurfaceVariantSummary,
                                    )
                                }
                                Switch(
                                    checked = state.compatibility,
                                    enabled = state.toggleEnabled,
                                    onCheckedChange = actions.onCompatibilityChange,
                                )
                            }
                        }
                        state.notice?.let {
                            Text(
                                text = it,
                                fontSize = MiuixTheme.textStyles.body2.fontSize,
                                color = if (state.noticeIsError) colorScheme.error
                                else colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
            if (state.facts.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            state.facts.forEach { (label, value) ->
                                Row(Modifier.fillMaxWidth()) {
                                    Text(
                                        text = label,
                                        modifier = Modifier.weight(1f),
                                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                                        color = colorScheme.onSurfaceVariantSummary,
                                    )
                                    Text(
                                        text = value,
                                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                                    )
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
                            text = hint,
                            modifier = Modifier.padding(16.dp),
                            fontSize = MiuixTheme.textStyles.body2.fontSize,
                            color = colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
            item {
                Text(
                    text = state.modulesSection,
                    fontSize = MiuixTheme.textStyles.title4.fontSize,
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.modules.isEmpty()) {
                            Text(
                                text = state.modulesEmpty,
                                fontSize = MiuixTheme.textStyles.body2.fontSize,
                                color = colorScheme.onSurfaceVariantSummary,
                            )
                        } else {
                            state.modules.forEach { module ->
                                Column {
                                    Text(
                                        text = module.name,
                                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                                    )
                                    Text(
                                        text = if (module.companion) {
                                            "${stringResource(R.string.builtin_zygisk_module_companion)} · ${module.target}"
                                        } else {
                                            module.target
                                        },
                                        fontSize = MiuixTheme.textStyles.footnote1.fontSize,
                                        color = colorScheme.onSurfaceVariantSummary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (state.environment.isNotEmpty()) {
                item {
                    FactSectionMiuix(state.environmentSection, state.environment)
                }
            }
            if (state.engineFiles.isNotEmpty()) {
                item {
                    FactSectionMiuix(state.engineSection, state.engineFiles)
                }
            }
            if (state.bootFacts.isNotEmpty()) {
                item {
                    FactSectionMiuix(state.bootSection, state.bootFacts)
                }
            }
            item {
                Text(
                    text = state.idleSection,
                    fontSize = MiuixTheme.textStyles.title4.fontSize,
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.idleModules.forEach { name ->
                            Text(
                                text = name,
                                fontSize = MiuixTheme.textStyles.body2.fontSize,
                            )
                        }
                        Text(
                            text = state.idleHint,
                            fontSize = MiuixTheme.textStyles.footnote1.fontSize,
                            color = colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    }
}

/** A titled card of read-only rows; `problem` rows are the ones worth acting on. */
@Composable
private fun FactSectionMiuix(title: String, rows: List<ZygiskFactRow>) {
    Text(
        text = title,
        fontSize = MiuixTheme.textStyles.title4.fontSize,
    )
    Card(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text(
                        text = row.label,
                        modifier = Modifier.weight(1f),
                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                        color = colorScheme.onSurfaceVariantSummary,
                    )
                    SelectionContainer {
                        Text(
                            text = row.value,
                            fontSize = MiuixTheme.textStyles.body2.fontSize,
                            fontFamily = FontFamily.Monospace,
                            color = if (row.problem) colorScheme.error else colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}
