package me.weishu.claudsu.screenshot

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import kotlinx.serialization.json.JsonPrimitive
import me.weishu.claudsu.data.scriptreview.ScriptReviewConfig
import me.weishu.claudsu.data.scriptreview.ScriptReviewExecution
import me.weishu.claudsu.data.scriptreview.ScriptReviewFile
import me.weishu.claudsu.data.scriptreview.ScriptReviewFinding
import me.weishu.claudsu.data.scriptreview.ScriptReviewReport
import me.weishu.claudsu.data.scriptreview.ScriptReviewRequest
import me.weishu.claudsu.data.scriptreview.ScriptReviewSource
import me.weishu.claudsu.data.scriptreview.ScriptReviewTarget
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.scriptreview.ScriptReviewCard
import me.weishu.claudsu.ui.screen.scriptreview.ScriptReviewPanelBody
import me.weishu.claudsu.ui.screen.scriptreview.ScriptReviewPanelState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import org.junit.Assert.assertEquals
import org.junit.Test

class ScriptReviewRenderTest : RenderTestBase(widthDp = 424, heightDp = 2100) {
    private val request = ScriptReviewRequest(
        schema = 1, id = "fixture", status = "pending", digest = "a".repeat(64),
        source = ScriptReviewSource(kind = "shell-inline", uid = 10023, pid = 83, ppid = 60),
        execution = ScriptReviewExecution(program = "/system/bin/sh", args = listOf("-c", "printf test", ""), entry = "inline"),
        expiresAt = JsonPrimitive(200),
        report = ScriptReviewReport(
            risk = "medium", complete = true, summary = "Creates one configuration file",
            targets = listOf(ScriptReviewTarget("file", "/data/local/tmp/script-review.conf")),
            scopes = listOf("One file in /data/local/tmp"),
            findings = listOf(ScriptReviewFinding("file-write", "medium", "inline", 1,
                "printf test > /data/local/tmp/script-review.conf", listOf("/data/local/tmp/script-review.conf"),
                "The literal redirection names a file, not a block device", "one file")),
            sources = listOf(ScriptReviewFile("inline", "inline", "b".repeat(64), "collected", 54)),
            limitations = listOf("No native program internals were analyzed"),
        ),
    )

    @Composable
    private fun Frame(skin: UiSkin, mode: ColorMode, content: @Composable () -> Unit) {
        LumiSUTheme(
            appSettings = AppSettings(mode, 0, PaletteStyle.TonalSpot, ColorSpec.SpecVersion.SPEC_2021),
            uiMode = UiMode.Material, skin = skin,
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { content() }
        }
    }

    @Test fun everyThemeRendersStructuredFactsWithoutAnswering() {
        var answers = 0
        for (skin in listOf(UiSkin.Classic, UiSkin.FlClash, UiSkin.Coui)) {
            for (mode in listOf(ColorMode.LIGHT, ColorMode.DARK)) {
                paparazzi.snapshot(name = "script_review_${skin.name.lowercase()}_${mode.name.lowercase()}") {
                    Frame(skin, mode) {
                        ScriptReviewCard(request, "Fixture application (UID 10023)", 100L,
                            onAnswer = { _, _, _, _ -> answers++ })
                    }
                }
            }
        }
        assertEquals("Composition must not send consent", 0, answers)
    }

    @Test fun directConfirmationDoesNotAutoAcceptUnknownReports() {
        var answers = 0
        val unknown = request.copy(directConfirm = true, report = ScriptReviewReport(
            risk = "unknown", complete = false, summary = "Dynamic command could not be resolved",
            limitations = listOf("Command substitution requires runtime values")))
        paparazzi.snapshot(name = "script_review_unknown_direct_confirmation") {
            Frame(UiSkin.Coui, ColorMode.DARK) {
                ScriptReviewCard(unknown, "Unresolved source UID 10023", 100L,
                    onAnswer = { _, _, _, _ -> answers++ })
            }
        }
        assertEquals(0, answers)
    }

    @Test fun panelKeepsUnavailableAndInactiveStatesDistinct() {
        var actions = 0
        val state = ScriptReviewPanelState(loading = false, error = "pending: csud unavailable", config = ScriptReviewConfig(
            enabled = true, strategy = "smart", directConfirm = true, kernelSupported = true, kernelActive = false,
            kernelDetail = "ioctl unavailable", coverage = listOf("shell payloads"),
            limitations = listOf("Native executable internals are outside this gate")))
        paparazzi.snapshot(name = "script_review_partial_panel") {
            Frame(UiSkin.Classic, ColorMode.LIGHT) {
                ScriptReviewPanelBody(state, onRefresh = { actions++ }, onStrategy = { actions++ },
                    onDirectConfirm = { actions++ }, onTimeout = { actions++ }, onOpen = { actions++ },
                    onRevoke = { actions++ }, onPolicy = { _, _ -> actions++ })
            }
        }
        assertEquals("Loading settings must not mutate authorization", 0, actions)
    }
}
