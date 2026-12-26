package dev.brahmkshatriya.echo.playback

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.graphics.drawable.toBitmapOrNull
import androidx.core.graphics.ColorUtils
import dev.brahmkshatriya.echo.common.models.ImageHolder
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.utils.Serializer.toJson
import dev.brahmkshatriya.echo.utils.image.ImageUtils.loadDrawable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.Locale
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

    private data class Artwork(
        val image: ImageHolder?,
        val category: CategoryArt? = null
    )

    private data class CategoryArt(val id: String, val title: String, val color: String?)

    private fun image(uri: Uri): Artwork? {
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
                        val realImage = try {
                            withTimeoutOrNull(if (cover?.category != null) 3_000L else 12_000L) {
                                cover?.image?.loadDrawable(ctx)?.let { drawable ->
                                    // A color-only drawable has no intrinsic size and is not an artwork.
                                    if (cover?.category != null && (drawable is ColorDrawable ||
                                                drawable.intrinsicWidth <= 0 || drawable.intrinsicHeight <= 0)) {
                                        null
                                    } else {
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
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            if (cover?.category == null) throw error
                            null
                        }
                        realImage ?: cover?.category?.let(::drawCategory)
                    }
                    bitmap?.compress(Bitmap.CompressFormat.PNG, 100, stream)
                }
            } catch (_: Exception) {
                // A missing image or closed reader must not interrupt playback/browsing.
            }
        }
    }

    /** Draw a real, opaque square PNG for category feeds that only supply a background color. */
    private fun drawCategory(category: CategoryArt): Bitmap {
        val size = 384
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val color = category.color?.let {
            runCatching { Color.parseColor(it) }.getOrNull()
        } ?: Color.HSVToColor(floatArrayOf(
            (category.id.ifBlank { category.title }.hashCode().ushr(1) % 360).toFloat(),
            0.48f, 0.64f
        ))
        // Make transparent colors opaque and keep a consistent, legible Neptune palette.
        val base = ColorUtils.blendARGB(ColorUtils.compositeColors(color, 0xff241b36.toInt()),
            0xff241b36.toInt(), 0.22f)
        val background = if (ColorUtils.calculateContrast(Color.WHITE, base) >= 4.5) base
            else ColorUtils.blendARGB(base, Color.BLACK, 0.55f)
        canvas.drawColor(background)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = 0x22ffffff
            style = Paint.Style.FILL
        }
        // Subtle orbit shapes keep the card distinct from real album artwork.
        canvas.drawCircle(328f, 42f, 144f, paint)
        canvas.drawCircle(62f, 370f, 114f, paint)
        paint.color = Color.WHITE
        paint.strokeWidth = 12f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        val title = category.title.trim().lowercase(Locale.ROOT)
        when {
            title in setOf("music", "musica", "musik") -> {
                paint.style = Paint.Style.FILL
                canvas.drawOval(RectF(110f, 218f, 166f, 266f), paint)
                canvas.drawOval(RectF(218f, 201f, 274f, 249f), paint)
                paint.style = Paint.Style.STROKE
                canvas.drawLine(160f, 240f, 160f, 130f, paint)
                canvas.drawLine(268f, 222f, 268f, 108f, paint)
                canvas.drawLine(160f, 130f, 268f, 108f, paint)
                canvas.drawLine(160f, 156f, 268f, 134f, paint)
            }
            title.contains("podcast") -> {
                paint.style = Paint.Style.STROKE
                canvas.drawRoundRect(162f, 102f, 222f, 216f, 30f, 30f, paint)
                canvas.drawArc(RectF(135f, 144f, 249f, 245f), 0f, 180f, false, paint)
                canvas.drawLine(192f, 245f, 192f, 275f, paint)
                canvas.drawLine(160f, 275f, 224f, 275f, paint)
            }
            title.contains("audiobook") || title.contains("audiolibr") || title.contains("hörbuch") -> {
                paint.style = Paint.Style.STROKE
                val book = Path().apply {
                    moveTo(192f, 142f)
                    quadTo(155f, 110f, 107f, 126f)
                    lineTo(107f, 251f)
                    quadTo(155f, 236f, 192f, 267f)
                    quadTo(229f, 236f, 277f, 251f)
                    lineTo(277f, 126f)
                    quadTo(229f, 110f, 192f, 142f)
                    close()
                }
                canvas.drawPath(book, paint)
                canvas.drawLine(192f, 142f, 192f, 267f, paint)
            }
            else -> {
                paint.style = Paint.Style.FILL
                for (row in 0..1) for (column in 0..1) {
                    val left = 112f + column * 88f
                    val top = 112f + row * 88f
                    canvas.drawRoundRect(left, top, left + 72f, top + 72f, 18f, 18f, paint)
                }
            }
        }
        return bitmap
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
        private val images = LinkedHashMap<String, Artwork>(128, 0.75f, true)
        private fun authority(context: Context) = "${context.packageName}.auto.artwork"

        fun owns(context: Context, uri: Uri) =
            uri.scheme == ContentResolver.SCHEME_CONTENT && uri.authority == authority(context)

        fun uri(context: Context, image: ImageHolder?): Uri? {
            image ?: return null
            return register(context, Artwork(image), image.toJson())
        }

        fun categoryUri(context: Context, category: Shelf.Category): Uri {
            val color = category.backgroundColor ?: (category.image as? ImageHolder.HexColorImageHolder)?.hex
            val art = category.image.takeUnless { it is ImageHolder.HexColorImageHolder }
            val fallback = CategoryArt(category.id, category.title, color)
            val key = listOf("category", category.id, category.title, color.orEmpty(), art?.toJson().orEmpty())
                .joinToString("\u0000")
            return register(context, Artwork(art, fallback), key)
        }

        private fun register(context: Context, art: Artwork, key: String): Uri {
            val data = MessageDigest.getInstance("SHA-256")
                .digest((salt + key).toByteArray(Charsets.UTF_8))
            val token = data.joinToString("") { "%02x".format(it.toInt() and 255) }
            synchronized(images) {
                images[token] = art
                while (images.size > 2048) images.remove(images.keys.first())
            }
            return Uri.Builder().scheme(ContentResolver.SCHEME_CONTENT)
                .authority(authority(context)).appendPath(token).build()
        }
    }
}
