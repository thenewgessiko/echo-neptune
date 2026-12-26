package dev.brahmkshatriya.echo.playback

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.graphics.drawable.toBitmapOrNull
import dev.brahmkshatriya.echo.common.models.ImageHolder
import dev.brahmkshatriya.echo.utils.Serializer.toJson
import dev.brahmkshatriya.echo.utils.image.ImageUtils.loadDrawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Android Auto reads artwork through local content URIs. Only covers already published by the
 * media browser/player can be opened; tokens are opaque, read-only and process-local.
 * Never expose provider authentication headers, network URLs or arbitrary file paths in the URI.
 */
class AutoArtworkProvider : ContentProvider() {
    override fun onCreate() = true

    private fun image(uri: Uri): ImageHolder? {
        val ctx = context ?: return null
        if (!owns(ctx, uri) || uri.pathSegments.size != 1) return null
        return synchronized(images) { images[uri.pathSegments[0]] }
    }

    override fun getType(uri: Uri): String? = if (image(uri) != null) "image/png" else null

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read-only artwork")
        val ctx = context ?: throw FileNotFoundException("Artwork unavailable")
        val holder = image(uri) ?: throw FileNotFoundException("Unknown artwork")
        return openPipeHelper(uri, "image/png", null, holder) { output, _, _, _, cover ->
            // Pipe writing runs off the binder thread. Coil supplies its existing image cache.
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(output).use { stream ->
                    val bitmap = runBlocking(Dispatchers.IO) {
                        withTimeoutOrNull(12_000L) {
                            cover?.loadDrawable(ctx)?.let { drawable ->
                                val w = max(drawable.intrinsicWidth, 1)
                                val h = max(drawable.intrinsicHeight, 1)
                                val scale = minOf(1f, 384f / max(w, h))
                                drawable.toBitmapOrNull(
                                    (w * scale).roundToInt().coerceAtLeast(1),
                                    (h * scale).roundToInt().coerceAtLeast(1)
                                )
                            }
                        }
                    }
                    bitmap?.compress(Bitmap.CompressFormat.PNG, 100, stream)
                }
            } catch (_: Exception) {
                // A missing image or closed reader must not interrupt playback/browsing.
            }
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?,
        selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    companion object {
        private val salt = UUID.randomUUID().toString()
        private val images = LinkedHashMap<String, ImageHolder>(128, 0.75f, true)
        private fun authority(context: Context) = "${context.packageName}.auto.artwork"

        fun owns(context: Context, uri: Uri) =
            uri.scheme == ContentResolver.SCHEME_CONTENT && uri.authority == authority(context)

        fun uri(context: Context, image: ImageHolder?): Uri? {
            image ?: return null
            val data = MessageDigest.getInstance("SHA-256")
                .digest((salt + image.toJson()).toByteArray(Charsets.UTF_8))
            val token = data.joinToString("") { "%02x".format(it.toInt() and 255) }
            synchronized(images) {
                images[token] = image
                while (images.size > 2048) images.remove(images.keys.first())
            }
            return Uri.Builder().scheme(ContentResolver.SCHEME_CONTENT)
                .authority(authority(context)).appendPath(token).build()
        }
    }
}
