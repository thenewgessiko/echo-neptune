package dev.brahmkshatriya.echo.playback

import dev.brahmkshatriya.echo.AppDiagnostics
import dev.brahmkshatriya.echo.AppDiagnostics.Event as DevEvent
import android.os.SystemClock
import dev.brahmkshatriya.echo.playback.audio.NeptuneAudioLab

/** Main-thread counters only. No queue, exception text, URLs or device identifiers. */
internal class NeptuneDiagnostics {
    companion object {
        var session = NeptuneDiagnostics()
    }

    private val start = SystemClock.elapsedRealtime()
    var running = false
    var decks = 0
    var errors = 0
    var lastErrorCode = 0
    var retries = 0
    var stable = 0
    var prepared = 0
    var promoted = 0
    var discarded = 0
    var trims = 0
    var lowRam = false
    var powerSave = false
    var preloadMs = 0L
    var cacheMiB = -1L
    var freeMiB = -1L
    var cacheLimitMiB = 0
    private var waitingSince = -1L
    private var waits = 0
    private var waited = 0L

    fun buffering(active: Boolean) {
        if (active == (waitingSince >= 0)) return
        val now = SystemClock.elapsedRealtime()
        if (active) {
            waits++
            AppDiagnostics.record(DevEvent.BUFFERING)
            waitingSince = now
        } else {
            waited += now - waitingSince
            AppDiagnostics.record(DevEvent.BUFFER_END)
            waitingSince = -1L
        }
    }

    fun report(selection: NeptuneAudioLab.Selection): String = buildString {
        val c = selection.config
        val t = c.tuning
        val now = SystemClock.elapsedRealtime()
        val runtime = Runtime.getRuntime()
        val heap = (runtime.totalMemory() - runtime.freeMemory()) / 1048576
        val total = waited + if (waitingSince >= 0) now - waitingSince else 0L
        appendLine("Echo Neptune v3.0.11-dev.6 | Playback diagnostics")
        appendLine("Service active: $running | Local decks: $decks")
        appendLine("Heap MiB used/max: $heap/${runtime.maxMemory() / 1048576}")
        if (running) appendLine("Service uptime (s): ${(now - start) / 1000}")
        appendLine("Low RAM device: $lowRam | Memory warnings: $trims")
        appendLine("Power saver (last sample): $powerSave | Playlist preload target (ms): $preloadMs")
        if (cacheMiB >= 0) appendLine("Cache sample MiB: $cacheMiB | Free disk MiB: $freeMiB")
        if (cacheLimitMiB > 0) appendLine("Configured cache MiB: $cacheLimitMiB")
        appendLine("Local buffering incl. startup/seeks: $waits | Total ms: $total")
        appendLine("Local player errors: $errors | Last code: $lastErrorCode")
        appendLine("Recovery attempts: $retries | Stable for 10s: $stable")
        appendLine("Crossfade standby created/promoted/discarded: $prepared/$promoted/$discarded")
        appendLine("Profile: ${selection.profile} | Lab: ${c.enabled} | Bypass: ${c.bypass}")
        appendLine("EQ dB: ${t.bands} | Preamp: ${t.preamp} | Balance: ${t.balance}")
        appendLine("Auto headroom: ${t.autoHeadroom} | Spatial enabled: ${c.spatialActive}")
        appendLine("Spatial: ${t.spatialMode} ${t.spatialIntensity}% | Compact: ${c.compactSpeakers}")
        append("Recent stereo DSP: ${running && NeptuneAudioLab.recentSpatialPcm(c)}")
    }
}
