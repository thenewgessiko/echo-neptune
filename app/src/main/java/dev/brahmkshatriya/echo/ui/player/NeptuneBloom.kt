package dev.brahmkshatriya.echo.ui.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import dev.brahmkshatriya.echo.utils.ContextUtils.getSettings
import dev.brahmkshatriya.echo.utils.ui.AnimationUtils.ANIMATIONS_KEY
import kotlin.math.*

internal fun View.motionEnabled() = context.getSettings().getBoolean(ANIMATIONS_KEY, true) &&
    (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()) &&
    context.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode != true

internal fun Context.motionMs(base: Long) =
    base * getSettings().getInt("neptune_duration", 10).coerceIn(5, 15) / 10

internal fun View.pressMotion() {
    val state = android.animation.StateListAnimator()
    fun scale(to: Float, time: Long, spring: Boolean) =
        android.animation.ObjectAnimator.ofPropertyValuesHolder(this,
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, to),
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, to)).apply {
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationStart(animation: android.animation.Animator) {
                    val power = context.getSystemService(android.os.PowerManager::class.java)
                    animation.duration = if (motionEnabled() && power?.isPowerSaveMode != true)
                        context.motionMs(time) else 0L
                }
            })
            if (spring) interpolator = FluidCurve()
        }
    state.addState(intArrayOf(android.R.attr.state_pressed), scale(.92f, 90, false))
    state.addState(intArrayOf(), scale(1f, 580, true))
    stateListAnimator = state
}

// Only the surface rotates. The accessible checkbox and its icon stay still.
class NeptuneBloom(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = com.google.android.material.color.MaterialColors.getColor(
            this@NeptuneBloom, androidx.appcompat.R.attr.colorPrimary, 0xffb76bfb.toInt()
        )
    }
    var accent: Int
        get() = paint.color
        set(value) { paint.color = value; invalidate() }
    private val shape = Path()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = com.google.android.material.color.MaterialColors.getColor(
            this@NeptuneBloom, com.google.android.material.R.attr.colorOnPrimary, 0xff27113b.toInt()
        )
        strokeCap = Paint.Cap.ROUND
    }
    private val arcBounds = RectF()
    var loadingInk: Int
        get() = ink.color
        set(value) { ink.color = value; invalidate() }
    private var buffering = false
    private var loadingAmount = 0f
    private var loadingMorph: ValueAnimator? = null
    private var amount = 0f
    private var phase = 0f
    private var active = false
    private var visible = false
    private var morph: ValueAnimator? = null
    private var spin: ValueAnimator? = null
    private val x = FloatArray(180) { cos(2 * PI * it / 180).toFloat() }
    private val y = FloatArray(180) { sin(2 * PI * it / 180).toFloat() }
    private val square = FloatArray(180) {
        (.84 / (x[it].toDouble().pow(6) + y[it].toDouble().pow(6)).pow(1.0 / 6)).toFloat()
    }
    private val wave = FloatArray(180) { cos(20 * PI * it / 180).toFloat() }
    private val shift = FloatArray(180) { sin(20 * PI * it / 180).toFloat() }
    private val lobe3Cos = FloatArray(180) { cos(6 * PI * it / 180).toFloat() }
    private val lobe3Sin = FloatArray(180) { sin(6 * PI * it / 180).toFloat() }
    private val lobe5Cos = FloatArray(180) { cos(10 * PI * it / 180).toFloat() }
    private val lobe5Sin = FloatArray(180) { sin(10 * PI * it / 180).toFloat() }

    fun playing(value: Boolean, animate: Boolean) {
        active = value
        morph?.cancel()
        val target = if (active) 1f else 0f
        if (animate && visible) {
            morph = ValueAnimator.ofFloat(amount, target).apply {
                duration = context.motionMs(520)
                interpolator = FluidCurve()
                addUpdateListener { amount = it.animatedValue as Float; invalidate() }
                start()
            }
        } else { amount = target; invalidate() }
        updateSpin()
    }

    /** One surface continuously morphs into a fluid buffering shape and
     * grows a rotating arc. The icon shares its progress, not an alpha fade. */
    fun loading(value: Boolean, animate: Boolean, onFrame: (Float) -> Unit) {
        if (buffering == value) {
            onFrame(loadingAmount)
            return
        }
        buffering = value
        loadingMorph?.cancel()
        val target = if (value) 1f else 0f
        fun frame(amount: Float) {
            loadingAmount = amount.coerceIn(0f, 1f)
            onFrame(loadingAmount)
            invalidate()
        }
        if (animate && visible && motionEnabled()) {
            loadingMorph = ValueAnimator.ofFloat(loadingAmount, target).apply {
                duration = context.motionMs(if (value) 420L else 480L)
                interpolator = FluidCurve()
                addUpdateListener { frame(it.animatedValue as Float) }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        updateSpin()
                    }
                })
                start()
            }
        } else frame(target)
        updateSpin()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        updateSpin()
    }

    override fun onDetachedFromWindow() {
        visible = false
        updateSpin()
        morph?.end()
        loadingMorph?.end()
        super.onDetachedFromWindow()
    }

    private fun updateSpin() {
        if ((!active && !buffering && loadingAmount <= 0f) || !visible || !motionEnabled()) {
            spin?.cancel()
            spin = null
        } else if (spin == null) {
            spin = ValueAnimator.ofFloat(phase, phase + 1f).apply {
                duration = context.motionMs(1450)
                interpolator = LinearInterpolator()
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener { phase = (it.animatedValue as Float) % 1f; invalidate() }
                start()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val s = sin(phase * 2 * PI).toFloat()
        val c = cos(phase * 2 * PI).toFloat()
        val radius = min(width, height) * .49f
        shape.rewind()
        for (i in x.indices) {
            val flower = .954f + .046f * (wave[i] * c + shift[i] * s)
            val normal = square[i] + (flower - square[i]) * amount.coerceIn(0f, 1f)
            val liquid = .79f + .085f * (lobe3Cos[i] * c + lobe3Sin[i] * s) +
                .025f * (lobe5Sin[i] * c + lobe5Cos[i] * s)
            val r = radius * (normal + (liquid - normal) * loadingAmount)
            val px = width / 2f + x[i] * r
            val py = height / 2f + y[i] * r
            if (i == 0) shape.moveTo(px, py) else shape.lineTo(px, py)
        }
        shape.close()
        canvas.drawPath(shape, paint)
        if (loadingAmount > .001f) {
            val centerX = width / 2f
            val centerY = height / 2f
            val arcRadius = radius * (.26f + .25f * loadingAmount)
            arcBounds.set(centerX - arcRadius, centerY - arcRadius,
                centerX + arcRadius, centerY + arcRadius)
            ink.strokeWidth = radius * .14f * loadingAmount
            val sweep = (150f + 84f * sin(phase * 2 * PI).toFloat()) * loadingAmount
            canvas.drawArc(arcBounds, phase * 360f - 90f, sweep, false, ink)
        }
    }
}

// Use a wrapper so the reveal never fights the button's press animator.
internal fun View.swapLoading(indicator: View, loading: Boolean) {
    if ((indicator.visibility == View.VISIBLE) == loading) return
    animate().cancel()
    if (loading) {
        visibility = View.INVISIBLE
        indicator.visibility = View.VISIBLE
        return
    }
    indicator.visibility = View.INVISIBLE
    val reveal = motionEnabled() && isAttachedToWindow && parent is View && (parent as View).isShown
    scaleX = if (reveal) .56f else 1f
    scaleY = scaleX
    alpha = 1f
    visibility = View.VISIBLE
    if (reveal) animate().scaleX(1f).scaleY(1f)
        .setDuration(context.motionMs(340))
        .setInterpolator(FluidCurve()).start()
}
