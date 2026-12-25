package dev.brahmkshatriya.echo.ui.player

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.Interpolator
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.transition.TransitionValues
import androidx.transition.Visibility
import dev.brahmkshatriya.echo.utils.ContextUtils.getSettings
import kotlin.math.*

// Physics parameters measured from the supplied Fluid APK. Neptune's geometry and
// lifecycle are implemented independently, never by stretching an ImageView matrix.
internal const val FLUID_DAMPING = .82f
internal fun Context.fluidStiffness(): Float {
    val durationScale = getSettings().getInt("neptune_duration", 10).coerceIn(5, 15) / 10f
    return 140f / (1.65f * durationScale).pow(2)
}

/** A spring response for Android APIs that require an Animator/Interpolator. */
internal class FluidCurve(private val damping: Float = FLUID_DAMPING) : Interpolator {
    private val w = sqrt(1.0 - damping.toDouble() * damping)
    private fun response(time: Double): Double {
        val phase = w * time
        return 1.0 - exp(-damping * time) * (cos(phase) + damping / w * sin(phase))
    }
    private val end = response(8.0)
    override fun getInterpolation(input: Float): Float = when {
        input <= 0f -> 0f
        input >= 1f -> 1f
        else -> (response(input * 8.0) / end).toFloat()
    }
}

/** Retargetable spring: no overlapping tweens or delayed reset when gestures reverse. */
internal class FluidSpring(
    private val host: View,
    initial: Float,
    private val minChange: Float = .001f,
    private val damping: Float = FLUID_DAMPING,
    private val onFrame: (Float) -> Unit
) {
    var value = initial
        private set
    private var completion: (() -> Unit)? = null
    private val animation = SpringAnimation(FloatValueHolder(initial)).apply {
        spring = SpringForce(initial).setDampingRatio(damping).setStiffness(host.context.fluidStiffness())
        setMinimumVisibleChange(minChange)
        addUpdateListener { _, current, _ -> this@FluidSpring.value = current; onFrame(current) }
        addEndListener { _, cancelled, _, _ ->
            val callback = completion
            completion = null
            if (!cancelled) callback?.invoke()
        }
    }
    fun animateTo(target: Float, after: (() -> Unit)? = null) {
        if (!host.motionEnabled() || !host.isAttachedToWindow) {
            snap(target)
            after?.invoke()
            return
        }
        completion = after
        animation.spring?.stiffness = host.context.fluidStiffness()
        if (!animation.isRunning) animation.setStartValue(value).setStartVelocity(0f)
        animation.animateToFinalPosition(target)
    }
    fun snap(target: Float) {
        cancel()
        value = target
        onFrame(target)
    }
    fun cancel() {
        completion = null
        if (animation.isRunning) animation.cancel()
    }
}

/** An animated rounded rectangle of the whole surface. The page maintains its
 * aspect ratio, so asynchronously loaded covers are never individually morphed. */
internal class SurfaceMorph(private val view: View, source: Rect) {
    private val base = RectF()
    private val from = RectF(source)
    private val originalOutline = view.outlineProvider
    private val originalClip = view.clipToOutline
    private val originalPivotX = view.pivotX
    private val originalPivotY = view.pivotY
    private val originalTx = view.translationX
    private val originalTy = view.translationY
    private val originalSx = view.scaleX
    private val originalSy = view.scaleY
    private val local = RectF()
    private var corner = 0f
    private val provider = object : ViewOutlineProvider() {
        override fun getOutline(v: View, outline: Outline) {
            val l = local.left.roundToInt().coerceIn(0, v.width.coerceAtLeast(0))
            val t = local.top.roundToInt().coerceIn(0, v.height.coerceAtLeast(0))
            val r = local.right.roundToInt().coerceIn(l, v.width.coerceAtLeast(l))
            val b = local.bottom.roundToInt().coerceIn(t, v.height.coerceAtLeast(t))
            if (r <= l || b <= t) outline.setEmpty()
            else outline.setRoundRect(l, t, r, b, corner.coerceIn(0f, min(r-l, b-t)/2f))
        }
    }
    val valid: Boolean
        get() = base.width() > 0f && base.height() > 0f && from.width() > 0f && from.height() > 0f
    init {
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        base.set(loc[0].toFloat(), loc[1].toFloat(), loc[0] + view.width.toFloat(), loc[1] + view.height.toFloat())
        if (valid) {
            view.pivotX = view.width / 2f
            view.pivotY = view.height / 2f
            view.outlineProvider = provider
            view.clipToOutline = true
        }
    }
    fun setProgress(value: Float) {
        if (!valid) return
        val p = value.coerceIn(0f, 1f)
        fun lerp(a: Float, b: Float) = a + (b - a) * p
        val width = lerp(from.width(), base.width()).coerceAtLeast(1f)
        val height = lerp(from.height(), base.height()).coerceAtLeast(1f)
        val scale = max(width/base.width(), height/base.height()).coerceIn(.025f, 1f)
        val w = (width/scale).coerceAtMost(view.width.toFloat())
        val h = (height/scale).coerceAtMost(view.height.toFloat())
        local.set((view.width-w)/2f, (view.height-h)/2f, (view.width+w)/2f, (view.height+h)/2f)
        val startRadius = min(from.width(), from.height()) * .25f
        corner = lerp(startRadius, 0f) / scale
        view.scaleX = originalSx * scale
        view.scaleY = originalSy * scale
        view.translationX = originalTx + lerp(from.centerX(), base.centerX()) - base.centerX()
        view.translationY = originalTy + lerp(from.centerY(), base.centerY()) - base.centerY()
        view.invalidateOutline()
        view.invalidate()
    }
    fun restore() {
        if (!valid) return
        view.scaleX = originalSx
        view.scaleY = originalSy
        view.translationX = originalTx
        view.translationY = originalTy
        view.pivotX = originalPivotX
        view.pivotY = originalPivotY
        view.outlineProvider = originalOutline
        view.clipToOutline = originalClip
        view.invalidateOutline()
    }
}

/** Whole-page (not shared-image) transform, with a safe geometric fallback. */
internal class NeptunePageTransition(
    private val appearing: Boolean,
    private val source: () -> Rect?
) : Visibility() {
    init { mode = if (appearing) MODE_IN else MODE_OUT }
    override fun onAppear(sceneRoot: ViewGroup, view: View, startValues: TransitionValues?, endValues: TransitionValues?): Animator? =
        if (appearing) morph(view, true) else null
    override fun onDisappear(sceneRoot: ViewGroup, view: View, startValues: TransitionValues?, endValues: TransitionValues?): Animator? =
        if (!appearing) morph(view, false) else null
    private fun morph(view: View, opening: Boolean): Animator? {
        if (!view.motionEnabled() || view.width <= 0 || view.height <= 0) return null
        val pos = IntArray(2)
        view.getLocationOnScreen(pos)
        val bounds = Rect(pos[0], pos[1], pos[0]+view.width, pos[1]+view.height)
        val origin = source()?.takeIf { !it.isEmpty && Rect.intersects(bounds, it) } ?: Rect(bounds).apply {
            inset((width()*.06f).toInt(), (height()*.06f).toInt())
            offset(0, (view.resources.displayMetrics.density*12).toInt())
        }
        val surface = SurfaceMorph(view, origin)
        if (!surface.valid) return null
        val from = if (opening) 0f else 1f
        val to = if (opening) 1f else 0f
        surface.setProgress(from)
        return ValueAnimator.ofFloat(from, to).apply {
            duration = view.context.motionMs(620)
            interpolator = FluidCurve()
            addUpdateListener { surface.setProgress(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { surface.restore() }
                override fun onAnimationCancel(animation: Animator) { surface.restore() }
            })
        }
    }
}

internal object PageOrigins {
    private const val ORIGIN = "neptune_page_origin"
    private val sources = java.util.WeakHashMap<androidx.fragment.app.Fragment, java.lang.ref.WeakReference<View>>()
    private fun rect(view: View): Rect? {
        if (!view.isAttachedToWindow || view.width <= 0 || view.height <= 0) return null
        val p = IntArray(2)
        view.getLocationOnScreen(p)
        return Rect(p[0], p[1], p[0]+view.width, p[1]+view.height)
    }
    fun capture(fragment: androidx.fragment.app.Fragment, source: View?) {
        if (source == null || !source.motionEnabled()) return
        val origin = rect(source) ?: return
        sources[fragment] = java.lang.ref.WeakReference(source)
        fragment.arguments = android.os.Bundle(fragment.arguments ?: android.os.Bundle()).apply {
            putIntArray(ORIGIN, intArrayOf(origin.left, origin.top, origin.right, origin.bottom))
        }
    }
    fun resolve(fragment: androidx.fragment.app.Fragment): Rect? {
        val stored = fragment.arguments?.getIntArray(ORIGIN)?.takeIf { it.size == 4 }
            ?.let { Rect(it[0], it[1], it[2], it[3]) }
        // If a list has been rebound, use its last verified origin rather than morphing
        // to an unrelated recycled cell. A new visible source can confirm the same bounds.
        val live = sources[fragment]?.get()?.let { rect(it) }
        return if (stored != null && live != null && live == stored) live else stored
    }
}
