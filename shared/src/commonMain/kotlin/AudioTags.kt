package com.streamlah

/** What an audio file says of itself. [art]: where its own picture is in it, and how long that is; -1 for none. */
class AudioTags(val title: String? = null, val artist: String? = null, val album: String? = null, val ms: Long = 0, val artAt: Long = -1, val artSize: Int = 0)

/** The audio files music is kept in. */
val songEnds = setOf("mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav")

/**
 * The tags of an audio file (MP3, M4A, FLAC, Ogg, WAV) read from it where they are, never the whole of it: a phone or a computer
 * with ten thousand songs reads a few KB of each, once.
 */
object TagReader {
    fun read(f: ReadAt): AudioTags = try {
        val head = bytes(f, 0, 12)
        when {
            head.size < 12 -> AudioTags()
            said(head, 0, "fLaC") -> flac(f, 0)
            said(head, 0, "OggS") -> ogg(f)
            said(head, 0, "RIFF") && said(head, 8, "WAVE") -> wav(f)
            said(head, 4, "ftyp") -> mp4(f)
            else -> mp3(f)
        }
    } catch (_: IndexOutOfBoundsException) { AudioTags() } catch (_: IllegalArgumentException) { AudioTags() }

    private fun bytes(f: ReadAt, at: Long, n: Int): ByteArray {
        if (at < 0 || at >= f.size || n <= 0) return ByteArray(0)
        val b = ByteArray(minOf(n.toLong(), f.size - at).toInt()); var got = 0
        while (got < b.size) { val part = if (got == 0) b else ByteArray(b.size - got); val r = f.read(at + got, part, part.size); if (r <= 0) return b.copyOf(got); if (got > 0) part.copyInto(b, got, 0, r); got += r }
        return b
    }
    private fun u(b: ByteArray, i: Int) = b[i].toInt() and 0xff
    private fun big(b: ByteArray, i: Int, n: Int = 4): Long { var v = 0L; for (k in 0 until n) v = (v shl 8) or u(b, i + k).toLong(); return v }
    private fun small(b: ByteArray, i: Int, n: Int = 4): Long { var v = 0L; for (k in n - 1 downTo 0) v = (v shl 8) or u(b, i + k).toLong(); return v }
    private fun said(b: ByteArray, i: Int, s: String) = i + s.length <= b.size && s.indices.all { b[i + it] == s[it].code.toByte() }
    private fun safe(b: ByteArray, i: Int) = (u(b, i) and 0x7f shl 21) or (u(b, i + 1) and 0x7f shl 14) or (u(b, i + 2) and 0x7f shl 7) or (u(b, i + 3) and 0x7f)
    private fun String?.word() = this?.trim('\u0000', ' ', '\uFEFF', '\n', '\r', '\t')?.takeIf { it.isNotEmpty() }?.take(300)

    // MP3

    private fun mp3(f: ReadAt): AudioTags {
        var at = 0L; var title: String? = null; var artist: String? = null; var album: String? = null; var ms = 0L; var artAt = -1L; var artSize = 0
        val h = bytes(f, 0, 10)
        if (said(h, 0, "ID3")) {
            val v = u(h, 3); val end = 10L + safe(h, 6); at = end
            var i = 10L
            if (v >= 3 && u(h, 5) and 0x40 != 0) { val x = bytes(f, i, 4); if (x.size == 4) i += if (v == 4) safe(x, 0) else big(x, 0).toInt() + 4 }
            val head = if (v == 2) 6 else 10
            while (i + head < end) {
                val b = bytes(f, i, head); if (b.size < head) break
                val id = b.decodeToString(0, if (v == 2) 3 else 4)
                if (!id.all { it in 'A'..'Z' || it in '0'..'9' }) break
                val size = if (v == 2) big(b, 3, 3) else if (v == 4) safe(b, 4).toLong() else big(b, 4)
                if (size <= 0 || i + head + size > end) break
                fun text() = if (size > 4000) null else WebSound.words(bytes(f, i + head, size.toInt()), 0, size.toInt()).word()
                when (id) {
                    "TIT2", "TT2" -> title = text(); "TPE1", "TP1" -> artist = text(); "TALB", "TAL" -> album = text()
                    "TLEN", "TLE" -> ms = text()?.toLongOrNull() ?: 0
                    "APIC", "PIC" -> if (artAt < 0 && size < ART_MOST) {
                        val p = bytes(f, i + head, minOf(size, 600L).toInt()); var k = 1
                        if (id == "PIC") k += 3 else { while (p[k] != 0.toByte()) k++; k++ }
                        k++ // what kind of picture it is
                        // What it is called, in the letters its first byte says: two bytes each in two of them.
                        if (u(p, 0) == 1 || u(p, 0) == 2) { while (p[k] != 0.toByte() || p[k + 1] != 0.toByte()) k += 2; k += 2 } else { while (p[k] != 0.toByte()) k++; k++ }
                        artAt = i + head + k; artSize = (size - k).toInt()
                    }
                }
                i += head + size
            }
        }
        // Tags after a FLAC or in front of one.
        val next = bytes(f, at, 4); if (said(next, 0, "fLaC")) return flac(f, at)
        // An old tag at its end, where the first had none.
        if (title == null && f.size > 128) bytes(f, f.size - 128, 128).let { t -> if (said(t, 0, "TAG")) {
            fun old(a: Int) = CharArray(30) { u(t, a + it).toChar() }.concatToString().substringBefore('\u0000').word()
            title = old(3); artist = artist ?: old(33); album = album ?: old(63) } }
        val long = length(f, at)
        return AudioTags(title, artist, album, if (long > 0) long else ms, artAt, artSize)
    }

    private val rates1 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val rates2 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
    /** How long an MP3's sound from [from] is: as its first frame says (Xing, VBRI), else by its size at that frame's rate. */
    private fun length(f: ReadAt, from: Long): Long {
        val b = bytes(f, from, 16 * 1024)
        for (i in 0 until b.size - 200) {
            if (u(b, i) != 0xFF || u(b, i + 1) and 0xE0 != 0xE0) continue
            val version = u(b, i + 1) shr 3 and 3; val layer = u(b, i + 1) shr 1 and 3; val rate = u(b, i + 2) shr 4; val hz = u(b, i + 2) shr 2 and 3
            // AAC on its own says no length: guessed below as MP3 isn't.
            if (version == 1 || layer != 1 || rate == 0 || rate == 15 || hz == 3) continue
            val one = version == 3
            val sampling = intArrayOf(44100, 48000, 32000)[hz] / (if (one) 1 else if (version == 2) 2 else 4)
            val kbps = (if (one) rates1 else rates2)[rate]; val per = if (one) 1152 else 576
            val mono = u(b, i + 3) shr 6 == 3
            // The next frame is where this one says it is, or it wasn't one.
            val size = per / 8 * kbps * 1000 / sampling + (u(b, i + 2) shr 1 and 1)
            if (i + size + 1 < b.size && !(u(b, i + size) == 0xFF && u(b, i + size + 1) and 0xE0 == 0xE0)) continue
            val x = i + 4 + if (one) (if (mono) 17 else 32) else if (mono) 9 else 17
            if ((said(b, x, "Xing") || said(b, x, "Info")) && u(b, x + 7) and 1 != 0) return big(b, x + 8) * per * 1000 / sampling
            if (said(b, i + 36, "VBRI")) return big(b, i + 50) * per * 1000 / sampling
            return (f.size - from - i) * 8 / kbps
        }
        return 0
    }

    // FLAC, Ogg, WAV

    private class Said { var title: String? = null; var artist: String? = null; var album: String? = null }
    /** The words FLAC and Ogg keep: TITLE=…, one after the other. */
    private fun comments(b: ByteArray, from: Int): Said {
        val out = Said(); var i = from + 4 + small(b, from).toInt(); val n = small(b, i).toInt(); i += 4
        for (k in 0 until minOf(n, 500)) {
            if (i + 4 > b.size) break
            val size = small(b, i).toInt(); i += 4
            if (size < 0 || i + size > b.size) break
            if (size < 4000) { val s = b.decodeToString(i, i + size); val v = s.substringAfter('=', "").word()
                when (s.substringBefore('=').uppercase()) { "TITLE" -> out.title = out.title ?: v; "ARTIST" -> out.artist = out.artist ?: v; "ALBUM" -> out.album = out.album ?: v } }
            i += size
        }
        return out
    }
    private fun flac(f: ReadAt, from: Long): AudioTags {
        var at = from + 4; var ms = 0L; var said = Said(); var artAt = -1L; var artSize = 0
        for (k in 0 until 200) {
            val h = bytes(f, at, 4); if (h.size < 4) break
            val kind = u(h, 0) and 0x7f; val size = big(h, 1, 3).toInt(); at += 4
            when (kind) {
                0 -> bytes(f, at, 18).let { b -> val hz = (big(b, 10, 3) shr 4); val samples = (u(b, 13).toLong() and 0x0f shl 32) or big(b, 14); if (hz > 0) ms = samples * 1000 / hz }
                4 -> if (size < 4 shl 20) said = runCatching { comments(bytes(f, at, size), 0) }.getOrDefault(said)
                6 -> if (artAt < 0) { val b = bytes(f, at, minOf(size, 2000)); val mime = big(b, 4).toInt(); val named = big(b, 8 + mime).toInt(); val p = 12 + mime + named + 16
                    if (p + 4 <= b.size) { artAt = at + p + 4; artSize = big(b, p).toInt().takeIf { it in 1..ART_MOST.toInt() } ?: run { artAt = -1; 0 } } }
            }
            at += size
            if (u(h, 0) and 0x80 != 0) break
        }
        return AudioTags(said.title, said.artist, said.album, ms, artAt, artSize)
    }
    private fun ogg(f: ReadAt): AudioTags {
        // Its words are in its second packet, near its start, which may be cut over several pages: put together from them.
        val b = bytes(f, 0, 256 * 1024); val body = ByteArray(b.size); var n = 0; var i = 0; var hz = 0L; var opus = false; var skip = 0L
        while (i + 27 < b.size && said(b, i, "OggS")) {
            val parts = u(b, i + 26); if (i + 27 + parts > b.size) break
            var size = 0; for (k in 0 until parts) size += u(b, i + 27 + k)
            val from = i + 27 + parts; val to = minOf(from + size, b.size)
            if (hz == 0L) { opus = said(b, from, "OpusHead"); hz = if (opus) 48000 else small(b, from + 12); if (opus) skip = small(b, from + 10, 2) } else { b.copyInto(body, n, from, to); n += to - from }
            i = from + size
        }
        val at = if (said(body, 0, "OpusTags")) 8 else if (said(body, 1, "vorbis")) 7 else -1
        val said = if (at < 0) Said() else runCatching { comments(body.copyOf(n), at) }.getOrDefault(Said())
        // How long it is: where its last page says it has got to.
        val end = bytes(f, maxOf(0, f.size - 65_536), 65_536); var ms = 0L
        for (k in end.size - 27 downTo 0) if (said(end, k, "OggS")) { if (hz > 0) ms = (small(end, k + 6, 8) - skip) * 1000 / hz; break }
        return AudioTags(said.title, said.artist, said.album, maxOf(0, ms))
    }
    private fun wav(f: ReadAt): AudioTags {
        var at = 12L; var rate = 0L; var ms = 0L
        for (k in 0 until 50) {
            val h = bytes(f, at, 8); if (h.size < 8) break
            val size = small(h, 4)
            if (said(h, 0, "fmt ")) rate = bytes(f, at + 8, 16).let { small(it, 8) } else if (said(h, 0, "data")) { if (rate > 0) ms = minOf(size, f.size - at - 8) * 1000 / rate; break }
            at += 8 + size + (size and 1)
        }
        return AudioTags(ms = ms)
    }

    // M4A

    private fun mp4(f: ReadAt): AudioTags {
        var title: String? = null; var artist: String? = null; var album: String? = null; var ms = 0L; var artAt = -1L; var artSize = 0; var seen = 0
        fun walk(from: Long, to: Long, inside: String) {
            var at = from
            while (at + 8 <= to && seen++ < 4000) {
                val h = bytes(f, at, 16); if (h.size < 8) return
                var size = big(h, 0); var head = 8
                if (size == 1L && h.size == 16) { size = big(h, 8, 8); head = 16 } else if (size == 0L) size = to - at
                if (size < head) return
                val name = CharArray(4) { u(h, 4 + it).toChar() }.concatToString(); val body = at + head; val end = minOf(at + size, to)
                when {
                    name == "moov" || name == "udta" || name == "ilst" -> walk(body, end, name)
                    name == "meta" -> walk(if (said(bytes(f, body + 4, 4), 0, "hdlr")) body else body + 4, end, name)
                    name == "mvhd" -> { val b = bytes(f, body, 32); val long = u(b, 0) == 1
                        val scale = big(b, if (long) 20 else 12); val d = if (long) big(b, 24, 8) else big(b, 16); if (scale > 0) ms = d * 1000 / scale }
                    inside == "ilst" -> {
                        val d = bytes(f, body, 16); val n = if (d.size == 16 && said(d, 4, "data")) big(d, 0).toInt() - 16 else 0
                        if (n > 0) when (name) {
                            "\u00A9nam" -> title = bytes(f, body + 16, minOf(n, 4000)).decodeToString().word()
                            "\u00A9ART" -> artist = bytes(f, body + 16, minOf(n, 4000)).decodeToString().word()
                            "\u00A9alb" -> album = bytes(f, body + 16, minOf(n, 4000)).decodeToString().word()
                            "covr" -> if (n < ART_MOST) { artAt = body + 16; artSize = n }
                        }
                    }
                }
                at += size
            }
        }
        walk(0, f.size, "")
        return AudioTags(title, artist, album, ms, artAt, artSize)
    }

    /** The picture inside an audio file, as it is there; null where it has none. */
    fun art(f: ReadAt): ByteArray? = read(f).takeIf { it.artAt >= 0 && it.artSize > 0 }?.let { bytes(f, it.artAt, it.artSize) }?.takeIf { it.isNotEmpty() }
    private const val ART_MOST = 20L shl 20
}
