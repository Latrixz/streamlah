// Media3's package: a subtitle file that is loaded only once it is chosen (enableLazyLoadingWithSingleTrack) is made only from there.
package androidx.media3.exoplayer.source

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.SubtitleExtractor
import androidx.media3.extractor.text.SubtitleParser
import com.streamlah.HlsSounds

/**
 * What the player opens, as Media3's [DefaultMediaSourceFactory] makes it, but for HLS: that is read with all its sounds
 * ([HlsSounds]), which Media3's gives no way to ask for. The subtitle files beside an HLS stream are put together with it here just
 * as Media3 does, in the same order and with the same names.
 */
internal class AllSounds(private val data: DataSource.Factory, extractors: ExtractorsFactory, private val parsers: SubtitleParser.Factory) : MediaSource.Factory {
    private val own = DefaultMediaSourceFactory(data, extractors).setSubtitleParserFactory(parsers)
    private val hls = HlsMediaSource.Factory(data).setExtractorFactory(HlsSounds()).setSubtitleParserFactory(parsers)

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val c = mediaItem.localConfiguration ?: return own.createMediaSource(mediaItem)
        val files = c.subtitleConfigurations.map { s ->
            Format.Builder().setSampleMimeType(s.mimeType).setLanguage(s.language).setSelectionFlags(s.selectionFlags).setRoleFlags(s.roleFlags).setLabel(s.label).setId(s.id).build() to s.uri
        }
        if (Util.inferContentTypeForUriAndMimeType(c.uri, c.mimeType) != C.CONTENT_TYPE_HLS || files.any { (f, _) -> !parsers.supportsFormat(f) }) return own.createMediaSource(mediaItem)
        val video = hls.createMediaSource(mediaItem)
        if (files.isEmpty()) return video
        return MergingMediaSource(video, *files.map { (f, uri) ->
            ProgressiveMediaSource.Factory(data, ExtractorsFactory { arrayOf(SubtitleExtractor(parsers.create(f), null)) })
                .enableLazyLoadingWithSingleTrack(SubtitleExtractor.TRACK_ID, f.buildUpon().setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES).setCodecs(f.sampleMimeType).setCueReplacementBehavior(parsers.getCueReplacementBehavior(f)).build())
                .createMediaSource(MediaItem.fromUri(uri.toString()))
        }.toTypedArray())
    }
    override fun getSupportedTypes(): IntArray = own.supportedTypes
    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory = apply { own.setDrmSessionManagerProvider(drmSessionManagerProvider); hls.setDrmSessionManagerProvider(drmSessionManagerProvider) }
    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory = apply { own.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy); hls.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy) }
}
