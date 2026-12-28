package dev.brahmkshatriya.echo.ui.settings

import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.ui.player.NeptuneAnchoredDialogFragment
import kotlin.math.roundToInt

class DiagnosticReportDialog : NeptuneAnchoredDialogFragment() {
    // Keep the snapshot through rotation without serializing it into saved state.
    class Snapshot : ViewModel() {
        var report: String? = null
    }

    private var initial: String? = null

    fun prepare(report: String, source: View?) {
        initial = report
        setAnchor(source)
    }

    override fun createPanelView(inflater: LayoutInflater, parent: ViewGroup): View {
        val ctx = inflater.context
        val snapshot = ViewModelProvider(this)[Snapshot::class.java]
        initial?.let { snapshot.report = it }
        initial = null
        fun dp(n: Int) = (n * ctx.resources.displayMetrics.density).roundToInt()
        val foreground = MaterialColors.getColor(parent, com.google.android.material.R.attr.colorOnSurface)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(12))
        }
        root.addView(TextView(ctx).apply {
            setText(R.string.nd_report)
            textSize = 21f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(foreground)
            setPadding(0, 0, 0, dp(12))
        }, LinearLayout.LayoutParams(-1, -2))

        val body = TextView(ctx).apply {
            setTextColor(foreground)
            textSize = 13f
            typeface = Typeface.MONOSPACE
            breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
            hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
            setTextIsSelectable(true)
            isSaveEnabled = false
            text = snapshot.report.orEmpty()
        }
        val scroll = ScrollView(ctx).apply {
            addView(body, ViewGroup.LayoutParams(-1, -2))
        }
        // Only the report scrolls. A weighted body can shrink in landscape.
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2, 1f))
        root.addView(MaterialButton(ctx).apply {
            setText(android.R.string.ok)
            cornerRadius = dp(24)
            minimumHeight = dp(48)
            setOnClickListener { this@DiagnosticReportDialog.dismiss() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // Process death discards the in-memory report.
        if (ViewModelProvider(this)[Snapshot::class.java].report == null) dismissAllowingStateLoss()
    }
}
