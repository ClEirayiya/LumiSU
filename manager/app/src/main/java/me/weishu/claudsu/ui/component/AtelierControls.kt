package me.weishu.claudsu.ui.component

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.theme.AtelierPalette
import me.weishu.claudsu.ui.theme.DesignPreferences
import me.weishu.claudsu.ui.theme.MotionPreset
import me.weishu.claudsu.ui.theme.atelierScheme
import me.weishu.claudsu.ui.theme.isInDarkTheme

/** Shares the application preferences but never changes kernel feature state. */
@Composable
fun AtelierControls(modifier: Modifier = Modifier) {
    // Read the store through the composition's own context instead of the application singleton:
    // previews, Paparazzi and Robolectric have no `csuApp`, and the previous direct read made
    // every caller of this control (palette, appearance) throw before drawing a pixel.
    val context = LocalContext.current
    remember(context) { DesignPreferences.bind(context) }
    val prefs = remember(context) { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == DesignPreferences.PALETTE || key == DesignPreferences.MOTION) revision++
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val palette = remember(revision) { DesignPreferences.palette }
    val motion = remember(revision) { DesignPreferences.motion }
    val dark = isInDarkTheme()
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.atelier_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.atelier_summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.tertiary).forEach {
                        Box(Modifier.size(18.dp).background(it, CircleShape))
                    }
                }
                Text("LumiSU", style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.atelier_preview), style = MaterialTheme.typography.bodyMedium)
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AtelierPalette.entries.forEach { entry ->
                item(key = entry.id) {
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
                    FilterChip(
                        selected = palette == entry,
                        onClick = { DesignPreferences.palette = entry },
                        label = { Text(stringResource(label)) },
                        leadingIcon = { Box(Modifier.size(12.dp).background(atelierScheme(entry, dark).primary, CircleShape)) },
                    )
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(stringResource(R.string.atelier_motion), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.atelier_motion_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MotionPreset.entries.forEach { entry ->
                item(key = entry.id) {
                    val label = when (entry) {
                        MotionPreset.Organic -> R.string.atelier_motion_organic
                        MotionPreset.Calm -> R.string.atelier_motion_calm
                        MotionPreset.Reduced -> R.string.atelier_motion_reduced
                        MotionPreset.Off -> R.string.atelier_motion_off
                    }
                    FilterChip(selected = motion == entry, onClick = { DesignPreferences.motion = entry }, label = { Text(stringResource(label)) })
                }
            }
        }
    }
}

@Composable
fun AtelierSection(title: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(3.dp, 18.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
