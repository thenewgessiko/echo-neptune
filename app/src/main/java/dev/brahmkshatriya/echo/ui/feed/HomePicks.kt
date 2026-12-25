package dev.brahmkshatriya.echo.ui.feed

import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.ui.common.GridAdapter
import dev.brahmkshatriya.echo.ui.common.UiViewModel
import dev.brahmkshatriya.echo.ui.feed.viewholders.*
import dev.brahmkshatriya.echo.utils.ContextUtils.observe
import org.koin.androidx.viewmodel.ext.android.activityViewModel

/** Never send a replay request to a different extension. History stays in memory. */
class HomePicks(
    fragment: Fragment,
    private val listener: FeedClickListener,
    private val source: FeedAdapter,
    private val data: FeedData
) : RecyclerView.Adapter<FeedViewHolder<*>>(), GridAdapter {
    private val ui by fragment.activityViewModel<UiViewModel>()
    private val pool = RecyclerView.RecycledViewPool()
    private val replay = fragment.getString(R.string.neptune_replay)
    private val forYou = fragment.getString(R.string.neptune_picks)
    private var provider: String? = null
    private var rows = emptyList<FeedType>()
    private var picks = emptyList<Track>()
    override val adapter get() = this
    override fun getSpanSize(position: Int, width: Int, count: Int) = count
    override fun getItemCount() = rows.size
    override fun getItemViewType(position: Int) = rows[position].type.ordinal

    init {
        fragment.observe(data.buttonsFlow) { provider = it?.extensionId; refresh() }
        fragment.observe(ui.recentPlays) { refresh() }
        fragment.observe(source.onPagesUpdatedFlow) { refresh() }
    }

    private fun refresh() {
        val id = provider
        val next = mutableListOf<FeedType>()
        if (id != null && source.snapshot().items.any { it.extId == id }) {
            val recent = data.homeTracks(id, ui.recentPlays.value.filter { it.first == id }.map { it.second })
            if (recent.isNotEmpty()) {
                next += FeedType.Header("home", id, null, null, "neptune-replay", replay)
                val shelf = Shelf.Lists.Tracks("neptune-replay-tracks", replay, recent)
                next += FeedType.HorizontalList("home", id, null, null, shelf)
            }
            val heard = recent.mapTo(mutableSetOf()) { it.id }
            val available = data.homeTracks(id, source.getAllTracks()).filter { it.isPlayable == Track.Playable.Yes }
            val hero = available.firstOrNull { it.cover != null }
            picks = available.filter { it.id != hero?.id && it.id !in heard }.distinctBy { it.id }.take(3)
            if (picks.isNotEmpty()) {
                next += FeedType.Header("home", id, null, null, "neptune-picks", forYou)
                next += picks.map { FeedType.Media("home", id, null, null, it, null) }
            }
        }
        if (rows != next) {
            rows = next
            notifyDataSetChanged()
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, type: Int): FeedViewHolder<*> =
        when (FeedType.Enum.entries[type]) {
            FeedType.Enum.Header -> HeaderViewHolder(parent, listener)
            FeedType.Enum.HorizontalList -> HorizontalListViewHolder(parent, listener, pool)
            else -> MediaViewHolder(parent, listener, { row ->
                picks to picks.indexOfFirst { it.id == row.id }.coerceAtLeast(0)
            })
        }

    override fun onBindViewHolder(holder: FeedViewHolder<*>, position: Int) {
        val row = rows[position]
        when (holder) {
            is HeaderViewHolder -> holder.bind(row as FeedType.Header)
            is HorizontalListViewHolder -> holder.bind(row as FeedType.HorizontalList)
            is MediaViewHolder -> holder.bind(row as FeedType.Media)
            else -> Unit
        }
    }
}
