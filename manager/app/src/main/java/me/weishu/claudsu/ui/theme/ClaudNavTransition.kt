package me.weishu.claudsu.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import top.yukonga.miuix.kmp.nav.transition.NavMotion
import top.yukonga.miuix.kmp.nav.transition.NavSettleSpec
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import top.yukonga.miuix.kmp.nav.transition.NavTransitions

private class AtelierNavTransition(policy: MotionPolicy) : NavTransition by NavTransitions.MiuixDefault {
    // The navigation library rejects underdamped springs when overshoot is
    // clamped. Keep touch springs lively, but navigation must settle critically.
    private val clampedDamping = policy.damping.coerceAtLeast(1f)
    override val motion = NavMotion(
        commit = NavSettleSpec.Spring(clampedDamping, 500f, true),
        cancel = NavSettleSpec.Spring(1f, 720f, true),
        programmatic = NavSettleSpec.Spring(clampedDamping, 440f, true),
    )
}

@Composable
fun rememberClaudNavTransition(): NavTransition {
    val policy = LocalClaudMotion.current
    return remember(policy) { if (policy.spatial) AtelierNavTransition(policy) else NavTransitions.None }
}
