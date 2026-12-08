package me.weishu.claudsu.ui.screen.module

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.weishu.claudsu.R
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/** No module ID becomes a filesystem path. Private inert images only, no root I/O. */
internal fun artworkKey(moduleId: String): String = MessageDigest.getInstance("SHA-256")
    .digest(moduleId.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }

internal object ArtworkLimits {
    const val INPUT_BYTES = 12 * 1024 * 1024
    const val INPUT_PIXELS = 32_000_000L
    const val EDGE = 1024
    const val TOTAL_BYTES = 64L * 1024 * 1024
    fun sampleSize(width: Int, height: Int): Int {
        require(width > 0 && height > 0 && width.toLong() * height <= INPUT_PIXELS) { "Image dimensions exceed limits" }
        var sample = 1
        while ((maxOf(width, height).toLong() + sample - 1) / sample > EDGE) sample *= 2
        return sample
    }
}

private object ModuleArtworkStore {
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private fun file(context: Context, id: String): File {
        val directory = File(context.filesDir, "module-artwork").apply { mkdirs() }
        return File(directory, artworkKey(id) + ".jpg")
    }
    @Synchronized
    fun read(context: Context, id: String): Bitmap? {
        val key = artworkKey(id)
        cache.get(key)?.let { return it }
        val path = file(context, id)
        if (!path.exists()) return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        AtomicFile(path).openRead().use { BitmapFactory.decodeStream(it, null, options) }
        val sample = runCatching { ArtworkLimits.sampleSize(options.outWidth, options.outHeight) }.getOrNull() ?: return null
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        options.inPreferredConfig = Bitmap.Config.ARGB_8888
        return AtomicFile(path).openRead().use { BitmapFactory.decodeStream(it, null, options) }?.also { cache.put(key, it) }
    }
    @Synchronized
    fun import(context: Context, id: String, uri: Uri) {
        require(uri.scheme == "content") { "Only the system image picker is supported" }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= ArtworkLimits.INPUT_BYTES) { "Image is larger than 12 MiB" }
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        } ?: error("Unable to read image")
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(options.outMimeType in setOf("image/jpeg", "image/png", "image/webp")) { "Unsupported image format" }
        options.inSampleSize = ArtworkLimits.sampleSize(options.outWidth, options.outHeight)
        options.inJustDecodeBounds = false
        options.inPreferredConfig = Bitmap.Config.ARGB_8888
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: error("Invalid image")
        try {
            val destination = file(context, id)
            val diskUse = destination.parentFile?.listFiles()?.sumOf { it.length() } ?: 0L
            require(diskUse - destination.length() < ArtworkLimits.TOTAL_BYTES - 4 * 1024 * 1024) { "Artwork storage limit reached" }
            val atomic = AtomicFile(destination)
            val output = atomic.startWrite()
            try {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output))
                atomic.finishWrite(output)
            } catch (e: Exception) {
                atomic.failWrite(output)
                throw e
            }
            cache.remove(artworkKey(id))
        } finally { bitmap.recycle() }
    }
    @Synchronized
    fun clear(context: Context, id: String) {
        AtomicFile(file(context, id)).delete()
        cache.remove(artworkKey(id))
    }
}

/** Background is deliberately subdued; content colors and touch targets never change. */
@Composable
fun ModuleArtworkFrame(moduleId: String, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var revision by remember(moduleId) { mutableIntStateOf(0) }
    var busy by remember(moduleId) { mutableStateOf(false) }
    val bitmap by produceState<Bitmap?>(null, moduleId, revision) {
        value = withContext(Dispatchers.IO) {
            try { ModuleArtworkStore.read(context, moduleId) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        }
    }
    val failure = stringResource(R.string.atelier_background_error)
    // A host without an activity-result registry (the offline renderer, a preview) gets no
    // picker instead of a crash at composition.
    val canPick = LocalActivityResultRegistryOwner.current != null
    val launcher = if (canPick) rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) {
            scope.launch {
                busy = true
                try {
                    withContext(Dispatchers.IO) { ModuleArtworkStore.import(context, moduleId, uri) }
                    revision++
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { Toast.makeText(context, failure, Toast.LENGTH_LONG).show() }
                finally { busy = false }
            }
        }
    } else null
    Box(Modifier.fillMaxWidth()) {
        bitmap?.let { image ->
            Image(image.asImageBitmap(), null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop, alpha = 0.62f)
            Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surface.copy(alpha = 0.83f)))
        }
        Column(Modifier.fillMaxWidth()) {
            content()
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.End) {
                TextButton(enabled = !busy && launcher != null, onClick = { launcher?.launch(arrayOf("image/jpeg", "image/png", "image/webp")) }) {
                    Text(stringResource(R.string.atelier_background))
                }
                if (bitmap != null) TextButton(enabled = !busy, onClick = {
                    scope.launch {
                        busy = true
                        try {
                            withContext(Dispatchers.IO) { ModuleArtworkStore.clear(context, moduleId) }
                            revision++
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { Toast.makeText(context, failure, Toast.LENGTH_LONG).show() }
                        finally { busy = false }
                    }
                }) { Text(stringResource(R.string.atelier_background_reset)) }
            }
        }
    }
}