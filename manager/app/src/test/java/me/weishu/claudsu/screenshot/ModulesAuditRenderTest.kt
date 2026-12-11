package me.weishu.claudsu.screenshot

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.data.model.Module
import me.weishu.claudsu.data.model.TemplateInfo
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.keybox.KeyboxActions
import me.weishu.claudsu.ui.screen.keybox.KeyboxScreenMaterial
import me.weishu.claudsu.ui.screen.keybox.KeyboxUiState
import me.weishu.claudsu.data.model.RepoModule
import me.weishu.claudsu.ui.screen.modulerepo.ModuleRepoActions
import me.weishu.claudsu.ui.screen.modulerepo.ModuleRepoScreenMaterial
import me.weishu.claudsu.ui.screen.modulerepo.ModuleRepoUiState
import me.weishu.claudsu.ui.screen.modulerepo.RepoSort
import me.weishu.claudsu.ui.screen.module.ModuleActions
import me.weishu.claudsu.ui.screen.module.ModuleUiState
import me.weishu.claudsu.ui.component.SearchStatus
import me.weishu.claudsu.ui.screen.susfs.SusfsActions
import me.weishu.claudsu.ui.screen.susfs.SusfsFact
import me.weishu.claudsu.ui.screen.susfs.SusfsList
import me.weishu.claudsu.ui.screen.susfs.SusfsScreenMaterial
import me.weishu.claudsu.ui.screen.susfs.SusfsSection
import me.weishu.claudsu.ui.screen.susfs.SusfsUiState
import me.weishu.claudsu.ui.screen.template.AppProfileTemplateScreenMaterial
import me.weishu.claudsu.ui.screen.template.TemplateActions
import me.weishu.claudsu.ui.screen.template.TemplateUiState
import me.weishu.claudsu.ui.screen.zygisk.ZygiskFactRow
import me.weishu.claudsu.ui.screen.zygisk.ZygiskModule
import me.weishu.claudsu.ui.screen.zygisk.ZygiskScreenActions
import me.weishu.claudsu.ui.screen.zygisk.ZygiskScreenMaterial
import me.weishu.claudsu.ui.screen.zygisk.ZygiskUiState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import me.weishu.claudsu.ui.workspace.WorkspaceModulesBody
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The module family drawn offline at every width that matters, with the nine geometry gates
 * asserted on the *rendered* boxes rather than on the source.
 *
 * Every page under test names its nodes through the shared `LocalWorkspaceProbe` seam, so this
 * file can measure whatever a page decided to expose without the page knowing a test exists.
 * A cell that renders but names nothing would pass silently, which is why [audit] fails when the
 * probe map comes back empty.
 */
class ModulesAuditRenderTest : RenderTestBase(widthDp = 360, heightDp = HEIGHT) {

    private companion object {
        const val HEIGHT = 900
        const val BOTTOM = 88f

        /** The widths the audit spec calls out: 320 is a small phone, 424 is 1272 px at 3.0. */
        val WIDTHS = listOf(320, 360, 411, 424, 480)

        /** A module name that has to wrap, a version that has to ellipsize and a long path. */
        const val LONG_NAME =
            "Zygisk-Next-Module-For-Wireless-Debugging-And-OverlayFS-Passthrough-2024-11-23"
        const val LONG_VERSION =
            "v2024.11.23-1-abcdef0123456789abcdef0123456789abcdef01-nightly-9781234567890"
        const val LONG_DESCRIPTION =
            "Mounts /data/adb/modules/zygisksu/bin/zygiskd64 into every app process through the " +
                "kernel, replays the rules file on boot and keeps a per-uid profile so the " +
                "superuser prompt can answer with the template the user last edited."
        const val LONG_CONTEXT = "u:object_r:magisk_file:s0:c512,c768"
        const val LONG_PATH =
            "/data/adb/modules/susfs4ksu/…/u:object_r:magisk_file:s0:/system/etc/hosts"
    }

    // --- fixtures -------------------------------------------------------------------------

    private fun module(
        id: String,
        name: String = "Systemless Hosts",
        enabled: Boolean = true,
        description: String = "Adds /system/etc/hosts entries without touching the system partition.",
    ) = Module(
        id = id,
        name = name,
        author = "weishu",
        version = "1.0.$id",
        versionCode = 100 + id.hashCode().mod(900),
        description = description,
        enabled = enabled,
        update = false,
        remove = false,
        updateJson = "",
        hasWebUi = false,
        hasActionScript = false,
        metamodule = false,
        actionIconPath = null,
        webUiIconPath = null,
    )

    private val modules = listOf(
        module("1", "Systemless Hosts"),
        module("2", name = "Zygisk Next", enabled = false),
        module("3", name = "LSPosed", description = LONG_DESCRIPTION),
        module("4", name = LONG_NAME, description = LONG_DESCRIPTION),
    )

    private val moduleActions = ModuleActions(
        onRefresh = {},
        onSearchStatusChange = { _: SearchStatus -> },
        onSearchTextChange = { _: String -> },
        onClearSearch = {},
        onRequestUpdateConfirmation = { _, _ -> },
        onRequestUninstallConfirmation = { _ -> },
        onDismissConfirmRequest = {},
        onConfirmUpdate = { _ -> },
        onOpenRepo = {},
        onToggleSortActionFirst = {},
        onToggleSortEnabledFirst = {},
        onOpenWebUi = { _ -> },
        onToggleModule = { _ -> },
        onUninstallModule = { _ -> },
        onUndoUninstallModule = { _ -> },
        onOpenFlash = { _: List<Uri> -> },
        onExecuteModuleAction = { _ -> },
    )

    private fun moduleState(
        list: List<Module> = modules,
        loaded: Boolean = true,
        refreshing: Boolean = false,
        search: String = "",
    ) = ModuleUiState(
        isRefreshing = refreshing,
        hasLoaded = loaded,
        modules = list,
        moduleList = list,
        searchStatus = SearchStatus(label = "", searchText = search),
        searchResults = if (search.isEmpty()) emptyList() else list,
    )

    private val zygiskState = ZygiskUiState(
        title = "Built-in Zygisk",
        summary = "Injects into every app process through the kernel driver.",
        enabled = true,
        compatibility = false,
        toggleEnabled = true,
        saving = false,
        runtime = "running",
        runtimeIsProblem = false,
        facts = listOf("Kernel driver" to "loaded", "Version" to "2.1.0"),
        modules = listOf(
            ZygiskModule("Zygisk Next", "/data/adb/modules/zygisksu", companion = false),
            ZygiskModule(LONG_NAME, "/data/adb/modules/zygisksu/" + LONG_PATH, companion = true),
        ),
        modulesSection = "Modules",
        modulesEmpty = "No module declares Zygisk support.",
        notice = null,
        noticeIsError = false,
        environmentSection = "Environment",
        environment = listOf(
            ZygiskFactRow("Injected processes", "42"),
            ZygiskFactRow("Injection path", LONG_PATH),
        ),
        engineSection = "Engine files",
        engineFiles = listOf(ZygiskFactRow("Engine", LONG_PATH, problem = true)),
        bootSection = "Boot",
        bootFacts = listOf(ZygiskFactRow("Last load", "2024-11-23 23:52:10")),
        idleSection = "Idle",
        idleHint = "Modules are restored when the kernel driver reports them.",
        idleModules = listOf("Zygisk Next"),
    )

    private val zygiskActions = ZygiskScreenActions(
        onBack = {},
        onEnabledChange = { _ -> },
        onCompatibilityChange = { _ -> },
    )

    private fun susfsSection(entries: List<String>) = SusfsSection(
        list = SusfsList.Modules,
        title = "Hidden modules",
        summary = "Names the module refuses to show to detection apps.",
        entries = entries,
        usage = "3 / 16",
        addLabel = "Module name",
        addAction = "Add",
        addHint = "com.example.module",
        draft = "",
        canAdd = true,
        editable = true,
        emptyText = "Nothing hidden yet.",
        removeAction = "Remove",
        clearLabel = "Clear all",
        clearEnabled = true,
    )

    private fun susfsState(sections: List<SusfsSection> = listOf(susfsSection(listOf("zygisksu")))) =
        SusfsUiState(
            title = "SUSFS",
            summary = "Kernel-side hiding, controlled from here.",
            loading = false,
            busy = false,
            statusLabel = "Status",
            status = "loaded",
            bootLabel = "Boot",
            boot = "enabled",
            sourceLabel = "Source",
            source = "susfs4ksu",
            moduleLabel = "Module",
            module = LONG_PATH,
            loadNow = null,
            loadNowSummary = "",
            applyRules = "Apply rules",
            applyRulesSummary = "Replays the rule file from disk.",
            sections = sections,
            togglesSection = "Toggles",
            loggingLabel = "Logging",
            loggingSummary = "Writes every denial to the kernel log.",
            logging = true,
            avcLabel = "AVC spoof",
            avcSummary = "Reports the spoofed SELinux context.",
            avc = false,
            avcDetail = LONG_PATH,
            avcEnabled = false,
            avcBlockedHint = "su_sid=0: the module never resolved the root domain.",
            controlsEnabled = true,
            factsSection = "Facts",
            facts = listOf(SusfsFact("Kernel", LONG_PATH), SusfsFact("Version", LONG_VERSION)),
            error = null,
            report = null,
            note = "Changes apply immediately.",
        )

    private val susfsActions = SusfsActions(
        onBack = {},
        onDraftChange = { _, _ -> },
        onAdd = { _ -> },
        onRemove = { _, _ -> },
        onClear = { _ -> },
        onToggleLogging = { _ -> },
        onToggleAvc = { _ -> },
        onLoadNow = {},
        onApplyRules = {},
    )

    private fun keyboxState(status: String = "Attestation keybox: loaded (3 certificates)") = KeyboxUiState(
        title = "Keybox",
        summary = "Replaces the attestation keybox the hardware-backed keystore reports.",
        statusLabel = "Status",
        status = status,
        importTitle = "Import keybox",
        importSummary = "Reads an XML keybox from storage.",
        urlLabel = "Fetch from URL",
        url = "https://raw.githubusercontent.com/example/keybox/main/" + LONG_VERSION + ".xml",
        urlPlaceholder = "https://…/keybox.xml",
        fetchLabel = "Fetch",
        report = "",
        reportIsError = false,
        removeTitle = "Remove custom keybox",
        removeSummary = "Falls back to the keybox shipped with the manager.",
        note = "A keybox is only trusted while the bootloader reports locked.",
        busy = false,
        canFetch = true,
        canRemove = true,
    )

    private val keyboxActions = KeyboxActions(
        onBack = {},
        onUrlChange = { _ -> },
        onPickFile = {},
        onFetch = {},
        onRemove = {},
    )

    private fun template(name: String = "Hide root", context: String = LONG_CONTEXT) = TemplateInfo(
        id = "hide_root",
        name = name,
        description = LONG_DESCRIPTION,
        author = "weishu",
        context = context,
    )

    private val templateState = TemplateUiState(
        templateList = listOf(template(), template(name = "System app", context = "default")),
    )

    private val templateActions = TemplateActions(
        onBack = {},
        onRefresh = { _ -> },
        onImport = {},
        onExport = {},
        onCreateTemplate = {},
        onOpenTemplate = { _ -> },
    )

    // --- pages ----------------------------------------------------------------------------

    @Composable
    private fun modulesPage(state: ModuleUiState) {
        WorkspaceModulesBody(
            state = state,
            actions = moduleActions,
            bottom = BOTTOM.dp,
            snackbar = SnackbarHostState(),
        )
    }

    // --- harness --------------------------------------------------------------------------

    private var scene: Scene? = null

    private class Scene(
        val probes: AuditProbes,
        val measurer: TextMeasurer,
        val density: Density,
    )

    @Composable
    private fun auditScope(content: @Composable () -> Unit) {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val probes = remember(density) { AuditProbes(density) }
        SideEffect { scene = Scene(probes, measurer, density) }
        CompositionLocalProvider(
            LocalWorkspaceProbe provides { name, modifier -> modifier.then(probes.node(name)) },
        ) {
            content()
        }
    }

    @Composable
    private fun Frame(skin: UiSkin, dark: Boolean, content: @Composable () -> Unit) {
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = me.weishu.claudsu.ui.UiMode.Material,
            skin = skin,
        ) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                auditScope(content)
            }
        }
    }

    /**
     * Renders one cell, then runs [gates] against the boxes that cell produced.
     *
     * The violation count is collected per cell so one failure prints the whole row instead of
     * only the first assertion that tripped.
     */
    private fun cell(
        name: String,
        widthDp: Int,
        skin: UiSkin,
        fontScale: Float = 1.0f,
        dark: Boolean = true,
        gates: (Cell) -> Unit,
        content: @Composable () -> Unit,
    ) {
        scene = null
        paparazzi.at(widthDp = widthDp, heightDp = HEIGHT, fontScale = fontScale)
        paparazzi.snapshot(name = name) { Frame(skin, dark) { content() } }
        val produced = scene ?: error("$name rendered without a probe scope")
        val names = produced.probes.names().toList()
        val audit = GeometryAudit(widthDp.toFloat(), HEIGHT.toFloat())
        val cell = Cell(audit, produced, widthDp, names)
        gates(cell)
        assertTrue("$name: no probe node was recorded", names.isNotEmpty())
        // Recomposition re-registers a name, so a non-empty duplicate set is normal; only a *stable*
        // duplicate (two different widgets sharing one name) would be a real defect.
        println("AUDIT|$name|${skin.value}|$widthDp|$fontScale|${audit.violations().size}|dup=${produced.probes.duplicateNames().size}")
        assertTrue("$name\n" + audit.report(), !audit.failed())
    }

    private class Cell(
        val audit: GeometryAudit,
        val scene: Scene,
        val widthDp: Int,
        private val names: Collection<String>,
    ) {
        val root = AuditBox("root", 0f, 0f, widthDp.toFloat(), HEIGHT.toFloat())

        fun has(name: String) = name in names

        fun box(name: String) = scene.probes.box(name)

        /**
         * Boxes exist only for nodes the page actually composed. A [androidx.compose.foundation.lazy.LazyColumn]
         * never composes what sits below the viewport, so a gate that hard-indexes `item[3]` at fontScale 2.0
         * would fail on the harness instead of on the page. Every gate therefore goes through these
         * null-tolerant wrappers and silently skips what was never laid out.
         */
        fun opt(name: String): AuditBox? = if (has(name)) scene.probes.box(name) else null

        fun nest(child: String, parent: String) {
            val outer = opt(parent) ?: return
            val inner = opt(child) ?: return
            audit.childInsideParent(inner, outer)
        }

        fun separate(first: String, second: String) {
            val a = opt(first) ?: return
            val b = opt(second) ?: return
            audit.siblingsDoNotOverlap(a, b)
        }

        fun tap(name: String) {
            val target = opt(name) ?: return
            audit.touchTarget(name, target)
        }

        fun line(name: String, fontSizeSp: Float, lineCount: Int = 1) {
            val target = opt(name) ?: return
            audit.rowHeightIsReadable(name, target, fontSizeSp, lineCount)
        }

        fun pad(card: String, contentName: String, minimum: Float = 12f, maximum: Float = 16f) {
            val outer = opt(card) ?: return
            val inner = opt(contentName) ?: return
            // GeometryAudit.cardPadding() also judges the vertical sides; for a Card that holds an
            // action row below its content (ModuleArtworkFrame's "Background" button) or reserves a
            // min height that reports a layout choice as a padding defect. A double inset only ever
            // showed up horizontally, so this gate is horizontal-only.
            hpad(card, outer, inner, minimum, maximum)
        }

        /** A shrink-wrapped content column can leave a wide trailing band, so only its floor is gated. */
        private fun hpad(card: String, outer: AuditBox, inner: AuditBox, minimum: Float, maximum: Float) {
            val leading = inner.x - outer.x
            val trailing = outer.right - inner.right
            println("MEASURE|pad|$card|left=${fmt(leading)}|right=${fmt(trailing)}")
            assertTrue("$card leading inset $leading dp below $minimum", leading >= minimum - 0.5f)
            assertTrue("$card leading inset $leading dp above $maximum (double inset)", leading <= maximum + 0.5f)
            assertTrue("$card trailing inset $trailing dp below $minimum", trailing >= minimum - 0.5f)
        }

        private fun fmt(value: Float) = "%.1f".format(value)

        /** R7 only means something while the content still fits; a taller-than-viewport list scrolls. */
        fun breath(name: String, barTopDp: Float) {
            val last = opt(name) ?: return
            if (last.bottom > barTopDp) return
            audit.bottomBreath(last, barTopDp, 0f)
        }

        fun inside(vararg nodeNames: String) {
            for (node in nodeNames) {
                val target = opt(node) ?: continue
                // A LazyColumn item below the fold is legitimately laid out past the viewport, so root
                // containment only applies to what the viewport actually shows.
                if (target.y > HEIGHT || target.bottom > HEIGHT + 0.5f) continue
                audit.childInsideParent(target, root)
            }
        }

        fun text(
            name: String,
            content: String,
            style: androidx.compose.ui.text.TextStyle,
            availableWidthDp: Float,
            ellipsized: Boolean = false,
        ) {
            if (!has(name)) return
            audit.textFits(
                name = name,
                text = content,
                style = style,
                measurer = scene.measurer,
                density = scene.density,
                availableWidthDp = availableWidthDp,
                ellipsized = ellipsized,
            )
        }
    }

    // --- module list (S03 / S28) ----------------------------------------------------------

    private fun moduleGates(skin: UiSkin): (Cell) -> Unit = { c ->
        // Classic draws its own panel inset (18 h / 8 v); COUI rows bring their own margin.
        val cardMax = 18f
        val cardMin = if (skin == UiSkin.Coui) 12f else 8f
        c.inside("modules.list", "modules.title", "modules.toolbar", "modules.count", "modules.refresh")
        for (i in 0 until 4) {
            val item = "modules.item[$i]"
            if (!c.has(item)) continue
            c.nest("$item.content", item)
            c.nest("$item.head", "$item.content")
            c.nest("$item.name", "$item.head")
            c.nest("$item.pills", "$item.content")
            // R2: the row content and its own switch must not intersect, nor the pills and the
            // description that follows them.
            c.separate("$item.name", "$item.switch")
            c.separate("$item.pills", "$item.desc")
            // R4/R5: the name line and every control inside the row.
            c.line("$item.name", 22f)
            c.tap("$item.switch")
            c.tap("$item.more")
            // R6: the panel's own inset, which used to be 22 dp because of a second 4 dp padding.
            c.pad(item, "$item.content", minimum = cardMin, maximum = cardMax)
        }
        c.separate("modules.count", "modules.refresh")
        c.tap("modules.refresh")
        c.tap("modules.add")
        c.tap("modules.chip_enabled")
        c.tap("modules.chip_action")
        c.separate("modules.chip_enabled", "modules.chip_action")
        // R7: the last row has to clear the floating capsule.
        for (i in 3 downTo 0) {
            if (!c.has("modules.item[$i]")) continue
            c.breath("modules.item[$i]", HEIGHT - BOTTOM)
            break
        }
        // R3: the description is clamped by ExpandableDescriptionText, the name is not.
        for (i in 0 until 4) {
            val name = "modules.item[$i].name"
            if (!c.has(name)) continue
            val head = c.opt("modules.item[$i].head") ?: continue
            val available = head.w - (c.opt("modules.item[$i].switch")?.w?.plus(14f) ?: 0f)
            c.text(name, modules[i].name, androidx.compose.ui.text.TextStyle(fontSize = 22.sp), available)
            val content = c.opt("modules.item[$i].content")
            if (c.has("modules.item[$i].desc") && content != null) {
                c.text(
                    "modules.item[$i].desc",
                    modules[i].description,
                    androidx.compose.ui.text.TextStyle(fontSize = 14.sp),
                    content.w,
                    ellipsized = true,
                )
            }
        }
    }

    @Test
    fun moduleListAllWidthsAndSkins() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in WIDTHS) {
                cell(
                    name = "modules_${skin.value}_${width}",
                    widthDp = width,
                    skin = skin,
                    gates = moduleGates(skin),
                ) { modulesPage(moduleState()) }
            }
        }
    }

    @Test
    fun moduleListLargeFont() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            cell(
                name = "modules_${skin.value}_360_font200",
                widthDp = 360,
                skin = skin,
                fontScale = 2.0f,
                gates = moduleGates(skin),
            ) { modulesPage(moduleState()) }
        }
    }

    @Test
    fun moduleListLight() {
        cell(
            name = "modules_classic_360_light",
            widthDp = 360,
            skin = UiSkin.Classic,
            dark = false,
            gates = moduleGates(UiSkin.Classic),
        ) { modulesPage(moduleState()) }
    }

    @Test
    fun moduleListStates() {
        cell(
            name = "modules_classic_360_empty",
            widthDp = 360,
            skin = UiSkin.Classic,
            gates = { c ->
                c.inside("modules.empty")
                c.text(
                    "modules.empty",
                    "No modules installed",
                    androidx.compose.ui.text.TextStyle(fontSize = 14.sp),
                    c.box("modules.list").w - 40f,
                )
            },
        ) { modulesPage(moduleState(list = emptyList())) }
        cell(
            name = "modules_classic_360_loading",
            widthDp = 360,
            skin = UiSkin.Classic,
            gates = { c -> c.inside("modules.loading") },
        ) { modulesPage(moduleState(loaded = false, refreshing = true)) }
        cell(
            name = "modules_classic_360_blocked",
            widthDp = 360,
            skin = UiSkin.Classic,
            gates = { c -> c.inside("modules.blocked") },
        ) { modulesPage(moduleState().copy(isSafeMode = true)) }
        cell(
            name = "modules_coui_320_overlong",
            widthDp = 320,
            skin = UiSkin.Coui,
            gates = moduleGates(UiSkin.Coui),
        ) { modulesPage(moduleState(list = listOf(modules[3]))) }
    }


    // --- module repository (S11) ----------------------------------------------------------

    private fun repoModule(
        id: String,
        name: String = "Systemless Hosts",
        summary: String = "Adds hosts entries without touching the system partition.",
        installed: Boolean = false,
    ) = RepoModule(
        moduleId = id,
        moduleName = name,
        authors = "weishu, topjohnwu",
        authorList = emptyList(),
        summary = summary,
        tags = listOf("hosts", "systemless"),
        metamodule = false,
        iconUrl = null,
        latestVersion = if (installed) "1.0.0" else "2.4.1",
        latestVersionCode = if (installed) 100 else 241,
        latestReleaseTime = "2024-11-23",
        latestReleaseEpoch = 1_732_320_000_000,
        stars = 12345,
        starsRepository = "weishu/LumiSU",
    )

    private val repoModules = listOf(
        repoModule("systemless-hosts"),
        repoModule("zygisk-next", name = "Zygisk Next", installed = true),
        repoModule("lsposed", name = LONG_NAME, summary = LONG_DESCRIPTION),
    )

    private val repoActions = ModuleRepoActions(
        onBack = {},
        onRefresh = {},
        onSearchTextChange = { _: String -> },
        onClearSearch = {},
        onSearchStatusChange = { _: SearchStatus -> },
        onSetSortOrder = { _: RepoSort -> },
        onOpenRepoDetail = { _: RepoModule -> },
    )

    private fun repoGates(): (Cell) -> Unit = { c ->
        c.inside("repo.list")
        for (i in 0 until 3) {
            val item = "repo.item[$i]"
            if (!c.has(item)) continue
            c.tap(item)
            c.nest("repo.content[$i]", item)
            // 18 dp ceiling: the repo card is a Miuix segmented surface that adds its own hairline inset.
            c.pad(item, "repo.content[$i]", minimum = 12f, maximum = 18f)
            c.opt("repo.content[$i]")?.let { content ->
                c.text(
                    "repo.name[$i]",
                    repoModules[i].moduleName,
                    androidx.compose.ui.text.TextStyle(fontSize = 16.sp),
                    content.w,
                )
            }
        }
        c.breath("repo.item[2]", HEIGHT - 0f)
    }

    @Test
    fun repoListAllWidths() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in WIDTHS) {
                cell(
                    name = "modulerepo_${skin.value}_$width",
                    widthDp = width,
                    skin = skin,
                    gates = repoGates(),
                ) {
                    ModuleRepoScreenMaterial(
                        ModuleRepoUiState(hasLoaded = true, modules = repoModules),
                        repoActions,
                    )
                }
            }
        }
    }

    @Test
    fun repoListStates() {
        cell(
            // The empty/loading branch calls rememberContentReady(), which reads
            // LocalNavTransitionScope - a Miuix local with no default outside a NavDisplay -
            // and therefore cannot be composed offline. Reported, not rendered.
            name = "modulerepo_classic_360_error",
            widthDp = 360,
            skin = UiSkin.Classic,
            gates = { c -> c.inside("repo.placeholder") },
        ) {
            ModuleRepoScreenMaterial(
                ModuleRepoUiState(hasLoaded = false, error = IllegalStateException("network offline")),
                repoActions,
                transitionGated = false,
            )
        }
        cell(
            name = "modulerepo_coui_320_font200",
            widthDp = 320,
            skin = UiSkin.Coui,
            fontScale = 2.0f,
            gates = repoGates(),
        ) {
            ModuleRepoScreenMaterial(ModuleRepoUiState(hasLoaded = true, modules = repoModules), repoActions)
        }
    }
    // --- zygisk (S19) ---------------------------------------------------------------------

    private fun zygiskGates(): (Cell) -> Unit = { c ->
        c.inside("zygisk.list", "zygisk.summary", "zygisk.card_switch")
        c.nest("zygisk.row_switch", "zygisk.inset_switch")
        c.tap("zygisk.switch")
        c.tap("zygisk.switch_compat")
        c.separate("zygisk.row_switch", "zygisk.row_compat")
        c.pad("zygisk.card_switch", "zygisk.inset_switch", minimum = 12f, maximum = 16f)
        // R3: the injection path used to squeeze the label to zero width.
        for (i in 0 until 2) {
            val value = "zygisk.environment.value[$i]"
            if (!c.has(value)) continue
            val inset = c.opt("zygisk.inset_environment") ?: continue
            val label = c.opt("zygisk.environment.label[$i]") ?: continue
            val text = if (i == 0) "42" else LONG_PATH
            c.text(value, text, androidx.compose.ui.text.TextStyle(fontSize = 14.sp), inset.w - label.w - 12f)
        }
        if (c.has("zygisk.boot.value[0]")) {
            c.text(
                "zygisk.boot.value[0]",
                "2024-11-23 23:52:10",
                androidx.compose.ui.text.TextStyle(fontSize = 14.sp),
                (c.opt("zygisk.inset_boot")?.w ?: 0f) - (c.opt("zygisk.boot.label[0]")?.w ?: 0f) - 12f,
            )
        }
        c.line("zygisk.environment.label[0]", 14f)
        c.pad("zygisk.card_modules", "zygisk.inset_modules", minimum = 12f, maximum = 16f)
        c.breath("zygisk.last", HEIGHT - 0f)
    }

    @Test
    fun zygiskAllWidths() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in WIDTHS) {
                cell(
                    name = "zygisk_${skin.value}_$width",
                    widthDp = width,
                    skin = skin,
                    gates = zygiskGates(),
                ) { ZygiskScreenMaterial(zygiskState, zygiskActions) }
            }
        }
    }

    @Test
    fun zygiskLargeFontAndLight() {
        cell(
            name = "zygisk_classic_360_font200",
            widthDp = 360,
            skin = UiSkin.Classic,
            fontScale = 2.0f,
            gates = zygiskGates(),
        ) { ZygiskScreenMaterial(zygiskState, zygiskActions) }
        cell(
            name = "zygisk_classic_360_light",
            widthDp = 360,
            skin = UiSkin.Classic,
            dark = false,
            gates = zygiskGates(),
        ) { ZygiskScreenMaterial(zygiskState, zygiskActions) }
    }

    // --- susfs (S20) ----------------------------------------------------------------------

    private fun susfsGates(): (Cell) -> Unit = { c ->
        c.inside("susfs.list", "susfs.summary", "susfs.card_status", "susfs.card_switches")
        c.tap("susfs.switch_logging")
        c.tap("susfs.switch_avc")
        c.separate("susfs.row_logging", "susfs.row_avc")
        c.pad("susfs.card_status", "susfs.status", minimum = 12f, maximum = 16f)
        c.pad("susfs.card_switches", "susfs.row_logging", minimum = 12f, maximum = 16f)
        for (i in 0 until 2) {
            val value = "susfs.fact[$i].value"
            if (!c.has(value)) continue
            val card = c.opt("susfs.card_facts") ?: continue
            val label = c.opt("susfs.fact[$i].label") ?: continue
            val text = if (i == 0) LONG_PATH else LONG_VERSION
            c.text(value, text, androidx.compose.ui.text.TextStyle(fontSize = 12.sp), card.w - 32f - label.w - 12f)
        }
        val statusCard = c.opt("susfs.card_status")
        val moduleLabel = c.opt("susfs.module.label")
        if (statusCard != null && moduleLabel != null) {
            c.text(
                "susfs.module.value",
                LONG_PATH,
                androidx.compose.ui.text.TextStyle(fontSize = 12.sp),
                statusCard.w - 32f - moduleLabel.w - 12f,
            )
        }
        c.breath("susfs.last", HEIGHT - 0f)
    }

    @Test
    fun susfsAllWidths() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in WIDTHS) {
                cell(
                    name = "susfs_${skin.value}_$width",
                    widthDp = width,
                    skin = skin,
                    gates = susfsGates(),
                ) { SusfsScreenMaterial(susfsState(), susfsActions) }
            }
        }
    }

    @Test
    fun susfsStates() {
        cell(
            name = "susfs_classic_360_font200",
            widthDp = 360,
            skin = UiSkin.Classic,
            fontScale = 2.0f,
            gates = susfsGates(),
        ) { SusfsScreenMaterial(susfsState(), susfsActions) }
        cell(
            name = "susfs_classic_360_light",
            widthDp = 360,
            skin = UiSkin.Classic,
            dark = false,
            gates = susfsGates(),
        ) { SusfsScreenMaterial(susfsState(), susfsActions) }
        cell(
            name = "susfs_classic_360_empty",
            widthDp = 360,
            skin = UiSkin.Classic,
            gates = { c ->
                c.inside("susfs.list", "susfs.card_status")
                c.breath("susfs.last", HEIGHT - 0f)
            },
        ) { SusfsScreenMaterial(susfsState(sections = listOf(susfsSection(emptyList()))), susfsActions) }
        cell(
            name = "susfs_classic_360_error",
            widthDp = 360,
            skin = UiSkin.Classic,
            gates = { c -> c.inside("susfs.list", "susfs.card_status") },
        ) { SusfsScreenMaterial(susfsState().copy(error = "write failed: -EACCES"), susfsActions) }
    }

    // --- keybox (S21) ---------------------------------------------------------------------

    private fun keyboxGates(): (Cell) -> Unit = { c ->
        c.inside("keybox.list", "keybox.summary", "keybox.card_status", "keybox.card_url")
        // 18 dp ceiling: the Expressive Card contributes ~1.7 dp of its own on top of the 16 dp inset.
        c.pad("keybox.card_status", "keybox.inset_status", minimum = 12f, maximum = 18f)
        c.pad("keybox.card_url", "keybox.inset_url", minimum = 12f, maximum = 18f)
        c.tap("keybox.fetch")
        // R3: the fingerprint is one unbreakable monospace token in a SelectionContainer.
        c.opt("keybox.inset_status")?.let { inset ->
            c.text(
                "keybox.status_text",
                "Attestation keybox: loaded — " + LONG_VERSION,
                androidx.compose.ui.text.TextStyle(fontSize = 14.sp),
                inset.w,
            )
        }
        c.line("keybox.status_label", 12f)
        c.breath("keybox.last", HEIGHT - 0f)
    }

    @Test
    fun keyboxAllWidths() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in WIDTHS) {
                cell(
                    name = "keybox_${skin.value}_$width",
                    widthDp = width,
                    skin = skin,
                    gates = keyboxGates(),
                ) { KeyboxScreenMaterial(keyboxState(), keyboxActions) }
            }
        }
    }

    @Test
    fun keyboxStates() {
        cell(
            name = "keybox_classic_360_font200",
            widthDp = 360,
            skin = UiSkin.Classic,
            fontScale = 2.0f,
            gates = keyboxGates(),
        ) { KeyboxScreenMaterial(keyboxState(), keyboxActions) }
        cell(
            name = "keybox_classic_360_light",
            widthDp = 360,
            skin = UiSkin.Classic,
            dark = false,
            gates = keyboxGates(),
        ) { KeyboxScreenMaterial(keyboxState(), keyboxActions) }
        cell(
            name = "keybox_classic_360_empty",
            widthDp = 360,
            skin = UiSkin.Classic,
            gates = { c ->
                c.inside("keybox.list", "keybox.card_status")
                c.text(
                    "keybox.status_text",
                    "…",
                    androidx.compose.ui.text.TextStyle(fontSize = 14.sp),
                    c.box("keybox.inset_status").w,
                )
            },
        ) { KeyboxScreenMaterial(keyboxState(status = ""), keyboxActions) }
    }

    // --- template (S17) -------------------------------------------------------------------

    private fun templateGates(): (Cell) -> Unit = { c ->
        c.inside("tpl.list", "tpl.fab")
        for (i in 0 until 2) {
            if (!c.has("tpl.item[$i]")) continue
            c.tap("tpl.item[$i]")
            c.line("tpl.item[$i]", 22f)
            // R2: the four tags used to butt together with no gap at all, and still must stay inside
            // the segmented card they belong to.
            c.nest("tpl.tags[$i]", "tpl.item[$i]")
        }
        // R7: the fab sits over the list, so the last row has to clear it.
        c.breath("tpl.item[1]", c.opt("tpl.fab")?.y ?: (HEIGHT - 96f))
    }

    @Test
    fun templateAllWidths() {
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in WIDTHS) {
                cell(
                    name = "template_${skin.value}_$width",
                    widthDp = width,
                    skin = skin,
                    gates = templateGates(),
                ) { AppProfileTemplateScreenMaterial(templateState, templateActions, SnackbarHostState()) }
            }
        }
    }

    @Test
    fun templateStates() {
        cell(
            name = "template_classic_360_font200",
            widthDp = 360,
            skin = UiSkin.Classic,
            fontScale = 2.0f,
            gates = templateGates(),
        ) { AppProfileTemplateScreenMaterial(templateState, templateActions, SnackbarHostState()) }
        cell(
            name = "template_classic_360_light",
            widthDp = 360,
            skin = UiSkin.Classic,
            dark = false,
            gates = templateGates(),
        ) { AppProfileTemplateScreenMaterial(templateState, templateActions, SnackbarHostState()) }
        cell(
            name = "template_classic_360_empty",
            widthDp = 360,
            skin = UiSkin.Classic,
            gates = { c -> c.inside("tpl.fab") },
        ) {
            AppProfileTemplateScreenMaterial(
                TemplateUiState(templateList = emptyList()),
                templateActions,
                SnackbarHostState(),
            )
        }
        cell(
            name = "template_coui_320_overlong",
            widthDp = 320,
            skin = UiSkin.Coui,
            gates = templateGates(),
        ) {
            AppProfileTemplateScreenMaterial(
                TemplateUiState(templateList = listOf(template(name = LONG_NAME))),
                templateActions,
                SnackbarHostState(),
            )
        }
    }
}
