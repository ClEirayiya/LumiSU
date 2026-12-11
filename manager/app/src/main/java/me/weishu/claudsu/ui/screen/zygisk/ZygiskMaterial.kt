package me.weishu.claudsu.ui.screen.zygisk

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
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.material.ConsoleCard
import me.weishu.claudsu.ui.component.material.ConsoleDivider
import me.weishu.claudsu.ui.component.material.ConsoleText
import me.weishu.claudsu.ui.component.material.ConsoleTint
import me.weishu.claudsu.ui.component.material.ConsoleTone
import me.weishu.claudsu.ui.component.material.ExpressiveScaffold
import me.weishu.claudsu.ui.component.material.ExpressiveSwitch
import me.weishu.claudsu.ui.component.material.PageTopBar
import me.weishu.claudsu.ui.workspace.probe

/**
 * Nodes are named through the shared [probe] seam (`WorkspaceMetrics.kt`), so the geometry
 * audit measures the page that ships instead of a re-typed copy of it.
 *
 * The page is a wall of read-only facts with two switches, so it is drawn from the
 * [ConsoleCard] family: the card padding, the type ladder and the divider are the only things
 * that differ between the two widget sets, and those live in one place there.
 */
@Composable
internal fun ZygiskScreenMaterial(
    state: ZygiskUiState,
    actions: ZygiskScreenActions,
) {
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
                .then(probe("zygisk.list"))
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                ConsoleText(state.summary, modifier = probe("zygisk.summary"))
            }
            item {
                ConsoleCard(spacing = 4.dp, insetProbe = "zygisk.inset_switch", modifier = probe("zygisk.card_switch")) {
                    Row(
                        modifier = Modifier.fillMaxWidth().then(probe("zygisk.row_switch")),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            ConsoleText(stringResource(R.string.builtin_zygisk_title), ConsoleTone.Headline)
                            ConsoleText(state.runtime, ConsoleTone.Small)
                        }
                        // The screens' switches are bare on both skins: COUI has no thumb glyph
                        // and the Material branch is asked for the same look.
                        ExpressiveSwitch(
                            checked = state.enabled,
                            onCheckedChange = actions.onEnabledChange,
                            enabled = state.toggleEnabled,
                            modifier = probe("zygisk.switch"),
                            showThumbIcon = false,
                        )
                    }
                    if (state.enabled) {
                        ConsoleDivider(Modifier.padding(vertical = 8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().then(probe("zygisk.row_compat")),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                ConsoleText(stringResource(R.string.builtin_zygisk_compatibility), ConsoleTone.Title)
                                ConsoleText(stringResource(R.string.builtin_zygisk_compatibility_summary), ConsoleTone.Small)
                            }
                            ExpressiveSwitch(
                                checked = state.compatibility,
                                onCheckedChange = actions.onCompatibilityChange,
                                enabled = state.toggleEnabled,
                                modifier = probe("zygisk.switch_compat"),
                                showThumbIcon = false,
                            )
                        }
                    }
                    state.notice?.let {
                        ConsoleText(
                            it,
                            ConsoleTone.Small,
                            if (state.noticeIsError) ConsoleTint.Error else ConsoleTint.Secondary,
                        )
                    }
                }
            }
            if (state.facts.isNotEmpty()) {
                item {
                    ConsoleCard(spacing = 10.dp, insetProbe = "zygisk.inset_facts", modifier = probe("zygisk.card_facts")) {
                        state.facts.forEach { (label, value) ->
                            Row(Modifier.fillMaxWidth()) {
                                ConsoleText(
                                    label,
                                    ConsoleTone.Body,
                                    ConsoleTint.Secondary,
                                    modifier = Modifier.weight(1f),
                                )
                                ConsoleText(value, ConsoleTone.Body)
                            }
                        }
                    }
                }
            }
            state.staleHint?.let { hint ->
                item {
                    ConsoleCard {
                        ConsoleText(hint, ConsoleTone.Small, ConsoleTint.Secondary)
                    }
                }
            }
            item {
                ConsoleText(state.modulesSection, ConsoleTone.Title)
            }
            item {
                ConsoleCard(spacing = 10.dp, insetProbe = "zygisk.inset_modules", modifier = probe("zygisk.card_modules")) {
                    if (state.modules.isEmpty()) {
                        ConsoleText(state.modulesEmpty, ConsoleTone.Body, ConsoleTint.Secondary)
                    } else {
                        state.modules.forEach { module ->
                            Column {
                                ConsoleText(module.name)
                                ConsoleText(
                                    if (module.companion) {
                                        "${stringResource(R.string.builtin_zygisk_module_companion)} · ${module.target}"
                                    } else {
                                        module.target
                                    },
                                    ConsoleTone.Small,
                                    ConsoleTint.Secondary,
                                )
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
                ConsoleText(state.idleSection, ConsoleTone.Title)
            }
            item {
                ConsoleCard(spacing = 8.dp, insetProbe = "zygisk.inset_idle", modifier = probe("zygisk.card_idle")) {
                    if (state.idleModules.isEmpty()) {
                        ConsoleText(state.idleHint, ConsoleTone.Small, ConsoleTint.Secondary)
                    } else {
                        state.idleModules.forEach { name ->
                            ConsoleText(name)
                        }
                        ConsoleText(state.idleHint, ConsoleTone.Small, ConsoleTint.Secondary)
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
    ConsoleText(title, ConsoleTone.Title, modifier = probe("zygisk.$key.title"))
    Spacer(Modifier.height(6.dp))
    ConsoleCard(spacing = 10.dp, insetProbe = "zygisk.inset_$key", modifier = probe("zygisk.card_$key")) {
        rows.forEachIndexed { index, row ->
            Row(
                Modifier.fillMaxWidth().then(probe("zygisk.$key.row[$index]")),
                verticalAlignment = Alignment.Top,
            ) {
                ConsoleText(
                    row.label,
                    ConsoleTone.Body,
                    ConsoleTint.Secondary,
                    modifier = Modifier.weight(1f).then(probe("zygisk.$key.label[$index]")),
                )
                // The value used to be unweighted, so one long monospace path could claim the
                // whole row and squeeze the label to zero width. Half the row each keeps both
                // readable and lets a long value wrap instead.
                SelectionContainer(Modifier.weight(1f).then(probe("zygisk.$key.value[$index]"))) {
                    ConsoleText(
                        row.value,
                        ConsoleTone.Body,
                        if (row.problem) ConsoleTint.Error else ConsoleTint.Primary,
                        mono = true,
                    )
                }
            }
        }
    }
}
