package me.weishu.claudsu.screenshot

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.suqi8.coui.kmp.squircle.LocalSquircleEnabled
import me.weishu.claudsu.data.identity.DeviceIdentityConfig
import me.weishu.claudsu.data.identity.DeviceIdentityField
import me.weishu.claudsu.data.identity.DeviceIdentityStatus
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.deviceidentity.DeviceIdentityBody
import me.weishu.claudsu.ui.screen.deviceidentity.DeviceIdentityUiState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w320dp-h900dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceIdentityLayoutTest {
    @get:Rule val compose = createComposeRule()

    private fun exercise(skin: UiSkin, fontScale: Float = 1f) {
        val config = DeviceIdentityConfig(model = "User supplied model")
        val snapshot = DeviceIdentityStatus(true, true, config, false, false, "")
        val state = mutableStateOf(DeviceIdentityUiState(draft = config, status = snapshot, busy = false))
        val boxes = mutableMapOf<String, Rect>()
        var density = 1f
        var saves = 0
        var restores = 0
        compose.setContent {
            val physical = LocalDensity.current
            density = physical.density
            LumiSUTheme(
                appSettings = AppSettings(colorMode = ColorMode.LIGHT, keyColor = 0,
                    paletteStyle = PaletteStyle.TonalSpot, colorSpec = ColorSpec.SpecVersion.SPEC_2021),
                uiMode = UiMode.Material, skin = skin,
            ) {
                CompositionLocalProvider(
                    LocalDensity provides Density(physical.density, fontScale),
                    LocalSquircleEnabled provides false,
                    LocalWorkspaceProbe provides { name, modifier ->
                        modifier.onGloballyPositioned {
                            boxes[name] = Rect(it.positionInRoot(), androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))
                        }
                    },
                ) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        DeviceIdentityBody(state.value, { state.value = state.value.copy(draft = it) }, {}, { saves++ }, { restores++ })
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("identity.save").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, saves) }
        compose.runOnIdle { state.value = state.value.copy(draft = DeviceIdentityConfig(fingerprint = "invalid")) }
        compose.onNodeWithTag("identity.save").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("identity.restore").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, restores)
            val panel = boxes.getValue("identity.panel")
            for (field in DeviceIdentityField.entries) {
                val bounds = boxes.getValue("identity.field." + field.name)
                assertTrue("$skin/$field left", bounds.left >= panel.left - 1f)
                assertTrue("$skin/$field right", bounds.right <= panel.right + 1f)
                assertTrue("$skin/$field width", bounds.width > 0f)
            }
            assertTrue(boxes.getValue("identity.save").height >= 48f * density - 1f)
            assertTrue(boxes.getValue("identity.restore").top >= boxes.getValue("identity.save").bottom)
            state.value = state.value.copy(busy = true)
        }
        compose.onNodeWithTag("identity.save").assertIsNotEnabled()
        compose.onNodeWithTag("identity.restore").assertIsNotEnabled()
        compose.runOnIdle {
            state.value = state.value.copy(busy = false, status = snapshot.copy(configured = false, enabled = false,
                propertiesResidual = false, cpuinfoMounted = false, cpuinfoHidden = true,
                cpuinfoRecoveryPending = true, cpuinfoResidual = true, fullyApplied = false))
        }
        compose.onNodeWithTag("identity.restore").performScrollTo().assertIsEnabled()
        compose.onNodeWithTag("identity.residual.warning").assertExists()
        compose.onNodeWithTag("identity.save").assertIsNotEnabled()
    }

    @Test fun classicNarrow320() = exercise(UiSkin.Classic)
    @Test fun couiNarrow320() = exercise(UiSkin.Coui)
    @Test fun classicLargeFont320() = exercise(UiSkin.Classic, 2f)
    @Test fun couiLargeFont320() = exercise(UiSkin.Coui, 2f)
    @Test @Config(qualifiers = "w768dp-h1024dp-xxhdpi")
    fun classicTablet768() = exercise(UiSkin.Classic)
    @Test @Config(qualifiers = "w768dp-h1024dp-xxhdpi")
    fun couiTablet768() = exercise(UiSkin.Coui)
}
