package dev.brahmkshatriya.echo.playback.audio

import kotlin.math.exp

/**
 * App-local stereo spatialization. No object audio, system effects, decoder
 * reconfiguration or channel remapping. Each deck owns its own history.
 * All controls ramp without reallocating filters or adding playback latency.
 */
internal class NeptuneSpatialStage(rate: Int, config: NeptuneAudioLab.Config) {
    private val sampleRate = rate.coerceIn(1, 384_000)
    private val rampFrames = (sampleRate * 40 / 1000).coerceAtLeast(1)
    private val tapA = (sampleRate * 11 / 1000).coerceAtLeast(1)
    private val tapB = (sampleRate * 19 / 1000).coerceAtLeast(tapA + 1)
    // Allocate only after Spatial Audio is used on this stream.
    private var delay: DoubleArray? = null
    private var pos = 0
    private val bassAlpha = 1.0 - exp(-2.0 * Math.PI * 180.0 / sampleRate)
    private val crossAlpha = 1.0 - exp(-2.0 * Math.PI * 750.0 / sampleRate)
    private var bassSide = 0.0
    private var crossSide = 0.0

    private class Params(val width: Double, val room: Double, val cross: Double) {
        val off: Boolean get() = width == 0.0 && room == 0.0 && cross == 0.0
    }

    private fun params(c: NeptuneAudioLab.Config): Params {
        val mode = c.tuning.spatialMode
        val strength = if (c.processing && c.tuning.spatialEnabled) c.tuning.spatialIntensity.coerceIn(0, 100) / 100.0 else 0.0
        return Params(mode.width * strength, mode.reflections * strength, mode.crossfeed * strength)
    }

    private var target = params(config)
    private var width = target.width
    private var room = target.room
    private var cross = target.cross
    private var widthStep = 0.0
    private var roomStep = 0.0
    private var crossStep = 0.0
    private var remaining = 0

    val isTransparent: Boolean get() = remaining == 0 && target.off

    fun update(config: NeptuneAudioLab.Config) {
        val next = params(config)
        if (next.width == target.width && next.room == target.room && next.cross == target.cross) return
        target = next
        widthStep = (target.width - width) / rampFrames
        roomStep = (target.room - room) / rampFrames
        crossStep = (target.cross - cross) / rampFrames
        remaining = rampFrames
    }

    fun process(frame: DoubleArray) {
        if (isTransparent) return
        if (remaining > 0) {
            width += widthStep
            room += roomStep
            cross += crossStep
            if (--remaining == 0) {
                width = target.width
                room = target.room
                cross = target.cross
                if (target.off) {
                    // Nothing from an earlier track or A/B comparison leaks
                    // into the next activation. Off is exactly dry.
                    delay = null
                    pos = 0
                    bassSide = 0.0
                    crossSide = 0.0
                    return
                }
            }
        }
        val l = frame[0]
        val r = frame[1]
        val mid = (l + r) * 0.5
        val side = (l - r) * 0.5
        bassSide += bassAlpha * (side - bassSide)
        crossSide += crossAlpha * (side - crossSide)

        // Keep low frequencies centered in their original stereo image.
        // Headphones mode reduces excessive low/mid channel separation.
        var outSide = side + width * (side - bassSide) - cross * crossSide

        // Two short, feed-forward early reflections add depth. Opposite
        // polarity in the two channels preserves the original mono fold-down.
        val history = delay ?: DoubleArray(tapB + 1).also {
            delay = it
            pos = 0
        }
        val a = if (pos >= tapA) pos - tapA else pos - tapA + history.size
        val b = if (pos >= tapB) pos - tapB else pos - tapB + history.size
        outSide += room * 0.5 * (history[a] - history[b])
        history[pos] = mid
        if (++pos == history.size) pos = 0

        // Moderate gain compensation; the existing shared peak limiter
        // follows this stage when Auto Headroom is on.
        val gain = 1.0 / (1.0 + width * 0.45 + room * 0.35)
        frame[0] = (mid + outSide) * gain
        frame[1] = (mid - outSide) * gain
    }
}
