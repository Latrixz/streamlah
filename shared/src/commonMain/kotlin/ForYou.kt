package com.streamlah

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.serialization.json.Json

/** For you's file: what isn't known now is left as it was. */
private val cacheJson = Json { ignoreUnknownKeys = true }

/*
 * For you: what a profile may like next, worked out on this device. What it finished, saved, watched past its middle and said it
 * likes, here and on the trackers it is signed in to, points to TMDB's (films and shows) and AniList's (anime) recommendations after those titles; each title they point
 * to is scored by how many point to it and how much they count, then by how near its genres and language are to the profile's.
 * What it didn't like (said so, or gave four of ten or less on a tracker) points to nothing and counts against what is like it.
 * What the profile saw, saved or said it isn't interested in is left out. Nothing is sent anywhere but TMDB and AniList, as Explore does.
 */

/** One of what TMDB or AniList recommends after a title: itself, its genres, its language (AniList: its country), whether it is for adults, how many voted. */
@Serializable data class Cand(val title: Title, val genres: List<String> = emptyList(), val lang: String? = null, val adult: Boolean = false, val votes: Int = 0)
/** What is known of a title the profile liked: when it was asked, its genres and language, and what comes after it, in TMDB's or AniList's order. */
@Serializable data class Seeded(val at: Long, val genres: List<String> = emptyList(), val lang: String? = null, val recs: List<Cand> = emptyList())
/** Which of TMDB's or AniList's a source's title is (its key there, "tmdb|movie/27205"); null where none was surely it. When it was looked for. */
@Serializable data class Known(val ref: String? = null, val at: Long = 0)
/** This device's: what was looked for, so it isn't asked again for a week. */
@Serializable data class ForYouCache(val refs: Map<String, Known> = emptyMap(), val seeds: Map<String, Seeded> = emptyMap())

/** Something the profile showed it likes, or not ([weight] below none): the title, how much it counts (newer more), when, whether it was watched (for Because you watched), and whether the profile said so itself ([said]). */
class Seed(val title: Title, val weight: Double, val at: Long, val watched: Boolean, val said: Boolean = false)
/** From this rating on (of ten, on a tracker) a title was liked; up to the other, it wasn't. */
private const val LIKED_FROM = 8
private const val DISLIKED_TO = 4
/** A title For you suggests: how well it fits, and the names of the profile's titles that point to it, the most first. */
@Immutable class Suggestion(val title: Title, val score: Double, val because: List<String>, /** For adults, as TMDB or AniList says. */ val adult: Boolean = false)

/** For you's answer for one kind (films and shows, or anime): the best first, the rows of Because you watched, and the genres it sees most. */
@Immutable class Picks(
    val all: List<Suggestion>, val rows: List<Pair<String, List<Suggestion>>>, private val scores: Map<String, Double>,
    /** Each of the genres the profile watches most, and its share. */
    val taste: List<Pair<String, Double>>, /** What it said it isn't interested in, or didn't like. */ private val not: (Title) -> Boolean = { false }, private val seen: (Title) -> Boolean,
) {
    private val byKey = all.associateBy { it.title.key }
    fun pick(t: Title) = byKey[t.key]
    /** Already seen, saved or begun: For you never suggests it. */
    fun saw(t: Title) = seen(t)
    /**
     * A title page's More like this, in this profile's order: those that fit it best first (up to three [marked] For you, where they
     * are among its best), the rest as they came, and those seen at the end.
     */
    fun arrange(related: List<Title>): Triple<List<Title>, Set<String>, Set<String>> {
        if (all.isEmpty() && scores.isEmpty()) return Triple(related, emptySet(), related.filter(seen).mapTo(HashSet()) { it.key })
        val gone = related.filter(seen).mapTo(HashSet()) { it.key }
        val fresh = related.filter { it.key !in gone }
        val ranked = fresh.sortedByDescending { if (not(it)) -2.0 else scores[it.key] ?: -1.0 }
        val best = all.take(60).mapTo(HashSet()) { it.title.key }
        val marked = ranked.filter { it.key in best }.take(3).mapTo(HashSet()) { it.key }
        return Triple(ranked + related.filter { it.key in gone }, marked, gone)
    }
    companion object { val None = Picks(emptyList(), emptyList(), emptyMap(), emptyList()) { false } }
}

/** Whether [t] is one of [names] ([plain]), of its year or the one beside it, or where either's isn't known. */
private fun named(names: Map<String, List<Int?>>, t: Title) = names[plain(t.name)]?.any { y -> y == null || t.year == null || abs(y - t.year) <= 1 } == true
/** The titles' names and years, as [named] asks of them. */
private fun namesOf(titles: Iterable<Title>): Map<String, List<Int?>> { val out = HashMap<String, MutableList<Int?>>(); for (t in titles) out.getOrPut(plain(t.name)) { ArrayList() } += t.year; return out }
/** A name as it is compared: small letters and digits only. */
private fun plain(n: String) = n.lowercase().filter { it.isLetterOrDigit() }

/**
 * For you's scores, from [seeds] (each with what is known of it), leaving out what is [seenKeys] or by name and year [seenNames],
 * and what the profile isn't interested in ([not], or by name and year [notNames]). A seed that wasn't liked takes from what comes after
 * it, which goes where it points there more than those liked do; genres it turned down ([notGenres], how often) count against a title. Titles for
 * adults only where [adult]. [day] turns Because you watched to other titles day by day.
 */
fun rankForYou(seeds: List<Pair<Seed, Seeded>>, seenKeys: Set<String>, seenNames: Map<String, List<Int?>>, not: Set<String>, notGenres: Map<String, Int>, adult: Boolean, day: Long, notNames: Map<String, List<Int?>> = emptyMap()): Picks {
    class Acc(val c: Cand) { var sum = 0.0; val by = LinkedHashMap<String, Double>() }
    val acc = LinkedHashMap<String, Acc>()
    val genreW = HashMap<String, Double>(); val langW = HashMap<String, Double>()
    val (liked, disliked) = seeds.partition { it.first.weight > 0 }
    for ((s, info) in liked) {
        for (g in info.genres.distinct()) genreW[g] = (genreW[g] ?: 0.0) + s.weight
        info.lang?.let { langW[it] = (langW[it] ?: 0.0) + s.weight }
        val n = info.recs.size
        for ((i, c) in info.recs.withIndex()) {
            if (c.adult && !adult) continue
            val a = acc.getOrPut(c.title.key) { Acc(c) }
            // The first TMDB names count more than its twentieth.
            val w = s.weight * (1.0 - i / (n + 10.0))
            a.sum += w; a.by[s.title.name] = (a.by[s.title.name] ?: 0.0) + w
        }
    }
    for ((s, info) in disliked) for ((i, c) in info.recs.withIndex()) acc[c.title.key]?.let { it.sum += s.weight * (1.0 - i / (info.recs.size + 10.0)) }
    val seen = { t: Title -> t.key in seenKeys || named(seenNames, t) }
    val no = { t: Title -> t.key in not || named(notNames, t) }
    val total = genreW.values.sum()
    val taste = genreW.entries.sortedByDescending { it.value }.take(8).map { it.key to it.value / total }
    val top = acc.values.maxOfOrNull { it.sum }?.takeIf { it > 0 } ?: return Picks(emptyList(), emptyList(), emptyMap(), taste, no, seen)
    val gTop = genreW.values.maxOrNull() ?: 1.0; val lTop = langW.values.maxOrNull() ?: 1.0
    fun score(a: Acc): Double {
        val c = a.c
        val g = if (c.genres.isEmpty()) 0.0 else c.genres.sumOf { (genreW[it] ?: 0.0) / gTop } / c.genres.size
        val l = c.lang?.let { (langW[it] ?: 0.0) / lTop } ?: 0.0
        // Its rating counts a little, where enough voted for it to mean something.
        val q = c.title.score?.takeIf { c.votes >= 30 }?.let { it / 10 } ?: .5
        // A genre turned down counts against it the less, the more the profile watches of it.
        val off = (c.genres.sumOf { (notGenres[it] ?: 0) * (1 - (genreW[it] ?: 0.0) / gTop) } * .06).coerceAtMost(.3)
        return a.sum.coerceAtLeast(0.0) / top * .6 + g * .2 + l * .1 + q * .1 - off
    }
    val scores = acc.mapValues { score(it.value) }
    val out = acc.values.filter { it.sum > 0 && !no(it.c.title) && !seen(it.c.title) }
    val all = out.map { a -> Suggestion(a.c.title, scores.getValue(a.c.title.key), a.by.entries.sortedByDescending { it.value }.map { it.key }.take(2), a.c.adult) }.sortedByDescending { it.score }
    // Because you watched: two of the four last watched, other ones each day; each its own recommendations, in this profile's order.
    val watched = liked.filter { it.first.watched }.sortedByDescending { it.first.at }.distinctBy { plain(it.first.title.name) }.take(4)
    val rows = if (watched.isEmpty()) emptyList() else {
        val n = watched.size
        listOf(day.mod(n), (day + 1).mod(n)).distinct().map { watched[it] }.mapNotNull { (s, info) ->
            val l = info.recs.filter { c -> !no(c.title) && (!c.adult || adult) && !seen(c.title) && (acc[c.title.key]?.sum ?: 0.0) > 0 }.map { c -> Suggestion(c.title, scores[c.title.key] ?: 0.0, listOf(s.title.name), c.adult) }.sortedByDescending { it.score }
            if (l.size >= 4) s.title.name to l else null
        }
    }
    return Picks(all, rows, scores, taste, no, seen)
}

/** A title finished and not yet rated: when (0 where that isn't known), or the tracker that says so. */
@Immutable data class ToRate(val title: Title, val at: Long, val tracker: Tracker? = null)
/**
 * What the profile in use finished, here or on a tracker, and neither rated there nor said anything of here: the last finished
 * first, each title once. Nothing in a private space, or with For you off.
 */
fun Store.toRate(): List<ToRate> {
    if (space != null || !forYouOn) return emptyList()
    val s = saved; val pre = s.profile + "|"; val lists = trackers.lists.all
    val said = s.taste.filterKeys { it.startsWith(pre) }
    val gone = namesOf(said.values.map { it.title } + lists.values.flatten().filter { it.rating != null && !it.manga }.map { it.title })
    val all = s.done.filterKeys { it.startsWith(pre) }.values.map { ToRate(it.title, it.at) } +
        lists.flatMap { (k, l) -> l.filter { it.shelf == OnList.Completed && !it.manga }.map { ToRate(it.title, it.at, k) } }
    val seen = HashMap<String, MutableList<Int?>>()
    return all.filter { pre + it.title.key !in said && forYou.counts(it.title) && !named(gone, it.title) }.sortedByDescending { it.at }
        .filter { x -> !named(seen, x.title).also { had -> if (!had) seen.getOrPut(plain(x.title.name)) { ArrayList() } += x.title.year } }
}

/** For you, for the profile in use: worked out again as what it watched, saved or said changes ([refresh]). */
class ForYou(private val store: Store) {
    var films by mutableStateOf(Picks.None); private set
    var anime by mutableStateOf(Picks.None); private set
    /** Films and shows' ([anime] false), or anime's. */
    fun of(anime: Boolean) = if (!store.forYouOn) Picks.None else if (anime) this.anime else films
    private var cache: ForYouCache? = null
    private var job: Job? = null
    private val file = "for-you.json"

    /** Shown as they are and never worked out again: a test's own pages. */
    internal fun fix(films: Picks, anime: Picks = Picks.None) { fixed = true; job?.cancel(); this.films = films; this.anime = anime }
    private var fixed = false
    /** Worked out again, a moment after it is asked (several changes come together): what is known at once, then what had to be looked for. */
    fun refresh() {
        if (fixed) return
        job?.cancel()
        job = store.scope.launch { delay(300); try { run() } catch (e: CancellationException) { throw e } catch (_: Throwable) {} }
    }

    private suspend fun run() {
        // A private space's watching isn't counted, and shows none.
        if (store.space != null) { films = Picks.None; anime = Picks.None; return }
        // Turned off: nothing worked out, nor anything asked. What it knew is kept for when it is on again.
        if (!store.forYouOn) return
        val c = cache ?: (runCatching { store.platform.read(file)?.let { cacheJson.decodeFromString(ForYouCache.serializer(), it) } }.getOrNull() ?: ForYouCache()).also { cache = it }
        val seeds = withContext(Dispatchers.Default) { seeds() }
        work(seeds, c)
        val now = store.platform.now()
        val refs = HashMap(c.refs); val seeded = HashMap(c.seeds); var changed = false
        // The thirty that count most, and the ten disliked most, looked for where they weren't (again after three days where none was surely it); films and
        // shows only with a TMDB key, so none is set down as not found for want of one.
        val top = seeds.filter { it.weight > 0 }.sortedByDescending { it.weight }.take(30) + seeds.filter { it.weight < 0 }.sortedBy { it.weight }.take(10)
        val asks = top.filter { s -> refs[s.title.key].let { it == null || it.ref == null && now - it.at > 3 * DAY_MS } && (store.explore.hasKey || s.title.source == ANILIST || isAnime(s.title)) }
        // Home comes first as the app opens: TMDB and AniList are asked a little after.
        val stale = { r: String -> seeded[r].let { it == null || now - it.at > 7 * DAY_MS } }
        if (!warm && (asks.isNotEmpty() || top.any { refs[it.title.key]?.ref?.let(stale) == true })) { delay(wait); warm = true }
        coroutineScope {
            asks.chunked(4).forEach { some ->
                some.map { s -> async { s to runCatching { refOf(s.title) } } }.awaitAll().forEach { (s, r) ->
                    r.onSuccess { refs[s.title.key] = Known(it, now); changed = true }.onFailure { if (it is CancellationException) throw it }
                }
            }
            val wanted = top.mapNotNull { refs[it.title.key]?.ref }.distinct().filter(stale)
            wanted.chunked(4).forEach { some ->
                some.map { r -> async { r to runCatching { if (r.startsWith("$ANILIST|")) store.explore.tasteOfAnime(r.substringAfter('|')) else store.explore.tasteOfTmdb(r.substringAfter('|')) } } }.awaitAll().forEach { (r, got) ->
                    got.onSuccess { if (it != null) { seeded[r] = it; changed = true } }.onFailure { if (it is CancellationException) throw it }
                }
            }
        }
        if (!changed) return
        // The newest kept: what was looked for of 600 titles, and what comes after 300.
        val keptRefs = refs.entries.sortedByDescending { it.value.at }.take(600).associate { it.key to it.value }
        val used = keptRefs.values.mapNotNullTo(HashSet()) { it.ref }
        val keptSeeds = seeded.filterKeys { it in used }.entries.sortedByDescending { it.value.at }.take(300).associate { it.key to it.value }
        val next = ForYouCache(keptRefs, keptSeeds); cache = next
        runCatching { store.platform.write(file, cacheJson.encodeToString(ForYouCache.serializer(), next)) }
        work(seeds, next)
    }

    /**
     * What the profile in use showed it likes: finished (most), said it likes, in My list, watched past its middle, begun; newer counts
     * more. The trackers' lists count so too, for what isn't here already. What it said it didn't like, or gave little on a tracker, is
     * below none; what it said here goes before what a tracker has.
     */
    private fun seeds(): List<Seed> {
        val s = store.saved; val pre = s.profile + "|"; val now = store.platform.now()
        fun fade(at: Long) = if (at <= 0) 1.0 else .5.pow((now - at).coerceAtLeast(0) / (180.0 * DAY_MS))
        val out = LinkedHashMap<String, Seed>()
        fun add(t: Title, w: Double, at: Long, watched: Boolean) {
            if (!counts(t)) return
            val x = Seed(t, w * fade(at), at, watched)
            val had = out[t.key]
            if (had == null || had.weight < x.weight) out[t.key] = if (had != null && had.watched && !x.watched) Seed(t, x.weight, x.at, true) else x
        }
        for ((k, d) in s.done) if (k.startsWith(pre)) add(d.title, 3.0, d.at, true)
        for (t in s.library) add(t, 2.0, 0, false)
        for (p in s.history) { val f = if (p.durationMs > 0) p.positionMs.toDouble() / p.durationMs else 0.0; if (f >= .5) add(p.title, 1.5, p.at, true) else if (f >= .15) add(p.title, .8, p.at, false) }
        val here = namesOf(out.values.map { it.title })
        val said = s.taste.filterKeys { it.startsWith(pre) }.values.filter { !it.skip && counts(it.title) }; val spoken = namesOf(said.map { it.title })
        val lists = store.trackers.lists
        for (x in (lists.all.values + lists.more.values).flatten()) {
            val given = x.rating?.takeIf { !named(spoken, x.title) }
            if (x.manga || !counts(x.title)) continue
            if (given != null && given <= DISLIKED_TO) { out[x.title.key] = Seed(x.title, -1.5 * fade(x.at), x.at, false, said = true); continue }
            if (given != null && given >= LIKED_FROM) { add(x.title, 3.0, x.at, x.shelf != OnList.Planning); continue }
            if (named(here, x.title)) continue
            when (x.shelf) {
                OnList.Completed -> add(x.title, 2.5, x.at, true)
                OnList.Watching -> add(x.title, 1.2, x.at, (x.seen ?: 0) > 0)
                OnList.Planning -> add(x.title, .8, x.at, false)
                OnList.Paused, OnList.Dropped -> {}
            }
        }
        for (t in said) {
            val had = out[t.title.key]
            out[t.title.key] = if (t.like) Seed(t.title, maxOf(3.0 * fade(t.at), had?.weight ?: 0.0), maxOf(t.at, had?.at ?: 0), had?.watched == true, true) else Seed(t.title, -2.0 * fade(t.at), t.at, false, true)
        }
        return out.values.toList()
    }
    private fun isAnime(t: Title) = t.type in setOf("Anime", "AnimeMovie", "OVA")
    /** TMDB and AniList were asked once since the app opened; how long after it they first are (a test's none). */
    private var warm = false
    internal var wait = 6_000L
    /** Whether For you takes [t] into account: a film or show, not what is read, live or a bare link. */
    fun counts(t: Title) = !t.read && t.type != "Live" && t.source != LIVE && t.source != DIRECT && store.opensHere(t)

    /** Which of TMDB's or AniList's [t] is, by its own, an IMDb id said or found, its details' ids, else its name and year (where names may be matched). */
    private suspend fun refOf(t: Title): String? {
        if (t.source == TMDB || t.source == ANILIST) return t.key
        val anime = isAnime(t)
        val d = store.known(t)
        if (anime) d?.ids?.get("anilist")?.let { return "$ANILIST|$it" }
        else {
            d?.ids?.get("tmdb")?.let { return "$TMDB|" + (if (t.isFilm || d.episodes.isEmpty()) "movie/" else "tv/") + it }
            (store.found(t)?.imdb ?: d?.ids?.get("imdb"))?.let { imdb -> store.explore.tmdbOfImdb(imdb)?.let { return "$TMDB|$it" } }
        }
        if (!store.prefs.matchNames) return null
        val name = untagged(t.name)
        if (anime) return store.explore.animeNamed(name, t.year)?.let { "$ANILIST|$it" }
        val show = t.type in setOf("TvSeries", "AsianDrama", "Cartoon")
        store.explore.lookUp(name, t.year, show)?.let { return "$TMDB|" + (if (show) "tv/" else "movie/") + it.tmdb }
        // Of a kind its source doesn't say: a show too.
        if (!show && !t.isFilm) store.explore.lookUp(name, t.year, true)?.let { return "$TMDB|tv/" + it.tmdb }
        return null
    }

    /** Both kinds' picks, from [seeds] and what is known of them in [c]. */
    private suspend fun work(seeds: List<Seed>, c: ForYouCache) {
        val (f, a) = withContext(Dispatchers.Default) { worked(seeds, c) }
        films = f; anime = a
    }
    private fun worked(seeds: List<Seed>, c: ForYouCache): Pair<Picks, Picks> {
        val s = store.saved; val pre = s.profile + "|"
        val known = seeds.mapNotNull { seed -> c.refs[seed.title.key]?.ref?.let { r -> c.seeds[r]?.let { Triple(seed, r, it) } } }
            // One title under several names (two sources', a tracker's) counts once: as the profile last said of it, else by the most it counts.
            .groupBy { it.second }.values.map { l -> l.filter { it.first.said }.maxByOrNull { it.first.at } ?: l.maxBy { it.first.weight } }
        // Seen: whatever the profile has, by TMDB's or AniList's key where it was found, else by its name and year.
        val mine = s.history.map { it.title } + s.done.filterKeys { it.startsWith(pre) }.values.map { it.title } + s.library +
            (store.trackers.lists.all.values + store.trackers.lists.more.values).flatMap { l -> l.filter { !it.manga }.map { it.title } }
        val seenKeys = mine.mapNotNullTo(HashSet()) { t -> if (t.explored) t.key else c.refs[t.key]?.ref }
        val seenNames = namesOf(mine)
        val against = s.taste.filterKeys { it.startsWith(pre) }.values.filter { !it.like }.map { it.title }
        // By TMDB's or AniList's key, where a source's title was found there too.
        val not = against.flatMapTo(HashSet()) { listOfNotNull(it.key, c.refs[it.key]?.ref) }
        // The genres of what it isn't interested in, as their recommendations said them.
        val cands = HashMap<String, Cand>(); for (x in c.seeds.values) for (r in x.recs) if (r.title.key !in cands) cands[r.title.key] = r
        val notGenres = HashMap<String, Int>(); for (k in not + known.filter { it.first.weight < 0 }.map { it.second }) for (g in cands[k]?.genres ?: c.seeds[k]?.genres.orEmpty()) notGenres[g] = (notGenres[g] ?: 0) + 1
        val day = store.platform.now().floorDiv(DAY_MS)
        fun of(anime: Boolean) = rankForYou(known.filter { it.second.startsWith("$ANILIST|") == anime }.map { it.first to it.third }, seenKeys, seenNames, not, notGenres, store.adult, day, namesOf(against))
        return of(false) to of(true)
    }
}
