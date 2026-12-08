package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.data.susfs.SusfsState
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.executemoduleaction.ActionResultKind
import me.weishu.claudsu.ui.screen.executemoduleaction.ActionResultNotice
import me.weishu.claudsu.ui.screen.executemoduleaction.ExecuteModuleActionBody
import me.weishu.claudsu.ui.screen.executemoduleaction.ExecuteModuleActionScreenActions
import me.weishu.claudsu.ui.screen.executemoduleaction.ExecuteModuleActionUiState
import me.weishu.claudsu.ui.screen.flash.FlashBody
import me.weishu.claudsu.ui.screen.flash.FlashScreenActions
import me.weishu.claudsu.ui.screen.flash.FlashUiState
import me.weishu.claudsu.ui.screen.flash.FlashingStatus
import me.weishu.claudsu.ui.screen.install.InstallMethod
import me.weishu.claudsu.ui.screen.install.InstallScreenActions
import me.weishu.claudsu.ui.screen.install.InstallUiState
import me.weishu.claudsu.ui.screen.kernelcenter.KernelCenterActions
import me.weishu.claudsu.ui.screen.kernelcenter.KernelCenterBody
import me.weishu.claudsu.ui.screen.kernelcenter.KernelCenterState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.util.LkmSelection
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import me.weishu.claudsu.ui.workspace.WorkspaceInstallBody
import org.junit.Test
import java.io.File

/**
 * The install / flash / kernel-centre / module-action pages, drawn offline and audited.
 *
 * These four screens were the ones the old matrix could not draw at all: each started from a
 * ViewModel, a navigator or an effect that flashes a real partition the moment it composes.
 * The `*Body` composables exist so the pixels are reachable without any of that, which is why
 * this class can assert geometry instead of asking somebody to look at a phone.
 */
class InstallAuditRenderTest : RenderTestBase(widthDp = 424, heightDp = 900) {

    private companion object {
        /** The viewport every number below is quoted against. */
        const val VIEWPORT_DP = 900f

        /** Every AUDIT/BREATH line, so the numbers in the report come from the run itself. */
        val auditLog: File = File(RenderCanvas.outputDirectory(), "install_audit.txt").also { it.writeText("") }

        fun log(line: String) {
            auditLog.appendText(line + "\n")
            println(line)
        }
    }

    // ---------------------------------------------------------------- fixtures

    private val longKmi = "android15-6.6.118-g9bc34d5b0c79-abogki537459655-4k"

    private val partitions = listOf(
        "/dev/block/by-name/boot_a (BOOT)",
        "/dev/block/by-name/init_boot_a (INIT_BOOT)",
        "/dev/block/by-name/vendor_boot_a (VENDOR_BOOT)",
    )

    private val methods = listOf(
        InstallMethod.SelectFile(summary = "从本机选择 boot / init_boot 镜像，支持 .img 与 .gz 两种容器"),
        InstallMethod.DownloadFile(summary = "按内核构建号下载官方镜像，需要网络；下载完成后写入所选分区"),
        InstallMethod.DirectInstall,
        InstallMethod.DirectInstallToInactiveSlot,
    )

    private fun installState(
        method: InstallMethod? = InstallMethod.DirectInstall,
        advanced: Boolean = true,
        longText: Boolean = false,
    ) = InstallUiState(
        installMethod = method,
        lkmSelection = if (longText) LkmSelection.KmiString(longKmi) else LkmSelection.KmiNone,
        partitionSelectionIndex = 0,
        displayPartitions = partitions,
        remotePartitionSelectionIndex = 1,
        remoteDisplayPartitions = partitions,
        currentKmi = if (longText) longKmi else "android15-6.6",
        slotSuffix = "_b",
        installMethodOptions = methods,
        canSelectPartition = true,
        advancedOptionsShown = advanced,
        allowShell = true,
        enableAdb = false,
        forceBackup = true,
        canForceBackup = true,
        hideBootState = true,
        susfs = true,
    )

    private val installActions = InstallScreenActions(
        onBack = {},
        onSelectMethod = {},
        onDownloadFile = {},
        onSelectBootImage = {},
        onUploadLkm = {},
        onClearLkm = {},
        onSelectPartition = {},
        onNext = {},
        onAdvancedOptionsClicked = {},
        onSelectAllowShell = {},
        onSelectEnableAdb = {},
        onSelectForceBackup = {},
        onSelectHideBootState = {},
        onSelectSusfs = {},
    )

    private val flashLog = """
        LumiSU flash log 1.0.18-test
        target: /dev/block/by-name/boot_a
        source: /data/local/tmp/LKM_android15-6.6.118-g9bc34d5b0c79-abogki537459655-2026-02-11.zip
        writing 67108864 bytes
        avb: disabling verity and verification
        patching ramdisk (init_boot_a)
        done
    """.trimIndent()

    private val execLog = """
        running /data/adb/modules/me.weishu.module.persist.selinux.permissive.domain/action.sh
        [ok] setenforce 0
        [ok] persist.sys.selinux.domain=permissive
        [ok] module action finished in 214 ms
    """.trimIndent()

    private val kernelRules = listOf(
        "/data/adb/modules/zygisk-shamiko/system/framework/arm64/boot.oat -> /system/framework/arm64/boot.oat (kmi=android15-6.6.118-g9bc34d5b0c79)",
        "/data/adb/modules/playintegrityfix/system/etc/permissions/com.google.android.gms.xml -> /system/etc/permissions/com.google.android.gms.xml",
        "/storage/emulated/0/Android/data/com.example.longsandbox/files/overlay -> /data/media/0/overlay",
    )

    private fun flashState(status: FlashingStatus, complete: Boolean = false) = FlashUiState(
        text = if (complete) flashLog + "\n" + longKmi else flashLog,
        showRebootAction = complete,
        flashingStatus = status,
        showJailbreakWarning = false,
        rebootLabelRes = me.weishu.claudsu.R.string.reboot_soft,
    )

    private val flashActions = FlashScreenActions(
        onBack = {},
        onSaveLog = {},
        onReboot = {},
        onConfirmJailbreakWarning = {},
        onDismissJailbreakWarning = {},
    )

    private fun kernelState(error: Boolean = false, busy: Boolean = false) = KernelCenterState(
        susfs = if (error) null else SusfsState(
            kmi = longKmi,
            loaded = true,
            boot = true,
            source = "kernel",
            module = "susfs4ksu",
            exposeProc = "visible",
            hideFromApps = "on",
            noExtra = "off",
            minMountId = "7241",
            modulesUsed = 12,
            modulesCapacity = 256,
            moduleNames = listOf("zygisk-shamiko", "playintegrityfix"),
            mountsUsed = 38,
            mountsCapacity = 1024,
            mountPrefixes = listOf("/system", "/vendor", "/product"),
            paths = listOf("/data/adb/modules"),
            ruleCount = 3,
            logging = false,
            avc = true,
            avcDetail = "avc: denied { read } for pid=1 comm=\"init\" scontext=u:r:init:s0 tcontext=u:object_r:vendor_file:s0",
            hooks = "inode_permission, path_mount",
        ),
        susfsError = error,
        bootState = if (error) "unsupported" else "forced",
        nomountLoaded = true,
        nomountMethod = "nomount",
        nomountVersion = "1.4.2 (2026-01-30)",
        nomountRules = kernelRules,
        hideAdb = false,
        hideDeveloper = true,
        busy = busy,
        message = if (error) "读取 /proc/susfs_state 失败：Permission denied" else null,
    )

    private val kernelActions = KernelCenterActions(
        onOpenSusfs = {},
        onRepatch = {},
        onRefresh = {},
        onAvc = {},
        onNomountLoad = {},
        onNomountMethod = {},
        onSusfsLoad = {},
        onHideAdb = {},
        onHideDeveloper = {},
    )

    private val execActions = ExecuteModuleActionScreenActions(
        onBack = {},
        onSaveLog = {},
        onClose = {},
    )

    // ---------------------------------------------------------------- harness

    /** Whatever the composition captured, so the audit can run after the frame is drawn. */
    private class Capture {
        lateinit var probes: AuditProbes
        lateinit var density: Density
        var small: TextStyle = TextStyle.Default
        var body: TextStyle = TextStyle.Default
        var measurer: TextMeasurer? = null
    }

    private fun shoot(
        name: String,
        widthDp: Int,
        skin: UiSkin,
        fontScale: Float = 1.0f,
        dark: Boolean = true,
        heightDp: Int = 900,
        uiMode: UiMode = UiMode.Material,
        content: @Composable () -> Unit,
    ): Capture {
        val capture = Capture()
        capture.density = Density(RenderCanvas.DENSITY_SCALE.toFloat(), fontScale)
        capture.probes = AuditProbes(capture.density)
        paparazzi.at(widthDp = widthDp, heightDp = heightDp, fontScale = fontScale)
        paparazzi.snapshot(name = name) {
            capture.measurer = rememberTextMeasurer()
            CompositionLocalProvider(
                LocalWorkspaceProbe provides { probeName, modifier -> modifier.then(capture.probes.node(probeName)) },
            ) {
                LumiSUTheme(
                    appSettings = AppSettings(
                        colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
                        keyColor = 0,
                        paletteStyle = PaletteStyle.TonalSpot,
                        colorSpec = ColorSpec.SpecVersion.SPEC_2021,
                    ),
                    uiMode = uiMode,
                    skin = skin,
                ) {
                    capture.small = MaterialTheme.typography.bodySmall
                    capture.body = MaterialTheme.typography.bodyMedium
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        content()
                    }
                }
            }
        }
        return capture
    }

    /**
     * R1/R5/R6/R9 over whatever the page actually composed.
     *
     * Every node the page names is checked against the scrolling page box, so a row that
     * escaped its parent shows up as R1 no matter which card it came from. `cardPadding` is
     * only asserted on COUI: the Material card is `WorkspaceCard` in a read-only file and its
     * 18/8 inset is a known, reported defect rather than something this page can fix.
     */
    private fun audit(
        capture: Capture,
        label: String,
        widthDp: Int,
        page: String,
        titleBar: String,
        cardPadding: Boolean,
        touch: List<String> = emptyList(),
        siblings: List<Pair<String, String>> = emptyList(),
        heightDp: Int = 900,
    ): GeometryAudit {
        val audit = GeometryAudit(widthDp.toFloat(), heightDp.toFloat())
        val probes = capture.probes
        val names = probes.names()
        if (page in names) {
            val pageBox = probes.box(page)
            names.filter { it != page && it != titleBar }.forEach { node -> pageContainment(audit, probes.box(node), pageBox) }
        }
        if (titleBar in names) audit.titleBar(probes.box(titleBar), statusInsetDp = 0f)
        touch.filter { it in names }.forEach { audit.touchTarget(it, probes.box(it)) }
        siblings.filter { it.first in names && it.second in names }
            .forEach { audit.siblingsDoNotOverlap(probes.box(it.first), probes.box(it.second)) }
        names.filter { it.endsWith(".body") }.forEach { body ->
            val card = body.removeSuffix(".body")
            if (card in names) {
                audit.childInsideParent(probes.box(body), probes.box(card))
                if (cardPadding) audit.cardPadding(card, probes.box(card), probes.box(body))
            }
        }
        return audit
    }

    /**
     * R1 against a scrolling page. The page box is the *viewport*, so an item that is merely
     * scrolled below the fold is not an overflow: horizontal escape is always a defect, vertical
     * escape is only a defect while the node is on screen in this frame.
     */
    private fun pageContainment(audit: GeometryAudit, child: AuditBox, page: AuditBox) {
        val escapesHorizontally = child.x < page.x - 0.5f || child.right > page.right + 0.5f
        val fullyVisible = child.y >= page.y - 0.5f && child.bottom <= page.bottom + 0.5f
        if (escapesHorizontally || fullyVisible) audit.childInsideParent(child, page)
    }

    /** Prints the per-rule counts the report is built from, then fails on anything unexplained. */
    private fun finish(name: String, widthDp: Int, audit: GeometryAudit, coui: Boolean) {
        log("AUDIT|$name|$widthDp|${audit.ruleCounts()}|${if (audit.failed()) audit.report().replace('\n', ';') else "clean"}")
        if (coui) audit.assertClean(name) else audit.expectOnly(name, "R6")
    }

    /** The D-05 question in numbers: where does the list content end vs. the bottom of the screen. */
    private fun breath(capture: Capture, name: String, page: String, last: String, viewport: Float = 900f) {
        val probes = capture.probes
        val names = probes.names()
        if (page !in names) return
        if (last !in names) {
            // Still below the fold even on the tall canvas: report how far the composed content runs.
            val deepest = probes.all().maxOfOrNull { it.bottom } ?: 0f
            log(
                "BREATH|$name|page=${probes.box(page).h}dp last=$last NOT-COMPOSED " +
                    "contentBottom=${deepest}dp viewport=$viewport dp belowViewport=${deepest - viewport}dp",
            )
            return
        }
        val pageBox = probes.box(page)
        val lastBox = probes.box(last)
        val trailing = if ("install.bottom" in names) probes.box("install.bottom").bottom - lastBox.bottom else 0f
        log(
            "BREATH|$name|page=${pageBox.h}dp last=$last bottom=${lastBox.bottom}dp " +
                "viewport=$viewport dp trailing=${trailing}dp belowViewport=${lastBox.bottom - viewport}dp",
        )
    }

    private fun GeometryAudit.ruleCounts(): String {
        val all = violations()
        return (1..9).joinToString(" ") { rule -> "R$rule=" + all.count { it.startsWith("R$rule ") } }
    }

    private fun GeometryAudit.expectOnly(label: String, vararg allowed: String) {
        val all = violations()
        val unexpected = all.filterNot { entry -> allowed.any { entry.startsWith("$it ") } }
        check(unexpected.isEmpty()) {
            "$label: ${unexpected.size} unexpected violation(s)\n${report()}"
        }
    }

    // ---------------------------------------------------------------- S06 install

    private fun renderInstall(
        widthDp: Int,
        skin: UiSkin,
        fontScale: Float = 1.0f,
        dark: Boolean = true,
        state: InstallUiState = installState(),
        tag: String = "normal",
        heightDp: Int = 900,
    ) {
        val name = "install_${skin.value}_${widthDp}" +
            (if (fontScale != 1.0f) "_font${(fontScale * 100).toInt()}" else "") +
            (if (dark) "" else "_light") + "_$tag"
        val capture = shoot(name, widthDp, skin, fontScale, dark, heightDp) {
            WorkspaceInstallBody(
                state = state,
                actions = installActions,
                snackbar = SnackbarHostState(),
            )
        }
        val audit = audit(
            capture = capture,
            label = name,
            widthDp = widthDp,
            page = "install.page",
            titleBar = "install.titleBar",
            cardPadding = skin == UiSkin.Coui,
            touch = listOf("install.next", "install.card.pick.lkm"),
            siblings = listOf(
                "install.pill.lkm" to "install.pill.kmi",
                "install.pill.kmi" to "install.pill.slot",
            ),
            heightDp = heightDp,
        )
        // R3: the KMI long string in a pill that is allowed to ellipsize must stay inside it.
        val probes = capture.probes
        if (state.currentKmi.length > 16 && "install.pill.kmi" in probes.names()) {
            audit.textFits(
                name = "install.pill.kmi",
                text = state.currentKmi,
                style = capture.small,
                measurer = capture.measurer!!,
                density = capture.density,
                availableWidthDp = probes.box("install.pills").w,
                maxLines = 1,
                ellipsized = true,
            )
        }
        // R3 on the three Chinese strings this page actually paints, in `values-zh-rCN/workspace.xml`
        // order. Paparazzi renders with locale en-US, so the Chinese variants never reach a PNG -
        // they are measured here at the exact width the body offers (page minus the 22 dp gutter).
        val gutterWidth = probes.box("install.page").w - 44f
        val zhStrings = listOf(
            // ws_install_prepare_hint - the WorkspaceTitle subtitle (bodyMedium, no maxLines).
            "hint" to "选择来源与目标，始终保留恢复路径。",
            // ws_install_center_hint - the string the review flagged; not painted in the body, so
            // it is held to the same width for comparison.
            "center_hint" to "查看或修补镜像；仅外观更新无需重复刷写。",
            // ws_install_ui_warning - the WorkspaceNotice body (bodyMedium inside a 14 dp inset).
            "warning" to "仅管理器 UI 更新不需要重复安装已匹配的内核载荷。",
        )
        zhStrings.forEach { (tag, text) ->
            val result = audit.textFits(
                name = "install.$tag",
                text = text,
                style = capture.body,
                measurer = capture.measurer!!,
                density = capture.density,
                availableWidthDp = if (tag == "warning") gutterWidth - 20f else gutterWidth,
            )
            log(
                "HINT|$name|$tag|text=$text|w=${result.size.width / capture.density.density}dp " +
                    "lines=${result.lineCount} overflow=${result.hasVisualOverflow}",
            )
        }
        if ("install.bottom" in probes.names()) {
            check(probes.box("install.bottom").h >= 16f) {
                "$name: the list ends ${probes.box("install.bottom").h} dp short of breathing room"
            }
        }
        breath(capture, name, "install.page", "install.next")
        // The D-05 question, answered with the numbers the review asked for: where does the last
        // control sit once the list is scrolled to its end, and does a floating capsule cover it?
        if ("install.next" in probes.names()) {
            val next = probes.box("install.next")
            // Scrolled to the end the content's 22 dp padding and the 24 dp breath spacer are all
            // that remain below the button, so its bottom rests 46 dp above the viewport edge.
            val end = VIEWPORT_DP - 22f - 24f
            log(
                "NEXT|$name|nextH=${next.h}dp|lastBottomAtEnd=${end}dp|viewport=${VIEWPORT_DP}dp|" +
                    "capsule96Top=${VIEWPORT_DP - 96f}dp|coveredBy96=${end - (VIEWPORT_DP - 96f)}dp",
            )
        }
        finish(name, widthDp, audit, coui = skin == UiSkin.Coui)
    }

    @Test
    fun installWidths() {
        for (width in listOf(320, 360, 411, 424, 480)) {
            renderInstall(width, UiSkin.Coui)
            renderInstall(width, UiSkin.Classic)
        }
    }

    @Test
    fun installLargeFont() {
        renderInstall(320, UiSkin.Coui, fontScale = 2.0f)
        renderInstall(320, UiSkin.Classic, fontScale = 2.0f)
        renderInstall(424, UiSkin.Coui, fontScale = 2.0f, state = installState(longText = true), tag = "longtext")
    }

    @Test
    fun installLight() {
        renderInstall(424, UiSkin.Coui, dark = false)
        renderInstall(424, UiSkin.Classic, dark = false)
    }

    @Test
    fun installLongText() {
        renderInstall(320, UiSkin.Coui, state = installState(method = InstallMethod.DownloadFile(summary = "按内核构建号下载官方镜像"), longText = true), tag = "longtext")
        renderInstall(360, UiSkin.Coui, state = installState(advanced = false, method = null), tag = "collapsed")
        renderInstall(424, UiSkin.Coui, state = installState(), tag = "expanded")
    }

    // ---------------------------------------------------------------- S07 flash

    private fun renderFlash(
        widthDp: Int,
        skin: UiSkin,
        fontScale: Float = 1.0f,
        dark: Boolean = true,
        state: FlashUiState = flashState(FlashingStatus.FLASHING),
        uiMode: UiMode = UiMode.Material,
        tag: String? = null,
        heightDp: Int = 900,
    ) {
        val name = "flash_${skin.value}_${widthDp}" +
            (if (fontScale != 1.0f) "_font${(fontScale * 100).toInt()}" else "") +
            (if (dark) "" else "_light") +
            (if (uiMode == UiMode.Miuix) "_miuix" else "") +
            (tag?.let { "_$it" } ?: "")
        val capture = shoot(name, widthDp, skin, fontScale, dark, heightDp, uiMode) {
            FlashBody(state = state, actions = flashActions, snackbarHost = SnackbarHostState())
        }
        val audit = audit(
            capture = capture,
            label = name,
            widthDp = widthDp,
            page = "flash.page",
            titleBar = "flash.titleBar",
            cardPadding = false,
        )
        val probes = capture.probes
        if ("flash.card.log" in probes.names()) {
            // R3: a partition path is longer than 320 dp at 1x; wrapping has to keep it in.
            val longest = state.text.lines().maxByOrNull { it.length } ?: state.text
            audit.textFits(
                name = "flash.card.log",
                text = longest,
                style = capture.small,
                measurer = capture.measurer!!,
                density = capture.density,
                availableWidthDp = probes.box("flash.page").w,
            )
        }
        if ("flash.progress" in probes.names()) audit.childInsideParent(probes.box("flash.progress"), probes.box("flash.page"))
        breath(capture, name, "flash.page", "flash.card.log")
        finish(name, widthDp, audit, coui = true)
    }

    @Test
    fun flashStates() {
        renderFlash(424, UiSkin.Coui, state = flashState(FlashingStatus.FLASHING), tag = "flashing")
        renderFlash(424, UiSkin.Coui, state = flashState(FlashingStatus.SUCCESS, complete = true), tag = "success")
        renderFlash(360, UiSkin.Coui, state = flashState(FlashingStatus.FAILED), tag = "failed")
        renderFlash(320, UiSkin.Coui, fontScale = 2.0f, state = flashState(FlashingStatus.FLASHING), tag = "font200")
        renderFlash(411, UiSkin.Classic, state = flashState(FlashingStatus.SUCCESS, complete = true), uiMode = UiMode.Miuix, tag = "miuix")
    }

    @Test
    fun flashWidths() {
        for (width in listOf(320, 360, 411, 480)) {
            renderFlash(width, UiSkin.Coui, state = flashState(FlashingStatus.FLASHING))
            renderFlash(width, UiSkin.Classic, state = flashState(FlashingStatus.FAILED))
        }
    }

    // ---------------------------------------------------------------- S08 kernel centre

    private fun renderKernel(
        widthDp: Int,
        skin: UiSkin,
        fontScale: Float = 1.0f,
        dark: Boolean = true,
        state: KernelCenterState = kernelState(),
        uiMode: UiMode = UiMode.Material,
        tag: String? = null,
        heightDp: Int = 900,
    ) {
        val name = "kernel_${skin.value}_${widthDp}" +
            (if (fontScale != 1.0f) "_font${(fontScale * 100).toInt()}" else "") +
            (if (dark) "" else "_light") +
            (if (uiMode == UiMode.Miuix) "_miuix" else "") +
            (tag?.let { "_$it" } ?: "")
        val capture = shoot(name, widthDp, skin, fontScale, dark, heightDp, uiMode) {
            KernelCenterBody(
                title = "内核扩展中心",
                state = state,
                actions = kernelActions,
                onBack = {},
            )
        }
        val audit = audit(
            capture = capture,
            label = name,
            widthDp = widthDp,
            page = "kernel.page",
            titleBar = "kernel.titleBar",
            cardPadding = skin == UiSkin.Coui,
            touch = listOf("kernel.refresh"),
            heightDp = heightDp,
        )
        val probes = capture.probes
        if ("kernel.card.nomount.rules" in probes.names()) {
            val longest = state.nomountRules.maxByOrNull { it.length } ?: ""
            audit.textFits(
                name = "kernel.card.nomount.rules",
                text = longest,
                style = capture.small,
                measurer = capture.measurer!!,
                density = capture.density,
                availableWidthDp = probes.box("kernel.page").w,
            )
        }
        breath(capture, name, "kernel.page", "kernel.refresh")
        finish(name, widthDp, audit, coui = skin == UiSkin.Coui)
    }

    @Test
    fun kernelStates() {
        renderKernel(424, UiSkin.Coui, state = kernelState(), tag = "loaded")
        renderKernel(424, UiSkin.Coui, state = kernelState(error = true), tag = "error")
        renderKernel(424, UiSkin.Coui, state = kernelState(busy = true), tag = "busy")
        renderKernel(320, UiSkin.Coui, fontScale = 2.0f, state = kernelState(), tag = "font200")
        renderKernel(411, UiSkin.Classic, state = kernelState(), uiMode = UiMode.Miuix, tag = "miuix")
    }

    @Test
    fun kernelWidths() {
        for (width in listOf(320, 360, 411, 480)) {
            renderKernel(width, UiSkin.Coui, state = kernelState())
        }
        renderKernel(424, UiSkin.Coui, dark = false, state = kernelState())
        renderKernel(424, UiSkin.Classic, state = kernelState())
    }

    // ---------------------------------------------------------------- S10 execute module action

    private fun renderExec(
        widthDp: Int,
        skin: UiSkin,
        fontScale: Float = 1.0f,
        dark: Boolean = true,
        state: ExecuteModuleActionUiState = ExecuteModuleActionUiState(text = execLog),
        tag: String = "running",
    ) {
        val name = "execmodule_${skin.value}_${widthDp}" +
            (if (fontScale != 1.0f) "_font${(fontScale * 100).toInt()}" else "") +
            (if (dark) "" else "_light") + "_$tag"
        val capture = shoot(name, widthDp, skin, fontScale, dark) {
            ExecuteModuleActionBody(
                state = state,
                actions = execActions,
                snackbarHost = SnackbarHostState(),
            )
        }
        val audit = audit(
            capture = capture,
            label = name,
            widthDp = widthDp,
            page = "exec.page",
            titleBar = "exec.titleBar",
            cardPadding = false,
        )
        val probes = capture.probes
        if ("exec.card.log" in probes.names()) {
            audit.textFits(
                name = "exec.card.log",
                text = state.text.lines().maxByOrNull { it.length } ?: state.text,
                style = capture.small,
                measurer = capture.measurer!!,
                density = capture.density,
                availableWidthDp = probes.box("exec.page").w,
            )
        }
        breath(capture, name, "exec.page", "exec.card.log")
        finish(name, widthDp, audit, coui = true)
    }

    @Test
    fun execStates() {
        renderExec(424, UiSkin.Coui, state = ExecuteModuleActionUiState(text = execLog), tag = "running")
        renderExec(424, UiSkin.Coui, state = ExecuteModuleActionUiState(
            text = execLog,
            isComplete = true,
            resultNotice = ActionResultNotice(ActionResultKind.SUCCESS, "模块动作完成：selinux 已切换到 permissive 域，重启后保持"),
        ), tag = "success")
        renderExec(360, UiSkin.Coui, state = ExecuteModuleActionUiState(
            text = execLog,
            isComplete = true,
            resultNotice = ActionResultNotice(ActionResultKind.FAILURE, "action.sh 退出码 1：/data/adb/modules/me.weishu.module.persist.selinux.permissive.domain/action.sh: not found"),
        ), tag = "failed")
        renderExec(320, UiSkin.Coui, fontScale = 2.0f, state = ExecuteModuleActionUiState(text = execLog), tag = "font200")
        renderExec(480, UiSkin.Classic, dark = false, state = ExecuteModuleActionUiState(text = execLog, isComplete = true), tag = "light")
    }

    /**
     * The 424 dp phone cannot show the whole install list, so the last item is not even composed
     * at 900 dp tall and R7 has nothing to measure. These two renders repeat the same page on a
     * tall canvas: the geometry is identical, only the viewport grows, which is what turns
     * "how far does the content run past the fold" into a number.
     */
    @Test
    fun tallCanvasNumbers() {
        renderInstall(widthDp = 424, skin = UiSkin.Coui, tag = "tall", heightDp = 2400)
        renderKernel(widthDp = 424, skin = UiSkin.Coui, tag = "tall", heightDp = 2000)
    }}

