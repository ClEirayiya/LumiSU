package me.weishu.claudsu.ui.screen.install

import androidx.compose.runtime.Immutable
import me.weishu.claudsu.ui.util.KernelFacts
import me.weishu.claudsu.ui.util.LkmSelection
import me.weishu.claudsu.ui.util.SpoofProbe
import me.weishu.claudsu.ui.util.LsmProbe

@Immutable
internal data class InstallUiState(
    val installMethod: InstallMethod?,
    val lkmSelection: LkmSelection,
    val partitionSelectionIndex: Int,
    val displayPartitions: List<String>,
    val remotePartitionSelectionIndex: Int,
    val remoteDisplayPartitions: List<String>,
    val currentKmi: String,
    val slotSuffix: String,
    val installMethodOptions: List<InstallMethod>,
    val canSelectPartition: Boolean,
    val advancedOptionsShown: Boolean,
    val allowShell: Boolean,
    val enableAdb: Boolean,
    val forceBackup: Boolean,
    val canForceBackup: Boolean,
    val hideBootState: Boolean,
    val susfs: Boolean,
    /** False when the switch must stay locked: no kernel support, or no record that this device ever ran SUSFS. */
    val susfsSupported: Boolean = true,
    /** Non-null when the switch is locked, or when the module is missing after boot. */
    val susfsNote: String? = null,
    /** C4: kernel facts with their sources, null until the probes answer. */
    val kernelFacts: KernelFacts? = null,
    /** What the picked image can do with the boot-state rewrite; null until it was asked. */
    val spoofProbe: SpoofProbe? = null,
    /** True when the payload is remote and cannot be probed before it is downloaded. */
    val spoofRemote: Boolean = false,
    /** The image reports androidboot.* names this build never handled: ask before patching. */
    val spoofNeedsAck: Boolean = false,
    val spoofAcknowledged: Boolean = false,
    /** No command line in the image: the rewrite would silently do nothing. */
    val spoofBlocked: Boolean = false,
    /** The probe answered, or there is nothing to ask (remote payload / switch off). */
    val spoofReady: Boolean = true,
    /** Per-hook answer from `csud lsm probe`; null until it ran. */
    val lsmProbe: LsmProbe? = null,
    /** `Patch with the hooks we have` was pressed for this image. */
    val lsmAccepted: Boolean = false,
)

@Immutable
internal data class InstallScreenActions(
    val onBack: () -> Unit,
    val onSelectMethod: (InstallMethod) -> Unit,
    val onDownloadFile: () -> Unit,
    val onSelectBootImage: () -> Unit,
    val onUploadLkm: () -> Unit,
    val onClearLkm: () -> Unit,
    val onSelectPartition: (Int) -> Unit,
    val onNext: () -> Unit,
    val onAdvancedOptionsClicked: () -> Unit,
    val onSelectAllowShell: (Boolean) -> Unit,
    val onSelectEnableAdb: (Boolean) -> Unit,
    val onSelectForceBackup: (Boolean) -> Unit,
    val onSelectHideBootState: (Boolean) -> Unit,
    val onSelectSusfs: (Boolean) -> Unit,
    /** "Patch with the hooks we have": acknowledge the unknown names and continue. */
    val onConfirmSpoofPartial: () -> Unit = {},
    /** Acknowledge the hooks this build never adapted and continue. */
    val onConfirmLsmPartial: () -> Unit = {},
)
