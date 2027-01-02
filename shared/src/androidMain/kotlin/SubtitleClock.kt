package com.streamlah

import android.text.SpannableStringBuilder
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.RendererConfiguration
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import java.util.TreeMap

/**
 * Media3's subtitles on a clock of their own, [delayUs] behind the picture's (later is positive).
 *
 * A stream of subtitles is read once, forward, from where the picture is: after a seek it starts there, so lines
 * shown late by ten seconds that began in the ten seconds before it were never read again, and nothing showed for
 * ten seconds (Fallingsky, Discord "Subtitles disappearing"); timing made later while playing did the same.
 * The lines read are kept ([Remembered]) and given again from where the subtitles' clock now is.
 */
@OptIn(UnstableApi::class)
internal class SubtitleClock(output: TextOutput, looper: android.os.Looper, private val delayUs: () -> Long) :
    ForwardingRenderer(TextRenderer(StackedLines(output), looper)) {
    private var stream: Remembered? = null
    private var offsetUs = 0L
    private var lastDelayUs = 0L

    override fun enable(configuration: RendererConfiguration, formats: Array<out Format>, stream: SampleStream, positionUs: Long, joining: Boolean, mayRenderStartOfStream: Boolean, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaSource.MediaPeriodId) {
        val own = Remembered(stream); this.stream = own; this.offsetUs = offsetUs; lastDelayUs = delayUs()
        super.enable(configuration, formats, own, positionUs, joining, mayRenderStartOfStream, startPositionUs, offsetUs, mediaPeriodId)
        if (lastDelayUs > 0) own.again(positionUs - offsetUs - lastDelayUs)
    }
    override fun replaceStream(formats: Array<out Format>, stream: SampleStream, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaSource.MediaPeriodId) {
        val own = Remembered(stream); this.stream = own; this.offsetUs = offsetUs
        super.replaceStream(formats, own, startPositionUs, offsetUs, mediaPeriodId)
    }
    // The player knows the stream it gave, not this one around it.
    override fun getStream(): SampleStream? = super.getStream().let { (it as? Remembered)?.inner ?: it }
    override fun disable() { stream = null; super.disable() }

    override fun resetPosition(positionUs: Long, sampleStreamIsResetToKeyFrame: Boolean) {
        super.resetPosition(positionUs, sampleStreamIsResetToKeyFrame)
        val late = delayUs()
        if (late > 0) stream?.again(positionUs - offsetUs - late)
    }

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        val late = delayUs()
        // Made later: the subtitles' clock goes back, to lines already read.
        if (late > lastDelayUs) stream?.again(positionUs - offsetUs - late)
        lastDelayUs = late
        super.render(positionUs - late, elapsedRealtimeUs)
    }

    /** One line read: its time in the stream and its cues, as Media3 wrote them. */
    private class Sample(val timeUs: Long, val data: ByteArray)

    /** The stream, keeping what is read from it ([kept], up to [MOST] bytes) and giving it again ([again]) in its place among the rest. */
    class Remembered(val inner: SampleStream) : SampleStream {
        private val kept = TreeMap<Long, MutableList<Sample>>()
        private var bytes = 0L
        private val replay = ArrayDeque<Sample>()

        /** From [fromUs] on (a stream's time), less a while for a long line begun before it. */
        fun again(fromUs: Long) {
            replay.clear()
            kept.tailMap(fromUs - MARGIN_US).values.forEach { replay.addAll(it) }
        }

        override fun isReady() = replay.isNotEmpty() || inner.isReady()
        override fun maybeThrowError() = inner.maybeThrowError()
        override fun skipData(positionUs: Long) = inner.skipData(positionUs)
        override fun getFlags() = inner.flags

        override fun readData(formatHolder: FormatHolder, buffer: DecoderInputBuffer, readFlags: Int): Int {
            if (readFlags and SampleStream.FLAG_REQUIRE_FORMAT != 0) return inner.readData(formatHolder, buffer, readFlags)
            while (true) {
                val head = replay.firstOrNull() ?: return read(formatHolder, buffer, readFlags)
                val r = inner.readData(formatHolder, buffer, SampleStream.FLAG_PEEK or SampleStream.FLAG_OMIT_SAMPLE_DATA)
                if (r == C.RESULT_FORMAT_READ) return r
                val innerAt = if (r == C.RESULT_BUFFER_READ && !buffer.isEndOfStream) buffer.timeUs else Long.MAX_VALUE
                buffer.clear()
                when {
                    innerAt < head.timeUs -> return read(formatHolder, buffer, readFlags)
                    // The same line again from the stream: given once, from here.
                    innerAt == head.timeUs -> { inner.readData(formatHolder, buffer, SampleStream.FLAG_OMIT_SAMPLE_DATA); buffer.clear() }
                    else -> {
                        buffer.timeUs = head.timeUs
                        buffer.setFlags(C.BUFFER_FLAG_KEY_FRAME)
                        if (readFlags and SampleStream.FLAG_OMIT_SAMPLE_DATA == 0) { buffer.ensureSpaceForWrite(head.data.size); buffer.data!!.put(head.data) }
                        if (readFlags and SampleStream.FLAG_PEEK == 0) replay.removeFirst()
                        return C.RESULT_BUFFER_READ
                    }
                }
            }
        }

        private fun read(formatHolder: FormatHolder, buffer: DecoderInputBuffer, readFlags: Int): Int {
            val r = inner.readData(formatHolder, buffer, readFlags)
            val whole = readFlags and (SampleStream.FLAG_PEEK or SampleStream.FLAG_OMIT_SAMPLE_DATA) == 0
            if (r == C.RESULT_BUFFER_READ && whole && !buffer.isEndOfStream) buffer.data?.let { keep(buffer.timeUs, it) }
            return r
        }

        private fun keep(timeUs: Long, data: java.nio.ByteBuffer) {
            val d = data.duplicate().apply { flip() }
            val b = ByteArray(d.remaining()).also { d.get(it) }
            val at = kept.getOrPut(timeUs) { mutableListOf() }
            if (at.any { it.data.contentEquals(b) }) return
            at += Sample(timeUs, b); bytes += b.size
            // Pictures of lines (PGS) are large: the oldest go first.
            while (bytes > MOST && kept.size > 1) kept.pollFirstEntry()?.value?.forEach { bytes -= it.data.size }
        }

        companion object {
            const val MARGIN_US = 10_000_000L
            const val MOST = 8L * 1024 * 1024
        }
    }
}

/**
 * Lines shown at once at the bottom are drawn as one, stacked, where the person set the bottom.
 * Media3 numbers them up from the very bottom (-1, -2…) a line's height apart, but the bottom one is moved up to the
 * person's place ([ReadingFactory]) and a line of two rows is taller than that: a sign's line came over the words
 * spoken (Fallingsky's screenshots). SubRip's lines at once all sat in the same place.
 */
@OptIn(UnstableApi::class)
internal class StackedLines(private val output: TextOutput) : TextOutput {
    override fun onCues(cueGroup: CueGroup) = output.onCues(CueGroup(stackedLines(bareLines(cueGroup.cues)), cueGroup.presentationTimeUs))
    @Deprecated("Media3's own") @Suppress("DEPRECATION")
    override fun onCues(cues: List<Cue>) = output.onCues(stackedLines(bareLines(cues)))
}

/** What is heard and who speaks left out of the lines ([SubtitleLook.noSounds]), from the next line on when it is changed. */
@Volatile internal var soundsHidden = false

/** [cues] without them, their looks kept; a line that was nothing else isn't shown. */
@OptIn(UnstableApi::class)
internal fun bareLines(cues: List<Cue>): List<Cue> = if (!soundsHidden) cues else cues.mapNotNull { c ->
    val parts = c.text?.let { soundParts(it.toString()) }.orEmpty()
    if (parts.isEmpty()) return@mapNotNull c
    val left = SpannableStringBuilder(c.text).apply { parts.asReversed().forEach { delete(it.first, it.last + 1) } }
    if (left.isBlank()) null else c.buildUpon().setText(left).build()
}

/** A line at the bottom: one with no place of its own, numbered up from the bottom, or SSA's bottom middle; its row, -1 the lowest. */
@OptIn(UnstableApi::class)
private fun bottomRow(c: Cue): Float? = when {
    c.bitmap != null || c.verticalType != Cue.TYPE_UNSET || c.text.isNullOrBlank() -> null
    c.line == Cue.DIMEN_UNSET -> -1f
    c.lineType == Cue.LINE_TYPE_NUMBER && c.line < 0 -> c.line
    c.lineType == Cue.LINE_TYPE_FRACTION && c.line == 0.95f && c.lineAnchor == Cue.ANCHOR_TYPE_END && c.position == 0.5f -> -1f
    else -> null
}

@OptIn(UnstableApi::class)
internal fun stackedLines(given: List<Cue>): List<Cue> {
    // A line given again ([SubtitleClock.Remembered]) while SubRip's were still held is shown once.
    val cues = given.distinctBy { listOf(it.text?.toString(), it.bitmap, it.line, it.lineType, it.position, it.size) }
    val low = cues.withIndex().mapNotNull { (i, c) -> bottomRow(c)?.let { Triple(i, c, it) } }
    if (low.size < 2) return cues
    // Top first: the higher row, and of the same row the later line (as Media3 numbers WebVTT's, and libass places them).
    val order = low.sortedWith(compareBy({ it.third }, { -it.first }))
    val text = SpannableStringBuilder()
    order.forEachIndexed { n, (_, c, _) -> if (n > 0) text.append('\n'); text.append(c.text) }
    val base = order.last().second
    val one = base.buildUpon().setText(text).apply { if (base.lineType == Cue.LINE_TYPE_NUMBER) setLine(Cue.DIMEN_UNSET, Cue.TYPE_UNSET) }.build()
    val gone = low.mapTo(HashSet()) { it.first }
    return cues.filterIndexed { i, _ -> i !in gone } + one
}
