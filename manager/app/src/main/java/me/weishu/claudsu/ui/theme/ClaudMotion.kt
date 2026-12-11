package me.weishu.claudsu.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import kotlin.math.PI
import kotlin.math.pow

/**
 * The kinetic grammar of the interface, rewritten on Apple's curves.
 *
 * Three ideas carry the motion, and every screen inherits them from here rather than
 * inventing its own numbers:
 *
 *  * **Durations are UIKit's.** 0.18 s for a control that answers a finger, 0.32 s for a
 *    state change (UIKit's default transition), 0.38 s for a page push. Anything longer
 *    reads as lag rather than grace.
 *  * **Easing is `CAMediaTimingFunction`'s.** [IOSMotion.Smooth] `(0.4, 0, 0.2, 1)` is
 *    SwiftUI's `.smooth`, [IOSMotion.EaseInOut] `(0.42, 0, 0.58, 1)` is UIKit's
 *    `easeInEaseOut`, and the decelerating curve is `(0, 0, 0.58, 1)`. Compose's
 *    `FastOutSlowIn` is none of these, which is why the old tree felt "Android-y".
 *  * **Springs are described the way SwiftUI describes them** - a response time and a
 *    damping fraction - then converted to stiffness/damping where Compose needs numbers.
 *    A response of 0.42 s at 0.82 damping is the organic preset: it overshoots by a hair
 *    and settles without a wobble, which is the elastic-but-not-bouncy feel of a system
 *    control.
 *
 * The accessibility contract is unchanged: the system animator scale is observed once per
 * theme host, and `Off` / `Reduced` still produce zero-duration or non-spatial motion.
 */
object ClaudMotion {
    /** Answers a touch. UIKit uses 0.15-0.2 s for these. */
    const val Quick = 180

    /** A state change on screen: UIKit's default 0.32 s transition. */
    const val Normal = 320

    /** Whole-page push, matching `UINavigationController`'s 0.38 s. */
    const val Page = 380

    /** SwiftUI `.smooth`, the curve the whole app settles on. */
    val Ease: Easing get() = IOSMotion.Smooth
}

/**
 * One resolved motion policy for the current preset and the system's animator scale.
 *
 * [response] and [dampingFraction] are the SwiftUI reading of the preset; [settle] takes a
 * stiffness so existing call sites keep their relative feel instead of being silently
 * flattened onto one number.
 */
@Immutable
data class MotionPolicy(
    val preset: MotionPreset = MotionPreset.Organic,
    val systemEnabled: Boolean = true,
) {
    val enabled: Boolean get() = systemEnabled && preset != MotionPreset.Off
    val spatial: Boolean get() = enabled && preset != MotionPreset.Reduced

    /** SwiftUI `Animation.spring(response:)`, in seconds. */
    val response: Float
        get() = when (preset) {
            MotionPreset.Organic -> 0.42f
            MotionPreset.Calm -> 0.55f
            MotionPreset.Reduced -> 0.35f
            MotionPreset.Off -> 0.35f
        }

    /** SwiftUI `dampingFraction`. 1.0 is critically damped: no overshoot at all. */
    val dampingFraction: Float
        get() = when (preset) {
            MotionPreset.Organic -> 0.82f
            MotionPreset.Calm -> 1f
            MotionPreset.Reduced -> 1f
            MotionPreset.Off -> 1f
        }

    /** Kept for the miuix drag helpers, which speak in damping ratios. */
    val damping: Float get() = dampingFraction

    fun duration(ms: Int): Int = when {
        !enabled -> 0
        preset == MotionPreset.Reduced -> minOf(ms, 100)
        else -> ms
    }

    /**
     * The spring a screen should settle with.
     *
     * [stiffness] is honoured as a relative weight: the preset's damping decides whether it
     * overshoots, and the stiffness only decides how fast. Passing a high stiffness for a
     * touch response and a lower one for a card reveal therefore produces two points on the
     * same curve rather than two different animations.
     */
    fun <T> settle(stiffness: Float = 420f): FiniteAnimationSpec<T> = when {
        !enabled -> snap()
        !spatial -> tween(duration(120), easing = IOSMotion.EaseOut)
        else -> spring(
            dampingRatio = dampingFraction,
            stiffness = stiffness.coerceIn(90f, 1400f),
        )
    }

    /** The same spring, described as SwiftUI would: a response time in seconds. */
    fun <T> iosSettle(response: Float = this.response): FiniteAnimationSpec<T> = when {
        !enabled -> snap()
        !spatial -> tween(duration(120), easing = IOSMotion.EaseOut)
        else -> spring(
            dampingRatio = dampingFraction,
            // omega = 2*pi / response, and Compose's stiffness is omega^2 for unit mass.
            stiffness = ((2f * PI.toFloat()) / response.coerceIn(0.15f, 1.2f)).pow(2f),
        )
    }

    /** A tween that decelerates: what iOS uses when a spring would be overkill. */
    fun <T> glide(ms: Int = ClaudMotion.Normal): FiniteAnimationSpec<T> =
        tween(duration(ms), easing = IOSMotion.Smooth)
}

val LocalClaudMotion = staticCompositionLocalOf { MotionPolicy() }

/**
 * The curve the current theme wants.
 *
 * The Workspace and Studio themes use [IOSMotion.Smooth]; the FlClash theme installs its
 * own easing so a screen written against this local still moves the way the theme beside it
 * does.
 */
val LocalClaudEasing = staticCompositionLocalOf<Easing> { IOSMotion.Smooth }

/** Exactly one observer per theme host, not one per card or color token. */
@Composable
fun ClaudMotionHost(
    preset: MotionPreset,
    easing: Easing = IOSMotion.Smooth,
    content: @Composable () -> Unit,
) {
    val resolver = LocalContext.current.contentResolver
    fun readScale() = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    var scale by remember(resolver) { mutableFloatStateOf(readScale()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                scale = readScale()
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    // Compose applies a non-zero system duration scale itself; do not multiply twice.
    val policy = remember(preset, scale) { MotionPolicy(preset, scale > 0f) }
    CompositionLocalProvider(
        LocalClaudMotion provides policy,
        LocalClaudEasing provides easing,
        content = content,
    )
}

@Composable
fun rememberClaudMotionEnabled(): Boolean = LocalClaudMotion.current.enabled

/**
 * A card arriving on screen.
 *
 * The stagger is deliberately short (36 ms per step, capped at four steps): Apple staggers
 * lists by a few frames, not by a tenth of a second per row, and a long stagger on a
 * thirteen-item settings page reads as a slow page rather than a considered one. Opacity
 * runs on a smooth tween while the offset runs on the spring, so the element is legible
 * before it has finished travelling - the trick that makes iOS lists feel instant.
 */
fun Modifier.claudEntrance(index: Int = 0): Modifier = composed {
    val motion = LocalClaudMotion.current
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(motion.enabled, motion.spatial) {
        if (motion.spatial) delay((index.coerceIn(0, 3) * 36).toLong())
        entered = true
    }
    val target = if (entered || !motion.enabled) 1f else 0f
    val opacity by animateFloatAsState(
        target,
        motion.glide(ClaudMotion.Normal),
        label = "interface_reveal_alpha",
    )
    val offset by animateFloatAsState(
        target,
        motion.iosSettle(),
        label = "interface_reveal_offset",
    )
    graphicsLayer {
        alpha = opacity.coerceIn(0f, 1f)
        // 12 dp of travel: enough to read as motion, small enough not to shove the list.
        translationY = if (motion.spatial) (1f - offset) * 12f * density else 0f
    }
}

/**
 * The press response.
 *
 * 0.972 is iOS' own highlight depth on a full-width cell; the FlClash theme presses a
 * little deeper (0.96) because its controls are the visual anchor of the screen. Uses the
 * owner's interaction source and never intercepts click, scroll or long-press.
 */
fun Modifier.claudPress(source: MutableInteractionSource): Modifier = composed {
    val motion = LocalClaudMotion.current
    val depth = if (LocalUiSkin.current == UiSkin.FlClash) 0.96f else 0.972f
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed && motion.spatial) depth else 1f,
        motion.settle(stiffness = 900f),
        label = "interface_touch",
    )
    graphicsLayer {
        scaleX = if (motion.spatial) scale else 1f
        scaleY = if (motion.spatial) scale else 1f
    }
}