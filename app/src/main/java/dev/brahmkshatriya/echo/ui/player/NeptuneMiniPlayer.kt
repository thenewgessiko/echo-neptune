package dev.brahmkshatriya.echo.ui.player

import android.animation.ValueAnimator
import android.content.Context
import android.os.Bundle
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import dev.brahmkshatriya.echo.R
import kotlin.math.abs
import kotlin.math.sign

class NeptuneMiniPlayer(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    var onSwipe: ((Boolean) -> Boolean)? = null
    var canSwipe: ((Boolean) -> Boolean)? = null
    var onExpand: (() -> Unit)? = null
    var onSlide: ((Float) -> Unit)? = null
    private var slideAnimator: ValueAnimator? = null
    private val returnSpring by lazy { FluidSpring(this, 0f, .5f, .74f, ::slide) }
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
                    slide(dx * .52f / (1f + abs(dx) / width.coerceAtLeast(1)))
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
                        neptuneHaptic()
                        if (motionEnabled()) {
                            settling = true
                            val direction = sign(dx)
                            animateSlide(direction * width * .30f, context.motionMs(100),
                                android.view.animation.AccelerateInterpolator()) {
                                if (isShown && onSwipe?.invoke(dx > 0) == true) {
                                    slide(-direction * width * .20f)
                                }
                                settle()
                            }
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

    private fun slide(x: Float) {
        if (content.translationX == x) return
        content.translationX = x
        onSlide?.invoke(x)
    }

    private fun animateSlide(target: Float, time: Long, curve: android.animation.TimeInterpolator,
        onEnd: () -> Unit) {
        slideAnimator?.cancel()
        var cancelled = false
        slideAnimator = ValueAnimator.ofFloat(content.translationX, target).apply {
            duration = time
            interpolator = curve
            addUpdateListener { slide(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!cancelled) { slideAnimator = null; onEnd() }
                }
            })
            start()
        }
    }

    private fun settle() {
        if (!motionEnabled()) { resetSlide(); return }
        settling = true
        returnSpring.snap(content.translationX)
        returnSpring.animateTo(0f) { settling = false }
    }

    fun resetSlide() {
        if (!dragging && !settling && slideAnimator == null && content.translationX == 0f) return
        slideAnimator?.cancel()
        slideAnimator = null
        returnSpring.snap(0f)
        settling = false
        dragging = false
    }

    override fun performClick(): Boolean {
        super.performClick()
        onExpand?.invoke()
        return true
    }

    // Swipe alone must not make track navigation unavailable to TalkBack.
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val forward = canSwipe?.invoke(true) == true
        val backward = canSwipe?.invoke(false) == true
        info.isScrollable = forward || backward
        if (forward) info.addAction(AccessibilityNodeInfo.AccessibilityAction(
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, context.getString(R.string.next)))
        if (backward) info.addAction(AccessibilityNodeInfo.AccessibilityAction(
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, context.getString(R.string.previous)))
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return onSwipe?.invoke(true) == true
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return onSwipe?.invoke(false) == true
        return super.performAccessibilityAction(action, arguments)
    }

    override fun onDetachedFromWindow() {
        resetSlide()
        super.onDetachedFromWindow()
    }
}
