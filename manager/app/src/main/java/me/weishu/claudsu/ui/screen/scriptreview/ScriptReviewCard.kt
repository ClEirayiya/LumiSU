package me.weishu.claudsu.ui.screen.scriptreview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.data.scriptreview.ScriptReviewChoice
import me.weishu.claudsu.data.scriptreview.ScriptReviewJson
import me.weishu.claudsu.data.scriptreview.ScriptReviewRequest
import me.weishu.claudsu.ui.component.material.ExpressiveButton
import me.weishu.claudsu.ui.component.material.ExpressiveCheckbox
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton
import me.weishu.claudsu.ui.component.material.ExpressiveTextField
import me.weishu.claudsu.ui.workspace.probe

/** IO-free card: rendering or recomposition can never answer a request. */
@Composable
fun ScriptReviewCard(
    request: ScriptReviewRequest,
    sourceLabel: String,
    nowSeconds: Long,
    busy: Boolean = false,
    showDecisions: Boolean = true,
    onAnswer: (ScriptReviewChoice, Boolean, String, Int) -> Unit = { _, _, _, _ -> },
    aiContent: @Composable () -> Unit = {},
) {
    var typed by rememberSaveable(request.id, request.digest) { mutableStateOf("") }
    var acknowledged by rememberSaveable(request.id, request.digest) { mutableStateOf(false) }
    var temporary by rememberSaveable(request.id, request.digest) { mutableStateOf(false) }
    var seconds by rememberSaveable(request.id, request.digest) { mutableStateOf("300") }
    val unknown = stringResource(R.string.script_review_unknown)
    val report = request.report
    val canAllow = !busy && request.canAllow(typed, acknowledged, nowSeconds)
    val duration = seconds.toIntOrNull()?.takeIf { it in 1..3600 }

    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.script_review_title), style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.then(probe("review.title")))
        Text(stringResource(R.string.script_review_risk, report.risk),
            color = if (report.requiresAcknowledgement) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.then(probe("review.risk")))
        ReviewField(stringResource(R.string.script_review_summary), report.summary.ifBlank { unknown })
        ReviewField(stringResource(R.string.script_review_completeness), stringResource(
            if (report.complete) R.string.script_review_complete else R.string.script_review_incomplete))
        ReviewField(stringResource(R.string.script_review_target), report.targets.joinToString("\n") {
            "${it.kind}: ${it.value.ifBlank { unknown }}"
        }.ifBlank { unknown }, mono = true)
        ReviewField(stringResource(R.string.script_review_scope), report.scopes.joinToString("\n").ifBlank { unknown })
        ReviewField(stringResource(R.string.script_review_origin), sourceLabel.ifBlank { unknown })
        ReviewField(stringResource(R.string.script_review_process),
            "UID=${request.source.uid}, EUID=${request.source.effectiveUid?.toString() ?: unknown}, PID=${request.source.pid}, PPID=${request.source.ppid}, kind=${request.source.kind}", mono = true)
        request.source.chain.forEach { process ->
            ReviewField(stringResource(R.string.script_review_chain),
                "PID=${process.pid} PPID=${process.ppid} UID=${process.uid}\n${process.executable.ifBlank { unknown }}", mono = true)
        }
        if (request.execution.program.isNotBlank()) {
            ReviewField(stringResource(R.string.script_review_program), request.execution.program, mono = true)
        }
        ReviewField(stringResource(R.string.script_review_arguments),
            ScriptReviewJson.argumentsText(request.execution.args) ?: unknown, mono = true)
        if (request.execution.entry.isNotBlank()) {
            ReviewField(stringResource(R.string.script_review_entry), request.execution.entry, mono = true)
        }
        if (request.execution.cwd.isNotBlank()) {
            ReviewField(stringResource(R.string.script_review_cwd), request.execution.cwd, mono = true)
        }
        ReviewField(stringResource(R.string.script_review_digest), request.digest.ifBlank { unknown }, mono = true)
        ReviewField(stringResource(R.string.script_review_status), request.status.ifBlank { unknown })
        ReviewField(stringResource(R.string.script_review_expires), ScriptReviewJson.timestampText(request.expiresAt).ifBlank { unknown })
        if (request.decision.isNotBlank() || request.outcome.isNotBlank()) {
            ReviewField(stringResource(R.string.script_review_decision), listOf(request.decision, request.outcome).filter { it.isNotBlank() }.joinToString(" / "))
            ReviewField(stringResource(R.string.script_review_finished), ScriptReviewJson.timestampText(request.finishedAt).ifBlank { unknown })
        }
        HorizontalDivider()
        Text(stringResource(R.string.script_review_findings), style = MaterialTheme.typography.titleMedium)
        if (report.findings.isEmpty()) Text(stringResource(R.string.script_review_no_findings), style = MaterialTheme.typography.bodySmall)
        report.findings.forEachIndexed { index, finding ->
            Column(Modifier.fillMaxWidth().then(probe("review.finding_$index")), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${index + 1}. ${finding.kind} / ${finding.risk}", style = MaterialTheme.typography.titleSmall)
                ReviewField(stringResource(R.string.script_review_location), finding.source.ifBlank { unknown } +
                    (finding.line?.let { ":$it" } ?: ""), mono = true)
                ReviewField(stringResource(R.string.script_review_command), finding.command.ifBlank { unknown }, mono = true)
                ReviewField(stringResource(R.string.script_review_target), finding.targets.joinToString("\n").ifBlank { unknown }, mono = true)
                ReviewField(stringResource(R.string.script_review_scope), finding.scope.ifBlank { unknown })
                ReviewField(stringResource(R.string.script_review_reason), finding.reason.ifBlank { unknown })
            }
        }
        Text(stringResource(R.string.script_review_sources), style = MaterialTheme.typography.titleMedium)
        if (report.sources.isEmpty()) Text(unknown, style = MaterialTheme.typography.bodySmall)
        report.sources.forEach { file ->
            ReviewField(file.path.ifBlank { unknown },
                "${file.kind} / ${file.status} / ${file.bytes?.toString() ?: unknown} bytes\n${file.digest.ifBlank { unknown }}", mono = true)
        }
        if (report.limitations.isNotEmpty()) {
            ReviewField(stringResource(R.string.script_review_limitations), report.limitations.joinToString("\n"))
        }
        aiContent()
        if (showDecisions) {
            HorizontalDivider()
            if (!request.canAnswer || request.expired(nowSeconds)) {
                Text(stringResource(R.string.script_review_unavailable), color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.then(probe("review.unavailable")))
            }
            if (report.requiresAcknowledgement) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ExpressiveCheckbox(checked = acknowledged, onCheckedChange = { acknowledged = it }, enabled = !busy,
                        modifier = Modifier.then(probe("review.acknowledged")))
                    Text(stringResource(R.string.script_review_acknowledgement), modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium)
                }
                if (!request.directConfirm) {
                    ExpressiveTextField(value = typed, onValueChange = { typed = it }, singleLine = true,
                        label = stringResource(R.string.script_review_type, request.confirmationToken),
                        enabled = !busy, modifier = Modifier.fillMaxWidth().then(probe("review.typed")))
                }
            }
            ExpressiveButton(text = stringResource(R.string.script_review_allow_once),
                enabled = canAllow, modifier = Modifier.fillMaxWidth().then(probe("review.allow_once")),
                onClick = { onAnswer(ScriptReviewChoice.ALLOW, acknowledged, typed, 300) })
            ExpressiveTextButton(text = stringResource(R.string.script_review_deny),
                enabled = !busy && request.id.isNotBlank() && request.digest.isNotBlank(),
                modifier = Modifier.fillMaxWidth().then(probe("review.deny")),
                onClick = { onAnswer(ScriptReviewChoice.DENY, false, "", 300) })
            ExpressiveTextButton(text = stringResource(R.string.script_review_temporary), onClick = { temporary = !temporary },
                enabled = !busy && request.allowsTemporary, modifier = Modifier.fillMaxWidth())
            if (!request.allowsTemporary) {
                Text(stringResource(R.string.script_review_temporary_unavailable), style = MaterialTheme.typography.bodySmall)
            }
            if (temporary && request.allowsTemporary) {
                Text(stringResource(R.string.script_review_temporary_description), style = MaterialTheme.typography.bodySmall)
                ExpressiveTextField(value = seconds, onValueChange = { seconds = it }, singleLine = true,
                    label = stringResource(R.string.script_review_seconds), modifier = Modifier.fillMaxWidth(), enabled = !busy)
                ExpressiveButton(text = stringResource(R.string.script_review_temporary_confirm), enabled = canAllow && duration != null,
                    onClick = { duration?.let { onAnswer(ScriptReviewChoice.TEMPORARY, acknowledged, typed, it) } },
                    modifier = Modifier.fillMaxWidth().then(probe("review.temporary_confirm")))
            }
        }
    }
}

@Composable
internal fun ReviewField(label: String, value: String, mono: Boolean = false) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer {
            Text(value, style = MaterialTheme.typography.bodyMedium,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default)
        }
    }
}
