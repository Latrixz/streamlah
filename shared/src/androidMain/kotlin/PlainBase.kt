@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.streamlah

import android.media.MediaCodecInfo.CodecProfileLevel
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.TrackOutput

/**
 * A 4K Blu-ray's own video (a remux's) is Dolby Vision profile 7: an HDR10 picture in HEVC, with a second layer few devices can use. Media3
 * goes back to plain HEVC for profiles 4 and 8 but not for 7, so where the device has no decoder of it there was no picture at all. Said to be
 * what its base is, its HDR10 picture plays; a decoder passes over the second layer's pieces, which HEVC leaves unspecified.
 */
class PlainBase(output: ExtractorOutput) : ForwardingExtractorOutput(output) {
    override fun track(id: Int, type: Int): TrackOutput = super.track(id, type).let { if (type != C.TRACK_TYPE_VIDEO) it else object : ForwardingTrackOutput(it) {
        override fun format(format: Format) = super.format(if (isBluRayVision(format) && !decodesIt) asBase(format) else format)
    } }

    companion object {
        /** "dvhe.07.06": the profile is its second part. */
        fun isBluRayVision(f: Format) = f.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION && f.codecs?.split('.')?.getOrNull(1)?.toIntOrNull() == 7
        /** The base of such a disc's video is always HEVC of 10 bits (Main 10), up to 4K at 30 a second (level 5.1). */
        fun asBase(f: Format): Format = f.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).setCodecs("hvc1.2.4.L153.B0").build()
        private val decodesIt by lazy { runCatching {
            MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, false, false).any { d -> d.profileLevels.any { it.profile == CodecProfileLevel.DolbyVisionProfileDvheDtb } }
        }.getOrDefault(false) }
    }
}
