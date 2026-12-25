package dev.brahmkshatriya.echo.utils.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Outline
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.Fragment
import androidx.transition.Transition
import androidx.transition.TransitionListenerAdapter
import androidx.transition.TransitionValues
import androidx.transition.Visibility
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.ui.player.FluidCurve
import dev.brahmkshatriya.echo.ui.player.FluidSpring
import dev.brahmkshatriya.echo.ui.player.motionEnabled
import dev.brahmkshatriya.echo.ui.player.motionMs
import java.lang.ref.WeakReference
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Native-size radial page reveal. The fragment manager owns the actual stack
 * and the outgoing/incoming visibility (including seek/cancel on Android 14+).
 * Only the outline changes: no bitmap capture, image matrix or root scaling.
 */
object NeptunePageMotion {
    private const val KEY = "neptune.page.origin.v10"

    private data class Origin(val x: Float, val y: Float) {
        companion object {
            val center = Origin(.5f, .5f)
        }
    }

    private fun origin(anchor: View?, host: View?): Origin {
        if (anchor == null || host == null || !anchor.isAttachedToWindow ||
            anchor.width <= 0 || anchor.height <= 0 || host.width <= 0 || host.height <= 0
        ) return Origin.center
        val source = anchor.findViewById<View>(R.id.cover)?.takeIf {
            it.isShown && it.width > 0 && it.height > 0
        } ?: anchor
        val a = IntArray(2)
        val b = IntArray(2)
        source.getLocationOnScreen(a)
        host.getLocationOnScreen(b)
        return Origin(
            ((a[0] + source.width / 2f - b[0]) / host.width).coerceIn(0f, 1f),
            ((a[1] + source.height / 2f - b[1]) / host.height).coerceIn(0f, 1f)
        )
    }

    fun prepare(old: Fragment?, destination: Fragment, anchor: View?) {
        val coords = origin(anchor, old?.view)
        destination.arguments = Bundle(destination.arguments ?: Bundle()).apply {
            putFloatArray(KEY, floatArrayOf(coords.x, coords.y))
        }
        old?.let {
            (it.view as? ViewGroup)?.isTransitionGroup = true
            it.exitTransition = Underlay(false)
            it.reenterTransition = Underlay(true)
        }
        val weak = anchor?.let { WeakReference(it) }
        install(destination, coords, weak)
    }

    private fun install(fragment: Fragment, coords: Origin, anchor: WeakReference<View>? = null) {
        fragment.enterTransition = PageTransition(true, coords, null)
        fragment.returnTransition = PageTransition(false, coords, anchor)
        fragment.exitTransition = Underlay(false)
        fragment.reenterTransition = Underlay(true)
        fragment.sharedElementEnterTransition = null
        fragment.sharedElementReturnTransition = null
        fragment.allowEnterTransitionOverlap = true
        fragment.allowReturnTransitionOverlap = true
    }

    /** Called after inflation as well as on restored back stack entries. */
    fun configure(fragment: Fragment, view: View) {
        val saved = fragment.arguments?.getFloatArray(KEY)
        val mainTab = fragment.parentFragment is dev.brahmkshatriya.echo.ui.main.MainFragment
        if (mainTab && saved == null) return
        if (saved == null && fragment.id != R.id.navHostFragment) return
        (view as? ViewGroup)?.isTransitionGroup = true
        if (saved != null && saved.size == 2) {
            if (fragment.enterTransition !is PageTransition) {
                install(fragment, Origin(saved[0].coerceIn(0f, 1f), saved[1].coerceIn(0f, 1f)))
            }
        } else {
            // The root main page is only the underlay; do not animate startup.
            fragment.exitTransition = Underlay(false)
            fragment.reenterTransition = Underlay(true)
        }
    }

    /** Keep the previous live page below the revealing page until the same
     * transition ends. Its geometry and colors do not change. */
    private class Underlay(entering: Boolean) : Visibility() {
        init { mode = if (entering) MODE_IN else MODE_OUT }
        override fun isSeekingSupported() = true
        private fun hold(view: View): Animator? =
            if (!view.motionEnabled()) null else ValueAnimator.ofFloat(0f, 1f).apply {
                duration = view.context.motionMs(PAGE_MS)
            }
        override fun onAppear(sceneRoot: ViewGroup, view: View, startValues: TransitionValues?,
            endValues: TransitionValues?): Animator? = hold(view)
        override fun onDisappear(sceneRoot: ViewGroup, view: View, startValues: TransitionValues?,
            endValues: TransitionValues?): Animator? = hold(view)
    }

    private const val PAGE_MS = 490L
    private class PageTransition(
        private val entering: Boolean,
        private val coords: Origin,
        private val anchor: WeakReference<View>?
    ) : Visibility() {
        init { mode = if (entering) MODE_IN else MODE_OUT }
        override fun isSeekingSupported() = true

        private fun animatePage(view: View): Animator? {
            if (!view.motionEnabled()) return null
            // A recycled/detached destination origin is not a valid target.
            val location = if (!entering && anchor != null &&
                anchor.get()?.isAttachedToWindow != true) Origin.center else coords
            val mask = PageMask(view, location.x, location.y)
            val start = if (entering) 0f else 1f
            val end = 1f - start
            // Seeking may set a play time before Animator.onAnimationStart.
            // Prepare the outline now and retain it until the transition ends.
            mask.render(start)
            addListener(object : TransitionListenerAdapter() {
                override fun onTransitionEnd(transition: Transition) {
                    mask.restore()
                    transition.removeListener(this)
                }
                override fun onTransitionCancel(transition: Transition) {
                    mask.restore()
                    transition.removeListener(this)
                }
            })
            return ValueAnimator.ofFloat(start, end).apply {
                duration = view.context.motionMs(PAGE_MS)
                interpolator = FluidCurve(.90f)
                addUpdateListener { mask.render(it.animatedValue as Float) }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) { mask.restore() }
                })
            }
        }

        override fun onAppear(sceneRoot: ViewGroup, view: View, startValues: TransitionValues?,
            endValues: TransitionValues?): Animator? = animatePage(view)
        override fun onDisappear(sceneRoot: ViewGroup, view: View, startValues: TransitionValues?,
            endValues: TransitionValues?): Animator? = animatePage(view)
    }

    /** A circular outline is supported by clipToOutline on all supported API
     * levels. At full size the original outline is restored, not retained. */
    private class PageMask(private val target: View, private val x: Float, private val y: Float) {
        private var previous: ViewOutlineProvider? = null
        private var previousClip = false
        private var previousBounds: Rect? = null
        private var zeroClip = false
        private var active = false
        private var fraction = 1f
        private val detach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = restore()
        }
        private val outline = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                val cx = (v.width * x).roundToInt()
                val cy = (v.height * y).roundToInt()
                val extent = hypot(max(cx, v.width - cx).toDouble(),
                    max(cy, v.height - cy).toDouble())
                val r = ceil(extent * fraction).toInt().coerceAtLeast(1)
                outline.setOval(cx - r, cy - r, cx + r, cy + r)
            }
        }

        fun render(progress: Float) {
            fraction = progress.coerceIn(0f, 1f)
            if (fraction >= .999f) { restore(); return }
            if (!active) {
                (target.getTag(R.id.neptune_page_mask) as? PageMask)?.restore()
                previous = target.outlineProvider
                previousClip = target.clipToOutline
                previousBounds = target.clipBounds?.let { Rect(it) }
                target.setTag(R.id.neptune_page_mask, this)
                target.addOnAttachStateChangeListener(detach)
                target.outlineProvider = outline
                target.clipToOutline = true
                active = true
            }
            val invisible = fraction <= .001f
            if (invisible != zeroClip) {
                zeroClip = invisible
                target.clipBounds = if (invisible) Rect(0, 0, 0, 0) else previousBounds
            }
            target.invalidateOutline()
        }

        fun restore() {
            if (!active) return
            active = false
            target.removeOnAttachStateChangeListener(detach)
            if (target.getTag(R.id.neptune_page_mask) !== this) return
            target.setTag(R.id.neptune_page_mask, null)
            target.outlineProvider = previous
            target.clipToOutline = previousClip
            target.clipBounds = previousBounds
            zeroClip = false
            target.invalidateOutline()
        }
    }

    /** Top-level navigation remains atomic; the new live page reveals from
     * its tab position against the Neptune background, never an old tab. */
    internal fun revealTab(page: View, index: Int): () -> Unit {
        val mask = PageMask(page, (index.coerceIn(0, 3) + .5f) / 4f, 1f)
        var cancelled = false
        var spring: FluidSpring? = null
        val pending = page.doOnPreDraw {
            if (cancelled || !page.isShown || !page.motionEnabled()) return@doOnPreDraw
            spring = FluidSpring(page, 0f, damping = .90f, onFrame = mask::render).also {
                it.snap(0f)
                it.animateTo(1f, mask::restore)
            }
        }
        return {
            cancelled = true
            pending.removeListener()
            spring?.cancel()
            mask.restore()
        }
    }
}
