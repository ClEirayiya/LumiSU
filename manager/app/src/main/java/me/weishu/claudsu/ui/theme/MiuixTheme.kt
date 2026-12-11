package me.weishu.claudsu.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowInsetsControllerCompat
import me.weishu.claudsu.ui.webui.MonetColorsProvider
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * The miuix renderer, painted from the live Material palette.
 *
 * ## What was wrong before
 *
 * `MiuixLumiSUTheme` existed but **nothing ever called it** - `LumiSUTheme` only wrapped
 * [MaterialLumiSUTheme]. So every Miuix screen ran inside `MiuixTheme`'s default
 * composition local, which is a `Colors` instance of *all zeros* (miuix's
 * `LocalColors` default is built from `Color(0)` fifty-three times). That produced the
 * reported symptom exactly: in dark mode miuix surfaces, dividers and card backgrounds came
 * out transparent-black and let the (correct) Material background show through, while text
 * that happened to use `onSurface` fell back to black on black. Several screens "worked" in
 * light mode only because white-on-transparent happens to look like a light surface.
 *
 * There was a second, quieter defect in the same function: it copied **fifteen** roles onto
 * `lightColorScheme()` / `darkColorScheme()`. The other thirty-eight roles - including
 * `onBackgroundVariant`, `surfaceContainerHighest`, `onSurfaceContainerHighest`,
 * `dividerLine`, `disabledOnSurface`, `disabledOnSecondaryVariant`, `sliderBackground` and
 * every `error` container tone - kept miuix's stock values, which are tuned for *miuix's*
 * default palette, not for an arbitrary Atelier/Monet seed. In dark mode those stock values
 * are mid-greys designed to sit on miuix's near-black background; on an OLED black surface
 * they read as washed out, and on a tinted Atelier background they read as the wrong hue.
 *
 * ## What this does instead
 *
 * Every role miuix can paint is derived from the Material scheme - there is no role left on
 * its stock value - and the "state" roles (disabled, slider, dimming) are computed from the
 * live palette rather than copied, so they follow a seed change and stay correct in either
 * mode. The mappings are listed per role below, because a one-line `copy()` hides exactly
 * the kind of mistake that caused this.
 */
@Composable
fun MiuixLumiSUTheme(
    appSettings: AppSettings,
    colorScheme: ColorScheme? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val dark = appSettings.colorMode.isDark ||
        (appSettings.colorMode.isSystem && isSystemInDarkTheme())

    // The caller resolves the scheme so this function cannot disagree with Material about
    // which palette is running; when it is absent (an older call site) the Atelier scheme is
    // rebuilt here, which still beats miuix's all-zero default by a wide margin.
    val palette = (colorScheme ?: rememberAtelierColorScheme(appSettings, dark)).animateAsState()
    val colors = remember(palette, dark) { palette.toMiuixColors(dark) }

    LaunchedEffect(dark) {
        val window = (context as? Activity)?.window ?: return@LaunchedEffect
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    MiuixTheme(colors = colors) {
        MonetColorsProvider.UpdateCss()
        CompositionLocalProvider(LocalContentColor provides colors.onBackground) { content() }
    }
}

/**
 * Maps a Material [ColorScheme] onto every role miuix can paint.
 *
 * `lightColorScheme()` / `darkColorScheme()` are used as the *base* only because they carry
 * miuix's own fonts-independent defaults for the handful of roles Material has no equivalent
 * for; every colour that appears on screen is overwritten below.
 */
fun ColorScheme.toMiuixColors(dark: Boolean): Colors {
    val base = if (dark) darkColorScheme() else lightColorScheme()

    // Text/graphic roles. `onBackgroundVariant` is miuix's "secondary label" and is used far
    // more than any other role in the preference rows, so getting it right matters most.
    val onSurface = this.onSurface
    val onSurfaceVariant = this.onSurfaceVariant

    // Disabled tones: miuix dims by roughly 62% for text and 38% for containers. Deriving
    // them from the live surface instead of a stock grey keeps them readable on a tinted
    // Atelier ground and invisible-on-black only when they should be.
    val disabledOn = lerp(onSurface, background, 0.62f)
    val disabledContainer = lerp(surfaceContainerHigh, background, 0.30f)

    return base.copy(
        // ---- Primary ----------------------------------------------------------------
        primary = primary,
        onPrimary = onPrimary,
        primaryVariant = primaryContainer,
        onPrimaryVariant = onPrimaryContainer,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        disabledPrimary = lerp(primary, background, 0.55f),
        disabledOnPrimary = lerp(onPrimary, background, 0.45f),
        disabledPrimaryButton = lerp(primary, background, 0.72f),
        disabledOnPrimaryButton = lerp(onPrimary, background, 0.55f),
        disabledPrimarySlider = lerp(primary, background, 0.40f),

        // ---- Secondary --------------------------------------------------------------
        secondary = secondaryContainer,
        onSecondary = onSecondaryContainer,
        secondaryVariant = surfaceContainerHigh,
        onSecondaryVariant = onSurface,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        secondaryContainerVariant = surfaceContainerHigh,
        onSecondaryContainerVariant = onSurfaceVariant,
        disabledSecondary = lerp(secondaryContainer, background, 0.55f),
        disabledOnSecondary = lerp(onSecondaryContainer, background, 0.60f),
        disabledSecondaryVariant = disabledContainer,
        disabledOnSecondaryVariant = lerp(onSurface, background, 0.66f),

        // ---- Tertiary ---------------------------------------------------------------
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        tertiaryContainerVariant = lerp(tertiaryContainer, background, 0.45f),

        // ---- Background and surface -------------------------------------------------
        background = background,
        onBackground = onSurface,
        onBackgroundVariant = onSurfaceVariant,
        surface = background,
        onSurface = onSurface,
        // miuix reads `surfaceVariant` and `onSurfaceSecondary` for input fields and the
        // summary line of a preference row.
        surfaceVariant = surfaceVariant,
        onSurfaceSecondary = onSurfaceVariant,
        onSurfaceVariantSummary = onSurfaceVariant,
        onSurfaceVariantActions = primary,
        disabledOnSurface = disabledOn,

        // ---- Containers -------------------------------------------------------------
        surfaceContainer = surfaceContainerLow,
        onSurfaceContainer = onSurface,
        onSurfaceContainerVariant = onSurfaceVariant,
        surfaceContainerHigh = surfaceContainerHigh,
        onSurfaceContainerHigh = onSurface,
        surfaceContainerHighest = surfaceContainerHighest,
        onSurfaceContainerHighest = onSurface,

        // ---- Lines ------------------------------------------------------------------
        outline = outline,
        dividerLine = outlineVariant,

        // ---- Error ------------------------------------------------------------------
        error = error,
        onError = onError,
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer,

        // ---- Overlays and sliders ---------------------------------------------------
        // The scrim is Material's `scrim` at the opacity miuix expects (38%), not its stock
        // value, so a dialog dims the page by the same amount in every theme.
        windowDimming = scrim.copy(alpha = 0.38f).compositeOver(Color.Transparent),
        sliderKeyPoint = primary,
        sliderKeyPointForeground = onPrimary,
        sliderBackground = surfaceContainerHighest,
    )
}