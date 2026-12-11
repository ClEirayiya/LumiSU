package me.weishu.claudsu.ui.util

import me.weishu.claudsu.BuildConfig
import me.weishu.claudsu.csuApp
import okhttp3.Request
import org.json.JSONArray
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

/**
 * The GitHub repository whose releases are the update feed, as `owner/repo`.
 *
 * Read from `claudsu-build.json` (`update_api_github`) through [BuildConfig.UPDATE_API_GITHUB].
 * Empty means this build keeps to its own server, if it has one. The releases are public, so the
 * check needs no token and no account.
 */
private val gitHub: String get() = BuildConfig.UPDATE_API_GITHUB.trim().trim('/')

private val gitHubApi: String
    get() = gitHub.takeIf { it.isNotEmpty() }?.let { "https://api.github.com/repos/$it" } ?: ""

/** True when this build knows where to ask. */
fun updateApiConfigured(): Boolean = root.isNotEmpty() || gitHub.isNotEmpty()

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

/** The answer of `/api/check.php` or of the GitHub releases endpoint. */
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
 * A `download_url` may be relative (`/api/download.php?file=...`) or missing entirely for a release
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

/**
 * The version code a release tag stands for.
 *
 * GitHub has no field for an Android version code, and the tag `v1.0.31-test` is the only place a
 * human reliably writes the version. Read its first three number groups as major, minor and patch,
 * then fold them the way `claudsu-build.json` does: 1.0.31 becomes 1000031. A group above 999 is
 * refused rather than truncated, and a tag with no numbers at all is zero, which callers read as
 * "this release cannot be compared".
 */
internal fun versionCodeOfTag(tag: String): Int {
    val groups = Regex("\\d+").findAll(tag).map { it.value }.take(3).toList()
    if (groups.isEmpty()) return 0
    val major = groups.getOrNull(0)?.toIntOrNull() ?: return 0
    val minor = groups.getOrNull(1)?.toIntOrNull() ?: 0
    val patch = groups.getOrNull(2)?.toIntOrNull() ?: 0
    if (major !in 0..999 || minor !in 0..999 || patch !in 0..999) return 0
    return major * 1000000 + minor * 1000 + patch
}

/**
 * Read one `key: value` line out of a release body.
 *
 * GitHub's release JSON has no size and no checksum, so the release notes carry them as plain lines
 * (`version_code: 1000031`, `sha256: ...`, `size: ...`). A leading `-` or `*` is allowed because the
 * same lines also read well inside a markdown bullet list.
 */
/**
 * The version code of a GitHub release: what the body says, else what the tag says.
 *
 * Kept free of JSON so the rule can be tested without an Android runtime: the body line is the
 * deliberate override, and a release published without one still compares by its tag.
 */
internal fun versionCodeOfGitHubRelease(tag: String, body: String): Int =
    metaValue(body, "version_code").toIntOrNull()?.takeIf { it > 0 } ?: versionCodeOfTag(tag)
internal fun metaValue(body: String, key: String): String {
    for (line in body.lineSequence()) {
        val trimmed = line.trim().removePrefix("-").removePrefix("*").trim()
        val colon = trimmed.indexOf(':')
        if (colon <= 0) continue
        if (!trimmed.substring(0, colon).trim().equals(key, ignoreCase = true)) continue
        return trimmed.substring(colon + 1).trim()
    }
    return ""
}

/**
 * A GitHub release as [ReleaseInfo].
 *
 * `browser_download_url` is used on purpose: the API also offers an object-storage URL on another
 * host, and only the `github.com/<owner>/<repo>/releases/download/<tag>/<file>` form is a host this
 * app is willing to hand to the download manager.
 */
private fun parseGitHubRelease(json: JSONObject): ReleaseInfo {
    val tag = text(json, "tag_name")
    val body = text(json, "body")
    var assetUrl = ""
    var assetSize = 0L
    val assets = json.optJSONArray("assets")
    if (assets != null) {
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            if (!text(asset, "name").endsWith(".apk", ignoreCase = true)) continue
            assetUrl = text(asset, "browser_download_url")
            assetSize = asset.optLong("size")
            break
        }
    }
    val mandatory = metaValue(body, "mandatory").lowercase().let { it == "1" || it == "true" }
    return ReleaseInfo(
        version = tag.removePrefix("v").removePrefix("V"),
        versionCode = versionCodeOfGitHubRelease(tag, body),
        channel = if (json.optBoolean("prerelease")) "test" else "stable",
        platform = "android",
        title = text(json, "name").ifEmpty { tag },
        notes = body,
        publishedAt = text(json, "published_at"),
        mandatory = mandatory,
        size = metaValue(body, "size").toLongOrNull()?.takeIf { it > 0 } ?: assetSize,
        sha256 = metaValue(body, "sha256").lowercase(),
        downloadUrl = assetUrl,
    )
}

/**
 * The body of a 2xx reply, or null for anything else.
 *
 * Two shapes are needed: `/releases/latest` answers with an object, `/releases` with an array. A
 * body that does not parse as either is reported as null, so a broken answer stays silence.
 */
private fun getBody(url: String): String? = runCatching {
    csuApp.okhttpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
        if (!response.isSuccessful) return@use null
        response.body.string()
    }
}.getOrNull()

private fun get(url: String): JSONObject? =
    getBody(url)?.let { runCatching { JSONObject(it) }.getOrNull() }

private fun getArray(url: String): JSONArray? =
    getBody(url)?.let { runCatching { JSONArray(it) }.getOrNull() }

private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

private fun ask(version: String, channel: String): UpdateStatus? {
    if (api.isEmpty()) return null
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
 * Ask GitHub for the newest release.
 *
 * `/releases/latest` already skips drafts and prereleases, so the feed is published as a normal
 * release and the version code inside it decides whether it is newer. A reply without a usable
 * version code returns null - silence beats a wrong "there is something newer".
 */
private fun askGitHub(version: String): UpdateStatus? {
    if (gitHubApi.isEmpty()) return null
    val json = get("$gitHubApi/releases/latest") ?: return null
    val latest = parseGitHubRelease(json)
    if (latest.versionCode <= 0) return null
    return UpdateStatus(
        ok = true,
        update = latest.versionCode > BuildConfig.VERSION_CODE,
        current = version,
        latest = latest,
        checkedAt = text(json, "published_at"),
    )
}

/**
 * Ask whether this build is behind.
 *
 * GitHub comes first when the build names a repository, so a release published there reaches
 * everybody who runs an APK built after it. A build that only has its own server keeps working the
 * way it always did; a build with neither simply never asks.
 *
 * Returns null when nothing could be reached or the answer is not JSON - a failed check is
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
    askGitHub(version)?.let { return it }
    if (!updateApiConfigured()) return null
    ask(version, channel)?.let { return it }
    if (channel != "stable") return ask(version, "stable")
    return null
}

/**
 * The published builds, newest first. Used by the version history card.
 *
 * Same sources and the same channel fallback as [checkForUpdate], for the same reason.
 */
fun fetchReleases(channel: String = BuildConfig.CHANNEL, limit: Int = 20): List<ReleaseInfo> {
    fun fetchGitHub(): List<ReleaseInfo> {
        if (gitHubApi.isEmpty()) return emptyList()
        val array = getArray("$gitHubApi/releases?per_page=$limit") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let { add(parseGitHubRelease(it)) }
            }
        }.filter { it.versionCode > 0 }
    }

    fun fetchServer(name: String): List<ReleaseInfo> {
        if (api.isEmpty()) return emptyList()
        val json = get("$api/releases.php?channel=${encode(name)}&limit=$limit") ?: return emptyList()
        val array = json.optJSONArray("releases") ?: json.optJSONArray("latest") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let { add(parseRelease(it)) }
            }
        }
    }

    fetchGitHub().takeIf { it.isNotEmpty() }?.let { return it }
    return fetchServer(channel).ifEmpty { if (channel == "stable") emptyList() else fetchServer("stable") }
}
