package dev.brahmkshatriya.echo.playback

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import dev.brahmkshatriya.echo.playback.MediaItemUtils.extensionId
import dev.brahmkshatriya.echo.playback.MediaItemUtils.serverIndex
import dev.brahmkshatriya.echo.playback.MediaItemUtils.sourceIndex
import dev.brahmkshatriya.echo.playback.MediaItemUtils.retries

/**
 * Two independently buffered decoders, not a seek-based imitation: the incoming
 * decoder becomes the session player while it is already playing at the start of
 * the overlap. There is no replay/seek of the incoming audio at the end.
 * All state and gain operations are on the application (main) looper.
 */
@OptIn(UnstableApi::class)
internal class NeptuneCrossfade(
    private val settings: SharedPreferences,
    private val current: () -> Deck?,
    private val canUse: () -> Boolean,
    private val createStandby: () -> Deck,
    private val promote: (outgoing: Deck, incoming: Deck) -> Boolean,
    private val finishFocus: (Deck) -> Unit,
    private val release: (Deck) -> Unit
) {
    class Deck(val exo: ExoPlayer, val player: ShufflePlayer)

    private data class Key(val id: String, val extension: String, val server: Int, val source: Int, val retry: Int)
    private fun MediaItem.key() = Key(mediaId, extensionId, serverIndex, sourceIndex, retries)
    private fun same(a: Key, b: Key): Boolean =
        a.id == b.id && a.extension == b.extension && a.retry == b.retry &&
            (a.server == b.server || a.server < 0 || b.server < 0) &&
            (a.source == b.source || a.source < 0 || b.source < 0)
    private fun queue(deck: Deck) = (0 until deck.exo.mediaItemCount).map { deck.exo.getMediaItemAt(it).key() }

    private data class Plan(
        val owner: Deck, val oldIndex: Int, val nextIndex: Int,
        val old: Key, val next: Key, val order: List<Key>,
        val shuffle: Boolean, val repeat: Int, val length: Long
    )
    private data class Pending(val plan: Plan, val incoming: Deck, var starting: Boolean = false)
    private data class Fade(
        val plan: Plan, val incoming: Deck, val startOldPosition: Long,
        val startNewPosition: Long, val duration: Long, val gain: Float,
        var lastPosition: Long, var lastProgress: Float = 0f,
        var interruptListener: Player.Listener? = null
    )

    private var pending: Pending? = null
    private var fade: Fade? = null
    private var blocked: Triple<Deck, Int, Int>? = null
    private var closed = false
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (closed) return
            try {
                update()
            } catch (_: Exception) {
                // Optional feature must never interrupt the ordinary queue when
                // a source/decoder is incompatible. Do not retry the same pair.
                pending?.let { block(it.plan) }
                finishNow()
            }
            if (!closed && (durationMs(settings) > 0 || pending != null || fade != null)) {
                val imminent = pending?.let { it.starting || remaining(it.plan.owner) <= it.plan.length + 500L } == true
                val delay = if (fade != null || imminent) 32L
                    else if (current()?.exo?.isPlaying == true && canUse()) 180L else 750L
                handler.postDelayed(this, delay)
            }
        }
    }

    fun refresh() {
        handler.removeCallbacks(tick)
        if (closed) return
        if (durationMs(settings) == 0L) finishNow()
        else handler.post(tick)
    }

    private fun block(plan: Plan) { blocked = Triple(plan.owner, plan.oldIndex, plan.nextIndex) }

    /** Stop only the speculative/inactive player; never stop the session's active deck. */
    fun finishNow() {
        dropPending()
        finishFade()
    }

    private fun dropPending() {
        val p = pending ?: return
        pending = null
        // Promotion is committed before the pending slot is cleared; guard
        // against releasing the session player if a platform callback fails.
        if (current() !== p.incoming) {
            if (current() === p.plan.owner) runCatching { p.plan.owner.exo.setPauseAtEndOfMediaItems(false) }
            release(p.incoming)
        }
    }

    private fun finishFade(restoreFocus: Boolean = true) {
        val f = fade ?: return
        fade = null
        f.interruptListener?.let { runCatching { f.incoming.exo.removeListener(it) } }
        // No more queued audio is allowed from the old player.
        runCatching { f.plan.owner.exo.volume = 0f }
        runCatching { f.plan.owner.exo.pause() }
        if (current() !== f.plan.owner) release(f.plan.owner)
        if (current() === f.incoming) {
            runCatching { f.incoming.exo.volume = f.gain }
            if (restoreFocus) runCatching { finishFocus(f.incoming) }
        }
        Log.d(TAG, "Crossfade finished")
    }

    private fun remaining(deck: Deck): Long {
        val d = deck.exo.duration
        return if (d == C.TIME_UNSET || d <= 0L) -1L
        else (d - deck.exo.currentPosition).coerceAtLeast(0L)
    }

    private fun compatible(deck: Deck, transitionMs: Long): Boolean {
        val p = deck.exo
        if (p.playbackState != Player.STATE_READY || p.isCurrentMediaItemLive ||
            p.isCurrentMediaItemDynamic || !p.isCurrentMediaItemSeekable ||
            p.duration == C.TIME_UNSET || p.duration <= transitionMs + 1000L ||
            p.playbackParameters.speed != 1f || p.playbackParameters.pitch != 1f) return false
        val groups = p.currentTracks.groups
        return groups.any { it.type == C.TRACK_TYPE_AUDIO && it.isSelected } &&
            groups.none { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
    }

    private fun validPlan(plan: Plan, fullQueue: Boolean = false): Boolean {
        if (current() !== plan.owner || !canUse()) return false
        val p = plan.owner.exo
        if (p.currentMediaItemIndex != plan.oldIndex || p.nextMediaItemIndex != plan.nextIndex ||
            p.repeatMode != plan.repeat || p.shuffleModeEnabled != plan.shuffle ||
            p.mediaItemCount != plan.order.size || durationMs(settings) != plan.length ||
            !p.isPlaying || !compatible(plan.owner, plan.length)) return false
        val old = p.currentMediaItem?.key() ?: return false
        if (!same(old, plan.old) || !same(p.getMediaItemAt(plan.nextIndex).key(), plan.next)) return false
        if (fullQueue && !queue(plan.owner).zip(plan.order).all { same(it.first, it.second) }) return false
        return true
    }

    private fun prepare(owner: Deck, duration: Long) {
        val p = owner.exo
        val index = p.currentMediaItemIndex
        val next = p.nextMediaItemIndex
        if (next == C.INDEX_UNSET || next == index || next !in 0 until p.mediaItemCount ||
            p.repeatMode == Player.REPEAT_MODE_ONE) return
        val oldKey = p.currentMediaItem?.key() ?: return
        val nextKey = p.getMediaItemAt(next).key()
        // Duplicate track IDs and very short/unknown streams deliberately use
        // the normal Media3 transition, avoiding ambiguous resolver identities.
        if (oldKey.id == nextKey.id || blocked == Triple(owner, index, next)) return
        val plan = Plan(owner, index, next, oldKey, nextKey, queue(owner),
            p.shuffleModeEnabled, p.repeatMode, duration)
        val candidate = try { createStandby() } catch (_: Exception) { block(plan); return }
        pending = Pending(plan, candidate)
        candidate.exo.volume = 0f
        candidate.exo.playWhenReady = false
        candidate.player.copyQueueFrom(owner.player, next)
        candidate.exo.prepare()
    }

    private fun updatePending(p: Pending) {
        val plan = p.plan
        if (!validPlan(plan)) { dropPending(); return }
        val left = remaining(plan.owner)
        val next = p.incoming.exo
        if (next.playerError != null || next.playbackState == Player.STATE_ENDED || left < 220L) {
            block(plan); dropPending(); return
        }
        if (!p.starting) {
            if (left > plan.length) return
            if (next.playbackState == Player.STATE_READY && !compatible(p.incoming, plan.length)) {
                block(plan); dropPending(); return
            }
            val buffered = next.bufferedPosition - next.currentPosition
            if (!compatible(p.incoming, plan.length) || buffered < minOf(plan.length + 350L, next.duration - next.currentPosition)) return
            // The decoder starts muted. Only an actually playing decoder can
            // take ownership, so a failed prebuffer never sacrifices the first song.
            p.starting = true
            next.play()
        }
        if (!next.isPlaying) return
        if (!validPlan(plan, fullQueue = true) || !compatible(p.incoming, plan.length) ||
            next.currentMediaItemIndex != plan.nextIndex ||
            next.currentMediaItem?.key()?.let { same(it, plan.next) } != true) {
            block(plan); dropPending(); return
        }
        val old = plan.owner.exo
        val gain = old.volume.coerceIn(0f, 1f)
        old.setPauseAtEndOfMediaItems(true)
        val state = Fade(plan, p.incoming, old.currentPosition, next.currentPosition,
            minOf(plan.length, left).coerceAtLeast(1L), gain, old.currentPosition)
        if (!promote(plan.owner, p.incoming)) {
            old.setPauseAtEndOfMediaItems(false)
            block(plan); dropPending(); return
        }
        fade = state
        pending = null
        // User pause, seek, skip or decoder errors abort the old deck promptly.
        fun interrupt() { handler.post { if (fade === state) finishFade() } }
        val listener = object : Player.Listener {
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                    reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) interrupt()
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = interrupt()
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) interrupt()
            }
            override fun onPlayerError(error: PlaybackException) = interrupt()
        }
        state.interruptListener = listener
        next.addListener(listener)
        blocked = null
        // First endpoint: old remains audible at its original gain, new starts at zero.
        next.volume = 0f
        old.volume = gain
        Log.d(TAG, "Actual audio overlap started: ${state.duration}ms")
    }

    private fun updateFade(f: Fade) {
        val old = f.plan.owner.exo
        val next = f.incoming.exo
        if (current() !== f.incoming || !canUse() || durationMs(settings) != f.plan.length) {
            finishFade(); return
        }
        if (!next.playWhenReady || next.playbackState != Player.STATE_READY ||
            next.currentMediaItemIndex != f.plan.nextIndex ||
            next.currentMediaItem?.key()?.let { same(it, f.plan.next) } != true) {
            finishFade(); return
        }
        if (old.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE ||
            old.playbackState == Player.STATE_READY && !old.playWhenReady &&
                old.currentMediaItemIndex == f.plan.oldIndex && remaining(f.plan.owner) > 250L) {
            // The old engine still owns audio focus during the short overlap.
            // A focus loss/noisy route pauses BOTH engines, never leaking audio.
            next.pause()
            finishFade()
            return
        }
        if (!old.isPlaying || old.currentMediaItemIndex != f.plan.oldIndex ||
            old.currentMediaItem?.key()?.let { same(it, f.plan.old) } != true) {
            finishFade(); return
        }
        val elapsed = old.currentPosition - f.startOldPosition
        val newElapsed = next.currentPosition - f.startNewPosition
        // A user seek or unexpected discontinuity ends the overlap immediately.
        // Track the actual decoder positions, not an independent animation clock.
        if (old.currentPosition < f.lastPosition - 150L ||
            kotlin.math.abs(newElapsed - elapsed) > 850L) {
            finishFade(); return
        }
        f.lastPosition = old.currentPosition
        val progress = (elapsed.toFloat() / f.duration).coerceIn(f.lastProgress, 1f)
        f.lastProgress = progress
        // Complementary amplitude avoids additive gain clipping at midpoint.
        // Both independently decoded audio outputs are genuinely audible here.
        old.volume = f.gain * (1f - progress)
        next.volume = f.gain * progress
        if (progress >= 1f) finishFade()
    }

    private fun update() {
        fade?.let { updateFade(it); return }
        pending?.let { updatePending(it); return }
        val duration = durationMs(settings)
        val owner = current() ?: return
        if (duration <= 0L || !canUse() || !owner.exo.isPlaying || !compatible(owner, duration)) return
        val left = remaining(owner)
        if (left > duration + PREBUFFER_MS + 2000L) blocked = null
        if (left in (duration + 1L)..(duration + PREBUFFER_MS)) prepare(owner, duration)
    }

    fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        dropPending()
        finishFade(restoreFocus = false)
    }

    companion object {
        private const val TAG = "NeptuneCrossfade"
        const val KEY = "neptune_crossfade_seconds"
        private const val PREBUFFER_MS = 15_000L
        fun durationMs(settings: SharedPreferences): Long =
            runCatching { settings.getInt(KEY, 0).coerceIn(0, 10) * 1000L }.getOrDefault(0L)
    }
}
