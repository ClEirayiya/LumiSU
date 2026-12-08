package me.weishu.claudsu.ui.screen.susfs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.res.stringResource
import me.weishu.claudsu.R
import me.weishu.claudsu.data.susfs.SusfsState
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.viewmodel.SusfsModel

/**
 * The SUSFS page edits the kernel's live tables, not a config file.
 *
 * Everything here is read back from the module after each write: the module is
 * the authority on what it accepted, and a list that silently kept its old value
 * would look like a broken button. `csud susfs state` reports absent keys when a
 * build has no such table, which is how the empty rows on a stale kernel are
 * distinguished from an empty list.
 */
@Composable
internal fun SusfsScreen(model: SusfsModel = viewModel()) {
    val navigator = LocalNavigator.current
    val ui by model.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        model.refresh()
        onPauseOrDispose { }
    }

    val susfs = ui.state
    val loaded = susfs?.loaded == true
    val editable = loaded && !ui.busy

    val state = SusfsUiState(
        title = stringResource(R.string.susfs_title),
        summary = stringResource(R.string.susfs_summary),
        loading = ui.loading,
        busy = ui.busy,
        statusLabel = stringResource(R.string.susfs_status_label),
        status = when {
            susfs == null && ui.loading -> stringResource(R.string.susfs_loading)
            susfs == null -> stringResource(R.string.susfs_fact_unknown)
            loaded -> stringResource(R.string.susfs_fact_on)
            else -> stringResource(R.string.susfs_fact_off)
        },
        bootLabel = stringResource(R.string.susfs_boot_label),
        boot = when (susfs?.boot) {
            true -> stringResource(R.string.susfs_fact_on)
            false -> stringResource(R.string.susfs_fact_off)
            null -> stringResource(R.string.susfs_fact_unknown)
        },
        sourceLabel = stringResource(R.string.susfs_source_label),
        source = susfs?.source.orEmpty(),
        moduleLabel = stringResource(R.string.susfs_module_label),
        module = susfs?.module.orEmpty().ifBlank { stringResource(R.string.susfs_fact_unknown) },
        loadNow = if (susfs != null && !loaded) stringResource(R.string.susfs_load_now) else null,
        loadNowSummary = stringResource(R.string.susfs_load_now_summary),
        applyRules = if (susfs != null && loaded) stringResource(R.string.susfs_apply) else null,
        applyRulesSummary = stringResource(R.string.susfs_apply_summary),
        sections = listOf(
            section(
                list = SusfsList.Modules,
                title = R.string.susfs_section_modules,
                summary = R.string.susfs_section_modules_summary,
                entries = susfs?.moduleNames.orEmpty(),
                used = susfs?.modulesUsed,
                capacity = susfs?.modulesCapacity,
                addLabel = R.string.susfs_add_module,
                addHint = R.string.susfs_add_module_hint,
                draft = ui.drafts[SusfsList.Modules].orEmpty(),
                editable = editable,
                emptyText = R.string.susfs_empty_modules,
                clearLabel = R.string.susfs_clear_modules,
                clearEnabled = editable && susfs?.moduleNames.orEmpty().isNotEmpty(),
            ),
            section(
                list = SusfsList.Mounts,
                title = R.string.susfs_section_mounts,
                summary = R.string.susfs_section_mounts_summary,
                entries = susfs?.mountPrefixes.orEmpty(),
                used = susfs?.mountsUsed,
                capacity = susfs?.mountsCapacity,
                addLabel = R.string.susfs_add_mount,
                addHint = R.string.susfs_add_mount_hint,
                draft = ui.drafts[SusfsList.Mounts].orEmpty(),
                editable = editable,
                emptyText = R.string.susfs_empty_mounts,
                // The module has no bulk clear for prefixes; only module names have one.
                clearLabel = null,
                clearEnabled = false,
            ),
            section(
                list = SusfsList.Paths,
                title = R.string.susfs_section_paths,
                summary = R.string.susfs_section_paths_summary,
                entries = susfs?.paths.orEmpty(),
                used = null,
                capacity = null,
                addLabel = R.string.susfs_add_path,
                addHint = R.string.susfs_add_path_hint,
                draft = ui.drafts[SusfsList.Paths].orEmpty(),
                editable = editable,
                emptyText = R.string.susfs_empty_paths,
                clearLabel = null,
                clearEnabled = false,
            ),
        ),
        togglesSection = stringResource(R.string.susfs_section_switches),
        loggingLabel = stringResource(R.string.susfs_logging),
        loggingSummary = stringResource(R.string.susfs_logging_summary),
        logging = susfs?.logging == true,
        avcLabel = stringResource(R.string.susfs_avc),
        avcSummary = stringResource(R.string.susfs_avc_summary),
        avc = susfs?.avc == true,
        avcDetail = susfs?.avcDetail.orEmpty(),
        // `su_sid=0` means the module could not resolve this device's root domain, so
        // the kernel refuses to arm the spoof. Do not draw a switch that cannot move.
        avcEnabled = editable && susfs?.avcDetail?.contains("su_sid=0") != true,
        avcBlockedHint = if (susfs?.avcDetail?.contains("su_sid=0") == true) {
            stringResource(R.string.susfs_avc_blocked)
        } else {
            null
        },
        controlsEnabled = editable,
        factsSection = stringResource(R.string.susfs_section_facts),
        facts = susfs?.let { facts(it) }.orEmpty(),
        error = ui.error,
        report = ui.report,
        note = stringResource(R.string.susfs_note),
    )
    val actions = SusfsActions(
        onBack = dropUnlessResumed { navigator.pop() },
        onDraftChange = model::setDraft,
        onAdd = model::add,
        onRemove = model::remove,
        onClear = model::clear,
        onToggleLogging = model::setLogging,
        onToggleAvc = model::setAvc,
        onLoadNow = model::loadNow,
        onApplyRules = model::applyRules,
    )

    when (LocalUiMode.current) {
        UiMode.Miuix -> SusfsScreenMiuix(state, actions)
        UiMode.Material -> SusfsScreenMaterial(state, actions)
    }
}

@Composable
private fun section(
    list: SusfsList,
    title: Int,
    summary: Int,
    entries: List<String>,
    used: Int?,
    capacity: Int?,
    addLabel: Int,
    addHint: Int,
    draft: String,
    editable: Boolean,
    emptyText: Int,
    clearLabel: Int?,
    clearEnabled: Boolean,
) = SusfsSection(
    list = list,
    title = stringResource(title),
    summary = stringResource(summary),
    entries = entries,
    usage = if (used != null && capacity != null) "$used / $capacity" else null,
    addLabel = stringResource(addLabel),
    addAction = stringResource(R.string.susfs_add),
    addHint = stringResource(addHint),
    draft = draft,
    canAdd = editable && draft.isNotBlank(),
    editable = editable,
    emptyText = stringResource(emptyText),
    removeAction = stringResource(R.string.susfs_remove),
    clearLabel = clearLabel?.let { stringResource(it) },
    clearEnabled = clearEnabled,
)

@Composable
private fun facts(state: SusfsState): List<SusfsFact> = buildList {
    if (state.kmi.isNotBlank()) add(SusfsFact(stringResource(R.string.susfs_fact_kmi), state.kmi))
    add(SusfsFact(stringResource(R.string.susfs_fact_expose_proc), onOff(state.exposeProc)))
    add(SusfsFact(stringResource(R.string.susfs_fact_hide_from_apps), onOff(state.hideFromApps)))
    add(SusfsFact(stringResource(R.string.susfs_fact_no_extra), onOff(state.noExtra)))
    if (state.minMountId.isNotBlank()) {
        add(SusfsFact(stringResource(R.string.susfs_fact_min_mount_id), state.minMountId))
    }
    if (state.hooks.isNotBlank()) {
        add(SusfsFact(stringResource(R.string.susfs_fact_hooks), state.hooks))
    }
    // What the next boot will replay. It can be lower than the tables above when
    // a rule was written straight into the module and never saved.
    state.ruleCount?.let { add(SusfsFact(stringResource(R.string.susfs_fact_rules), it.toString())) }
}

/** The module reports these as `1`/`0`, `Y`/`N` or its own word; keep any of them readable. */
@Composable
private fun onOff(value: String): String = when (value.trim().lowercase()) {
    "", "-", "?" -> stringResource(R.string.susfs_fact_unknown)
    "1", "y", "yes", "on", "true" -> stringResource(R.string.susfs_fact_on)
    "0", "n", "no", "off", "false" -> stringResource(R.string.susfs_fact_off)
    else -> value
}
