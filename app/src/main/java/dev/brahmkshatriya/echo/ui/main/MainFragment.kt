package dev.brahmkshatriya.echo.ui.main

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Rect
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import androidx.core.view.doOnPreDraw
import dev.brahmkshatriya.echo.MainActivity
import dev.brahmkshatriya.echo.MainActivity.Companion.isMaterialYouEnabled
import dev.brahmkshatriya.echo.MainActivity.Companion.isAmoled
import dev.brahmkshatriya.echo.MainActivity.Companion.COLOR_KEY
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.commitNow
import androidx.lifecycle.Lifecycle
import dev.brahmkshatriya.echo.ui.extensions.manage.ManageExtensionsFragment
import dev.brahmkshatriya.echo.ui.player.motionEnabled
import dev.brahmkshatriya.echo.ui.player.FluidCurve
import dev.brahmkshatriya.echo.ui.player.motionMs
import dev.brahmkshatriya.echo.ui.player.neptuneHaptic
import androidx.recyclerview.widget.RecyclerView
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.databinding.FragmentMainBinding
import dev.brahmkshatriya.echo.ui.common.UiViewModel
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.BACKGROUND_GRADIENT
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.applyGradient
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.applyInsets
import dev.brahmkshatriya.echo.ui.main.search.SearchFragment
import dev.brahmkshatriya.echo.utils.ContextUtils.getSettings
import dev.brahmkshatriya.echo.utils.ContextUtils.observe
import dev.brahmkshatriya.echo.utils.ui.AnimationUtils.setupTransition
import dev.brahmkshatriya.echo.utils.ui.NeptunePageMotion
import dev.brahmkshatriya.echo.utils.ui.AutoClearedValue.Companion.autoCleared
import dev.brahmkshatriya.echo.utils.ui.FastScrollerHelper
import dev.brahmkshatriya.echo.utils.ui.UiUtils.dpToPx
import dev.brahmkshatriya.echo.utils.ui.UiUtils.isRTL
import dev.brahmkshatriya.echo.utils.ui.UiUtils.isNightMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import kotlin.math.max
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.PI
import kotlin.math.sin

class MainFragment : Fragment() {

    private var binding by autoCleared<FragmentMainBinding>()
    private val viewModel by activityViewModel<UiViewModel>()

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        binding = FragmentMainBinding.inflate(inflater, container, false)
        return binding.root
    }

    private var shownIndex = -1
    private var cancelTabMotion: (() -> Unit)? = null
    private val tags = listOf("home", "search", "library", "extensions")
    private data class Swipe(
        val from: Int,
        val to: Int,
        val direction: Int,
        val outgoing: Fragment,
        val incoming: Fragment?,
        val exitSurface: SwipeSurface,
        val enterSurface: SwipeSurface?,
        var fraction: Float = 0f
    )

    /**
     * The moving page owns its own rounded, opaque-content window. Only the
     * compositor transforms and clips it: no re-layout, bitmap snapshot,
     * crossfade or FragmentManager animation during the gesture.
     */
    private class SwipeSurface(private val page: View) : ViewOutlineProvider() {
        private val oldOutline = page.outlineProvider
        private val oldClipToOutline = page.clipToOutline
        private val oldClipBounds = page.clipBounds
        private val oldPivotWasExplicit = if (Build.VERSION.SDK_INT >= 28) page.isPivotSet else true
        private val oldPivotX = page.pivotX
        private val oldPivotY = page.pivotY
        private val wasUnmeasured = page.width == 0 || page.height == 0
        private val visible = Rect(0, 0, page.width, page.height)
        private var radius = 0f

        init {
            page.outlineProvider = this
            page.clipToOutline = true
        }

        override fun getOutline(view: View, outline: Outline) {
            if (visible.isEmpty) outline.setEmpty()
            else outline.setRoundRect(visible, radius.coerceAtMost(
                minOf(visible.width(), visible.height()) / 2f
            ))
        }

        fun render(direction: Float, x: Float, sx: Float, sy: Float, visibleWidth: Int, corner: Float) {
            val width = page.width
            val height = page.height
            val extent = visibleWidth.coerceIn(0, width)
            val show = extent > 0 && height > 0
            // Mirror all geometry for the opposite physical swipe direction.
            page.pivotX = if (direction > 0f) 0f else width.toFloat()
            page.pivotY = height / 2f
            page.translationX = direction * x
            page.scaleX = sx
            page.scaleY = sy
            val left = if (direction > 0f) 0 else width - extent
            val right = left + extent
            if (visible.left != left || visible.right != right || visible.bottom != height || radius != corner) {
                visible.set(left, 0, right, height)
                radius = corner
                // The rectangular clip enforces exclusivity even on devices
                // where a rounded outline is not hardware-clippable.
                page.clipBounds = visible
                page.invalidateOutline()
            }
            page.visibility = if (show) View.VISIBLE else View.INVISIBLE
        }

        fun restore() {
            page.outlineProvider = oldOutline
            page.clipToOutline = oldClipToOutline
            page.clipBounds = oldClipBounds
            if (Build.VERSION.SDK_INT >= 28 && !oldPivotWasExplicit) {
                page.resetPivot()
            } else {
                page.pivotX = if (wasUnmeasured) page.width / 2f else oldPivotX
                page.pivotY = if (wasUnmeasured) page.height / 2f else oldPivotY
            }
            page.invalidateOutline()
        }
    }
    private var swipe: Swipe? = null
    private var settle: ValueAnimator? = null
    private var warmGeneration = 0
    private fun fragmentFor(index: Int) = when (index) {
        1 -> SearchFragment()
        2 -> LibraryFragment()
        3 -> ManageExtensionsFragment()
        else -> HomeFragment()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        shownIndex = -1
        setupTransition(view)
        binding.root.clipChildren = true
        view.findViewById<ViewGroup>(R.id.main_fragment_container_view).clipChildren = true
        binding.root.canStart = { y ->
            val insets = viewModel.getCombined()
            viewModel.floatingNavigationActive && swipe == null && shownIndex >= 0 &&
                isResumed && !childFragmentManager.isStateSaved && viewModel.playerSheetOffset.value <= .01f &&
                y >= insets.top && y <= view.height - insets.bottom
        }
        binding.root.begin = ::beginSwipe
        binding.root.update = ::renderSwipe
        binding.root.end = ::finishSwipe
        val background = viewModel.mainBgDrawable.combine(viewModel.currentNavBackground) { a, b -> b ?: a }
            .combine(viewModel.navigation) { drawable, index ->
                val context = view.context
                // Keep Neptune's original dark-purple base below the blur, never above it.
                val base = if (index == 0 && context.isNightMode() && !context.isMaterialYouEnabled() &&
                    !context.isAmoled() && !context.getSettings().contains(COLOR_KEY)
                ) 0xff160919.toInt() else null
                drawable to base
            }.distinctUntilChanged()
        observe(background) { (drawable, base) -> applyGradient(view, drawable, base) }
        observe(viewModel.navigation) { renderTab(it) }
        observe(viewModel.playerSheetOffset) { if (it > .01f) cancelSwipe() }
    }

    override fun onResume() {
        super.onResume()
        // A selection made while state was saved is applied on resume.
        renderTab(viewModel.navigation.value)
        scheduleWarm(shownIndex)
    }

    private fun clearPageMotion(fragment: Fragment) {
        fragment.enterTransition = null
        fragment.exitTransition = null
        fragment.reenterTransition = null
        fragment.returnTransition = null
        fragment.view?.let {
            it.animate().cancel()
            it.clearAnimation()
            resetSwipeView(it)
        }
    }

    private fun renderTab(index: Int) {
        val root = view ?: return
        val manager = childFragmentManager
        if (manager.isStateSaved) return
        val selected = index.coerceIn(0, 3)
        val tag = tags[selected]
        if (swipe != null) {
            if (selected == shownIndex) return
            cancelSwipe()
        }
        if (shownIndex == selected && manager.findFragmentByTag(tag)?.isHidden == false) return
        warmGeneration++
        cancelTabMotion?.invoke()
        cancelTabMotion = null
        val previous = shownIndex
        val existing = manager.findFragmentByTag(tag)
        val fragment = existing ?: fragmentFor(selected)
        val floating = viewModel.floatingNavigationActive
        manager.fragments.forEach { child ->
            if (child !== fragment && floating) child.view?.visibility = View.INVISIBLE
            clearPageMotion(child)
        }
        shownIndex = selected
        if (selected == 3) viewModel.currentNavBackground.value = null
        manager.commitNow {
            setReorderingAllowed(true)
            if (existing == null) add(R.id.main_fragment_container_view, fragment, tag)
            manager.fragments.filter { it !== fragment }.forEach {
                // Floating pages remain attached and measured while invisible.
                // Classic pages keep their original FragmentManager hide/show.
                if (floating) show(it) else hide(it)
                setMaxLifecycle(it, Lifecycle.State.STARTED)
            }
            show(fragment)
            setMaxLifecycle(fragment, Lifecycle.State.RESUMED)
            setPrimaryNavigationFragment(fragment)
        }
        if (floating) manager.fragments.forEach {
            it.view?.visibility = if (it === fragment) View.VISIBLE else View.INVISIBLE
        }
        if (selected != 0) root.doOnPreDraw { (activity as? MainActivity)?.onHomeReady() }
        val activation = viewModel.consumeNavActivation(selected)
        val page = fragment.view ?: return
        page.visibility = View.VISIBLE
        if (previous != -1 && previous != selected && page.motionEnabled()) {
            cancelTabMotion = NeptunePageMotion.revealTab(page, selected, activation)
        }
        scheduleWarm(selected)
    }

    /** Inflate and measure adjacent destinations before a finger needs them.
     * Only the active page is RESUMED; invisible roots do not receive touches. */
    private fun prepareTab(index: Int): Fragment? {
        if (index !in tags.indices || index == shownIndex) return null
        val manager = childFragmentManager
        if (manager.isStateSaved) return null
        val existing = manager.findFragmentByTag(tags[index])
        val next = existing ?: fragmentFor(index)
        if (existing == null || next.isHidden) {
            clearPageMotion(next)
            manager.commitNow {
                setReorderingAllowed(true)
                if (existing == null) add(R.id.main_fragment_container_view, next, tags[index])
                show(next)
                setMaxLifecycle(next, Lifecycle.State.STARTED)
            }
        }
        next.view?.let {
            it.visibility = View.INVISIBLE
            resetSwipeView(it)
        }
        return next
    }

    private fun scheduleWarm(index: Int) {
        val root = view ?: return
        val generation = ++warmGeneration
        if (!viewModel.floatingNavigationActive || index !in tags.indices) return
        val adjacent = listOf(index + 1, index - 1).filter { it in tags.indices }
        fun warm(position: Int) {
            if (position >= adjacent.size) return
            root.postDelayed({
                if (generation == warmGeneration && view === root && isResumed &&
                    swipe == null && shownIndex == index && !childFragmentManager.isStateSaved &&
                    viewModel.floatingNavigationActive) {
                    prepareTab(adjacent[position])
                    warm(position + 1)
                }
            }, if (position == 0) 150L else 180L)
        }
        warm(0)
    }

    private fun beginSwipe(physicalDirection: Int): Boolean {
        val root = view ?: return false
        val manager = childFragmentManager
        if (!viewModel.floatingNavigationActive || manager.isStateSaved || swipe != null) return false
        val from = shownIndex.takeIf { it in tags.indices } ?: return false
        val outgoing = manager.findFragmentByTag(tags[from]) ?: return false
        val outgoingView = outgoing.view ?: return false
        warmGeneration++
        val step = if (root.layoutDirection == View.LAYOUT_DIRECTION_RTL) -physicalDirection else physicalDirection
        val to = from + step
        cancelTabMotion?.invoke()
        cancelTabMotion = null
        clearPageMotion(outgoing)
        val incoming = if (to in tags.indices) prepareTab(to) ?: return false else null
        incoming?.let(::clearPageMotion)
        val incomingView = incoming?.view
        if (incoming != null && incomingView == null) return false
        val active = Swipe(from, to, physicalDirection, outgoing, incoming,
            SwipeSurface(outgoingView), incomingView?.let(::SwipeSurface))
        swipe = active
        // A warm page is measured but not drawn until its private window opens.
        incomingView?.let {
            it.visibility = View.INVISIBLE
            if (it.width == 0 || it.height == 0) root.doOnPreDraw {
                if (swipe === active) renderSwipe(active.fraction)
            }
        }
        renderSwipe(0f)
        return true
    }

    private fun renderSwipe(value: Float) {
        val active = swipe ?: return
        val root = view ?: return
        val p = value.coerceIn(0f, 1f)
        active.fraction = p
        val outgoing = active.outgoing.view ?: return
        val incoming = active.incoming?.view
        val w = root.width.coerceAtLeast(1).toFloat()
        val d = active.direction.toFloat()
        if (!root.motionEnabled()) {
            incoming?.visibility = View.INVISIBLE
            return
        }
        val dp = root.resources.displayMetrics.density
        if (incoming == null) {
            // Compress the final page against the boundary, then spring back.
            val pressure = p / (1f + p)
            active.exitSurface.render(d, -w * .065f * pressure,
                1f - .035f * pressure, 1f - .025f * pressure,
                outgoing.width, 22f * dp * pressure)
            return
        }
        // Keep the source still until the destination has a measured surface.
        if (incoming.width == 0 || incoming.height == 0 || outgoing.width == 0) return
        val wave = if (p <= 0f || p >= 1f) 0f else sin(PI * p).toFloat()
        val split = w * (1f - p)
        val gap = minOf(8f * dp * wave, 2f * minOf(split, w - split))
        val outScale = 1f - .075f * wave
        // The source recedes with parallax instead of sliding rigidly alongside
        // the destination. Its moving mask meets (but never crosses) the seam.
        val travel = w * (.50f * p + .50f * p * p * p)
        val exitExtent = floor((split - gap / 2f + travel) / outScale).toInt()
            .coerceIn(0, outgoing.width)
        active.exitSurface.render(d, -travel, outScale,
            1f - .055f * wave, if (p >= 1f) 0 else exitExtent, 26f * dp * wave)
        // The next page unfolds from the finger-driven seam, remaining
        // completely opaque and independently rounded throughout the exchange.
        active.enterSurface?.render(d, split + gap / 2f,
            .94f + .06f * p, .94f + .06f * p - .025f * wave,
            if (p <= 0f) 0 else incoming.width, 28f * dp * (1f - p))
        viewModel.navigationGesture.value = UiViewModel.NavigationGesture(active.from, active.to, p)
    }

    private fun finishSwipe(commit: Boolean, releaseSpeed: Float) {
        val active = swipe ?: return
        val root = view ?: return
        val accepted = commit && active.incoming != null
        if (accepted) root.neptuneHaptic()
        stopSettle()
        val target = if (accepted) 1f else 0f
        val distance = abs(active.fraction - target)
        if (!root.motionEnabled() || !root.isAttachedToWindow || distance < .001f) {
            completeSwipe(accepted)
            return
        }
        // A bounded damped-spring response honors animation speed and fling
        // direction without an indefinitely settling gesture or ghost frame.
        val toward = if (accepted) releaseSpeed else -releaseSpeed
        val velocityFactor = (1f - .10f * toward.coerceIn(0f, 3f)).coerceAtLeast(.70f)
        val animator = ValueAnimator.ofFloat(active.fraction, target).apply {
            duration = (root.context.motionMs(380L) * (.58f + .42f * distance) * velocityFactor)
                .toLong().coerceAtLeast(1L)
            interpolator = FluidCurve(.84f)
            addUpdateListener { if (swipe === active) renderSwipe(it.animatedValue as Float) }
        }
        settle = animator
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (settle === animator && swipe === active) {
                    settle = null
                    completeSwipe(accepted)
                }
            }
        })
        animator.start()
    }

    private fun stopSettle() {
        val old = settle
        settle = null
        old?.cancel()
    }

    private fun resetSwipeView(view: View?) {
        view ?: return
        view.translationX = 0f
        view.translationY = 0f
        view.translationZ = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        view.alpha = 1f
    }

    private fun completeSwipe(commit: Boolean, warm: Boolean = true) {
        val active = swipe ?: return
        swipe = null
        settle = null
        val manager = childFragmentManager
        val incoming = active.incoming
        val accepted = commit && incoming != null && !manager.isStateSaved
        val shown = if (accepted) incoming else active.outgoing
        // Remove the other page from drawing FIRST, then reset transforms.
        // No frame can show two identities at x=0, including cancellation.
        manager.fragments.filter { it !== shown }.forEach {
            it.view?.visibility = View.INVISIBLE
            resetSwipeView(it.view)
        }
        active.exitSurface.restore()
        active.enterSurface?.restore()
        shown?.view?.let {
            resetSwipeView(it)
            it.visibility = View.VISIBLE
        }
        if (accepted && incoming != null) {
            manager.commitNow {
                setReorderingAllowed(true)
                setMaxLifecycle(active.outgoing, Lifecycle.State.STARTED)
                setMaxLifecycle(incoming, Lifecycle.State.RESUMED)
                setPrimaryNavigationFragment(incoming)
            }
            shownIndex = active.to
            if (active.to == 3) viewModel.currentNavBackground.value = null
            viewModel.navigation.value = active.to
        } else if (manager.isStateSaved) {
            shownIndex = -1
        }
        viewModel.navigationGesture.value = null
        if (warm) scheduleWarm(shownIndex)
    }

    private fun cancelSwipe() {
        stopSettle()
        if (swipe != null) completeSwipe(false, warm = false)
    }

    override fun onPause() {
        warmGeneration++
        cancelSwipe()
        super.onPause()
    }

    override fun onDestroyView() {
        warmGeneration++
        cancelSwipe()
        cancelTabMotion?.invoke()
        cancelTabMotion = null
        super.onDestroyView()
    }

    companion object {
        fun Fragment.applyPlayerBg(
            view: View,
            imageFlow: UiViewModel.() -> Flow<Drawable?>
        ): UiViewModel {
            val uiViewModel by activityViewModel<UiViewModel>()
            val combined = uiViewModel.imageFlow()
            observe(combined) { applyGradient(view, it) }
            return uiViewModel
        }

        fun Fragment.applyInsets(
            recyclerView: RecyclerView,
            outline: View,
            bottom: Int = 0,
            block: UiViewModel.(UiViewModel.Insets) -> Unit = {}
        ) {
            recyclerView.run {
                val height = 48.dpToPx(context)
                val settings = context.getSettings()
                val isGradient = settings.getBoolean(BACKGROUND_GRADIENT, true)
                val extra = if (isGradient) 0.5f else 0f
                setOnScrollChangeListener { _, _, _, _, _ ->
                    val offset =
                        computeVerticalScrollOffset().coerceAtMost(height) / height.toFloat()
                    outline.alpha = max(0f, offset - extra)
                }
            }
            val scroller = FastScrollerHelper.applyTo(recyclerView)
            applyInsets {
                recyclerView.applyInsets(it, 20, 20, bottom + 4)
                outline.updatePadding(top = it.top)
                scroller?.setPadding(recyclerView.run {
                    val pad = 8.dpToPx(context)
                    val isRtl = context.isRTL()
                    val left = if (!isRtl) it.start else it.end
                    val right = if (!isRtl) it.end else it.start
                    Rect(left + pad, it.top + pad, right + pad, it.bottom + bottom + pad)
                })
                block(it)
            }
        }
    }
}