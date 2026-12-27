package com.streamlah

/*
 * The server a source's titles play from most (Eclipsia's MovieBox, Cinejoy…) goes first for a title that hasn't played yet (asked for
 * on Discord): a title's own next episodes already go on with the one it played with ([Store.keptPick]). It is worked out from what
 * titles played with ([Saved.picks]), which syncs and backs up, so nothing more is kept.
 */

/** So many of a source's titles must have played from a server before it goes first: one is chance. */
const val USUAL_LEAST = 2
/** Of the newest titles alone, so that one that has gone gives way to what plays now. */
const val USUAL_OF = 30

private val sizeWord = Regex("""(?i)(?<![a-z0-9])(\d{3,4}\s?p|[248]k|uhd|fhd|hd|sd|auto|multi)(?![a-z0-9])""")
private val parting = Regex("""\s*[•·|\[\](){}\n:]\s*|\s+[-–—]\s+""")
/** The parts of a stream's name that say who serves it: "MovieBox • Server 2 [1080p]" is "moviebox", "server 2". */
internal fun serverParts(name: String): List<String> =
    parting.split(bareName(name)).map { sizeWord.replace(it, " ").replace(Regex("\\s+"), " ").trim() }.filter { p -> p.any { it.isLetter() } }.take(2)

/**
 * Which of [list], in the order it would play, is from the server that most of [played] (names of streams, newest first) came from; -1
 * where none is, or it is first already. One that ranks behind the first by what the person asked for ([asked]), or is smaller, isn't taken.
 */
fun usualIn(list: List<Stream>, played: List<String>, asked: RaceFor): Int {
    val first = list.firstOrNull()?.takeIf { !it.torrent } ?: return -1
    val then = played.take(USUAL_OF).map(::serverParts).filter { it.isNotEmpty() }
    if (then.size < USUAL_LEAST) return -1
    val may = (listOf(0) + racers(list, 0, emptySet(), asked)).filter { val q = list[it].quality; it == 0 || q <= 0 || first.quality <= 0 || q >= first.quality }.sorted()
    val parts = may.associateWith { serverParts(list[it].name) }
    // By its whole name, then by its first word alone: "VidBolt • Orion" before another of VidBolt's. Of as many, the one of late.
    for (n in 2 downTo 1) {
        val times = LinkedHashMap<List<String>, Int>()
        then.forEach { p -> p.take(n).let { times[it] = (times[it] ?: 0) + 1 } }
        // What every stream here begins with is the source's own name, and tells nothing.
        if (n == 1 && parts.values.mapTo(HashSet()) { it.take(1) }.size == 1) return -1
        val best = times.entries.filter { (k, t) -> t >= USUAL_LEAST && parts.values.any { it.take(n) == k } }.maxByOrNull { it.value } ?: continue
        return may.first { parts[it]?.take(n) == best.key }.let { if (it == 0) -1 else it }
    }
    return -1
}
