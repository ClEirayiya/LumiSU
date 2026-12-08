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
    BuiltinZygiskBlocker.NoService -> R.string.builtin_zygisk_blocker_no_service
    BuiltinZygiskBlocker.RejectedPeer -> R.string.builtin_zygisk_blocker_peer
}

private fun BuiltinZygiskBlocker.detailRes(): Int = when (this) {
    BuiltinZygiskBlocker.NotManager -> R.string.builtin_zygisk_blocker_not_manager_detail
    BuiltinZygiskBlocker.KernelTooOld -> R.string.builtin_zygisk_blocker_kernel_old_detail
    BuiltinZygiskBlocker.LateLoad -> R.string.builtin_zygisk_blocker_late_load_detail
    BuiltinZygiskBlocker.UapiMismatch -> R.string.builtin_zygisk_blocker_uapi_detail
    BuiltinZygiskBlocker.NoService -> R.string.builtin_zygisk_blocker_no_service_detail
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
    val loaded = runtimeModules(status)

    val facts = buildList {
        status["monitor_status"]?.let { add(stringResource(R.string.builtin_zygisk_detail_monitor) to it) }
        status["zygote_64_status"]?.let { add(stringResource(R.string.builtin_zygisk_detail_zygote) to it) }
        status["daemon_64_status"]?.let { add(stringResource(R.string.builtin_zygisk_detail_daemon_state) to it) }
        status["root_implementation"]?.let { add(stringResource(R.string.builtin_zygisk_detail_root) to it) }
        status["device_abi"]?.let { add(stringResource(R.string.builtin_zygisk_detail_abi) to it) }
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
        environment["providers"]?.let {
            add(
                ZygiskFactRow(
                    label = stringResource(R.string.builtin_zygisk_env_providers),
                    value = it.ifBlank { stringResource(R.string.builtin_zygisk_value_none) },
                    problem = it.isNotBlank(),
                )
            )
        }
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

    val bootRows = buildList {
        flag(environment["boot_locked"])?.let {
            add(ZygiskFactRow(stringResource(R.string.builtin_zygisk_boot_locked), it))
        }
        flag(environment["boot_attempted"])?.let {
            add(ZygiskFactRow(stringResource(R.string.builtin_zygisk_boot_attempted), it, problem = it == yes))
        }
    }

    val idle = idleModules(loaded, environment["installed"].orEmpty().split(' ').filter { it.isNotBlank() })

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
        modules = loaded,
        modulesSection = stringResource(R.string.builtin_zygisk_section_modules),
        modulesEmpty = stringResource(R.string.builtin_zygisk_modules_empty),
        notice = noticeRes?.let { stringResource(it) },
        noticeIsError = noticeRes != null,
        environmentSection = stringResource(R.string.builtin_zygisk_section_environment),
        environment = envRows,
        engineSection = stringResource(R.string.builtin_zygisk_section_engine),
        engineFiles = engineRows,
        bootSection = stringResource(R.string.builtin_zygisk_section_boot),
        bootFacts = bootRows,
        idleSection = stringResource(R.string.builtin_zygisk_section_idle),
        idleHint = stringResource(R.string.builtin_zygisk_idle_hint),
        idleModules = idle,
        staleHint = if (ui.config != null && ui.diagnostics.isNullOrBlank()) {
            stringResource(R.string.builtin_zygisk_value_stale)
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
