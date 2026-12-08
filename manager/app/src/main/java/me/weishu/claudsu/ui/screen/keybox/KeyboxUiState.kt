package me.weishu.claudsu.ui.screen.keybox

/**
 * Everything [KeyboxScreen] draws, already resolved to display strings so the two
 * UI variants stay pure layout. Splitting this out is what the page was missing:
 * the first version returned a bare `Column` with no `Scaffold`, so it painted no
 * opaque background and borrowed the preferences header as a top bar.
 */
internal data class KeyboxUiState(
    val title: String,
    val summary: String,
    val statusLabel: String,
    val status: String,
    val importTitle: String,
    val importSummary: String,
    val urlLabel: String,
    val url: String,
    val urlPlaceholder: String,
    val fetchLabel: String,
    val report: String,
    val reportIsError: Boolean,
    val removeTitle: String,
    val removeSummary: String,
    val note: String,
    val busy: Boolean,
    val canFetch: Boolean,
    val canRemove: Boolean,
)

internal data class KeyboxActions(
    val onBack: () -> Unit,
    val onUrlChange: (String) -> Unit,
    val onPickFile: () -> Unit,
    val onFetch: () -> Unit,
    val onRemove: () -> Unit,
)
