package com.streamlah

/* What is written for the hard of hearing, left out of subtitles where the person wants it so ([SubtitleLook.noSounds]; Sandeep's picture of Nuvio, Discord). */

private val heard = Regex("\\[[^\\[\\]]*]|［[^［］]*］")
/** In round brackets only what is all in capitals: others are also what someone says aside. Told letter by letter: an iPhone's Regex takes "not a small letter" in a class for any letter. */
private val aside = Regex("\\(([^()]*)\\)")
private fun loud(s: String) = s.any { it.isUpperCase() } && s.none { it.isLowerCase() }
/** A name in capitals and a colon that begin a line, after a dash where two speak. */
private val speaker = Regex("(?m)^([ \\t]*[-–—]?[ \\t]*)(\\p{Lu}[\\p{Lu}\\p{N} .'’#&-]+:)(?=\\s|$)")

/**
 * The parts of a subtitle's [text] that say what is heard or who speaks, in order, none over another. As mpv's own filter has it
 * (sub-filter-sdh), for the players and lines mpv doesn't draw. Music notes and what is sung stay.
 */
fun soundParts(text: String): List<IntRange> {
    val out = ArrayList<IntRange>()
    (heard.findAll(text).map { it.range } + aside.findAll(text).filter { loud(it.groupValues[1]) }.map { it.range }).sortedBy { it.first }.forEach { r -> if (out.isEmpty() || r.first > out.last().last) out += r }
    // "[sighs] JOHN: Well": the name begins the line once the rest is gone.
    val blank = text.toCharArray().also { c -> out.forEach { r -> for (i in r) if (c[i] != '\n') c[i] = ' ' } }.concatToString()
    speaker.findAll(blank).forEach { m -> m.groups[2]?.let { g -> val from = m.range.first + m.groupValues[1].length; out += from until from + g.value.length } }
    if (out.isEmpty()) return out
    // A line with nothing left but its dash goes whole, its end with it; the spaces a part leaves go along.
    val gone = BooleanArray(text.length); out.forEach { r -> for (i in r) gone[i] = true }
    var at = 0
    while (at <= text.length) {
        val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
        if ((at until end).any { gone[it] }) {
            if ((at until end).all { gone[it] || text[it].isWhitespace() || text[it] in "-–—" }) {
                for (i in at until end) gone[i] = true
                if (end < text.length) gone[end] = true else if (at > 0) { var i = at - 1; while (i >= 0 && (gone[i] || text[i] == '\n')) { gone[i] = true; i-- } }
            } else for (i in at until end) if (gone[i]) {
                var n = i + 1
                // Before a part nothing, a space or the line's start: the space after it is one too many.
                val before = (i downTo at).firstOrNull { !gone[it] }
                if (n < end && !gone[n] && (before == null || text[before].isWhitespace())) while (n < end && text[n].isWhitespace()) gone[n++] = true
            }
        }
        at = end + 1
    }
    val parts = ArrayList<IntRange>(); var i = 0
    while (i < gone.size) { if (!gone[i]) { i++; continue }; val from = i; while (i < gone.size && gone[i]) i++; parts += from until i }
    return parts
}

/** [text] without [soundParts]; empty where that was all. */
fun withoutSounds(text: String): String = soundParts(text).let { p -> if (p.isEmpty()) text else StringBuilder().apply { var at = 0; p.forEach { append(text, at, it.first); at = it.last + 1 }; append(text, at, text.length) }.toString().trim() }
