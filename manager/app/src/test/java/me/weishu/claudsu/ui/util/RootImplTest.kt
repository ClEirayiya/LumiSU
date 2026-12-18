package me.weishu.claudsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The module page used to hide itself behind "Magisk detected" whenever
 * `which magisk` happened to succeed — and it also did so when the shell never
 * came up, because "cannot tell" and "Magisk" were the same boolean. These
 * fixtures pin the three answers apart: a real Magisk, no implementation at all,
 * and the probe having no usable evidence.
 */
class RootImplTest {

    private fun decide(
        csud: Boolean = false,
        ksud: Boolean = false,
        apd: Boolean = false,
        magisk: Boolean = false,
        version: String? = null,
        shell: Boolean = true,
    ) = rootImplFrom(csud, ksud, apd, magisk, version, shell)

    @Test
    fun ourOwnDaemonOutvotesAStrayMagiskOnPath() {
        assertEquals(RootImpl.LumiSU, decide(csud = true, magisk = true, version = "25.2:MAGISK"))
    }

    @Test
    fun kernelSuAndAPatchAreNamed() {
        assertEquals(RootImpl.KernelSU, decide(ksud = true))
        assertEquals(RootImpl.APatch, decide(apd = true))
    }

    @Test
    fun aMagiskVersionStringIsTheProof() {
        assertEquals(RootImpl.Magisk, decide(magisk = true, version = "25.2:MAGISK"))
        assertEquals(RootImpl.Magisk, decide(magisk = true, version = "MAGISK"))
    }

    @Test
    fun aShimThatOnlySatisfiesWhichIsNotMagisk() {
        // A file named magisk was found, but it answered nothing usable: a stale
        // shim, or a module shipping its own script under that name. This used to
        // hide the whole module page behind a Magisk conflict notice.
        assertEquals(RootImpl.Unknown, decide(magisk = true, version = null))
        assertEquals(RootImpl.Unknown, decide(magisk = true, version = "not a version"))
    }

    @Test
    fun aDeadShellIsUnknownNotMagisk() {
        assertEquals(RootImpl.Unknown, decide(shell = false))
    }

    @Test
    fun defaultManagerIdentityIsLumiSuRegardlessOfProbe() {
        for (observed in RootImpl.entries) {
            assertEquals(RootImpl.LumiSU, managerRootImpl(observed, compatibilityMode = false))
            assertEquals(observed, managerRootImpl(observed, compatibilityMode = true))
        }
    }

    @Test
    fun aPlainSuIsNone() {
        assertEquals(RootImpl.None, decide())
    }
}
