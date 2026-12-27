package com.streamlah

import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

enum class Failure { Decode, Other }

/**
 * What a stream's server says before it is played. [Page]: a web page, where a video should be. [Slow]: nothing yet after
 * [REACH_SLOW_MS], as a resolver that works out the file first (one that takes 7 to 12 s, then plays) does; it may still answer.
 * [No]: refused, not found, or an error.
 */
enum class Reach(val word: String) { Asking("Checking"), Yes("Reachable"), Slow("Slow to answer"), No("No answer"), Gone("Gone"), Page("Not a video"); val label get() = tr(word) }

/** After this long without an answer a stream's server is [Reach.Slow]: as long as the check waited before, so streams give way as soon as they did. */
const val REACH_SLOW_MS = 7_000L
/** How long one through an extension's own server on the device is given to open, whatever the person set. */
const val LOCAL_OPEN_MS = 15_000L
/** How long a stream's server is asked in all: a slow one that answers by then is shown [Reach.Yes], and may be come back to ([comeBack]). */
const val REACH_MS = 20_000L
/** How long one given up on for its slowness, whose server answered after all, is given when it is come back to: enough for a resolver and its first bytes. */
const val COMEBACK_MS = 30_000L
fun reachOf(code: Int, kind: String?): Reach = when {
    code in 200..299 -> if (kind?.startsWith("text/html", true) == true) Reach.Page else Reach.Yes
    // Past the end of a small playlist: it is there.
    code == 416 -> Reach.Yes
    code == 404 || code == 410 -> Reach.Gone
    else -> Reach.No
}

/**
 * Whether to go on from a stream whose picture hasn't shown after [waitedMs], as a failure does. Its own server didn't answer,
 * is gone or gave a page, and nothing has come ([answered]: a length or bytes in hand): after 8 s. Nothing at all has come while
 * another stream's server is known to answer ([othersAnswer]): after 10 s, as a source with many links (4KHDHub's, MoviesDrive's) has
 * many that answer but never send, and the next is likely to play. Otherwise after 90 s, as a slow proxy's playlists
 * come one at a time and can take most of a minute. Where the person set a time for each stream ([limitMs], over 0), what its server
 * says leads, as a person found 1 s passed over streams that played a moment later and 10 s waited on servers known to be down:
 * one whose server doesn't answer, is gone or gave a page gives way at once (a second, or the time set if shorter); one whose
 * server answers is given at least 5 s to start (10 s was found long); one not yet known about, the time set where another's
 * server is known to answer, else until its own is found slow ([REACH_SLOW_MS]): going on sooner only left one resolver's link for
 * the next, each needing its 2 to 4 s (PenguPlay's at 1 s: "it just don't load at all").
 * One that comes through an extension's own server on the device ([local], Eclipsia's) has [LOCAL_OPEN_MS] unless it is refused: it
 * needs 7 to 11 s on a phone, and left at 5 to 7 s each of eight was passed over, the first playing at last after 59 s (the owner's iPhone).
 */
fun giveUp(waitedMs: Long, answered: Boolean, own: Reach?, othersAnswer: Boolean, limitMs: Long = 0, local: Boolean = false): Boolean = when {
    waitedMs >= 90_000 -> true
    answered -> false
    local && own != Reach.No && own != Reach.Gone && own != Reach.Page && waitedMs < LOCAL_OPEN_MS -> false
    limitMs > 0 -> waitedMs >= when (own) { Reach.Slow, Reach.No, Reach.Gone, Reach.Page -> minOf(limitMs, 1_000); Reach.Yes -> maxOf(limitMs, 5_000); else -> if (othersAnswer) limitMs else maxOf(limitMs, REACH_SLOW_MS) }
    own == Reach.Slow || own == Reach.No || own == Reach.Gone || own == Reach.Page -> waitedMs >= 8_000
    othersAnswer -> waitedMs >= 10_000
    else -> false
}

/**
 * After a stream failed: one given up on earlier for its slowness ([slow], not yet come back to: not in [patient]) whose server has
 * since answered ([Reach.Yes]), to try next with [COMEBACK_MS], before the streams not yet tried, as a person found a resolver's
 * links (8 to 12 s before they answer) passed over, marked as not answering, then playing when tapped. Null where there is none.
 */
fun comeBack(slow: Set<Int>, patient: Set<Int>, reach: Map<Int, Reach>, now: Int): Int? = slow.firstOrNull { it != now && it !in patient && reach[it] == Reach.Yes }

/** One come back to after its server answered ([comeBack]): given [COMEBACK_MS] to start, or 90 s once bytes have come. */
fun giveUpAgain(waitedMs: Long, answered: Boolean): Boolean = waitedMs >= if (answered) 90_000 else COMEBACK_MS

/** How long a stream must have played, since it last opened, for its stopping to be taken as its link having aged. */
const val RENEW_AFTER_MS = 20_000L
/** How long its source is given for a fresh link, and the scrapers still answering after it. */
const val RENEW_ASK_MS = 20_000L
const val RENEW_LATE_MS = 10_000L

/**
 * When a stream that played and stopped is asked for again by a fresh link: each time it had played for [RENEW_AFTER_MS], however
 * many times in a film (a link that lasts five minutes needs one every five), but three times in three minutes at most: one that
 * goes on stopping sooner than that gives way to the next.
 */
class Renewals {
    private val at = ArrayList<Long>()
    /** Any asked for since the player opened. */
    var any = false; private set
    fun may(now: Long, shownAt: Long): Boolean {
        if (now - shownAt < RENEW_AFTER_MS) return false
        at.removeAll { now - it >= 180_000 }
        if (at.size >= 3) return false
        at += now; any = true
        return true
    }
}

/**
 * [had], each stream with its link from [fresh] (the same address, else the same stream by its name and quality: [sameAs]) in the
 * place it had, so what is counted by place stays right; those [fresh] doesn't have as they were, as the one at [keep] is. And
 * those of [fresh] that weren't listed.
 */
fun renewed(had: List<Stream>, fresh: List<Stream>, keep: Int = -1): Pair<List<Stream>, List<Stream>> {
    val urls = had.map { it.url }.toSet()
    val left = fresh.filter { it.url !in urls }.distinctBy { it.url }.toMutableList()
    val still = fresh.map { it.url }.toSet()
    val links = had.mapIndexed { i, old ->
        val n = if (old.url in still) -1 else sameAs(left, old)
        if (n < 0) old else left.removeAt(n).let { if (i == keep) old else it }
    }
    return links to left
}

/**
 * [t]'s streams asked for again, as [played]'s link no longer works: of the source it came [from], or its own. Where [played] isn't
 * among what comes first, the scrapers still answering are waited for. [known]: the addresses had before. Empty where nothing answers.
 */
suspend fun Store.freshLinks(t: Title, d: Details?, e: Episode, film: Boolean, from: String?, played: Stream, known: Set<String>): Streams {
    val got = try { withTimeoutOrNull(RENEW_ASK_MS) { if (from != null) stillFrom(t, d, e, film, from) else streams(t, e.data) } }
        catch (x: CancellationException) { throw x } catch (_: Throwable) { null } ?: Streams(emptyList(), emptyList())
    if (from != null || got.links.any { it.url == played.url } || sameAs(got.links, played) >= 0) return got
    fun late() = lateScrapers?.takeIf { it.first == e.data }?.second
    withTimeoutOrNull(RENEW_LATE_MS) { snapshotFlow { lateAsking == null || sameAs(late()?.links.orEmpty().filter { it.url !in known }, played) >= 0 }.first { it } }
    val more = late() ?: return got
    return got.copy(links = (got.links + more.links.filter { it.url !in known }).distinctBy { it.url }, subtitles = (got.subtitles + more.subtitles).distinctBy { it.url })
}

/** One way to play: a stream, and whether the processor decodes it instead of the video chip. */
data class Attempt(val stream: Int, val software: Boolean)

/**
 * What to try after a stream fails. A decode failure is about the encoding, so another server of the same quality fails the
 * same way: weak boxes try a lower quality on the chip first, everyone then lets the processor decode. Anything else is about
 * the server: the next one, the same way.
 */
fun nextAttempt(streams: List<Stream>, failed: Attempt, why: Failure, tried: Set<Attempt>, weak: Boolean): Attempt? {
    fun fresh(a: Attempt) = a !in tried && a != failed
    fun quality(i: Int) = streams[i].quality
    if (why == Failure.Decode) {
        if (!failed.software) {
            if (weak) streams.indices.filter { quality(it) in 1 until quality(failed.stream) }.sortedByDescending { quality(it) }
                .map { Attempt(it, false) }.firstOrNull(::fresh)?.let { return it }
            // The processor is asked for no more than 1080p where the list has one: a larger picture works it hard and warms the phone.
            if (quality(failed.stream) > 1080) streams.indices.filter { quality(it) in 1..1080 }.sortedByDescending { quality(it) }
                .map { Attempt(it, true) }.firstOrNull(::fresh)?.let { return it }
            Attempt(failed.stream, true).takeIf(::fresh)?.let { return it }
        }
        // The processor couldn't either: smaller ones it may manage.
        streams.indices.sortedBy { if (quality(it) == 0) Int.MAX_VALUE else quality(it) }.map { Attempt(it, true) }.firstOrNull(::fresh)?.let { return it }
        return streams.indices.map { Attempt(it, false) }.firstOrNull(::fresh)
    }
    // Those behind an extension's own proxy have one address between them, not one server: told apart by name.
    fun server(s: Stream) = if (isLocal(s.url)) serverOf(s).orEmpty() else hostOf(s.url)
    val after = (failed.stream + 1 until streams.size) + (0 until failed.stream)
    // A server that failed fails its other streams too (StreamPlay's FrameX: eleven on one that answers 503): those of
    // another go first, and its own are tried only when nothing else is left.
    val down = (tried + failed).mapNotNull { streams.getOrNull(it.stream)?.let(::server) }.filter { it.isNotEmpty() }.toSet()
    val untried = after.map { Attempt(it, failed.software) }.filter { a -> fresh(a) && tried.none { it.stream == a.stream } }
    return untried.firstOrNull { server(streams[it.stream]) !in down } ?: untried.firstOrNull()
}

/** Episodes in pages a person can step through: 1-100, 101-200 … */
fun <T> pagesOf(items: List<T>, size: Int): List<List<T>> = if (items.size <= size + size / 4) listOf(items) else items.chunked(size)

/** "Episode 5: Title", "S1E5 Title", "5. Title", "第5集 Title": the number, and what may part it from the title. */
private val lead = Regex("^(?:(?:s(?:eason)?\\s*\\d+\\s*[-:.,]?\\s*)?(?:episode|epi|eps|ep|e)\\.?\\s*#?\\s*0*(\\d+)|第\\s*0*(\\d+)\\s*[集话話回期]|#?0*(\\d+)(?=\\s*(?:$|[-–—:.|·])))\\s*(?:[-–—:.|·]\\s*)*", RegexOption.IGNORE_CASE)

/** An episode's own title, without the number shown beside it; null when its name says only that. */
fun ownTitle(name: String?, number: Int?): String? {
    val n = name?.trim().orEmpty()
    if (n.isEmpty() || number == null) return n.ifEmpty { null }
    val m = lead.find(n) ?: return n
    if (m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.toIntOrNull() != number) return n
    return n.substring(m.range.last + 1).trim().ifEmpty { null }
}

/** A name that is only a number, as the source writes it ("Episode 29.1", "29", "第29集"): that number ("29.1"); else null. */
fun numberInName(name: String?): String? =
    Regex("^(?:(?:episode|epi|eps|ep|e)\\.?\\s*#?\\s*|第\\s*)?0*(\\d+(?:\\.\\d+)?)\\s*[集话話回期]?$", RegexOption.IGNORE_CASE).find(name?.trim().orEmpty())?.groupValues?.get(1)

/** "S1 E5  ·  Title", each part only when there is one. */
fun Episode.full(): String = listOfNotNull(place(season, number), ownTitle(name, number)).joinToString("  ·  ").ifEmpty { label }

/** A show's episode names say nothing beyond their numbers, so numbers alone are shown. */
fun numbersOnly(episodes: List<Episode>): Boolean =
    episodes.size > 12 && episodes.count { it.number != null && ownTitle(it.name, it.number) == null } > episodes.size * 9 / 10
