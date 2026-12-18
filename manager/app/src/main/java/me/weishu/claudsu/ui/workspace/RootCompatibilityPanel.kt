package me.weishu.claudsu.ui.workspace

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.weishu.claudsu.R
import me.weishu.claudsu.csuApp
import me.weishu.claudsu.data.compatibility.CompatibilityPreferences
import me.weishu.claudsu.data.compatibility.CompatibilityState
import me.weishu.claudsu.data.compatibility.DaemonCompatibilityBackend
import me.weishu.claudsu.data.compatibility.RootCompatibilityController
import me.weishu.claudsu.ui.component.material.ExpressiveButton
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton

private val compatibilityController by lazy {
    RootCompatibilityController(DaemonCompatibilityBackend(),
        CompatibilityPreferences(csuApp.getSharedPreferences("settings", Context.MODE_PRIVATE)))
}

@Composable
internal fun RootCompatibilityPanel() {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<CompatibilityState?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun act(action: suspend RootCompatibilityController.() -> CompatibilityState) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { state = compatibilityController.action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                state = runCatching { compatibilityController.recoveryState() }.getOrNull()
                error = buildString {
                    append(failure.message ?: failure.javaClass.simpleName)
                    failure.suppressed.forEach { append("\n").append(it.message) }
                }
            } finally { busy = false }
        }
    }
    LifecycleResumeEffect(Unit) {
        act { read() }
        onPauseOrDispose { }
    }
    RootCompatibilityPanelBody(state, busy, error,
        onEnable = { act { enable() } }, onRestore = { act { restore() } },
        onRefresh = { act { read() } })
}

/** No native calls or policy changes are made by the renderable body. */
@Composable
internal fun RootCompatibilityPanelBody(
    state: CompatibilityState? = null,
    busy: Boolean = false,
    error: String? = null,
    onEnable: () -> Unit = {},
    onRestore: () -> Unit = {},
    onRefresh: () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().then(probe("compatibility.panel")),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.root_compatibility_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.root_compatibility_description), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(when {
            busy -> R.string.root_compatibility_working
            state?.current == null -> R.string.root_compatibility_unknown
            state.active -> R.string.root_compatibility_active
            state.requested -> R.string.root_compatibility_changed
            else -> R.string.root_compatibility_default
        }), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.then(probe("compatibility.status")))
        state?.current?.let { value ->
            Text(stringResource(R.string.root_compatibility_values, value.script, value.block, value.security,
                if (value.su) "1" else "0"), style = MaterialTheme.typography.bodySmall)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.then(probe("compatibility.error"))) }
        ExpressiveButton(text = stringResource(R.string.root_compatibility_enable), onClick = onEnable,
            enabled = !busy && state?.current != null && !state.active, modifier = Modifier.fillMaxWidth().then(probe("compatibility.enable")))
        if (state?.canRestore == true) {
            ExpressiveTextButton(text = stringResource(R.string.root_compatibility_restore), onClick = onRestore,
                enabled = !busy, modifier = Modifier.fillMaxWidth().then(probe("compatibility.restore")))
        }
        ExpressiveTextButton(text = stringResource(R.string.root_compatibility_refresh), onClick = onRefresh,
            enabled = !busy, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.root_compatibility_scope), style = MaterialTheme.typography.bodySmall)
    }
}
