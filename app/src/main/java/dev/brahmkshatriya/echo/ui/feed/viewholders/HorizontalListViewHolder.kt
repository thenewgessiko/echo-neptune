package dev.brahmkshatriya.echo.ui.feed.viewholders

import android.view.LayoutInflater
import dev.brahmkshatriya.echo.utils.ContextUtils.getSettings
import android.view.ViewGroup
import androidx.core.view.updatePaddingRelative
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.databinding.ItemShelfListsBinding
import dev.brahmkshatriya.echo.playback.PlayerState
import dev.brahmkshatriya.echo.ui.feed.FeedClickListener
import dev.brahmkshatriya.echo.ui.feed.FeedType
import dev.brahmkshatriya.echo.ui.feed.viewholders.shelf.ShelfType
import dev.brahmkshatriya.echo.ui.feed.viewholders.shelf.ShelfViewHolder
import dev.brahmkshatriya.echo.utils.ui.scrolling.ScrollEntryMotion
import dev.brahmkshatriya.echo.utils.ui.UiUtils.dpToPx

class HorizontalListViewHolder(
    parent: ViewGroup,
    listener: FeedClickListener,
    pool: RecyclerView.RecycledViewPool,
    private val binding: ItemShelfListsBinding = ItemShelfListsBinding.inflate(
        LayoutInflater.from(parent.context), parent, false
    )
) : FeedViewHolder<FeedType.HorizontalList>(binding.root) {
    val adapter = Adapter(listener)
    val layoutManager = LinearLayoutManager(parent.context, RecyclerView.HORIZONTAL, false)

    init {
        binding.root.setRecycledViewPool(pool)
        binding.root.layoutManager = layoutManager
        binding.root.adapter = adapter
        binding.root.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = compressEdges()
        })
        binding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> compressEdges() }
    }

    override fun bind(feed: FeedType.HorizontalList) = bind(feed) {}

    fun bind(feed: FeedType.HorizontalList, onCommitted: () -> Unit) {
        val endPadding = if (feed.shelf is Shelf.Lists.Tracks) 8 else 20
        binding.root.updatePaddingRelative(end = endPadding.dpToPx(binding.root.context))
        adapter.flatCovers = feed.feedId == "home" || feed.feedId == "library"
        val items = if (feed.feedId == "home" && feed.shelf is Shelf.Lists.Tracks) {
            feed.shelf.list.map { ShelfType.Media(feed.extensionId, feed.context, feed.tabId, it) }
        } else feed.shelf.toShelfType(feed.extensionId, feed.context, feed.tabId)
        adapter.submitList(items) {
            onCommitted()
            binding.root.post { compressEdges() }
        }
    }

    private fun compressEdges() {
        val rv = binding.root
        val enabled = rv.context.getSettings().getBoolean("neptune_carousel_compress", false)
        val start = rv.paddingLeft
        val end = rv.width - rv.paddingRight
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            val clipped = (maxOf(start - child.left, 0) + maxOf(child.right - end, 0))
            val fraction = (clipped.toFloat() / child.width.coerceAtLeast(1)).coerceIn(0f, 1f)
            // Preserve the original linear 16% compression. Only horizontal
            // media cards are affected, with the opposite edge as the pivot.
            val scale = if (enabled && end > start &&
                rv.getChildViewHolder(child) is ShelfViewHolder.Media) 1f - .16f * fraction else 1f
            child.pivotX = child.width * when {
                scale == 1f -> .5f
                child.left < start -> 1f
                else -> 0f
            }
            child.pivotY = child.height / 2f
            if (child.scaleX != scale) child.scaleX = scale
        }
    }

    override fun onCurrentChanged(current: PlayerState.Current?) {
        adapter.onCurrentChanged(current)
    }

    fun Shelf.Lists<*>.toShelfType(
        extensionId: String, context: EchoMediaItem?, tabId: String?
    ) = when (this) {
        is Shelf.Lists.Items -> list.map { ShelfType.Media(extensionId, context, tabId, it) }
        is Shelf.Lists.Categories -> list.map {
            ShelfType.Category(extensionId, context, tabId, it)
        }

        is Shelf.Lists.Tracks -> list.chunked(3).mapIndexed { index, it ->
            ShelfType.ThreeTracks(
                extensionId, context, tabId, index,
                Triple(
                    it[0],
                    it.getOrNull(1),
                    it.getOrNull(2)
                )
            )
        }
    }

    object DiffCallback : DiffUtil.ItemCallback<ShelfType>() {
        override fun areItemsTheSame(oldItem: ShelfType, newItem: ShelfType): Boolean {
            if (oldItem.extensionId != newItem.extensionId) return false
            if (oldItem.type != newItem.type) return false
            if (oldItem.id != newItem.id) return false
            return true
        }

        override fun areContentsTheSame(oldItem: ShelfType, newItem: ShelfType): Boolean {
            return oldItem == newItem
        }
    }

    class Adapter(
        private val listener: FeedClickListener
    ) : ListAdapter<ShelfType, ShelfViewHolder<*>>(DiffCallback) {
        var flatCovers = false
        override fun getItemViewType(position: Int) = currentList[position].type.ordinal
        override fun onCreateViewHolder(
            parent: ViewGroup, viewType: Int
        ) = when (ShelfType.Enum.entries[viewType]) {
            ShelfType.Enum.Category -> ShelfViewHolder.Category(parent, listener)
            ShelfType.Enum.Media -> ShelfViewHolder.Media(parent, listener)
            ShelfType.Enum.ThreeTracks -> ShelfViewHolder.ThreeTracks(parent, listener)
        }

        override fun onBindViewHolder(
            holder: ShelfViewHolder<*>, position: Int
        ) {
            // Rebinding a visible card must not snap its compression back.
            if (holder.itemView.parent == null) resetCompression(holder)
            when (holder) {
                is ShelfViewHolder.Category -> holder.bind(
                    position,
                    currentList.map { it as ShelfType.Category })

                is ShelfViewHolder.Media -> {
                    holder.flatCover = flatCovers
                    holder.bind(position, currentList.map { it as ShelfType.Media })
                }

                is ShelfViewHolder.ThreeTracks -> holder.bind(
                    position,
                    currentList.map { it as ShelfType.ThreeTracks })
            }
            holder.onCurrentChanged(current)
        }

        var current: PlayerState.Current? = null

        private fun resetCompression(holder: ShelfViewHolder<*>) {
            holder.itemView.run {
                scaleX = 1f
                pivotX = width / 2f
                pivotY = height / 2f
            }
        }

        override fun onViewDetachedFromWindow(holder: ShelfViewHolder<*>) {
            resetCompression(holder)
            holder.onCurrentChanged(current)
        }

        override fun onViewRecycled(holder: ShelfViewHolder<*>) {
            resetCompression(holder)
            super.onViewRecycled(holder)
        }

        override fun onViewAttachedToWindow(holder: ShelfViewHolder<*>) {
            holder.onCurrentChanged(current)
        }

        private val entryMotion = ScrollEntryMotion(this, horizontal = true)

        var recyclerView: RecyclerView? = null
        override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
            this.recyclerView = recyclerView
            entryMotion.attach(recyclerView)
        }

        override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
            entryMotion.detach(recyclerView)
            this.recyclerView = null
        }

        private fun onEachViewHolder(action: ShelfViewHolder<*>.() -> Unit) {
            recyclerView?.let { rv ->
                for (i in 0 until rv.childCount) {
                    val holder = rv.getChildViewHolder(rv.getChildAt(i)) as? ShelfViewHolder<*>
                    holder?.action()
                }
            }
        }

        fun onCurrentChanged(current: PlayerState.Current?) {
            this.current = current
            onEachViewHolder { onCurrentChanged(current) }
        }
    }
}
