package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.suqi8.coui.kmp.theme.COUITheme
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.FlClashColors
import me.weishu.claudsu.ui.theme.LumiSUTheme
import org.junit.Test

/** Diagnostic: prints the colours each skin actually resolves, so a mismatch is a number not a guess. */
class ThemeProbeTest : RenderTestBase(widthDp = 200, heightDp = 200) {

    @Composable
    private fun Probe(skin: UiSkin, mode: ColorMode, label: String) {
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = mode,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = UiMode.Material,
            skin = skin,
        ) {
            val m3 = MaterialTheme.colorScheme
            println(
                "PROBE $label material{background=${m3.background.value.toString(16)} " +
                    "surface=${m3.surface.value.toString(16)} onBackground=${m3.onBackground.value.toString(16)} " +
                    "onSurface=${m3.onSurface.value.toString(16)} primary=${m3.primary.value.toString(16)} " +
                    "container=${m3.surfaceContainer.value.toString(16)} " +
                    "containerHigh=${m3.surfaceContainerHigh.value.toString(16)} " +
                    "containerHighest=${m3.surfaceContainerHighest.value.toString(16)} " +
                    "containerLow=${m3.surfaceContainerLow.value.toString(16)} " +
                    "containerLowest=${m3.surfaceContainerLowest.value.toString(16)} " +
                    "surfaceBright=${m3.surfaceBright.value.toString(16)}}",
            )
            if (skin == UiSkin.Coui) {
                val c = COUITheme.colorScheme
                println(
                    "PROBE $label coui{background=${c.background.value.toString(16)} " +
                        "backgroundWithCard=${c.backgroundWithCard.value.toString(16)} " +
                        "backgroundTop=${c.backgroundTop.value.toString(16)} " +
                        "card=${c.card.value.toString(16)} labelPrimary=${c.labelPrimary.value.toString(16)} " +
                        "labelSecondary=${c.labelSecondary.value.toString(16)} " +
                        "container4=${c.container4.value.toString(16)} " +
                        "container8=${c.container8.value.toString(16)} " +
                        "container12=${c.container12.value.toString(16)} " +
                        "container16=${c.container16.value.toString(16)} " +
                        "surfaceContainerHighest=${c.surfaceContainerHighest.value.toString(16)} " +
                        "containerTheme=${c.containerTheme.value.toString(16)} " +
                        "labelTheme=${c.labelTheme.value.toString(16)} " +
                        "primary=${c.primary.value.toString(16)} " +
                        "divider=${c.divider.value.toString(16)} " +
                        "labelOnColor=${c.labelOnColor.value.toString(16)} " +
                        "onPrimary=${c.onPrimary.value.toString(16)} " +
                        "error=${c.error.value.toString(16)} " +
                        "errorTextBg=${c.errorTextBg.value.toString(16)}}",
                )
            }
            // The numbers above are the evidence; this chart is the same evidence in pixels.
            // An earlier version painted nothing but `m3.background`, and five of the six
            // snapshots came out as blank single-colour frames — the auditor flagged them as
            // fake evidence, correctly.
            val swatches = mutableListOf("background" to m3.background, "primary" to m3.primary)
            swatches += "secondary" to m3.secondary
            swatches += "tertiary" to m3.tertiary
            swatches += "error" to m3.error
            if (skin == UiSkin.Coui) {
                val c = COUITheme.colorScheme
                swatches += "coui.card" to c.card
                swatches += "coui.containerTheme" to c.containerTheme
                swatches += "coui.labelTheme" to c.labelTheme
            }
            androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().background(m3.background)) {
                swatches.forEach { (name, colour) ->
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .background(colour),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        androidx.compose.material3.Text(
                            text = "$name  ${colour.toArgb().toUInt().toString(16)}",
                            modifier = Modifier.padding(start = 12.dp),
                            color = if (colour.luminance() > 0.5f) Color.Black else Color.White,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun materialDark() = paparazzi.snapshot(name = "probe_material_dark") { Probe(UiSkin.Classic, ColorMode.DARK, "material-dark") }

    @Test
    fun couiDark() = paparazzi.snapshot(name = "probe_coui_dark") { Probe(UiSkin.Coui, ColorMode.DARK, "coui-dark") }

    @Test
    fun couiLight() = paparazzi.snapshot(name = "probe_coui_light") { Probe(UiSkin.Coui, ColorMode.LIGHT, "coui-light") }

    /**
     * The FlClash seed is a packed `Color`, unwrapped to an `Int` when it is stored in settings.
     * A wrong unwrap shows up as a wrong hue, so print every step of the chain rather than the
     * final colour alone.
     */
    @Test
    fun flClashSeedChain() {
        val packed = FlClashColors.DefaultPrimary.value
        val stock = AppSettings(
            colorMode = ColorMode.DARK,
            keyColor = 0,
            paletteStyle = PaletteStyle.TonalSpot,
            colorSpec = ColorSpec.SpecVersion.SPEC_2021,
        )
        println("SEED DefaultPrimary.value=0x${packed.toString(16)} toInt=${packed.toInt().toHex()} " +
            "Color(int)=${Color(packed.toInt())} literal=${Color(0xFF007AFF.toInt())} " +
            "settings=${stock.flClashSeed.toHex()} Color(settings)=${Color(stock.flClashSeed)}")
        paparazzi.snapshot(name = "probe_flclash_dark") { Probe(UiSkin.FlClash, ColorMode.DARK, "flclash-dark") }
    }

    private fun Int.toHex(): String = "0x" + this.toUInt().toString(16)
}
