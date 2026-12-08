package me.weishu.claudsu.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.effect.LocalCOUIMaterialEffectEnabled
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.COUIThemeColors
import io.github.suqi8.coui.kmp.theme.ColorSchemeMode
import io.github.suqi8.coui.kmp.theme.ThemeColorSpec
import io.github.suqi8.coui.kmp.theme.ThemeController

/**
 * The fourth theme: COUI, the ColorOS 17 component kit.
 *
 * ## Theme, not a skin
 *
 * COUI is not a coat of paint over the Material tree. It is a complete widget set with its
 * own `Colors` (111 slots), its own `TextStyles` (20 type steps), its own corner scale and
 * its own interaction model, and its `Scaffold` owns a popup host that every `Overlay*`
 * component needs. Selecting it therefore does two things: it installs COUI's palette and
 * type through [CouiLumiSUTheme], and it makes the shared page components draw with COUI's
 * own composables - a COUI `Card` + `CardListGroup` for a panel, `SwitchPreference` /
 * `ArrowPreference` for rows, `FloatingNavigationBar` for the bottom bar.
 *
 * ## Light, dark, follow the system
 *
 * The brief asks for all three. COUI's [ColorSchemeMode.System] already resolves light or
 * dark from the system's `uiMode`, so [ColorMode.toCouiColorSchemeMode] only has to map this
 * app's own setting onto COUI's enum - which keeps the app's existing "follow system / light
 * / dark" control meaningful in this theme instead of being ignored.
 *
 * ## Default blue
 *
 * COUI's default family is [COUIThemeColors.Blue]: `#0080FF` in light, `#1A8CFF` in dark.
 * That is what [ThemeController] uses when `themeColor` is left at its default, so the theme
 * simply does not pass one - the library's own default is kept rather than copied here,
 * which is also how a future library change to that default reaches this app.
 *
 * ## Blur
 *
 * `coui-blur` is **not** on the classpath: its AAR declares `minSdkVersion 33` and this app
 * ships 31, so AGP rejects the manifest merge outright. That costs this theme nothing,
 * because COUI's blur is optional by design - every component that can blur reads a
 * nullable backdrop and falls back to its opaque `?couiColorBar` fill when runtime shaders
 * or a backdrop are missing. [LocalCOUIMaterialEffectEnabled] is pinned to false below so no
 * component ever waits for a backdrop that cannot exist.
 */
object CouiTheme {

    /**
     * Whether COUI's material blur may be used.
     *
     * False here, for the minSdk reason above. Named rather than inlined so the reason lives
     * in the code and not in a reviewer's memory.
     */
    const val MATERIAL_BLUR_AVAILABLE = false

    /**
     * COUI's corner values, mirrored from the library's own `COUIRoundCorner` steps.
     *
     * COUI draws its containers as *squircles* (`coui-squircle`), so a surface drawn by hand
     * beside a COUI card must use these radii or it will visibly not belong.
     */
    object Corners {
        /** A card, matching COUI's `couiCornerCard`. */
        const val CARD = 26

        /** A row inside a card group. */
        const val ROW = 16

        /** A chip, a pill, a small control. */
        const val PILL = 100
    }
}

/**
 * Maps this app's [ColorMode] onto COUI's [ColorSchemeMode].
 *
 * The two enums answer the same question at different granularity, so three cases deserve
 * an explanation:
 *
 *  * `MONET_*` maps onto COUI's own `Monet*` modes rather than being flattened to plain
 *    light/dark, because COUI's Monet path also runs the seed through its single-colour rule
 *    for the ten theme attributes - folding it would silently drop the user's accent.
 *  * `DARK_AMOLED` maps to `Dark`. COUI has no separate pure-black flag; its dark
 *    `background` is already `#000000`, so an AMOLED request is satisfied by `Dark`.
 *  * `SYSTEM` maps to `System`, which is what makes the theme follow the system light/dark
 *    setting with no observer of its own.
 */
fun ColorMode.toCouiColorSchemeMode(): ColorSchemeMode = when (this) {
    ColorMode.SYSTEM -> ColorSchemeMode.System
    ColorMode.LIGHT -> ColorSchemeMode.Light
    ColorMode.DARK -> ColorSchemeMode.Dark
    ColorMode.DARK_AMOLED -> ColorSchemeMode.Dark
    ColorMode.MONET_SYSTEM -> ColorSchemeMode.MonetSystem
    ColorMode.MONET_LIGHT -> ColorSchemeMode.MonetLight
    ColorMode.MONET_DARK -> ColorSchemeMode.MonetDark
}

/**
 * Wraps [content] in the COUI theme.
 *
 * The controller is memoised on its two inputs because `COUITheme` reads it during
 * composition: a controller recreated on every recomposition would restart the colour
 * springs on every frame.
 *
 * `themeColor` is deliberately left at its default, which is [COUIThemeColors.Blue] - the
 * COUI blue the brief asks for. Passing it explicitly would look identical today and would
 * silently pin the app to one value if the library ever changes its default.
 *
 * `keyColor` is the app's custom accent, and only means anything in the `Monet*` modes, where
 * COUI treats it as the seed for the generated scheme - the same contract `keyColor` has in
 * the Atelier path. A stored `0` means "not set", and `null` is how COUI spells that.
 */
/**
 * COUI's palette, expressed as a Material 3 [ColorScheme].
 *
 * ## Why this has to be read *inside* the COUI theme
 *
 * The shared page components - the ones every skin uses - draw with `MaterialTheme.colorScheme`.
 * Under COUI those components still need a sensible palette, and the obvious shortcut (derive it
 * from COUI's colours while building the tokens, before `COUITheme` is composed) reads COUI's
 * *default* scheme instead of the resolved one: `COUITheme.colorScheme` is a CompositionLocal, so
 * before the provider is installed it answers with the light default no matter what mode the user
 * picked. In dark mode that produced a light Material scheme inside a dark COUI page - white
 * cards, near-white "on background" text, i.e. invisible labels. Reading it from inside
 * `CouiLumiSUTheme`'s content, as this function is called, gets the real resolved values.
 *
 * ## Which slots map where
 *
 * COUI already names a few slots after Material (`Primary`, `OnPrimary`, `Error`, `Outline`,
 * `SurfaceContainerHighest`), so those map straight across. The rest are judgement calls, chosen
 * so a fallback Material widget looks like a slightly off COUI widget rather than a foreign one:
 * container tints walk up `Container4/8/12/16`, `Divider` becomes `outlineVariant`, and text
 * slots stay on COUI's label ramp instead of Material's on-surface ramp.
 */
@Composable
fun rememberCouiMaterialScheme(): ColorScheme {
    val c = COUITheme.colorScheme
    return remember(c.background.value, c.card.value, c.labelPrimary.value, c.primary.value) {
        // COUI's `Card` is translucent in dark mode (10% white); a Material surface that is
        // translucent would let the page show through, so the opaque sibling is used instead.
        val surface = c.backgroundWithCard
        // COUI's container tokens are *translucent overlays* - black at 4/8/12/16 % in light,
        // white at the same alphas in dark - meant to be drawn on top of the page. Material
        // treats `surfaceContainer*` as fills, and a fill that is 12 % black composites against
        // whatever is behind the widget. Inside a dialog that "behind" is the platform window
        // background, so a light-mode COUI dialog came out dark with light rows on top of it
        // (measured by the dialog audit at 424 dp). Flattening each overlay onto the opaque page
        // colour keeps the tint and makes the role usable as a fill.
        fun flat(tint: Color): Color {
            if (tint.alpha >= 0.999f) return tint
            val a = tint.alpha
            val base = c.backgroundWithCard
            return Color(
                red = tint.red * a + base.red * (1f - a),
                green = tint.green * a + base.green * (1f - a),
                blue = tint.blue * a + base.blue * (1f - a),
                alpha = 1f,
            )
        }
        ColorScheme(
            primary = c.primary,
            onPrimary = c.onPrimary,
            primaryContainer = c.containerTheme,
            onPrimaryContainer = c.labelTheme,
            inversePrimary = c.primary,
            secondary = c.secondary,
            onSecondary = c.labelOnColor,
            secondaryContainer = c.secondaryContainer,
            onSecondaryContainer = c.labelPrimary,
            tertiary = c.containerViolet,
            onTertiary = c.labelPrimary,
            tertiaryContainer = c.containerViolet,
            onTertiaryContainer = c.labelPrimary,
            background = c.background,
            onBackground = c.labelPrimary,
            surface = surface,
            onSurface = c.labelPrimary,
            surfaceVariant = flat(c.container8),
            onSurfaceVariant = c.labelSecondary,
            surfaceTint = c.primary,
            inverseSurface = c.labelPrimary,
            inverseOnSurface = c.background,
            error = c.error,
            onError = c.onError,
            errorContainer = c.errorTextBg,
            onErrorContainer = c.error,
            outline = c.outline,
            outlineVariant = c.divider,
            scrim = c.mask,
            surfaceBright = c.backgroundTop,
            surfaceDim = c.background,
            surfaceContainer = c.backgroundWithCard,
            // The raised slots - white search field, round back button, dialogs. In COUI those
            // are `card`: opaque white in light, 10 % white in dark, flattened onto the page. The
            // old mapping used container16, which painted them #C9CACB in light.
            surfaceContainerHigh = flat(c.card),
            surfaceContainerHighest = flat(c.surfaceContainerHighest),
            surfaceContainerLow = c.backgroundWithCard,
            surfaceContainerLowest = flat(c.card),
        )
    }
}

/**
 * COUI's type ramp handed to Material as a [Typography].
 *
 * Every screen in this app that has not been given an explicit COUI branch is still a Material
 * widget tree. Rather than fork all of them, the theme maps Material's fifteen type roles onto
 * COUI's twenty-step ramp, so `MaterialTheme.typography.titleLarge` *is* COUI's
 * `headlineXS` - the same size, tracking and weight COUI's own rows use. A page that was never
 * touched then reads as a plainer COUI page instead of a Material one pasted into a COUI shell.
 *
 * The mapping is by rank, not by name: COUI has no `display`/`title` split, and its body ramp is
 * two steps finer than Material's, so `titleSmall` lands on `bodyL` and `displayMedium` on
 * `display` rather than pretending the names line up.
 */
@Composable
fun rememberCouiMaterialTypography(): Typography {
    val t = COUITheme.textStyles
    // COUI ships a few styles whose line box is tighter than the glyphs they hold — `bodyXL`
    // (used as `titleMedium`) measures 20 sp of line height for a 22 sp font, so a Material
    // `Text` on it clips the ascenders inside a 20 dp row. Gate 4 of the audit asks for a line
    // height of at least 1.2 × the font size, so every mapped style is lifted to that floor.
    // Only values below the floor change: styles COUI already spaced out are passed through.
    fun audited(style: androidx.compose.ui.text.TextStyle): androidx.compose.ui.text.TextStyle {
        val size = style.fontSize
        if (!size.isSp) return style
        val floor = size * 1.2f
        return if (style.lineHeight.isSp && style.lineHeight.value >= floor.value) {
            style
        } else {
            style.copy(lineHeight = floor)
        }
    }
    return remember(t.headlineL) {
        Typography(
            displayLarge = audited(t.displayL),
            displayMedium = audited(t.display),
            displaySmall = audited(t.displayM),
            headlineLarge = audited(t.headlineL),
            headlineMedium = audited(t.headlineM),
            headlineSmall = audited(t.headlineS),
            titleLarge = audited(t.headlineXS),
            titleMedium = audited(t.bodyXL),
            titleSmall = audited(t.bodyL),
            bodyLarge = audited(t.bodyL),
            bodyMedium = audited(t.bodyM),
            bodySmall = audited(t.bodyS),
            labelLarge = audited(t.buttonM),
            labelMedium = audited(t.buttonS),
            labelSmall = audited(t.description),
        )
    }
}

/**
 * COUI's corners handed to Material as [Shapes].
 *
 * A Material card left on `ClaudShapes` (24 dp) beside a COUI card (26 dp squircle) is a visible
 * seam, and a Material chip on `ClaudShapes`'s 8 dp is not the pill COUI draws. Placing the five
 * Material slots on COUI's own steps keeps an untouched Material widget in the same family.
 */
@Composable
fun rememberCouiMaterialShapes(): Shapes = remember {
    Shapes(
        // `extraSmall` / `small` must stay *corners*, not pills: Material3 hands them to
        // segmented buttons, text fields and chips, and a full-radius value turns a segmented
        // row into a runway that clips its own label. COUI's pill look is carried by
        // `Shapes.full` (Button) and by the COUI widgets themselves, so nothing loses the pill.
        extraSmall = RoundedCornerShape(6.dp),
        small = RoundedCornerShape(10.dp),
        medium = RoundedCornerShape(CouiTheme.Corners.ROW.dp),
        large = RoundedCornerShape(CouiTheme.Corners.CARD.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )
}

@Composable
fun CouiLumiSUTheme(
    appSettings: AppSettings,
    content: @Composable () -> Unit,
) {
    val mode = appSettings.colorMode.toCouiColorSchemeMode()
    val seed = appSettings.keyColor
    val controller = remember(mode, seed) {
        ThemeController(
            colorSchemeMode = mode,
            // `isDark` stays null: every mode above already resolves light/dark itself, and
            // forcing it here would stop the app's "follow system" option from following.
            keyColor = if (seed == 0) null else Color(seed),
            // COUI's own defaults (Spec2021 + TonalSpot) are what ColorOS 17 ships, so they
            // are kept: this app's palette-style control is Material-shaped and would only
            // make this theme look like something it is not.
            colorSpec = ThemeColorSpec.Spec2021,
        )
    }
    CompositionLocalProvider(LocalCOUIMaterialEffectEnabled provides false) {
        COUITheme(controller = controller, content = content)
    }
}
