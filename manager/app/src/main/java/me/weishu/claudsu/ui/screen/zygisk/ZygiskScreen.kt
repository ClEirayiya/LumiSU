package me.weishu.claudsu.ui.screen.zygisk

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import me.weishu.claudsu.R
import me.weishu.claudsu.data.zygisk.BuiltinZygiskBlocker
import me.weishu.claudsu.data.zygisk.BuiltinZygiskRuntime
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.viewmodel.BuiltinZygiskSettingsModel

private fun BuiltinZygiskBlocker.labelRes(): Int = when (this) {
    BuiltinZygiskBlocker.NotManager -> R.string.builtin_zygisk_blocker_not_manager
    BuiltinZygiskBlocker.KernelTooOld -> R.string.builtin_zygisk_blocker_kernel_old
    BuiltinZygiskBlocker.LateLoad -> R.string.builtin_zygisk_blocker_late_load
    BuiltinZygiskBlocker.UapiMismatch -> R.string.builtin_zygisk_blocker_uapi
    BuiltinZygiskBlocker.NoService,
    BuiltinZygiskBlocker.ConnectionFailed -> R.string.zygisk_diagnostics_connection_failed
    BuiltinZygiskBlocker.CommunicationFailed -> R.string.zygisk_diagnostics_communication_failed
    BuiltinZygiskBlocker.InvalidResponse -> R.string.zygisk_diagnostics_invalid_response
    BuiltinZygiskBlocker.RejectedPeer -> R.string.builtin_zygisk_blocker_peer
}

private fun BuiltinZygiskBlocker.detailRes(): Int = when (this) {
    BuiltinZygiskBlocker.NotManager -> R.string.builtin_zygisk_blocker_not_manager_detail
    BuiltinZygiskBlocker.KernelTooOld -> R.string.builtin_zygisk_blocker_kernel_old_detail
    BuiltinZygiskBlocker.LateLoad -> R.string.builtin_zygisk_blocker_late_load_detail
    BuiltinZygiskBlocker.UapiMismatch -> R.string.builtin_zygisk_blocker_uapi_detail
    BuiltinZygiskBlocker.NoService,
    BuiltinZygiskBlocker.ConnectionFailed -> R.string.zygisk_diagnostics_connection_failed_detail
    BuiltinZygiskBlocker.CommunicationFailed -> R.string.zygisk_diagnostics_communication_failed_detail
    BuiltinZygiskBlocker.InvalidResponse -> R.string.zygisk_diagnostics_invalid_response_detail
    BuiltinZygiskBlocker.RejectedPeer -> R.string.builtin_zygisk_blocker_peer_detail
}

private fun runtimeRes(runtime: BuiltinZygiskRuntime?): Int = when (runtime) {
    BuiltinZygiskRuntime.Off -> R.string.builtin_zygisk_runtime_off
    BuiltinZygiskRuntime.Pending -> R.string.builtin_zygisk_runtime_pending
    BuiltinZygiskRuntime.MonitorReady -> R.string.builtin_zygisk_runtime_monitor
    BuiltinZygiskRuntime.LoaderReported -> R.string.builtin_zygisk_runtime_loaded
    BuiltinZygiskRuntime.Conflict -> R.string.builtin_zygisk_runtime_conflict
    BuiltinZygiskRuntime.Skipped -> R.string.builtin_zygisk_runtime_skipped
    BuiltinZygiskRuntime.Failed -> R.string.builtin_zygisk_runtime_failed
    null -> R.string.builtin_zygisk_detail_unknown
}

/** Missing or failed scans are unknown, not a successful empty provider list. */
internal fun providerInventoryRow(
    diagnostics: Map<String, String>,
    label: String,
    none: String,
    unavailable: String,
): ZygiskFactRow {
    val providers = diagnostics["providers"]
    if (providers == null || "providers_error" in diagnostics) {
        return ZygiskFactRow(label, unavailable)
    }
    return ZygiskFactRow(label, providers.ifBlank { none }, problem = providers.isNotBlank())
}

/** Null means unavailable; only an explicit successful empty value means zero installed payloads. */
internal fun installedPayloadInventory(diagnostics: Map<String, String>): List<String>? {
    if ("installed_error" in diagnostics) return null
    return diagnostics["installed"]?.split(' ')?.filter { it.isNotBlank() }
}

@Composable
internal fun ZygiskScreen(model: BuiltinZygiskSettingsModel = viewModel()) {
    val navigator = LocalNavigator.current
    val ui by model.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        model.refresh()
        onPauseOrDispose { }
    }

    val config = ui.config
    val blocker = ui.blocker
    val status = runtimeStatus(ui.detail)
    val environment = runtimeStatus(ui.diagnostics)
    val contested = config?.runtime == BuiltinZygiskRuntime.Conflict
    val moduleReport = runtimeModuleReport(status)
    val enumerated = moduleReport.modules

    val facts = runtimeDiagnosticDetails(status).map { (key, value) ->
        val label = when (key) {
            "monitor_status" -> R.string.builtin_zygisk_detail_monitor
            "monitor_stop_reason" -> R.string.zygisk_diagnostics_monitor_stop_reason
            "zygote_64_status" -> R.string.builtin_zygisk_detail_zygote
            "daemon_64_status" -> R.string.builtin_zygisk_detail_daemon_state
            "daemon_64_error" -> R.string.zygisk_diagnostics_daemon_error
            "root_implementation" -> R.string.builtin_zygisk_detail_root
            else -> R.string.builtin_zygisk_detail_abi
        }
        stringResource(label) to value
    }

    val yes = stringResource(R.string.builtin_zygisk_value_yes)
    val no = stringResource(R.string.builtin_zygisk_value_no)
    fun flag(value: String?): String? = when (value) {
        null -> null
        "1" -> yes
        "0" -> no
        else -> value
    }

    val envRows = buildList {
        add(providerInventoryRow(
            environment,
            stringResource(R.string.builtin_zygisk_env_providers),
            stringResource(R.string.builtin_zygisk_value_none),
            stringResource(R.string.zygisk_diagnostics_inventory_unavailable),
        ))
        flag(environment["magisk"])?.let {
            add(
                ZygiskFactRow(
                    label = stringResource(R.string.builtin_zygisk_env_magisk),
                    value = it,
                    problem = it == yes,
                )
            )
        }
        environment["kernel_version"]?.let { version ->
            val min = environment["min_kernel"]
            add(
                ZygiskFactRow(
                    label = stringResource(R.string.builtin_zygisk_env_kernel),
                    value = if (min == null || version.toLongOrNull() == null) {
                        version
                    } else {
                        // The build number is what decides it; showing the raw pair
                        // makes the user do the comparison themselves.
                        "$version / $min"
                    },
                    problem = version.toLongOrNull()?.let { min?.toLongOrNull()?.let { m -> it < m } } ?: false,
                )
            )
        }
        flag(environment["late_load"])?.let {
            add(
                ZygiskFactRow(
                    label = stringResource(R.string.builtin_zygisk_env_late_load),
                    value = it,
                    problem = it == yes,
                )
            )
        }
        flag(environment["safe_mode"])?.let {
            add(
                ZygiskFactRow(
                    label = stringResource(R.string.builtin_zygisk_env_safe_mode),
                    value = it,
                    problem = it == yes,
                )
            )
        }
        flag(environment["requested_enabled"])?.let {
            add(ZygiskFactRow(stringResource(R.string.builtin_zygisk_env_requested), it))
        }
    }

    val engineRows = buildList {
        environment["tracer"]?.let {
            add(ZygiskFactRow(stringResource(R.string.builtin_zygisk_engine_tracer), it, problem = it.startsWith("missing")))
        }
        environment["daemon"]?.let {
            add(ZygiskFactRow(stringResource(R.string.builtin_zygisk_engine_daemon), it, problem = it.startsWith("missing")))
        }
        environment["library"]?.let {
            add(ZygiskFactRow(stringResource(R.string.builtin_zygisk_engine_library), it, problem = it.startsWith("missing")))
        }
        environment["plt_engine"]?.let {
            add(ZygiskFactRow(stringResource(R.string.builtin_zygisk_engine_plt), it))
        }
    }

    val bootRows = bootDiagnosticRows(
        environment,
        stringResource(R.string.builtin_zygisk_boot_locked),
        stringResource(R.string.builtin_zygisk_boot_attempted),
        yes,
        no,
    )
    val installed = installedPayloadInventory(environment)
    val canCompareModules = moduleReport.availability == ModuleReportAvailability.Available && installed != null
    val idle = if (installed == null) emptyList() else idleModules(moduleReport, installed)

    val noticeRes = when {
        blocker != null -> blocker.detailRes()
        contested -> R.string.builtin_zygisk_conflict_detail
        ui.failed -> R.string.builtin_zygisk_save_failed
        else -> null
    }

    val state = ZygiskUiState(
        title = stringResource(R.string.builtin_zygisk_title),
        summary = stringResource(R.string.builtin_zygisk_page_summary),
        enabled = config?.enabled == true,
        compatibility = config?.compatibilityMode == true,
        // A provider module owns Zygisk on this device, so the engine refuses to
        // start regardless of the saved value. A live toggle there only produced
        // STATUS_UNAVAILABLE, which read as a generic save failure.
        toggleEnabled = config != null && !ui.saving && !contested && blocker == null &&
            config.runtime != BuiltinZygiskRuntime.Skipped &&
            (config.enabled || config.canEnable),
        saving = ui.saving,
        runtime = stringResource(runtimeRes(config?.runtime)),
        runtimeIsProblem = config?.runtime == BuiltinZygiskRuntime.Failed ||
            config?.runtime == BuiltinZygiskRuntime.Conflict,
        facts = facts,
        modules = enumerated,
        modulesSection = stringResource(R.string.zygisk_diagnostics_modules_enumerated),
        modulesEmpty = stringResource(when (moduleReport.availability) {
            ModuleReportAvailability.Missing -> R.string.zygisk_diagnostics_modules_unavailable
            ModuleReportAvailability.Invalid -> R.string.zygisk_diagnostics_modules_invalid
            ModuleReportAvailability.Available -> R.string.zygisk_diagnostics_modules_empty
        }),
        notice = noticeRes?.let { stringResource(it) },
        noticeIsError = noticeRes != null,
        environmentSection = stringResource(R.string.builtin_zygisk_section_environment),
        environment = envRows,
        engineSection = stringResource(R.string.builtin_zygisk_section_engine),
        engineFiles = engineRows,
        bootSection = stringResource(R.string.builtin_zygisk_section_boot),
        bootFacts = bootRows,
        idleSection = stringResource(R.string.zygisk_diagnostics_modules_not_enumerated),
        idleHint = stringResource(if (canCompareModules) {
            R.string.zygisk_diagnostics_modules_comparison_hint
        } else {
            R.string.zygisk_diagnostics_modules_comparison_unavailable
        }),
        idleModules = idle,
        staleHint = if (ui.config != null && ui.diagnostics.isNullOrBlank()) {
            stringResource(R.string.zygisk_diagnostics_report_unavailable)
        } else {
            null
        },
    )
    val actions = ZygiskScreenActions(
        onBack = dropUnlessResumed { navigator.pop() },
        onEnabledChange = model::setEnabled,
        onCompatibilityChange = model::setCompatibility,
    )

    when (LocalUiMode.current) {
        UiMode.Miuix -> ZygiskScreenMiuix(state, actions)
        UiMode.Material -> ZygiskScreenMaterial(state, actions)
    }
}
