package me.weishu.claudsu.data.identity

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DeviceIdentityRepositoryTest {
    @Test fun failedApplyStillReadsPartialRuntimeAndRetainsCommandError() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val repository = DeviceIdentityRepository(DeviceIdentityTransport { args ->
            calls += args
            if (args.first() == "set") DeviceIdentityCommandResult(124, stderr = "timeout")
            else DeviceIdentityCommandResult(0, identityJson())
        }, Dispatchers.Unconfined)
        val result = repository.saveAndApply(DeviceIdentityConfig(model = "model"))
        assertEquals(listOf("set", "status"), calls.map { it.first() })
        assertFalse(result.commandSucceeded)
        assertEquals(124, (result.commandError as DeviceIdentityCommandException).exitCode)
        assertEquals("timeout", (result.commandError as DeviceIdentityCommandException).detail)
        assertTrue(result.status!!.configured)
        assertFalse(result.status!!.propertiesActive)
    }

    @Test fun restoreRetainsSavedFieldsButReadbackCanBeDisabled() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val repository = DeviceIdentityRepository(DeviceIdentityTransport { args ->
            calls += args
            DeviceIdentityCommandResult(0, if (args.first() == "status") identityJson().replace("\"enabled\":true", "\"enabled\":false") else "")
        }, Dispatchers.Unconfined)
        val result = repository.disable()
        assertEquals(listOf(listOf("disable"), listOf("status")), calls)
        assertTrue(result.commandSucceeded)
        assertEquals("model", result.status!!.config.model)
        assertFalse(result.status!!.enabled)
        assertNull(result.statusError)
    }

    @Test fun successfulExitDoesNotFabricateStatusAfterReadbackFailure() = runBlocking {
        val repository = DeviceIdentityRepository(DeviceIdentityTransport { args ->
            if (args.first() == "status") DeviceIdentityCommandResult(0, "{bad-json}") else DeviceIdentityCommandResult(0)
        }, Dispatchers.Unconfined)
        val result = repository.disable()
        assertTrue(result.commandSucceeded)
        assertNull(result.status)
        assertNotNull(result.statusError)
    }

    @Test fun thrownTransportErrorStillAllowsIndependentReadback() = runBlocking {
        val repository = DeviceIdentityRepository(DeviceIdentityTransport { args ->
            if (args.first() == "disable") throw IllegalStateException("process unavailable")
            DeviceIdentityCommandResult(0, identityJson())
        }, Dispatchers.Unconfined)
        val result = repository.disable()
        assertEquals("process unavailable", result.commandError!!.message)
        assertNotNull(result.status)
    }

    @Test fun failedRestoreStillReadsHiddenAndPendingResiduals() = runBlocking {
        val calls = mutableListOf<String>()
        val json = identityJsonWith("\"cpuinfo_mounted\":false,\"cpuinfo_hidden\":true,\"cpuinfo_recovery_pending\":true," +
            "\"cpuinfo_residual\":true,\"properties_residual\":true,\"fully_applied\":false")
            .replace("\"enabled\":true", "\"enabled\":false")
        val repository = DeviceIdentityRepository(DeviceIdentityTransport { args ->
            calls += args.first()
            if (args.first() == "disable") DeviceIdentityCommandResult(1, stderr = "hidden mount")
            else DeviceIdentityCommandResult(0, json)
        }, Dispatchers.Unconfined)
        val result = repository.disable()
        assertEquals(listOf("disable", "status"), calls)
        assertFalse(result.commandSucceeded)
        assertFalse(result.status!!.cpuinfoActive)
        assertEquals(false, result.status!!.cpuinfoMounted)
        assertEquals(true, result.status!!.cpuinfoHidden)
        assertEquals(true, result.status!!.cpuinfoRecoveryPending)
        assertTrue(result.status!!.hasResidualEffects)
        assertNull(result.statusError)
    }

    @Test fun malformedOptionalReadbackCannotBecomeSuccess() = runBlocking {
        val repository = DeviceIdentityRepository(DeviceIdentityTransport { args ->
            if (args.first() == "status") DeviceIdentityCommandResult(0, identityJsonWith("\"cpuinfo_residual\":null"))
            else DeviceIdentityCommandResult(0)
        }, Dispatchers.Unconfined)
        val result = repository.disable()
        assertTrue(result.commandSucceeded)
        assertNull(result.status)
        assertNotNull(result.statusError)
    }

    @Test fun nonzeroStatusExitIsNotParsedAsSuccess() = runBlocking {
        val repository = DeviceIdentityRepository(DeviceIdentityTransport { DeviceIdentityCommandResult(1, identityJson(), "root denied") }, Dispatchers.Unconfined)
        try {
            repository.status()
            fail("nonzero status must fail")
        } catch (error: DeviceIdentityCommandException) {
            assertEquals(1, error.exitCode)
            assertEquals("root denied", error.detail)
        }
    }
}
