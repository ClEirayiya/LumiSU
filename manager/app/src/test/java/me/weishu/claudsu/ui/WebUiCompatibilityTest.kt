package me.weishu.claudsu.ui

import me.weishu.claudsu.ui.webui.WebUiOrigin
import me.weishu.claudsu.ui.webui.SuFilePathHandler
import me.weishu.claudsu.ui.theme.AtelierPalette
import me.weishu.claudsu.ui.theme.atelierScheme
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class WebUiCompatibilityTest {
    @Test fun homeIsInterceptedVirtualOrigin() = assertTrue(WebUiOrigin.isLocal(WebUiOrigin.HOME_URL))
    @Test fun bothExplicitVirtualDomainsAreLocal() {
        assertTrue(WebUiOrigin.isLocal("https://mui.kernelsu.org/assets/index.js?q=1"))
        assertTrue(WebUiOrigin.isLocal("https://mui.claudsu.org/index.html"))
    }
    @Test fun lookalikeDomainsAreNeverPrivileged() {
        listOf("https://mui.kernelsu.org.evil.test/", "https://evil.test/mui.kernelsu.org/", "https://mui.claudsu.org@evil.test/", "https://evil@mui.kernelsu.org/", "https://mui.kernelsu.org:8443/").forEach { assertFalse(it, WebUiOrigin.isLocal(it)) }
    }
    @Test fun untrustedSchemesCannotBecomeLocal() {
        listOf("http://mui.kernelsu.org/", "file:///data/adb/", "javascript:alert(1)", "data:text/html,test", "intent://test", "not a url", "").forEach { assertFalse(WebUiOrigin.isLocal(it)) }
        assertFalse(WebUiOrigin.isLocal(null))
    }
    @Test fun supportedDefaultHttpsPortAndCase() { assertTrue(WebUiOrigin.isLocal("https://MUI.KERNELSU.ORG:443/")) }
    @Test fun oldAndNewBridgeAliasesExist() {
        assertEquals(setOf("ksu", "csu"), WebUiOrigin.bridgeNames)
        assertEquals(setOf("ksu_download", "csu_download"), WebUiOrigin.downloadBridgeNames)
    }
    @Test fun oldAndNewIconSchemesExist() { assertTrue(WebUiOrigin.isIcon("ksu://icon/com.example")); assertTrue(WebUiOrigin.isIcon("csu://icon/com.example")) }
    @Test fun iconLookalikesAndPortsAreRejected() { assertFalse(WebUiOrigin.isIcon("ksu://icon.evil/com.example")); assertFalse(WebUiOrigin.isIcon("ksu://icon:80/com.example")) }
    @Test fun onlyNormalExternalLinksAreOfferedToBrowser() {
        assertTrue(WebUiOrigin.isExternalLink("https://example.com/help"))
        assertFalse(WebUiOrigin.isExternalLink(WebUiOrigin.HOME_URL))
        assertFalse(WebUiOrigin.isExternalLink("javascript:alert(1)"))
        assertFalse(WebUiOrigin.isExternalLink("file:///system/build.prop"))
    }
    @Test fun privilegedFramesAreExplicitlyConstrained() {
        val policy = WebUiOrigin.framePolicy()
        assertTrue(policy.contains("frame-src 'self'")); assertTrue(policy.contains("object-src 'none'")); assertFalse(policy.contains("*"))
    }
    @Test fun assetTraversalCannotLeaveRootWithoutTouchingTheFileSystem() {
        val directory = Files.createTempDirectory("webui-root").toFile()
        try {
            val root = directory.resolve("webroot").apply { mkdirs() }
            directory.resolve("private").writeText("not public")
            root.resolve("index.html").writeText("ok")
            assertEquals(root.resolve("index.html").canonicalFile, SuFilePathHandler.getCanonicalFileIfChild(root, "index.html"))
            assertNull(SuFilePathHandler.getCanonicalFileIfChild(root, "../private"))
            // Symlink resolution belongs to the root IO layer. Doing it here would reopen the
            // /data/adb Permission denied path that made every module WebUI return 404.
            // Symlinks and existence checks happen later in the root-only handler test.
        } finally { directory.deleteRecursively() }
    }
    @Test fun fullSurfaceThemesReallyChangeTheBackground() {
        val presets = listOf(AtelierPalette.Paper, AtelierPalette.Dune, AtelierPalette.Forest, AtelierPalette.Ocean, AtelierPalette.Graphite, AtelierPalette.Mauve)
        assertEquals(6, presets.map { atelierScheme(it, false).background }.toSet().size)
        assertEquals(6, presets.map { atelierScheme(it, true).background }.toSet().size)
    }
}