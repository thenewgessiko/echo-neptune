package dev.brahmkshatriya.echo.playback.cast

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.MediaItemConverter
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.android.gms.cast.MediaError
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.di.App
import dev.brahmkshatriya.echo.playback.MediaItemUtils.serverIndex
import dev.brahmkshatriya.echo.playback.MediaItemUtils.sourceIndex
import dev.brahmkshatriya.echo.playback.source.StreamableLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns only the optional Cast path. The existing ExoPlayer and its queue
 * stay available until the receiver confirms that it has loaded the media.
 */
@OptIn(UnstableApi::class)
internal class NeptuneCastController(
    private val context: Context,
    private val app: App,
    private val scope: CoroutineScope,
    private val localProvider: () -> Player,
    private val loader: StreamableLoader,
    private val mimeHint: (MediaItem) -> String?,
    private val beforeStart: () -> Unit,
    private val activate: (Player) -> Unit
) {
    private val local get() = localProvider()
    val isBusy: Boolean get() = loading || active
    private val castContext = NeptuneCastUi.contextOrNull(context)
        ?: throw IllegalStateException("Cast unavailable")
    private val handler = Handler(Looper.getMainLooper())
    private var proxy: NeptuneCastProxy? = null
    private var startJob: Job? = null
    private var active = false
    private var loading = false
    private var closed = false
    private var pendingItem: MediaItem? = null
    private var last: Snapshot? = null
    private var client: RemoteMediaClient? = null
    private var generation = 0

    private data class Snapshot(
        val queue: List<MediaItem>,
        val index: Int,
        val position: Long,
        val playing: Boolean,
        val repeat: Int,
        val shuffle: Boolean
    )

    private fun snapshot(player: Player): Snapshot = Snapshot(
        (0 until player.mediaItemCount).map { player.getMediaItemAt(it) },
        player.currentMediaItemIndex, player.currentPosition.coerceAtLeast(0),
        player.playWhenReady, player.repeatMode, player.shuffleModeEnabled
    )

    private fun sameItem(a: MediaItem?, b: MediaItem?): Boolean =
        a != null && b != null && a.mediaId == b.mediaId &&
            a.serverIndex == b.serverIndex && a.sourceIndex == b.sourceIndex

    private val converter = object : MediaItemConverter {
        override fun toMediaQueueItem(mediaItem: MediaItem): MediaQueueItem {
            val url = checkNotNull(proxy).register(mediaItem)
            val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                mediaItem.mediaMetadata.title?.let { putString(MediaMetadata.KEY_TITLE, it.toString()) }
                mediaItem.mediaMetadata.artist?.let { putString(MediaMetadata.KEY_ARTIST, it.toString()) }
                mediaItem.mediaMetadata.albumTitle?.let { putString(MediaMetadata.KEY_ALBUM_TITLE, it.toString()) }
                // Echo's actual_data query embeds the ImageHolder including
                // request metadata. Do not send it (or signed query values)
                // outside the phone. Only ordinary public artwork URLs.
                mediaItem.mediaMetadata.artworkUri?.takeIf {
                    it.isHierarchical && (it.scheme == "https" || it.scheme == "http") &&
                        it.queryParameterNames.all { key -> key == "actual_data" }
                }?.buildUpon()?.clearQuery()?.build()?.let { addImage(WebImage(it)) }
            }
            val info = MediaInfo.Builder(url)
                .setContentUrl(url)
                .setContentType(proxy?.contentType(url)?.takeUnless { it == "audio/mpeg" }
                    ?: mimeHint(mediaItem) ?: "audio/mpeg")
                .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                .setMetadata(metadata)
                .build()
            return MediaQueueItem.Builder(info).build()
        }

        override fun toMediaItem(mediaQueueItem: MediaQueueItem): MediaItem {
            val id = mediaQueueItem.media?.contentId.orEmpty()
            return proxy?.original(id) ?: pendingItem ?: local.currentMediaItem ?: MediaItem.EMPTY
        }
    }

    private val remote = CastPlayer(context, castContext, converter,
        C.DEFAULT_SEEK_BACK_INCREMENT_MS, C.DEFAULT_SEEK_FORWARD_INCREMENT_MS,
        C.DEFAULT_MAX_SEEK_TO_PREVIOUS_POSITION_MS)

    private val remoteErrors = object : RemoteMediaClient.Callback() {
        override fun onMediaError(mediaError: MediaError) {
            if (loading || active) handler.post { if (loading || active) fail() }
        }
    }

    private val timeout = Runnable { if (loading) fail() }
    private val tick = object : Runnable {
        override fun run() {
            if (!active || closed) return
            saveRemote()
            handler.postDelayed(this, 750)
        }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (closed) return
            if (loading && player.playbackState == Player.STATE_READY &&
                player.mediaItemCount > 0 && sameItem(player.currentMediaItem, pendingItem)) {
                handler.post { completeHandover() }
            }
            if (active) saveRemote()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (loading || active) handler.post { if (loading || active) fail() }
        }
    }

    init {
        remote.addListener(listener)
        remote.setSessionAvailabilityListener(object : SessionAvailabilityListener {
            override fun onCastSessionAvailable() = start()
            override fun onCastSessionUnavailable() = restoreLocal()
        })
        if (remote.isCastSessionAvailable) start()
    }

    private fun start() {
        if (closed || active || loading) return
        beforeStart()
        val track = local.currentMediaItem
        if (track == null) {
            Toast.makeText(context, R.string.neptune_cast_select_track, Toast.LENGTH_SHORT).show()
            castContext.sessionManager.endCurrentSession(true)
            return
        }
        val cast = castContext.sessionManager.currentCastSession
        val address = cast?.castDevice?.inetAddress
        if (address == null) {
            fail()
            return
        }
        loading = true
        pendingItem = track
        val loadGeneration = ++generation
        startJob = scope.launch(Dispatchers.Main) {
            var created: NeptuneCastProxy? = null
            try {
                withContext(Dispatchers.IO) {
                    created = NeptuneCastProxy.start(app, loader, address)
                    created?.preflight(track)
                }
                if (closed || !loading || generation != loadGeneration || !remote.isCastSessionAvailable) return@launch
                if (!sameItem(local.currentMediaItem, track)) error("Current item changed during Cast connection")
                proxy = created
                created = null
                val initial = snapshot(local)
                if (initial.queue.isEmpty() || initial.queue.size > 2048) error("Unsupported Cast queue")
                val current = initial.queue.getOrNull(initial.index) ?: error("No current item")
                pendingItem = current
                last = initial
                client = cast?.remoteMediaClient
                client?.registerCallback(remoteErrors)
                // Load paused. Local audio remains untouched until the receiver
                // has buffered the track and exposes a usable remote timeline.
                remote.playWhenReady = false
                remote.setMediaItems(initial.queue, initial.index, initial.position)
                remote.prepare()
                handler.removeCallbacks(timeout)
                handler.postDelayed(timeout, 40_000L)
            } catch (_: Exception) {
                if (!closed && generation == loadGeneration && loading) fail()
            } finally {
                created?.let { runCatching { it.stop() } }
            }
        }
    }

    private fun completeHandover() {
        if (!loading || closed || !remote.isCastSessionAvailable) return
        val confirmed = client?.mediaInfo?.contentId?.let { proxy?.original(it) }
        if (!sameItem(confirmed, pendingItem)) return
        if (!sameItem(local.currentMediaItem, pendingItem)) {
            fail()
            return
        }
        val now = snapshot(local)
        try {
            handler.removeCallbacks(timeout)
            remote.seekTo(remote.currentMediaItemIndex, now.position)
            remote.repeatMode = now.repeat
            last = now
            active = true
            local.pause()
            loading = false
            activate(remote)
            remote.playWhenReady = now.playing
            handler.post(tick)
        } catch (_: Exception) {
            fail()
        }
    }

    private fun saveRemote() {
        if (!active || !remote.isCastSessionAvailable || remote.mediaItemCount == 0) return
        if (client?.mediaInfo?.contentId?.let { proxy?.original(it) } == null) return
        // CastPlayer may emit an empty/stale timeline while the receiver changes
        // items. Retain the last complete Echo queue, never replace it with empty.
        runCatching { snapshot(remote) }.getOrNull()?.let { snap ->
            if (snap.queue.isNotEmpty() && snap.queue.all { it.mediaMetadata.extras?.containsKey("state") == true }) {
                last = snap.copy(shuffle = last?.shuffle ?: snap.shuffle)
            }
        }
    }

    private fun fail() {
        if (closed) return
        Toast.makeText(context, R.string.neptune_cast_failed, Toast.LENGTH_SHORT).show()
        if (active) saveRemote()
        runCatching { if (remote.isCastSessionAvailable) remote.stop() }
        restoreLocal()
        runCatching { castContext.sessionManager.endCurrentSession(true) }
    }

    private fun restoreLocal() {
        generation++
        startJob?.cancel()
        startJob = null
        handler.removeCallbacks(timeout)
        handler.removeCallbacks(tick)
        client?.unregisterCallback(remoteErrors)
        client = null
        val resume = active
        active = false
        loading = false
        val snapshot = last
        last = null
        pendingItem = null
        val oldProxy = proxy
        proxy = null
        if (resume) {
            activate(local)
            if (!closed && snapshot != null && snapshot.queue.isNotEmpty()) {
                runCatching {
                    local.setMediaItems(snapshot.queue,
                        snapshot.index.coerceIn(0, snapshot.queue.lastIndex), snapshot.position)
                    local.repeatMode = snapshot.repeat
                    if (local.shuffleModeEnabled != snapshot.shuffle) local.shuffleModeEnabled = snapshot.shuffle
                    local.prepare()
                    local.playWhenReady = snapshot.playing
                }.onFailure { local.pause() }
            }
        }
        oldProxy?.let { endpoint -> app.scope.launch(Dispatchers.IO) { endpoint.stop() } }
    }

    fun close() {
        if (closed) return
        closed = true
        restoreLocal()
        remote.setSessionAvailabilityListener(null)
        remote.removeListener(listener)
        runCatching { castContext.sessionManager.endCurrentSession(true) }
        runCatching { remote.release() }
    }
}
