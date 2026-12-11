package me.weishu.claudsu.ui.workspace

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.rebootlistpopup.RebootListPopup
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.navigation3.Route
import me.weishu.claudsu.ui.screen.home.HomePager
import me.weishu.claudsu.ui.screen.module.ModulePager
import me.weishu.claudsu.ui.screen.settings.SettingPager
import me.weishu.claudsu.ui.screen.superuser.SuperUserPager
import me.weishu.claudsu.ui.theme.ClaudMotion
import me.weishu.claudsu.ui.theme.IOSMotion
import me.weishu.claudsu.ui.theme.LocalClaudMotion
import me.weishu.claudsu.ui.theme.LocalEnableNavigationBadge
import me.weishu.claudsu.ui.viewmodel.HomeViewModel
import me.weishu.claudsu.ui.viewmodel.ModuleViewModel
import me.weishu.claudsu.ui.viewmodel.SuperUserViewModel
// COUI's extended icons are *extension properties* on the `COUIIcons` object
// (`HomeKt.getHome(COUIIcons)` in bytecode), so they have to be imported by name - writing
// `COUIIcons.Home` without these imports does not resolve.
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Home
import io.github.suqi8.coui.kmp.icon.extended.Layers
import io.github.suqi8.coui.kmp.icon.extended.Lock
import io.github.suqi8.coui.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
// Kyant's backdrop and Miuix's share three names but not a single line of code; the glass skin
// uses the former, the pre-existing floating bar keeps the latter.
import com.kyant.backdrop.backdrops.layerBackdrop as glassLayerBackdrop
import me.weishu.claudsu.ui.component.glass.LocalGlassBackdrop
import me.weishu.claudsu.ui.component.glass.rememberGlassWall
import me.weishu.claudsu.ui.component.material.ExpressiveIcon
import me.weishu.claudsu.ui.component.material.ExpressiveSurface
import me.weishu.claudsu.ui.component.material.ExpressiveDivider

enum class WorkspaceDestination(val label: Int, val indexLabel: String) {
    Overview(R.string.ws_overview, "01"), Access(R.string.ws_access, "02"),
    Modules(R.string.ws_modules, "03"), Preferences(R.string.ws_preferences, "04");
    companion object { fun fromIndex(value: Int) = entries.getOrElse(value) { Overview } }
}

/** Icon per destination, positionally aligned with [WorkspaceDestination.entries]. */
internal val WorkspaceTabIcons = listOf(
    Icons.Outlined.Dashboard, Icons.Outlined.Security, Icons.Outlined.Extension,
    Icons.Outlined.Tune,
)

/**
 * The COUI theme's tab icons.
 *
 * These are COUI's own ColorOS 17 drawings from `coui-icons`, not Material's: a COUI capsule
 * filled with Material glyphs would be the one mixture the theme setting promises not to
 * produce. `Home` / `Lock` / `Layers` / `Settings` are the closest ColorOS equivalents of
 * this app's four destinations (overview, access, modules, preferences).
 */
internal val CouiTabIcons: List<ImageVector> = listOf(
    COUIIcons.Home,
    COUIIcons.Lock,
    COUIIcons.Layers,
    COUIIcons.Settings,
)

/**
 * A tab is reachable once the daemon answered, except for the pages that are useful
 * precisely when it has not: the overview explains the state, settings fix it.
 */
internal fun workspaceTabEnabled(destination: WorkspaceDestination, ready: Boolean): Boolean =
    ready || destination == WorkspaceDestination.Overview ||
        destination == WorkspaceDestination.Preferences

/**
 * Bottom room for the pages under the floating bar: 64dp of bar, 12dp of bottom margin and a
 * 12dp gap, so the last row can still be scrolled fully into view above it.
 */
private val LiquidBarClearance = 88.dp

/**
 * The bar sizes itself to its content, so tab width decides the whole pill. 72dp keeps five
 * two-word labels ("Temp Root", "Prefs") on one line inside a 393dp-wide phone.
 */
internal val LiquidBarTabWidth = 72.dp

@Composable
fun WorkspaceRoot(initialPage: Int, onPageChanged: (Int) -> Unit) {
    // The COUI theme needs its own Scaffold around the pages so the Overlay* components it
    // ships have a popup host; see CouiShell for why that cannot be a branch inside
    // InterfaceShell.
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiShell(initialPage, onPageChanged)
    } else {
        InterfaceShell(initialPage, false, onPageChanged)
    }
}

/**
 * The COUI theme's shell: a COUI `Scaffold` with the floating capsule as its bottom bar.
 *
 * It is a sibling of [InterfaceShell] rather than a branch inside it, because COUI pages need
 * a COUI `Scaffold` *above* them: every `Overlay*` component (the theme picker's dropdown,
 * the confirm dialogs, the send-log sheet) renders into that scaffold's popup host, and a
 * popup opened outside one simply never appears. Putting the whole page tree inside
 * `Scaffold(bottomBar = { FloatingNavigationBar })` gives the pages their popup host and the
 * capsule in one step.
 *
 * The capsule floats over the page instead of taking a row, so each page gets bottom
 * clearance equal to its height; `FloatingNavigationBarDefaults.Height` is 56 dp, the
 * capsule sits 16 dp off the bottom, and 16 more keeps the last row scrollable clear of it.
 */
@Composable
private fun CouiShell(initialPage: Int, onPageChanged: (Int) -> Unit) {
    val navigator = LocalNavigator.current
    var page by rememberSaveable { mutableIntStateOf(WorkspaceDestination.fromIndex(initialPage).ordinal) }
    val holder = rememberSaveableStateHolder()
    val home = viewModel<HomeViewModel>()
    val readyFlow = remember(home) {
        home.uiState.map {
            it.isManager && it.isRootAvailable && !it.requiresNewKernel && !it.requiresNewManager
        }.distinctUntilChanged()
    }
    val ready by readyFlow.collectAsStateWithLifecycle(false)
    val modules = viewModel<ModuleViewModel>()
    val access = viewModel<SuperUserViewModel>()
    val moduleCountFlow = remember(modules) {
        modules.uiState.map { state ->
            state.updateInfo.count { it.value.downloadUrl.isNotBlank() }.takeIf { it > 0 }
                ?: state.modules.count { it.enabled }
        }.distinctUntilChanged()
    }
    val accessCountFlow = remember(access) {
        access.uiState.map { state -> state.groupedApps.count { app -> app.anyAllowSu } }.distinctUntilChanged()
    }
    val moduleCount by moduleCountFlow.collectAsStateWithLifecycle(0)
    val accessCount by accessCountFlow.collectAsStateWithLifecycle(0)
    val showBadge = LocalEnableNavigationBadge.current && ready

    LaunchedEffect(page) { onPageChanged(page) }
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = page != 0 && navigator.current() is Route.Main && navigator.backStackSize() == 1,
        onBackCompleted = { page = 0 },
    )

    // One item per destination, built through the tab icons the other shells use so the two
    // bars cannot drift apart. Badges follow the same policy as the liquid bar: only when the
    // daemon answered and the owner kept badges on.
    val items = WorkspaceDestination.entries.mapIndexed { index, destination ->
        CouiNavItem(
            icon = CouiTabIcons[index],
            label = stringResource(destination.label),
            enabled = workspaceTabEnabled(destination, ready),
            badge = when {
                !showBadge -> null
                destination == WorkspaceDestination.Access && accessCount > 0 -> accessCount
                destination == WorkspaceDestination.Modules && moduleCount > 0 -> moduleCount
                else -> null
            },
        )
    }

    val clearance = CouiBarClearance

    // Hoisted out of `transitionSpec`: that lambda is not a composable, so reading
    // `LocalClaudMotion.current` inside it does not compile. Reading it once here also means
    // both halves of the cross-fade agree on one duration.
    val motion = LocalClaudMotion.current
    val pageIn = motion.duration(200)
    val pageOut = motion.duration(120)

    androidx.compose.material3.Surface(
        color = io.github.suqi8.coui.kmp.theme.COUITheme.colorScheme.backgroundWithCard,
        modifier = Modifier.fillMaxSize(),
    ) {
        // The COUI Scaffold is what gives the pages a popup host; its `bottomBar` slot is
        // where the capsule belongs so the two insets are handled together.
        // The capsule used to be Scaffold's `bottomBar`, and that produced two of the defects in
        // UI-DEFECTS (D-05): Scaffold reserves the bar's height in the content padding, which we
        // threw away with `{ _ ->`, so list rows scrolled under the bar; and nothing was painted
        // between the two, so a row of text read as part of the bar. It is drawn here instead,
        // over the content, with a scrim behind it, and only when there is no rail to use.
        io.github.suqi8.coui.kmp.basic.Scaffold(bottomBar = {}) { _ ->
            BoxWithConstraints(
                Modifier.fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.exclude(WindowInsets.ime))
                    .imePadding(),
            ) {
                val wide = maxWidth >= 840.dp
                Row(Modifier.fillMaxSize()) {
                        if (wide) {
                            Column(
                                Modifier.width(104.dp).fillMaxHeight().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Image(
                                    painterResource(R.drawable.lumisu_icon),
                                    null,
                                    Modifier.padding(12.dp).size(32.dp),
                                )
                                WorkspaceDestination.entries.forEach { destination ->
                                    CouiRailTab(
                                        destination = destination,
                                        selected = destination.ordinal == page,
                                        ready = ready,
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = { page = destination.ordinal },
                                    )
                                }
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 22.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (!wide) Image(painterResource(R.drawable.lumisu_icon), null, Modifier.size(28.dp))
                                Spacer(Modifier.width(if (wide) 0.dp else 10.dp))
                                Text(
                                    "LumiSU",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = io.github.suqi8.coui.kmp.theme.COUITheme.colorScheme.labelPrimary,
                                )
                                Spacer(Modifier.weight(1f))
                                RebootListPopup()
                            }
                            Box(
                                Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                androidx.compose.animation.AnimatedContent(
                                    targetState = page,
                                    modifier = Modifier.widthIn(max = 1100.dp).fillMaxSize(),
                                    label = "coui_destination",
                                    transitionSpec = {
                                        androidx.compose.animation.fadeIn(
                                            androidx.compose.animation.core.tween(pageIn, easing = IOSMotion.EaseOut)
                                        ) togetherWith androidx.compose.animation.fadeOut(
                                            androidx.compose.animation.core.tween(pageOut, easing = IOSMotion.EaseIn)
                                        )
                                    },
                                ) { target ->
                                    holder.SaveableStateProvider(target) {
                                        when (WorkspaceDestination.fromIndex(target)) {
                                            WorkspaceDestination.Overview -> HomePager(navigator, clearance)
                                            WorkspaceDestination.Access -> SuperUserPager(navigator, clearance)
                                            WorkspaceDestination.Modules -> ModulePager(clearance)
                                            WorkspaceDestination.Preferences -> SettingPager(navigator, clearance)
                                        }
                                    }
                                }
                            }
                        }
                    }
                if (!wide) {
                    // A floating capsule over a scrolling list needs a separation layer, or the
                    // row underneath is indistinguishable from the bar's own content.
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(CouiBarScrim),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Box(
                            Modifier
                                .matchParentSize()
                                .background(
                                    Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        0.45f to io.github.suqi8.coui.kmp.theme.COUITheme.colorScheme.backgroundWithCard.copy(alpha = 0.94f),
                                        1f to io.github.suqi8.coui.kmp.theme.COUITheme.colorScheme.backgroundWithCard,
                                    ),
                                ),
                        )
                        CouiFloatingBar(
                            selectedIndex = page,
                            items = items,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                            onSelected = { page = it },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Bottom clearance under the COUI capsule: 56 dp of bar, 16 dp of outside padding and 16 dp
 * of gap, so the last row of a list can still scroll clear of it.
 */
/**
 * How much room the floating bar takes out of a page's bottom padding.
 *
 * The bar is 88 dp tall as measured by the home audit (`capsule.top = 772` on a 900 dp page
 * with a 24 dp gesture band and the bar's own 16 dp outside padding), not the 56 dp its
 * documentation suggests, so 88 dp of clearance left the last list row 8 dp above the bar -
 * one R7 failure. 96 dp puts it at the required 16 dp without moving the bar itself.
 */
private val CouiBarClearance = 96.dp

/**
 * Height of the separation layer behind the capsule: the bar itself, its 16 dp of outside
 * padding, and enough gradient above it that the fade starts before the bar's top edge.
 */
private val CouiBarScrim = 120.dp

/**
 * The rail variant, for a wide window where a capsule at the bottom would be far from the
 * thumb. It uses COUI's `ArrowPreference` as the rail row: COUI has no rail component, and a
 * preference row is the closest thing it ships with a start icon, a label and a press layer.
 */
@Composable
private fun CouiRailTab(
    destination: WorkspaceDestination,
    selected: Boolean,
    ready: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val enabled = workspaceTabEnabled(destination, ready)
    io.github.suqi8.coui.kmp.preference.ArrowPreference(
        title = stringResource(destination.label),
        modifier = modifier,
        startAction = {
            ExpressiveIcon(
                CouiTabIcons[destination.ordinal],
                contentDescription = null,
                modifier = Modifier.padding(end = 8.dp).size(20.dp),
            )
        },
        onClick = if (enabled) onClick else null,
        enabled = enabled,
        selected = selected,
    )
}

/** Both shells share navigation state and policy, not the arrangement of controls. */
@Composable
internal fun InterfaceShell(initialPage: Int, studio: Boolean, onPageChanged: (Int) -> Unit) {
    val navigator = LocalNavigator.current
    var page by rememberSaveable { mutableIntStateOf(WorkspaceDestination.fromIndex(initialPage).ordinal) }
    val holder = rememberSaveableStateHolder()
    val motion = LocalClaudMotion.current
    val home = viewModel<HomeViewModel>()
    val readyFlow = remember(home) { home.uiState.map {
        it.isManager && it.isRootAvailable && !it.requiresNewKernel && !it.requiresNewManager
    }.distinctUntilChanged() }
    val ready by readyFlow.collectAsStateWithLifecycle(false)
    val modules = viewModel<ModuleViewModel>()
    val access = viewModel<SuperUserViewModel>()
    val moduleCountFlow = remember(modules) { modules.uiState.map { state ->
        state.updateInfo.count { it.value.downloadUrl.isNotBlank() }.takeIf { it > 0 }
            ?: state.modules.count { it.enabled }
    }.distinctUntilChanged() }
    val accessCountFlow = remember(access) { access.uiState.map { it.groupedApps.count { app -> app.anyAllowSu } }.distinctUntilChanged() }
    val moduleCount by moduleCountFlow.collectAsStateWithLifecycle(0)
    val accessCount by accessCountFlow.collectAsStateWithLifecycle(0)
    val badges = if (LocalEnableNavigationBadge.current && ready) mapOf(1 to accessCount, 2 to moduleCount) else emptyMap()
    LaunchedEffect(page) { onPageChanged(page) }
    NavigationBackHandler(state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = page != 0 && navigator.current() is Route.Main && navigator.backStackSize() == 1,
        onBackCompleted = { page = 0 })
    // The glass skin paints its own background: a flat surface has nothing for a translucent
    // card to sit on, so the three palette accents are blended into one soft wash. The wash is
    // recorded into its own layer and handed to the controls through LocalGlassBackdrop: they
    // sample it, they are not drawn into it.
    val glass = LocalUiSkin.current == UiSkin.Glass
    val palette = MaterialTheme.colorScheme
    val wall = rememberGlassWall()
    val glassContent = rememberGlassWall()
    ExpressiveSurface(color = if (glass) Color.Transparent else palette.background) {
        Box(Modifier.fillMaxSize()) {
            if (glass) Box(
                Modifier.fillMaxSize().glassLayerBackdrop(wall).drawBehind {
                    // Opaque floor first: the wash is translucent, and a screen with no floor
                    // shows whatever is behind the shell.
                    drawRect(palette.background)
                    drawRect(
                        Brush.linearGradient(
                            0f to palette.primary.copy(alpha = .26f),
                            .55f to palette.tertiary.copy(alpha = .16f),
                            1f to palette.secondary.copy(alpha = .24f),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height),
                        )
                    )
                }
            )
            CompositionLocalProvider(LocalGlassBackdrop provides if (glass) wall else null) {
                // The keyboard is part of the layout: without this the IME draws over the
// bottom of every page, and the field that opened it - plus the button next to
// it - ends up underneath. imePadding is zero while the keyboard is closed, so
// nothing moves in the normal case.
                BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.exclude(WindowInsets.ime)).imePadding()) {
                    val wide = maxWidth >= 840.dp
                    Row(Modifier.fillMaxSize()) {
                        if (wide && !glass) Column(Modifier.width(if (studio) 192.dp else 104.dp).fillMaxHeight().padding(12.dp).selectableGroup(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Image(painterResource(R.drawable.lumisu_icon), null, Modifier.padding(12.dp).size(32.dp))
                            WorkspaceDestination.entries.forEach { destination ->
                                ShellTab(destination, destination.ordinal == page, ready, studio, badges[destination.ordinal] ?: 0,
                                    Modifier.fillMaxWidth(), onClick = { page = destination.ordinal })
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (!wide) Image(painterResource(R.drawable.lumisu_icon), null, Modifier.size(28.dp))
                                Spacer(Modifier.width(if (wide) 0.dp else 10.dp))
                                Text(if (studio) "LumiSU / Studio" else "LumiSU", style = MaterialTheme.typography.titleMedium,
                                    fontFamily = if (studio) FontFamily.Monospace else FontFamily.SansSerif, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.weight(1f))
                                RebootListPopup()
                            }
                            if (studio && !wide) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp).selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                WorkspaceDestination.entries.forEach { destination ->
                                    ShellTab(destination, destination.ordinal == page, ready, true, badges[destination.ordinal] ?: 0,
                                        Modifier.widthIn(min = 82.dp), onClick = { page = destination.ordinal })
                                }
                            }
                            if (studio) ExpressiveDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            // The liquid bar floats over the page instead of occupying its own row: it
                            // blurs and refracts whatever sits behind it, so it has to overlap content.
                            // That also means each page needs extra bottom room to scroll clear of it.
                            val liquidBar = !studio && (glass || !wide)
                            val pageBottom = if (liquidBar) LiquidBarClearance else 12.dp
                            val backdrop = rememberLayerBackdrop()
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                                // The recorded layer must hold the page content only. The bar sits outside
                                // it on purpose: `drawBackdrop` samples this layer, and a node cannot sample
                                // a layer it is itself drawn into - that recursion overflows RenderThread's
                                // stack inside RenderNode::prepareTreeImpl and kills the process. Every other
                                // blurred screen in this app keeps the same split (content layer, bar sibling).
                                Box(Modifier.fillMaxSize()
                                    .then(
                                        when {
                                            liquidBar && glass -> Modifier.glassLayerBackdrop(glassContent)
                                            liquidBar -> Modifier.layerBackdrop(backdrop)
                                            else -> Modifier
                                        }
                                    ),
                                    contentAlignment = Alignment.TopCenter) {
                                    AnimatedContent(targetState = page, modifier = Modifier.widthIn(max = 1100.dp).fillMaxSize(),
                                        label = "interface_destination", transitionSpec = {
                                            fadeIn(tween(motion.duration(180))) togetherWith fadeOut(tween(motion.duration(90)))
                                        }) { target ->
                                        holder.SaveableStateProvider(target) {
                                            when (WorkspaceDestination.fromIndex(target)) {
                                                WorkspaceDestination.Overview -> HomePager(navigator, pageBottom)
                                                WorkspaceDestination.Access -> SuperUserPager(navigator, pageBottom)
                                                WorkspaceDestination.Modules -> ModulePager(pageBottom)
                                                WorkspaceDestination.Preferences -> SettingPager(navigator, pageBottom)
                                            }
                                        }
                                    }
                                }
                                if (liquidBar) {
                                    val barModifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
                                    if (glass) WorkspaceGlassBar(
                                        selectedIndex = page,
                                        ready = ready,
                                        badges = badges,
                                        tabWidth = LiquidBarTabWidth,
                                        backdrop = glassContent,
                                        modifier = barModifier,
                                        onSelected = { page = it },
                                    ) else WorkspaceLiquidBar(
                                        selectedIndex = page,
                                        ready = ready,
                                        badges = badges,
                                        tabWidth = LiquidBarTabWidth,
                                        backdrop = backdrop,
                                        modifier = barModifier,
                                        onSelected = { page = it },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShellTab(destination: WorkspaceDestination, selected: Boolean, ready: Boolean, studio: Boolean, badge: Int,
                     modifier: Modifier, onClick: () -> Unit) {
    val enabled = workspaceTabEnabled(destination, ready)
    val colors = MaterialTheme.colorScheme
    val icons = WorkspaceTabIcons
    ExpressiveSurface(modifier = modifier.selectable(selected, enabled = enabled, role = Role.Tab, onClick = onClick),
        color = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
        shape = RoundedCornerShape(if (studio) 10.dp else 22.dp)) {
        Column(Modifier.heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BadgedBox(badge = { if (badge > 0) Badge { Text(if (badge > 99) "99+" else badge.toString()) } }) {
                if (studio) Text(destination.indexLabel, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
                    color = colors.primary.copy(alpha = if (enabled) 1f else .45f))
                else ExpressiveIcon(icons[destination.ordinal], null, Modifier.size(21.dp), tint = (if (selected) colors.primary else colors.onSurfaceVariant).copy(alpha = if (enabled) 1f else .45f))
            }
            Text(stringResource(destination.label), style = MaterialTheme.typography.labelMedium,
                color = (if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant).copy(alpha = if (enabled) 1f else .45f))
        }
    }
}