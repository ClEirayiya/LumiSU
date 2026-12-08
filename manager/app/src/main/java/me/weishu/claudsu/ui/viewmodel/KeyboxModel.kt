package me.weishu.claudsu.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.weishu.claudsu.data.keybox.KeyboxRepository
import me.weishu.claudsu.data.keybox.KeyboxValidator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One keybox at a time: read what is installed, validate a candidate, install
 * it, delete it. Nothing is written until [KeyboxValidator] has signed a probe
 * with the private key and verified it against the leaf certificate.
 */
class KeyboxModel : ViewModel() {

    data class Ui(
        val status: String = "",
        val url: String = "",
        val busy: Boolean = false,
        val report: String = "",
        val reportIsError: Boolean = false,
        val installed: Boolean = false,
    )

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val status = KeyboxRepository.status()
            _ui.update {
                it.copy(
                    status = status,
                    // The daemon reports one line per reader, so "installed" means
                    // any of them has keys — not that the first line does.
                    installed = status.contains("key(s)"),
                )
            }
        }
    }

    fun setUrl(value: String) {
        _ui.update { it.copy(url = value) }
    }

    fun installFromUri(context: Context, uri: Uri) {
        val xml = KeyboxRepository.readText(context, uri)
        if (xml == null) {
            report("could not read the selected file", error = true)
            return
        }
        commit(context, xml)
    }

    fun installFromUrl(context: Context, url: String) {
        if (url.isBlank()) {
            report("enter a URL first", error = true)
            return
        }
        _ui.update { it.copy(busy = true, report = "", reportIsError = false) }
        viewModelScope.launch {
            val xml = withContext(Dispatchers.IO) {
                runCatching { KeyboxRepository.download(url) }
            }
            _ui.update { it.copy(busy = false) }
            xml.onSuccess { commit(context, it) }
                .onFailure { report("download failed: ${it.message}", error = true) }
        }
    }

    fun remove() {
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { KeyboxRepository.remove() }
            _ui.update { it.copy(busy = false) }
            if (ok) {
                report("keybox removed", error = false)
                refresh()
            } else {
                report("could not remove the keybox", error = true)
            }
        }
    }

    private fun commit(context: Context, xml: String) {
        _ui.update { it.copy(busy = true, report = "", reportIsError = false) }
        viewModelScope.launch {
            val validation = withContext(Dispatchers.Default) { KeyboxValidator.validate(xml) }
            if (!validation.ok) {
                _ui.update { it.copy(busy = false) }
                report(
                    buildString {
                        append("rejected: ")
                        append(validation.problems.joinToString("; "))
                    },
                    error = true,
                )
                return@launch
            }

            val installed = withContext(Dispatchers.IO) { KeyboxRepository.install(context, xml) }
            _ui.update { it.copy(busy = false) }
            if (!installed) {
                report("validated, but the daemon could not install it", error = true)
                return@launch
            }

            val expiry = validation.notAfter?.let {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(it))
            }
            report(
                buildString {
                    append("installed ")
                    append(validation.keys)
                    append(" key(s), ")
                    append(validation.algorithms.joinToString(", "))
                    if (expiry != null) append(", valid until $expiry")
                    validation.warnings.forEach { append("\n· ").append(it) }
                },
                error = false,
            )
            refresh()
        }
    }

    private fun report(text: String, error: Boolean) {
        _ui.update { it.copy(report = text, reportIsError = error) }
    }
}
