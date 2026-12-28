package dev.brahmkshatriya.echo.utils.ui.prefs

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.ShapeAppearanceModel
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.ui.player.NeptuneAnchoredDialogFragment
import dev.brahmkshatriya.echo.ui.player.pressMotion
import kotlin.math.roundToInt

/**
 * Extension lists use the same reversible window as the player quality picker.
 * Keep the preference value untouched until the closing spring has finished.
 * The dialog owns its own draft so Back, outside taps and Cancel never persist it.
 */
class NeptunePreferencePicker : NeptuneAnchoredDialogFragment() {
    private val labels get() = requireArguments().getCharSequenceArray(LABELS).orEmpty()
    private val options get() = requireArguments().getStringArray(OPTIONS).orEmpty()
    private val multiple get() = requireArguments().getBoolean(MULTIPLE)
    private val draft = linkedSetOf<String>()
    private var submitting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        draft.addAll((savedInstanceState ?: requireArguments()).getStringArrayList(SELECTED).orEmpty())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putStringArrayList(SELECTED, ArrayList(draft))
        super.onSaveInstanceState(outState)
    }

    override fun createPanelView(inflater: LayoutInflater, parent: ViewGroup): View {
        val ctx = inflater.context
        fun dp(value: Int) = (value * ctx.resources.displayMetrics.density).roundToInt()
        fun color(attr: Int) = MaterialColors.getColor(ctx, attr, Color.GRAY)
        val neutral = ContextCompat.getColor(ctx, R.color.neptune_popup_button)
        val neutralText = ContextCompat.getColor(ctx, R.color.neptune_popup_text)
        val active = color(com.google.android.material.R.attr.colorSecondaryContainer)
        val onActive = color(com.google.android.material.R.attr.colorOnSecondaryContainer)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(16))
        }
        fun button(label: CharSequence, selected: Boolean = false): MaterialButton =
            MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonStyle).apply {
                this.text = label
                isAllCaps = false
                textSize = 16f
                minHeight = dp(52)
                minimumHeight = dp(52)
                minWidth = 0
                minimumWidth = 0
                insetTop = 0
                insetBottom = 0
                setPaddingRelative(dp(16), dp(12), dp(16), dp(12))
                stateListAnimator = null
                shapeAppearanceModel = ShapeAppearanceModel.builder()
                    .setAllCornerSizes(dp(24).toFloat()).build()
                backgroundTintList = ColorStateList.valueOf(if (selected) active else neutral)
                setTextColor(if (selected) onActive else neutralText)
                isSelected = selected
                pressMotion()
            }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val close = button("").apply {
            contentDescription = ctx.getString(R.string.close)
            setPaddingRelative(0, 0, 0, 0)
            minHeight = 0
            minimumHeight = 0
            icon = ContextCompat.getDrawable(ctx, R.drawable.ic_close)
            iconTint = ColorStateList.valueOf(neutralText)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            iconPadding = 0
            iconSize = dp(24)
            setOnClickListener { dismiss() }
        }
        header.addView(close, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(TextView(ctx).apply {
            this.text = requireArguments().getCharSequence(TITLE)
            textSize = 21f
            setTextColor(neutralText)
            setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(12), dp(6), 0, dp(6))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        // Keep actions visible in landscape and when accessibility font size grows.
        val scroller = object : ScrollView(ctx) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val screen = resources.configuration.screenHeightDp
                val limit = dp((screen * .55f).roundToInt().coerceIn(100, 440))
                val mode = MeasureSpec.getMode(heightMeasureSpec)
                val size = if (mode == MeasureSpec.UNSPECIFIED) limit
                    else minOf(MeasureSpec.getSize(heightMeasureSpec), limit)
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(size,
                    if (mode == MeasureSpec.EXACTLY) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST))
            }
        }.apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = false
            addView(list, ViewGroup.LayoutParams(-1, -2))
        }
        root.addView(scroller, LinearLayout.LayoutParams(-1, -2, 1f))

        fun update(row: MaterialButton, checked: Boolean) {
            row.isSelected = checked
            row.backgroundTintList = ColorStateList.valueOf(if (checked) active else neutral)
            row.setTextColor(if (checked) onActive else neutralText)
            row.iconTint = ColorStateList.valueOf(if (checked) onActive else Color.TRANSPARENT)
        }
        val rows = mutableListOf<Pair<String, MaterialButton>>()
        labels.forEachIndexed { index, label ->
            val option = options.getOrNull(index) ?: return@forEachIndexed
            val row = button(label, option in draft).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                iconGravity = MaterialButton.ICON_GRAVITY_START
                iconPadding = dp(14)
                iconSize = dp(20)
                setIconResource(R.drawable.ic_check_20dp)
                update(this, option in draft)
                setOnClickListener {
                    if (submitting) return@setOnClickListener
                    if (multiple) {
                        if (!draft.add(option)) draft.remove(option)
                        update(this, option in draft)
                    } else {
                        draft.clear()
                        draft.add(option)
                        rows.forEach { (value, button) -> update(button, value in draft) }
                        submit()
                    }
                }
            }
            rows.add(option to row)
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                if (index > 0) topMargin = dp(8)
            })
        }

        val actions = LinearLayout(ctx).apply {
            orientation = if (multiple) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        val cancel = button(ctx.getString(R.string.cancel)).apply {
            gravity = Gravity.CENTER
            setOnClickListener { dismiss() }
        }
        actions.addView(cancel, if (multiple) LinearLayout.LayoutParams(0, -2, 1f)
            else LinearLayout.LayoutParams(-1, -2))
        if (multiple) actions.addView(button(ctx.getString(R.string.okay), true).apply {
            gravity = Gravity.CENTER
            setOnClickListener { submit() }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        root.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        return root
    }

    private fun submit() {
        if (submitting) return
        submitting = true
        // A non-Preference screen can use the exact same panel and return
        // a stable choice via FragmentResult, only after the spring closes.
        val resultKey = requireArguments().getString(RESULT_KEY)
        if (resultKey != null) {
            val choice = draft.firstOrNull() ?: run { dismiss(); return }
            val manager = parentFragmentManager
            dismissThen {
                manager.setFragmentResult(resultKey, Bundle().apply {
                    putString(RESULT_VALUE, choice)
                })
            }
            return
        }
        val host = parentFragment as? PreferenceFragmentCompat ?: run { dismiss(); return }
        val key = requireArguments().getString(KEY) ?: run { dismiss(); return }
        val selected = draft.toSet()
        dismissThen {
            // Extension settings can regenerate preference instances; resolve the
            // live instance using the original key, never a recycled row or callback.
            when (val preference = host.findPreference<Preference>(key)) {
                is MaterialListPreference -> selected.firstOrNull()?.let(preference::applyChoice)
                is MaterialMultipleChoicePreference -> preference.applyChoices(selected)
            }
        }
    }

    companion object {
        private const val TAG = "neptune.extension.choice"
        private const val KEY = "key"
        private const val TITLE = "title"
        private const val LABELS = "labels"
        private const val OPTIONS = "options"
        private const val SELECTED = "selected"
        private const val MULTIPLE = "multiple"
        private const val RESULT_KEY = "result_key"
        internal const val RESULT_VALUE = "choice"

        /**
         * Reuse the provider picker for single-choice lists on normal
         * Fragment screens. No retained View or lambda is needed to deliver
         * the result if Android recreates the dialog.
         */
        internal fun openForResult(
            owner: Fragment, anchor: View, title: CharSequence,
            labels: Array<out CharSequence>, options: Array<String>,
            selected: Set<String>, resultKey: String
        ) {
            if (!owner.isAdded || !anchor.isAttachedToWindow || labels.isEmpty() ||
                labels.size != options.size) return
            val manager = owner.childFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            NeptunePreferencePicker().apply {
                arguments = Bundle().apply {
                    putCharSequence(TITLE, title)
                    putCharSequenceArray(LABELS, labels.map { it }.toTypedArray())
                    putStringArray(OPTIONS, options)
                    putStringArrayList(SELECTED, ArrayList(selected))
                    putBoolean(MULTIPLE, false)
                    putString(RESULT_KEY, resultKey)
                }
                setAnchor(anchor)
            }.showNow(manager, TAG)
        }


        internal fun open(preference: Preference, row: View?, labels: Array<out CharSequence>,
            options: Array<out CharSequence>, selected: Set<String>, multiple: Boolean): Boolean {
            val anchor = row?.takeIf { it.isAttachedToWindow } ?: return false
            val fragment = runCatching { FragmentManager.findFragment<Fragment>(anchor) }.getOrNull()
                ?: return false
            val owner = generateSequence(fragment) { it.parentFragment }
                .filterIsInstance<PreferenceFragmentCompat>().firstOrNull() ?: return false
            val key = preference.key ?: return false
            val manager = owner.childFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return true
            val dialog = NeptunePreferencePicker().apply {
                arguments = Bundle().apply {
                    putString(KEY, key)
                    putCharSequence(TITLE, preference.title)
                    putCharSequenceArray(LABELS, labels.map { it }.toTypedArray())
                    putStringArray(OPTIONS, options.map { it.toString() }.toTypedArray())
                    putStringArrayList(SELECTED, ArrayList(selected))
                    putBoolean(MULTIPLE, multiple)
                }
                setAnchor(anchor)
            }
            // Synchronous registration prevents a second tap from stacking a
            // competing dialog before the first transaction is committed.
            dialog.showNow(manager, TAG)
            return true
        }
    }
}
