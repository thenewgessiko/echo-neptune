package dev.brahmkshatriya.echo.utils.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.color.MaterialColors
import dev.brahmkshatriya.echo.ui.player.motionEnabled
import dev.brahmkshatriya.echo.ui.player.motionMs
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Keep AndroidX touch, nested-scroll, accessibility, refresh callback and
 * slingshot state. Replace only the artwork of the existing indicator.
 * No reflection, overlay windows, or new refresh listeners.
 */
object NeptunePullRefresh {
    fun installIn(view: View) {
        if (view is SwipeRefreshLayout) install(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            installIn(view.getChildAt(i))
        }
    }

    fun install(layout: SwipeRefreshLayout) {
        // SwipeRefreshLayout 1.1 uses this ImageView for its indicator.
        // Leave the native implementation intact if its structure changes.
        val indicator = (0 until layout.childCount).map(layout::getChildAt)
            .filterIsInstance<ImageView>()
            .firstOrNull { it.javaClass.simpleName == "CircleImageView" } ?: return
        if (indicator.drawable is ExpressiveDrawable) return
        layout.setProgressBackgroundColorSchemeColor(Color.TRANSPARENT)
        indicator.elevation = 0f
        indicator.setImageDrawable(ExpressiveDrawable(layout, indicator))
    }

    private class ExpressiveDrawable(
        private val layout: SwipeRefreshLayout,
        private val indicator: ImageView
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val primary = MaterialColors.getColor(layout, com.google.android.material.R.attr.colorPrimary)
        private val surface = MaterialColors.getColor(layout, com.google.android.material.R.attr.colorSurfaceContainerHigh)
        private var opacity = 255
        private var start = 0L
        private var wasRefreshing = false
        private var finalPhase = 0f
        private var finalPulse = 0f
        private val tick = Runnable { invalidateSelf() }

        override fun draw(canvas: Canvas) {
            if (bounds.isEmpty || !indicator.isShown) return
            val refreshing = layout.isRefreshing
            val moving = indicator.motionEnabled()
            val now = SystemClock.uptimeMillis()
            if (refreshing && start == 0L) start = now
            if (refreshing) wasRefreshing = true
            val travel = (layout.getProgressViewEndOffset() - layout.getProgressViewStartOffset()).coerceAtLeast(1)
            val pull = ((indicator.top - layout.getProgressViewStartOffset()).toFloat() / travel).coerceIn(0f, 1f)
            val fraction = if (refreshing || wasRefreshing) 1f else pull
            val phase = when {
                refreshing && moving -> (now - start).toFloat() / indicator.context.motionMs(1350L).coerceAtLeast(1L)
                wasRefreshing && moving -> finalPhase
                else -> fraction
            }
            val pulse = when {
                refreshing && moving -> (1f + sin(phase * 2 * PI).toFloat()) / 2f
                wasRefreshing && moving -> finalPulse
                else -> fraction
            }
            if (refreshing) { finalPhase = phase; finalPulse = pulse }
            val reveal = if (wasRefreshing || !moving) 1f else (.35f + .65f * fraction)
            val cx = bounds.exactCenterX()
            val cy = bounds.exactCenterY()
            val radius = minOf(bounds.width(), bounds.height()) * .49f
            paint.color = surface
            paint.alpha = (opacity * reveal).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, radius, paint)
            paint.color = primary
            paint.alpha = (opacity * reveal).toInt().coerceIn(0, 255)
            val shape = radius * (.61f + .12f * fraction)
            val lobes = .07f + .13f * pulse
            val rotation = if (moving) phase.toDouble() * 2 * PI else 0.0
            path.reset()
            for (i in 0..96) {
                val angle = 2 * PI * i / 96
                val distance = shape * (1f + lobes * cos(5 * angle).toFloat())
                val x = cx + distance * cos(angle + rotation).toFloat()
                val y = cy + distance * sin(angle + rotation).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            canvas.drawPath(path, paint)
            unscheduleSelf(tick)
            if (moving && indicator.isAttachedToWindow && indicator.isShown)
                scheduleSelf(tick, now + 16L)
        }

        override fun setAlpha(alpha: Int) { opacity = alpha; invalidateSelf() }
        override fun getAlpha() = opacity
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
        @Deprecated("Deprecated in Android")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
        override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
            if (!visible) {
                start = 0L
                wasRefreshing = false
                finalPhase = 0f
                finalPulse = 0f
                unscheduleSelf(tick)
            }
            return super.setVisible(visible, restart)
        }
    }
}
