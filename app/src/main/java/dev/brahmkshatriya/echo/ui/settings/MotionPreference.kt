package dev.brahmkshatriya.echo.ui.settings

import android.content.Context
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.ui.player.pressMotion
import java.text.NumberFormat

class MotionPreference(context: Context) : Preference(context) {
    init { layoutResource = R.layout.neptune_motion }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val slider = holder.itemView.findViewById<Slider>(R.id.preferences_slider)
        val label = holder.itemView.findViewById<TextView>(R.id.timingValue)
        val reset = holder.itemView.findViewById<MaterialButton>(R.id.timingReset)
        val format = NumberFormat.getNumberInstance()
        fun display(n: Int) = format.format(n / 10.0) + "×"
        slider.clearOnChangeListeners()
        slider.valueTo = 15f
        slider.valueFrom = 5f
        slider.stepSize = 1f
        slider.value = getPersistedInt(10).coerceIn(5, 15).toFloat()
        slider.setLabelFormatter { display(it.toInt()) }
        label.text = display(slider.value.toInt())
        slider.addOnChangeListener { _, value, _ ->
            persistInt(value.toInt())
            label.text = display(value.toInt())
        }
        reset.pressMotion()
        reset.setOnClickListener { slider.value = 10f }
    }
}
