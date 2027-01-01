package dev.brahmkshatriya.echo.ui.main

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.abs

/** Horizontal gestures start beside (never inside) Android's back-gesture
 * region. A vertical drag or a child claiming the sequence remains untouched. */
class NeptuneNavigationGestureLayout(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    var canStart: ((Float) -> Boolean)? = null
    var begin: ((Int) -> Boolean)? = null
    var update: ((Float) -> Unit)? = null
    var end: ((Boolean, Float) -> Unit)? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val density = resources.displayMetrics.density
    private var startX = 0f
    private var startY = 0f
    private var direction = 0
    private var pointer = -1
    private var dragging = false
    private var velocity: VelocityTracker? = null

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (dragging && event.actionMasked != MotionEvent.ACTION_DOWN) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (dragging) end?.invoke(false, 0f)
                reset()
                if (canStart?.invoke(event.y) != true) return false
                val insets = ViewCompat.getRootWindowInsets(this)
                    ?.getInsets(WindowInsetsCompat.Type.systemGestures())
                val left = (insets?.left ?: 0) + 2f * density
                val right = width - (insets?.right ?: 0) - 2f * density
                direction = when {
                    event.x in left..(left + 44f * density) -> -1
                    event.x in (right - 44f * density)..right -> 1
                    else -> 0
                }
                if (direction == 0) return false
                pointer = event.getPointerId(0)
                startX = event.x
                startY = event.y
                velocity = VelocityTracker.obtain().also { it.addMovement(event) }
            }
            MotionEvent.ACTION_MOVE -> return tryBegin(event)
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> reset()
        }
        return false
    }

    private fun tryBegin(event: MotionEvent): Boolean {
        if (direction == 0 || pointer == -1) return false
        val index = event.findPointerIndex(pointer)
        if (index < 0) { reset(); return false }
        velocity?.addMovement(event)
        val dx = event.getX(index) - startX
        val dy = event.getY(index) - startY
        if (abs(dy) > slop && abs(dy) >= abs(dx)) {
            reset()
            return false
        }
        if (abs(dx) > slop && abs(dx) > abs(dy) * 1.4f) {
            if (-dx * direction <= 0f || begin?.invoke(direction) != true) {
                reset()
                return false
            }
            dragging = true
            update?.invoke(progress(dx))
            return true
        }
        return false
    }

    // One pixel of finger movement corresponds to one pixel of the reveal seam.
    private fun progress(dx: Float) = (-dx * direction / width.coerceAtLeast(1)).coerceIn(0f, 1f)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dragging) {
            if (pointer == -1) return super.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> tryBegin(event)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL,
                MotionEvent.ACTION_POINTER_DOWN -> reset()
            }
            return true
        }
        val index = event.findPointerIndex(pointer)
        if (index < 0 || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN ||
            event.actionMasked == MotionEvent.ACTION_CANCEL) {
            end?.invoke(false, 0f)
            reset()
            return true
        }
        val dx = event.getX(index) - startX
        velocity?.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> update?.invoke(progress(dx))
            MotionEvent.ACTION_UP -> {
                velocity?.computeCurrentVelocity(1000)
                val speed = -(velocity?.getXVelocity(pointer) ?: 0f) * direction
                val p = progress(dx)
                update?.invoke(p)
                end?.invoke(p >= .32f || (p > .07f && speed > 720f * density),
                    speed / width.coerceAtLeast(1))
                reset()
            }
        }
        return true
    }

    private fun reset() {
        velocity?.recycle()
        velocity = null
        pointer = -1
        direction = 0
        dragging = false
    }

    override fun onDetachedFromWindow() {
        if (dragging) end?.invoke(false, 0f)
        reset()
        super.onDetachedFromWindow()
    }
}
