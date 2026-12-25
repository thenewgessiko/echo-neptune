package dev.brahmkshatriya.echo.ui.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import dev.brahmkshatriya.echo.R
import kotlin.math.abs
import kotlin.math.sign

class NeptuneMiniPlayer(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    var onSwipe: ((Boolean) -> Boolean)? = null
    var canSwipe: ((Boolean) -> Boolean)? = null
    var onExpand: (() -> Unit)? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var dragging = false
    private var settling = false
    private val content get() = findViewById<View>(R.id.miniContent)

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = ev.x
                startY = ev.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - startX
                val dy = ev.y - startY
                if (!settling && abs(dx) > slop && abs(dx) > abs(dy) * 1.25f) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(event.x - startX) > slop &&
                    abs(event.x - startX) > abs(event.y - startY) * 1.25f && !settling) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging && motionEnabled()) {
                    val dx = event.x - startX
                    content.translationX = dx * .52f / (1f + abs(dx) / width.coerceAtLeast(1))
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (dragging) {
                    val dx = event.x - startX
                    val threshold = maxOf(slop * 3f, width * .16f)
                    val accepted = event.actionMasked == MotionEvent.ACTION_UP && abs(dx) >= threshold
                    if (accepted && canSwipe?.invoke(dx > 0) == true) {
                        if (motionEnabled()) {
                            settling = true
                            val direction = sign(dx)
                            content.animate().translationX(direction * width * .30f)
                                .setDuration(context.motionMs(100))
                                .setInterpolator(android.view.animation.AccelerateInterpolator())
                                .withEndAction {
                                    if (isShown && onSwipe?.invoke(dx > 0) == true) {
                                        content.translationX = -direction * width * .20f
                                    }
                                    settle()
                                }.start()
                        } else {
                            onSwipe?.invoke(dx > 0)
                            settle()
                        }
                    } else settle()
                } else if (event.actionMasked == MotionEvent.ACTION_UP && !settling &&
                    abs(event.x - startX) < slop && abs(event.y - startY) < slop) {
                    performClick()
                }
                dragging = false
                return true
            }
        }
        return true
    }

    private fun settle() {
        content.animate().cancel()
        if (!motionEnabled()) {
            content.translationX = 0f
            settling = false
            return
        }
        settling = true
        content.animate().translationX(0f).setDuration(context.motionMs(390))
            .setInterpolator(OvershootInterpolator(1.15f))
            .withEndAction { settling = false }.start()
    }

    override fun performClick(): Boolean {
        super.performClick()
        onExpand?.invoke()
        return true
    }

    // Swipe alone must not make track navigation unavailable to TalkBack.
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isScrollable = true
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, context.getString(R.string.next)))
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, context.getString(R.string.previous)))
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return onSwipe?.invoke(true) == true
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return onSwipe?.invoke(false) == true
        return super.performAccessibilityAction(action, arguments)
    }

    override fun onDetachedFromWindow() {
        content.animate().cancel()
        content.translationX = 0f
        settling = false
        dragging = false
        super.onDetachedFromWindow()
    }
}

class NeptuneMiniProgress(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var displayed = 0f
    private var animator: ValueAnimator? = null
    var accent = 0xffd0bcff.toInt()
        set(value) { field = value; invalidate() }
    var playing = false
    var positionMs = 0L
        set(value) { field = value; refresh() }
    var durationMs = 0L
        set(value) { field = value; refresh() }
    private fun refresh() {
        val target = if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
        animator?.cancel()
        if (!motionEnabled() || !playing || abs(target - displayed) > .035f ||
            target < displayed || !isShown) {
            displayed = target
            invalidate()
        } else {
            animator = ValueAnimator.ofFloat(displayed, target).apply {
                duration = 450L
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { displayed = it.animatedValue as Float; invalidate() }
                start()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val radius = height / 2f
        paint.color = accent
        paint.alpha = 55
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
        paint.alpha = 255
        val end = width * displayed
        if (end > 0f) {
            val left = if (layoutDirection == LAYOUT_DIRECTION_RTL) width - end else 0f
            canvas.drawRoundRect(left, 0f, left + end, height.toFloat(), radius, radius, paint)
        }
    }
    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }
}
