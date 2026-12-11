package me.weishu.claudsu.screenshot

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.Natives
import me.weishu.claudsu.data.model.AppInfo
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.appprofile.AppProfileActions
import me.weishu.claudsu.ui.screen.appprofile.AppProfileScreenMaterial
import me.weishu.claudsu.ui.screen.appprofile.AppProfileUiState
import me.weishu.claudsu.ui.screen.superuser.GroupedApps
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.util.ownerNameCache
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The per-app profile page at every width, with its geometry gates asserted on the rendered boxes.
 *
 * Two things make this page special and both decide the fixture. First, whether the root panels are
 * drawn at all is decided by `profile.allowSu`, so a fixture that grants SU renders six extra cards
 * that the non-root fixture never composes - both halves are covered here. Second, the config card
 * probes a native call (`Natives.isDefaultUmountModules`) whenever it is drawn disabled, and this
 * JVM has no `libclaudsu.so`; the fixtures therefore always leave the card enabled, which is what
 * `nonRootUseDefault = false` buys (mode Custom => `enabled = mode == Mode.Custom`).
 *
 * `Mode.Template` is never exercised: that panel lists templates through a root shell, which
 * cannot run here. `Mode.Default` is exercised only on the root branch, because the non-root card
 * is drawn disabled in that mode and then asks the native library for the platform default. Both
 * holes are named here rather than left for the next reader to rediscover.
 */
class AppProfileAuditRenderTest : RenderTestBase(widthDp = 360, heightDp = HEIGHT) {

    private companion object {
        const val HEIGHT = 900

        /** 320 is a small phone, 424 is 1272 px at 3.0, 480 is a small tablet. */
        val WIDTHS = listOf(320, 360, 411, 424, 480)

        const val LONG_LABEL = "ChinaMobileCustomizedSyncServicePartnerPushProviderInternal"
        const val LONG_PACKAGE =
            "com.chinamobile.customized.syncservice.partnerpush.provider.internal.v2"
        const val GROUP_UID = 10456
        const val GROUP_OWNER = "微信"
    }

    // --- fixtures -------------------------------------------------------------------------

    /**
     * A [Natives.Profile] is a plain data class nested in the `Natives` object; constructing it
     * does not touch `System.loadLibrary`, which only the companion `init` block does. That is why
     * this page can be rendered at all.
     */
    private fun profile(
        name: String = "claudsu.test",
        allowSu: Boolean = false,
        rootUseDefault: Boolean = true,
        nonRootUseDefault: Boolean = false,
        umountModules: Boolean = true,
    ) = Natives.Profile(
        name = name,
        allowSu = allowSu,
        rootUseDefault = rootUseDefault,
        nonRootUseDefault = nonRootUseDefault,
        umountModules = umountModules,
    )

    private fun app(label: String, pkg: String): AppInfo = AppInfo(
        label = label,
        packageInfo = PackageInfo().apply { packageName = pkg },
        profile = null,
    )

    /**
     * A uid-group row still needs [AppInfo.uid], which reads
     * `packageInfo.applicationInfo!!.uid`; the plain [app] fixture leaves that null on purpose so
     * the icon falls back to a placeholder, but the group branch resolves the owner name by uid
     * before any icon is drawn. The info here carries the uid and nothing else, so the icon loader
     * has no real package to resolve and still ends on the placeholder path.
     */
    private fun groupApp(label: String, pkg: String, uid: Int): AppInfo = AppInfo(
        label = label,
        packageInfo = PackageInfo().apply {
            packageName = pkg
            applicationInfo = ApplicationInfo().apply {
                this.packageName = pkg
                this.uid = uid
            }
        },
        profile = null,
    )

    private fun single(
        label: String,
        pkg: String,
        uid: Int,
        profile: Natives.Profile,
    ): AppProfileUiState {
        val only = app(label, pkg)
        return AppProfileUiState(
            uid = uid,
            packageName = pkg,
            profile = profile,
            appGroup = GroupedApps(
                uid = uid,
                apps = listOf(only),
                primary = only,
                anyAllowSu = profile.allowSu,
                anyCustom = !profile.nonRootUseDefault,
                shouldUmount = profile.umountModules,
            ),
            sharedUserId = "",
        )
    }

    /**
     * A uid group, the branch that renders the "affected apps" card. The owner name comes from
     * [ownerNameCache], seeded by the test before the frame; without the seed `ownerNameForUid`
     * would fall through to `Natives.getUserName`, which has no library here.
     */
    private fun groupState(profile: Natives.Profile): AppProfileUiState {
        val first = groupApp(GROUP_OWNER, "com.tencent.mm", GROUP_UID)
        val second = groupApp("${GROUP_OWNER}双开", "com.tencent.mm.dual", GROUP_UID)
        return AppProfileUiState(
            uid = GROUP_UID,
            packageName = "com.tencent.mm",
            profile = profile,
            appGroup = GroupedApps(
                uid = GROUP_UID,
                apps = listOf(first, second),
                primary = first,
                anyAllowSu = profile.allowSu,
                anyCustom = !profile.nonRootUseDefault,
                shouldUmount = profile.umountModules,
                ownerName = GROUP_OWNER,
            ),
            sharedUserId = "android.uid.tencent",
        )
    }

    private val actions = AppProfileActions(
        onBack = {},
        onLaunchApp = { _, _ -> },
        onForceStopApp = { _, _ -> },
        onRestartApp = { _, _ -> },
        onViewTemplate = {},
        onManageTemplate = {},
        onProfileChange = {},
    )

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
            uiMode = UiMode.Material,
            skin = skin,
        ) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                auditScope(content)
            }
        }
    }

    private fun cell(
        name: String,
        widthDp: Int,
        skin: UiSkin,
        fontScale: Float = 1.0f,
        dark: Boolean = true,
        height: Int = HEIGHT,
        gates: (Cell) -> Unit,
        content: @Composable () -> Unit,
    ) {
        scene = null
        paparazzi.at(widthDp = widthDp, heightDp = height, fontScale = fontScale)
        paparazzi.snapshot(name = name) { Frame(skin, dark) { content() } }
        val produced = scene ?: error("$name rendered without a probe scope")
        val names = produced.probes.names().toList()
        val audit = GeometryAudit(widthDp.toFloat(), height.toFloat())
        gates(Cell(audit, produced, widthDp, height, names))
        assertTrue("$name: no probe node was recorded", names.isNotEmpty())
        println(
            "AUDIT|$name|${skin.value}|$widthDp|$fontScale|" +
                "${audit.violations().size}|dup=${produced.probes.duplicateNames().size}"
        )
        assertTrue("$name\n" + audit.report(), !audit.failed())
    }

    private class Cell(
        val audit: GeometryAudit,
        val scene: Scene,
        val widthDp: Int,
        val heightDp: Int,
        private val names: Collection<String>,
    ) {
        val root = AuditBox("root", 0f, 0f, widthDp.toFloat(), heightDp.toFloat())

        fun has(name: String) = name in names

        fun box(name: String) = scene.probes.box(name)

        /** Boxes exist only for what the page composed; every gate skips a missing node. */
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

        fun inside(vararg nodeNames: String) {
            for (node in nodeNames) {
                val target = opt(node) ?: continue
                // Content below the fold is legitimately laid out past the viewport.
                if (target.y > heightDp || target.bottom > heightDp + 0.5f) continue
                audit.childInsideParent(target, root)
            }
        }

        fun text(
            name: String,
            content: String,
            style: TextStyle,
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

        private fun fmt(value: Float) = "%.1f".format(value)

        /**
         * The bar absorbs the status inset and the page scrolls under it. The probe sits at the end
         * of the modifier chain, past `verticalScroll`, so its height is the whole scrollable
         * content rather than the viewport - only the top edge and the width are gated here.
         */
        fun pageBelowTopBar(pageName: String, barName: String) {
            val page = opt(pageName) ?: return
            val bar = opt(barName) ?: return
            println(
                "MEASURE|bar|bottom=${fmt(bar.bottom)}|pageTop=${fmt(page.y)}" +
                    "|pageW=${fmt(page.w)}|pageH=${fmt(page.h)}"
            )
            assertTrue(
                "$pageName starts at ${fmt(page.y)} dp, above the bar bottom " +
                    "${fmt(bar.bottom)} dp",
                page.y + 0.5f >= bar.bottom,
            )
            assertTrue(
                "$pageName is ${fmt(page.w)} dp wide in a $widthDp dp viewport",
                page.w + 0.5f >= widthDp - 0.5f && page.w <= widthDp + 0.5f,
            )
        }
    }

    // --- gates ----------------------------------------------------------------------------

    private fun pageGates(label: String, uidGroup: Boolean = false): (Cell) -> Unit = { c ->
        c.pageBelowTopBar("appprofile.page", "appprofile.topbar")
        c.inside("appprofile.header", "appprofile.config")
        // The rows of the header card are rows of one card, not cards of their own.
        c.nest("appprofile.header.name", "appprofile.header")
        c.nest("appprofile.header.mode", "appprofile.header")
        c.separate("appprofile.header.name", "appprofile.header.mode")
        c.separate("appprofile.header", "appprofile.config")
        // A 16 sp headline with a two line supporting block still has to fit the row.
        c.line("appprofile.header.name", 16f, 2)
        c.line("appprofile.header.mode", 14f, 2)
        c.opt("appprofile.header.name")?.let { row ->
            println("MEASURE|row|name|x=${row.x}|y=${row.y}|w=${row.w}|h=${row.h}")
            c.text("appprofile.header.name", label, TextStyle(fontSize = 16.sp), row.w)
        }
        c.opt("appprofile.header.mode")?.let { row ->
            println("MEASURE|row|mode|x=${row.x}|y=${row.y}|w=${row.w}|h=${row.h}")
        }
        c.opt("appprofile.config")?.let { config ->
            println("MEASURE|config|y=${config.y}|w=${config.w}|h=${config.h}")
        }
        if (uidGroup) {
            c.nest("appprofile.affects", "appprofile.config")
            c.opt("appprofile.affects")?.let { affects ->
                println("MEASURE|affects|y=${affects.y}|w=${affects.w}|h=${affects.h}")
            }
        } else {
            assertTrue(
                "appprofile.affects must not exist for a single-app uid",
                !c.has("appprofile.affects"),
            )
        }
    }

    // --- tests ----------------------------------------------------------------------------

    @Test
    fun allWidths() {
        // A non-root app whose mode is Custom: the umount switch is drawn enabled, so the page
        // never asks the native library for the default.
        val state = single("微信", "com.tencent.mm", 10123, profile(nonRootUseDefault = false))
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in WIDTHS) {
                cell(
                    name = "appprofile_${skin.value}_$width",
                    widthDp = width,
                    skin = skin,
                    gates = pageGates("微信"),
                ) { AppProfileScreenMaterial(state, actions, remember { SnackbarHostState() }) }
            }
        }
    }

    @Test
    fun allWidthsDefaultMode() {
        // Mode Default draws only the three chips. On the root branch that is the whole config
        // card, because neither the Template panel nor the Custom panel is visible - so this is
        // the shortest form of the page and the one most likely to leave the header floating.
        //
        // The non-root variant of the same mode cannot be rendered here: that card reads
        // `Natives.isDefaultUmountModules()` whenever it is drawn *disabled*, and
        // `enabled = mode == Mode.Custom`, so Default mode is exactly the case that needs the
        // native library this JVM does not have.
        val state = single(
            label = "设置",
            pkg = "com.android.settings",
            uid = 1000,
            profile = profile(name = "android", allowSu = true, rootUseDefault = true),
        )
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in listOf(320, 411, 480)) {
                cell(
                    name = "appprofile_default_${skin.value}_$width",
                    widthDp = width,
                    skin = skin,
                    gates = pageGates("设置"),
                ) { AppProfileScreenMaterial(state, actions, remember { SnackbarHostState() }) }
            }
        }
    }

    @Test
    fun rootCustomMode() {
        // `allowSu` swaps the whole lower half for RootProfileConfig's six panels. That panel has
        // no native call of its own; the SELinux dialog (which would) is only built on click.
        val state = single(
            label = "Termux",
            pkg = "com.termux",
            uid = 10141,
            profile = profile(name = "com.termux", allowSu = true, rootUseDefault = false),
        )
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            val name = "appprofile_root_${skin.value}_411"
            // Six panels are taller than the viewport; the frame is stretched so the gate can still
            // tell "laid out below the fold" from "laid out over the header".
            cell(name = name, widthDp = 411, skin = skin, height = 1400, gates = pageGates("Termux")) {
                AppProfileScreenMaterial(state, actions, remember { SnackbarHostState() })
            }
        }
    }

    @Test
    fun uidGroup() {
        // The owner name is memoised by uid; seeding the cache keeps `ownerNameForUid` away from
        // `Natives.getUserName`, which needs the library this JVM does not have.
        ownerNameCache[GROUP_UID] = GROUP_OWNER
        val state = groupState(profile(nonRootUseDefault = false))
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in listOf(320, 411)) {
                cell(
                    name = "appprofile_group_${skin.value}_$width",
                    widthDp = width,
                    skin = skin,
                    height = 1400,
                    gates = pageGates(GROUP_OWNER, uidGroup = true),
                ) { AppProfileScreenMaterial(state, actions, remember { SnackbarHostState() }) }
            }
        }
    }

    @Test
    fun states() {
        val ordinary = single("微信", "com.tencent.mm", 10123, profile(nonRootUseDefault = false))
        val long = single(LONG_LABEL, LONG_PACKAGE, 10456, profile(nonRootUseDefault = false))
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            cell(
                name = "appprofile_${skin.value}_360_font200",
                widthDp = 360,
                skin = skin,
                fontScale = 2.0f,
                height = 1400,
                gates = pageGates("微信"),
            ) { AppProfileScreenMaterial(ordinary, actions, remember { SnackbarHostState() }) }

            cell(
                name = "appprofile_${skin.value}_360_light",
                widthDp = 360,
                skin = skin,
                dark = false,
                gates = pageGates("微信"),
            ) { AppProfileScreenMaterial(ordinary, actions, remember { SnackbarHostState() }) }

            // A 56 character label on a 320 dp page: the row may grow, it must not push the mode
            // row out of the card. The label is one line, so clipping is the expected outcome.
            cell(
                name = "appprofile_${skin.value}_320_long",
                widthDp = 320,
                skin = skin,
                gates = { c ->
                    pageGates(LONG_LABEL)(c)
                    c.opt("appprofile.header.name")?.let { row ->
                        c.text(
                            name = "appprofile.header.name",
                            content = LONG_LABEL,
                            style = TextStyle(fontSize = 16.sp),
                            availableWidthDp = row.w,
                            ellipsized = true,
                        )
                    }
                },
            ) { AppProfileScreenMaterial(long, actions, remember { SnackbarHostState() }) }
        }
    }
}
