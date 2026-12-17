package me.weishu.claudsu.data.scriptreview

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val repo = ScriptReviewRepository { args -> calls += args; ScriptReviewCommandResult(true, "{}") }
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
