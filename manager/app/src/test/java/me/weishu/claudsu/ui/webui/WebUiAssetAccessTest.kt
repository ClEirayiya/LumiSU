package me.weishu.claudsu.ui.webui

import android.net.Uri
import android.webkit.WebResourceResponse
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files

/**
 * Exercises the production ModuleWebAssets and WebViewAssetLoader path, not just the lexical
 * containment helper. The IO boundary models a module directory that the manager cannot stat
 * but its root shell can read, which is the permission layout under /data/adb/modules.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WebUiAssetAccessTest {

    private class RootOnlyAccess : SuFilePathHandler.RootFileAccess {
        var rootResolutions = 0
        var openedFiles = 0

        override fun resolveDirectory(directory: File): File {
            rootResolutions++
            if (!directory.isDirectory) throw FileNotFoundException(directory.path)
            return directory.toPath().toRealPath().toFile()
        }

        override fun resolveRegularFile(file: File): File {
            // Deliberately never call toRealPath before this boundary: that was the 404 bug.
            val resolved = file.toPath().toRealPath().toFile()
            if (!resolved.isFile) throw FileNotFoundException(resolved.path)
            return resolved
        }

        override fun open(file: File): InputStream {
            openedFiles++
            return file.inputStream()
        }
    }

    private fun fixture(block: (ModuleWebAssets, RootOnlyAccess) -> Unit) {
        val directory = Files.createTempDirectory("webui-root-only").toFile()
        try {
            val webroot = directory.resolve("webroot").apply { mkdirs() }
            webroot.resolve("index.html").writeText("<html>WebUI root content</html>")
            webroot.resolve("assets").mkdirs()
            webroot.resolve("assets/app.js").writeText("window.webuiReady = true")
            directory.resolve("private.txt").writeText("private content")
            Files.createSymbolicLink(webroot.resolve("escape.txt").toPath(),
                directory.resolve("private.txt").toPath())
            Files.createSymbolicLink(webroot.resolve("inside.txt").toPath(),
                webroot.resolve("index.html").toPath())

            val access = RootOnlyAccess()
            val handler = SuFilePathHandler(
                ApplicationProvider.getApplicationContext(), webroot, access,
                { Insets(0, 0, 0, 0) }, null,
            )
            block(ModuleWebAssets(handler), access)
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun body(response: WebResourceResponse): String =
        response.data.bufferedReader().use { it.readText() }

    private fun asset(assets: ModuleWebAssets, path: String): WebResourceResponse {
        val uri = Uri.parse("https://mui.kernelsu.org/" + path)
        val response = assets.intercept(uri)
        assertNotNull(response)
        if (response!!.responseHeaders != null) {
            assertTrue(response.responseHeaders["Content-Security-Policy"]!!.contains("object-src 'none'"))
        }
        return response
    }

    @Test fun rootReadsIndexAndStaticAssetsThroughTheRealAssetRouter() = fixture { assets, access ->
        asset(assets, "index.html").let {
            assertTrue("A two-argument WebResourceResponse defaults to status 200", it.data != null)
            assertEquals("text/html", it.mimeType)
            assertEquals("<html>WebUI root content</html>", body(it))
        }
        asset(assets, "assets/app.js").let {
            assertTrue("A two-argument WebResourceResponse defaults to status 200", it.data != null)
            assertEquals("window.webuiReady = true", body(it))
        }
        assertEquals(2, access.openedFiles)
        assertEquals("The real webroot is cached per WebUI instance", 1, access.rootResolutions)
    }

    @Test fun missingAndRootResolutionFailuresStay404() = fixture { assets, access ->
        assertEquals(404, asset(assets, "missing.js").statusCode)
        assertEquals(404, asset(assets, "assets").statusCode)
        val emptyShell = object : SuFilePathHandler.RootFileAccess {
            override fun resolveDirectory(directory: File): File = throw IOException("shell unavailable")
            override fun resolveRegularFile(file: File): File = file
            override fun open(file: File): InputStream = ByteArrayInputStream(byteArrayOf())
        }
        val response = SuFilePathHandler(
            ApplicationProvider.getApplicationContext(), File("/data/adb/modules/test/webroot"),
            emptyShell, { Insets(0, 0, 0, 0) }, null,
        ).handle("index.html")
        assertEquals(404, response.statusCode)
        assertEquals(0, access.openedFiles)
    }

    @Test fun traversalAndSymlinkEscapeNeverOpenPrivateFiles() = fixture { assets, access ->
        assertEquals(404, asset(assets, "../private.txt").statusCode)
        assertEquals(404, asset(assets, "escape.txt").statusCode)
        assertEquals(0, access.openedFiles)
        asset(assets, "inside.txt").let {
            assertTrue("A two-argument WebResourceResponse defaults to status 200", it.data != null)
            assertEquals("<html>WebUI root content</html>", body(it))
        }
        assertEquals(1, access.openedFiles)
    }
}
