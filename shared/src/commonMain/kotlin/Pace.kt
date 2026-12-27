package com.streamlah

import kotlin.time.TimeSource

/**
 * How a stream comes, as Check sources measures it: [first] ms until its video's first bytes (its lists read before them), [bits] a
 * second after that (0 where too little came to tell), and [needs], what it plays at (0 where it doesn't say).
 */
class Pace(val first: Long, val bits: Long, val needs: Long)

/** What one request of it gave: [first] ms until its first bytes, [ms] in all, [bytes] read, [whole] where that was all of it. */
class PaceRead(val first: Long, val ms: Long, val bytes: Long, val whole: Boolean)

/** No more of a stream than this is read to measure it: a check of fifty sources on a phone's data is paid for by the person. */
const val PACE_BYTES = 2_000_000L
/** Nor for longer than this once it comes. */
const val PACE_MS = 5_000L
/** Fewer bytes than this say how long a server takes to answer, not how fast it sends. */
private const val PACE_LEAST = 100_000L
/** A source whose video takes longer than this to begin, from opening its title, is slow. */
const val SLOW_START_MS = 12_000L

private class PacePart(val url: String, val seconds: Double, val from: Long, val length: Long)
/** A list's pieces, a broadcast's or a locked one's too: they are only timed here ([hlsPieces] refuses both, as they can't be kept). */
private fun paceParts(text: String, resolve: (String) -> String?): List<PacePart> {
    val out = ArrayList<PacePart>(); var seconds = 0.0; var range: Pair<Long, Long>? = null; var end = 0L
    for (raw in text.lines()) {
        val l = raw.trim()
        when {
            l.startsWith("#EXTINF") -> seconds = l.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0
            l.startsWith("#EXT-X-BYTERANGE") -> { val p = l.substringAfter(':').split('@'); val n = p[0].trim().toLongOrNull() ?: continue; val from = p.getOrNull(1)?.trim()?.toLongOrNull() ?: end; range = from to n; end = from + n }
            l.isEmpty() || l.startsWith("#") -> {}
            else -> { resolve(l)?.let { out += PacePart(it, seconds, range?.first ?: 0, range?.second ?: -1) }; range = null }
        }
    }
    return out
}

/**
 * A little of [url] read as a player begins it: a file's start; a list's own list (the size within [most]) and its first pieces,
 * one after another. [text] fetches a list: where it led, and the list. [read] reads at most so many bytes from a place on (a
 * length of -1: to its end), null where what came is a list. Null where there is nothing in it.
 */
internal suspend fun paceOf(url: String, hls: Boolean, most: Int, limit: Long = PACE_BYTES, resolve: (String, String) -> String?, text: suspend (String) -> Pair<String, String>, read: suspend (url: String, from: Long, length: Long, most: Long) -> PaceRead?): Pace? {
    val start = TimeSource.Monotonic.markNow()
    fun rate(bytes: Long, ms: Long) = if (bytes < PACE_LEAST) 0 else bytes * 8000 / ms.coerceAtLeast(1)
    if (!hls) {
        val got = read(url, 0, limit, limit) ?: return paceOf(url, true, most, limit, resolve, text, read)
        return if (got.bytes <= 0) null else Pace(got.first, rate(got.bytes, got.ms - got.first), 0)
    }
    var (at, list) = text(url); var said = 0L
    if ("#EXT-X-STREAM-INF" in list) {
        val v = fit(variants(list), most) ?: return null
        said = v.bits
        text(resolve(at, v.url) ?: return null).let { at = it.first; list = it.second }
    }
    var first = -1L; var bytes = 0L; var ms = 0L; var whole = 0L; var seconds = 0.0
    for (p in paceParts(list) { resolve(at, it) }.take(8)) {
        val before = start.elapsedNow().inWholeMilliseconds
        val got = read(p.url, p.from, p.length, limit - bytes) ?: return null
        if (got.bytes <= 0) break
        if (first < 0) first = before + got.first
        bytes += got.bytes; ms += got.ms
        if (got.whole && p.seconds > 0) { whole += got.bytes; seconds += p.seconds }
        if (!got.whole || bytes >= limit || ms >= PACE_MS) break
    }
    // What its pieces come to rather than what it says of itself, which is its most, and often made up.
    return if (first < 0) null else Pace(first, rate(bytes, ms), if (seconds > 0) (whole * 8 / seconds).toLong() else said)
}

/** What a video of this size usually plays at, where it doesn't say itself. */
private fun usualBits(quality: Int) = when { quality >= 2000 -> 15_000_000L; quality >= 1000 -> 5_000_000L; quality >= 700 -> 2_500_000L; else -> 1_500_000L }

/** Bits a second it plays at: what it [needs], where it says. */
fun playsAt(needs: Long, quality: Int) = if (needs > 0) needs else usualBits(quality)

/** Whether it would be waited on: [start] ms from opening its title to its first bytes, or sent no faster than it plays, with a fifth to spare. */
fun isSlow(start: Long, bits: Long, needs: Long, quality: Int): Boolean {
    return start > SLOW_START_MS || bits > 0 && bits < playsAt(needs, quality) * 6 / 5
}

/** Bits a second as millions, to one place: "12.3". */
internal fun megabits(bits: Long): String = (((bits + 50_000) / 100_000).coerceAtLeast(1) / 10.0).toString()
