package dev.brahmkshatriya.echo.ui

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.AudioManager.STREAM_MUSIC
import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.*
import com.google.android.material.color.MaterialColors
import com.google.android.material.slider.Slider
import dev.brahmkshatriya.echo.MainActivity
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.ui.player.motionEnabled
import dev.brahmkshatriya.echo.ui.player.motionMs
import dev.brahmkshatriya.echo.utils.ContextUtils.getSettings
import kotlin.math.roundToInt

class NeptuneVolume(private val host: MainActivity) {
    private val audio = host.getSystemService(AudioManager::class.java)
    private val container get() = host.findViewById<FrameLayout>(android.R.id.content)
    private var panel: LinearLayout? = null
    private lateinit var slider: Slider
    private lateinit var percent: TextView
    private lateinit var mute: ImageButton
    private var previous = 0
    private var dragging = false
    private val max get() = audio.getStreamMaxVolume(STREAM_MUSIC).coerceAtLeast(1)
    private val available get() = !audio.isVolumeFixed && audio.mode == AudioManager.MODE_NORMAL
    private fun dp(value: Int) = (value * host.resources.displayMetrics.density).roundToInt()
    private val hide = Runnable {
        panel?.run {
            if (motionEnabled()) animate().alpha(0f).scaleY(.9f).setDuration(host.motionMs(180))
                .withEndAction { dismiss() }.start()
            else dismiss()
        }
    }

    fun dismiss() {
        panel?.let {
            it.removeCallbacks(hide)
            it.animate().cancel()
            container.removeView(it)
        }
        panel = null
        dragging = false
    }

    fun adjust(up: Boolean): Boolean {
        if (!available) return false
        val direction = if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        try { audio.adjustStreamVolume(STREAM_MUSIC, direction, 0) }
        catch (_: SecurityException) { return false }
        show()
        return true
    }

    private fun set(value: Int) {
        try { if (available) audio.setStreamVolume(STREAM_MUSIC, value.coerceIn(0, max), 0) }
        catch (_: SecurityException) { dismiss(); return }
        show()
    }

    fun show() {
        if (!available) {
            audio.adjustStreamVolume(STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
            return
        }
        val fresh = panel == null
        val box = panel ?: create().also { panel = it }
        box.removeCallbacks(hide)
        box.animate().cancel()
        if (fresh && box.motionEnabled()) {
            box.scaleY = .77f
            box.alpha = 0f
            box.animate().alpha(1f).scaleY(1f).setInterpolator(OvershootInterpolator(1.1f))
                .setDuration(host.motionMs(260)).start()
        } else { box.alpha = 1f; box.scaleY = 1f }
        val level = audio.getStreamVolume(STREAM_MUSIC)
        val limit = max
        slider.valueTo = limit.toFloat()
        slider.value = level.coerceIn(0, limit).toFloat()
        percent.text = java.text.NumberFormat.getPercentInstance().format(level.toDouble() / limit)
        mute.setImageResource(if (level == 0) R.drawable.neptune_mute else R.drawable.neptune_volume)
        val timeout = if (android.os.Build.VERSION.SDK_INT >= 29)
            host.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
                .getRecommendedTimeoutMillis(2600, 4) else 2600
        if (!dragging) box.postDelayed(hide, timeout.toLong())
    }

    private fun create(): LinearLayout {
        val box = LinearLayout(host)
        val accent = MaterialColors.getColor(container, androidx.appcompat.R.attr.colorPrimary)
        val surface = MaterialColors.getColor(container, com.google.android.material.R.attr.colorSurfaceContainerHigh)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        box.elevation = dp(14).toFloat()
        box.isClickable = true
        box.background = GradientDrawable().apply {
            cornerRadius = dp(32).toFloat()
            setColor(surface)
        }
        percent = TextView(host).apply {
            gravity = Gravity.CENTER
            textSize = 14f
            setTextColor(accent)
        }
        box.addView(percent, dp(64), dp(44))
        val length = (container.height - dp(180)).coerceIn(dp(80), dp(188))
        slider = Slider(host).apply {
            contentDescription = host.getString(R.string.neptune_volume)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            rotation = -90f
            valueTo = max.toFloat()
            stepSize = 1f
            labelBehavior = com.google.android.material.slider.LabelFormatter.LABEL_GONE
            addOnChangeListener { _, level, user -> if (user) set(level.roundToInt()) }
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) {
                    dragging = true
                    box.removeCallbacks(hide)
                }
                override fun onStopTrackingTouch(slider: Slider) { dragging = false; show() }
            })
        }
        val track = FrameLayout(host)
        track.addView(slider, FrameLayout.LayoutParams(length, dp(56), Gravity.CENTER))
        box.addView(track, dp(64), length)
        mute = ImageButton(host).apply {
            setBackgroundColor(0)
            imageTintList = ColorStateList.valueOf(accent)
            contentDescription = host.getString(R.string.neptune_mute)
            setOnClickListener {
                val current = audio.getStreamVolume(STREAM_MUSIC)
                if (current > 0) { previous = current; set(0) }
                else set(previous.coerceAtLeast(1))
            }
        }
        box.addView(mute, dp(56), dp(52))
        val left = host.getSettings().getBoolean("neptune_left", false)
        val side = if (left) Gravity.LEFT else Gravity.RIGHT
        val params = FrameLayout.LayoutParams(dp(64), -2, Gravity.CENTER_VERTICAL or side)
        val insets = androidx.core.view.ViewCompat.getRootWindowInsets(container)?.getInsets(
            androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout())
        params.leftMargin = dp(12) + (insets?.left ?: 0)
        params.rightMargin = dp(12) + (insets?.right ?: 0)
        container.addView(box, params)
        return box
    }
}
