package me.weishu.claudsu.ui.screen.scriptreview.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.weishu.claudsu.R
import me.weishu.claudsu.data.scriptreview.ai.ScriptAiClient
import me.weishu.claudsu.data.scriptreview.ai.ScriptAiConfig
import me.weishu.claudsu.data.scriptreview.ai.ScriptAiDisclosure
import me.weishu.claudsu.data.scriptreview.ai.ScriptAiException
import me.weishu.claudsu.data.scriptreview.ai.ScriptAiPayload
import me.weishu.claudsu.data.scriptreview.ai.ScriptAiPreview
import me.weishu.claudsu.data.scriptreview.ai.ScriptAiProblem
import me.weishu.claudsu.data.scriptreview.ai.ScriptAiProtocol
import me.weishu.claudsu.data.scriptreview.ai.ScriptAiVault
import me.weishu.claudsu.ui.component.material.ExpressiveButton
import me.weishu.claudsu.ui.component.material.ExpressiveSecondaryButton
import me.weishu.claudsu.ui.component.material.ExpressiveTextField
import me.weishu.claudsu.ui.workspace.WorkspaceChoice
import me.weishu.claudsu.ui.workspace.WorkspaceNotice
import me.weishu.claudsu.ui.workspace.WorkspacePanel
import me.weishu.claudsu.ui.workspace.WorkspaceToggle

private class ReviewState {
    var configured by mutableStateOf<Boolean?>(null)
    var settingsExpanded by mutableStateOf(false)
    var details by mutableStateOf(false)
    var fullText by mutableStateOf(false)
    var acknowledged by mutableStateOf(false)
    var preview by mutableStateOf<ScriptAiPreview?>(null)
    var result by mutableStateOf<String?>(null)
    var problem by mutableStateOf<ScriptAiProblem?>(null)
    var busy by mutableStateOf(false)
    var job: Job? = null
    var operation = 0L
    fun invalidate() {
        operation += 1
        preview = null
        acknowledged = false
        result = null
        problem = null
    }
}

/** Purely optional reference advice. This composable has no authorize/execute callback. */
@Composable
fun ScriptAiPanel(reportJson: String, loadContent: suspend () -> String?) {
    val context = LocalContext.current.applicationContext
    val vault = remember(context) { ScriptAiVault(context) }
    val client = remember { ScriptAiClient() }
    val revision by ScriptAiVault.changes.collectAsState()
    // A changed report/config revokes the old consent and cancels any in-flight request.
    val state = remember(reportJson, revision) { ReviewState() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(state) {
        try {
            state.configured = vault.load() != null
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            state.problem = ScriptAiProblem.StorageUnavailable
            state.configured = false
        }
    }
    DisposableEffect(state) { onDispose { state.job?.cancel() } }

    WorkspacePanel {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.script_ai_title), style = MaterialTheme.typography.titleMedium)
            WorkspaceNotice(stringResource(R.string.script_ai_optional))
            Text(stringResource(R.string.script_ai_default_summary), style = MaterialTheme.typography.bodySmall)
            WorkspaceToggle(
                title = stringResource(R.string.script_ai_details),
                summary = stringResource(R.string.script_ai_details_description),
                checked = state.details,
                enabled = state.configured == true && !state.busy,
                onChange = { state.details = it; state.invalidate() },
            )
            WorkspaceToggle(
                title = stringResource(R.string.script_ai_full_text),
                summary = stringResource(R.string.script_ai_full_text_description),
                checked = state.fullText,
                enabled = state.configured == true && !state.busy,
                onChange = { state.fullText = it; state.invalidate() },
            )
            if (state.configured == true) {
                ExpressiveSecondaryButton(
                    text = stringResource(R.string.script_ai_prepare),
                    enabled = !state.busy,
                    onClick = {
                        state.invalidate()
                        val operation = state.operation
                        state.busy = true
                        val disclosure = ScriptAiDisclosure(state.details, state.fullText)
                        state.job = scope.launch {
                            try {
                                val config = vault.load() ?: throw ScriptAiException(ScriptAiProblem.InvalidConfig)
                                // Explicit on-demand access only: never called during composition or summary preview.
                                val content = if (disclosure.fullText) loadContent() else null
                                val preview = withContext(Dispatchers.Default) {
                                    ScriptAiPayload.preview(config, reportJson, disclosure, content)
                                }
                                if (state.operation == operation) state.preview = preview
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                if (state.operation == operation) {
                                    state.problem = (error as? ScriptAiException)?.problem ?: ScriptAiProblem.ContentUnavailable
                                }
                            } finally {
                                if (state.operation == operation) state.busy = false
                            }
                        }
                    },
                )
            } else if (state.configured == false) {
                Text(stringResource(R.string.script_ai_error_config), style = MaterialTheme.typography.bodySmall)
                ExpressiveSecondaryButton(
                    text = stringResource(R.string.script_ai_settings_title),
                    onClick = { state.settingsExpanded = !state.settingsExpanded },
                )
                if (state.settingsExpanded) ScriptAiSettingsPanel()
            } else {
                Text(stringResource(R.string.script_ai_working), style = MaterialTheme.typography.bodySmall)
            }
            state.preview?.let { prepared ->
                Text(stringResource(R.string.script_ai_preview_title), style = MaterialTheme.typography.titleSmall)
                Text(protocolLabel(prepared.protocol), style = MaterialTheme.typography.bodySmall)
                Text(prepared.provider, style = MaterialTheme.typography.bodySmall)
                Text(prepared.endpoint, style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.script_ai_preview_bytes, prepared.bytes), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.script_ai_auth_header), style = MaterialTheme.typography.bodySmall)
                Text(
                    text = prepared.body,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
                WorkspaceToggle(
                    title = stringResource(R.string.script_ai_confirm),
                    summary = stringResource(R.string.script_ai_confirm_description),
                    checked = state.acknowledged,
                    enabled = !state.busy,
                    onChange = { state.acknowledged = it },
                )
                ExpressiveButton(
                    text = stringResource(R.string.script_ai_send),
                    enabled = state.acknowledged && !state.busy,
                    onClick = {
                        val operation = ++state.operation
                        state.preview = null
                        state.acknowledged = false
                        state.problem = null
                        state.busy = true
                        state.job = scope.launch {
                            try {
                                val result = client.send(prepared)
                                if (state.operation == operation) state.result = result
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                if (state.operation == operation) {
                                    state.problem = (error as? ScriptAiException)?.problem ?: ScriptAiProblem.Network
                                }
                            } finally {
                                if (state.operation == operation) state.busy = false
                            }
                        }
                    },
                )
            }
            if (state.busy) {
                Text(stringResource(R.string.script_ai_working), style = MaterialTheme.typography.bodySmall)
                ExpressiveSecondaryButton(
                    text = stringResource(R.string.script_ai_cancel),
                    onClick = { state.job?.cancel(); state.invalidate(); state.busy = false },
                )
            }
            state.problem?.let { WorkspaceNotice(problemText(it), error = true) }
            state.result?.let { result ->
                WorkspaceNotice(stringResource(R.string.script_ai_untrusted_result))
                // Plain text only: no WebView, Markdown links, HTML, tool calls or policy callbacks.
                Text(
                    text = result,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

private class SettingsState {
    var protocol by mutableStateOf(ScriptAiProtocol.OPENAI)
    var provider by mutableStateOf("")
    var advanced by mutableStateOf(false)
    var endpoint by mutableStateOf("")
    var model by mutableStateOf("")
    var apiKey by mutableStateOf("")
    var loaded: ScriptAiConfig? = null
    var busy by mutableStateOf(true)
    var saved by mutableStateOf(false)
    var problem by mutableStateOf<ScriptAiProblem?>(null)
}

@Composable
fun ScriptAiSettingsPanel() {
    val context = LocalContext.current.applicationContext
    val vault = remember(context) { ScriptAiVault(context) }
    val state = remember { SettingsState() } // Intentionally never rememberSaveable: contains credentials.
    val scope = rememberCoroutineScope()
    val revision by ScriptAiVault.changes.collectAsState()
    LaunchedEffect(revision) {
        state.busy = true
        try {
            val config = vault.load()
            state.loaded = config
            val protocol = config?.protocol ?: ScriptAiProtocol.OPENAI
            state.protocol = protocol
            state.provider = config?.provider ?: protocol.defaultProvider
            state.model = config?.model ?: protocol.defaultModel
            state.endpoint = config?.endpoint ?: protocol.defaultEndpoint(state.model)
            state.advanced = false
            state.apiKey = ""
            state.problem = null
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            state.problem = ScriptAiProblem.StorageUnavailable
        } finally {
            state.busy = false
        }
    }
    WorkspacePanel {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.script_ai_settings_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.script_ai_settings_description), style = MaterialTheme.typography.bodySmall)
            WorkspaceChoice(
                title = stringResource(R.string.script_ai_protocol),
                summary = stringResource(R.string.script_ai_protocol_description),
                choices = ScriptAiProtocol.entries.map { protocolLabel(it) },
                selected = ScriptAiProtocol.entries.indexOf(state.protocol),
                enabled = !state.busy,
                onSelect = { index ->
                    val previous = state.protocol
                    val next = ScriptAiProtocol.entries[index]
                    val defaultAddress = state.endpoint.isBlank() ||
                        state.endpoint == previous.defaultEndpoint(state.model)
                    state.protocol = next
                    if (state.provider.isBlank() || state.provider == previous.defaultProvider) {
                        state.provider = next.defaultProvider
                    }
                    if (state.model.isBlank() || state.model == previous.defaultModel) {
                        state.model = next.defaultModel
                    }
                    if (defaultAddress) state.endpoint = next.defaultEndpoint(state.model)
                    state.saved = false
                },
            )
            ExpressiveTextField(
                value = state.model,
                onValueChange = {
                    val defaultAddress = state.endpoint.isBlank() ||
                        state.endpoint == state.protocol.defaultEndpoint(state.model)
                    state.model = it
                    if (defaultAddress) state.endpoint = state.protocol.defaultEndpoint(it)
                    state.saved = false
                },
                label = stringResource(R.string.script_ai_model), enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
            )
            WorkspaceToggle(
                title = stringResource(R.string.script_ai_advanced),
                summary = stringResource(R.string.script_ai_advanced_description),
                checked = state.advanced,
                onChange = { state.advanced = it },
            )
            if (state.advanced) {
                ExpressiveTextField(
                    value = state.provider, onValueChange = { state.provider = it; state.saved = false },
                    label = stringResource(R.string.script_ai_provider), enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                ExpressiveTextField(
                    value = state.endpoint, onValueChange = { state.endpoint = it; state.saved = false },
                    label = stringResource(R.string.script_ai_endpoint), enabled = !state.busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ExpressiveTextField(
                value = state.apiKey, onValueChange = { state.apiKey = it; state.saved = false },
                label = stringResource(R.string.script_ai_key), enabled = !state.busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(R.string.script_ai_key_retained), style = MaterialTheme.typography.bodySmall)
            ExpressiveButton(
                text = stringResource(R.string.script_ai_save), enabled = !state.busy,
                onClick = {
                    state.busy = true
                    state.problem = null
                    state.saved = false
                    scope.launch {
                        try {
                            // Never silently reuse a credential for a changed protocol, endpoint or model.
                            val key = state.apiKey.ifEmpty {
                                state.loaded?.takeIf {
                                    it.protocol == state.protocol && it.endpoint == state.endpoint.trim() &&
                                        it.model == state.model.trim()
                                }?.apiKey.orEmpty()
                            }
                            val config = ScriptAiConfig.create(
                                state.protocol, state.provider, state.endpoint, state.model, key,
                            )
                            vault.save(config)
                            state.loaded = config
                            state.apiKey = ""
                            state.saved = true
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            state.problem = (error as? ScriptAiException)?.problem ?: ScriptAiProblem.StorageUnavailable
                        } finally {
                            state.busy = false
                        }
                    }
                },
            )
            ExpressiveSecondaryButton(
                text = stringResource(R.string.script_ai_clear), enabled = !state.busy,
                onClick = {
                    state.busy = true
                    state.problem = null
                    state.saved = false
                    scope.launch {
                        try {
                            vault.clear()
                            state.loaded = null
                            state.protocol = ScriptAiProtocol.OPENAI
                            state.provider = ScriptAiProtocol.OPENAI.defaultProvider
                            state.model = ScriptAiProtocol.OPENAI.defaultModel
                            state.endpoint = ScriptAiProtocol.OPENAI.defaultEndpoint()
                            state.advanced = false
                            state.apiKey = ""
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            state.problem = ScriptAiProblem.StorageUnavailable
                        } finally {
                            state.busy = false
                        }
                    }
                },
            )
            if (state.saved) Text(stringResource(R.string.script_ai_saved), style = MaterialTheme.typography.bodySmall)
            state.problem?.let { WorkspaceNotice(problemText(it), error = true) }
        }
    }
}

@Composable
private fun protocolLabel(protocol: ScriptAiProtocol): String = stringResource(when (protocol) {
    ScriptAiProtocol.OPENAI -> R.string.script_ai_protocol_openai
    ScriptAiProtocol.ANTHROPIC -> R.string.script_ai_protocol_anthropic
    ScriptAiProtocol.GEMINI -> R.string.script_ai_protocol_gemini
})

@Composable
private fun problemText(problem: ScriptAiProblem): String = stringResource(when (problem) {
    ScriptAiProblem.InvalidConfig -> R.string.script_ai_error_config
    ScriptAiProblem.StorageUnavailable -> R.string.script_ai_error_storage
    ScriptAiProblem.InvalidReport -> R.string.script_ai_error_report
    ScriptAiProblem.ContentUnavailable -> R.string.script_ai_error_content
    ScriptAiProblem.ContentChanged -> R.string.script_ai_error_changed
    ScriptAiProblem.RequestTooLarge -> R.string.script_ai_error_request_size
    ScriptAiProblem.ResponseTooLarge -> R.string.script_ai_error_response_size
    ScriptAiProblem.InvalidResponse -> R.string.script_ai_error_response
    ScriptAiProblem.Authentication -> R.string.script_ai_error_auth
    ScriptAiProblem.RateLimited -> R.string.script_ai_error_rate
    ScriptAiProblem.RemoteFailure -> R.string.script_ai_error_remote
    ScriptAiProblem.Network -> R.string.script_ai_error_network
    ScriptAiProblem.Timeout -> R.string.script_ai_error_timeout
    ScriptAiProblem.PreviewChanged -> R.string.script_ai_error_preview
})
