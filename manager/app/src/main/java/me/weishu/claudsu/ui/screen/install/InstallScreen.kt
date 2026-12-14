package me.weishu.claudsu.ui.screen.install

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.dropUnlessResumed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.weishu.claudsu.R
import me.weishu.claudsu.getKernelVersion
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.component.choosekmidialog.ChooseKmiDialog
import me.weishu.claudsu.ui.component.dialog.DownloadDialog
import me.weishu.claudsu.ui.component.dialog.rememberLoadingDialog
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.navigation3.Route
import me.weishu.claudsu.ui.screen.flash.FlashIt
import me.weishu.claudsu.ui.util.LkmSelection
import me.weishu.claudsu.ui.util.BootTargetLayout
import me.weishu.claudsu.ui.util.getBootTargetLayout
import me.weishu.claudsu.ui.util.KernelFacts
import me.weishu.claudsu.ui.util.RunningKernel
import me.weishu.claudsu.ui.util.SusfsCapability
import me.weishu.claudsu.ui.util.SusfsInstallCapability
import me.weishu.claudsu.ui.util.getSusfsSupportedKmis
import me.weishu.claudsu.ui.util.resolveSusfsInstallCapability
import me.weishu.claudsu.ui.util.parseNomountStatus
import me.weishu.claudsu.ui.util.runNomount
import me.weishu.claudsu.ui.util.getCurrentKmi
import me.weishu.claudsu.ui.util.probeSusfsCapability
import me.weishu.claudsu.ui.util.isAbDevice
import me.weishu.claudsu.ui.util.probeRemoteBootPartitions
import me.weishu.claudsu.ui.util.probeSpoofImage
import me.weishu.claudsu.ui.util.probeSpoofKernel
import me.weishu.claudsu.ui.util.SpoofProbe
import me.weishu.claudsu.ui.util.stageInstallInput
import me.weishu.claudsu.ui.util.probeLsmHooks
import me.weishu.claudsu.ui.util.LsmProbe
import top.yukonga.miuix.kmp.basic.SnackbarHostState as MiuixSnackbarHostState

@Composable
fun InstallScreen() {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val snackbarHost = remember { SnackbarHostState() }
    val miuixSnackbarHost = remember { MiuixSnackbarHostState() }
    val uiMode = LocalUiMode.current
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    var probeJob by remember { mutableStateOf<Job?>(null) }
    val loadingDialog = rememberLoadingDialog()

    var installMethod by rememberSaveable { mutableStateOf<InstallMethod?>(null) }
    var downloadDialogShown by rememberSaveable { mutableStateOf(false) }
    var remotePartitions by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var remotePartitionSelectionIndex by rememberSaveable { mutableIntStateOf(0) }
    var lkmSelection by rememberSaveable { mutableStateOf<LkmSelection>(LkmSelection.KmiNone) }
    val showChooseKmiDialog = rememberSaveable { mutableStateOf(false) }
    var advancedOptionsShown by rememberSaveable { mutableStateOf(false) }
    var allowShell by rememberSaveable { mutableStateOf(false) }
    var enableAdb by rememberSaveable { mutableStateOf(false) }
    var forceBackup by rememberSaveable { mutableStateOf(false) }
    // Baked into the patched image, not a runtime switch: the kernel rewrites the
    // boot state before init reads the command line, so this only takes effect
    // after flashing and rebooting.
    var hideBootState by rememberSaveable { mutableStateOf(false) }
    // Same shape as hideBootState but for a different reason: SUSFS itself is a
    // module we load at boot, and the kernel has to know before userspace starts,
    // so the choice is written into csu_config and locked from then on.
    var susfs by rememberSaveable { mutableStateOf(false) }
    // The boot-state rewrite is decided here and locked into the image, so the image has to be
    // asked first what it can do: an androidboot.* name this build never learned stays visible,
    // and a missing command line means the rewrite cannot happen at all.
    var spoofProbe by remember { mutableStateOf<SpoofProbe?>(null) }
    var spoofProbedSource by remember { mutableStateOf<String?>(null) }
    var spoofRemote by remember { mutableStateOf(false) }
    var spoofAcknowledged by rememberSaveable { mutableStateOf(false) }
    // The boot-state rewrite is patched in with LSM hooks that the kernel has to actually
    // register. A kernel that registers them under a name this build never learned keeps the
    // hook but gets no patch; that is a decision for the owner, not something to discover at boot.
    var lsmProbe by remember { mutableStateOf<LsmProbe?>(null) }
    var lsmAccepted by rememberSaveable { mutableStateOf(false) }

    val currentKmi by produceState(initialValue = "") { value = getCurrentKmi() }
    // The action and the banner must use the same observation rather than a cached fallback shell.
    val handshake = me.weishu.claudsu.ui.workspace.rememberHandshake()
    // Offer an in-place write only under the same measured prerequisites as prepareInstall().
    // A missing disk CLI is repairable with existing root; it is not itself an old kernel.
    val directInstallReady = handshake?.mayReplaceBinaries == true
    val isAbDevice by produceState(initialValue = false) { value = isAbDevice() }
    val isGkiDevice by produceState(initialValue = false) { value = getKernelVersion().isGKI() }

    // Runtime facts are diagnostics only. A stock/old kernel (and a missing legacy
    // toggle) cannot describe the LKM/config that this APK will put in a new image.
    val susfsCapability by produceState<SusfsCapability?>(initialValue = null) { value = probeSusfsCapability() }
    val susfsSupportedKmis by produceState<List<String>?>(initialValue = null) { value = getSusfsSupportedKmis() }
    fun resolveSusfsTarget() = resolveSusfsInstallCapability(
        supportedKmis = susfsSupportedKmis,
        targetKmi = susfsInstallTargetKmi(installMethod, lkmSelection, currentKmi),
        customModule = lkmSelection is LkmSelection.LkmUri,
    )
    val susfsInstallCapability = resolveSusfsTarget()
    val susfsSupported = susfsInstallCapability.canOfferSwitch
    val susfsTargetNote = when (susfsInstallCapability.state) {
        SusfsInstallCapability.State.BUNDLED_SUPPORTED -> stringResource(
            R.string.install_susfs_target_supported, susfsInstallCapability.targetKmi.orEmpty(),
        )
        SusfsInstallCapability.State.CUSTOM_REQUIRES_CHECK -> stringResource(R.string.install_susfs_custom_pending)
        SusfsInstallCapability.State.TARGET_UNRESOLVED -> stringResource(R.string.install_susfs_target_pending)
        SusfsInstallCapability.State.UNSUPPORTED -> stringResource(
            R.string.install_susfs_target_unsupported, susfsInstallCapability.targetKmi ?: "—",
        )
        SusfsInstallCapability.State.UNKNOWN -> stringResource(R.string.install_susfs_assets_unknown)
    }
    val susfsRuntimeNote = susfsCapability?.let { capability ->
        when {
            capability.failure != null -> stringResource(R.string.install_susfs_runtime_failure, capability.failure)
            capability.supported == false -> stringResource(R.string.install_susfs_runtime_unsupported)
            capability.supported == null -> stringResource(R.string.install_susfs_runtime_unknown)
            capability.enabledAtBoot && !capability.moduleLoaded -> stringResource(R.string.install_susfs_runtime_not_loaded)
            else -> null
        }
    }
    val susfsNote = listOfNotNull(susfsTargetNote, susfsRuntimeNote).joinToString("\n\n")
    LaunchedEffect(susfsInstallCapability.state) {
        // An unanswered query must not erase a restored choice; install is gated below.
        if (susfsInstallCapability.state == SusfsInstallCapability.State.UNSUPPORTED) susfs = false
    }

    // C4: the facts, each with the file or probe it came from. Nothing here reads a
    // stored preference - a fact that can be cached is a fact that can lie.
    val kernelFacts by produceState<KernelFacts?>(initialValue = null, susfsCapability) {
        value = withContext(Dispatchers.IO) {
            KernelFacts(
                release = RunningKernel.release(),
                kmi = getCurrentKmi(),
                gki = getKernelVersion().isGKI(),
                moduleLoaded = RunningKernel.moduleLoaded(),
                susfs = susfsCapability,
                nomount = parseNomountStatus(runNomount("status").second),
            )
        }
    }

    val isOta = installMethod is InstallMethod.DirectInstallToInactiveSlot
    // Recreate the producer on target changes. Never display the previous slot's layout
    // during the first frame of an inactive-slot query.
    //
    // The query is deliberately independent of `directInstallReady`: that flag depends on
    // the root probe, and a probe that fails used to blank this list *and* hide the
    // direct-install entries, so preflight never ran and the reason was never shown. The
    // list is read-only and costs one root shell call; the entry points below stay gated.
    val layout by androidx.compose.runtime.key(isOta, directInstallReady) {
        produceState<BootTargetLayout?>(null) { value = getBootTargetLayout(isOta) }
    }
    val partitions = layout?.partitions.orEmpty()
    val defaultPartition = layout?.default.orEmpty()
    val slotSuffix = layout?.slot.orEmpty()
    var customPartition by remember(isOta, layout) { mutableStateOf<String?>(null) }
    val selectedPartition = customPartition ?: layout?.default
    val partitionSelectionIndex = partitions.indexOf(selectedPartition.orEmpty()).coerceAtLeast(0)

    // Ask the payload, not the running device: a boot image is patched before it ever boots, and
    // the command line inside it is the one the patched kernel will rewrite. A direct partition
    // write has no file to open, so there the running kernel answers instead.
    val spoofSourceKey = when (val method = installMethod) {
        is InstallMethod.SelectFile -> "file:" + (method.uri?.toString().orEmpty())
        is InstallMethod.DirectInstall, is InstallMethod.DirectInstallToInactiveSlot ->
            "direct:" + selectedPartition.orEmpty()
        else -> "remote"
    }
    LaunchedEffect(hideBootState, spoofSourceKey) {
        spoofProbe = null
        spoofProbedSource = null
        spoofAcknowledged = false
        spoofRemote = false
        if (!hideBootState) return@LaunchedEffect
        if (spoofSourceKey == "remote") {
            spoofRemote = true
            spoofProbedSource = spoofSourceKey
            return@LaunchedEffect
        }
        if (spoofProbedSource == spoofSourceKey) return@LaunchedEffect
        spoofProbedSource = spoofSourceKey
        val probed = withContext(Dispatchers.IO) {
            if (spoofSourceKey.startsWith("direct:")) {
                probeSpoofKernel()
            } else {
                val method = installMethod
                val uri = (method as? InstallMethod.SelectFile)?.uri
                if (uri == null) null else {
                    val staged = runCatching {
                        stageInstallInput(context.cacheDir, ".img") {
                            context.contentResolver.openInputStream(uri)
                        }
                    }.getOrNull()
                    try {
                        staged?.let { probeSpoofImage(it) }
                    } finally {
                        staged?.delete()
                    }
                }
            }
        }
        spoofProbe = probed
    }
    LaunchedEffect(hideBootState, currentKmi) {
        lsmAccepted = false
        lsmProbe = null
        if (!hideBootState) return@LaunchedEffect
        lsmProbe = withContext(Dispatchers.IO) { probeLsmHooks() }
    }

    // The mask handed to boot-patch: only the properties that are both dirty and known. 0 means
    // the build default, which is what a device with no unknown names and no answer gets.
    val spoofMask = (spoofProbe?.mask ?: 0) and 0x3f
    // An image with no command line has nothing to rewrite, so offering the switch would let the
    // owner patch, reboot and see nothing change. The same image stays flashable with the switch
    // off, which is what the notice says.
    val spoofBlocked = hideBootState && spoofProbe != null && spoofProbe?.adaptation == "absent"
    // A name this build never learned stays visible. That is the owner's call to make, not a
    // silent default: the sheet asks before the image is written.
    val spoofNeedsAck = hideBootState && spoofProbe != null && spoofProbe?.adaptation == "partial"
    val spoofReady = !hideBootState || spoofRemote || spoofProbe != null
    val selectFileTipNoGki = stringResource(id = R.string.select_file_tip_nogki)
    val selectFileTip = if (defaultPartition.isNotEmpty())
        stringResource(id = R.string.select_file_tip, defaultPartition) else selectFileTipNoGki
    val downloadFileMsg = stringResource(id = R.string.download_dialog_msg)
    val installMethodOptions = remember(directInstallReady, isAbDevice, isGkiDevice, selectFileTip, selectFileTipNoGki, downloadFileMsg) {
        buildList {
            add(InstallMethod.SelectFile(summary = if (isGkiDevice) selectFileTip else selectFileTipNoGki))
            add(InstallMethod.DownloadFile(summary = downloadFileMsg))
            if (directInstallReady && isGkiDevice) {
                add(InstallMethod.DirectInstall)
                if (isAbDevice) add(InstallMethod.DirectInstallToInactiveSlot)
            }
        }
    }

    val displayPartitions = remember(partitions, defaultPartition) {
        partitions.map { name -> if (defaultPartition == name) "$name (default)" else name }
    }
    val remoteDisplayPartitions = remember(remotePartitions, defaultPartition) {
        remotePartitions.map { name -> if (defaultPartition == name) "$name (default)" else name }
    }

    fun showMessage(message: String) {
        scope.launch {
            if (uiMode == UiMode.Material) {
                snackbarHost.showSnackbar(message)
            } else {
                miuixSnackbarHost.showSnackbar(message)
            }
        }
    }

    val onInstall = {
        installMethod?.let { method ->
            if ((method is InstallMethod.DirectInstall || method is InstallMethod.DirectInstallToInactiveSlot) &&
                installMethodOptions.none { it.javaClass == method.javaClass }) {
                showMessage(resources.getString(R.string.root_probe_restricted))
                return@let
            }
            if ((method is InstallMethod.DirectInstall || method is InstallMethod.DirectInstallToInactiveSlot) &&
                (layout == null || selectedPartition == null || selectedPartition !in partitions)) {
                showMessage(resources.getString(R.string.install_target_unverified))
                return@let
            }
            // The probe has to have answered before an image carrying the rewrite flag is
            // written. A partial image additionally needs the owner to accept that the names this
            // build never learned stay visible - that is the choice the sheet exists for.
            if (hideBootState && !spoofReady) {
                showMessage(resources.getString(R.string.install_spoof_probe_title))
                return@let
            }
            // "Patch with the hooks we have": the hooks this build never adapted stay unpatched.
            // Asked once, before the write, because the alternative is a boot log nobody reads.
            if (lsmProbe?.needsChoice == true && !lsmAccepted) {
                showMessage(resources.getString(R.string.install_lsm_confirm))
                return@let
            }
            if (spoofNeedsAck && !spoofAcknowledged) {
                showMessage(resources.getString(R.string.install_spoof_confirm))
                return@let
            }
            // An image whose command line cannot be found has nothing to rewrite: patching with the
            // switch on would report a hide that never happens. Refuse and say which file to pick.
            if (spoofBlocked) {
                showMessage(resources.getString(R.string.install_spoof_absent))
                return@let
            }
            // Re-read the selected KMI: the chooser can update it and invoke this callback
            // before Compose has rendered another frame. Never write a stale SUSFS choice.
            if (susfs && !resolveSusfsTarget().canOfferSwitch) {
                showMessage(resources.getString(R.string.install_susfs_selection_unavailable))
                return@let
            }
            // A missing file URI must never be encoded as the null target used by direct install.
            if (method is InstallMethod.SelectFile && method.uri == null) {
                showMessage(resources.getString(R.string.select_file))
                return@let
            }
            navigator.push(
                Route.Flash(
                    when (method) {
                        is InstallMethod.DownloadFile -> FlashIt.DownloadBoot(
                            url = method.url ?: return@let,
                            partition = method.partition ?: return@let,
                            lkm = lkmSelection,
                            allowShell = allowShell,
                            enableAdb = enableAdb,
                            backup = forceBackup,
                            hideBootState = hideBootState,
                            susfs = susfs,
                            spoofMask = spoofMask
                        )
                        else -> FlashIt.FlashBoot(
                            boot = if (method is InstallMethod.SelectFile) method.uri else null,
                            lkm = lkmSelection,
                            ota = method is InstallMethod.DirectInstallToInactiveSlot,
                            partition = if (method is InstallMethod.SelectFile) null else selectedPartition,
                            expectedSlot = if (method is InstallMethod.SelectFile) null else layout?.slot,
                            allowShell = allowShell,
                            enableAdb = enableAdb,
                            backup = method is InstallMethod.SelectFile && forceBackup,
                            hideBootState = hideBootState,
                            susfs = susfs,
                            spoofMask = spoofMask
                        )
                    }
                )
            )
        }
    }

    ChooseKmiDialog(
        show = showChooseKmiDialog.value,
        onDismissRequest = { showChooseKmiDialog.value = false },
        onSelected = { kmi ->
            kmi?.let {
                lkmSelection = LkmSelection.KmiString(it)
                onInstall()
            }
        }
    )

    DownloadDialog(
        show = downloadDialogShown,
        onConfirm = { url ->
            downloadDialogShown = false
            probeJob?.cancel()
            probeJob = scope.launch {
                try {
                    loadingDialog.showLoading()
                    val result = probeRemoteBootPartitions(url)
                    if (result.partitions.isEmpty()) {
                        showMessage(resources.getString(R.string.download_no_boot_partition))
                    } else {
                        val defaultIdx = result.partitions.indexOf(defaultPartition).coerceAtLeast(0)
                        remotePartitions = result.partitions
                        remotePartitionSelectionIndex = defaultIdx
                        installMethod = InstallMethod.DownloadFile(
                            url = url,
                            partition = result.partitions[defaultIdx],
                            summary = downloadFileMsg,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    showMessage(
                        resources.getString(R.string.download_probe_failed, e.message ?: "")
                    )
                } finally {
                    loadingDialog.hide()
                }
            }
        },
        onDismiss = { downloadDialogShown = false }
    )

    val selectLkmLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (it.resultCode == Activity.RESULT_OK) {
            it.data?.data?.let { uri ->
                if (isKoFile(context, uri)) {
                    lkmSelection = LkmSelection.LkmUri(uri)
                } else {
                    lkmSelection = LkmSelection.KmiNone
                    showMessage(resources.getString(R.string.install_only_support_ko_file))
                }
            }
        }
    }
    val selectImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (it.resultCode == Activity.RESULT_OK) {
            it.data?.data?.let { uri ->
                installMethod = InstallMethod.SelectFile(uri, summary = if (isGkiDevice) selectFileTip else selectFileTipNoGki)
            }
        }
    }

    val state = InstallUiState(
        installMethod = installMethod,
        lkmSelection = lkmSelection,
        partitionSelectionIndex = partitionSelectionIndex,
        displayPartitions = displayPartitions,
        remoteDisplayPartitions = remoteDisplayPartitions,
        remotePartitionSelectionIndex = remotePartitionSelectionIndex,
        currentKmi = currentKmi,
        slotSuffix = slotSuffix,
        installMethodOptions = installMethodOptions,
        canSelectPartition = installMethod is InstallMethod.DirectInstall ||
            installMethod is InstallMethod.DirectInstallToInactiveSlot ||
            installMethod is InstallMethod.DownloadFile,
        advancedOptionsShown = advancedOptionsShown,
        allowShell = allowShell,
        enableAdb = enableAdb,
        forceBackup = forceBackup,
        canForceBackup = installMethod is InstallMethod.SelectFile,
        hideBootState = hideBootState,
        susfs = susfs,
        susfsSupported = susfsSupported,
        spoofProbe = spoofProbe,
        spoofRemote = spoofRemote,
        spoofNeedsAck = spoofNeedsAck,
        spoofAcknowledged = spoofAcknowledged,
        spoofBlocked = spoofBlocked,
        spoofReady = spoofReady,
        lsmProbe = lsmProbe,
        lsmAccepted = lsmAccepted,
        susfsNote = susfsNote,
        kernelFacts = kernelFacts,
    )
    val actions = InstallScreenActions(
        onBack = dropUnlessResumed { navigator.pop() },
        onSelectMethod = { method -> installMethod = method },
        onDownloadFile = { downloadDialogShown = true },
        onSelectBootImage = {
            selectImageLauncher.launch(Intent(Intent.ACTION_GET_CONTENT).apply { type = "application/octet-stream" })
        },
        onUploadLkm = {
            selectLkmLauncher.launch(Intent(Intent.ACTION_GET_CONTENT).apply { type = "application/octet-stream" })
        },
        onClearLkm = { lkmSelection = LkmSelection.KmiNone },
        onSelectPartition = { index ->
            val method = installMethod
            if (method is InstallMethod.DownloadFile) {
                remotePartitionSelectionIndex = index
                installMethod = method.copy(partition = remotePartitions.getOrNull(index))
            } else {
                customPartition = partitions.getOrNull(index)
            }
        },
        onNext = {
            val isLkmSelected = lkmSelection != LkmSelection.KmiNone
            val isKmiUnknown = currentKmi.isBlank()
            val isKmiUnresolved = when (installMethod) {
                // The download flow extracts the KMI itself; no manual
                // selection needed.
                is InstallMethod.DownloadFile -> false
                is InstallMethod.SelectFile -> true
                else -> isKmiUnknown
            }
            if (!isLkmSelected && isKmiUnresolved) {
                showChooseKmiDialog.value = true
            } else {
                onInstall()
            }
        },
        onAdvancedOptionsClicked = {
            advancedOptionsShown = !advancedOptionsShown
        },
        onSelectAllowShell = {
            allowShell = it
        },
        onSelectEnableAdb = {
            enableAdb = it
        },
        onSelectForceBackup = {
            forceBackup = it
        },
        onSelectHideBootState = {
            hideBootState = it
        },
        onSelectSusfs = {
            susfs = it && resolveSusfsTarget().canOfferSwitch
        },
        onConfirmLsmPartial = {
            lsmAccepted = true
            onInstall()
        },
        // The acknowledgement is the second half of the choice: "patch with the hooks we have"
        // means the names this build cannot handle stay visible. Confirm the sheet, then install.
        onConfirmSpoofPartial = {
            spoofAcknowledged = true
            onInstall()
        }
    )

    me.weishu.claudsu.ui.workspace.WorkspaceInstall(state, actions, snackbarHost, handshake)
}
