package me.weishu.claudsu.data.scriptreview

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class ScriptReviewRepositoryTest {
    private fun request(risk: String = "low", complete: Boolean = true) = ScriptReviewRequest(
        schema = 1, id = "r'; touch /tmp/not-executed #", digest = "a".repeat(64), status = "pending",
        report = ScriptReviewReport(risk = risk, complete = complete),
    )

    @Test fun quotesEveryArgumentAndRejectsNul() {
        assertEquals("'it'\\''s'", ScriptReviewCommand.quote("it's"))
        assertEquals("'/tmp/a b' 'script-review' 'show' 'a'\\''; echo x #'",
            ScriptReviewCommand.render("/tmp/a b", listOf("show", "a'; echo x #")))
        assertThrows(IllegalArgumentException::class.java) { ScriptReviewCommand.quote("a\u0000b") }
    }

    @Test fun readsNeverFetchContentsOrRecordAnAnswer() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val repo = ScriptReviewRepository { args ->
            calls += args
            ScriptReviewCommandResult(true, if (args.first() == "config") "{}" else "[]")
        }
        repo.pending(); repo.history(); repo.grants(); repo.config()
        assertEquals(listOf("pending", "history", "grants", "config"), calls.map { it.first() })
        assertFalse(calls.any { it.first() in setOf("answer", "content") })
    }

    @Test fun brokerRepairIsAnExplicitCommand() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val repo = ScriptReviewRepository { args ->
            calls += args
            ScriptReviewCommandResult(true, "{}")
        }
        repo.ensureDaemon()
        assertEquals(listOf(listOf("ensure")), calls)
    }

    @Test fun allowOnceBindsRequestAndDigestWithoutCreatingAGrant() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val repo = ScriptReviewRepository { args -> calls += args; ScriptReviewCommandResult(true, "{}") }
        val value = request()
        repo.answer(value, ScriptReviewChoice.ALLOW)
        assertEquals(listOf(listOf("answer", value.id, "allow", value.digest)), calls)
        repo.answer(value, ScriptReviewChoice.TEMPORARY, seconds = 300)
        assertEquals(listOf("answer", value.id, "temporary", value.digest, "--seconds", "300"), calls.last())
    }

    @Test fun highOrIncompleteReportsCannotReceiveTemporaryGrants() {
        val calls = mutableListOf<List<String>>()
        val repo = ScriptReviewRepository { args -> calls += args; ScriptReviewCommandResult(true, "{}") }
        for (value in listOf(request("high"), request("unknown"), request("low", false))) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { repo.answer(value, ScriptReviewChoice.TEMPORARY, acknowledged = true, typed = "ALLOW") }
            }
        }
        assertEquals(0, calls.size)
    }

    @Test fun explicitDirectConfirmationRetainsAckArgument() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val repo = ScriptReviewRepository { args -> calls += args; ScriptReviewCommandResult(true, "{}") }
        repo.answer(request("critical").copy(directConfirm = true), ScriptReviewChoice.ALLOW, acknowledged = true)
        assertEquals("--acknowledged", calls.single().last())
    }

    @Test fun timeoutBoundsMatchTheDaemon() {
        val calls = mutableListOf<List<String>>()
        val repo = ScriptReviewRepository { args -> calls += args; ScriptReviewCommandResult(true, "{}") }
        runBlocking { repo.setTimeout(5); repo.setTimeout(120) }
        assertEquals(listOf(listOf("config", "timeout_secs=5"), listOf("config", "timeout_secs=120")), calls)
        for (seconds in listOf(0, 1, 4, 121)) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.setTimeout(seconds) } }
        }
        assertEquals(2, calls.size)
    }

    @Test fun strategySelectionUsesTheExplicitConfigCommandAndRejectsUnknownValues() {
        val calls = mutableListOf<List<String>>()
        val repo = ScriptReviewRepository { args ->
            calls += args
            val strategy = args[1].substringAfter("=")
            val enabled = strategy != ScriptReviewStrategy.OFF
            ScriptReviewCommandResult(true, """{"strategy":"$strategy","enabled":$enabled,"kernel_enabled":$enabled,"kernel_active":$enabled}""")
        }
        runBlocking {
            repo.setStrategy(ScriptReviewStrategy.OFF)
            repo.setStrategy(ScriptReviewStrategy.OBSERVE)
            repo.setStrategy(ScriptReviewStrategy.SMART)
            repo.setStrategy(ScriptReviewStrategy.STRICT)
        }
        assertEquals(listOf(
            listOf("config", "strategy=off"), listOf("config", "strategy=observe"),
            listOf("config", "strategy=smart"), listOf("config", "strategy=strict")), calls)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.setStrategy("allow-all") } }
        assertEquals(4, calls.size)
    }

    @Test fun offRequiresAnExplicitConsistentKernelShutdownReadback() {
        val invalid = listOf(
            "{}",
            "not-json",
            """{"strategy":"strict","enabled":true,"kernel_enabled":false}""",
            """{"strategy":"off","enabled":true,"kernel_enabled":false}""",
            """{"strategy":"off","enabled":false,"kernel_active":false}""",
            """{"strategy":"off","enabled":false,"kernel_enabled":null,"kernel_active":false}""",
            """{"strategy":"off","enabled":false,"kernel_enabled":true,"kernel_active":false}""",
            """{"strategy":"off","enabled":false,"kernel_enabled":false,"kernel_active":true}""",
            """{"strategy":"off","enabled":false,"kernel_enabled":false,"settings_error":"ioctl failed"}""",
        )
        for (reply in invalid) {
            val repo = ScriptReviewRepository { ScriptReviewCommandResult(true, reply) }
            assertThrows(reply, IOException::class.java) { runBlocking { repo.setStrategy(ScriptReviewStrategy.OFF) } }
        }
    }

    @Test fun confirmedOffOnlyChangesScriptReviewAndKeepsLegacySetter() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val repo = ScriptReviewRepository { args ->
            calls += args
            ScriptReviewCommandResult(true, """{"strategy":"off","enabled":false,"kernel_enabled":false,"kernel_active":false}""")
        }
        repo.setStrategy(ScriptReviewStrategy.OFF)
        repo.setEnabled(false)
        assertEquals(listOf(listOf("config", "strategy=off"), listOf("config", "enabled=0")), calls)
    }

    @Test fun enablingRejectsAReceiptForADifferentStrategy() {
        val repo = ScriptReviewRepository {
            ScriptReviewCommandResult(true, """{"strategy":"smart","enabled":true,"kernel_enabled":true}""")
        }
        assertThrows(IOException::class.java) { runBlocking { repo.setStrategy(ScriptReviewStrategy.STRICT) } }
        runBlocking { repo.setEnabled(true) }
    }

    @Test fun failedUpdateStillReadsActualStateAndRetainsTheOperationError() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val repo = ScriptReviewRepository { args ->
            calls += args
            when {
                args.size > 1 -> ScriptReviewCommandResult(false, "", "disable ioctl failed")
                args == listOf("config") -> ScriptReviewCommandResult(true,
                    """{"strategy":"off","enabled":false,"kernel_enabled":true,"kernel_active":false}""")
                else -> ScriptReviewCommandResult(true, "[]")
            }
        }
        val state = repo.readback { repo.setStrategy(ScriptReviewStrategy.OFF) }
        assertEquals(ScriptReviewStrategy.OFF, state.config?.strategy)
        assertEquals(ScriptReviewKernelState.BROKER_OFFLINE, state.config?.kernelState)
        assertTrue(state.error.orEmpty().contains("disable ioctl failed"))
        assertEquals(listOf(listOf("config", "strategy=off"), listOf("config"),
            listOf("pending"), listOf("history"), listOf("grants")), calls)
    }

    @Test fun failedConfigRefreshReturnsUnknownAndKeepsIndependentReadResults() = runBlocking {
        val repo = ScriptReviewRepository { args ->
            if (args.first() == "config") ScriptReviewCommandResult(false, "", "config unreadable")
            else if (args.first() == "pending") ScriptReviewCommandResult(false, "", "pending unreadable")
            else ScriptReviewCommandResult(true, "[]")
        }
        val state = repo.readback { throw IOException("update failed") }
        assertNull(state.config)
        assertNull(state.pending)
        assertEquals(emptyList<ScriptReviewRequest>(), state.history)
        assertEquals(emptyList<ScriptReviewGrant>(), state.grants)
        assertTrue(state.error.orEmpty().contains("operation: update failed"))
        assertTrue(state.error.orEmpty().contains("config: config unreadable"))
        assertTrue(state.error.orEmpty().contains("pending: pending unreadable"))
    }

    @Test fun unconfirmedSuccessfulSetterStillRefreshesAndReportsFailure() = runBlocking {
        val repo = ScriptReviewRepository { args ->
            ScriptReviewCommandResult(true, if (args.first() == "config")
                """{"strategy":"off","enabled":false,"kernel_enabled":null}""" else "[]")
        }
        val state = repo.readback { repo.setStrategy(ScriptReviewStrategy.OFF) }
        assertEquals(ScriptReviewKernelState.UNKNOWN, state.config?.kernelState)
        assertTrue(state.error.orEmpty().contains("kernel shutdown is not confirmed"))
    }

    @Test fun cancellationIsNotReportedAsAnUpdateOrReadFailure() {
        val calls = mutableListOf<List<String>>()
        val repo = ScriptReviewRepository { args -> calls += args; ScriptReviewCommandResult(true, "[]") }
        assertThrows(CancellationException::class.java) {
            runBlocking { repo.readback { throw CancellationException("cancelled") } }
        }
        assertTrue(calls.isEmpty())
        val cancelling = ScriptReviewRepository { throw CancellationException("cancelled read") }
        assertThrows(CancellationException::class.java) { runBlocking { cancelling.readback() } }
    }

    @Test fun whitelistCommandsUseAppIdsAndValidateArguments() {
        val calls = mutableListOf<List<String>>()
        val repo = ScriptReviewRepository { args -> calls += args; ScriptReviewCommandResult(true, "{}") }
        runBlocking {
            repo.whitelistAdd(1010123)
            repo.whitelistAdd(10123)
            repo.whitelistRemove(10123)
            repo.setAllowSystem(false)
            repo.setAllowSystem(true)
        }
        assertEquals(listOf(
            listOf("config", "allowlist=+10123"),
            listOf("config", "allowlist=+10123"),
            listOf("config", "allowlist=-10123"),
            listOf("config", "allow_system=0"),
            listOf("config", "allow_system=1"),
        ), calls)
        for (uid in listOf(0, -1, 1000, 1027, 2000)) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.whitelistAdd(uid) } }
        }
        assertEquals(5, calls.size)
    }

    @Test fun invalidPoliciesTimeoutsAndFailuresAreNotSilent() {
        val repo = ScriptReviewRepository { ScriptReviewCommandResult(false, "", "daemon refused") }
        assertThrows(IOException::class.java) { runBlocking { repo.pending() } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.setTimeout(121) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.sourcePolicy(0, "allow") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.sourcePolicy(-1, "ask") } }
    }
}
