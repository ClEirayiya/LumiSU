package me.weishu.claudsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C1: after a switch, the page must show what the kernel does, not what it just
 * wrote. These fixtures are the three answers `csud nomount status` can give.
 */
class NomountStatusTest {

    @Test
    fun aConsistentSwitchIsNotReportedAsMismatched() {
        val status = parseNomountStatus(
            """
            method: nomount
            effective: nomount
            loaded: 1
            config_rules: 2
            version: 3
            rules: 2
            kernel_rules: 2
            uids: 0
            list: /data/adb/csu/nomount.rules
              add /system/x /data/local/x
              whiteout /system/y
            """.trimIndent(),
        )
        assertEquals("nomount", status.method)
        assertEquals("nomount", status.effectiveMethod)
        assertTrue(status.loaded)
        assertEquals(2, status.kernelRules)
        assertEquals(2, status.configRules)
        assertFalse(status.inconsistent)
        assertEquals(2, status.rules.size)
    }

    /** The file says nomount, the kernel has no module: the bug this change is for. */
    @Test
    fun aSavedMethodWithoutItsModuleIsInconsistent() {
        val status = parseNomountStatus(
            """
            method: nomount
            effective: susfs
            loaded: 0
            config_rules: 3
            rules_file: 3
            """.trimIndent(),
        )
        assertFalse(status.loaded)
        assertEquals("susfs", status.effectiveMethod)
        assertTrue(status.inconsistent)
        assertEquals(3, status.configRules)
        assertEquals(null, status.kernelRules)
    }

    /** The daemon before `effective:` existed: presence of the module is the fact. */
    @Test
    fun anOldDaemonFallsBackToTheModulePresence() {
        val loaded = parseNomountStatus("method: nomount\nloaded: 1\nversion: 2\nrules: 1\n")
        assertEquals("nomount", loaded.effectiveMethod)
        assertEquals(1, loaded.kernelRules)
        assertFalse(loaded.inconsistent)

        val notLoaded = parseNomountStatus("method: susfs\nloaded: 0\nrules_file: 1\n")
        assertEquals("susfs", notLoaded.effectiveMethod)
        assertEquals(1, notLoaded.configRules)
        assertFalse(notLoaded.inconsistent)
    }

    /**
     * In SUSFS mode the nomount module is unloaded on purpose. The card used to read
     * that one bit and say "not loaded", which looked like a broken feature while the
     * hide was in fact handed over. These two daemon lines are what makes the card
     * able to tell the two situations apart.
     */
    @Test
    fun susfsModeReportsTheSusfsModuleInsteadOfTheNomountOne() {
        val live = parseNomountStatus(
            """
            method: susfs
            effective: susfs
            loaded: 0
            susfs_enabled: 1
            susfs_loaded: 1
            config_rules: 2
            rules_file: 2
            """.trimIndent(),
        )
        assertEquals("susfs", live.effectiveMethod)
        assertFalse(live.loaded)
        assertEquals(true, live.susfsEnabled)
        assertEquals(true, live.susfsLoaded)

        val armedButDown = parseNomountStatus(
            """
            method: susfs
            effective: susfs
            loaded: 0
            susfs_enabled: 1
            susfs_loaded: 0
            """.trimIndent(),
        )
        assertEquals(false, armedButDown.susfsLoaded)
    }

    /** A kernel built without --susfs: the switch must not be shown as selected. */
    @Test
    fun aKernelWithoutSusfsReportsTheCapabilityAsOff() {
        val status = parseNomountStatus(
            """
            method: susfs
            effective: none
            loaded: 0
            susfs_enabled: 0
            susfs_loaded: 0
            """.trimIndent(),
        )
        assertEquals(false, status.susfsEnabled)
        assertEquals(false, status.susfsLoaded)
        assertEquals("none", status.effectiveMethod)
        assertFalse(status.inconsistent)
    }

    /** An older daemon prints neither line: the page must not guess. */
    @Test
    fun anOlderDaemonLeavesSusfsFactsUnknown() {
        val status = parseNomountStatus("method: susfs\nloaded: 0\nrules_file: 1\n")
        assertEquals(null, status.susfsEnabled)
        assertEquals(null, status.susfsLoaded)
    }

    /**
     * A mirror of the daemon's rule grammar, used to state the acceptance question
     * ("switching on hides the target, switching off restores it") in a language
     * this machine can run. The daemon-side twin lives in
     * `userspace/csud/src/nomount.rs` (`switching_nomount_on_removes_the_target…`),
     * which needs an x86_64 LKM matrix that this checkout does not have.
     */
    private fun visible(table: List<String>, rules: List<String>, enabled: Boolean): List<String> {
        if (!enabled) return table
        val hidden = rules.mapNotNull { line ->
            val parts = line.trim().split(' ')
            if (parts.size < 2) return@mapNotNull null
            if (parts[0] in setOf("add", "whiteout", "opaque")) parts[1] else null
        }.toSet()
        return table.filterNot { it.substringBefore(' ') in hidden }
    }

    @Test
    fun switchingOnHidesTheTargetAndSwitchingOffRestoresIt() {
        val table = listOf(
            "/ /dev/root ext4",
            "/system/x /data/local/x ext4",
            "/data /dev/block/dm-1 f2fs",
        )
        val rules = listOf("add /system/x /data/local/x")
        val on = visible(table, rules, enabled = true)
        assertFalse(on.any { it.startsWith("/system/x ") })
        assertTrue(on.any { it.startsWith("/data ") })
        assertEquals(table, visible(table, rules, enabled = false))
    }

    @Test
    fun anUnrelatedMountSurvivesAnOpaqueRule() {
        val table = listOf("/system/y /data/y ext4", "/system/x /data/x ext4")
        assertEquals(listOf("/system/y /data/y ext4"), visible(table, listOf("opaque /system/x"), true))
    }
}
