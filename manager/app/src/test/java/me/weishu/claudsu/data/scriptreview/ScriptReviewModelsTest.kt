package me.weishu.claudsu.data.scriptreview

import java.time.ZoneId
import kotlinx.serialization.json.JsonPrimitive
import me.weishu.claudsu.data.consent.ConsentRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptReviewModelsTest {
    private fun request(risk: String = "medium", complete: Boolean = true) = ScriptReviewRequest(
        schema = 1, id = "r1", status = "pending", digest = "a".repeat(64),
        report = ScriptReviewReport(risk = risk, complete = complete),
    )

    @Test fun parsesNestedEvidenceAndPreservesOriginalReportForPreview() {
        val value = ScriptReviewJson.request("""
            {"schema":1,"id":"r1","digest":"abcd","created_at":10,"expires_at":100,"status":"pending",
             "source":{"uid":10023,"pid":42,"chain":[{"uid":10023,"pid":42,"ppid":10,"executable":"/system/bin/sh"}]},
             "execution":{"program":"/system/bin/sh","args":["-c","printf test"],"entry":"inline","cwd":"/data/local/tmp"},
             "report":{"risk":"low","complete":true,"summary":"Prints text","future_field":"retained",
               "targets":[{"kind":"file","value":"/tmp/a"}],"scopes":["file creation"],
               "sources":[{"path":"inline","kind":"inline","digest":"ef","status":"collected","bytes":10}],
               "findings":[{"kind":"write","risk":"low","source":"inline","line":1,"command":"printf test","targets":["/tmp/a"],"scope":"file","reason":"literal output"}],
               "limitations":["runtime not executed"]},"future":true}
        """.trimIndent())
        assertEquals(10023, value.source.uid)
        assertEquals("/system/bin/sh", value.source.chain.single().executable)
        assertEquals(1, value.report.findings.single().line)
        assertEquals("/tmp/a", value.confirmationToken)
        assertTrue(value.reportJson.contains("future_field"))
        assertFalse(value.reportJson.contains("10023"))
        assertTrue(value.canAllow("", false, 99))
        assertFalse(value.canAllow("", false, 100))
    }

    @Test fun unknownAndMissingFieldsAreNeverClassifiedAsSafe() {
        val value = ScriptReviewJson.request("""{"schema":1,"id":"r","digest":"d","status":"pending"}""")
        assertEquals("unknown", value.report.risk)
        assertFalse(value.report.complete)
        assertEquals(-1, value.source.uid)
        assertTrue(value.report.targets.isEmpty())
        assertFalse(value.canAllow("", false, 0))
        assertFalse(value.canAllow("ALLOW", false, 0))
        assertTrue(value.canAllow("ALLOW", true, 0))
        assertFalse(value.allowsTemporary)
        assertTrue(request("new-risk", true).report.requiresAcknowledgement)
        assertTrue(request("low", false).report.requiresAcknowledgement)
    }

    @Test fun directConfirmationOnlySkipsTypingAndNeverAcknowledgement() {
        val high = request("critical").copy(directConfirm = true)
        assertFalse(high.canAllow("", false, 0))
        assertTrue(high.canAllow("", true, 0))
        assertFalse(high.allowsTemporary)
        val typed = high.copy(directConfirm = false)
        assertFalse(typed.canAllow("", true, 0))
        assertTrue(typed.canAllow("ALLOW", true, 0))
    }

    @Test fun individualUnknownFindingCannotBeHiddenByLowOverallRisk() {
        val value = request().copy(report = ScriptReviewReport("low", true,
            findings = listOf(ScriptReviewFinding(risk = "unknown"))))
        assertTrue(value.report.requiresAcknowledgement)
        assertFalse(value.allowsTemporary)
    }

    @Test fun unsupportedSchemaAndNonPendingRecordsAreReadOnly() {
        assertFalse(request().copy(schema = 2).canAllow("ALLOW", true, 0))
        assertFalse(request().copy(status = "allowed").canAllow("ALLOW", true, 0))
        assertFalse(request().copy(digest = "").canAllow("ALLOW", true, 0))
        assertFalse(request().copy(expiresAt = JsonPrimitive(10)).canAllow("", false, 10))
    }

    @Test fun configRetainsBackendStateAndSourcePolicies() {
        val config = ScriptReviewJson.config("""{"enabled":true,"direct_confirm":true,"timeout_secs":90,
            "kernel_supported":true,"kernel_active":false,"kernel_detail":"ioctl refused",
            "source_policies":[{"uid":10023,"policy":"deny"}],"settings_error":"disk unavailable",
            "coverage":["shell payloads"],"limitations":["native binaries are not covered"]}""")
        assertTrue(config.enabled)
        assertFalse(config.kernelActive)
        assertEquals("deny", config.sourcePolicies.single().policy)
        assertEquals("disk unavailable", config.settingsError)
        assertEquals("ioctl refused", config.kernelDetail)
        assertFalse(ScriptReviewJson.config("{}").enabled)
        assertEquals(ScriptReviewStrategy.OFF, ScriptReviewJson.config("{}").effectiveStrategy)
    }

    @Test fun kernelEnabledIsNullableAndDoesNotCollapseIntoBrokerActivity() {
        val absent = ScriptReviewJson.config("{}")
        val unknown = ScriptReviewJson.config("""{"kernel_enabled":null,"kernel_active":true}""")
        assertEquals(null, absent.kernelEnabled)
        assertEquals(ScriptReviewKernelState.UNKNOWN, absent.kernelState)
        assertEquals(null, unknown.kernelEnabled)
        assertEquals(ScriptReviewKernelState.UNKNOWN, unknown.kernelState)
        for ((enabled, active, expected) in listOf(
            Triple(false, false, ScriptReviewKernelState.DISABLED),
            Triple(false, true, ScriptReviewKernelState.UNKNOWN),
            Triple(true, false, ScriptReviewKernelState.BROKER_OFFLINE),
            Triple(true, true, ScriptReviewKernelState.ACTIVE),
        )) {
            val config = ScriptReviewJson.config("""{"kernel_enabled":$enabled,"kernel_active":$active}""")
            assertEquals(enabled, config.kernelEnabled)
            assertEquals(expected, config.kernelState)
        }
    }

    @Test fun strategyIsReadFromTheDaemonAndLegacyConfigsDeriveIt() {
        val observe = ScriptReviewJson.config("""{"enabled":true,"strategy":"observe"}""")
        assertTrue(observe.enabled)
        assertEquals("observe", observe.effectiveStrategy)
        val strict = ScriptReviewJson.config("""{"enabled":true,"strategy":"strict"}""")
        assertEquals(ScriptReviewStrategy.STRICT, strict.effectiveStrategy)
        val legacyOn = ScriptReviewJson.config("""{"enabled":true}""")
        assertEquals(ScriptReviewStrategy.SMART, legacyOn.effectiveStrategy)
        val legacyOff = ScriptReviewJson.config("""{"enabled":false}""")
        assertEquals(ScriptReviewStrategy.OFF, legacyOff.effectiveStrategy)
        val unknown = ScriptReviewJson.config("""{"enabled":true,"strategy":"sideways"}""")
        assertEquals(ScriptReviewStrategy.SMART, unknown.effectiveStrategy)
    }

    @Test fun allowlistAndSystemBypassAreParsedAndMatchAppIds() {
        val config = ScriptReviewJson.config("""{"enabled":true,"strategy":"strict","allowlist":[10123],"allow_system":false}""")
        assertEquals(listOf(10123), config.allowlist)
        assertFalse(config.allowSystem)
        assertTrue(config.whitelists(10123))
        assertTrue(config.whitelists(1010123))
        assertFalse(config.whitelists(10124))
        val defaults = ScriptReviewJson.config("{}")
        assertTrue(defaults.allowlist.isEmpty())
        assertTrue(defaults.allowSystem)
    }

    @Test fun malformedRepliesRemainErrorsInsteadOfEmptySuccess() {
        assertThrows(Exception::class.java) { ScriptReviewJson.requests("not-json") }
        assertThrows(Exception::class.java) { ScriptReviewJson.requests("{}") }
        assertThrows(Exception::class.java) { ScriptReviewJson.request("[]") }
    }

    @Test fun argumentPresentationPreservesEmptyAndQuotedValues() {
        assertEquals(null, ScriptReviewJson.argumentsText(null))
        assertEquals("[]", ScriptReviewJson.argumentsText(emptyList()))
        assertEquals("[0] \"\"", ScriptReviewJson.argumentsText(listOf("")))
        assertEquals("[0] \"a b\"\n[1] \"line\\nnext\"\n[2] \"\\\"quoted\\\"\"",
            ScriptReviewJson.argumentsText(listOf("a b", "line\nnext", "\"quoted\"")))
        assertEquals(emptyList<String>(), ScriptReviewJson.request("""{"execution":{"args":[]}}""").execution.args)
        assertEquals(null, ScriptReviewJson.request("{}").execution.args)
    }

    @Test fun timestampsIncludeReadableLocalTimeAndUnmodifiedUnixSeconds() {
        val value = ScriptReviewJson.timestampText(JsonPrimitive(0), ZoneId.of("Asia/Shanghai"))
        assertTrue(value.startsWith("1970-01-01 08:00:00"))
        assertTrue(value.endsWith("(Unix: 0)"))
        assertEquals("unavailable", ScriptReviewJson.timestampText(JsonPrimitive("unavailable")))
    }

    @Test fun oldPartitionConfirmationDoesNotInventTargetOrRange() {
        val unknown = ConsentRequest.parse("request=1\ntier=T0\ndevice=?\n").single()
        assertEquals("", unknown.target)
        assertEquals("unknown", unknown.range)
        assertEquals("ALLOW", unknown.confirmationToken)
        val lengthOnly = ConsentRequest.parse("request=1\nlength=1024\n").single()
        assertEquals("offset unknown, length 1024", lengthOnly.range)
        val offsetOnly = ConsentRequest.parse("request=1\noffset=4096\n").single()
        assertEquals("offset 4096, length unknown", offsetOnly.range)
    }

    @Test fun partitionAccessCardCarriesReadAndWriteOperations() {
        val write = ConsentRequest.parse("request=1\ntier=T0\ndevice=?\n").single()
        assertEquals("write", write.operation)
        assertEquals(false, write.readOnly)
        assertEquals(true, write.fatal)
        val read = ConsentRequest.parse("request=2\ntier=T0\noperation=read\ndevice=/dev/block/by-name/init_boot_a\npartition=init_boot_a\n").single()
        assertEquals("read", read.operation)
        assertEquals(true, read.readOnly)
        assertEquals(false, read.fatal)
        assertEquals("init_boot_a", read.target)
    }
}
