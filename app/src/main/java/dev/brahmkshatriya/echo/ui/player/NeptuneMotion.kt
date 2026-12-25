package dev.brahmkshatriya.echo.ui.player

import android.content.Context
import android.view.View
import android.view.animation.Interpolator
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import dev.brahmkshatriya.echo.utils.ContextUtils.getSettings
import dev.brahmkshatriya.echo.utils.ui.AnimationUtils.ANIMATIONS_KEY
import kotlin.math.*

// Physics parameters measured from the supplied Fluid APK. Neptune's geometry and
// lifecycle are implemented independently, never by stretching an ImageView matrix.
internal const val FLUID_DAMPING = .82f
internal const val PREDICTIVE_BACK_KEY = "neptune_predictive_back"
internal fun Context.predictiveMotionEnabled() =
    getSettings().getBoolean(PREDICTIVE_BACK_KEY, true) &&
        getSettings().getBoolean(ANIMATIONS_KEY, true)
internal fun Context.fluidStiffness(): Float {
    val durationScale = getSettings().getInt("neptune_duration", 10).coerceIn(5, 15) / 10f
    return 140f / durationScale.pow(2)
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
        addEndListener { _, cancelled, current, _ ->
            val callback = completion
            completion = null
            if (!cancelled) {
                this@FluidSpring.value = spring?.finalPosition ?: current
                onFrame(this@FluidSpring.value)
                callback?.invoke()
            }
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
