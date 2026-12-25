package dev.brahmkshatriya.echo.utils.ui

import android.animation.ValueAnimator
import dev.brahmkshatriya.echo.ui.player.motionEnabled
import dev.brahmkshatriya.echo.ui.player.motionMs
import android.content.Context
import android.content.Context.MODE_PRIVATE
import android.view.View
import android.view.ViewGroup
import android.view.ViewPropertyAnimator
import android.view.animation.Animation
import android.view.animation.AnimationSet
import android.view.animation.Interpolator
import android.view.animation.RotateAnimation
import android.view.animation.ScaleAnimation
import android.view.animation.TranslateAnimation
import androidx.core.animation.doOnEnd
import androidx.core.view.doOnLayout
import androidx.core.view.doOnPreDraw
import androidx.core.view.forEach
import androidx.core.view.forEachIndexed
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import com.google.android.material.color.MaterialColors
import com.google.android.material.motion.MotionUtils
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.transition.MaterialSharedAxis
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.utils.ContextUtils.SETTINGS_NAME
import kotlin.math.absoluteValue
import kotlin.math.sign

object AnimationUtils {

    private fun startAnimation(
        view: View, animation: ViewPropertyAnimator, durationMultiplier: Float = 1f
    ) = view.run {
        clearAnimation()
        val interpolator = getInterpolator(context)
        val duration = animationDuration * durationMultiplier
        animation.setInterpolator(interpolator).setDuration(duration.toLong()).start()
    }

    private fun getInterpolator(context: Context) = MotionUtils.resolveThemeInterpolator(
        context, com.google.android.material.R.attr.motionEasingStandardInterpolator,
        FastOutSlowInInterpolator()
    )

    fun View.animateMarginTop(hide: Boolean, onEnd: (() -> Unit)? = null) {
        if (!animations) {
            isVisible = hide
            return
        }
        isVisible = true
        val fromMargin = (layoutParams as ViewGroup.MarginLayoutParams).topMargin
        val toMargin = if (hide) 0 else -height
        val fromAlpha = alpha
        val toAlpha = if (hide) 1f else 0f

        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.addUpdateListener { valueAnimator ->
            val fraction = valueAnimator.animatedFraction
            val params = layoutParams as ViewGroup.MarginLayoutParams
            params.topMargin = (fromMargin + (toMargin - fromMargin) * fraction).toInt()
            layoutParams = params
            alpha = fromAlpha + (toAlpha - fromAlpha) * fraction
        }
        animator.duration = animationDuration
        animator.interpolator = getInterpolator(context)
        animator.doOnEnd {
            isVisible = hide
            onEnd?.invoke()
        }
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
        if (animations && animate) {
            var animation = if (isRail) animate().translationX(value)
            else animate().translationY(value)
            animation = if (visible) animation.withStartAction { action(value) }
            else animation.withEndAction { action(value) }
            startAnimation(this, animation)

            val delay = if (!visible) 0L else animationDurationSmall
            menu.forEachIndexed { index, item ->
                val view = findViewById<View>(item.itemId)
                val anim = view.animate().setStartDelay(index * delay)
                if (isRail) anim.translationX(value)
                else anim.translationY(value)
                startAnimation(view, anim, 0.5f)
            }
        } else {
            if (isRail) translationX = value
            else translationY = value

            menu.forEach {
                findViewById<View>(it.itemId).apply {
                    translationX = 0f
                    translationY = 0f
                }
            }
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
            interpolator = getInterpolator(context) as Interpolator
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

        if (view.motionEnabled()) {
            (view as? ViewGroup)?.isTransitionGroup = true
            fun motion(forward: Boolean) = MaterialSharedAxis(axis, forward).apply {
                duration = view.context.motionMs(if (forward) 410L else 320L)
                interpolator = MotionUtils.resolveThemeInterpolator(view.context,
                    com.google.android.material.R.attr.motionEasingEmphasizedInterpolator,
                    FastOutSlowInInterpolator())
                // Geometry is the transition; the default fade-through provider is not needed.
                setSecondaryAnimatorProvider(null)
                if (axis == MaterialSharedAxis.Z) {
                    val edge = if (forward) android.view.Gravity.BOTTOM else android.view.Gravity.TOP
                    addAdditionalAnimatorProvider(
                        com.google.android.material.transition.SlideDistanceProvider(edge).apply {
                            slideDistance = (42 * view.resources.displayMetrics.density).toInt()
                        })
                }
            }
            exitTransition = motion(true)
            reenterTransition = motion(false)
            enterTransition = motion(true)
            returnTransition = motion(false)

            postponeEnterTransition()
            view.doOnPreDraw { startPostponedEnterTransition() }
        }
    }

    fun View.animatedWithAlpha(delay: Long = 0, vararg anim: Animation) {
        if (!animations) return
        val set = AnimationSet(true)
        set.interpolator = getInterpolator(context) as Interpolator
        if (anim.isEmpty()) {
            val scale = ScaleAnimation(.96f, 1f, .96f, 1f,
                Animation.RELATIVE_TO_SELF, .5f, Animation.RELATIVE_TO_SELF, .5f)
            scale.duration = animationDuration
            scale.startOffset = delay
            set.addAnimation(scale)
        } else anim.forEach { set.addAnimation(it) }
        startAnimation(set)
    }

    fun View.applyTranslationAndScaleAnimation(
        amount: Int, delay: Long = 0
    ) {
        if (!animations) return
        if (!scrollAnimations) return
        val multiplier = amount.sign
        val rotateAnimation = RotateAnimation(
            5f * multiplier, 0f,
            width.toFloat() / 2, height.toFloat() / 2
        )
        rotateAnimation.duration = animationDuration
        val translate = TranslateAnimation(
            Animation.RELATIVE_TO_SELF, multiplier * 0.5f,
            Animation.RELATIVE_TO_SELF, 0f,
            Animation.RELATIVE_TO_SELF, 0f,
            Animation.RELATIVE_TO_SELF, 0f,
        )
        translate.duration = animationDuration
        val from = 1f - 0.5f * multiplier.absoluteValue
        val scale = ScaleAnimation(
            from, 1f, from, 1f,
            Animation.RELATIVE_TO_SELF, 0.5f,
            Animation.RELATIVE_TO_SELF, 0.5f
        )
        scale.duration = animationDuration
        animatedWithAlpha(delay, rotateAnimation, translate, scale)
    }

    fun View.applyTranslationYAnimation(amount: Int, delay: Long = 0) {
        if (!animations) return
        if (!scrollAnimations) return
        val multiplier = amount.sign
        val translate = TranslateAnimation(
            Animation.RELATIVE_TO_SELF, 0f,
            Animation.RELATIVE_TO_SELF, 0f,
            Animation.RELATIVE_TO_SELF, multiplier * 1.5f,
            Animation.RELATIVE_TO_SELF, 0f,
        )
        translate.duration = animationDuration
        translate.startOffset = delay
        animatedWithAlpha(delay, translate)
    }
}