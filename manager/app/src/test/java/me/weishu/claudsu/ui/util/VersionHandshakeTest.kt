package me.weishu.claudsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionHandshakeTest {
    private val oldKernel = KernelInfo(version = 32000, uapiVersion = 8, features = 3)
    private val current = KernelInfo(version = 32740, uapiVersion = 11, features = 9)

    @Test
    fun anOldKernelBlocksTheUpgradeAndKeepsTheBinaries() {
        val handshake = Handshake("1.0.23-test", "1.0.22", oldKernel)
        assertEquals(RootCause.VERSION_MISMATCH, handshake.cause)
        assertTrue(handshake.restricted)
        assertFalse(handshake.mayReplaceBinaries)
        val banner = handshakeBanner(handshake, "t", "version %1\$s uapi %2\$s needs %3\$s kernel %4\$s", "p", "l")
        assertTrue(banner!!.detail.contains("32000"))
        println("HANDSHAKE|old|${handshake.cause}|replace=${handshake.mayReplaceBinaries}|${banner.detail}")
    }

    @Test
    fun matchingHalvesStayOutOfTheRestrictedMode() {
        val handshake = Handshake("1.0.23-test", "1.0.23", current)
        assertEquals(RootCause.OK, handshake.cause)
        assertFalse(handshake.restricted)
        assertTrue(handshake.mayReplaceBinaries)
        assertNull(handshakeBanner(handshake, "t", "d", "p", "l"))
    }

    @Test
    fun anUnreadableKernelIsProtocolRejectedNotUnrooted() {
        val handshake = Handshake("1.0.23-test", "1.0.23", KernelInfo())
        assertEquals(RootCause.PROTOCOL_REJECTED, handshake.cause)
        assertNotEquals(RootCause.SU_FAILED, handshake.cause)
        assertFalse(handshake.mayReplaceBinaries)
        println("HANDSHAKE|unknown|${handshake.cause}")
    }

    @Test
    fun aSilentDaemonIsItsOwnCause() {
        val handshake = Handshake("1.0.23-test", null, current, daemonAnswered = false)
        assertEquals(RootCause.DAEMON_SILENT, handshake.cause)
    }

    @Test
    fun parseReadsWhatDebugInfoPrints() {
        val text = """
            daemon_version: 1.0.23
            version: 32740
            flags: 0x3
            uapi_version: 11
            features: 0x8
        """.trimIndent()
        val info = parseKernelInfo(text)
        assertEquals(32740, info.version)
        assertEquals(11, info.uapiVersion)
        assertEquals(8, info.features)
        assertEquals("1.0.23", parseDaemonVersion(text))
        println("HANDSHAKE|parse|${info.version}/${info.uapiVersion}/${info.features}")
    }

    // Field order mirrors `csud debug info` in the shipped 1.0.28 binary.
    private val report = listOf(
        "daemon_version: 1.0.30-test (uapi: 11)", "version: 32740", "flags: 0x3",
        "uapi_version: 11", "features: 0x8", "lkm: true", "bundled: true",
        "runtime_mode: lkm", "pr_build: false",
    )
    private val ok = ProbeOutput(0, emptyList(), emptyList())

    @Test
    fun completeReportPassesButLastLineOnlyStopsBeforeDeploy() {
        fun run(lines: List<String>): Pair<InstallPreparation, List<String>> {
            val calls = mutableListOf<String>()
            val result = checkInstallPreparation("1.0.28-test", true,
                { calls.add("probe"); parseKernelProbe(ProbeOutput(0, lines, emptyList())) },
                { calls.add("deploy"); ok }, { calls.add("readback"); ok })
            return result to calls
        }
        val (good, successCalls) = run(report)
        assertTrue(good.message, good.ok)
        assertEquals(listOf("probe", "deploy", "readback"), successCalls)
        val (cut, blockedCalls) = run(report.takeLast(1))
        assertEquals("kernel-info", cut.stage)
        assertFalse(cut.ok)
        assertEquals(listOf("probe"), blockedCalls)
    }

    @Test
    fun missingRootDoesNotEvenProbeAndNeverWrites() {
        val result = checkInstallPreparation("1.0.28-test", false,
            { error("unexpected kernel probe") }, { error("unexpected deployment") }, { error("unexpected readback") })
        assertEquals("shell", result.stage)
        assertFalse(result.ok)
        assertEquals(RootCause.SU_FAILED, Handshake("1.0.28-test", suAnswered = false).cause)
    }

    @Test
    fun failedProbeKeepsExitCodeAndStderrEvenWhenStdoutLooksValid() {
        val result = checkInstallPreparation("1.0.28-test", true,
            { parseKernelProbe(ProbeOutput(13, report, listOf("permission denied"))) },
            { error("unexpected deployment") }, { error("unexpected readback") })
        assertEquals("kernel-info", result.stage)
        assertEquals(13, result.code)
        assertTrue(result.detail.contains("permission denied"))
        assertNull(parseKernelProbe(ProbeOutput(0, emptyList(), report)).info.uapiVersion)
    }

    @Test
    fun unknownOldOrForeignProtocolNeverRunsDeployment() {
        for ((driver, uapi, stage) in listOf(Triple(0, 0, "kernel-info"), Triple(32000, 11, "compatibility"),
                Triple(32740, 8, "compatibility"), Triple(32740, 12, "compatibility"))) {
            val result = checkInstallPreparation("1.0.28-test", true,
                { parseKernelProbe(ProbeOutput(0, listOf("version: $driver", "uapi_version: $uapi"), emptyList())) },
                { error("unexpected deployment") }, { error("unexpected readback") })
            assertEquals(stage, result.stage)
            assertFalse(result.ok)
        }
    }

    @Test
    fun deploymentAndReadbackFailuresAreNotReportedAsProtocolErrors() {
        val probe = { parseKernelProbe(ProbeOutput(0, report, emptyList())) }
        val failed = checkInstallPreparation("1.0.28-test", true, probe,
            { ProbeOutput(28, emptyList(), listOf("no space left")) }, { error("unexpected readback") })
        assertEquals("deploy", failed.stage)
        assertEquals(28, failed.code)
        assertTrue(failed.detail.contains("no space left"))
        val mismatch = checkInstallPreparation("1.0.28-test", true, probe, { ok },
            { ProbeOutput(1, emptyList(), listOf("different bytes")) })
        assertEquals("readback", mismatch.stage)
        assertEquals(1, mismatch.code)
        assertFalse(mismatch.ok)
    }

    @Test
    fun onDiskVersionIsIndependentOfTheApkCli() {
        val disk = parseInstalledVersion(ProbeOutput(0, listOf("csud 1.0.22-test (uapi: 11)"), emptyList()))
        assertEquals("1.0.22-test", disk)
        assertEquals(RootCause.USERSPACE_MISMATCH, Handshake("1.0.28-test", disk, current).cause)
        assertNull(parseInstalledVersion(ProbeOutput(0, report, emptyList())))
        assertNull(parseInstalledVersion(ProbeOutput(1, emptyList(), listOf("csud 1.0.28-test"))))
    }

    @Test
    fun versionSuffixesDoNotFakeAMismatch() {
        assertEquals(0, compareVersions("1.0.23-test", "1.0.23"))
        assertEquals(0, compareVersions("v1.0.23", "1.0.23-test"))
        assertTrue(compareVersions("1.0.22", "1.0.23") < 0)
    }
}
