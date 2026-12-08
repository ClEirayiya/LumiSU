package me.weishu.claudsu.ui.util

import me.weishu.claudsu.BuildConfig
import me.weishu.claudsu.csuApp
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

/**
 * The update server this build was made for.
 *
 * The address lives in `claudsu-build.json` (`update_api`) and reaches the app as
 * [BuildConfig.UPDATE_API_BASE], so a build without a server simply never asks - there is no
 * hard-coded host to leak into a fork. Both `https://host` and `https://host/api` are accepted;
 * the `/api` prefix is added once, here, so no call site has to remember it.
 */
private val root: String
    get() = BuildConfig.UPDATE_API_BASE.trim().trimEnd('/').removeSuffix("/api")

private val api: String get() = root.takeIf { it.isNotEmpty() }?.let { "$it/api" } ?: ""

/** True when this build knows where to ask. */
fun updateApiConfigured(): Boolean = root.isNotEmpty()

/** One published build, exactly as the server describes it. */
data class ReleaseInfo(
    val version: String = "",
    val versionCode: Int = 0,
    val channel: String = "",
    val platform: String = "",
    val title: String = "",
    val notes: String = "",
    val publishedAt: String = "",
    val mandatory: Boolean = false,
    val size: Long = 0L,
    val sha256: String = "",
    val downloadUrl: String = "",
)

/** The answer of `/api/check.php`. */
data class UpdateStatus(
    val ok: Boolean = false,
    val update: Boolean = false,
    val current: String = "",
    val latest: ReleaseInfo? = null,
    val checkedAt: String = "",
)

/**
 * `optString` turns a JSON `null` into the four letters `null`, which would then be shown to the
 * owner or handed to the download manager. Everything the server may leave empty goes through here.
 */
private fun text(json: JSONObject, key: String): String {
    val value = json.optString(key)
    return if (value == "null") "" else value
}

/**
 * A `download_url` may be relative (`/api/download.php?file=…`) or missing entirely for a release
 * that only has a web page. The APK is downloaded by the system download manager, which needs an
 * absolute URL, so resolve it against the API host and fall back to the release page.
 */
private fun absolute(raw: String): String {
    if (raw.isEmpty()) return ""
    if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
    return if (raw.startsWith("/")) root + raw else "$root/$raw"
}

private fun parseRelease(json: JSONObject): ReleaseInfo = ReleaseInfo(
    version = text(json, "version"),
    versionCode = json.optInt("version_code"),
    channel = text(json, "channel"),
    platform = text(json, "platform"),
    title = text(json, "title"),
    notes = text(json, "notes"),
    publishedAt = text(json, "published_at"),
    mandatory = json.optBoolean("mandatory"),
    size = json.optLong("size"),
    sha256 = text(json, "sha256"),
    downloadUrl = absolute(text(json, "download_url").ifEmpty { text(json, "page_url") }),
)

private fun get(url: String): JSONObject? = runCatching {
    csuApp.okhttpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
        if (!response.isSuccessful) return@use null
        JSONObject(response.body.string())
    }
}.getOrNull()

private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

private fun ask(version: String, channel: String): UpdateStatus? {
    val url = "$api/check.php?version=${encode(version)}&channel=${encode(channel)}&platform=android"
    val json = get(url) ?: return null
    if (!json.optBoolean("ok", true)) return null
    return UpdateStatus(
        ok = true,
        update = json.optBoolean("update"),
        current = text(json, "current"),
        latest = json.optJSONObject("latest")?.let(::parseRelease),
        checkedAt = text(json, "checked_at"),
    )
}

/**
 * Ask whether this build is behind.
 *
 * Returns null when the server cannot be reached or the answer is not JSON - a failed check is
 * silence, never a made-up "you are up to date".
 *
 * A test build asks as `test` first. Servers that only publish one channel answer that with a 400,
 * so a test build falls back to `stable` once: a tester should still hear about a real release
 * rather than never hearing anything.
 */
fun checkForUpdate(
    version: String = BuildConfig.VERSION_NAME,
    channel: String = BuildConfig.CHANNEL,
): UpdateStatus? {
    if (!updateApiConfigured()) return null
    ask(version, channel)?.let { return it }
    if (channel != "stable") return ask(version, "stable")
    return null
}

/**
 * The published builds of one channel, newest first. Used by the version history card.
 *
 * Same channel fallback as [checkForUpdate], for the same reason.
 */
fun fetchReleases(channel: String = BuildConfig.CHANNEL, limit: Int = 20): List<ReleaseInfo> {
    if (!updateApiConfigured()) return emptyList()
    fun fetch(name: String): List<ReleaseInfo> {
        val json = get("$api/releases.php?channel=${encode(name)}&limit=$limit") ?: return emptyList()
        val array = json.optJSONArray("releases") ?: json.optJSONArray("latest") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let { add(parseRelease(it)) }
            }
        }
    }
    return fetch(channel).ifEmpty { if (channel == "stable") emptyList() else fetch("stable") }
}
