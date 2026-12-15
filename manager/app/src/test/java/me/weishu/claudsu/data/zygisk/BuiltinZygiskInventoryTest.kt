package me.weishu.claudsu.data.zygisk

import me.weishu.claudsu.ui.screen.zygisk.ModuleReportAvailability
import me.weishu.claudsu.ui.screen.zygisk.idleModules
import me.weishu.claudsu.ui.screen.zygisk.installedPayloadInventory
import me.weishu.claudsu.ui.screen.zygisk.providerInventoryRow
import me.weishu.claudsu.ui.screen.zygisk.runtimeModuleReport
import org.junit.Assert.*
import org.junit.Test

/** Pure display projection of the read-only diagnostics inventory. */
class BuiltinZygiskInventoryTest {
    @Test fun absentProviderInventoryIsUnavailableNotNone() {
        val row = providers(emptyMap())
        assertEquals("Providers", row.label)
        assertEquals("Unavailable", row.value)
        assertFalse(row.problem)
    }

    @Test fun anExplicitEmptyProviderInventoryIsKnownEmpty() {
        for (raw in listOf("", "   ")) {
            val row = providers(mapOf("providers" to raw))
            assertEquals("None", row.value)
            assertFalse(row.problem)
        }
    }

    @Test fun anyProviderErrorOverridesEvenAPresentStaleValue() {
        for (value in listOf("", "old.provider")) {
            for (error in listOf("", "unavailable")) {
                val row = providers(mapOf("providers" to value, "providers_error" to error))
                assertEquals("Unavailable", row.value)
                assertFalse(row.problem)
            }
        }
    }

    @Test fun successfulProviderNamesRetainTheExistingConflictIndicator() {
        val row = providers(mapOf("providers" to "provider.a provider.b"))
        assertEquals("provider.a provider.b", row.value)
        assertTrue(row.problem)
    }

    @Test fun missingInstalledInventoryCannotBeCompared() {
        assertNull(installedPayloadInventory(emptyMap()))
        assertNull(installedPayloadInventory(mapOf("installed_error" to "unavailable")))
    }

    @Test fun anyInstalledErrorOverridesAPresentStaleValue() {
        for (value in listOf("", "old.payload")) {
            for (error in listOf("", "unavailable")) {
                assertNull(installedPayloadInventory(mapOf("installed" to value, "installed_error" to error)))
            }
        }
    }

    @Test fun anExplicitEmptyInstalledInventoryIsKnownEmpty() {
        assertEquals(emptyList<String>(), installedPayloadInventory(mapOf("installed" to "")))
        assertEquals(emptyList<String>(), installedPayloadInventory(mapOf("installed" to "   ")))
    }

    @Test fun validInstalledInventoryKeepsOrderAndOnlyComparesAvailableReports() {
        val inventory = installedPayloadInventory(mapOf("installed" to "payload.a  payload.b "))!!
        assertEquals(listOf("payload.a", "payload.b"), inventory)
        val report = runtimeModuleReport(mapOf("modules_list" to """[{"name":"payload.a"}]"""))
        assertEquals(ModuleReportAvailability.Available, report.availability)
        assertEquals(listOf("payload.b"), idleModules(report, inventory))
        assertTrue(idleModules(runtimeModuleReport(emptyMap()), inventory).isEmpty())
    }

    private fun providers(diagnostics: Map<String, String>) =
        providerInventoryRow(diagnostics, "Providers", "None", "Unavailable")
}
