package me.weishu.claudsu.ui.screen.susfs

import androidx.compose.runtime.Immutable

/** Which table a row belongs to, so one row renderer serves all three. */
internal enum class SusfsList { Modules, Mounts, Paths }

/** One editable table on the SUSFS screen: hidden modules, mount prefixes or paths. */
@Immutable
internal data class SusfsSection(
    val list: SusfsList,
    val title: String,
    val summary: String,
    /** Empty when the kernel does not expose this table at all. */
    val entries: List<String>,
    /** "3 / 16", or null when the module is not loaded. */
    val usage: String?,
    val addLabel: String,
    /** Verb on the submit button; the field label above is a noun. */
    val addAction: String,
    val addHint: String,
    /** What the user has typed but not submitted yet. */
    val draft: String,
    val canAdd: Boolean,
    /** False for a table this kernel does not have, and while a write is in flight. */
    val editable: Boolean,
    val emptyText: String,
    /** Word on the per-row delete control; a bare glyph was too easy to miss. */
    val removeAction: String,
    /** Bulk clear exists for module names only — the module has no clear for the rest. */
    val clearLabel: String?,
    val clearEnabled: Boolean,
)

/** A read-only fact row. */
@Immutable
internal data class SusfsFact(val label: String, val value: String)

@Immutable
internal data class SusfsUiState(
    val title: String,
    val summary: String,
    val loading: Boolean,
    val busy: Boolean,
    val statusLabel: String,
    val status: String,
    val bootLabel: String,
    val boot: String,
    val sourceLabel: String,
    val source: String,
    val moduleLabel: String,
    val module: String,
    /** Label of the one-shot "load into this boot" action, when the module is absent. */
    val loadNow: String?,
    val loadNowSummary: String,
    /** Label of the one-shot "replay the rule file" action, when the module is present. */
    val applyRules: String?,
    val applyRulesSummary: String,
    val sections: List<SusfsSection>,
    val togglesSection: String,
    val loggingLabel: String,
    val loggingSummary: String,
    val logging: Boolean,
    val avcLabel: String,
    val avcSummary: String,
    val avc: Boolean,
    /** Why the AVC spoof cannot be enabled here, straight from the module. */
    val avcDetail: String,
    /**
     * Whether the module can arm AVC spoofing at all.
     *
     * It cannot while `su_sid=0`: the module never resolved the root domain, so the
     * kernel refuses every write of `1`. Offering a switch that snaps back is worse
     * than saying so, which is why this is separate from [controlsEnabled].
     */
    val avcEnabled: Boolean,
    /** Shown when [avcEnabled] is false, naming the cause and the way out. */
    val avcBlockedHint: String?,
    val controlsEnabled: Boolean,
    val factsSection: String,
    val facts: List<SusfsFact>,
    val error: String?,
    val report: String?,
    val note: String,
)

@Immutable
internal data class SusfsActions(
    val onBack: () -> Unit,
    val onDraftChange: (SusfsList, String) -> Unit,
    val onAdd: (SusfsList) -> Unit,
    val onRemove: (SusfsList, String) -> Unit,
    val onClear: (SusfsList) -> Unit,
    val onToggleLogging: (Boolean) -> Unit,
    val onToggleAvc: (Boolean) -> Unit,
    val onLoadNow: () -> Unit,
    val onApplyRules: () -> Unit,
)
