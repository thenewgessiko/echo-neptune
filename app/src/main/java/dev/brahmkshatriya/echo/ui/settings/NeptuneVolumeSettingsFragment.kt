package dev.brahmkshatriya.echo.ui.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceViewHolder
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.slider.Slider
import dev.brahmkshatriya.echo.MainActivity
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.models.ImageHolder.Companion.toResourceImageHolder
import dev.brahmkshatriya.echo.ui.NeptuneVolumeConfig
import dev.brahmkshatriya.echo.utils.ContextUtils.SETTINGS_NAME
import dev.brahmkshatriya.echo.ui.player.pressMotion
import kotlin.math.roundToInt

class NeptuneVolumeSettingsFragment : BaseSettingsFragment() {
    override val title get() = getString(R.string.neptune_volume_config)
    override val icon get() = R.drawable.neptune_volume.toResourceImageHolder()
    override val creator = { VolumePreferenceFragment() }

    class VolumePreferenceFragment : PreferenceFragmentCompat() {
        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            configure()
        }
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            preferenceManager.sharedPreferencesName = SETTINGS_NAME
            preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
            val host = requireActivity() as MainActivity
            preferenceScreen.addPreference(VolumeEditor(requireContext(), { config, up ->
                host.volumePanel.showPreview(config, up)
            }))
        }
    }

    private class VolumeEditor(context: Context, private val test: (NeptuneVolumeConfig, Boolean) -> Unit) :
        Preference(context) {
        private var landscape = NeptuneVolumeConfig.landscape(context)
        private var config = NeptuneVolumeConfig.read(context, landscape)
        init { layoutResource = R.layout.neptune_volume_editor; isPersistent = false; isSelectable = false }

        private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
        private fun save(value: NeptuneVolumeConfig) {
            config = value
            NeptuneVolumeConfig.write(context, landscape, value)
        }
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val root = holder.itemView.findViewById<LinearLayout>(R.id.neptune_volume_editor)
            root.removeAllViews()
            fun title(label: Int) = TextView(context).also {
                it.setText(label)
                it.textSize = 17f
                it.setTypeface(it.typeface, android.graphics.Typeface.BOLD)
                it.setPadding(0, dp(14), 0, dp(7))
                root.addView(it)
            }
            fun row(): LinearLayout = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                root.addView(this, -1, -2)
            }
            fun button(parent: LinearLayout, label: Int, selected: Boolean = false, action: () -> Unit) {
                val b = MaterialButton(context).apply {
                    setText(label)
                    isAllCaps = false
                    minWidth = 0
                    minimumWidth = 0
                    if (!selected) {
                        backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this,
                            com.google.android.material.R.attr.colorSurfaceContainerHigh))
                        setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
                    }
                    pressMotion()
                    setOnClickListener { action() }
                }
                val params = LinearLayout.LayoutParams(0, -2, 1f)
                if (parent.childCount > 0) params.marginStart = dp(6)
                parent.addView(b, params)
            }
            title(R.string.neptune_preview)
            val preview = VolumePreview(context)
            preview.contentDescription = context.getString(R.string.neptune_preview_hint)
            preview.config = config
            preview.landscape = landscape
            root.addView(preview, -1, dp(245))
            title(R.string.neptune_orientation)
            row().also {
                button(it, R.string.neptune_portrait, !landscape) {
                    landscape = false; config = NeptuneVolumeConfig.read(context, false); notifyChanged()
                }
                button(it, R.string.neptune_landscape, landscape) {
                    landscape = true; config = NeptuneVolumeConfig.read(context, true); notifyChanged()
                }
            }
            title(R.string.neptune_volume_side)
            row().also {
                button(it, R.string.neptune_side_left, config.left) { save(config.copy(left = true)); notifyChanged() }
                button(it, R.string.neptune_side_right, !config.left) { save(config.copy(left = false)); notifyChanged() }
            }
            var syncing = false
            fun slider(label: Int, min: Int, max: Int, value: Int, change: (Int) -> NeptuneVolumeConfig): Slider {
                val text = title(label)
                fun render(v: Int) { text.text = context.getString(label, v) }
                render(value)
                val slider = Slider(context).apply {
                    valueTo = max.toFloat()
                    valueFrom = min.toFloat()
                    stepSize = 1f
                    this.value = value.toFloat()
                    contentDescription = context.getString(label, value)
                    addOnChangeListener { _, n, user ->
                        render(n.toInt())
                        if (user && !syncing) {
                            save(change(n.toInt()))
                            preview.config = config
                            preview.invalidate()
                        }
                    }
                }
                root.addView(slider, -1, -2)
                return slider
            }
            val position = slider(R.string.neptune_volume_position, 0, 100, config.position) { config.copy(position = it) }
            slider(R.string.neptune_volume_height, 180, 400, config.height) { config.copy(height = it) }
            val up = slider(R.string.neptune_volume_up_origin, 0, 100, config.upOrigin) { config.copy(upOrigin = it) }
            val down = slider(R.string.neptune_volume_down_origin, 0, 100, config.downOrigin) { config.copy(downOrigin = it) }
            preview.onDrag = {
                save(it)
                preview.config = config
                syncing = true
                position.value = config.position.toFloat()
                up.value = config.upOrigin.toFloat()
                down.value = config.downOrigin.toFloat()
                syncing = false
                preview.invalidate()
            }
            row().also {
                button(it, R.string.neptune_test_up, true) { test(config, true) }
                button(it, R.string.neptune_test_down, true) { test(config, false) }
            }
            row().also {
                button(it, R.string.neptune_reset_orientation) {
                    NeptuneVolumeConfig.reset(context, landscape)
                    config = NeptuneVolumeConfig.read(context, landscape)
                    notifyChanged()
                }
            }
        }
    }

    /** Diagram uses the same normalized positions as the real panel. All drag controls also have sliders. */
    private class VolumePreview(context: Context) : View(context) {
        var config = NeptuneVolumeConfig.read(context)
        var landscape = false
        var onDrag: ((NeptuneVolumeConfig) -> Unit)? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val display = RectF()
        private val panel = RectF()
        private var target = 0
        private var dragOffset = 0f
        private fun markerX() = if (config.left) display.left - 13 * density else display.right + 13 * density
        private val density get() = resources.displayMetrics.density
        private fun y(p: Int) = display.top + display.height() * p / 100f
        override fun onDraw(canvas: Canvas) {
            val h = height - 20 * density
            val w = if (landscape) width * .73f else h * .49f
            val actualH = if (landscape) w * .49f else h
            display.set((width-w)/2, (height-actualH)/2, (width+w)/2, (height+actualH)/2)
            val accent = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
            val surface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHigh)
            paint.color = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutline)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density
            canvas.drawRoundRect(display, 18*density, 18*density, paint)
            paint.style = Paint.Style.FILL
            val panelHeight = (display.height() * config.height / (if (landscape) 500f else 820f)).coerceIn(35*density, display.height() - 6*density)
            val panelWidth = 26 * density
            val top = display.top + (display.height() - panelHeight) * config.position / 100f
            val left = if (config.left) display.left + 4*density else display.right-panelWidth-4*density
            panel.set(left, top, left+panelWidth, top+panelHeight)
            paint.color = surface
            canvas.drawRoundRect(panel, 13*density, 13*density, paint)
            paint.color = accent
            canvas.drawRoundRect(left+9*density, top+panelHeight*.39f, left+17*density, panel.bottom-7*density, 4*density, 4*density, paint)
            listOf(config.upOrigin to "+", config.downOrigin to "−").forEach { (p, label) ->
                paint.color = accent
                canvas.drawCircle(markerX(), y(p), 9*density, paint)
                paint.color = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary)
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = 13*density
                canvas.drawText(label, markerX(), y(p)-(paint.ascent()+paint.descent())/2, paint)
            }
        }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    target = when {
                        kotlin.math.abs(event.x-markerX()) < 23*density -> if (
                            kotlin.math.abs(event.y-y(config.upOrigin)) <= kotlin.math.abs(event.y-y(config.downOrigin))) 2 else 3
                        panel.contains(event.x,event.y) -> 1
                        else -> 0
                    }
                    if (target == 0) return false
                    dragOffset = event.y - panel.top
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (target == 0) return false
                    val percent = ((event.y-display.top)/display.height()*100).roundToInt().coerceIn(0,100)
                    val value = when(target) {
                        1 -> config.copy(position = ((event.y-display.top-dragOffset)/
                            (display.height()-panel.height()).coerceAtLeast(1f)*100).roundToInt().coerceIn(0,100))
                        2 -> config.copy(upOrigin=percent)
                        else -> config.copy(downOrigin=percent)
                    }
                    onDrag?.invoke(value)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    target = 0
                    performClick()
                    return true
                }
            }
            return target != 0
        }
        override fun performClick(): Boolean { super.performClick(); return true }
    }
}
