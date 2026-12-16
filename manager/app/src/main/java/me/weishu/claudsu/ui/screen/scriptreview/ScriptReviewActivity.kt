package me.weishu.claudsu.ui.screen.scriptreview

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.weishu.claudsu.R
import me.weishu.claudsu.data.repository.SettingsRepositoryImpl
import me.weishu.claudsu.data.scriptreview.ScriptReviewRepository
import me.weishu.claudsu.data.scriptreview.ScriptReviewRequest
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton
import me.weishu.claudsu.ui.rendererMode
import me.weishu.claudsu.ui.screen.scriptreview.ai.ScriptAiPanel
import me.weishu.claudsu.ui.theme.LocalColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.theme.ThemeController

/** Only an id crosses the intent boundary. The privileged daemon supplies the immutable report. */
class ScriptReviewActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ID = "request_id"
        fun intent(context: Context, id: String): Intent = Intent(context, ScriptReviewActivity::class.java)
            .putExtra(EXTRA_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    private var requestId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestId = intent.getStringExtra(EXTRA_ID)
        if (requestId.isNullOrBlank()) { finish(); return }
        setContent {
            ScriptReviewTheme {
                key(requestId) {
                    ScriptReviewScreen(requestId.orEmpty(), ScriptReviewRepository.shared, ::finish)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestId = intent.getStringExtra(EXTRA_ID)
        if (requestId.isNullOrBlank()) finish()
    }
}

/** The same selected app theme is used by both kinds of privileged confirmation activity. */
@Composable
fun ScriptReviewTheme(content: @Composable () -> Unit) {
    val settings = remember { SettingsRepositoryImpl() }
    val appSettings = remember { ThemeController.getAppSettings(settings) }
    val skin = remember { UiSkin.fromValue(settings.uiSkin) }
    val mode = remember { UiMode.fromValue(settings.uiMode) }
    CompositionLocalProvider(LocalUiMode provides rendererMode(mode, skin), LocalColorMode provides appSettings.colorMode.value) {
        LumiSUTheme(appSettings = appSettings, uiMode = mode, skin = skin, content = content)
    }
}

@Composable
private fun ScriptReviewScreen(id: String, repository: ScriptReviewRepository, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var request by remember(id) { mutableStateOf<ScriptReviewRequest?>(null) }
    var loading by remember(id) { mutableStateOf(true) }
    var busy by remember(id) { mutableStateOf(false) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var attempt by remember(id) { mutableStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    LaunchedEffect(id, attempt) {
        loading = true
        error = null
        try { request = repository.find(id) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: failure.javaClass.simpleName }
        finally { loading = false }
    }
    LaunchedEffect(id) {
        while (true) { now = System.currentTimeMillis() / 1000L; delay(1000) }
    }
    val sourceLabel = remember(request?.source?.uid) { resolveScriptReviewSource(context, request?.source?.uid ?: -1) }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 12.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (loading) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(24.dp))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
                request?.let { current ->
                    ScriptReviewCard(current, sourceLabel, now, busy = busy || loading, onAnswer = { choice, acknowledged, typed, seconds ->
                        if (!busy) {
                            busy = true
                            scope.launch {
                                try { repository.answer(current, choice, acknowledged, typed, seconds); onClose() }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (failure: Exception) { error = failure.message ?: failure.javaClass.simpleName }
                                finally { busy = false }
                            }
                        }
                    }, aiContent = { ScriptAiPanel(current.reportJson, loadContent = { repository.content(current.id) }) })
                }
                if (!loading && request == null) {
                    ExpressiveTextButton(text = stringResource(R.string.script_review_retry), onClick = { attempt++ }, modifier = Modifier.fillMaxWidth())
                }
                ExpressiveTextButton(text = stringResource(R.string.script_review_close), onClick = onClose, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** Package labels come from PackageManager's UID mapping, never from a reported package name. */
internal fun resolveScriptReviewSource(context: Context, uid: Int): String {
    if (uid < 0) return context.getString(R.string.script_review_unknown)
    val packages = runCatching { context.packageManager.getPackagesForUid(uid)?.sorted().orEmpty() }.getOrDefault(emptyList())
    val labels = packages.map { name ->
        val label = runCatching { context.packageManager.getApplicationInfo(name, 0).loadLabel(context.packageManager).toString() }.getOrDefault(name)
        "$label ($name)"
    }
    return (labels.ifEmpty { listOf(context.getString(R.string.script_review_uid_unresolved)) } + "UID=$uid").joinToString("\n")
}
