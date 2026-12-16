package me.weishu.claudsu.screenshot

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.suqi8.coui.kmp.squircle.LocalSquircleEnabled
import kotlinx.serialization.json.JsonPrimitive
import me.weishu.claudsu.data.scriptreview.ScriptReviewChoice
import me.weishu.claudsu.data.scriptreview.ScriptReviewReport
import me.weishu.claudsu.data.scriptreview.ScriptReviewRequest
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.scriptreview.ScriptReviewCard
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h1000dp-xxhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScriptReviewInteractionTest {
    @get:Rule val rule = createComposeRule()
    private val decisions = mutableListOf<ScriptReviewChoice>()
    private fun show(direct: Boolean, complete: Boolean) {
        val request = ScriptReviewRequest(schema = 1, id = "a".repeat(32), digest = "b".repeat(64),
            status = "pending", expiresAt = JsonPrimitive(200), directConfirm = direct,
            report = ScriptReviewReport(risk = if (complete) "safe" else "unknown", complete = complete))
        rule.setContent {
            CompositionLocalProvider(LocalSquircleEnabled provides false,
                LocalWorkspaceProbe provides { name, modifier -> modifier.testTag(name) }) {
                LumiSUTheme(AppSettings(ColorMode.LIGHT, 0, PaletteStyle.TonalSpot, ColorSpec.SpecVersion.SPEC_2021),
                    uiMode = UiMode.Material, skin = UiSkin.Coui) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        ScriptReviewCard(request, "Fixture app", 100,
                            onAnswer = { choice, _, _, _ -> decisions += choice })
                    }
                }
            }
        }
    }
    @Test fun directConfirmationStillRequiresAnExplicitRiskAcknowledgement() {
        show(direct = true, complete = false)
        assertEquals(emptyList<ScriptReviewChoice>(), decisions)
        rule.onNodeWithTag("review.typed").assertDoesNotExist()
        rule.onNodeWithTag("review.allow_once").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("review.acknowledged").performScrollTo().performClick()
        rule.onNodeWithTag("review.allow_once").performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf(ScriptReviewChoice.ALLOW), decisions)
    }
    @Test fun typedConfirmationIsRequiredWhenDirectModeIsOff() {
        show(direct = false, complete = false)
        rule.onNodeWithTag("review.acknowledged").performScrollTo().performClick()
        rule.onNodeWithTag("review.allow_once").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("review.typed").performScrollTo().performTextInput("ALLOW")
        rule.onNodeWithTag("review.allow_once").performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf(ScriptReviewChoice.ALLOW), decisions)
    }
    @Test fun refuseNeedsNeitherTextNorAcknowledgement() {
        show(direct = false, complete = false)
        rule.onNodeWithTag("review.deny").performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf(ScriptReviewChoice.DENY), decisions)
    }
}
