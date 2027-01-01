package dev.brahmkshatriya.echo.ui.player.quality

import android.annotation.SuppressLint
import dev.brahmkshatriya.echo.utils.ui.NeptunePageMotion
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.core.widget.NestedScrollView
import android.animation.ValueAnimator
import androidx.core.graphics.ColorUtils
import dev.brahmkshatriya.echo.ui.player.FluidCurve
import dev.brahmkshatriya.echo.ui.player.motionMs
import dev.brahmkshatriya.echo.ui.player.neptuneHaptic
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.slider.Slider
import android.widget.LinearLayout
import kotlin.math.roundToInt
import dev.brahmkshatriya.echo.playback.cast.NeptuneCastUi
import dev.brahmkshatriya.echo.MainActivity.Companion.isAmoled
import dev.brahmkshatriya.echo.MainActivity.Companion.isMaterialYouEnabled
import android.content.res.Configuration
import dev.brahmkshatriya.echo.ui.player.NeptuneAnchoredDialogFragment
import dev.brahmkshatriya.echo.ui.player.pressMotion
import dev.brahmkshatriya.echo.ui.player.motionEnabled
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.core.view.isVisible
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.databinding.DialogPlayerQualitySelectionBinding
import dev.brahmkshatriya.echo.playback.MediaItemUtils.backgroundIndex
import dev.brahmkshatriya.echo.playback.MediaItemUtils.serverIndex
import dev.brahmkshatriya.echo.playback.MediaItemUtils.sourceIndex
import dev.brahmkshatriya.echo.playback.MediaItemUtils.serverWithDownloads
import dev.brahmkshatriya.echo.playback.MediaItemUtils.subtitleIndex
import dev.brahmkshatriya.echo.playback.MediaItemUtils.track
import dev.brahmkshatriya.echo.ui.common.FragmentUtils.openFragment
import dev.brahmkshatriya.echo.ui.player.PlayerViewModel
import dev.brahmkshatriya.echo.ui.player.quality.FormatUtils.getDetails
import dev.brahmkshatriya.echo.ui.player.quality.FormatUtils.getSelected
import dev.brahmkshatriya.echo.ui.player.quality.FormatUtils.toAudioDetails
import dev.brahmkshatriya.echo.ui.player.quality.FormatUtils.toSubtitleDetails
import dev.brahmkshatriya.echo.ui.player.quality.FormatUtils.toVideoDetails
import dev.brahmkshatriya.echo.ui.settings.SettingsPlayerFragment
import dev.brahmkshatriya.echo.utils.ContextUtils.observe
import dev.brahmkshatriya.echo.utils.ui.AutoClearedValue.Companion.autoCleared
import org.koin.androidx.viewmodel.ext.android.activityViewModel

class QualitySelectionBottomSheet : NeptuneAnchoredDialogFragment() {
    var binding by autoCleared<DialogPlayerQualitySelectionBinding>()
    private val viewModel by activityViewModel<PlayerViewModel>()
    private val handler = Handler(Looper.getMainLooper())
    private var touchingVolume = false
    private var volumeAnimation: ValueAnimator? = null
    private var desiredVolume = -1
    private var lastDeviceName: String? = null

    private class ChoiceState(
        val options: List<*>,
        val labels: List<String>,
        var selected: Int?,
        var onChoose: (MaterialButton, Int) -> Unit,
        var motion: ValueAnimator? = null
    )
    private val volumePoll = object : Runnable {
        override fun run() {
            if (!isAdded || view == null) return
            refreshOutput()
            handler.postDelayed(this, 350)
        }
    }

    override fun onStart() {
        super.onStart()
        handler.removeCallbacks(volumePoll)
        handler.post(volumePoll)
    }

    override fun onStop() {
        handler.removeCallbacks(volumePoll)
        listOf(binding.streamableServerGroup, binding.streamableSourceGroup,
            binding.streamableBackgroundGroup, binding.streamableSubtitleGroup,
            binding.trackAudiosGroup, binding.trackVideosGroup, binding.trackSubtitlesGroup)
            .forEach { (it.tag as? ChoiceState)?.motion?.end() }
        volumeAnimation?.cancel()
        volumeAnimation = null
        touchingVolume = false
        desiredVolume = -1
        super.onStop()
    }

    private fun refreshOutput(animate: Boolean = true) {
        val ctx = context ?: return
        val name = NeptuneCastUi.outputName(ctx)
        if (lastDeviceName != name) {
            binding.outputName.text = name
            lastDeviceName = name
        }
        val value = NeptuneCastUi.volumePercent(ctx)
        if (touchingVolume || desiredVolume == value) return
        desiredVolume = value
        volumeAnimation?.cancel()
        if (!animate || !binding.volumeSlider.isShown || !binding.volumeSlider.motionEnabled()) {
            binding.volumeSlider.value = value.toFloat()
            binding.volumePercent.text = "$value%"
        } else {
            volumeAnimation = ValueAnimator.ofFloat(binding.volumeSlider.value, value.toFloat()).apply {
                duration = ctx.motionMs(180L)
                interpolator = FluidCurve(.90f)
                addUpdateListener {
                    val current = (it.animatedValue as Float).coerceIn(0f, 100f)
                    binding.volumeSlider.value = current
                    binding.volumePercent.text = "${current.roundToInt()}%"
                }
                start()
            }
        }
    }

    companion object {
        fun fromAnchor(view: View) = QualitySelectionBottomSheet().apply { setAnchor(view) }
    }

    override fun createPanelView(inflater: LayoutInflater, parent: ViewGroup): View {
        binding = DialogPlayerQualitySelectionBinding.inflate(inflater, parent, false)
        val scroll = binding.qualityScroll
        val fade = binding.qualityBottomFade
        val surface = MaterialColors.getColor(binding.root, R.attr.neptunePopupSurface, Color.BLACK)
        // No fixed violet/black band: the edge belongs to the exact panel surface,
        // in light, dark, Monet and AMOLED. It vanishes when the last card fits.
        fade.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(ColorUtils.setAlphaComponent(surface, 0), surface))
        fun refreshEdge() { fade.isVisible = scroll.canScrollVertically(1) }
        scroll.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { _, _, _, _, _ ->
            refreshEdge()
        })
        scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refreshEdge() }
        binding.qualityScrollContent.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            refreshEdge()
        }
        return binding.root
    }

    @SuppressLint("NotifyDataSetChanged")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        desiredVolume = -1
        lastDeviceName = null
        binding.topAppBar.setNavigationOnClickListener { dismiss() }
        val activity = requireActivity()
        binding.outputDevice.pressMotion()
        binding.castButton.pressMotion()
        binding.outputDevice.setOnClickListener {
            dismissThen { NeptuneCastUi.showOutputSwitcher(activity) }
        }
        binding.castButton.setOnClickListener {
            dismissThen { NeptuneCastUi.showCastPicker(activity) }
        }
        binding.volumeSlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                volumeAnimation?.cancel()
                desiredVolume = value.roundToInt()
                binding.volumePercent.text = "$desiredVolume%"
                NeptuneCastUi.setVolumePercent(activity, desiredVolume)
            }
        }
        binding.volumeSlider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                touchingVolume = true
                volumeAnimation?.cancel()
                slider.neptuneHaptic()
            }
            override fun onStopTrackingTouch(slider: Slider) {
                touchingVolume = false
                desiredVolume = -1
                refreshOutput()
            }
        })
        refreshOutput(false)
        binding.topAppBar.setOnMenuItemClickListener {
            val activity = requireActivity()
            val origin = NeptunePageMotion.captureActivation(
                binding.topAppBar.findViewById<View>(it.itemId) ?: binding.topAppBar)
            dismissThen {
                if (!activity.isFinishing && !activity.isDestroyed)
                    activity.openFragment<SettingsPlayerFragment>(activation = origin)
            }
            true
        }

        observe(viewModel.buffering) {
            binding.progressIndicator.visibility = if (it) View.VISIBLE else View.INVISIBLE
        }
        fun renderCurrent(current: dev.brahmkshatriya.echo.playback.PlayerState.Current?) {
            val item = current?.mediaItem ?: return
            val track = item.track
            binding.run {
                applyChips(
                    item.serverWithDownloads(requireContext()),
                    streamableServer, streamableServerGroup, item.serverIndex
                ) {
                    it ?: return@applyChips
                    viewModel.changeServer(it)
                }

                applyChips(
                    listOf(null, *track.backgrounds.toTypedArray()), streamableBackgrounds,
                    streamableBackgroundGroup, item.backgroundIndex + 1
                ) {
                    viewModel.changeBackground(it)
                }

                applyChips(
                    listOf(null, *track.subtitles.toTypedArray()), streamableSubtitles,
                    streamableSubtitleGroup, item.subtitleIndex + 1
                ) {
                    viewModel.changeSubtitle(it)
                }
            }
        }

        fun renderTracks(data: Triple<Tracks?, Streamable.Media.Server?, Int?>) {
            val (tracks, server, index) = data
            val list = if (server != null && !server.merged) server.sources else listOf()
            binding.run {
                applyChips(
                    list, streamableSource, streamableSourceGroup, index,
                    { viewModel.changeCurrentSource(list.indexOf(it)) }) {
                    it.title ?: getString(R.string.quality_x, it.quality)
                }
            }
            val details = tracks?.getDetails(requireContext(), server, index)?.joinToString("\n")
            binding.streamableInfo.text = details
            binding.streamableInfo.isVisible = !details.isNullOrBlank()

            val audios = tracks?.groups?.filter { it.type == C.TRACK_TYPE_AUDIO }
            val videos = tracks?.groups?.filter { it.type == C.TRACK_TYPE_VIDEO }
            val subtitles = tracks?.groups?.filter { it.type == C.TRACK_TYPE_TEXT }

            val onClick: MaterialButton.(Pair<Tracks.Group, Int>?) -> Unit = {
                val trackGroup = it!!.first.mediaTrackGroup
                viewModel.changeTrackSelection(trackGroup, it.second)
            }

            binding.run {
                applyChips(audios, trackAudios, trackAudiosGroup, onClick) {
                    it.toAudioDetails()
                }
                applyChips(videos, trackVideos, trackVideosGroup, onClick) {
                    it.toVideoDetails()
                }
                applyChips(subtitles, trackSubtitles, trackSubtitlesGroup, onClick) {
                    it.toSubtitleDetails()
                }
            }
        }
        val current = viewModel.playerState.current.value
        renderCurrent(current)
        renderTracks(Triple(viewModel.tracksFlow.value,
            viewModel.playerState.servers[current?.mediaItem?.mediaId]?.getOrNull(),
            current?.mediaItem?.sourceIndex))
        observe(viewModel.playerState.current) { renderCurrent(it) }
        observe(viewModel.serverAndTracks) {
            if (it.first != null || it.second != null || it.third != null ||
                viewModel.playerState.current.value == null) renderTracks(it)
        }
    }

    @OptIn(UnstableApi::class)
    private fun applyChips(
        groups: List<Tracks.Group>?,
        textView: TextView,
        chipGroup: LinearLayout,
        onClick: MaterialButton.(Pair<Tracks.Group, Int>?) -> Unit,
        text: (Format) -> String,
    ) {
        val (trackGroups, select) = groups.orEmpty().getSelected()
        applyChips(trackGroups, textView, chipGroup, select, onClick) {
            val format = it.first.getTrackFormat(it.second)
            text(format)
        }
    }

    private fun applyChips(
        streamables: List<Streamable?>,
        textView: TextView,
        chipGroup: LinearLayout,
        selected: Int?,
        onClick: MaterialButton.(Streamable?) -> Unit,
    ) {
        val context = chipGroup.context
        applyChips(streamables, textView, chipGroup, selected, onClick) {
            it?.let {
                it.title ?: when (it.type) {
                    Streamable.MediaType.Subtitle -> context.getString(R.string.unknown)
                    else -> context.getString(R.string.quality_x, it.quality)
                }
            } ?: context.getString(R.string.off)
        }
    }

    private fun <T> applyChips(
        list: List<T>,
        textView: TextView,
        chipGroup: LinearLayout,
        selected: Int?,
        onClick: MaterialButton.(T) -> Unit,
        text: (T) -> String,
    ) {
        val visible = list.size > 1 ||
            (textView.id in listOf(R.id.streamable_server, R.id.streamableSource) && list.isNotEmpty())
        (textView.parent as View).isVisible = visible
        if (!visible) {
            (chipGroup.tag as? ChoiceState)?.motion?.cancel()
            chipGroup.tag = null
            chipGroup.removeAllViews()
            return
        }
        val ctx = chipGroup.context
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        // In Monet the unselected pills use the outer dialog surface, not
        // the card's higher-elevation fill. Keep the existing Neptune theme.
        val monet = ctx.isMaterialYouEnabled()
        val buttonRole = if (monet) R.attr.neptunePopupSurface else R.attr.neptunePopupButton
        val fallback = if (monet) {
            if (night && ctx.isAmoled()) R.color.neptune_popup_surface_amoled
            else R.color.neptune_popup_surface
        } else {
            if (night && ctx.isAmoled()) R.color.neptune_popup_button_amoled
            else R.color.neptune_popup_button
        }
        val neutral = MaterialColors.getColor(ctx, buttonRole, ContextCompat.getColor(ctx, fallback))
        val neutralText = MaterialColors.getColor(ctx, R.attr.neptunePopupText,
            ContextCompat.getColor(ctx, R.color.neptune_popup_text))
        val selectedBg = MaterialColors.getColor(chipGroup,
            com.google.android.material.R.attr.colorPrimaryContainer, neutral)
        val selectedText = MaterialColors.getColor(chipGroup,
            com.google.android.material.R.attr.colorOnPrimaryContainer, neutralText)
        val labels = list.map(text)
        val choose: (MaterialButton, Int) -> Unit = { button, index -> onClick(button, list[index]) }

        fun renderSelection(state: ChoiceState, selection: Int?, animate: Boolean) {
            state.motion?.cancel()
            state.motion = null
            state.selected = selection
            val rows = (0 until chipGroup.childCount).map { chipGroup.getChildAt(it) as MaterialButton }
            val fromBackgrounds = rows.map { it.backgroundTintList?.defaultColor ?: neutral }
            val fromTexts = rows.map { it.currentTextColor }
            rows.forEachIndexed { index, button -> button.isSelected = index == selection }
            fun frame(value: Float) {
                val p = value.coerceIn(0f, 1f)
                rows.forEachIndexed { index, button ->
                    val chosen = index == selection
                    val background = ColorUtils.blendARGB(fromBackgrounds[index],
                        if (chosen) selectedBg else neutral, p)
                    val foreground = ColorUtils.blendARGB(fromTexts[index],
                        if (chosen) selectedText else neutralText, p)
                    if (button.backgroundTintList?.defaultColor != background)
                        button.backgroundTintList = ColorStateList.valueOf(background)
                    if (button.currentTextColor != foreground) button.setTextColor(foreground)
                }
            }
            if (animate && chipGroup.isShown && chipGroup.motionEnabled()) {
                state.motion = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = chipGroup.context.motionMs(230L)
                    interpolator = FluidCurve(.90f)
                    addUpdateListener { frame(it.animatedValue as Float) }
                    start()
                }
            } else frame(1f)
        }

        // Reuse the same buttons when only the active quality/server changes.
        // No disappearing rows during the optimistic selection or provider response.
        val existing = chipGroup.tag as? ChoiceState
        if (existing != null && existing.options == list && existing.labels == labels) {
            existing.onChoose = choose
            if (existing.selected != selected) renderSelection(existing, selected, true)
            return
        }
        existing?.motion?.cancel()
        val state = ChoiceState(list.toList(), labels, selected, choose)
        chipGroup.tag = state
        chipGroup.removeAllViews()
        list.forEachIndexed { index, _ ->
            val button = layoutInflater.inflate(R.layout.neptune_quality_choice, chipGroup, false) as MaterialButton
            button.text = labels[index]
            button.isSelected = index == selected
            button.backgroundTintList = ColorStateList.valueOf(if (index == selected) selectedBg else neutral)
            button.setTextColor(if (index == selected) selectedText else neutralText)
            button.pressMotion()
            chipGroup.addView(button)
            button.setOnClickListener {
                if (index != state.selected) {
                    renderSelection(state, index, true)
                    state.onChoose(button, index)
                }
            }
        }
    }
}
