package me.weishu.claudsu.ui.util.module

/**
 * What the home screen needs to say "there is a newer build".
 *
 * [versionName] is what the server calls the release (`1.0.10-test`); [versionCode] is kept
 * because older builds of the server may only send the number.
 */
data class LatestVersionInfo(
    val versionCode: Int = 0,
    val downloadUrl: String = "",
    val changelog: String = "",
    val versionName: String = "",
    val mandatory: Boolean = false,
    val sha256: String = "",
    val size: Long = 0L,
) {
    val isEmpty: Boolean get() = versionCode <= 0 && versionName.isEmpty()

    /** What to show the owner: the server name when it has one, the number otherwise. */
    val label: String get() = versionName.ifEmpty { versionCode.toString() }
}
