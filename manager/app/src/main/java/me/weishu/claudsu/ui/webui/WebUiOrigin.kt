package me.weishu.claudsu.ui.webui

import java.net.URI

/** These are virtual module origins, never public DNS endpoints. Keep upstream ABI. */
object WebUiOrigin {
    const val CANONICAL_HOST = "mui.kernelsu.org"
    const val HOME_URL = "https://$CANONICAL_HOST/index.html"
    val localHosts: Set<String> = setOf(CANONICAL_HOST, "mui.claudsu.org")
    val bridgeNames: Set<String> = setOf("ksu", "csu")
    val downloadBridgeNames: Set<String> = setOf("ksu_download", "csu_download")

    fun isLocal(url: String?): Boolean = try {
        val uri = URI(url ?: "")
        uri.scheme.equals("https", true) && uri.host?.lowercase() in localHosts &&
            uri.userInfo == null && uri.port in setOf(-1, 443)
    } catch (_: Exception) { false }

    fun isIcon(url: String?): Boolean = try {
        val uri = URI(url ?: "")
        uri.scheme?.lowercase() in setOf("ksu", "csu") && uri.host.equals("icon", true) &&
            uri.userInfo == null && uri.port == -1
    } catch (_: Exception) { false }

    fun isExternalLink(url: String?): Boolean = try {
        val uri = URI(url ?: "")
        uri.scheme?.lowercase() in setOf("https", "http", "mailto", "tel") && !isLocal(url)
    } catch (_: Exception) { false }

    /** Remote frames cannot inherit a privileged Android JS interface. */
    fun framePolicy(): String = "frame-src 'self' " + localHosts.joinToString(" ") { "https://$it" } + "; object-src 'none'"
}