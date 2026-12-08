package me.weishu.claudsu.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.rememberDynamicColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/**
 * FlClash's own colour system.
 *
 * ## Why this exists
 *
 * The earlier merge treated FlClash as a *skin*: it contributed type, corners and easing but
 * kept the Atelier palette, on the argument that its `0xFF6750A4` primary was Compose's
 * default purple rather than a decision. That argument was right about the purple and wrong
 * about the rest, because FlClash does have a colour identity, and it is up in
 * `lib/common/constant.dart`:
 *
 * ```dart
 * const defaultPrimaryColor = 0xFF007AFF;      // iOS system blue
 * const defaultPrimaryColors = [0xFF007AFF, 0xFFCB30E0, 0xFFFF2D55, 0xFFFF383C,
 *                               0xFFFF8D28, 0xFFFFCC00, 0xFF34C759, 0xFF8E8E93];
 * ```
 *
 * That is iOS 27's system colour set - blue, purple, pink, red, orange, yellow, green and
 * grey - and the primary is **system blue**, not purple. FlClash also generates its scheme
 * from that seed with `seededColorScheme` and then applies `toPureBlack` for its AMOLED
 * option, and it steps surfaces by *level* rather than by elevation:
 *
 * ```dart
 * enum SurfaceLevel { page, card, block, inset }
 * page  -> dark ? surface : surfaceContainer
 * card  -> dark ? surfaceContainer : surfaceBright
 * block -> dark ? surfaceContainerHigh : surfaceContainer
 * inset -> surfaceContainerHighest
 * ```
 *
 * So this file generates the scheme from the seed the way FlClash does, and exposes the
 * level→colour mapping as [FlClashSurfaceLevel] so a card in this app can be painted with
 * exactly the tone a card in FlClash would be. Nothing here is invented.
 */
object FlClashColors {

    /**
     * `defaultPrimaryColor` - iOS system blue.
     *
     * The same colour as a plain ARGB `Int`, which is the form preferences store. It cannot be
     * derived from [DefaultPrimary] at runtime: `Color.value` packs the ARGB into the **high**
     * 32 bits of a `ULong`, so `DefaultPrimary.value.toInt()` is `0` - a transparent black
     * seed - and every scheme generated from it comes out the wrong hue. That was the pink
     * switch in the FlClash render.
     */
    const val DefaultPrimaryArgb: Int = 0xFF007AFF.toInt()

    /** `defaultPrimaryColor` - iOS system blue. */
    val DefaultPrimary = Color(DefaultPrimaryArgb)

    /**
     * `defaultPrimaryColors`: the eight system colours FlClash ships as presets, in its order.
     *
     * Blue, purple, pink, red, orange, yellow, green, grey.
     */
    val PrimarySwatches: List<Color> = listOf(
        Color(0xFF007AFF), // blue
        Color(0xFFCB30E0), // purple
        Color(0xFFFF2D55), // pink
        Color(0xFFFF383C), // red
        Color(0xFFFF8D28), // orange
        Color(0xFFFFCC00), // yellow
        Color(0xFF34C759), // green
        Color(0xFF8E8E93), // grey
    )

    /** `ColorStyle.vivid`, FlClash's default: the highest-chroma generated palette. */
    val DefaultStyle = PaletteStyle.Vibrant

    /** FlClash's colour generation is the 2021 spec; it predates spec 2025's tonal offsets. */
    val DefaultSpec = ColorSpec.SpecVersion.SPEC_2021
}

/**
 * FlClash's surface ladder.
 *
 * A screen is on `page`; a card sits on `card`; a block inside a card (a code box, a table
 * header) is `block`; an inset control inside a block is `inset`. In dark mode the ladder
 * never steps back down - a raised thing stays raised - which is the opposite of Material's
 * tonal elevation and the reason a FlClash screen has visible structure in the dark.
 */
enum class FlClashSurfaceLevel {
    Page,
    Card,
    Block,
    Inset;

    /** The next level up, for a surface nested inside this one. */
    val next: FlClashSurfaceLevel
        get() = when (this) {
            Page -> Card
            Card -> Block
            Block, Inset -> Inset
        }

    /** `SurfaceLevel.floatingOf`: a floating bar's own level. */
    companion object {
        fun floatingOf(dark: Boolean): FlClashSurfaceLevel = if (dark) Block else Card
    }

    /**
     * The colour of this level in [scheme], exactly as FlClash computes it.
     *
     * `page` uses `surfaceContainer` in light and `surface` in dark; `card` uses
     * `surfaceBright` in light and `surfaceContainer` in dark. That inversion is what makes
     * a light screen's cards *brighter* than its page while a dark screen's cards are
     * *lighter* than its page - both read as "raised".
     */
    fun colorOf(scheme: ColorScheme): Color {
        val dark = scheme.background.luminance() < 0.5f
        return when (this) {
            Page -> if (dark) scheme.surface else scheme.surfaceContainer
            Card -> if (dark) scheme.surfaceContainer else scheme.surfaceBright
            Block -> if (dark) scheme.surfaceContainerHigh else scheme.surfaceContainer
            Inset -> scheme.surfaceContainerHighest
        }
    }
}

/**
 * FlClash's AMOLED transform: `toPureBlack`.
 *
 * Upstream replaces the surface family with true black and keeps a faint step for the
 * containers so a card is still visible on black. The step is 3% of white, which is about
 * the smallest difference an OLED phone can show without banding.
 */
fun ColorScheme.flClashPureBlack(enabled: Boolean): ColorScheme {
    if (!enabled) return this
    val step = Color.White.copy(alpha = 0.03f)
    return copy(
        background = Color.Black,
        surface = Color.Black,
        surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = lerp(Color.Black, step, 0.55f),
        surfaceContainer = lerp(Color.Black, step, 0.85f),
        surfaceContainerHigh = lerp(Color.Black, step, 1f),
        surfaceContainerHighest = lerp(Color.Black, step, 1.25f),
        surfaceBright = lerp(Color.Black, step, 1.5f),
    )
}

/**
 * Builds the scheme FlClash would show for [seed] at [dark], then applies AMOLED if asked.
 *
 * Uses `materialkolor` rather than a hand-rolled HCT implementation because FlClash's own
 * `seededColorScheme` is Material 3's algorithm: `DynamicSchemeVariant.vibrant` at spec
 * 2021 is what `ColorStyle.vivid` resolves to, and `materialkolor` implements the same
 * spec. The seed is the only input that differs from the Atelier path.
 */
@Composable
fun rememberFlClashColorScheme(
    seed: Color,
    dark: Boolean,
    pureBlack: Boolean = false,
    style: PaletteStyle = FlClashColors.DefaultStyle,
    spec: ColorSpec.SpecVersion = FlClashColors.DefaultSpec,
): ColorScheme {
    val scheme = rememberDynamicColorScheme(
        seedColor = seed,
        isDark = dark,
        isAmoled = false,
        style = style,
        specVersion = spec.effectiveFor(style),
    )
    return remember(scheme, pureBlack) { scheme.flClashPureBlack(pureBlack) }
}