package com.streamlah

const val FINISHED = 0.9f
const val CHECK_EVERY_MS = 6L * 60 * 60 * 1000
private const val MONTH_MS = 30L * 24 * 60 * 60 * 1000

/** The same for an episode's every dub and server: watched is watched. */
val Episode.id get() = if (number != null) "${season ?: 1}:$number" else chapterAddress(data)?.let { "u${it.hashCode()}" } ?: "d${data.hashCode()}"

/**
 * What [Episode.id] was before a chapter of a Mihon extension's was known by its address: where it still is under that
 * (a mark, what the library's update had), it is the same chapter. Null where the id didn't change.
 */
val Episode.formerId get() = if (number == null && chapterAddress(data) != null) "d${data.hashCode()}" else null

/**
 * A Mihon (or Aniyomi) extension's chapter, as the host gives it (`{"url":…,"name":…,"number":…,"scanlator":…,"date":…}`):
 * its address, as written there. One without a whole number (44.5) is known by it, as Mihon knows its chapters: the rest
 * of what its source says of it (a date as "3 weeks ago", a memo) can change from one asking to the next, and such a
 * chapter came back new and unread at every update (Discord: Dusht, Updates full of them though read in Komikku).
 */
internal fun chapterAddress(data: String): String? {
    if (!data.startsWith("{\"url\":\"") || !data.contains(",\"scanlator\":")) return null
    var i = 8
    while (i < data.length) {
        when (data[i]) { '\\' -> i += 2; '"' -> return data.substring(8, i); else -> i++ }
    }
    return null
}

/** A chapter's or an episode's address at its source, as its host gave it; null for data of another form. */
internal fun addressIn(data: String): String? = if (!data.startsWith("{")) null else runCatching { ((kotlinx.serialization.json.Json.parseToJsonElement(data) as? kotlinx.serialization.json.JsonObject)?.get("url") as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content }.getOrNull()

/** "S2 E13", "E13" for a show without seasons, or nothing. */
/** The way to a title's page, said by what is on it: its episodes, its chapters, or (a film, or what it is isn't known) its details. */
fun detailsWord(t: Title) = when {
    t.read -> tr("Chapters and details")
    t.type in setOf("TvSeries", "Anime", "OVA", "AsianDrama", "Cartoon") -> tr("Episodes and details")
    else -> tr("Details")
}

fun place(season: Int?, number: Int?): String? = number?.let { if (season != null && season > 0) "S$season E$it" else "E$it" }

fun finished(positionMs: Long, durationMs: Long) = durationMs > 0 && positionMs.toFloat() / durationMs >= FINISHED

/**
 * [e]'s track in the order it plays, whichever way round the source lists it. Season 0 is the extras (Cinemeta's specials, which
 * the add-ons have no streams for): not in the story's track, so Play begins at S1 E1 and the finale has no special after it;
 * an extra's own track has them after the story.
 */
fun queue(all: List<Episode>, e: Episode): List<Episode> {
    val dubbed = all.filter { it.dub == e.dub }
    val track = if (e.season == 0) dubbed else dubbed.filter { it.season != 0 }.ifEmpty { dubbed }
    return if (track.all { it.number != null }) track.sortedWith(compareBy({ (it.season ?: 1).let { s -> if (s == 0) Int.MAX_VALUE else s } }, { it.number })) else track
}

/**
 * [e], opened by itself (Keep watching, a friend's moment), among its title's episodes: by its data, its address, else its season and number,
 * else a name only one of them has (a source whose links change and whose episodes have no numbers). Null where none is it.
 */
fun placeOf(all: List<Episode>, e: Episode): Episode? =
    all.firstOrNull { it.data == e.data } ?: sameAddress(all, e.data)
        ?: e.number?.let { n -> all.filter { it.number == n && (it.season ?: 1) == (e.season ?: 1) }.let { same -> same.firstOrNull { it.dub == e.dub } ?: same.firstOrNull() } }
        ?: e.name?.takeIf { it.isNotBlank() }?.let { n -> all.singleOrNull { it.name == n } }

/** The chapter of [all] at the address [data] has, whatever else its source says of it by now ([chapterAddress]). */
internal fun sameAddress(all: List<Episode>, data: String): Episode? = chapterAddress(data)?.let { a -> all.firstOrNull { chapterAddress(it.data) == a } }

private fun locate(all: List<Episode>, p: Progress) =
    all.firstOrNull { it.data == p.data } ?: p.number?.let { n -> all.firstOrNull { (it.season ?: 1) == (p.season ?: 1) && it.number == n } }

/**
 * Where Keep watching stands after [p] was watched: on the same episode, on the next one, caught up with a show that goes on,
 * or (null) done with. Without [d] a finished episode waits for the next look.
 */
fun settle(p: Progress, d: Details?): Progress? {
    val done = finished(p.positionMs, p.durationMs)
    val plain = p.copy(caughtUp = false, newEpisode = false)
    if (!done || d == null) return plain
    if (d.episodes.isEmpty()) return null
    val at = locate(d.episodes, p) ?: return plain
    val line = queue(d.episodes, at)
    val next = line.getOrNull(line.indexOf(at) + 1)
    return when {
        next != null -> onto(p, next, d)
        d.ended -> null
        else -> plain.copy(caughtUp = true, statusKnown = d.status != null)
    }
}

/** Brought from another app without its title's page being opened: what plays it isn't known yet, only its season, episode and place. */
val Progress.unplaced get() = data.isEmpty()
/** [p], [unplaced], once its title's page is here ([d]): with what plays it, or gone on from as [settle] says. As it was, looked at [now], where the page hasn't its episode. */
fun placed(p: Progress, d: Details, now: Long): Progress? {
    if (p.address?.startsWith(PLACE_MARK) == true) return placedKoto(p, d, now)
    // By its address first, where the backup had one; what is read then by its name: two groups' chapter 12 differ by it, and 44.5 has no whole number.
    val e = p.address?.let { a -> d.episodes.firstOrNull { addressIn(it.data) == a } }
        ?: p.episode?.takeIf { p.title.read && it.isNotBlank() }?.let { n -> d.episodes.singleOrNull { it.name == n } }
        ?: locate(d.episodes, p) ?: p.number?.let { n -> d.episodes.firstOrNull { it.number == n } }
        ?: (if (d.episodes.isEmpty()) d.movieData else d.episodes.singleOrNull()?.data?.takeIf { p.number == null })?.let { Episode(null, null, null, it, null, null, null) }
        ?: return p.copy(checkedAt = now)
    return settle(p.copy(address = null, data = e.data, episode = e.name, season = e.season, number = e.number, art = e.poster ?: d.background ?: p.art, backdrop = d.background ?: p.backdrop), d)
}

/** [k], Kototoro's place of [t], in Keep reading before its page is seen: its chapter is known only by a hash and how far through it was, kept as its address. */
fun unplacedKoto(t: Title, key: String, k: KotoPlace): Progress { val (mark, _) = k.asMark(key)
    return Progress(t, "", null, if (k.whole) 1 else if (t.read) k.page + 1L else k.page.toLong().coerceAtLeast(1), if (k.whole) 1 else 0, k.at, art = t.poster, address = "$PLACE_MARK${k.percent}@$mark") }
private fun placedKoto(p: Progress, d: Details, now: Long): Progress? {
    val said = p.address!!.removePrefix(PLACE_MARK)
    val (key, k) = placeOf(said.substringAfter('@'), said.substringBefore('@').toFloatOrNull() ?: -1f) ?: return p.copy(checkedAt = now)
    fun on(data: String, name: String?, e: Episode?, i: Int) = p.copy(address = null, data = data, episode = name, season = e?.season, number = e?.number, art = d.background ?: p.art, backdrop = d.background ?: p.backdrop,
        // A page, of what is read; of what plays, how far in ms, its length by how far of it that is.
        durationMs = if (k.whole) 1 else if (p.title.read) 0 else k.within(i)?.let { (p.positionMs / it).toLong() } ?: 0)
    if (d.episodes.isEmpty()) return d.movieData?.let { if (k.whole) null else on(it, null, null, 0) } ?: if (d.movieData != null) null else p.copy(checkedAt = now)
    val i = placeAt(d.episodes, key, p.title.url, k)?.first ?: return p.copy(checkedAt = now)
    return settle(on(d.episodes[i].data, d.episodes[i].name, d.episodes[i], i), d)
}

private fun onto(p: Progress, e: Episode, d: Details) = p.copy(
    data = e.data, episode = e.name, season = e.season, number = e.number, positionMs = 0, durationMs = 0,
    art = e.poster ?: d.background ?: p.art, caughtUp = false, newEpisode = false, within = 0f,
)

/** A caught-up show asked again: its next episode with the mark, gone when it has ended, or as it was. */
fun recheck(p: Progress, d: Details, seen: Set<String>, now: Long): Progress? {
    val at = locate(d.episodes, p) ?: return p.copy(checkedAt = now)
    val line = queue(d.episodes, at)
    val next = line.drop(line.indexOf(at) + 1).firstOrNull { it.id !in seen }
    return when {
        next != null -> onto(p, next, d).copy(newEpisode = true, at = now, checkedAt = now)
        d.ended -> null
        else -> p.copy(checkedAt = now, statusKnown = d.status != null, caughtUp = true)
    }
}

/**
 * The same title played from two sources is one card, the newest (Discord "Duplication in continue watching": two Fool Nights):
 * its name, its year (within one, where both say it), whether it is read and whether it is a film all alike. It goes on from the
 * one it was last played from, at that one's own place, so a source cut otherwise never starts at another's time.
 */
fun twins(a: Title, b: Title) = a.key == b.key || (a.read == b.read && film(a) == film(b) && sameTitle(a, b.name, b.year))
private fun film(t: Title) = t.type == "Movie" || t.type == "AnimeMovie"
fun <K> oncePerTitle(newestFirst: List<Progress>, /** Kept apart where it differs: a title's category, each with its own Keep watching. */ apart: (Progress) -> K): List<Progress> {
    // Found by name and by key: each held against every other, a thousand titles were half a million names read on every look at Home.
    val named = HashMap<String, ArrayList<Pair<Progress, K>>>(); val keyed = HashMap<String, ArrayList<Pair<Progress, K>>>()
    return newestFirst.filter { p ->
        val a = apart(p); val plain = plainTitle(p.title.name); val key = p.title.key
        fun had(l: List<Pair<Progress, K>>?) = l != null && l.any { (o, b) -> b == a && twins(o.title, p.title) }
        if (had(keyed[key]) || plain.isNotEmpty() && had(named[plain])) return@filter false
        keyed.getOrPut(key) { ArrayList(1) } += p to a
        if (plain.isNotEmpty()) named.getOrPut(plain) { ArrayList(1) } += p to a
        true
    }
}

/** How many titles Keep watching keeps in each category ([newestOfEach]). */
const val WATCHING_KEPT = 200
/** And Keep reading: a reader's history in Mihon is a list of thousands (Discord: 17 came of 1,300, then no more than 200 would have stayed). */
const val READING_KEPT = 5000
/** How many it kept of all categories together, before each had its own ([Sync]: those pushed out then come back). */
const val WATCHING_KEPT_ONCE = 80
/**
 * [newestFirst] with at most [most] of each category ([READING_KEPT] of what is read): many titles tried in one leave the others' as they are (the owner: an evening
 * of trying sources had pushed out all that was being watched).
 */
fun newestOfEach(newestFirst: List<Progress>, most: Int = WATCHING_KEPT, kind: (Progress) -> Media): List<Progress> {
    if (newestFirst.size <= most) return newestFirst
    val had = HashMap<Media, Int>()
    return newestFirst.filter { p -> val k = kind(p); val n = (had[k] ?: 0) + 1; had[k] = n; n <= if (k == Media.Manga || k == Media.Novels) maxOf(most, READING_KEPT) else most }
}

/**
 * The same title finished on two sources is one in Completed, as it was finished last ([twins]; the owner: Harry Potter twice,
 * watched again on another source). Of one name, those a year apart from any already together stay a title of their own, so one
 * whose source gives no year doesn't bring a film and its remake together.
 */
fun oncePerFinish(newestFirst: List<Done>): List<Done> {
    val named = HashMap<String, ArrayList<ArrayList<Done>>>()
    return newestFirst.filter { x ->
        val plain = plainTitle(x.title.name); if (plain.isEmpty()) return@filter true
        val groups = named.getOrPut(plain) { ArrayList(1) }
        val its = groups.firstOrNull { g -> g.all { twins(it.title, x.title) } }
        if (its != null) its += x else groups += arrayListOf(x)
        its == null
    }
}
/**
 * [done] with the title of [key] taken out of Completed: with it the same title as finished on other sources before it, or one of
 * those would come up in its place. One finished since stays, as do the marks on their episodes.
 */
fun unfinished(done: Map<String, Done>, key: String): Map<String, Done> {
    val x = done[key] ?: return done; val pre = key.substringBefore('|') + "|"
    return done.filter { (k, v) -> k != key && !(k.startsWith(pre) && v.at <= x.at && twins(v.title, x.title)) }
}

/** A caught-up show whose source never says whether it goes on leaves the row after a month. */
fun shows(p: Progress, now: Long) = !p.caughtUp || p.statusKnown || now - p.at < MONTH_MS

fun due(p: Progress, now: Long) = (p.caughtUp || finished(p.positionMs, p.durationMs)) && now - p.checkedAt >= CHECK_EVERY_MS
