package dev.brahmkshatriya.echo.ui

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.AudioManager.STREAM_MUSIC
import android.view.Gravity
import android.view.View
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.animation.PathInterpolator
import androidx.core.graphics.ColorUtils
import android.widget.*
import com.google.android.material.color.MaterialColors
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
    private lateinit var slider: VolumeTrack
    private var levelMotion: ValueAnimator? = null
    private var previewConfig: NeptuneVolumeConfig? = null
    private var origin: Int? = null
    private var currentConfig: NeptuneVolumeConfig? = null
    private var exiting = false
    private var sideOffset = 0f
    private var shownPercent = -1
    private lateinit var percent: TextView
    private lateinit var mute: ImageButton
    private var previous = 0
    private var dragging = false
    private val max get() = audio.getStreamMaxVolume(STREAM_MUSIC).coerceAtLeast(1)
    private val available get() = !audio.isVolumeFixed && audio.mode == AudioManager.MODE_NORMAL
    private fun dp(value: Int) = (value * host.resources.displayMetrics.density).roundToInt()
    private val hide = Runnable {
        panel?.let { box ->
            if (dragging) return@let
            if (!box.motionEnabled()) dismiss()
            else {
                exiting = true
                box.animate().cancel()
                box.animate().translationX(sideOffset).alpha(0f).scaleY(.88f).scaleX(.91f)
                    .setInterpolator(PathInterpolator(.4f, 0f, .8f, .45f))
                    .setDuration(host.motionMs(215))
                    .withEndAction { if (panel === box && exiting) dismiss() }.start()
            }
        }
    }

    private fun reveal(box: View, fresh: Boolean) {
        box.removeCallbacks(hide)
        if (!fresh && !exiting) return
        exiting = false
        box.animate().cancel()
        if (!box.motionEnabled()) {
            box.alpha = 1f
            box.scaleY = 1f
            box.scaleX = 1f
            box.translationX = 0f
            return
        }
        if (fresh) {
            box.translationX = sideOffset
            box.scaleY = .8f
            box.scaleX = .9f
            box.alpha = 0f
        }
        box.animate().translationX(0f).alpha(1f).scaleY(1f).scaleX(1f)
            .setInterpolator(PathInterpolator(.18f, .86f, .24f, 1f))
            .setDuration(host.motionMs(340)).start()
    }

    fun dismiss() {
        exiting = false
        levelMotion?.cancel()
        levelMotion = null
        panel?.let {
            it.removeCallbacks(hide)
            it.animate().cancel()
            container.removeView(it)
        }
        panel = null
        currentConfig = null
        previewConfig = null
        origin = null
        dragging = false
        shownPercent = -1
    }

    private fun paintLevel(fraction: Float) {
        slider.fill = fraction.coerceIn(0f, 1f)
        val n = (slider.fill * 100).roundToInt()
        if (n != shownPercent) {
            shownPercent = n
            percent.text = "$n%"
        }
    }

    fun adjust(up: Boolean): Boolean {
        if (!available) return false
        if (previewConfig != null) dismiss()
        val before = audio.getStreamVolume(STREAM_MUSIC)
        val direction = if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        try { audio.adjustStreamVolume(STREAM_MUSIC, direction, 0) }
        catch (_: SecurityException) { return false }
        origin = if (up) NeptuneVolumeConfig.read(host).upOrigin else NeptuneVolumeConfig.read(host).downOrigin
        show(before)
        return true
    }

    private fun set(value: Int) {
        try { if (available) audio.setStreamVolume(STREAM_MUSIC, value.coerceIn(0, max), 0) }
        catch (_: SecurityException) { dismiss(); return }
        show()
    }

    fun showPreview(config: NeptuneVolumeConfig, up: Boolean) {
        dismiss()
        previewConfig = config
        origin = if (up) config.upOrigin else config.downOrigin
        show()
    }

    fun show(before: Int? = null) {
        if (!available) {
            audio.adjustStreamVolume(STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
            return
        }
        val config = previewConfig ?: NeptuneVolumeConfig.read(host)
        if (panel != null && currentConfig != config) {
            val preview = previewConfig
            val keyOrigin = origin
            dismiss()
            previewConfig = preview
            origin = keyOrigin
        }
        val fresh = panel == null
        val box = panel ?: create(config).also { panel = it; currentConfig = config }
        if (!fresh) origin?.let { y ->
            val location = (container.height * (y / 100f)) - box.top
            box.pivotY = location.coerceIn(0f, box.height.toFloat().coerceAtLeast(1f))
        }
        reveal(box, fresh)
        val limit = max
        val level = audio.getStreamVolume(STREAM_MUSIC).coerceIn(0, limit)
        val target = level.toFloat() / limit
        slider.max = limit
        slider.progress = level
        levelMotion?.cancel()
        val from = if (fresh) (before ?: level).coerceIn(0, limit).toFloat() / limit else slider.fill
        if (!dragging && box.motionEnabled() && from != target) {
            paintLevel(from)
            levelMotion = ValueAnimator.ofFloat(from, target).apply {
                duration = host.motionMs(185)
                interpolator = PathInterpolator(.15f, .65f, .25f, 1f)
                addUpdateListener { paintLevel(it.animatedValue as Float) }
                start()
            }
        } else paintLevel(target)
        mute.setImageResource(if (level == 0) R.drawable.neptune_mute else R.drawable.neptune_volume)
        val timeout = if (android.os.Build.VERSION.SDK_INT >= 29)
            host.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
                .getRecommendedTimeoutMillis(2600, 4) else 2600
        if (!dragging) box.postDelayed(hide, timeout.toLong())
    }

    private fun create(config: NeptuneVolumeConfig): LinearLayout {
        val box = LinearLayout(host)
        val accent = MaterialColors.getColor(container, androidx.appcompat.R.attr.colorPrimary)
        val surface = MaterialColors.getColor(container, com.google.android.material.R.attr.colorSurfaceContainerHigh)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        box.elevation = dp(14).toFloat()
        box.isClickable = true
        box.background = GradientDrawable().apply {
            cornerRadius = dp(34).toFloat()
            setColor(surface)
        }
        val foreground = MaterialColors.getColor(container, com.google.android.material.R.attr.colorOnSurface)
        percent = TextView(host).apply {
            gravity = Gravity.CENTER
            textSize = 14f
            setTextColor(foreground)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val insets = androidx.core.view.ViewCompat.getRootWindowInsets(container)?.getInsets(
            androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout())
        val safeHeight = (container.height - (insets?.top ?: 0) - (insets?.bottom ?: 0)).coerceAtLeast(dp(180))
        val desired = dp(config.height - 92)
        val length = desired.coerceIn(dp(48), (safeHeight - dp(112)).coerceAtLeast(dp(48)))
        slider = VolumeTrack(host, accent, ColorUtils.blendARGB(surface, foreground, .11f)).apply {
            contentDescription = host.getString(R.string.neptune_volume)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            rotation = -90f
            setPadding(0, 0, 0, 0)
            thumb = null
            background = null
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(view: SeekBar, value: Int, user: Boolean) {
                    if (user) this@NeptuneVolume.set(value)
                }
                override fun onStartTrackingTouch(view: SeekBar) {
                    dragging = true
                    levelMotion?.cancel()
                    reveal(box, false)
                }
                override fun onStopTrackingTouch(view: SeekBar) { dragging = false; show() }
            })
        }
        val track = FrameLayout(host)
        track.addView(slider, FrameLayout.LayoutParams(length, dp(56), Gravity.CENTER))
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
        box.addView(mute, dp(56), dp(48))
        box.addView(track, dp(74), length)
        box.addView(percent, dp(74), dp(44))
        val left = config.left
        val side = if (left) Gravity.LEFT else Gravity.RIGHT
        val params = FrameLayout.LayoutParams(dp(74), length + dp(92), Gravity.TOP or side)
        params.leftMargin = dp(12) + (insets?.left ?: 0)
        params.rightMargin = dp(12) + (insets?.right ?: 0)
        sideOffset = if (left) -(dp(74) + params.leftMargin).toFloat()
            else (dp(74) + params.rightMargin).toFloat()
        val safeTop = (insets?.top ?: 0) + dp(8)
        val safeBottom = (container.height - (insets?.bottom ?: 0) - dp(8)).coerceAtLeast(safeTop)
        val availableTravel = (safeBottom - safeTop - params.height).coerceAtLeast(0)
        params.topMargin = safeTop + (availableTravel * config.position / 100f).roundToInt()
        box.pivotX = if (left) 0f else dp(74).toFloat()
        box.pivotY = ((origin ?: config.position) / 100f * container.height - params.topMargin)
            .coerceIn(0f, params.height.toFloat())
        container.addView(box, params)
        return box
    }

    // The SeekBar supplies touch, keyboard and accessibility. Only its fill is animated.
    private class VolumeTrack(host: MainActivity, val accent: Int, val trough: Int) :
        androidx.appcompat.widget.AppCompatSeekBar(host) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val outlinePath = Path()
        var fill = 0f
            set(value) { field = value; invalidate() }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val radius = 14f * resources.displayMetrics.density
            outlinePath.rewind()
            outlinePath.addRoundRect(0f, h / 2f - radius, w.toFloat(), h / 2f + radius,
                radius, radius, Path.Direction.CW)
        }

        override fun onDraw(canvas: Canvas) {
            paint.color = trough
            canvas.drawPath(outlinePath, paint)
            val saved = canvas.save()
            canvas.clipRect(0f, 0f, width * fill, height.toFloat())
            paint.color = accent
            canvas.drawPath(outlinePath, paint)
            canvas.restoreToCount(saved)
        }
    }
}
