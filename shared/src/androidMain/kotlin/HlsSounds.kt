package com.streamlah

import android.net.Uri
import android.util.SparseArray
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.PesReader
import androidx.media3.extractor.ts.TsExtractor
import androidx.media3.extractor.ts.TsPayloadReader

/**
 * An HLS stream's pieces with all the sounds in them. Media3's HLS reader takes one sound of each kind from a piece and shows one
 * of them alone (Castle TV's films: five AAC sounds in every piece, and only Hindi to choose; mpv shows the five). A piece that has more is
 * read by [ManySounds]; every other one by Media3's own, as before. They come with the piece, so nothing is loaded twice.
 */
internal class HlsSounds : HlsExtractorFactory {
    private val own = DefaultHlsExtractorFactory()
    private var subtitles: SubtitleParser.Factory? = null
    private var parsing = true

    override fun createExtractor(uri: Uri, format: Format, muxedCaptionFormats: List<Format>?, timestampAdjuster: TimestampAdjuster, responseHeaders: Map<String, List<String>>, sniffingExtractorInput: ExtractorInput, playerId: PlayerId): HlsMediaChunkExtractor {
        val sounds = soundsAhead(sniffingExtractorInput)
        val s = subtitles
        if (sounds.size < 2 || s == null || !parsing) return own.createExtractor(uri, format, muxedCaptionFormats, timestampAdjuster, responseHeaders, sniffingExtractorInput, playerId)
        return ManySounds(leftOut(sounds), format, muxedCaptionFormats, timestampAdjuster, s)
    }

    /** The sounds the piece's programme names, looked at without taking anything from [input]. */
    private fun soundsAhead(input: ExtractorInput): List<PieceSound> {
        val b = ByteArray(LOOK); var n = 0
        try {
            while (n < LOOK) {
                val upTo = minOf(LOOK, n + STEP)
                while (n < upTo) { val got = input.peek(b, n, upTo - n); if (got == C.RESULT_END_OF_INPUT) break; n += got }
                // Not MPEG-TS, told as Media3 tells it: by its first packets.
                if ((0 until 188).none { i -> (0..4).all { k -> i + k * 188 < n && b[i + k * 188] == 0x47.toByte() } }) return emptyList()
                tsSounds(b.copyOf(n)).let { if (it.isNotEmpty()) return it }
                if (n < upTo) break
            }
            return emptyList()
        } finally { input.resetPeekPosition() }
    }

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): HlsExtractorFactory = apply { subtitles = subtitleParserFactory; own.setSubtitleParserFactory(subtitleParserFactory) }
    @androidx.annotation.OptIn(androidx.media3.common.util.ExperimentalApi::class)
    override fun experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction: Boolean): HlsExtractorFactory = apply { parsing = parseSubtitlesDuringExtraction; own.experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction) }
    @androidx.annotation.OptIn(androidx.media3.common.util.ExperimentalApi::class)
    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies: Int): HlsExtractorFactory = apply { own.experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies) }
    override fun getOutputTextFormat(sourceFormat: Format): Format = own.getOutputTextFormat(sourceFormat)

    private companion object { const val LOOK = 188 * 350; const val STEP = 188 * 20 }
}

/**
 * Media3's MPEG-TS reader, made as [DefaultHlsExtractorFactory] makes it, with the sounds it leaves out read beside its own.
 * Its HLS player keeps one track of the kind "sound" and throws away the rest, so the others are handed to it as a kind of its own
 * ([OTHER]): it keeps those by their number, and what they are it reads from their format.
 */
private class ManySounds(leftOut: List<PieceSound>, format: Format, captions: List<Format>?, private val clock: TimestampAdjuster, subtitles: SubtitleParser.Factory) : HlsMediaChunkExtractor {
    private val readers = DefaultTsPayloadReaderFactory(
        DefaultTsPayloadReaderFactory.FLAG_IGNORE_SPLICE_INFO_STREAM or
            (if (captions != null) DefaultTsPayloadReaderFactory.FLAG_OVERRIDE_CAPTION_DESCRIPTORS else 0) or
            (if (names(format, MimeTypes.AUDIO_AAC)) 0 else DefaultTsPayloadReaderFactory.FLAG_IGNORE_AAC_STREAM) or
            (if (names(format, MimeTypes.VIDEO_H264)) 0 else DefaultTsPayloadReaderFactory.FLAG_IGNORE_H264_STREAM),
        captions ?: listOf(Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_CEA608).build()))
    private fun names(f: Format, mime: String) = f.codecs.isNullOrEmpty() || MimeTypes.containsCodecsCorrespondingToMimeType(f.codecs, mime)

    private val others = leftOut.mapNotNull { s ->
        readers.createPayloadReader(s.type!!, TsPayloadReader.EsInfo(s.type, s.lang, s.audience.takeIf { it in 1..3 } ?: 0, null, ByteArray(0)))?.let { Other(s.pid, it) }
    }
    private val ts = TsExtractor(TsExtractor.MODE_HLS, 0, subtitles, clock, object : TsPayloadReader.Factory {
        override fun createInitialPayloadReaders() = SparseArray<TsPayloadReader>().also { a -> others.forEach { a.put(it.pid, it) } }
        override fun createPayloadReader(streamType: Int, esInfo: TsPayloadReader.EsInfo) = readers.createPayloadReader(streamType, esInfo)
    }, TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES)
    private val at = PositionHolder()
    private var tracks: Tracks? = null

    override fun init(extractorOutput: ExtractorOutput) { ts.init(Tracks(extractorOutput).also { tracks = it }) }
    override fun read(extractorInput: ExtractorInput): Boolean {
        if (ts.read(extractorInput, at) == Extractor.RESULT_CONTINUE) return true
        others.forEach { it.pieceEnded() }
        tracks?.pieceEnded()
        return false
    }
    override fun isPackedAudioExtractor() = false
    override fun isReusable() = true
    override fun recreate(): HlsMediaChunkExtractor = throw IllegalStateException("Reused, never made again")
    override fun onTruncatedSegmentParsed() = ts.seek(0, 0)

    /** A sound of [pid], read from when the piece's programme was: Media3's own tracks come first, so its sound stays the first. */
    private inner class Other(val pid: Int, private val reader: TsPayloadReader) : TsPayloadReader {
        private var ready = false
        fun begin(out: ExtractorOutput) { reader.init(clock, out, TsPayloadReader.TrackIdGenerator(BESIDE + pid, 0x2000)); ready = true }
        override fun init(timestampAdjuster: TimestampAdjuster, extractorOutput: ExtractorOutput, idGenerator: TsPayloadReader.TrackIdGenerator) = Unit
        override fun seek() = reader.seek()
        override fun consume(data: ParsableByteArray, flags: Int) { if (ready) reader.consume(data, flags) }
        /** Its last frames are given out at a piece's end, as the extractor does with its own readers. */
        fun pieceEnded() { if (ready && reader is PesReader && reader.canConsumeSynthesizedEmptyPusi(true)) reader.consume(ParsableByteArray(), TsPayloadReader.FLAG_PAYLOAD_UNIT_START_INDICATOR) }
    }

    private inner class Tracks(private val out: ExtractorOutput) : ExtractorOutput {
        private val given = mutableMapOf<Int, TrackOutput>()
        private val extra = mutableListOf<Told>()
        private var first: Int? = null
        private var ended = false
        override fun track(id: Int, type: Int): TrackOutput {
            if (type != C.TRACK_TYPE_AUDIO) return out.track(id, type)
            if (first == null) first = id
            if (first == id) return Told(out.track(id, type), first = true)
            // Numbered in their order, not by pid: the same sound of another size of the video goes on in the same track.
            return given.getOrPut(id) { Told(out.track(NUMBERS + given.size, OTHER)).also { extra += it } }
        }
        override fun endTracks() { if (!ended) { ended = true; others.forEach { it.begin(this) } }; out.endTracks() }
        override fun seekMap(seekMap: SeekMap) = out.seekMap(seekMap)
        /** The player waits for every track to say what it is: one named by the programme but not in the piece is one it can't play. */
        fun pieceEnded() = extra.forEach { if (!it.told) it.format(Format.Builder().setSampleMimeType("audio/x-none").build()) }
    }

    /** The [first] is the stream's own choice, as before: one of more channels among the others isn't played by itself. */
    private class Told(private val to: TrackOutput, private val first: Boolean = false) : TrackOutput {
        var told = false; private set
        override fun format(format: Format) { told = true; to.format(if (first) format.buildUpon().setSelectionFlags(format.selectionFlags or C.SELECTION_FLAG_DEFAULT).build() else format) }
        override fun durationUs(durationUs: Long) = to.durationUs(durationUs)
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int) = to.sampleData(input, length, allowEndOfInput, sampleDataPart)
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) = to.sampleData(data, length, sampleDataPart)
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) = to.sampleMetadata(timeUs, flags, size, offset, cryptoData)
    }

    private companion object { const val OTHER = C.TRACK_TYPE_CUSTOM_BASE + 1; const val NUMBERS = 1 shl 20; /** Media3 numbers its own tracks by their kind, which a pid can be as well. */ const val BESIDE = 1 shl 16 }
}
