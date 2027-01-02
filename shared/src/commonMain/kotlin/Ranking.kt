package com.streamlah

/*
 * Which stream plays first, as Stremio's add-ons and Nuvio order them: one that starts at once before one that must be
 * fetched first, the size the person set, then what has played from that host on this device, then seeders.
 */

/**
 * The largest size to start with, of what the person [asked] for (0: "What suits this device"): 1080p, 720p on a weak one,
 * as SkyStream starts at 1080p. A 4K file (StreamPlay's are many gigabytes on slow hosts) is slow to start; "Best there is"
 * (2160) asks for it.
 */
fun mostFor(asked: Int, weak: Boolean) = if (asked > 0) asked else if (weak) 720 else 1080

/** To play, once a stream that plays at once is found, how long others are given to answer before it starts: one better may come. */
const val STREAM_GRACE = 2500L
/** The same where the person asked for nothing in particular: the first few do, as one that starts sooner takes over by itself ([race]). */
const val STREAM_GRACE_ANY = 1000L
/** How long the one first in Watch on's order (Nuvio's scrapers, else Stremio's add-ons) is given to have a stream that plays, before the other's plays. */
const val FIRST_GRACE = 8000L
/** And the one the person chose by pressing its card ([Store.choseCard]): longer, as the other is only there should it have nothing. */
const val CHOSEN_GRACE = 15_000L
/**
 * How long a Stremio add-on has at most to answer with its streams; one that answers sooner is taken then: AIOStreams over other add-ons says
 * nothing until the slowest of them has answered, 22 to 36 s the first time a title is asked for (Cookie.Dept, Discord).
 */
const val ADDON_MS = 45_000L
/** How long the scraper a title last played from is waited for, from the start, before the others' streams are taken ([Store.favouredScrapers]). */
const val FAVOURED_WAIT = 8_000L

/**
 * A debrid service's copy that is ready: Torrentio's "[RD+]", Comet's "[RD⚡]", MediaFusion's "⚡", "cached". Not "Instant": StreamPlay
 * names a plain download link "Instant(Download)", and a 34 GB one went first.
 */
private val cachedMark = Regex("""\[[a-z]{2,4}\s?(?:\+|⚡)]|⚡|\bcached\b""", RegexOption.IGNORE_CASE)
/** One still to be fetched by the service: "[RD download]", "[RD⬇️]", "⏳", "uncached". */
private val uncachedMark = Regex("""\[[a-z]{2,4}\s?(?:⬇|⏳|download)|⏳|\buncached\b|\bnot[ -]cached\b""", RegexOption.IGNORE_CASE)
/** Filmed in a cinema, or a screener: the worst of any size. */
private val junkMark = Regex("""(?i)(?<![a-z0-9])(cam|camrip|hdcam|hd-?ts|telesync|hd-?tc|telecine|tsrip|screener|dvdscr)(?![a-z0-9])""")
/** What a weak device decodes slowly or not at all. */
private val heavyMark = Regex("""(?i)(?<![a-z0-9])(hevc|[xh]\.?265|av1|10.?bit|dv|dovi|dolby ?vision)(?![a-z0-9])""")
private val visionMark = Regex("""(?i)(?<![a-z0-9])(dv|dovi|dolby ?vision)(?![a-z0-9])""")
private val hdrMark = Regex("""(?i)(?<![a-z0-9])hdr""")

/** Plays as soon as it is opened: an address, not a torrent, and not a debrid copy still to be fetched. */
fun playsAtOnce(s: Stream) = !s.torrent && !uncachedMark.containsMatchIn(s.name) && !junkMark.containsMatchIn(s.name)

/** 0 ready (a debrid service's copy), 1 an address, 2 to be fetched first (a torrent, or a debrid copy not ready). */
fun readiness(s: Stream) = when {
    s.torrent || uncachedMark.containsMatchIn(s.name) -> 2
    cachedMark.containsMatchIn(s.name) -> 0
    else -> 1
}

fun isJunk(s: Stream) = junkMark.containsMatchIn(s.name)

private val sizeMark = Regex("""(?i)(?<![\d.])(\d{1,4}(?:[.,]\d{1,2})?)\s?(tb|tib|gb|gib|mb|mib)(?![a-z])""")
/** The file's size its name says ("[33.74GB]", "💾 4.2 GB", "700 MB"), in GB; null where it says none. */
fun gigabytesIn(name: String): Double? = sizeMark.find(name)?.let { m ->
    val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
    when (m.groupValues[2].lowercase().first()) { 't' -> n * 1024; 'm' -> n / 1024; else -> n }
}
/** [s]'s file in GB: as its add-on says it, else as its name does; null where neither says. */
fun gigabytesOf(s: Stream): Double? = if (s.bytes > 0) s.bytes / 1e9 else gigabytesIn(s.name)
/** Too large to start soon from most hosts: a remux of tens of GB (over 20 GB; over 8 on a weak device, often on slower Wi-Fi). By its name alone:
 *  what the person left to the app is chosen as it was before add-ons' own sizes were read. */
fun isHuge(s: Stream, weak: Boolean) = (gigabytesIn(s.name) ?: 0.0) > if (weak) 8.0 else 20.0

/** Hard on this device: on a weak one, HEVC, AV1, 10-bit and Dolby Vision; on any, Dolby Vision alone (no HDR beside it). */
fun isHeavy(s: Stream, weak: Boolean) = if (weak) heavyMark.containsMatchIn(s.name) else visionMark.containsMatchIn(s.name) && !hdrMark.containsMatchIn(s.name)

/** "cdn3.vidcloud.co.uk:443" → "vidcloud.co.uk": who serves it, whatever its machine's name. Null for a magnet or a file. */
fun streamHost(url: String): String? {
    if (!url.startsWith("http", true)) return null
    val name = url.substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@').substringBefore(':').lowercase()
    if (name.isEmpty()) return null
    if (name.all { it.isDigit() || it == '.' }) return name
    val parts = name.split('.')
    val keep = if (parts.size >= 3 && parts.last().length == 2 && parts[parts.size - 2] in setOf("co", "com", "net", "org", "ac", "gov", "edu", "or", "ne", "go")) 3 else 2
    return parts.takeLast(keep).joinToString(".")
}

/** How a host has done here: its score (higher plays more often), and whether it has failed every time of a few. */
class HostRecord(val score: Double, val failing: Boolean)

/**
 * The person's words for streams to play first and last (Settings → Player → Quality), as Nuvio's "Auto-play regex match":
 * separated by commas, any case, each a word or words a stream's name says ("RD+", "1080p", "Vidcloud"), or between slashes a
 * pattern ("/\b(4k|2160p)\b/"). Of [first], the earlier word wins. A pattern that isn't one is taken as written.
 */
class Wanted(first: String, last: String, /** The sources to play first, in their order ([Orders.first]). */ val sources: List<FirstSource> = emptyList(), /** Which file goes first ([Orders.fileSize]). */ val size: FileSize = FileSize.Auto) {
    private val first = termsOf(first); private val last = termsOf(last)
    private val places = sources.withIndex().reversed().associate { it.value.id to it.index }
    val none get() = first.isEmpty() && last.isEmpty() && !ordered
    /** The person chose sources or a size: their own order. */
    val ordered get() = sources.isNotEmpty() || size != FileSize.Auto
    /** Which of [sources] gave [s]: 0 for the first, one past them all where none did. */
    fun source(s: Stream): Int = listOfNotNull(s.by?.let { places[it] }, s.from?.let { places[streamServerKey(it)] }).minOrNull() ?: sources.size
    /** Which of the first words [s] says: 0 for the first, and one past them all where it says none. */
    fun rank(s: Stream): Int { val t = textOf(s); return first.indexOfFirst { it.containsMatchIn(t) }.let { if (it < 0) first.size else it } }
    fun isLast(s: Stream) = textOf(s).let { t -> last.any { it.containsMatchIn(t) } }
    companion object {
        // What gave it counts too: an add-on whose streams don't say its name was put first (held, Play X first) and nothing came of it.
        private fun textOf(s: Stream) = if (s.file == null && s.from == null) s.name else listOfNotNull(s.name, s.file, s.from).joinToString(" ")
        /** By the commas, but not those inside a /pattern/. */
        internal fun split(words: String): List<String> {
            val out = ArrayList<String>(); val now = StringBuilder(); var pattern = false
            for (c in words) {
                if (c == ',' && !pattern) { out += now.toString(); now.clear(); continue }
                if (c == '/') { if (now.isBlank()) pattern = true else if (pattern) pattern = false }
                now.append(c)
            }
            out += now.toString()
            return out
        }
        fun termsOf(words: String): List<Regex> = split(words).map { it.trim() }.filter { it.isNotEmpty() }.map { w ->
            (if (w.length > 2 && w.startsWith('/') && w.endsWith('/')) runCatching { Regex(w.substring(1, w.length - 1), RegexOption.IGNORE_CASE) }.getOrNull() else null)
                ?: Regex(Regex.escape(w), RegexOption.IGNORE_CASE)
        }
    }
}

/**
 * Where a stream's name puts it for the languages chosen for its sound, [wanted] ([languagesOf]'s names, the first first):
 * 0 for the first, 1 for the second; then one whose name says none, or only "Multi"; last one that names only others.
 */
fun soundRank(name: String, wanted: List<String>): Int {
    if (wanted.isEmpty()) return 0
    val says = languagesIn(name) - MULTI
    wanted.indexOfFirst { it in says }.let { if (it >= 0) return it }
    return if (says.isEmpty()) wanted.size else wanted.size + 1
}

/**
 * The stream to go on to when the one playing ([on]) has its sound only in other languages: the next untried one whose name
 * says one of [wanted] ([languagesOf]'s names). Null where none says so: one that says nothing is as likely in another
 * language as this one, so the one that plays is kept (an English show's streams, for one who chose Japanese for anime).
 */
fun soundNext(names: List<String>, on: Int, tried: Set<Int>, wanted: List<String>): Int? =
    ((on + 1 until names.size) + (0 until on)).firstOrNull { i -> i !in tried && soundRank(names[i], wanted) < wanted.size }

/**
 * Which of [streams] to begin with. [most]: the size the person set, or what the device is given (0 for no limit); within
 * it the largest first, then the smallest beyond it, unknown sizes last. Before size: one cam-filmed goes last, then one
 * from a host that has never played here, then one that must be fetched first. Within a size: a debrid service's ready
 * copy, one this device decodes easily, one not of tens of GB, the one whose server answers soonest where its source says ([Stream.waits]), the host that has played most, then most seeders; else as they came. Before all of
 * that, the person's own words ([wanted]): those it says to play last go last, and those to play first, first. After them and
 * the cam-filmed, those of the languages and qualities wanted ([mine]), then the languages chosen for the sound ([sound], see [soundRank]).
 * The sources the person put first ([Wanted.sources]) go before all of that but what plays last and the cam-filmed; and where they
 * chose the largest or the smallest file ([Wanted.size]), those within [most] go by it, before their quality.
 * [files], for a download: of those of one quality, the smallest file its name says first (-1), or the largest (1); 0 for neither.
 */
fun ranked(streams: List<Stream>, most: Int, weak: Boolean = false, host: (String) -> HostRecord? = { null }, wanted: Wanted? = null, sound: List<String> = emptyList(), mine: Mine? = null, files: Int = 0): List<Stream> {
    val tongues = sound.mapNotNull(::languageOf).distinct()
    val hosts = HashMap<String, HostRecord?>()
    fun record(s: Stream) = serverOf(s)?.let { h -> hosts.getOrPut(h) { host(h) } }
    // Each stream's places worked out once, then sorted by them: worked out at every comparison (its languages, sizes and
    // seeders read from its name each time), a Mi Box 4 with hundreds of streams held its screen 40 s on the spinner.
    val n = streams.size
    fun ints(f: (Stream) -> Int) = IntArray(n) { f(streams[it]) }
    fun reals(f: (Stream) -> Double) = DoubleArray(n) { f(streams[it]) }
    val last = ints { if (wanted?.isLast(it) == true) 1 else 0 }
    val first = ints { wanted?.rank(it) ?: 0 }
    val junk = ints { if (isJunk(it)) 1 else 0 }
    val chosen = wanted?.sources?.isNotEmpty() == true
    val junkFirst = if (chosen) junk else IntArray(n)
    val source = ints { if (chosen) wanted!!.source(it) else 0 }
    val notMine = ints { if (mine != null && !mine.fits(it)) 1 else 0 }
    val heard = ints { soundRank(it.name, tongues) }
    val failing = ints { if (record(it)?.failing == true) 1 else 0 }
    val ready = ints { readiness(it) }
    val fetched = ints { if (readiness(it) == 2) 1 else 0 }
    val over = ints { if (most <= 0 || it.quality in 1..most) 0 else 1 }
    val size = ints { val q = it.quality; if (most <= 0 || q <= most) q else -q }
    val file = reals { if (files == 0) 0.0 else gigabytesIn(it.name)?.let { g -> g * -files } ?: Double.MAX_VALUE }
    val bySize = wanted?.size?.takeIf { it != FileSize.Auto }
    val own = reals { if (bySize == null || most > 0 && it.quality !in 1..most) 0.0 else gigabytesOf(it)?.let { g -> if (bySize == FileSize.Largest) -g else g } ?: Double.MAX_VALUE }
    val heavy = ints { if (isHeavy(it, weak)) 1 else 0 }
    val huge = ints { if (isHuge(it, weak)) 1 else 0 }
    val played = reals { record(it)?.score ?: 0.5 }
    // How long its server took, where its source keeps that: in steps of 0.3 s, as less is chance.
    val waits = ints { it.waits / 300 }
    val seeds = ints { seedsIn(it.name) }
    return (0 until n).sortedWith(
        compareBy<Int>({ last[it] }, { junkFirst[it] }, { source[it] }, { first[it] }, { junk[it] }, { notMine[it] }, { heard[it] }, { failing[it] }, { fetched[it] }, { over[it] }, { own[it] })
            .thenByDescending { size[it] }
            .thenBy { file[it] }
            .thenBy { ready[it] }
            .thenBy { heavy[it] }
            .thenBy { huge[it] }
            .thenBy { waits[it] }
            .thenByDescending { played[it] }
            .thenByDescending { seeds[it] }
            .thenBy { it },
    ).map { streams[it] }
}

/** An episode's place in a stream's name (S01E05, 1x05, E05, Ep 5, Episode 5), which differs from one episode to the next. */
private val episodeMark = Regex("""(?i)(?<![a-z0-9])(s\d{1,2}\s*e\d{1,4}|\d{1,2}x\d{1,4}|e(?:p(?:isode)?)?\s*\.?\s*\d{1,4})(?![a-z0-9])""")
internal fun bareName(name: String) = episodeMark.replace(name.lowercase(), " ").replace(Regex("\\s+"), " ").trim()

/**
 * Which of [links] is the stream the episode before played with ([before]): the same name (as written, else but for the episode's
 * place in it), of the same quality where both say one; -1 where none is. A torrent of another pack isn't the same one.
 */
fun sameAs(links: List<Stream>, before: Stream): Int {
    fun fits(l: Stream) = l.torrent == before.torrent && (l.quality <= 0 || before.quality <= 0 || l.quality == before.quality)
    links.indexOfFirst { fits(it) && it.name.trim().equals(before.name.trim(), true) }.let { if (it >= 0) return it }
    val b = bareName(before.name).ifEmpty { return -1 }
    return links.indexOfFirst { fits(it) && !it.torrent && bareName(it.name) == b }
}
