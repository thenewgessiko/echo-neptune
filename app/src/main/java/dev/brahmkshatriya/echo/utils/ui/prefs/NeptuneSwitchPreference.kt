package dev.brahmkshatriya.echo.utils.ui.prefs

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import androidx.core.graphics.ColorUtils
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.color.MaterialColors

open class NeptuneSwitchPreference(context: Context) : SwitchPreferenceCompat(context) {
    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val view = holder.itemView
        val surface = MaterialColors.getColor(view, com.google.android.material.R.attr.colorSurfaceContainer)
        val selected = MaterialColors.getColor(view, com.google.android.material.R.attr.colorPrimaryContainer)
        val tint = if (isChecked && isEnabled) ColorUtils.blendARGB(surface, selected, .24f) else surface
        val shape = GradientDrawable().apply {
            cornerRadius = 24f * view.resources.displayMetrics.density
            setColor(tint)
        }
        view.background = RippleDrawable(
            ColorStateList.valueOf(MaterialColors.getColor(view, androidx.appcompat.R.attr.colorControlHighlight, 0x22777777)),
            shape, null
        )
    }
}
