package dev.brahmkshatriya.echo.playback.listener

import dev.brahmkshatriya.echo.AppDiagnostics
import dev.brahmkshatriya.echo.AppDiagnostics.Event as DevEvent
import android.content.Context
import dev.brahmkshatriya.echo.playback.NeptuneDiagnostics
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import dev.brahmkshatriya.echo.extensions.exceptions.AppException
import dev.brahmkshatriya.echo.playback.MediaItemUtils
import dev.brahmkshatriya.echo.playback.MediaItemUtils.extensionId
import dev.brahmkshatriya.echo.playback.MediaItemUtils.serverIndex
import dev.brahmkshatriya.echo.playback.MediaItemUtils.sourceIndex
import dev.brahmkshatriya.echo.playback.ShufflePlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException

/** Bounded recovery of the active local deck. All state is accessed on the player looper. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class NeptunePlaybackRecovery(
    context: Context,
    private val scope: CoroutineScope,
    private val currentPlayer: () -> Player,
    private val report: (MediaItem?, Throwable) -> Unit
) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private data class Key(val player: Player, val index: Int, val id: String, val extension: String)
    private data class Attempt(
        val key: Key,
        val started: Long,
        var position: Long,
        var count: Int = 0
    )
    private enum class Retry(val limit: Int, val waitForNetwork: Boolean) {
        NETWORK(3, true), REFRESH(1, false), NONE(0, false)
    }

    private var attempt: Attempt? = null
    private var retryJob: Job? = null
    private var healthyJob: Job? = null
    private var repairing = false

    private fun key(player: Player): Key? {
        val item = player.currentMediaItem ?: return null
        if (item.mediaMetadata.extras?.containsKey("state") != true) return null
        return Key(player, player.currentMediaItemIndex, item.mediaId, item.extensionId)
    }

    private fun hasNetwork(): Boolean = runCatching {
        val manager = connectivity ?: return true
        val network = manager.activeNetwork ?: return false
        manager.getNetworkCapabilities(network)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(true)

    private fun classify(error: PlaybackException): Retry {
        // Inspect the entire chain: provider errors are frequently wrapped in IOException.
        val causes = generateSequence<Throwable>(error) { it.cause }
            .take(20).toList()
        if (causes.any { it is AppException.LoginRequired }) return Retry.NONE
        val http = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
        if (http != null) return when (http.responseCode) {
            408, in 500..599 -> Retry.NETWORK
            403, 404, 410 -> Retry.REFRESH
            else -> Retry.NONE // authentication, rate limiting, invalid requests
        }
        if (causes.any {
                it is UnknownHostException || it is SocketException ||
                    it is InterruptedIOException || it is EOFException
            }) return Retry.NETWORK
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_TIMEOUT -> Retry.NETWORK
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED ->
                if (hasNetwork()) Retry.REFRESH else Retry.NETWORK
            else -> Retry.NONE
        }
    }

    fun reset() {
        retryJob?.cancel()
        retryJob = null
        healthyJob?.cancel()
        healthyJob = null
        attempt = null
    }

    fun onTransition() {
        if (!repairing && attempt?.key != key(currentPlayer())) reset()
    }

    fun onTimelineChanged(reason: Int) {
        if (!repairing && retryJob != null && reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) reset()
    }

    fun onSeek() {
        if (!repairing && retryJob != null) reset()
    }

    fun onPlaybackStateChanged(state: Int) {
        if (!repairing && retryJob != null && state != Player.STATE_IDLE) reset()
    }

    fun onIsPlayingChanged(playing: Boolean) {
        healthyJob?.cancel()
        healthyJob = null
        if (!playing || attempt == null) return
        val saved = attempt
        healthyJob = scope.launch(Dispatchers.Main) {
            delay(10_000)
            if (attempt === saved && currentPlayer().isPlaying && key(currentPlayer()) == saved?.key) {
                NeptuneDiagnostics.session.stable++
                AppDiagnostics.record(DevEvent.RECOVERED)
                attempt = null
            }
        }
    }

    fun checkpointPosition(player: Player): Long? =
        attempt?.takeIf { it.key == key(player) && (retryJob != null || repairing) }?.position

    fun onError(error: PlaybackException) {
        val player = currentPlayer()
        val item = player.currentMediaItem
        val cause = error.cause ?: error
        healthyJob?.cancel()
        healthyJob = null
        if (player.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE || player !is ShufflePlayer) {
            reset()
            report(item, cause)
            return
        }
        val failedKey = key(player)
        val type = classify(error)
        if (item == null || failedKey == null || !player.playWhenReady ||
            player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE || type == Retry.NONE
        ) {
            reset()
            report(item, cause)
            return
        }

        val now = SystemClock.elapsedRealtime()
        val saved = attempt?.takeIf { it.key == failedKey } ?: Attempt(failedKey, now, player.currentPosition.coerceAtLeast(0))
        attempt = saved
        if (player.currentPosition > 0) saved.position = player.currentPosition
        val deadline = saved.started + 90_000
        if (saved.count >= type.limit || now >= deadline) {
            reset()
            report(item, cause)
            return
        }
        retryJob?.cancel()
        val server = item.serverIndex
        val source = item.sourceIndex
        val live = player.isCurrentMediaItemLive
        retryJob = scope.launch(Dispatchers.Main) {
            fun eligible(): Boolean {
                if (currentPlayer() !== player || key(player) != saved.key ||
                    !player.playWhenReady || player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE ||
                    player.playbackState != Player.STATE_IDLE || player.playerError == null
                ) return false
                val active = player.currentMediaItem ?: return false
                return active.serverIndex == server && active.sourceIndex == source
            }
            delay(1_500L shl saved.count)
            while (type.waitForNetwork && !hasNetwork() && SystemClock.elapsedRealtime() < deadline) {
                if (!eligible()) {
                    retryJob = null
                    attempt = null
                    return@launch
                }
                delay(1_000)
            }
            if (!eligible()) {
                retryJob = null
                attempt = null
                return@launch
            }
            retryJob = null
            if (SystemClock.elapsedRealtime() >= deadline) {
                attempt = null
                report(item, cause)
                return@launch
            }
            saved.count++
            NeptuneDiagnostics.session.retries++
            AppDiagnostics.record(DevEvent.RETRY)
            repairing = true
            try {
                // Invalidate the resolved stream and let the existing provider resolve it again.
                // Keep the entire queue, repeat/shuffle, and the user's playWhenReady intent.
                val active = player.currentMediaItem ?: return@launch
                player.replaceMediaItem(saved.key.index, MediaItemUtils.withRetry(active))
                if (live) player.seekToDefaultPosition(saved.key.index)
                else player.seekTo(saved.key.index, saved.position)
                player.prepare()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                attempt = null
                report(item, failure)
            } finally {
                repairing = false
            }
        }
    }
}
