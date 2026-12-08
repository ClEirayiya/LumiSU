package me.weishu.claudsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B: the console edits the daemon's files and then reads them back.
 *
 * These cases are the acceptance the owner asked for: the same call is denied before the whitelist
 * entry, allowed after it, and a "once" entry is gone after it has been used. Nothing here talks to
 * a device; [MapIo] is the three files.
 */
class SecurityConsoleTest {
    private class MapIo(
        val files: MutableMap<String, String> = mutableMapOf(),
    ) : SecurityIo {
        override fun read(name: String): String? = files[name]
        override fun write(name: String, text: String): Boolean {
            files[name] = text
            return true
        }
        override fun append(name: String, line: String): Boolean {
            files[name] = (files[name] ?: "") + line + "\n"
            return true
        }
    }

    private val caller = Caller(uid = 10123, pid = 4242, packageName = "com.example.mod", comm = "modprobe")
    private val module = "/data/local/tmp/evil.ko"
    private val hash = "9f2c" + "0".repeat(60)

    private fun console(io: MapIo = MapIo()): Pair<SecurityConsole, MapIo> =
        SecurityConsole(io) to io

    @Test
    fun theSameCallIsDeniedThenAllowedThenDeniedAgainAfterTheRuleIsRemoved() {
        val (console, io) = console()
        io.write(SECURITY_RULES_FILE, "[]\n")
        io.write(SECURITY_MODE_FILE, "enforce\n")

        val before = console.snapshot().decide(EventKind.MODULE_LOAD, caller, module, hash)
        println("CONSOLE|before|allow=${before.allow}|reason=${before.reason}")
        assertFalse("an unlisted module must be refused in enforce mode", before.allow)

        val rule = PolicyRule(EventKind.MODULE_LOAD, module, hash, allow = true)
        val afterAdd = console.addRule(rule)
        val after = afterAdd.decide(EventKind.MODULE_LOAD, caller, module, hash)
        println("CONSOLE|after_add|rules=${afterAdd.rules.size}|allow=${after.allow}|reason=${after.reason}")
        assertTrue("the whitelisted module must be allowed", after.allow)
        assertTrue("the rule must be in the file the console reads back", io.files[SECURITY_RULES_FILE]!!.contains(module))

        val afterRemove = console.removeRule(rule)
        val again = afterRemove.decide(EventKind.MODULE_LOAD, caller, module, hash)
        println("CONSOLE|after_remove|rules=${afterRemove.rules.size}|allow=${again.allow}")
        assertFalse(again.allow)
    }

    @Test
    fun aOnceRuleAllowsOneCallAndThenDisappears() {
        val (console, io) = console()
        io.write(SECURITY_MODE_FILE, "enforce\n")
        console.addRule(PolicyRule(EventKind.POWER, "reboot", null, allow = true, once = true))

        val first = console.snapshot().decide(EventKind.POWER, caller, "reboot", null)
        println("CONSOLE|once_first|allow=${first.allow}|consumed=${first.consumed?.once}")
        assertTrue(first.allow)
        assertEquals("the decision must hand the rule back so the daemon can delete it", true, first.consumed?.once)

        // Consumption: the caller removes exactly the rule the decision returned.
        first.consumed?.let { console.removeRule(it) }
        val second = console.snapshot().decide(EventKind.POWER, caller, "reboot", null)
        println("CONSOLE|once_second|allow=${second.allow}|rules=${console.snapshot().rules.size}")
        assertFalse("a consumed once rule must not allow a second time", second.allow)
    }

    @Test
    fun theModeIsWrittenThenReadBack() {
        val (console, io) = console()
        val written = console.setMode(SecurityMode.ENFORCE)
        println("CONSOLE|mode|file=${io.files[SECURITY_MODE_FILE]!!.trim()}|mode=${written.mode}|healthy=${written.modeHealthy}")
        assertEquals("enforce", io.files[SECURITY_MODE_FILE]!!.trim())
        assertEquals(SecurityMode.ENFORCE, written.mode)
        assertTrue(written.modeHealthy)

        io.write(SECURITY_MODE_FILE, "banana\n")
        val broken = console.snapshot()
        assertFalse("an unparsable mode file must be reported", broken.modeHealthy)
        assertEquals("observe is the safe fallback", SecurityMode.OBSERVE, broken.mode)
    }

    @Test
    fun aCorruptRulesFileFailsOpenAndSaysSo() {
        val (console, io) = console()
        io.write(SECURITY_MODE_FILE, "enforce\n")
        io.write(SECURITY_RULES_FILE, "{not a list")

        val snapshot = console.snapshot()
        val decision = snapshot.decide(EventKind.MODULE_LOAD, caller, module, hash)
        println("CONSOLE|corrupt|healthy=${snapshot.rulesHealthy}|allow=${decision.allow}|reason=${decision.reason}")
        assertFalse(snapshot.rulesHealthy)
        assertTrue("an unreadable policy must fail open", decision.allow)
        assertEquals("policy-unavailable", decision.reason)
    }

    @Test
    fun clearingTheAuditKeepsTheRulesAndTheMode() {
        val (console, io) = console()
        io.write(SECURITY_MODE_FILE, "enforce\n")
        console.addRule(PolicyRule(EventKind.POWER, "poweroff", null))
        console.record(
            SecurityEvent(
                atMillis = 1_700_000_000_000,
                kind = EventKind.POWER,
                pid = 42,
                uid = 10123,
                packageName = "com.example.mod",
                exe = "/system/bin/reboot",
                sha256 = null,
                target = "reboot",
                decision = Decision(allow = false, reason = "no-rule"),
            ),
        )
        assertTrue(console.snapshot().events.isNotEmpty())

        val cleared = console.clearAudit()
        println("CONSOLE|clear|events=${cleared.events.size}|rules=${cleared.rules.size}|mode=${cleared.mode}")
        assertTrue(cleared.events.isEmpty())
        assertEquals(1, cleared.rules.size)
        assertEquals(SecurityMode.ENFORCE, cleared.mode)
    }

    @Test
    fun eventsComeBackNewestFirstAndRoundTripEveryField() {
        val (console, io) = console()
        io.write(SECURITY_MODE_FILE, "observe\n")
        val first = SecurityEvent(
            atMillis = 1_000, kind = EventKind.MODULE_LOAD, pid = 1, uid = 0,
            packageName = null, exe = "/system/bin/insmod", sha256 = hash,
            target = "evil.ko", decision = Decision(allow = false, reason = "no-rule"),
        )
        val second = first.copy(atMillis = 2_000, target = "other.ko", kind = EventKind.POWER)
        console.record(first)
        console.record(second)

        val events = console.snapshot().events
        println("CONSOLE|events|count=${events.size}|first=${events.first().target}|at=${events.first().atMillis}")
        assertEquals(2, events.size)
        assertEquals(2_000, events.first().atMillis)
        assertEquals("other.ko", events.first().target)
        assertEquals(hash, events.last().sha256)
        assertEquals("/system/bin/insmod", events.last().exe)
    }

    @Test
    fun aModuleRuleWithoutAHashAndARuleWithoutASubjectAreRejected() {
        val (console, _) = console()
        runCatching { console.addRule(PolicyRule(EventKind.MODULE_LOAD, module, null)) }
            .onSuccess { error("a module rule without a hash was accepted") }
        runCatching { console.addRule(PolicyRule(EventKind.POWER, "  ", null)) }
            .onSuccess { error("a rule without a subject was accepted") }
        assertNull(console.snapshot().rules.firstOrNull())
    }
}
