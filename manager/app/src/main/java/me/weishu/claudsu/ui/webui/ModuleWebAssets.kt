package me.weishu.claudsu.ui.webui

import android.net.Uri
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream

/** Single production asset router, reused by the Android regression fixture. */
class ModuleWebAssets(handler: WebViewAssetLoader.PathHandler) {
    private val loaders = WebUiOrigin.localHosts.associateWith { host ->
        WebViewAssetLoader.Builder().setDomain(host).addPathHandler("/", handler).build()
    }

    fun intercept(uri: Uri): WebResourceResponse? {
        if (!WebUiOrigin.isLocal(uri.toString())) return null
        val normalized = uri.buildUpon().scheme("https").authority(WebUiOrigin.CANONICAL_HOST).build()
        val response = loaders[WebUiOrigin.CANONICAL_HOST]?.shouldInterceptRequest(normalized) ?: missing()
        response.responseHeaders = response.responseHeaders.orEmpty() + mapOf(
            "Content-Security-Policy" to WebUiOrigin.framePolicy(), "Cache-Control" to "no-store")
        return response
    }

    private fun missing() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(),
        ByteArrayInputStream("Module asset was not found".toByteArray(Charsets.UTF_8)))
}