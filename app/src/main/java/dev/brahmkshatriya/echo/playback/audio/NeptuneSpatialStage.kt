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
    private val tapC = (sampleRate * 29 / 1000).coerceAtLeast(tapB + 1)
    private val earTap = (sampleRate * 43 / 100000).coerceAtLeast(1)
    private var reflectionLow = 0.0
    // Allocate only after Spatial Audio is used on this stream.
    private var delay: DoubleArray? = null
    private var pos = 0
    private val bassAlpha = 1.0 - exp(-2.0 * Math.PI * 180.0 / sampleRate)
    private val crossAlpha = 1.0 - exp(-2.0 * Math.PI * 750.0 / sampleRate)
    private var bassSide = 0.0
    private var crossSide = 0.0
    private val roomLowAlpha = 1.0 - exp(-2.0 * Math.PI * 320.0 / sampleRate)
    private val roomHighAlpha = 1.0 - exp(-2.0 * Math.PI * 3200.0 / sampleRate)
    private var roomLow = 0.0
    private var roomHigh = 0.0

    private class Params(val width: Double, val room: Double, val cross: Double,
        val centerRoom: Double, val speakerMix: Double, val standard: Double = 0.0) {
        val off: Boolean get() = width == 0.0 && room == 0.0 && cross == 0.0 && centerRoom == 0.0
    }

    private fun params(c: NeptuneAudioLab.Config): Params {
        val mode = c.tuning.spatialMode
        val strength = if (c.localSpatialProcessing) c.tuning.spatialIntensity.coerceIn(0, 100) / 100.0 else 0.0
        if (strength == 0.0) return Params(0.0, 0.0, 0.0, 0.0, 0.0)
        if (c.compactSpeakers) {
            // Small, close loudspeakers acoustically sum much of the side
            // signal. Supply stronger width plus band-limited common-mode
            // early reflections, with no feedback or synthetic bass boost.
            val (width, reflection, center) = when (mode) {
                NeptuneAudioLab.SpatialMode.MUSIC -> Triple(0.58, 0.23, 0.14)
                NeptuneAudioLab.SpatialMode.IMMERSIVE -> Triple(1.05, 0.42, 0.32)
                NeptuneAudioLab.SpatialMode.CINEMA -> Triple(0.76, 0.56, 0.44)
                else -> Triple(0.0, 0.0, 0.0)
            }
            return Params(width * strength, reflection * strength, 0.0, center * strength, strength)
        }
        // Keep fine control near zero and reach the full preset at 100%.
        val mix = strength * (0.75 + 0.25 * strength)
        return Params(mode.width * mix, mode.reflections * mix, mode.crossfeed * mix,
            0.0, 0.0, mix)
    }

    private var target = params(config)
    private var width = target.width
    private var room = target.room
    private var cross = target.cross
    private var centerRoom = target.centerRoom
    private var speakerMix = target.speakerMix
    private var standard = target.standard
    private var standardStep = 0.0
    private var centerStep = 0.0
    private var speakerStep = 0.0
    private var widthStep = 0.0
    private var roomStep = 0.0
    private var crossStep = 0.0
    private var remaining = 0

    val isTransparent: Boolean get() = remaining == 0 && target.off

    fun update(config: NeptuneAudioLab.Config) {
        val next = params(config)
        if (next.standard == target.standard &&
            next.width == target.width && next.room == target.room && next.cross == target.cross &&
            next.centerRoom == target.centerRoom && next.speakerMix == target.speakerMix) return
        target = next
        standardStep = (target.standard - standard) / rampFrames
        widthStep = (target.width - width) / rampFrames
        roomStep = (target.room - room) / rampFrames
        crossStep = (target.cross - cross) / rampFrames
        centerStep = (target.centerRoom - centerRoom) / rampFrames
        speakerStep = (target.speakerMix - speakerMix) / rampFrames
        remaining = rampFrames
    }

    fun process(frame: DoubleArray) {
        if (isTransparent) return
        if (remaining > 0) {
            standard += standardStep
            width += widthStep
            room += roomStep
            cross += crossStep
            centerRoom += centerStep
            speakerMix += speakerStep
            if (--remaining == 0) {
                standard = target.standard
                width = target.width
                room = target.room
                cross = target.cross
                centerRoom = target.centerRoom
                speakerMix = target.speakerMix
                if (target.off) {
                    // Nothing from an earlier track or A/B comparison leaks
                    // into the next activation. Off is exactly dry.
                    delay = null
                    pos = 0
                    reflectionLow = 0.0
                    bassSide = 0.0
                    crossSide = 0.0
                    roomLow = 0.0
                    roomHigh = 0.0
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

        // Preserve the original low-frequency stereo image.
        var outSide = side + width * (side - bassSide) - cross * crossSide

        // Opposite-polarity early reflections broaden the stereo image.
        // On integrated speakers only, a separate restrained common-mode
        // reflection remains audible even when the channels acoustically sum.
        val history = delay ?: DoubleArray(tapC + 1).also {
            delay = it
            pos = 0
        }
        val a = if (pos >= tapA) pos - tapA else pos - tapA + history.size
        val b = if (pos >= tapB) pos - tapB else pos - tapB + history.size
        val early = 0.5 * (history[a] - history[b])
        // Keep the direct vocal centered. Add a 0.43 ms differential
        // reflection to the sides only. The mono sum cancels this signal.
        val ear = if (pos >= earTap) pos - earTap else pos - earTap + history.size
        reflectionLow += roomLowAlpha * (early - reflectionLow)
        val standardFraction = standard / (standard + speakerMix).coerceAtLeast(1e-9)
        val detail = 0.32 * (mid - history[ear]) - reflectionLow
        outSide += room * early + detail * room * standardFraction
        var outMid = mid
        if (centerRoom > 0.0 || target.centerRoom > 0.0) {
            val c = if (pos >= tapC) pos - tapC else pos - tapC + history.size
            val reflected = 0.58 * history[a] + 0.28 * history[b] + 0.14 * history[c]
            roomLow += roomLowAlpha * (reflected - roomLow)
            val band = reflected - roomLow
            roomHigh += roomHighAlpha * (band - roomHigh)
            outMid += centerRoom * roomHigh
        } else {
            roomLow = 0.0
            roomHigh = 0.0
        }
        history[pos] = mid
        if (++pos == history.size) pos = 0

        // The shared stereo limiter follows this stage and balance.
        // Compact speakers need less attenuation to retain the direct vocal
        // while the limiter still catches peaks. Interpolate compensation
        // together with all parameters on route changes.
        val compactLoss = width * (0.45 - 0.15 * speakerMix) +
            room * (0.35 - 0.10 * speakerMix) + centerRoom * 0.30
        val standardLoss = width * 0.14 + room * 0.10
        val gain = 1.0 / (1.0 + compactLoss + standardFraction * (standardLoss - compactLoss))
        frame[0] = (outMid + outSide) * gain
        frame[1] = (outMid - outSide) * gain
    }
}
