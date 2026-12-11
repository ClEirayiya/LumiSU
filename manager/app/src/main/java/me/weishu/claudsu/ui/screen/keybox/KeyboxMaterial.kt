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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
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
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.coui.CouiButton
import me.weishu.claudsu.ui.component.coui.CouiListCard
import me.weishu.claudsu.ui.component.coui.CouiOutlinedTextField
import me.weishu.claudsu.ui.component.coui.CouiTextButton
import me.weishu.claudsu.ui.component.material.ExpressiveScaffold
import me.weishu.claudsu.ui.component.material.PageTopBar
import me.weishu.claudsu.ui.workspace.probe
import io.github.suqi8.coui.kmp.basic.Text as CouiText
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable
internal fun KeyboxScreenMaterial(state: KeyboxUiState, actions: KeyboxActions) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        KeyboxBodyCoui(state, actions)
        return
    }
    KeyboxBodyMaterial(state, actions)
}

@Composable
private fun KeyboxBodyMaterial(state: KeyboxUiState, actions: KeyboxActions) {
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
                .then(probe("keybox.list"))
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                androidx.compose.material3.Text(
                    state.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = probe("keybox.summary"),
                )
            }

            item {
                androidx.compose.material3.Card(Modifier.fillMaxWidth().then(probe("keybox.card_status"))) {
                    Column(Modifier.padding(16.dp).then(probe("keybox.inset_status")), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        androidx.compose.material3.Text(
                            modifier = probe("keybox.status_label"),
                            text = state.statusLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        // Selectable: the status is the one thing here worth copying
                        // into a bug report.
                        SelectionContainer(Modifier.then(probe("keybox.status_text"))) {
                            androidx.compose.material3.Text(
                                state.status.ifEmpty { "…" },
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }

            item {
                androidx.compose.material3.Card(Modifier.fillMaxWidth().then(probe("keybox.card_import"))) {
                    Column(Modifier.padding(16.dp).then(probe("keybox.inset_import")), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        androidx.compose.material3.Text(
                            state.importTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        androidx.compose.material3.Text(state.importSummary, style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth()) {
                            androidx.compose.material3.TextButton(
                                onClick = actions.onPickFile,
                                enabled = !state.busy,
                                modifier = probe("keybox.import_action"),
                            ) {
                                androidx.compose.material3.Text(stringResource(R.string.keybox_import_action))
                            }
                        }
                    }
                }
            }

            item {
                androidx.compose.material3.Card(Modifier.fillMaxWidth().then(probe("keybox.card_url"))) {
                    Column(Modifier.padding(16.dp).then(probe("keybox.inset_url")), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        androidx.compose.material3.Text(
                            state.urlLabel,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        androidx.compose.material3.OutlinedTextField(
                            value = state.url,
                            onValueChange = actions.onUrlChange,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().then(probe("keybox.url_field")),
                            placeholder = { androidx.compose.material3.Text(stringResource(R.string.keybox_url_placeholder)) },
                        )
                        Row(Modifier.fillMaxWidth()) {
                            androidx.compose.material3.Button(
                                onClick = actions.onFetch,
                                enabled = state.canFetch,
                                modifier = probe("keybox.fetch").heightIn(min = 48.dp),
                            ) {
                                androidx.compose.material3.Text(state.fetchLabel)
                            }
                        }
                    }
                }
            }

            if (state.report.isNotEmpty()) {
                item {
                    androidx.compose.material3.Card(Modifier.fillMaxWidth()) {
                        androidx.compose.material3.Text(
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
                androidx.compose.material3.Card(Modifier.fillMaxWidth().then(probe("keybox.card_remove"))) {
                    Column(Modifier.padding(16.dp).then(probe("keybox.inset_remove")), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        androidx.compose.material3.Text(
                            state.removeTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                                .copy(alpha = if (state.canRemove) 1f else .45f),
                        )
                        androidx.compose.material3.Text(state.removeSummary, style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth()) {
                            androidx.compose.material3.TextButton(
                                onClick = actions.onRemove,
                                enabled = state.canRemove,
                                modifier = probe("keybox.remove"),
                            ) {
                                androidx.compose.material3.Text(stringResource(R.string.keybox_remove_action))
                            }
                        }
                    }
                }
            }

            item {
                androidx.compose.material3.Text(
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

/**
 * The same page drawn with COUI widgets.
 *
 * COUI cards carry their own inside margin and paint their own content colour, so the padding
 * that the Material version spells out per card is now [CouiListCard]'s job and the text colours
 * come from the COUI palette directly instead of being derived from a Material surface. Every
 * probe key is unchanged: the geometry audits address this page by those names.
 */
@Composable
private fun KeyboxBodyCoui(state: KeyboxUiState, actions: KeyboxActions) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val scheme = COUITheme.colorScheme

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
                .then(probe("keybox.list"))
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                CouiText(
                    state.summary,
                    style = COUITheme.textStyles.bodyM,
                    color = scheme.labelSecondary,
                    modifier = probe("keybox.summary"),
                )
            }

            item {
                CouiListCard(Modifier.then(probe("keybox.card_status"))) {
                    Column(Modifier.fillMaxWidth().then(probe("keybox.inset_status")), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CouiText(
                            modifier = probe("keybox.status_label"),
                            text = state.statusLabel,
                            style = COUITheme.textStyles.description,
                            color = scheme.labelSecondary,
                        )
                        // Selectable: the status is the one thing here worth copying
                        // into a bug report.
                        SelectionContainer(Modifier.then(probe("keybox.status_text"))) {
                            CouiText(
                                state.status.ifEmpty { "…" },
                                style = COUITheme.textStyles.bodyM,
                                color = scheme.labelPrimary,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }

            item {
                CouiListCard(Modifier.then(probe("keybox.card_import"))) {
                    Column(Modifier.fillMaxWidth().then(probe("keybox.inset_import")), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CouiText(
                            state.importTitle,
                            style = COUITheme.textStyles.headlineXS,
                            color = scheme.labelPrimary,
                        )
                        CouiText(
                            state.importSummary,
                            style = COUITheme.textStyles.bodyS,
                            color = scheme.labelSecondary,
                        )
                        Row(Modifier.fillMaxWidth()) {
                            CouiTextButton(
                                text = stringResource(R.string.keybox_import_action),
                                onClick = actions.onPickFile,
                                enabled = !state.busy,
                                modifier = probe("keybox.import_action"),
                            )
                        }
                    }
                }
            }

            item {
                CouiListCard(Modifier.then(probe("keybox.card_url"))) {
                    Column(Modifier.fillMaxWidth().then(probe("keybox.inset_url")), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CouiText(
                            state.urlLabel,
                            style = COUITheme.textStyles.headlineXS,
                            color = scheme.labelPrimary,
                        )
                        CouiOutlinedTextField(
                            value = state.url,
                            onValueChange = actions.onUrlChange,
                            singleLine = true,
                            placeholder = stringResource(R.string.keybox_url_placeholder),
                            modifier = Modifier.fillMaxWidth().then(probe("keybox.url_field")),
                        )
                        Row(Modifier.fillMaxWidth()) {
                            CouiButton(
                                text = state.fetchLabel,
                                onClick = actions.onFetch,
                                enabled = state.canFetch,
                                modifier = probe("keybox.fetch"),
                            )
                        }
                    }
                }
            }

            if (state.report.isNotEmpty()) {
                item {
                    CouiListCard(Modifier.fillMaxWidth()) {
                        CouiText(
                            state.report,
                            style = COUITheme.textStyles.bodyS,
                            color = if (state.reportIsError) scheme.error else scheme.labelPrimary,
                        )
                    }
                }
            }

            item {
                CouiListCard(Modifier.then(probe("keybox.card_remove"))) {
                    Column(Modifier.fillMaxWidth().then(probe("keybox.inset_remove")), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CouiText(
                            state.removeTitle,
                            style = COUITheme.textStyles.headlineXS,
                            color = if (state.canRemove) scheme.labelPrimary else scheme.labelTertiary,
                        )
                        CouiText(
                            state.removeSummary,
                            style = COUITheme.textStyles.bodyS,
                            color = scheme.labelSecondary,
                        )
                        Row(Modifier.fillMaxWidth()) {
                            CouiTextButton(
                                text = stringResource(R.string.keybox_remove_action),
                                onClick = actions.onRemove,
                                enabled = state.canRemove,
                                modifier = probe("keybox.remove"),
                            )
                        }
                    }
                }
            }

            item {
                CouiText(
                    state.note,
                    style = COUITheme.textStyles.bodyS,
                    color = scheme.labelSecondary,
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
