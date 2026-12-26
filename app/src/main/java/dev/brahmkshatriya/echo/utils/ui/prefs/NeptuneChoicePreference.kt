package dev.brahmkshatriya.echo.utils.ui.prefs

import android.content.Context
import android.content.res.ColorStateList
import android.widget.LinearLayout
import androidx.preference.ListPreference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.ShapeAppearanceModel
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.ui.player.pressMotion
import kotlin.math.roundToInt

/** Inline, persisted choices; no modal dialog and no separate preference keys. */
class NeptuneChoicePreference(context: Context, private val vertical: Boolean = false) : ListPreference(context) {
    init { layoutResource = R.layout.neptune_preference_choice; isIconSpaceReserved = false }
    override fun onClick() = Unit

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val row = holder.itemView.findViewById<LinearLayout>(R.id.neptune_choice_options)
        row.removeAllViews()
        val stack = vertical || context.resources.configuration.screenWidthDp < 360 ||
            context.resources.configuration.fontScale > 1.2f
        row.orientation = if (stack) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        fun dp(n: Int) = (n * context.resources.displayMetrics.density).roundToInt()
        entries.forEachIndexed { index, label ->
            val selected = entryValues[index].toString() == value
            val button = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonStyle).apply {
                text = label
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                minHeight = dp(48)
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
                pressMotion()
                setOnClickListener {
                    val next = entryValues[index].toString()
                    if (next != value && callChangeListener(next)) {
                        value = next
                        notifyChanged()
                    }
                }
            }
            val params = if (stack) LinearLayout.LayoutParams(-1, -2)
                else LinearLayout.LayoutParams(0, -2, 1f)
            if (index > 0) {
                if (stack) params.topMargin = dp(8) else params.marginStart = dp(8)
            }
            row.addView(button, params)
        }
    }
}
