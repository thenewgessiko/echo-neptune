package dev.brahmkshatriya.echo.ui.player

import android.graphics.drawable.Drawable
import android.graphics.drawable.TransitionDrawable
import android.widget.ImageView
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.target
import coil3.request.transformations
import android.view.View
import dev.brahmkshatriya.echo.utils.image.BlurTransformation

/**
 * Keep the last blurred artwork visible while the next texture is prepared.
 * Only two background drawables can coexist, and stale requests never replace
 * the active track. Ken Burns remains the owner of the actual image matrix.
 */
internal class NeptuneArtworkBackdrop(private val image: ImageView) {
    private var generation = 0L
    private var request: Disposable? = null
    private var presented: Drawable? = null
    private var finish: Runnable? = null

    fun submit(artwork: Drawable?) {
        val token = ++generation
        request?.dispose()
        request = null
        if (artwork == null) {
            finish?.let(image::removeCallbacks)
            finish = null
            presented = null
            image.setImageDrawable(null)
            return
        }
        request = image.context.imageLoader.enqueue(
            ImageRequest.Builder(image.context)
                .data(artwork)
                .allowHardware(false)
                // The blur itself is only 256px wide; do not decode a screen-size texture.
                .size(256, 256)
                .transformations(BlurTransformation(image.context, 12f))
                .target({}, { if (token == generation) present(null) }, { loaded ->
                    if (token == generation) present(loaded.asDrawable(image.resources))
                })
                .build()
        )
    }

    private fun present(next: Drawable?) {
        val old = presented
        finish?.let(image::removeCallbacks)
        finish = null
        presented = next
        // Transition only the blurred texture, never the player or its text.
        if (old == null || next == null || !image.isAttachedToWindow || !image.isShown ||
            image.windowVisibility != View.VISIBLE || !image.motionEnabled() ||
            old.intrinsicWidth <= 0 || old.intrinsicHeight <= 0 ||
            next.intrinsicWidth <= 0 || next.intrinsicHeight <= 0) {
            image.setImageDrawable(next)
            return
        }
        val transition = TransitionDrawable(arrayOf(old, next)).apply {
            isCrossFadeEnabled = false // avoid a luminance dip between opaque covers
        }
        image.setImageDrawable(transition)
        val duration = image.context.motionMs(420L).toInt()
        transition.startTransition(duration)
        val completion = Runnable {
            if (image.drawable === transition) image.setImageDrawable(next)
            finish = null
        }
        finish = completion
        image.postDelayed(completion, duration.toLong() + 16L)
    }

    fun settle() {
        finish?.let(image::removeCallbacks)
        finish = null
        if (image.drawable !== presented) image.setImageDrawable(presented)
    }

    fun dispose() {
        generation++
        request?.dispose()
        request = null
        finish?.let(image::removeCallbacks)
        finish = null
        presented = null
        image.setImageDrawable(null)
    }
}
