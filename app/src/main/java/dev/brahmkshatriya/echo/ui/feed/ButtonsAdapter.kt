package dev.brahmkshatriya.echo.ui.feed

import dev.brahmkshatriya.echo.ui.player.pressMotion
import android.view.LayoutInflater
import android.widget.LinearLayout
import dev.brahmkshatriya.echo.utils.ui.UiUtils.dpToPx
import dev.brahmkshatriya.echo.utils.image.ImageUtils.loadWithThumb
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.core.widget.addTextChangedListener
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.databinding.ItemFeedButtonsBinding
import dev.brahmkshatriya.echo.ui.common.GridAdapter
import dev.brahmkshatriya.echo.utils.ui.AnimationUtils.animateVisibility
import dev.brahmkshatriya.echo.utils.ui.scrolling.ScrollAnimRecyclerAdapter
import dev.brahmkshatriya.echo.utils.ui.scrolling.ScrollAnimViewHolder

class ButtonsAdapter(
    private val viewModel: FeedData,
    private val listener: FeedClickListener,
    private val getAllLoaded: () -> List<Track>,
    private val fluid: Boolean = false,
    private val hideTransport: Boolean = false
) : ScrollAnimRecyclerAdapter<ButtonsAdapter.ViewHolder>(), GridAdapter {
    fun refreshSpotlight() {
        if (buttons?.feedId == "home") notifyItemChanged(0, "spotlight")
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == "spotlight" }) holder.bindSpotlight()
        else super.onBindViewHolder(holder, position, payloads)
    }

    override fun getItemCount() = 1
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        ViewHolder(parent, viewModel, listener, getAllLoaded, fluid, hideTransport)

    var buttons: FeedData.Buttons? = null
        set(value) {
            field = value
            notifyItemChanged(0)
        }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        super.onBindViewHolder(holder, position)
        holder.bind(buttons)
    }

    override fun onViewDetachedFromWindow(holder: ViewHolder) {
        holder.onViewDetached()
    }

    override val adapter = this
    override fun getSpanSize(position: Int, width: Int, count: Int) = count

    class ViewHolder(
        parent: ViewGroup,
        private val viewModel: FeedData,
        private val listener: FeedClickListener,
        private val getAllLoaded: () -> List<Track>,
        private val fluid: Boolean,
        private val hideTransport: Boolean,
        private val binding: ItemFeedButtonsBinding = ItemFeedButtonsBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
    ) : ScrollAnimViewHolder(binding.root) {

        private var feed: FeedData.Buttons? = null

        private val tools = if (fluid) with(binding) {
            val ctx = root.context
            buttonGroup.removeView(buttonPadding)
            buttonGroup.removeView(playButton)
            buttonGroup.addView(playButton, 0, LinearLayout.LayoutParams(0, 56.dpToPx(ctx), 1f))
            shuffleButton.layoutParams = LinearLayout.LayoutParams(56.dpToPx(ctx), 56.dpToPx(ctx))
            val row = LinearLayout(ctx)
            root.addView(row, root.indexOfChild(buttonGroup) + 1,
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12.dpToPx(ctx) })
            listOf(searchToggleButton, sortToggleButton).forEach { button ->
                buttonGroup.removeView(button)
                button.scaleX = 1f
                button.text = button.contentDescription
                button.iconPadding = 8.dpToPx(ctx)
                button.cornerRadius = 18.dpToPx(ctx)
                button.setPaddingRelative(10.dpToPx(ctx), 0, 10.dpToPx(ctx), 0)
                row.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    marginStart = 3.dpToPx(ctx)
                    marginEnd = marginStart
                })
            }
            row
        } else null

        init {
            binding.searchToggleButton.addOnCheckedChangeListener { _, isChecked ->
                viewModel.searchToggled = isChecked
                if (!isChecked) {
                    binding.searchLayout.clearFocus()
                    viewModel.searchQuery = null
                    viewModel.onSearchClicked()
                }
                binding.searchBarContainer.animateVisibility(isChecked)
            }
            binding.searchBarText.addTextChangedListener { text ->
                viewModel.searchQuery = text?.toString()?.takeIf { it.isNotBlank() }
                binding.searchClose.isEnabled = !text.isNullOrBlank()
            }
            binding.searchClose.setOnClickListener {
                binding.searchBarText.setText("")
                viewModel.searchQuery = null
                viewModel.onSearchClicked()
            }
            binding.searchBarText.setOnEditorActionListener { v, _, _ ->
                viewModel.onSearchClicked()
                true
            }
            binding.sortToggleButton.setOnClickListener {
                listener.onSortClicked(it, feed?.feedId)
            }
            binding.playButton.pressMotion()
            binding.shuffleButton.pressMotion()
            binding.searchToggleButton.pressMotion()
            binding.sortToggleButton.pressMotion()
            binding.playButton.setOnClickListener {
                val list = if (feed?.item == null) {
                    feed?.buttons?.customTrackList ?: getAllLoaded()
                } else null
                listener.onPlayClicked(it, feed?.extensionId, feed?.item, list, false)
            }
            binding.shuffleButton.setOnClickListener {
                val feed = feed
                val list = if (feed?.item == null) {
                    feed?.buttons?.customTrackList ?: getAllLoaded()
                } else null
                listener.onPlayClicked(it, feed?.extensionId, feed?.item, list, true)
            }
        }

        fun bindSpotlight() = with(binding) {
            val data = feed
            val tracks = if (data?.feedId == "home" && data.item == null)
                viewModel.homeTracks(data.extensionId, data.buttons.customTrackList ?: getAllLoaded()) else emptyList()
            val index = tracks.indexOfFirst { it.isPlayable == Track.Playable.Yes && it.cover != null }
            spotlight.isVisible = index >= 0
            val controls = data?.buttons?.run { showPlayAndShuffle || showSort || showSearch } == true
            spotlightMore.isVisible = controls
            buttonGroup.isVisible = controls && (!spotlight.isVisible || spotlightMore.isSelected)
            spotlightMore.setOnClickListener {
                it.isSelected = !it.isSelected
                buttonGroup.isVisible = it.isSelected
            }
            if (index < 0 || data == null) {
                spotlight.setOnClickListener(null)
                return@with
            }
            val song = tracks[index]
            spotlightTitle.text = song.title
            spotlightArtist.text = song.artists.joinToString(" · ") { it.name }
            spotlightImage.tag = song.id
            song.cover.loadWithThumb(spotlightImage) { drawable ->
                if (tag == song.id) setImageDrawable(drawable)
            }
            spotlight.pressMotion()
            spotlight.setOnClickListener {
                listener.onTracksClicked(it, data.extensionId, null, tracks, index)
            }
        }

        fun bind(feed: FeedData.Buttons?) {
            val buttons = feed?.buttons ?: Feed.Buttons.EMPTY
            this.feed = feed
            bindSpotlight()
            val showTransport = buttons.showPlayAndShuffle && !hideTransport
            val showButtons = buttons.run { showTransport || showSort || showSearch }
            binding.searchToggleButton.isChecked = viewModel.searchToggled
            binding.searchBarText.setText(viewModel.searchQuery)
            binding.chipGroup.configure(feed?.sortState)
            tools?.isVisible = buttons.showSearch || buttons.showSort
            if (fluid) binding.buttonGroup.isVisible = showTransport
            else binding.buttonGroup.isVisible = showButtons && (!hideTransport || buttons.showSort || buttons.showSearch)
            binding.playButton.isVisible = showTransport
            binding.shuffleButton.isVisible = showTransport
            binding.searchToggleButton.isVisible = buttons.showSearch
            binding.sortToggleButton.isVisible = buttons.showSort
        }

        fun onViewDetached() {
            binding.searchLayout.clearFocus()
        }

        private fun ChipGroup.configure(state: FeedSort.State?) {
            removeAllViews()
            var visible = false
            if (state?.feedSort != null) {
                visible = true
                val chip = Chip(context)
                chip.text = context.getString(state.feedSort.title)
                chip.isCheckable = true
                chip.isChecked = true
                addView(chip)
                chip.setOnClickListener {
                    viewModel.feedSortState.value = state.copy(feedSort = null)
                }
            }
            if (state?.reversed == true) {
                visible = true
                val chip = Chip(context)
                chip.text = context.getString(R.string.reversed)
                chip.isCheckable = true
                chip.isChecked = true
                addView(chip)
                chip.setOnClickListener {
                    viewModel.feedSortState.value = state.copy(reversed = false)
                }
            }
            isVisible = visible
        }
    }
}