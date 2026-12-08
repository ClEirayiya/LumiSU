package me.weishu.claudsu.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import me.weishu.claudsu.ui.theme.AtelierPalette
import me.weishu.claudsu.ui.theme.MotionPolicy
import me.weishu.claudsu.ui.theme.MotionPreset
import me.weishu.claudsu.ui.theme.amoledBackground
import me.weishu.claudsu.ui.theme.atelierScheme
import org.junit.Assert.*
import org.junit.Test

class AtelierDesignTest {
    @Test fun unknownPaletteFallsBack() = assertEquals(AtelierPalette.Terracotta, AtelierPalette.fromId("deleted"))
    @Test fun paletteIdsRoundTrip() = AtelierPalette.entries.forEach { assertEquals(it, AtelierPalette.fromId(it.id)) }
    @Test fun unknownMotionFallsBack() = assertEquals(MotionPreset.Organic, MotionPreset.fromId(null))
    @Test fun motionIdsRoundTrip() = MotionPreset.entries.forEach { assertEquals(it, MotionPreset.fromId(it.id)) }
    @Test fun systemOffWinsForEveryPreset() = MotionPreset.entries.forEach {
        val policy = MotionPolicy(it, false)
        assertFalse(policy.enabled); assertFalse(policy.spatial); assertEquals(0, policy.duration(320))
    }
    @Test fun offIsInstant() {
        val policy = MotionPolicy(MotionPreset.Off)
        assertFalse(policy.enabled); assertEquals(0, policy.duration(300))
    }
    @Test fun reducedHasNoSpatialMotion() {
        val policy = MotionPolicy(MotionPreset.Reduced)
        assertTrue(policy.enabled); assertFalse(policy.spatial); assertTrue(policy.duration(320) <= 100)
    }
    @Test fun calmIsCriticallyDamped() = assertEquals(1f, MotionPolicy(MotionPreset.Calm).damping, 0f)
    @Test fun organicHasBoundedDamping() = assertTrue(MotionPolicy().damping in 0.8f..1f)
    @Test fun textContrastInEveryNamedPalette() {
        AtelierPalette.entries.forEach { palette -> listOf(false, true).forEach { dark ->
            val scheme = atelierScheme(palette, dark)
            listOf(scheme.primary to scheme.onPrimary, scheme.background to scheme.onBackground,
                scheme.surface to scheme.onSurface, scheme.primaryContainer to scheme.onPrimaryContainer,
                scheme.tertiaryContainer to scheme.onTertiaryContainer).forEach { (background, ink) ->
                val a = background.luminance(); val b = ink.luminance()
                val contrast = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
                assertTrue("${palette.id}/$dark contrast=$contrast", contrast >= 4.5f)
            }
        } }
    }
    @Test fun amoledIsTrulyBlack() {
        val scheme = atelierScheme(AtelierPalette.Moss, true).amoledBackground(true)
        assertEquals(Color.Black, scheme.background); assertEquals(Color.Black, scheme.surface)
    }
    @Test fun palettesAreDistinct() = assertEquals(10, AtelierPalette.entries.filter { it != AtelierPalette.Custom }.map { it.light }.toSet().size)
}