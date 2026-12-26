package dev.brahmkshatriya.echo.playback

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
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
        // A shared Neptune identity, with a restrained tint from each provider category.
        // Keep the glyphs legible on a dark planet even when the provider uses pale colors.
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        val tint = if (hsv[1] < 0.12f) 0xff945dff.toInt() else
            Color.HSVToColor(floatArrayOf(hsv[0], 0.68f, 1f))
        val violet = ColorUtils.blendARGB(0xffa354ff.toInt(), tint, 0.30f)
        val blue = ColorUtils.blendARGB(0xff75bfff.toInt(), tint, 0.22f)
        val rose = ColorUtils.blendARGB(0xffffb4f4.toInt(), tint, 0.20f)
        val ink = 0xff070314.toInt()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            this.color = Color.WHITE
        }

        // Soft cosmic backdrop and a luminous atmospheric halo.
        canvas.drawColor(ink)
        paint.shader = RadialGradient(192f, 192f, 248f,
            intArrayOf(ColorUtils.blendARGB(ink, violet, 0.24f), ink),
            null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 384f, 384f, paint)
        paint.shader = RadialGradient(192f, 192f, 158f,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT,
                ColorUtils.setAlphaComponent(violet, 126), Color.TRANSPARENT),
            floatArrayOf(0f, 0.64f, 0.80f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(192f, 192f, 158f, paint)

        // Planet surface: rich, dark center, colored rim and a few soft orbital bands.
        paint.shader = RadialGradient(175f, 178f, 157f,
            intArrayOf(0xff10062b.toInt(), 0xff1d0b48.toInt(),
                ColorUtils.blendARGB(0xff26105a.toInt(), violet, 0.32f), violet),
            floatArrayOf(0f, 0.48f, 0.82f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(192f, 192f, 123f, paint)
        paint.shader = null
        val planetClip = Path().apply { addCircle(192f, 192f, 122f, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(planetClip)
        canvas.rotate(-16f, 192f, 192f)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        for (i in 0..4) {
            paint.strokeWidth = if (i % 2 == 0) 7f else 3f
            paint.color = ColorUtils.setAlphaComponent(if (i % 2 == 0) violet else blue, 24 + i * 5)
            val top = 52f + i * 40f
            canvas.drawOval(RectF(38f, top, 346f, top + 81f), paint)
        }
        canvas.restore()

        // Bright multicolored atmospheric rim, then the thin outer Neptune orbit.
        paint.color = Color.WHITE
        paint.strokeWidth = 3.5f
        paint.shader = SweepGradient(192f, 192f,
            intArrayOf(rose, violet, blue, violet, Color.WHITE, rose),
            floatArrayOf(0f, 0.21f, 0.48f, 0.72f, 0.88f, 1f))
        paint.setShadowLayer(10f, 0f, 0f, violet)
        canvas.drawCircle(192f, 192f, 123f, paint)
        paint.clearShadowLayer()
        paint.shader = null
        paint.strokeWidth = 2.4f
        paint.color = ColorUtils.blendARGB(0xffc7a8ff.toInt(), tint, 0.16f)
        paint.setShadowLayer(6f, 0f, 0f, violet)
        canvas.drawCircle(192f, 192f, 155f, paint)
        paint.clearShadowLayer()

        // Two small star glints, deliberately outside the inner planet.
        paint.style = Paint.Style.FILL
        paint.color = 0xfff5dcff.toInt()
        paint.setShadowLayer(7f, 0f, 0f, violet)
        fun sparkle(x: Float, y: Float, radius: Float) {
            val star = Path().apply {
                moveTo(x, y - radius)
                quadTo(x + radius * 0.12f, y - radius * 0.12f, x + radius, y)
                quadTo(x + radius * 0.12f, y + radius * 0.12f, x, y + radius)
                quadTo(x - radius * 0.12f, y + radius * 0.12f, x - radius, y)
                quadTo(x - radius * 0.12f, y - radius * 0.12f, x, y - radius)
                close()
            }
            canvas.drawPath(star, paint)
        }
        sparkle(319f, 65f, 12f)
        sparkle(65f, 320f, 9f)
        paint.clearShadowLayer()

        // Same category pictograms as Dev.5, now in the logo's pink/lavender/blue gradient.
        paint.color = Color.WHITE
        paint.shader = LinearGradient(104f, 192f, 280f, 192f,
            intArrayOf(rose, 0xffe6d5ff.toInt(), ColorUtils.blendARGB(blue, Color.WHITE, 0.38f)),
            null, Shader.TileMode.CLAMP)
        paint.setShadowLayer(8f, 0f, 0f, ColorUtils.setAlphaComponent(violet, 170))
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
        paint.clearShadowLayer()
        paint.shader = null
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
