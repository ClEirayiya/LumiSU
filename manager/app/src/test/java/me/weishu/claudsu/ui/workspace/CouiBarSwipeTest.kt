package me.weishu.claudsu.ui.workspace

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A: the sign of the swipe.
 *
 * The owner's direction is "right → next, left → previous", so a positive `dragPx` (to the right)
 * has to add a slot. The previous revision divided with a minus and moved the highlight the wrong
 * way; these cases fail if that sign ever comes back.
 */
class CouiBarSwipeTest {
    private val slot = 100f

    @Test
    fun aFullSlotToTheRightMovesForwardAndToTheLeftMovesBack() {
        assertEquals(1, couiSwipeSteps(dragPx = slot, slotPx = slot, velocityDp = 0f))
        assertEquals(-1, couiSwipeSteps(dragPx = -slot, slotPx = slot, velocityDp = 0f))
    }

    @Test
    fun pastTheHalfLandsOnTheNextItem() {
        assertEquals(1, couiSwipeSteps(dragPx = 51f, slotPx = slot, velocityDp = 0f))
        assertEquals(0, couiSwipeSteps(dragPx = 49f, slotPx = slot, velocityDp = 0f))
        assertEquals(-1, couiSwipeSteps(dragPx = -51f, slotPx = slot, velocityDp = 0f))
    }

    @Test
    fun twoSlotsMoveTwoItems() {
        assertEquals(2, couiSwipeSteps(dragPx = 199f, slotPx = slot, velocityDp = 0f))
        assertEquals(-2, couiSwipeSteps(dragPx = -199f, slotPx = slot, velocityDp = 0f))
    }

    @Test
    fun aShortFlickStillMovesOneItemInItsDirection() {
        assertEquals(1, couiSwipeSteps(dragPx = 10f, slotPx = slot, velocityDp = 500f))
        assertEquals(-1, couiSwipeSteps(dragPx = -10f, slotPx = slot, velocityDp = -500f))
    }

    @Test
    fun aSlowNudgeBelowTheHalfDoesNothing() {
        assertEquals(0, couiSwipeSteps(dragPx = 10f, slotPx = slot, velocityDp = 380f))
        assertEquals(0, couiSwipeSteps(dragPx = -10f, slotPx = slot, velocityDp = -380f))
        assertEquals(0, couiSwipeSteps(dragPx = 0f, slotPx = slot, velocityDp = 0f))
    }

    @Test
    fun anUnmeasuredBarCannotInventAStep() {
        assertEquals(0, couiSwipeSteps(dragPx = 500f, slotPx = 0f, velocityDp = 900f))
    }
}
