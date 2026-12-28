package dev.brahmkshatriya.echo.playback

import dev.brahmkshatriya.echo.AppDiagnostics
import dev.brahmkshatriya.echo.AppDiagnostics.Event as DevEvent
import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionToken
import dev.brahmkshatriya.echo.MainActivity.Companion.getMainActivity
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.models.ExtensionType
import dev.brahmkshatriya.echo.common.models.NetworkConnection
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.di.App
import dev.brahmkshatriya.echo.download.Downloader
import dev.brahmkshatriya.echo.extensions.ExtensionLoader
import dev.brahmkshatriya.echo.extensions.ExtensionUtils.extensionPrefId
import dev.brahmkshatriya.echo.extensions.ExtensionUtils.prefs
import dev.brahmkshatriya.echo.playback.cast.NeptuneCastController
import dev.brahmkshatriya.echo.playback.audio.NeptuneAudioLab
import dev.brahmkshatriya.echo.playback.source.StreamableLoader
import dev.brahmkshatriya.echo.playback.MediaItemUtils.sourceIndex
import dev.brahmkshatriya.echo.playback.listener.AudioFocusListener
import dev.brahmkshatriya.echo.playback.listener.NeptuneMutePause
import dev.brahmkshatriya.echo.playback.listener.EffectsListener
import dev.brahmkshatriya.echo.playback.listener.MediaSessionServiceListener
import dev.brahmkshatriya.echo.playback.listener.PlayerEventListener
import dev.brahmkshatriya.echo.playback.listener.PlayerRadio
import dev.brahmkshatriya.echo.playback.listener.TrackingListener
import dev.brahmkshatriya.echo.playback.renderer.PlayerBitmapLoader
import dev.brahmkshatriya.echo.playback.renderer.RenderersFactory
import dev.brahmkshatriya.echo.playback.source.StreamableMediaSource
import dev.brahmkshatriya.echo.utils.ContextUtils.listenFuture
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import org.koin.android.ext.android.inject
import java.io.File

@OptIn(UnstableApi::class)
class PlayerService : MediaLibraryService() {

    private val extensionLoader by inject<ExtensionLoader>()
    private val extensions by lazy { extensionLoader }
    private lateinit var localDeck: NeptuneCrossfade.Deck
    private data class DeckResources(
        val state: PlayerState,
        val scope: CoroutineScope,
        val effects: EffectsListener,
        var focus: AudioFocusListener? = null,
        var ownsNativeFocus: Boolean = false,
    )
    private val decks = linkedMapOf<NeptuneCrossfade.Deck, DeckResources>()
    private var crossfade: NeptuneCrossfade? = null
    private var sharedListeners: List<Player.Listener> = emptyList()
    private var switching = false
    private var destroying = false
    private var stopAtEnd: () -> Boolean = { false }
    private val metrics = NeptuneDiagnostics()
    private var nextSample = 0L
    private var trimUntil = 0L
    private val power by lazy { getSystemService(android.os.PowerManager::class.java) }

    // Sample on player events only. Never block the playback thread on disk stats.
    private fun sampleResources() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (destroying || now < nextSample) return
        nextSample = now + 60_000L
        metrics.powerSave = power?.isPowerSaveMode == true
        scope.launch {
            val sample = runCatching {
                Pair(cache.cacheSpace / 1048576L, this@PlayerService.cacheDir.usableSpace / 1048576L)
            }.getOrNull() ?: return@launch
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                if (!destroying) {
                    metrics.cacheMiB = sample.first
                    metrics.freeMiB = sample.second
                    refreshPlaylistPreload()
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (destroying || !::localDeck.isInitialized) return
        // UI_HIDDEN alone is normal for a music player.
        if (level in 10..15 || level >= 40) {
            metrics.trims++
            AppDiagnostics.record(DevEvent.MEMORY_PRESSURE)
            trimUntil = android.os.SystemClock.elapsedRealtime() + 30_000L
            crossfade?.trimStandby()
            refreshPlaylistPreload()
        }
    }

    private val labState = NeptuneAudioLab.State()
    private val labPrefs by lazy { NeptuneAudioLab.prefs(this) }
    private var labRouteJob: Job? = null
    private val labListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        refreshAudioLab()
    }

    private var mediaSession: MediaLibrarySession? = null
    private var mutePause: NeptuneMutePause? = null
    private var castController: NeptuneCastController? = null
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = mediaSession

    private val app by inject<App>()
    private val state by inject<PlayerState>()
    private val scope = CoroutineScope(Dispatchers.IO) + CoroutineName("PlayerService")

    @OptIn(UnstableApi::class)
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        when (key) {
            SKIP_SILENCE -> decks.keys.toList().forEach {
                it.exo.skipSilenceEnabled = prefs.getBoolean(SKIP_SILENCE, true)
            }
            MORE_BRAIN_CAPACITY, NeptuneCrossfade.KEY -> {
                // A hardware offload stream cannot be reliably mixed with a
                // second decoder. Keep ordinary offload behavior when disabled.
                if (key == NeptuneCrossfade.KEY) {
                    refreshPlaylistPreload()
                    crossfade?.refresh()
                }
                applyOffloadPolicy()
            }
        }
    }

    private val downloader by inject<Downloader>()
    private val downloadFlow by lazy { downloader.flow }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        NeptuneDiagnostics.session = metrics
        metrics.running = true
        metrics.lowRam = getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true
        metrics.cacheLimitMiB = app.settings.getInt(CACHE_SIZE, 250).coerceIn(1, 16384)
        labPrefs.registerOnSharedPreferenceChangeListener(labListener)
        refreshAudioLab()
        setListener(MediaSessionServiceListener(this, getPendingIntent(this)))

        localDeck = createDeck(ownsFocus = true)
        val player = localDeck.player
        publishDeck(localDeck)

        val callback = PlayerCallback(
            app, scope, app.throwFlow, extensions, state.radio, downloadFlow,
            currentPlayer = { mediaSession?.player }
        )

        stopAtEnd = { callback.stopAtTrackEnd }
        val session = MediaLibrarySession.Builder(this, player, callback)
            .setBitmapLoader(PlayerBitmapLoader(this, scope))
            .setSessionActivity(getPendingIntent(this))
            .build()

        val events = PlayerEventListener(this, scope, session, state.current, extensions, app.throwFlow)
        val radio = PlayerRadio(
            app, scope, { session.player }, app.throwFlow, state.radio, extensions.music, downloadFlow
        )
        val tracking = TrackingListener({ session.player }, scope, extensions, state.current, app.throwFlow)
        sharedListeners = listOf(events, radio, tracking)
        sharedListeners.forEach { player.addListener(it) }
        app.settings.registerOnSharedPreferenceChangeListener(listener)

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelName(R.string.app_name)
            .build()
        notificationProvider.setSmallIcon(R.drawable.ic_mono)
        setMediaNotificationProvider(notificationProvider)

        mediaSession = session
        sampleResources()
        attachMutePause()
        crossfade = NeptuneCrossfade(
            app.settings,
            current = { localDeck },
            canUse = { !destroying && !switching && mediaSession?.player === localDeck.player &&
                castController?.isBusy != true && !callback.stopAtTrackEnd },
            unmetered = { app.isUnmetered },
            createStandby = { createDeck(ownsFocus = false) },
            promote = ::promoteDeck,
            finishFocus = ::enableFocus,
            release = ::releaseDeck
        ).also { it.refresh() }
        scope.launch(Dispatchers.Main) {
            app.networkFlow.collect { refreshPlaylistPreload() }
        }
        // Google Play services are optional. The existing local engine is
        // created first and works unchanged even if Cast cannot initialize.
        castController = runCatching {
            NeptuneCastController(
                this, app, scope, { localDeck.player }, StreamableLoader(app, extensions.music, downloadFlow),
                mimeHint = { item ->
                    val source = state.servers[item.mediaId]?.getOrNull()?.sources
                        ?.let { it.getOrNull(item.sourceIndex) ?: it.singleOrNull() }
                    val hint = (source?.title.orEmpty() + " " + source?.id.orEmpty().substringBefore('?')).lowercase()
                    val local = localDeck.exo
                    val localFormat = if (item.mediaId == local.currentMediaItem?.mediaId) {
                        local.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
                            ?.let { group -> (0 until group.length).firstOrNull { group.isTrackSelected(it) }
                                ?.let { group.getTrackFormat(it).sampleMimeType } }
                    } else null
                    when {
                        "flac" in hint || localFormat == "audio/flac" -> "audio/flac"
                        "opus" in hint || ".ogg" in hint -> "audio/ogg"
                        ".m4a" in hint || ".mp4" in hint || localFormat == "audio/mp4a-latm" -> "audio/mp4"
                        ".wav" in hint || localFormat == "audio/raw" -> "audio/wav"
                        ".aac" in hint -> "audio/aac"
                        else -> "audio/mpeg"
                    }
                },
                beforeStart = { crossfade?.finishNow() },
                activate = { target -> activatePlayer(target) }
            )
        }.getOrNull()
    }

    @OptIn(UnstableApi::class)
    private fun attachMutePause() {
        mutePause?.close()
        mutePause = null
        if (!destroying && mediaSession?.player === localDeck.player) {
            val deck = localDeck
            mutePause = NeptuneMutePause(this, deck.player, app.settings) {
                mediaSession?.player === deck.player
            }
        }
    }

    /** Used by both the optional Cast path and a crossfade promotion. */
    @OptIn(UnstableApi::class)
    private fun activatePlayer(target: Player, crossfadePromotion: Boolean = false) {
        val session = mediaSession ?: return
        val previous = session.player
        if (previous === target) return
        mutePause?.close()
        mutePause = null
        sharedListeners.filterIsInstance<PlayerEventListener>().forEach { it.detach() }
        sharedListeners.forEach { previous.removeListener(it) }
        try {
            session.setPlayer(target)
        } catch (e: Exception) {
            // Recover listener ownership if MediaSession rejected the replacement.
            sharedListeners.forEach { session.player.addListener(it) }
            sharedListeners.filterIsInstance<PlayerEventListener>().forEach { it.onIsPlayingChanged(session.player.isPlaying) }
            attachMutePause()
            throw e
        }
        sharedListeners.forEach { target.addListener(it) }
        metrics.buffering(target === localDeck.player && target.playWhenReady &&
            target.playbackState == Player.STATE_BUFFERING)
        refreshAudioLab()
        if (!crossfadePromotion) crossfade?.playbackChanged()
        attachMutePause()
        refreshPlaylistPreload()
        // The standby was already prepared/playing before it acquired the
        // session, so explicitly publish the initial state for app observers.
        if (crossfadePromotion) {
            sharedListeners.forEach {
                runCatching { it.onMediaItemTransition(target.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) }
                runCatching { it.onTimelineChanged(target.currentTimeline, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) }
                runCatching { it.onIsPlayingChanged(target.isPlaying) }
            }
        } else {
            // Preserve the established Cast behavior when no local fade occurs.
            sharedListeners.filterIsInstance<PlayerEventListener>().forEach {
                it.onMediaItemTransition(target.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
                it.onIsPlayingChanged(target.isPlaying)
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun publishDeck(deck: NeptuneCrossfade.Deck) {
        val local = decks[deck]?.state ?: return
        val snapshot = synchronized(local.servers) { local.servers.toMap() }
        state.servers.putAll(snapshot)
        state.session.value = deck.exo.audioSessionId
        scope.launch { state.serverChanged.emit(Unit) }
    }

    @OptIn(UnstableApi::class)
    private fun promoteDeck(outgoing: NeptuneCrossfade.Deck, incoming: NeptuneCrossfade.Deck): Boolean {
        if (destroying || localDeck !== outgoing || mediaSession?.player !== outgoing.player) return false
        switching = true
        // The outgoing native ExoPlayer retains audio focus for the short
        // overlap. Remove only Echo's extra focus-recovery listener until the
        // incoming engine becomes the sole audio output.
        detachFocus(outgoing)
        localDeck = incoming
        return try {
            publishDeck(incoming)
            activatePlayer(incoming.player, crossfadePromotion = true)
            true
        } catch (_: Exception) {
            if (mediaSession?.player === incoming.player) {
                // Session already accepted the prepared player, so never
                // release it as a failed standby.
                true
            } else {
                localDeck = outgoing
                publishDeck(outgoing)
                enableFocus(outgoing)
                attachMutePause()
                false
            }
        } finally {
            switching = false
        }
    }

    private fun detachFocus(deck: NeptuneCrossfade.Deck) {
        val resources = decks[deck] ?: return
        resources.focus?.let { listener ->
            runCatching { deck.player.removeListener(listener) }
            runCatching { listener.close() }
        }
        resources.focus = null
    }

    @OptIn(UnstableApi::class)
    private fun enableFocus(deck: NeptuneCrossfade.Deck) {
        if (destroying || localDeck !== deck) return
        val resources = decks[deck] ?: return
        // The second decoder now owns the standard Media3 focus/noisy handling.
        deck.exo.setAudioAttributes(deck.exo.audioAttributes, true)
        resources.ownsNativeFocus = true
        if (resources.focus == null) {
            val focus = AudioFocusListener(this, deck.player)
            resources.focus = focus
            deck.player.addListener(focus)
        }
    }

    @OptIn(UnstableApi::class)
    private fun releaseDeck(deck: NeptuneCrossfade.Deck) {
        val resources = decks[deck] ?: return
        detachFocus(deck)
        decks.remove(deck)
        metrics.decks = decks.size
        resources.scope.cancel()
        runCatching { deck.exo.removeListener(resources.effects) }
        runCatching { resources.effects.close() }
        runCatching { deck.exo.volume = 0f }
        runCatching { deck.exo.release() }
    }

    override fun onDestroy() {
        destroying = true
        metrics.buffering(false)
        metrics.running = false
        metrics.preloadMs = 0L
        labRouteJob?.cancel()
        labRouteJob = null
        labPrefs.unregisterOnSharedPreferenceChangeListener(labListener)
        sharedListeners.filterIsInstance<PlayerEventListener>().forEach { it.detach() }
        mutePause?.close()
        mutePause = null
        crossfade?.close()
        crossfade = null
        castController?.close()
        castController = null
        app.settings.unregisterOnSharedPreferenceChangeListener(listener)
        mediaSession?.run {
            sharedListeners.forEach { player.removeListener(it) }
            release()
            mediaSession = null
        }
        sharedListeners.filterIsInstance<PlayerRadio>().forEach { it.close() }
        sharedListeners = emptyList()
        decks.keys.toList().forEach(::releaseDeck)
        scope.cancel()
        super.onDestroy()
    }

    private val cache by inject<SimpleCache>()

    private fun refreshAudioLab() {
        if (destroying) return
        val next = NeptuneAudioLab.resolve(this, labPrefs).config
        val previous = labState.config
        if (previous != next) {
            labState.config = next
            if (previous.suppressLegacy != next.suppressLegacy) {
                decks.values.toList().forEach { it.effects.setLegacyToneSuppressed(next.suppressLegacy) }
            }
            // Keep PCM during A/B bypass while the Lab is enabled. Reconfigure
            // offload only on master enable/disable, not on every EQ adjustment.
            if (previous.enabled != next.enabled) applyOffloadPolicy()
            if (previous.nativeSpatializationAllowed != next.nativeSpatializationAllowed)
                applyNativeSpatializationPolicy()
        }
        val followRoute = followsAudioRoute(next) && ::localDeck.isInitialized &&
            mediaSession?.player === localDeck.player && localDeck.exo.isPlaying
        if (!followRoute) {
            labRouteJob?.cancel()
            labRouteJob = null
        } else if (labRouteJob == null) {
            labRouteJob = scope.launch(Dispatchers.Main) {
                while (isActive) {
                    delay(2_000)
                    if (::localDeck.isInitialized && localDeck.exo.playWhenReady &&
                        mediaSession?.player === localDeck.player) refreshAudioLab()
                }
            }
        }
    }

    private fun followsAudioRoute(config: NeptuneAudioLab.Config): Boolean =
        config.enabled && (labPrefs.getBoolean(NeptuneAudioLab.SMART, false) || config.localSpatialActive)

    private fun spatializationBehavior(config: NeptuneAudioLab.Config): Int =
        if (config.nativeSpatializationAllowed || Build.VERSION.SDK_INT < 32)
            C.SPATIALIZATION_BEHAVIOR_AUTO else C.SPATIALIZATION_BEHAVIOR_NEVER

    private fun deckAudioAttributes(config: NeptuneAudioLab.Config) = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .setSpatializationBehavior(spatializationBehavior(config))
        .build()

    // Changing the native AudioTrack attributes may briefly reconfigure it.
    // Only do so on a real policy change, never for intensity, EQ or bypass.
    private fun applyNativeSpatializationPolicy() {
        if (Build.VERSION.SDK_INT < 32) return
        val attributes = deckAudioAttributes(labState.config)
        decks.toList().forEach { (deck, resources) ->
            if (deck.exo.audioAttributes != attributes)
                deck.exo.setAudioAttributes(attributes, resources.ownsNativeFocus)
        }
    }

    private fun needsPcm() = app.settings.getBoolean(MORE_BRAIN_CAPACITY, false) ||
        NeptuneCrossfade.durationMs(app.settings) > 0L || labState.config.enabled

    @OptIn(UnstableApi::class)
    private fun applyOffloadPolicy() {
        val preferences = offloadPreferences(needsPcm())
        decks.keys.toList().forEach { deck ->
            deck.exo.trackSelectionParameters = deck.exo.trackSelectionParameters
                .buildUpon().setAudioOffloadPreferences(preferences).build()
        }
    }

    @OptIn(UnstableApi::class)
    private fun offloadPreferences(moreBrainCapacity: Boolean) =
        TrackSelectionParameters.AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(
                if (moreBrainCapacity) AUDIO_OFFLOAD_MODE_DISABLED else AUDIO_OFFLOAD_MODE_ENABLED
            ).setIsGaplessSupportRequired(true)
            .setIsSpeedChangeSupportRequired(true)
            .build()

    /**
     * Native playlist preloading is mutually exclusive with the independent
     * crossfade decoder. Media3 schedules it only when the current playback
     * does not need loading; cap it to a few seconds of the next item.
     */
    @OptIn(UnstableApi::class)
    private fun refreshPlaylistPreload() {
        if (destroying || !::localDeck.isInitialized) return
        val owner = localDeck
        val player = owner.exo
        val next = player.nextMediaItemIndex
        val current = player.currentMediaItem
        val eligible = mediaSession?.player === owner.player &&
            castController?.isBusy != true && !stopAtEnd() &&
            NeptuneCrossfade.durationMs(app.settings) == 0L &&
            player.isPlaying && player.playbackState == Player.STATE_READY &&
            !player.isCurrentMediaItemLive && !player.isCurrentMediaItemDynamic &&
            player.repeatMode != Player.REPEAT_MODE_ONE &&
            next in 0 until player.mediaItemCount && next != player.currentMediaItemIndex &&
            current != null && current.mediaMetadata.extras?.containsKey("state") == true &&
            player.currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO && it.isSelected } &&
            player.currentTracks.groups.none { it.type == C.TRACK_TYPE_VIDEO && it.isSelected } &&
            player.getMediaItemAt(next).mediaId != current.mediaId &&
            player.getMediaItemAt(next).mediaMetadata.extras?.containsKey("state") == true
        val target = when {
            !eligible || app.networkFlow.value == NetworkConnection.NotConnected -> C.TIME_UNSET
            android.os.SystemClock.elapsedRealtime() < trimUntil -> C.TIME_UNSET
            metrics.freeMiB in 0L..255L -> C.TIME_UNSET
            metrics.powerSave || metrics.lowRam -> 1_500_000L
            app.isUnmetered -> 6_000_000L
            else -> 3_000_000L
        }
        metrics.preloadMs = target.coerceAtLeast(0L) / 1000L
        decks.keys.toList().forEach { deck ->
            val duration = if (deck === owner) target else C.TIME_UNSET
            if (deck.exo.preloadConfiguration.targetPreloadDurationUs != duration) {
                deck.exo.preloadConfiguration = ExoPlayer.PreloadConfiguration(duration)
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun createDeck(ownsFocus: Boolean): NeptuneCrossfade.Deck {
        val audioAttributes = deckAudioAttributes(labState.config)
        val localState = PlayerState()
        val deckScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineName("NeptuneDeck"))
        val changeFlow = MutableSharedFlow<Pair<MediaItem, MediaItem>>()
        val factory = StreamableMediaSource.Factory(
            app, deckScope, localState, extensions, cache, downloadFlow, changeFlow
        )
        val exo = try { ExoPlayer.Builder(this, factory)
            .setRenderersFactory(RenderersFactory(this, labState))
            .setLoadControl(DefaultLoadControl.Builder()
                // Fast start; rebuild a safer reserve after a network stall.
                // Retain the track-derived byte target and prioritize the
                // bounded time reserve for high-bitrate streams.
                .setBufferDurationsMs(25_000, 45_000, 2_000, 4_500)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build())
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioAttributes(audioAttributes, ownsFocus)
            .build()
        } catch (e: Exception) {
            deckScope.cancel()
            throw e
        }
        try {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setAudioOffloadPreferences(offloadPreferences(
                    needsPcm()))
                .build()
            exo.preloadConfiguration = ExoPlayer.PreloadConfiguration(C.TIME_UNSET)
            exo.skipSilenceEnabled = app.settings.getBoolean(SKIP_SILENCE, true)
            val player = ShufflePlayer(exo)
            val deck = NeptuneCrossfade.Deck(exo, player)
            val effects = EffectsListener(exo, this, localState.session, labState.config.suppressLegacy)
            val resources = DeckResources(localState, deckScope, effects, ownsNativeFocus = ownsFocus)
            decks[deck] = resources
            metrics.decks = decks.size
            exo.addListener(effects)
            exo.addListener(object : Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    if (!destroying && ::localDeck.isInitialized && deck === localDeck &&
                        mediaSession?.player === deck.player) {
                        metrics.errors++
                        metrics.lastErrorCode = error.errorCode
                        AppDiagnostics.record(DevEvent.PLAYER_ERROR, error.errorCode.toLong())
                    }
                }

                override fun onEvents(player: Player, events: Player.Events) {
                    if (!destroying && ::localDeck.isInitialized && deck === localDeck) {
                        metrics.buffering(mediaSession?.player === deck.player && player.playWhenReady &&
                            player.playbackState == Player.STATE_BUFFERING)
                        if (events.contains(Player.EVENT_IS_PLAYING_CHANGED)) {
                            crossfade?.playbackChanged()
                            AppDiagnostics.record(if (player.isPlaying) DevEvent.PLAYING else DevEvent.NOT_PLAYING)
                            if (player.isPlaying) sampleResources()
                        } else if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                            sampleResources()
                        }
                        refreshPlaylistPreload()
                        if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) &&
                            followsAudioRoute(labState.config)) {
                            refreshAudioLab()
                        }
                    }
                }
            })
            if (ownsFocus) {
                resources.focus = AudioFocusListener(this, player).also { player.addListener(it) }
            }
            deckScope.launch(Dispatchers.Main) {
                changeFlow.collect { (old, new) -> player.onMediaItemChanged(old, new) }
            }
            deckScope.launch(Dispatchers.Main) {
                localState.serverChanged.collect {
                    if (::localDeck.isInitialized && localDeck === deck) publishDeck(deck)
                }
            }
            deckScope.launch(Dispatchers.Main) {
                localState.session.collect { id ->
                    if (::localDeck.isInitialized && localDeck === deck) state.session.value = id
                }
            }
            return deck
        } catch (e: Exception) {
            val failedDeck = decks.keys.firstOrNull { it.exo === exo }
            if (failedDeck != null) releaseDeck(failedDeck)
            else {
                deckScope.cancel()
                runCatching { exo.release() }
            }
            throw e
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val stopPlayer = app.settings.getBoolean(CLOSE_PLAYER, false)
        val player = mediaSession?.player ?: return stopSelf()
        if (stopPlayer || !player.isPlaying) stopSelf()
    }

    companion object {
        const val MORE_BRAIN_CAPACITY = "offload"
        const val CLOSE_PLAYER = "close_player"
        const val SKIP_SILENCE = "skip_silence"

        const val CACHE_SIZE = "cache_size"

        @OptIn(UnstableApi::class)
        fun getCache(
            app: Application,
            settings: SharedPreferences,
        ): SimpleCache {
            val databaseProvider = StandaloneDatabaseProvider(app)
            val cacheSize = settings.getInt(CACHE_SIZE, 250).coerceIn(1, 16384)
            return SimpleCache(
                File(app.cacheDir, "exo-player"),
                LeastRecentlyUsedCacheEvictor(cacheSize * 1024 * 1024L),
                databaseProvider
            )
        }

        const val STREAM_QUALITY = "stream_quality"
        const val UNMETERED_STREAM_QUALITY = "unmetered_stream_quality"
        val streamQualities = arrayOf("highest", "medium", "lowest")

        fun selectServerIndex(
            app: App,
            extensionId: String,
            streamables: List<Streamable>,
            downloaded: List<String>,
        ) = if (downloaded.isNotEmpty()) streamables.size
        else if (streamables.isNotEmpty()) {
            val streamable = streamables.select(app, extensionId) { it.quality }
            streamables.indexOf(streamable)
        } else -1

        private fun <E> List<E>.select(
            app: App,
            settings: SharedPreferences,
            quality: (E) -> Int,
            default: String = streamQualities[1],
        ): E? {
            val unmetered = if (app.isUnmetered) selectQuality(
                settings.getString(UNMETERED_STREAM_QUALITY, "off"),
                quality
            ) else null
            return unmetered ?: selectQuality(
                settings.getString(STREAM_QUALITY, default),
                quality
            )
        }

        private fun <E> List<E>.selectQuality(final: String?, quality: (E) -> Int): E? {
            return when (final) {
                streamQualities[0] -> maxBy { quality(it) }
                streamQualities[1] -> sortedBy { quality(it) }[size / 2]
                streamQualities[2] -> minBy { quality(it) }
                else -> null
            }
        }


        fun <T> List<T>.select(
            app: App, extensionId: String, quality: (T) -> Int,
        ): T {
            val extSettings =
                extensionPrefId(ExtensionType.MUSIC.name, extensionId).prefs(app.context)
            return select(app, extSettings, quality, "off")
                ?: select(app, app.settings, quality)
                ?: first()
        }

        fun getController(
            context: Application,
            block: (MediaController) -> Unit,
        ): () -> Unit {
            val sessionToken =
                SessionToken(context, ComponentName(context, PlayerService::class.java))
            val playerFuture = MediaController.Builder(context, sessionToken).buildAsync()
            context.listenFuture(playerFuture) { result ->
                val controller = result.getOrElse {
                    return@listenFuture it.printStackTrace()
                }
                block(controller)
            }
            return { MediaController.releaseFuture(playerFuture) }
        }

        fun getPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivityOpener::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
    }

    class MainActivityOpener : Activity() {
        override fun onStart() {
            super.onStart()
            finish()
            startActivity(Intent(this, getMainActivity()).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("fromNotification", true)
            })
        }
    }
}