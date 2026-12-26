package dev.brahmkshatriya.echo.playback

import android.net.Uri
import android.os.SystemClock
import androidx.core.os.bundleOf
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.MusicExtension
import dev.brahmkshatriya.echo.common.clients.AlbumClient
import dev.brahmkshatriya.echo.common.clients.ArtistClient
import dev.brahmkshatriya.echo.common.clients.ExtensionClient
import dev.brahmkshatriya.echo.common.clients.HomeFeedClient
import dev.brahmkshatriya.echo.common.clients.LibraryFeedClient
import dev.brahmkshatriya.echo.common.clients.PlaylistClient
import dev.brahmkshatriya.echo.common.clients.RadioClient
import dev.brahmkshatriya.echo.common.clients.SearchFeedClient
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.ImageHolder
import dev.brahmkshatriya.echo.common.models.Playlist
import dev.brahmkshatriya.echo.common.models.Radio
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Tab
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.di.App
import dev.brahmkshatriya.echo.download.Downloader
import dev.brahmkshatriya.echo.extensions.MediaState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest
import java.util.Locale

/**
 * Native media browser for Android Auto. All catalogue and playback requests use Combine,
 * including its selected metadata provider and its audio resolution/fallback policy.
 * Browse state is service-local, bounded and never used as a listening history.
 */
@UnstableApi
abstract class AndroidAutoCallback(
    open val app: App,
    open val scope: CoroutineScope,
    open val extensionList: StateFlow<List<MusicExtension>>,
    open val downloadFlow: StateFlow<List<Downloader.Info>>
) : MediaLibrarySession.Callback {

    val context get() = app.context

    private data class TrackRef(
        val track: Track,
        val source: EchoMediaItem?,
        val queue: List<Track> = listOf(track),
        val index: Int = 0
    )

    private data class Node(
        val item: MediaItem,
        val children: (suspend () -> List<MediaItem>)? = null,
        val track: TrackRef? = null
    )

    private data class SearchSnapshot(val time: Long, val items: List<MediaItem>)
    private class CombineUnavailable : IllegalStateException()

    private val nodes = LinkedHashMap<String, Node>(128, 0.75f, true)
    private val searches = LinkedHashMap<String, SearchSnapshot>(16, 0.75f, true)
    private val lock = Any()

    private fun remember(node: Node): MediaItem = synchronized(lock) {
        nodes[node.item.mediaId] = node
        while (nodes.size > MAX_NODES) nodes.remove(nodes.keys.first())
        node.item
    }

    private fun node(id: String): Node? = synchronized(lock) { nodes[id] }

    // Hash the full path and semantic identity, not just a provider's raw ID/hashCode.
    private fun childId(parent: String, key: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((parent + "\u0000" + key).toByteArray(Charsets.UTF_8))
        return PREFIX + digest.joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun <T> carFuture(block: suspend () -> T): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        val job = scope.launch(Dispatchers.IO) {
            try {
                future.set(block())
            } catch (cancelled: CancellationException) {
                future.cancel(false)
                throw cancelled
            } catch (error: Exception) {
                future.setException(error)
            }
        }
        future.addListener({ if (future.isCancelled) job.cancel() }, MoreExecutors.directExecutor())
        job.invokeOnCompletion { if (!future.isDone) future.cancel(false) }
        return future
    }

    // Keep the entire concrete result as R. Media3's Java generic error factory
    // must be called at concrete callback types, not against an unconstrained T.
    private fun <R : Any> libraryFuture(
        errorResult: (SessionError) -> R,
        block: suspend () -> R
    ): ListenableFuture<R> =
        carFuture<R> {
            try {
                withTimeout<R>(REQUEST_TIMEOUT_MS) { block() }
            } catch (_: CombineUnavailable) {
                errorResult(SessionError(
                    SessionError.ERROR_IO, context.getString(R.string.auto_combine_unavailable)
                ))
            } catch (_: TimeoutCancellationException) {
                errorResult(SessionError(SessionError.ERROR_IO, "Android Auto request timed out"))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("NeptuneAuto", "Media browser request failed", error)
                errorResult(SessionError(SessionError.ERROR_IO, "Android Auto request failed"))
            }
        }

    private suspend fun combine(): ExtensionClient {
        val extension = extensionList.value.firstOrNull { it.id == COMBINE_ID && it.isEnabled }
            ?: withTimeoutOrNull(STARTUP_TIMEOUT_MS) {
                extensionList.first { list -> list.any { it.id == COMBINE_ID && it.isEnabled } }
                    .first { it.id == COMBINE_ID && it.isEnabled }
            } ?: throw CombineUnavailable()
        return extension.instance.value().getOrThrow()
    }

    private fun metadata(
        title: String, subtitle: String?, art: Uri?, type: Int,
        browsable: Boolean, group: String? = null, grid: Boolean = false
    ): MediaMetadata = MediaMetadata.Builder()
        .setTitle(title)
        .setSubtitle(subtitle)
        .setArtworkUri(art)
        .setMediaType(type)
        .setIsBrowsable(browsable)
        .setIsPlayable(!browsable)
        .setExtras(bundleOf(
            MediaConstants.EXTRAS_KEY_CONTENT_STYLE_SINGLE_ITEM to
                if (grid) MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
                else MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        ).apply {
            if (!group.isNullOrBlank()) putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group)
        })
        .build()

    private fun folder(
        id: String, title: String, subtitle: String? = null,
        art: ImageHolder? = null, type: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
        group: String? = null, grid: Boolean = false,
        artworkUri: Uri? = AutoArtworkProvider.uri(context, art),
        children: suspend () -> List<MediaItem>
    ): MediaItem = remember(Node(MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(metadata(title, subtitle, artworkUri, type, true, group, grid))
        .build(), children = children))

    private fun root(): MediaItem = MediaItem.Builder().setMediaId(ROOT)
        .setMediaMetadata(metadata(context.getString(R.string.app_name), null, null,
            MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, true))
        .build()

    private fun retryRoot(
        parent: String, title: String, loader: suspend () -> List<MediaItem>
    ): List<MediaItem> {
        val id = childId(parent, "retry")
        return listOf(folder(id, title, context.getString(R.string.auto_retry)) {
            loadRoot(id, loader)
        })
    }

    private suspend fun loadRoot(
        parent: String, loader: suspend () -> List<MediaItem>
    ): List<MediaItem> {
        return try {
            val items = withTimeoutOrNull(ROOT_TIMEOUT_MS) { loader() }
            when {
                items == null -> retryRoot(parent, context.getString(R.string.auto_feed_timeout), loader)
                items.isEmpty() -> retryRoot(parent, context.getString(R.string.auto_feed_empty), loader)
                else -> items
            }
        } catch (_: CombineUnavailable) {
            retryRoot(parent, context.getString(R.string.auto_combine_missing), loader)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // No provider credentials, URLs, or raw exception messages in the car UI.
            val kind = error.javaClass.simpleName.ifBlank { "Error" }
            android.util.Log.w("NeptuneAuto", "Root catalogue request failed: $kind")
            retryRoot(parent, context.getString(R.string.auto_feed_error, kind), loader)
        }
    }

    private fun rootChildren(): List<MediaItem> = listOf(
        folder(HOME, context.getString(R.string.home),
            art = ImageHolder.ResourceIdImageHolder(R.drawable.neptune_auto_home, false)) {
            loadRoot(HOME) {
                feedItems(HOME, (combine() as HomeFeedClient).loadHomeFeed(), home = true)
            }
        },
        folder(BROWSE, context.getString(R.string.auto_browse),
            art = ImageHolder.ResourceIdImageHolder(R.drawable.neptune_auto_browse, false)) {
            loadRoot(BROWSE) {
                feedItems(BROWSE, (combine() as SearchFeedClient).loadSearchFeed(""))
            }
        },
        folder(LIBRARY, context.getString(R.string.library),
            art = ImageHolder.ResourceIdImageHolder(R.drawable.neptune_auto_library, false)) {
            loadRoot(LIBRARY) {
                feedItems(LIBRARY, (combine() as LibraryFeedClient).loadLibraryFeed(), tabFolders = true)
            }
        }
    )

    override fun onGetLibraryRoot(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?
    ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(
        LibraryResult.ofItem(root(), LibraryParams.Builder().setExtras(bundleOf(
            "android.media.browse.SEARCH_SUPPORTED" to true,
            "android.media.browse.CONTENT_STYLE_SUPPORTED" to true,
            MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE to MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
            MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE to MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        )).build())
    )

    override fun onGetItem(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String
    ): ListenableFuture<LibraryResult<MediaItem>> = libraryFuture<LibraryResult<MediaItem>>(
        errorResult = { LibraryResult.ofError<MediaItem>(it) }
    ) {
        val item = if (mediaId == ROOT) root() else node(mediaId)?.item
            ?: rootChildren().firstOrNull { it.mediaId == mediaId }
        if (item == null) LibraryResult.ofError<MediaItem>(SessionError.ERROR_BAD_VALUE)
        else LibraryResult.ofItem(item, null)
    }

    override fun onGetChildren(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo,
        parentId: String, page: Int, pageSize: Int, params: LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = libraryFuture<LibraryResult<ImmutableList<MediaItem>>>(
        errorResult = { LibraryResult.ofError<ImmutableList<MediaItem>>(it) }
    ) {
        val items = if (parentId == ROOT) rootChildren() else {
            // Fixed roots can be requested directly after reconnecting.
            val current = node(parentId) ?: run {
                rootChildren()
                node(parentId)
            }
            val loader = current?.children
                ?: return@libraryFuture LibraryResult.ofError<ImmutableList<MediaItem>>(SessionError.ERROR_BAD_VALUE)
            loader()
        }
        LibraryResult.ofItemList(slice(items, page, pageSize), params)
    }

    private fun slice(items: List<MediaItem>, page: Int, pageSize: Int): List<MediaItem> {
        if (page < 0 || pageSize <= 0) return emptyList()
        val offset = (page.toLong() * pageSize).coerceAtMost(items.size.toLong()).toInt()
        return items.drop(offset).take(pageSize)
    }

    private fun isRecent(value: String): Boolean {
        val normalized = value.lowercase(Locale.ROOT).replace(Regex("[_/-]+"), " ").trim()
        return normalized == "recenti" || normalized == "recents" ||
            normalized == "recently played" || normalized == "ascoltati di recente" ||
            normalized == "ascoltato di recente" || normalized == "recently listened" ||
            normalized == "riprodotti di recente" || normalized == "last played" ||
            normalized == "recentlyplayed" || normalized == "recent played"
    }

    private fun isDefaultTab(tab: Tab): Boolean =
        tab.id.isBlank() || tab.id.equals("all", true) ||
            tab.title.trim().lowercase(Locale.ROOT) in setOf("all", "tutto", "tutti", "alle", "tout", "todo")

    private suspend fun <R> withDefaultTab(
        tabs: List<Tab>, load: suspend (Tab?) -> List<R>
    ): List<R> {
        val first = tabs.firstOrNull()
        val default = try {
            // FeedData on the phone uses null for its initially unfiltered feed.
            load(null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (first == null) throw error
            return load(first)
        }
        // Some providers implement only explicit tabs. Avoid repeating a known
        // equivalent empty-ID/default filter, but allow a real alternative.
        return if (default.isEmpty() && first != null && !isDefaultTab(first))
            load(first)
        else default
    }

    private suspend fun feedItems(
        parent: String, feed: Feed<Shelf>, home: Boolean = false, tabFolders: Boolean = false
    ): List<MediaItem> {
        val tabs = feed.notSortTabs.filterNot {
            isRecent(it.title) || isRecent(it.id) ||
                // Spotify's You library tab includes listening history.
                (tabFolders && it.id.equals("You", true))
        }
        fun tabItem(tab: Tab): MediaItem {
            val id = childId(parent, "tab:${tab.id}")
            return folder(id, tab.title) {
                shelfPage(id, feed.getPagedData(tab).pagedData, null, 0, home)
            }
        }
        val specificTabs = tabs.filterNot(::isDefaultTab)
        if (tabFolders && specificTabs.isNotEmpty())
            return specificTabs.take(MAX_PAGE_ITEMS).map(::tabItem)
        if (tabs.isEmpty() && feed.notSortTabs.isNotEmpty()) return emptyList()
        val content = withDefaultTab(tabs) { tab ->
            val data = feed.getPagedData(tab).pagedData
            if (tabFolders) libraryPage(parent, data, null, 0)
            else shelfPage(parent, data, null, 0, home)
        }
        if (tabFolders) return content
        // Show the actual unfiltered feed before the optional explicit filters.
        return content + specificTabs.take(4).map(::tabItem)
    }

    private suspend fun <T : Any> nextNonEmpty(data: PagedData<T>, continuation: String?): Pair<List<T>, String?> {
        var token = continuation
        repeat(3) {
            val page = data.loadPage(token)
            val next = page.continuation?.takeIf { it != token }
            if (page.data.isNotEmpty() || next == null) return page.data.toList() to next
            token = next
        }
        return emptyList<T>() to token
    }

    // Android Auto does not reliably request API pagination. Offer explicit continuation folders.
    private suspend fun shelfPage(
        parent: String, data: PagedData<Shelf>, token: String?, offset: Int, home: Boolean
    ): List<MediaItem> {
        val (all, next) = nextNonEmpty(data, token)
        val shelves = if (home) all.filterNot {
            it !is Shelf.Item && (isRecent(it.title) || isRecent(it.id))
        } else all
        val visible = shelves.drop(offset).take(SHELVES_PER_PAGE)
        val items = visible.flatMapIndexed { index, shelf ->
            renderShelf(childId(parent, "shelf:${offset + index}:${shelf.id}"), shelf, home)
        }
        val hasOverflow = offset + visible.size < shelves.size
        val more = if (hasOverflow || next != null) {
            val id = childId(parent, "more:${if (hasOverflow) token else next}:${offset + visible.size}")
            listOf(folder(id, context.getString(R.string.more)) {
                if (hasOverflow) shelfPage(id, data, token, offset + visible.size, home)
                else shelfPage(id, data, next, 0, home)
            })
        } else emptyList()
        return items + more
    }

    // A provider with a unified (rather than tabbed) library may expose normal shelves.
    // Present those as native list folders, preserving their own feeds and pagination.
    private suspend fun libraryPage(
        parent: String, data: PagedData<Shelf>, token: String?, offset: Int
    ): List<MediaItem> {
        val (all, next) = nextNonEmpty(data, token)
        val shelves = all.filterNot { it !is Shelf.Item && (isRecent(it.title) || isRecent(it.id)) }
        val visible = shelves.drop(offset).take(MAX_PAGE_ITEMS - 1)
        val items = visible.flatMapIndexed { i, shelf ->
            val id = childId(parent, "library:${offset + i}:${shelf.id}")
            when (shelf) {
                is Shelf.Lists<*> -> if (shelf.title.isBlank()) shelfList(id, shelf, 0, PREVIEW_ITEMS, false)
                    else listOf(folder(id, shelf.title, shelf.subtitle) {
                        shelfList(id, shelf, 0, MAX_PAGE_ITEMS - 1, false)
                    })
                is Shelf.Category -> listOfNotNull(category(id, shelf, null, false))
                is Shelf.Item -> listOf(media(id, shelf.media))
            }
        }
        val visibleItems = items.take(MAX_PAGE_ITEMS - 1)
        // Each candidate shelf is normally one folder. For unnamed shelves use the
        // normal shelf pager rather than silently dropping items.
        if (items.size > visibleItems.size) return shelfPage(parent, data, token, offset, false)
        val nextOffset = offset + visible.size
        return visibleItems + if (nextOffset < shelves.size || next != null) {
            val id = childId(parent, "library-more:$nextOffset:$next")
            listOf(folder(id, context.getString(R.string.more)) {
                if (nextOffset < shelves.size) libraryPage(id, data, token, nextOffset)
                else libraryPage(id, data, next, 0)
            })
        } else emptyList()
    }

    private fun renderShelf(parent: String, shelf: Shelf, home: Boolean): List<MediaItem> = when (shelf) {
        is Shelf.Item -> listOf(media(parent, shelf.media, gridTrack = home))
        is Shelf.Category -> listOfNotNull(category(parent, shelf, null, home))
        is Shelf.Lists<*> -> shelfList(parent, shelf, 0, PREVIEW_ITEMS, home)
    }

    private fun category(parent: String, category: Shelf.Category, group: String?, home: Boolean): MediaItem? {
        val feed = category.feed ?: return null
        if (home && (isRecent(category.title) || isRecent(category.id))) return null
        return folder(parent, category.title, category.subtitle, group = group, grid = true,
            artworkUri = AutoArtworkProvider.categoryUri(context, category)) {
            feedItems(parent, feed, home = home)
        }
    }

    private fun shelfList(
        parent: String, shelf: Shelf.Lists<*>, offset: Int, limit: Int, home: Boolean
    ): List<MediaItem> {
        val group = shelf.title.takeIf { it.isNotBlank() }
        val items = when (shelf) {
            is Shelf.Lists.Categories -> shelf.list.drop(offset).take(limit).mapIndexedNotNull { i, it ->
                category(childId(parent, "category:${offset + i}:${it.id}"), it, group, home)
            }
            is Shelf.Lists.Items -> {
                val section = shelf.list.drop(offset).take(MAX_PAGE_ITEMS - 1)
                val queue = section.filterIsInstance<Track>()
                var trackIndex = 0
                section.take(limit).mapIndexed { i, item ->
                    val id = childId(parent, "item:${offset + i}:${item.id}")
                    if (item is Track) trackItem(id, TrackRef(item, null, queue, trackIndex++), group, grid = home)
                    else media(id, item, group)
                }
            }
            is Shelf.Lists.Tracks -> {
                val end = (offset + MAX_PAGE_ITEMS).coerceAtMost(shelf.list.size)
                val queue = shelf.list.subList(offset.coerceAtMost(end), end).toList()
                queue.take(limit).mapIndexed { i, track ->
                    trackItem(childId(parent, "track:${offset + i}:${track.id}"),
                        TrackRef(track, null, queue, i), group)
                }
            }
        }
        val next = offset + limit
        val moreFeed = shelf.more
        val more = if (next < shelf.list.size || moreFeed != null) {
            val id = childId(parent, "more:$next")
            listOf(folder(id, context.getString(R.string.more),
                group = group) {
                if (next < shelf.list.size) shelfList(id, shelf, next, MAX_PAGE_ITEMS - 1, home)
                else if (moreFeed != null) feedItems(id, moreFeed, home = home)
                else emptyList()
            })
        } else emptyList()
        return items + more
    }

    private fun media(
        id: String, item: EchoMediaItem, group: String? = null, gridTrack: Boolean = false
    ): MediaItem = when (item) {
        is Track -> trackItem(id, TrackRef(item, null), group, gridTrack)
        else -> {
            val type = when (item) {
                is Album -> MediaMetadata.MEDIA_TYPE_ALBUM
                is Artist -> MediaMetadata.MEDIA_TYPE_ARTIST
                is Playlist -> MediaMetadata.MEDIA_TYPE_PLAYLIST
                else -> MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
            }
            folder(id, item.title, item.subtitleWithE, item.cover, type, group, grid = true) {
                val client = combine()
                when (item) {
                    is Album -> with(client as AlbumClient) {
                        val loaded = loadAlbum(item)
                        tracks(id, loaded, loadTracks(loaded))
                    }
                    is Playlist -> with(client as PlaylistClient) {
                        val loaded = loadPlaylist(item)
                        tracks(id, loaded, loadTracks(loaded))
                    }
                    is Radio -> with(client as RadioClient) { tracks(id, item, loadTracks(item)) }
                    is Artist -> with(client as ArtistClient) { feedItems(id, loadFeed(loadArtist(item))) }
                    else -> emptyList()
                }
            }
        }
    }

    private fun trackItem(id: String, ref: TrackRef, group: String? = null, grid: Boolean = false): MediaItem {
        val track = ref.track
        val meta = metadata(track.title, track.subtitleWithE, AutoArtworkProvider.uri(context, track.cover),
            MediaMetadata.MEDIA_TYPE_MUSIC, false, group, grid)
            .buildUpon().setArtist(track.subtitleWithE).setAlbumTitle(track.album?.title).build()
        return remember(Node(MediaItem.Builder().setMediaId(id).setMediaMetadata(meta).build(), track = ref))
    }

    private suspend fun tracks(parent: String, source: EchoMediaItem, feed: Feed<Track>?): List<MediaItem> {
        feed ?: return emptyList()
        return withDefaultTab(feed.notSortTabs) { tab ->
            trackPage(parent, source, feed.getPagedData(tab).pagedData, null, 0)
        }
    }

    private suspend fun trackPage(
        parent: String, source: EchoMediaItem, data: PagedData<Track>, token: String?, offset: Int
    ): List<MediaItem> {
        val (all, next) = nextNonEmpty(data, token)
        val queue = all.drop(offset).take(MAX_PAGE_ITEMS - 1)
        val items = queue.mapIndexed { i, track ->
            trackItem(childId(parent, "track:${offset + i}:${track.id}"), TrackRef(track, source, queue, i))
        }
        val nextOffset = offset + queue.size
        val more = if (nextOffset < all.size || next != null) {
            val id = childId(parent, "more:$nextOffset:$next")
            listOf(folder(id, context.getString(R.string.more)) {
                if (nextOffset < all.size) trackPage(id, source, data, token, nextOffset)
                else trackPage(id, source, data, next, 0)
            })
        } else emptyList()
        return items + more
    }

    private suspend fun search(query: String): List<MediaItem> {
        if (query.isBlank()) return emptyList()
        val cached = synchronized(lock) {
            searches[query]?.takeIf { SystemClock.elapsedRealtime() - it.time < SEARCH_TTL_MS }
        }
        if (cached != null && cached.items.all { node(it.mediaId) != null }) return cached.items
        val feed = (combine() as SearchFeedClient).loadSearchFeed(query)
        val parent = childId(ROOT, "search:$query")
        val results = feedItems(parent, feed)
        synchronized(lock) {
            searches[query] = SearchSnapshot(SystemClock.elapsedRealtime(), results)
            while (searches.size > 12) searches.remove(searches.keys.first())
        }
        return results
    }

    override fun onSearch(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?
    ): ListenableFuture<LibraryResult<Void>> = libraryFuture<LibraryResult<Void>>(
        errorResult = { LibraryResult.ofError<Void>(it) }
    ) {
        val items = search(query)
        withContext(Dispatchers.Main.immediate) {
            session.notifySearchResultChanged(browser, query, items.size, params)
        }
        LibraryResult.ofVoid(params)
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String,
        page: Int, pageSize: Int, params: LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = libraryFuture<LibraryResult<ImmutableList<MediaItem>>>(
        errorResult = { LibraryResult.ofError<ImmutableList<MediaItem>>(it) }
    ) {
        LibraryResult.ofItemList(slice(search(query), page, pageSize), params)
    }

    private fun playable(track: Track, source: EchoMediaItem?) = MediaItemUtils.build(
        app, downloadFlow.value, MediaState.Unloaded(COMBINE_ID, track), source, forAndroidAuto = true
    )

    private fun isCarRequest(item: MediaItem) = item.mediaId.startsWith(PREFIX) ||
        (item.localConfiguration == null && !item.requestMetadata.searchQuery.isNullOrBlank())

    private suspend fun resolve(item: MediaItem): TrackRef {
        node(item.mediaId)?.track?.let { return it }
        val query = item.requestMetadata.searchQuery?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Unknown Android Auto media item")
        // Prefer playable search results; for a collection/artist query look one level deeper.
        val found = search(query)
        val playable = found.mapNotNull { node(it.mediaId)?.track }
        playable.firstOrNull {
            it.track.title.equals(query, ignoreCase = true)
        }?.let { return it }
        val exactFolder = found.firstOrNull {
            it.mediaMetadata.isBrowsable == true &&
                it.mediaMetadata.title?.toString()?.equals(query, ignoreCase = true) == true
        }
        if (exactFolder != null) {
            val children = node(exactFolder.mediaId)?.children?.invoke().orEmpty()
            children.firstNotNullOfOrNull { node(it.mediaId)?.track }?.let { return it }
        }
        playable.firstOrNull()?.let { return it }
        for (candidate in found.filter { it.mediaMetadata.isBrowsable == true }.take(3)) {
            val entry = node(candidate.mediaId) ?: continue
            val children = entry.children?.invoke().orEmpty()
            children.firstNotNullOfOrNull { node(it.mediaId)?.track }?.let { return it }
        }
        throw IllegalArgumentException("No playable result")
    }

    override fun onAddMediaItems(
        mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>
    ): ListenableFuture<MutableList<MediaItem>> {
        if (mediaItems.none(::isCarRequest)) return super.onAddMediaItems(mediaSession, controller, mediaItems)
        return carFuture {
            withTimeout(REQUEST_TIMEOUT_MS) {
                mediaItems.map { item ->
                    if (isCarRequest(item)) resolve(item).let { playable(it.track, it.source) }
                    else item.also { require(it.localConfiguration != null) }
                }.toMutableList()
            }
        }
    }

    override fun onSetMediaItems(
        mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
        startIndex: Int, startPositionMs: Long
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        if (mediaItems.size != 1 || !isCarRequest(mediaItems[0]))
            return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
        return carFuture {
            withTimeout(REQUEST_TIMEOUT_MS) {
                val ref = resolve(mediaItems[0])
                MediaSession.MediaItemsWithStartPosition(
                    ref.queue.map { playable(it, ref.source) }, ref.index, startPositionMs
                )
            }
        }
    }

    companion object {
        private const val COMBINE_ID = "echo_combine"
        private const val PREFIX = "neptune-auto/"
        private const val ROOT = PREFIX + "root"
        private const val HOME = PREFIX + "home"
        private const val BROWSE = PREFIX + "browse"
        private const val LIBRARY = PREFIX + "library"
        private const val MAX_NODES = 2048
        private const val MAX_PAGE_ITEMS = 48
        private const val SHELVES_PER_PAGE = 6
        private const val PREVIEW_ITEMS = 6
        private const val STARTUP_TIMEOUT_MS = 6_000L
        private const val ROOT_TIMEOUT_MS = 18_000L
        private const val REQUEST_TIMEOUT_MS = 25_000L
        private const val SEARCH_TTL_MS = 45_000L
    }
}
