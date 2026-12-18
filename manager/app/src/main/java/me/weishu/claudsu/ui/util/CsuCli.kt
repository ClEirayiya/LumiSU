package me.weishu.claudsu.ui.util

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.os.Parcelable
import android.os.SystemClock
import android.provider.OpenableColumns
import android.system.Os
import android.util.Log
import com.topjohnwu.superuser.CallbackList
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ShellUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import me.weishu.claudsu.BuildConfig
import me.weishu.claudsu.Natives
import me.weishu.claudsu.core.tasks.BootKernelVersion
import me.weishu.claudsu.core.tasks.ExtractImage
import me.weishu.claudsu.core.tasks.ProbeResult
import me.weishu.claudsu.core.utils.DataSourceChannel
import me.weishu.claudsu.data.registry.DownloadVerificationException
import me.weishu.claudsu.data.registry.RegistryDownloadStore
import me.weishu.claudsu.data.registry.copyForInstall
import me.weishu.claudsu.csuApp
import okhttp3.OkHttpClient
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/**
 * @author weishu
 * @date 2023/1/1.
 */
private const val TAG = "CsuCli"

private fun getCsuDaemonPath(): String {
    return csuApp.applicationInfo.nativeLibraryDir + File.separator + "libcsud.so"
}

// Single-quote a value for safe interpolation
private fun String.shellQuote(): String = "'" + replace("'", "'\\''") + "'"

data class FlashResult(val code: Int, val err: String, val showReboot: Boolean) {
    constructor(result: Shell.Result, showReboot: Boolean) : this(result.code, result.err.joinToString("\n"), showReboot)
    constructor(result: Shell.Result) : this(result, result.isSuccess)
}

object CsuCli {
    val SHELL: Shell = createRootShell()
    val GLOBAL_MNT_SHELL: Shell = createRootShell(true)
}

fun getRootShell(globalMnt: Boolean = false): Shell {
    return if (globalMnt) CsuCli.GLOBAL_MNT_SHELL else {
        CsuCli.SHELL
    }
}

inline fun <T> withNewRootShell(
    globalMnt: Boolean = false,
    block: Shell.() -> T
): T {
    return createRootShell(globalMnt).use(block)
}

fun Uri.getFileName(context: Context): String? {
    var fileName: String? = null
    val contentResolver: ContentResolver = context.contentResolver
    val cursor: Cursor? = contentResolver.query(this, null, null, null, null)
    cursor?.use {
        if (it.moveToFirst()) {
            fileName = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
        }
    }
    return fileName
}

fun createRootShell(globalMnt: Boolean = false): Shell {
    Shell.enableVerboseLogging = BuildConfig.DEBUG
    val builder = Shell.Builder.create()
    return try {
        if (globalMnt) {
            builder.build(getCsuDaemonPath(), "debug", "su", "-g")
        } else {
            builder.build(getCsuDaemonPath(), "debug", "su")
        }
    } catch (e: Throwable) {
        Log.w(TAG, "csu failed: ", e)
        try {
            if (globalMnt) {
                builder.build("su", "-mm")
            } else {
                builder.build("su")
            }
        } catch (e: Throwable) {
            Log.e(TAG, "su failed: ", e)
            builder.build("sh")
        }
    }
}

fun execCsud(args: String, newShell: Boolean = false, globalMnt: Boolean = false): Boolean {
    return if (newShell) {
        withNewRootShell(globalMnt = globalMnt) {
            ShellUtils.fastCmdResult(this, "${getCsuDaemonPath()} $args")
        }
    } else {
        ShellUtils.fastCmdResult(getRootShell(globalMnt), "${getCsuDaemonPath()} $args")
    }
}

suspend fun getFeatureStatus(feature: String): String = withContext(Dispatchers.IO) {
    val shell = getRootShell()
    val out = shell.newJob()
        .add("${getCsuDaemonPath()} feature check $feature").to(ArrayList<String>(), null).exec().out
    // An empty answer means the command itself never ran — no root, no daemon at
    // /data/adb/csud, or the shell died. Returning "" made every caller treat the
    // feature as "still loading": the row showed a spinner label and a dead switch
    // with no reason. Say "unknown" so the UI can explain instead of waiting.
    out.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: "unknown"
}

suspend fun getFeaturePersistValue(feature: String): Long? = readFeatureValue("--config $feature")

/**
 * `csud susfs status` prints four lines: "{kmi}: loaded|not loaded" for this boot,
 * "boot: enabled|disabled" for the configuration the next boot reads, "source: ..."
 * naming where that answer came from, and "legacy: enabled|disabled" for the toggle
 * older builds left behind - the only record that this device ever ran SUSFS.
 */
suspend fun getSusfsStatus(): String = withContext(Dispatchers.IO) {
    val shell = getRootShell()
    shell.newJob()
        .add("${getCsuDaemonPath()} susfs status").to(ArrayList<String>(), null).exec().out
        .joinToString("\n").trim()
}

/**
 * `csud susfs state` prints one `key=value` line per runtime fact.
 *
 * Unknown keys are absent rather than empty, so the screen can tell "this build
 * does not have it" apart from "it is off". The alternative — the module's own
 * prose in `/proc/susfs_*` — changes wording between releases, which would break
 * the parse exactly when the user needs it.
 */
suspend fun getSusfsState(): String = withContext(Dispatchers.IO) {
    val shell = getRootShell()
    shell.newJob()
        .add("${getCsuDaemonPath()} susfs state").to(ArrayList<String>(), null).exec().out
        .joinToString("\n").trim()
}

/**
 * Runs one `csud susfs …` subcommand and keeps the daemon's own stderr on failure.
 *
 * SUSFS refuses writes for reasons the user can act on — a path that does not
 * exist yet, `su_sid=0` for the AVC spoof — so the text matters more than the
 * exit code. `execCsud` returns a bare Boolean and throws that away.
 */
suspend fun runSusfs(vararg args: String): Result<String> = withContext(Dispatchers.IO) {
    val shell = getRootShell()
    val cmd = buildString {
        append(getCsuDaemonPath()).append(" susfs")
        args.forEach { append(' ').append(it.shellQuote()) }
    }
    val result = shell.newJob().add(cmd).to(ArrayList<String>(), null).exec()
    if (result.isSuccess) {
        Result.success(result.out.joinToString("\n").trim())
    } else {
        val reason = result.err.joinToString("\n").trim()
        Result.failure(IllegalStateException(reason.ifEmpty { "exit ${result.code}" }))
    }
}

// Current value in kernel
suspend fun getFeatureValue(feature: String): Long? = readFeatureValue(feature)

private suspend fun readFeatureValue(args: String): Long? = withContext(Dispatchers.IO) {
    val shell = getRootShell()
    val out = shell.newJob()
        .add("${getCsuDaemonPath()} feature get $args").to(ArrayList<String>(), null).exec().out
    val valueLine = out.firstOrNull { it.trim().startsWith("Value:") } ?: return@withContext null
    valueLine.substringAfter("Value:").trim().toLongOrNull()
}

private const val DAEMON_PATH = "/data/adb/csud"

/**
 * Read the two debug-hide flags out of `csud debug-hide status`.
 *
 * The daemon prints one `key=value` pair per line. Only the two `hide_*` lines
 * matter here; the `adb_enabled=` / `development_settings_enabled=` lines that
 * follow describe what the settings database currently says, which is a
 * different question (it stays at 0 after the switch is turned back off until
 * the next boot).
 */
suspend fun readDebugHideFlags(): Pair<Boolean, Boolean> =
    readDebugHideFlagsOrNull() ?: (false to false)

/**
 * Same call, but `null` when the daemon printed neither line.
 *
 * "off" and "csud did not answer" used to be the same value, so a device whose
 * userspace was never deployed drew two switches in the off position — a confident
 * wrong answer, and the same mistake the boot-state row made.
 */
suspend fun readDebugHideFlagsOrNull(): Pair<Boolean, Boolean>? = withContext(Dispatchers.IO) {
    val shell = getRootShell()
    val out = shell.newJob()
        .add("${getCsuDaemonPath()} debug-hide status").to(ArrayList<String>(), null).exec().out
    var hideAdb: Boolean? = null
    var hideDeveloperOptions: Boolean? = null
    for (raw in out) {
        val line = raw.trim()
        when {
            line.startsWith("hide_adb=") ->
                hideAdb = line.substringAfter("hide_adb=").trim() == "1"
            line.startsWith("hide_developer_options=") ->
                hideDeveloperOptions = line.substringAfter("hide_developer_options=").trim() == "1"
        }
    }
    if (hideAdb == null && hideDeveloperOptions == null) {
        null
    } else {
        (hideAdb ?: false) to (hideDeveloperOptions ?: false)
    }
}

/**
 * `--adb` and `--developer-options` are clap flags, not `--key=value` options,
 * so they can only be present or absent. Passing neither turns both off, which
 * restores the real values on the next boot.
 */
fun writeDebugHideFlags(hideAdb: Boolean, hideDeveloperOptions: Boolean): Boolean {
    val args = buildString {
        append("debug-hide set")
        if (hideAdb) append(" --adb")
        if (hideDeveloperOptions) append(" --developer-options")
    }
    return execCsud(args, true)
}

/**
 * Runs `csud debug info` with the binary from the APK, which performs exactly one ioctl and writes
 * nothing. Safe to call before deciding whether the upgrade may touch `/data/adb`.
 */
private fun Shell.queryForInstall(command: String): ProbeOutput {
    val stdout = ArrayList<String>()
    val stderr = ArrayList<String>()
    val result = newJob().add(command).to(stdout, stderr).exec()
    return ProbeOutput(result.code, stdout, stderr)
}

// libsu 6.0 fastCmd returns only stdout.last(). debug info is a multi-line record;
// the line after uapi_version is a flag, not a protocol version. Never parse stderr as data.
private fun Shell.probeRunningKernel(): KernelProbe =
    parseKernelProbe(queryForInstall("${getCsuDaemonPath().shellQuote()} debug info"))

internal fun readKernelInfo(): KernelInfo = try {
    getRootShell().probeRunningKernel().info
} catch (e: Exception) {
    Log.w(TAG, "Could not read running kernel info", e)
    KernelInfo()
}

/** Probe the installed executable, not the APK's own debug-info version. This is not a service ping. */
internal fun readInstallHandshake(): Handshake {
    val manager = BuildConfig.VERSION_NAME
    return try {
        withNewRootShell {
            if (!isRoot) return@withNewRootShell Handshake(manager, suAnswered = false)
            val probe = runCatching { probeRunningKernel() }.getOrNull()
            val disk = runCatching { parseInstalledVersion(queryForInstall("${DAEMON_PATH.shellQuote()} --version")) }.getOrNull()
            Handshake(manager, disk, probe?.info ?: KernelInfo(), daemonAnswered = disk != null, suAnswered = true)
        }
    } catch (e: Exception) {
        Log.w(TAG, "Install status: existing root shell unavailable", e)
        Handshake(manager, suAnswered = false)
    }
}

private fun Shell.verifyInstalledDaemon(): ProbeOutput = queryForInstall(
    "test -x ${DAEMON_PATH.shellQuote()} && cmp -s ${DAEMON_PATH.shellQuote()} ${getCsuDaemonPath().shellQuote()}",
)

private fun prepareInstall(): InstallPreparation = try {
    withNewRootShell {
        // Use the same already-authorized shell for the query, deployment and readback.
        checkInstallPreparation(BuildConfig.VERSION_NAME, isRoot, { probeRunningKernel() }, {
            val app = csuApp.applicationInfo
            val lib = File(app.nativeLibraryDir, "libadbroot.so").absolutePath.shellQuote()
            queryForInstall("${getCsuDaemonPath().shellQuote()} install --libadbroot $lib --data-path ${csuApp.createDeviceProtectedStorageContext().dataDir.absolutePath.shellQuote()}")
        }, { verifyInstalledDaemon() })
    }
} catch (e: Exception) {
    InstallPreparation("shell", -1, e.message ?: e.javaClass.simpleName)
}

fun install(): Boolean = prepareInstall().let { result ->
    if (!result.ok) Log.w(TAG, result.message)
    result.ok
}

/**
 * Every boot-time entry point the kernel registers -- the post-fs-data,
 * services and boot-completed execs from the generated init rc, the
 * /system/bin/su redirect and the zygisk config service -- execs
 * /data/adb/csud. Without that file the kernel loads fine and then silently
 * does nothing: modules are listed but never run, `su` stays "not found" and
 * the zygisk socket is never created.
 *
 * A *stale* daemon is just as bad and much harder to notice: the kernel keeps
 * exec'ing a copy of an older build, so installing a new APK changes nothing
 * on the boot path. The deployed daemon is a copy of the shipped
 * `libcsud.so`, so require the two to be byte-identical rather than merely
 * present.
 */
fun userspaceInstalled(): Boolean {
    val shell = getRootShell()
    if (!shell.isRoot) return false
    val shipped = getCsuDaemonPath()
    return ShellUtils.fastCmd(
        shell,
        "test -e $DAEMON_PATH && cmp -s $DAEMON_PATH $shipped && echo yes",
    ).trim() == "yes"
}

private val healLock = Any()

@Volatile
private var healAttempted = false

/**
 * Deploy userspace when the daemon is missing, e.g. after flashing an image
 * patched from a file (that path used to skip deployment entirely) or after a
 * data wipe. Only tries once per process so a failing root shell cannot turn
 * every refresh into a redeploy attempt.
 */
fun ensureUserspaceInstalled(): Boolean {
    if (healAttempted) return userspaceInstalled()
    synchronized(healLock) {
        if (healAttempted) return userspaceInstalled()
        if (!rootAvailable()) return false
        if (userspaceInstalled()) {
            healAttempted = true
            return true
        }
        Log.w(TAG, "$DAEMON_PATH missing, redeploying userspace")
        val ok = install()
        healAttempted = true
        Log.w(TAG, "userspace redeploy result: $ok")
        return ok
    }
}

fun listModules(): String {
    val shell = getRootShell()

    val out = shell.newJob()
        .add("${getCsuDaemonPath()} module list").to(ArrayList(), null).exec().out
    return out.joinToString("\n").ifBlank { "[]" }
}

/**
 * Same call, but a daemon that never answered is an error instead of `[]`.
 *
 * The module screen drew the empty answer as "no modules installed", which is a
 * different claim from "csud did not run" — and the second one is what happens on a
 * device whose userspace has not been deployed yet. Callers that only want a badge or
 * a bugreport keep using [listModules].
 */
fun listModulesOrThrow(): String {
    val shell = getRootShell()
    val result = shell.newJob()
        .add("${getCsuDaemonPath()} module list").to(ArrayList<String>(), null).exec()
    if (!result.isSuccess) {
        val reason = result.err.joinToString("\n").trim()
        throw IllegalStateException(reason.ifEmpty { "module list exited with ${result.code}" })
    }
    return result.out.joinToString("\n").trim().ifBlank { "[]" }
}

fun getModuleCount(): Int {
    val result = listModules()
    runCatching {
        val array = JSONArray(result)
        return array.length()
    }.getOrElse { return 0 }
}

fun getSuperuserCount(): Int {
    return Natives.getSuperuserCount()
}

fun toggleModule(id: String, enable: Boolean): Boolean {
    val cmd = if (enable) {
        "module enable $id"
    } else {
        "module disable $id"
    }
    val result = execCsud(cmd, true)
    Log.i(TAG, "$cmd result: $result")
    return result
}

fun undoUninstallModule(id: String): Boolean {
    val cmd = "module undo-uninstall $id"
    val result = execCsud(cmd, true)
    Log.i(TAG, "undo uninstall module $id result: $result")
    return result
}

fun uninstallModule(id: String): Boolean {
    val cmd = "module uninstall $id"
    val result = execCsud(cmd, true)
    Log.i(TAG, "uninstall module $id result: $result")
    return result
}

private fun flashWithIO(
    cmd: String,
    onStdout: (String) -> Unit,
    onStderr: (String) -> Unit
): Shell.Result {

    val stdoutCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            onStdout(s ?: "")
        }
    }

    val stderrCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            onStderr(s ?: "")
        }
    }

    return withNewRootShell {
        newJob().add(cmd).to(stdoutCallback, stderrCallback).exec()
    }
}

fun flashModule(
    uri: Uri,
    onStdout: (String) -> Unit,
    onStderr: (String) -> Unit
): FlashResult {
    // Registry downloads live in app-private storage and carry their expected size + SHA-256;
    // the exact copy handed to csud is re-hashed right before installing.
    val storeRoot = File(csuApp.filesDir, RegistryDownloadStore.DIR_NAME)
    val expected = if (uri.scheme == ContentResolver.SCHEME_FILE) {
        uri.path?.let { RegistryDownloadStore.expectedFor(storeRoot, File(it)) }
    } else {
        null
    }
    val file = File.createTempFile("module-", ".zip", csuApp.cacheDir)
    try {
        try {
            val input = csuApp.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open $uri")
            input.use { copyForInstall(it, file, expected) }
        } catch (e: IOException) {
            Log.w("LumiSU", "module $uri not installed: ${e.message}")
            if (e is DownloadVerificationException) {
                // Corrupted or tampered after download: never keep it around for a retry.
                uri.path?.let { RegistryDownloadStore.delete(storeRoot, File(it)) }
            }
            val message = "! ${e.message ?: "Failed to read module"}"
            onStderr(message)
            return FlashResult(1, message, false)
        }
        val cmd = "module install ${file.absolutePath}"
        val result = flashWithIO("${getCsuDaemonPath()} $cmd", onStdout, onStderr)
        Log.i("LumiSU", "install module $uri result: $result")
        return FlashResult(result, result.isSuccess && moduleNeedsReboot(file))
    } finally {
        file.delete()
    }
}

private val MODULE_ID_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9._-]+$")

// A hot installed module goes live without leaving the "update" flag behind
private fun moduleNeedsReboot(zip: File): Boolean {
    val id = runCatching {
        ZipFile(zip).use { archive ->
            val entry = archive.getEntry("module.prop") ?: return@use null
            archive.getInputStream(entry).bufferedReader().useLines { lines ->
                lines.map { it.trim() }.firstOrNull { it.startsWith("id=") }?.substringAfter('=')?.trim()
            }
        }
    }.getOrNull()
    if (id == null || !MODULE_ID_REGEX.matches(id)) return true
    val dir = "/data/adb/modules/$id"
    // Any failure to check counts as needing a reboot
    return !ShellUtils.fastCmdResult(getRootShell(), "[ -d $dir ] && [ ! -e $dir/update ]")
}

fun runModuleAction(
    moduleId: String, onStdout: (String) -> Unit, onStderr: (String) -> Unit
): Boolean {
    if (!MODULE_ID_REGEX.matches(moduleId)) {
        Log.e(TAG, "runModuleAction: rejecting invalid module id: $moduleId")
        return false
    }
    val stdoutCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            onStdout(s ?: "")
        }
    }

    val stderrCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            onStderr(s ?: "")
        }
    }

    val result = withNewRootShell(true) {
        newJob().add("${getCsuDaemonPath()} module action '$moduleId'")
            .to(stdoutCallback, stderrCallback).exec()
    }

    Log.i("LumiSU", "Module runAction result: $result")

    return result.isSuccess
}

/**
 * Runs a prepared one-shot script command (see ScriptCommand) in a new root shell in the
 * global mount namespace, like a module action. Returns the exit code.
 */
fun runOneshotScript(
    command: String, onStdout: (String) -> Unit, onStderr: (String) -> Unit
): Int {
    val stdoutCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            onStdout(s ?: "")
        }
    }

    val stderrCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            onStderr(s ?: "")
        }
    }

    val result = withNewRootShell(true) {
        newJob().add(command).to(stdoutCallback, stderrCallback).exec()
    }
    Log.i(TAG, "one-shot script exit code: ${result.code}")
    return result.code
}

/** Removes a script's extraction directory, including files the script created as root. */
fun removeAsRoot(path: String): Boolean {
    return ShellUtils.fastCmdResult(getRootShell(), "rm -rf ${path.shellQuote()}")
}

fun restoreBoot(
    onStdout: (String) -> Unit, onStderr: (String) -> Unit
): FlashResult {
    val result = flashWithIO("${getCsuDaemonPath()} boot-restore -f", onStdout, onStderr)
    return FlashResult(result)
}

fun uninstallPermanently(
    onStdout: (String) -> Unit, onStderr: (String) -> Unit
): FlashResult {
    val result = flashWithIO("${getCsuDaemonPath()} uninstall --package-name ${BuildConfig.APPLICATION_ID}", onStdout, onStderr)
    return FlashResult(result)
}

@Parcelize
sealed class LkmSelection : Parcelable {
    @Parcelize
    data class LkmUri(val uri: Uri) : LkmSelection()

    @Parcelize
    data class KmiString(val value: String) : LkmSelection()

    @Parcelize
    data object KmiNone : LkmSelection()
}

private fun writeLkmFile(lkm: LkmSelection): File? {
    if (lkm !is LkmSelection.LkmUri) return null
    return stageInstallInput(csuApp.cacheDir, ".ko") { csuApp.contentResolver.openInputStream(lkm.uri) }
}

private fun bootPatchFlags(
    allowShell: Boolean,
    enableAdb: Boolean,
    forceBackup: Boolean,
    hideBootState: Boolean,
    susfs: Boolean,
    spoofMask: Int = 0,
): String = buildString {
    if (allowShell) append(" --allow-shell")
    if (enableAdb) append(" --enable-adbd")
    if (forceBackup) append(" --backup")
    // Has to be written into the image: the kernel rewrites the command line
    // before init reads it, which no runtime setting can reach.
    if (hideBootState) append(" --hide-boot-state")
    // Which properties may be rewritten, decided by the probe on this very image. 0 keeps
    // the build's own default; a non-zero mask is the owner's answer to "these names are
    // ones this kernel reports and this build cannot fix, leave them as they are".
    if (spoofMask != 0) append(" --spoof-mask 0x").append(spoofMask.toString(16))
    // Same reason: SUSFS is a module we insmod at boot, so the decision is
    // read off the command line before userspace runs and locked from then on.
    if (susfs) append(" --susfs")
}

fun installBoot(
    bootUri: Uri?,
    lkm: LkmSelection,
    ota: Boolean,
    partition: String?,
    expectedSlot: String?,
    allowShell: Boolean,
    enableAdb: Boolean,
    forceBackup: Boolean,
    hideBootState: Boolean,
    susfs: Boolean,
    spoofMask: Int = 0,
    onStdout: (String) -> Unit,
    onStderr: (String) -> Unit,
): FlashResult {
    // An exported file is not a block target. For direct writes, re-observe the slot and
    // require the named partition the user saw, never a fallback inferred from uname.
    if (bootUri == null) {
        val layout = probeBootTargetLayout(ota)
        val gate = flashPreflight(FlashTarget(
            partition = partition.orEmpty(), release = Os.uname().release, embeddedKmis = EMBEDDED_KMIS,
            layout = layout, expectedSlot = expectedSlot, checkRunningKmi = !ota && lkm == LkmSelection.KmiNone,
        ))
        if (!gate.allowed) {
            val detail = "[preflight/${gate.blocker}] ${gate.detail}; no boot partition was written"
            onStderr(detail)
            return FlashResult(-1, detail, false)
        }
    }
    val resolver = csuApp.contentResolver

    val bootFile = try {
        bootUri?.let { uri -> stageInstallInput(csuApp.cacheDir, ".img") { resolver.openInputStream(uri) } }
    } catch (e: Exception) {
        if (e is java.util.concurrent.CancellationException) throw e
        val detail = "[prepare/input-image] ${e.message ?: e.javaClass.simpleName}; no partition was written"
        onStderr(detail)
        return FlashResult(-1, detail, false)
    }

    var cmd = "boot-patch"

    cmd += if (bootFile == null) {
        // no boot.img, use -f to flash
        " -f"
    } else {
        " -b ${bootFile.absolutePath}"
    }
    cmd += bootPatchFlags(allowShell, enableAdb, forceBackup, hideBootState, susfs, spoofMask)

    if (ota) {
        cmd += " -u"
    }

    val lkmFile = try {
        writeLkmFile(lkm)
    } catch (e: Exception) {
        bootFile?.delete()
        if (e is java.util.concurrent.CancellationException) throw e
        val detail = "[prepare/input-module] ${e.message ?: e.javaClass.simpleName}; no partition was written"
        onStderr(detail)
        return FlashResult(-1, detail, false)
    }
    if (lkmFile != null) {
        cmd += " -m ${lkmFile.absolutePath}"
    } else if (lkm is LkmSelection.KmiString) {
        cmd += " --kmi ${lkm.value}"
    }

    if (bootFile != null) {
        val downloadsDir =
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        cmd += " -o $downloadsDir"
    }

    partition?.let { part -> cmd += " --partition ${part.shellQuote()}" }
    if (bootUri == null) cmd += " --expected-slot ${requireNotNull(expectedSlot).shellQuote()}"

    if (bootUri == null) {
        val prep = prepareInstall()
        if (!prep.ok) {
            val detail = "${prep.message}; stopped before boot-patch. No boot partition was written by this attempt."
            onStderr(detail)
            lkmFile?.delete()
            return FlashResult(prep.code, detail, false)
        }
        onStdout(prep.message)
    } else {
        onStdout("[export] File target; no direct partition write requested. Root after reboot is not verified.")
    }
    val result = flashWithIO("${getCsuDaemonPath()} $cmd", onStdout, onStderr)
    Log.i("LumiSU", "install boot result: ${result.isSuccess}")

    bootFile?.delete()
    lkmFile?.delete()

    // if boot uri is empty, it is direct install, when success, we should show reboot button
    val showReboot = bootUri == null && result.isSuccess // we create a temporary val here, to avoid calc showReboot double
    if (showReboot) {
        // The write has already completed. Verify; never run the installer again as a check.
        val readback = try {
            withNewRootShell { if (isRoot) verifyInstalledDaemon() else ProbeOutput(-1, emptyList(), listOf("no root shell for readback")) }
        } catch (e: Exception) {
            ProbeOutput(-1, emptyList(), listOf(e.message ?: e.javaClass.simpleName))
        }
        if (readback.code != 0) {
            val detail = "[post-write/readback] Partition write completed; installed csud could not be verified. Do not reboot. exit=${readback.code}; ${readback.errorDetail()}"
            onStderr(detail)
            return FlashResult(readback.code, detail, false)
        }
    }
    return FlashResult(result, showReboot)
}

fun downloadBoot(
    url: String,
    partition: String,
    lkm: LkmSelection,
    allowShell: Boolean,
    enableAdb: Boolean,
    forceBackup: Boolean,
    hideBootState: Boolean,
    susfs: Boolean,
    spoofMask: Int = 0,
    onStdout: (String) -> Unit,
    onStderr: (String) -> Unit,
): FlashResult {
    val bootFile = File(csuApp.cacheDir, "download-boot.img")
    var probedKmi: String? = null
    try {
        onStdout("- Downloading and extracting boot image")
        val channel = DataSourceChannel(newDownloadClient(), url)
        val magic = readMagic(channel)
        val image = ExtractImage(bootFile, onStdout)
        // Extract the KMI here while the payload is open. ZipFile closes the
        // channel it is built on, so probe on a separate channel.
        val probeChannel = DataSourceChannel(newDownloadClient(), url)
        probedKmi = try {
            if (magic == "CrAU") {
                ExtractImage.probePayload(
                    probeChannel,
                    withKmi = lkm is LkmSelection.KmiNone,
                    onProgress = onStdout,
                ).kmi
            } else {
                ExtractImage.probe(
                    probeChannel,
                    withKmi = lkm is LkmSelection.KmiNone,
                    onProgress = onStdout,
                ).kmi
            }
        } finally {
            probeChannel.close()
        }
        if (magic == "CrAU") {
            image.consumePayload(channel, partition)
        } else {
            image.consume(channel, partition)
        }
    } catch (e: Exception) {
        bootFile.delete()
        return FlashResult(-1, e.message ?: "Download failed", false)
    }

    // init_boot/vendor_boot carry no kernel, so their KMI comes from the
    // payload's boot probe and must be passed explicitly. A remote download
    // is unrelated to this device, so csud must not use the local kernel.
    val autoKmi = if (lkm is LkmSelection.KmiNone) {
        (probedKmi ?: BootKernelVersion.parseKmiFromBoot(bootFile))?.also {
            onStdout("- Auto detected KMI: $it")
        }
    } else {
        null
    }
    if (autoKmi == null && lkm is LkmSelection.KmiNone) {
        bootFile.delete()
        return FlashResult(-1, "Failed to determine KMI from the package", false)
    }

    var cmd = "${getCsuDaemonPath()} boot-patch -b ${bootFile.absolutePath}"
    cmd += bootPatchFlags(allowShell, enableAdb, forceBackup, hideBootState, susfs, spoofMask)

    val lkmFile = try {
        writeLkmFile(lkm)
    } catch (e: Exception) {
        bootFile?.delete()
        if (e is java.util.concurrent.CancellationException) throw e
        val detail = "[prepare/input-module] ${e.message ?: e.javaClass.simpleName}; no partition was written"
        onStderr(detail)
        return FlashResult(-1, detail, false)
    }
    if (lkmFile != null) {
        cmd += " -m ${lkmFile.absolutePath}"
    } else if (lkm is LkmSelection.KmiString) {
        cmd += " --kmi ${lkm.value}"
    }
    if (autoKmi != null) cmd += " --kmi $autoKmi"
    cmd += " --partition $partition"
    // csud defaults to cwd, which is read-only in the su session; use Downloads.
    val downloadsDir =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    cmd += " -o $downloadsDir"

    val stdoutCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            onStdout(s ?: "")
        }
    }
    val stderrCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            onStderr(s ?: "")
        }
    }

    val result = Shell.getShell().newJob().add(cmd).to(stdoutCallback, stderrCallback).exec()
    lkmFile?.delete()
    bootFile.delete()

    // Exporting a file is not permission to update live userspace, even when a shell is available.
    if (result.isSuccess) onStdout("[export] Image exported; no boot partition was written. Root after reboot was not verified.")
    return FlashResult(result, false)
}

suspend fun probeRemoteBootPartitions(url: String): ProbeResult = withContext(Dispatchers.IO) {
    Log.d(TAG, "probe start: $url")
    val channel = DataSourceChannel(newDownloadClient(), url)
    Log.d(TAG, "probe connected, size=${channel.size()}")
    val magic = readMagic(channel)
    Log.d(TAG, "probe magic: $magic")
    // Only list the partitions here; the KMI is extracted later when the
    // payload is downloaded for patching.
    val result = if (magic == "CrAU") {
        ExtractImage.probePayload(channel, withKmi = false)
    } else {
        ExtractImage.probe(channel, withKmi = false)
    }
    Log.d(TAG, "probe partitions: ${result.partitions}")
    result
}

private fun newDownloadClient(): OkHttpClient {
    return OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
}

private fun readMagic(channel: DataSourceChannel): String {
    val buffer = ByteBuffer.allocate(4)
    channel.read(buffer)
    channel.position(0)
    return String(buffer.array(), StandardCharsets.ISO_8859_1)
}

fun reboot(reason: String = "") {
    if (reason == "soft_reboot") {
        execCsud("soft-reboot", true, true)
        return
    }
    val shell = getRootShell()
    if (reason == "recovery") {
        // KEYCODE_POWER = 26, hide incorrect "Factory data reset" message
        ShellUtils.fastCmd(shell, "/system/bin/input keyevent 26")
    }
    ShellUtils.fastCmd(shell, "/system/bin/svc power reboot $reason || /system/bin/reboot $reason")
}

fun rootAvailable(): Boolean {
    val shell = getRootShell()
    return shell.isRoot
}

suspend fun getCurrentKmi(): String = withContext(Dispatchers.IO) {
    val shell = getRootShell()
    val cmd = "boot-info current-kmi"
    ShellUtils.fastCmd(shell, "${getCsuDaemonPath()} $cmd")
}

/** Read only this APK's embedded assets. New/unrooted devices must not ask /data/adb/csud. */
suspend fun getSusfsSupportedKmis(): List<String>? = withContext(Dispatchers.IO) {
    runCatching {
        val process = ProcessBuilder(getCsuDaemonPath(), "susfs", "supported-kmis")
            .redirectErrorStream(true).start()
        try {
            if (!process.waitFor(15, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return@runCatching null
            }
            val output = process.inputStream.bufferedReader().use { it.readText() }
            parseSusfsSupportedKmis(process.exitValue(), output)
        } finally {
            process.destroy()
        }
    }.getOrNull()
}

internal fun parseSusfsSupportedKmis(exitCode: Int, output: String): List<String>? {
    if (exitCode != 0) return null
    val lines = output.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    if (lines.any { !it.matches(Regex("android[0-9]+-[0-9]+[.][0-9]+")) }) return null
    return lines.distinct().sorted()
}

suspend fun getSupportedKmis(): List<String> = withContext(Dispatchers.IO) {
    val shell = getRootShell()
    val cmd = "boot-info supported-kmis"
    val out = shell.newJob().add("${getCsuDaemonPath()} $cmd").to(ArrayList(), null).exec().out
    out.filter { it.isNotBlank() }.map { it.trim() }
}

suspend fun isAbDevice(): Boolean = withContext(Dispatchers.IO) {
    val shell = getRootShell()
    val cmd = "boot-info is-ab-device"
    ShellUtils.fastCmd(shell, "${getCsuDaemonPath()} $cmd").trim().toBoolean()
}

private fun probeBootTargetLayout(ota: Boolean): BootTargetLayout? = runCatching {
    val shell = getRootShell()
    if (!shell.isRoot) return@runCatching null
    val arg = if (ota) " --ota" else ""
    val output = shell.queryForInstall("${getCsuDaemonPath().shellQuote()} boot-info target-layout$arg")
    parseBootTargetLayout(output.code, output.stdout, ota)
}.getOrNull()

internal suspend fun getBootTargetLayout(ota: Boolean): BootTargetLayout? =
    withContext(Dispatchers.IO) { probeBootTargetLayout(ota) }

suspend fun getSlotSuffix(ota: Boolean): String = withContext(Dispatchers.IO) {
    val shell = getRootShell()
    val cmd = if (ota) {
        "boot-info slot-suffix --ota"
    } else {
        "boot-info slot-suffix"
    }
    ShellUtils.fastCmd(shell, "${getCsuDaemonPath()} $cmd").trim()
}

suspend fun getAvailablePartitions(): List<String> = withContext(Dispatchers.IO) {
    val shell = getRootShell()
    val cmd = "boot-info available-partitions"
    val out = shell.newJob().add("${getCsuDaemonPath()} $cmd").to(ArrayList(), null).exec().out
    out.filter { it.isNotBlank() }.map { it.trim() }
}

/**
 * Which root implementation owns /data/adb on this device.
 *
 * `None` means a root shell exists but it belongs to none of the known implementations
 * (a plain `su` from a userdebug build). `Unknown` means we could not even get a shell,
 * or the evidence was contradictory. Unknown is NOT Magisk: treating "could not tell"
 * as Magisk used to hide the whole module page behind a conflict notice that never
 * applied to this daemon.
 */
enum class RootImpl {
    LumiSU,
    KernelSU,
    APatch,
    Magisk,
    None,
    Unknown,
}

/**
 * The decision itself, split out so it can be tested without a device: give it the six
 * pieces of evidence and it returns the implementation. Precedence matters: our own
 * daemon wins, because a leftover Magisk shim on PATH must not outvote the kernel that
 * is actually running.
 */
internal fun rootImplFrom(
    csudPresent: Boolean,
    ksudPresent: Boolean,
    apdPresent: Boolean,
    magiskPresent: Boolean,
    magiskVersion: String?,
    rootShell: Boolean,
): RootImpl {
    if (csudPresent) return RootImpl.LumiSU
    if (ksudPresent) return RootImpl.KernelSU
    if (apdPresent) return RootImpl.APatch
    if (!rootShell) return RootImpl.Unknown
    // `magisk -v` prints "25.2:MAGISK" (or "MAGISK" alone on old builds). The word
    // MAGISK in that answer is the only evidence that survives a stale shim: a file
    // named `magisk` that cannot answer is a leftover, and must not read as Magisk.
    if (magiskPresent) {
        return if (magiskVersion?.contains("MAGISK", ignoreCase = true) == true) RootImpl.Magisk
        else RootImpl.Unknown
    }
    return RootImpl.None
}

// Runs one probe: which implementations own a daemon in /data/adb, and what does
// Magisk itself say. `\$p` is quoted because Kotlin would read `$p` as a template.
private const val ROOT_IMPL_PROBE =
    "for p in /data/adb/csud /data/adb/ksud /data/adb/apd; do " +
        "[ -x \$p ] && echo impl:\$p; done; " +
        "echo impl-end; command -v magisk 2>/dev/null || true; " +
        "echo magisk-end; magisk -v 2>/dev/null || magisk -V 2>/dev/null || true"

/** Manager identity is LumiSU unless the owner explicitly opts into compatibility detection.
 * This does not replace root availability, kernel ABI or authorization checks.
 */
internal fun managerRootImpl(observed: RootImpl, compatibilityMode: Boolean): RootImpl =
    if (compatibilityMode) observed else RootImpl.LumiSU

fun detectRootImpl(compatibilityMode: Boolean = false): RootImpl {
    if (!compatibilityMode) return managerRootImpl(RootImpl.Unknown, compatibilityMode = false)
    val shell = getRootShell(true)
    val result = shell.newJob().add(ROOT_IMPL_PROBE).exec()
    val lines = result.out.map { it.trim() }.filter { it.isNotEmpty() }
    val impls = lines.filter { it.startsWith("impl:") }.map { it.removePrefix("impl:") }
    val marker = lines.indexOf("impl-end")
    val magiskMarker = lines.indexOf("magisk-end")
    val magiskPath =
        if (marker >= 0 && magiskMarker > marker) lines.subList(marker + 1, magiskMarker) else emptyList()
    val version = if (magiskMarker >= 0) lines.drop(magiskMarker + 1).firstOrNull() else null
    val rootShell = shell.isRoot
    Log.i(
        TAG,
        "root impl: csud=${impls.contains("/data/adb/csud")} ksud=${impls.contains("/data/adb/ksud")} " +
            "apd=${impls.contains("/data/adb/apd")} magisk=${version?.take(32)} root=$rootShell",
    )
    return rootImplFrom(
        csudPresent = impls.contains("/data/adb/csud"),
        ksudPresent = impls.contains("/data/adb/ksud"),
        apdPresent = impls.contains("/data/adb/apd"),
        magiskPresent = magiskPath.isNotEmpty(),
        magiskVersion = version,
        rootShell = rootShell,
    )
}

fun hasMagisk(): Boolean = detectRootImpl() == RootImpl.Magisk

fun isSepolicyValid(rules: String?): Boolean {
    if (rules == null) {
        return true
    }
    val shell = getRootShell()
    val result =
        shell.newJob().add("${getCsuDaemonPath()} sepolicy check ${rules.shellQuote()}").to(ArrayList(), null)
            .exec()
    return result.isSuccess
}

fun getSepolicy(pkg: String): String {
    val shell = getRootShell()
    val result =
        shell.newJob().add("${getCsuDaemonPath()} profile get-sepolicy ${pkg.shellQuote()}").to(ArrayList(), null)
            .exec()
    Log.i(TAG, "code: ${result.code}, out: ${result.out}, err: ${result.err}")
    return result.out.joinToString("\n")
}

fun setSepolicy(pkg: String, rules: String): Boolean {
    val shell = getRootShell()
    val result = shell.newJob().add("${getCsuDaemonPath()} profile set-sepolicy ${pkg.shellQuote()} ${rules.shellQuote()}")
        .to(ArrayList(), null).exec()
    Log.i(TAG, "set sepolicy result: ${result.code}")
    return result.isSuccess
}

fun listAppProfileTemplates(): List<String> {
    val shell = getRootShell()
    return shell.newJob().add("${getCsuDaemonPath()} profile list-templates").to(ArrayList(), null)
        .exec().out
}

fun getAppProfileTemplate(id: String): String {
    val shell = getRootShell()
    return shell.newJob().add("${getCsuDaemonPath()} profile get-template ${id.shellQuote()}")
        .to(ArrayList(), null).exec().out.joinToString("\n")
}

fun setAppProfileTemplate(id: String, template: String): Boolean {
    val shell = getRootShell()
    val cmd = """${getCsuDaemonPath()} profile set-template ${id.shellQuote()} ${template.shellQuote()}"""
    return shell.newJob().add(cmd)
        .to(ArrayList(), null).exec().isSuccess
}

fun deleteAppProfileTemplate(id: String): Boolean {
    val shell = getRootShell()
    return shell.newJob().add("${getCsuDaemonPath()} profile delete-template ${id.shellQuote()}")
        .to(ArrayList(), null).exec().isSuccess
}

fun forceStopApp(packageName: String, userId: Int? = null) {
    val shell = getRootShell()
    val userArg = userId?.let { " --user $it" } ?: ""
    val result = shell.newJob().add("am force-stop$userArg $packageName").exec()
    Log.i(TAG, "force stop $packageName result: $result")
}

fun launchApp(packageName: String, userId: Int? = null) {
    val shell = getRootShell()
    val userArg = userId?.let { " --user $it" } ?: ""
    val result =
        shell.newJob()
            .add("cmd package resolve-activity --brief$userArg $packageName | tail -n 1 | xargs cmd activity start-activity$userArg -n")
            .exec()
    Log.i(TAG, "launch $packageName result: $result")
}

fun restartApp(packageName: String, userId: Int? = null) {
    forceStopApp(packageName, userId)
    launchApp(packageName, userId)
}

/**
 * Same shape for NoMount: the status it prints is the kernel's own answer, so a
 * refused load shows up as `loaded: 0` rather than as a cheerful `true`.
 */
suspend fun runNomount(args: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
    runDaemonCommand("nomount $args")
}

/**
 * The block-write gate: `pending`, `answer <id> allow|session|deny`, `status`, `reset`.
 *
 * A false here means the daemon could not record the answer, which the caller must not
 * treat as "the user said no" — the command is still waiting and will time out.
 */
suspend fun runBlockGuard(args: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
    runDaemonCommand("block-guard $args")
}


/**
 * What the boot-state rewrite can do with one image, answered before anything is written.
 *
 * Three answers, and they are not degrees of the same thing:
 *  - `absent`: the image carries no kernel command line we can find, so there is no buffer to
 *    rewrite. The kernel half is missing here; patching cannot fix that.
 *  - `partial`: the command line reports `androidboot.*` names this build has never handled.
 *    Patching still hides every property it knows; the unknown names stay visible, which is the
 *    owner's trade to make - hence the choice offered in the install sheet.
 *  - `complete`: everything the device reports is a property we can rewrite.
 *
 * [mask] is the answer to hand to `--spoof-mask`: only the bits that are both dirty and known.
 */
data class SpoofProbe(
    val adaptation: String,
    val mask: Int,
    val unknown: List<String>,
)

internal fun parseSpoofProbe(text: String): SpoofProbe {
    var adaptation = "absent"
    var mask = 0
    val unknown = ArrayList<String>()
    var inUnknown = false
    for (raw in text.lineSequence()) {
        val line = raw.trimEnd()
        when {
            line.startsWith("adaptation:") -> {
                adaptation = line.substringAfter(':').trim()
                inUnknown = false
            }
            line.startsWith("mask:") -> {
                mask = line.substringAfter("0x").trim().toIntOrNull(16) ?: 0
                inUnknown = false
            }
            line.startsWith("unknown:") -> inUnknown = true
            inUnknown && line.startsWith("  ") -> unknown.add(line.trim())
            else -> inUnknown = false
        }
    }
    return SpoofProbe(adaptation, mask, unknown)
}

/** `csud spoof image -b <img>`: reads the command line inside the image, not the running one. */
suspend fun probeSpoofImage(image: File): SpoofProbe? = withContext(Dispatchers.IO) {
    val (ok, text) = runDaemonCommand("spoof image -b ${image.absolutePath.shellQuote()} --force-feature")
    if (ok) parseSpoofProbe(text) else null
}

/**
 * `csud spoof probe`: the same question asked of the running kernel. Used for a direct
 * partition write, where there is no file to open on the host side.
 */
suspend fun probeSpoofKernel(): SpoofProbe? = withContext(Dispatchers.IO) {
    val (ok, text) = runDaemonCommand("spoof probe --force-feature")
    if (ok) parseSpoofProbe(text) else null
}

/**
 * Per-hook answer of `csud lsm probe`: exact, renamed (a mapping we lack), or absent.
 *
 * The distinction is the whole point. A kernel that registers `bpf_lsm_file_permission` instead
 * of `selinux_file_permission` still has the hook - we are the ones who never learned that name,
 * and the rest of the protection can be patched in. A kernel with no implementation at all is a
 * different sentence, and no re-patch will change it.
 */
data class LsmProbe(
    val symbolCount: Int,
    val bootState: Boolean,
    val bootStateMissing: List<String>,
    /** member -> (state, symbol); state is `exact`, `renamed`, `absent` or `accepted`. */
    val members: List<Triple<String, String, String>>,
) {
    /** Hooks under a name this build never learned: the owner decides whether to patch anyway. */
    val renamed: List<Pair<String, String>>
        get() = members.filter { it.second == "renamed" }.map { it.first to it.third }

    /** Hooks the kernel does not have. Reported, never asked about. */
    val absent: List<String>
        get() = members.filter { it.second == "absent" }.map { it.first }

    val needsChoice: Boolean get() = renamed.isNotEmpty()
}

internal fun parseLsmProbe(text: String): LsmProbe {
    var symbols = 0
    var bootState = false
    val missing = ArrayList<String>()
    val members = ArrayList<Triple<String, String, String>>()
    for (raw in text.lineSequence()) {
        val line = raw.trimEnd()
        when {
            line.startsWith("symbols:") -> symbols = line.substringAfter(":").trim().toIntOrNull() ?: 0
            line.startsWith("boot_state:") -> bootState = line.substringAfter(":").trim() == "found"
            line.startsWith("  ") && line.endsWith(": missing") ->
                missing.add(line.trim().substringBefore(":").trim())
            line.startsWith("  ") -> Unit
            line.contains(": ") -> {
                val member = line.substringBefore(":").trim()
                val value = line.substringAfter(":").trim()
                val state = when {
                    value == "exact" || value == "absent" || value == "accepted" -> value
                    // Anything else is a symbol name: the hook is there under a name we lack.
                    value.isNotEmpty() -> "renamed"
                    else -> "absent"
                }
                members.add(Triple(member, state, if (state == "renamed") value else member))
            }
        }
    }
    return LsmProbe(symbols, bootState, missing, members)
}

/** `csud lsm probe`: run as root, so /proc/kallsyms is readable. */
suspend fun probeLsmHooks(accept: List<String> = emptyList()): LsmProbe? = withContext(Dispatchers.IO) {
    val extra = if (accept.isEmpty()) "" else " --accept " + accept.joinToString(",")
    val (ok, text) = runDaemonCommand("lsm probe$extra")
    if (ok) parseLsmProbe(text) else null
}

/**
 * The security log and the quarantine: `status`, `events <n>`, `quarantine`, `clear`.
 *
 * These are read-only except for `clear`, so a failure here means the panel shows
 * nothing rather than the panel lying about what happened.
 */
suspend fun runPartitions(args: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
    runDaemonCommand("partitions $args")
}

suspend fun runSecurity(args: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
    runDaemonCommand("security $args")
}

/**
 * Runs one daemon subcommand and keeps **both** streams.
 *
 * This used to pass `null` for stderr, and `csud` reports failures through
 * `fn main() -> anyhow::Result<()>`, which prints `Error: …` to stderr. So a refused load came
 * back as "failed with no text", the caller fell back to a canned sentence, and the actual
 * reason — the one line that says why the kernel said no — was thrown away. Never discard stderr
 * from a command whose whole job is to tell you what went wrong.
 */
private fun runDaemonCommand(args: String): Pair<Boolean, String> {
    val shell = getRootShell()
    val out = ArrayList<String>()
    val err = ArrayList<String>()
    val result = shell.newJob().add("${getCsuDaemonPath()} $args").to(out, err).exec()
    val text = (out + err).joinToString("\n").trim()
    val detail = text.ifEmpty { "no output (exit ${result.code})" }
    return result.isSuccess to detail
}