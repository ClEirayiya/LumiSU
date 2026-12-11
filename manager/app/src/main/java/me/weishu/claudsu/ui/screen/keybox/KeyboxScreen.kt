package me.weishu.claudsu.ui.screen.keybox

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.viewmodel.KeyboxModel

/**
 * Keybox management: what is installed, importing a file, fetching from a URL,
 * and removing it. The screen never decides whether a keybox is good — that is
 * [me.weishu.claudsu.data.keybox.KeyboxValidator]'s job — it only reports the
 * verdict.
 *
 * Both variants render inside their own `Scaffold`, which is also what gives the
 * page an opaque background and a real top bar. The first version laid out a bare
 * `Column` inside the navigation host, so the preferences list showed through and
 * the back arrow ended up next to the title.
 */
@Composable
internal fun KeyboxScreen(model: KeyboxModel = viewModel()) {
    val navigator = LocalNavigator.current
    val ui by model.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.installFromUri(context, uri)
    }

    LifecycleResumeEffect(Unit) {
        model.refresh()
        onPauseOrDispose { }
    }

    val state = KeyboxUiState(
        title = stringResource(R.string.keybox_title),
        summary = stringResource(R.string.keybox_summary),
        statusLabel = stringResource(R.string.keybox_status_label),
        status = ui.status,
        importTitle = stringResource(R.string.keybox_import_title),
        importSummary = stringResource(R.string.keybox_import_summary),
        urlLabel = stringResource(R.string.keybox_url_label),
        url = ui.url,
        urlPlaceholder = stringResource(R.string.keybox_url_placeholder),
        fetchLabel = stringResource(R.string.keybox_fetch),
        report = ui.report,
        reportIsError = ui.reportIsError,
        removeTitle = stringResource(R.string.keybox_remove_title),
        removeSummary = stringResource(R.string.keybox_remove_summary),
        note = stringResource(R.string.keybox_note),
        busy = ui.busy,
        canFetch = !ui.busy && ui.url.isNotBlank(),
        canRemove = !ui.busy && ui.installed,
    )
    val actions = KeyboxActions(
        onBack = dropUnlessResumed { navigator.pop() },
        onUrlChange = model::setUrl,
        onPickFile = { picker.launch(arrayOf("*/*")) },
        onFetch = { model.installFromUrl(context, ui.url) },
        onRemove = model::remove,
    )

    when (LocalUiMode.current) {
        UiMode.Miuix -> KeyboxScreenMiuix(state, actions)
        UiMode.Material -> KeyboxScreenMaterial(state, actions)
    }
}
