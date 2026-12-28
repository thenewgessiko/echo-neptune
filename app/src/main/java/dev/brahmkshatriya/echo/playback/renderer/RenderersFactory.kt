package dev.brahmkshatriya.echo.playback.renderer

import android.content.Context
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import dev.brahmkshatriya.echo.playback.audio.NeptuneAudioLab
import dev.brahmkshatriya.echo.playback.audio.NeptuneAudioProcessor

@androidx.annotation.OptIn(UnstableApi::class)
internal class RenderersFactory(
    context: Context,
    private val audioLab: NeptuneAudioLab.State
) : DefaultRenderersFactory(context) {

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ) = run {
        val silenceSkippingAudioProcessor = SilenceSkippingAudioProcessor(
            2_000_000,
            (20_000 / 2_000_000).toFloat(),
            2_000_000,
            0,
            256,
        )

        DefaultAudioSink.Builder(context)
            // The custom EQ/balance and Sonic chain require PCM16. Avoid
            // DefaultAudioSink's float path, which skips the custom chain.
            .setEnableFloatOutput(false)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessorChain(
                DefaultAudioSink.DefaultAudioProcessorChain(
                    arrayOf<AudioProcessor>(NeptuneAudioProcessor(audioLab)),
                    silenceSkippingAudioProcessor, SonicAudioProcessor()
                )
            )
            .build()
    }
}