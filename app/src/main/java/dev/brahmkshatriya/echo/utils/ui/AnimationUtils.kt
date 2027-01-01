package dev.brahmkshatriya.echo.utils.ui

import android.animation.ValueAnimator
import dev.brahmkshatriya.echo.ui.player.motionEnabled
import dev.brahmkshatriya.echo.ui.player.motionMs
import dev.brahmkshatriya.echo.ui.player.FluidCurve
import android.content.Context
import android.content.Context.MODE_PRIVATE
import android.view.View
import android.view.ViewGroup
import android.view.ViewPropertyAnimator
import android.view.animation.Animation
import android.view.animation.AnimationSet
import android.view.animation.ScaleAnimation
import android.view.animation.TranslateAnimation
import androidx.core.animation.doOnEnd
import androidx.core.view.doOnLayout
import androidx.core.view.forEach
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import com.google.android.material.color.MaterialColors
import com.google.android.material.motion.MotionUtils
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.transition.MaterialSharedAxis
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.utils.ContextUtils.SETTINGS_NAME
import kotlin.math.sign

object AnimationUtils {

    private fun startAnimation(
        view: View, animation: ViewPropertyAnimator, durationMultiplier: Float = 1f
    ) = view.run {
        clearAnimation()
        val interpolator = FluidCurve()
        val duration = animationDuration * durationMultiplier
        animation.setInterpolator(interpolator).setDuration(duration.toLong()).start()
    }

    private fun getInterpolator(context: Context) = MotionUtils.resolveThemeInterpolator(
        context, com.google.android.material.R.attr.motionEasingStandardInterpolator,
        FastOutSlowInInterpolator()
    )

    fun View.animateMarginTop(hide: Boolean, onEnd: (() -> Unit)? = null) {
        val old = getTag(R.id.neptune_margin_motion) as? ValueAnimator
        setTag(R.id.neptune_margin_motion, null)
        old?.cancel()
        alpha = 1f
        val from = (layoutParams as ViewGroup.MarginLayoutParams).topMargin
        val to = if (hide) 0 else -height
        fun applyMargin(value: Int) {
            val params = layoutParams as ViewGroup.MarginLayoutParams
            params.topMargin = value
            layoutParams = params
        }
        if (!animations || from == to) {
            applyMargin(to)
            isVisible = hide
            onEnd?.invoke()
            return
        }
        isVisible = true
        val animator = ValueAnimator.ofInt(from, to).apply {
            duration = animationDuration
            interpolator = FluidCurve(.90f)
            addUpdateListener { applyMargin(it.animatedValue as Int) }
            doOnEnd {
                if (getTag(R.id.neptune_margin_motion) === it) {
                    setTag(R.id.neptune_margin_motion, null)
                    applyMargin(to)
                    isVisible = hide
                    onEnd?.invoke()
                }
            }
        }
        setTag(R.id.neptune_margin_motion, animator)
        animator.start()
    }

    fun NavigationBarView.animateTranslation(
        isRail: Boolean,
        isMainFragment: Boolean,
        isPlayerCollapsed: Boolean,
        animate: Boolean = true,
        action: (Float) -> Unit
    ) = doOnLayout {
        val visible = isMainFragment && isPlayerCollapsed
        val value = if (visible) 0f
        else if (isRail) -width.toFloat() else height.toFloat()
        // A single translation for the bar. Its children must never translate
        // independently or retain a delayed animation after a tab change.
        animate().cancel()
        menu.forEach { item ->
            findViewById<View>(item.itemId)?.run {
                animate().cancel()
                translationX = 0f
                translationY = 0f
            }
        }
        if (animations && animate) {
            if (visible) action(value)
            val motion = if (isRail) animate().translationX(value)
                else animate().translationY(value)
            motion.setStartDelay(0L).setDuration(animationDuration)
                .setInterpolator(FluidCurve(.90f))
                .withEndAction {
                    if (isRail) translationX = value else translationY = value
                    if (!visible) action(value)
                }.start()
        } else {
            if (isRail) translationX = value else translationY = value
            action(value)
        }
    }

    private class VisibilityMotion(val target: Boolean, var progress: Float) {
        var animator: ValueAnimator? = null
    }

    fun View.animateVisibility(visible: Boolean, animate: Boolean = true) {
        val prior = getTag(R.id.neptune_visibility_target) as? VisibilityMotion
        val enabled = motionEnabled() && animate
        if (prior?.target == visible && enabled) return
        val from = prior?.progress ?: if (isVisible) 1f else 0f
        val to = if (visible) 1f else 0f
        // Invalidate the previous owner before cancelling (cancel also calls onEnd).
        setTag(R.id.neptune_visibility_target, null)
        prior?.animator?.cancel()
        clearAnimation()
        alpha = 1f
        fun render(progress: Float) {
            val p = progress.coerceIn(0f, 1f)
            scaleX = .94f + .06f * p
            scaleY = scaleX
            translationY = height * .10f * (1f - p)
        }
        fun finish() {
            isVisible = visible
            scaleX = 1f
            scaleY = 1f
            translationY = 0f
        }
        if (!enabled || from == to) {
            finish()
            return
        }
        isVisible = true
        val state = VisibilityMotion(visible, from)
        setTag(R.id.neptune_visibility_target, state)
        render(from)
        val motion = ValueAnimator.ofFloat(from, to).apply {
            duration = (context.motionMs(if (visible) 260 else 200) *
                kotlin.math.abs(to - from)).toLong().coerceAtLeast(1L)
            interpolator = FluidCurve()
            addUpdateListener {
                if (getTag(R.id.neptune_visibility_target) === state) {
                    state.progress = (it.animatedValue as Float).coerceIn(0f, 1f)
                    render(state.progress)
                }
            }
            doOnEnd {
                if (getTag(R.id.neptune_visibility_target) === state) {
                    setTag(R.id.neptune_visibility_target, null)
                    finish()
                }
            }
        }
        state.animator = motion
        motion.start()
    }

    fun animateTranslation(view: View, old: Int, newHeight: Int) = view.run {
        if (view.animations) {
            clearAnimation()
            view.translationY = newHeight.toFloat() - old
            startAnimation(this, animate().translationY(0f))
        }
    }

    private val View.animationDuration: Long
        get() = context.applicationContext.run {
            motionMs(MotionUtils.resolveThemeDuration(
                this, com.google.android.material.R.attr.motionDurationMedium1, 350
            ).toLong())
        }

    private val View.animationDurationSmall: Long
        get() = context.applicationContext.run {
            motionMs(MotionUtils.resolveThemeDuration(
                this, com.google.android.material.R.attr.motionDurationShort1, 100
            ).toLong())
        }

    const val ANIMATIONS_KEY = "animations"
    const val SCROLL_ANIMATIONS_KEY = "shared_element"

    private val View.animations get() = motionEnabled()

    private val View.scrollAnimations
        get() = context.applicationContext.run {
            getSharedPreferences(SETTINGS_NAME, MODE_PRIVATE)
                .getBoolean(SCROLL_ANIMATIONS_KEY, false)
        }

    fun Fragment.setupTransition(
        view: View, applyBackground: Boolean = true, axis: Int = MaterialSharedAxis.Z
    ) {
        if (applyBackground) {
            val color = MaterialColors.getColor(view, R.attr.echoBackground, 0)
            view.setBackgroundColor(color)
        }

        // A single owner for page geometry and reversible fragment visibility.
        // Top-level tabs are driven by MainFragment, not by fragment overlays.
        NeptunePageMotion.configure(this, view)
    }

    fun View.animatedWithAlpha(delay: Long = 0, vararg anim: Animation) {
        if (!animations) return
        val set = AnimationSet(true)
        set.interpolator = FluidCurve()
        if (anim.isEmpty()) {
            val scale = ScaleAnimation(.96f, 1f, .96f, 1f,
                Animation.RELATIVE_TO_SELF, .5f, Animation.RELATIVE_TO_SELF, .5f)
            scale.duration = animationDuration
            scale.startOffset = delay
            set.addAnimation(scale)
        } else anim.forEach { set.addAnimation(it) }
        startAnimation(set)
    }

    // Only the scroll-entry animation owns this tag. It must not outlive a
    // detached/recycled view, and clearing it must not cancel unrelated motion.
    fun View.clearScrollEntryAnimation() {
        val old = getTag(R.id.neptune_scroll_motion) as? Animation
        setTag(R.id.neptune_scroll_motion, null)
        if (old != null && animation === old) clearAnimation()
    }

    private fun View.animateScrollEntry(amount: Int, horizontal: Boolean, delay: Long) {
        clearScrollEntryAnimation()
        if (amount == 0 || !animations || !scrollAnimations) return
        val distance = 8f * resources.displayMetrics.density * amount.sign
        val travel = TranslateAnimation(
            if (horizontal) distance else 0f, 0f,
            if (horizontal) 0f else distance, 0f
        ).apply {
            duration = context.motionMs(550)
            startOffset = delay
            interpolator = FluidCurve()
            setAnimationListener(object : Animation.AnimationListener {
                override fun onAnimationStart(animation: Animation) = Unit
                override fun onAnimationRepeat(animation: Animation) = Unit
                override fun onAnimationEnd(animation: Animation) {
                    if (getTag(R.id.neptune_scroll_motion) === animation)
                        setTag(R.id.neptune_scroll_motion, null)
                }
            })
        }
        setTag(R.id.neptune_scroll_motion, travel)
        startAnimation(travel)
    }

    fun View.applyTranslationAndScaleAnimation(amount: Int, delay: Long = 0) =
        animateScrollEntry(amount, horizontal = true, delay = delay)

    fun View.applyTranslationYAnimation(amount: Int, delay: Long = 0) =
        animateScrollEntry(amount, horizontal = false, delay = delay)
}
