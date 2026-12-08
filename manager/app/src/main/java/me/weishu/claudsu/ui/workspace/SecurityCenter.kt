package me.weishu.claudsu.ui.workspace

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.BuildConfig
import kotlinx.coroutines.launch
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.util.SecurityBlocker
import me.weishu.claudsu.ui.util.SecurityDiagnosis
import me.weishu.claudsu.ui.util.SecurityEventRow
import me.weishu.claudsu.ui.util.SecurityVersions
import me.weishu.claudsu.ui.util.diagnoseSecurity
import me.weishu.claudsu.ui.util.SecurityReport
import me.weishu.claudsu.ui.util.SecurityRuleRow
import me.weishu.claudsu.ui.util.loadSecurityEvents
import me.weishu.claudsu.ui.util.loadSecurityReport
import me.weishu.claudsu.ui.util.runPartitions
import me.weishu.claudsu.ui.util.runSecurity

/**
 * The security console: the mode in effect, the whitelist, and what the kernel decided.
 *
 * Every line comes from `csud security …` in this request - the mode is re-pushed and read back by
 * the daemon, and the audit rows are drained out of the kernel's ring. When the daemon cannot be
 * reached the panel says so instead of showing the last answer it remembers: a stale "observe" is
 * worse than no answer, because it looks like a policy.
 */
@Composable
fun SecurityCenter() {
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf(SecurityReport()) }
    var events by remember { mutableStateOf(emptyList<SecurityEventRow>()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("all") }
    var diagnosis by remember {
        mutableStateOf(SecurityDiagnosis(SecurityBlocker.NONE, SecurityVersions(BuildConfig.VERSION_NAME)))
    }

    suspend fun refresh() {
        val answer = loadSecurityReport()
        report = answer
        events = loadSecurityEvents()
        loading = false
        // The order is fixed: kernel hooks, then the daemon, then versions. A console that says
        // "cannot connect" for all three sends the reader to the wrong layer.
        // The app's uid cannot read /proc/kallsyms (0400 root), so the old direct read always
        // failed and the console declared the kernel hookless on kernels that had every hook.
        // Ask the daemon instead: it runs as root and its answer is the same evidence, with the
        // extra proof that the guard ioctl itself works.
        diagnosis = diagnoseSecurity(
            kernelHooks = if (answer.error == null) answer.kernelOk else null,
            daemonAnswered = answer.error == null,
            daemonKernelOk = if (answer.error == null) answer.kernelOk else null,
            versions = SecurityVersions(app = BuildConfig.VERSION_NAME, daemon = answer.version),
            detail = answer.error,
        )
    }

    LaunchedEffect(Unit) {
        runCatching { refresh() }.onFailure {
            report = SecurityReport(error = it.message ?: "csud did not answer")
            loading = false
        }
    }

    fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { block(); refresh() }
                .onFailure { report = report.copy(error = it.message ?: "csud refused") }
            busy = false
        }
    }

    SecurityCenterBody(
        report = report,
        events = events,
        loading = loading,
        busy = busy,
        filter = filter,
        onFilter = { filter = it },
        onMode = { wanted -> act { runSecurity("mode $wanted") } },
        onAdd = { kind, subject, hash, once ->
            act {
                val tail = if (once) " --once" else ""
                runSecurity("add $kind $subject $hash$tail")
            }
        },
        onRemove = { rule -> act { runSecurity("remove ${rule.kind} ${rule.subject}") } },
        onClear = { act { runSecurity("clear") } },
        diagnosis = diagnosis,
        onRestartDaemon = {
            if (!busy) {
                busy = true
                scope.launch {
                    runCatching { refresh() }
                    busy = false
                }
            }
        },
    )
}

@Composable
internal fun SecurityCenterBody(
    report: SecurityReport,
    events: List<SecurityEventRow>,
    loading: Boolean,
    busy: Boolean,
    filter: String,
    onFilter: (String) -> Unit,
    onMode: (String) -> Unit,
    onAdd: (kind: String, subject: String, hash: String, once: Boolean) -> Unit,
    onRemove: (SecurityRuleRow) -> Unit,
    onClear: () -> Unit,
    diagnosis: SecurityDiagnosis = SecurityDiagnosis(SecurityBlocker.NONE, SecurityVersions(app = "")),
    onRestartDaemon: () -> Unit = {},
) {
    var name by remember { mutableStateOf("") }
    var hash by remember { mutableStateOf("") }
    var once by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf("module") }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (diagnosis.readOnly) {
            val why = when (diagnosis.blocker) {
                SecurityBlocker.KERNEL_HOOKS -> stringResource(R.string.security_blocker_kernel_hooks)
                SecurityBlocker.DAEMON -> stringResource(R.string.security_blocker_daemon)
                SecurityBlocker.VERSION -> stringResource(R.string.security_blocker_version)
                SecurityBlocker.NONE -> ""
            }
            // Plain text rather than WorkspaceNotice: the notice draws COUI's backdrop, and a
            // diagnostic line must be readable on every skin, including the ones without it.
            Text(
                text = why,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.fillMaxWidth().then(probe("sec.blocker")),
            )
            if (diagnosis.versionMismatch) {
                Text(
                    text = stringResource(
                        R.string.security_blocker_versions_fmt,
                        diagnosis.versions.app,
                        diagnosis.versions.daemon ?: "—",
                        diagnosis.versions.kernel ?: "—",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().then(probe("sec.versions")),
                )
            }
            if (diagnosis.daemonDown) {
                TextButton(
                    onClick = onRestartDaemon,
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = 48.dp).then(probe("sec.restart_daemon")),
                ) { Text(stringResource(R.string.security_restart_daemon)) }
                diagnosis.detail?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp).then(probe("sec.mode")),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.security_mode_label), style = MaterialTheme.typography.bodyMedium)
            ModeButton(
                text = stringResource(R.string.security_mode_observe),
                selected = !report.enforcing,
                enabled = !busy && !diagnosis.readOnly,
                onClick = { onMode(SecurityReport.MODE_OBSERVE) },
            )
            ModeButton(
                text = stringResource(R.string.security_mode_enforce),
                selected = report.enforcing,
                enabled = !busy && !diagnosis.readOnly,
                onClick = { onMode(SecurityReport.MODE_ENFORCE) },
            )
        }

        Text(
            text = stringResource(R.string.security_dep_kernel),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().then(probe("sec.dep_kernel")),
        )

        val kernelLine = when {
            loading -> stringResource(R.string.security_loading)
            diagnosis.hooksMissing -> stringResource(R.string.security_kernel_no_hooks)
            report.error != null -> stringResource(R.string.security_kernel_down)
            report.kernelOk -> stringResource(R.string.security_kernel_ok)
            else -> stringResource(R.string.security_kernel_down)
        }
        Text(
            text = kernelLine,
            style = MaterialTheme.typography.bodySmall,
            color = if (report.error == null && report.kernelOk) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.error
            },
            modifier = Modifier.fillMaxWidth().then(probe("sec.kernel")),
        )

        Text(
            text = if (diagnosis.readOnly) stringResource(R.string.security_rules_title_unknown)
            else stringResource(R.string.security_rules_title, report.rules.size),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.fillMaxWidth().then(probe("sec.rules_title")),
        )
        if (report.rules.isEmpty()) {
            Text(
                text = stringResource(R.string.security_rule_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(Modifier.fillMaxWidth().then(probe("sec.rules")), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                report.rules.forEachIndexed { index, rule ->
                    Row(
                        modifier = Modifier.fillMaxWidth().then(probe("sec.rule_$index")),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = rule.subject,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                        )
                        Text(
                            text = rule.hash?.take(16) ?: "-",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        if (rule.once) {
                            Text(
                                text = stringResource(R.string.security_add_once),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        TextButton(onClick = { onRemove(rule) }, enabled = !busy && !diagnosis.readOnly) {
                            Text(stringResource(R.string.security_remove_action))
                        }
                    }
                }
            }
        }

        Text(
            text = stringResource(R.string.security_add_title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.fillMaxWidth().then(probe("sec.add_title")),
        )
        Text(
            text = stringResource(R.string.security_dep_daemon),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().then(probe("sec.dep_daemon")),
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModeButton(
                text = stringResource(R.string.security_add_kind_module),
                selected = kind == "module",
                enabled = !busy && !diagnosis.readOnly,
                onClick = { kind = "module" },
            )
            ModeButton(
                text = stringResource(R.string.security_add_kind_block),
                selected = kind == "block",
                enabled = !busy && !diagnosis.readOnly,
                onClick = { kind = "block" },
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                enabled = !busy && !diagnosis.readOnly,
                label = { Text(stringResource(R.string.security_add_name)) },
                singleLine = true,
                modifier = Modifier.weight(1f).then(probe("sec.add_name")),
            )
            OutlinedTextField(
                value = hash,
                onValueChange = { hash = it },
                enabled = !busy && !diagnosis.readOnly && kind == "module",
                label = { Text(stringResource(R.string.security_add_hash)) },
                singleLine = true,
                modifier = Modifier.weight(1f).then(probe("sec.add_hash")),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Checkbox(checked = once, onCheckedChange = { once = it }, enabled = !busy)
            Text(stringResource(R.string.security_add_once), style = MaterialTheme.typography.bodySmall)
            TextButton(
                onClick = {
                    if (name.isNotBlank() && (kind != "module" || hash.length >= 32)) {
                        onAdd(kind, name.trim(), if (kind == "module") hash.trim() else "-", once)
                        name = ""
                        hash = ""
                        once = false
                    }
                },
                enabled = !busy && !diagnosis.readOnly && name.isNotBlank() && (kind != "module" || hash.length >= 32),
                modifier = Modifier.then(probe("sec.add_action")),
            ) {
                Text(stringResource(R.string.security_add_action))
            }
        }

        // Title and summary own the full width; the filters get their own scrollable row. The
        // two used to share one row, and at 360 dp the three buttons were drawn on top of the
        // counts - a gate failure the audit could not see because nothing measured that pair.
        Column(modifier = Modifier.fillMaxWidth().padding(top = 2.dp).then(probe("sec.audit_title"))) {
            Text(
                text = stringResource(R.string.security_audit_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = if (diagnosis.readOnly) stringResource(R.string.security_audit_summary_unknown)
                else stringResource(
                    R.string.security_audit_summary,
                    events.count { it.allow },
                    events.count { !it.allow },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                modifier = Modifier.fillMaxWidth().then(probe("sec.audit_summary")),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .then(probe("sec.filters")),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModeButton(
                text = stringResource(R.string.security_filter_all),
                selected = filter == "all",
                enabled = !diagnosis.readOnly,
                onClick = { onFilter("all") },
            )
            ModeButton(
                text = stringResource(R.string.security_filter_module),
                selected = filter == "module",
                enabled = !diagnosis.readOnly,
                onClick = { onFilter("module") },
            )
            ModeButton(
                text = stringResource(R.string.security_filter_power),
                selected = filter == "power",
                enabled = !diagnosis.readOnly,
                onClick = { onFilter("power") },
            )
            ModeButton(
                text = stringResource(R.string.security_filter_block),
                selected = filter == "block",
                enabled = !diagnosis.readOnly,
                onClick = { onFilter("block") },
            )
        }

        val shown = events.filter {
            when (filter) {
                "module" -> it.kind == "MODULE_LOAD"
                "power" -> it.kind == "POWER"
                "block" -> it.kind == "BLOCK"
                else -> true
            }
        }
        if (shown.isEmpty()) {
            Text(
                text = stringResource(R.string.security_audit_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().then(probe("sec.rows")),
            )
        } else {
            Column(Modifier.fillMaxWidth().then(probe("sec.rows")), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                shown.take(20).forEachIndexed { index, event ->
                    Text(
                        text = buildString {
                            append(clock(event.at))
                            append("  ")
                            append(if (event.allow) "allow" else "deny")
                            append("  ")
                            append(event.kind)
                            append("  uid=")
                            append(event.uid)
                            append(" pid=")
                            append(event.pid)
                            append(" ")
                            append(event.comm)
                            append(" ")
                            append(event.target)
                            append("  ")
                            append(event.reason)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = if (event.allow) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth().then(probe("sec.row_$index")),
                    )
                }
            }
        }

        Text(
            text = stringResource(R.string.security_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp).then(probe("sec.note")),
        )
        TextButton(
            onClick = onClear,
            enabled = !busy && !diagnosis.readOnly && events.isNotEmpty(),
            modifier = Modifier.align(Alignment.End).then(probe("sec.clear")),
        ) {
            Text(stringResource(R.string.security_clear))
        }
    }
}

@Composable
private fun ModeButton(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Text(
            text = text,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun clock(atMillis: Long): String {
    val seconds = (atMillis / 1000L) % 86_400L
    return "%02d:%02d:%02d".format(seconds / 3600, (seconds / 60) % 60, seconds % 60)
}

/**
 * The fingerprints of every partition, and the baseline they are compared against.
 *
 * The baseline is ours: it is recorded when this daemon installs itself and after every
 * write it performs, so a boot image we flashed is the normal state, not a mismatch. The
 * rows are the raw `partitions status` output because a digest is only useful when the
 * person can see which partition it belongs to.
 */
@Composable
fun PartitionsPanel() {
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf(emptyList<String>()) }
    var mismatch by remember { mutableStateOf(emptyList<String>()) }
    var recorded by remember { mutableStateOf(true) }
    var watched by remember { mutableStateOf(0) }
    var volatile by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }

    suspend fun refresh() {
        val (_, status) = runPartitions("status")
        recorded = status.lineSequence().any { it.startsWith("baseline:") && !it.contains("none") }
        watched = status.lineSequence().firstOrNull { it.startsWith("watched:") }
            ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
        volatile = status.lineSequence().firstOrNull { it.startsWith("volatile:") }
            ?.substringAfter(':')?.trim()?.substringBefore(' ')?.toIntOrNull() ?: 0
        mismatch = status.lineSequence()
            .dropWhile { !it.startsWith("mismatches:") }
            .drop(1)
            .takeWhile { it.startsWith("  ") }
            .map { it.trim() }
            .toList()
        rows = status.lineSequence()
            .dropWhile { !it.startsWith("partitions:") }
            .drop(1)
            .filter { it.startsWith("  ") }
            .map { line ->
                val parts = line.trim().split(' ').filter { it.isNotEmpty() }
                // A volatile partition is recorded but never compared, so the row says so;
                // otherwise a digest that never matters looks like one that does.
                val mark = if (line.endsWith("(volatile)")) " ·" else ""
                parts.getOrElse(0) { "" } + "  " + parts.getOrElse(1) { "" } + "  " +
                    parts.getOrElse(2) { "" }.take(12) + mark
            }
            .toList()
    }

    // Same guard as the security panel: an unreachable daemon leaves the panel on its
    // "no baseline / nothing watched" state instead of throwing out of the composition.
    LaunchedEffect(Unit) { runCatching { refresh() } }

    PartitionsPanelBody(
        recorded = recorded,
        watched = watched,
        volatile = volatile,
        mismatch = mismatch,
        rows = rows,
        busy = busy,
        onVerify = {
            if (!busy) {
                busy = true
                scope.launch {
                    runCatching {
                        runPartitions("verify")
                        refresh()
                    }
                    busy = false
                }
            }
        },
        onRecord = {
            if (!busy) {
                busy = true
                scope.launch {
                    runCatching {
                        runPartitions("baseline")
                        refresh()
                    }
                    busy = false
                }
            }
        },
    )
}

@Composable
fun PartitionsPanelBody(
    recorded: Boolean,
    watched: Int,
    volatile: Int,
    mismatch: List<String>,
    rows: List<String>,
    busy: Boolean,
    onVerify: () -> Unit,
    onRecord: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Same reason as the security panel: the group header is the title.
        Column(Modifier.fillMaxWidth().then(probe("part.status")), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (mismatch.isEmpty()) {
                Text(
                    text = stringResource(if (recorded) R.string.partitions_ok else R.string.partitions_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (recorded) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = stringResource(R.string.partitions_mismatch, mismatch.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                mismatch.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        Column(Modifier.fillMaxWidth().then(probe("part.rows")), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            rows.forEach { row ->
                Text(
                    text = row,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (rows.isNotEmpty()) {
            Text(
                text = stringResource(R.string.partitions_counts, watched, volatile),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.then(probe("part.counts")),
            )
        }
        Row(modifier = Modifier.fillMaxWidth().padding(top = 2.dp).then(probe("part.actions")), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onVerify, enabled = !busy && recorded, modifier = Modifier.then(probe("part.verify"))) {
                Text(stringResource(R.string.partitions_verify))
            }
            TextButton(onClick = onRecord, enabled = !busy, modifier = Modifier.then(probe("part.record"))) {
                Text(stringResource(R.string.partitions_record))
            }
        }
    }
}
