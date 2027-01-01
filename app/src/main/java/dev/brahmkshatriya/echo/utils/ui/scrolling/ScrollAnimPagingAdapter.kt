package dev.brahmkshatriya.echo.utils.ui.scrolling

import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView

abstract class ScrollAnimPagingAdapter<T : Any, VH : ScrollAnimViewHolder>(
    diffCallback: DiffUtil.ItemCallback<T>
) : PagingDataAdapter<T, VH>(diffCallback) {

    override fun onBindViewHolder(holder: VH, position: Int) {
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
    fun onEachViewHolder(action: VH.() -> Unit) {
        recyclerView?.let { rv ->
            for (i in 0 until rv.childCount) {
                val holder = rv.getChildViewHolder(rv.getChildAt(i)) as? VH
                if (holder?.bindingAdapter == this) holder.action()
            }
        }
    }
}