package me.weishu.claudsu.ui.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.IntSize
import androidx.compose.animation.expandHorizontally as baseExpandHorizontally
import androidx.compose.animation.expandVertically as baseExpandVertically
import androidx.compose.animation.fadeIn as baseFadeIn
import androidx.compose.animation.fadeOut as baseFadeOut
import androidx.compose.animation.scaleIn as baseScaleIn
import androidx.compose.animation.scaleOut as baseScaleOut
import androidx.compose.animation.shrinkHorizontally as baseShrinkHorizontally
import androidx.compose.animation.shrinkVertically as baseShrinkVertically
import androidx.compose.animation.slideInHorizontally as baseSlideInHorizontally
import androidx.compose.animation.slideOutHorizontally as baseSlideOutHorizontally
import androidx.compose.animation.slideInVertically as baseSlideInVertically
import androidx.compose.animation.slideOutVertically as baseSlideOutVertically

/*
 * Visibility transitions, on Apple's timing.
 *
 * Three rules keep ninety call sites consistent:
 *
 *  * anything appearing runs on [IOSMotion.EaseOut] over [ClaudMotion.Normal] - iOS never
 *    uses a symmetric curve to bring something in;
 *  * anything leaving runs on the same curve but shorter, because an exit that takes as
 *    long as an entrance makes the app feel like it is thinking about it;
 *  * spatial motion (grow, shrink, slide, scale) is dropped entirely when the motion policy
 *    is Reduced or Off, but the cross-fade is kept so content still appears rather than
 *    popping.
 *
 * The old versions applied `motion.settle()` to a Dp/IntSize animation spec, which Compose
 * resolves with `visibilityThreshold = null` and then never settles - the tail of a spring
 * on an IntSize keeps sub-pixel error forever. Tweens on a bezier cannot have that problem,
 * which is why the size transitions below are tweens even in Organic.
 */

private fun enterSpec(motion: MotionPolicy): FiniteAnimationSpec<Float> =
    tween(motion.duration(ClaudMotion.Normal), easing = IOSMotion.EaseOut)

private fun exitSpec(motion: MotionPolicy): FiniteAnimationSpec<Float> =
    tween(motion.duration(ClaudMotion.Normal - 80), easing = IOSMotion.EaseInOut)

@Composable
fun atelierFadeIn(
    animationSpec: FiniteAnimationSpec<Float>? = null,
    initialAlpha: Float = 0f,
): EnterTransition {
    val motion = LocalClaudMotion.current
    if (!motion.enabled) return EnterTransition.None
    return baseFadeIn(
        animationSpec = animationSpec ?: enterSpec(motion),
        initialAlpha = initialAlpha,
    )
}

@Composable
fun atelierFadeOut(
    animationSpec: FiniteAnimationSpec<Float>? = null,
    targetAlpha: Float = 0f,
): ExitTransition {
    val motion = LocalClaudMotion.current
    if (!motion.enabled) return ExitTransition.None
    return baseFadeOut(
        animationSpec = animationSpec ?: exitSpec(motion),
        targetAlpha = targetAlpha,
    )
}

@Composable
fun atelierExpandVertically(): EnterTransition {
    val motion = LocalClaudMotion.current
    if (!motion.spatial) return EnterTransition.None
    return baseExpandVertically(animationSpec = motion.glide<IntSize>(ClaudMotion.Normal))
}

@Composable
fun atelierShrinkVertically(): ExitTransition {
    val motion = LocalClaudMotion.current
    if (!motion.spatial) return ExitTransition.None
    return baseShrinkVertically(animationSpec = motion.glide<IntSize>(ClaudMotion.Normal - 70))
}

@Composable
fun atelierExpandHorizontally(): EnterTransition {
    val motion = LocalClaudMotion.current
    if (!motion.spatial) return EnterTransition.None
    return baseExpandHorizontally(animationSpec = motion.glide<IntSize>(ClaudMotion.Normal))
}

@Composable
fun atelierShrinkHorizontally(): ExitTransition {
    val motion = LocalClaudMotion.current
    if (!motion.spatial) return ExitTransition.None
    return baseShrinkHorizontally(animationSpec = motion.glide<IntSize>(ClaudMotion.Normal - 70))
}

/**
 * Scale in from just under full size.
 *
 * 0.94 is what iOS uses for a contextual menu; anything smaller reads as a zoom, anything
 * larger is invisible. The floor keeps a caller from asking for a cartoon.
 */
@Composable
fun atelierScaleIn(initialScale: Float = 0.94f): EnterTransition {
    val motion = LocalClaudMotion.current
    if (!motion.spatial) return EnterTransition.None
    return baseScaleIn(
        animationSpec = motion.iosSettle(),
        initialScale = initialScale.coerceIn(0.85f, 1f),
    )
}

@Composable
fun atelierScaleOut(targetScale: Float = 0.94f): ExitTransition {
    val motion = LocalClaudMotion.current
    if (!motion.spatial) return ExitTransition.None
    return baseScaleOut(
        animationSpec = motion.glide(ClaudMotion.Quick),
        targetScale = targetScale.coerceIn(0.85f, 1f),
    )
}

/**
 * A short horizontal slide.
 *
 * The default is a twentieth of the width, not a twelfth: on a phone a twelfth is over
 * 30 dp of travel for a search field that is not going anywhere, which the eye reads as a
 * page transition rather than the field appearing.
 */
@Composable
fun atelierSlideInHorizontally(initialOffsetX: (Int) -> Int = { it / 20 }): EnterTransition {
    val motion = LocalClaudMotion.current
    if (!motion.spatial) return EnterTransition.None
    return baseSlideInHorizontally(
        animationSpec = motion.glide(ClaudMotion.Normal),
        initialOffsetX = initialOffsetX,
    )
}

@Composable
fun atelierSlideOutHorizontally(targetOffsetX: (Int) -> Int = { it / 20 }): ExitTransition {
    val motion = LocalClaudMotion.current
    if (!motion.spatial) return ExitTransition.None
    return baseSlideOutHorizontally(
        animationSpec = motion.glide(ClaudMotion.Normal - 80),
        targetOffsetX = targetOffsetX,
    )
}

@Composable
fun atelierSlideInVertically(initialOffsetY: (Int) -> Int = { it / 24 }): EnterTransition {
    val motion = LocalClaudMotion.current
    if (!motion.spatial) return EnterTransition.None
    return baseSlideInVertically(
        animationSpec = motion.glide(ClaudMotion.Normal),
        initialOffsetY = initialOffsetY,
    )
}

@Composable
fun atelierSlideOutVertically(targetOffsetY: (Int) -> Int = { it / 24 }): ExitTransition {
    val motion = LocalClaudMotion.current
    if (!motion.spatial) return ExitTransition.None
    return baseSlideOutVertically(
        animationSpec = motion.glide(ClaudMotion.Normal - 80),
        targetOffsetY = targetOffsetY,
    )
}