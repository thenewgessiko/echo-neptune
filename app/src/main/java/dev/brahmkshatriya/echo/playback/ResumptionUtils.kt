package dev.brahmkshatriya.echo.playback

import android.content.Context
import android.util.AtomicFile
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.di.App
import dev.brahmkshatriya.echo.download.Downloader
import dev.brahmkshatriya.echo.extensions.MediaState
import dev.brahmkshatriya.echo.playback.MediaItemUtils.context
import dev.brahmkshatriya.echo.playback.MediaItemUtils.extensionId
import dev.brahmkshatriya.echo.playback.MediaItemUtils.track
import dev.brahmkshatriya.echo.utils.CacheUtils.cacheDir
import dev.brahmkshatriya.echo.utils.CacheUtils.getFromCache
import dev.brahmkshatriya.echo.utils.CacheUtils.saveToCache
import dev.brahmkshatriya.echo.utils.Serializer.toData
import dev.brahmkshatriya.echo.utils.Serializer.toJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.util.concurrent.atomic.AtomicLong

object ResumptionUtils {

    private const val CLEARED = "cleared"
    private const val FOLDER = "queue"
    private const val TRACKS = "queue_tracks"
    private const val CONTEXTS = "queue_contexts"
    private const val EXTENSIONS = "queue_extensions"
    private const val INDEX = "queue_index"
    private const val POSITION = "position"
    private const val SHUFFLE = "shuffle"
    private const val REPEAT = "repeat"
    private const val MEDIA_ID = "media_id"
    private const val EXTENSION_ID = "extension_id"

    @Serializable
    private data class Entry(val extensionId: String, val track: Track, val context: EchoMediaItem?)

    @Serializable
    private data class Snapshot(val items: List<Entry>, val index: Int, val position: Long)

    private val generation = AtomicLong()
    private val diskLock = Any()
    private fun Context.queueFile() = AtomicFile(File(cacheDir(this, FOLDER), "neptune_queue_v1.json"))
    private fun Context.cursor() = getSharedPreferences("neptune_resume_checkpoint", Context.MODE_PRIVATE)

    private fun Context.readSnapshot(): Snapshot? = synchronized(diskLock) {
        runCatching { queueFile().readFully().decodeToString().toData<Snapshot>().getOrThrow() }.getOrNull()
    }

    private fun Context.queueCleared(): Boolean {
        val prefs = cursor()
        return if (prefs.contains(CLEARED)) prefs.getBoolean(CLEARED, true)
        else getFromCache<Boolean>(CLEARED) != false
    }

    // One small cursor transaction ties position to a specific track and provider.
    // Avoid rewriting the entire queue (or scanning its cache folder) on each tick.
    fun saveCheckpoint(context: Context, player: Player, positionOverride: Long? = null) {
        val item = player.currentMediaItem ?: return
        if (item.mediaMetadata.extras?.containsKey("state") != true) return
        val index = player.currentMediaItemIndex
        if (index !in 0 until player.mediaItemCount) return
        val position = (positionOverride ?: player.currentPosition).coerceAtLeast(0)
        val prefs = context.cursor()
        if (prefs.getString(MEDIA_ID, null) == item.mediaId &&
            prefs.getString(EXTENSION_ID, null) == item.extensionId &&
            prefs.getInt(INDEX, C.INDEX_UNSET) == index &&
            prefs.getLong(POSITION, -1) == position
        ) return
        prefs.edit().putString(MEDIA_ID, item.mediaId)
            .putString(EXTENSION_ID, item.extensionId)
            .putInt(INDEX, index).putLong(POSITION, position).apply()
    }

    fun saveIndex(context: Context, index: Int) {
        context.saveToCache(INDEX, index, FOLDER)
    }

    suspend fun saveQueue(context: Context, player: Player) = withContext(Dispatchers.Main.immediate) {
        val list = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
        // A remote controller may briefly expose placeholder items. Do not lose a valid queue.
        if (list.any { it.mediaMetadata.extras?.containsKey("state") != true }) return@withContext
        val ticket = generation.incrementAndGet()
        context.cursor().edit().putBoolean(CLEARED, list.isEmpty()).apply()
        if (list.isEmpty()) return@withContext
        val currentIndex = player.currentMediaItemIndex
        val position = player.currentPosition.coerceAtLeast(0)
        withContext(Dispatchers.IO) {
            runCatching {
                val snapshot = Snapshot(list.map { Entry(it.extensionId, it.track, it.context) }, currentIndex, position)
                val bytes = snapshot.toJson().encodeToByteArray()
                synchronized(diskLock) {
                    if (ticket != generation.get()) return@synchronized
                    val file = context.queueFile()
                    val stream = file.startWrite()
                    try {
                        stream.write(bytes)
                        file.finishWrite(stream)
                    } catch (failure: Exception) {
                        file.failWrite(stream)
                        throw failure
                    }
                }
            }
        }
        Unit
    }

    fun saveCurrentPos(context: Context, position: Long) {
        context.saveToCache(POSITION, position, FOLDER)
    }

    private fun Context.readLegacyEntries(): List<Entry>? {
        val tracks = getFromCache<List<Track>>(TRACKS, FOLDER)
        val extensionIds = getFromCache<List<String>>(EXTENSIONS, FOLDER)
        val contexts = getFromCache<List<EchoMediaItem?>>(CONTEXTS, FOLDER)
        return tracks?.mapIndexedNotNull { index, track ->
            val extensionId = extensionIds?.getOrNull(index) ?: return@mapIndexedNotNull null
            Entry(extensionId, track, contexts?.getOrNull(index))
        }
    }

    fun Context.recoverTracks(withClear: Boolean = false): List<Pair<MediaState.Unloaded<Track>, EchoMediaItem?>>? {
        if (withClear && queueCleared()) return null
        val entries = readSnapshot()?.items ?: readLegacyEntries() ?: return null
        return entries.map { MediaState.Unloaded(it.extensionId, it.track) to it.context }
    }

    fun Context.recoverIndex() = cursor().getInt(INDEX, C.INDEX_UNSET)
        .takeIf { it != C.INDEX_UNSET } ?: getFromCache<Int>(INDEX, FOLDER)

    fun Context.recoverShuffle() = getFromCache<Boolean>(SHUFFLE, FOLDER)
    fun saveShuffle(context: Context, shuffle: Boolean) {
        context.saveToCache(SHUFFLE, shuffle, FOLDER)
    }

    fun Context.recoverRepeat() = getFromCache<Int>(REPEAT, FOLDER)
    fun saveRepeat(context: Context, repeat: Int) {
        context.saveToCache(REPEAT, repeat, FOLDER)
    }

    fun Context.recoverPlaylist(
        app: App,
        downloads: List<Downloader.Info>,
        withClear: Boolean = false
    ): Triple<List<MediaItem>, Int, Long> {
        if (withClear && queueCleared()) return Triple(emptyList(), C.INDEX_UNSET, -1L)
        val snapshot = readSnapshot()
        val entries = snapshot?.items ?: readLegacyEntries().orEmpty()
        val items = entries.map {
            MediaItemUtils.build(app, downloads, MediaState.Unloaded(it.extensionId, it.track), it.context)
        }
        val prefs = cursor()
        val index = prefs.getInt(INDEX, C.INDEX_UNSET)
        val id = prefs.getString(MEDIA_ID, null)
        val extension = prefs.getString(EXTENSION_ID, null)
        fun matches(item: MediaItem) = item.mediaId == id && item.extensionId == extension
        val matchingIndex = if (items.getOrNull(index)?.let(::matches) == true) index
        else items.indices.filter { matches(items[it]) }.singleOrNull()
        if (matchingIndex != null) {
            return Triple(items, matchingIndex, prefs.getLong(POSITION, -1L))
        }
        val fallbackIndex = snapshot?.index ?: getFromCache<Int>(INDEX, FOLDER) ?: C.INDEX_UNSET
        val fallbackPosition = snapshot?.position ?: getFromCache<Long>(POSITION, FOLDER) ?: -1L
        return Triple(items, fallbackIndex, fallbackPosition)
    }
}
