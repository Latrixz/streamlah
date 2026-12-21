package com.streamlah

/**
 * Subtitles added to an HLS stream for AirPlay, whose player shows only those its list names (WebVTT, each in a list of its own):
 * a master list gets them as its SUBTITLES group; a list of pieces alone is put inside a master of its own, with them.
 */
object HlsSubs {
    /** A subtitle as the list names it, and where its own list is; [on]: the one shown (the TV's player chooses itself: it can't be told). */
    class Track(val name: String, val language: String?, val uri: String, val on: Boolean = false)

    private fun q(s: String) = s.replace("\"", "'").replace("\n", " ")

    /** The language's code as a list says it (BCP 47: "en"), where it is known. */
    fun code(lang: String?): String? = languageNamed(lang)?.let { languagesOf[it]?.firstOrNull { c -> c.length == 2 } }

    private fun media(t: List<Track>) = t.joinToString("") { s ->
        "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"sl\",NAME=\"${q(s.name)}\"" + ((code(s.language) ?: s.language)?.let { ",LANGUAGE=\"$it\"" } ?: "") + (if (s.on) ",DEFAULT=YES,AUTOSELECT=YES" else ",DEFAULT=NO,AUTOSELECT=NO") + ",URI=\"${q(s.uri)}\"\n"
    }

    /** [text] with [subs] in it; [plain]: where the same list is had without them (for a list of pieces, which a master then names). */
    fun add(text: String, subs: List<Track>, plain: String): String {
        if (subs.isEmpty()) return text
        if (text.contains("#EXT-X-STREAM-INF")) {
            // Its own subtitles kept where it has them: one group per stream is all a list may name.
            if (text.contains("SUBTITLES=\"")) return text
            val lines = text.lines()
            val out = StringBuilder()
            var put = false
            for (l in lines) {
                if (!put && (l.startsWith("#EXT-X-STREAM-INF") || l.startsWith("#EXT-X-MEDIA"))) { out.append(media(subs)); put = true }
                out.append(if (l.startsWith("#EXT-X-STREAM-INF:")) "$l,SUBTITLES=\"sl\"" else l).append('\n')
            }
            return out.toString()
        }
        if (!text.contains("#EXTINF")) return text
        return "#EXTM3U\n#EXT-X-VERSION:3\n" + media(subs) + "#EXT-X-STREAM-INF:BANDWIDTH=2000000,SUBTITLES=\"sl\"\n$plain\n"
    }

    /** How long a list of pieces lasts, in seconds. */
    fun seconds(text: String): Double = Regex("#EXTINF:\\s*([0-9.]+)").findAll(text).sumOf { it.groupValues[1].toDoubleOrNull() ?: 0.0 }

    /** Its first piece's address, as written there. */
    fun firstPiece(text: String): String? = text.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }

    /** Each piece's length in a list of pieces, in seconds. */
    fun durations(text: String): List<Double> = Regex("#EXTINF:\\s*([0-9.]+)").findAll(text).map { it.groupValues[1].toDoubleOrNull() ?: 0.0 }.toList()

    /**
     * A subtitle's own list, cut as the video is ([parts]: its pieces' lengths): the TV's player asks for the subtitles of the time it is
     * at as it asks for the pictures (one piece as long as the film it doesn't take). Piece i is at "[base]/i.vtt".
     */
    fun list(base: String, parts: List<Double>): String {
        val all = parts.ifEmpty { listOf(1.0) }
        val d = kotlin.math.ceil(all.max().coerceAtLeast(1.0)).toLong()
        return "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:$d\n#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-PLAYLIST-TYPE:VOD\n" +
            all.indices.joinToString("") { "#EXTINF:${all[it]},\n$base/$it.vtt\n" } + "#EXT-X-ENDLIST\n"
    }

    private fun time(t: String): Double? {
        val bits = t.trim().replace(',', '.').split(':')
        val n = bits.map { it.toDoubleOrNull() ?: return null }
        return when (n.size) { 3 -> n[0] * 3600 + n[1] * 60 + n[2]; 2 -> n[0] * 60 + n[1]; else -> null }
    }

    /** A cue of a WebVTT file: when it shows, and its block as written. */
    class Cue(val start: Double, val end: Double, val text: String)

    /** [vtt]'s cues, read once: each piece asked for is then only those of its time. */
    fun cues(vtt: String): List<Cue> = vtt.replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n[ \t]*\n")).mapNotNull { b ->
        val timing = b.lines().firstOrNull { "-->" in it } ?: return@mapNotNull null
        val start = time(timing.substringBefore("-->")) ?: return@mapNotNull null
        val end = time(timing.substringAfter("-->").trim().substringBefore(' ')) ?: return@mapNotNull null
        Cue(start, end, b.trim('\n'))
    }

    /** The cues shown between [from] and [to] seconds, as a WebVTT file of their own lined up with pieces beginning at [pts]. */
    fun piece(cues: List<Cue>, from: Double, to: Double, pts: Long?): String =
        lined("WEBVTT\n\n" + cues.filter { it.end > from && it.start < to }.joinToString("\n\n") { it.text } + "\n", pts)

    fun piece(vtt: String, from: Double, to: Double, pts: Long?): String = piece(cues(vtt), from, to, pts)

    /** A WebVTT file lined up with the video's TS pieces, which begin at [pts] (90 kHz): its 0 is their start. */
    fun lined(vtt: String, pts: Long?): String {
        if (pts == null || vtt.contains("X-TIMESTAMP-MAP")) return vtt
        val lines = vtt.replace("\r\n", "\n").lines().toMutableList()
        val head = lines.indexOfFirst { it.startsWith("WEBVTT") }.takeIf { it >= 0 } ?: return vtt
        lines.add(head + 1, "X-TIMESTAMP-MAP=MPEGTS:$pts,LOCAL:00:00:00.000")
        return lines.joinToString("\n")
    }
}
