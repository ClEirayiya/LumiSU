package me.weishu.claudsu.data.susfs

import me.weishu.claudsu.ui.util.getSusfsState
import me.weishu.claudsu.ui.util.runSusfs

/**
 * One snapshot of everything `csud susfs state` reports.
 *
 * Parsed into fields rather than passed around as a map because the screen needs
 * to know which numbers are *absent*: a kernel without the module has no
 * capacity, no prefix list and no hooks, and rendering "0 / 0" there would claim
 * the module is loaded and empty.
 */
data class SusfsState(
    val kmi: String = "",
    val loaded: Boolean = false,
    val boot: Boolean = false,
    val source: String = "",
    val module: String = "",
    val exposeProc: String = "",
    val hideFromApps: String = "",
    val noExtra: String = "",
    val minMountId: String = "",
    /** Entries currently hidden; null when the module is not loaded. */
    val modulesUsed: Int? = null,
    val modulesCapacity: Int? = null,
    val moduleNames: List<String> = emptyList(),
    val mountsUsed: Int? = null,
    val mountsCapacity: Int? = null,
    val mountPrefixes: List<String> = emptyList(),
    val paths: List<String> = emptyList(),
    /**
     * Rules the next boot will replay, read from `/data/adb/csu/susfs.rules`.
     *
     * Separate from the three tables above on purpose: those are what the kernel
     * holds *now*, this is what it will hold after a reboot. The two only differ
     * between a write the module refused and the next boot, and showing both is
     * how that gap gets noticed.
     */
    val ruleCount: Int? = null,
    val logging: Boolean = false,
    val avc: Boolean = false,
    val avcDetail: String = "",
    val hooks: String = "",
) {
    val hasModuleTable: Boolean get() = modulesCapacity != null
    val hasMountTable: Boolean get() = mountsCapacity != null
}

object SusfsRepository {

    suspend fun state(): Result<SusfsState> = runCatching { parse(getSusfsState()) }

    /** Re-reads after a write so the screen always shows what the kernel kept. */
    suspend fun stateAfter(args: List<String>): Result<SusfsState> = runCatching {
        runSusfs(*args.toTypedArray()).getOrThrow()
        parse(getSusfsState())
    }

    suspend fun addModule(name: String) = write("module", "add", name)
    suspend fun delModule(name: String) = write("module", "del", name)
    suspend fun clearModules() = write("module", "clear")

    suspend fun addMount(prefix: String) = write("mount", "add", prefix)
    suspend fun delMount(prefix: String) = write("mount", "del", prefix)

    suspend fun addPath(path: String) = write("path", "add", path)
    suspend fun delPath(path: String) = write("path", "del", path)

    suspend fun setLogging(on: Boolean) = write("log", if (on) "on" else "off")
    suspend fun setAvc(on: Boolean) = write("avc", if (on) "on" else "off")

    /** Loads the module into the running kernel now, without touching boot. */
    suspend fun loadNow() = stateAfter(listOf("load"))

    /**
     * Replays the rule file into the module without rebooting.
     *
     * The module's tables are in RAM, so a rule that was written by hand into the
     * file - or a boot that skipped it - is repaired by this, not by a reboot.
     */
    suspend fun applyRules() = stateAfter(listOf("apply"))

    private suspend fun write(vararg args: String): Result<SusfsState> = stateAfter(args.toList())

    internal fun parse(text: String): SusfsState {
        val values = LinkedHashMap<String, String>()
        for (line in text.lineSequence()) {
            val at = line.indexOf('=')
            if (at <= 0) continue
            values[line.substring(0, at).trim()] = line.substring(at + 1).trim()
        }
        fun flag(key: String) = values[key].let { it == "1" || it.equals("yes", true) }
        fun list(key: String) = values[key]
            ?.split(' ')
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)
            .orEmpty()
        return SusfsState(
            kmi = values["kmi"].orEmpty(),
            loaded = flag("loaded"),
            boot = values["boot"] == "enabled",
            source = values["source"].orEmpty(),
            module = values["module"].orEmpty(),
            exposeProc = values["expose_proc"].orEmpty(),
            hideFromApps = values["hide_from_apps"].orEmpty(),
            noExtra = values["no_extra"].orEmpty(),
            minMountId = values["min_mnt_id"].orEmpty(),
            modulesUsed = values["modules_used"]?.toIntOrNull(),
            modulesCapacity = values["modules_capacity"]?.toIntOrNull(),
            moduleNames = list("module_names"),
            mountsUsed = values["mounts_used"]?.toIntOrNull(),
            mountsCapacity = values["mounts_capacity"]?.toIntOrNull(),
            mountPrefixes = list("mount_prefixes"),
            paths = list("path_list"),
            ruleCount = values["rules"]?.toIntOrNull(),
            logging = flag("log"),
            avc = flag("avc"),
            avcDetail = values["avc_detail"].orEmpty(),
            hooks = values["hooks"].orEmpty(),
        )
    }
}
