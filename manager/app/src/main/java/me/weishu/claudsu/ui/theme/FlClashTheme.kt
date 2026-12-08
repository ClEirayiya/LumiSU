package me.weishu.claudsu.ui.theme

import androidx.compose.animation.core.Easing
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color

/**
 * The FlClash theme, as a complete design system rather than a skin.
 *
 * ## What changed from the first merge
 *
 * The first attempt borrowed four things from FlClash - ios easing, the type scale, the
 * corner scale, and a 0.96 press depth - and left the palette on Atelier. That was
 * defensible at the time (the drop shipped Compose's default purple as its "primary", which
 * looks like an accident rather than a choice) but it is not what "移植 FlClash 的主题体系"
 * asks for, and it left the theme unable to answer the one question a user asks when they
 * pick it: *what will it look like?*
 *
 * The real palette was in `lib/common/constant.dart` all along: `defaultPrimaryColor` is
 * **`0xFF007AFF`, iOS system blue**, with eight system-colour swatches beside it, generated
 * through `seededColorScheme(...vivid)` and stepped with a four-level surface ladder. That
 * is a complete, self-consistent system, and this object now carries all of it:
 *
 *  * colours - [FlClashColors] + [FlClashSurfaceLevel] (the seed, the swatches, the ladder,
 *    the AMOLED transform);
 *  * type - [FlClashTypography] (Dynamic Type's thirteen steps, no letter-spacing);
 *  * shape - [FlClashShapes] (4/8/16/20/28 plus the 26 list group and 34 alert);
 *  * motion - [easing], [springs] and the 0.35 s response;
 *  * response - [pressScale], the 0.96 press depth;
 *  * paint - [cardTint], [rowSeparator] and [pillTint], which are the actual fills FlClash
 *    puts behind a card, between two rows and inside a chip.
 *
 * Everything is reachable from the one object, so a screen can ask
 * `FlClashTheme.cardTint(scheme)` instead of re-deriving `surfaceContainer` by hand.
 */
object FlClashTheme {

    /** iOS system blue: `defaultPrimaryColor` upstream. */
    val seed: Color get() = FlClashColors.DefaultPrimary

    /** The eight swatches FlClash ships. */
    val swatches: List<Color> get() = FlClashColors.PrimarySwatches

    // ---- Typography and shape ------------------------------------------------------

    val typography: Typography get() = FlClashTypography

    val shapes: Shapes get() = FlClashShapes

    // ---- Motion --------------------------------------------------------------------

    /**
     * SwiftUI's `.smooth`. FlClash uses `Curves.easeOutCubic` for its `AnimatedSize`
     * transitions and `.smooth`-shaped springs for its press response; on Compose the one
     * curve that reads the same in both is `(0.4, 0, 0.2, 1)`.
     */
    val easing: Easing get() = IOSMotion.Smooth

    /** The springs FlClash's own animations resolve to. */
    val springs: FlClashSprings get() = FlClashSprings

    /**
     * Its press response: `PressSurface` scales to 0.96, which is shallower than Material's
     * 0.92 and *deeper* than iOS' own 0.972 - FlClash's controls are the visual anchor of
     * its screens, so they press harder.
     */
    const val pressScale = 0.96f

    /** `PressSurface._revealDelay`: a cell in a scroll view highlights after 150 ms. */
    const val pressRevealDelayMillis = 150

    /** `_lookDuration`: how long a fill takes to cross-fade between two states. */
    const val lookDurationMillis = 200

    // ---- Paint ---------------------------------------------------------------------

    /**
     * The fill of a card. FlClash's `raisedSurfaceLevel.colorOf(scheme)` on a page, which is
     * `surfaceBright` in light and `surfaceContainer` in dark.
     */
    fun cardTint(scheme: ColorScheme): Color =
        FlClashSurfaceLevel.Card.colorOf(scheme)

    /** The fill *behind* the cards - FlClash's `SurfaceLevel.page`. */
    fun pageTint(scheme: ColorScheme): Color =
        FlClashSurfaceLevel.Page.colorOf(scheme)

    /** A block nested inside a card: a code area, a table header, a chart well. */
    fun blockTint(scheme: ColorScheme): Color =
        FlClashSurfaceLevel.Block.colorOf(scheme)

    /**
     * The hairline between two rows of the same card.
     *
     * FlClash doesn't draw a divider most of the time - it indents the second row and lets
     * the background change speak - but where it does, the line is `outlineVariant` at 50%,
     * which is faint enough to disappear on a screenshot and still separate rows on screen.
     */
    fun rowSeparator(scheme: ColorScheme): Color =
        scheme.outlineVariant.copy(alpha = 0.5f)

    /** A chip's fill before it is selected: the block tone, which reads as "recessed". */
    fun pillTint(scheme: ColorScheme): Color =
        scheme.surfaceContainerHigh

    /** A selected chip: primary at 14%, the way FlClash marks a chosen option. */
    fun selectedPillTint(scheme: ColorScheme): Color =
        scheme.primary.copy(alpha = 0.14f)

    /** The shadow FlClash puts under a floating bar; it never uses elevation TOM. */
    fun floatingShadow(dark: Boolean): Color =
        Color.Black.copy(alpha = if (dark) 0.32f else 0.12f)
}

/**
 * FlClash's spring vocabulary, as `prism_ui/lib/motion.dart` defines it.
 *
 * The upstream file computes a `SpringSimulation` and drains its residual over the remaining
 * time so a curve still ends at exactly 1. In Compose the equivalent is a spring with the
 * response converted to stiffness, which settles on its own; the numbers here are the ones
 * the upstream springs reduce to.
 */
object FlClashSprings {
    /** The default: 0.35 s response at 0.8 damping. */
    const val snappyResponse = 0.35f
    const val snappyDamping = 0.8f

    /** A press that has to feel immediate: 0.28 s at 0.86. */
    const val interactiveResponse = 0.28f
    const val interactiveDamping = 0.86f

    /** A sheet or a menu arriving: 0.5 s at 0.825, the iOS default. */
    const val standardResponse = 0.5f
    const val standardDamping = 0.825f

    /** `liquidMenuSpring`: stiffness 150, damping 0.73 - the prototype's soft open. */
    const val menuOpenStiffness = 150f
    const val menuOpenDamping = 0.73f

    /** Its close: stiff and critically damped, because the soft one lingered. */
    const val menuCloseStiffness = 520f
    const val menuCloseDamping = 1f

    val snappyStiffness: Float get() = IOSMotion.stiffnessOf(snappyResponse)
    val interactiveStiffness: Float get() = IOSMotion.stiffnessOf(interactiveResponse)
    val standardStiffness: Float get() = IOSMotion.stiffnessOf(standardResponse)
}

/**
 * A one-stop description of the theme, so `LumiSUTheme` can hand the same values to Material
 * and to the miuix renderer without either of them reaching into the other's objects.
 */
data class FlClashTokens(
    val typography: Typography = FlClashTypography,
    val shapes: Shapes = FlClashShapes,
    val easing: Easing = IOSMotion.Smooth,
    val pressScale: Float = FlClashTheme.pressScale,
) {
    companion object {
        val Default = FlClashTokens()
    }
}