package me.weishu.claudsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The daemon prints a flat key/value transcript; these tests pin the parse so a wording change in
 * `csud` fails here instead of quietly rendering an empty panel.
 */
class SecurityConsoleParseTest {

    private val status = """
        mode: enforce
        rules: 2
        events: 5
        drained: 2
        kernel: ok
        rule: module overlayfs 9f2c1a4b5c6d7e8f once
        rule: power reboot - always
    """.trimIndent()

    @Test
    fun theModeAndTheKernelAnswerComeFromTheTranscript() {
        val report = parseSecurityReport(status)
        assertEquals("enforce", report.mode)
        assertTrue(report.enforcing)
        assertTrue(report.kernelOk)
        assertEquals(5, report.events)
        assertEquals(2, report.drained)
        assertNull(report.error)
        println("PARSE|mode=${report.mode}|enforcing=${report.enforcing}|kernel=${report.kernelOk}|rules=${report.rules.size}")
    }

    @Test
    fun eachRuleKeepsItsKindSubjectHashAndOnceFlag() {
        val report = parseSecurityReport(status)
        assertEquals(2, report.rules.size)
        val module = report.rules[0]
        assertEquals("module", module.kind)
        assertEquals("overlayfs", module.subject)
        assertEquals("9f2c1a4b5c6d7e8f", module.hash)
        assertTrue(module.once)
        val power = report.rules[1]
        assertEquals("power", power.kind)
        assertNull(power.hash)
        assertTrue(!power.once)
        println("PARSE|rule0=${module.kind}/${module.subject}/${module.hash}/${module.once}|rule1=${power.kind}/${power.subject}/${power.hash}")
    }

    @Test
    fun aSilentDaemonBecomesAnErrorInsteadOfObserve() {
        val report = parseSecurityReport("")
        assertEquals("observe", report.mode)
        assertTrue(!report.kernelOk)
        assertEquals("no answer from csud", report.error)
    }

    @Test
    fun eventsKeepTheDecisionAndAreNewestFirst() {
        val text = """
            drained: 2
            event: {"at":2000,"kind":"POWER","pid":321,"uid":0,"comm":"sh","target":"reboot","decision":"deny","reason":"not-whitelisted"}
            event: {"at":1000,"kind":"MODULE_LOAD","pid":123,"uid":0,"comm":"insmod","target":"evil","decision":"allow","reason":"whitelisted"}
        """.trimIndent()
        val rows = parseSecurityEvents(text)
        assertEquals(2, rows.size)
        assertEquals(2000L, rows[0].at)
        assertTrue(!rows[0].allow)
        assertEquals("not-whitelisted", rows[0].reason)
        assertEquals("MODULE_LOAD", rows[1].kind)
        assertTrue(rows[1].allow)
        println("PARSE|events=${rows.size}|first=${rows[0].kind}/${rows[0].target}/${rows[0].allow}|second=${rows[1].kind}/${rows[1].target}/${rows[1].allow}")
    }

    @Test
    fun anEmptyPullIsAnEmptyListAndNotAnError() {
        assertTrue(parseSecurityEvents("drained: 0\nevents: 0").isEmpty())
    }
}
