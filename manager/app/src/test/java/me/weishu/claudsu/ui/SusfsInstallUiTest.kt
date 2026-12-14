package me.weishu.claudsu.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import me.weishu.claudsu.ui.screen.install.InstallMethod
import me.weishu.claudsu.ui.screen.install.InstallScreenActions
import me.weishu.claudsu.ui.screen.install.InstallUiState
import me.weishu.claudsu.ui.util.LkmSelection
import me.weishu.claudsu.ui.util.resolveSusfsInstallCapability
import me.weishu.claudsu.ui.workspace.InstallManagerWarning
import me.weishu.claudsu.ui.workspace.SusfsInstallOption
import me.weishu.claudsu.ui.workspace.WorkspaceInstallBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rUS-w400dp-h900dp", application = android.app.Application::class)
class SusfsInstallUiTest {
    @get:Rule val rule = createComposeRule()

    private fun state(enabled: Boolean = true) = InstallUiState(
        installMethod = null,
        lkmSelection = LkmSelection.KmiNone,
        partitionSelectionIndex = 0,
        displayPartitions = emptyList(),
        remotePartitionSelectionIndex = 0,
        remoteDisplayPartitions = emptyList(),
        currentKmi = "android15-6.6",
        slotSuffix = "_a",
        installMethodOptions = listOf(InstallMethod.SelectFile(summary = null)),
        canSelectPartition = false,
        advancedOptionsShown = false,
        allowShell = false,
        enableAdb = false,
        forceBackup = false,
        canForceBackup = false,
        hideBootState = false,
        susfs = false,
        susfsSupported = enabled,
    )

    @Test
    fun firstInstallSwitchAcceptsInputWithoutAnyRuntimeOrLegacyState() {
        val capability = resolveSusfsInstallCapability(listOf("android15-6.6"), "android15-6.6")
        var callbacks = 0
        rule.setContent {
            var checked by remember { mutableStateOf(false) }
            MaterialTheme {
                Column {
                    SusfsInstallOption(state(capability.canOfferSwitch).copy(susfs = checked)) {
                        checked = it
                        callbacks++
                    }
                    Text("selected=$checked")
                }
            }
        }
        rule.onNodeWithText("SUSFS").assertIsEnabled().performClick()
        rule.onNodeWithText("selected=true").assertExists()
        assertEquals(1, callbacks)
    }

    @Test
    fun unsupportedTargetDoesNotInvokeTheToggleCallback() {
        var callbacks = 0
        rule.setContent {
            MaterialTheme { SusfsInstallOption(state(false)) { callbacks++ } }
        }
        rule.onNodeWithText("SUSFS").assertIsNotEnabled().performClick()
        assertEquals(0, callbacks)
    }

    @Test
    fun warningConfirmationDismissesAndRecompositionDoesNotReopenIt() {
        val version = mutableIntStateOf(0)
        rule.setContent {
            MaterialTheme {
                Text("frame=${version.intValue}")
                InstallManagerWarning()
            }
        }
        rule.onNodeWithText("Manager notice").assertExists()
        rule.onNodeWithText("I understand").performClick()
        rule.onNodeWithText("Manager notice").assertDoesNotExist()
        rule.runOnIdle { version.intValue++ }
        rule.onNodeWithText("frame=1").assertExists()
        rule.onNodeWithText("Manager notice").assertDoesNotExist()
    }

    @Test
    fun dismissedWarningStaysDismissedAcrossSavedStateRestoration() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent { MaterialTheme { InstallManagerWarning() } }
        rule.onNodeWithText("I understand").performClick()
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Manager notice").assertDoesNotExist()
    }

    @Test
    fun aRestoredCheckedChoiceCanBeTurnedOffWhenTheAssetQueryFails() {
        var callbacks = 0
        rule.setContent {
            var checked by remember { mutableStateOf(true) }
            MaterialTheme {
                Column {
                    SusfsInstallOption(state(false).copy(susfs = checked)) {
                        checked = it
                        callbacks++
                    }
                    Text("selected=$checked")
                }
            }
        }
        rule.onNodeWithText("SUSFS").assertIsEnabled().performClick()
        rule.onNodeWithText("selected=false").assertExists()
        assertEquals(1, callbacks)
        rule.onNodeWithText("SUSFS").assertIsNotEnabled()
    }

    @Test
    fun warningCloseAlsoDismissesWithoutNavigatingOrInstalling() {
        rule.setContent { MaterialTheme { InstallManagerWarning() } }
        rule.onNodeWithText("Close").performClick()
        rule.onNodeWithText("Manager notice").assertDoesNotExist()
    }

    @Test
    fun patchFormNoLongerContainsPersistentManagerWarnings() {
        val actions = InstallScreenActions(
            onBack = {}, onSelectMethod = {}, onDownloadFile = {}, onSelectBootImage = {},
            onUploadLkm = {}, onClearLkm = {}, onSelectPartition = {}, onNext = {},
            onAdvancedOptionsClicked = {}, onSelectAllowShell = {}, onSelectEnableAdb = {},
            onSelectForceBackup = {}, onSelectHideBootState = {}, onSelectSusfs = {},
        )
        rule.setContent {
            MaterialTheme { WorkspaceInstallBody(state(), actions, remember { SnackbarHostState() }) }
        }
        rule.onNodeWithText("Manager notice").assertDoesNotExist()
        rule.onNodeWithText("Known issue (1.0.23)").assertDoesNotExist()
        rule.onNodeWithText("This manager and its protection", substring = true).assertDoesNotExist()
    }
}
