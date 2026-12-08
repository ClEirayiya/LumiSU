package me.weishu.claudsu.ui.screen.security

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.util.EventKind
import me.weishu.claudsu.ui.util.PolicyRule
import me.weishu.claudsu.ui.util.SecurityEvent
import me.weishu.claudsu.ui.util.SecurityMode
import me.weishu.claudsu.ui.util.newestFirst
import me.weishu.claudsu.ui.util.summarize
import me.weishu.claudsu.ui.workspace.WorkspaceLabel
import me.weishu.claudsu.ui.workspace.WorkspaceNotice
import me.weishu.claudsu.ui.workspace.WorkspacePanel
import me.weishu.claudsu.ui.workspace.WorkspaceTextAction
import androidx.compose.ui.res.stringResource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * D1 / D2: what the security centre shows once the policy engine exists.
 *
 * Three states, all driven by the same data the daemon writes: nothing yet, some events,
 * and the whitelist being edited. The page never keeps its own copy of either file, so
 * "what the UI says" and "what is on disk" cannot disagree.
 */
internal data class SecurityAuditUiState(
    val mode: SecurityMode = SecurityMode.OBSERVE,
    val events: List<SecurityEvent> = emptyList(),
    val rules: List<PolicyRule> = emptyList(),
    /** False when the rules file could not be read: the page then says everything is allowed. */
    val policyHealthy: Boolean = true,
)

@Composable
internal fun SecurityAuditPanel(
    state: SecurityAuditUiState,
    modifier: Modifier = Modifier,
    onRevoke: ((PolicyRule) -> Unit)? = null,
) {
    val time = remember0Formatter()
    WorkspacePanel(modifier) {
        WorkspaceLabel(stringResource(R.string.security_audit_title))
        // The mode sentence is long on purpose, so it gets its own line: as a label detail
        // it squeezed the title down to one character per line at 424 dp.
        Text(
            stringResource(
                if (state.mode == SecurityMode.ENFORCE) R.string.security_audit_mode_enforce
                else R.string.security_audit_mode_observe,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!state.policyHealthy) {
            WorkspaceNotice(stringResource(R.string.security_audit_unreadable), error = true)
        }
        val (allowed, denied) = summarize(state.events)
        Text(
            stringResource(R.string.security_audit_summary, allowed, denied),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (state.events.isEmpty() && state.rules.isEmpty()) {
            Text(
                stringResource(R.string.security_audit_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@WorkspacePanel
        }

        state.events.newestFirst().forEach { event ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        time.format(Date(event.atMillis)),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (event.kind == EventKind.MODULE_LOAD) "MODULE_LOAD" else "POWER",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (event.decision.allow) "allow" else "deny",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (event.decision.allow) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error,
                    )
                    Text(
                        event.decision.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "pid ${event.pid} · uid ${event.uid} · ${event.target}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val where = listOfNotNull(event.packageName, event.exe, event.interpreter).joinToString(" → ")
                if (where.isNotBlank()) {
                    Text(
                        where,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                event.sha256?.let {
                    Text(
                        "sha256 ${it.take(16)}…",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (state.rules.isNotEmpty()) {
            WorkspaceLabel(stringResource(R.string.security_audit_rules))
            state.rules.forEach { rule ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            rule.subject,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            buildString {
                                append(if (rule.kind == EventKind.MODULE_LOAD) "module" else "power")
                                append(if (rule.allow) " · allow" else " · deny")
                                if (rule.once) append(" · once")
                                rule.sha256?.let { append(" · ").append(it.take(12)).append('…') }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (onRevoke != null) {
                        WorkspaceTextAction(stringResource(R.string.security_audit_revoke)) { onRevoke(rule) }
                    }
                }
            }
        }
    }
}

@Composable
private fun remember0Formatter(): SimpleDateFormat {
    // A formatter per composition is cheap and avoids a shared mutable SimpleDateFormat.
    return SimpleDateFormat("HH:mm:ss", Locale.US)
}
