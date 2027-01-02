package com.streamlah

/*
 * What Statistics shows, counted from the boxes of plays (Plays.kt): how long, how often, what most and when, in a week, a month, a year or
 * all of it. Nothing here asks anything of anyone: the same boxes give the same figures on every device.
 */

enum class StatSpan(val word: String) { Week("Weeks"), Month("Months"), Year("Years"), All("All time"); val label get() = tr(word) }
/** Days of the local calendar since 1970, [to] included. */
data class StatStretch(val span: StatSpan, val from: Int, val to: Int) { operator fun contains(day: Int) = day in from..to }
/** The [span] [today] is in, or the one [back] before it. Weeks begin on Monday. */
fun stretch(span: StatSpan, today: Int, back: Int = 0): StatStretch = when (span) {
    StatSpan.Week -> (today - weekday(today.toLong()) - 7 * back).let { StatStretch(span, it, it + 6) }
    StatSpan.Month -> civil(today).let { (y, m, _) -> val n = y * 12 + (m - 1) - back; StatStretch(span, epochDay(n.floorDiv(12), n.mod(12) + 1, 1), epochDay((n + 1).floorDiv(12), (n + 1).mod(12) + 1, 1) - 1) }
    StatSpan.Year -> civil(today).first.minus(back).let { StatStretch(span, epochDay(it, 1, 1), epochDay(it + 1, 1, 1) - 1) }
    StatSpan.All -> StatStretch(span, Int.MIN_VALUE, Int.MAX_VALUE)
}

/** How long a song is taken to be where nobody says. */
private const val GUESS = 210_000L
/** ListenBrainz may have been told of a play here too: one of the same song this close to it is that one (seconds). */
private const val TOLD_TWICE = 600L

/** One play, with the box it is in and its local day. */
class ToldPlay(val box: String, val play: Play, val day: Int, val ms: Long, /** Its length was guessed. */ val guessed: Boolean) { val song get() = play.song }

enum class Rank(val word: String) { Artists("Artists"), Albums("Albums"), Songs("Songs"); val label get() = tr(word) }
/** One line of a ranked list. [song]: the song itself, or one of the artist's or album's most played to draw and open it by. */
class Ranked(val key: String, val name: String, val by: String?, val art: String?, val plays: Int, val ms: Long, val song: PlaySong)

class StatBar(/** The day it is, or begins. */ val day: Int, val ms: Long)
class Listening(
    val of: StatStretch, val ms: Long, val plays: Int, val songs: Int, val artists: Int, /** Some of the time is guessed or from an app that says how often, not how long. */ val about: Boolean,
    val top: Map<Rank, List<Ranked>>, val bars: List<StatBar>, val hours: LongArray,
    /** How much longer (or shorter, below 0) than the one before, by the same day of it; null where nothing was counted then. */ val more: Long?,
    /** Artists never heard before this, the most played of them first. */ val fresh: List<Ranked>,
) { val empty get() = ms <= 0 && plays == 0; fun by(r: Rank, time: Boolean): List<Ranked> = top[r].orEmpty().let { l -> if (time) l.sortedByDescending { it.ms } else l }
    val busiest: StatBar? get() = bars.maxByOrNull { it.ms }?.takeIf { it.ms > 0 }; val hour: Int? get() = hours.indices.maxByOrNull { hours[it] }?.takeIf { hours[it] > 0 } }

/** All that is known of one profile's listening. [zone]: how far local time is from UTC at a moment (ms). */
class PlayHistory(boxes: Map<String, PlayBox>, private val zone: (Long) -> Long = ::zoneOffsetMs) {
    private fun day(ms: Long) = (ms + zone(ms)).floorDiv(DAY_MS).toInt()
    /** Every dated play, the oldest first. */
    val plays: List<ToldPlay>
    val undated: List<Undated> = boxes.values.flatMap { it.undated }
    /** Milliseconds by half hour, on all devices together, and of plays from elsewhere by when they began. */
    private val slots = HashMap<Int, Long>()
    val days: Map<Int, Long>
    /** The day counting began, or the oldest play brought in. */ val first: Int?
    private val firstHeard = HashMap<String, Int>()
    init {
        val own = boxes.filterKeys { !importedBox(it) }
        val near = HashMap<String, MutableList<Long>>()
        for (b in own.values) { for ((s, sec) in b.slots) slots[s] = (slots[s] ?: 0) + sec * 1000L; for (p in b.plays) near.getOrPut(p.song.same) { ArrayList() } += p.at }
        val all = ArrayList<ToldPlay>(); val seen = HashSet<String>()
        fun add(box: String, p: Play, ms: Long, guessed: Boolean) { if (seen.add("${p.at}|${p.song.k}|${p.song.same}")) all += ToldPlay(box, p, day(p.at * 1000), ms, guessed) }
        for ((box, b) in own) for (p in b.plays) add(box, p, p.heard * 1000L, false)
        for ((box, b) in boxes) if (importedBox(box)) for (p in b.plays) {
            // Its time says when it began or when it was sent on, half a song later.
            if (near[p.song.same]?.any { kotlin.math.abs(it - p.at) <= TOLD_TWICE } == true) continue
            val ms = if (p.heard > 0) p.heard * 1000L else p.song.ms.takeIf { it > 0 } ?: GUESS
            val had = all.size; add(box, p, ms, p.heard <= 0 && p.song.ms <= 0)
            if (all.size > had) { val s = (p.at / HALF_HOUR).toInt(); slots[s] = (slots[s] ?: 0) + ms }
        }
        plays = all.sortedBy { it.play.at }
        val by = HashMap<Int, Long>(); for ((s, ms) in slots) { val d = day(s * HALF_HOUR * 1000); by[d] = (by[d] ?: 0) + ms }; days = by
        first = listOfNotNull(days.keys.minOrNull(), plays.firstOrNull()?.day).minOrNull()
        for (p in plays) p.song.lead?.let { SongSort.plain(it) }?.let { if (it !in firstHeard) firstHeard[it] = p.day }
        // Known from before, in an app that doesn't say when.
        for (u in undated) u.song.lead?.let { firstHeard[SongSort.plain(it)] = Int.MIN_VALUE }
    }
    val empty get() = days.isEmpty() && plays.isEmpty() && undated.isEmpty()
    fun heardOn(day: Int) = days[day] ?: 0L
    /** How many days in a row something was heard, up to [today] or the day before it. */
    fun run(today: Int): Int { var d = if (heardOn(today) >= 60_000L) today else today - 1; var n = 0; while (heardOn(d) >= 60_000L) { n++; d-- }; return n }
    /** How many [span]s back from [today] there is anything to see. */
    fun back(span: StatSpan, today: Int): Int { val f = first ?: return 0; if (span == StatSpan.All) return 0; var n = 0; while (n < 2000 && stretch(span, today, n).from > f) n++; return n }

    private class Sum(var song: PlaySong, val name: String, val by: String?) { var plays = 0; var ms = 0L; var art: String? = null; var most = 0; val each = HashMap<String, Int>()
        fun add(s: PlaySong, n: Int, t: Long) { plays += n; ms += t; val now = (each[s.same] ?: 0) + n; each[s.same] = now
            // Drawn and opened by its most played song; one that can be played before one only named.
            if (now > most || now == most && s.k.isNotEmpty() && song.k.isEmpty()) { most = now; if (s.k.isNotEmpty() || song.k.isEmpty()) song = s; s.p?.let { art = it } }
            if (art == null || art!!.startsWith(SONG_ART) && s.p?.startsWith("http") == true) art = s.p ?: art }
        fun done(key: String) = Ranked(key, name, by, art, plays, ms, song) }

    fun listening(of: StatStretch, today: Int): Listening {
        val ours = plays.filter { it.day in of }; val old = if (of.span == StatSpan.All) undated else emptyList()
        val artists = LinkedHashMap<String, Sum>(); val albums = LinkedHashMap<String, Sum>(); val songs = LinkedHashMap<String, Sum>()
        fun add(s: PlaySong, n: Int, ms: Long) {
            songs.getOrPut(s.same) { Sum(s, s.t, s.a) }.add(s, n, ms)
            val who = s.lead; val w = who?.let { SongSort.plain(it) }
            if (!w.isNullOrEmpty() && !unknown(who)) artists.getOrPut(w) { Sum(s, who, null) }.add(s, n, ms)
            val b = s.b?.takeIf { it.isNotBlank() && !unknown(it) }; if (b != null) albums.getOrPut(SongSort.plain(b) + "|" + w.orEmpty()) { Sum(s, b, who) }.add(s, n, ms)
        }
        for (p in ours) add(p.song, 1, p.ms)
        var guessed = ours.any { it.guessed }; var oldMs = 0L
        for (u in old) { val long = u.song.ms.takeIf { it > 0 } ?: GUESS; add(u.song, u.plays, long * u.plays); oldMs += long * u.plays; guessed = true }
        fun ranked(m: Map<String, Sum>) = m.entries.map { (k, s) -> s.done(k) }.sortedWith(compareByDescending<Ranked> { it.plays }.thenByDescending { it.ms }.thenBy { it.name })
        val who = ranked(artists)
        val dated = if (of.span == StatSpan.All) days.values.sum() else (of.from..of.to).sumOf { heardOn(it) }
        val hours = LongArray(24); for ((s, ms) in slots) { val at = s * HALF_HOUR * 1000; if (day(at) in of) hours[((at + zone(at)).mod(DAY_MS) / 3_600_000L).toInt()] += ms }
        val more = if (of.span == StatSpan.All) null else { val f = first ?: today; val was = stretch(of.span, of.from - 1)
            // A week, month or year still going on is held against the same days of the one before.
            if (was.to < f) null else { val long = if (today in of) today - of.from else of.to - of.from; val to = if (today in of) minOf(was.from + long, was.to) else was.to
                val then = (was.from..to).sumOf { heardOn(it) }; if (then <= 0) null else dated - then } }
        return Listening(of, dated + oldMs, ours.size + old.sumOf { it.plays }, songs.size, artists.size, guessed, mapOf(Rank.Artists to who, Rank.Albums to ranked(albums), Rank.Songs to ranked(songs)), bars(of, today), hours, more,
            if (of.span == StatSpan.All || of.from <= (first ?: today)) emptyList() else who.filter { (firstHeard[it.key] ?: Int.MIN_VALUE) in of })
    }
    private fun unknown(x: String) = Regex("(?i)<?unknown( (artist|album))?>?").matches(x.trim())
    private fun bars(of: StatStretch, today: Int): List<StatBar> = when (of.span) {
        StatSpan.Week, StatSpan.Month -> (of.from..of.to).map { StatBar(it, heardOn(it)) }
        StatSpan.Year -> civil(of.from).first.let { y -> (1..12).map { m -> month(y * 12 + m - 1) } }
        StatSpan.All -> { val (fy, fm, _) = civil(first ?: today); val (ty, tm, _) = civil(today); val from = fy * 12 + fm - 1; val to = ty * 12 + tm - 1
            if (first == null) emptyList() else if (to - from < 24) (minOf(from, to - 5)..to).map(::month)
            else (fy..ty).map { y -> (0..11).map { month(y * 12 + it) }.let { ms -> StatBar(ms.first().day, ms.sumOf { it.ms }) } } }
    }
    private val months by lazy { HashMap<Int, Long>().also { for ((d, ms) in days) { val (y, m, _) = civil(d); val k = y * 12 + m - 1; it[k] = (it[k] ?: 0) + ms } } }
    private fun month(n: Int) = StatBar(epochDay(n.floorDiv(12), n.mod(12) + 1, 1), months[n] ?: 0)
}
