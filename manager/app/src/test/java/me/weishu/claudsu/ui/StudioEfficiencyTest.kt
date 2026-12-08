package me.weishu.claudsu.ui

import me.weishu.claudsu.ui.theme.InterfaceStyle
import me.weishu.claudsu.ui.theme.RefreshWindow
import org.junit.Assert.*
import org.junit.Test

class StudioEfficiencyTest {
    @Test fun oldPreferencesKeepWorkspace() { assertEquals(InterfaceStyle.Workspace, InterfaceStyle.fromId(null)) }
    @Test fun unknownLayoutDoesNotBreakStartup() { assertEquals(InterfaceStyle.Workspace, InterfaceStyle.fromId("deleted")) }
    @Test fun layoutIDsAreStable() { InterfaceStyle.entries.forEach { assertEquals(it, InterfaceStyle.fromId(it.id)) } }
    @Test fun studioIsASeparateSavedLayout() { assertNotEquals(InterfaceStyle.Studio.id, InterfaceStyle.Workspace.id); assertEquals(2, InterfaceStyle.entries.size) }
    @Test fun firstProbeIsNotDelayed() { assertTrue(RefreshWindow().acquire(0)) }
    @Test fun rapidReentryCoalescesWork() {
        val window = RefreshWindow(1500)
        assertTrue(window.acquire(10_000)); assertFalse(window.acquire(10_001)); assertFalse(window.acquire(11_499)); assertTrue(window.acquire(11_500))
    }
    @Test fun explicitRefreshCanBypassTimeWindow() { val window = RefreshWindow(); assertTrue(window.acquire(10)); assertTrue(window.acquire(11, true)) }
    @Test fun monotonicClockResetCannotLockOutRefresh() { val window = RefreshWindow(); assertTrue(window.acquire(1000)); assertTrue(window.acquire(0)) }
    @Test fun coalescedCallDoesNotExtendThrottleForever() {
        val window = RefreshWindow(1500)
        assertTrue(window.acquire(100)); repeat(10) { assertFalse(window.acquire(200L + it * 100)) }; assertTrue(window.acquire(1600))
    }
}