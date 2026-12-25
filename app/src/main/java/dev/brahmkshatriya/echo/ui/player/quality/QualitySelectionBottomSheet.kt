package dev.brahmkshatriya.echo.ui.player.quality

import android.annotation.SuppressLint
import android.app.Dialog
import android.graphics.Rect
import android.view.animation.PathInterpolator
import androidx.core.view.doOnPreDraw
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetBehavior
import dev.brahmkshatriya.echo.ui.player.motionEnabled
import dev.brahmkshatriya.echo.ui.player.motionMs
import dev.brahmkshatriya.echo.ui.player.pressMotion
import java.lang.ref.WeakReference
import android.os.Bundle
import android.text.TextUtils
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
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.databinding.DialogPlayerQualitySelectionBinding
import dev.brahmkshatriya.echo.playback.MediaItemUtils.backgroundIndex
import dev.brahmkshatriya.echo.playback.MediaItemUtils.serverIndex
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

class QualitySelectionBottomSheet : BottomSheetDialogFragment() {
    var binding by autoCleared<DialogPlayerQualitySelectionBinding>()
    private val viewModel by activityViewModel<PlayerViewModel>()

    private var anchorView: WeakReference<View>? = null
    private var panel: View? = null
    private var closing = false

    companion object {
        private const val ANCHOR = "neptune_quality_anchor"
        private fun bounds(view: View): Rect? {
            if (!view.isShown || view.width == 0 || view.height == 0) return null
            val point = IntArray(2)
            view.getLocationOnScreen(point)
            return Rect(point[0], point[1], point[0] + view.width, point[1] + view.height)
        }

        fun fromAnchor(view: View) = QualitySelectionBottomSheet().apply {
            anchorView = WeakReference(view)
            bounds(view)?.let { rectangle ->
                arguments = Bundle().apply {
                    putIntArray(ANCHOR, intArrayOf(rectangle.left, rectangle.top, rectangle.right, rectangle.bottom))
                }
            }
        }
    }

    private fun anchorBounds(): Rect? {
        anchorView?.get()?.let { bounds(it)?.let { rect -> return rect } }
        return arguments?.getIntArray(ANCHOR)?.takeIf { it.size == 4 }
            ?.let { Rect(it[0], it[1], it[2], it[3]) }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        object : BottomSheetDialog(requireContext(), theme) {
            override fun cancel() {
                if (closing || !isShowing) {
                    if (!closing) super.cancel()
                } else this@QualitySelectionBottomSheet.dismiss()
            }
        }

    override fun onStart() {
        if (anchorView?.get()?.motionEnabled() == true) dialog?.window?.setWindowAnimations(0)
        super.onStart()
        val sheetDialog = dialog as? BottomSheetDialog ?: return
        val sheet = sheetDialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) ?: return
        if (!sheet.motionEnabled() || anchorView?.get() == null || anchorBounds() == null) return
        panel = sheet
        sheetDialog.window?.setWindowAnimations(0)
        sheetDialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        // Disabling native swipe avoids a conflicting second close animation; Back, X and outside tap are supported.
        sheetDialog.behavior.isDraggable = false
        (sheet.parent as? ViewGroup)?.clipChildren = false
        sheet.doOnPreDraw {
            if (closing || !applyAnchor(sheet)) return@doOnPreDraw
            sheet.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f)
                .setDuration(sheet.context.motionMs(420))
                .setInterpolator(PathInterpolator(.18f, .8f, .25f, 1f)).start()
        }
    }

    private fun applyAnchor(sheet: View): Boolean {
        val anchor = anchorBounds() ?: return false
        if (sheet.width <= 0 || sheet.height <= 0) return false
        // getLocationOnScreen includes current translation: temporarily reset our transform.
        sheet.pivotX = 0f
        sheet.pivotY = 0f
        sheet.translationX = 0f
        sheet.translationY = 0f
        sheet.scaleX = 1f
        sheet.scaleY = 1f
        val origin = IntArray(2)
        sheet.getLocationOnScreen(origin)
        sheet.translationX = (anchor.left - origin[0]).toFloat()
        sheet.translationY = (anchor.top - origin[1]).toFloat()
        sheet.scaleX = (anchor.width().toFloat() / sheet.width).coerceIn(.03f, 1f)
        sheet.scaleY = (anchor.height().toFloat() / sheet.height).coerceIn(.03f, 1f)
        return true
    }

    override fun dismiss() = close()

    private fun finishClose(after: (() -> Unit)?) {
        super.dismissAllowingStateLoss()
        after?.invoke()
    }

    private fun close(after: (() -> Unit)? = null) {
        if (closing) return
        closing = true
        val sheet = panel
        if (sheet == null || !sheet.isAttachedToWindow || !sheet.motionEnabled()) {
            finishClose(after)
            return
        }
        sheet.animate().cancel()
        val x = sheet.translationX
        val y = sheet.translationY
        val sx = sheet.scaleX
        val sy = sheet.scaleY
        if (!applyAnchor(sheet)) {
            finishClose(after)
            return
        }
        val endX = sheet.translationX
        val endY = sheet.translationY
        val endSX = sheet.scaleX
        val endSY = sheet.scaleY
        sheet.translationX = x
        sheet.translationY = y
        sheet.scaleX = sx
        sheet.scaleY = sy
        sheet.animate().translationX(endX).translationY(endY).scaleX(endSX).scaleY(endSY)
            .setDuration(sheet.context.motionMs(300))
            .setInterpolator(PathInterpolator(.4f, 0f, .65f, 1f))
            .withEndAction {
                finishClose(after)
            }.start()
    }

    override fun onDestroyView() {
        panel?.animate()?.cancel()
        panel = null
        super.onDestroyView()
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?,
    ): View {
        binding = DialogPlayerQualitySelectionBinding.inflate(inflater, container, false)
        return binding.root
    }

    @SuppressLint("NotifyDataSetChanged")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.topAppBar.setNavigationOnClickListener { dismiss() }
        binding.topAppBar.setOnMenuItemClickListener {
            val activity = requireActivity()
            close { if (!activity.isFinishing && !activity.isDestroyed) activity.openFragment<SettingsPlayerFragment>() }
            true
        }

        observe(viewModel.buffering) {
            binding.progressIndicator.isVisible = it
        }
        observe(viewModel.playerState.current) { current ->
            val item = current?.mediaItem ?: return@observe
            val track = item.track
            binding.run {
                applyChips(
                    item.serverWithDownloads(requireContext()),
                    streamableServer, streamableServerGroup, item.serverIndex
                ) {
                    it ?: return@applyChips
                    viewModel.changeServer(it)
                }
                streamableServer.isVisible = true
                streamableServerGroup.isVisible = true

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

        observe(viewModel.serverAndTracks) { (tracks, server, index) ->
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

            val onClick: Chip.(Pair<Tracks.Group, Int>?) -> Unit = {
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
    }

    @OptIn(UnstableApi::class)
    private fun applyChips(
        groups: List<Tracks.Group>?,
        textView: TextView,
        chipGroup: ChipGroup,
        onClick: Chip.(Pair<Tracks.Group, Int>?) -> Unit,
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
        chipGroup: ChipGroup,
        selected: Int?,
        onClick: Chip.(Streamable?) -> Unit,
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
        chipGroup: ChipGroup,
        selected: Int?,
        onClick: Chip.(T) -> Unit,
        text: (T) -> String,
    ) {
        val visible = list.size > 1
        textView.isVisible = visible
        chipGroup.apply {
            isVisible = visible
            removeAllViews()
            list.forEachIndexed { index, t ->
                val chip = Chip(context)
                chip.text = text(t)
                chip.ellipsize = TextUtils.TruncateAt.MIDDLE
                chip.isCheckable = true
                chip.pressMotion()
                addView(chip)
                if (index == selected) check(chip.id)
                chip.setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) onClick(chip, t)
                }
            }
        }
    }
}