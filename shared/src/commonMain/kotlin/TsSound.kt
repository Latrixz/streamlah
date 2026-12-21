package com.streamlah

/** The sound to be heard where one stream carries several: by its language (a code or a name), else by its place among them. */
data class Sound(val language: String?, val at: Int)

/**
 * One language kept of the several an MPEG-TS piece carries inside it (an HLS stream whose pieces hold Hindi, Tamil, Telugu and English
 * at once): Apple's player, AirPlay's, plays only the first of them and can't choose, as mpv can. The picture and everything else stay;
 * the other sounds' packets go, and the programme's map (PMT) lists only the one kept, so the TV hears it. A piece it can't read
 * (not TS, a map over more than one packet, one sound or none) is given back as it came.
 */
object TsSound {
    private const val SIZE = 188

    private class Audio(val pid: Int, val language: String?, val start: Int, val end: Int)

    fun keep(data: ByteArray, want: Sound): ByteArray {
        val from = sync(data) ?: return data
        val count = (data.size - from) / SIZE
        // The programme map's PID, from the PAT.
        var pmt = -1
        for (i in 0 until count) {
            val o = from + i * SIZE
            if (pid(data, o) == 0 && start(data, o)) { pmt = patPmt(data, o); break }
        }
        if (pmt < 0) return data
        // The map, and the one sound kept.
        var audios: List<Audio>? = null
        var newMap: ByteArray? = null
        for (i in 0 until count) {
            val o = from + i * SIZE
            if (pid(data, o) != pmt || !start(data, o)) continue
            val s = section(data, o) ?: return data
            val a = audioOf(data, s.first, s.second)
            if (a.size < 2) return data
            val keep = chosen(a, want) ?: return data
            audios = a; newMap = rewrite(data, o, s.first, s.second, a.filter { it !== keep }, keep, a[0].pid); break
        }
        val drop = audios?.let { a -> val keep = chosen(a, want); a.filter { it !== keep }.map { it.pid }.toSet() } ?: return data
        val map = newMap ?: return data
        // The one kept goes as the first sound's PID, whichever it is: the TV's player sees the same sound from piece to piece when
        // another language is chosen while it plays, and goes on with it.
        val kept = audios.firstOrNull { it.pid !in drop }?.pid ?: return data
        val steady = audios[0].pid
        val out = ByteArray(count * SIZE)
        var n = 0
        for (i in 0 until count) {
            val o = from + i * SIZE
            val p = pid(data, o)
            if (p in drop) continue
            if (p == pmt && start(data, o)) map.copyInto(out, n) else data.copyInto(out, n, o, o + SIZE)
            if (p == kept && kept != steady) setPid(out, n, steady)
            n += SIZE
        }
        return out.copyOf(n)
    }

    /**
     * The first time a piece's picture (else any of its streams) is shown at, in the 90 kHz clock: WebVTT subtitles added to a list
     * are lined up with it (X-TIMESTAMP-MAP), as their 0 is the video's start. Null where it isn't TS.
     */
    fun firstPts(data: ByteArray): Long? {
        val from = sync(data) ?: return null
        var any: Long? = null
        var o = from
        while (o + SIZE <= data.size) {
            if (start(data, o)) {
                val p = payload(data, o)
                if (p != null && p + 14 <= o + SIZE && u(data, p) == 0 && u(data, p + 1) == 0 && u(data, p + 2) == 1 && (u(data, p + 7) and 0x80) != 0) {
                    val t = ((u(data, p + 9).toLong() shr 1) and 7 shl 30) or (u(data, p + 10).toLong() shl 22) or ((u(data, p + 11).toLong() shr 1) shl 15) or
                        (u(data, p + 12).toLong() shl 7) or (u(data, p + 13).toLong() shr 1)
                    if (u(data, p + 3) in 0xe0..0xef) return t
                    if (any == null) any = t
                }
            }
            o += SIZE
        }
        return any
    }

    private fun chosen(a: List<Audio>, want: Sound): Audio? {
        val named = languageNamed(want.language)
        return a.firstOrNull { named != null && languageNamed(it.language) == named }
            ?: a.firstOrNull { want.language != null && it.language.equals(want.language, true) }
            ?: a.getOrNull(want.at)
    }

    /** The first packet's place: three in a row start with 0x47 (a piece may come after a disguise, a picture's header). */
    private fun sync(d: ByteArray): Int? {
        for (o in 0 until minOf(d.size, 64 * 1024)) {
            if (d[o] != 0x47.toByte()) continue
            if ((1..2).all { k -> o + k * SIZE >= d.size || d[o + k * SIZE] == 0x47.toByte() } && o + SIZE <= d.size) return o
        }
        return null
    }

    private fun u(d: ByteArray, i: Int) = d[i].toInt() and 0xff
    private fun pid(d: ByteArray, o: Int) = ((u(d, o + 1) and 0x1f) shl 8) or u(d, o + 2)
    private fun setPid(d: ByteArray, o: Int, p: Int) { d[o + 1] = ((u(d, o + 1) and 0xe0) or ((p shr 8) and 0x1f)).toByte(); d[o + 2] = (p and 0xff).toByte() }
    private fun start(d: ByteArray, o: Int) = (u(d, o + 1) and 0x40) != 0

    /** Where the packet's payload begins, past its adaptation field; null where it has none. */
    private fun payload(d: ByteArray, o: Int): Int? {
        val ctl = (u(d, o + 3) shr 4) and 3
        if (ctl == 0 || ctl == 2) return null
        val p = if (ctl == 3) o + 5 + u(d, o + 4) else o + 4
        return p.takeIf { it < o + SIZE }
    }

    /** The section's first byte and its end (past its CRC), where it is whole in this packet. */
    private fun section(d: ByteArray, o: Int): Pair<Int, Int>? {
        val p = payload(d, o) ?: return null
        val s = p + 1 + u(d, p)
        if (s + 3 > o + SIZE) return null
        val end = s + 3 + (((u(d, s + 1) and 0x0f) shl 8) or u(d, s + 2))
        return if (end <= o + SIZE) s to end else null
    }

    private fun patPmt(d: ByteArray, o: Int): Int {
        val (s, end) = section(d, o) ?: return -1
        var i = s + 8
        while (i + 4 <= end - 4) {
            val program = (u(d, i) shl 8) or u(d, i + 1)
            if (program != 0) return ((u(d, i + 2) and 0x1f) shl 8) or u(d, i + 3)
            i += 4
        }
        return -1
    }

    private val audioTypes = setOf(0x03, 0x04, 0x0f, 0x11, 0x1c, 0x81, 0x82, 0x83, 0x84, 0x85, 0x86, 0x87, 0x8a)
    /** Descriptors that make a private stream (0x06) a sound: AC-3, E-AC-3, DTS, AAC. */
    private val audioTags = setOf(0x6a, 0x7a, 0x7b, 0x7c)

    private fun audioOf(d: ByteArray, s: Int, end: Int): List<Audio> {
        val info = ((u(d, s + 10) and 0x0f) shl 8) or u(d, s + 11)
        var i = s + 12 + info
        val out = ArrayList<Audio>()
        while (i + 5 <= end - 4) {
            val type = u(d, i)
            val p = ((u(d, i + 1) and 0x1f) shl 8) or u(d, i + 2)
            val len = ((u(d, i + 3) and 0x0f) shl 8) or u(d, i + 4)
            var j = i + 5; var lang: String? = null; var tagged = false
            while (j + 2 <= i + 5 + len) {
                val tag = u(d, j); val l = u(d, j + 1)
                if (tag == 0x0a && l >= 3) lang = d.copyOfRange(j + 2, j + 5).decodeToString().trim().takeIf { it.isNotEmpty() }
                if (tag in audioTags) tagged = true
                j += 2 + l
            }
            if (type in audioTypes || (type == 0x06 && tagged)) out += Audio(p, lang, i, i + 5 + len)
            i += 5 + len
        }
        return out
    }

    /** The map's packet again, without [gone]'s entries, [kept]'s named [steady]'s PID, its length and CRC made anew. */
    private fun rewrite(d: ByteArray, o: Int, s: Int, end: Int, gone: List<Audio>, kept: Audio, steady: Int): ByteArray {
        val body = ArrayList<Byte>()
        var i = s
        val ranges = gone.sortedBy { it.start }
        for (r in ranges) { while (i < r.start) body += d[i++]; i = r.end }
        while (i < end - 4) body += d[i++]
        val sec = body.toByteArray()
        // The kept entry's place in the section, less what was taken out before it.
        val at = kept.start - s - gone.filter { it.start < kept.start }.sumOf { it.end - it.start }
        sec[at + 1] = ((u(sec, at + 1) and 0xe0) or ((steady shr 8) and 0x1f)).toByte(); sec[at + 2] = (steady and 0xff).toByte()
        val len = sec.size + 4 - 3
        sec[1] = ((u(sec, 1) and 0xf0) or ((len shr 8) and 0x0f)).toByte(); sec[2] = (len and 0xff).toByte()
        val crc = crc32(sec)
        val out = ByteArray(SIZE) { 0xff.toByte() }
        d.copyInto(out, 0, o, s)  // The packet's head and pointer field, as they were.
        sec.copyInto(out, s - o)
        for (k in 0..3) out[s - o + sec.size + k] = (crc ushr (24 - 8 * k)).toByte()
        return out
    }

    /** MPEG-2's CRC-32 (polynomial 0x04C11DB7, not reflected). */
    internal fun crc32(b: ByteArray): Int {
        var c = -1
        for (x in b) {
            c = c xor ((x.toInt() and 0xff) shl 24)
            repeat(8) { c = if (c < 0) (c shl 1) xor 0x04C11DB7 else c shl 1 }
        }
        return c
    }
}
