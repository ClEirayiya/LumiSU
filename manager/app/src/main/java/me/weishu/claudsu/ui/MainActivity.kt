package me.weishu.claudsu.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import me.weishu.claudsu.Natives
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.LaunchParticles
import me.weishu.claudsu.ui.component.bottombar.LocalNavigationPageScale
import me.weishu.claudsu.ui.component.bottombar.LocalNavigationPosition
import me.weishu.claudsu.ui.component.bottombar.MainPagerState
import me.weishu.claudsu.ui.component.bottombar.NavigationBadgeState
import me.weishu.claudsu.ui.navigation3.IntentDispatcher
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.navigation3.Navigator
import me.weishu.claudsu.ui.navigation3.Route
import me.weishu.claudsu.ui.navigation3.rememberNavigator
import me.weishu.claudsu.ui.screen.about.AboutScreen
import me.weishu.claudsu.ui.screen.appprofile.AppProfileScreen
import me.weishu.claudsu.ui.screen.colorpalette.ColorPaletteScreen
import me.weishu.claudsu.ui.screen.executemoduleaction.ExecuteModuleActionScreen
import me.weishu.claudsu.ui.screen.flash.FlashScreen
import me.weishu.claudsu.ui.screen.home.HomePager
import me.weishu.claudsu.ui.screen.install.InstallScreen
import me.weishu.claudsu.ui.screen.module.ModulePager
import me.weishu.claudsu.ui.screen.modulerepo.ModuleRepoDetailScreen
import me.weishu.claudsu.ui.screen.modulerepo.ModuleRepoScreen
import me.weishu.claudsu.ui.screen.scriptrun.ScriptRunScreen
import me.weishu.claudsu.ui.screen.settings.SettingPager
import me.weishu.claudsu.ui.screen.sulog.SulogScreen
import me.weishu.claudsu.ui.screen.superuser.SuperUserPager
import me.weishu.claudsu.ui.screen.template.AppProfileTemplateScreen
import me.weishu.claudsu.ui.screen.templateeditor.TemplateEditorScreen
import me.weishu.claudsu.ui.screen.kernelcenter.KernelCenterScreen
import me.weishu.claudsu.ui.screen.securitycenter.SecurityCenterScreen
import me.weishu.claudsu.ui.screen.keybox.KeyboxScreen
import me.weishu.claudsu.ui.screen.susfs.SusfsScreen
import me.weishu.claudsu.ui.screen.zygisk.ZygiskScreen
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.theme.LocalColorMode
import me.weishu.claudsu.ui.theme.LocalEnableBlur
import me.weishu.claudsu.ui.theme.LocalEnableFloatingBottomBar
import me.weishu.claudsu.ui.theme.LocalEnableFloatingBottomBarBlur
import me.weishu.claudsu.ui.theme.LocalEnableNavigationBadge
import me.weishu.claudsu.ui.theme.LocalModuleDescriptionMaxLines
import me.weishu.claudsu.ui.util.getSuperuserCount
import me.weishu.claudsu.ui.viewmodel.MainActivityViewModel
import me.weishu.claudsu.ui.viewmodel.MainPagerConfig
import me.weishu.claudsu.ui.viewmodel.ModuleViewModel
import me.weishu.claudsu.ui.viewmodel.SuperUserViewModel
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection

class MainActivity : ComponentActivity() {

    private val intentChannel = Channel<Intent>(capacity = Channel.BUFFERED)
    private var contentReady = false
    private var splashStartedAt = 0L
    private val splashAnimationDurationMs = 0L


    @SuppressLint("UnusedMaterial3ScaffoldPaddingParameter")
    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        splashStartedAt = SystemClock.uptimeMillis()
        super.onCreate(savedInstanceState)
        splashScreen.setKeepOnScreenCondition {
            !contentReady || SystemClock.uptimeMillis() - splashStartedAt < splashAnimationDurationMs
        }

        splashScreen.setOnExitAnimationListener { provider ->
            val preset = me.weishu.claudsu.ui.theme.DesignPreferences.motion
            val enabled = android.animation.ValueAnimator.areAnimatorsEnabled() &&
                preset != me.weishu.claudsu.ui.theme.MotionPreset.Off
            if (!enabled) {
                provider.remove()
            } else {
                val spatial = preset != me.weishu.claudsu.ui.theme.MotionPreset.Reduced
                provider.iconView.animate().scaleX(if (spatial) .96f else 1f).scaleY(if (spatial) .96f else 1f)
                    .setDuration(if (spatial) 180L else 80L).start()
                provider.view.animate().alpha(0f).setDuration(if (spatial) 180L else 80L)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .withEndAction { provider.remove() }.start()
            }
        }


        if (savedInstanceState == null) intent?.let { intentChannel.trySend(it) }

        setContent {
            val viewModel = viewModel<MainActivityViewModel>()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val selectedMainPage by viewModel.selectedMainPage.collectAsStateWithLifecycle()
            val appSettings = uiState.appSettings
            val uiMode = uiState.uiMode
            val uiSkin = uiState.uiSkin
            val darkMode = appSettings.colorMode.isDark || (appSettings.colorMode.isSystem && isSystemInDarkTheme())

            DisposableEffect(darkMode) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    ) { darkMode },
                    navigationBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    ) { darkMode },
                )
                window.isNavigationBarContrastEnforced = false
                onDispose { }
            }

            val navigator = rememberNavigator(Route.Main)
            val context = LocalContext.current
            val uriHandler = LocalUriHandler.current
            val systemDensity = LocalDensity.current
            val density = remember(systemDensity, uiState.pageScale) {
                Density(systemDensity.density * uiState.pageScale, systemDensity.fontScale)
            }

            CompositionLocalProvider(
                LocalUriHandler provides object : UriHandler {
                    override fun openUri(uri: String) {
                        try {
                            uriHandler.openUri(uri)
                        } catch (_: IllegalArgumentException) {
                            Toast.makeText(context, R.string.external_link_open_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                LocalNavigator provides navigator,
                LocalDensity provides density,
                LocalColorMode provides appSettings.colorMode.value,
                LocalEnableBlur provides uiState.enableBlur,
                LocalEnableFloatingBottomBar provides uiState.enableFloatingBottomBar,
                LocalEnableFloatingBottomBarBlur provides uiState.enableFloatingBottomBarBlur,
                LocalEnableNavigationBadge provides uiState.enableNavigationBadge,
                LocalNavigationPosition provides uiState.navigationPosition,
                LocalNavigationPageScale provides uiState.pageScale,
                LocalModuleDescriptionMaxLines provides uiState.moduleDescriptionMaxLines,
                LocalUiMode provides rendererMode(uiMode, uiSkin),
                LocalUiSkin provides uiSkin,
            ) {
                LumiSUTheme(appSettings = appSettings, uiMode = uiMode) {
                    IntentDispatcher(intentChannel = intentChannel)
                    val swipeDismiss = if (uiState.enableSwipeDismiss) {
                        if (LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) {
                            NavSwipeDirection.RightToLeft
                        } else {
                            NavSwipeDirection.LeftToRight
                        }
                    } else {
                        NavSwipeDirection.None
                    }
                    val flashRoute = navigator.current() as? Route.Flash
                    var flashBackEnabled by remember(flashRoute) { mutableStateOf(false) }
                    val scriptRunRoute = navigator.current() as? Route.ScriptRun
                    var scriptRunBackEnabled by remember(scriptRunRoute) { mutableStateOf(true) }
                    // Read here, not inside the NavDisplay builder: NavDisplay only rebuilds its entries
                    // (and their swipeDismiss) when the builder lambda changes, so it must capture the value.
                    val scriptRunSwipeDismiss = if (scriptRunBackEnabled) swipeDismiss else NavSwipeDirection.None
                    val mainScreenEntry = @Composable {
                        MainScreen(
                            initialPage = selectedMainPage,
                            onPageChanged = viewModel::setSelectedMainPage,
                        )
                    }

                    val navDisplay = @Composable {
                        NavDisplay(
                            backStack = navigator.backStack,
                            transition = me.weishu.claudsu.ui.theme.rememberClaudNavTransition(),
                            effects = NavDisplayEffects(cornerClipRadius = rememberNavSystemCornerRadius()),
                            onBack = {
                                when (val top = navigator.current()) {
                                    is Route.TemplateEditor -> {
                                        if (!top.readOnly) {
                                            navigator.setResult("template_edit", true)
                                        } else {
                                            navigator.pop()
                                        }
                                    }

                                    else -> navigator.pop()
                                }
                            }) {
                            entry<Route.Main>(swipeDismiss = swipeDismiss) { mainScreenEntry() }
                            entry<Route.About>(swipeDismiss = swipeDismiss) { AboutScreen() }
                            entry<Route.Sulog>(swipeDismiss = swipeDismiss) { SulogScreen() }
                            entry<Route.Zygisk>(swipeDismiss = swipeDismiss) { ZygiskScreen() }
                            entry<Route.Keybox>(swipeDismiss = swipeDismiss) { KeyboxScreen() }
                            entry<Route.Susfs>(swipeDismiss = swipeDismiss) { SusfsScreen() }
                            entry<Route.KernelCenter>(swipeDismiss = swipeDismiss) { KernelCenterScreen() }
                            entry<Route.SecurityCenter>(swipeDismiss = swipeDismiss) { SecurityCenterScreen() }
                            entry<Route.ColorPalette>(swipeDismiss = swipeDismiss) { ColorPaletteScreen() }
                            entry<Route.AppProfileTemplate>(swipeDismiss = swipeDismiss) { AppProfileTemplateScreen() }
                            entry<Route.TemplateEditor>(swipeDismiss = swipeDismiss) { key -> TemplateEditorScreen(key.template, key.readOnly) }
                            entry<Route.AppProfile>(swipeDismiss = swipeDismiss) { key -> AppProfileScreen(key.uid) }
                            entry<Route.ModuleRepo>(swipeDismiss = swipeDismiss) { ModuleRepoScreen() }
                            entry<Route.ModuleRepoDetail>(swipeDismiss = swipeDismiss) { key -> ModuleRepoDetailScreen(key.module) }
                            entry<Route.Install>(swipeDismiss = swipeDismiss) { InstallScreen() }
                            entry<Route.Flash>(swipeDismiss = if (flashBackEnabled) swipeDismiss else NavSwipeDirection.None) { key ->
                                FlashScreen(
                                    key.flashIt,
                                    onBackEnabledChange = { enabled ->
                                        if (navigator.current() == key) flashBackEnabled = enabled
                                    },
                                )
                            }
                            entry<Route.ExecuteModuleAction>(swipeDismiss = swipeDismiss) { key ->
                                ExecuteModuleActionScreen(
                                    key.moduleId,
                                    key.fromShortcut
                                )
                            }
                            entry<Route.ScriptRun>(swipeDismiss = scriptRunSwipeDismiss) { key ->
                                ScriptRunScreen(
                                    key.arg,
                                    onBackEnabledChange = { enabled ->
                                        if (navigator.current() == key) scriptRunBackEnabled = enabled
                                    },
                                )
                            }
                            entry<Route.Home>(swipeDismiss = swipeDismiss) { mainScreenEntry() }
                            entry<Route.SuperUser>(swipeDismiss = swipeDismiss) { mainScreenEntry() }
                            entry<Route.Module>(swipeDismiss = swipeDismiss) { mainScreenEntry() }
                            entry<Route.Settings>(swipeDismiss = swipeDismiss) { mainScreenEntry() }
                        }
                    }

                    androidx.compose.material3.Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            navDisplay()
                            // Cold-start flourish. It removes itself after about a second and
                            // never replays while the process lives, so it costs one composition
                            // on launch and nothing afterwards.
                            LaunchParticles()
                        }
                    }
                    SideEffect { contentReady = true }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intentChannel.trySend(intent)
    }
}

val LocalMainPagerState = staticCompositionLocalOf<MainPagerState> { error("LocalMainPagerState not provided") }

@Composable
fun MainScreen(
    initialPage: Int = 0,
    onPageChanged: (Int) -> Unit = {},
) {
    // The COUI theme outranks the layout choice: it is the only theme that brings its own
    // Scaffold, and its pages need that Scaffold above them for the Overlay* components to
    // have a popup host. Routing through StudioShell first would call InterfaceShell, which
    // never reaches the COUI branch, and the theme would silently lose its capsule, its
    // popup host and every COUI row. Studio's layout still applies inside CouiShell through
    // `LocalInterfaceStyle`.
    val coui = me.weishu.claudsu.ui.LocalUiSkin.current == me.weishu.claudsu.ui.UiSkin.Coui
    if (!coui && me.weishu.claudsu.ui.theme.LocalInterfaceStyle.current == me.weishu.claudsu.ui.theme.InterfaceStyle.Studio) {
        me.weishu.claudsu.ui.workspace.StudioShell(initialPage, onPageChanged)
    } else {
        me.weishu.claudsu.ui.workspace.WorkspaceRoot(initialPage, onPageChanged)
    }
}