package me.weishu.claudsu.ui

import me.weishu.claudsu.ui.component.bottombar.NavigationPosition
import org.junit.Assert.*
import org.junit.Test

class NavigationPositionTest {
    @Test fun newAndUnknownPreferencesUseAuto() {
        for (value in listOf(null, "", "start", "end", "unknown", "RIGHT")) {
            assertEquals(NavigationPosition.Auto, NavigationPosition.fromValue(value))
        }
    }

    @Test fun storedValuesAreStableRatherThanOrdinals() {
        assertEquals(listOf("auto", "bottom", "left", "right"), NavigationPosition.entries.map { it.value })
        NavigationPosition.entries.forEach { assertEquals(it, NavigationPosition.fromValue(it.value)) }
    }

    @Test fun automaticUsesCurrentWindowWidthWithAnInclusive600DpBoundary() {
        val expected = mapOf(320f to NavigationPosition.Bottom, 599f to NavigationPosition.Bottom,
            600f to NavigationPosition.Left, 840f to NavigationPosition.Left, 1200f to NavigationPosition.Left)
        expected.forEach { (width, position) -> assertEquals("width=$width", position, NavigationPosition.Auto.resolve(width)) }
    }

    @Test fun manualPlacementIsNotOverriddenByWindowSize() {
        listOf(320f, 600f, 840f, 1200f).forEach { width ->
            listOf(NavigationPosition.Bottom, NavigationPosition.Left, NavigationPosition.Right).forEach { position ->
                assertEquals(position, position.resolve(width))
            }
        }
    }

    @Test fun onlyPhysicalSidesAreRails() {
        assertFalse(NavigationPosition.Auto.isRail)
        assertFalse(NavigationPosition.Bottom.isRail)
        assertTrue(NavigationPosition.Left.isRail)
        assertTrue(NavigationPosition.Right.isRail)
    }
}
