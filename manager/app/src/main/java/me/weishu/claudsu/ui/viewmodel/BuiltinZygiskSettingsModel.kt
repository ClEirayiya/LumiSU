package me.weishu.claudsu.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.weishu.claudsu.data.zygisk.BuiltinZygiskBlocker
import me.weishu.claudsu.data.zygisk.BuiltinZygiskClient
import me.weishu.claudsu.data.zygisk.BuiltinZygiskProtocol
import me.weishu.claudsu.data.zygisk.BuiltinZygiskResult
import me.weishu.claudsu.data.zygisk.BuiltinZygiskState

internal data class BuiltinZygiskUi(
    val config: BuiltinZygiskState? = null,
    val loading: Boolean = true,
    val saving: Boolean = false,
    val failed: Boolean = false,
    val changed: Boolean = false,
    /** Why the daemon could not be reached, when it could not be. */
    val blocker: BuiltinZygiskBlocker? = null,
    /** Status code the daemon itself returned, when it answered at all. */
    val status: Int? = null,
    /** Runtime status file, for the rows the fixed reply cannot carry. */
    val detail: String? = null,
    /** Daemon-computed environment report: blockers, engine files, boot flags. */
    val diagnostics: String? = null,
)

internal class BuiltinZygiskSettingsModel : ViewModel() {
    private val client = BuiltinZygiskClient()
    private val ui = MutableStateFlow(BuiltinZygiskUi())
    val state = ui.asStateFlow()
    private var refreshing = false

    fun refresh() {
        if (refreshing || ui.value.saving) return
        refreshing = true
        viewModelScope.launch {
            try {
                val detail = client.detail()
                val diagnostics = client.diagnostics()
                ui.update {
                    it.applied(client.read(), markChanged = false).copy(
                        loading = false,
                        detail = detail,
                        diagnostics = diagnostics,
                    )
                }
            } finally {
                refreshing = false
            }
        }
    }

    fun setEnabled(enabled: Boolean) = save { client.setEnabled(enabled) }

    fun setCompatibility(enabled: Boolean) = save { client.setCompatibility(enabled) }

    private fun save(send: suspend () -> BuiltinZygiskResult) {
        if (refreshing || ui.value.saving) return
        ui.update { it.copy(saving = true, failed = false) }
        viewModelScope.launch {
            try {
                ui.update { it.applied(send(), markChanged = true) }
            } finally {
                ui.update { it.copy(saving = false) }
            }
        }
    }

    /**
     * Keeps "never answered" separate from "answered with an error": the first
     * names a local prerequisite the user can fix, the second means the daemon
     * refused. Collapsing both into one flag is why the toggle looked broken
     * with no explanation.
     */
    private fun BuiltinZygiskUi.applied(result: BuiltinZygiskResult, markChanged: Boolean): BuiltinZygiskUi =
        when (result) {
            is BuiltinZygiskResult.Answered -> {
                val ok = result.reply.code == BuiltinZygiskProtocol.STATUS_OK
                copy(
                    config = result.reply.state,
                    blocker = null,
                    status = result.reply.code,
                    failed = !ok,
                    changed = changed || (markChanged && ok),
                )
            }
            is BuiltinZygiskResult.Blocked -> copy(
                blocker = result.blocker,
                status = null,
                failed = true,
            )
        }
}