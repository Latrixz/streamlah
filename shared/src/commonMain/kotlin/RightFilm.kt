package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable

/**
 * Which of the sources that have a title of a name have the very film (or show) that was looked for: a user went in and out thirteen
 * times for Mother Bhumi (Malaysia, 2025), as some had a Japanese film under its name. Each source's own page is read for its year,
 * country and length ([TitlePlaces.check]) and put beside what TMDB says ([fitOf]); what the person said of one goes before that
 * ([PlaceMark]), and what others said after ([WrongReports]).
 */
enum class Alike { Same, Unsure, Other }

/** What a title is told by. [countries]: two letters each. */
@Immutable data class TitleFacts(val year: Int? = null, val countries: Set<String> = emptySet(), val minutes: Int? = null, val imdb: String? = null, val tmdb: String? = null) {
    val none get() = year == null && countries.isEmpty() && minutes == null
}

/** Whether [got], a source's title of the same name, is [wanted]. [part]: it is one season, whose year isn't its show's. */
fun fitOf(wanted: TitleFacts, got: TitleFacts, film: Boolean, part: Boolean = false): Alike {
    if (wanted.imdb != null && got.imdb != null) return if (wanted.imdb == got.imdb) Alike.Same else Alike.Other
    if (wanted.tmdb != null && got.tmdb != null) return if (wanted.tmdb == got.tmdb) Alike.Same else Alike.Other
    // A show's page may give its latest season's year: only an earlier one is another show's.
    val years = if (wanted.year == null || got.year == null || part) null else got.year - wanted.year
    if (years != null && (years < -1 || film && years > 1)) return Alike.Other
    val year = years != null && years <= 1
    val country = if (wanted.countries.isEmpty() || got.countries.isEmpty()) null else got.countries.any { g -> wanted.countries.any { oneChina(it) == oneChina(g) } }
    // An episode's length tells little; a film's is told within a few minutes (its credits cut, another frame rate).
    val apart = if (!film || wanted.minutes == null || got.minutes == null || wanted.minutes < 20 || got.minutes < 20) null else kotlin.math.abs(got.minutes - wanted.minutes)
    val length = if (apart == null) null else if (apart <= maxOf(4, wanted.minutes!! / 25)) true else if (apart > maxOf(12, wanted.minutes / 8)) false else null
    if (country == false && length != true || length == false) return if (year) Alike.Unsure else Alike.Other
    if (country == false) return if (year) Alike.Same else Alike.Unsure
    return if (year || length == true) Alike.Same else Alike.Unsure
}

/** What the person said of a source's title for one looked for ([Saved.placeMarks]): [WRONG] another film, [RIGHT] the right one, [SETTLED] no more to be asked. */
@Serializable data class PlaceMark(val say: Int, val at: Long) {
    companion object { const val WRONG = -1; const val SETTLED = 0; const val RIGHT = 1 }
}
/** The most [Saved.placeMarks] kept: the newest. */
const val PLACE_MARKS_MOST = 1000

/** The title looked for, as its marks are kept by: Explore's number of it, else its name and year. */
fun filmKey(t: Title) = if (t.explored) t.source + ":" + t.url else "name:" + plainTitle(t.name) + ":" + (t.year ?: "")

/** What a source's page said of its title, and how that fits. */
@Immutable class PlaceFacts(val got: TitleFacts, val fit: Alike, val poster: String?, /** Its page was read, not its name in a search alone. */ val read: Boolean)
/** How a source's title stands: [why] says what put it there where that isn't its facts. */
enum class Why { Facts, You, Others, NotYet }
@Immutable data class PlaceStanding(val fit: Alike, val why: Why)

internal fun Store.factsOf(t: Title, d: Details?): TitleFacts {
    val tags = d?.tags.orEmpty().mapNotNull(explore::codeOf).toSet()
    return TitleFacts(d?.title?.year ?: t.year ?: releaseName(t.name).second, d?.title?.takeIf { it.explored }?.let { explore.madeIn(it.url) } ?: tags, d?.minutes?.takeIf { it > 0 },
        d?.ids?.get("imdb")?.takeIf { it.startsWith("tt") }, d?.ids?.get("tmdb")?.takeIf { x -> x.isNotEmpty() && x.all(Char::isDigit) })
}
/** China, Hong Kong and Taiwan as one where films are told apart, as sources mix them; shown as each says. */
private fun oneChina(code: String) = if (code == "HK" || code == "TW") "CN" else code

/**
 * Where a title opened from Search is ([at], the best first), and who was asked for it: the choice on its page, which goes on looking and
 * reading what each has while it is open, and what the player goes through with Next source.
 */
@Stable
class TitlePlaces(val title: Title, val at: List<TitleAt>, val names: List<String>, asked: Set<String>, private val store: Store) {
    private val seeker = Seeker(store, title, asked)
    val film get() = title.isFilm
    /** [t], a source's of it, with the poster pressed in Search, whichever source it opens at: a site has its own of a film, in its language. */
    fun postered(t: Title) = if (title.explored && title.poster != null) t.copy(poster = title.poster, posterHeaders = title.posterHeaders) else t
    private var looking: Job? = null
    private var checking: Job? = null
    /** Others are being asked now. */
    var busy by mutableStateOf(false); private set
    /** The page that is open with it: one gone stops nothing of the one that took its place. */
    internal var holder: Any? = null
    /** Those that had it, then those that turned out to since. */
    val all: List<TitleAt> get() = at + seeker.found.filter { (s, _) -> at.none { it.source?.id == s.id } }.map { TitleAt(it.first, it.second) }
    val count get() = all.mapNotNullTo(HashSet()) { it.source?.id }.size
    val left get() = seeker.left

    /** The others are asked: all of them, or [most] more, [few] at once. */
    fun look(most: Int = Int.MAX_VALUE, few: Int? = null) {
        if (seeker.done) return
        if (looking?.isActive == true) { if (most != Int.MAX_VALUE) return; looking?.cancel() }
        busy = true
        lateinit var job: Job
        job = store.scope.launch(start = CoroutineStart.LAZY) { try { seeker.run(names, title.year, most, few) } finally { if (looking === job) busy = false } }
        looking = job; job.start()
    }
    fun stop() { looking?.cancel(); checking?.cancel(); busy = false }

    /** What each source's title is, by its key, as far as it was read. */
    val facts = mutableStateMapOf<String, PlaceFacts>()
    private val begun = HashSet<String>()
    private var wanted: Deferred<TitleFacts>? = null
    /** What it should be: as TMDB or AniList has it, else what Search said of it. */
    private suspend fun wanted(): TitleFacts = (wanted ?: store.scope.async {
        val d = if (title.explored) try { withTimeout(15_000) { store.glance(title) } } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } else null
        store.factsOf(title, d)
    }.also { wanted = it }).await()
    /** A source's title is another film's where its year says so; a season alone has its own. */
    private suspend fun note(a: TitleAt, d: Details?) {
        val got = store.factsOf(a.title, d)
        facts[a.title.key] = PlaceFacts(got, fitOf(wanted(), got, film, a.season != null), a.title.poster ?: d?.title?.poster, d != null)
    }
    /** Its page is open: what it says needs no asking again. */
    suspend fun tell(t: Title, d: Details) { if (!title.read) { begun += t.key; note(all.firstOrNull { it.title.key == t.key } ?: TitleAt(store.source(t.source), t), d) } }
    /** Each source's page is read, a few at a time: [most] of them, the best first. */
    fun check(most: Int = Int.MAX_VALUE) {
        if (title.read) return
        if (checking?.isActive == true) { if (most != Int.MAX_VALUE) return; checking?.cancel() }
        checking = store.scope.launch {
            var room = most
            val at = if (store.platform.lowMemory) 1 else if (store.platform.engineAtOnce != Int.MAX_VALUE) 2 else 3
            repeat(at) { launch { while (room > 0) {
                val a = all.firstOrNull { it.source != null && it.title.key !in begun && it.title.key !in facts }
                // Those still asked may bring more.
                if (a == null) { if (!busy) break; delay(500); continue }
                if (!store.platform.engineRoom) { delay(1_000); continue }
                begun += a.title.key; room--
                try {
                    val d = try { withTimeout(20_000) { store.glance(a.title) } } catch (e: TimeoutCancellationException) { null }
                    note(a, d)
                } catch (e: CancellationException) { begun -= a.title.key; throw e } catch (_: Throwable) { note(a, null) }
            } } }
        }
    }

    /** How [t] stands: what the person said, then what its page says for sure, then what others said of it. */
    fun standing(t: Title): PlaceStanding {
        val said = store.placeMark(title, t)?.say; val f = facts[t.key]
        return if (said == PlaceMark.WRONG) PlaceStanding(Alike.Other, Why.You) else if (said == PlaceMark.RIGHT) PlaceStanding(Alike.Same, Why.You)
            else if (store.reports.wrong(title, t)) PlaceStanding(Alike.Other, Why.Others)
            else if (f == null) PlaceStanding(Alike.Unsure, Why.NotYet) else PlaceStanding(f.fit, Why.Facts)
    }
    /** The sources that have it, those with the right one first; what is marked wrong last. */
    val ranked: List<TitleAt> get() = all.filter { it.source != null }.sortedBy { a -> standing(a.title).let { s -> s.fit.ordinal * 4 + when (s.why) { Why.You -> if (s.fit == Alike.Other) 3 else 0; Why.Others -> 2; else -> 0 } } }

    /** What the player went through, in order, and where in it it is. */
    val trail = mutableStateListOf<TitleAt>()
    var turned by mutableIntStateOf(0); internal set
    /** Those that had no such episode, didn't answer or turned out to be another film as they were gone to. */
    internal val dropped = HashSet<String>()
    /** Another is being opened in the player. */
    var turning by mutableStateOf(false); internal set
    /** Played from its page: Next source begins from there. */
    fun begin(t: Title) { trail.clear(); dropped.clear(); trail += all.firstOrNull { it.title.key == t.key } ?: TitleAt(store.source(t.source), t); turned = 0 }
    /** The best not played yet that isn't another film. */
    fun next(): TitleAt? = ranked.firstOrNull { a -> a.title.key !in dropped && trail.none { it.title.key == a.title.key } && standing(a.title).fit != Alike.Other }
    /** How long each was watched in the player, in ms: seeking and loading aside. */
    internal val watched = HashMap<String, Long>()

    companion object { /** How many are asked and read without the list being opened. */ fun quietly(p: Platform) = if (p.lowMemory) 5 else if (p.engineAtOnce != Int.MAX_VALUE) 12 else 24 }
}

/** The page of a title from Search looks on while it is open: who else has it, and whether each has the right one. Not before its own is there, nor behind a video. */
@Composable
fun PlacesLook(screen: Screen.DetailsOf, d: Details?, failed: Boolean) {
    val p = screen.places ?: return; val store = LocalStore.current
    SideEffect { p.holder = screen }
    LaunchedEffect(p, screen, d, failed) {
        if (d == null && !failed) return@LaunchedEffect
        store.reports.look(p.title)
        if (d != null) p.tell(screen.title, d)
        delay(if (store.platform.lowMemory) 3_000 else 700)
        val most = TitlePlaces.quietly(store.platform)
        p.look(most, if (store.platform.lowMemory) 1 else 2); p.check(most)
    }
    DisposableEffect(p, screen) { onDispose { if (p.holder === screen) p.stop() } }
}

/** What Next source plays of [a]: the film, or the same episode as [now] in its show; null where it has none. */
internal fun placePlay(store: Store, p: TitlePlaces, a: TitleAt, d: Details, now: Episode?, at: Long): Screen.Play? {
    val own = p.postered(a.title)
    val play = if (p.film || now == null || now.number == null) filmPlay(store, own, d) else {
        val e = sameEpisode(now, d.episodes) ?: return null
        val q = queue(d.episodes, e)
        Screen.Play(d.title.copy(url = own.url, source = own.source, poster = own.poster ?: d.title.poster), q, q.indexOf(e), store.progress(own)?.takeIf { it.data == e.data }?.positionMs ?: 0, d.background)
    } ?: return null
    return (if (at > play.startMs) Screen.Play(play.title, play.episodes, play.index, at, play.art) else play).also { it.places = p }
}

/** Watched for so long, a video is what the person wanted: they aren't asked any more. */
const val SURE_AFTER_MS = 5 * 60_000L

/**
 * The player goes to the next source that has its title ([back]: the one before), in its place: what plays goes on until the other is
 * found. One whose page turns out to be another film's is passed over. [at] is where it is, gone on from where both are the same film.
 */
fun nextSource(store: Store, nav: Nav, s: Screen.Play, at: Long, back: Boolean = false) {
    val p = s.places ?: return
    if (p.turning || back && p.turned == 0) return
    p.turning = true
    store.scope.launch {
        try {
            val sure = p.standing(s.title).fit == Alike.Same
            // Not looked for while a video plays: only once those known are used up.
            var waited = 0
            while (true) {
                val on = if (back) p.trail[p.turned - 1] else p.trail.getOrNull(p.turned + 1) ?: p.next()
                if (on == null) {
                    if (p.left != 0 && waited == 0) { p.look(); p.check(); store.notice = tr("Still looking…") }
                    if (waited++ < 40 && p.busy) { delay(500); continue }
                    p.stop(); if (nav.shows(s)) lastSource(store, nav, p, s); return@launch
                }
                val had = p.trail.any { it.title.key == on.title.key }
                store.notice = tr("Trying {1}…", on.source?.name ?: "")
                val d = try { withTimeout(20_000) { store.details(on.title) } } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                if (d != null) p.tell(on.title, d)
                val play = d?.let { placePlay(store, p, on, it, s.episodes.getOrNull(s.index), if (sure && p.standing(on.title).fit == Alike.Same) at else 0) }
                if (play == null || !had && p.standing(on.title).fit == Alike.Other) {
                    if (back) { store.notice = tr("{1} didn't answer. Try again in a moment.", on.source?.name ?: ""); return@launch }
                    // Not come to again: it stays in the list, to be chosen there.
                    p.dropped += on.title.key; if (had) p.trail.removeAt(p.turned + 1)
                    continue
                }
                if (!nav.shows(s)) return@launch
                p.stop()
                // What was opened by mistake leaves no trace in Keep watching.
                if (!sure && s.fresh && (p.watched[s.title.key] ?: 0) < SURE_AFTER_MS) { s.unwanted = true; store.neverWatched(s.title) }
                if (back) p.turned-- else { if (!had) p.trail += on; p.turned++ }
                play.fresh = store.progress(play.title) == null; play.turnedTo = true
                nav.turnTo(s, play, p, on, d)
                return@launch
            }
        } finally { p.turning = false }
    }
}

/** Nothing more to go to: what can be done. */
private fun lastSource(store: Store, nav: Nav, p: TitlePlaces, s: Screen.Play) {
    val others = p.ranked.any { a -> p.standing(a.title).fit == Alike.Other && a.title.key != s.title.key }
    nav.sheet = Sheet(tr("That was the last source"), if (others) (if (p.film) tr("The rest look like another film. You can still try them, or search by another name.") else tr("The rest look like another show. You can still try them, or search by another name.")) else null, listOf(
        tr("See the sources") to { nav.placesFor = PlacesView(p, null, s) },
        tr("Search by another name") to { nav.searchEverywhere(store, p.title.name) }))
}

/** Marks [t] as another film than [p]'s (or [say] otherwise), says so with Undo, and asks once whether others may be told. */
fun markPlace(store: Store, nav: Nav, p: TitlePlaces, t: Title, say: Int) {
    val was = store.placeMark(p.title, t)?.say; val name = store.source(t.source)?.name ?: ""
    store.setPlaceMark(p.title, t, say)
    if (say != PlaceMark.WRONG) return
    val r = store.prefs.orders.reports
    if (store.space == null && !r.asked && !r.send && store.reports.takes(p.title, t)) {
        fun asked(yes: Boolean) = store.setPrefs { it.copy(orders = it.orders.copy(reports = it.orders.reports.copy(asked = true, send = yes))) }
        nav.sheet = Sheet(tr("Help others too?"), (if (p.film) tr("{1} isn't used for {2} any more. Tell Streamlah when you mark a wrong film, so that others don't get it either?", name, p.title.name) else tr("{1} isn't used for {2} any more. Tell Streamlah when you mark a wrong show, so that others don't get it either?", name, p.title.name)) + "\n\n" +
            tr("The title, the source and a random code for this device are sent, scrambled. Not your name or account."),
            listOf(tr("Help others") to { asked(true); if (store.placeMark(p.title, t)?.say == PlaceMark.WRONG) store.reports.send(p.title, t, PlaceMark.WRONG) }, tr("No thanks") to { asked(false) }))
    } else store.tell(tr("{1} isn't used for {2} any more", name, p.title.name) + "  ·  " + tr("Undo"), Icons.refresh) { store.setPlaceMark(p.title, t, was) }
}
