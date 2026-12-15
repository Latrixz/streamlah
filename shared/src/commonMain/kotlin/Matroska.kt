package com.streamlah

/** A file read where it is asked, not all at once: a downloaded video of some GB. */
interface ReadAt {
    val size: Long
    /** Up to [n] bytes from [at] into [into]; how many there were. */
    fun read(at: Long, into: ByteArray, n: Int): Int
}

/** [bytes] as a [ReadAt]. */
class BytesAt(private val bytes: ByteArray) : ReadAt {
    override val size get() = bytes.size.toLong()
    override fun read(at: Long, into: ByteArray, n: Int): Int {
        if (at >= bytes.size) return 0
        val k = minOf(n.toLong(), bytes.size - at).toInt(); bytes.copyInto(into, 0, at.toInt(), at.toInt() + k); return k
    }
}

/** A subtitle track of a Matroska video: its number, language ([languagesOf]'s name, else as it says it), codec, header ([private]), and whether only signs (forced). */
class MkvTrack(val number: Long, val lang: String, val codec: String, val private: ByteArray?, val forced: Boolean, val strip: ByteArray?, val packed: Boolean)

/** Reads Matroska's elements (EBML) from [src], a little at a time. */
private class Ebml(val src: ReadAt) {
    private val window = ByteArray(4096); private var from = -1L; private var got = 0
    var at = 0L
    fun byte(p: Long): Int? {
        if (p < from || p >= from + got || from < 0) { from = p; got = src.read(p, window, window.size); if (got <= 0) { from = -1; return null } }
        return window[(p - from).toInt()].toInt() and 0xff
    }
    fun bytes(n: Int): ByteArray? { val out = ByteArray(n); var k = 0; while (k < n) { out[k] = (byte(at + k) ?: return null).toByte(); k++ }; return out }
    fun id(): Long? {
        val first = byte(at) ?: return null; if (first == 0) return null
        val len = zeros(first) + 1; if (len > 4) return null
        var v = 0L; for (i in 0 until len) v = (v shl 8) or (byte(at + i) ?: return null).toLong(); at += len; return v
    }
    /** A size, or a number of a track ([marker] taken off); -1 for one not known (an element written as it went). */
    fun size(): Long? {
        val first = byte(at) ?: return null; if (first == 0) return null
        val len = zeros(first) + 1
        var v = (first and (0xff shr len)).toLong(); var all = v == (0xffL shr len)
        for (i in 1 until len) { val b = (byte(at + i) ?: return null).toLong(); v = (v shl 8) or b; if (b != 0xffL) all = false }
        at += len; return if (all) -1 else v
    }
    fun uint(n: Int): Long { var v = 0L; for (i in 0 until minOf(n, 8)) v = (v shl 8) or (byte(at + i) ?: 0).toLong(); return v }
    fun text(n: Int) = (bytes(minOf(n, 4096)) ?: ByteArray(0)).decodeToString().trimEnd('\u0000').trim()
    private fun zeros(b: Int): Int { var n = 0; var m = 0x80; while (m != 0 && b and m == 0) { n++; m = m shr 1 }; return n }
}

private const val SEGMENT = 0x18538067L; private const val CLUSTER = 0x1F43B675L; private const val TRACKS = 0x1654AE6BL; private const val INFO = 0x1549A966L

/** The subtitle tracks of the Matroska video [src] and its time scale (ns to a tick); null where it isn't one, or its tracks come after its first pictures. */
private fun mkvHead(e: Ebml): Pair<List<MkvTrack>, Long>? {
    if (e.id() != 0x1A45DFA3L) return null
    val h = e.size() ?: return null; if (h < 0) return null; e.at += h
    if (e.id() != SEGMENT) return null
    e.size() ?: return null
    var scale = 1_000_000L
    while (e.at < e.src.size) {
        val id = e.id() ?: return null; val n = e.size() ?: return null
        if (id == CLUSTER) return null
        if (id == INFO && n > 0) {
            val end = e.at + n
            while (e.at < end) { val f = e.id() ?: break; val fn = e.size() ?: break; if (fn < 0) break; if (f == 0x2AD7B1L) scale = e.uint(fn.toInt()); e.at += fn }
            e.at = end; continue
        }
        if (id != TRACKS) { if (n < 0) return null; e.at += n; continue }
        val end = if (n < 0) e.src.size else e.at + n
        val found = ArrayList<MkvTrack>()
        while (e.at < end) {
            val t = e.id() ?: break; val tn = e.size() ?: break
            if (t != 0xAEL || tn < 0) { if (tn < 0) break; e.at += tn; continue }
            val tEnd = minOf(end, e.at + tn)
            var number = 0L; var kind = 0L; var lang = "eng"; var bcp: String? = null; var name: String? = null; var forced = false
            var codec = ""; var private: ByteArray? = null; var strip: ByteArray? = null; var packed = false
            // Inside a track: its fields, and those of how its blocks are packed (ContentEncodings), gone into rather than over.
            val into = setOf(0x6D80L, 0x6240L, 0x5034L)
            var algo = -1L
            while (e.at < tEnd) {
                val f = e.id() ?: break; val fn = e.size() ?: break; if (fn < 0) break
                if (f in into) { if (f == 0x5034L) { packed = true; algo = 0 }; continue }
                when (f) {
                    0xD7L -> number = e.uint(fn.toInt())
                    0x83L -> kind = e.uint(fn.toInt())
                    0x22B59CL -> lang = e.text(fn.toInt())
                    0x22B59DL -> bcp = e.text(fn.toInt())
                    0x536EL -> name = e.text(fn.toInt())
                    0x55AAL -> forced = e.uint(fn.toInt()) == 1L
                    0x86L -> codec = e.text(fn.toInt())
                    0x63A2L -> private = e.bytes(minOf(fn, 1_000_000).toInt())
                    0x4254L -> algo = e.uint(fn.toInt())
                    0x4255L -> strip = e.bytes(minOf(fn, 4096).toInt())
                }
                e.at += fn
            }
            e.at = tEnd
            if (kind != 17L) continue
            val signs = forced || name?.let { Regex("(?i)\\bforced\\b|signs").containsMatchIn(it) } == true
            val code = bcp ?: lang
            val said = spokenIn(code).takeIf { code != "und" } ?: name?.let(::spokenIn) ?: languageNamed(code.substringBefore('-'))
            // Header stripping (3) is undone; any other packing (zlib) can't be read here.
            found += MkvTrack(number, said, codec, private, signs, strip.takeIf { algo == 3L }, packed && algo != 3L)
        }
        return found to scale
    }
    return null
}

/**
 * The subtitle tracks inside a Matroska (.mkv, .webm) video, read from its first bytes [head]: each one's language as [languagesOf]
 * names it (its code, else its name), else as it says it; forced ones (only signs and foreign lines) left out. Null where [head]
 * isn't such a video, or its list of tracks isn't in it (after the first pictures).
 */
fun mkvSubtitles(head: ByteArray): List<String>? = mkvHead(Ebml(BytesAt(head)))?.first?.filter { !it.forced }?.map { it.lang }?.distinct()

/**
 * The subtitles in [lang] inside the Matroska video [src], made a file of their own: its text and its form ("srt", "ass"); null where
 * it has none in [lang] that is text (pictures, as Blu-ray's, can't be), or they can't be read. Walks the whole file, over its pictures.
 */
fun mkvText(src: ReadAt, lang: String): Pair<String, String>? {
    val e = Ebml(src)
    val (tracks, scale) = mkvHead(e) ?: return null
    val ass = setOf("S_TEXT/ASS", "S_TEXT/SSA", "S_ASS", "S_SSA")
    val track = tracks.filter { it.lang == lang && !it.packed && (it.codec == "S_TEXT/UTF8" || it.codec == "S_TEXT/WEBVTT" || it.codec in ass) }
        .sortedBy { if (it.forced) 1 else 0 }.firstOrNull() ?: return null
    // Each line: its start and end (ms) and its words.
    class Line(val start: Long, var end: Long, val text: String)
    val lines = ArrayList<Line>()
    var clusterTime = 0L; var last: Line? = null
    fun ms(ticks: Long) = ticks * scale / 1_000_000
    fun block(n: Long, group: Boolean) {
        val begin = e.at; val end = begin + n
        last = null
        val no = e.size() ?: run { e.at = end; return }
        if (no != track.number) { e.at = end; return }
        val rel = ((e.byte(e.at) ?: 0) shl 8 or (e.byte(e.at + 1) ?: 0)).toShort().toLong(); val flags = e.byte(e.at + 2) ?: 0; e.at += 3
        if (flags and 0x06 != 0) { e.at = end; return }
        val body = e.bytes((end - e.at).toInt().coerceIn(0, 1_000_000)) ?: run { e.at = end; return }
        val text = ((track.strip ?: ByteArray(0)) + body).decodeToString().trimEnd('\u0000')
        val start = ms(clusterTime + rel)
        val line = Line(start, start + 3000, text); lines += line
        // A group's length comes after its block (BlockDuration).
        last = if (group) line else null
        e.at = end
    }
    while (e.at < src.size) {
        val id = e.id() ?: break; val n = e.size() ?: break
        when (id) {
            // Gone into: the segment, a cluster and a group of a block.
            SEGMENT, CLUSTER, 0xA0L -> {}
            0xE7L -> { clusterTime = e.uint(n.toInt()); e.at += n }
            0xA3L -> { if (n < 0) break; block(n, false) }
            0xA1L -> { if (n < 0) break; block(n, true) }
            0x9BL -> { last?.let { it.end = it.start + ms(e.uint(n.toInt())) }; e.at += n }
            else -> { if (n < 0) break; e.at += n }
        }
    }
    if (lines.isEmpty()) return null
    lines.sortBy { it.start }
    // Lines without their length (in a SimpleBlock) end where the next begins, at most 3 s after.
    for (i in 0 until lines.size - 1) if (lines[i].end == lines[i].start + 3000) lines[i].end = minOf(lines[i].end, lines[i + 1].start).coerceAtLeast(lines[i].start + 1)
    fun two(n: Long) = n.toString().padStart(2, '0')
    if (track.codec in ass) {
        fun t(x: Long) = "${x / 3_600_000}:${two(x / 60_000 % 60)}:${two(x / 1000 % 60)}.${two(x % 1000 / 10)}"
        val head = track.private?.decodeToString()?.trimEnd('\u0000')?.trimEnd().orEmpty()
        val out = StringBuilder(head)
        if (!head.contains("[Events]")) out.append("\n\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
        out.append('\n')
        // Each block: ReadOrder, Layer, Style, Name, MarginL, MarginR, MarginV, Effect, Text.
        for (l in lines) { val p = l.text.split(',', limit = 9); if (p.size < 9) continue; out.append("Dialogue: ${p[1]},${t(l.start)},${t(l.end)},${p.drop(2).joinToString(",")}\n") }
        return out.toString() to "ass"
    }
    fun t(x: Long) = "${two(x / 3_600_000)}:${two(x / 60_000 % 60)}:${two(x / 1000 % 60)},${(x % 1000).toString().padStart(3, '0')}"
    val out = StringBuilder()
    lines.forEachIndexed { i, l -> out.append(i + 1).append('\n').append(t(l.start)).append(" --> ").append(t(l.end)).append('\n').append(l.text.trim()).append("\n\n") }
    return out.toString() to "srt"
}
