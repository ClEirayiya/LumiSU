package me.weishu.claudsu.data.compatibility

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RootCompatibilityTest {
    private val original = CompatibilitySettings("strict", "ask", "enforce", false, true, true, true, "enforce", "4096", "4096")
    private class MemoryStore : CompatibilityStore {
        override var saved: CompatibilitySettings? = null
        override var enabled = false
    }
    private class Backend(var current: CompatibilitySettings) : CompatibilityBackend {
        val calls = mutableListOf<String>()
        var fail: String? = null
        var keepKernelArmed = false
        var failToClear = false
        private fun call(name: String) { calls += name; if (fail == name) throw IllegalStateException(name) }
        override suspend fun clearSuConfig() { call("clear"); if (!failToClear) current = current.copy(persistedSu = null) }
        override suspend fun zeroBudget(value: String) { call("budget:" + value); current = current.copy(zeroBudget = value, kernelZeroBudget = value) }
        override suspend fun read(): CompatibilitySettings { call("read"); return current }
        override suspend fun script(value: String) { call("script:" + value); current = current.copy(script = value,
            kernelEnabled = if (keepKernelArmed) true else value != "off") }
        override suspend fun block(value: String) { call("block:" + value); current = current.copy(block = value, kernelMode = if (current.security == "enforce" || value in listOf("block", "kill")) "enforce" else "observe") }
        override suspend fun security(value: String) { call("security:" + value); current = current.copy(security = value, kernelMode = if (value == "enforce" || current.block in listOf("block", "kill")) "enforce" else "observe") }
        override suspend fun su(value: Boolean, persist: Boolean) {
            call("su:" + value + ":" + persist)
            current = current.copy(su = value, persistedSu = if (persist) value else current.persistedSu)
        }
    }

    @Test fun openingOnlyReadsAndDoesNotPretendUnknownIsOff() = runBlocking {
        val backend = Backend(original)
        val store = MemoryStore()
        val state = RootCompatibilityController(backend, store).read()
        assertEquals(listOf("read"), backend.calls)
        assertFalse(state.active)
        assertNull(store.saved)
        assertFalse(CompatibilityState().active)
    }

    @Test fun oneActionDisablesAllThreeGatesAndEnablesSu() = runBlocking {
        val backend = Backend(original)
        val store = MemoryStore()
        val state = RootCompatibilityController(backend, store).enable()
        assertTrue(state.active)
        assertEquals(original, store.saved)
        assertEquals(listOf("read", "script:off", "budget:0", "block:off", "security:observe", "su:true:true", "read"), backend.calls)
    }

    @Test fun restorePreservesTemporarySuDisableAndOriginalModes() = runBlocking {
        val backend = Backend(original)
        val store = MemoryStore()
        val controller = RootCompatibilityController(backend, store)
        controller.enable()
        backend.calls.clear()
        val state = controller.restore()
        assertEquals(original, state.current)
        assertNull(store.saved)
        assertFalse(store.enabled)
        assertEquals(listOf("security:enforce", "budget:4096", "block:ask", "script:strict", "su:true:true", "su:false:false", "read"), backend.calls)
    }

    @Test fun restoresAnAbsentSuSettingWithoutSavingOtherFeatures() = runBlocking {
        val backend = Backend(original.copy(persistedSu = null))
        val store = MemoryStore()
        val controller = RootCompatibilityController(backend, store)
        controller.enable()
        controller.restore()
        assertNull(backend.current.persistedSu)
        assertTrue(backend.calls.contains("clear"))
    }

    @Test fun reapplyNeverOverwritesTheOriginalSnapshot() = runBlocking {
        val backend = Backend(original)
        val store = MemoryStore()
        val controller = RootCompatibilityController(backend, store)
        controller.enable()
        backend.current = backend.current.copy(block = "ask")
        assertFalse(controller.read().active)
        controller.enable()
        assertEquals(original, store.saved)
    }

    @Test fun rejectedWriteRollsBackAndNeverMarksEnabled() = runBlocking {
        val backend = Backend(original).apply { fail = "block:off" }
        val store = MemoryStore()
        val controller = RootCompatibilityController(backend, store)
        assertTrue(runCatching { controller.enable() }.isFailure)
        assertEquals(original, backend.current)
        assertNull(store.saved)
        assertFalse(store.enabled)
    }

    @Test fun failedRollbackKeepsRecoverySnapshot() = runBlocking {
        val backend = Backend(original).apply { fail = "read" }
        val store = MemoryStore().apply { saved = original }
        val controller = RootCompatibilityController(backend, store)
        assertTrue(controller.recoveryState().canRestore)
        assertTrue(runCatching { controller.restore() }.isFailure)
        assertEquals(original, store.saved)
    }

    @Test fun disabledBrokerIsNotProofOfDisabledKernelGate() = runBlocking {
        val backend = Backend(original).apply { keepKernelArmed = true }
        val store = MemoryStore()
        assertTrue(runCatching { RootCompatibilityController(backend, store).enable() }.isFailure)
        assertFalse(store.enabled)
        assertFalse(original.copy(script = "off", block = "off", security = "observe", su = true).compatible)
    }

    @Test fun suRollbackFailureStillRestoresEveryGuard() = runBlocking {
        val backend = Backend(original).apply { fail = "su:true:true" }
        val store = MemoryStore()
        val controller = RootCompatibilityController(backend, store)
        assertTrue(runCatching { controller.enable() }.isFailure)
        assertEquals("strict", backend.current.script)
        assertEquals("ask", backend.current.block)
        assertEquals("enforce", backend.current.security)
        assertEquals("4096", backend.current.zeroBudget)
        assertEquals(original, store.saved)
        assertTrue(controller.recoveryState().canRestore)
        assertFalse(store.enabled)
    }

    @Test fun failedClearCannotDiscardTheRecoverySnapshot() = runBlocking {
        val backend = Backend(original.copy(persistedSu = null)).apply { failToClear = true }
        val store = MemoryStore()
        val controller = RootCompatibilityController(backend, store)
        controller.enable()
        assertTrue(runCatching { controller.restore() }.isFailure)
        assertNotNull(store.saved)
    }

    @Test fun restoreReappliesSavedPolicyInsteadOfRecreatingRuntimeDrift() = runBlocking {
        val before = original.copy(kernelMode = "observe", kernelZeroBudget = "0")
        val backend = Backend(before)
        val controller = RootCompatibilityController(backend, MemoryStore())
        controller.enable()
        val restored = controller.restore().current!!
        assertTrue(before.samePolicy(restored))
        assertEquals("enforce", restored.kernelMode)
        assertEquals("4096", restored.kernelZeroBudget)
    }

    @Test fun explicitDenyRulesCannotBeReportedAsFullyCompatible() {
        assertFalse(original.copy(script = "off", block = "off", security = "observe", su = true,
            kernelEnabled = false, kernelMode = "observe", zeroBudget = "0", kernelZeroBudget = "0", deniedRules = 1).compatible)
    }

    @Test fun suWritesOnlyItsOwnPersistedEntry() = runBlocking {
        val commands = mutableListOf<List<String>>()
        val backend = DaemonCompatibilityBackend { args ->
            commands += args
            CompatibilityReply(true, if (args == listOf("feature", "get", "su_compat")) "Value: 0" else "ok")
        }
        backend.su(true, persist = true)
        backend.clearSuConfig()
        assertEquals(listOf(
            listOf("feature", "get", "su_compat"),
            listOf("feature", "set", "su_compat", "1"),
            listOf("feature", "save", "--only", "su_compat"),
            listOf("feature", "save", "--only", "su_compat", "--clear")), commands)
    }

    private fun replies(override: Pair<List<String>, CompatibilityReply>? = null) = DaemonCompatibilityBackend { args ->
        if (override?.first == args) override.second else when (args) {
            listOf("script-review", "config") -> CompatibilityReply(true,
                """{"strategy":"off","kernel_supported":true,"kernel_enabled":false}""")
            listOf("block-guard", "config") -> CompatibilityReply(true, "mode: off\nzero_budget: 0")
            listOf("security", "peek") -> CompatibilityReply(true, "mode: observe\nkernel_mode: observe\nkernel_zero_budget: 0\ndenied_rules: 0\nkernel: ok")
            listOf("feature", "get", "su_compat") -> CompatibilityReply(true, "Value: 1")
            listOf("feature", "get", "--config", "su_compat") -> CompatibilityReply(true, "Not set in config")
            else -> throw AssertionError(args)
        }
    }

    @Test fun strictParsingAcceptsVerifiedCompatibility() = runBlocking { assertTrue(replies().read().compatible) }
    @Test fun commandFailureOrEmptyOutputNeverMeansOff() = runBlocking {
        for (reply in listOf(CompatibilityReply(false, "mode: off", "write refused"), CompatibilityReply(true, ""),
            CompatibilityReply(true, "no output (exit 0)"), CompatibilityReply(true, "mode: off\nmode: ask"))) {
            assertTrue(runCatching { replies(listOf("block-guard", "config") to reply).read() }.isFailure)
        }
    }
    @Test fun unknownKernelReadbackCannotClaimCompatibility() = runBlocking {
        assertTrue(runCatching { replies(listOf("script-review", "config") to CompatibilityReply(true,
            """{"strategy":"off","kernel_supported":true,"kernel_active":false}""")).read() }.isFailure)
        assertTrue(runCatching { replies(listOf("script-review", "config") to CompatibilityReply(true,
            """{"strategy":"off","kernel_supported":false,"kernel_active":false}""")).read() }.isFailure)
    }
    @Test fun unavailableKernelPolicyCannotClaimCompatibility() = runBlocking {
        assertTrue(runCatching { replies(listOf("security", "peek") to CompatibilityReply(true,
            "mode: observe\nkernel: unavailable")).read() }.isFailure)
    }
}
