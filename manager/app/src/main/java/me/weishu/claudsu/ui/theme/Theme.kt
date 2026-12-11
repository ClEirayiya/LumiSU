package me.weishu.claudsu.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.data.repository.SettingsRepository
import me.weishu.claudsu.data.repository.SettingsRepositoryImpl
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin

/**
 * How the interface resolves light and dark.
 *
 * The numbering is persisted (`color_mode`), so values may be added but never renumbered;
 * [fromValue] falls back to [SYSTEM] for anything it does not recognise, which is what lets
 * an older build open a config written by a newer one.
 */
enum class ColorMode(val value: Int) {
    SYSTEM(0),
    LIGHT(1),
    DARK(2),
    MONET_SYSTEM(3),
    MONET_LIGHT(4),
    MONET_DARK(5),
    DARK_AMOLED(6);

    companion object {
        fun fromValue(value: Int) = entries.find { it.value == value } ?: SYSTEM
    }

    val isSystem: Boolean get() = value == 0 || value == 3
    val isDark: Boolean get() = value == 2 || value == 5 || value == 6
    val isAmoled: Boolean get() = value == 6
    val isMonet: Boolean get() = value in 3..5

    fun toNonMonetMode(): Int = when (this) {
        MONET_SYSTEM -> 0
        MONET_LIGHT -> 1
        MONET_DARK, DARK_AMOLED -> 2
        else -> value
    }

    fun toMonetMode(): Int = when (this) {
        SYSTEM -> 3
        LIGHT -> 4
        DARK -> 5
        else -> value
    }
}

/**
 * Everything the theme needs, resolved once per composition.
 *
 * [flClashSeed] is the colour the FlClash theme generates from. It is separate from
 * [keyColor] on purpose: `keyColor` is the Atelier "custom accent" and follows the
 * wallpaper by default, while the FlClash seed defaults to iOS system blue and only changes
 * when the owner picks one of the eight swatches.
 */
data class AppSettings(
    val colorMode: ColorMode,
    val keyColor: Int,
    val paletteStyle: PaletteStyle,
    val colorSpec: ColorSpec.SpecVersion,
    val atelierPalette: AtelierPalette = AtelierPalette.Terracotta,
    val motionPreset: MotionPreset = MotionPreset.Organic,
    val interfaceStyle: InterfaceStyle = InterfaceStyle.Workspace,
    val flClashSeed: Int = FlClashColors.DefaultPrimaryArgb,
)

val PaletteStyle.supportsSpec2025: Boolean
    get() = this == PaletteStyle.TonalSpot ||
        this == PaletteStyle.Neutral ||
        this == PaletteStyle.Vibrant ||
        this == PaletteStyle.Expressive

fun ColorSpec.SpecVersion.effectiveFor(style: PaletteStyle): ColorSpec.SpecVersion =
    if (this == ColorSpec.SpecVersion.SPEC_2025 && !style.supportsSpec2025) {
        ColorSpec.SpecVersion.SPEC_2021
    } else {
        this
    }

object ThemeController {
    fun getAppSettings(repo: SettingsRepository = SettingsRepositoryImpl()): AppSettings {
        val uiMode = repo.uiMode
        var colorModeValue = repo.themeMode

        if (uiMode == "miuix") {
            val miuixMonet = repo.miuixMonet
            val colorMode = ColorMode.fromValue(colorModeValue)
            colorModeValue = if (!miuixMonet && colorMode.isMonet) {
                colorMode.toNonMonetMode()
            } else if (miuixMonet && !colorMode.isMonet) {
                colorMode.toMonetMode()
            } else {
                colorModeValue
            }
        }

        val colorMode = ColorMode.fromValue(colorModeValue)
        val keyColor = repo.keyColor
        val paletteStyleStr = repo.colorStyle
        val paletteStyle = try {
            PaletteStyle.valueOf(paletteStyleStr)
        } catch (_: Exception) {
            PaletteStyle.TonalSpot
        }
        val colorSpecStr = repo.colorSpec
        val colorSpec = try {
            ColorSpec.SpecVersion.valueOf(colorSpecStr)
        } catch (_: Exception) {
            ColorSpec.SpecVersion.SPEC_2025
        }

        return AppSettings(
            colorMode = colorMode,
            keyColor = keyColor,
            paletteStyle = paletteStyle,
            colorSpec = colorSpec,
            atelierPalette = AtelierPalette.fromId(repo.atelierPaletteId),
            motionPreset = MotionPreset.fromId(repo.motionPresetId),
            interfaceStyle = InterfaceStyle.fromId(repo.interfaceStyleId),
            flClashSeed = repo.flClashSeed.takeIf { it != 0 } ?: FlClashColors.DefaultPrimaryArgb,
        )
    }
}

/**
 * The single theme host.
 *
 * There are two renderers (Miuix and Material) and three themes (Workspace, Studio, FlClash).
 * A theme decides colour, type, corner radii and motion; a renderer decides which widget set
 * draws a screen. They are orthogonal, and this function is where they meet:
 *
 * ```
 * LumiSUTheme
 *  ├─ ClaudMotionHost            (one animator-scale observer for the whole app)
 *  ├─ ThemeTokens                (type, shape, easing, colour scheme for this theme)
 *  └─ MiuixLumiSUTheme           (only when the Miuix renderer is selected)
 *      └─ MaterialLumiSUTheme    (always: shared components read MaterialTheme)
 *          └─ content
 * ```
 *
 * **Miuix is now wrapped from here.** It used not to be: `LumiSUTheme` went straight to
 * `MaterialLumiSUTheme`, so every Miuix screen ran with miuix's default `Colors` of all
 * zeros and lost its surface, divider and container tones - which is exactly the dark-mode
 * breakage this change fixes. See [MiuixLumiSUTheme] for the full diagnosis.
 *
 * The FlClash theme is a **theme**, not a skin: it installs its own generated palette from
 * iOS system blue, its own Dynamic Type scale and its own corner scale. That is a reversal
 * of the earlier decision, and the reason is documented on [FlClashTheme].
 */
@Composable
fun LumiSUTheme(
    appSettings: AppSettings = ThemeController.getAppSettings(),
    uiMode: UiMode = LocalUiMode.current,
    skin: UiSkin = LocalUiSkin.current,
    content: @Composable () -> Unit
) {
    val flClash = skin == UiSkin.FlClash
    val coui = skin == UiSkin.Coui
    val tokens = rememberThemeTokens(appSettings, skin, flClash, coui)

    // The skin is a parameter *and* a CompositionLocal, and until now only MainActivity
    // installed the local. Previews, Paparazzi and Robolectric hosts passed skin = Coui and
    // still got the Classic widget tree with COUI's palette on top, so every "COUI" audit cell
    // measured the wrong tree. Installing it here makes the parameter authoritative for
    // everything drawn inside the theme, and is a no-op in production where MainActivity
    // already provides the same value.
    CompositionLocalProvider(LocalUiSkin provides skin) {
        // COUI is a whole widget set, so it wraps outermost: its `Colors`, `TextStyles` and
        // the popup host every `Overlay*` component needs must be above the Material tree that
        // the shared components still read. Wrapping it inside would leave COUI pages without a
        // popup host, and `OverlayDropdownPreference` would silently never open.
        if (coui) {
            CouiLumiSUTheme(appSettings = appSettings) {
                ClaudMotionHost(
                    preset = appSettings.motionPreset,
                    easing = ClaudMotion.Ease,
                ) {
                    CompositionLocalProvider(
                        LocalInterfaceStyle provides appSettings.interfaceStyle,
                        LocalThemeTokens provides tokens,
                    ) {
                        // A Material theme is still installed underneath, derived from COUI's own
                        // palette, type ramp and corners. Not every control has a COUI equivalent
                        // yet - `WorkspacePill` on an untouched page, the sliders in a few dialogs,
                        // the pull-to-refresh indicator - and those would otherwise fall back to
                        // Material's default purple and 14 sp body text, which is exactly the
                        // mismatch this theme exists to avoid. With this wrapper a leftover Material
                        // widget shares COUI's primary, surfaces, labels, sizes and radii, so an
                        // unported screen reads as a plainer COUI screen rather than a foreign one.
                        MaterialLumiSUTheme(
                            appSettings = appSettings,
                            skin = skin,
                            typography = rememberCouiMaterialTypography(),
                            shapes = rememberCouiMaterialShapes(),
                            colorScheme = rememberCouiMaterialScheme(),
                            content = content,
                        )
                    }
                }
            }
        } else {
            ClaudMotionHost(
                preset = appSettings.motionPreset,
                easing = if (flClash) FlClashTheme.easing else ClaudMotion.Ease,
            ) {
                CompositionLocalProvider(
                    LocalInterfaceStyle provides appSettings.interfaceStyle,
                    LocalThemeTokens provides tokens,
                ) {
                    val material: @Composable () -> Unit = {
                        MaterialLumiSUTheme(
                            appSettings = appSettings,
                            skin = skin,
                            typography = tokens.typography,
                            shapes = tokens.shapes,
                            colorScheme = tokens.colorScheme,
                            content = content,
                        )
                    }
                    if (uiMode == UiMode.Miuix) {
                        MiuixLumiSUTheme(appSettings = appSettings, colorScheme = tokens.colorScheme) {
                            material()
                        }
                    } else {
                        material()
                    }
                }
            }
        }
    }
}

/**
 * Resolves the design tokens for [skin].
 *
 * Memoised on the three inputs that can change a token, so a recomposition caused by a
 * scroll does not rebuild a `ColorScheme` or a `Typography`.
 */
@Composable
private fun rememberThemeTokens(
    appSettings: AppSettings,
    skin: UiSkin,
    flClash: Boolean,
    coui: Boolean,
): ThemeTokens {
    val dark = appSettings.colorMode.isDark ||
        (appSettings.colorMode.isSystem && isSystemInDarkTheme())

    // COUI carries its own 111-slot palette and 20-step type scale through COUITheme, which
    // CouiLumiSUTheme installs above this. Nothing here can reproduce that, so the tokens only
    // carry the parts COUI has no opinion about (type, corners, motion).
    //
    // The colour scheme deliberately does **not** read `COUITheme` here: this function runs
    // before `CouiLumiSUTheme` is composed, and reading the CompositionLocal at that point
    // returns COUI's default light palette regardless of the user's light/dark setting - which
    // is what made a dark COUI page draw white cards with near-white text. `rememberCouiMaterialScheme()`
    // reads it from inside the theme instead, and that is the scheme `LumiSUTheme` installs.
    if (coui) {
        return androidx.compose.runtime.remember(dark) {
            ThemeTokens(
                colorScheme = ClaudPalette.scheme(dark),
                typography = Typography,
                shapes = ClaudShapes,
                easing = ClaudMotion.Ease,
                pressScale = 0.972f,
                isFlClash = false,
                isCoui = true,
            )
        }
    }

    val materialScheme = rememberAtelierColorScheme(appSettings, dark)
    val flClashScheme = rememberFlClashColorScheme(
        seed = Color(appSettings.flClashSeed),
        dark = dark,
        pureBlack = appSettings.colorMode.isAmoled,
        // The FlClash theme generates at its own spec normally, but honours the palette-style
        // and spec controls when the owner has changed them - that is the same freedom the
        // Atelier path gives.
        style = if (flClash) appSettings.paletteStyle else FlClashColors.DefaultStyle,
        spec = if (flClash) appSettings.colorSpec else FlClashColors.DefaultSpec,
    )
    return androidx.compose.runtime.remember(appSettings, skin, dark, materialScheme, flClashScheme) {
        if (flClash) {
            ThemeTokens(
                colorScheme = flClashScheme,
                typography = FlClashTheme.typography,
                shapes = FlClashTheme.shapes,
                easing = FlClashTheme.easing,
                pressScale = FlClashTheme.pressScale,
                isFlClash = true,
            )
        } else {
            ThemeTokens(
                colorScheme = materialScheme,
                typography = Typography,
                shapes = if (appSettings.interfaceStyle == InterfaceStyle.Studio) StudioShapes else ClaudShapes,
                easing = ClaudMotion.Ease,
                pressScale = 0.972f,
                isFlClash = false,
            )
        }
    }
}

/**
 * The resolved design tokens of the running theme.
 *
 * A screen that needs "the card fill" or "the press depth" reads [LocalThemeTokens] instead
 * of hard-coding a colour, which is how one call site ends up looking right in all three
 * themes without three branches.
 */
data class ThemeTokens(
    val colorScheme: androidx.compose.material3.ColorScheme,
    val typography: androidx.compose.material3.Typography,
    val shapes: androidx.compose.material3.Shapes,
    val easing: androidx.compose.animation.core.Easing,
    val pressScale: Float,
    val isFlClash: Boolean,
    val isCoui: Boolean = false,
)

val LocalThemeTokens = staticCompositionLocalOf {
    ThemeTokens(
        colorScheme = ClaudPalette.scheme(false),
        typography = Typography,
        shapes = ClaudShapes,
        easing = IOSMotion.Smooth,
        pressScale = 0.972f,
        isFlClash = false,
    )
}

@Composable
@ReadOnlyComposable
fun isInDarkTheme(): Boolean {
    return when (LocalColorMode.current) {
        1, 4 -> false  // Force light mode
        2, 5, 6 -> true   // Force dark mode
        else -> isSystemInDarkTheme()  // Follow system (0 or default)
    }
}

val LocalColorMode = staticCompositionLocalOf { 0 }

val LocalEnableBlur = staticCompositionLocalOf { false }

val LocalEnableFloatingBottomBar = staticCompositionLocalOf { false }

val LocalEnableFloatingBottomBarBlur = staticCompositionLocalOf { false }

val LocalEnableNavigationBadge = staticCompositionLocalOf { true }

val LocalModuleDescriptionMaxLines = staticCompositionLocalOf { 4 }