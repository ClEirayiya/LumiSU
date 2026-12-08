package me.weishu.claudsu.ui.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** Material widgets (switches, menus, tabs) share the same policy as our gestures. */
private class AtelierMaterialMotion(private val policy: MotionPolicy) : MotionScheme {
    private fun <T> spatial(stiffness: Float): FiniteAnimationSpec<T> =
        if (policy.spatial) policy.settle(stiffness) else snap()
    private fun <T> effect(duration: Int): FiniteAnimationSpec<T> =
        if (policy.enabled) tween(policy.duration(duration), easing = ClaudMotion.Ease) else snap()

    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = spatial(500f)
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = spatial(850f)
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = spatial(360f)
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = effect(180)
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = effect(100)
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = effect(260)
}

@Composable
fun rememberAtelierMaterialMotion(): MotionScheme {
    val policy = LocalClaudMotion.current
    return remember(policy) { AtelierMaterialMotion(policy) }
}