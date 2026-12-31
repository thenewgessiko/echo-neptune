package dev.brahmkshatriya.echo.ui.feed.viewholders

import android.graphics.Typeface
import android.graphics.drawable.Animatable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.databinding.ItemShelfMediaGridBinding
import dev.brahmkshatriya.echo.playback.PlayerState
import dev.brahmkshatriya.echo.playback.PlayerState.Current.Companion.isPlaying
import dev.brahmkshatriya.echo.ui.feed.FeedClickListener
import dev.brahmkshatriya.echo.ui.feed.FeedType
import dev.brahmkshatriya.echo.ui.feed.viewholders.MediaViewHolder.Companion.applyCover
import dev.brahmkshatriya.echo.ui.feed.viewholders.MediaViewHolder.Companion.subtitle
import dev.brahmkshatriya.echo.utils.ui.UiUtils.dpToPx

class MediaGridViewHolder(
    parent: ViewGroup,
    listener: FeedClickListener,
    getAllTracks: (FeedType) -> Pair<List<Track>, Int>,
    private val binding: ItemShelfMediaGridBinding = ItemShelfMediaGridBinding.inflate(
        LayoutInflater.from(parent.context), parent, false
    )
) : FeedViewHolder<FeedType.MediaGrid>(binding.root) {
    private var feed: FeedType.MediaGrid? = null

    init {
        binding.coverContainer.cover.clipToOutline = true
        binding.root.setOnClickListener {
            when (val item = feed?.item) {
                is Track -> {
                    if (item.isPlayable != Track.Playable.Yes) {
                        listener.onMediaClicked(it, feed?.extensionId, item, feed?.context)
                        return@setOnClickListener
                    }
                    val (tracks, pos) = getAllTracks(feed!!)
                    listener.onTracksClicked(it, feed?.extensionId, feed?.context, tracks, pos)
                }

                else -> listener.onMediaClicked(it, feed?.extensionId, item, feed?.context)
            }
        }
        binding.root.setOnLongClickListener {
            listener.onMediaLongClicked(
                it, feed?.extensionId, feed?.item,
                feed?.context, feed?.tabId, bindingAdapterPosition
            )
            true
        }
    }

    override fun bind(feed: FeedType.MediaGrid) = with(binding) {
        this@MediaGridViewHolder.feed = feed
        val item = feed.item
        val index = feed.number
        title.text = if (index == null) item.title
        else root.context.getString(R.string.n_dot_x, index + 1, item.title)
        val homeCard = feed.feedId == "home"
        val subtitleText = item.subtitle(root.context)
        subtitle.text = subtitleText
        subtitle.isVisible = !homeCard && !subtitleText.isNullOrBlank()
        if (homeCard) applyHomeCard()
        coverContainer.run {
            applyCover(item, cover, listBg1, listBg2, icon,
                flatCover = homeCard || feed.feedId == "library")
        }
    }

    private var homeCardApplied = false

    // Spotify-style cards only in the compact Home grid.
    private fun applyHomeCard() {
        if (homeCardApplied) return
        homeCardApplied = true
        with(binding) {
            val ctx = root.context
            root.setBackgroundResource(R.drawable.neptune_grid_card)
            root.clipToOutline = true
            val pad = 7.dpToPx(ctx)
            root.setPadding(pad, pad, pad, pad)
            row.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = 0
                bottomMargin = 0
            }
            row.setPadding(0, 0, 0, 0)
            coverContainer.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = 0
                bottomMargin = 0
            }
            coverContainer.root.setPadding(0, 0, 0, 0)
            title.setTypeface(title.typeface, Typeface.BOLD)
        }
    }


    override fun onCurrentChanged(current: PlayerState.Current?) {
        val isPlaying = current.isPlaying(feed?.item?.id)
        binding.coverContainer.isPlaying.isVisible = isPlaying
        (binding.coverContainer.isPlaying.icon as Animatable).start()
    }
}