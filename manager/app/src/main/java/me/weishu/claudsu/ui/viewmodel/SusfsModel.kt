package me.weishu.claudsu.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.weishu.claudsu.data.susfs.SusfsRepository
import me.weishu.claudsu.data.susfs.SusfsState
import me.weishu.claudsu.ui.screen.susfs.SusfsList

internal data class SusfsUi(
    val state: SusfsState? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    /** Unsubmitted input, one per table. */
    val drafts: Map<SusfsList, String> = emptyMap(),
    /** Last failure, verbatim from the daemon: SUSFS refuses with reasons worth reading. */
    val error: String? = null,
    /** Last success, so a list edit does not look like nothing happened. */
    val report: String? = null,
)

internal class SusfsModel : ViewModel() {
    private val ui = MutableStateFlow(SusfsUi())
    val state = ui.asStateFlow()
    private var reading = false

    fun refresh() {
        if (reading || ui.value.busy) return
        reading = true
        viewModelScope.launch {
            try {
                read()
            } finally {
                reading = false
            }
        }
    }

    fun setDraft(list: SusfsList, value: String) {
        ui.update { it.copy(drafts = it.drafts + (list to value)) }
    }

    fun add(list: SusfsList) {
        val value = ui.value.drafts[list]?.trim().orEmpty()
        if (value.isEmpty()) return
        // The action is spelled out per branch instead of destructured from a
        // Pair: a `when` over plain lambdas infers a non-suspend function type,
        // and the daemon calls they wrap are suspend.
        when (list) {
            SusfsList.Modules ->
                write("module hidden: $value", list) { SusfsRepository.addModule(value) }
            SusfsList.Mounts ->
                write("mount prefix hidden: $value", list) { SusfsRepository.addMount(value) }
            SusfsList.Paths ->
                write("path hidden: $value", list) { SusfsRepository.addPath(value) }
        }
    }

    fun remove(list: SusfsList, value: String) {
        when (list) {
            SusfsList.Modules ->
                write("module no longer hidden: $value", null) { SusfsRepository.delModule(value) }
            SusfsList.Mounts ->
                write("mount prefix no longer hidden: $value", null) { SusfsRepository.delMount(value) }
            SusfsList.Paths ->
                write("path no longer hidden: $value", null) { SusfsRepository.delPath(value) }
        }
    }

    fun clear(list: SusfsList) {
        if (list != SusfsList.Modules) return
        write("module list cleared", null) { SusfsRepository.clearModules() }
    }

    fun setLogging(on: Boolean) =
        write(if (on) "kernel logging on" else "kernel logging off", null) { SusfsRepository.setLogging(on) }

    fun setAvc(on: Boolean) =
        write(if (on) "AVC spoof on" else "AVC spoof off", null) { SusfsRepository.setAvc(on) }

    fun loadNow() = write("module loaded into this boot", null) { SusfsRepository.loadNow() }

    fun applyRules() = write("rules re-applied from the file", null) { SusfsRepository.applyRules() }

    private fun write(
        summary: String,
        clearedDraft: SusfsList?,
        action: suspend () -> Result<SusfsState>,
    ) {
        if (ui.value.busy) return
        ui.update { it.copy(busy = true, error = null, report = null) }
        viewModelScope.launch {
            try {
                val result = action()
                val fresh = result.getOrNull()
                ui.update { current ->
                    val drafts = if (fresh != null && clearedDraft != null) {
                        current.drafts + (clearedDraft to "")
                    } else {
                        current.drafts
                    }
                    if (fresh == null) {
                        current.copy(
                            busy = false,
                            drafts = drafts,
                            error = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: "failed",
                        )
                    } else {
                        current.copy(
                            state = fresh,
                            loading = false,
                            busy = false,
                            drafts = drafts,
                            report = summary,
                        )
                    }
                }
            } finally {
                ui.update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun read() {
        val result = SusfsRepository.state()
        val fresh = result.getOrNull()
        ui.update { current ->
            if (fresh == null) {
                current.copy(
                    loading = false,
                    error = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: "failed",
                )
            } else {
                current.copy(state = fresh, loading = false, error = null)
            }
        }
    }
}
