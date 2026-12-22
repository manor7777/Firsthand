package app.firsthand.platform

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import app.firsthand.data.PictureFile
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Saves a picture from a story to the phone's gallery (Pictures/Firsthand). An app may add its own pictures there without any
 * permission on Android 10 and later, so none is asked for.
 */
object SavePicture {
    private const val MAX_BYTES = 40L * 1024 * 1024
    private val http by lazy { OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build() }

    /** Saves the first of [urls] that can be had. True once it is in the gallery. */
    suspend fun save(ctx: Context, urls: List<String>, title: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val bytes = urls.firstNotNullOfOrNull { u -> bytes(ctx, u)?.takeIf { PictureFile.kind(it) != null } } ?: return@withContext false
            store(ctx, bytes, title)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    /** The file as the publisher serves it: from the picture cache when it has been shown already (so this works offline), else fetched. */
    @OptIn(ExperimentalCoilApi::class)
    private fun bytes(ctx: Context, url: String): ByteArray? {
        runCatching { ctx.imageLoader.diskCache?.openSnapshot(url)?.use { it.data.toFile().readBytes() } }.getOrNull()?.let { return it }
        if (!url.startsWith("https://")) return null
        return runCatching {
            http.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Android) Firsthand/personal").build()).execute().use { r ->
                val body = r.body
                if (!r.isSuccessful || body == null || body.contentLength() > MAX_BYTES) null else body.bytes()
            }
        }.getOrNull()
    }

    private fun store(ctx: Context, bytes: ByteArray, title: String): Boolean {
        val kind = PictureFile.kind(bytes) ?: return false
        val pictures = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, PictureFile.name(title, kind.ext))
            put(MediaStore.Images.Media.MIME_TYPE, kind.mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Firsthand")
            put(MediaStore.Images.Media.IS_PENDING, 1) // the gallery doesn't show it until it is complete
        }
        val uri = ctx.contentResolver.insert(pictures, values) ?: return false
        try {
            (ctx.contentResolver.openOutputStream(uri) ?: error("no stream")).use { it.write(bytes) }
            ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            return true
        } catch (e: Exception) {
            runCatching { ctx.contentResolver.delete(uri, null, null) } // our own half-written entry
            return false
        }
    }
}
