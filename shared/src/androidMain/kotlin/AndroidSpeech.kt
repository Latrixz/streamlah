package com.streamlah

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.source.MediaSource
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import kotlinx.coroutines.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The player's sound on its way out, heard by [ear] as it is (subtitles timed by speech); it plays on untouched. Each piece once,
 * at its moment in the video: its time less where the stream was placed on the player's own line ([setOutputStreamOffsetUs]).
 * [quiet]: nothing is played at all, each piece is taken at once and the clock goes by what was taken, so a player with this
 * alone runs as fast as it can decode.
 */
@OptIn(UnstableApi::class)
internal class HearingSink(inner: AudioSink, private val ear: () -> Ear?, private val quiet: Boolean = false) : ForwardingAudioSink(inner) {
    private var format: Format? = null
    private var offsetUs = 0L
    private var lastUs = Long.MIN_VALUE
    @Volatile private var endUs = AudioSink.CURRENT_POSITION_NOT_SET
    @Volatile private var ended = false

    override fun configure(config: AudioSink.AudioSinkConfig) {
        format = config.format
        if (!quiet) super.configure(config)
    }
    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) { offsetUs = outputStreamOffsetUs; super.setOutputStreamOffsetUs(outputStreamOffsetUs) }
    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val f = format
        // One given again (the sink was full) was heard already.
        if (presentationTimeUs != lastUs && f != null) {
            lastUs = presentationTimeUs
            ear()?.let { e -> runCatching { hear(e, f, buffer, presentationTimeUs - offsetUs) } }
        }
        if (!quiet) return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        val frames = f?.let { frames(it, buffer.remaining()) } ?: 0
        endUs = presentationTimeUs + if (f != null && f.sampleRate > 0) frames * 1_000_000L / f.sampleRate else 0
        buffer.position(buffer.limit())
        return true
    }
    private fun frames(f: Format, bytes: Int) = bytes / (f.channelCount.coerceAtLeast(1) * if (f.pcmEncoding == C.ENCODING_PCM_FLOAT) 4 else 2)
    private fun hear(e: Ear, f: Format, buffer: ByteBuffer, atUs: Long) {
        val b = buffer.duplicate().order(ByteOrder.nativeOrder())
        val channels = f.channelCount.coerceAtLeast(1)
        when (f.pcmEncoding) {
            C.ENCODING_PCM_16BIT -> { val s = b.asShortBuffer(); val a = ShortArray(s.remaining()); s.get(a); e.hear16(a, a.size / channels, channels, f.sampleRate, atUs) }
            C.ENCODING_PCM_FLOAT -> { val s = b.asFloatBuffer(); val a = FloatArray(s.remaining()); s.get(a); e.hearFloat(a, a.size / channels, channels, f.sampleRate, atUs) }
        }
    }

    // Quiet: what the codec decodes to is all it takes, and its clock is what it took.
    override fun getFormatSupport(format: Format) = if (!quiet) super.getFormatSupport(format) else if (format.sampleMimeType == MimeTypes.AUDIO_RAW && (format.pcmEncoding == C.ENCODING_PCM_16BIT || format.pcmEncoding == C.ENCODING_PCM_FLOAT)) AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY else AudioSink.SINK_FORMAT_UNSUPPORTED
    override fun supportsFormat(format: Format) = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED
    override fun getCurrentPositionUs(sourceEnded: Boolean) = if (quiet) endUs else super.getCurrentPositionUs(sourceEnded)
    override fun playToEndOfStream() { if (quiet) ended = true else super.playToEndOfStream() }
    override fun isEnded() = if (quiet) ended else super.isEnded()
    // Quiet, what was taken is still "playing" for the player: else it decodes all that is loaded, waits as if starved, and as its clock
    // stands still, loads no more (the most it keeps ahead is reached).
    override fun hasPendingData() = if (quiet) endUs != AudioSink.CURRENT_POSITION_NOT_SET else super.hasPendingData()
    override fun flush() { lastUs = Long.MIN_VALUE; endUs = AudioSink.CURRENT_POSITION_NOT_SET; ended = false; if (!quiet) super.flush() }
    override fun reset() { flush(); if (!quiet) super.reset() }
}

/**
 * The sound of [source] from [fromMs] to [toMs], read as fast as it decodes by a player of its own that plays nothing (no picture,
 * no subtitles, no sound out), into [ear]. False where it failed or didn't get there.
 */
@OptIn(UnstableApi::class)
internal suspend fun hearQuietly(context: Context, source: MediaSource, fromMs: Long, toMs: Long, ear: Ear): Boolean = withContext(Dispatchers.Main) {
    val renderers = object : NextRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            HearingSink(DefaultAudioSink.Builder(context).build(), { ear }, quiet = true)
        override fun buildVideoRenderers(context: Context, extensionRendererMode: Int, mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector, enableDecoderFallback: Boolean, eventHandler: android.os.Handler, eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener, allowedVideoJoiningTimeMs: Long, out: java.util.ArrayList<Renderer>) {}
        override fun buildTextRenderers(context: Context, output: androidx.media3.exoplayer.text.TextOutput, outputLooper: android.os.Looper, extensionRendererMode: Int, out: java.util.ArrayList<Renderer>) {}
        override fun buildMetadataRenderers(context: Context, output: androidx.media3.exoplayer.metadata.MetadataOutput, outputLooper: android.os.Looper, extensionRendererMode: Int, out: java.util.ArrayList<Renderer>) {}
        override fun buildCameraMotionRenderers(context: Context, extensionRendererMode: Int, out: java.util.ArrayList<Renderer>) {}
        override fun buildImageRenderers(out: java.util.ArrayList<Renderer>) {}
        override fun buildMiscellaneousRenderers(context: Context, eventHandler: android.os.Handler, extensionRendererMode: Int, out: java.util.ArrayList<Renderer>) {}
    }.apply { setEnableDecoderFallback(true); setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON) }
    // The smallest size of a stream that has several: its sound is the same.
    val meter = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(context).setInitialBitrateEstimate(1L).build()
    val exo = ExoPlayer.Builder(context, renderers).setBandwidthMeter(meter).build()
    var failed = false
    exo.addListener(object : androidx.media3.common.Player.Listener {
        override fun onPlayerError(error: androidx.media3.common.PlaybackException) { failed = true }
    })
    try {
        exo.setMediaSource(source, fromMs); exo.volume = 0f; exo.prepare(); exo.playWhenReady = true
        while (!failed && exo.playbackState != androidx.media3.common.Player.STATE_ENDED && exo.currentPosition < toMs) delay(100)
        !failed && exo.currentPosition > fromMs
    } finally { exo.release() }
}
