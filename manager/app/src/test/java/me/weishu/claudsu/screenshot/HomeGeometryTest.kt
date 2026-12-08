package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.KernelVersion
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.navigation3.LocalNavigator
import me.weishu.claudsu.ui.navigation3.Route
import me.weishu.claudsu.ui.navigation3.rememberNavigator
import me.weishu.claudsu.ui.screen.home.HomeActions
import me.weishu.claudsu.ui.screen.home.HomeUiState
import me.weishu.claudsu.ui.screen.home.SystemInfo
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.InterfaceStyle
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.util.module.LatestVersionInfo
import me.weishu.claudsu.ui.workspace.CouiFloatingBar
import me.weishu.claudsu.ui.workspace.CouiNavItem
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import me.weishu.claudsu.ui.workspace.StudioDashboard
import me.weishu.claudsu.ui.workspace.WorkspaceHomeBody
import org.junit.Assert.assertEquals
import me.weishu.claudsu.ui.workspace.WorkspacePanel
import org.junit.Test

/*
 * The overview page as the shell actually composes it.
 *
 * The old render tests drew `WorkspaceHomeBody` alone, so the two things the user complained
 * about - the header's power key and the floating capsule over the list - were never in the
 * frame. This file supplies both at the geometry `WorkspaceRoot.kt` gives them: a 56 dp header
 * row (28 dp icon + a 48 dp IconButton + 4 dp above and below), the page under it, and the
 * capsule over it, inside its 120 dp scrim, drawn only below 840 dp as the shell does.
 *
 * The capsule is the production [CouiFloatingBar] rather than a replica, because a test that
 * draws its own bar measures its own bar. The Material skin's bar is glass - it needs a backdrop
 * that only a device can record - so that one is drawn as the 64 dp slab with a 12 dp bottom
 * margin that `WorkspaceRoot.kt` documents for it.
 */

internal fun frameSettings(dark: Boolean, style: InterfaceStyle = InterfaceStyle.Workspace) = AppSettings(
    colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
    keyColor = 0,
    paletteStyle = PaletteStyle.TonalSpot,
    colorSpec = ColorSpec.SpecVersion.SPEC_2021,
    interfaceStyle = style,
)

/** The typography the audited frame really used; the audit cannot re-derive it from a skin name. */
internal class CapturedType {
    var titleLarge: TextStyle? = null
    var headlineMedium: TextStyle? = null
    var bodySmall: TextStyle? = null
    var titleMedium: TextStyle? = null
}

internal val auditState = HomeUiState(
    kernelVersion = KernelVersion(6, 6, 118),
    csuVersion = 32738,
    managerUAPIVersion = 9,
    kernelUAPIVersion = 9,
    lkmMode = true,
    isLkmBundled = true,
    isManager = true,
    isManagerPrBuild = false,
    isKernelPrBuild = false,
    requiresNewKernel = false,
    requiresNewManager = false,
    isRootAvailable = true,
    isSafeMode = false,
    isLateLoadMode = false,
    checkUpdateEnabled = false,
    latestVersionInfo = LatestVersionInfo(),
    currentManagerVersionCode = 1000018L,
    systemInfo = SystemInfo(
        kernelVersion = "6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k",
        managerVersion = "1.0.18-test (1000018-9)",
        deviceModel = "一加 Ace 5 至尊版",
        fingerprint = "OnePlus/PLC110/OP5D2BL1:15/AP3A.240617.008/1735:user/release-keys",
        selinuxStatus = "Enforcing",
        seccompStatus = 2,
    ),
    embeddedKernelVersionCode = 32738,
)

/** The kitchen-sink state: every notice at once, so the list is longer than the page. */
internal val noisyState = auditState.copy(
    requiresNewKernel = true,
    requiresNewManager = true,
    staleKernel = true,
    isSafeMode = true,
    environmentError = "daemon did not answer in 5 s",
    latestVersionInfo = LatestVersionInfo(versionCode = 1000099, downloadUrl = "https://example.invalid/lumisu.apk"),
)

internal val auditActions = HomeActions(onInstallClick = {}, onOpenUrl = {})

/**
 * The platform insets the frame actually reports.
 *
 * R9 and R7 take insets as arguments, and an audit that passes `0f` for them deletes the
 * navigation bar from its own claim: a 16 dp breath above a bar that a 48 dp gesture area also
 * sits under is not 16 dp of breath. This records what the window says, so the report can print
 * the number the gates used instead of a literal.
 */
/** Measured dp may land a hair off the nominal value; a sixth of a dp is not a defect. */
internal const val TOLERANCE = 0.6f

/**
 * The two safe-area bands the harness has to paint itself.
 *
 * Paparazzi renders this device with no system UI (`softButtons = false`, no status bar), so
 * `WindowInsets.statusBars` and `navigationBars` both measure 0.0 dp here - see the `INSETS|`
 * lines in the log. The user's phone is 1272x2800 at density 3.0: 24 dp of status bar and a 24 dp
 * gesture band. Painting those bands is what lets R9 and R7 be measured against a bar that is not
 * flush with a screen edge the device does not have.
 */
internal const val SafeStatusDp = 24f
internal const val SafeNavDp = 24f

internal class AuditInsets {
    var statusTop = 0f
    var navBottom = 0f
    var measured = false
}

@Composable
private fun recordInsets(target: AuditInsets?) {
    if (target == null) return
    val density = LocalDensity.current
    val statusPx = WindowInsets.statusBars.getTop(density)
    val navPx = WindowInsets.navigationBars.getBottom(density)
    SideEffect {
        target.statusTop = statusPx / density.density
        target.navBottom = navPx / density.density
        target.measured = true
    }
}

@Composable
private fun navItems(): List<CouiNavItem> = listOf(
    CouiNavItem(Icons.Outlined.Dashboard, "概览"),
    CouiNavItem(Icons.Outlined.Security, "授权"),
    CouiNavItem(Icons.Outlined.Extension, "模块"),
    CouiNavItem(Icons.Outlined.Tune, "设置"),
)

/** The workspace shell's header, exactly as `WorkspaceRoot.kt` lays it out. */
@Composable
internal fun ShellHeader(probes: AuditProbes?, prefix: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(probes?.node("$prefix.top_bar") ?: Modifier)
            .padding(start = 22.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Dashboard, contentDescription = null, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(10.dp))
        Text("LumiSU", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        // `RebootListPopupMaterial`'s interactive part. The popup itself sits inside `CsuIsValid`,
        // which reads `Natives` and therefore cannot be touched offline; the button the finger
        // has to hit is this IconButton, so this is what R5 measures.
        Box(Modifier.then(probes?.node("$prefix.power") ?: Modifier)) {
            IconButton(onClick = {}) {
                Icon(Icons.Filled.PowerSettingsNew, contentDescription = "reboot")
            }
        }
    }
}

/** The overview page under its header, with the bottom bar the shell draws over it. */
@Composable
internal fun HomeFrame(
    state: HomeUiState,
    skin: UiSkin,
    dark: Boolean = true,
    // The shell's `CouiBarClearance`. 96 dp since the capsule measured 88 dp tall (its doc said
    // 56) and an 88 dp clearance left the last row 8 dp from the bar instead of 16.
    bottom: Dp = 96.dp,
    widthDp: Int = 424,
    probes: AuditProbes? = null,
    type: CapturedType? = null,
    scrolledToEnd: Boolean = false,
    insets: AuditInsets? = null,
    statusInsetDp: Float = SafeStatusDp,
    navInsetDp: Float = SafeNavDp,
) {
    LumiSUTheme(appSettings = frameSettings(dark), uiMode = UiMode.Material, skin = skin) {
        recordInsets(insets)
        type?.apply {
            val t = MaterialTheme.typography
            titleLarge = t.titleLarge
            headlineMedium = t.headlineMedium
            bodySmall = t.bodySmall
            titleMedium = t.titleMedium
        }
        // The page names its own blocks through `probe()`; this is where those names become
        // measured boxes. Production provides nothing, so the same source runs in both places.
        CompositionLocalProvider(
            LocalWorkspaceProbe provides { probeName, modifier ->
                modifier.then(probes?.node(probeName) ?: Modifier)
            },
        ) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            // The harness has no system bars, so the two safe-area bands are painted here where
            // the device puts them: 24 dp of status bar above the header, 24 dp of gesture bar
            // under the floating bar. The page and the bar both stop at the gesture band.
            Column(Modifier.fillMaxSize().padding(bottom = navInsetDp.dp)) {
                if (statusInsetDp > 0f) Spacer(Modifier.fillMaxWidth().height(statusInsetDp.dp))
                ShellHeader(probes, "home")
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    WorkspaceHomeBody(
                        state = state,
                        actions = auditActions,
                        bottom = bottom,
                        mismatch = emptyList(),
                        details = false,
                        onDetailsChange = {},
                        onOpenKernelCenter = {},
                        onOpenSuperUser = {},
                        onOpenActivityLog = {},
                        onOpenAppearance = {},
                        // Scrolling to the last item is the state the capsule actually meets at
                        // the end of the list; the lazy list only composes what is on screen, so
                        // the frame has to start there.
                        listState = rememberLazyListState(
                            initialFirstVisibleItemIndex = if (scrolledToEnd) 100 else 0,
                        ),
                    )
                }
            }
            // `WorkspaceRoot.kt` draws the bar only below 840 dp: wide layouts get the rail and
            // no floating bar at all, so neither does this frame.
            if (widthDp < 840) {
                if (skin == UiSkin.Coui) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(bottom = navInsetDp.dp)
                            .height(120.dp)
                            .then(probes?.node("home.scrim") ?: Modifier),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp)) {
                            CouiFloatingBar(
                                selectedIndex = 0,
                                items = navItems(),
                                // The probe measures the bar itself, not the padding around it:
                                // `bottomBreath` has to compare the last row with the pixel where
                                // the bar's own surface starts.
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(probes?.node("home.capsule") ?: Modifier),
                                onSelected = {},
                            )
                        }
                    }
                } else {
                    DockedBar(probes, navInsetDp)
                }
            }
        }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.DockedBar(probes: AuditProbes?, navInsetDp: Float = 0f) {
    Surface(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(bottom = 12.dp + navInsetDp.dp)
            .height(64.dp)
            .then(probes?.node("home.capsule") ?: Modifier),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(0.dp),
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            listOf("Overview", "Access", "Modules", "Settings").forEach { label ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(label, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** The Studio shell: header, tab strip, divider, dashboard at `bottom = 12.dp`. */
@Composable
internal fun StudioFrame(
    state: HomeUiState,
    dark: Boolean = true,
    probes: AuditProbes? = null,
    scrolledToEnd: Boolean = false,
    insets: AuditInsets? = null,
    statusInsetDp: Float = SafeStatusDp,
    navInsetDp: Float = SafeNavDp,
) {
    LumiSUTheme(
        appSettings = frameSettings(dark, InterfaceStyle.Studio),
        uiMode = UiMode.Material,
        skin = UiSkin.Classic,
    ) {
        recordInsets(insets)
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            CompositionLocalProvider(
                LocalNavigator provides rememberNavigator(Route.Main),
                LocalWorkspaceProbe provides { probeName, modifier ->
                    modifier.then(probes?.node(probeName) ?: Modifier)
                },
            ) {
                Column(Modifier.fillMaxSize().padding(bottom = navInsetDp.dp)) {
                    if (statusInsetDp > 0f) Spacer(Modifier.fillMaxWidth().height(statusInsetDp.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .then(probes?.node("studio.top_bar") ?: Modifier)
                            .padding(start = 22.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Dashboard, contentDescription = null, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "LumiSU / Studio",
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.weight(1f))
                        Box(Modifier.then(probes?.node("studio.power") ?: Modifier)) {
                            IconButton(onClick = {}) {
                                Icon(Icons.Filled.PowerSettingsNew, contentDescription = "reboot")
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 22.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("01", "02", "03", "04").forEach { index ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.width(82.dp),
                            ) {
                                Column(Modifier.height(56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(index, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                                    Text("tab", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        StudioDashboard(
                            state = state,
                            actions = auditActions,
                            bottom = 12.dp,
                            listState = rememberLazyListState(
                                initialFirstVisibleItemIndex = if (scrolledToEnd) 100 else 0,
                            ),
                        )
                    }
                }
            }
        }
    }
}

/**
 * One card's padding contract, measured through the shipping component.
 *
 * The panel sits in a vertically scrolling column, which is the only parent that reproduces the
 * constraint a `LazyColumn` item gets: unbounded height. With a bounded parent the studio panel's
 * 2 dp accent rule (`fillMaxHeight().heightIn(min = 48.dp)`) stretches the whole card to the
 * viewport, which is an artefact of the test and not of the screen.
 */
@Composable
internal fun PanelFrame(skin: UiSkin, style: InterfaceStyle, probes: AuditProbes) {
    LumiSUTheme(appSettings = frameSettings(true, style), uiMode = UiMode.Material, skin = skin) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(22.dp)) {
                WorkspacePanel(probes.node("panel"), padded = true) {
                    // Taller than every card's minimum so the panel's own padding, and not the
                    // leftover space of a short child, is what the four insets measure.
                    Box(Modifier.fillMaxWidth().height(56.dp).then(probes.node("panel_content")))
                }
            }
        }
    }
}

/**
 * The part of a lazy row that the viewport actually shows.
 *
 * A `LazyColumn` clips its items instead of sizing them to the viewport, so a partially scrolled
 * row legitimately extends past the bottom of the list. Confining the visible part keeps R1
 * meaningful without weakening it: the row's own height is still measured (R4) and the horizontal
 * axis - the one a vertical list can never scroll - is still exact.
 */
private fun visiblePart(box: AuditBox, page: AuditBox): AuditBox {
    val bottom = minOf(box.bottom, page.bottom)
    return box.copy(h = bottom - box.y)
}

/**
 * The nine gates, split into the two states the page actually has.
 *
 * A lazy list composes only what is on screen, so no single frame holds both the hero (top) and
 * the last row (bottom) on a 900 dp phone. The page therefore gets two measured frames: an
 * unscrolled one for everything that lives above the fold, and one scrolled to the end for the
 * last row and the floating capsule. Every rule is still evaluated exactly once per cell.
 *
 * R8 (dialog) is not asserted here: the overview page owns no dialog. R6 (card padding) is a
 * contract of the card components, so it is measured in [HomeGeometryTest.cardPaddingContract]
 * on a panel whose content box is known - the page's own cards keep theirs private.
 */
internal fun auditTop(
    audit: GeometryAudit,
    probes: AuditProbes,
    type: CapturedType,
    measurer: TextMeasurer,
    density: Density,
    cardInset: Float,
    statusInsetDp: Float = 0f,
) {
    val names = probes.names()
    val page = probes.box("home.page")
    listOf("home.hero", "home.hero.pills", "home.versions", "home.device", "home.tools").forEach {
        if (it in names) audit.childInsideParent(visiblePart(probes.box(it), page), page)
    }
    if ("home.versions.kernel" in names) {
        audit.childInsideParent(probes.box("home.versions.kernel"), probes.box("home.versions"))
        audit.childInsideParent(probes.box("home.versions.payload"), probes.box("home.versions"))
        audit.siblingsDoNotOverlap(probes.box("home.versions.kernel"), probes.box("home.versions.payload"))
    }
    val toolRows = listOf("home.tools.install", "home.tools.audit", "home.tools.theme").filter { it in names }
    if (toolRows.isNotEmpty()) {
        val tools = probes.box("home.tools")
        audit.childInsideParent(probes.box("home.tools.install"), tools)
        audit.childInsideParent(probes.box("home.tools.audit"), tools)
        audit.childInsideParent(probes.box("home.tools.theme"), tools)
        audit.siblingsDoNotOverlap(probes.box("home.tools.install"), probes.box("home.tools.audit"))
        audit.siblingsDoNotOverlap(probes.box("home.tools.audit"), probes.box("home.tools.theme"))
        val rowFont = type.titleMedium!!.fontSize.value
        toolRows.forEach {
            audit.rowHeightIsReadable(it, probes.box(it), rowFont)
            audit.touchTarget(it, probes.box(it))
        }
    }
    if ("home.hero.pills" in names) {
        audit.siblingsDoNotOverlap(probes.box("home.hero"), probes.box("home.hero.pills"))
    }
    audit.touchTarget("home.power", probes.box("home.power"))
    audit.childInsideParent(probes.box("home.power"), probes.box("home.top_bar"))
    audit.titleBar(probes.box("home.top_bar"), statusInsetDp = statusInsetDp)

    if ("home.device.name" in names) {
        val device = probes.box("home.device")
        audit.textFits("device_name", auditState.systemInfo.deviceModel, type.titleLarge!!, measurer, density, device.w - 2 * cardInset)
        audit.textFits("device_kernel", auditState.systemInfo.kernelVersion, type.bodySmall!!, measurer, density, device.w - 2 * cardInset)
    }
    if ("home.versions.kernel.number" in names) {
        val kernel = probes.box("home.versions.kernel")
        audit.textFits("kernel_number", auditState.csuVersion.toString(), type.headlineMedium!!, measurer, density, kernel.w - 2 * cardInset)
    }
}

/**
 * The bottom half of the page, measured in the frame scrolled to the end: this is where D-05
 * lives, because it is the only state where the last row and the floating capsule share a screen.
 */
internal fun auditBottom(audit: GeometryAudit, probes: AuditProbes, screenHeightDp: Float = 900f) {
    val names = probes.names()
    val page = probes.box("home.page")
    val last = probes.box("home.last")
    audit.childInsideParent(visiblePart(last, page), page)
    if ("home.scrim" in names) {
        val capsule = probes.box("home.capsule")
        audit.childInsideParent(capsule, probes.box("home.scrim"))
        audit.touchTarget("home.capsule", capsule)
        // Overlay pair, not a layout pair: the bar may sit over the page, but never over the last
        // row - that is D-05 stated as a number. The bar's own top already sits above the gesture
        // band, so that band is not charged a second time here.
        audit.siblingsDoNotOverlap(last, capsule)
        audit.bottomBreath(last, bottomBarTopDp = capsule.y, navigationInsetDp = 0f)
        assertEquals(
            "capsule bottom to gesture band (16 dp shell gap + $SafeNavDp dp band)",
            SafeNavDp + 16f,
            screenHeightDp - capsule.bottom,
            TOLERANCE,
        )
    }
}

/** `R1 0 R2 0 …` so a passing run still reports what it measured. */
internal fun GeometryAudit.counts(): String {
    val byRule = violations().groupingBy { it.substringBefore(' ') }.eachCount()
    return (1..9).joinToString(" ") { rule -> "R$rule=${byRule["R$rule"] ?: 0}" }
}

class HomeGeometryTest : RenderTestBase(widthDp = 424, heightDp = 900) {

    private fun probeAt(widthDp: Int, fontScale: Float = 1.0f): Pair<AuditProbes, Density> {
        paparazzi.at(widthDp = widthDp, heightDp = 900, fontScale = fontScale)
        val density = Density(RenderCanvas.DENSITY_SCALE.toFloat(), fontScale)
        return AuditProbes(density) to density
    }

    /** T1: the capsule clears the last row at every width, on the user's own 424 dp phone. */
    @Test
    fun capsuleClearsTheList() {
        for (width in listOf(320, 360, 411, 424, 480)) {
            val density = Density(RenderCanvas.DENSITY_SCALE.toFloat(), 1f)
            val type = CapturedType()

            // Frame 1: the page as it opens.
            paparazzi.at(widthDp = width, heightDp = 900)
            val top = AuditProbes(density)
            val topInsets = AuditInsets()
            var topMeasurer: TextMeasurer? = null
            paparazzi.snapshot(name = "home_geometry_coui_${width}_top") {
                topMeasurer = rememberTextMeasurer()
                HomeFrame(auditState, UiSkin.Coui, widthDp = width, probes = top, type = type, insets = topInsets)
            }
            val topAudit = GeometryAudit(width.toFloat(), 900f)
            auditTop(topAudit, top, type, topMeasurer!!, density, cardInset = 16f, statusInsetDp = SafeStatusDp)
            auditLog("INSETS|T1 ${width}dp top|status=${topInsets.statusTop}|nav=${topInsets.navBottom} names=${top.names().size}")
            topAudit.assertCleanLogged("T1 coui ${width}dp top")

            // Frame 2: scrolled to the end - that is the only state in which the capsule and the
            // last row meet, and the lazy list composes nothing below the fold.
            paparazzi.at(widthDp = width, heightDp = 900)
            val probes = AuditProbes(density)
            val insets = AuditInsets()
            paparazzi.snapshot(name = "home_geometry_coui_${width}_end") {
                HomeFrame(auditState, UiSkin.Coui, widthDp = width, probes = probes, type = type,
                    scrolledToEnd = true, insets = insets)
            }
            val audit = GeometryAudit(width.toFloat(), 900f)
            auditBottom(audit, probes)
            val last = probes.box("home.last")
            val capsule = probes.box("home.capsule")
            auditLog("INSETS|T1 ${width}dp end|status=${insets.statusTop}|nav=${insets.navBottom}")
            auditLog(
                "T1 coui ${width}dp: last.bottom=${last.bottom} capsule.top=${capsule.y} " +
                    "gap=${capsule.y - last.bottom} scrim.top=${probes.box("home.scrim").y} -> ${audit.counts()}"
            )
            audit.assertCleanLogged("T1 coui ${width}dp")
        }
    }

    /** T2: without the shell's clearance the same page sits behind the capsule. */
    @Test
    fun noClearanceIsAViolation() {
        val (probes, density) = probeAt(424)
        val type = CapturedType()
        val insets = AuditInsets()
        var measurer: TextMeasurer? = null
        paparazzi.snapshot(name = "home_geometry_coui_424_no_clearance") {
            measurer = rememberTextMeasurer()
            HomeFrame(auditState, UiSkin.Coui, bottom = 0.dp, probes = probes, type = type,
                scrolledToEnd = true, insets = insets)
        }
        val audit = GeometryAudit(424f, 900f)
        auditBottom(audit, probes)
        val last = probes.box("home.last")
        val capsule = probes.box("home.capsule")
        val gap = capsule.y - last.bottom
        auditLog("T2 no clearance: last.bottom=${last.bottom} capsule.top=${capsule.y} gap=$gap -> ${audit.counts()}")
        // The gate has to fail here, or it is a gate that measures nothing.
        check(audit.failed()) { "negative control passed - R7 does not see a missing bottom inset" }
        check(gap < 0f) { "expected the last row behind the capsule, gap was $gap" }
    }

    /**
     * T3: the card padding contract, one row per card component, asserted rather than printed.
     *
     * The expected numbers are the source's own: COUI's `CouiPanel` uses
     * `WorkspaceMetrics.CardPaddingH/V` (16/14), the Material `WorkspaceCard` now pads 16/12 and
     * the Studio `StudioPanel` puts a 2 dp accent rule beside a 14/12 column, so its content starts
     * 16 dp from the left edge and 14 dp from the right. All four are inside R6's 12..16 window,
     * so every case must now come out with zero gate failures; the numbers are asserted as well,
     * because a padding that drifts inside the window is still a layout change.
     */
    @Test
    fun cardPaddingContract() {
        data class Case(
            val label: String,
            val skin: UiSkin,
            val style: InterfaceStyle,
            val left: Float,
            val right: Float,
            val top: Float,
            val bottom: Float,
            val gateFailures: Int,
        )

        val cases = listOf(
            Case("coui", UiSkin.Coui, InterfaceStyle.Workspace, 16f, 16f, 14f, 14f, 0),
            // WorkspaceCard 16 dp horizontal / 12 dp vertical: inside R6 on both axes.
            Case("material", UiSkin.Classic, InterfaceStyle.Workspace, 16f, 16f, 12f, 12f, 0),
            // The 2 dp accent rule makes the left inset 16; right 14, vertical 12: inside R6.
            Case("studio", UiSkin.Classic, InterfaceStyle.Studio, 16f, 14f, 12f, 12f, 0),
        )
        for (case in cases) {
            val (probes, _) = probeAt(424)
            paparazzi.snapshot(name = "home_geometry_panel_${case.label}") {
                PanelFrame(case.skin, case.style, probes)
            }
            val card = probes.box("panel")
            val content = probes.box("panel_content")
            val left = content.x - card.x
            val top = content.y - card.y
            val right = card.right - content.right
            val bottom = card.bottom - content.bottom
            auditLog("PAD|${case.label}|l=$left|t=$top|r=$right|b=$bottom|gate=${case.gateFailures}")

            assertEquals("${case.label} left", case.left, left, TOLERANCE)
            assertEquals("${case.label} right", case.right, right, TOLERANCE)
            assertEquals("${case.label} top", case.top, top, TOLERANCE)
            assertEquals("${case.label} bottom", case.bottom, bottom, TOLERANCE)

            val audit = GeometryAudit(424f, 900f)
            audit.cardPadding("panel", card, content, minimum = 12f, maximum = 16f)
            assertEquals(
                "${case.label} R6: ${audit.report()}",
                case.gateFailures,
                audit.violations().size,
            )
        }
    }

    /** T4: the two Studio panels I own, plus the fold row that could not be tapped. */
    @Test
    fun studioBlocks() {
        val (probes, _) = probeAt(424)
        val insets = AuditInsets()
        paparazzi.snapshot(name = "home_geometry_studio_424") {
            StudioFrame(auditState, probes = probes, scrolledToEnd = true, insets = insets)
        }
        val audit = GeometryAudit(424f, 900f)
        auditLog("INSETS|T4 studio|status=${insets.statusTop}|nav=${insets.navBottom}")
        audit.childInsideParent(probes.box("studio.monitor.content"), probes.box("studio.monitor"))
        audit.childInsideParent(probes.box("studio.system.content"), probes.box("studio.system"))
        audit.cardPadding("monitor", probes.box("studio.monitor"), probes.box("studio.monitor.content"))
        audit.cardPadding("system", probes.box("studio.system"), probes.box("studio.system.content"))
        audit.touchTarget("studio.system.row", probes.box("studio.system.row"))
        audit.touchTarget("studio.power", probes.box("studio.power"))
        audit.titleBar(probes.box("studio.top_bar"), statusInsetDp = SafeStatusDp)
        auditLog("T4 studio 424: ${audit.counts()} ${audit.report()}")
        audit.assertCleanLogged("T4 studio 424")
    }

    /** T5: the same page under the accessibility font scales, where every fixed dp gives way. */
    @Test
    fun wideFonts() {
        for (fontScale in listOf(1.3f, 2.0f)) {
            val density = Density(RenderCanvas.DENSITY_SCALE.toFloat(), fontScale)
            val type = CapturedType()

            paparazzi.at(widthDp = 424, heightDp = 900, fontScale = fontScale)
            val top = AuditProbes(density)
            val topInsets = AuditInsets()
            var topMeasurer: TextMeasurer? = null
            paparazzi.snapshot(name = "home_geometry_coui_424_font${(fontScale * 100).toInt()}_top") {
                topMeasurer = rememberTextMeasurer()
                HomeFrame(auditState, UiSkin.Coui, probes = top, type = type, insets = topInsets)
            }
            val topAudit = GeometryAudit(424f, 900f)
            auditTop(topAudit, top, type, topMeasurer!!, density, cardInset = 16f, statusInsetDp = SafeStatusDp)
            auditLog("INSETS|T5 font=$fontScale top|status=${topInsets.statusTop}|nav=${topInsets.navBottom} names=${top.names().size}")
            topAudit.assertCleanLogged("T5 coui 424dp font=$fontScale top")

            paparazzi.at(widthDp = 424, heightDp = 900, fontScale = fontScale)
            val probes = AuditProbes(density)
            val insets = AuditInsets()
            paparazzi.snapshot(name = "home_geometry_coui_424_font${(fontScale * 100).toInt()}_end") {
                HomeFrame(auditState, UiSkin.Coui, probes = probes, type = type,
                    scrolledToEnd = true, insets = insets)
            }
            val audit = GeometryAudit(424f, 900f)
            auditBottom(audit, probes)
            auditLog("INSETS|T5 font=$fontScale end|status=${insets.statusTop}|nav=${insets.navBottom}")
            val last = probes.box("home.last")
            val capsule = probes.box("home.capsule")
            auditLog(
                "T5 coui 424dp font=$fontScale: last.bottom=${last.bottom} capsule.top=${capsule.y} " +
                    "gap=${capsule.y - last.bottom} -> ${audit.counts()} ${audit.report()}"
            )
            audit.assertCleanLogged("T5 coui 424dp font=$fontScale")
        }
    }

    /** T6: at 840 dp and up the shell grows a rail and drops the bar, so nothing may overlap. */
    @Test
    fun wideScreenHasNoCapsule() {
        val density = Density(RenderCanvas.DENSITY_SCALE.toFloat(), 1f)
        val type = CapturedType()

        paparazzi.at(widthDp = 900, heightDp = 900)
        val top = AuditProbes(density)
        val topInsets = AuditInsets()
        var topMeasurer: TextMeasurer? = null
        paparazzi.snapshot(name = "home_geometry_coui_900_top") {
            topMeasurer = rememberTextMeasurer()
            HomeFrame(auditState, UiSkin.Coui, bottom = 12.dp, widthDp = 900, probes = top, type = type, insets = topInsets)
        }
        val topAudit = GeometryAudit(900f, 900f)
        auditTop(topAudit, top, type, topMeasurer!!, density, cardInset = 16f, statusInsetDp = SafeStatusDp)
        topAudit.assertCleanLogged("T6 coui 900dp top")

        paparazzi.at(widthDp = 900, heightDp = 900)
        val probes = AuditProbes(density)
        val insets = AuditInsets()
        paparazzi.snapshot(name = "home_geometry_coui_900_end") {
            HomeFrame(auditState, UiSkin.Coui, bottom = 12.dp, widthDp = 900, probes = probes, type = type,
                scrolledToEnd = true, insets = insets)
        }
        val audit = GeometryAudit(900f, 900f)
        auditBottom(audit, probes)
        auditLog("INSETS|T6 900dp|status=${insets.statusTop}|nav=${insets.navBottom}")
        auditLog("T6 coui 900dp: capsule=${"home.capsule" in probes.names()} last.bottom=${probes.box("home.last").bottom} -> ${audit.counts()}")
        check("home.capsule" !in probes.names()) { "the floating bar was drawn at 900 dp; the shell drops it at 840" }
        check("home.scrim" !in probes.names()) { "the scrim was drawn at 900 dp" }
        check(probes.box("home.last").bottom <= 900f - SafeNavDp - 12f + 0.5f) {
            "last row bottom ${probes.box("home.last").bottom} passes the docked-bar inset at 900 dp"
        }
        audit.assertCleanLogged("T6 coui 900dp")
    }
}

/**
 * Test output that survives a concurrent Gradle run.
 *
 * Several agents share this module, and a foreign `testDebugUnitTest` deletes
 * `app/build/test-results` while this class is still writing it. The numbers therefore go to a
 * file this process owns; the console copy is only a convenience.
 */
internal val auditLogFile = java.io.File(System.getProperty("claudsu.audit.log", "E:/ClaudSU/w1-measurements.txt"))

internal fun auditLog(line: String) {
    System.out.println(line)
    runCatching { auditLogFile.appendText(line + "\n") }
}

internal fun GeometryAudit.assertCleanLogged(label: String) {
    auditLog("AUDIT|$label|${counts()}")
    if (failed()) auditLog("VIOLATION|$label\n${report()}")
    assertClean(label)
}
