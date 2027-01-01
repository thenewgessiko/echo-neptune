package dev.brahmkshatriya.echo.ui.player

import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.utils.ContextUtils.getSettings
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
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
    private val coverClip = Path()
    private val waveHeight = 1.75f * dp
    private val track = Path()
    private val active = Path()
    private val measure = PathMeasure()
    private val point = FloatArray(2)
    private val tangent = FloatArray(2)
    private var ring = false
    private var bufferTarget = 0f
    private var displayedBuffer = 0f
    private var bufferAnimator: ValueAnimator? = null
    private var timelineStyle = "default"
    private var animateMotion = false
    private var nextMotionCheck = 0L
    private var visible = false

    private fun refreshMotion(now: Long) {
        if (now < nextMotionCheck) return
        nextMotionCheck = now + 500L
        timelineStyle = if (ring) "default" else
            context.getSettings().getString("neptune_timeline_style", "default") ?: "default"
        animateMotion = motionEnabled()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        lastTime = 0L
        nextMotionCheck = 0L
        if (!isVisible) {
            bufferAnimator?.cancel()
            bufferAnimator = null
            displayedBuffer = bufferTarget
        } else invalidate()
    }

    /** Animate only the actually reported buffered range. A seek or decrease
     * is snapped to the real range, never extrapolated past loaded audio. */
    var buffered: Float
        get() = bufferTarget
        set(value) {
            val next = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f
            if (next == bufferTarget) return
            val previousTarget = bufferTarget
            bufferTarget = next
            bufferAnimator?.cancel()
            bufferAnimator = null
            if (next < previousTarget || ring || !visible || !isAttachedToWindow || !isShown ||
                windowVisibility != VISIBLE || !motionEnabled()) {
                displayedBuffer = next
                invalidate()
                return
            }
            val from = displayedBuffer.coerceIn(0f, next)
            bufferAnimator = ValueAnimator.ofFloat(from, next).apply {
                // Progress arrives every ~500ms. Retarget from the currently
                // painted endpoint, with a near-critically damped response.
                duration = context.motionMs(360L)
                interpolator = FluidCurve(.97f)
                addUpdateListener {
                    displayedBuffer = (it.animatedValue as Float).coerceIn(from, bufferTarget)
                    invalidate()
                }
                start()
            }
        }

    fun resetBuffered(value: Float = 0f) {
        bufferAnimator?.cancel()
        bufferAnimator = null
        bufferTarget = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f
        displayedBuffer = bufferTarget
        invalidate()
    }

    override fun onDetachedFromWindow() {
        visible = false
        lastTime = 0L
        nextMotionCheck = 0L
        bufferAnimator?.cancel()
        bufferAnimator = null
        displayedBuffer = bufferTarget
        super.onDetachedFromWindow()
    }

    private var energy = 0f
    private var lastTime = 0L
    private var phase = 0f
    var playing = false
        set(value) {
            if (field == value) return
            field = value
            nextMotionCheck = 0L
            invalidate()
        }
    var accent = 0xffd0bcff.toInt()
        set(value) { if (field != value) { field = value; invalidate() } }
    var fraction = 0f
        set(value) {
            val next = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f
            if (field != next) { field = next; invalidate() }
        }
    var positionMs = 0L
        set(value) { field = value; refresh() }
    var durationMs = 0L
        set(value) { field = value; refresh() }

    private fun refresh() {
        fraction = if (durationMs > 0) positionMs.toFloat() / durationMs else 0f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        ring = w == h
        nextMotionCheck = 0L
        track.rewind()
        if (ring) {
            // Match the fully collapsed cover, including pixel rounding at fractional densities.
            val inset = resources.getDimensionPixelSize(R.dimen.mini_cover_inset).toFloat()
            val radius = resources.getDimension(R.dimen.mini_cover_radius)
            coverClip.rewind()
            coverClip.addRoundRect(inset, inset, w - inset, h - inset, radius, radius, Path.Direction.CW)
            val clearance = brush.strokeWidth / 2f
            val a = inset + clearance
            val b = w - a
            val r = radius - clearance
            track.moveTo(w / 2f, a)
            track.arcTo(b - 2*r, a, b, a + 2*r, -90f, 90f, false)
            track.arcTo(b - 2*r, b - 2*r, b, b, 0f, 90f, false)
            track.arcTo(a, b - 2*r, a + 2*r, b, 90f, 90f, false)
            track.arcTo(a, a, a + 2*r, a + 2*r, 180f, 90f, false)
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
        val now = SystemClock.uptimeMillis()
        refreshMotion(now)
        val thin = timelineStyle == "thin"
        brush.strokeWidth = (if (thin) 1.5f else 2.8f) * dp
        brush.color = accent
        if (ring) {
            canvas.clipPath(coverClip)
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
                if (displayedBuffer * width > start) canvas.drawLine(start, center, displayedBuffer * width, center, brush)
                brush.alpha = 255
            }
        }
        if (end <= 0f) {
            lastTime = 0L
            return
        }
        val dt = if (lastTime == 0L) 16L else (now - lastTime).coerceIn(0L, 40L)
        lastTime = now
        val animate = animateMotion
        val target = if (!thin && (animate && playing || timelineStyle == "wave")) 1f else 0f
        if (!animate) energy = target
        else energy += (target - energy).coerceIn(-dt / 220f, dt / 220f)
        val fade = ((.95f - fraction) / .05f).coerceIn(0f, 1f)
        val amplitude = if (thin) 0f else (if (ring) waveHeight else 3.6f * dp) * (if (timelineStyle == "wave" && !animate) 1f else energy) * fade * fade * (3 - 2 * fade)
        if (timelineStyle == "default" || animate && playing) phase = (phase + dt * .005f * energy) % 6.283185f
        active.rewind()
        if (amplitude < .01f) {
            measure.getSegment(0f, end, active, true)
        } else {
            val count = ceil(end / (1.3f * dp)).toInt()
            for (i in 0..count) {
                val d = end * i / count
                if (ring) {
                    if (!measure.getPosTan(d, point, tangent)) continue
                } else {
                    // The expanded rail is straight: no JNI path sampling per vertex.
                    point[0] = d
                    point[1] = height / 2f
                    tangent[0] = 1f
                    tangent[1] = 0f
                }
                val envelope = minOf(1f, d / (6*dp), (end-d) / (6*dp))
                val ripple = sin(d * 2f * PI.toFloat() /
                    (dp * if (ring) 15f else 24f) - phase)
                // On the cover, bend inward from the exact perimeter instead of
                // clipping half the wave outside it. The expanded bar stays symmetric.
                val wave = amplitude * envelope * (if (ring) 1f + ripple else ripple)
                val x = point[0] - tangent[1] * wave
                val y = point[1] + tangent[0] * wave
                if (i == 0) active.moveTo(x, y) else active.lineTo(x, y)
            }
        }
        canvas.drawPath(active, brush)
        if (visible && animate && !thin && fade > 0 &&
            (if (timelineStyle == "default") energy > 0 || target > 0 else playing || kotlin.math.abs(energy - target) > .01f) && windowVisibility == VISIBLE) {
            postInvalidateOnAnimation()
        }
    }
}
