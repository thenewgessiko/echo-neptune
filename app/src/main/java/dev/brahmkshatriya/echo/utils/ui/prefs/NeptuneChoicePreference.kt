package dev.brahmkshatriya.echo.utils.ui.prefs

import android.content.Context
import android.content.res.ColorStateList
import android.widget.LinearLayout
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.graphics.Paint
import androidx.core.view.doOnLayout
import androidx.preference.ListPreference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.ShapeAppearanceModel
import dev.brahmkshatriya.echo.R

import kotlin.math.roundToInt

/** Inline, persisted choices; no modal dialog and no separate preference keys. */
class NeptuneChoicePreference(context: Context, private val vertical: Boolean = false) : ListPreference(context) {
    init { layoutResource = R.layout.neptune_preference_choice; isIconSpaceReserved = false }
    override fun onClick() = Unit

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val row = holder.itemView.findViewById<LinearLayout>(R.id.neptune_choice_options)
        row.removeAllViews()
        fun dp(n: Int) = (n * context.resources.displayMetrics.density).roundToInt()
        val fontScale = context.resources.configuration.fontScale
        val measure = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, context.resources.displayMetrics)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        val itemWidth = entries.maxOfOrNull { measure.measureText(it.toString()) } ?: 0f
        val requiredWidth = (itemWidth + dp(22)) * entries.size + dp(8) * (entries.size - 1).coerceAtLeast(0)
        val guessedWidth = dp(context.resources.configuration.screenWidthDp - 60)
        fun shouldStack(width: Int) = vertical || fontScale > 1.3f || requiredWidth > width
        val stack = shouldStack(if (row.width > 0) row.width else guessedWidth)
        row.orientation = if (stack) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val buttons = mutableListOf<MaterialButton>()
        val buttonHeight = dp((52f * fontScale.coerceAtLeast(1f)).roundToInt())
        fun params(index: Int, vertical: Boolean) = (if (vertical) LinearLayout.LayoutParams(-1, buttonHeight)
            else LinearLayout.LayoutParams(0, buttonHeight, 1f)).apply {
            if (index > 0) {
                if (vertical) topMargin = dp(8) else marginStart = dp(8)
            }
        }
        entries.forEachIndexed { index, label ->
            val selected = entryValues[index].toString() == value
            val button = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonStyle).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setPaddingRelative(dp(8), 0, dp(8), 0)
                stateListAnimator = null
                includeFontPadding = false
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                insetTop = 0
                insetBottom = 0
                shapeAppearanceModel = ShapeAppearanceModel.builder().setAllCornerSizes(dp(22).toFloat()).build()
                val bg = if (selected) com.google.android.material.R.attr.colorPrimaryContainer
                    else com.google.android.material.R.attr.colorSurfaceContainerHigh
                val fg = if (selected) com.google.android.material.R.attr.colorOnPrimaryContainer
                    else com.google.android.material.R.attr.colorOnSurface
                backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this, bg))
                setTextColor(MaterialColors.getColor(this, fg))
                isSelected = selected
                isEnabled = this@NeptuneChoicePreference.isEnabled
                setOnClickListener {
                    val next = entryValues[index].toString()
                    if (next != value && callChangeListener(next)) {
                        value = next
                        notifyChanged()
                    }
                }
            }
            buttons.add(button)
            row.addView(button, params(index, stack))
        }
        row.doOnLayout {
            if (row.childCount != buttons.size || buttons.any { it.parent !== row }) return@doOnLayout
            val actualStack = shouldStack(row.width)
            if (actualStack != stack) {
                row.orientation = if (actualStack) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                buttons.forEachIndexed { index, button -> button.layoutParams = params(index, actualStack) }
            }
        }
    }
}
