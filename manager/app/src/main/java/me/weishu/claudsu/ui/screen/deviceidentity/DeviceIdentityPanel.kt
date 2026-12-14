package me.weishu.claudsu.ui.screen.deviceidentity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.weishu.claudsu.R
import me.weishu.claudsu.data.identity.DeviceIdentityCommandException
import me.weishu.claudsu.data.identity.DeviceIdentityConfig
import me.weishu.claudsu.data.identity.DeviceIdentityField
import me.weishu.claudsu.data.identity.DeviceIdentityRepository
import me.weishu.claudsu.data.identity.DeviceIdentityRootRequiredException
import me.weishu.claudsu.data.identity.DeviceIdentityStatus
import me.weishu.claudsu.data.identity.DeviceIdentityValidationError
import me.weishu.claudsu.data.identity.RootDeviceIdentityTransport
import me.weishu.claudsu.ui.component.material.ExpressiveButton
import me.weishu.claudsu.ui.component.material.ExpressiveSecondaryButton
import me.weishu.claudsu.ui.component.material.ExpressiveTextField
import me.weishu.claudsu.ui.workspace.WorkspaceNotice
import me.weishu.claudsu.ui.workspace.WorkspacePanel
import me.weishu.claudsu.ui.workspace.WorkspaceToggle
import me.weishu.claudsu.ui.workspace.probe

private val DraftSaver = listSaver<DeviceIdentityConfig, String>(
    save = { config -> DeviceIdentityField.entries.map(config::value) + config.cpuinfoEnabled.toString() },
    restore = { values ->
        DeviceIdentityField.entries.fold(DeviceIdentityConfig(cpuinfoEnabled = values.last() == "true")) { config, field ->
            config.withValue(field, values[field.ordinal])
        }
    },
)

/** Drop into the existing kernel-center column; no routes or settings repository are required. */
@Composable
fun DeviceIdentityPanel(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val daemonPath = context.applicationInfo.nativeLibraryDir + "/libcsud.so"
    val repository = remember(daemonPath) { DeviceIdentityRepository(RootDeviceIdentityTransport(daemonPath)) }
    DeviceIdentityPanel(repository, modifier)
}

@Composable
internal fun DeviceIdentityPanel(repository: DeviceIdentityRepository, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(DeviceIdentityConfig()) }
    var loaded by rememberSaveable { mutableStateOf(false) }
    var state by remember { mutableStateOf(DeviceIdentityUiState()) }
    val rootRequired = stringResource(R.string.device_identity_root_required)
    val readbackFailed = stringResource(R.string.device_identity_readback_failed)

    suspend fun reload() {
        val keepDraft = loaded && draft != state.status?.config
        state = state.copy(busy = true, error = null, notice = null)
        try {
            val snapshot = repository.status()
            if (!keepDraft) draft = snapshot.config
            loaded = true
            state = DeviceIdentityUiState(status = snapshot, busy = false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            state = state.copy(status = null, busy = false, error = describeError(error, rootRequired))
        }
    }

    suspend fun mutate(restoring: Boolean) {
        val submitted = draft
        try {
            val result = if (restoring) repository.disable() else repository.saveAndApply(submitted)
            val snapshot = result.status
            if (snapshot != null) {
                loaded = true
                if (result.commandSucceeded) draft = snapshot.config
            }
            val errors = listOfNotNull(
                result.commandError?.let { describeError(it, rootRequired) },
                result.statusError?.let { "$readbackFailed: " + describeError(it, rootRequired) },
            )
            state = DeviceIdentityUiState(
                status = snapshot,
                busy = false,
                error = errors.takeIf { it.isNotEmpty() }?.joinToString("\n"),
                notice = if (result.commandSucceeded && snapshot != null) {
                    mutationNotice(restoring, submitted, snapshot)
                } else null,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            state = state.copy(status = null, busy = false, error = describeError(error, rootRequired), notice = null)
        }
    }

    LaunchedEffect(repository) { reload() }
    val current = state.copy(draft = draft)
    DeviceIdentityBody(
        state = current,
        onDraft = { if (current.canEdit) draft = it },
        onRefresh = {
            if (!state.busy) {
                state = state.copy(busy = true)
                scope.launch { reload() }
            }
        },
        onSave = {
            if (current.canSave && !state.busy) {
                state = state.copy(busy = true, error = null, notice = null)
                scope.launch { mutate(restoring = false) }
            }
        },
        onRestore = {
            if (current.canRestore && !state.busy) {
                state = state.copy(busy = true, error = null, notice = null)
                scope.launch { mutate(restoring = true) }
            }
        },
        modifier = modifier,
    )
}

private fun describeError(error: Exception, rootRequired: String): String = when (error) {
    is DeviceIdentityRootRequiredException -> rootRequired
    is DeviceIdentityCommandException -> "exit " + error.exitCode + ": " + error.message.orEmpty()
    else -> error.message ?: error.javaClass.simpleName
}

internal fun mutationNotice(
    restoring: Boolean,
    submitted: DeviceIdentityConfig,
    status: DeviceIdentityStatus,
): DeviceIdentityNotice {
    val confirmed = status.lastError.isEmpty() && if (restoring) {
        !status.enabled && !status.hasRuntimeEffects
    } else {
        // A reported global verdict is authoritative; false must never fall back to partial flags.
        val applied = status.fullyApplied ?: (
            (!submitted.hasPropertyOverrides || (status.propertiesActive && status.propertiesFullyApplied == true)) &&
                status.cpuinfoActive == submitted.cpuinfoEnabled &&
                (status.cpuinfoFullyApplied == null || status.cpuinfoFullyApplied == submitted.cpuinfoEnabled)
            )
        status.configured && status.enabled && status.config == submitted && applied &&
            !status.hasResidualEffects && (submitted.cpuinfoEnabled || status.cpuinfoMounted != true)
    }
    return when {
        !confirmed -> DeviceIdentityNotice.RuntimeNotConfirmed
        restoring -> DeviceIdentityNotice.RestoredAndReadBack
        else -> DeviceIdentityNotice.SavedAndReadBack
    }
}

/** Stateless production body, shared by render and interaction regressions without acquiring root. */
@Composable
fun DeviceIdentityBody(
    state: DeviceIdentityUiState,
    onDraft: (DeviceIdentityConfig) -> Unit,
    onRefresh: () -> Unit,
    onSave: () -> Unit,
    onRestore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    WorkspacePanel(modifier = probe("identity.panel", modifier.testTag("identity.panel"))) {
        Text(stringResource(R.string.device_identity_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.device_identity_summary), style = MaterialTheme.typography.bodyMedium)
        WorkspaceNotice(stringResource(R.string.device_identity_scope))
        if (state.busy) Text(stringResource(R.string.device_identity_loading), Modifier.testTag("identity.loading"))
        if (state.status == null && !state.busy) {
            WorkspaceNotice(stringResource(R.string.device_identity_unavailable), error = true)
        }
        state.status?.let { status ->
            Column(probe("identity.status", Modifier.fillMaxWidth()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                IdentityFact(R.string.device_identity_configured, status.configured)
                IdentityFact(R.string.device_identity_enabled, status.enabled)
                IdentityFact(R.string.device_identity_properties_active, status.propertiesActive)
                IdentityFact(R.string.device_identity_cpuinfo_active, status.cpuinfoActive)
                status.fullyApplied?.let { IdentityFact(R.string.device_identity_fully_applied, it) }
                status.propertiesResidual?.let { IdentityFact(R.string.device_identity_properties_residual, it) }
                status.cpuinfoMounted?.let { IdentityFact(R.string.device_identity_cpuinfo_mounted, it) }
                status.cpuinfoHidden?.let { IdentityFact(R.string.device_identity_cpuinfo_hidden, it) }
                status.cpuinfoRecoveryPending?.let { IdentityFact(R.string.device_identity_cpuinfo_recovery_pending, it) }
                status.cpuinfoResidual?.let { IdentityFact(R.string.device_identity_cpuinfo_residual, it) }
                if (listOf(status.propertiesResidual, status.cpuinfoMounted, status.cpuinfoHidden,
                        status.cpuinfoRecoveryPending, status.cpuinfoResidual).any { it == null }) {
                    Text(stringResource(R.string.device_identity_cleanup_unknown),
                        Modifier.testTag("identity.cleanup.unknown"), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (status.hasResidualEffects) {
                Column(Modifier.testTag("identity.residual.warning")) {
                    WorkspaceNotice(stringResource(R.string.device_identity_residual_warning), error = true)
                }
            }
            if (status.lastError.isNotEmpty()) {
                WorkspaceNotice(stringResource(R.string.device_identity_last_error, status.lastError), error = true)
            }
        }
        state.error?.let { WorkspaceNotice(it, error = true) }
        state.notice?.let { notice ->
            WorkspaceNotice(
                stringResource(when (notice) {
                    DeviceIdentityNotice.SavedAndReadBack -> R.string.device_identity_saved
                    DeviceIdentityNotice.RestoredAndReadBack -> R.string.device_identity_restored
                    DeviceIdentityNotice.RuntimeNotConfirmed -> R.string.device_identity_not_confirmed
                }),
                error = notice == DeviceIdentityNotice.RuntimeNotConfirmed,
            )
        }
        ExpressiveSecondaryButton(
            text = stringResource(R.string.device_identity_refresh),
            onClick = onRefresh,
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth().testTag("identity.refresh"),
        )
        Text(stringResource(R.string.device_identity_device_fields), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.device_identity_empty_hint), style = MaterialTheme.typography.bodySmall)
        IdentityField(DeviceIdentityField.Fingerprint, state, onDraft)
        IdentityFieldGrid(
            listOf(DeviceIdentityField.Brand, DeviceIdentityField.Manufacturer, DeviceIdentityField.Model,
                DeviceIdentityField.Device, DeviceIdentityField.Product),
            state, onDraft,
        )
        Text(stringResource(R.string.device_identity_cpu_fields), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.device_identity_cpu_scope), style = MaterialTheme.typography.bodyMedium)
        IdentityFieldGrid(listOf(DeviceIdentityField.SocManufacturer, DeviceIdentityField.SocModel), state, onDraft)
        IdentityField(DeviceIdentityField.CpuHardware, state, onDraft)
        WorkspaceToggle(
            title = stringResource(R.string.device_identity_cpuinfo_toggle),
            summary = stringResource(R.string.device_identity_cpuinfo_summary),
            checked = state.draft.cpuinfoEnabled,
            enabled = state.canEdit,
            onChange = { onDraft(state.draft.copy(cpuinfoEnabled = it)) },
        )
        if (!state.draft.hasOverrides) {
            Text(stringResource(R.string.device_identity_no_overrides), style = MaterialTheme.typography.bodySmall)
        }
        if (state.dirty) Text(stringResource(R.string.device_identity_unsaved), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.device_identity_cache_hint), style = MaterialTheme.typography.bodySmall)
        ExpressiveButton(
            text = stringResource(R.string.device_identity_save),
            onClick = onSave,
            enabled = state.canSave,
            modifier = probe("identity.save", Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("identity.save")),
        )
        ExpressiveSecondaryButton(
            text = stringResource(R.string.device_identity_restore),
            onClick = onRestore,
            enabled = state.canRestore,
            modifier = probe("identity.restore", Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("identity.restore")),
        )
        Text(stringResource(R.string.device_identity_restore_hint), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun IdentityFact(label: Int, active: Boolean) {
    Text(
        stringResource(R.string.device_identity_fact, stringResource(label),
            stringResource(if (active) R.string.device_identity_yes else R.string.device_identity_no)),
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun IdentityFieldGrid(
    fields: List<DeviceIdentityField>,
    state: DeviceIdentityUiState,
    onDraft: (DeviceIdentityConfig) -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 600.dp && fontScale <= 1.3f) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            fields.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { field -> IdentityField(field, state, onDraft, Modifier.weight(1f)) }
                    if (row.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun IdentityField(
    field: DeviceIdentityField,
    state: DeviceIdentityUiState,
    onDraft: (DeviceIdentityConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    val error = state.validation[field]
    val value = state.draft.value(field)
    val label = stringResource(when (field) {
        DeviceIdentityField.Fingerprint -> R.string.device_identity_fingerprint
        DeviceIdentityField.Brand -> R.string.device_identity_brand
        DeviceIdentityField.Manufacturer -> R.string.device_identity_manufacturer
        DeviceIdentityField.Model -> R.string.device_identity_model
        DeviceIdentityField.Device -> R.string.device_identity_device
        DeviceIdentityField.Product -> R.string.device_identity_product
        DeviceIdentityField.CpuHardware -> R.string.device_identity_cpu_hardware
        DeviceIdentityField.SocManufacturer -> R.string.device_identity_soc_manufacturer
        DeviceIdentityField.SocModel -> R.string.device_identity_soc_model
    })
    Column(probe("identity.field." + field.name, modifier), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Outside the editor so COUI labels and large text never compete for one narrow row.
        Text(label, style = MaterialTheme.typography.bodyMedium)
        ExpressiveTextField(
            value = value,
            onValueChange = { onDraft(state.draft.withValue(field, it)) },
            enabled = state.canEdit,
            singleLine = field != DeviceIdentityField.Fingerprint,
            maxLines = if (field == DeviceIdentityField.Fingerprint) 4 else 1,
            isError = error != null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth().testTag("identity.input." + field.name),
        )
        Text(
            stringResource(R.string.device_identity_bytes, value.toByteArray(Charsets.UTF_8).size, field.maxBytes),
            style = MaterialTheme.typography.labelSmall,
        )
        if (error != null) {
            Text(
                stringResource(when (error) {
                    DeviceIdentityValidationError.ControlCharacter -> R.string.device_identity_error_control
                    DeviceIdentityValidationError.InvalidUnicode -> R.string.device_identity_error_unicode
                    DeviceIdentityValidationError.TooLong -> R.string.device_identity_error_length
                    DeviceIdentityValidationError.SurroundingWhitespace -> R.string.device_identity_error_whitespace
                    DeviceIdentityValidationError.FingerprintFormat -> R.string.device_identity_error_fingerprint
                    DeviceIdentityValidationError.CpuHardwareRequired -> R.string.device_identity_error_cpu_hardware
                }),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
