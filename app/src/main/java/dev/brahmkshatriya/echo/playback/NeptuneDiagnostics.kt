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
        appendLine("Playback Engine | service=$running decks=$decks preloadMs=$preloadMs")
        if (running) {
            appendLine("Service uptime (s): ${(now - start) / 1000} | Low RAM device: $lowRam")
            appendLine("Power saver (last sample): $powerSave | Configured cache MiB: $cacheLimitMiB")
            if (cacheMiB >= 0) appendLine("Cache sample MiB: $cacheMiB | Free disk MiB: $freeMiB")
        }
        appendLine("Audio Lab | profile=${selection.profile} enabled=${c.enabled} bypass=${c.bypass}")
        appendLine("EQ dB=${t.bands} preamp=${t.preamp} balance=${t.balance} headroom=${t.autoHeadroom}")
        appendLine("Spatial Audio | enabled=${c.spatialActive} mode=${t.spatialMode} intensity=${t.spatialIntensity}% compact=${c.compactSpeakers} recentPCM=${running && NeptuneAudioLab.recentSpatialPcm(c)}")
    }
}
