package me.weishu.claudsu.ui.screen.scriptreview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.weishu.claudsu.R
import me.weishu.claudsu.data.scriptreview.ScriptReviewConfig
import me.weishu.claudsu.data.scriptreview.ScriptReviewGrant
import me.weishu.claudsu.data.scriptreview.ScriptReviewJson
import me.weishu.claudsu.data.scriptreview.ScriptReviewKernelState
import me.weishu.claudsu.data.scriptreview.ScriptReviewRepository
import me.weishu.claudsu.data.scriptreview.ScriptReviewRequest
import me.weishu.claudsu.data.scriptreview.ScriptReviewStrategy
import me.weishu.claudsu.ui.component.material.ExpressiveButton
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton
import me.weishu.claudsu.ui.component.material.ExpressiveTextField
import me.weishu.claudsu.ui.screen.scriptreview.ai.ScriptAiSettingsPanel
import me.weishu.claudsu.ui.workspace.WorkspaceChoice
import me.weishu.claudsu.ui.workspace.WorkspaceToggle
import me.weishu.claudsu.ui.workspace.probe

data class ScriptReviewPanelState(
    val config: ScriptReviewConfig? = null,
    val pending: List<ScriptReviewRequest>? = null,
    val history: List<ScriptReviewRequest>? = null,
    val grants: List<ScriptReviewGrant>? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: String? = null,
)

@Composable
fun ScriptReviewPanel(repository: ScriptReviewRepository = ScriptReviewRepository.shared) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var state by remember { mutableStateOf(ScriptReviewPanelState()) }

    suspend fun refresh(after: suspend () -> Unit = {}) {
        // Do not present a previous read as the result of a new or failed update.
        state = ScriptReviewPanelState(loading = true, busy = state.busy)
        val readback = repository.readback(after)
        state = ScriptReviewPanelState(readback.config, readback.pending, readback.history, readback.grants,
            loading = false, busy = state.busy, error = readback.error)
    }

    fun act(block: suspend () -> Unit) {
        if (state.busy) return
        state = state.copy(busy = true)
        scope.launch {
            try { refresh(block) }
            finally { state = state.copy(busy = false) }
        }
    }
    LaunchedEffect(repository) { refresh() }
    ScriptReviewPanelBody(
        state = state,
        onRefresh = { act {} },
        onStrategy = { strategy -> act { repository.setStrategy(strategy) } },
        onDirectConfirm = { enabled -> act { repository.setDirectConfirm(enabled) } },
        onTimeout = { seconds -> act { repository.setTimeout(seconds) } },
        onOpen = { id -> context.startActivity(ScriptReviewActivity.intent(context, id)) },
        onRevoke = { id -> act { repository.revoke(id) } },
        onPolicy = { uid, policy -> act { repository.sourcePolicy(uid, policy) } },
        sourceLabel = { uid -> resolveScriptReviewSource(context, uid) },
        aiSettings = { ScriptAiSettingsPanel() },
    )
}

/** Pure UI surface, with no daemon calls, network requests or source-content reads. */
@Composable
fun ScriptReviewPanelBody(
    state: ScriptReviewPanelState,
    onRefresh: () -> Unit,
    onStrategy: (String) -> Unit,
    onDirectConfirm: (Boolean) -> Unit,
    onTimeout: (Int) -> Unit,
    onOpen: (String) -> Unit,
    onRevoke: (String) -> Unit,
    onPolicy: (Int, String) -> Unit,
    sourceLabel: (Int) -> String = { "UID=$it" },
    aiSettings: @Composable () -> Unit = {},
) {
    val config = state.config
    val unknown = stringResource(R.string.script_review_unknown)
    val enabled = !state.busy && !state.loading && config != null
    var timeout by remember(config?.timeoutSeconds) { mutableStateOf(config?.timeoutSeconds?.toString().orEmpty()) }
    var policyUid by rememberSaveable { mutableStateOf("") }
    var selectedHistory by rememberSaveable { mutableStateOf<String?>(null) }
    var showAi by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var showGrants by rememberSaveable { mutableStateOf(false) }
    val uid = policyUid.toIntOrNull()?.takeIf { it >= 0 }
    val policy = config?.sourcePolicies?.firstOrNull { it.uid == uid }?.policy

    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).then(probe("review.panel")), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.script_review_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.script_review_intro), style = MaterialTheme.typography.bodySmall)
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.then(probe("review.error"))) }
        config?.settingsError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (config != null) {
            WorkspaceChoice(stringResource(R.string.script_review_strategy), stringResource(strategySummary(config.effectiveStrategy)),
                choices = ScriptReviewStrategy.ALL.map { stringResource(strategyLabel(it)) },
                selected = ScriptReviewStrategy.ALL.indexOf(config.effectiveStrategy).coerceAtLeast(0),
                enabled = enabled, onSelect = { onStrategy(ScriptReviewStrategy.ALL[it]) })
            WorkspaceToggle(stringResource(R.string.script_review_direct), stringResource(R.string.script_review_direct_description),
                checked = config.directConfirm, enabled = enabled, onChange = onDirectConfirm)
        } else {
            ReviewField(stringResource(R.string.script_review_strategy), unknown)
            ReviewField(stringResource(R.string.script_review_direct), unknown)
        }
        val kernelState = config?.kernelState ?: ScriptReviewKernelState.UNKNOWN
        ReviewField(stringResource(R.string.script_review_kernel), stringResource(scriptReviewKernelLabel(kernelState)))
        ReviewField(stringResource(R.string.script_review_broker), stringResource(scriptReviewBrokerLabel(kernelState)))
        if (config?.effectiveStrategy == ScriptReviewStrategy.OFF && kernelState != ScriptReviewKernelState.DISABLED) {
            Text(stringResource(R.string.script_review_off_unconfirmed), color = MaterialTheme.colorScheme.error)
        }
        if (config != null) {
            ReviewField(stringResource(R.string.script_review_kernel_supported), stringResource(
                if (config.kernelSupported) R.string.script_review_yes else R.string.script_review_no))
            if (config.kernelDetail.isNotBlank()) Text(config.kernelDetail, style = MaterialTheme.typography.bodySmall)
        }
        ReviewField(stringResource(R.string.script_review_coverage), config?.coverage?.joinToString("\n").orEmpty().ifBlank { unknown })
        ReviewField(stringResource(R.string.script_review_limitations), config?.limitations?.joinToString("\n").orEmpty().ifBlank { unknown })
        ExpressiveTextField(value = timeout, onValueChange = { timeout = it }, enabled = enabled,
            label = stringResource(R.string.script_review_timeout), singleLine = true, modifier = Modifier.fillMaxWidth())
        ExpressiveTextButton(text = stringResource(R.string.script_review_save_timeout),
            enabled = enabled && timeout.toIntOrNull()?.let { it in 5..120 } == true,
            onClick = { timeout.toIntOrNull()?.takeIf { it in 5..120 }?.let(onTimeout) })
        ExpressiveTextButton(text = stringResource(R.string.script_review_refresh), enabled = !state.loading && !state.busy,
            onClick = onRefresh, modifier = Modifier.fillMaxWidth())
        HorizontalDivider()
        Text(stringResource(R.string.script_review_pending), style = MaterialTheme.typography.titleMedium)
        if (state.pending == null) Text(unknown)
        else if (state.pending.isEmpty()) Text(stringResource(R.string.script_review_no_pending))
        else state.pending.forEach { request ->
            ReviewField(request.execution.entry.ifBlank { request.execution.program.ifBlank { request.id } },
                "${request.report.risk} · ${sourceLabel(request.source.uid)}")
            ExpressiveButton(text = stringResource(R.string.script_review_open), enabled = !state.busy,
                onClick = { onOpen(request.id) }, modifier = Modifier.fillMaxWidth())
        }
        HorizontalDivider()
        ExpressiveTextButton(text = stringResource(R.string.script_review_history), onClick = { showHistory = !showHistory })
        if (showHistory) {
            if (state.history == null) Text(unknown)
            else if (state.history.isEmpty()) Text(stringResource(R.string.script_review_no_history))
            else state.history.take(50).forEach { record ->
                ExpressiveTextButton(text = listOf(record.id, record.decision, record.outcome).filter { it.isNotBlank() }.joinToString(" · "),
                    onClick = { selectedHistory = if (selectedHistory == record.id) null else record.id }, modifier = Modifier.fillMaxWidth())
                if (selectedHistory == record.id) {
                    ScriptReviewCard(record, sourceLabel(record.source.uid), nowSeconds = 0L, showDecisions = false)
                }
            }
            Text(stringResource(R.string.script_review_history_description), style = MaterialTheme.typography.bodySmall)
        }
        ExpressiveTextButton(text = stringResource(R.string.script_review_grants), onClick = { showGrants = !showGrants })
        if (showGrants) {
            if (state.grants == null) Text(unknown)
            else if (state.grants.isEmpty()) Text(stringResource(R.string.script_review_no_grants))
            else state.grants.forEach { grant ->
                ReviewField("${grant.kind} · UID=${grant.uid}", "${grant.digest}\n" +
                    stringResource(R.string.script_review_grant_expiry, ScriptReviewJson.timestampText(grant.expiresAt)))
                ExpressiveTextButton(text = stringResource(R.string.script_review_revoke), onClick = { onRevoke(grant.id) },
                    enabled = !state.busy, modifier = Modifier.fillMaxWidth())
            }
        }
        Text(stringResource(R.string.script_review_source_policy), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.script_review_source_policy_description), style = MaterialTheme.typography.bodySmall)
        config?.sourcePolicies?.forEach { saved ->
            ReviewField(sourceLabel(saved.uid), saved.policy)
        }
        ExpressiveTextField(value = policyUid, onValueChange = { policyUid = it }, singleLine = true,
            label = "UID", enabled = enabled, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.script_review_policy_current, policy ?: unknown), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ExpressiveTextButton(text = stringResource(R.string.script_review_ask), enabled = enabled && uid != null,
                onClick = { uid?.let { onPolicy(it, "ask") } }, modifier = Modifier.weight(1f))
            ExpressiveTextButton(text = stringResource(R.string.script_review_always_deny), enabled = enabled && uid != null,
                onClick = { uid?.let { onPolicy(it, "deny") } }, modifier = Modifier.weight(1f))
        }
        ExpressiveTextButton(text = stringResource(R.string.script_review_ai_settings), onClick = { showAi = !showAi })
        if (showAi) aiSettings()
        HorizontalDivider()
    }
}

internal fun scriptReviewKernelLabel(state: ScriptReviewKernelState): Int = when (state) {
    ScriptReviewKernelState.ACTIVE, ScriptReviewKernelState.BROKER_OFFLINE -> R.string.script_review_kernel_active
    ScriptReviewKernelState.DISABLED -> R.string.script_review_kernel_inactive
    ScriptReviewKernelState.UNKNOWN -> R.string.script_review_unknown
}

internal fun scriptReviewBrokerLabel(state: ScriptReviewKernelState): Int = when (state) {
    ScriptReviewKernelState.ACTIVE -> R.string.script_review_broker_online
    ScriptReviewKernelState.BROKER_OFFLINE -> R.string.script_review_broker_offline
    ScriptReviewKernelState.DISABLED -> R.string.script_review_broker_not_required
    ScriptReviewKernelState.UNKNOWN -> R.string.script_review_unknown
}

private fun strategyLabel(strategy: String): Int = when (strategy) {
    ScriptReviewStrategy.OBSERVE -> R.string.script_review_strategy_observe
    ScriptReviewStrategy.SMART -> R.string.script_review_strategy_smart
    ScriptReviewStrategy.STRICT -> R.string.script_review_strategy_strict
    else -> R.string.script_review_strategy_off
}

private fun strategySummary(strategy: String): Int = when (strategy) {
    ScriptReviewStrategy.OBSERVE -> R.string.script_review_strategy_observe_description
    ScriptReviewStrategy.SMART -> R.string.script_review_strategy_smart_description
    ScriptReviewStrategy.STRICT -> R.string.script_review_strategy_strict_description
    else -> R.string.script_review_strategy_off_description
}
