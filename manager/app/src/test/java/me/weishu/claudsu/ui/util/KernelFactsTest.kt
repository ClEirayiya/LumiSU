package me.weishu.claudsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** C4: every row's value and its stated source, for three kinds of kernel. */
class KernelFactsTest {
    private val loadedCapability = SusfsCapability(
        supported = true, enabledAtBoot = true, moduleLoaded = true, kmi = "android15-6.6",
        featureRaw = "Feature: susfs / Value: 1", moduleRaw = "android15-6.6: loaded",
    )
    private val noSusfs = SusfsCapability(
        supported = false, enabledAtBoot = false, moduleLoaded = false, kmi = "",
        featureRaw = "Feature 'susfs' is not supported by kernel", moduleRaw = "unsupported: x",
    )

    private fun row(facts: KernelFacts, label: String) = facts.rows().first { it.label == label }

    @Test
    fun aHealthyKernelSaysEverythingIsInPlace() {
        val facts = KernelFacts(
            release = "6.6.30-android15-8-g9d0e1f2a3b4c-ab12345678",
            kmi = "android15-6.6",
            gki = true,
            moduleLoaded = true,
            susfs = loadedCapability,
            nomount = NomountStatus("nomount", "nomount", true, "0.4.1", 4, 4, emptyList()),
        )
        assertEquals("android15-6.6", row(facts, "KMI").value)
        assertEquals("yes", row(facts, "GKI").value)
        assertEquals("loaded", row(facts, "LumiSU module").value)
        assertEquals("loaded", row(facts, "SUSFS").value)
        assertEquals("nomount", row(facts, "NoMount").value)
        assertEquals("no repatch needed", row(facts, "Boot / init_boot").value)
        assertEquals(RepatchAdvice.RUNNING, facts.repatch)
        facts.rows().forEach { assertTrue("row ${it.label} has no source", it.source.isNotBlank()) }
    }

    @Test
    fun aKernelWithoutSusfsSaysSoAndStillNamesTheSource() {
        val facts = KernelFacts(
            release = "6.1.57-android14-11-g1111111111",
            kmi = "android14-6.1",
            gki = true,
            moduleLoaded = false,
            susfs = noSusfs,
            nomount = NomountStatus("nomount", "susfs", false, "", null, 9, emptyList()),
        )
        assertEquals("not built in", row(facts, "SUSFS").value)
        assertEquals("susfs (requested nomount)", row(facts, "NoMount").value)
        assertEquals("not loaded", row(facts, "LumiSU module").value)
        assertEquals("repatch required", row(facts, "Boot / init_boot").value)
        assertEquals(RepatchAdvice.REPATCH, facts.repatch)
        assertTrue(row(facts, "SUSFS").source.contains("feature status susfs"))
    }

    @Test
    fun aSupportedButUnloadedModuleIsNotReportedAsLoaded() {
        val facts = KernelFacts(
            release = "6.12.30-android16-5-gabcdef0123",
            kmi = "android16-6.12",
            gki = false,
            moduleLoaded = true,
            susfs = SusfsCapability(
                supported = true, enabledAtBoot = false, moduleLoaded = false, kmi = "android16-6.12",
                featureRaw = "Feature: susfs / Value: 0", moduleRaw = "android16-6.12: not loaded",
            ),
            nomount = null,
        )
        assertEquals("supported, not loaded", row(facts, "SUSFS").value)
        assertEquals("unknown", row(facts, "NoMount").value)
        assertEquals("no", row(facts, "GKI").value)
    }
}
