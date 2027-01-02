@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.streamlah

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil

/**
 * The processor's decoder of video ([real]), behind the video chip where a video is larger than 1080p. A 4K file often says a little more
 * than the chip promises (its level, its size); ExoPlayer then gave it to the processor, which promises everything and drew a few
 * pictures a second. Where the chip knows the video's kind (its codec and profile), both now say it is more than they promise, and of two
 * equals ExoPlayer takes the first, the chip. On a television ([tv]) already from 1080p: its processor is far weaker than a phone's.
 * There an HEVC goes to any chip that plays HEVC, its profile listed or not: some boxes play 10-bit HEVC and don't list it, and their
 * processor plays it at a third of its speed (CloudStream gives a television's videos to the chip alone). Not H.264 in 10 bits: chips
 * take it and draw green. Should it fail after all, the next try is the processor's, as for any video ([nextAttempt]).
 */
class AfterTheChip(private val context: Context, real: Renderer, private val decoders: MediaCodecSelector, private val tv: Boolean) : ForwardingRenderer(real) {
    private val asked = real.capabilities
    private val own = object : RendererCapabilities {
        override fun getName() = asked.name
        override fun getTrackType() = asked.trackType
        override fun supportsMixedMimeTypeAdaptation() = asked.supportsMixedMimeTypeAdaptation()
        override fun setListener(listener: RendererCapabilities.Listener) = asked.setListener(listener)
        override fun clearListener() = asked.clearListener()
        override fun supportsFormat(format: Format): Int {
            val says = asked.supportsFormat(format)
            if (RendererCapabilities.getFormatSupport(says) != C.FORMAT_HANDLED || !larger(format.width, format.height, tv) || !chipKnows(format)) return says
            return RendererCapabilities.create(C.FORMAT_EXCEEDS_CAPABILITIES, RendererCapabilities.getAdaptiveSupport(says), RendererCapabilities.getTunnelingSupport(says))
        }
    }
    override fun getCapabilities(): RendererCapabilities = own

    private fun chipKnows(f: Format) = runCatching {
        // debug.streamlah 8192: any decoder of HEVC counts as a chip's, to try an emulator as a box whose chip doesn't list 10 bits.
        fun chips(it: MediaCodecInfo) = it.hardwareAccelerated || Probe.on(8192)
        MediaCodecUtil.getDecoderInfosSoftMatch(decoders, f, false, false).any { chips(it) && (tv && f.sampleMimeType == MimeTypes.VIDEO_H265 || it.isFormatFunctionallySupported(context, f)) }
    }.getOrDefault(false)
    companion object { fun larger(w: Int, h: Int, tv: Boolean = false) = w > 0 && h > 0 && w.toLong() * h > if (tv) 1280L * 736 else 1920L * 1088 }
}
