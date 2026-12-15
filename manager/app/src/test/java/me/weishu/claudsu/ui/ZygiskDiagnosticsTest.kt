package me.weishu.claudsu.ui

import me.weishu.claudsu.ui.screen.zygisk.ModuleReportAvailability
import me.weishu.claudsu.ui.screen.zygisk.ZygiskModule
import me.weishu.claudsu.ui.screen.zygisk.bootDiagnosticRows
import me.weishu.claudsu.ui.screen.zygisk.idleModules
import me.weishu.claudsu.ui.screen.zygisk.runtimeDiagnosticDetails
import me.weishu.claudsu.ui.screen.zygisk.runtimeModuleReport
import me.weishu.claudsu.ui.screen.zygisk.runtimeModules
import me.weishu.claudsu.ui.screen.zygisk.runtimeStatus
import org.junit.Assert.*
import org.junit.Test

/** Pure report interpretation only: no service, native code, process or permission changes. */
class ZygiskDiagnosticsTest {
    @Test fun absentDetailsDoNotMeanSuccessfulEmptyEnumeration() {
        for (detail in listOf(null, "", "monitor_status=stopped")) {
            val report = runtimeModuleReport(runtimeStatus(detail))
            assertEquals(ModuleReportAvailability.Missing, report.availability)
            assertTrue(report.modules.isEmpty())
            assertTrue(idleModules(report, listOf("installed.a", "installed.b")).isEmpty())
        }
    }

    @Test fun anExplicitEmptyArrayIsAKnownEmptyEnumeration() {
        val report = runtimeModuleReport(mapOf("modules_list" to "[]"))
        assertEquals(ModuleReportAvailability.Available, report.availability)
        assertTrue(report.modules.isEmpty())
        assertEquals(listOf("installed.a"), idleModules(report, listOf("installed.a")))
    }

    @Test fun malformedJsonNeverMeansAllInstalledModulesAreUnlisted() {
        for (raw in listOf("", "[", "[{}", "null", "{}", "true", "[] trailing", "[1]")) {
            val report = runtimeModuleReport(mapOf("modules_list" to raw))
            assertEquals(raw, ModuleReportAvailability.Invalid, report.availability)
            assertTrue(raw, report.modules.isEmpty())
            assertTrue(raw, idleModules(report, listOf("installed.a")).isEmpty())
        }
    }

    @Test fun oneBadElementInvalidatesTheWholeComparisonInsteadOfDroppingIt() {
        val report = runtimeModuleReport(mapOf("modules_list" to
            """[{"name":"valid"},{"name":""},{"name":"other"}]"""))
        assertEquals(ModuleReportAvailability.Invalid, report.availability)
        assertTrue(report.modules.isEmpty())
        assertTrue(idleModules(report, listOf("valid", "other")).isEmpty())
    }

    @Test fun knownFieldsMustHaveTheirExpectedJsonTypes() {
        for (raw in listOf(
            """[{"name":12}]""", """[{"name":null}]""", """[{"name":"  "}]""",
            """[{"name":"a","companion":"true"}]""", """[{"name":"a","companion":1}]""",
            """[{"name":"a","companion":null}]""", """[{"name":"a","target":false}]""",
            """[{"name":"a","target":null}]""",
        )) {
            assertEquals(raw, ModuleReportAvailability.Invalid,
                runtimeModuleReport(mapOf("modules_list" to raw)).availability)
        }
    }

    @Test fun optionalFieldsDefaultWithoutClaimingCallbackExecution() {
        val report = runtimeModuleReport(mapOf("modules_list" to """[{"name":"module.a"}]"""))
        assertEquals(ModuleReportAvailability.Available, report.availability)
        assertEquals(listOf(ZygiskModule("module.a", "zygote", false)), report.modules)
    }

    @Test fun validCompanionsTargetsAndUnknownFieldsArePreserved() {
        val report = runtimeModuleReport(mapOf("modules_list" to
            """[{"name":"module.a","target":"app:remote","companion":true,"future_field":42},{"name":"module.b","target":"","companion":false}]"""))
        assertEquals(ModuleReportAvailability.Available, report.availability)
        assertEquals(listOf(ZygiskModule("module.a", "app:remote", true),
            ZygiskModule("module.b", "zygote", false)), report.modules)
    }

    @Test fun validEnumerationComparesInstalledPayloadIdsOnly() {
        val report = runtimeModuleReport(mapOf("modules_list" to """[{"name":"module.a"}]"""))
        assertEquals(listOf("module.b"), idleModules(report, listOf("module.a", "module.b")))
        assertTrue(idleModules(report, emptyList()).isEmpty())
    }

    @Test fun compatibilityProjectionKeepsItsListReturnType() {
        val status = mapOf("modules_list" to """[{"name":"module.a"}]""")
        assertEquals(runtimeModuleReport(status).modules, runtimeModules(status))
        assertTrue(runtimeModules(emptyMap()).isEmpty())
    }

    @Test fun rawMonitorAndDaemonErrorValuesSurviveOrderedDisplayProjection() {
        val status = runtimeStatus("""
            monitor_status=stopped
            monitor_stop_reason=trace_detached=unexpected
            daemon_64_status=failed
            daemon_64_error=connect: Permission denied (os error 13)
            unrelated=ignored
        """.trimIndent())
        assertEquals(listOf(
            "monitor_status" to "stopped",
            "monitor_stop_reason" to "trace_detached=unexpected",
            "daemon_64_status" to "failed",
            "daemon_64_error" to "connect: Permission denied (os error 13)",
        ), runtimeDiagnosticDetails(status))
    }

    @Test fun absentAndBlankErrorFieldsDoNotInventADiagnosis() {
        assertTrue(runtimeDiagnosticDetails(emptyMap()).isEmpty())
        assertTrue(runtimeDiagnosticDetails(mapOf("monitor_stop_reason" to "", "daemon_64_error" to "  ")).isEmpty())
    }

    @Test fun successfulBootAttemptIsANeutralObservation() {
        val rows = bootDiagnosticRows(mapOf("boot_locked" to "1", "boot_attempted" to "1"),
            "Locked", "Attempted", "yes", "no")
        assertEquals(listOf("Locked", "Attempted"), rows.map { it.label })
        assertEquals(listOf("yes", "yes"), rows.map { it.value })
        assertTrue(rows.none { it.problem })
    }

    @Test fun unknownBootFlagsStayRawAndMissingFlagsStayAbsent() {
        val rows = bootDiagnosticRows(mapOf("boot_attempted" to "pending"), "Locked", "Attempted", "yes", "no")
        assertEquals(1, rows.size)
        assertEquals("pending", rows.single().value)
        assertFalse(rows.single().problem)
        assertTrue(bootDiagnosticRows(emptyMap(), "Locked", "Attempted", "yes", "no").isEmpty())
    }

    @Test fun failedDaemonEvidenceDoesNotTurnAttemptFlagIntoTheCause() {
        val rows = bootDiagnosticRows(mapOf("boot_attempted" to "1"), "Locked", "Attempted", "yes", "no")
        assertFalse(rows.single().problem)
        assertEquals(listOf("daemon_64_error" to "EACCES"),
            runtimeDiagnosticDetails(mapOf("daemon_64_error" to "EACCES")))
    }
}
