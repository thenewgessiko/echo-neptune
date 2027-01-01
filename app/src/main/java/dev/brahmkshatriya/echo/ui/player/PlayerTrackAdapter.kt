package dev.brahmkshatriya.echo.ui.player

import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.doOnLayout
import androidx.core.view.updateLayoutParams
import androidx.media3.common.MediaItem
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.databinding.ItemClickPanelsBinding
import dev.brahmkshatriya.echo.databinding.ItemPlayerTrackBinding
import dev.brahmkshatriya.echo.playback.MediaItemUtils.track
import dev.brahmkshatriya.echo.playback.MediaItemUtils.unloadedCover
import dev.brahmkshatriya.echo.playback.PlayerState
import dev.brahmkshatriya.echo.ui.common.UiViewModel
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.applyHorizontalInsets
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.applyInsets
import dev.brahmkshatriya.echo.ui.player.PlayerColors.Companion.resolvePlayerColors
import dev.brahmkshatriya.echo.utils.image.ImageUtils.getCachedDrawable
import dev.brahmkshatriya.echo.utils.image.ImageUtils.loadWithThumb
import dev.brahmkshatriya.echo.utils.ui.UiUtils.dpToPx
import dev.brahmkshatriya.echo.utils.ui.UiUtils.isLandscape
import dev.brahmkshatriya.echo.utils.ui.UiUtils.isRTL
import dev.brahmkshatriya.echo.utils.ui.scrolling.ScrollAnimViewHolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.max

class PlayerTrackAdapter(
    private val uiViewModel: UiViewModel,
    private val current: MutableStateFlow<PlayerState.Current?>,
    private val listener: Listener
) : ListAdapter<MediaItem, PlayerTrackAdapter.ViewHolder>(DiffCallback) {

    interface Listener {
        fun onClick()
        fun onLongClick() {}
        fun onStartDoubleClick(): Boolean = false
        fun onEndDoubleClick(): Boolean = false
    }

    object DiffCallback : DiffUtil.ItemCallback<MediaItem>() {
        override fun areItemsTheSame(oldItem: MediaItem, newItem: MediaItem) =
            oldItem.mediaId == newItem.mediaId

        override fun areContentsTheSame(oldItem: MediaItem, newItem: MediaItem): Boolean {
            return oldItem == newItem
        }
    }

    inner class ViewHolder(
        private val binding: ItemPlayerTrackBinding
    ) : ScrollAnimViewHolder(binding.root) {

        private val context = binding.root.context

        private val collapsedPadding = 8.dpToPx(context)
        private val targetZ = collapsedPadding.toFloat()
        private val size = context.resources.getDimensionPixelSize(R.dimen.collapsed_cover_size)
        private val inset = context.resources.getDimensionPixelSize(R.dimen.mini_cover_inset)
        private val miniRadius = context.resources.getDimension(R.dimen.mini_cover_radius)
        private val margin = context.resources.getDimensionPixelSize(R.dimen.mini_controls_margin)
        private var targetScale = 0f
        private var targetX = 0
        private var targetY = 0

        private val cover = binding.playerTrackCoverContainer
        private var currentCoverHeight = size
        private var currCoverRound = 0f
        private val isLandscape = context.isLandscape()
        fun updateCollapsed() = uiViewModel.run {
            val insets = if (!isLandscape) systemInsets.value else getCombined()
            val targetPosX = inset + margin + if (context.isRTL()) insets.end else insets.start
            val targetPosY = margin + if (playerSheetState.value != STATE_EXPANDED) -collapsedPadding
            else systemInsets.value.top
            targetX = targetPosX - cover.left
            targetY = targetPosY + inset - cover.top
            currentCoverHeight = cover.height.takeIf { it > 0 } ?: currentCoverHeight
            targetScale = (size - inset * 2f) / currentCoverHeight

            val (collapsedY, offset) = if (playerSheetState.value == STATE_EXPANDED)
                systemInsets.value.top to if (isLandscape) 0f else moreSheetOffset.value
            else -collapsedPadding to 1 - max(0f, playerSheetOffset.value)

            val inv = 1 - offset.coerceIn(0f, 1f)
            binding.playerCollapsed.root.run {
                translationY = collapsedY - size * inv * 2
                val p = offset.coerceIn(0f, 1f)
                alpha = p * p * (3f - 2f * p)
            }
            if (offset > .01f) binding.artworkSeek.reset()
            val extraY = if (!isPlayerVisible) 0f else {
                val toMoveY = binding.playerControlsPlaceholder.top - cover.top
                toMoveY * inv
            }
            val extraX = if (!isPlayerVisible) 0f else {
                val toMoveX = binding.playerControlsPlaceholder.left - cover.left
                toMoveX * inv
            }
            cover.run {
                scaleX = if (!isPlayerVisible) 1 + (targetScale - 1) * offset else targetScale
                scaleY = scaleX
                translationX = targetX * offset + extraX
                translationY = targetY * offset + extraY
                translationZ = targetZ * (1 - offset)
                currCoverRound = (collapsedPadding * (if (isLandscape) 6f else 3.25f) * inv + miniRadius * offset) / scaleX
                invalidateOutline()
            }
        }

        fun updateInsets() = uiViewModel.run {
            val (v, h) = if (!isLandscape) 64 to 0 else 0 to 24
            binding.constraintLayout.applyInsets(systemInsets.value, v, h)
            val insets = if (isLandscape) getCombined() else systemInsets.value
            binding.playerCollapsed.root.applyHorizontalInsets(insets)
            binding.playerControlsPlaceholder.run {
                updateLayoutParams {
                    height = playerControlsHeight.value
                }
                doOnLayout {
                    updateCollapsed()
                    cover.doOnLayout { updateCollapsed() }
                }
            }

            updateCollapsed()
        }

        fun updateColors() {
            binding.playerCollapsed.run {
                val colors = uiViewModel.playerVisualColors.value
                    ?: context.resolvePlayerColors(uiViewModel.playerColors.value)
                collapsedTrackTitle.setTextColor(colors.onBackground)
                collapsedTrackArtist.setTextColor(colors.onBackground)
            }
        }

        private var coverDrawable: Drawable? = null
        private var coverReady = false
        private var boundMediaId: String? = null
        private var coverGeneration = 0L
        private var coverRequest: coil3.request.Disposable? = null

        fun resetArtworkSeek() = binding.artworkSeek.reset()

        fun releaseCover() {
            resetArtworkSeek()
            coverGeneration++
            coverRequest?.dispose()
            coverRequest = null
            coverDrawable = null
            coverReady = false
            stopTransientMotion()
        }
        fun stopTransientMotion() {
            listOf(binding.playerTrackCover, binding.playerCollapsed.collapsedTrackTitle,
                binding.playerCollapsed.collapsedTrackArtist).forEach {
                it.animate().cancel()
                it.alpha = 1f
            }
        }
        fun applyDrawable() {
            val index = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: return
            val item = getItem(index) ?: return
            val curr = current.value?.mediaItem
            if (curr != item || !coverReady) return
            val drawable = coverDrawable
            currentDrawableListener?.invoke(drawable)
        }

        fun bind(item: MediaItem?) {
            val changed = boundMediaId != null && boundMediaId != item?.mediaId
            boundMediaId = item?.mediaId
            binding.playerCollapsed.run {
                collapsedTrackTitle.isSelected = true
                collapsedTrackTitle.text = item?.track?.title
                collapsedTrackArtist.text = item?.track?.artists?.joinToString(", ") { it.name }
                if (changed) listOf(collapsedTrackTitle, collapsedTrackArtist).forEach { label ->
                    label.animate().cancel()
                    if (label.motionEnabled() && label.isShown) {
                        label.alpha = .55f
                        label.animate().alpha(1f).setDuration(label.context.motionMs(340L))
                            .setInterpolator(FluidCurve(.90f)).start()
                    } else label.alpha = 1f
                }
            }
            releaseCover()
            val generation = coverGeneration
            val old = item?.unloadedCover?.getCachedDrawable(binding.root.context)
            binding.playerTrackCover.setImageDrawable(old ?: ResourcesCompat.getDrawable(binding.root.resources, R.drawable.art_music, binding.root.context.theme))
            var initialThumbnail = true
            val hasArtwork = item?.track?.cover != null
            coverRequest = item?.track?.cover.loadWithThumb(binding.playerTrackCover, old) {
                if (generation != coverGeneration) return@loadWithThumb
                val image = it
                    ?: ResourcesCompat.getDrawable(resources, R.drawable.art_music, context.theme)
                setImageDrawable(image)
                binding.playerTrackCover.run {
                    if (changed && motionEnabled() && isShown) {
                        animate().cancel()
                        alpha = .60f
                        animate().alpha(1f).setDuration(context.motionMs(340L)).setInterpolator(FluidCurve(.90f)).start()
                    }
                }
                // The synchronous empty thumbnail is not the new track's
                // palette. Keep the previous backdrop until a real cover or
                // the terminal result arrives.
                if (it != null || !initialThumbnail || !hasArtwork) {
                    coverDrawable = it
                    coverReady = true
                    applyDrawable()
                }
            }
            initialThumbnail = false
            if (coverRequest == null) {
                coverReady = true
                applyDrawable()
            }
            updateInsets()
            updateColors()
        }

        init {
            cover.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(
                        0, 0, currentCoverHeight, currentCoverHeight, currCoverRound
                    )
                }
            }
            cover.clipToOutline = true
            cover.doOnLayout { updateInsets() }
            // The page still accepts a single tap outside the cover. Seeking
            // belongs only to the artwork child, which scales with the cover.
            binding.root.setOnClickListener {
                binding.artworkSeek.reset()
                listener.onClick()
            }
            binding.root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            binding.artworkSeek.apply {
                onTap = listener::onClick
                onLongTap = listener::onLongClick
                canSeek = {
                    val position = bindingAdapterPosition
                    val playing = current.value
                    position != RecyclerView.NO_POSITION &&
                        position < itemCount &&
                        playing != null && playing.isLoaded &&
                        getItem(position).mediaId == playing.mediaItem.mediaId &&
                        uiViewModel.playerSheetState.value == STATE_EXPANDED &&
                        uiViewModel.playerSheetOffset.value >= .99f &&
                        uiViewModel.moreSheetOffset.value <= .01f &&
                        !uiViewModel.playerBgVisible.value
                }
                onSeek = { forward ->
                    if (forward) listener.onEndDoubleClick() else listener.onStartDoubleClick()
                }
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val binding = ItemPlayerTrackBinding.inflate(inflater, parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    var recyclerView: RecyclerView? = null
    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        this.recyclerView = recyclerView
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        this.recyclerView = null
    }

    override fun onViewRecycled(holder: ViewHolder) {
        holder.releaseCover()
        super.onViewRecycled(holder)
    }

    override fun onViewAttachedToWindow(holder: ViewHolder) {
        holder.updateInsets()
        holder.updateColors()
        holder.applyDrawable()
    }

    override fun onViewDetachedFromWindow(holder: ViewHolder) {
        // Detached pages should not request layouts or publish a stale cover.
        // Keep the in-flight thumbnail for a cached holder, but stop UI motion.
        holder.resetArtworkSeek()
        holder.stopTransientMotion()
    }

    private fun onEachViewHolder(block: ViewHolder.() -> Unit) {
        val recyclerView = recyclerView ?: return
        recyclerView.run {
            for (it in 0 until childCount) {
                val viewHolder = getChildViewHolder(getChildAt(it)) as? ViewHolder
                viewHolder?.block()
            }
        }
    }

    fun moreOffsetUpdated() = onEachViewHolder { updateCollapsed() }
    fun playerOffsetUpdated() = onEachViewHolder { updateCollapsed() }
    fun playerSheetStateUpdated() = onEachViewHolder { updateInsets() }
    fun insetsUpdated() = onEachViewHolder { updateInsets() }
    fun playerControlsHeightUpdated() = onEachViewHolder { updateInsets() }
    fun onColorsUpdated() = onEachViewHolder { updateColors() }
    fun onCurrentUpdated() {
        onEachViewHolder { applyDrawable() }
        if (current.value == null) currentDrawableListener?.invoke(null)
    }

    private var isPlayerVisible = false
    fun updatePlayerVisibility(visible: Boolean) {
        if (visible == isPlayerVisible) return
        isPlayerVisible = visible
        onEachViewHolder { updateInsets() }
    }

    var currentDrawableListener: ((Drawable?) -> Unit)? = null

    companion object {
        // The background-only view can restore the player with one tap, but
        // has no seek gesture and no pressed full-screen background.
        fun ItemClickPanelsBinding.configureClicking(listener: Listener) {
            listOf(start, end).forEach {
                it.setOnClickListener { listener.onClick() }
                it.setOnLongClickListener { listener.onLongClick(); true }
            }
        }
    }
}