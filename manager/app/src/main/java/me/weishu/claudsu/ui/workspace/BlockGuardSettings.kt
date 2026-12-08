package me.weishu.claudsu.ui.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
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
import kotlinx.coroutines.launch
import me.weishu.claudsu.R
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
fun BlockGuardSettings() {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("ask") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var timeout by remember { mutableStateOf("90") }
    var killOnTimeout by remember { mutableStateOf(false) }
    var zeroBudget by remember { mutableStateOf("0") }
    var zeroWindow by remember { mutableStateOf("60") }
    var spoofMask by remember { mutableStateOf("0x3f") }

    suspend fun refresh() {
        val (_, modeText) = runBlockGuard("mode")
        mode = modeText.substringAfter("mode:", "").trim().ifEmpty { "ask" }
        val (_, statusText) = runBlockGuard("status")
        status = statusText.trim()
        // The tunables come back in the same block as the pending count, one `key: value`
        // line each. A daemon that predates them simply sends no line, and the page keeps
        // the defaults it drew with.
        val fields = status.lineSequence()
            .mapNotNull { line -> line.substringBefore(":").takeIf { line.contains(":") }?.let { it to line.substringAfter(":").trim() } }
            .toMap()
        fields["timeout"]?.let { timeout = it }
        fields["timeout_kills"]?.let { killOnTimeout = it == "1" }
        fields["zero_budget"]?.let { zeroBudget = it }
        fields["zero_window"]?.let { zeroWindow = it }
        fields["spoof_mask"]?.let { spoofMask = it }
    }

    fun apply(key: String, value: String) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching {
                runBlockGuard("config $key=$value")
                refresh()
            }
            busy = false
        }
    }

    // csud is reached through a root shell; without it this throw used to escape the composition
    // coroutine and take the whole authorization page down. Falling back to the `ask` default is
    // what the panel would show on a machine where the guard has never been touched.
    LaunchedEffect(Unit) { runCatching { refresh() } }

    BlockGuardSettingsBody(
        mode = mode,
        status = status,
        busy = busy,
        timeout = timeout,
        killOnTimeout = killOnTimeout,
        zeroBudget = zeroBudget,
        zeroWindow = zeroWindow,
        spoofMask = spoofMask,
        onSetting = { key, value -> apply(key, value) },
        onSelect = { picked ->
            if (!busy) {
                busy = true
                scope.launch {
                    runCatching {
                        runBlockGuard("mode ${BlockGuardModes.getOrElse(picked) { "ask" }}")
                        refresh()
                    }
                    busy = false
                }
            }
        },
        onReset = {
            if (!busy) {
                busy = true
                scope.launch {
                    runCatching {
                        runBlockGuard("reset")
                        refresh()
                    }
                    busy = false
                }
            }
        },
    )
}

/** The four modes, in the order the choice row shows them. */
val BlockGuardModes: List<String> = listOf("ask", "block", "kill", "off")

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
    val index = BlockGuardModes.indexOf(mode).coerceAtLeast(0)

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
                onSelect = { picked -> if (!busy && picked != index) onSelect(picked) },
            )
        }
        BlockGuardTunables(
            timeout = timeout,
            killOnTimeout = killOnTimeout,
            zeroBudget = zeroBudget,
            zeroWindow = zeroWindow,
            spoofMask = spoofMask,
            busy = busy,
            onSetting = onSetting,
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
        TextButton(
            onClick = onReset,
            enabled = !busy,
            modifier = Modifier.align(Alignment.End).then(probe("guard.reset")),
        ) {
            Text(stringResource(R.string.block_guard_forget))
        }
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
fun BlockGuardToggle() {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    suspend fun reread() {
        val (ok, text) = runBlockGuard("mode")
        // A daemon that cannot answer leaves the switch off rather than showing a state
        // this panel cannot verify; `off` is the honest default for "not installed yet".
        mode = if (ok) text.substringAfter("mode:", "").trim().ifEmpty { "ask" } else "off"
    }

    LaunchedEffect(Unit) { runCatching { reread() } }

    WorkspaceToggle(
        title = stringResource(R.string.block_guard_title),
        summary = stringResource(R.string.block_guard_install_summary),
        checked = mode != null && mode != "off",
        enabled = mode != null && !busy,
        onChange = { want ->
            if (busy) return@WorkspaceToggle
            busy = true
            scope.launch {
                runCatching {
                    runBlockGuard("mode ${if (want) "ask" else "off"}")
                    reread()
                }
                busy = false
            }
        },
    )
}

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
            OutlinedTextField(
                value = timeoutText,
                onValueChange = { timeoutText = it.filter(Char::isDigit) },
                singleLine = true,
                label = { Text(stringResource(R.string.block_guard_timeout_seconds)) },
                modifier = Modifier.weight(1f).then(probe("guard.timeout.field")),
            )
            TextButton(
                enabled = !busy && timeoutText.isNotEmpty() && timeoutText != timeout,
                onClick = { onSetting("timeout", timeoutText) },
                modifier = Modifier.then(probe("guard.timeout.apply")),
            ) { Text(stringResource(R.string.block_guard_apply)) }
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
            OutlinedTextField(
                value = budgetText,
                onValueChange = { budgetText = it.filter(Char::isDigit) },
                singleLine = true,
                label = { Text(stringResource(R.string.block_guard_zero_budget)) },
                modifier = Modifier.weight(1f).then(probe("guard.zero.field")),
            )
            OutlinedTextField(
                value = windowText,
                onValueChange = { windowText = it.filter(Char::isDigit) },
                singleLine = true,
                label = { Text(stringResource(R.string.block_guard_zero_window)) },
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            TextButton(
                enabled = !busy && ((budgetText != zeroBudget) || (windowText != zeroWindow)),
                onClick = {
                    onSetting("zero_budget", budgetText)
                    onSetting("zero_window", windowText)
                },
                modifier = Modifier.then(probe("guard.zero.apply")),
            ) { Text(stringResource(R.string.block_guard_apply)) }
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
            OutlinedTextField(
                value = maskText,
                onValueChange = { maskText = it },
                singleLine = true,
                label = { Text(stringResource(R.string.block_guard_spoof_mask)) },
                modifier = Modifier.weight(1f).then(probe("guard.spoof.field")),
            )
            TextButton(
                enabled = !busy && maskText != spoofMask,
                onClick = { onSetting("spoof_mask", maskText) },
                modifier = Modifier.then(probe("guard.spoof.apply")),
            ) { Text(stringResource(R.string.block_guard_apply)) }
        }
    }
}
