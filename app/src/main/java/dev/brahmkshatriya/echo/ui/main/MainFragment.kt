package dev.brahmkshatriya.echo.ui.main

import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Bundle
import androidx.core.view.doOnPreDraw
import dev.brahmkshatriya.echo.MainActivity
import dev.brahmkshatriya.echo.MainActivity.Companion.isMaterialYouEnabled
import dev.brahmkshatriya.echo.MainActivity.Companion.isAmoled
import dev.brahmkshatriya.echo.MainActivity.Companion.COLOR_KEY
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.commitNow
import androidx.lifecycle.Lifecycle
import dev.brahmkshatriya.echo.ui.extensions.manage.ManageExtensionsFragment
import dev.brahmkshatriya.echo.ui.player.motionEnabled
import dev.brahmkshatriya.echo.ui.player.FluidSpring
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
    private data class Swipe(val from: Int, val to: Int, val direction: Int, val outgoing: Fragment, val incoming: Fragment?, var fraction: Float = 0f)
    private var swipe: Swipe? = null
    private var settle: FluidSpring? = null
    private fun fragmentFor(index: Int) = when (index) {
        1 -> SearchFragment()
        2 -> LibraryFragment()
        3 -> ManageExtensionsFragment()
        else -> HomeFragment()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        shownIndex = -1
        setupTransition(view)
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
    }

    private fun renderTab(index: Int) {
        val root = view ?: return
        val manager = childFragmentManager
        if (manager.isStateSaved) return
        val selected = index.coerceIn(0, 3)
        val tag = tags[selected]
        if (swipe != null && selected != shownIndex) cancelSwipe()
        if (shownIndex == selected && manager.findFragmentByTag(tag)?.isHidden == false) return
        cancelTabMotion?.invoke()
        cancelTabMotion = null
        val previous = shownIndex
        val existing = manager.findFragmentByTag(tag)
        val fragment = existing ?: fragmentFor(selected)
        // Stop any pending animation before hiding a child. No disappearing
        // fragment transition or separate add/show transactions are involved.
        manager.fragments.forEach { child ->
            child.view?.let {
                it.animate().cancel()
                it.clearAnimation()
                it.translationX = 0f
                it.translationY = 0f
                it.alpha = 1f
                it.scaleX = 1f
                it.scaleY = 1f
            }
            child.enterTransition = null
            child.exitTransition = null
            child.reenterTransition = null
            child.returnTransition = null
        }
        shownIndex = selected
        if (selected == 3) viewModel.currentNavBackground.value = null
        manager.commitNow {
            setReorderingAllowed(true)
            if (existing == null) add(R.id.main_fragment_container_view, fragment, tag)
            manager.fragments.filter { it !== fragment }.forEach {
                hide(it)
                setMaxLifecycle(it, Lifecycle.State.STARTED)
            }
            show(fragment)
            setMaxLifecycle(fragment, Lifecycle.State.RESUMED)
            setPrimaryNavigationFragment(fragment)
        }
        if (selected != 0) root.doOnPreDraw { (activity as? MainActivity)?.onHomeReady() }
        val activation = viewModel.consumeNavActivation(selected)
        val page = fragment.view ?: return
        page.visibility = View.VISIBLE
        if (previous != -1 && previous != selected && page.motionEnabled()) {
            cancelTabMotion = NeptunePageMotion.revealTab(page, selected, activation)
        }
    }

    private fun beginSwipe(physicalDirection: Int): Boolean {
        val root = view ?: return false
        val manager = childFragmentManager
        if (!viewModel.floatingNavigationActive || manager.isStateSaved || swipe != null) return false
        val from = shownIndex.takeIf { it in tags.indices } ?: return false
        val outgoing = manager.findFragmentByTag(tags[from]) ?: return false
        val step = if (root.layoutDirection == View.LAYOUT_DIRECTION_RTL) -physicalDirection else physicalDirection
        val to = from + step
        cancelTabMotion?.invoke()
        cancelTabMotion = null
        val incoming = if (to in tags.indices) {
            val existing = manager.findFragmentByTag(tags[to])
            val next = existing ?: fragmentFor(to)
            manager.commitNow {
                setReorderingAllowed(true)
                if (existing == null) add(R.id.main_fragment_container_view, next, tags[to])
                show(next)
                setMaxLifecycle(next, Lifecycle.State.STARTED)
            }
            next.view?.visibility = View.VISIBLE
            next
        } else null
        swipe = Swipe(from, to, physicalDirection, outgoing, incoming)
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
        if (!root.motionEnabled()) {
            incoming?.alpha = 0f
            return
        }
        val w = root.width.toFloat().coerceAtLeast(1f)
        val d = active.direction.toFloat()
        if (incoming == null) {
            outgoing.translationX = -d * w * .075f * p / (1f + p)
            outgoing.scaleX = 1f - .025f * p
            outgoing.scaleY = outgoing.scaleX
            return
        }
        outgoing.translationX = -d * w * .36f * p
        outgoing.scaleX = 1f - .08f * p
        outgoing.scaleY = outgoing.scaleX
        outgoing.alpha = 1f - .65f * p
        incoming.translationZ = 1f
        incoming.translationX = d * w * (1f - p)
        incoming.scaleX = .92f + .08f * p
        incoming.scaleY = incoming.scaleX
        incoming.alpha = .35f + .65f * p
        viewModel.navigationGesture.value = UiViewModel.NavigationGesture(active.from, active.to, p)
    }

    private fun finishSwipe(commit: Boolean) {
        val active = swipe ?: return
        val root = view ?: return
        val accepted = commit && active.incoming != null
        if (accepted) root.neptuneHaptic()
        settle?.cancel()
        settle = FluidSpring(root, active.fraction, damping = .90f, onFrame = ::renderSwipe).also {
            it.animateTo(if (accepted) 1f else 0f) { completeSwipe(accepted) }
        }
    }

    private fun resetSwipeView(view: View?) {
        view ?: return
        view.translationX = 0f
        view.translationZ = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        view.alpha = 1f
    }

    private fun completeSwipe(commit: Boolean) {
        val active = swipe ?: return
        swipe = null
        settle = null
        val manager = childFragmentManager
        val incoming = active.incoming
        val accepted = commit && incoming != null && !manager.isStateSaved
        if (!manager.isStateSaved && incoming != null) {
            manager.commitNow {
                setReorderingAllowed(true)
                if (accepted) {
                    hide(active.outgoing)
                    setMaxLifecycle(active.outgoing, Lifecycle.State.STARTED)
                    show(incoming)
                    setMaxLifecycle(incoming, Lifecycle.State.RESUMED)
                    setPrimaryNavigationFragment(incoming)
                } else {
                    hide(incoming)
                    setMaxLifecycle(incoming, Lifecycle.State.STARTED)
                }
            }
        } else if (manager.isStateSaved) {
            // The next render on resume reconciles the saved fragment state.
            shownIndex = -1
            incoming?.view?.visibility = View.GONE
        }
        resetSwipeView(active.outgoing.view)
        resetSwipeView(incoming?.view)
        if (accepted) {
            shownIndex = active.to
            if (active.to == 3) viewModel.currentNavBackground.value = null
            viewModel.navigation.value = active.to
        }
        viewModel.navigationGesture.value = null
    }

    private fun cancelSwipe() {
        settle?.cancel()
        settle = null
        if (swipe != null) completeSwipe(false)
    }

    override fun onPause() {
        cancelSwipe()
        super.onPause()
    }

    override fun onDestroyView() {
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