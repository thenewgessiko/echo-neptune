package dev.brahmkshatriya.echo.ui.player

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import dev.brahmkshatriya.echo.MainActivity.Companion.isAmoled
import android.graphics.Outline
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedVectorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import androidx.annotation.OptIn
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.Player.REPEAT_MODE_ONE
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
import androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_OUTLINE
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_COLLAPSED
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_HIDDEN
import com.google.android.material.slider.Slider
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.MainActivity.Companion.isMaterialYouEnabled
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.databinding.FragmentPlayerBinding
import dev.brahmkshatriya.echo.playback.MediaItemUtils.background
import dev.brahmkshatriya.echo.playback.MediaItemUtils.context
import dev.brahmkshatriya.echo.playback.MediaItemUtils.extensionId
import dev.brahmkshatriya.echo.playback.MediaItemUtils.isLiked
import dev.brahmkshatriya.echo.playback.MediaItemUtils.isLoaded
import dev.brahmkshatriya.echo.playback.MediaItemUtils.showBackground
import dev.brahmkshatriya.echo.playback.MediaItemUtils.track
import dev.brahmkshatriya.echo.ui.common.FragmentUtils.openFragment
import dev.brahmkshatriya.echo.ui.common.UiViewModel
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.applyHorizontalInsets
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.applyInsets
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.isFinalState
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.setupPlayerMoreBehavior
import dev.brahmkshatriya.echo.ui.media.MediaFragment
import dev.brahmkshatriya.echo.ui.media.more.MediaMoreBottomSheet
import dev.brahmkshatriya.echo.ui.player.PlayerColors.Companion.defaultPlayerColors
import dev.brahmkshatriya.echo.ui.player.PlayerColors.Companion.getColorsFrom
import dev.brahmkshatriya.echo.ui.player.PlayerColors.Companion.resolvePlayerColors
import dev.brahmkshatriya.echo.ui.player.PlayerTrackAdapter.Companion.configureClicking
import dev.brahmkshatriya.echo.ui.player.quality.FormatUtils.getDetails
import dev.brahmkshatriya.echo.ui.player.quality.FormatUtils.selectedAudioLabel
import dev.brahmkshatriya.echo.ui.player.quality.QualitySelectionBottomSheet
import dev.brahmkshatriya.echo.utils.ContextUtils.getSettings
import dev.brahmkshatriya.echo.utils.ContextUtils.observe
import dev.brahmkshatriya.echo.utils.ui.AutoClearedValue.Companion.autoClearedNullable
import dev.brahmkshatriya.echo.utils.ui.CheckBoxListener
import dev.brahmkshatriya.echo.utils.ui.SimpleItemSpan
import dev.brahmkshatriya.echo.utils.ui.UiUtils.dpToPx
import dev.brahmkshatriya.echo.utils.ui.UiUtils.hideSystemUi
import dev.brahmkshatriya.echo.utils.ui.UiUtils.isLandscape
import dev.brahmkshatriya.echo.utils.ui.UiUtils.isRTL
import dev.brahmkshatriya.echo.utils.ui.UiUtils.marquee
import dev.brahmkshatriya.echo.utils.ui.UiUtils.toTimeString
import dev.brahmkshatriya.echo.utils.ui.ViewPager2Utils.registerOnUserPageChangeCallback
import dev.brahmkshatriya.echo.utils.ui.ViewPager2Utils.supportBottomSheetBehavior
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class PlayerFragment : Fragment() {
    private var binding by autoClearedNullable<FragmentPlayerBinding>()
    private val viewModel by activityViewModel<PlayerViewModel>()
    private val uiViewModel by activityViewModel<UiViewModel>()
    private val adapter by lazy {
        PlayerTrackAdapter(uiViewModel, viewModel.playerState.current, adapterListener)
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?,
    ): View {
        binding = FragmentPlayerBinding.inflate(inflater, container, false)
        return binding!!.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = binding!!
        binding.viewPager.supportBottomSheetBehavior()
        setupPlayerMoreBehavior(uiViewModel, binding.playerMoreContainer)
        configureOutline(binding.root)
        configureCollapsing(binding)
        configureColors()
        configurePlayerControls()
        configureBackgroundPlayerView()
    }

    private val collapseHeight by lazy {
        resources.getDimension(R.dimen.collapsed_cover_size).toInt()
    }

    private fun configureOutline(view: View) {
        val padding = 8.dpToPx(requireContext())
        var currHeight = collapseHeight
        var currRound = padding.toFloat()
        var currRight = 0
        var currLeft = 0
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(
                    currLeft, 0, currRight, currHeight, currRound
                )
            }
        }
        view.clipToOutline = true

        var leftPadding = 0
        var rightPadding = 0

        val maxElevation = 4.dpToPx(requireContext()).toFloat()
        fun updateOutline() {
            val offset = max(0f, uiViewModel.playerSheetOffset.value)
            val inv = 1 - offset
            view.elevation = maxElevation * inv
            currHeight = collapseHeight + ((view.height - collapseHeight) * offset).toInt()
            currLeft = (leftPadding * inv).toInt()
            currRight = view.width - (rightPadding * inv).toInt()
            currRound = max(3f * padding * inv, padding * uiViewModel.playerBackProgress.value * 2)
            view.invalidateOutline()
        }
        observe(uiViewModel.combined) {
            leftPadding = (if (view.context.isRTL()) it.end else it.start) + padding
            rightPadding = (if (view.context.isRTL()) it.start else it.end) + padding
            updateOutline()
        }
        observe(uiViewModel.playerBackProgress) { updateOutline() }
        observe(uiViewModel.playerSheetOffset) { updateOutline() }
        view.doOnLayout { updateOutline() }
    }

    private var backgroundMotion: NeptuneBackgroundMotion? = null
    private var backdropRunning: Boolean? = null

    private fun updateBackdropMotion(forcePause: Boolean = false) {
        val image = binding?.bgImage ?: return
        val active = !forcePause && isResumed &&
            uiViewModel.playerSheetState.value == STATE_EXPANDED &&
            image.isVisible && image.motionEnabled() && image.context.showBackground()
        if (backdropRunning != active) {
            backdropRunning = active
            if (active) image.resume() else image.pause()
        }
        // The separate, muted looping video is decorative. Never pause the
        // main MediaController or touch playback/queue state.
        backgroundPlayer?.let { video ->
            val play = !forcePause && isResumed &&
                uiViewModel.playerSheetState.value == STATE_EXPANDED
            if (video.playWhenReady != play) video.playWhenReady = play
        }
    }

    override fun onResume() {
        super.onResume()
        backdropRunning = null
        updateBackdropMotion()
    }

    override fun onPause() {
        updateBackdropMotion(forcePause = true)
        super.onPause()
    }

    private fun configureCollapsing(binding: FragmentPlayerBinding) {
        binding.playerCollapsedContainer.root.clipToOutline = true
        var systemHidden: Boolean? = null
        fun setSystemBars(hidden: Boolean) {
            if (systemHidden == hidden) return
            systemHidden = hidden
            activity?.hideSystemUi(hidden)
        }
        val backgroundReveal = NeptuneBackgroundMotion(binding.fgContainer, binding.playerMoreContainer) { hidden ->
            // Changing the system bars only at the settled endpoint avoids
            // an inset/layout change in the middle of the visual transition.
            setSystemBars(hidden && uiViewModel.playerBgVisible.value &&
                uiViewModel.playerSheetState.value == STATE_EXPANDED)
        }
        backgroundMotion = backgroundReveal
        fun restoreOnCollapse() {
            if (backgroundReveal.hidden || backgroundReveal.transitioning || uiViewModel.playerBgVisible.value) {
                uiViewModel.changeBgVisible(false)
                backgroundReveal.setHidden(false, animate = false)
            }
            setSystemBars(false)
        }

        val collapsedTopPadding = 8.dpToPx(requireContext())
        var currRound = collapsedTopPadding * 2f
        var currTop = 0
        var currBottom = collapseHeight
        var currRight = 0
        var currLeft = 0

        val view = binding.viewPager
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(
                    currLeft, currTop, currRight, currBottom, currRound
                )
            }
        }
        view.clipToOutline = true

        val extraEndPadding = 100.dpToPx(requireContext())
        var leftPadding = 0
        var rightPadding = 0
        val isLandscape = requireContext().isLandscape()
        fun updateCollapsed() {
            val (collapsedY, offset, collapsedOffset) = uiViewModel.run {
                if (playerSheetState.value == STATE_EXPANDED) {
                    val offset = moreSheetOffset.value
                    Triple(systemInsets.value.top, offset, if (isLandscape) 0f else offset)
                } else {
                    val offset = 1 - max(0f, playerSheetOffset.value)
                    Triple(-collapsedTopPadding, offset, offset)
                }
            }
            fun smooth(value: Float): Float {
                val p = value.coerceIn(0f, 1f)
                return p * p * (3f - 2f * p)
            }
            val collapsedInv = 1 - collapsedOffset.coerceIn(0f, 1f)
            binding.viewPager.isUserInputEnabled = offset < .01f
            binding.playerCollapsedContainer.root.run {
                if (collapsedOffset < .99f) resetSlide()
                translationY = collapsedY - collapseHeight * collapsedInv * 2
                alpha = smooth((collapsedOffset - .32f) / .68f)
                isVisible = collapsedOffset > 0f
                translationZ = 2f * collapsedOffset
            }
            binding.bgCollapsed.run {
                translationY = collapsedY - collapseHeight * collapsedInv * 2
                alpha = smooth((collapsedOffset - .15f) / .85f)
            }
            val alphaInv = 1 - smooth(offset / .68f)
            binding.expandedToolbar.root.run {
                translationY = collapseHeight * offset * 2
                alpha = alphaInv
                isVisible = offset < 1
                translationZ = -1f * offset
            }
            binding.playerControls.root.run {
                translationY = collapseHeight * offset * 2
                alpha = alphaInv
                isVisible = offset < 1
            }
            currTop = uiViewModel.run {
                val top = if (playerSheetState.value != STATE_EXPANDED) 0
                else collapsedTopPadding + systemInsets.value.top
                (top * max(0f, (collapsedOffset - 0.75f) * 4)).toInt()
            }
            val bot = currTop + collapseHeight
            currBottom = bot + ((view.height - bot) * collapsedInv).toInt()
            currLeft = (leftPadding * collapsedOffset).toInt()
            currRight = view.width - (rightPadding * collapsedOffset).toInt()
            currRound = collapsedTopPadding * 2f * collapsedOffset
            view.invalidateOutline()
            if (view.adapter != null && view.isLaidOut) view.requestTransform()
        }

        view.doOnLayout { updateCollapsed() }
        observe(uiViewModel.combined) {
            val system = uiViewModel.systemInsets.value
            binding.constraintLayout.applyInsets(system, 64, 0)
            binding.expandedToolbar.root.setPaddingRelative(
                system.start, system.top + 5.dpToPx(requireContext()), system.end, 0
            )
            val insets = uiViewModel.run {
                if (playerSheetState.value == STATE_EXPANDED) system
                else getCombined()
            }
            binding.playerCollapsedContainer.root.applyHorizontalInsets(insets)
            binding.playerControls.root.applyHorizontalInsets(
                insets,
                requireActivity().isLandscape()
            )
            val left = if (requireContext().isRTL()) system.end + extraEndPadding else system.start
            leftPadding = collapsedTopPadding + left
            val right = if (requireContext().isRTL()) system.start else system.end + extraEndPadding
            rightPadding = collapsedTopPadding + right
            updateCollapsed()
            adapter.insetsUpdated()
        }

        observe(uiViewModel.moreSheetOffset) {
            updateCollapsed()
            adapter.moreOffsetUpdated()
        }
        observe(uiViewModel.playerSheetOffset) {
            updateCollapsed()
            adapter.playerOffsetUpdated()

            viewModel.browser.value?.volume = 1 + min(0f, it)
            if (it < .99f) restoreOnCollapse()
        }

        observe(uiViewModel.playerSheetState) {
            updateBackdropMotion()
            updateCollapsed()
            if (isFinalState(it)) adapter.playerSheetStateUpdated()
            if (it != STATE_EXPANDED) restoreOnCollapse()
            if (it == STATE_HIDDEN) viewModel.clearQueue()
        }

        binding.playerControls.root.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val height = bottom - top
            if (height > 0 && height != uiViewModel.playerControlsHeight.value) {
                uiViewModel.playerControlsHeight.value = height
                adapter.playerControlsHeightUpdated()
            }
        }
        observe(uiViewModel.playerBgVisible) { requested ->
            val canShow = uiViewModel.playerSheetState.value == STATE_EXPANDED
            backgroundReveal.setHidden(requested && canShow, animate = canShow)
        }
        binding.bgPanel.configureClicking(adapterListener)
        binding.playerCollapsedContainer.run {
            root.onExpand = { adapterListener.onClick() }
            root.onSlide = { binding.viewPager.translationX = it }
            miniInfo.setOnClickListener { adapterListener.onClick() }
            root.canSwipe = { forward ->
                if (forward) viewModel.nextEnabled.value else viewModel.previousEnabled.value
            }
            root.onSwipe = { forward ->
                val available = if (forward) viewModel.nextEnabled.value else viewModel.previousEnabled.value
                if (available) {
                    if (forward) viewModel.next() else viewModel.previous()
                }
                available
            }
            collapsedTrackPlayPause.setOnClickListener { viewModel.setPlaying(!viewModel.isPlaying.value) }
            miniClose.setOnClickListener { uiViewModel.changePlayerState(STATE_HIDDEN) }
        }
        binding.playerControls.seekBar.addOnChangeListener { slider, value, _ ->
            binding.playerControls.wave.fraction = value / slider.valueTo
        }
        binding.expandedToolbar.collapsePlayer.pressMotion()
        binding.expandedToolbar.playerOptions.pressMotion()
        binding.expandedToolbar.collapsePlayer.setOnClickListener {
            uiViewModel.collapsePlayer()
        }
    }

    private val adapterListener = object : PlayerTrackAdapter.Listener {
        override fun onClick() = uiViewModel.run {
            if (playerSheetState.value != STATE_EXPANDED) changePlayerState(STATE_EXPANDED)
            else {
                if (moreSheetState.value == STATE_EXPANDED) {
                    changeMoreState(STATE_COLLAPSED)
                    return
                }
                val shouldBeVisible = !playerBgVisible.value
                if (shouldBeVisible) {
                    val binding = binding ?: return@run
                    if (binding.bgImage.drawable == null && !binding.playerView.player.hasVideo())
                        return
                    changeMoreState(STATE_COLLAPSED)
                }
                changeBgVisible(shouldBeVisible)
            }
        }

        private fun seekArtwork(delta: Int): Boolean {
            val player = viewModel.browser.value ?: return false
            if (!player.isCurrentMediaItemSeekable ||
                !player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return false
            viewModel.seekToAdd(delta)
            return true
        }

        override fun onStartDoubleClick() = seekArtwork(-10_000)

        override fun onEndDoubleClick() = seekArtwork(10_000)
    }

    private fun configurePlayerControls() {
        val viewPager = binding!!.viewPager
        viewPager.adapter = adapter
        // Orbit and transport controls live outside the pager. Pin both pages to
        // their actual viewport coordinates during a mini-player swipe.
        viewPager.setPageTransformer { page, position ->
            val compact = uiViewModel.playerSheetOffset.value < 0.99f ||
                uiViewModel.moreSheetOffset.value > 0.01f
            val distance = abs(position).coerceIn(0f, 1f)
            page.translationX = if (compact && distance < 1f) -page.left.toFloat() else 0f
            page.alpha = if (compact) (1.5f - 2f * distance).coerceIn(0f, 1f) else 1f
            val scale = if (compact || !page.motionEnabled()) 1f else 1f - .055f * distance
            page.scaleX = scale
            page.scaleY = scale
        }
        viewPager.registerOnUserPageChangeCallback { pos, isUser ->
            val index = viewModel.playerState.current.value?.index
            if (index != pos && isUser) viewModel.seek(pos)
        }

        fun submit() {
            adapter.submitList(viewModel.queue) {
                val index = (viewModel.playerState.current.value?.index ?: -1).takeIf { it != -1 }
                    ?: return@submitList
                val current = binding?.viewPager?.currentItem ?: 0
                val smooth = abs(index - current) <= 1 && viewPager.motionEnabled() &&
                    uiViewModel.playerSheetState.value == STATE_EXPANDED &&
                    uiViewModel.moreSheetOffset.value <= 0f
                binding?.viewPager?.setCurrentItem(index, smooth)
            }
        }

        val binding = binding!!
        binding.playerControls.run {
            listOf(trackHeart, trackShuffle, trackPrevious, trackNext, trackRepeat, trackSubtitle)
                .forEach { it.pressMotion() }
            // Bloom is drawn independently: scale it together with its icon and never draw a square ripple.
            trackPlayPause.foreground = null
            trackPlayPause.background = null
            trackPlayPause.stateListAnimator = null
            playReveal.setAddStatesFromChildren(true)
            playPauseContainer.setAddStatesFromChildren(true)
            playPauseContainer.pressMotion()
            // Keep the five slot centers equally spaced, even in narrow
            // landscape panes; the central surface can contract to 48dp.
            transportRow.addOnLayoutChangeListener { row, left, _, right, _, _, _, _, _ ->
                val available = right - left - row.paddingLeft - row.paddingRight
                if (available > 0) {
                    val density = row.resources.displayMetrics.density
                    val side = (48 * density).toInt()
                    val normal = (72 * density).toInt()
                    val size = (available * 2 / 5 - side).coerceIn(side, normal)
                    val lp = playPauseContainer.layoutParams
                    if (lp.width != size || lp.height != size) {
                        lp.width = size
                        lp.height = size
                        playPauseContainer.layoutParams = lp
                    }
                }
            }
        }
        binding.playerCollapsedContainer.run {
            listOf(miniHeart, miniClose, collapsedTrackPlayPause).forEach { it.pressMotion() }
            root.isFocusable = true
            miniHeart.isVisible = false
            miniHeart.addOnCheckedStateChangedListener(miniLikeListener)
        }
        binding.playerControls.trackHeart.addOnCheckedStateChangedListener(likeListener)
        observe(viewModel.playerState.current) {
            uiViewModel.run {
                if (it == null) return@run changePlayerState(STATE_HIDDEN)
                if (!isFinalState(playerSheetState.value)) return@run
                changePlayerState(
                    if (playerSheetState.value != STATE_EXPANDED) STATE_COLLAPSED
                    else STATE_EXPANDED
                )
            }
            submit()
            it?.mediaItem ?: return@observe
            binding.applyCurrent(it.mediaItem)
        }

        observe(viewModel.queueFlow) { submit() }

        val playPauseListener = CheckBoxListener { viewModel.setPlaying(it) }
        binding.playerControls.trackPlayPause
            .addOnCheckedStateChangedListener(playPauseListener)
        binding.playerCollapsedContainer.collapsedTrackPlayPause
            .setImageResource(if (viewModel.isPlaying.value) R.drawable.ic_pause else R.drawable.ic_play)
        val bloom = binding.playerControls.bloom
        var firstState = true
        observe(viewModel.isPlaying) {
            bloom.playing(it, !firstState && viewPager.motionEnabled())
            firstState = false
            binding.run {
                playPauseListener.enabled = false
                playerControls.trackPlayPause.isChecked = it
                playerCollapsedContainer.orbit.playing = it
                playerControls.wave.playing = it
                playerCollapsedContainer.collapsedTrackPlayPause.run {
                    setImageResource(if (it) R.drawable.ic_pause else R.drawable.ic_play)
                    contentDescription = getString(if (it) R.string.neptune_pause else R.string.play)
                }
                playPauseListener.enabled = true
            }
        }
        fun renderBuffering(loading: Boolean) {
            binding.playerControls.run {
                // Both the rotating fluid shape and the Play/Pause icon
                // use the same progress so rapid buffering changes retarget.
                playPauseContainer.contentDescription = if (loading) getString(R.string.loading) else null
                trackPlayPause.isEnabled = !loading
                bloom.loading(loading, viewPager.motionEnabled()) { amount ->
                    val reveal = (1f - amount / .48f).coerceIn(0f, 1f)
                    val scale = .68f + reveal * .32f
                    trackPlayPause.scaleX = scale
                    trackPlayPause.scaleY = scale
                    trackPlayPause.alpha = reveal
                    trackPlayPause.isVisible = reveal > .001f
                }
            }
            binding.playerCollapsedContainer.run { miniReveal.swapLoading(collapsedPlayingIndicator, loading) }
        }
        renderBuffering(viewModel.buffering.value)
        observe(viewModel.buffering) { renderBuffering(it) }

        observe(viewModel.progress) { (curr, buff) ->
            binding.playerCollapsedContainer.run {
                orbit.positionMs = curr.toLong()
            }
            binding.playerControls.run {
                wave.buffered = buff.toFloat() / seekBar.valueTo
                if (!seekBar.isPressed) {
                    seekBar.value = max(0f, min(curr.toFloat(), seekBar.valueTo))
                    val time = curr.toTimeString()
                    if (trackCurrentTime.text != time) trackCurrentTime.text = time
                }
            }
        }

        observe(viewModel.totalDuration) {
            val duration = it ?: viewModel.playerState.current.value?.track?.duration ?: 0
            binding.playerCollapsedContainer.run {
                orbit.durationMs = duration.toLong()
            }
            binding.playerControls.run {
                seekBar.apply {
                    value = max(0f, min(value, duration.toFloat()))
                    valueTo = 1f + duration
                }
                wave.buffered = viewModel.progress.value.second.toFloat() / seekBar.valueTo
                trackTotalTime.text = duration.toTimeString()
            }
        }


        var firstDiscontinuity = true
        observe(viewModel.discontinuity) {
            if (!firstDiscontinuity) binding.playerControls.run {
                wave.resetBuffered(viewModel.progress.value.second.toFloat() / seekBar.valueTo)
            }
            firstDiscontinuity = false
        }

        val repeatModes = listOf(REPEAT_MODE_OFF, REPEAT_MODE_ALL, REPEAT_MODE_ONE)
        val animatedVectorDrawables = requireContext().run {
            fun asAnimated(id: Int) =
                AppCompatResources.getDrawable(this, id) as AnimatedVectorDrawable
            listOf(
                asAnimated(R.drawable.ic_repeat_one_to_repeat_off_40dp),
                asAnimated(R.drawable.ic_repeat_off_to_repeat_40dp),
                asAnimated(R.drawable.ic_repeat_to_repeat_one_40dp)
            )
        }
        val drawables = requireContext().run {
            fun asDrawable(id: Int) = AppCompatResources.getDrawable(this, id)!!
            listOf(
                asDrawable(R.drawable.ic_repeat_off_40dp),
                asDrawable(R.drawable.ic_repeat_40dp),
                asDrawable(R.drawable.ic_repeat_one_40dp),
            )
        }

        var lastRepeatMode = viewModel.repeatMode.value
        binding.playerControls.trackRepeat.icon =
            drawables[repeatModes.indexOf(lastRepeatMode).coerceAtLeast(0)]

        fun changeRepeatDrawable(repeatMode: Int) = binding.playerControls.trackRepeat.run {
            val index = repeatModes.indexOf(repeatMode).coerceAtLeast(0)
            val oldIndex = repeatModes.indexOf(lastRepeatMode).coerceAtLeast(0)
            val animate = motionEnabled() && lastRepeatMode != repeatMode && (oldIndex + 1) % repeatModes.size == index
            lastRepeatMode = repeatMode
            isSelected = repeatMode != REPEAT_MODE_OFF
            (icon as? Animatable)?.stop()
            icon = if (animate) animatedVectorDrawables[index] else drawables[index]
            if (animate) (icon as? Animatable)?.start()
        }

        binding.playerControls.run {
            seekBar.apply {
                addOnChangeListener { _, value, fromUser ->
                    if (fromUser) trackCurrentTime.text = value.toLong().toTimeString()
                }
                addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                    override fun onStartTrackingTouch(slider: Slider) = Unit
                    override fun onStopTrackingTouch(slider: Slider) {
                        wave.resetBuffered()
                        viewModel.seekTo(slider.value.toLong())
                    }
                })
            }

            trackNext.setOnClickListener {
                viewModel.next()
                if (trackNext.motionEnabled()) (trackNext.icon as? Animatable)?.start()
            }
            observe(viewModel.nextEnabled) { trackNext.isEnabled = it }

            trackPrevious.setOnClickListener {
                viewModel.previous()
                if (trackPrevious.motionEnabled()) (trackPrevious.icon as? Animatable)?.start()
            }
            observe(viewModel.previousEnabled) { trackPrevious.isEnabled = it }

            val shuffleListener = CheckBoxListener { viewModel.setShuffle(it) }
            trackShuffle.addOnCheckedStateChangedListener(shuffleListener)
            observe(viewModel.shuffleMode) {
                shuffleListener.enabled = false
                trackShuffle.isChecked = it
                if (!trackShuffle.motionEnabled()) trackShuffle.jumpDrawablesToCurrentState()
                shuffleListener.enabled = true
            }

            trackRepeat.setOnClickListener {
                val mode = when (viewModel.repeatMode.value) {
                    REPEAT_MODE_OFF -> REPEAT_MODE_ALL
                    REPEAT_MODE_ALL -> REPEAT_MODE_ONE
                    else -> REPEAT_MODE_OFF
                }
                viewModel.setRepeat(mode)
            }
            observe(viewModel.repeatMode) { changeRepeatDrawable(it) }

            trackSubtitle.setOnClickListener {
                if (!parentFragmentManager.isStateSaved &&
                    parentFragmentManager.findFragmentByTag("neptune_quality") == null) {
                    QualitySelectionBottomSheet.fromAnchor(trackSubtitle)
                        .showNow(parentFragmentManager, "neptune_quality")
                }
            }
            observe(viewModel.serverAndTracks) { (tracks, server, index) ->
                val details = tracks?.getDetails(requireContext(), server, index).orEmpty()
                val source = server?.run {
                    if (merged) sources.singleOrNull()?.title
                    else sources.getOrNull(index ?: 0)?.title
                }?.takeIf { it.isNotBlank() }
                val format = tracks?.selectedAudioLabel()
                trackSubtitle.text = listOfNotNull(source, format, tracks?.let { with(dev.brahmkshatriya.echo.ui.player.quality.FormatUtils) { it.sampleRateLabel() } }).distinct().joinToString(" · ")
                    .ifBlank { details.firstOrNull() ?: getString(R.string.unknown_quality) }
                trackSubtitle.contentDescription = details.joinToString(", ").ifBlank { trackSubtitle.text.toString() }
            }
        }
    }

    private val likeListener = CheckBoxListener { viewModel.likeCurrent(it) }
    private val miniLikeListener = CheckBoxListener { viewModel.likeCurrent(it) }

    private var paletteMotion: android.animation.ValueAnimator? = null
    private var paletteRequest: Job? = null
    private var artworkBackdrop: NeptuneArtworkBackdrop? = null
    private var lastAnimatedMedia: String? = null

    override fun onStop() {
        // Settle finite UI work once; never keep an interpolating palette in background.
        paletteMotion?.end()
        paletteMotion = null
        artworkBackdrop?.settle()
        super.onStop()
    }

    override fun onDestroyView() {
        updateBackdropMotion(forcePause = true)
        backdropRunning = null
        binding?.playerView?.player = null
        backgroundPlayer?.release()
        backgroundPlayer = null
        oldBg = null
        paletteMotion?.cancel()
        paletteMotion = null
        paletteRequest?.cancel()
        paletteRequest = null
        artworkBackdrop?.dispose()
        artworkBackdrop = null
        adapter.currentDrawableListener = null
        uiViewModel.playerVisualColors.value = null
        lastAnimatedMedia = null
        backgroundMotion?.dispose()
        backgroundMotion = null
        activity?.hideSystemUi(false)
        super.onDestroyView()
    }

    private fun configureColors() {
        val context = requireContext()
        val binding = binding ?: return
        val monet = context.isMaterialYouEnabled()
        val dynamic = !monet && context.isDynamic()
        val backdrop = NeptuneArtworkBackdrop(binding.bgImage)
        artworkBackdrop = backdrop

        fun shape(view: View, radius: Int): GradientDrawable {
            // Own this shape directly; applying a translucent tint over an
            // already translucent ripple multiplies its alpha on some OEMs.
            val result = GradientDrawable().apply { cornerRadius = radius.dpToPx(context).toFloat() }
            view.backgroundTintList = null
            view.background = result
            return result
        }
        val qualityShape = shape(binding.playerControls.trackSubtitle, 24)
        val timelineShape = shape(binding.playerControls.neptuneTimeline, 22)
        val headingShape = shape(binding.expandedToolbar.heading, 24)
        val headerSurfaces = listOf(binding.expandedToolbar.collapsePlayer,
            binding.expandedToolbar.playerOptions).map { button ->
            button.backgroundTintList = null
            button.supportBackgroundTintList = null
            val fill = GradientDrawable().apply { this.shape = GradientDrawable.OVAL }
            val mask = GradientDrawable().apply {
                this.shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
            val ripple = RippleDrawable(ColorStateList.valueOf(Color.TRANSPARENT), fill, mask)
            button.background = ripple
            fill to ripple
        }

        fun requestColors(drawable: Drawable?) {
            paletteRequest?.cancel()
            if (!dynamic || drawable == null) {
                uiViewModel.playerColors.value = if (monet) context.defaultPlayerColors() else null
                return
            }
            // Draw only a tiny sample on the main thread. Palette extraction
            // runs off-main and the old displayed palette stays in place.
            val sample = runCatching { drawable.toBitmap(96, 96) }.getOrNull()
            val mediaId = viewModel.playerState.current.value?.mediaItem?.mediaId
            paletteRequest = viewLifecycleOwner.lifecycleScope.launch {
                val result = withContext(Dispatchers.Default) {
                    runCatching { context.getColorsFrom(sample) }.getOrNull()
                }
                if (this@PlayerFragment.binding === binding &&
                    viewModel.playerState.current.value?.mediaItem?.mediaId == mediaId) {
                    uiViewModel.playerColors.value = result
                }
            }
        }

        // Re-seed from the current theme on recreation, not the last rendered
        // frame from the previous Activity. An artwork update may then retarget.
        uiViewModel.playerVisualColors.value = null
        uiViewModel.playerColors.value = if (monet) context.defaultPlayerColors() else null
        var last: Drawable? = uiViewModel.playerDrawable.value
            .takeIf { viewModel.playerState.current.value != null }
        uiViewModel.playerDrawable.value = last
        requestColors(last)
        backdrop.submit(if (context.showBackground()) last else null)
        viewLifecycleOwner.observe(viewModel.playerState.current) { adapter.onCurrentUpdated() }
        adapter.currentDrawableListener = { drawable ->
            if (this@PlayerFragment.binding === binding && last !== drawable) {
                last = drawable
                uiViewModel.playerDrawable.value = drawable
                requestColors(drawable)
                backdrop.submit(if (context.showBackground()) drawable else null)
            }
        }

        var renderedColors: PlayerColors? = null
        fun render(colors: PlayerColors) {
            if (this@PlayerFragment.binding !== binding || renderedColors == colors) return
            renderedColors = colors
            uiViewModel.playerVisualColors.value = colors
            adapter.onColorsUpdated()

            binding.run {
                val color = if (dynamic && !context.isAmoled()) colors.accent else colors.background
                root.setBackgroundColor(color)
                val state = ColorStateList.valueOf(colors.background)
                bgGradient.imageTintList = state
                bgCollapsed.backgroundTintList = state
                expandedToolbar.run {
                    heading.setTextColor(colors.onBackground)
                    originLabel.setTextColor(colors.onBackground)
                    collapsePlayer.imageTintList = ColorStateList.valueOf(colors.onBackground)
                    playerOptions.imageTintList = ColorStateList.valueOf(colors.onBackground)
                    headingShape.setColor(ColorUtils.setAlphaComponent(colors.background, 96))
                    headerSurfaces.forEach { (fill, ripple) ->
                        fill.setColor(ColorUtils.setAlphaComponent(colors.onBackground, 33))
                        ripple.setColor(ColorStateList.valueOf(
                            ColorUtils.setAlphaComponent(colors.onBackground, 44)))
                    }
                }
            }

            binding.playerCollapsedContainer.run {
                collapsedPlayingIndicator.setIndicatorColor(colors.accent)
                orbit.accent = colors.accent
                val foreground = ColorStateList.valueOf(colors.onBackground)
                miniClose.iconTint = foreground
                miniClose.backgroundTintList = ColorStateList.valueOf(
                    ColorUtils.setAlphaComponent(colors.onBackground, 28))
                miniHeart.buttonTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(colors.onAccent, colors.onBackground))
                miniHeart.backgroundTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(colors.accent, ColorUtils.setAlphaComponent(colors.onBackground, 28)))
            }

            binding.playerControls.run {
                wave.accent = colors.accent
                bloom.accent = colors.accent
                val neutral = ColorUtils.setAlphaComponent(colors.onBackground, 33)
                fun states(state: Int, active: Int, idle: Int) = ColorStateList(
                    arrayOf(intArrayOf(state), intArrayOf()), intArrayOf(active, idle)
                )
                val checked = android.R.attr.state_checked
                val selected = android.R.attr.state_selected
                trackShuffle.backgroundTintList = states(checked, colors.accent, neutral)
                trackShuffle.buttonTintList = states(checked, colors.onAccent, colors.onBackground)
                trackRepeat.backgroundTintList = states(selected, colors.accent, neutral)
                trackRepeat.iconTint = states(selected, colors.onAccent, colors.onBackground)
                listOf(trackPrevious, trackNext).forEach {
                    it.backgroundTintList = ColorStateList.valueOf(neutral)
                    it.iconTint = states(android.R.attr.state_enabled, colors.onBackground,
                        ColorUtils.setAlphaComponent(colors.onBackground, 105))
                }
                trackPlayPause.buttonTintList = ColorStateList.valueOf(colors.onAccent)
                seekBar.thumbTintList = ColorStateList.valueOf(colors.accent)
                trackSubtitle.setTextColor(colors.onBackground)
                trackSubtitle.compoundDrawableTintList = ColorStateList.valueOf(colors.onBackground)
                // Both themes use exactly the same glass treatment: the
                // foreground color supplies only a low-alpha fill and stroke.
                qualityShape.setColor(ColorUtils.setAlphaComponent(colors.onBackground, 21))
                qualityShape.setStroke(1.dpToPx(context),
                    ColorUtils.setAlphaComponent(colors.onBackground, 56))
                timelineShape.setColor(ColorUtils.setAlphaComponent(colors.background, 71))
                trackHeart.backgroundTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(colors.accent, ColorUtils.setAlphaComponent(colors.onBackground, 32))
                )
                trackHeart.buttonTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(colors.onAccent, colors.onBackground)
                )
                trackCurrentTime.setTextColor(colors.onBackground)
                trackTotalTime.setTextColor(colors.onBackground)
                trackTitle.setTextColor(colors.onBackground)
                trackArtist.setTextColor(colors.onBackground)
            }
        }

        // The wallpaper palette itself is never replaced by artwork colors.
        // Set the filter once per themed view; only the texture changes in Monet.
        val initial = context.resolvePlayerColors(uiViewModel.playerColors.value)
        if (monet) runCatching { binding.bgImage.colorFilter = initial.materialYouBlurFilter() }
            .onFailure { binding.bgImage.clearColorFilter() }
        else binding.bgImage.clearColorFilter()
        render(initial)
        viewLifecycleOwner.observe(uiViewModel.playerColors) { targetColors ->
            if (this@PlayerFragment.binding !== binding) return@observe
            if (!monet && targetColors != null && context.isPlayerColor() && dynamic) {
                val trackId = viewModel.playerState.current.value?.track?.id
                if (trackId != null && uiViewModel.currentAppColor != trackId) {
                    uiViewModel.currentAppColor = trackId
                    requireActivity().recreate()
                    return@observe
                }
            }
            val target = context.resolvePlayerColors(targetColors)
            val from = uiViewModel.playerVisualColors.value ?: target
            paletteMotion?.cancel()
            paletteMotion = null
            if (from != target && binding.root.isAttachedToWindow && binding.root.isShown &&
                binding.root.windowVisibility == View.VISIBLE && isResumed && binding.root.motionEnabled()) {
                paletteMotion = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = context.motionMs(420L)
                    interpolator = FluidCurve(.90f)
                    addUpdateListener { render(from.blendTo(target, it.animatedValue as Float)) }
                    start()
                }
            } else render(target)
        }
    }

    private fun FragmentPlayerBinding.applyCurrent(item: MediaItem) {
        val track = item.track
        val extId = item.extensionId
        val changed = lastAnimatedMedia != null && lastAnimatedMedia != item.mediaId
        lastAnimatedMedia = item.mediaId
        playerCollapsedContainer.run {
            if (orbit.tag != item.mediaId) {
                orbit.positionMs = 0L
                orbit.tag = item.mediaId
            }
            miniLikeListener.enabled = false
            miniHeart.isChecked = item.isLiked
            miniLikeListener.enabled = true
        }
        expandedToolbar.run {
            // Queue context takes precedence over album metadata and the like flag.
            val origin = item.context
            val label = when (origin) {
                null, is dev.brahmkshatriya.echo.common.models.Track -> root.context.getString(R.string.single)
                else -> origin.title
            }
            heading.setText(if (label.isBlank()) R.string.neptune_now else R.string.neptune_from)
            heading.isSelected = true
            originLabel.text = label
            originLabel.isVisible = label.isNotBlank()
            originLabel.isSelected = true
            playerOptions.setOnClickListener { onMoreClicked(item) }
        }
        playerControls.run {
            if (wave.tag != item.mediaId) {
                wave.tag = item.mediaId
                wave.resetBuffered()
            }
            trackTitle.text = track.title
            trackTitle.marquee()
            val artists = track.artists
            val artistNames = artists.joinToString(", ") { it.name }
            val span = SpannableString(artistNames)

            artists.forEach { artist ->
                val start = artistNames.indexOf(artist.name)
                val end = start + artist.name.length
                val clickableSpan = SimpleItemSpan(trackArtist.context) {
                    openItem(extId, artist, trackArtist)
                }
                runCatching {
                    span.setSpan(
                        clickableSpan, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }

            trackArtist.text = span
            trackArtist.movementMethod = LinkMovementMethod.getInstance()
            if (changed) listOf(trackTitle, trackArtist).forEach { label ->
                label.animate().cancel()
                if (label.motionEnabled() && label.isShown) {
                    label.alpha = .55f
                    label.translationY = 5.dpToPx(label.context).toFloat()
                    label.animate().alpha(1f).translationY(0f).setDuration(label.context.motionMs(340L))
                        .setInterpolator(FluidCurve(.90f)).start()
                } else { label.alpha = 1f; label.translationY = 0f }
            }
            likeListener.enabled = false
            trackHeart.isChecked = item.isLiked
            likeListener.enabled = true
            viewLifecycleOwner.lifecycleScope.launch {
                val isTrackClient = viewModel.isLikeClient(item.extensionId)
                if (viewModel.playerState.current.value?.mediaItem?.mediaId != item.mediaId) return@launch
                trackHeart.isVisible = isTrackClient
                this@applyCurrent.playerCollapsedContainer.miniHeart.isVisible = isTrackClient
            }
        }
    }

    private fun openItem(extension: String, item: EchoMediaItem, source: View) {
        requireActivity().openFragment<MediaFragment>(
            source, MediaFragment.getBundle(extension, item, false)
        )
    }

    private fun onMoreClicked(item: MediaItem) {
        val manager = requireActivity().supportFragmentManager
        if (manager.isStateSaved || manager.findFragmentByTag("neptune_media_more") != null) return
        MediaMoreBottomSheet.newInstance(
            R.id.navHostFragment, item.extensionId, item.track, item.isLoaded, true,
            anchor = binding?.expandedToolbar?.playerOptions
        ).showNow(manager, "neptune_media_more")
    }

    private fun Player?.hasVideo() =
        this?.currentTracks?.groups.orEmpty().any { it.type == C.TRACK_TYPE_VIDEO }

    private fun applyVideoVisibility(visible: Boolean) {
        binding?.playerView?.isVisible = visible
        binding?.bgImage?.let { image ->
            if (image.isVisible == visible) {
                image.isVisible = !visible
                backdropRunning = null
            }
        }
        updateBackdropMotion()
        if (requireContext().isLandscape()) return
        binding?.playerControls?.trackCoverPlaceHolder?.isVisible = visible
        adapter.updatePlayerVisibility(visible)
    }

    private var oldBg: Streamable.Media.Background? = null
    private var backgroundPlayer: Player? = null

    @OptIn(UnstableApi::class)
    private fun applyPlayer() {
        val mainPlayer = viewModel.browser.value
        val background = viewModel.playerState.current.value?.mediaItem?.background
        val visible = if (mainPlayer.hasVideo()) {
            binding?.playerView?.player = mainPlayer
            binding?.playerView?.resizeMode = RESIZE_MODE_FIT
            backgroundPlayer?.release()
            backgroundPlayer = null
            true
        } else if (background != null) {
            if (oldBg != background || backgroundPlayer == null) {
                oldBg = background
                backgroundPlayer?.release()
                backgroundPlayer = getPlayer(requireContext(), viewModel.cache, background)
            }
            binding?.playerView?.player = backgroundPlayer
            binding?.playerView?.resizeMode = RESIZE_MODE_ZOOM
            true
        } else {
            backgroundPlayer?.release()
            backgroundPlayer = null
            binding?.playerView?.player = null
            false
        }
        applyVideoVisibility(visible)
    }

    @OptIn(UnstableApi::class)
    private fun configureBackgroundPlayerView() {
        binding?.playerView?.subtitleView?.setStyle(
            CaptionStyleCompat(
                Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT,
                EDGE_TYPE_OUTLINE, Color.BLACK, null
            )
        )
        observe(viewModel.serverAndTracks) { applyPlayer() }
    }

    companion object {
        private fun Context.showBackground() = getSettings().showBackground()
        const val DYNAMIC_PLAYER = "dynamic_player"
        const val PLAYER_COLOR = "player_app_color"
        fun Context.isDynamic() =
            getSettings().getBoolean(DYNAMIC_PLAYER, true)

        private fun Context.isPlayerColor() =
            getSettings().getBoolean(PLAYER_COLOR, false)

        @OptIn(UnstableApi::class)
        fun getPlayer(
            context: Context, cache: SimpleCache, video: Streamable.Media.Background,
        ): ExoPlayer {
            val cacheFactory = CacheDataSource
                .Factory().setCache(cache)
                .setUpstreamDataSourceFactory(
                    DefaultHttpDataSource.Factory()
                        .setDefaultRequestProperties(video.request.headers)
                )
            val factory = DefaultMediaSourceFactory(context)
                .setDataSourceFactory(cacheFactory)
            val player = ExoPlayer.Builder(context).setMediaSourceFactory(factory).build()
            player.setMediaItem(MediaItem.fromUri(video.request.url.toUri()))
            player.repeatMode = REPEAT_MODE_ONE
            player.volume = 0f
            player.prepare()
            player.play()
            return player
        }
    }
}