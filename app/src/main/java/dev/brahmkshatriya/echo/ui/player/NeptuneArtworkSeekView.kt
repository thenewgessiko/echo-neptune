package dev.brahmkshatriya.echo.ui.player

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.LinearInterpolator
import dev.brahmkshatriya.echo.R
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The hit area and feedback are inside the actual artwork (including its outline).
 * No full-window overlays, ripple backgrounds, background threads or touch interception.
 */
class NeptuneArtworkSeekView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    var canSeek: (() -> Boolean)? = null
    var onSeek: ((forward: Boolean) -> Boolean)? = null
    var onTap: (() -> Unit)? = null
    var onLongTap: (() -> Unit)? = null

    private val config = ViewConfiguration.get(context)
    private val touchSlop = config.scaledTouchSlop.toFloat()
    private val doubleSlop = config.scaledDoubleTapSlop.toFloat()
    private val doubleTimeout = ViewConfiguration.getDoubleTapTimeout().toLong()
    private val repeatTimeout = 750L

    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var downForward = false
    private var tracking = false
    private var moved = false
    private var seekTap = false

    private var pendingTime = -1L
    private var pendingX = 0f
    private var pendingY = 0f
    private var pendingForward = false
    private val singleTap = Runnable {
        pendingTime = -1L
        if (isAttachedToWindow && isShown) performClick()
    }

    private var lastSeekTime = -1L
    private var lastForward = false
    private var seconds = 0
    private var feedback = false
    private var progress = 0f
    private var animator: ValueAnimator? = null
    private val hideStatic = Runnable { feedback = false; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val capsule = RectF()
    private val fluid = FluidCurve(.68f)
    private fun dp(value: Float) = value * resources.displayMetrics.density

    private fun continuing(forward: Boolean, now: Long) =
        lastSeekTime >= 0L && forward == lastForward && now - lastSeekTime in 0L..repeatTimeout

    private fun cancelPending() {
        removeCallbacks(singleTap)
        pendingTime = -1L
    }

    private fun queueSingle(event: MotionEvent) {
        cancelPending()
        pendingTime = event.eventTime
        pendingX = event.x
        pendingY = event.y
        pendingForward = downForward
        postDelayed(singleTap, doubleTimeout)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downTime = event.eventTime
                downForward = event.x >= width / 2f
                val doubleTap = pendingTime >= 0L &&
                    event.eventTime - pendingTime in 0L..doubleTimeout &&
                    pendingForward == downForward &&
                    abs(event.x - pendingX) <= doubleSlop && abs(event.y - pendingY) <= doubleSlop
                cancelPending()
                seekTap = canSeek?.invoke() == true &&
                    (doubleTap || continuing(downForward, event.eventTime))
                tracking = true
                moved = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (tracking && (abs(event.x - downX) > touchSlop ||
                    abs(event.y - downY) > touchSlop)) moved = true
                return tracking
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                moved = true
                cancelPending()
                return tracking
            }
            MotionEvent.ACTION_UP -> {
                val valid = tracking && !moved &&
                    abs(event.x - downX) <= touchSlop && abs(event.y - downY) <= touchSlop
                tracking = false
                if (!valid) {
                    cancelPending()
                    return true
                }
                if (event.eventTime - downTime >= ViewConfiguration.getLongPressTimeout()) {
                    onLongTap?.invoke()
                    return true
                }
                if (seekTap) {
                    requestSeek(downForward)
                } else if (canSeek?.invoke() == true) {
                    queueSingle(event)
                } else performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                // ViewPager intercepted a swipe, or the cover lost its gesture.
                // Drop pending clicks and remove any feedback from the old page.
                reset()
                return true
            }
        }
        return tracking
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTap?.invoke()
        return true
    }

    private fun requestSeek(forward: Boolean): Boolean {
        if (canSeek?.invoke() != true || onSeek?.invoke(forward) != true) return false
        neptuneHaptic()
        val now = SystemClock.uptimeMillis()
        seconds = if (continuing(forward, now)) (seconds + 10).coerceAtMost(9990) else 10
        lastSeekTime = now
        lastForward = forward
        showFeedback()
        return true
    }

    private fun cancelFeedback() {
        removeCallbacks(hideStatic)
        val old = animator
        animator = null
        old?.cancel()
    }

    private fun showFeedback() {
        cancelFeedback()
        feedback = true
        progress = 0f
        if (!motionEnabled()) {
            progress = .42f
            invalidate()
            postDelayed(hideStatic, 500L)
            return
        }
        val animation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = context.motionMs(700L)
            interpolator = LinearInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === animation) {
                        animator = null
                        feedback = false
                        invalidate()
                    }
                }
            })
        }
        animator = animation
        animation.start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!feedback || width <= 0 || height <= 0) return
        val p = progress.coerceIn(0f, 1f)
        val entry = (p / .22f).coerceIn(0f, 1f)
        val exit = ((p - .74f) / .26f).coerceIn(0f, 1f)
        val scale = if (p < .22f) .76f + .24f * fluid.getInterpolation(entry)
            else 1f - .17f * exit * exit
        val opacity = min(1f, entry * 3f) * (1f - exit)
        val direction = if (lastForward) 1f else -1f
        val x = width * (if (lastForward) .75f else .25f)
        val y = height * .5f
        val travel = direction * dp(7f) * (1f - entry + exit)
        val text = if (lastForward) "+$seconds s" else "−$seconds s"
        labelPaint.textSize = min(dp(15f), width * .053f)
        labelPaint.color = Color.argb((255 * opacity).toInt().coerceIn(0, 255), 255, 255, 255)
        labelPaint.style = Paint.Style.FILL
        val textWidth = labelPaint.measureText(text)
        val w = min(width * .46f, max(dp(76f), textWidth + dp(40f)))
        val h = min(height * .24f, dp(43f))
        canvas.save()
        canvas.translate(x + travel, y)
        canvas.scale(scale, scale)
        capsule.set(-w / 2f, -h / 2f, w / 2f, h / 2f)
        paint.style = Paint.Style.FILL
        paint.color = Color.argb((190 * opacity).toInt().coerceIn(0, 255), 16, 16, 22)
        canvas.drawRoundRect(capsule, h / 2f, h / 2f, paint)
        val fm = labelPaint.fontMetrics
        val arrowWidth = dp(15f)
        val groupWidth = textWidth + arrowWidth + dp(5f)
        val groupLeft = -groupWidth / 2f
        val textX = if (lastForward) groupLeft else groupLeft + arrowWidth + dp(5f)
        canvas.drawText(text, textX, -(fm.ascent + fm.descent) / 2f, labelPaint)
        paint.color = labelPaint.color
        paint.strokeWidth = dp(1.7f)
        paint.strokeCap = Paint.Cap.ROUND
        paint.style = Paint.Style.STROKE
        val arrowStart = if (lastForward) groupLeft + textWidth + dp(5f) else groupLeft
        val chevron = dp(3f)
        for (i in 0..1) {
            val center = arrowStart + dp(4f + 6f * i)
            canvas.drawLine(center - direction * chevron, -chevron, center + direction * chevron, 0f, paint)
            canvas.drawLine(center + direction * chevron, 0f, center - direction * chevron, chevron, paint)
        }
        canvas.restore()
    }

    fun reset() {
        cancelPending()
        cancelFeedback()
        tracking = false
        moved = false
        seekTap = false
        lastSeekTime = -1L
        seconds = 0
        if (feedback) {
            feedback = false
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        reset()
        super.onDetachedFromWindow()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (canSeek?.invoke() != true) return
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, context.getString(R.string.neptune_seek_back_ten)))
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, context.getString(R.string.neptune_seek_forward_ten)))
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return requestSeek(false)
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return requestSeek(true)
        return super.performAccessibilityAction(action, arguments)
    }
}
