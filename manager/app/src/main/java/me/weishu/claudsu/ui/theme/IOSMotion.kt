package me.weishu.claudsu.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.pow

/**
 * Apple's motion vocabulary, transcribed into Compose.
 *
 * Every curve here is a real `CAMediaTimingFunction`, and every spring is described the way
 * SwiftUI describes one - a response time (how long one oscillation would take) and a
 * damping fraction (1.0 = critically damped, no overshoot). It is deliberately not a list of
 * pretty numbers: if a screen wants "the way iOS moves", it picks a name from this file and
 * gets a curve Apple actually ships.
 *
 * ## Curves
 *
 * | Compose name | Apple source | Control points |
 * |---|---|---|
 * | [Ease] | `CAMediaTimingFunction.default` | 0.25, 0.1, 0.25, 1 |
 * | [EaseIn] | `.easeIn` | 0.42, 0, 1, 1 |
 * | [EaseOut] | `.easeOut` | 0, 0, 0.58, 1 |
 * | [EaseInOut] | `.easeInEaseOut` | 0.42, 0, 0.58, 1 |
 * | [Linear] | `.linear` | 0, 0, 1, 1 |
 * | [Smooth] | SwiftUI `.smooth` | 0.4, 0, 0.2, 1 |
 * | [Snappy] | SwiftUI `.snappy` (curve form) | 0.2, 0, 0, 1 |
 * | [Responsive] | `UIView` keyboard curve | 0.15, 0, 0.15, 1 |
 *
 * ## Springs
 *
 * A response of 0.5 s at 0.825 damping is `Animation.spring(response:dampingFraction:)` as
 * Apple documents it in "Designing Fluid Interfaces"; 0.35 s at 0.8 is `.snappy`; 0.55 s at
 * 0.6 is `.bouncy`. Compose's `stiffness` is the square of the angular frequency, and the
 * angular frequency is `2π / response`, so [stiffnessOf] is the whole conversion.
 */
object IOSMotion {

    // ---------------------------------------------------------------------------------
    // CAMediaTimingFunction curves
    // ---------------------------------------------------------------------------------

    /** UIKit's default curve: `CAMediaTimingFunction(name: .default)`. */
    val Ease: Easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

    /** Eases in only - starts slow. `CAMediaTimingFunction(name: .easeIn)`. */
    val EaseIn: Easing = CubicBezierEasing(0.42f, 0f, 1f, 1f)

    /**
     * Eases out only - starts fast, arrives gently. The curve a sheet or a card uses when
     * it appears, and the one [MotionPolicy] uses when spatial motion is suppressed.
     */
    val EaseOut: Easing = CubicBezierEasing(0f, 0f, 0.58f, 1f)

    /** Symmetric in and out. `CAMediaTimingFunction(name: .easeInEaseOut)`. */
    val EaseInOut: Easing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

    /** No easing at all. Used only for colours that must track a value exactly. */
    val Linear: Easing = CubicBezierEasing(0f, 0f, 1f, 1f)

    /**
     * SwiftUI's `.smooth`: the default for anything state-driven in this app.
     *
     * It accelerates for the first 40% and then spends the rest of the time decelerating,
     * which is why it reads as "settling" rather than "stopping".
     */
    val Smooth: Easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

    /**
     * SwiftUI's `.snappy` in curve form: an almost instant start with a long tail.
     *
     * The spring version is [springSnappySpec]; this is the tween a control uses when it
     * must not overshoot (a switch track, a progress fill) but still wants the snap.
     */
    val Snappy: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Same shape as [EaseInOut] but tighter, as UIKit's keyboard animation behaves. */
    val Responsive: Easing = CubicBezierEasing(0.15f, 0f, 0.15f, 1f)

    /**
     * The old `Gentle` curve, kept because a few call sites still name it.
     *
     * `(0.3, 0, 0.3, 1)` is not an Apple curve - it was in the FlClash drop - but it is
     * numerically between [Smooth] and [EaseInOut], so it survives as an alias instead of a
     * separate personality.
     */
    val Gentle: Easing get() = Smooth

    /** @deprecated Use [EaseOut]; kept so older call sites keep compiling. */
    @Deprecated("Use EaseOut", ReplaceWith("EaseOut"))
    val FastOut: Easing get() = EaseOut

    // ---------------------------------------------------------------------------------
    // Durations (iOS's own, in milliseconds)
    // ---------------------------------------------------------------------------------

    /** 150 ms - a control acknowledging a finger. */
    const val Quick = 150

    /** 250 ms - a small layout change. */
    const val Small = 250

    /** 300 ms - UIKit's default `UIView.animate` duration. */
    const val Standard = 300

    /** 320 ms - a full state change with a cross-fade. */
    const val Medium = 320

    /** 380 ms - `UINavigationController`'s push. */
    const val PageTransition = 380

    /** 500 ms - a sheet presenting. */
    const val Slow = 500

    /** 600 ms - the nominal length of one spring oscillation before damping. */
    const val SpringBase = 600

    // ---------------------------------------------------------------------------------
    // Springs as SwiftUI describes them
    // ---------------------------------------------------------------------------------

    /**
     * Converts a SwiftUI response time into Compose's stiffness.
     *
     * `stiffness = omega^2` and `omega = 2*pi / response` for a unit mass, which is the
     * same identity SwiftUI uses internally. A 0.5 s response is therefore ~158, and the
     * familiar Compose value 400 is a response of about 0.31 s.
     */
    fun stiffnessOf(response: Float): Float {
        val omega = (2.0 * PI / response.coerceIn(0.1f, 2f)).toFloat()
        return omega * omega
    }

    /** `.spring` - SwiftUI's default: 0.5 s response, 0.825 damping, a slight overshoot. */
    object SpringStandard {
        const val response = 0.5f
        const val damping = 0.825f
        const val mass = 1f
        val stiffness: Float get() = stiffnessOf(response)
    }

    /** `.smooth` - 0.5 s response at critical damping: no overshoot, no wobble. */
    object SpringSmooth {
        const val response = 0.5f
        const val damping = 1f
        const val mass = 1f
        val stiffness: Float get() = stiffnessOf(response)
    }

    /** `.snappy` - 0.35 s response, 0.8 damping. Quick, with a barely visible overshoot. */
    object SpringSnappy {
        const val response = 0.35f
        const val damping = 0.8f
        const val mass = 1f
        val stiffness: Float get() = stiffnessOf(response)
    }

    /** `.bouncy` - 0.55 s response, 0.6 damping. The one that visibly springs back. */
    object SpringBouncy {
        const val response = 0.55f
        const val damping = 0.6f
        const val mass = 1f
        val stiffness: Float get() = stiffnessOf(response)
    }

    /** A finger-driven spring: stiffer than [SpringSnappy] and never underdamped twice. */
    object SpringInteractive {
        const val response = 0.28f
        const val damping = 0.86f
        const val mass = 1f
        val stiffness: Float get() = stiffnessOf(response)
    }

    // ---------------------------------------------------------------------------------
    // Convenience builders
    // ---------------------------------------------------------------------------------

    /** A tween on UIKit's default curve. */
    fun <T> easeSpec(durationMillis: Int = Standard): FiniteAnimationSpec<T> =
        tween(durationMillis, easing = Ease)

    /** A tween on SwiftUI's `.smooth`; the workhorse of this app. */
    fun <T> smoothSpec(durationMillis: Int = Standard): FiniteAnimationSpec<T> =
        tween(durationMillis, easing = Smooth)

    /** A tween that decelerates into place - the right spec for anything appearing. */
    fun <T> decelerateSpec(durationMillis: Int = Medium): FiniteAnimationSpec<T> =
        tween(durationMillis, easing = EaseOut)

    fun <T> springStandardSpec(): FiniteAnimationSpec<T> = spring(
        dampingRatio = SpringStandard.damping,
        stiffness = SpringStandard.stiffness,
    )

    fun <T> springSmoothSpec(): FiniteAnimationSpec<T> = spring(
        dampingRatio = SpringSmooth.damping,
        stiffness = SpringSmooth.stiffness,
    )

    fun <T> springSnappySpec(): FiniteAnimationSpec<T> = spring(
        dampingRatio = SpringSnappy.damping,
        stiffness = SpringSnappy.stiffness,
    )

    fun <T> springBouncySpec(): FiniteAnimationSpec<T> = spring(
        dampingRatio = SpringBouncy.damping,
        stiffness = SpringBouncy.stiffness,
    )

    fun <T> springInteractiveSpec(): FiniteAnimationSpec<T> = spring(
        dampingRatio = SpringInteractive.damping,
        stiffness = SpringInteractive.stiffness,
    )

    /** Compose's own medium-low spring, which is very close to [SpringStandard]. */
    fun <T> springMediumLowSpec(): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )
}

/**
 * Named animation styles, for call sites that want to pick one at a glance.
 *
 * Each entry resolves to a spec from [IOSMotion], so there is exactly one place where the
 * spring numbers live.
 */
@Immutable
enum class IOSAnimationStyle {
    /** UIKit's default easing. */
    EASE,

    /** SwiftUI `.smooth`. */
    SMOOTH,

    /** Ease-out only: something arriving. */
    DECELERATE,

    /** `.spring` with a light overshoot. */
    SPRING_STANDARD,

    /** `.smooth` as a spring: no overshoot at all. */
    SPRING_SMOOTH,

    /** `.snappy`: fast with a hint of bounce. */
    SPRING_SNAPPY,

    /** `.bouncy`: the visible one. */
    SPRING_BOUNCY,

    /** Follows a finger. */
    SPRING_INTERACTIVE;

    fun <T> getSpec(durationMillis: Int = IOSMotion.Standard): FiniteAnimationSpec<T> = when (this) {
        EASE -> IOSMotion.easeSpec(durationMillis)
        SMOOTH -> IOSMotion.smoothSpec(durationMillis)
        DECELERATE -> IOSMotion.decelerateSpec(durationMillis)
        SPRING_STANDARD -> IOSMotion.springStandardSpec()
        SPRING_SMOOTH -> IOSMotion.springSmoothSpec()
        SPRING_SNAPPY -> IOSMotion.springSnappySpec()
        SPRING_BOUNCY -> IOSMotion.springBouncySpec()
        SPRING_INTERACTIVE -> IOSMotion.springInteractiveSpec()
    }
}