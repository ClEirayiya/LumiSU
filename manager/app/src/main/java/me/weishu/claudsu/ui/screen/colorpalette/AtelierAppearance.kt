package me.weishu.claudsu.ui.screen.colorpalette

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuOpen
import androidx.compose.material.icons.rounded.DesignServices
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material.icons.rounded.Swipe
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.material.ExpressiveSlider
import me.weishu.claudsu.ui.component.AtelierControls
import me.weishu.claudsu.ui.component.AtelierSection
import me.weishu.claudsu.ui.component.material.PageTopBar
import me.weishu.claudsu.ui.component.material.ExpressiveScaffold
import me.weishu.claudsu.ui.component.material.SegmentedColumn
import me.weishu.claudsu.ui.component.material.SegmentedDropdownItem
import me.weishu.claudsu.ui.component.material.SegmentedSwitchItem
import me.weishu.claudsu.ui.component.material.TonalCard
import me.weishu.claudsu.ui.component.material.rememberPageScrollBehavior
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.keyColorOptions
import kotlin.math.roundToInt

/** One appearance workspace, not separate inconsistent settings for each renderer. */
@Composable
fun AtelierAppearance(state: ColorPaletteUiState, actions: ColorPaletteScreenActions) {
    val settings = state.uiState
    val scrollBehavior = rememberPageScrollBehavior()
    ExpressiveScaffold(
        topBar = {
            PageTopBar(
                title = stringResource(R.string.settings_theme),
                onBack = actions.onBack,
                scrollBehavior = scrollBehavior,
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
        },
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
    ) { insets ->
        LazyColumn(
            modifier = Modifier
                .padding(insets)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "identity") { AtelierControls() }
            item(key = "mode") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val modes = listOf(
                        ColorMode.SYSTEM to R.string.settings_theme_mode_system,
                        ColorMode.LIGHT to R.string.settings_theme_mode_light,
                        ColorMode.DARK to R.string.settings_theme_mode_dark,
                        ColorMode.DARK_AMOLED to R.string.atelier_amoled,
                    )
                    modes.forEach { (mode, label) -> item(key = mode.value) {
                        val current = state.currentColorMode
                        val selected = if (mode == ColorMode.DARK_AMOLED) current == mode else current.toNonMonetMode() == mode.value && current != ColorMode.DARK_AMOLED
                        FilterChip(selected = selected, onClick = { actions.onSetColorMode(mode) }, label = { Text(stringResource(label)) })
                    } }
                }
            }
            item(key = "accent_label") { AtelierSection(stringResource(R.string.atelier_custom_controls)) }
            item(key = "accent") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item(key = "wallpaper") {
                        FilterChip(selected = settings.keyColor == 0, onClick = { actions.onSetKeyColor(0) }, label = { Text(stringResource(R.string.atelier_wallpaper)) })
                    }
                    keyColorOptions.forEachIndexed { index, color -> item(key = color) {
                        FilterChip(
                            selected = settings.keyColor == color,
                            onClick = { actions.onSetKeyColor(color) },
                            label = { Text("${index + 1}") },
                            leadingIcon = { Box(Modifier.size(14.dp).background(Color(color), CircleShape)) },
                        )
                    } }
                }
            }
            item(key = "color_options") {
                SegmentedColumn(content = listOf(
                    {
                        val styles = PaletteStyle.entries
                        SegmentedDropdownItem(icon = Icons.Rounded.Style, title = stringResource(R.string.settings_color_style),
                            items = styles.map { it.name }, selectedIndex = styles.indexOf(state.currentPaletteStyle),
                            onItemSelected = { actions.onSetColorStyle(styles[it].name) })
                    },
                    {
                        val specs = ColorSpec.SpecVersion.entries
                        SegmentedDropdownItem(icon = Icons.Rounded.DesignServices, title = stringResource(R.string.settings_color_spec),
                            items = specs.map { it.name }, selectedIndex = specs.indexOf(state.currentColorSpec),
                            onItemSelected = { actions.onSetColorSpec(specs[it].name) })
                    },
                ))
            }
            item(key = "layout_heading") { AtelierSection(stringResource(R.string.atelier_layout)) }
            item(key = "navigation_position") {
                TonalCard {
                    Column(Modifier.fillMaxWidth().padding(20.dp)) {
                        NavigationPositionPreference(settings.navigationPosition, actions.onSetNavigationPosition)
                    }
                }
            }
            item(key = "layout") {
                me.weishu.claudsu.ui.workspace.WorkspaceNotice(stringResource(R.string.ws_layout_notice))
            }
            item(key = "scale") {
                AtelierSlider(stringResource(R.string.settings_page_scale), settings.pageScale, 0.8f..1.1f,
                    format = { "${(it * 100).roundToInt()}%" }, onCommit = actions.onSetPageScale)
            }
            item(key = "description") {
                AtelierSlider(stringResource(R.string.settings_module_description_max_lines), settings.moduleDescriptionMaxLines.toFloat(), 0f..10f,
                    format = { if (it.roundToInt() == 0) "∞" else it.roundToInt().toString() }, onCommit = { actions.onSetModuleDescriptionMaxLines(it.roundToInt()) })
            }
            item(key = "gesture_heading") { AtelierSection(stringResource(R.string.atelier_gestures)) }
            item(key = "gestures") {
                SegmentedColumn(content = buildList {
                    if (Build.VERSION.SDK_INT >= 34) add {
                        SegmentedSwitchItem(icon = Icons.AutoMirrored.Rounded.MenuOpen, title = stringResource(R.string.settings_enable_predictive_back),
                            checked = settings.enablePredictiveBack, onCheckedChange = actions.onSetEnablePredictiveBack)
                    }
                    add { SegmentedSwitchItem(icon = Icons.Rounded.Swipe, title = stringResource(R.string.settings_enable_swipe_dismiss),
                        checked = settings.enableSwipeDismiss, onCheckedChange = actions.onSetEnableSwipeDismiss) }

                })
            }
            item { Spacer(Modifier.height(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) }
        }
    }
}

@Composable
private fun AtelierSlider(title: String, value: Float, range: ClosedFloatingPointRange<Float>, format: (Float) -> String, onCommit: (Float) -> Unit) {
    var current by remember { mutableFloatStateOf(value.coerceIn(range)) }
    LaunchedEffect(value) { current = value.coerceIn(range) }
    TonalCard {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(format(current), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            ExpressiveSlider(value = current, onValueChange = { current = it }, valueRange = range, onValueChangeFinished = { onCommit(current) })
        }
    }
}