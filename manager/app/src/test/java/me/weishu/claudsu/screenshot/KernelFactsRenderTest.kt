package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.util.KernelFacts
import me.weishu.claudsu.ui.util.NomountStatus
import me.weishu.claudsu.ui.util.SusfsCapability
import me.weishu.claudsu.ui.workspace.KernelFactsPanel
import org.junit.Test

/**
 * C4: three kernels, three install pages. The panel is the part of the page that claims
 * what the kernel can do, so it is rendered on its own against the same fixtures the
 * pure test asserts - a row that changes without its source changing would show up here.
 */
class KernelFactsRenderTest : RenderTestBase(widthDp = 424, heightDp = 900) {
    private enum class Case(val tag: String) { Loaded("a"), Repatch("b"), ModuleOnly("c") }

    private fun facts(case: Case): KernelFacts = when (case) {
        Case.Loaded -> KernelFacts(
            release = "6.6.30-android15-8-g9d0e1f2a3b4c-ab12345678",
            kmi = "android15-6.6",
            gki = true,
            moduleLoaded = true,
            susfs = SusfsCapability(
                supported = true,
                enabledAtBoot = true,
                moduleLoaded = true,
                kmi = "android15-6.6",
                featureRaw = "Feature: susfs / Value: 1",
                moduleRaw = "android15-6.6: loaded",
            ),
            nomount = NomountStatus(
                method = "nomount",
                effectiveMethod = "nomount",
                loaded = true,
                version = "0.4.1",
                kernelRules = 12,
                configRules = 12,
                rules = List(12) { "add /system/x$it /data/y$it" },
            ),
        )
        Case.Repatch -> KernelFacts(
            release = "6.1.57-android14-11-g1111111111-ab22222222",
            kmi = "android14-6.1",
            gki = true,
            moduleLoaded = false,
            susfs = SusfsCapability(
                supported = false,
                enabledAtBoot = false,
                moduleLoaded = false,
                kmi = "android14-6.1",
                featureRaw = "Feature 'susfs' is not supported by kernel",
                moduleRaw = "unsupported: not built",
            ),
            nomount = NomountStatus(
                method = "nomount",
                effectiveMethod = "susfs",
                loaded = false,
                version = "0.4.1",
                kernelRules = null,
                configRules = 9,
                rules = List(9) { "whiteout /system/z$it" },
            ),
        )
        Case.ModuleOnly -> KernelFacts(
            release = "6.12.30-android16-5-gabcdef0123-ab33333333",
            kmi = "android16-6.12",
            gki = false,
            moduleLoaded = true,
            susfs = SusfsCapability(
                supported = true,
                enabledAtBoot = false,
                moduleLoaded = false,
                kmi = "android16-6.12",
                featureRaw = "Feature: susfs / Value: 0",
                moduleRaw = "android16-6.12: not loaded",
            ),
            nomount = null,
        )
    }

    @Test
    fun threeKernels() {
        for (case in Case.entries) {
            val facts = facts(case)
            paparazzi.at(424, 900)
            paparazzi.snapshot(name = "install_facts_${case.tag}_w424") {
                LumiSUTheme(
                    appSettings = AppSettings(
                        colorMode = ColorMode.DARK,
                        keyColor = 0,
                        paletteStyle = PaletteStyle.TonalSpot,
                        colorSpec = ColorSpec.SpecVersion.SPEC_2021,
                    ),
                    uiMode = UiMode.Material,
                    skin = UiSkin.Coui,
                ) {
                    Column(
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        KernelFactsPanel(facts)
                    }
                }
            }
            println("FACTS|install_facts_${case.tag}_w424|" + facts.rows().joinToString(";") { row -> row.label + "=" + row.value + " <- " + row.source })
        }
    }
}
