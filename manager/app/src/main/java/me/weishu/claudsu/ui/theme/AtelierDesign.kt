package me.weishu.claudsu.ui.theme

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.ColorScheme
import me.weishu.claudsu.csuApp

/** Stable persisted identifiers; labels are resources, never enum ordinals. */
enum class AtelierPalette(val id: String, val light: Long, val dark: Long) {
    Terracotta("terracotta", 0xFF995036, 0xFFEDB69D),
    Moss("moss", 0xFF41634F, 0xFFB2D4BA),
    Indigo("indigo", 0xFF505D95, 0xFFBAC5F4),
    Plum("plum", 0xFF80536D, 0xFFE4B9D0),
    Paper("paper", 0xFF505653, 0xFFD0D7D1),
    Dune("dune", 0xFF805B27, 0xFFE7C58B),
    Forest("forest", 0xFF315F4B, 0xFFA5D7BE),
    Ocean("ocean", 0xFF315F85, 0xFFA8CDEB),
    Graphite("graphite", 0xFF4E5663, 0xFFC4CBD7),
    Mauve("mauve", 0xFF765070, 0xFFE0BAD9),
    Custom("custom", 0xFF995036, 0xFFEDB69D);

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: Terracotta
    }
}

enum class MotionPreset(val id: String) {
    Organic("organic"), Calm("calm"), Reduced("reduced"), Off("off");
    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: Organic
    }
}

object DesignPreferences {
    const val PALETTE = "atelier_palette"
    const val MOTION = "atelier_motion"
    const val INTERFACE = "interface_style"

    /**
     * Context the preference store reads through.
     *
     * The app installs the real one at startup, so production never calls [bind]. A host without
     * the application singleton — a `@Preview`, a Paparazzi snapshot, a Robolectric test — used to
     * fail hard here with `UninitializedPropertyAccessException: lateinit property csuApp has not
     * been initialized`, which made the palette and appearance screens impossible to render
     * offline. Binding that host's own context keeps the accessor total without changing where the
     * app reads its preferences from.
     */
    private var host: Context? = null

    fun bind(context: Context) {
        host = context.applicationContext ?: context
    }

    private val prefs get() = (host ?: csuApp).getSharedPreferences("settings", Context.MODE_PRIVATE)
    var palette: AtelierPalette
        get() = AtelierPalette.fromId(prefs.getString(PALETTE, null))
        set(value) { prefs.edit().putString(PALETTE, value.id).apply() }
    var interfaceStyle: InterfaceStyle
        get() = InterfaceStyle.fromId(prefs.getString(INTERFACE, null))
        set(value) { prefs.edit().putString(INTERFACE, value.id).apply() }
    var motion: MotionPreset
        get() = MotionPreset.fromId(prefs.getString(MOTION, null))
        set(value) { prefs.edit().putString(MOTION, value.id).apply() }
}

/** Keep text contrast independent from the decorative accent. */
fun contrastingInk(background: Color): Color =
    if (background.luminance() > 0.179f) Color(0xFF151715) else Color(0xFFFFFEFA)

fun atelierScheme(palette: AtelierPalette, dark: Boolean): ColorScheme {
    val original = ClaudPalette.scheme(dark)
    val lightGround = when (palette) {
        AtelierPalette.Paper -> 0xFFF8F8F4
        AtelierPalette.Dune -> 0xFFF8F0E0
        AtelierPalette.Forest -> 0xFFEEF5EE
        AtelierPalette.Ocean -> 0xFFEFF5FA
        AtelierPalette.Graphite -> 0xFFF2F3F5
        AtelierPalette.Mauve -> 0xFFF8EFF5
        else -> 0xFFFAF9F5
    }
    val darkGround = when (palette) {
        AtelierPalette.Paper -> 0xFF232623
        AtelierPalette.Dune -> 0xFF2A251E
        AtelierPalette.Forest -> 0xFF1D2922
        AtelierPalette.Ocean -> 0xFF1D2630
        AtelierPalette.Graphite -> 0xFF202227
        AtelierPalette.Mauve -> 0xFF2B222B
        else -> 0xFF262624
    }
    val ground = Color(if (dark) darkGround else lightGround)
    val ink = Color(if (dark) 0xFFF1EFE9 else 0xFF222724)
    val panel = lerp(ground, Color.White, if (dark) .045f else .46f)
    val base = original.copy(background = ground, surface = ground, onBackground = ink, onSurface = ink,
        surfaceContainerLowest = if (dark) lerp(ground, Color.Black, .13f) else Color.White,
        surfaceContainerLow = panel, surfaceContainer = panel,
        surfaceContainerHigh = lerp(ground, if (dark) Color.White else Color.Black, .075f),
        surfaceContainerHighest = lerp(ground, if (dark) Color.White else Color.Black, .11f),
        surfaceBright = if (dark) lerp(ground, Color.White, .10f) else Color.White,
        surfaceDim = lerp(ground, Color.Black, if (dark) .12f else .055f),
        surfaceVariant = lerp(ground, if (dark) Color.White else Color.Black, .08f),
        outlineVariant = lerp(ground, ink, if (dark) .20f else .16f))
    val accent = Color(if (dark) palette.dark else palette.light)
    val accentContainer = lerp(base.surfaceContainerLow, accent, if (dark) 0.20f else 0.13f)
    return base.copy(
        primary = accent,
        onPrimary = contrastingInk(accent),
        primaryContainer = accentContainer,
        onPrimaryContainer = base.onSurface,
        inversePrimary = Color(if (dark) palette.light else palette.dark),
        surfaceTint = accent,
        secondaryContainer = lerp(base.surfaceContainerLow, accent, 0.055f),
        onSecondaryContainer = base.onSurface,
        tertiaryContainer = if (dark) Color(0xFF2D4937) else Color(0xFFE1EDDF),
        onTertiaryContainer = if (dark) Color(0xFFC2E7C8) else Color(0xFF233D2D),
        primaryFixed = Color(palette.dark),
        primaryFixedDim = lerp(Color(palette.dark), Color.Black, 0.08f),
        onPrimaryFixed = Color(0xFF20211F),
        onPrimaryFixedVariant = Color(0xFF33352F),
    )
}

@Composable
fun rememberAtelierColorScheme(settings: AppSettings, dark: Boolean): ColorScheme {
    val custom = settings.atelierPalette == AtelierPalette.Custom
    // The existing wallpaper/custom-color controls remain functional in Custom mode.
    val generated = if (custom) rememberLumiSUColorScheme(
        seedColor = if (settings.keyColor == 0) Color.Unspecified else Color(settings.keyColor),
        isDark = dark,
        isAmoled = settings.colorMode.isAmoled,
        paletteStyle = settings.paletteStyle,
        colorSpec = settings.colorSpec,
    ) else null
    return remember(settings, dark, generated) {
        (generated ?: atelierScheme(settings.atelierPalette, dark))
            .amoledBackground(settings.colorMode.isAmoled)
    }
}
