package dev.brahmkshatriya.echo

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.*
import dev.brahmkshatriya.echo.extensions.ExtensionLoader
import dev.brahmkshatriya.echo.extensions.exceptions.AppException
import dev.brahmkshatriya.echo.playback.NeptuneDiagnostics
import dev.brahmkshatriya.echo.playback.audio.NeptuneAudioLab
import dev.brahmkshatriya.echo.utils.NeptuneUpdatePreferences
import java.util.ArrayDeque

/** Only fixed event codes and numeric measurements can enter the rolling history. */
internal object AppDiagnostics {
    enum class Event(val error: Boolean = false) {
        START, ONLINE, OFFLINE, EXTENSIONS, PLAYING, NOT_PLAYING, BUFFERING, BUFFER_END,
        STANDBY_CREATED, FADE_STARTED, FADE_DISCARDED, RETRY, RECOVERED, MEMORY_PRESSURE,
        APP_CURRENT, APP_AVAILABLE, EXT_CHECKED, EXT_UPDATED,
        APP_UPDATE_FAILED(true), EXT_UPDATE_FAILED(true), RATE_LIMIT(true),
        PLAYER_ERROR(true), EXTENSION_ERROR(true), IO_ERROR(true), TIMEOUT(true), OTHER_ERROR(true)
    }

    private val events = ArrayDeque<String>()
    private val errors = ArrayDeque<String>()
    private val counts = IntArray(Event.values().size)
    @Volatile var enabled = false
        private set
    @Volatile var generation = 0L
        private set
    private var start = 0L
    private var cpuStart = 0L
    private var waitStart = -1L
    private var waitMs = 0L
    private var appStatus = "unobserved"
    private var extStatus = "unobserved"
    private fun prefs(c: Context) = c.getSharedPreferences("neptune_dev_diagnostics", Context.MODE_PRIVATE)

    fun init(c: Context) {
        if (prefs(c).getBoolean("enabled", false)) begin(true)
    }

    fun configure(c: Context, active: Boolean) {
        prefs(c).edit().putBoolean("enabled", active).putLong("since", System.currentTimeMillis()).apply()
        begin(active)
    }

    @Synchronized private fun begin(active: Boolean) {
        generation++
        enabled = active
        events.clear()
        errors.clear()
        counts.fill(0)
        start = SystemClock.elapsedRealtime()
        cpuStart = android.os.Process.getElapsedCpuTime()
        waitStart = -1L
        waitMs = 0L
        appStatus = "unobserved"
        extStatus = "unobserved"
        if (active) record(Event.START)
    }

    fun failure(t: Throwable) {
        if (!enabled || t is java.util.concurrent.CancellationException) return
        record(when (t) {
            is AppException -> Event.EXTENSION_ERROR
            is java.net.SocketTimeoutException -> Event.TIMEOUT
            is java.io.IOException -> Event.IO_ERROR
            else -> Event.OTHER_ERROR
        })
    }

    @Synchronized fun record(e: Event, value: Long? = null) {
        if (!enabled) return
        val now = SystemClock.elapsedRealtime()
        counts[e.ordinal]++
        when (e) {
            Event.APP_CURRENT, Event.APP_AVAILABLE, Event.APP_UPDATE_FAILED -> appStatus = e.name
            Event.EXT_UPDATED, Event.EXT_CHECKED, Event.EXT_UPDATE_FAILED, Event.RATE_LIMIT -> extStatus = e.name
            Event.BUFFERING -> waitStart = now
            Event.BUFFER_END -> {
                if (waitStart >= 0) waitMs += now - waitStart
                waitStart = -1L
            }
            else -> Unit
        }
        val line = "+${now - start}ms ${e.name}" + (value?.let { " $it" } ?: "")
        if (events.size >= 200) events.removeFirst()
        events.addLast(line)
        if (e.error) {
            if (errors.size >= 30) errors.removeFirst()
            errors.addLast(line)
        }
    }

    // Main thread, like the audio service. Snapshot only live audio values.
    fun playback(c: Context): String {
        val audio = NeptuneDiagnostics.session
        val selected = NeptuneAudioLab.resolve(c)
        val cfg = selected.config
        val t = cfg.tuning
        return buildString {
            appendLine("Playback Engine | service=${audio.running} decks=${audio.decks} preloadMs=${audio.preloadMs}")
            appendLine("Audio Lab | profile=${selected.profile} enabled=${cfg.enabled} bypass=${cfg.bypass}")
            appendLine("EQ dB=${t.bands} preamp=${t.preamp} balance=${t.balance} headroom=${t.autoHeadroom}")
            appendLine("Spatial Audio | enabled=${cfg.spatialActive} mode=${t.spatialMode} intensity=${t.spatialIntensity}% recentPCM=${audio.running && NeptuneAudioLab.recentSpatialPcm(cfg)}")
        }
    }

    @Synchronized private fun history(): String = buildString {
        val now = SystemClock.elapsedRealtime()
        fun count(e: Event) = counts[e.ordinal]
        appendLine("Session ms: ${now - start} | Process CPU ms: ${android.os.Process.getElapsedCpuTime() - cpuStart}")
        appendLine("Updates | app=$appStatus extensions=$extStatus (numeric check durations in ms)")
        appendLine("Buffering incl. startup/seeks: ${count(Event.BUFFERING)} | ms: ${waitMs + if (waitStart >= 0) now - waitStart else 0L}")
        appendLine("Crossfade created/started/discarded: ${count(Event.STANDBY_CREATED)}/${count(Event.FADE_STARTED)}/${count(Event.FADE_DISCARDED)}")
        appendLine("Smart Recovery attempts/stable 10s: ${count(Event.RETRY)}/${count(Event.RECOVERED)}")
        appendLine("Errors by category (events can overlap)")
        Event.values().filter { it.error }.forEach { appendLine("${it.name}: ${count(it)}") }
        appendLine("Recent significant errors (${errors.size}/30)")
        errors.forEach { appendLine(it) }
        appendLine("Recent events (${events.size}/200)")
        events.forEach { appendLine(it) }
    }

    // IO dispatcher, only on an explicit report request.
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun report(c: Context, loader: ExtensionLoader, audio: String): String = buildString {
        appendLine("Echo Neptune Diagnostic Report ${BuildConfig.VERSION_NAME}")
        appendLine("Android API ${Build.VERSION.SDK_INT} | ${Build.MODEL} | ${Build.SUPPORTED_ABIS.firstOrNull()}")
        val runtime = Runtime.getRuntime()
        val am = c.getSystemService(ActivityManager::class.java)
        val mem = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mem)
        val mb = 1048576L
        appendLine("Device uptime ms: ${SystemClock.elapsedRealtime()} | CPU cores: ${runtime.availableProcessors()}")
        appendLine("Heap used/max MiB: ${(runtime.totalMemory()-runtime.freeMemory())/mb}/${runtime.maxMemory()/mb}")
        appendLine("System RAM available/total MiB: ${mem.availMem/mb}/${mem.totalMem/mb}")
        appendLine("Playback cache MiB: ${loader.cache.cacheSpace/mb} | Free disk MiB: ${c.cacheDir.usableSpace/mb}")
        val battery = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 0) ?: 0
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val percent = if (scale > 0 && level >= 0) "${100 * level / scale}%" else "unknown"
        val temp = battery?.takeIf { it.hasExtra(BatteryManager.EXTRA_TEMPERATURE) }
            ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.div(10.0)
        appendLine("Battery: $percent | Celsius: ${temp ?: "unknown"} | Power saver: ${c.getSystemService(PowerManager::class.java)?.isPowerSaveMode}")
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val net = cm?.let { it.getNetworkCapabilities(it.activeNetwork) }
        val kind = when {
            net == null -> "offline/unknown"
            net.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            net.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            net.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            net.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "other"
        }
        appendLine("Network: $kind | Validated: ${net?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)}")
        val list = loader.all.value
        appendLine("Extensions registered/enabled: ${list.size}/${list.count { it.isEnabled }}")
        appendLine("Music=${loader.music.value.size} Lyrics=${loader.lyrics.value.size} Tracker=${loader.tracker.value.size} Misc=${loader.misc.value.size}")
        appendLine("Auto updates app=${NeptuneUpdatePreferences.appEnabled(c)} extensions=${NeptuneUpdatePreferences.extensionsEnabled(c)}")
        val exits = if (Build.VERSION.SDK_INT >= 30) runCatching {
            val since = prefs(c).getLong("since", Long.MAX_VALUE)
            val recent = am?.getHistoricalProcessExitReasons(null, 0, 30) ?: return@runCatching "unavailable"
            val relevant = recent.filter { it.timestamp >= since }
            val crashes = relevant.count { it.reason == ApplicationExitInfo.REASON_CRASH || it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE }
            "crashes=$crashes ANR=${relevant.count { it.reason == ApplicationExitInfo.REASON_ANR }}"
        }.getOrDefault("unavailable") else "requires Android 11"
        appendLine("OS exits since enable/reset (last 30): $exits")
        append(audio)
        append(history())
    }
}
