package dev.brahmkshatriya.echo.ui.common

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.core.net.toFile
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.commit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_COLLAPSED
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_HIDDEN
import dev.brahmkshatriya.echo.MainActivity
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.MusicExtension
import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.ImageHolder.Companion.toImageHolder
import dev.brahmkshatriya.echo.common.models.Playlist
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extensions.ExtensionUtils
import dev.brahmkshatriya.echo.extensions.cache.Cached.loadItem
import dev.brahmkshatriya.echo.ui.common.SnackBarHandler.Companion.createSnack
import dev.brahmkshatriya.echo.ui.download.DownloadFragment
import dev.brahmkshatriya.echo.ui.extensions.ExtensionsViewModel
import dev.brahmkshatriya.echo.ui.extensions.WebViewUtils.onWebViewIntent
import dev.brahmkshatriya.echo.ui.media.MediaFragment
import dev.brahmkshatriya.echo.ui.player.PlayerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection
import org.koin.androidx.viewmodel.ext.android.viewModel
import dev.brahmkshatriya.echo.utils.ui.NeptunePageMotion

object FragmentUtils {
    inline fun <reified T : Fragment> Fragment.openFragment(
        view: View? = null, bundle: Bundle? = null,
        activation: FloatArray? = null,
    ) {
        val viewModel by activityViewModels<UiViewModel>()
        openFragment<T>(id, parentFragmentManager, viewModel, view, bundle, activation)
    }

    inline fun <reified T : Fragment> openFragment(
        cont: Int,
        manager: FragmentManager,
        viewModel: UiViewModel,
        view: View? = null,
        bundle: Bundle? = null,
        activation: FloatArray? = null,
    ) {
        if (manager.isStateSaved) return
        val fragment = createFragment<T>(bundle)
        val old = manager.findFragmentById(cont)
        // Capture the source before collapsing the player or changing layout.
        NeptunePageMotion.prepare(old, fragment, view, activation)
        viewModel.collapsePlayer()
        manager.commit {
            setReorderingAllowed(true)
            addToBackStack(null)
            if (old != null) hide(old)
            add(cont, fragment)
            setPrimaryNavigationFragment(fragment)
        }
    }

    inline fun <reified T : Fragment> createFragment(
        bundle: Bundle? = null
    ): T = T::class.java.getDeclaredConstructor().newInstance().apply { arguments = bundle }

    inline fun <reified T : Fragment> FragmentActivity.openFragment(
        view: View? = null, bundle: Bundle? = null, cont: Int = R.id.navHostFragment,
        activation: FloatArray? = null,
    ) {
        val oldFragment = supportFragmentManager.findFragmentById(cont)
        if (oldFragment == null) {
            val viewModel by viewModel<UiViewModel>()
            openFragment<T>(cont, supportFragmentManager, viewModel, view, bundle, activation)
        } else oldFragment.openFragment<T>(view, bundle, activation)
    }

    inline fun <reified F : Fragment> Fragment.addIfNull(
        id: Int, tag: String, args: Bundle? = null
    ) {
        childFragmentManager.run {
            if (findFragmentByTag(tag) == null) commit {
                val fragment = createFragment<F>(args)
                add(id, fragment, tag)
            }
        }
    }

    // An extension file URI stays in the activity intent. Track the files already
    // handed to the installer so a recreated activity does not import them twice.
    private val handledExtensionFiles = mutableSetOf<String>()

    fun MainActivity.setupIntents(
        uiViewModel: UiViewModel,
    ) {
        var musicLinkJob: Job? = null
        fun handleIntent(incoming: Intent?) {
            if (incoming != null && isMusicLinkIntent(incoming)) {
                intent = null
                musicLinkJob?.cancel()
                musicLinkJob = lifecycleScope.launch { openMusicLink(incoming) }
            } else {
                onIntent(uiViewModel, incoming)
            }
        }
        addOnNewIntentListener { handleIntent(it) }
        handleIntent(intent)
    }

    private fun FragmentActivity.onIntent(uiViewModel: UiViewModel, intent: Intent?) {
        this.intent = null
        intent ?: return
        val fromNotif = intent.hasExtra("fromNotification")
        if (fromNotif) uiViewModel.run {
            if (playerSheetState.value == STATE_HIDDEN) return@run
            changePlayerState(STATE_EXPANDED)
            changeMoreState(STATE_COLLAPSED)
            return
        }
        val fromDownload = intent.hasExtra("fromDownload")
        if (fromDownload) {
            uiViewModel.selectedSettingsTab.value = 0
            openFragment<DownloadFragment>()
            return
        }
        val webViewRequest = intent.hasExtra("webViewRequest")
        if (webViewRequest) {
            onWebViewIntent(intent)
            return
        }
        val uri = intent.data
        when (uri?.scheme) {
            "echo" -> runCatching { openItemFragmentFromUri(uri) }
            "file" -> {
                // The launched activity keeps the file URI in its intent. After the
                // staged import is installed or dismissed the file is gone, so a
                // recreated activity must not report it as a missing extension.
                val file = uri.toFile()
                if (file.isFile && handledExtensionFiles.add(file.canonicalPath)) {
                    val viewModel by viewModel<ExtensionsViewModel>()
                    viewModel.installWithPrompt(listOf(file))
                }
            }
        }
    }

    // Only public content and share hosts. Never intercept login, account, partner or test domains.
    internal enum class LinkProvider(
        val extensionId: String,
        val label: String,
        val primaryHost: String,
        val titleRes: Int,
        val preferenceKey: String,
        val directHosts: Set<String>,
        val shortHosts: Set<String>,
    ) {
        SPOTIFY(
            extensionId = "spotify",
            label = "Spotify",
            primaryHost = "open.spotify.com",
            titleRes = R.string.neptune_spotify_links,
            preferenceKey = "neptune_spotify_links",
            directHosts = setOf("open.spotify.com", "spotify.com", "www.spotify.com"),
            shortHosts = setOf("spotify.link", "spotify.app.link", "spotify-alternate.app.link"),
        ),
        DEEZER(
            extensionId = "deezer",
            label = "Deezer",
            primaryHost = "www.deezer.com",
            titleRes = R.string.neptune_deezer_links,
            preferenceKey = "neptune_deezer_links",
            directHosts = setOf("www.deezer.com", "deezer.com"),
            shortHosts = setOf(
                "link.deezer.com", "link-clicks.dzcdn.net", "deezer.page.link", "dzr.page.link",
            ),
        ),
        YOUTUBE_MUSIC(
            extensionId = "Youtube_music",
            label = "YouTube Music",
            primaryHost = "music.youtube.com",
            titleRes = R.string.neptune_ytmusic_links,
            preferenceKey = "neptune_ytmusic_links",
            directHosts = setOf("music.youtube.com"),
            shortHosts = emptySet(),
        ),
        SOUNDCLOUD(
            extensionId = "soundcloud",
            label = "SoundCloud",
            primaryHost = "soundcloud.com",
            titleRes = R.string.neptune_soundcloud_links,
            preferenceKey = "neptune_soundcloud_links",
            directHosts = setOf("soundcloud.com", "m.soundcloud.com"),
            shortHosts = setOf("on.soundcloud.com"),
        );

        val hosts: Set<String> get() = directHosts + shortHosts
    }

    private data class LinkedMedia(val provider: LinkProvider, val item: EchoMediaItem)

    private val linkHosts: Set<String> = LinkProvider.entries.flatMap { it.hosts }.toSet()
    private val linkUrl = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val spotifyPath = Regex("""^/(?:intl-[A-Za-z]{2}(?:-[A-Za-z]{2})?/)?(?:embed/)?(track|album|playlist|artist)/([A-Za-z0-9]{22})/?$""")
    private val spotifyNativeId = Regex("""^spotify:(track|album|playlist|artist):([A-Za-z0-9]{22})$""")
    private val deezerPath = Regex("""^/(?:[A-Za-z]{2}(?:-[A-Za-z]{2})?/)?(track|album|playlist|artist)/(\d+)/?$""")
    private val youtubeVideoId = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val youtubeId = Regex("""^[A-Za-z0-9_-]{2,128}$""")
    private val soundCloudPathSegment = Regex("""^[A-Za-z0-9_.-]+$""")
    private val soundCloudScript = Regex("""https://a-v2\.sndcdn\.com/assets/[^"\s]+\.js""")
    private val soundCloudClientIdPattern = Regex("""client_id\s*:\s*"([A-Za-z0-9]{20,})"""")
    private val soundCloudReserved = setOf(
        "discover", "stream", "you", "search", "upload", "notifications", "messages", "settings",
        "feed", "charts", "connect", "mobile", "signup", "signin", "terms-of-use", "pages", "imprint",
        "jobs", "artists", "tags", "popular", "people", "who_to_follow", "stations", "various",
        "tracks", "albums", "playlists", "sets",
    )
    private val soundCloudSubPages = setOf(
        "likes", "tracks", "sets", "followers", "following", "popular-tracks", "reposts",
        "albums", "spotlight", "comments", "history", "stats",
    )
    @Volatile private var soundCloudClientIdCache: String? = null
    private const val linkUserAgent =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36"

    private fun linkHost(uri: URI): String? {
        if (!uri.scheme.equals("https", true) && !uri.scheme.equals("http", true)) return null
        // Exact authority check also rejects credentials, IP addresses and explicit ports.
        val authority = uri.rawAuthority ?: return null
        return linkHosts.firstOrNull { it.equals(authority, true) }
    }

    private fun linkProvider(uri: URI): LinkProvider? {
        val host = linkHost(uri) ?: return null
        return LinkProvider.entries.firstOrNull { host in it.hosts }
    }

    private fun isMusicLinkIntent(intent: Intent): Boolean {
        if (intent.action == Intent.ACTION_SEND) return true
        if (intent.action != Intent.ACTION_VIEW) return false
        val data = intent.data ?: return false
        if (!data.scheme.equals("https", true) && !data.scheme.equals("http", true)) return false
        val host = data.host?.lowercase() ?: return false
        return host in linkHosts
    }

    private fun linkCandidates(intent: Intent): List<URI> {
        val values = if (intent.action == Intent.ACTION_VIEW)
            listOfNotNull(intent.data?.toString())
        else {
            val shared = runCatching { intent.getCharSequenceExtra(Intent.EXTRA_TEXT) }
                .getOrNull()?.toString()?.take(16_384).orEmpty()
            linkUrl.findAll(shared).map {
                it.value.trimEnd('.', ',', ')', ']', '}', '!', '?')
            }.take(12).toList()
        }
        return values.mapNotNull { value ->
            runCatching { URI(value.trim()) }.getOrNull()?.takeIf { linkHost(it) != null }
        }.distinct()
    }

    private fun linkMedia(id: String, kind: String): EchoMediaItem? = when (kind) {
        "track" -> Track(id, "")
        "album" -> Album(id, "")
        "playlist" -> Playlist(id, "", false)
        "artist" -> Artist(id, "")
        else -> null
    }

    private fun linked(provider: LinkProvider, kind: String, id: String): LinkedMedia? =
        linkMedia(id, kind)?.let { LinkedMedia(provider, it) }

    private fun spotifyDirect(uri: URI): LinkedMedia? {
        val host = linkHost(uri) ?: return null
        if (host !in LinkProvider.SPOTIFY.directHosts) return null
        val (kind, id) = spotifyPath.matchEntire(uri.rawPath ?: return null)?.destructured
            ?: return null
        return linked(LinkProvider.SPOTIFY, kind, "spotify:$kind:$id")
    }

    private fun spotifyNative(location: String): LinkedMedia? {
        val (kind, id) = spotifyNativeId.matchEntire(location)?.destructured ?: return null
        return linked(LinkProvider.SPOTIFY, kind, "spotify:$kind:$id")
    }

    private fun deezerDirect(uri: URI): LinkedMedia? {
        val host = linkHost(uri) ?: return null
        if (host !in LinkProvider.DEEZER.directHosts) return null
        val (kind, id) = deezerPath.matchEntire(uri.rawPath ?: return null)?.destructured
            ?: return null
        return linked(LinkProvider.DEEZER, kind, id)
    }

    private fun URI.queryValue(name: String): String? {
        val query = rawQuery ?: return null
        for (part in query.split('&')) {
            if (part.substringBefore('=') != name) continue
            val value = part.substringAfter('=', "")
            if (value.isEmpty()) return null
            return runCatching { URLDecoder.decode(value, "UTF-8") }.getOrNull()
        }
        return null
    }

    private fun youtubeMusicDirect(uri: URI): LinkedMedia? {
        if (linkHost(uri) != LinkProvider.YOUTUBE_MUSIC.primaryHost) return null
        val path = uri.rawPath ?: return null
        val (kind, id) = when {
            path == "/watch" || path.startsWith("/watch/") ->
                "track" to uri.queryValue("v")?.takeIf { youtubeVideoId.matches(it) }
            path == "/playlist" || path.startsWith("/playlist/") ->
                "playlist" to uri.queryValue("list")?.takeIf { youtubeId.matches(it) }
            path.startsWith("/browse/") ->
                "album" to path.removePrefix("/browse/").substringBefore('/')
                    .takeIf { youtubeId.matches(it) }
            path.startsWith("/channel/") ->
                "artist" to path.removePrefix("/channel/").substringBefore('/')
                    .takeIf { youtubeId.matches(it) }
            else -> return null
        }
        val mediaId = id ?: return null
        return linked(LinkProvider.YOUTUBE_MUSIC, kind, mediaId)
    }

    private fun isSoundCloudContentPath(uri: URI): Boolean {
        val segments = (uri.rawPath ?: return false).split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty() || segments.any { !soundCloudPathSegment.matches(it) }) return false
        return when (segments.size) {
            1 -> segments[0].lowercase() !in soundCloudReserved
            2 -> segments[1].lowercase() !in soundCloudSubPages
            3 -> segments[1].equals("sets", true)
            else -> false
        }
    }

    private fun JSONObject.optUrl(key: String, large: Boolean = false): String? {
        val value = optString(key).takeIf { it.isNotBlank() } ?: return null
        return if (large) value.replace("large", "t500x500") else value
    }

    private fun JSONObject.soundCloudAuthor(): Artist? {
        val user = optJSONObject("user") ?: return null
        val id = user.optLong("id").takeIf { it > 0 }?.toString() ?: return null
        val name = user.optString("username").takeIf { it.isNotBlank() } ?: return null
        return Artist(
            id = id, name = name,
            cover = user.optUrl("avatar_url", large = true)?.toImageHolder(),
        )
    }

    // The SoundCloud extension cannot load a bare track ID: mirror its track mapping
    // so the linked track carries the title, artist and streamables it needs.
    private fun soundCloudTrack(json: JSONObject, id: String): Track? {
        val title = json.optString("title").takeIf { it.isNotBlank() } ?: return null
        val transcodings = json.optJSONObject("media")?.optJSONArray("transcodings")
        fun transcodingUrl(protocol: String): String? {
            if (transcodings == null) return null
            for (i in 0 until transcodings.length()) {
                val obj = transcodings.optJSONObject(i) ?: continue
                val url = obj.optString("url")
                if (url.isNotBlank() && obj.optJSONObject("format")?.optString("protocol") == protocol)
                    return url
            }
            return null
        }
        val streamUrl = transcodingUrl("progressive") ?: transcodingUrl("hls")
        val isSnip = json.optString("policy") == "SNIP"
        return Track(
            id = id,
            title = title,
            artists = listOfNotNull(json.soundCloudAuthor()),
            cover = json.optUrl("artwork_url", large = true)?.toImageHolder(),
            duration = json.optLong("duration").takeIf { it > 0 },
            extras = if (isSnip) mapOf("snip" to "true") else emptyMap(),
            isLikeable = false,
            streamables = streamUrl?.let { listOf(Streamable.server(id = it, quality = 0)) }
                ?: emptyList(),
        )
    }

    private fun soundCloudPlaylist(json: JSONObject, id: String) = Playlist(
        id = id,
        title = json.optString("title"),
        isEditable = false,
        isPrivate = false,
        cover = json.optUrl("artwork_url", large = true)?.toImageHolder(),
        authors = listOfNotNull(json.soundCloudAuthor()),
        trackCount = json.optLong("track_count").takeIf { it > 0 },
        duration = json.optLong("duration").takeIf { it > 0 },
        description = json.optString("description").takeIf { it.isNotBlank() },
    )

    private fun soundCloudArtist(json: JSONObject, id: String): Artist? {
        val name = json.optString("username").takeIf { it.isNotBlank() } ?: return null
        return Artist(
            id = id,
            name = name,
            cover = json.optUrl("avatar_url", large = true)?.toImageHolder(),
            bio = json.optString("description").takeIf { it.isNotBlank() },
            subtitle = json.optLong("followers_count").takeIf { it > 0 }?.let { "$it followers" },
        )
    }

    private fun URI.secureHttps(): URI? = runCatching {
        val text = toString().substringBefore('#')
        URI(if (scheme.equals("https", true)) text else "https:" + text.substringAfter(':'))
    }.getOrNull()

    private fun redirectLocation(uri: URI, timeoutMs: Int): String? {
        val target = uri.secureHttps() ?: return null
        if (target.rawAuthority == null) return null
        return try {
            val connection = target.toURL().openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = timeoutMs
                connection.readTimeout = timeoutMs
                connection.requestMethod = "GET"
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", linkUserAgent)
                if (connection.responseCode in setOf(301, 302, 303, 307, 308))
                    connection.getHeaderField("Location")
                else null
            } finally {
                connection.disconnect()
            }
        } catch (_: IOException) {
            null
        }
    }

    private fun readLimited(stream: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        while (out.size() < maxBytes) {
            val read = stream.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, minOf(read, maxBytes - out.size()))
        }
        return out.toString("UTF-8")
    }

    private fun httpText(url: String, timeoutMs: Int, maxBytes: Int): String? {
        return try {
            val connection = URL(url).openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = true
                connection.connectTimeout = timeoutMs
                connection.readTimeout = timeoutMs
                connection.requestMethod = "GET"
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", linkUserAgent)
                if (connection.responseCode !in 200..299) null
                else connection.inputStream.use { readLimited(it, maxBytes) }
            } finally {
                connection.disconnect()
            }
        } catch (_: IOException) {
            null
        }
    }

    // Public web client id, used only to resolve public SoundCloud permalinks to numeric IDs.
    private suspend fun soundCloudClientId(): String? = withContext(Dispatchers.IO) {
        soundCloudClientIdCache?.let { return@withContext it }
        val html = httpText("https://soundcloud.com/", 4_000, 800_000) ?: return@withContext null
        val scripts = soundCloudScript.findAll(html).map { it.value }.distinct().take(12).toList()
        for (script in scripts) {
            kotlin.coroutines.coroutineContext.ensureActive()
            val js = httpText(script, 4_000, 4_000_000) ?: continue
            val id = soundCloudClientIdPattern.find(js)?.groupValues?.getOrNull(1) ?: continue
            soundCloudClientIdCache = id
            return@withContext id
        }
        null
    }

    private suspend fun soundCloudResolve(uri: URI): LinkedMedia? = withContext(Dispatchers.IO) {
        if (!isSoundCloudContentPath(uri)) return@withContext null
        val query = runCatching { URLEncoder.encode(uri.toString(), "UTF-8") }.getOrNull()
            ?: return@withContext null
        suspend fun fetch(clientId: String): String? {
            kotlin.coroutines.coroutineContext.ensureActive()
            return httpText(
                "https://api-v2.soundcloud.com/resolve?url=$query&client_id=$clientId",
                4_000, 800_000
            )
        }
        var clientId = soundCloudClientId() ?: return@withContext null
        var body = fetch(clientId)
        if (body == null) {
            soundCloudClientIdCache = null
            val fresh = soundCloudClientId() ?: return@withContext null
            if (fresh != clientId) {
                clientId = fresh
                body = fetch(clientId)
            }
        }
        if (body == null) return@withContext null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext null
        val id = json.optLong("id").takeIf { it > 0 }?.toString() ?: return@withContext null
        val item: EchoMediaItem? = when (json.optString("kind")) {
            "track" -> soundCloudTrack(json, id)
            "playlist" -> soundCloudPlaylist(json, id)
            "user" -> soundCloudArtist(json, id)
            else -> null
        }
        item?.let { LinkedMedia(LinkProvider.SOUNDCLOUD, it) }
    }

    private fun parseDirectLink(provider: LinkProvider, uri: URI): LinkedMedia? = when (provider) {
        LinkProvider.SPOTIFY -> spotifyDirect(uri)
        LinkProvider.DEEZER -> deezerDirect(uri)
        LinkProvider.YOUTUBE_MUSIC -> youtubeMusicDirect(uri)
        LinkProvider.SOUNDCLOUD -> null
    }

    private suspend fun resolveLink(provider: LinkProvider, uri: URI): LinkedMedia? {
        val host = linkHost(uri) ?: return null
        return when (host) {
            in provider.directHosts ->
                if (provider == LinkProvider.SOUNDCLOUD) soundCloudResolve(uri)
                else parseDirectLink(provider, uri)
            in provider.shortHosts -> resolveLinkShort(provider, uri)
            else -> null
        }
    }

    // Follow public short-link redirects only. Never fetch the destination media,
    // transmit credentials, follow login URLs or follow redirects to unrelated hosts.
    private suspend fun resolveLinkShort(provider: LinkProvider, uri: URI): LinkedMedia? =
        withContext(Dispatchers.IO) {
            var current = uri
            val visited = mutableSetOf<URI>()
            val deadline = android.os.SystemClock.elapsedRealtime() + 15_000L
            repeat(5) {
                kotlin.coroutines.coroutineContext.ensureActive()
                val host = linkHost(current) ?: return@withContext null
                if (host in provider.directHosts) {
                    return@withContext if (provider == LinkProvider.SOUNDCLOUD) soundCloudResolve(current)
                    else parseDirectLink(provider, current)
                }
                if (host !in provider.shortHosts || !visited.add(current)) return@withContext null
                val remaining = (deadline - android.os.SystemClock.elapsedRealtime()).coerceAtMost(3500L)
                if (remaining <= 0L) return@withContext null
                val location = redirectLocation(current, remaining.toInt())
                    ?: return@withContext null
                if (provider == LinkProvider.SPOTIFY) spotifyNative(location)?.let { return@withContext it }
                val next = runCatching { current.resolve(location) }.getOrNull()
                    ?: return@withContext null
                val nextHost = linkHost(next) ?: return@withContext null
                if (nextHost !in provider.hosts) return@withContext null
                current = next
            }
            null
        }

    private suspend fun FragmentActivity.musicLink(intent: Intent): LinkedMedia? {
        val candidates = linkCandidates(intent)
        for (candidate in candidates) {
            val provider = linkProvider(candidate) ?: continue
            val resolved = withTimeoutOrNull(16_000L) { resolveLink(provider, candidate) }
            if (resolved != null) return resolved
        }
        val first = candidates.firstOrNull()?.let { uri ->
            val provider = linkProvider(uri) ?: return@let null
            val host = linkHost(uri) ?: return@let null
            provider to (host in provider.shortHosts)
        }
        if (first == null) {
            createSnack(getString(R.string.neptune_link_share_invalid))
            return null
        }
        val (provider, isShort) = first
        createSnack(getString(
            if (isShort) R.string.neptune_link_redirect_failed else R.string.neptune_link_invalid,
            provider.label
        ))
        return null
    }

    // Mirror Combine's existing metadata selection (ID/name, legacy set/index,
    // then first enabled provider) without changing its settings or the Home source.
    private fun FragmentActivity.combineUsesProvider(
        combine: MusicExtension, enabled: List<MusicExtension>, provider: MusicExtension,
    ): Boolean {
        val providers = enabled.filter { it.isEnabled && it.id != combine.id }
        val settings = ExtensionUtils.getSettings(this, combine.metadata)
        val selected = runCatching { settings.getString("metadata_extension") }.getOrNull()
        val chosen = if (selected == null) {
            val old = runCatching { settings.getStringSet("metadata_extension") }.getOrNull()
            providers.firstOrNull { it.id in old.orEmpty() }
        } else {
            providers.firstOrNull { it.id == selected || it.name == selected }
                ?: selected.toIntOrNull()?.let { providers.getOrNull(it) }
        } ?: providers.firstOrNull()
        return chosen?.id.equals(provider.id, ignoreCase = true)
    }

    private suspend fun FragmentActivity.openMusicLink(intent: Intent) {
        lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        val link = musicLink(intent) ?: return
        val provider = link.provider
        val item = link.item

        val extensions by viewModel<ExtensionsViewModel>()
        val loader = extensions.extensionLoader
        val available = withTimeoutOrNull(12_000L) {
            loader.music.first { list ->
                list.any { it.isEnabled && it.id.equals(provider.extensionId, ignoreCase = true) }
            }
        }
        val enabled = available.orEmpty().filter { it.isEnabled }
        val direct = enabled.firstOrNull { it.id.equals(provider.extensionId, ignoreCase = true) }
        if (direct == null) {
            createSnack(getString(R.string.neptune_link_missing, provider.label))
            return
        }

        val combine = enabled.firstOrNull { it.id == "echo_combine" }
        val current = loader.current.value?.id
        val target = when {
            current == direct.id -> direct
            combine != null && combineUsesProvider(combine, enabled, direct) -> combine
            else -> direct
        }
        if (combine != null && current == combine.id && target.id == direct.id)
            createSnack(getString(R.string.neptune_link_direct, provider.label))

        // Resolve the canonical ID and title before opening anything.
        // Playback remains on the chosen extension, including Combine's audio providers.
        val result = withTimeoutOrNull(30_000L) { loadItem(direct, item) }
        kotlin.coroutines.coroutineContext.ensureActive()
        val loaded = result?.getOrNull()
        if (loaded == null) {
            val cause = result?.exceptionOrNull()
            if (cause != null) loader.app.throwFlow.emit(cause)
            else createSnack(getString(R.string.neptune_link_timeout, provider.label))
            return
        }

        lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        if (supportFragmentManager.isStateSaved) return
        openFragment<MediaFragment>(null, MediaFragment.getBundle(target.id, loaded, true))
        if (loaded !is Artist) {
            val player by viewModel<PlayerViewModel>()
            player.playFromLink(target.id, loaded)
        }
    }

    private fun FragmentActivity.openItemFragmentFromUri(uri: Uri) {
        when (val extensionType = uri.host) {
            "music" -> {
                val extensionId = uri.pathSegments.firstOrNull()
                if (extensionId == null) {
                    createSnack("No extension id found")
                    return
                }
                val type = uri.pathSegments.getOrNull(1)
                val id = uri.pathSegments.getOrNull(2)
                if (id == null) {
                    val vm by viewModel<ExtensionsViewModel>()
                    vm.changeExtension(extensionId)
                    return
                }
                val name = uri.getQueryParameter("name").orEmpty()
                val item: EchoMediaItem? = when (type) {
                    "artist" -> Artist(id, name)
                    "track" -> Track(id, name)
                    "album" -> Album(id, name)
                    "playlist" -> Playlist(id, name, false)
                    else -> null
                }
                if (item == null) {
                    createSnack("Invalid item type")
                    return
                }
                openFragment<MediaFragment>(null, MediaFragment.getBundle(extensionId, item, false))
            }

            else -> {
                createSnack("Opening $extensionType extension is not possible")
            }
        }
    }
}
