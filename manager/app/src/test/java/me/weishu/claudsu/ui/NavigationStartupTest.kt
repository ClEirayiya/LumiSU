package me.weishu.claudsu.ui

import me.weishu.claudsu.ui.theme.MotionPolicy
import me.weishu.claudsu.ui.theme.MotionPreset
import org.junit.Assert.*
import org.junit.Test
import top.yukonga.miuix.kmp.nav.transition.NavMotion
import top.yukonga.miuix.kmp.nav.transition.NavSettleSpec
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import java.lang.reflect.InvocationTargetException

/** Exercises the actual bundled navigation constructor, not just numeric policy tokens. */
class NavigationStartupTest {
    private fun transition(policy: MotionPolicy): NavTransition {
        val type = Class.forName("me.weishu.claudsu.ui.theme.AtelierNavTransition")
        val constructor = type.getDeclaredConstructor(MotionPolicy::class.java)
        constructor.isAccessible = true
        try {
            return constructor.newInstance(policy) as NavTransition
        } catch (error: InvocationTargetException) {
            throw error.targetException
        }
    }

    @Test fun originalUnderdampedClampedSpringIsRejectedByBundledLibrary() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            NavSettleSpec.Spring(0.86f, 500f, true)
        }
        assertTrue(error.message.orEmpty().contains("underdamped"))
    }

    @Test fun defaultOrganicNavigationConstructsAtFirstComposition() {
        val navigation = transition(MotionPolicy())
        assertNotNull(navigation.motion)
    }

    @Test fun allSavedMotionPresetsHaveValidClampedNavigation() {
        MotionPreset.entries.forEach { preset ->
            listOf(false, true).forEach { enabled ->
                val motion = transition(MotionPolicy(preset, enabled)).motion
                listOf(motion.commit, motion.cancel, motion.programmatic).forEach { spec ->
                    val spring = spec as NavSettleSpec.Spring
                    assertTrue("$preset enabled=$enabled", spring.dampingRatio >= 1f)
                    assertTrue(spring.clampOvershoot)
                    assertTrue(spring.stiffness.isFinite() && spring.stiffness > 0f)
                }
            }
        }
    }

    @Test fun fixingNavigationDoesNotRemoveInteractionSpring() {
        // ClaudMotion documents the organic preset as "a response of 0.42 s at 0.82 damping";
        // 0.86 was the older value and had drifted from the implementation.
        assertEquals(0.82f, MotionPolicy(MotionPreset.Organic).damping, 0f)
        assertTrue(MotionPolicy(MotionPreset.Organic).spatial)
    }
}