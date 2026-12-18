package me.weishu.claudsu.ui.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton
import me.weishu.claudsu.ui.component.material.ExpressiveTextField
import me.weishu.claudsu.ui.util.runBlockGuard

/**
 * The block-device gate, as a setting.
 *
 * Four modes, and `ask` is the default: it stops the command and shows the card;
 * `block` refuses every write without asking (the manager included); `kill` refuses and
 * additionally terminates the process tree behind the write and quarantines the program;
 * `off` stands aside. The install screen owns the on/off switch because that is where the user is
 * already thinking about partitions; this page owns the choice of *how* it stops.
 *
 * [BlockGuardSettings] is the shell that reads and writes csud; [BlockGuardSettingsBody] is the part
 * that can be rendered without one.
 */
@Composable
fun BlockGuardSettings() = BlockGuardPanel(includeStatus = true)

internal data class BlockGuardReadback(
    val mode: String?,
    val status: String = "",
    val failure: Int? = null,
    val detail: String = "",
)

/** The setter's echo is not a readback. Never substitute a requested or default mode. */
internal suspend fun readBlockGuard(
    includeStatus: Boolean,
    commands: List<String> = emptyList(),
    run: suspend (String) -> Pair<Boolean, String> = ::runBlockGuard,
): BlockGuardReadback {
    suspend fun call(args: String): Pair<Boolean, String> = try {
        run(args)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false to (e.message ?: e.javaClass.simpleName)
    }

    var failure: Int? = null
    var detail = ""
    var expectedMode: String? = null
    for (command in commands) {
        val (ok, text) = call(command)
        if (!ok || text.isBlank() || text.startsWith("no output (exit ")) {
            failure = R.string.block_guard_write_failed
            detail = text
            break
        }
        if (command.startsWith("mode ")) expectedMode = command.removePrefix("mode ")
    }
    val (ok, text) = call("mode")
    val mode = parseBlockGuardMode(ok, text)
        ?: return BlockGuardReadback(null, failure = failure ?: R.string.block_guard_read_failed, detail = detail.ifBlank { text })
    if (expectedMode != null && mode != expectedMode) failure = R.string.block_guard_mode_mismatch
    if (!includeStatus) return BlockGuardReadback(mode, failure = failure, detail = detail)

    val (statusOk, status) = call("status")
    if (!statusOk || status.lineSequence().none { it.startsWith("pending:") && it.substringAfter(':').trim().toUIntOrNull() != null }) {
        return BlockGuardReadback(mode, failure = failure ?: R.string.block_guard_status_failed, detail = detail.ifBlank { status })
    }
    return BlockGuardReadback(mode, status.trim(), failure, detail)
}

@Composable
private fun BlockGuardPanel(includeStatus: Boolean) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(BlockGuardReadback(null)) }
    var busy by remember { mutableStateOf(false) }

    fun refresh(vararg commands: String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                state = readBlockGuard(includeStatus, commands.toList())
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }
    val mode = state.mode
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (mode == null) {
            Text(stringResource(R.string.block_guard_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(if (busy || state.failure == null) R.string.block_guard_loading else R.string.block_guard_unknown))
        }
        state.failure?.let { failure ->
            Text(
                text = stringResource(failure) + if (state.detail.isBlank()) "" else "\n" + state.detail.take(300),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.then(probe("guard.error")),
            )
            ExpressiveTextButton(
                text = stringResource(R.string.block_guard_retry_read),
                enabled = !busy,
                onClick = { refresh() },
                modifier = Modifier.then(probe("guard.retry")),
            )
        }
        if (mode == null) return@Column
        if (!includeStatus) {
            WorkspaceToggle(
                title = stringResource(R.string.block_guard_title),
                summary = stringResource(R.string.block_guard_install_summary),
                checked = mode != "off",
                enabled = !busy,
                onChange = { refresh(if (it) "mode ask" else "mode off") },
            )
            return@Column
        }
        val fields = state.status.lineSequence().filter { ':' in it }
            .associate { it.substringBefore(':') to it.substringAfter(':').trim() }
        BlockGuardSettingsBodyContent(
            mode = mode,
            status = state.status,
            busy = busy,
            timeout = fields["timeout"] ?: "90",
            killOnTimeout = fields["timeout_kills"] == "1",
            zeroBudget = fields["zero_budget"] ?: "0",
            zeroWindow = fields["zero_window"] ?: "60",
            spoofMask = fields["spoof_mask"] ?: "0x3f",
            onSetting = { key, value -> refresh("config $key=$value") },
            onSelect = { picked -> BlockGuardModes.getOrNull(picked)?.let { refresh("mode $it") } },
            onReset = { refresh("reset") },
            statusAvailable = state.status.isNotEmpty(),
            onZeroSettings = { budget, window -> refresh("config zero_budget=$budget", "config zero_window=$window") },
        )
    }
}

/** The four modes, in the order the choice row shows them. */
val BlockGuardModes: List<String> = listOf("ask", "block", "kill", "off")

/** Only a successful, single-line mode reply confirms the current selection. */
internal fun parseBlockGuardMode(ok: Boolean, text: String): String? {
    if (!ok) return null
    val line = text.trim()
    if (!line.startsWith("mode:") || '\n' in line || '\r' in line) return null
    return line.removePrefix("mode:").trim().takeIf { it in BlockGuardModes }
}

@Composable
fun BlockGuardSettingsBody(
    mode: String,
    status: String,
    busy: Boolean,
    onSelect: (Int) -> Unit,
    onReset: () -> Unit,
    timeout: String = "90",
    killOnTimeout: Boolean = false,
    zeroBudget: String = "0",
    zeroWindow: String = "60",
    spoofMask: String = "0x3f",
    onSetting: (String, String) -> Unit = { _, _ -> },
) = BlockGuardSettingsBodyContent(
    mode, status, busy, onSelect, onReset, timeout, killOnTimeout, zeroBudget, zeroWindow, spoofMask, onSetting,
    statusAvailable = true, onZeroSettings = null,
)

@Composable
private fun BlockGuardSettingsBodyContent(
    mode: String,
    status: String,
    busy: Boolean,
    onSelect: (Int) -> Unit,
    onReset: () -> Unit,
    timeout: String,
    killOnTimeout: Boolean,
    zeroBudget: String,
    zeroWindow: String,
    spoofMask: String,
    onSetting: (String, String) -> Unit,
    statusAvailable: Boolean,
    onZeroSettings: ((String, String) -> Unit)?,
) {
    val labels = listOf(
        stringResource(R.string.block_guard_mode_ask),
        stringResource(R.string.block_guard_mode_block),
        stringResource(R.string.block_guard_mode_kill),
        stringResource(R.string.block_guard_mode_off),
    )
    val summaries = listOf(
        stringResource(R.string.block_guard_mode_ask_summary),
        stringResource(R.string.block_guard_mode_block_summary),
        stringResource(R.string.block_guard_mode_kill_summary),
        stringResource(R.string.block_guard_mode_off_summary),
    )
    val index = BlockGuardModes.indexOf(mode)
    if (index < 0) {
        Text(stringResource(R.string.block_guard_unknown), modifier = Modifier.then(probe("guard.summary")))
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // The group header already says "Block-device writes"; repeating it here would be the
        // second time the same sentence is on screen.
        Text(
            text = summaries[index],
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.then(probe("guard.summary")),
        )
        // One sentence on the reach of the gate: a mode that reads like "asks before a dd"
        // would surprise the owner the first time a restart is refused.
        Text(
            text = stringResource(R.string.block_guard_scope),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.then(probe("guard.scope")),
        )
        Box(Modifier.fillMaxWidth().then(probe("guard.mode"))) {
            WorkspaceChoice(
                title = stringResource(R.string.block_guard_mode),
                summary = stringResource(R.string.block_guard_mode_summary),
                choices = labels,
                selected = index,
                enabled = !busy,
                onSelect = { picked -> if (!busy && picked in BlockGuardModes.indices) onSelect(picked) },
            )
        }
        if (!statusAvailable) return@Column
        BlockGuardTunablesContent(
            timeout = timeout,
            killOnTimeout = killOnTimeout,
            zeroBudget = zeroBudget,
            zeroWindow = zeroWindow,
            spoofMask = spoofMask,
            busy = busy,
            onSetting = onSetting,
            onZeroSettings = onZeroSettings,
        )
        if (status.isNotEmpty()) {
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp).then(probe("guard.status")),
            )
        }
        ExpressiveTextButton(text = stringResource(R.string.block_guard_forget), onClick = onReset, enabled = !busy, modifier = Modifier.align(Alignment.End).then(probe("guard.reset")))
    }
}

/**
 * The switch the install screen shows inside its advanced options. Kept self-contained so
 * the install state machine does not have to grow a field that only one checkbox uses.
 *
 * On means `ask`, not `block`: the switch enables the guard, the page above chooses how
 * strict it is.
 */
@Composable
fun BlockGuardToggle() = BlockGuardPanel(includeStatus = false)

/**
 * The numbers behind the gate, each one a field the owner can change.
 *
 * They are separate from the mode because they answer different questions: the mode says
 * *what* happens to a write, these say *when* it happens and *how much* is too much. Every
 * field writes one `key=value` through `csud block-guard config`, which the daemon
 * validates instead of silently keeping the old value.
 */
@Composable
fun BlockGuardTunables(
    timeout: String,
    killOnTimeout: Boolean,
    zeroBudget: String,
    zeroWindow: String,
    spoofMask: String,
    busy: Boolean,
    onSetting: (String, String) -> Unit,
) = BlockGuardTunablesContent(
    timeout, killOnTimeout, zeroBudget, zeroWindow, spoofMask, busy, onSetting,
    onZeroSettings = null,
)

@Composable
private fun BlockGuardTunablesContent(
    timeout: String,
    killOnTimeout: Boolean,
    zeroBudget: String,
    zeroWindow: String,
    spoofMask: String,
    busy: Boolean,
    onSetting: (String, String) -> Unit,
    onZeroSettings: ((String, String) -> Unit)?,
) {
    var timeoutText by remember(timeout) { mutableStateOf(timeout) }
    var budgetText by remember(zeroBudget) { mutableStateOf(zeroBudget) }
    var windowText by remember(zeroWindow) { mutableStateOf(zeroWindow) }
    var maskText by remember(spoofMask) { mutableStateOf(spoofMask) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.block_guard_timeout_title),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.then(probe("guard.timeout.title")),
        )
        Text(
            text = stringResource(R.string.block_guard_timeout_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            ExpressiveTextField(
                value = timeoutText,
                onValueChange = { timeoutText = it.filter(Char::isDigit) },
                singleLine = true,
                label = stringResource(R.string.block_guard_timeout_seconds),
                modifier = Modifier.weight(1f).then(probe("guard.timeout.field")),
            )
            ExpressiveTextButton(text = stringResource(R.string.block_guard_apply), enabled = !busy && timeoutText.isNotEmpty() && timeoutText != timeout, onClick = { onSetting("timeout", timeoutText) }, modifier = Modifier.then(probe("guard.timeout.apply")))
        }
        WorkspaceToggle(
            title = stringResource(R.string.block_guard_timeout_kill),
            summary = stringResource(R.string.block_guard_timeout_kill_summary),
            checked = killOnTimeout,
            enabled = !busy,
            onChange = { onSetting("timeout_kills", if (it) "1" else "0") },
        )

        Text(
            text = stringResource(R.string.block_guard_zero_title),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 6.dp).then(probe("guard.zero.title")),
        )
        Text(
            text = stringResource(R.string.block_guard_zero_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            ExpressiveTextField(
                value = budgetText,
                onValueChange = { budgetText = it.filter(Char::isDigit) },
                singleLine = true,
                label = stringResource(R.string.block_guard_zero_budget),
                modifier = Modifier.weight(1f).then(probe("guard.zero.field")),
            )
            ExpressiveTextField(
                value = windowText,
                onValueChange = { windowText = it.filter(Char::isDigit) },
                singleLine = true,
                label = stringResource(R.string.block_guard_zero_window),
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            ExpressiveTextButton(text = stringResource(R.string.block_guard_apply), enabled = !busy && ((budgetText != zeroBudget) || (windowText != zeroWindow)), onClick = {
                    if (onZeroSettings != null) {
                        onZeroSettings(budgetText, windowText)
                    } else {
                        onSetting("zero_budget", budgetText)
                        onSetting("zero_window", windowText)
                    }
                }, modifier = Modifier.then(probe("guard.zero.apply")))
        }
        Text(
            text = stringResource(R.string.block_guard_zero_off),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Text(
            text = stringResource(R.string.block_guard_spoof_title),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 6.dp).then(probe("guard.spoof.title")),
        )
        Text(
            text = stringResource(R.string.block_guard_spoof_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            ExpressiveTextField(
                value = maskText,
                onValueChange = { maskText = it },
                singleLine = true,
                label = stringResource(R.string.block_guard_spoof_mask),
                modifier = Modifier.weight(1f).then(probe("guard.spoof.field")),
            )
            ExpressiveTextButton(text = stringResource(R.string.block_guard_apply), enabled = !busy && maskText != spoofMask, onClick = { onSetting("spoof_mask", maskText) }, modifier = Modifier.then(probe("guard.spoof.apply")))
        }
    }
}
