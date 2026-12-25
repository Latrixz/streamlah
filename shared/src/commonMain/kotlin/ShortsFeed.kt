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
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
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
    var done by mutableStateOf(solo); internal set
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
                coroutineScope {
                    // Several titles tried at once, each joining the feed the moment it is found to play: the quickest comes first, never
                    // waiting on a slower one beside it (the owner waited long for the first). More at once for the first, as it is waited for.
                    val trying = ArrayList<Deferred<FeedItem?>>()
                    while (true) {
                        while (items.size <= want && trying.size < (if (items.isEmpty()) FIRST_AT_ONCE else AT_ONCE)) {
                            mix()
                            val t = take(1).firstOrNull() ?: break
                            trying += async { ready(t) }
                        }
                        if (trying.isEmpty()) {
                            if (items.size > want) break
                            if (!more()) { done = true; break } else continue
                        }
                        val (d, got) = select { trying.forEach { d -> d.onAwait { d to it } } }
                        trying.remove(d); got?.let { items += it }
                    }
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
        val watching = store.keepWatching(once = false).mapTo(HashSet()) { it.title.key }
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
            // A swipe never lands on one whose server turns it away (DramaExpress gave links its CDN answered 403, the owner saw them
            // load on the poster and fail): the first few asked a few bytes at once, those that answer nothing to play let go.
            val tried = got.links.filter { !it.torrent }.take(4)
            val dead = coroutineScope { tried.map { l -> async { l.takeIf { store.platform.reach(l).let { r -> r == Reach.No || r == Reach.Gone || r == Reach.Page } } } }.awaitAll() }.filterNotNull().toSet()
            val links = got.links.filter { it !in dead }
            if (links.none { !it.torrent }) null else FeedItem(t, e, line, got.copy(links = links), store.platform.now())
        }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    companion object {
        /** Ready beyond the one playing: as many as a quick thumb gets through while more are found (TikTok and Reels keep several). */
        const val AHEAD = 6
        /** Titles tried at once for the first, and after it. */
        const val FIRST_AT_ONCE = 4
        const val AT_ONCE = 2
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
val eyeOn by lazy { Icons.huge("M2 12C3.8 7.5 7.6 5 12 5C16.4 5 20.2 7.5 22 12C20.2 16.5 16.4 19 12 19C7.6 19 3.8 16.5 2 12Z", "M15 12C15 13.66 13.66 15 12 15C10.34 15 9 13.66 9 12C9 10.34 10.34 9 12 9C13.66 9 15 10.34 15 12Z") }

/** Three dots in a row: the rest of what the player has (Swipe's ⋯). */
val moreDots by lazy { Icons.huge("M4 12a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0z", "M10.4 12a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0z", "M16.8 12a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0z", solid = true) }

/** Swipe's button shows: Home on Shorts, or One Home for everything with a Shorts source. */
fun swipeShown(store: Store, nav: Nav) = nav.tab == Tab.Home &&
    // One Home for everything: there whenever a Shorts source is.
    if (store.prefs.categories) store.prefs.mediaNow == Media.Shorts else store.prefs.sourcesIn(store.homeSources, Media.Shorts).isNotEmpty()

/** Swipe's feed found ahead ([prepareSwipe]), and what it goes through ([swipeKey]): another source chosen, another is found. */
internal class SwipeAhead(val key: String, val feed: Feed)

/** The sources Swipe goes through, as [Feed] chooses them: Home's source changed to another (a film's, in One Home) changes nothing. */
private fun swipeKey(store: Store): String {
    val shorts = store.prefs.sourcesIn(store.homeSources, Media.Shorts)
    val one = store.current?.takeIf { c -> store.prefs.swipeOne && shorts.any { it.id == c.id } }
    return (if (one != null) listOf(one) else shorts).joinToString("|") { it.id }
}

private const val SWIPED_FILE = "swiped.txt"

/** Its first title's streams too old to play (a source's links don't last), or none was found: found again. */
private fun Feed.stale(store: Store) = items.firstOrNull()?.let { store.platform.now() - it.at > Feed.FRESH_MS - AHEAD_SPARE_MS } ?: (done && items.isEmpty())

/** A margin before what was found is too old, for the press that comes then. */
private const val AHEAD_SPARE_MS = 30_000L

/**
 * Swipe's first titles found to play while Home shows its button, so a press opens the first at once rather than after the source's
 * pages and streams are asked for (the owner's idea). Found again as they grow old, a few times while Home stays open; not on a device
 * with little to spare (Store.light), where Home itself comes first. One Home for everything shows the button to all with a Shorts
 * source, most of them there for other things: there only once Swipe has been used on this device, sparing the sources' servers.
 */
suspend fun keepSwipeReady(store: Store) {
    if (store.light) return
    // Read in either way of Home: Swipe's first title is readied in a player only where it has been used ([WarmSwipe]).
    val used = store.swipedHere ?: (runCatching { store.platform.read(SWIPED_FILE) }.getOrNull() != null).also { store.swipedHere = it }
    if (!store.prefs.categories && !used) return
    // Home's own rows first.
    delay(2_000)
    repeat(4) {
        prepareSwipe(store)
        delay(Feed.FRESH_MS - AHEAD_SPARE_MS)
    }
}

/** A feed for Swipe begun, unless the one begun already is for the same sources and still fresh. */
fun prepareSwipe(store: Store) {
    val k = swipeKey(store)
    store.swipeAhead?.let { if (it.key == k && !it.feed.stale(store)) return; it.feed.stop() }
    val f = Feed(store, !store.prefs.swipeOne)
    store.swipeAhead = SwipeAhead(k, f)
    f.fill(-Feed.AHEAD)
}

/** The feed found ahead, taken for Swipe: none where it is for other sources or grown old. */
private fun takeSwipeAhead(store: Store): Feed? {
    val a = store.swipeAhead ?: return null
    store.swipeAhead = null
    if (a.key == swipeKey(store) && !a.feed.stale(store)) return a.feed
    a.feed.stop(); return null
}

/**
 * Swipe's first title opened paused in a player of its own ([WarmSwipe]); [taken] as Swipe is pressed on it, for Swipe's page to play
 * and release (Home, gone as the page comes, would let it go first: the owner still saw the page loading).
 */
internal class SwipeWarm(val data: String, val player: Player) {
    var streams: Streams? = null; var at = 0; var taken = false
}

/**
 * Swipe's first title found ahead, opened paused on its first picture out of sight while Home shows, so a press shows it playing
 * at once, as a swipe to the next does (the owner's idea). Only on Wi-Fi, as it downloads the start of a video that may never be
 * watched; only where Swipe has been used on this device; not where graphics are light, nor where another app plays videos.
 * It has no sound at all until it is played ([Platform.rememberQuietPlayer]). A fresher title found later is readied in its place.
 */
@androidx.compose.runtime.Composable
internal fun WarmSwipe(store: Store) {
    if (store.light || store.platform.metered || store.swipedHere != true || store.prefs.playerFor(false) != null) return
    val item = store.swipeAhead?.feed?.items?.firstOrNull() ?: return
    androidx.compose.runtime.key(item) {
        val p = store.platform.rememberQuietPlayer(store.prefs.buffer, store.prefs.software)
        val w = androidx.compose.runtime.remember(p) { SwipeWarm(item.first.data, p) }
        androidx.compose.runtime.DisposableEffect(w) { onDispose { if (!w.taken) { if (store.swipeWarm === w) store.swipeWarm = null; p.release() } } }
        androidx.compose.runtime.LaunchedEffect(w) {
            val prefs = store.prefs; val weak = store.platform.lowMemory; val most = mostFor(prefs.quality, weak)
            // As Swipe's page ranks them, so that it plays what it would have chosen.
            val list = ranked(kept(item.streams.links, prefs.quality, prefs.hide), most, weak, store.worked::hostRecord, Wanted(prefs.playFirst, prefs.playLast).takeIf { !it.none }, soundsOf(prefs), mineOf(prefs))
            val at = list.indexOfFirst { !it.torrent }.takeIf { it >= 0 } ?: return@LaunchedEffect
            p.mute(true)
            p.ready(list[at], forStream(item.streams.subtitles, list[at]), prefs.software, most, list)
            w.streams = item.streams.copy(links = list); w.at = at
            store.swipeWarm = w
        }
    }
}

/** The title readied on Home, where Swipe's page opens on it: heard and played, the page's own from now. */
internal fun takeSwipeWarm(store: Store, s: Screen.Play): SwipeWarm? {
    // Only one Swipe was pressed on: any other page leaves it to Home, which lets it go.
    val w = store.swipeWarm?.takeIf { it.taken } ?: return null
    store.swipeWarm = null
    if (s.feed == null || s.index != 0 || s.episodes.getOrNull(0)?.data != w.data || w.streams == null || w.player.failure != null) { w.player.release(); return null }
    store.swipeTaken = w
    w.player.mute(false); w.player.play()
    return w
}

/** Swipe's feed opened on its first title, once one is found to play; said where none could be. At once where it was found ahead. */
fun startSwipe(store: Store, nav: Nav) {
    if (nav.swipeStarting) return
    if (store.swipedHere != true) { store.swipedHere = true; store.scope.launch { runCatching { store.platform.write(SWIPED_FILE, "1") } } }
    val f = takeSwipeAhead(store) ?: Feed(store, !store.prefs.swipeOne)
    if (f.items.isNotEmpty()) {
        // The first title readied in a player on Home: claimed for the page, before Home lets it go.
        store.swipeWarm?.takeIf { it.data == f.items.first().first.data && it.streams != null }?.taken = true
        nav.push(Screen.Play(f.items.first().title, f.episodes(), 0, 0, feed = f)); return
    }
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
