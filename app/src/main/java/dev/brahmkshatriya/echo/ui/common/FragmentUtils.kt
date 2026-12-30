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
import dev.brahmkshatriya.echo.common.models.Playlist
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
import java.io.IOException
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import org.koin.androidx.viewmodel.ext.android.viewModel
import dev.brahmkshatriya.echo.utils.ui.NeptunePageMotion

object FragmentUtils {
    inline fun <reified T : Fragment> Fragment.openFragment(
        view: View? = null, bundle: Bundle? = null,
    ) {
        val viewModel by activityViewModels<UiViewModel>()
        openFragment<T>(id, parentFragmentManager, viewModel, view, bundle)
    }

    inline fun <reified T : Fragment> openFragment(
        cont: Int,
        manager: FragmentManager,
        viewModel: UiViewModel,
        view: View? = null,
        bundle: Bundle? = null,
    ) {
        viewModel.collapsePlayer()
        manager.commit {
            setReorderingAllowed(true)
            addToBackStack(null)
            val fragment = createFragment<T>(bundle)
            val old = manager.findFragmentById(cont)
            NeptunePageMotion.prepare(old, fragment, view)
            if (old != null) hide(old)
            add(cont, fragment)
            setPrimaryNavigationFragment(fragment)
        }
    }

    inline fun <reified T : Fragment> createFragment(
        bundle: Bundle? = null
    ): T = T::class.java.getDeclaredConstructor().newInstance().apply { arguments = bundle }

    inline fun <reified T : Fragment> FragmentActivity.openFragment(
        view: View? = null, bundle: Bundle? = null, cont: Int = R.id.navHostFragment
    ) {
        val oldFragment = supportFragmentManager.findFragmentById(cont)
        if (oldFragment == null) {
            val viewModel by viewModel<UiViewModel>()
            openFragment<T>(cont, supportFragmentManager, viewModel, view, bundle)
        } else oldFragment.openFragment<T>(view, bundle)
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

    fun MainActivity.setupIntents(
        uiViewModel: UiViewModel,
    ) {
        var spotifyLinkJob: Job? = null
        fun handleIntent(incoming: Intent?) {
            if (incoming != null && isSpotifyLinkIntent(incoming)) {
                intent = null
                spotifyLinkJob?.cancel()
                spotifyLinkJob = lifecycleScope.launch { openSpotifyLink(incoming) }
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
                val viewModel by viewModel<ExtensionsViewModel>()
                viewModel.installWithPrompt(listOf(uri.toFile()))
            }
        }
    }

    // Only public content hosts. Never intercept Spotify login or test domains.
    private val spotifyDirectHosts = setOf("open.spotify.com", "spotify.com", "www.spotify.com")
    private val spotifyShortHosts = setOf("spotify.link", "spotify.app.link", "spotify-alternate.app.link")
    internal val spotifyHosts = spotifyDirectHosts + spotifyShortHosts
    private val spotifyUrl = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val spotifyPath = Regex("""^/(?:intl-[A-Za-z]{2}(?:-[A-Za-z]{2})?/)?(?:embed/)?(track|album|playlist|artist)/([A-Za-z0-9]{22})/?$""")
    private val spotifyNativeId = Regex("""^spotify:(track|album|playlist|artist):([A-Za-z0-9]{22})$""")

    private fun spotifyHost(uri: URI): String? {
        if (!uri.scheme.equals("https", true) && !uri.scheme.equals("http", true)) return null
        // Exact authority check also rejects credentials, IP addresses and explicit ports.
        return spotifyHosts.firstOrNull { it.equals(uri.rawAuthority, true) }
    }

    private fun isSpotifyLinkIntent(intent: Intent): Boolean =
        (intent.action == Intent.ACTION_VIEW &&
            spotifyHosts.any { it.equals(intent.data?.host, true) } &&
            (intent.data?.scheme.equals("https", true) ||
                intent.data?.scheme.equals("http", true))) ||
            intent.action == Intent.ACTION_SEND

    private fun spotifyMedia(kind: String, id: String): EchoMediaItem? {
        val spotifyId = "spotify:$kind:$id"
        return when (kind) {
            "track" -> Track(spotifyId, "")
            "album" -> Album(spotifyId, "")
            "playlist" -> Playlist(spotifyId, "", false)
            "artist" -> Artist(spotifyId, "")
            else -> null
        }
    }

    private fun parseSpotifyLink(uri: URI): EchoMediaItem? {
        if (spotifyHost(uri) !in spotifyDirectHosts) return null
        val (kind, id) = spotifyPath.matchEntire(uri.rawPath ?: return null)?.destructured
            ?: return null
        return spotifyMedia(kind, id)
    }

    private fun spotifyCandidates(intent: Intent): List<URI> {
        val values = if (intent.action == Intent.ACTION_VIEW)
            listOfNotNull(intent.data?.toString())
        else {
            val shared = runCatching { intent.getCharSequenceExtra(Intent.EXTRA_TEXT) }
                .getOrNull()?.toString()?.take(16_384).orEmpty()
            spotifyUrl.findAll(shared).map {
                it.value.trimEnd('.', ',', ')', ']', '}', '!', '?')
            }.take(12).toList()
        }
        return values.mapNotNull { value ->
            runCatching { URI(value.trim()) }.getOrNull()?.takeIf { spotifyHost(it) != null }
        }.distinct()
    }

    // Follow public short-link redirects only. Never fetch the destination media,
    // transmit credentials, follow login URLs or follow redirects to unrelated hosts.
    private suspend fun resolveSpotifyShortLink(uri: URI): EchoMediaItem? =
        withContext(Dispatchers.IO) {
            var current = uri
            val visited = mutableSetOf<URI>()
            val deadline = android.os.SystemClock.elapsedRealtime() + 15_000L
            repeat(5) {
                kotlin.coroutines.coroutineContext.ensureActive()
                parseSpotifyLink(current)?.let { return@withContext it }
                if (spotifyHost(current) !in spotifyShortHosts || !visited.add(current))
                    return@withContext null
                val remaining = (deadline - android.os.SystemClock.elapsedRealtime()).coerceAtMost(3500L)
                if (remaining <= 0L) return@withContext null
                val httpsUri = URI("https:" + current.toString().substringAfter(':').substringBefore('#'))
                val location = try {
                    val connection = httpsUri.toURL().openConnection() as HttpsURLConnection
                    try {
                        connection.instanceFollowRedirects = false
                        connection.connectTimeout = remaining.toInt()
                        connection.readTimeout = remaining.toInt()
                        connection.requestMethod = "GET"
                        connection.useCaches = false
                        if (connection.responseCode in setOf(301, 302, 303, 307, 308))
                            connection.getHeaderField("Location")
                        else null
                    } finally {
                        connection.disconnect()
                    }
                } catch (_: IOException) {
                    null
                } ?: return@withContext null
                val native = spotifyNativeId.matchEntire(location)
                if (native != null) {
                    val (kind, id) = native.destructured
                    return@withContext spotifyMedia(kind, id)
                }
                current = runCatching { httpsUri.resolve(location) }.getOrNull()
                    ?: return@withContext null
            }
            parseSpotifyLink(current)
        }

    private suspend fun FragmentActivity.spotifyItem(intent: Intent): EchoMediaItem? {
        val candidates = spotifyCandidates(intent)
        candidates.firstNotNullOfOrNull(::parseSpotifyLink)?.let { return it }
        val short = candidates.firstOrNull { spotifyHost(it) in spotifyShortHosts }
        if (short != null) {
            val item = withTimeoutOrNull(16_000L) { resolveSpotifyShortLink(short) }
            if (item != null) return item
            createSnack(getString(R.string.neptune_spotify_link_redirect_failed))
        } else {
            createSnack(getString(R.string.neptune_spotify_link_invalid))
        }
        return null
    }

    // Mirror Combine's existing metadata selection (ID/name, legacy set/index,
    // then first enabled provider) without changing its settings or the Home source.
    private fun FragmentActivity.combineUsesSpotify(
        combine: MusicExtension, enabled: List<MusicExtension>,
    ): Boolean {
        val providers = enabled.filter { it.isEnabled && it.id != combine.id }
        val settings = ExtensionUtils.getSettings(this, combine.metadata)
        val selected = runCatching { settings.getString("metadata_extension") }.getOrNull()
        val provider = if (selected == null) {
            val old = runCatching { settings.getStringSet("metadata_extension") }.getOrNull()
            providers.firstOrNull { it.id in old.orEmpty() }
        } else {
            providers.firstOrNull { it.id == selected || it.name == selected }
                ?: selected.toIntOrNull()?.let { providers.getOrNull(it) }
        } ?: providers.firstOrNull()
        return provider?.id.equals("spotify", ignoreCase = true)
    }

    private suspend fun FragmentActivity.openSpotifyLink(intent: Intent) {
        lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        val item = spotifyItem(intent) ?: return

        val extensions by viewModel<ExtensionsViewModel>()
        val loader = extensions.extensionLoader
        val available = withTimeoutOrNull(12_000L) {
            loader.music.first { list ->
                list.any { it.isEnabled && it.id.equals("spotify", ignoreCase = true) }
            }
        }
        val enabled = available.orEmpty().filter { it.isEnabled }
        val spotify = enabled.firstOrNull { it.id.equals("spotify", ignoreCase = true) }
        if (spotify == null) {
            createSnack(getString(R.string.neptune_spotify_link_missing))
            return
        }

        val combine = enabled.firstOrNull { it.id == "echo_combine" }
        val current = loader.current.value?.id
        val target = when {
            current == spotify.id -> spotify
            combine != null && combineUsesSpotify(combine, enabled) -> combine
            else -> spotify
        }
        if (combine != null && current == combine.id && target.id == spotify.id)
            createSnack(getString(R.string.neptune_spotify_link_direct))

        // Resolve the canonical Spotify ID and title before opening anything.
        // Playback remains on the chosen extension, including Combine's audio providers.
        val result = withTimeoutOrNull(30_000L) { loadItem(spotify, item) }
        kotlin.coroutines.coroutineContext.ensureActive()
        val loaded = result?.getOrNull()
        if (loaded == null) {
            val cause = result?.exceptionOrNull()
            if (cause != null) loader.app.throwFlow.emit(cause)
            else createSnack(getString(R.string.neptune_spotify_link_timeout))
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

