package me.weishu.claudsu.data.repository

interface SettingsRepository {
    var interfaceStyleId: String
        get() = "workspace"
        set(value) { }
    var atelierPaletteId: String
        get() = "terracotta"
        set(value) { }
    var motionPresetId: String
        get() = "organic"
        set(value) { }
    var uiMode: String

    /**
     * Which launcher icon the owner picked — one of `icon_variant_00` … `icon_variant_14`.
     *
     * The value is the alias, not a drawable: switching means enabling the matching
     * `<activity-alias>` and disabling the other fourteen, which is the only way an app can
     * change its own icon. See `ui/icon/AppIcons.kt`.
     */
    var appIconId: String
        get() = "icon_variant_00"
        set(value) { }

    /**
     * Surface treatment, orthogonal to [uiMode]: `classic` or `glass`.
     *
     * The settings row offers three interfaces and writes both fields, so a user who picks
     * "Liquid glass" stores `(material, glass)`.
     */
    var uiSkin: String
    var checkUpdate: Boolean
    var checkModuleUpdate: Boolean
    var themeMode: Int
    var miuixMonet: Boolean
    var keyColor: Int

    /**
     * The seed the FlClash theme generates its palette from.
     *
     * Independent of [keyColor], which is the Atelier "custom accent" and follows the
     * wallpaper: the FlClash theme ships iOS system blue as its default and only changes when
     * one of its eight swatches is picked. Stored as an ARGB int, `0` meaning "not set".
     */
    var flClashSeed: Int
        get() = 0
        set(value) { }

    var colorStyle: String
    var colorSpec: String
    var enablePredictiveBack: Boolean
    var enableSwipeDismiss: Boolean
    var pagerInterceptionMode: Int
    var enableBlur: Boolean
    var enableFloatingBottomBar: Boolean
    var enableFloatingBottomBarBlur: Boolean
    var enableNavigationBadge: Boolean
    /** Stable value: auto, bottom, left or right; independent of the selected theme. */
    var navigationPosition: String
        get() = "auto"
        set(value) { }
    var navigationRailExpanded: Boolean
    var pageScale: Float
    var moduleDescriptionMaxLines: Int
    var enableWebDebugging: Boolean
    var moduleSortEnabledFirst: Boolean
    var moduleSortActionFirst: Boolean
    /** Name of the [me.weishu.claudsu.ui.screen.modulerepo.RepoSort] entry. */
    var moduleRepoSortOrder: String
    var superuserShowSystemApps: Boolean
    var superuserShowOnlyPrimaryUserApps: Boolean
    var superuserSortOption: Int
    var suLogFilters: Set<String>?
    var useSoftReboot: Boolean
    /** Only the explicit compatibility action enables implementation auto-detection. */
    var rootCompatibilityMode: Boolean
        get() = false
        set(value) { }
    val intentToken: String

    suspend fun getSuCompatStatus(): String
    suspend fun getSuCompatPersistValue(): Long?
    fun isSuEnabled(): Boolean
    fun setSuEnabled(enabled: Boolean): Boolean
    fun setSuCompatModePref(mode: Int)
    fun getSuCompatModePref(): Int

    suspend fun getKernelUmountStatus(): String
    fun isKernelUmountEnabled(): Boolean
    fun setKernelUmountEnabled(enabled: Boolean): Boolean

    suspend fun getSelinuxHideStatus(): String
    fun isSelinuxHideEnabled(): Boolean
    fun setSelinuxHideEnabled(enabled: Boolean): Int

    suspend fun getSulogStatus(): String
    suspend fun getSulogPersistValue(): Long?
    suspend fun getSulogValue(): Long?
    fun setSulogEnabled(enabled: Boolean): Boolean

    suspend fun getAdbRootStatus(): String
    suspend fun getAdbRootPersistValue(): Long?
    suspend fun getAdbRootValue(): Long?
    fun setAdbRootEnabled(enabled: Boolean): Boolean
    suspend fun getShellSuAdbOnlyStatus(): String
    suspend fun getShellSuAdbOnlyPersistValue(): Long?
    suspend fun getShellSuAdbOnlyValue(): Long?
    fun setShellSuAdbOnlyEnabled(enabled: Boolean): Boolean

    suspend fun getBootStateSpoofStatus(): String = "unsupported"
    suspend fun getBootStateSpoofPersistValue(): Long? = null
    suspend fun getBootStateSpoofValue(): Long? = null

    /** Hide USB debugging / developer options: read the on-disk flags. */
    suspend fun getDebugHideState(): Pair<Boolean, Boolean> = false to false

    /**
     * Same read, but `null` when the daemon printed nothing.
     *
     * The plain call cannot tell "both off" from "csud never answered", and the
     * settings rows drew the second one as two switches in the off position.
     */
    suspend fun getDebugHideStateOrNull(): Pair<Boolean, Boolean>? = null

    fun setDebugHideState(hideAdb: Boolean, hideDeveloperOptions: Boolean): Boolean = false

    /**
     * SUSFS: the first line of `csud susfs status` describes this boot, the
     * second says whether the image was patched to load the module, and the
     * fourth whether an older build ever left the toggle on. There is no setter
     * on purpose - the kernel locks that value while parsing the command line,
     * so only re-patching the image can change it.
     */
    suspend fun getSusfsStatus(): String = ""

    fun isDefaultUmountModules(): Boolean
    fun setDefaultUmountModules(enabled: Boolean): Boolean

    fun isLkmMode(): Boolean

    fun execCsudFeatureSave()
}