package dev.brahmkshatriya.echo.utils.ui.scrolling

import android.view.View
import androidx.recyclerview.widget.RecyclerView
import dev.brahmkshatriya.echo.utils.ui.AnimationUtils.applyTranslationAndScaleAnimation
import dev.brahmkshatriya.echo.utils.ui.AnimationUtils.applyTranslationYAnimation
import dev.brahmkshatriya.echo.utils.ui.AnimationUtils.clearScrollEntryAnimation

/**
 * One entry effect per newly attached item, driven by the actual scroll delta.
 * Binding can happen far ahead of scrolling (prefetch), or while stationary
 * after a payload/metadata change. Neither is an entry animation.
 */
internal class ScrollEntryMotion(
    private val owner: RecyclerView.Adapter<*>,
    private val horizontal: Boolean = false
) : RecyclerView.OnScrollListener(), RecyclerView.OnChildAttachStateChangeListener,
    View.OnAttachStateChangeListener {

    private var recycler: RecyclerView? = null
    private val pending = LinkedHashSet<View>()

    fun attach(rv: RecyclerView) {
        if (recycler === rv) return
        recycler?.let(::detach)
        recycler = rv
        rv.addOnScrollListener(this)
        rv.addOnChildAttachStateChangeListener(this)
        rv.addOnAttachStateChangeListener(this)
    }

    fun detach(rv: RecyclerView) {
        if (recycler !== rv) return
        clear(rv)
        rv.removeOnScrollListener(this)
        rv.removeOnChildAttachStateChangeListener(this)
        rv.removeOnAttachStateChangeListener(this)
        recycler = null
    }

    private fun owns(rv: RecyclerView, view: View) =
        rv.getChildViewHolder(view).bindingAdapter === owner

    private fun clear(rv: RecyclerView) {
        pending.clear()
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            if (owns(rv, child)) child.clearScrollEntryAnimation()
        }
    }

    override fun onChildViewAttachedToWindow(view: View) {
        val rv = recycler ?: return
        if (!owns(rv, view)) return
        // A pooled view starts neutral even when the preference is off.
        view.clearScrollEntryAnimation()
        if (rv.scrollState != RecyclerView.SCROLL_STATE_IDLE && rv.isShown)
            pending.add(view)
    }

    override fun onChildViewDetachedFromWindow(view: View) {
        pending.remove(view)
        // The view is leaving this RecyclerView regardless of which concat
        // adapter last owned it; a recycled holder may already have no owner.
        view.clearScrollEntryAnimation()
    }

    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
        val amount = if (horizontal) dx else dy
        if (amount == 0) return
        if (recyclerView.scrollState == RecyclerView.SCROLL_STATE_IDLE || !recyclerView.isShown) {
            pending.clear()
            return
        }
        // RecyclerView dispatches onScrolled after layout/child attachment, so
        // use this frame's direction rather than the previous gesture's delta.
        val entries = pending.toList()
        pending.clear()
        for (view in entries) {
            if (view.parent !== recyclerView || !owns(recyclerView, view)) continue
            if (horizontal) view.applyTranslationAndScaleAnimation(amount)
            else view.applyTranslationYAnimation(amount)
        }
    }

    override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
        if (newState == RecyclerView.SCROLL_STATE_IDLE) pending.clear()
    }

    override fun onViewAttachedToWindow(v: View) = Unit

    override fun onViewDetachedFromWindow(v: View) {
        (v as? RecyclerView)?.let(::clear)
    }
}
