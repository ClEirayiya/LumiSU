package me.weishu.claudsu.screenshot

import android.content.pm.PackageInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.android.ide.common.rendering.api.SessionParams
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.data.model.AppInfo
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.SearchStatus
import me.weishu.claudsu.ui.screen.superuser.GroupedApps
import me.weishu.claudsu.ui.screen.superuser.SuperUserActions
import me.weishu.claudsu.ui.screen.superuser.SuperUserUiState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LocalThemeTokens
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.viewmodel.AppSortConfig
import me.weishu.claudsu.ui.workspace.WorkspaceAccess
import org.junit.Test

/**
 * Fixtures for the authorization page, shared by the render matrix and the geometry audit.
 *
 * A `GroupedApps` needs an `AppInfo`, and an `AppInfo` needs a `PackageInfo`. Paparazzi hands the
 * composition a real Android framework (`android-all`), so `PackageInfo()` is constructible - but
 * only inside the render, never in a field initializer. `applicationInfo` stays null on purpose:
 * `AppIconImage` then draws its placeholder box instead of calling `PackageManager`, which is what
 * makes these frames possible without a device. The icons are the one thing these renders cannot
 * show truthfully, and every frame is labelled that way in the report.
 */
internal object AccessFixtures {

    private fun app(label: String, pkg: String): AppInfo = AppInfo(
        label = label,
        packageInfo = PackageInfo().apply { packageName = pkg },
        profile = null,
    )

    private fun group(
        uid: Int,
        owner: String?,
        apps: List<AppInfo>,
        allowSu: Boolean = false,
        custom: Boolean = false,
        umount: Boolean = false,
    ): GroupedApps = GroupedApps(
        uid = uid,
        apps = apps,
        primary = apps.first(),
        anyAllowSu = allowSu,
        anyCustom = custom,
        shouldUmount = umount,
        ownerName = owner,
    )

    /** Two ordinary groups: a two-app uid with every pill lit, and a single system app. */
    fun listed(): List<GroupedApps> = listOf(
        group(
            uid = 10123,
            owner = "微信",
            apps = listOf(app("微信", "com.tencent.mm"), app("微信双开", "com.tencent.mm.dual")),
            allowSu = true,
            custom = true,
        ),
        group(
            uid = 1000,
            owner = null,
            apps = listOf(app("系统框架", "android")),
            umount = true,
        ),
    )

    /**
     * The long-text fixture: a CJK owner name with no spaces, a package name long enough to
     * overflow 320 dp on one word, and three pills on one row.
     */
    fun longText(): List<GroupedApps> = listOf(
        group(
            uid = 10456,
            owner = "系统框架组件（含中国移动定制服务）与后台同步进程组",
            apps = listOf(
                app(
                    "ChinaMobileCustomizedSyncServicePartnerPushProviderInternal",
                    "com.chinamobile.customized.syncservice.partnerpush.provider.internal.v2",
                ),
                app(
                    "后台同步（中国移动定制）",
                    "com.chinamobile.customized.syncservice.partnerpush.provider.internal.v2.worker",
                ),
            ),
            allowSu = true,
            custom = true,
            umount = true,
        ),
    )

    /** What `SuperUserViewModel` does when `loadApps` throws: `error` set, `hasLoaded` true. */
    fun error(): Throwable =
        IllegalStateException("csud 未运行：/data/adb/csud.sock 不存在；BOOT 分区指纹无法读取")

    fun state(
        groups: List<GroupedApps> = emptyList(),
        hasLoaded: Boolean = true,
        query: String = "",
        results: List<GroupedApps> = emptyList(),
        error: Throwable? = null,
        refreshing: Boolean = false,
        sort: AppSortConfig = AppSortConfig(),
    ): SuperUserUiState = SuperUserUiState(
        isRefreshing = refreshing,
        hasLoaded = hasLoaded,
        groupedApps = groups,
        searchStatus = SearchStatus(query),
        searchResults = results,
        sortConfig = sort,
        error = error,
    )

    val noopActions: SuperUserActions = SuperUserActions(
        onRefresh = {},
        onOpenSulog = {},
        onSearchTextChange = {},
        onSearchStatusChange = {},
        onClearSearch = {},
        onToggleShowSystemApps = {},
        onToggleShowOnlyPrimaryUserApps = {},
        onUpdateSortConfig = {},
        onOpenProfile = {},
    )
}

/**
 * The authorization page, rendered without a device.
 *
 * The matrix is the one the audit spec asks for: 320/360/411/424/480 dp (424 is the 1272 px panel
 * divided by 3.0) x COUI/Material x dark/light x font scale 1.0/2.0, plus the four states that
 * are not a size - empty, error, long text, and the three protection panels expanded.
 *
 * Frames are rendered in `RenderingMode.NORMAL` (1080x2700 for a 360 dp page) rather than the
 * report's default shrink-to-content, because these files are meant to be looked at: at the
 * shrunken 1.1 px/dp a 10 sp glyph is eleven pixels tall and a CJK label cannot be read.
 */
class AccessRenderTest : RenderTestBase(widthDp = 424, heightDp = 900) {

    private val widths = listOf(320, 360, 411, 424, 480)
    private val skins = listOf(UiSkin.Coui, UiSkin.Classic)

    @Composable
    private fun Page(
        skin: UiSkin,
        mode: ColorMode,
        state: SuperUserUiState,
        filters: Boolean = false,
    ) {
        // Fixtures are built inside the composition on purpose: `PackageInfo()` resolves against
        // the render's `android-all`, not against the unit-test stubs.
        @Suppress("UNUSED_VARIABLE")
        val keepAlive = remember { state }
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = mode,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = UiMode.Material,
            skin = skin,
        ) {
            Box(Modifier.fillMaxSize().background(LocalThemeTokens.current.colorScheme.background)) {
                // The status bar is part of the frame: the top offset is the inset the platform
                // reports for this canvas, with the historical 24 dp only as a fallback for a
                // device config that reports none.
                val windowDensity = LocalDensity.current
                val statusTop = WindowInsets.statusBars.getTop(windowDensity) / windowDensity.density
                Box(Modifier.padding(top = if (statusTop > 0f) statusTop.dp else 24.dp)) {
                    WorkspaceAccess(
                        state = state,
                        actions = AccessFixtures.noopActions,
                        bottom = 0.dp,
                        initiallyShowingFilters = filters,
                    )
                }
            }
        }
    }

    /**
     * One frame at full resolution.
     *
     * `heightDp` is 900 for the matrix - the same viewport the old test used, so the files are
     * comparable - and taller only where an expanded panel would otherwise be cut off.
     */
    private fun shot(
        name: String,
        skin: UiSkin,
        mode: ColorMode,
        widthDp: Int,
        state: SuperUserUiState,
        fontScale: Float = 1f,
        heightDp: Int = 900,
        filters: Boolean = false,
    ) {
        paparazzi.unsafeUpdateConfig(
            RenderCanvas.config(widthDp, heightDp, fontScale),
            "android:Theme.Material.NoActionBar",
            SessionParams.RenderingMode.NORMAL,
        )
        paparazzi.snapshot(name = name) {
            Page(skin, mode, state, filters = filters)
        }
    }

    private fun name(skin: UiSkin, widthDp: Int, suffix: String = ""): String =
        "access_${skin.value}_${widthDp}$suffix"

    // ------------------------------------------------------------------ matrix

    @Test
    fun widths() {
        for (skin in skins) {
            for (width in widths) {
                shot(name(skin, width), skin, ColorMode.DARK, width, AccessFixtures.state(AccessFixtures.listed()))
            }
        }
    }

    @Test
    fun widthsLargeFont() {
        for (skin in skins) {
            for (width in widths) {
                shot(
                    name(skin, width, "_font200"),
                    skin,
                    ColorMode.DARK,
                    width,
                    AccessFixtures.state(AccessFixtures.listed()),
                    fontScale = 2f,
                )
            }
        }
    }

    @Test
    fun widthsLight() {
        for (skin in skins) {
            for (width in widths) {
                shot(name(skin, width, "_light"), skin, ColorMode.LIGHT, width, AccessFixtures.state(AccessFixtures.listed()))
            }
        }
    }

    @Test
    fun widthsLightLargeFont() {
        for (skin in skins) {
            for (width in widths) {
                shot(
                    name(skin, width, "_light_font200"),
                    skin,
                    ColorMode.LIGHT,
                    width,
                    AccessFixtures.state(AccessFixtures.listed()),
                    fontScale = 2f,
                )
            }
        }
    }

    // ------------------------------------------------------------------ states

    @Test
    fun emptyState() {
        for (skin in skins) {
            for (width in listOf(320, 424)) {
                shot(name(skin, width, "_empty"), skin, ColorMode.DARK, width, AccessFixtures.state())
            }
        }
    }

    @Test
    fun errorState() {
        for (skin in skins) {
            for (width in listOf(360, 424)) {
                shot(
                    name(skin, width, "_error"),
                    skin,
                    ColorMode.DARK,
                    width,
                    AccessFixtures.state(error = AccessFixtures.error()),
                )
            }
        }
    }

    @Test
    fun longText() {
        for (skin in skins) {
            for (width in listOf(320, 424)) {
                shot(
                    name(skin, width, "_long"),
                    skin,
                    ColorMode.DARK,
                    width,
                    AccessFixtures.state(
                        query = "com.chinamobile.customized.syncservice",
                        results = AccessFixtures.longText(),
                    ),
                )
            }
        }
    }

    /** The filter card and the sort chips only exist while the filters are open. */
    @Test
    fun filtersOpen() {
        for (skin in skins) {
            shot(
                name(skin, 424, "_filters"),
                skin,
                ColorMode.DARK,
                424,
                AccessFixtures.state(AccessFixtures.listed()),
                filters = true,
            )
            shot(
                name(skin, 320, "_filters_font200"),
                skin,
                ColorMode.DARK,
                320,
                AccessFixtures.state(AccessFixtures.listed()),
                fontScale = 2f,
                heightDp = 1400,
                filters = true,
            )
        }
    }

    /**
     * The loading strip. `isRefreshing` is a state flag, so this frame is the only way to see the
     * progress hairline at all.
     */
    @Test
    fun refreshing() {
        for (skin in skins) {
            shot(
                name(skin, 424, "_refreshing"),
                skin,
                ColorMode.DARK,
                424,
                AccessFixtures.state(AccessFixtures.listed(), refreshing = true),
            )
        }
    }
}
