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

    fun View.animateVisibility(visible: Boolean, animate: Boolean = true) {
        val previous = getTag(R.id.neptune_visibility_target) as? Boolean
        if (previous == visible && motionEnabled() && animate) return
        val changing = isVisible != visible || previous != null
        setTag(R.id.neptune_visibility_target, if (changing && motionEnabled() && animate) visible else null)
        clearAnimation()
        alpha = 1f
        if (!changing || !motionEnabled() || !animate) {
            isVisible = visible
            return
        }
        isVisible = true
        val start = if (visible) .94f else 1f
        val end = if (visible) 1f else .94f
        val distance = if (visible) 0.10f else -0.10f
        val motion = AnimationSet(true).apply {
            addAnimation(ScaleAnimation(start, end, start, end,
                Animation.RELATIVE_TO_SELF, .5f, Animation.RELATIVE_TO_SELF, .5f))
            addAnimation(TranslateAnimation(Animation.RELATIVE_TO_SELF, 0f, Animation.RELATIVE_TO_SELF, 0f,
                Animation.RELATIVE_TO_SELF, if (visible) distance else 0f,
                Animation.RELATIVE_TO_SELF, if (visible) 0f else -distance))
            duration = context.motionMs(if (visible) 260 else 200)
            interpolator = FluidCurve()
            setAnimationListener(object : Animation.AnimationListener {
                override fun onAnimationStart(animation: Animation) = Unit
                override fun onAnimationRepeat(animation: Animation) = Unit
                override fun onAnimationEnd(animation: Animation) {
                    if (getTag(R.id.neptune_visibility_target) == visible) {
                        setTag(R.id.neptune_visibility_target, null)
                        isVisible = visible
                    }
                }
            })
        }
        startAnimation(motion)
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

    // Fluid's scroll-entry motion is small and geometric; avoid the former 50%
    // translation, huge zoom and rotation that made artwork flash or get cropped.
    fun View.applyTranslationAndScaleAnimation(amount: Int, delay: Long = 0) {
        if (!animations || !scrollAnimations) return
        val distance = 8f * resources.displayMetrics.density * amount.sign
        val travel = TranslateAnimation(distance, 0f, 0f, 0f).apply {
            duration = context.motionMs(550)
            startOffset = delay
        }
        animatedWithAlpha(delay, travel)
    }

    fun View.applyTranslationYAnimation(amount: Int, delay: Long = 0) {
        if (!animations || !scrollAnimations) return
        val distance = 8f * resources.displayMetrics.density * amount.sign
        val travel = TranslateAnimation(0f, 0f, distance, 0f).apply {
            duration = context.motionMs(550)
            startOffset = delay
        }
        animatedWithAlpha(delay, travel)
    }
}
