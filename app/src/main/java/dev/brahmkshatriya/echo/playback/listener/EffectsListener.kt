package dev.brahmkshatriya.echo.playback.listener

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.media.audiofx.AudioEffect
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import dev.brahmkshatriya.echo.extensions.ExtensionUtils.copyTo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.pow
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
class EffectsListener(
    private val exoPlayer: ExoPlayer,
    private val context: Context,
    private val audioSessionFlow: MutableStateFlow<Int>,
    private var suppressLegacyTone: Boolean = false
) : Player.Listener {

    init {
        audioSessionFlow.value = exoPlayer.audioSessionId
        if (exoPlayer.audioSessionId > 0) context.broadcastAudioSession()
    }

    // Keep the global instance registered for the whole lifetime of *each*
    // deck. A per-track override must not detach the global controls.
    private val settings: SharedPreferences = context.globalFx()
    private var trackSettings: SharedPreferences? = null
    private var mediaId: String? = null
    private val liveGlobal = mutableSetOf<String>()
    private var effects: Effects = createEffects()

    private val trackListener = OnSharedPreferenceChangeListener { _, key ->
        if (key == null) liveGlobal.clear()
        else liveGlobal.remove(key)
        applyCurrentEffects()
    }
    private val globalListener = OnSharedPreferenceChangeListener { _, key ->
        when {
            key == CUSTOM_EFFECTS -> updateTrackSettings()
            key == null || key == GLOBAL_RESET -> {
                updateTrackSettings()
                liveGlobal.addAll(EFFECT_KEYS)
            }
            key != null && key in EFFECT_KEYS -> liveGlobal.add(key)
        }
        applyCurrentEffects()
    }

    init {
        settings.registerOnSharedPreferenceChangeListener(globalListener)
        updateTrackSettings()
        applyCurrentEffects()
    }

    private fun updateTrackSettings() {
        val id = exoPlayer.currentMediaItem?.mediaId
        if (mediaId != id) {
            liveGlobal.clear()
            mediaId = id
        }
        val next = context.getFxPrefs(settings, id?.hashCode())
        if (next !== trackSettings) {
            trackSettings?.unregisterOnSharedPreferenceChangeListener(trackListener)
            trackSettings = next
            next?.registerOnSharedPreferenceChangeListener(trackListener)
        }
    }

    // Global controls take effect immediately for this playing item, without
    // rewriting any saved per-track preset. Its saved values take effect again
    // on a later track transition; editing that specific item also takes priority.
    private fun prefsFor(key: String) =
        if (key in liveGlobal) settings else trackSettings ?: settings

    private fun applyCurrentEffects() {
        val index = prefsFor(PLAYBACK_SPEED).getInt(PLAYBACK_SPEED, speedRange.indexOf(1f))
        val speed = speedRange.getOrNull(index) ?: 1f
        val pitch = if (prefsFor(CHANGE_PITCH).getBoolean(CHANGE_PITCH, true)) speed else 1f
        val playback = PlaybackParameters(speed, pitch)
        if (exoPlayer.playbackParameters != playback)
            exoPlayer.playbackParameters = playback
        applyTone()
    }

    private fun applyTone() {
        effects.applyBassBoost(if (suppressLegacyTone) 0
            else prefsFor(BASS_BOOST).getInt(BASS_BOOST, 0).coerceIn(0, 10))
    }

    private fun createEffects() = Effects(exoPlayer.audioSessionId)

    fun setLegacyToneSuppressed(suppressed: Boolean) {
        if (suppressLegacyTone == suppressed) return
        suppressLegacyTone = suppressed
        applyTone()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        updateTrackSettings()
        applyCurrentEffects()
    }
    override fun onAudioSessionIdChanged(audioSessionId: Int) {
        release()
        audioSessionFlow.value = audioSessionId
        if (audioSessionId > 0) context.broadcastAudioSession()
        effects = createEffects()
        applyCurrentEffects()
    }

    class Effects(private val sessionId: Int) {
        // Do not open or disable native equalizers while no legacy boost was
        // requested. This avoids interfering with an external audio effect on
        // that session when switching Lab/Bypass or just changing speed/pitch.
        private var equalizer: Equalizer? = null
        private var gain: LoudnessEnhancer? = null
        private var strengthApplied = 0

        fun applyBassBoost(strength: Int) {
            if (strength == strengthApplied || sessionId <= 0) return
            if (strength == 0) {
                release()
                return
            }
            if (equalizer == null) equalizer = runCatching { Equalizer(0, sessionId) }.getOrNull()
            if (gain == null) gain = runCatching { LoudnessEnhancer(sessionId) }.getOrNull()
            runCatching {
                equalizer?.apply {
                    val value =
                        (strength * bandLevelRange.last().toDouble() / 10).roundToInt().toShort()
                    val zero = numberOfBands.toDouble() * 2 / 3
                    for (it in 0 until numberOfBands) {
                        val v = (-(it - zero).pow(3) * value / zero.pow(3)).roundToInt()
                        setBandLevel(it.toShort(), v.toShort())
                    }
                    setEnabled(true)
                }
            }
            runCatching {
                gain?.apply {
                    val g = (strength.toDouble().pow(1.toDouble() / 3) * 1600).roundToInt()
                    setTargetGain(g)
                    setEnabled(true)
                }
            }
            strengthApplied = strength
        }

        fun release() {
            runCatching { equalizer?.setEnabled(false) }
            runCatching { gain?.setEnabled(false) }
            runCatching { equalizer?.release() }
            runCatching { gain?.release() }
            equalizer = null
            gain = null
            strengthApplied = 0
        }
    }

    companion object {
        const val GLOBAL_FX = "global_fx"
        const val BASS_BOOST = "bass_boost"
        const val PLAYBACK_SPEED = "playback_speed"
        val speedRange = listOf(
            0.1f, 0.175f, 0.25f, 0.33f, 0.5f, 0.66f, 0.75f, 0.85f, 0.9f, 0.95f,
            1f, 1.05f, 1.1f, 1.15f, 1.25f, 1.33f, 1.5f, 1.66f, 1.75f, 1.88f, 2f,
            2.33f, 2.5f, 3f, 4f, 8f, 16f, 32f, 64f
        )

        const val CHANGE_PITCH = "change_pitch"
        const val CUSTOM_EFFECTS = "custom_effects"
        private const val GLOBAL_RESET = "global_fx_reset_revision"
        private val EFFECT_KEYS = setOf(PLAYBACK_SPEED, CHANGE_PITCH, BASS_BOOST)

        fun Context.globalFx() = getSharedPreferences(GLOBAL_FX, Context.MODE_PRIVATE)!!
        fun Context.deleteGlobalFx() {
            // Deleting the preference file replaces the object cached by the
            // UI, leaving active decoder listeners attached to the old one.
            // Reset the existing instance and keep per-track preset metadata.
            val prefs = globalFx()
            prefs.edit {
                EFFECT_KEYS.forEach { remove(it) }
                putLong(GLOBAL_RESET, prefs.getLong(GLOBAL_RESET, 0L) + 1L)
            }
        }
        fun Context.getFxPrefs(settings: SharedPreferences, id: Int? = null): SharedPreferences? {
            if (id == null) return null
            val string = id.toString()
            val hasCustom = settings.getStringSet(CUSTOM_EFFECTS, emptySet())?.contains(string)
                ?: false
            return if (!hasCustom) null
            else getSharedPreferences("fx_$string", Context.MODE_PRIVATE)!!.apply {
                if (getBoolean("init", false)) return@apply
                settings.copyTo(this)
                edit { putBoolean("init", true) }
            }
        }

        fun Context.deleteFxPrefs(id: Int) {
            val global = globalFx()
            // Keep the active track preference object observable as well.
            getSharedPreferences("fx_$id", Context.MODE_PRIVATE).edit {
                putInt(PLAYBACK_SPEED, global.getInt(PLAYBACK_SPEED, speedRange.indexOf(1f)))
                putBoolean(CHANGE_PITCH, global.getBoolean(CHANGE_PITCH, true))
                putInt(BASS_BOOST, global.getInt(BASS_BOOST, 0))
                putBoolean("init", true)
            }
        }
    }

    private fun Context.broadcastAudioSession() {
        val id = exoPlayer.audioSessionId
        sendBroadcast(Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
            putExtra(AudioEffect.EXTRA_AUDIO_SESSION, id)
            putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        })
    }

    private fun Context.broadcastAudioSessionClose(id: Int) {
        sendBroadcast(Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
            putExtra(AudioEffect.EXTRA_AUDIO_SESSION, id)
        })
    }

    fun close() {
        settings.unregisterOnSharedPreferenceChangeListener(globalListener)
        trackSettings?.unregisterOnSharedPreferenceChangeListener(trackListener)
        trackSettings = null
        release()
    }

    private fun release() {
        effects.release()
        if (audioSessionFlow.value > 0) context.broadcastAudioSessionClose(audioSessionFlow.value)
    }
}