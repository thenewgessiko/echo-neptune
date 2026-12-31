package dev.brahmkshatriya.echo.ui.settings.update

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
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
    private var linkColor: Int = Color.GRAY
    private var mutedColor: Int = Color.GRAY

    override fun createPanelView(inflater: LayoutInflater, parent: ViewGroup): View {
        val ctx = inflater.context
        fun dp(value: Int) = (value * ctx.resources.displayMetrics.density).roundToInt()
        fun color(attr: Int) = MaterialColors.getColor(parent, attr)
        linkColor = color(androidx.appcompat.R.attr.colorPrimary)
        mutedColor = color(com.google.android.material.R.attr.colorOnSurfaceVariant)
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
            movementMethod = LinkMovementMethod.getInstance()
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

    // Render GitHub-flavored Markdown locally: headings, lists, quotes, rules,
    // emphasis, inline code and links. All release-note lines are retained; no
    // network HTML, WebView, executable markup, or truncation.
    private val headingPattern = Regex("""^(#{1,6})\s+(.+?)\s*#*\s*$""")
    private val bulletPattern = Regex("""^(\s*)[-*+]\s+(.*)$""")
    private val orderedPattern = Regex("""^(\s*)(\d+)[.)]\s+(.*)$""")
    private val rulePattern = Regex("""^\s*([-*_])(\s*\1){2,}\s*$""")
    private val quotePattern = Regex("""^\s*>\s?(.*)$""")
    private val calloutPattern = Regex("""^\[![A-Za-z]+]\s*$""")
    private val fencePattern = Regex("""^\s*(```|~~~).*$""")
    // Groups: 1 code, 2-3 image, 4-5 link, 6-7 bold, 8 strike, 9-10 italic.
    private val inlinePattern = Regex(
        """`([^`\n]+)`""" +
            """|!\[([^\]]*)]\(([^)\s]+)\)""" +
            """|\[([^\]]+)]\(([^)\s]+)\)""" +
            """|\*\*([^*\n]+)\*\*""" +
            """|__([^_\n]+)__""" +
            """|~~([^~\n]+)~~""" +
            """|\*([^*\n]+)\*""" +
            """|(?<![\w])_([^_\n]+)_(?![\w])"""
    )
    private val urlPattern = Regex("""https?://[^\s<>"')\]]+""")
    private val ruleLine = "─".repeat(20)

    private fun formatNotes(markdown: String): CharSequence {
        val result = SpannableStringBuilder()
        var inCode = false
        var pendingBlank = false
        for (line in markdown.lines()) {
            if (fencePattern.matches(line)) {
                inCode = !inCode
                continue
            }
            if (!inCode && line.isBlank()) {
                pendingBlank = true
                continue
            }
            if (inCode) {
                newLine(result, pendingBlank).also { pendingBlank = false }
                val start = result.length
                result.append(line)
                result.setSpan(TypefaceSpan("monospace"), start, result.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                continue
            }
            val quoteMatch = quotePattern.matchEntire(line)
            if (quoteMatch != null) {
                val content = quoteMatch.groupValues[1]
                if (calloutPattern.matches(content.trim())) continue
                if (content.isBlank()) {
                    pendingBlank = true
                    continue
                }
                newLine(result, pendingBlank).also { pendingBlank = false }
                val start = result.length
                result.append("▎ ")
                appendInline(result, content, italic = true)
                result.setSpan(ForegroundColorSpan(mutedColor), start, result.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                continue
            }
            if (rulePattern.matches(line)) {
                newLine(result, pendingBlank).also { pendingBlank = false }
                val start = result.length
                result.append(ruleLine)
                result.setSpan(ForegroundColorSpan(mutedColor), start, result.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                continue
            }
            val heading = headingPattern.matchEntire(line)
            val bullet = bulletPattern.matchEntire(line)
            val ordered = orderedPattern.matchEntire(line)
            newLine(result, pendingBlank).also { pendingBlank = false }
            when {
                heading != null -> {
                    val start = result.length
                    appendInline(result, heading.groupValues[2], bold = true)
                    if (result.length > start) {
                        result.setSpan(RelativeSizeSpan(1.12f), start, result.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                bullet != null -> {
                    result.append(bullet.groupValues[1]).append("• ")
                    appendInline(result, bullet.groupValues[2])
                }
                ordered != null -> {
                    result.append(ordered.groupValues[1]).append(ordered.groupValues[2]).append(". ")
                    appendInline(result, ordered.groupValues[3])
                }
                else -> appendInline(result, line)
            }
        }
        return result
    }

    private fun newLine(result: SpannableStringBuilder, blank: Boolean) {
        if (result.isEmpty()) return
        result.append('\n')
        if (blank) result.append('\n')
    }

    private fun appendInline(
        out: SpannableStringBuilder,
        text: String,
        bold: Boolean = false,
        italic: Boolean = false,
        strike: Boolean = false,
        code: Boolean = false,
    ) {
        var pos = 0
        for (match in inlinePattern.findAll(text)) {
            if (match.range.first > pos) {
                appendPlain(out, text.substring(pos, match.range.first), bold, italic, strike, code)
            }
            val groups = match.groups
            val codeGroup = groups[1]
            val imageAlt = groups[2]
            val imageUrl = groups[3]
            val linkText = groups[4]
            val linkUrl = groups[5]
            val boldGroup = groups[6]
            val boldAlt = groups[7]
            val strikeGroup = groups[8]
            val italicGroup = groups[9]
            val italicAlt = groups[10]
            when {
                codeGroup != null -> appendStyled(out, codeGroup.value, bold, italic, strike, code = true)
                linkText != null || imageAlt != null -> {
                    val label = (linkText ?: imageAlt)!!.value
                    val url = (linkUrl ?: imageUrl)!!.value
                    val start = out.length
                    appendInline(out, label.ifBlank { url }, bold, italic, strike, code)
                    if (out.length > start) {
                        out.setSpan(linkSpan(url), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                boldGroup != null -> appendInline(out, boldGroup.value, true, italic, strike, code)
                boldAlt != null -> appendInline(out, boldAlt.value, true, italic, strike, code)
                strikeGroup != null -> appendInline(out, strikeGroup.value, bold, italic, true, code)
                italicGroup != null -> appendInline(out, italicGroup.value, bold, true, strike, code)
                italicAlt != null -> appendInline(out, italicAlt.value, bold, true, strike, code)
            }
            pos = match.range.last + 1
        }
        if (pos < text.length) appendPlain(out, text.substring(pos), bold, italic, strike, code)
    }

    private fun appendPlain(
        out: SpannableStringBuilder,
        text: String,
        bold: Boolean,
        italic: Boolean,
        strike: Boolean,
        code: Boolean,
    ) {
        var pos = 0
        for (match in urlPattern.findAll(text)) {
            if (match.range.first > pos) {
                appendStyled(out, text.substring(pos, match.range.first), bold, italic, strike, code)
            }
            val trimmed = match.value.trimEnd('.', ',', ';', ':', '!', '?')
            val start = out.length
            appendStyled(out, trimmed, bold, italic, strike, code)
            if (out.length > start) {
                out.setSpan(linkSpan(trimmed), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val trailing = match.value.substring(trimmed.length)
            if (trailing.isNotEmpty()) appendStyled(out, trailing, bold, italic, strike, code)
            pos = match.range.last + 1
        }
        if (pos < text.length) appendStyled(out, text.substring(pos), bold, italic, strike, code)
    }

    private fun appendStyled(
        out: SpannableStringBuilder,
        text: String,
        bold: Boolean,
        italic: Boolean,
        strike: Boolean,
        code: Boolean,
    ) {
        if (text.isEmpty()) return
        val start = out.length
        out.append(text)
        val end = out.length
        if (bold || italic) {
            val style = when {
                bold && italic -> Typeface.BOLD_ITALIC
                bold -> Typeface.BOLD
                else -> Typeface.ITALIC
            }
            out.setSpan(StyleSpan(style), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (strike) out.setSpan(StrikethroughSpan(), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (code) out.setSpan(TypefaceSpan("monospace"), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun linkSpan(url: String): ClickableSpan = object : ClickableSpan() {
        override fun onClick(widget: View) {
            if (!url.startsWith("http://") && !url.startsWith("https://")) return
            runCatching { widget.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        }

        override fun updateDrawState(ds: TextPaint) {
            ds.color = linkColor
            ds.isUnderlineText = true
        }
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
        linkColor = Color.GRAY
        mutedColor = Color.GRAY
        super.onDestroyView()
    }
}
