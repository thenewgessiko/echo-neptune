package dev.brahmkshatriya.echo.utils.ui.scrolling

import androidx.annotation.CallSuper
import androidx.paging.LoadState
import androidx.paging.LoadStateAdapter
import androidx.recyclerview.widget.RecyclerView

abstract class ScrollAnimLoadStateAdapter<T: ScrollAnimViewHolder> : LoadStateAdapter<T>() {

    @CallSuper
    override fun onBindViewHolder(holder: T, loadState: LoadState) {
        // Entry motion starts on attachment, never on a data rebind.
    }

    private val entryMotion = ScrollEntryMotion(this)
    var recyclerView: RecyclerView? = null
    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        this.recyclerView = recyclerView
        entryMotion.attach(recyclerView)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        entryMotion.detach(recyclerView)
        this.recyclerView = null
    }

    @Suppress("UNCHECKED_CAST")
    fun onEachViewHolder(action: T.() -> Unit) {
        recyclerView?.let { rv ->
            for (i in 0 until rv.childCount) {
                val holder = rv.getChildViewHolder(rv.getChildAt(i)) as? T
                if (holder?.bindingAdapter == this) holder.action()
            }
        }
    }
}