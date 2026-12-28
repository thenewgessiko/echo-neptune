package dev.brahmkshatriya.echo.playback.audio

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Decoded PCM only. Each decoder owns its own delay/filter state; configuration
 * is one immutable shared snapshot so crossfade gain remains independent.
 */
@OptIn(UnstableApi::class)
internal class NeptuneAudioProcessor(
    private val state: NeptuneAudioLab.State
) : BaseAudioProcessor() {
    private var engine: Engine? = null

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        return if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT &&
            inputAudioFormat.channelCount in 1..8 && inputAudioFormat.sampleRate > 0
        ) inputAudioFormat else AudioFormat.NOT_SET
    }

    override fun onFlush() {
        // BaseAudioProcessor applies the pending format only on flush. Keep
        // using the old engine while Media3 drains the preceding stream.
        val format = inputAudioFormat
        engine = if (format.encoding == C.ENCODING_PCM_16BIT &&
            format.channelCount in 1..8 && format.sampleRate > 0
        ) Engine(format.sampleRate, format.channelCount, state.config) else null
    }

    override fun onReset() {
        engine = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        // Media3 routinely queues EMPTY_BUFFER while probing/draining the
        // pipeline. BaseAudioProcessor initially uses that same singleton
        // for its output; replaceOutputBuffer(0) would return the very input
        // object and ByteBuffer.put(inputBuffer) throws. No input means no
        // work: do not touch either buffer or advance the filter transition.
        if (!inputBuffer.hasRemaining()) return

        val active = engine
        val output = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.nativeOrder())
        inputBuffer.order(ByteOrder.nativeOrder())
        if (active == null) {
            output.put(inputBuffer)
        } else {
            val config = state.config
            active.update(config)
            if (active.isTransparent) output.put(inputBuffer)
            else {
                val hasStereoFrame = inputAudioFormat.channelCount == 2 && inputBuffer.remaining() >= 4
                active.process(inputBuffer, output)
                if (hasStereoFrame && config.localSpatialProcessing)
                    NeptuneAudioLab.markSpatialPcm(config, SystemClock.elapsedRealtime())
            }
        }
        output.flip()
    }

    private data class Coefficients(
        val b0: Double, val b1: Double, val b2: Double,
        val a1: Double, val a2: Double
    ) {
        fun magnitude(omega: Double): Double {
            val c1 = cos(omega)
            val s1 = sin(omega)
            val c2 = cos(2 * omega)
            val s2 = sin(2 * omega)
            val nr = b0 + b1 * c1 + b2 * c2
            val ni = b1 * s1 + b2 * s2
            val dr = 1 + a1 * c1 + a2 * c2
            val di = a1 * s1 + a2 * s2
            return sqrt((nr * nr + ni * ni) / (dr * dr + di * di).coerceAtLeast(1e-20))
        }
    }

    private fun coefficients(sampleRate: Int, frequency: Int, gain: Int): Coefficients {
        val a = 10.0.pow(gain / 40.0)
        val omega = 2.0 * Math.PI * frequency / sampleRate
        val alpha = sin(omega) / (2.0 * 1.4)
        val a0 = 1.0 + alpha / a
        val middle = -2.0 * cos(omega)
        return Coefficients((1 + alpha * a) / a0, middle / a0, (1 - alpha * a) / a0,
            middle / a0, (1 - alpha / a) / a0)
    }

    private class Filter(val c: Coefficients, channels: Int) {
        private val z1 = DoubleArray(channels)
        private val z2 = DoubleArray(channels)
        fun sample(channel: Int, input: Double): Double {
            val out = c.b0 * input + z1[channel]
            z1[channel] = c.b1 * input - c.a1 * out + z2[channel]
            z2[channel] = c.b2 * input - c.a2 * out
            return out
        }
    }

    private inner class Bank(rate: Int, val channels: Int, val config: NeptuneAudioLab.Config) {
        private val tuning = config.tuning
        private val filters = if (config.processing) {
            NeptuneAudioLab.frequencies.zip(tuning.bands).mapNotNull { (hz, gain) ->
                if (gain == 0 || hz >= rate * 0.45) null
                else Filter(coefficients(rate, hz, gain), channels)
            }.toTypedArray()
        } else emptyArray<Filter>()
        private val volume = if (!config.processing) 1.0 else {
            val preamp = 10.0.pow(tuning.preamp / 20.0)
            if (!tuning.autoHeadroom) preamp else {
                // Approximate the cascade's peak over a logarithmic frequency
                // grid, not the sum of all positive sliders. Leave a small margin.
                var peak = 1.0
                val upper = (rate * 0.49).coerceAtLeast(21.0)
                for (i in 0..160) {
                    val hz = 20.0 * (upper / 20.0).pow(i / 160.0)
                    val w = 2.0 * Math.PI * hz / rate
                    var response = 1.0
                    for (filter in filters) response *= filter.c.magnitude(w)
                    peak = maxOf(peak, response)
                }
                val maxGain = if (peak > 1.0001 || tuning.preamp > 0) 0.944 / peak else 1.0
                minOf(preamp, maxGain)
            }
        }
        val transparent = filters.isEmpty() && volume == 1.0

        fun sample(channel: Int, input: Double): Double {
            var out = input * volume
            for (filter in filters) out = filter.sample(channel, out)
            return out
        }
    }

    private inner class Engine(
        private val rate: Int, private val channels: Int, config: NeptuneAudioLab.Config
    ) {
        private val fadeFrames = (rate * 25 / 1000).coerceAtLeast(1)
        // Balance is its own gain stage, not a filter-bank rebuild. Rapid
        // slider movements immediately retarget a short click-free ramp.
        private fun balanceFor(c: NeptuneAudioLab.Config): Double =
            if (c.processing && channels == 2) c.tuning.balance / 100.0 else 0.0
        private fun toneOnly(c: NeptuneAudioLab.Config) =
            c.copy(tuning = c.tuning.copy(balance = 0,
                spatialMode = NeptuneAudioLab.SpatialMode.MUSIC, spatialIntensity = 60, spatialEnabled = false),
                compactSpeakers = false)
        private var balance = balanceFor(config)
        private var balanceTarget = balance
        private var balanceFrames = 0
        private var balanceStep = 0.0
        private var current = Bank(rate, channels, toneOnly(config))
        private var next: Bank? = null
        private var remaining = 0
        private val frame = DoubleArray(channels)
        private var limiterGain = 1.0
        private var requested = toneOnly(config)
        private var lastConfig = config
        private val spatial = if (channels == 2) NeptuneSpatialStage(rate, config) else null
        val isTransparent get() = current.transparent && next == null &&
            balance == 0.0 && balanceTarget == 0.0 && limiterGain >= 0.99999 &&
            (spatial == null || spatial.isTransparent)

        fun update(config: NeptuneAudioLab.Config) {
            if (lastConfig != config) {
                lastConfig = config
                spatial?.update(config)
                val pan = balanceFor(config)
                if (pan != balanceTarget) {
                    balanceTarget = pan
                    balanceFrames = fadeFrames
                    balanceStep = (balanceTarget - balance) / fadeFrames
                }
                requested = toneOnly(config)
            }
            if (next != null || current.config == requested) return
            val updated = Bank(rate, channels, requested)
            if (current.transparent && updated.transparent) {
                current = updated
                return
            }
            next = updated
            remaining = fadeFrames
        }

        fun process(input: ByteBuffer, output: ByteBuffer) {
            val frameBytes = channels * 2
            val release = 1.0 / (rate * 0.07).coerceAtLeast(1.0)
            while (input.remaining() >= frameBytes) {
                if (balanceFrames > 0) {
                    balance += balanceStep
                    if (--balanceFrames == 0) balance = balanceTarget
                }
                val left = if (balance > 0.0) (1.0 - balance).coerceIn(0.0, 1.0) else 1.0
                val right = if (balance < 0.0) (1.0 + balance).coerceIn(0.0, 1.0) else 1.0
                val target = next
                val blend = if (target == null) 0.0 else 1.0 - remaining.toDouble() / fadeFrames
                var peak = 0.0
                for (channel in 0 until channels) {
                    val x = input.getShort() / 32768.0
                    val a = current.sample(channel, x)
                    val y = if (target == null) a else a * (1.0 - blend) + target.sample(channel, x) * blend
                    frame[channel] = if (y.isFinite()) y else 0.0
                }
                // Spatial processing precedes balance: full L/R still mutes the
                // opposite output, even when reflections or crossfeed are on.
                spatial?.process(frame)
                for (channel in 0 until channels) {
                    val sideGain = if (channels == 2) {
                        if (channel == 0) left else right
                    } else 1.0
                    val y = frame[channel]
                    val safe = if (y.isFinite()) y * sideGain else 0.0
                    frame[channel] = safe
                    peak = maxOf(peak, kotlin.math.abs(safe))
                }
                val protect = spatial?.isTransparent == false ||
                    (target ?: current).config.let { it.processing && it.tuning.autoHeadroom }
                val wanted = if (protect && peak > 0.9999) 0.9999 / peak else 1.0
                limiterGain = if (wanted < limiterGain) wanted
                    else (limiterGain + release).coerceAtMost(wanted)
                for (channel in 0 until channels) {
                    output.putShort((frame[channel] * limiterGain * 32768.0)
                        .roundToInt().coerceIn(-32768, 32767).toShort())
                }
                if (target != null && --remaining == 0) {
                    current = target
                    next = null
                }
            }
            // Media3 supplies whole PCM frames; preserve a trailing partial
            // frame rather than throwing or creating samples on malformed input.
            if (input.hasRemaining()) output.put(input)
        }
    }
}
