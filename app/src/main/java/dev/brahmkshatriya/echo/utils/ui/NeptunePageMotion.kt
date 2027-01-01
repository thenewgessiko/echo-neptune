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

    /** Capture absolute activation coordinates before a dialog or player closes. */
    fun captureActivation(anchor: View?): FloatArray? {
        if (anchor == null || !anchor.isAttachedToWindow || !anchor.isShown ||
            anchor.width <= 0 || anchor.height <= 0) return null
        val source = anchor.findViewById<View>(R.id.cover)?.takeIf {
            it.isShown && it.width > 0 && it.height > 0
        } ?: anchor
        // Global visible bounds include transforms and clipping at carousel edges.
        val visible = Rect()
        if (!source.getGlobalVisibleRect(visible) && !anchor.getGlobalVisibleRect(visible))
            return null
        val root = IntArray(2)
        source.rootView.getLocationOnScreen(root)
        return floatArrayOf(visible.exactCenterX() + root[0], visible.exactCenterY() + root[1])
    }

    private fun origin(host: View?, activation: FloatArray?): Origin {
        if (host == null || host.width <= 0 || host.height <= 0 ||
            activation == null || activation.size != 2 || !activation.all { it.isFinite() })
            return Origin.center
        val location = IntArray(2)
        host.getLocationOnScreen(location)
        return Origin(
            ((activation[0] - location[0]) / host.width).coerceIn(0f, 1f),
            ((activation[1] - location[1]) / host.height).coerceIn(0f, 1f)
        )
    }

    fun prepare(old: Fragment?, destination: Fragment, anchor: View?, activation: FloatArray? = null) {
        val coords = origin(old?.view, activation ?: captureActivation(anchor))
        destination.arguments = Bundle(destination.arguments ?: Bundle()).apply {
            putFloatArray(KEY, floatArrayOf(coords.x, coords.y))
        }
        old?.let {
            (it.view as? ViewGroup)?.isTransitionGroup = true
            it.exitTransition = Underlay(false)
            it.reenterTransition = Underlay(true)
        }
        install(destination, coords)
    }

    private fun install(fragment: Fragment, coords: Origin) {
        fragment.enterTransition = PageTransition(true, coords)
        fragment.returnTransition = PageTransition(false, coords)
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
        private val coords: Origin
    ) : Visibility() {
        init { mode = if (entering) MODE_IN else MODE_OUT }
        override fun isSeekingSupported() = true

        private fun animatePage(view: View): Animator? {
            if (!view.motionEnabled()) return null
            // The very same saved origin is used in both directions. The original
            // holder may no longer be attached (or may now represent another item).
            val mask = PageMask(view, coords.x, coords.y)
            val start = if (entering) 0f else 1f
            val end = 1f - start
            // Seeking may set a play time before Animator.onAnimationStart.
            // Prepare the outline now and retain it until the transition ends.
            mask.render(start)
            addListener(object : TransitionListenerAdapter() {
                override fun onTransitionEnd(transition: Transition) {
                    mask.dispose()
                    transition.removeListener(this)
                }
                override fun onTransitionCancel(transition: Transition) {
                    mask.dispose()
                    transition.removeListener(this)
                }
            })
            return ValueAnimator.ofFloat(start, end).apply {
                duration = view.context.motionMs(PAGE_MS)
                interpolator = FluidCurve(.90f)
                addUpdateListener { mask.render(it.animatedValue as Float) }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) { mask.dispose() }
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
        private var claimed = false
        private var disposed = false
        private var fraction = 1f
        private val detach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = dispose()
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
            if (disposed) return
            fraction = progress.coerceIn(0f, 1f)
            if (!claimed) {
                // Retain ownership until the transition ends, even at full
                // size: a predictive gesture can seek back from this frame.
                (target.getTag(R.id.neptune_page_mask) as? PageMask)?.dispose()
                target.setTag(R.id.neptune_page_mask, this)
                target.addOnAttachStateChangeListener(detach)
                claimed = true
            }
            if (fraction >= 1f) { restore(); return }
            if (!active) {
                previous = target.outlineProvider
                previousClip = target.clipToOutline
                previousBounds = target.clipBounds?.let { Rect(it) }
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

        fun dispose() {
            disposed = true
            restore()
            if (claimed) {
                claimed = false
                target.removeOnAttachStateChangeListener(detach)
                if (target.getTag(R.id.neptune_page_mask) === this)
                    target.setTag(R.id.neptune_page_mask, null)
            }
        }

        private fun restore() {
            if (!active) return
            active = false
            if (target.getTag(R.id.neptune_page_mask) !== this) return
            target.outlineProvider = previous
            target.clipToOutline = previousClip
            target.clipBounds = previousBounds
            zeroClip = false
            target.invalidateOutline()
        }
    }

    /** Top-level navigation remains atomic; the new live page reveals from
     * its tab position against the Neptune background, never an old tab. */
    internal fun revealTab(page: View, index: Int, activation: FloatArray? = null): () -> Unit {
        var mask: PageMask? = null
        var cancelled = false
        var spring: FluidSpring? = null
        val pending = page.doOnPreDraw {
            if (cancelled || !page.isShown || !page.motionEnabled()) return@doOnPreDraw
            val coords = if (activation == null) Origin((index.coerceIn(0, 3) + .5f) / 4f, 1f)
                else origin(page, activation)
            val current = PageMask(page, coords.x, coords.y)
            mask = current
            spring = FluidSpring(page, 0f, damping = .90f, onFrame = current::render).also {
                it.snap(0f)
                it.animateTo(1f, current::dispose)
            }
        }
        return {
            cancelled = true
            pending.removeListener()
            spring?.cancel()
            mask?.dispose()
        }
    }
}
