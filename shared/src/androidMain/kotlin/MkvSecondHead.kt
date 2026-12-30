package com.streamlah

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.SubtitleParser

/** Media3's readers of files, its Matroska one following a second SeekHead to the file's index of times ([MkvHeads]). */
class Extractors(private val base: DefaultExtractorsFactory = DefaultExtractorsFactory()) : ExtractorsFactory {
    private fun follow(all: Array<Extractor>) = all.map { if (it.underlyingImplementation is MatroskaExtractor) SecondSeekHead(it) else it }.toTypedArray()
    override fun createExtractors(): Array<Extractor> = follow(base.createExtractors())
    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> = follow(base.createExtractors(uri, responseHeaders))
    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): ExtractorsFactory = apply { base.setSubtitleParserFactory(subtitleParserFactory) }
    @Deprecated("Media3's") @Suppress("DEPRECATION")
    override fun experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled: Boolean): ExtractorsFactory = apply { base.experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled) }
    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies: Int): ExtractorsFactory = apply { base.experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies) }
    override fun setParseHagcMetadata(parseHagcMetadata: Boolean): ExtractorsFactory = apply { base.setParseHagcMetadata(parseHagcMetadata) }
}

/**
 * Before Media3's Matroska reader reads a file from its start, the second SeekHead its first names is read, and what the
 * reader is given has the file's index named in the first: it then reads it at the file's end, as it does in other files, and
 * the file can be sought. Nothing changes for any other file.
 */
private class SecondSeekHead(private val inner: Extractor) : Extractor by inner {
    private enum class Step { Looking, Hopping, Passing }
    private var step = Step.Looking
    private var hop: MkvHeads.Hop? = null
    private var hops = 0
    private var patch: List<Pair<Long, ByteArray>> = emptyList()
    /**
     * Where the file was last asked to be read from. Media3 opens it there, but when that opening fails (a server's 429), it
     * tries again from where the input before had got to, which is the other end of a 20 GB file: what was read there was
     * taken for what comes at the place asked, and the film failed ("No valid varint length mask"). It is asked again.
     */
    private var asked = -1L

    override fun init(output: ExtractorOutput) = inner.init(PlainBase(output))
    override fun seek(position: Long, timeUs: Long) {
        asked = -1L
        // Opened again from elsewhere before it looked: as it is.
        if (step != Step.Passing && position != 0L) step = Step.Passing else if (step == Step.Hopping) step = Step.Looking
        inner.seek(position, timeUs)
    }
    override fun getUnderlyingImplementation(): Extractor = inner.underlyingImplementation

    private fun peek(input: ExtractorInput, most: Int): ByteArray {
        val b = ByteArray(most); var n = 0
        while (n < most) { val got = input.peek(b, n, most - n); if (got == C.RESULT_END_OF_INPUT) break; n += got }
        input.resetPeekPosition()
        return b.copyOf(n)
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (asked >= 0) {
            if (input.position != asked) { seekPosition.position = asked; return Extractor.RESULT_SEEK }
            asked = -1L
        }
        return reading(input, seekPosition).also { if (it == Extractor.RESULT_SEEK) asked = seekPosition.position }
    }

    private fun reading(input: ExtractorInput, seekPosition: PositionHolder): Int {
        when (step) {
            Step.Looking -> {
                if (input.position != 0L) step = Step.Passing
                else {
                    val found = runCatching { MkvHeads.hop(peek(input, 64 * 1024)) }.getOrNull()
                    // A second SeekHead beyond the file's end is no file's.
                    if (found == null || input.length != C.LENGTH_UNSET.toLong() && found.to >= input.length) step = Step.Passing
                    else { hop = found; hops = 0; step = Step.Hopping; seekPosition.position = found.to; return Extractor.RESULT_SEEK }
                }
            }
            Step.Hopping -> {
                val h = hop!!
                if (input.position == h.to) {
                    val second = peek(input, 4096)
                    patch = runCatching { MkvHeads.patch(h, second) }.getOrNull().orEmpty()
                    // A SeekHead naming yet another: that one is read too, a few at most.
                    val next = if (patch.isEmpty() && hops < 4) runCatching { MkvHeads.onward(h, second) }.getOrNull() else null
                    if (next != null && (input.length == C.LENGTH_UNSET.toLong() || next < input.length)) {
                        hop = h.copy(to = next); hops++
                        seekPosition.position = next
                        return Extractor.RESULT_SEEK
                    }
                }
                step = Step.Passing
                seekPosition.position = 0
                return Extractor.RESULT_SEEK
            }
            Step.Passing -> {}
        }
        return inner.read(if (patch.isEmpty()) input else Patched(input, patch), seekPosition)
    }
}

/** What is read or peeked from [input], changed where [patch] says. */
private class Patched(private val input: ExtractorInput, private val patch: List<Pair<Long, ByteArray>>) : ExtractorInput by input {
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val at = input.position
        return input.read(buffer, offset, length).also { MkvHeads.apply(patch, at, buffer, offset, it) }
    }
    override fun readFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
        val at = input.position
        return input.readFully(target, offset, length, allowEndOfInput).also { if (it) MkvHeads.apply(patch, at, target, offset, length) }
    }
    override fun readFully(target: ByteArray, offset: Int, length: Int) { readFully(target, offset, length, false) }
    override fun peek(target: ByteArray, offset: Int, length: Int): Int {
        val at = input.peekPosition
        return input.peek(target, offset, length).also { MkvHeads.apply(patch, at, target, offset, it) }
    }
    override fun peekFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
        val at = input.peekPosition
        return input.peekFully(target, offset, length, allowEndOfInput).also { if (it) MkvHeads.apply(patch, at, target, offset, length) }
    }
    override fun peekFully(target: ByteArray, offset: Int, length: Int) { peekFully(target, offset, length, false) }
}
