package dev.brahmkshatriya.echo.ui.settings

import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.playback.NeptuneDiagnostics
import dev.brahmkshatriya.echo.playback.audio.NeptuneAudioLab
import dev.brahmkshatriya.echo.utils.ui.prefs.NeptunePreferencePicker
import kotlin.math.roundToInt

/** The global Lab lives inside Settings > Player > Audio effects. */
internal class NeptuneAudioLabView(
    context: Context,
    private val owner: Fragment,
    private val legacySuppressionChanged: (Boolean) -> Unit
) : LinearLayout(context) {
    private val prefs = NeptuneAudioLab.prefs(context)
    private var selection = NeptuneAudioLab.resolve(context, prefs)
    private var rendering = false
    private val handler = Handler(Looper.getMainLooper())
    private val themeColor get() = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)
    private val secondary get() = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)
    private val profiles = resources.getStringArray(R.array.neptune_lab_profiles)
    private val presets = resources.getStringArray(R.array.neptune_lab_presets)
    private val mainSwitch = MaterialSwitch(context)
    private val bypassSwitch = MaterialSwitch(context)
    private val smartSwitch = MaterialSwitch(context)
    private val headroomSwitch = MaterialSwitch(context)
    private val profileButton = button()
    private val presetButton = button()
    private lateinit var shareSpatialRow: LinearLayout
    private val shareSpatialInfo = text(getString(R.string.neptune_lab_share_info), 13f, secondary)
    private val shareSpatialSwitch = MaterialSwitch(context)
    private val spatialSwitch = MaterialSwitch(context)
    private val spatialButton = button()
    private val spatialModes = resources.getStringArray(R.array.neptune_lab_spatial_modes)
    private val spatialDescriptions = resources.getStringArray(R.array.neptune_lab_spatial_descriptions)
    private val spatialDescription = text("", 13f, secondary)
    private lateinit var spatialSlider: Slider
    private lateinit var spatialLabel: TextView
    private val routeText = text("", 13f, secondary)
    private val curve = CurveView(context)
    private val bandSliders = mutableListOf<Slider>()
    private val bandLabels = mutableListOf<TextView>()
    private lateinit var preampSlider: Slider
    private lateinit var balanceSlider: Slider
    private lateinit var preampLabel: TextView
    private lateinit var balanceLabel: TextView
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        refresh()
    }
    private val poll = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            refresh()
            handler.postDelayed(this, 2_000)
        }
    }

    init {
        orientation = VERTICAL
        setPadding(dp(14), 0, dp(14), dp(14))
        card {
            heading(getString(R.string.neptune_lab_title))
            addView(text(getString(R.string.neptune_lab_intro), 14f, secondary))
            switchRow(getString(R.string.neptune_lab_enable), mainSwitch) {
                // Turning the master off (or on from off) always clears a
                // stale bypass flag. Bypass has no independent global meaning.
                prefs.edit().putBoolean(NeptuneAudioLab.ENABLED, it)
                    .putBoolean(NeptuneAudioLab.BYPASS, false).apply()
            }
            switchRow(getString(R.string.neptune_lab_bypass), bypassSwitch) {
                if (prefs.getBoolean(NeptuneAudioLab.ENABLED, false))
                    prefs.edit().putBoolean(NeptuneAudioLab.BYPASS, it).apply()
            }
            addView(text(getString(R.string.neptune_lab_bypass_summary), 13f, secondary))
        }
        card {
            heading(getString(R.string.neptune_lab_profiles_title))
            switchRow(getString(R.string.neptune_lab_smart), smartSwitch) {
                prefs.edit().putBoolean(NeptuneAudioLab.SMART, it).apply()
            }
            addView(routeText)
            addView(profileButton, full(top = 8))
            profileButton.setOnClickListener {
                val current = NeptuneAudioLab.resolve(context, prefs).profile
                NeptunePreferencePicker.openForResult(owner, profileButton,
                    getString(R.string.neptune_lab_profile), profiles,
                    NeptuneAudioLab.Profile.entries.map { "profile:${it.name}" }.toTypedArray(),
                    setOf("profile:${current.name}"), PICKER_RESULT)
            }
            addView(text(getString(R.string.neptune_lab_profile_summary), 13f, secondary))
        }
        card {
            heading(getString(R.string.neptune_lab_equalizer))
            addView(presetButton, full(top = 8))
            presetButton.setOnClickListener { choosePreset() }
            addView(curve, LayoutParams(-1, dp(150)).apply { topMargin = dp(8) })
            // Two columns keep the ten individually accessible controls readable
            // on a narrow phone, without horizontal scrolling or clipped labels.
            for (row in 0 until 5) {
                val line = LinearLayout(context).apply { orientation = HORIZONTAL }
                for (column in 0..1) {
                    val index = row * 2 + column
                    val cell = LinearLayout(context).apply { orientation = VERTICAL }
                    val label = text("", 14f, themeColor)
                    val slider = slider(-12f, 12f, 1f, 0f) { value ->
                        change { tuning ->
                            val bands = tuning.bands.toMutableList()
                            bands[index] = value
                            tuning.copy(bands = bands)
                        }
                    }
                    slider.contentDescription = frequencyLabel(NeptuneAudioLab.frequencies[index])
                    bandLabels += label
                    bandSliders += slider
                    cell.addView(label, full())
                    cell.addView(slider, full())
                    line.addView(cell, LayoutParams(0, -2, 1f).apply {
                        if (column == 1) marginStart = dp(8)
                    })
                }
                addView(line, full())
            }
            val save = button(getString(R.string.neptune_lab_save_preset))
            save.setOnClickListener { savePreset() }
            addView(save, full(top = 4))
            val delete = button(getString(R.string.neptune_lab_delete_preset), filled = false)
            delete.setOnClickListener { deletePreset(delete) }
            addView(delete, full(top = 4))
        }
        card {
            heading(getString(R.string.neptune_lab_spatial_title))
            addView(text(getString(R.string.neptune_lab_spatial_intro), 14f, secondary))
            switchRow(getString(R.string.neptune_lab_spatial_enable), spatialSwitch) { enabled ->
                val slot = selection.profile
                val tuning = NeptuneAudioLab.tuning(prefs, slot).copy(spatialEnabled = enabled)
                NeptuneAudioLab.saveTuning(prefs, slot, tuning, activate = enabled)
            }
            addView(spatialButton, full(top = 8))
            spatialButton.setOnClickListener {
                val live = NeptuneAudioLab.resolve(context, prefs)
                if (!live.config.spatialActive) return@setOnClickListener
                val profile = live.profile.name
                NeptunePreferencePicker.openForResult(owner, spatialButton,
                    getString(R.string.neptune_lab_spatial_mode), spatialModes,
                    NeptuneAudioLab.SpatialMode.entries.map { "spatial:$profile:${it.name}" }.toTypedArray(),
                    setOf("spatial:$profile:${live.config.tuning.spatialMode.name}"), PICKER_RESULT)
            }
            addView(spatialDescription, full(top = 6))
            spatialLabel = text("", 15f, themeColor)
            addView(spatialLabel, full(top = 12))
            spatialSlider = slider(0f, 100f, 5f, 60f) { value ->
                change { t -> t.copy(spatialIntensity = value) }
            }
            spatialSlider.contentDescription = getString(R.string.neptune_lab_spatial_intensity_label)
            addView(spatialSlider, full())
            shareSpatialRow = switchRow(getString(R.string.neptune_lab_share_spatial), shareSpatialSwitch) { enabled ->
                val live = NeptuneAudioLab.resolve(context, prefs)
                if (live.config.spatialActive) NeptuneAudioLab.shareSpatial(prefs, live.profile, enabled)
                else refresh()
            }
            addView(shareSpatialInfo)
            addView(text(getString(R.string.neptune_lab_spatial_summary), 13f, secondary))
        }
        card {
            heading(getString(R.string.neptune_lab_gain))
            preampLabel = text("", 15f, themeColor)
            addView(preampLabel, full(top = 6))
            preampSlider = slider(-12f, 6f, 1f, 0f) { change { t -> t.copy(preamp = it) } }
            preampSlider.contentDescription = getString(R.string.neptune_lab_gain)
            addView(preampSlider, full())
            switchRow(getString(R.string.neptune_lab_headroom), headroomSwitch) {
                change { t -> t.copy(autoHeadroom = it) }
            }
            addView(text(getString(R.string.neptune_lab_headroom_summary), 13f, secondary))
            balanceLabel = text("", 15f, themeColor)
            addView(balanceLabel, full(top = 12))
            balanceSlider = slider(-100f, 100f, 5f, 0f) { change { t -> t.copy(balance = it) } }
            balanceSlider.contentDescription = getString(R.string.neptune_lab_balance)
            addView(balanceSlider, full())
            addView(text(getString(R.string.neptune_lab_balance_summary), 13f, secondary))
            val reset = button(getString(R.string.neptune_lab_reset), filled = false)
            reset.setOnClickListener {
                NeptuneAudioLab.saveTuning(prefs, selection.profile, NeptuneAudioLab.Tuning())
            }
            addView(reset, full(top = 6))
        }
        card {
            val title = getString(R.string.neptune_diagnostics_title)
            val open = button(title, filled = false)
            open.setOnClickListener {
                val report = NeptuneDiagnostics.session.report(NeptuneAudioLab.resolve(context, prefs))
                MaterialAlertDialogBuilder(context)
                    .setTitle(title)
                    .setMessage(report)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.copy) { _, _ ->
                        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText(title, report))
                    }.show()
            }
            addView(open, full())
        }
        refresh()
    }

    private fun getString(id: Int) = context.getString(id)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private fun full(top: Int = 0) = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun text(value: String, size: Float, color: Int) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
    }

    private fun button(value: String = "", filled: Boolean = true) = MaterialButton(context).apply {
        text = value
        isAllCaps = false
        minHeight = dp(48)
        minimumHeight = dp(48)
        insetTop = 0
        insetBottom = 0
        cornerRadius = dp(24)
        if (!filled) {
            backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorSurfaceContainerHigh))
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
        }
    }

    private fun card(content: LinearLayout.() -> Unit) {
        val panel = MaterialCardView(context).apply {
            radius = dp(24).toFloat()
            cardElevation = 0f
            strokeWidth = 0
            setCardBackgroundColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorSurfaceContainer))
        }
        val body = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            content()
        }
        panel.addView(body, ViewGroup.LayoutParams(-1, -2))
        addView(panel, full(top = 10))
    }

    private fun LinearLayout.heading(value: String) {
        addView(text(value, 20f, themeColor).apply { setTypeface(typeface, Typeface.BOLD) }, full())
    }

    private fun LinearLayout.switchRow(value: String, control: MaterialSwitch, update: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
        }
        val label = text(value, 16f, themeColor)
        row.addView(label, LayoutParams(0, -2, 1f))
        row.addView(control, LayoutParams(-2, -2))
        control.contentDescription = value
        row.setOnClickListener { if (control.isEnabled) control.isChecked = !control.isChecked }
        control.setOnCheckedChangeListener { _, checked -> if (!rendering) update(checked) }
        addView(row, full(top = 4))
        return row
    }

    private fun slider(min: Float, max: Float, step: Float, initial: Float, update: (Int) -> Unit) =
        Slider(context).apply {
            valueFrom = min
            valueTo = max
            stepSize = step
            value = initial
            addOnChangeListener { _, value, fromUser ->
                if (!rendering && fromUser) update(value.roundToInt())
            }
        }

    private fun frequencyLabel(hz: Int) = if (hz >= 1000) "${hz / 1000} kHz" else "$hz Hz"
    private fun db(value: Int) = if (value > 0) "+$value dB" else "$value dB"
    private fun change(update: (NeptuneAudioLab.Tuning) -> NeptuneAudioLab.Tuning) {
        val slot = selection.profile
        NeptuneAudioLab.saveTuning(prefs, slot, update(NeptuneAudioLab.tuning(prefs, slot)), activate = true)
    }

    private fun choosePreset() {
        val live = NeptuneAudioLab.resolve(context, prefs)
        val profile = live.profile.name
        val custom = NeptuneAudioLab.customNames(prefs)
        val choices = presets.toList() + custom
        val options = NeptuneAudioLab.Preset.entries.map { "preset:$profile:${it.name}" } +
            custom.map { "custom:$profile:$it" }
        val selectedCustom = custom.firstOrNull {
            NeptuneAudioLab.loadCustom(prefs, it) == live.config.tuning
        }
        val selectedPreset = NeptuneAudioLab.Preset.entries.firstOrNull {
            it.levels == live.config.tuning.bands
        }
        val selected = selectedCustom?.let { "custom:$profile:$it" }
            ?: selectedPreset?.let { "preset:$profile:${it.name}" }
        NeptunePreferencePicker.openForResult(owner, presetButton,
            getString(R.string.neptune_lab_preset), choices.toTypedArray(), options.toTypedArray(),
            setOfNotNull(selected), PICKER_RESULT)
    }

    /** Called by the view-lifecycle result listener after the panel has closed. */
    internal fun applyPickerChoice(choice: String) {
        val action = choice.substringBefore(':')
        val value = choice.substringAfter(':', "")
        when (action) {
            "profile" -> {
                val profile = NeptuneAudioLab.Profile.entries.firstOrNull { it.name == value } ?: return
                val live = NeptuneAudioLab.resolve(context, prefs)
                NeptuneAudioLab.selectProfile(prefs, live.route, profile)
            }
            "preset", "custom" -> {
                // Capture the profile visible when the menu opened. A Bluetooth
                // route change during the closing spring must not edit another profile.
                val profile = NeptuneAudioLab.Profile.entries.firstOrNull {
                    it.name == value.substringBefore(':')
                } ?: return
                val name = value.substringAfter(':', "")
                val tuning = if (action == "preset") {
                    val preset = NeptuneAudioLab.Preset.entries.firstOrNull { it.name == name } ?: return
                    NeptuneAudioLab.tuning(prefs, profile).copy(bands = preset.levels)
                } else NeptuneAudioLab.loadCustom(prefs, name) ?: return
                NeptuneAudioLab.saveTuning(prefs, profile, tuning, activate = true)
            }
            "spatial" -> {
                val profile = NeptuneAudioLab.Profile.entries.firstOrNull {
                    it.name == value.substringBefore(':')
                } ?: return
                val mode = NeptuneAudioLab.SpatialMode.entries.firstOrNull {
                    it.name == value.substringAfter(':', "")
                } ?: return
                val tuning = NeptuneAudioLab.tuning(prefs, profile)
                // A stale picker result must not re-enable a disabled effect.
                if (!prefs.getBoolean(NeptuneAudioLab.ENABLED, false) || !tuning.spatialEnabled) return
                NeptuneAudioLab.saveTuning(prefs, profile, tuning.copy(spatialMode = mode))
            }
            "delete" -> NeptuneAudioLab.deleteCustom(prefs, value)
        }
    }

    private fun savePreset() {
        val input = EditText(context).apply {
            hint = getString(R.string.neptune_lab_preset_name)
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(32))
        }
        val container = LinearLayout(context).apply {
            setPadding(dp(24), 0, dp(24), 0)
            addView(input, full())
        }
        MaterialAlertDialogBuilder(context).setTitle(R.string.neptune_lab_save_preset)
            .setView(container)
            .setPositiveButton(R.string.neptune_lab_save) { _, _ ->
                if (!NeptuneAudioLab.saveCustom(prefs, input.text.toString(), selection.config.tuning))
                    Toast.makeText(context, R.string.neptune_lab_invalid_preset, Toast.LENGTH_SHORT).show()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun deletePreset(anchor: View) {
        val names = NeptuneAudioLab.customNames(prefs)
        if (names.isEmpty()) {
            Toast.makeText(context, R.string.neptune_lab_no_presets, Toast.LENGTH_SHORT).show()
            return
        }
        NeptunePreferencePicker.openForResult(owner, anchor,
            getString(R.string.neptune_lab_delete_preset), names.toTypedArray(),
            names.map { "delete:$it" }.toTypedArray(), emptySet(), PICKER_RESULT)
    }

    private fun refresh() {
        selection = NeptuneAudioLab.resolve(context, prefs)
        val config = selection.config
        val tuning = config.tuning
        rendering = true
        try {
            mainSwitch.isChecked = config.enabled
            bypassSwitch.isEnabled = config.enabled
            bypassSwitch.isChecked = config.bypass
            smartSwitch.isChecked = prefs.getBoolean(NeptuneAudioLab.SMART, false)
            headroomSwitch.isChecked = tuning.autoHeadroom
            routeText.text = selection.route?.let { context.getString(R.string.neptune_lab_route, it.label) }
                ?: getString(R.string.neptune_lab_route_unknown)
            profileButton.text = context.getString(R.string.neptune_lab_profile_value, profiles[selection.profile.ordinal])
            val custom = NeptuneAudioLab.customNames(prefs).firstOrNull {
                NeptuneAudioLab.loadCustom(prefs, it) == tuning
            }
            val preset = NeptuneAudioLab.Preset.entries.indexOfFirst { it.levels == tuning.bands }
            presetButton.text = context.getString(R.string.neptune_lab_preset_value,
                custom ?: presets.getOrNull(preset) ?: getString(R.string.neptune_lab_custom))
            for (i in bandSliders.indices) {
                bandLabels[i].text = "${frequencyLabel(NeptuneAudioLab.frequencies[i])}  ·  ${db(tuning.bands[i])}"
                if (bandSliders[i].value != tuning.bands[i].toFloat()) bandSliders[i].value = tuning.bands[i].toFloat()
            }
            preampLabel.text = context.getString(R.string.neptune_lab_gain_value, db(tuning.preamp))
            if (preampSlider.value != tuning.preamp.toFloat()) preampSlider.value = tuning.preamp.toFloat()
            val balance = when {
                tuning.balance < 0 -> context.getString(R.string.neptune_lab_left, -tuning.balance)
                tuning.balance > 0 -> context.getString(R.string.neptune_lab_right, tuning.balance)
                else -> getString(R.string.neptune_lab_center)
            }
            balanceLabel.text = context.getString(R.string.neptune_lab_balance_value, balance)
            if (balanceSlider.value != tuning.balance.toFloat()) balanceSlider.value = tuning.balance.toFloat()
            val spatialMode = tuning.spatialMode
            spatialButton.text = context.getString(R.string.neptune_lab_spatial_mode_value,
                spatialModes[spatialMode.ordinal])
            val spatialActive = config.spatialActive
            shareSpatialSwitch.isEnabled = spatialActive
            shareSpatialRow.isEnabled = spatialActive
            shareSpatialRow.isClickable = spatialActive
            shareSpatialRow.alpha = if (spatialActive) 1f else 0.48f
            shareSpatialInfo.alpha = if (spatialActive) 1f else 0.60f
            shareSpatialSwitch.isChecked = prefs.getBoolean(NeptuneAudioLab.SHARE_SPATIAL, false)
            spatialSwitch.isChecked = spatialActive
            spatialButton.isEnabled = spatialActive
            spatialButton.alpha = if (spatialActive) 1f else 0.48f
            spatialDescription.alpha = if (spatialActive) 1f else 0.60f
            spatialDescription.text = if (spatialActive && spatialMode == NeptuneAudioLab.SpatialMode.SYSTEM) {
                val status = when (NeptuneAudioLab.nativeSpatialStatus(context)) {
                    NeptuneAudioLab.NativeSpatialStatus.READY -> R.string.neptune_lab_spatial_system_ready
                    NeptuneAudioLab.NativeSpatialStatus.DISABLED -> R.string.neptune_lab_spatial_system_disabled
                    NeptuneAudioLab.NativeSpatialStatus.UNAVAILABLE -> R.string.neptune_lab_spatial_system_unavailable
                }
                "${spatialDescriptions[spatialMode.ordinal]}\n${getString(status)}"
            } else if (spatialActive && spatialMode.isLocal) {
                val calibration = when {
                    config.compactSpeakers -> R.string.neptune_lab_spatial_compact
                    selection.route == null -> R.string.neptune_lab_spatial_unknown_route
                    else -> R.string.neptune_lab_spatial_standard
                }
                val status = when {
                    config.bypass || tuning.spatialIntensity == 0 -> R.string.neptune_lab_spatial_dsp_paused
                    NeptuneAudioLab.recentSpatialPcm(config) -> R.string.neptune_lab_spatial_dsp_active
                    else -> R.string.neptune_lab_spatial_dsp_waiting
                }
                "${spatialDescriptions[spatialMode.ordinal]}\n${getString(calibration)} · ${getString(status)}"
            } else spatialDescriptions[spatialMode.ordinal]
            val intensityEnabled = spatialActive && spatialMode != NeptuneAudioLab.SpatialMode.ORIGINAL &&
                spatialMode != NeptuneAudioLab.SpatialMode.SYSTEM
            spatialSlider.isEnabled = intensityEnabled
            spatialLabel.alpha = if (intensityEnabled) 1f else 0.48f
            spatialLabel.text = context.getString(R.string.neptune_lab_spatial_intensity, tuning.spatialIntensity)
            if (spatialSlider.value != tuning.spatialIntensity.toFloat())
                spatialSlider.value = tuning.spatialIntensity.toFloat()
            curve.setBands(tuning.bands)
            legacySuppressionChanged(config.suppressLegacy)
        } finally {
            rendering = false
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        prefs.registerOnSharedPreferenceChangeListener(listener)
        handler.removeCallbacks(poll)
        poll.run()
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(poll)
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
        super.onDetachedFromWindow()
    }

    companion object {
        internal const val PICKER_RESULT = "neptune.audio.lab.picker"
    }

    private class CurveView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val curveValues = FloatArray(10)
        private var target = List(10) { 0 }
        private var animation: ValueAnimator? = null
        private val density = resources.displayMetrics.density
        private val primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
        private val muted = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        fun setBands(bands: List<Int>) {
            if (target == bands) return
            target = bands.toList()
            animation?.cancel()
            val initial = curveValues.copyOf()
            animation = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 150
                addUpdateListener {
                    val t = it.animatedValue as Float
                    for (i in curveValues.indices) curveValues[i] = initial[i] + (target[i] - initial[i]) * t
                    invalidate()
                }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val pad = 14 * density
            val top = pad
            val bottom = height - 23 * density
            val zero = (top + bottom) / 2
            val width = (this.width - 2 * pad).coerceAtLeast(1f)
            fun x(i: Int) = pad + width * i / 9
            fun y(v: Float) = zero - v / 12 * (bottom - top) / 2
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density
            paint.color = muted
            paint.alpha = 62
            for (gain in listOf(-12, -6, 0, 6, 12))
                canvas.drawLine(pad, y(gain.toFloat()), pad + width, y(gain.toFloat()), paint)
            paint.alpha = 255
            path.reset()
            path.moveTo(x(0), y(curveValues[0]))
            for (i in 1 until curveValues.size) {
                val mid = (x(i - 1) + x(i)) / 2
                path.cubicTo(mid, y(curveValues[i - 1]), mid, y(curveValues[i]), x(i), y(curveValues[i]))
            }
            paint.color = primary
            paint.strokeWidth = 3 * density
            paint.strokeCap = Paint.Cap.ROUND
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
            for (i in curveValues.indices) canvas.drawCircle(x(i), y(curveValues[i]), 3.4f * density, paint)
            paint.color = muted
            paint.textSize = 10 * density
            paint.textAlign = Paint.Align.CENTER
            listOf(0 to "31", 2 to "125", 4 to "500", 6 to "2k", 9 to "16k").forEach { (i, label) ->
                canvas.drawText(label, x(i), height - 5 * density, paint)
            }
        }

        override fun onDetachedFromWindow() {
            animation?.cancel()
            super.onDetachedFromWindow()
        }
    }
}
