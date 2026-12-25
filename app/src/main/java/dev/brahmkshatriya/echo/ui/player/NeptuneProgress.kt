package dev.brahmkshatriya.echo.ui.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.sin

/** Decorative progress only. The expanded player keeps its native, accessible slider. */
class NeptuneProgress(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private val dp = resources.displayMetrics.density
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2.8f * dp
    }
    private val track = Path()
    private val active = Path()
    private val measure = PathMeasure()
    private val point = FloatArray(2)
    private val tangent = FloatArray(2)
    private var ring = false
    var buffered = 0f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }
    private var energy = 0f
    private var lastTime = 0L
    private var phase = 0f
    var playing = false
        set(value) { field = value; invalidate() }
    var accent = 0xffd0bcff.toInt()
        set(value) { field = value; invalidate() }
    var fraction = 0f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }
    var positionMs = 0L
        set(value) { field = value; refresh() }
    var durationMs = 0L
        set(value) { field = value; refresh() }

    private fun refresh() {
        fraction = if (durationMs > 0) positionMs.toFloat() / durationMs else 0f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        ring = w == h
        track.rewind()
        if (ring) {
            val a = 4.5f * dp
            val b = w - a
            val r = 10f * dp
            track.moveTo(w / 2f, a)
            track.lineTo(b-r, a)
            track.quadTo(b, a, b, a+r)
            track.lineTo(b, b-r)
            track.quadTo(b, b, b-r, b)
            track.lineTo(a+r, b)
            track.quadTo(a, b, a, b-r)
            track.lineTo(a, a+r)
            track.quadTo(a, a, a+r, a)
            track.close()
        } else {
            track.moveTo(0f, h / 2f)
            track.lineTo(w.toFloat(), h / 2f)
        }
        measure.setPath(track, ring)
    }

    override fun onDraw(canvas: Canvas) {
        if (!ring && layoutDirection == LAYOUT_DIRECTION_RTL) {
            canvas.scale(-1f, 1f, width / 2f, height / 2f)
        }
        brush.color = accent
        if (ring) {
            brush.alpha = 85
            canvas.drawPath(track, brush)
            brush.alpha = 255
        }
        val end = measure.length * fraction
        if (!ring) {
            val center = height / 2f
            val start = end + 4f * dp
            if (start < width) {
                brush.alpha = 62
                canvas.drawLine(start, center, width.toFloat(), center, brush)
                brush.alpha = 115
                if (buffered * width > start) canvas.drawLine(start, center, buffered * width, center, brush)
                brush.alpha = 255
            }
        }
        if (end <= 0f) return
        val now = SystemClock.uptimeMillis()
        val dt = (now - lastTime).coerceIn(0L, 40L)
        lastTime = now
        val animate = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()
        val target = if (animate && playing) 1f else 0f
        energy += (target - energy).coerceIn(-dt / 220f, dt / 220f)
        val fade = ((.95f - fraction) / .05f).coerceIn(0f, 1f)
        val amplitude = dp * (if (ring) 1.75f else 3.6f) * energy * fade * fade * (3 - 2 * fade)
        phase = (phase + dt * .005f * energy) % 6.283185f
        active.rewind()
        if (amplitude < .01f) {
            measure.getSegment(0f, end, active, true)
        } else {
            val count = ceil(end / (1.3f * dp)).toInt()
            for (i in 0..count) {
                val d = end * i / count
                measure.getPosTan(d, point, tangent)
                val envelope = minOf(1f, d / (6*dp), (end-d) / (6*dp))
                val wave = amplitude * envelope * sin(d * 2f * PI.toFloat() /
                    (dp * if (ring) 15f else 24f) - phase)
                val x = point[0] - tangent[1] * wave
                val y = point[1] + tangent[0] * wave
                if (i == 0) active.moveTo(x, y) else active.lineTo(x, y)
            }
        }
        canvas.drawPath(active, brush)
        if (fade > 0 && (energy > 0 || target > 0) && isShown && windowVisibility == VISIBLE) {
            postInvalidateOnAnimation()
        }
    }
}
