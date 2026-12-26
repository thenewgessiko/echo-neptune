package dev.brahmkshatriya.echo.playback.listener

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException

/** Local playback only. Resume is armed ONLY when this controller paused a playing item. */
class NeptuneMutePause(
    context: Context,
    private val player: Player,
    private val settings: SharedPreferences,
    private val isLocal: () -> Boolean
) : Player.Listener {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var wasMuted = false
    private var armedItem: MediaItem? = null
    private var closed = false
    private val tick = object : Runnable {
        override fun run() {
            if (closed || !settings.getBoolean(PAUSE, false)) return
            val muted = audio.isStreamMute(AudioManager.STREAM_MUSIC) ||
                audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
            if (!isLocal() || audio.mode != AudioManager.MODE_NORMAL) {
                armedItem = null
                wasMuted = false
            } else if (muted && !wasMuted) {
                if (player.isPlaying) {
                    armedItem = player.currentMediaItem
                    player.pause()
                }
                wasMuted = true
            } else if (!muted && wasMuted) {
                wasMuted = false
                val item = armedItem
                armedItem = null
                if (item != null && item == player.currentMediaItem &&
                    settings.getBoolean(RESUME, false) && !player.playWhenReady &&
                    player.playbackState == Player.STATE_READY &&
                    player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE)
                    player.play()
            }
            handler.postDelayed(this, 350L)
        }
    }

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PAUSE || key == RESUME) handler.post { refresh() }
    }

    init {
        player.addListener(this)
        settings.registerOnSharedPreferenceChangeListener(listener)
        refresh()
    }

    private fun refresh() {
        handler.removeCallbacks(tick)
        if (closed || !settings.getBoolean(PAUSE, false)) {
            armedItem = null
            wasMuted = false
            return
        }
        if (!settings.getBoolean(RESUME, false)) armedItem = null
        handler.post(tick)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { armedItem = null }
    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (playWhenReady || reason != Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) armedItem = null
    }
    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) armedItem = null
    }
    override fun onPlayerError(error: PlaybackException) { armedItem = null }

    fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        settings.unregisterOnSharedPreferenceChangeListener(listener)
        player.removeListener(this)
        armedItem = null
    }

    companion object {
        const val PAUSE = "neptune_pause_when_muted"
        const val RESUME = "neptune_resume_when_unmuted"
    }
}
