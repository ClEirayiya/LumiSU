package me.weishu.claudsu.ui.webui

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.theme.LocalColorMode
import me.weishu.claudsu.ui.theme.ThemeController
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton

@SuppressLint("SetJavaScriptEnabled")
class WebUIActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        setContent {
            val prefs = LocalContext.current.getSharedPreferences("settings", MODE_PRIVATE)
            var appSettings by remember { mutableStateOf(ThemeController.getAppSettings()) }
            DisposableEffect(prefs) {
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                    appSettings = ThemeController.getAppSettings()
                }
                prefs.registerOnSharedPreferenceChangeListener(listener)
                onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
            }
            CompositionLocalProvider(LocalUiMode provides UiMode.Material, LocalColorMode provides appSettings.colorMode.value) {
                LumiSUTheme(appSettings = appSettings, uiMode = UiMode.Material) {
                    MainContent(this) { finish() }
                }
            }
        }
    }
}

/** WebView lifetime never depends on progress or a Crossfade animation branch. */
@Composable
private fun MainContent(activity: ComponentActivity, onFinish: () -> Unit) {
    val moduleId = remember { activity.intent.data?.getQueryParameter("id") }
    val state = remember { WebUIState() }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(moduleId, attempt) {
        if (moduleId.isNullOrBlank()) { onFinish(); return@LaunchedEffect }
        try {
            state.uiEvent = WebUIEvent.Loading
            prepareWebView(activity, moduleId, state)
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) {
            state.dispose(activity)
            state.uiEvent = WebUIEvent.Error(error.localizedMessage ?: "WebUI preparation failed")
        }
    }
    DisposableEffect(state) { onDispose { state.dispose(activity) } }
    if (state.uiEvent is WebUIEvent.Close) LaunchedEffect(Unit) { onFinish() }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when (val event = state.uiEvent) {
            is WebUIEvent.Loading -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                CircularProgressIndicator(Modifier.size(30.dp))
                Text(stringResource(R.string.webui_loading_local), style = MaterialTheme.typography.bodyMedium)
            }
            is WebUIEvent.Error -> Column(Modifier.align(Alignment.Center).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.webui_unavailable_title), style = MaterialTheme.typography.titleLarge)
                Text(event.message, style = MaterialTheme.typography.bodyMedium)
                Row {
                    ExpressiveTextButton(text = stringResource(R.string.webui_retry), onClick = { attempt++ })
                    ExpressiveTextButton(text = stringResource(R.string.webui_close), onClick = onFinish)
                }
            }
            else -> if (state.webView != null) WebUIScreen(state)
        }
    }
}