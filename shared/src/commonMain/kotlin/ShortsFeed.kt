package com.streamlah

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/** One of Swipe's titles: its first episode, found to have something to play, and what was found (for the player, not to ask again). */
class FeedItem(val title: Title, val first: Episode, val line: List<Episode>, val streams: Streams, val at: Long)

/**
 * Swipe (Shorts): the first episodes of titles taken at random from a source's rows (every Shorts source's, or Home's only where the
 * person chose so), each found to have a stream before it is reached, a few ahead of the one playing. A title that finds none, or takes too
 * long, is passed over: a swipe never lands on one that won't play. In the player ([Screen.Play.feed]) its titles are the episodes
 * gone through, until one is gone into ([inside]): then that title's own episodes, and back out to the next title.
 */
@Stable
class Feed(private val store: Store, val all: Boolean, /** One short drama opened as any title is (Keep watching, a row): Swipe's player for it alone, already gone into, nothing to swipe on to. */ val solo: Boolean = false) {
    val items = mutableStateListOf<FeedItem>()
    /** In one title, through its episodes: the feed waits, at [from]. */
    var inside by mutableStateOf(solo)
    var from = 0
    /** Still finding more; nothing more to find. */
    var finding by mutableStateOf(false); private set
    var done by mutableStateOf(solo); private set
    /** Why none could be had, where none was. */
    var why by mutableStateOf<String?>(null); private set
    /** Titles in Keep watching from here: only those gone into (its bar pressed, or played on into its episode 2), never one only swiped through, however long watched. */
    val kept = HashSet<String>()
    private val tried = HashSet<String>()
    private val ahead = ArrayDeque<Title>()
    private val pagers = ArrayList<Pager>()
    /** Sources whose rows are still coming. */
    private var loads: MutableList<Deferred<List<Pager>>>? = null
    private var job: Job? = null
    private var want = 0

    fun titleAt(i: Int) = items.getOrNull(i)?.title
    /** The episode each title was left on, gone into and come out of: the feed plays it there again, swiped away from and back to. */
    private val placed = mutableStateMapOf<String, Episode>()
    fun place(t: Title, e: Episode) { placed[t.key] = e }
    /** What the feed plays: each title's first episode, or the one it was left on. */
    fun episodes() = items.map { placed[it.title.key] ?: it.first }
    /** The streams found for [t]'s [data], while they are fresh enough to play. */
    fun streamsFor(t: Title, data: String) = items.firstOrNull { it.title.key == t.key && it.first.data == data && store.platform.now() - it.at < FRESH_MS }?.streams
    /** [t]'s episodes in order, as found. */
    fun lineOf(t: Title) = items.firstOrNull { it.title.key == t.key }?.line
    fun keeps(t: Title) = inside || t.key in kept
    /** The title at [i] let go of: its stream didn't play here after all (a link the site refused, or one this device can't open). */
    fun drop(i: Int) { if (i in items.indices) items.removeAt(i) }
    fun stop() { job?.cancel(); job = null }

    /** Titles found ready to [at] and [AHEAD] more. */
    fun fill(at: Int) {
        want = maxOf(want, at + AHEAD)
        if (done || items.size > want || job?.isActive == true) return
        job = store.scope.launch {
            finding = true
            try {
                while (items.size <= want) {
                    mix()
                    val batch = take(2)
                    if (batch.isEmpty()) { if (!more()) { done = true; break } else continue }
                    coroutineScope { batch.map { t -> async { ready(t) } }.awaitAll() }.filterNotNull().forEach { items += it }
                }
            } finally { finding = false }
        }
    }
    /** The first title ready, or none (and [why]). */
    suspend fun first(): FeedItem? {
        fill(-AHEAD)
        snapshotFlow { items.isNotEmpty() || done }.first { it }
        return items.firstOrNull()
    }

    private fun take(n: Int): List<Title> = buildList { while (size < n && ahead.isNotEmpty()) add(ahead.removeFirst()) }
    /** Titles not tried yet from the rows come so far, in no order. */
    private fun fresh(): List<Title> {
        val watching = store.keepWatching().mapTo(HashSet()) { it.title.key }
        return pagers.flatMap { it.items }.filter { it.key !in tried && it.key !in watching && it.type != "Live" && !it.read }.distinctBy { it.key }.shuffled()
    }
    /** Rows of the sources that answered since, taken in (here, not as each answers: they answer at once); true where there were any. */
    private suspend fun came(): Boolean {
        val l = loads ?: return false
        val now = l.filter { it.isCompleted }
        l.removeAll(now)
        now.forEach { pagers += it.await() }
        return now.isNotEmpty()
    }
    /** Titles of sources that answered since, mixed in among those waiting. */
    private suspend fun mix() {
        if (!came()) return
        val found = fresh().onEach { tried += it.key }
        if (found.isEmpty()) return
        val all = (ahead + found).shuffled(); ahead.clear(); ahead.addAll(all)
    }
    /**
     * More titles to try: first the rows, then their next pages. False when there are none. Every source's rows are asked for at once;
     * the feed starts with the first to answer, and the others are mixed in as they come ([mix]). One that fails, or hasn't answered in
     * [SOURCE_MS], is passed over.
     */
    private suspend fun more(): Boolean {
        val waiting = loads ?: run {
            // One source, Home's: where Home's isn't a Shorts one (One Home for everything), all of them.
            val shorts = store.prefs.sourcesIn(store.homeSources, Media.Shorts)
            val sources = if (all || shorts.none { it.id == store.current?.id }) shorts else listOfNotNull(store.current)
            if (sources.isEmpty()) { why = tr("Add a Shorts source to swipe through"); return false }
            sources.map { s -> store.scope.async { rowsOf(s) } }.toMutableList().also { loads = it }
        }
        var found: List<Title>
        while (true) {
            came()
            found = fresh()
            if (found.isNotEmpty() || waiting.isEmpty()) break
            // Nothing yet: the next source to answer.
            select { waiting.forEach { d -> d.onAwait { } } }
        }
        // Gone through what the rows show: their next pages, all at once, those that don't come in time left.
        if (found.isEmpty()) { withTimeoutOrNull(SOURCE_MS) { pagers.filter { it.more }.mapNotNull { it.next() }.joinAll() }; found = fresh() }
        found.forEach { tried += it.key }
        ahead.addAll(found)
        if (found.isEmpty() && items.isEmpty()) why = tr("Nothing here would play. Try another source")
        return found.isNotEmpty()
    }
    /** [s]'s rows as pages; none where it fails or takes too long. */
    private suspend fun rowsOf(s: Source): List<Pager> = try {
        withTimeoutOrNull(SOURCE_MS) { store.rowsFor(s).mapNotNull { store.pages(it, s, kept = false) } }.orEmpty()
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
    /** [t] with its first episode and what plays it; none where it has none, nothing plays, or it takes too long. */
    private suspend fun ready(t: Title): FeedItem? = try {
        withTimeoutOrNull(WAIT_MS) {
            val d = store.details(t)
            if (d.title.type == OWN_PLAY) return@withTimeoutOrNull null
            // A series the source lists only one episode of (WatchDrama's from some sites): there is no episode 2 to play on into.
            if (d.episodes.size == 1) return@withTimeoutOrNull null
            val line = if (d.episodes.isEmpty()) listOfNotNull(d.movieData?.let { Episode(t.name, null, null, it, null, null, null) }) else queue(d.episodes, d.episodes.first())
            val e = line.firstOrNull() ?: return@withTimeoutOrNull null
            val got = store.streams(t, e.data)
            if (got.links.none { !it.torrent }) null else FeedItem(t, e, line, got, store.platform.now())
        }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    companion object {
        /** Ready beyond the one playing. */
        const val AHEAD = 3
        /** A title given this long to show it plays. */
        const val WAIT_MS = 25_000L
        /** A source given this long to show its rows (or a next page). */
        const val SOURCE_MS = 20_000L
        /** Streams found are played for this long after. */
        const val FRESH_MS = 150_000L
    }
}

/** A phone with a play sign in it: Swipe's button. */
val swipeIcon by lazy { Icons.huge("M5 9C5 5.70017 5 4.05025 6.02513 3.02513C7.05025 2 8.70017 2 12 2C15.2998 2 16.9497 2 17.9749 3.02513C19 4.05025 19 5.70017 19 9V15C19 18.2998 19 19.9497 17.9749 20.9749C16.9497 22 15.2998 22 12 22C8.70017 22 7.05025 22 6.02513 20.9749C5 19.9497 5 18.2998 5 15V9Z", "M10.5 9.6V14.4C10.5 14.85 10.98 15.13 11.37 14.9L15.17 12.5C15.53 12.27 15.53 11.73 15.17 11.5L11.37 9.1C10.98 8.87 10.5 9.15 10.5 9.6Z") }

/** An eye struck through: Swipe's controls hidden, the video alone. */
val eyeOff by lazy { Icons.huge("M2 12C3.8 7.5 7.6 5 12 5C16.4 5 20.2 7.5 22 12C20.2 16.5 16.4 19 12 19C7.6 19 3.8 16.5 2 12Z", "M15 12C15 13.66 13.66 15 12 15C10.34 15 9 13.66 9 12C9 10.34 10.34 9 12 9C13.66 9 15 10.34 15 12Z", "M3 3L21 21") }

/** Three dots in a row: the rest of what the player has (Swipe's ⋯). */
val moreDots by lazy { Icons.huge("M4 12a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0z", "M10.4 12a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0z", "M16.8 12a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0z", solid = true) }

/** Swipe's button shows: Home on Shorts, or One Home for everything with a Shorts source. */
fun swipeShown(store: Store, nav: Nav) = nav.tab == Tab.Home &&
    // One Home for everything: there whenever a Shorts source is.
    if (store.prefs.categories) store.prefs.mediaNow == Media.Shorts else store.prefs.sourcesIn(store.homeSources, Media.Shorts).isNotEmpty()

/** Swipe's feed opened on its first title, once one is found to play; said where none could be. */
fun startSwipe(store: Store, nav: Nav) {
    if (nav.swipeStarting) return
    val f = Feed(store, !store.prefs.swipeOne)
    nav.swipeStarting = true
    store.notice = tr("Finding something to watch…")
    store.scope.launch {
        try {
            val one = f.first()
            if (store.notice == tr("Finding something to watch…")) store.notice = null
            if (one == null) store.notice = f.why ?: tr("Nothing here would play. Try another source")
            else nav.push(Screen.Play(one.title, f.episodes(), 0, 0, feed = f))
        } finally { nav.swipeStarting = false }
    }
}

/**
 * Swipe's source changed from within it: the feed stays, the one playing going on until the new feed's first title is found to play,
 * then put in its place. Where none would play, it is said and the feed goes on as it was.
 */
fun switchSwipe(store: Store, nav: Nav, from: Screen.Play) {
    if (nav.swipeStarting) return
    val f = Feed(store, !store.prefs.swipeOne)
    nav.swipeStarting = true
    store.notice = tr("Finding something to watch…")
    store.scope.launch {
        try {
            val one = f.first()
            if (store.notice == tr("Finding something to watch…")) store.notice = null
            if (one == null) { store.notice = f.why ?: tr("Nothing here would play. Try another source"); return@launch }
            val i = nav.stack.indexOfLast { it === from }
            // Left meanwhile (or made small): nothing to put it in.
            if (i < 0) { f.stop(); return@launch }
            from.feed?.stop()
            nav.stack[i] = Screen.Play(one.title, f.episodes(), 0, 0, feed = f)
        } finally { nav.swipeStarting = false }
    }
}

/** What Swipe goes through, chosen over it: one of the Shorts sources (Home's turns to it), or all of them. */
fun swipeSources(store: Store, nav: Nav, onChosen: () -> Unit) {
    val list = store.prefs.sourcesIn(store.homeSources, Media.Shorts)
    // Home's not a Shorts source (One Home for everything): the feed goes through them all.
    val now = list.indexOfFirst { it.id == store.current?.id }.takeIf { store.prefs.swipeOne && it >= 0 } ?: list.size
    nav.sheet = Sheet(tr("Swipe through"), null,
        list.map { s -> s.name to { store.setPrefs { it.copy(swipeOne = true) }; if (s.id != store.current?.id) store.choose(s); onChosen() } } +
            (tr("All Shorts sources") to { store.setPrefs { it.copy(swipeOne = false) }; onChosen() }),
        chosen = now)
}
