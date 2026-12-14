package me.weishu.claudsu.ui.workspace

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.material.TopBarBackButton
import me.weishu.claudsu.ui.component.material.ExpressiveSlider
import me.weishu.claudsu.ui.screen.colorpalette.ColorPaletteScreenActions
import me.weishu.claudsu.ui.screen.colorpalette.ColorPaletteUiState
import me.weishu.claudsu.ui.screen.colorpalette.NavigationPositionPreference
import me.weishu.claudsu.ui.theme.*
import me.weishu.claudsu.ui.component.material.ExpressiveSurface
import me.weishu.claudsu.ui.component.material.ExpressiveDivider
import me.weishu.claudsu.ui.component.material.ExpressiveRadioButton

/** Appearance is part of Workspace, not a legacy renderer or bottom-bar selector. */
@Composable
fun WorkspaceAppearance(state: ColorPaletteUiState, actions: ColorPaletteScreenActions) {
    // The preference store is read through the composition's context, not the application
    // singleton: a preview / Paparazzi / Robolectric host has no `csuApp`, and the direct read
    // here threw `UninitializedPropertyAccessException` before the page drew anything.
    val context = LocalContext.current
    remember(context) { DesignPreferences.bind(context) }
    val prefs = remember(context) { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == DesignPreferences.PALETTE || key == DesignPreferences.MOTION || key == DesignPreferences.INTERFACE) revision++
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val interfaceStyle = remember(revision) { DesignPreferences.interfaceStyle }
    val palette = remember(revision) { DesignPreferences.palette }
    val motion = remember(revision) { DesignPreferences.motion }
    val dark = isInDarkTheme()
    val settings = state.uiState
    // Read once in the composable scope: `LazyListScope` is not a @Composable context, so
// `LocalUiSkin.current` cannot be read inside the `LazyColumn` builder.
    val flClashTheme = LocalUiSkin.current == UiSkin.FlClash
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.settings_theme)) },
            navigationIcon = { TopBarBackButton(actions.onBack) },
            modifier = Modifier.then(probe("appearance.topbar")),
        )
    }) { insets ->
        LazyColumn(
            Modifier.fillMaxSize().padding(insets).then(probe("appearance.page")),
            contentPadding = PaddingValues(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "title") {
                Box(Modifier.then(probe("appearance.title"))) {
                    WorkspaceTitle(stringResource(R.string.ws_visual_identity), stringResource(R.string.atelier_summary), "STYLE / LAYOUT")
                }
            }
            item(key = "interface") {
                Row(Modifier.then(probe("appearance.interface")), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    InterfacePreview(InterfaceStyle.Workspace, interfaceStyle == InterfaceStyle.Workspace, Modifier.weight(1f)) {
                        DesignPreferences.interfaceStyle = InterfaceStyle.Workspace
                    }
                    InterfacePreview(InterfaceStyle.Studio, interfaceStyle == InterfaceStyle.Studio, Modifier.weight(1f)) {
                        DesignPreferences.interfaceStyle = InterfaceStyle.Studio
                    }
                }
                Text(stringResource(R.string.prism_layout_only), Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item(key = "palettes") {
                LazyRow(Modifier.then(probe("appearance.palettes")), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AtelierPalette.entries.forEach { entry -> item(key = entry.id) {
                        val label = when (entry) {
                            AtelierPalette.Terracotta -> R.string.atelier_terracotta
                            AtelierPalette.Moss -> R.string.atelier_moss
                            AtelierPalette.Indigo -> R.string.atelier_indigo
                            AtelierPalette.Plum -> R.string.atelier_plum
                            AtelierPalette.Paper -> R.string.theme_paper
                            AtelierPalette.Dune -> R.string.theme_dune
                            AtelierPalette.Forest -> R.string.theme_forest
                            AtelierPalette.Ocean -> R.string.theme_ocean
                            AtelierPalette.Graphite -> R.string.theme_graphite
                            AtelierPalette.Mauve -> R.string.theme_mauve
                            AtelierPalette.Custom -> R.string.atelier_custom
                        }
                        val preview = atelierScheme(entry, dark)
                        ExpressiveSurface(onClick = { DesignPreferences.palette = entry }, shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                            color = preview.background, border = androidx.compose.foundation.BorderStroke(if (palette == entry) 2.dp else 1.dp,
                                if (palette == entry) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.width(132.dp)) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Box(Modifier.size(17.dp).background(preview.primary, CircleShape))
                                    Box(Modifier.size(17.dp).background(preview.secondary, CircleShape))
                                    Box(Modifier.size(17.dp).background(preview.tertiary, CircleShape))
                                }
                                Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = preview.onBackground)
                                Box(Modifier.fillMaxWidth().height(16.dp).background(preview.surfaceContainerHigh, CircleShape))
                            }
                        }
                    } }
                }
            }
            item(key = "color_mode") {
                WorkspacePanel(Modifier.then(probe("appearance.color_mode"))) {
                    val modes = listOf(ColorMode.SYSTEM, ColorMode.LIGHT, ColorMode.DARK, ColorMode.DARK_AMOLED)
                    val labels = listOf(stringResource(R.string.settings_theme_mode_system), stringResource(R.string.settings_theme_mode_light), stringResource(R.string.settings_theme_mode_dark), stringResource(R.string.atelier_amoled))
                    val normalized = when (state.currentColorMode) { ColorMode.MONET_SYSTEM -> ColorMode.SYSTEM; ColorMode.MONET_LIGHT -> ColorMode.LIGHT; ColorMode.MONET_DARK -> ColorMode.DARK; else -> state.currentColorMode }
                    WorkspaceChoice(stringResource(R.string.ws_display_mode), "", labels, modes.indexOf(normalized).coerceAtLeast(0), onSelect = { actions.onSetColorMode(modes[it]) })
                }
            }
            item(key = "motion_label") { WorkspaceLabel(stringResource(R.string.atelier_motion)) }
            item(key = "motion") {
                WorkspacePanel(Modifier.then(probe("appearance.motion"))) {
                    val entries = MotionPreset.entries
                    WorkspaceChoice(stringResource(R.string.atelier_motion), stringResource(R.string.atelier_motion_summary),
                        listOf(stringResource(R.string.atelier_motion_organic), stringResource(R.string.atelier_motion_calm), stringResource(R.string.atelier_motion_reduced), stringResource(R.string.atelier_motion_off)),
                        entries.indexOf(motion), onSelect = { DesignPreferences.motion = entries[it] })
                }
            }
            item(key = "accent_label") { WorkspaceLabel(stringResource(R.string.atelier_custom_controls)) }
            item(key = "colors") {
                LazyRow(Modifier.then(probe("appearance.colors")), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { FilterChip(settings.keyColor == 0 && palette == AtelierPalette.Custom, onClick = { actions.onSetKeyColor(0) }, label = { Text(stringResource(R.string.atelier_wallpaper)) }) }
                    keyColorOptions.forEachIndexed { index, color -> item(key = color) {
                        FilterChip(settings.keyColor == color && palette == AtelierPalette.Custom, onClick = { actions.onSetKeyColor(color) }, label = { Text("${index + 1}") },
                            leadingIcon = { Box(Modifier.size(14.dp).background(Color(color), CircleShape)) })
                    } }
                }
            }
            // The FlClash theme generates its palette from a seed of its own, so it needs its
            // own row: the eight system colours FlClash ships. Shown only while that theme is
            // running, because in the other two these swatches would change nothing.
            if (flClashTheme) {
                item(key = "flclash_seed_label") {
                    WorkspaceLabel(stringResource(R.string.flclash_seed), stringResource(R.string.flclash_seed_summary))
                }
                item(key = "flclash_seed") {
                    val currentSeed = settings.flClashSeed.takeIf { it != 0 }
                        ?: FlClashColors.DefaultPrimary.toArgb()
                    LazyRow(Modifier.then(probe("appearance.flclash_seed")), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FlClashColors.PrimarySwatches.forEachIndexed { index, swatch ->
                            item(key = "flclash_swatch_$index") {
                                val label = stringResource(
                                    when (index) {
                                        0 -> R.string.flclash_blue
                                        1 -> R.string.flclash_purple
                                        2 -> R.string.flclash_pink
                                        3 -> R.string.flclash_red
                                        4 -> R.string.flclash_orange
                                        5 -> R.string.flclash_yellow
                                        6 -> R.string.flclash_green
                                        else -> R.string.flclash_grey
                                    }
                                )
                                val selected = currentSeed == swatch.toArgb()
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { actions.onSetFlClashSeed(swatch.toArgb()) }
                                        .padding(6.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(swatch)
                                            .then(
                                                if (selected) {
                                                    Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                                } else {
                                                    Modifier
                                                }
                                            )
                                    )
                                    Text(
                                        label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item(key = "color_generation") {
                WorkspacePanel(Modifier.then(probe("appearance.color_generation"))) {
                    val styles = com.materialkolor.PaletteStyle.entries
                    val specs = com.materialkolor.dynamiccolor.ColorSpec.SpecVersion.entries
                    WorkspaceChoice(stringResource(R.string.settings_color_style), "", styles.map { it.name }, styles.indexOf(state.currentPaletteStyle), onSelect = { actions.onSetColorStyle(styles[it].name) })
                    WorkspaceChoice(stringResource(R.string.settings_color_spec), "", specs.map { it.name }, specs.indexOf(state.currentColorSpec), onSelect = { actions.onSetColorSpec(specs[it].name) })
                }
            }
            item(key = "layout_label") { WorkspaceLabel(stringResource(R.string.atelier_layout)) }
            item(key = "navigation_position") {
                WorkspacePanel(Modifier.then(probe("appearance.navigation_position"))) {
                    NavigationPositionPreference(settings.navigationPosition, actions.onSetNavigationPosition)
                }
            }
            item(key = "scale") {
                WorkspacePanel(Modifier.then(probe("appearance.scale"))) {
                    WorkspaceRange(stringResource(R.string.settings_page_scale), settings.pageScale, .8f..1.1f, { "${(it * 100).toInt()}%" }, actions.onSetPageScale)
                    ExpressiveDivider()
                    WorkspaceRange(stringResource(R.string.settings_module_description_max_lines), settings.moduleDescriptionMaxLines.toFloat(), 0f..10f,
                        { if (it.toInt() == 0) "∞" else it.toInt().toString() }, { actions.onSetModuleDescriptionMaxLines(it.toInt()) })
                    ExpressiveDivider()
                    WorkspaceToggle(stringResource(R.string.settings_navigation_badge), stringResource(R.string.settings_navigation_badge_summary), settings.enableNavigationBadge, onChange = actions.onSetEnableNavigationBadge)
                }
            }
            item(key = "layout_notice") {
                Box(Modifier.then(probe("appearance.layout_notice"))) {
                    WorkspaceNotice(stringResource(R.string.ws_layout_notice))
                }
            }
            item(key = "gesture") {
                WorkspacePanel(Modifier.then(probe("appearance.gesture"))) {
                    if (Build.VERSION.SDK_INT >= 34) WorkspaceToggle(stringResource(R.string.settings_enable_predictive_back), stringResource(R.string.settings_enable_predictive_back_summary), settings.enablePredictiveBack, onChange = actions.onSetEnablePredictiveBack)
                    WorkspaceToggle(stringResource(R.string.settings_enable_swipe_dismiss), stringResource(R.string.settings_enable_swipe_dismiss_summary), settings.enableSwipeDismiss, onChange = actions.onSetEnableSwipeDismiss)
                }
            }
        }
    }
}

@Composable
private fun WorkspaceRange(title: String, value: Float, range: ClosedFloatingPointRange<Float>, format: (Float) -> String, onCommit: (Float) -> Unit) {
    val slider = rememberSliderState(value = value.coerceIn(range), trackRange = range)
    LaunchedEffect(value) { if (slider.value != value) slider.value = value.coerceIn(range) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(format(slider.value), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        ExpressiveSlider(state = slider, onValueChangeFinished = { onCommit(slider.value) })
    }
}
@Composable
private fun InterfacePreview(style: InterfaceStyle, selected: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    ExpressiveSurface(onClick = onSelect, modifier = modifier, shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
        color = colors.surfaceContainerLow, border = androidx.compose.foundation.BorderStroke(if (selected) 2.dp else 1.dp,
            if (selected) colors.primary else colors.outlineVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                ExpressiveRadioButton(selected = selected, onClick = null, modifier = Modifier.size(24.dp))
                Text(style.name, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.titleSmall)
            }
            Column(Modifier.fillMaxWidth().height(150.dp).background(colors.background,
                androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.width(54.dp).height(5.dp).background(colors.onSurfaceVariant, CircleShape))
                if (style == InterfaceStyle.Studio) PreviewNavigation()
                Box(Modifier.fillMaxWidth(.65f).height(10.dp).background(colors.onSurface.copy(alpha = .65f), CircleShape))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(2) { Box(Modifier.weight(1f).height(36.dp).background(colors.primaryContainer,
                        androidx.compose.foundation.shape.RoundedCornerShape(if (style == InterfaceStyle.Studio) 5.dp else 10.dp))) }
                }
                Box(Modifier.fillMaxWidth().weight(1f).background(colors.surfaceContainerHigh,
                    androidx.compose.foundation.shape.RoundedCornerShape(8.dp)))
                if (style == InterfaceStyle.Workspace) PreviewNavigation()
            }
        }
    }
}
@Composable
private fun PreviewNavigation() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(4) { Box(Modifier.weight(1f).height(12.dp).background(
            if (it == 0) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            androidx.compose.foundation.shape.RoundedCornerShape(4.dp))) }
    }
}