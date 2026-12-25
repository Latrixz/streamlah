package com.streamlah

/**
 * The languages of an HLS stream's sound tracks, from its first piece: each MPEG-TS sound track's ISO 639 code, in the order FFmpeg
 * gives them (its programme's order), null where a track says none. mpv 0.36's FFmpeg (Linux's, and the Mac's before MPVKit's) gives an HLS stream's
 * tracks without the languages its pieces say, so a stream of four sounds (MovieBox's Korean, English, Hindi, Tamil) showed Audio 1 to 4.
 * Empty where it isn't MPEG-TS or has no programme in [bytes]. A piece behind a picture's bytes (a .jpg that isn't one) is found past them.
 */
internal fun tsSoundLanguages(bytes: ByteArray): List<String?> {
    val start = (0 until minOf(bytes.size, 65_536)).firstOrNull { i -> (0..2).all { k -> i + k * 188 < bytes.size && bytes[i + k * 188] == 0x47.toByte() } } ?: return emptyList()
    fun u(i: Int) = bytes[i].toInt() and 0xff
    /** A table's section from its packet, the pointer field passed. */
    fun section(p: Int): Int? {
        if (u(p + 1) and 0x40 == 0) return null
        var at = p + 4
        if (u(p + 3) and 0x20 != 0) at += 1 + u(at)
        at += 1 + u(at)
        return at.takeIf { it + 12 < p + 188 }
    }
    var pmt = -1
    var p = start
    while (p + 188 <= bytes.size) {
        val pid = (u(p + 1) and 0x1f) shl 8 or u(p + 2)
        if (pid == 0 && pmt < 0) section(p)?.let { s ->
            val end = minOf(s + 3 + ((u(s + 1) and 0x0f) shl 8 or u(s + 2)) - 4, p + 188)
            var e = s + 8
            while (e + 4 <= end) { val program = u(e) shl 8 or u(e + 1); if (program != 0) { pmt = (u(e + 2) and 0x1f) shl 8 or u(e + 3); break }; e += 4 }
        } else if (pid == pmt && pmt >= 0) {
            val s = section(p) ?: return emptyList()
            if (u(s) != 0x02) return emptyList()
            val end = minOf(s + 3 + ((u(s + 1) and 0x0f) shl 8 or u(s + 2)) - 4, p + 188)
            var e = s + 12 + ((u(s + 10) and 0x0f) shl 8 or u(s + 11))
            val out = mutableListOf<String?>()
            while (e + 5 <= end) {
                val type = u(e); val info = (u(e + 3) and 0x0f) shl 8 or u(e + 4)
                var lang: String? = null; var dolby = false
                var d = e + 5
                while (d + 2 <= minOf(e + 5 + info, end)) {
                    val tag = u(d); val len = u(d + 1)
                    if (tag == 0x0a && len >= 3 && d + 5 <= end) lang = bytes.decodeToString(d + 2, d + 5).trim().lowercase().takeIf { it.length == 3 && it.all(Char::isLetter) && it != "und" }
                    if (tag == 0x6a || tag == 0x7a || tag == 0x7b || tag == 0x7c) dolby = true
                    d += 2 + len
                }
                if (type in SOUND_TYPES || type == 0x06 && dolby) out += lang
                e += 5 + info
            }
            return out
        }
        p += 188
    }
    return emptyList()
}

/** MPEG-TS stream types that are sound: MPEG audio, AAC (ADTS and LATM), AC-3, DTS, TrueHD, E-AC-3, as FFmpeg reads them. */
private val SOUND_TYPES = setOf(0x03, 0x04, 0x0f, 0x11, 0x1c, 0x81, 0x82, 0x83, 0x84, 0x85, 0x86, 0x87, 0x8a)

/** The first piece of an HLS media list, where it can be read as it is: not encrypted, not fragmented MP4. */
internal fun firstPiece(list: String): String? {
    if (!list.startsWith("#EXTM3U") || "#EXT-X-STREAM-INF" in list || "#EXT-X-MAP" in list) return null
    if (Regex("#EXT-X-KEY:[^\\n]*METHOD=(?!NONE)").containsMatchIn(list)) return null
    return list.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
}
