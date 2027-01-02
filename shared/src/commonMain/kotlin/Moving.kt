package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/*
 * A title moved to another source with all that was done with it (wissem2410 and Du5ht, Discord; boards move-source-phone, -many and -wide):
 * a source goes bad, or gets its chapters late. What was read or watched, the place, bookmarks, My list and collections go along, to the
 * same place in each; downloads stay as they are. Chapters are matched by their number, episodes by season and number, never by their
 * place in the list. One title at a time ([MoveFinder]), or all of a source's ([MoveMany]). Undone as long as the app is open ([Moved]).
 */

private val halfIn = Regex("(?i)(?:\\bch(?:apter|ap)?|\\bcap(?:[ií]tulo)?|\\bep(?:isode)?|第)\\s*[.\\-#]?\\s*0*(\\d+\\.\\d+)")
/** The number of a chapter its source counts by none, as its name has it ("Vol.6 Ch.44.5"): "44.5". */
internal fun halfNumber(name: String?): String? = (numberInName(name)?.takeIf { '.' in it } ?: halfIn.find(name.orEmpty())?.groupValues?.get(1))?.trimEnd('0')?.trimEnd('.')

/** Which of [to]'s episodes is one of another source's. [flat]: chapters by their number alone, where neither side counts them anew in each volume. */
internal class SameEpisodes(val to: Details, reading: Boolean, fromIds: Collection<String>) {
    /** All there is of a film, or of a show of one episode. */
    val only: Episode? = to.episodes.singleOrNull() ?: if (to.episodes.isEmpty()) to.movieData?.let { Episode(to.title.name, null, null, it, null, null, null) } else null
    val film = to.episodes.isEmpty()
    private val numbered = to.episodes.filter { it.number != null }
    private fun once(ids: Collection<String>) = ids.toSet().let { s -> s.map { it.substringAfter(':') }.toSet().size == s.size }
    val flat = reading && once(numbered.map { it.id }) && once(fromIds.filter { ':' in it && it.substringAfter(':').toIntOrNull() != null })
    private fun key(id: String) = if (flat) id.substringAfter(':') else id
    private val byNumber = HashMap<String, Episode>().also { m -> for (e in numbered) key(e.id).let { k -> if (k !in m) m[k] = e } }
    private val byHalf = HashMap<String, Episode>().also { m -> for (e in to.episodes) if (e.number == null) halfNumber(e.name)?.let { n -> if (n !in m) m[n] = e } }
    fun byId(id: String): Episode? = byNumber[key(id)]
    fun of(season: Int?, number: Int?, name: String?): Episode? =
        if (number != null) byId("${season ?: 1}:$number")
        else halfNumber(name)?.let { byHalf[it] } ?: name?.trim()?.takeIf { it.isNotEmpty() }?.let { n -> to.episodes.filter { it.name?.trim().equals(n, true) }.distinctBy { it.id }.singleOrNull() }
    /** The last one before [season], [number] that is there. */
    fun before(season: Int?, number: Int): Episode? = numbered.filter { if (flat) it.number!! < number else (it.season ?: 1) < (season ?: 1) && it.season != 0 || (it.season ?: 1) == (season ?: 1) && it.number!! < number }
        .maxWithOrNull(compareBy({ if (flat) 0 else it.season ?: 1 }, { it.number }))
    /** How far it goes. */
    val last: Episode? = numbered.filter { it.season != 0 }.maxWithOrNull(compareBy({ if (flat) 0 else it.season ?: 1 }, { it.number })) ?: to.episodes.lastOrNull()
}

/** What goes with [from] to [to], worked out before anything is changed. */
@Immutable class MovePlan(val from: Title, val to: Title, val progress: Progress?, val marks: Map<String, Float>,
    /** Chapters or episodes finished that go along; and those finished it doesn't have, as they are called. */ val done: Int, val lost: List<String>, /** Finished ones that can't be told: known by their address alone, on a source that doesn't answer. */ val unknown: Int,
    /** By the key each is kept under now. */ val bookmarks: Map<String, Bookmark>, /** Those whose chapter isn't there: they stay with the old one. */ val left: Int,
    /** The chapter or episode one is at, and the same there; null where it hasn't it. */ val at: Episode?, val there: Episode?, /** The page or the minute goes along. */ val inside: Boolean,
    val last: Episode?, val film: Boolean, val shelved: Shelved?, val news: List<NewChapter>,
    /** What it was worked out from: read on since, it is worked out again. */ val was: Progress?, val wasMarks: Map<String, Float>, val profile: String, val space: String?) {
    /** It has the place one is at, or there is none. */
    val reaches get() = at == null || there != null
}

/** Where one is in [t]: as Keep watching has it, else the last one finished. */
internal fun Store.placeIn(t: Title): Episode? = progress(t)?.let { Episode(it.episode, it.season, it.number, it.data, null, null, null) }
    ?: marks(t).filter { (id, v) -> v >= 1f && ':' in id }.keys.mapNotNull { id -> id.substringAfter(':').toIntOrNull()?.let { n -> (id.substringBefore(':').toIntOrNull() ?: return@mapNotNull null) to n } }
        .maxWithOrNull(compareBy({ it.first }, { it.second }))?.let { (s, n) -> Episode(null, s, n, "", null, null, null) }

/** What goes along with [from] to [to], whose page is [d]. [old]: its own page, where it can be had: only that tells which chapter one without a number was. */
internal fun Store.planMove(from: Title, to: Title, d: Details, old: Details?): MovePlan {
    val marks = marks(from); val p = progress(from); val same = SameEpisodes(d, from.read, marks.keys + old?.episodes.orEmpty().map { it.id })
    val named = old?.episodes.orEmpty().associateBy { it.id }
    val film = from.isFilm || same.film
    fun match(season: Int?, number: Int?, name: String?): Episode? = if (film && number == null) same.only else same.of(season, number, name)
    val kept = HashMap<String, Float>(); val lost = ArrayList<Pair<Double, String>>(); var done = 0; var unknown = 0
    fun keep(id: String, v: Float) { kept[id] = maxOf(kept[id] ?: 0f, v) }
    for ((id, v) in marks) {
        val n = id.substringAfter(':', "").toIntOrNull(); val s = id.substringBefore(':').toIntOrNull(); val e = named[id]
        val there = if (n != null && s != null) (if (film) same.only else same.byId(id)) else match(e?.season, e?.number, e?.name)
        if (there != null) { keep(there.id, v); if (v >= 1f) done++ }
        else {
            // One it hasn't got yet is read once it comes.
            if (n != null && s != null && !film) keep(if (same.flat) "${same.last?.season ?: 1}:$n" else id, v)
            val half = e?.let { halfNumber(it.name) }
            if (v >= 1f) if (n == null && e == null) unknown++ else lost += (n?.toDouble() ?: half?.toDoubleOrNull() ?: 0.0) to (if (n != null) (if (from.read) "$n" else place(s, n)!!) else half ?: e?.label ?: "?")
        }
    }
    val at = placeIn(from); val there = at?.let { match(it.season, it.number, it.name) }
    fun placed(e: Episode, whole: Boolean): Progress? {
        val q = p!!.copy(title = to, data = e.data, episode = e.name, season = e.season, number = e.number, art = e.poster ?: d.background ?: p.art, backdrop = d.background ?: p.backdrop, caughtUp = false, newEpisode = false, statusKnown = false, checkedAt = 0,
            subtitle = null, positionMs = if (whole) 1 else p.positionMs, durationMs = if (whole) 1 else p.durationMs, within = if (whole) 0f else p.within)
        // Finished there: on the next one, which this source may have though the other hadn't.
        return if (finished(q.positionMs, q.durationMs)) settle(q.copy(positionMs = 1, durationMs = 1), d) else q
    }
    val moved = if (p == null) null else if (there != null) placed(there, p.caughtUp) else at?.number?.let { same.before(at.season, it) }?.let { placed(it, true) }
    val marked = bookmarks(from)
    val books = marked.mapNotNull { (k, b) -> match(b.season, b.number, b.name)?.let { e -> k to b.copy(title = to, data = e.data, name = e.name ?: b.name, season = e.season, number = e.number) } }.toMap()
    val now = platform.now()
    val news = if (!from.forReading) emptyList() else chapterLog.news.filter { it.key == from.key }.mapNotNull { n -> match(n.season, n.number, n.name)?.let { e -> NewChapter(to.key, e.id, e.name, e.season, e.number, e.data, n.at) } }
    return MovePlan(from, to, moved, kept, done, lost.sortedBy { it.first }.map { it.second }.filter { it.isNotBlank() }, unknown, books, marked.size - books.size, at, there, p != null && there != null && p.positionMs > 0 && !finished(p.positionMs, p.durationMs), same.last, film,
        if (from.forReading) shelvedAfter(null, d, now).first else null, news, p, marks, saved.profile, spaceNow)
}

/** Everything kept of one title, and where in each list it is: to be put back as it was. */
@Immutable internal class KeptOf(val library: Int = -1, /** By collection: its place among the titles, and in the order arranged. */ val lists: Map<String, Pair<Int, Int>> = emptyMap(), val plans: Map<String, Int> = emptyMap(),
    val history: Progress? = null, val marks: Map<String, Float>? = null, val done: Done? = null, val taste: Taste? = null, val pick: Picked? = null, val match: Match? = null, val cover: Boolean = false, val bookmarks: Map<String, Bookmark> = emptyMap(), val terms: Map<String, Term> = emptyMap())

/** [own]: what is the profile's beside its shelf (Completed, bookmarks) too: never while its private space is open. */
internal fun Saved.keptOf(t: Title, own: Boolean): KeptOf {
    val k = t.key; val m = md5(k); val pk = "$profile|$k"
    return KeptOf(library.indexOfFirst { it.key == k }, collections.mapNotNull { c -> c.items.indexOfFirst { it.key == k }.takeIf { it >= 0 }?.let { c.id to (it to c.order.indexOf(m)) } }.toMap(),
        plans.mapNotNull { c -> c.order.indexOf(m).takeIf { it >= 0 }?.let { c.id to it } }.toMap(), history.firstOrNull { it.title.key == k }, marks[k],
        if (own) done[pk] else null, if (own) taste[pk] else null, if (own) picks[pk] else null, if (own) matches[k] else null, own && k in ownCovers, if (own) bookmarks.filterKeys { it.startsWith("$pk|") } else emptyMap(), if (own) glossary.filterKeys { it.startsWith("$pk|") } else emptyMap())
}
private fun <T> List<T>.with(at: Int, x: T) = toMutableList().also { it.add(at.coerceIn(0, size), x) }
/** [t] kept just as [k] says, whatever was kept of it. */
internal fun Saved.withKept(t: Title, k: KeptOf, own: Boolean): Saved {
    val key = t.key; val m = md5(key); val pk = "$profile|$key"
    fun <V> Map<String, V>.put(at: String, v: V?) = if (v != null) this + (at to v) else if (at in this) this - at else this
    val lib = library.filter { it.key != key }.let { if (k.library >= 0) it.with(k.library, t) else it }
    val rest = history.filter { it.title.key != key }
    val out = copy(library = if (lib == library) library else lib,
        collections = if (k.lists.isEmpty() && collections.none { c -> c.items.any { it.key == key } }) collections else collections.map { c ->
            val at = k.lists[c.id]
            if (at == null && c.items.none { it.key == key }) c else {
                val order = c.order.filter { it != m }
                c.copy(items = c.items.filter { it.key != key }.let { if (at != null) it.with(at.first, t) else it }, order = if (at != null && at.second >= 0) order.with(at.second, m) else order, left = if (at != null) c.left - m else c.left)
            } },
        plans = if (k.plans.isEmpty() && plans.none { m in it.order }) plans else plans.map { c -> val order = c.order.filter { it != m }; c.copy(order = k.plans[c.id]?.let { order.with(it, m) } ?: order) },
        // Newest first: where its time puts it.
        history = k.history?.let { p -> rest.with(rest.indexOfFirst { it.at <= p.at }.let { if (it < 0) rest.size else it }, p) } ?: if (rest.size == history.size) history else rest,
        marks = marks.put(key, k.marks?.takeIf { it.isNotEmpty() }))
    return if (!own) out else out.copy(done = done.put(pk, k.done), taste = taste.put(pk, k.taste), picks = picks.put(pk, k.pick), matches = matches.put(key, k.match),
        ownCovers = if (k.cover) ownCovers + key else if (key in ownCovers) ownCovers - key else ownCovers,
        bookmarks = bookmarks.filterKeys { !it.startsWith("$pk|") }.let { b -> if (b.size == bookmarks.size && k.bookmarks.isEmpty()) bookmarks else b + k.bookmarks },
        glossary = glossary.filterKeys { !it.startsWith("$pk|") }.let { g -> if (g.size == glossary.size && k.terms.isEmpty()) glossary else g + k.terms })
}

/** [p] done in [this]: the new one where the old one was in every list, with what was kept of either. [keep]: the old one stays beside it. */
internal fun Saved.moving(p: MovePlan, keep: Boolean, own: Boolean, now: Long): Saved {
    val a = keptOf(p.from, own); val b = keptOf(p.to, own)
    val marks = HashMap(b.marks.orEmpty()); for ((id, v) in p.marks) marks[id] = maxOf(marks[id] ?: 0f, v)
    val books = HashMap(b.bookmarks); for (x in p.bookmarks.values) books["$profile|${p.to.key}|" + bookmarkPlace(x)] = x.copy(changed = now)
    // Its glossary's words, but those the other has of its own.
    val terms = a.terms.entries.associate { (k, t) -> "$profile|${p.to.key}|" + k.substringAfterLast('|') to t.copy(changed = now) } + b.terms
    val base = if (keep) this else withKept(p.from, KeptOf(bookmarks = a.bookmarks - p.bookmarks.keys), own)
    // Its own places are where it was before the old one is taken out: there already and earlier, one less.
    fun at(old: Int, had: Int) = if (old < 0) had else if (had in 0 until old) old - 1 else old
    val lists = (a.lists.keys + b.lists.keys).associateWith { id -> val x = a.lists[id]; val y = b.lists[id]; at(x?.first ?: -1, y?.first ?: -1) to at(x?.second ?: -1, y?.second ?: -1) }
    val plans = (a.plans.keys + b.plans.keys).associateWith { id -> at(a.plans[id] ?: -1, b.plans[id] ?: -1) }
    return base.withKept(p.to, KeptOf(at(a.library, b.library), lists, plans, listOfNotNull(p.progress, b.history).maxByOrNull { it.at }, marks, (a.done ?: b.done)?.copy(title = p.to), (a.taste ?: b.taste)?.copy(title = p.to), b.pick, b.match ?: a.match, b.cover, books, terms), own)
}

/** Titles just moved, and how each was before: undone, the last first. */
class Moved internal constructor(internal val plans: List<MovePlan>, internal val before: List<Pair<KeptOf, KeptOf>>, internal val log: ChapterLog, internal val profile: String, internal val space: String?,
    /** An open space's bookmarks before. */ internal val books: Map<String, Bookmark> = emptyMap()) {
    val size get() = plans.size
    val from get() = plans.first().from
    val to get() = plans.first().to
}

/** The private space open, by its id: what stands for it is made anew at each change of it. */
internal val Store.spaceNow get() = space?.file?.id

/** Whether [t] can go to another source at all: not a channel, a link, a file or book of one's own, nor what Explore plays from any source. */
fun Store.canMove(t: Title) = t.source != LIVE && t.source != DIRECT && t.type != "Live" && opensHere(t) && !t.explored && !t.trailer && !t.ownBook && source(t.source).let { s -> s?.server == null || saved.servers.firstOrNull { it.id == s.server }?.kind?.web == true }

/** The sources that can have [t]: those of its kind, but the one it is from. */
fun Store.movesTo(t: Title): List<Source> {
    val anime = !t.read && (t.type == "Anime" || t.type == "AnimeMovie" || t.type == "OVA" || source(t.source)?.let { "Anime" in kindsOf(it) } == true)
    val asked = if (anime) t.copy(source = ANILIST) else t; val at = order()
    return sources.filter { it.id != t.source && it.plugin != TMDB && (it.hasMainPage || it.addon == null) && (it.server == null || saved.servers.firstOrNull { x -> x.id == it.server }?.kind?.web == true) && seeks(asked, it) }.sortedBy { at[it.id] ?: 999 }
}
/** The titles kept here from [sources]: in the Library or Keep watching. */
fun Store.titlesFrom(sources: Set<String>): List<Title> = own().filter { it.source in sources && canMove(it) }

/** How a source's title stands as a place to move to. */
enum class MoveFit { Has, Short, Unsure, Other }
/** A place a title can move to: what [source] has of its name, and what would go along. [sure]: nothing to be looked at first; [why] says what is, where it isn't. */
@Immutable class MoveTo(val source: Source, val title: Title, val fit: MoveFit, val sure: Boolean, val why: String?, val facts: TitleFacts, val plan: MovePlan, /** When its newest was put up. */ val latest: Long)

/** Where one is, said: "You are at chapter 148", "You are at S2 E5". */
internal fun youAt(e: Episode, read: Boolean): String = (if (read) shownNumber(e) else null)?.let { tr("You are at chapter {1}", it) } ?: tr("You are at {1}", place(e.season, e.number) ?: e.name ?: "")

/** What [t] is searched by. */
internal fun Store.namesOf(t: Title): List<String> = listOfNotNull(t.name, releaseName(t.name).first, match(t)?.name).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

/** [t] in [s], by [names]: what it has of that name, with its page read; null where it has nothing like it. Throws where it can't be asked. */
internal suspend fun Store.findIn(t: Title, s: Source, names: List<String>, old: Details?): MoveTo? {
    val film = t.isFilm; val foreignOnes = names.filter(::foreign); val plain = names.filter { !foreign(it) }
    val ways = if (s.lang?.take(2) in setOf("zh", "ja", "ko")) foreignOnes.take(2) + plain.take(2) else plain.take(2) + foreignOnes.take(1)
    val joined = names.map(::joinName).filter { it.isNotEmpty() }
    var near: Title? = null; var exact = emptyList<Title>()
    for (n in ways) {
        val items = withTimeout(20_000) { search(s, n)?.items }.orEmpty().filter { it.type != "Live" && it.read == t.read }
        exact = items.filter { x -> same(names, t.year, film, x) }.distinctBy { it.key }
        if (exact.isNotEmpty()) break
        if (near == null) near = items.firstOrNull { joinName(it.name) in joined } ?: items.firstOrNull { x -> joinName(x.name).let { y -> joined.any { it.length >= 4 && y.startsWith(it) } } }
    }
    val hit = exact.firstOrNull() ?: near ?: return null
    val named = exact.isNotEmpty() || joinName(hit.name) in joined
    val d = withTimeout(20_000) { glance(hit) }
    val to = d.title.copy(url = hit.url, source = hit.source, poster = hit.poster ?: d.title.poster ?: t.poster?.takeIf { t.posterHeaders == null }, posterHeaders = hit.posterHeaders ?: d.title.posterHeaders, type = hit.type ?: d.title.type ?: t.type, year = d.title.year ?: hit.year, memo = hit.memo ?: d.title.memo)
    val plan = planMove(t, to, d, old); val got = factsOf(to, d); val alike = if (t.read) (if (named) Alike.Same else Alike.Other) else fitOf(factsOf(t, old), got, film)
    val nothing = d.episodes.isEmpty() && d.movieData == null
    val fit = when { !named || alike == Alike.Other || nothing -> MoveFit.Other; film && alike == Alike.Unsure -> MoveFit.Unsure; plan.reaches -> MoveFit.Has; else -> MoveFit.Short }
    // A show whose page tells no year is the same by how many episodes it has.
    val counted = !film && (old?.episodes?.size ?: episodeTotals[t.key])?.let { it > 1 && kotlin.math.abs(it - d.episodes.size) <= 2 } == true
    val sure = fit == MoveFit.Has && exact.size == 1 && (alike == Alike.Same || counted)
    val why = when {
        sure -> null
        fit == MoveFit.Other -> if (named && !nothing) tr("Looks like another title") else hit.name
        fit == MoveFit.Short -> plan.at?.let { youAt(it, t.read) } ?: tr("Doesn't have your place")
        exact.size > 1 -> tr("{1} of this name", exact.size)
        else -> factsSaid(got)
    }
    return MoveTo(s, to, fit, sure, why, got, plan, d.episodes.maxOfOrNull { e -> e.date?.takeIf { it <= platform.now() + 86_400_000L } ?: 0L } ?: 0L)
}

/** How many sources are asked at once. */
private fun Store.movesAtOnce() = if (platform.lowMemory) 1 else if (platform.engineAtOnce != Int.MAX_VALUE) 2 else 4
private suspend fun Store.roomToAsk() { while (!platform.engineRoom) delay(500) }
/** [t]'s own page where it is needed (a chapter without a number was read) or known: its source may be gone, so not for long. */
private suspend fun Store.oldPage(t: Title): Details? = known(t) ?: if (source(t.source) == null || marks(t).keys.none { ':' !in it } && bookmarks(t).none { it.second.number == null } && progress(t)?.number != null && t.read) null
    else try { withTimeoutOrNull(12_000) { glance(t) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

/** The sources one title can move to, asked while its list is open. */
@Stable
class MoveFinder(private val store: Store, val title: Title) {
    val found = mutableStateListOf<MoveTo>()
    val sources = store.movesTo(title)
    var asked by mutableIntStateOf(0); private set
    var busy by mutableStateOf(false); private set
    private var job: Job? = null
    /** Those with the place one is at first, the one that goes furthest before the others. */
    val ranked get() = found.sortedWith(compareBy<MoveTo> { it.fit.ordinal }.thenBy { if (it.sure) 0 else 1 }.thenByDescending { it.plan.last?.season ?: 1 }.thenByDescending { it.plan.last?.number ?: 0 })
    /** Asked for by its own name, or [name] typed in its place. */
    fun look(name: String? = null) {
        job?.cancel(); found.clear(); asked = 0; busy = true
        lateinit var mine: Job
        mine = store.scope.launch(start = CoroutineStart.LAZY) {
            try {
                val old = store.oldPage(title); val names = name?.let { listOf(it) } ?: store.namesOf(title); val room = Semaphore(store.movesAtOnce())
                coroutineScope { for (s in sources) launch { room.withPermit {
                    store.roomToAsk()
                    val got = try { store.findIn(title, s, names, old) } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                    ensureActive(); if (got != null) found += got; asked++
                } } }
            } finally { if (job === mine) busy = false }
        }
        job = mine; mine.start()
    }
    fun stop() { job?.cancel(); busy = false }
    internal fun fixed(these: List<MoveTo>, of: Int) { stop(); found.clear(); found += these; asked = of }
}

/** [plans] as things stand now: one read on in since is worked out again, one of another profile or private space is none of this one's. */
private suspend fun Store.fresh(plans: List<MovePlan>): List<MovePlan> = plans.filter { it.profile == saved.profile && it.space == spaceNow }.mapNotNull { p ->
    if (progress(p.from) == p.was && marks(p.from) == p.wasMarks) p
    else try { withTimeout(20_000) { val d = glance(p.to); planMove(p.from, p.to, d, oldPage(p.from)) } } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
}
/** All of [plans] done at once; null where none could be. */
suspend fun Store.move(plans: List<MovePlan>, keep: Boolean = false): Moved? {
    readChapterLog()
    val now = platform.now(); val own = space == null; val all = fresh(plans).distinctBy { it.from.key }; if (all.isEmpty()) return null
    val before = ArrayList<Pair<KeptOf, KeptOf>>(); val log = chapterLog; var s = saved; val books = if (own) emptyMap() else bookmarked
    for (p in all) { copyTerms(p.from, p.to); moveSpaceBooks(p, keep, now); before += s.keptOf(p.from, own) to s.keptOf(p.to, own); s = s.moving(p, keep, own, now) }
    val gone = if (keep) emptyList() else all.map { it.from }; val done = Moved(all, before, log, saved.profile, spaceNow, books)
    setMoved(s, gone, all.mapNotNull { it.progress }, chapterLog.let { l ->
        val out = gone.mapTo(HashSet()) { it.key }; val came = all.flatMap { it.news }; val has = came.mapTo(HashSet()) { it.key + "|" + it.id }
        l.copy(titles = l.titles - out + all.mapNotNull { p -> p.shelved?.let { p.to.key to it } }, news = (came + l.news.filter { it.key !in out && it.key + "|" + it.id !in has }).sortedByDescending { it.at }) })
    moved = done
    return done
}
/** All as it was before [m]. */
fun Store.undoMove(m: Moved) {
    if (moved === m) moved = null
    if (m.profile != saved.profile || m.space != spaceNow) return
    val own = space == null; var s = saved
    for (i in m.plans.indices.reversed()) { val (a, b) = m.before[i]; s = s.withKept(m.plans[i].to, b, own).withKept(m.plans[i].from, a, own) }
    val keys = m.plans.flatMap { listOf(it.from.key, it.to.key) }.toSet()
    putBackSpaceBooks(keys, m.books)
    setMoved(s, m.plans.map { it.to }, m.before.flatMap { listOfNotNull(it.first.history, it.second.history) }, chapterLog.let { l -> l.copy(titles = l.titles - keys + m.log.titles.filterKeys { it in keys }, news = (m.log.news.filter { it.key in keys } + l.news.filter { it.key !in keys }).sortedByDescending { it.at }) })
}

/** All the titles of a source, or those chosen, moved together: where to look, what was found, and what came of it. */
@Stable
class MoveMany(private val store: Store, /** What the source they are from is called, where it is one. */ val from: String?, titles: List<Title>) {
    enum class Stage { Where, Finding, Over, Done }
    /** One of them: where it would go ([to]), and whether it does. */
    @Stable class Line(val title: Title) { var to by mutableStateOf<MoveTo?>(null); var on by mutableStateOf(false); var asked by mutableStateOf(false) }
    var stage by mutableStateOf(Stage.Where); internal set
    var lines by mutableStateOf(titles.map(::Line)); private set
    val profile = store.saved.profile; val space = store.spaceNow
    /** Every source that can have any of them, with how many titles here are from each; those most used first. */
    val sources: List<Pair<Source, Int>> = titles.distinctBy { it.source to it.type }.let { some ->
        val n = store.own().groupingBy { it.source }.eachCount(); val out = titles.mapTo(HashSet()) { it.source }
        some.flatMap(store::movesTo).distinctBy { it.id }.filter { from == null || it.id !in out }.map { it to (n[it.id] ?: 0) }.sortedByDescending { it.second } }
    /** Those looked in, in the person's order. */
    val order = mutableStateListOf<String>().apply { addAll(sources.filter { it.second > 0 && !store.notWorking(it.first.id) }.take(3).ifEmpty { sources.filter { !store.notWorking(it.first.id) }.take(2) }.map { it.first.id }) }
    /** Of all of them, the one that goes furthest; else the first that has it. */
    var most by mutableStateOf(false)
    var busy by mutableStateOf(false); private set
    var moved by mutableStateOf<Moved?>(null); private set
    val asked get() = lines.count { it.asked }
    val look get() = lines.filter { it.to != null && !it.to!!.sure }; val ready get() = lines.filter { it.to?.sure == true }; val missing get() = lines.filter { it.asked && it.to == null }
    val chosen get() = lines.filter { it.on && it.to != null }
    private var job: Job? = null
    fun pick(id: String) { if (id in order) order -= id else order += id }
    /** Looked for, on while the person does something else; [done] once all are. */
    fun find(done: () -> Unit) {
        job?.cancel(); stage = Stage.Finding; val by = sources.associate { it.first.id to it.first }; val these = order.mapNotNull { by[it] }
        for (l in lines) { l.to = null; l.on = false; l.asked = false }
        job = store.scope.launch {
            val room = Semaphore(store.movesAtOnce())
            coroutineScope { for (l in lines) launch { room.withPermit {
                val t = l.title; val can = store.movesTo(t).mapTo(HashSet()) { it.id }; val old = store.oldPage(t); val names = store.namesOf(t); var best: MoveTo? = null
                for (s in these) {
                    if (s.id !in can) continue
                    store.roomToAsk()
                    val got = try { store.findIn(t, s, names, old) } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: continue
                    val b = best
                    if (b == null || rank(got) < rank(b) || most && rank(got) == rank(b) && far(got) > far(b)) best = got
                    if (!most && got.sure) break
                }
                ensureActive(); l.to = best?.takeIf { it.fit != MoveFit.Other }; l.on = l.to?.sure == true; l.asked = true
            } } }
            stage = Stage.Over; done()
        }
    }
    private fun rank(m: MoveTo) = m.fit.ordinal * 2 + if (m.sure) 0 else 1
    private fun far(m: MoveTo) = (m.plan.last?.season ?: 1) * 100_000 + (m.plan.last?.number ?: 0)
    fun stop() { job?.cancel(); job = null; if (stage == Stage.Finding) stage = Stage.Where }
    /** The person's own choice for [l]. */
    fun choose(l: Line, to: MoveTo) { l.to = to; l.on = true }
    /** Those ticked go; the rest stay where they are. */
    fun go() {
        if (busy) return; busy = true
        store.scope.launch { try {
            val m = store.move(chosen.map { it.to!!.plan })
            if (m == null) store.notice = tr("Nothing was moved. Try again in a moment.") else { val gone = m.plans.mapTo(HashSet()) { it.from.key }; moved = m; lines = lines.filter { it.title.key !in gone }; stage = Stage.Done }
        } finally { busy = false } }
    }
    fun undo() { val m = moved ?: return; store.undoMove(m); moved = null; lines = m.plans.map { Line(it.from) } + lines; stage = Stage.Where }
}
