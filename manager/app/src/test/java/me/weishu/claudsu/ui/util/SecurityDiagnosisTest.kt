package me.weishu.claudsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityDiagnosisTest {

    private val versions = SecurityVersions(app = "1.0.22-test", daemon = "1.0.22")

    @Test
    fun theKernelIsAskedBeforeTheDaemon() {
        // No hooks and no daemon: the answer must be the kernel, because starting the daemon
        // would not help.
        val result = diagnoseSecurity(
            kernelHooks = false,
            daemonAnswered = false,
            daemonKernelOk = null,
            versions = versions,
        )
        println("DIAG|no-hooks|blocker=${result.blocker}|readOnly=${result.readOnly}")
        assertEquals(SecurityBlocker.KERNEL_HOOKS, result.blocker)
        assertTrue(result.readOnly)
    }

    @Test
    fun aSilentDaemonIsNotAVersionProblem() {
        val result = diagnoseSecurity(
            kernelHooks = true,
            daemonAnswered = false,
            daemonKernelOk = null,
            versions = SecurityVersions(app = "1.0.22", daemon = null),
        )
        println("DIAG|daemon|blocker=${result.blocker}|detail=${result.detail}")
        assertEquals(SecurityBlocker.DAEMON, result.blocker)
    }

    @Test
    fun disagreementsAreOnlyReportedOnceBothLayersAnswer() {
        val disagree = diagnoseSecurity(
            kernelHooks = true,
            daemonAnswered = true,
            daemonKernelOk = true,
            versions = SecurityVersions(app = "1.0.22", daemon = "1.0.19"),
        )
        println("DIAG|version|blocker=${disagree.blocker}|versions=${disagree.versions}")
        assertEquals(SecurityBlocker.VERSION, disagree.blocker)

        val agree = diagnoseSecurity(
            kernelHooks = true,
            daemonAnswered = true,
            daemonKernelOk = true,
            versions = versions,
        )
        println("DIAG|ok|blocker=${agree.blocker}|readOnly=${agree.readOnly}")
        assertEquals(SecurityBlocker.NONE, agree.blocker)
        assertFalse(agree.readOnly)
    }

    @Test
    fun theDaemonCanTellUsTheKernelLostItsHooks() {
        val result = diagnoseSecurity(
            kernelHooks = null,
            daemonAnswered = true,
            daemonKernelOk = false,
            versions = versions,
        )
        println("DIAG|daemon-says-no-kernel|blocker=${result.blocker}")
        assertEquals(SecurityBlocker.KERNEL_HOOKS, result.blocker)
    }

    @Test
    fun kallsymsIsReadByNameAndAVersionSuffixIsNotAVersion() {
        assertTrue(parseSecurityKernelHooks("ffff csu_security_guard_module"))
        assertTrue(parseSecurityKernelHooks("ffff csu_security_guard_reboot"))
        assertFalse(parseSecurityKernelHooks("ffff ksys_reboot"))
        assertEquals("1.0.22", normalizedVersion("v1.0.22-test"))
        assertFalse(versionsDisagree("1.0.22-test", "1.0.22"))

        // csud prints its UAPI level after the version; that is not a disagreement, and reading
        // it as one is what made the console read-only on a build whose two halves matched.
        assertEquals("1.0.28", normalizedVersion("1.0.28-test (uapi: 9)"))
        assertFalse(versionsDisagree("1.0.28-test", "1.0.28-test (uapi: 9)"))
        assertFalse(versionsDisagree("1.0.28-test", "1.0.28-test(uapi:9)"))
        assertTrue(versionsDisagree("1.0.28-test (uapi: 9)", "1.0.27-test (uapi: 9)"))
        assertTrue(versionsDisagree("1.0.22", "1.0.21"))
        assertFalse(versionsDisagree("1.0.22", null))
    }
}
