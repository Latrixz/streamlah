package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The stream that starts soonest, where the app chooses (Neko on Discord: one server took 8 s to open while others play within
 * one; the owner: always the fastest). The best by [ranked] opens at once. Where it hasn't shown after [RACE_FROM_MS] a little of
 * the others' video is read, as a server that answers may still send nothing; the soonest of them takes over at [RACE_SWITCH_MS].
 */
const val RACE_FROM_MS = 700L
const val RACE_SWITCH_MS = 1_500L
/** The one opening has something in hand, and its picture is likely near: a little longer. */
const val RACE_NEAR_MS = 3_500L
/** What this title last played with (its language, its server): given longer than one the app merely ranked first. */
const val RACE_KEPT_MS = 6_000L
/** The link it last played with, where that comes through an extension's own server on the device: slow to start, but what the person was watching ([Store.streamsBeside]). */
const val RACE_LOCAL_MS = 25_000L
/** That link from anywhere else: a server asked again after hours, or for the middle of a large file, may take a while, and it is what the person was watching. */
const val RACE_LINK_MS = 12_000L
/** That link on a device whose engine is slow (an iPhone's), where another found by a search beside it always came first as the app had just been opened. */
const val RACE_SLOW_MS = 18_000L
/** How long [stream] opening is given before another may take over; [kept] where it is what the title last played with, [link] where it is that very link, [slow] as [RACE_SLOW_MS] says. */
fun raceFrom(stream: Stream?, kept: Boolean, link: Boolean, slow: Boolean = false): Long = if (link && stream != null && isLocal(stream.url)) RACE_LOCAL_MS else if (link && slow) RACE_SLOW_MS else if (link) RACE_LINK_MS else if (kept) RACE_KEPT_MS else RACE_SWITCH_MS
/** A picture under 720p takes over only from one this late. */
const val RACE_SMALL_MS = 4_000L
/** Read of each: enough to tell how fast it sends, little enough for a phone's data. */
const val RACE_BYTES = 300_000L
/** One that hasn't sent that much by now isn't the fastest. */
private const val RACE_READ_MS = 6_000L
/** One through an extension's own server on the device takes this long on a phone (7 to 11 s): dropped at 6 s, none was ever found quick enough. */
private const val RACE_READ_LOCAL_MS = 12_000L
/** So many take over in one episode; then streams give way as ever ([giveUp]). */
const val RACE_TURNS = 2

/** On this device: a proxy of an extension's, in front of servers that have nothing to do with each other. */
fun isLocal(url: String) = hostOnly(url).let { it == "127.0.0.1" || it == "localhost" || it == "[::1]" }

/** Who serves [s], to tell its server from others': its host; behind an extension's own proxy, where all have one host, what its name says. */
fun serverOf(s: Stream): String? = if (isLocal(s.url)) "local/" + bareName(s.name) else streamHost(s.url)

/** What the person asked for, as [ranked] goes by it before any stream's size. */
class RaceFor(val most: Int, val weak: Boolean = false, val wanted: Wanted? = null, val sound: List<String> = emptyList(), val mine: Mine? = null, val host: (String) -> HostRecord? = { null },
              /** The person set the quality to start with ([most] is theirs, not what suits the device). */ val set: Boolean = false)

/**
 * The least quality that may take over from [now]: its own, where the person set the quality to start with, or [now] is larger than the app
 * would begin with by itself (picked by hand before, and gone on with). A 4K remux takes longer to open than any 1080p, which took
 * over each time (a user: "It loads and skips back to some plain 1080p"). 0 where any may, as for what the app chose.
 */
fun raceLeast(now: Stream, a: RaceFor): Int = if (a.set || a.most > 0 && now.quality > a.most) now.quality.coerceAtLeast(0) else 0
/** Whether [s] is of [least] or more; one that doesn't say its size may be, but not 4K, which names say. */
private fun largeEnough(s: Stream, least: Int) = least <= 0 || s.quality >= least || s.quality <= 0 && least <= 1080
/** Whether the file size set ([Wanted.size]) lets [s] go before [now]: not a smaller file where the largest was asked for, nor a larger one where the smallest was. */
private fun sizeFits(s: Stream, now: Stream, size: FileSize?): Boolean {
    if (size == null || size == FileSize.Auto) return true
    val was = gigabytesOf(now) ?: return true; val its = gigabytesOf(s) ?: return false
    return if (size == FileSize.Largest) its >= was else its <= was
}

/**
 * Which of [streams] may take over from the one at [on], the best first, one of each server before any server's second: none that
 * the person's own order, languages or qualities put behind it, none in a language it doesn't say itself nor the app or [on] does,
 * and none smaller than was asked for ([raceLeast], [FileSize]).
 */
fun racers(streams: List<Stream>, on: Int, out: Set<Int>, a: RaceFor): List<Int> {
    val now = streams.getOrNull(on) ?: return emptyList()
    val tongues = a.sound.mapNotNull(::languageOf).distinct()
    val home = languagesIn(now.name) + "English" + listOfNotNull(languageOf(Lang.code))
    fun place(s: Stream): List<Int> = listOf(
        if (a.wanted?.isLast(s) == true) 1 else 0, a.wanted?.source(s) ?: 0, a.wanted?.rank(s) ?: 0, if (isJunk(s)) 1 else 0,
        if (a.mine != null && !a.mine.fits(s)) 1 else 0,
        if (tongues.isNotEmpty()) soundRank(s.name, tongues) else (languagesIn(s.name) - MULTI).let { if (it.isEmpty() || it.any { l -> l in home }) 0 else 1 },
        if (serverOf(s)?.let(a.host)?.failing == true) 1 else 0, if (a.weak && isHeavy(s, true)) 1 else 0)
    val mine = place(now)
    fun ahead(p: List<Int>): Boolean { for (i in p.indices) if (p[i] != mine[i]) return p[i] < mine[i]; return true }
    val least = raceLeast(now, a)
    val may = streams.indices.filter { i -> val s = streams[i]; i != on && largeEnough(s, least) && sizeFits(s, now, a.wanted?.size) && i !in out && !s.torrent && s.url.startsWith("http", true) && (a.most <= 0 || s.quality <= a.most) && ahead(place(s)) }
    val seen = hashSetOf(serverOf(now))
    val (new, more) = may.partition { seen.add(serverOf(streams[it])) }
    return new + more
}

/** How long until [s] shows, going by [p]: its first bytes, then two seconds of its video. Null where it comes no faster than it plays. */
fun showsIn(s: Stream, p: Pace): Long? = if (isSlow(p.first, p.bits, p.needs, s.quality)) null
    else p.first + if (p.bits > 0) playsAt(p.needs, s.quality) * 2_000 / p.bits else 0

/**
 * Which of those read ([paces], by place) takes over after [waitedMs]: the soonest, or one ranked before it that is about as soon.
 * Not one that would take longer than has been waited already; a small picture only late, where [now] isn't one.
 */
fun soonest(streams: List<Stream>, now: Stream, paces: Map<Int, Pace>, order: List<Int>, waitedMs: Long): Int? {
    fun small(s: Stream) = s.quality in 1..719
    val times = paces.mapNotNull { (i, p) -> val s = streams.getOrNull(i) ?: return@mapNotNull null
        if (i !in order || small(s) && !small(now) && waitedMs < RACE_SMALL_MS) null else showsIn(s, p)?.takeIf { it <= waitedMs }?.let { i to it } }.toMap()
    val best = times.values.minOrNull() ?: return null
    return order.firstOrNull { i -> times[i]?.let { it <= best + best / 4 + 200 } == true }
}

/** What the race did, for the line of a start in the device's own log ([Store.tellStart]). */
var raceTold: ((String) -> Unit)? = null
private fun raceSaid(i: Int, what: String) { raceTold?.invoke("${i + 1} $what") }

/**
 * Waits as the stream at [on] opens and says which takes over from it, null once it shows, fails or none is sooner. [streams]: as
 * they are now, more joining the end as they are found. Those through an extension's server on the device have places of their
 * own: they held every place while they opened, and one from elsewhere that played within 1.2 s was come to after 15 (Eclipsia on
 * the owner's iPhone). [from]: how long it is given at least ([RACE_SWITCH_MS], or what the person set).
 */
suspend fun race(platform: Platform, on: Int, out: Set<Int>, asked: RaceFor, from: Long, streams: () -> List<Stream>, player: Player): Int? = coroutineScope {
    val began = platform.now(); val paces = HashMap<Int, Pace>(); val reading = HashMap<Int, Job>()
    val atOnce = if (asked.weak) 2 else 3; val most = if (platform.metered || asked.weak) 4 else 8
    val now = streams().getOrNull(on)
    var over: Int? = null
    delay(RACE_FROM_MS)
    while (now != null && !player.showing && player.failure == null) {
        val waited = platform.now() - began; val list = streams()
        // A new list, not more of this one: another episode's, or all asked for again.
        if (list.getOrNull(on)?.url != now.url || waited > maxOf(30_000L, from + 20_000)) break
        val order = racers(list, on, out, asked)
        if (waited >= if (player.bufferedMs > 0) maxOf(from, RACE_NEAR_MS) else from) { over = soonest(list, now, paces, order, waited); if (over != null) break }
        val (near, far) = order.filter { it !in reading }.partition { isLocal(list[it].url) }
        val (nearRead, farRead) = reading.keys.partition { isLocal(list[it].url) }
        fun room(read: List<Int>, atOnce: Int) = minOf(most - read.size, atOnce - read.count { reading[it]?.isActive == true }).coerceAtLeast(0)
        (far.take(room(farRead, atOnce)) + near.take(room(nearRead, atOnce))).forEach { i ->
            val asked0 = platform.now(); raceSaid(i, "read")
            reading[i] = launch { try { withTimeoutOrNull(if (isLocal(list[i].url)) RACE_READ_LOCAL_MS else RACE_READ_MS) { platform.pace(list[i], asked.most, RACE_BYTES) }?.let { paces[i] = it }; raceSaid(i, paces[i]?.let { "sends ${it.first / 100 / 10.0}s, ${it.bits / 1000}k" } ?: "nothing in ${(platform.now() - asked0) / 100 / 10.0}s") } catch (e: CancellationException) { throw e } catch (e: Throwable) { raceSaid(i, "no ${(e.message ?: e.toString()).take(24)}") } }
        }
        delay(150)
    }
    reading.values.forEach { it.cancel() }
    over
}
