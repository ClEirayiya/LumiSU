package me.weishu.claudsu.ui.util

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import me.weishu.claudsu.BuildConfig
import me.weishu.claudsu.data.registry.ExpectedFile
import me.weishu.claudsu.csuApp
import me.weishu.claudsu.ui.util.module.LatestVersionInfo

/**
 * @author weishu
 * @date 2023/6/22.
 */
suspend fun download(
    url: String,
    fileName: String,
    onDownloaded: (Uri) -> Unit = {},
    onDownloading: () -> Unit = {},
    onProgress: (Int) -> Unit = {},
    expected: ExpectedFile? = null,
    onFailed: (DownloadManager.DownloadState) -> Unit = {},
) {
    onDownloading()

    val downloadId = DownloadManager.enqueue(
        context = csuApp,
        url = url,
        fileName = fileName,
        onCompleted = onDownloaded,
        expected = expected,
    )

    val finalState = DownloadManager.downloads
        .onEach { map -> map[downloadId]?.let { onProgress(it.progress) } }
        .first { map ->
            val status = map[downloadId]?.status
            status == DownloadManager.Status.COMPLETED ||
                status == DownloadManager.Status.FAILED
        }[downloadId]
    if (finalState?.status == DownloadManager.Status.FAILED) {
        withContext(Dispatchers.Main) { onFailed(finalState) }
    }
}

internal suspend fun isDownloadAvailable(uri: Uri): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        csuApp.contentResolver.openFileDescriptor(uri, "r").use { it != null }
    }.getOrDefault(false)
}

/**
 * Ask the update server whether this build is behind.
 *
 * The server is the one named in `claudsu-build.json`; a build made without one never asks and
 * never claims an update. Anything short of a clear "yes, and it is newer" comes back empty, so
 * the home screen only speaks when it has something true to say.
 */
fun checkNewVersion(): LatestVersionInfo {
    if (!isNetworkAvailable(csuApp)) return LatestVersionInfo()
    if (!updateApiConfigured()) return LatestVersionInfo()

    val status = checkForUpdate() ?: return LatestVersionInfo()
    val latest = status.latest ?: return LatestVersionInfo()
    if (!status.update) return LatestVersionInfo()
    if (latest.versionCode > 0 && latest.versionCode <= BuildConfig.VERSION_CODE) {
        return LatestVersionInfo()
    }

    return LatestVersionInfo(
        versionCode = latest.versionCode,
        downloadUrl = latest.downloadUrl,
        changelog = latest.notes,
        versionName = latest.version,
        mandatory = latest.mandatory,
        sha256 = latest.sha256,
        size = latest.size,
    )
}
