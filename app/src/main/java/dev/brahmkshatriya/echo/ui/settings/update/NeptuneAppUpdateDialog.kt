package dev.brahmkshatriya.echo.ui.settings.update

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.loadingindicator.LoadingIndicator
import dev.brahmkshatriya.echo.BuildConfig
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.ui.player.NeptuneAnchoredDialogFragment
import dev.brahmkshatriya.echo.ui.player.motionEnabled
import dev.brahmkshatriya.echo.ui.settings.update.NeptuneAppUpdateViewModel.State
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Available-release modal using Neptune's shared anchored spring reveal. */
class NeptuneAppUpdateDialog : NeptuneAnchoredDialogFragment() {
    private val model get() = NeptuneAppUpdateViewModel.from(requireActivity())
    private var title: TextView? = null
    private var description: TextView? = null
    private var notes: TextView? = null
    private var scroll: ScrollView? = null
    private var progress: LoadingIndicator? = null
    private var primary: MaterialButton? = null
    private var close: MaterialButton? = null
    private var releaseLink: TextView? = null
    private var renderedTag: String? = null

    override fun createPanelView(inflater: LayoutInflater, parent: ViewGroup): View {
        val ctx = inflater.context
        fun dp(value: Int) = (value * ctx.resources.displayMetrics.density).roundToInt()
        fun color(attr: Int) = MaterialColors.getColor(parent, attr)
        fun text(size: Float, bold: Boolean = false) = TextView(ctx).apply {
            textSize = size
            setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(16))
        }
        title = text(23f, true)
        root.addView(title, LinearLayout.LayoutParams(-1, -2))
        description = text(15f).apply {
            setPadding(0, dp(10), 0, dp(10))
            setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
        root.addView(description, LinearLayout.LayoutParams(-1, -2))

        progress = LoadingIndicator(ctx)
        root.addView(progress, LinearLayout.LayoutParams(dp(48), dp(48)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(8)
        })
        notes = text(15f).apply {
            setTextIsSelectable(true)
            setPadding(0, dp(4), 0, dp(8))
        }
        scroll = object : ScrollView(ctx) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maximum = (resources.displayMetrics.heightPixels * .43f).roundToInt()
                val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED)
                    maximum else minOf(maximum, MeasureSpec.getSize(heightMeasureSpec))
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST))
            }
        }.apply {
            isFillViewport = false
            addView(notes, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        releaseLink = text(14f, true).apply {
            setText(R.string.neptune_update_on_github)
            setTextColor(color(androidx.appcompat.R.attr.colorPrimary))
            minHeight = dp(44)
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(releaseLink, LinearLayout.LayoutParams(-1, -2))
        primary = MaterialButton(ctx).apply {
            cornerRadius = dp(24)
            minimumHeight = dp(50)
            setAllCaps(false)
        }
        root.addView(primary, LinearLayout.LayoutParams(-1, -2))
        close = MaterialButton(ctx).apply {
            cornerRadius = dp(24)
            backgroundTintList = ColorStateList.valueOf(color(com.google.android.material.R.attr.colorSurfaceContainerHigh))
            setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
            setAllCaps(false)
            setText(R.string.neptune_update_close)
            setOnClickListener { dismiss() }
        }
        root.addView(close, LinearLayout.LayoutParams(-1, -2))
        (model.state.value as? State.Available)?.let(::render)
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (model.state.value !is State.Available) {
            model.hide()
            dismissAllowingStateLoss()
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.state.collect { if (it is State.Available) render(it) else dismiss() }
            }
        }
    }

    private fun render(state: State.Available) {
        val heading = title ?: return
        val message = description ?: return
        val action = primary ?: return
        val indicator = progress ?: return
        action.visibility = View.GONE
        indicator.visibility = View.GONE
        scroll?.visibility = View.GONE
        releaseLink?.visibility = View.GONE
        message.text = ""
        val release = state.release
        heading.text = getString(R.string.neptune_update_available, release.tag)
        message.text = when {
            state.downloading -> getString(R.string.neptune_update_downloading)
            state.file != null -> getString(R.string.neptune_update_ready)
            state.error != null -> getString(R.string.neptune_update_download_failed) + "\n" + state.error
            else -> getString(R.string.neptune_update_available_summary, BuildConfig.VERSION_NAME)
        }
        if (renderedTag != release.tag) {
            renderedTag = release.tag
            notes?.text = formatNotes(release.body.ifBlank { getString(R.string.neptune_update_no_notes) })
            scroll?.scrollTo(0, 0)
        }
        scroll?.visibility = View.VISIBLE
        releaseLink?.visibility = View.VISIBLE
        releaseLink?.setOnClickListener {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.pageUrl))) }
        }
        if (state.downloading) {
            if (indicator.motionEnabled()) indicator.visibility = View.VISIBLE
        } else {
            action.visibility = View.VISIBLE
            if (state.file != null) {
                action.setText(R.string.neptune_update_install)
                action.setOnClickListener {
                    val activity = requireActivity()
                    model.hide()
                    dismissThen { model.install(activity) }
                }
            } else {
                action.setText(if (state.error == null) R.string.neptune_update_download else R.string.neptune_update_retry)
                action.setOnClickListener { model.download() }
            }
        }
    }

    // Render Markdown headings and bullets locally. All release-note lines are
    // retained; no network HTML, WebView, executable markup, or truncation.
    private fun formatNotes(markdown: String): CharSequence {
        val result = SpannableStringBuilder()
        val heading = Regex("""^(#{1,6})\s+(.+)$""")
        markdown.lineSequence().forEachIndexed { index, line ->
            if (index > 0) result.append('\n')
            val start = result.length
            val match = heading.matchEntire(line)
            val value = match?.groupValues?.get(2) ?: line.replaceFirst(Regex("""^(\s*)[-*+]\s+"""), "$1• ")
            result.append(value)
            if (match != null && result.length > start) {
                result.setSpan(StyleSpan(Typeface.BOLD), start, result.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                result.setSpan(RelativeSizeSpan(1.12f), start, result.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return result
    }

    override fun dismiss() {
        model.hide()
        super.dismiss()
    }

    override fun onDestroyView() {
        title = null
        description = null
        notes = null
        scroll = null
        progress = null
        primary = null
        close = null
        releaseLink = null
        renderedTag = null
        super.onDestroyView()
    }
}
