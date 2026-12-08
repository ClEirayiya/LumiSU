package me.weishu.claudsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D1 / D2: the decision table, the script resolver and the audit line.
 *
 * The five audit samples at the bottom are the ones quoted in the report; they are
 * produced by [SecurityEvent.toJson], not typed by hand, so the format cannot drift
 * from what the daemon writes.
 */
class SecurityPolicyTest {
    private val moduleHash = "9f2c8d1e4b6a0f3c5e7d9b1a2c4e6f8091a3b5c7d9e1f3a5b7c9d1e3f5a7b9c1"

    private fun caller(
        uid: Int = 10123,
        pid: Int = 4312,
        comm: String? = "insmod",
        pkg: String? = "com.example.mod",
        exe: String? = "/data/app/~~x/lib/arm64/libx.so",
    ) = Caller(uid = uid, pid = pid, packageName = pkg, exe = exe, sha256 = moduleHash, comm = comm)

    @Test
    fun aWhitelistedModuleLoadedWithTheRightHashIsAllowed() {
        val rules = listOf(PolicyRule(EventKind.MODULE_LOAD, "vendor_dlkm_foo", moduleHash, allow = true))
        val d = decide(EventKind.MODULE_LOAD, caller(), "vendor_dlkm_foo", moduleHash, rules, policyHealthy = true)
        assertTrue(d.allow)
        assertEquals("whitelisted", d.reason)
    }

    @Test
    fun theSameNameWithAnotherHashIsDenied() {
        val rules = listOf(PolicyRule(EventKind.MODULE_LOAD, "vendor_dlkm_foo", moduleHash, allow = true))
        val d = decide(EventKind.MODULE_LOAD, caller(), "vendor_dlkm_foo", "deadbeef", rules, policyHealthy = true)
        assertFalse(d.allow)
        assertEquals("not-whitelisted", d.reason)
    }

    @Test
    fun anUnlistedModuleFromAnAppIsDeniedAndSaysWhy() {
        val d = decide(EventKind.MODULE_LOAD, caller(), "vendor_dlkm_foo", moduleHash, emptyList(), policyHealthy = true)
        assertFalse(d.allow)
        assertEquals("not-whitelisted", d.reason)
    }

    @Test
    fun aSystemComponentIsAllowedEvenWhenThePolicyIsBroken() {
        val init = caller(uid = 0, pid = 1, comm = "init", pkg = null, exe = "/system/bin/init")
        val d = decide(EventKind.POWER, init, "reboot", null, emptyList(), policyHealthy = false)
        assertTrue(d.allow)
        assertEquals("policy-unavailable", d.reason)

        val d2 = decide(EventKind.POWER, init, "reboot", null, emptyList(), policyHealthy = true)
        assertTrue(d2.allow)
        assertEquals("system", d2.reason)
    }

    @Test
    fun anAppCallingRebootWithoutARuleIsDenied() {
        val app = caller(uid = 10456, comm = "sh", pkg = "com.example.backup", exe = "/system/bin/sh")
        val d = decide(EventKind.POWER, app, "com.example.backup", null, emptyList(), policyHealthy = true)
        assertFalse(d.allow)
        assertEquals("not-whitelisted", d.reason)
    }

    @Test
    fun aTemporaryAllowIsConsumedAndTheNextCallIsDeniedAgain() {
        val once = PolicyRule(EventKind.POWER, "com.example.backup", allow = true, once = true)
        val app = caller(uid = 10456, comm = "sh", pkg = "com.example.backup", exe = "/system/bin/sh")
        val first = decide(EventKind.POWER, app, "com.example.backup", null, listOf(once), policyHealthy = true)
        assertTrue(first.allow)
        assertEquals("allowed-once", first.reason)
        assertEquals(once, first.consumed)

        val second = decide(EventKind.POWER, app, "com.example.backup", null, emptyList(), policyHealthy = true)
        assertFalse(second.allow)
    }

    @Test
    fun aDenyRuleBeatsAnAllowRuleForTheSameSubject() {
        val rules = listOf(
            PolicyRule(EventKind.MODULE_LOAD, "foo", null, allow = true),
            PolicyRule(EventKind.MODULE_LOAD, "foo", null, allow = false),
        )
        val d = decide(EventKind.MODULE_LOAD, caller(), "foo", moduleHash, rules, policyHealthy = true)
        assertFalse(d.allow)
        assertEquals("denied-by-rule", d.reason)
    }

    @Test
    fun observeModeRecordsTheWouldBeDecisionAndBlocksNothing() {
        val d = decide(
            EventKind.MODULE_LOAD, caller(), "foo", moduleHash, emptyList(),
            policyHealthy = true, mode = SecurityMode.OBSERVE,
        )
        assertTrue(d.allow)
        assertEquals("observed:not-whitelisted", d.reason)
    }

    // ---- D2 script resolution -------------------------------------------------------

    private val files = mutableMapOf(
        "/system/bin/reboot" to "",
        "/data/local/tmp/backup.sh" to "#!/system/bin/sh\nreboot\n",
    )

    @Test
    fun aBareCommandIsResolvedThroughPathAndAScriptKeepsItsInterpreter() {
        val call = resolveScript(
            command = "reboot",
            pathDirs = listOf("/system/bin", "/system/xbin"),
            exists = { it in files },
            readFirstLine = { files[it]?.lineSequence()?.firstOrNull() },
        )!!
        assertEquals("/system/bin/reboot", call.script)
        assertNull(call.interpreter)

        val script = resolveScript(
            command = "/data/local/tmp/backup.sh",
            pathDirs = emptyList(),
            exists = { it in files },
            readFirstLine = { files[it]?.lineSequence()?.firstOrNull() },
        )!!
        assertEquals("/data/local/tmp/backup.sh", script.script)
        assertEquals("/system/bin/sh", script.interpreter)
    }

    @Test
    fun anUnknownCommandResolvesToNothingInsteadOfAGuess() {
        assertNull(
            resolveScript("nope", listOf("/system/bin"), exists = { it in files }, readFirstLine = { null }),
        )
    }

    // ---- audit ---------------------------------------------------------------------

    @Test
    fun anAuditLineSurvivesARoundTripThroughItsJson() {
        val event = SecurityEvent(
            atMillis = 1_764_000_000_123,
            kind = EventKind.MODULE_LOAD,
            pid = 4312,
            uid = 10123,
            packageName = "com.example.mod",
            exe = "/data/app/~~x/lib/arm64/libx.so",
            sha256 = moduleHash,
            target = "vendor_dlkm_foo",
            decision = Decision(allow = false, reason = "not-whitelisted"),
        )
        val parsed = SecurityEvent.parse(event.toJson())!!
        assertEquals(event, parsed)
        assertTrue(event.toJson().startsWith("{\"at\":1764000000123,\"kind\":\"MODULE_LOAD\""))
    }

    @Test
    fun fiveSamplesCoverAllowDenySystemOnceAndAScript() {
        val samples = listOf(
            SecurityEvent(
                1_764_000_000_123, EventKind.MODULE_LOAD, 4312, 10123, "com.example.mod",
                "/data/app/~~x/lib/arm64/libx.so", moduleHash, "vendor_dlkm_foo",
                Decision(allow = false, reason = "not-whitelisted"),
            ),
            SecurityEvent(
                1_764_000_000_456, EventKind.POWER, 990, 0, null, "/system/bin/init", null, "reboot",
                Decision(allow = true, reason = "system"),
            ),
            SecurityEvent(
                1_764_000_000_789, EventKind.MODULE_LOAD, 4500, 10087, "com.example.app",
                "/data/local/tmp/x.ko", moduleHash, "claudsu",
                Decision(allow = true, reason = "whitelisted"),
            ),
            SecurityEvent(
                1_764_000_001_012, EventKind.POWER, 4611, 10456, "com.example.backup",
                "/data/local/tmp/backup.sh", null, "reboot",
                Decision(allow = true, reason = "allowed-once"), interpreter = "/system/bin/sh",
            ),
            SecurityEvent(
                1_764_000_001_345, EventKind.POWER, 4700, 10500, "com.example.tool",
                "/system/bin/sh", null, "poweroff",
                Decision(allow = false, reason = "observed:not-whitelisted"), interpreter = "/system/bin/sh",
            ),
        )
        val lines = samples.map { it.toJson() }
        lines.forEach { line ->
            val parsed = SecurityEvent.parse(line)
            assertTrue("line did not parse: $line", parsed != null)
            assertTrue(line.contains("\"reason\":"))
        }
        assertEquals(5, lines.distinct().size)
        assertTrue(lines[3].contains("\"interp\":\"/system/bin/sh\""))
        val (allows, denies) = summarize(samples.mapNotNull { SecurityEvent.parse(it.toJson()) })
        assertEquals(3, allows)
        assertEquals(2, denies)
    }

    @Test
    fun aCorruptLineIsSkippedInsteadOfBreakingTheList() {
        assertNull(SecurityEvent.parse("not json"))
        assertNull(SecurityEvent.parse("{\"kind\":\"NOPE\"}"))
        val events = listOf(
            SecurityEvent(
                2L, EventKind.POWER, 1, 0, null, null, null, "reboot", Decision(true, "system"),
            ),
            SecurityEvent(
                1L, EventKind.POWER, 2, 0, null, null, null, "reboot", Decision(true, "system"),
            ),
        )
        assertEquals(listOf(2L, 1L), events.newestFirst().map { it.atMillis })
    }
}
