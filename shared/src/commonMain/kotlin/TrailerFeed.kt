package com.streamlah

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/*
 * Trailers to swipe through, one at a time as Shorts are (Discord, jeckson): from a row of them in Explore. They are IMDb's own videos,
 * which play whole in the app's player where YouTube's don't; a title that has none is passed over. Nothing of it is kept as watched.
 */

/** Which titles' trailers: films' and shows' (TMDB's lists), or anime's ([anime]: AniList's). */
enum class TrailerList(val word: String, val anime: Boolean = false) {
    Soon("Coming soon"), Cinemas("In cinemas"), Films("Trending films"), Shows("Trending shows"), AnimeSoon("Coming soon", true), AnimeAiring("Airing now", true), AnimeTrending("Trending", true);
    val label get() = tr(word)
    /** Those it is chosen among. */
    val beside get() = entries.filter { it.anime == anime }
}

/** A title of a [TrailerList], with the day it comes or came out (days since 1970) and its wide picture; an anime's trailer is YouTube's video [tube], and [told] what is known of it. */
@Immutable class ToTrail(val title: Title, val day: Long?, val art: String?, val tube: String? = null, val told: Details? = null)

/** One that plays: what is known of it, and its trailer's files, found at [at]. */
@Stable class Trailing(val of: ToTrail, val details: Details?, val video: String, links: List<Stream>, at: Long) { var links = links; var at = at; val title get() = of.title
    /** Played by YouTube's own player ([TubeTurn]), which it lets apps show: its video there. */ val tube get() = of.tube }

/** What the feed goes through: [list]'s titles whose trailers play, looked for a few ahead of the one shown. */
@Stable class TrailerFeed(private val store: Store, first: TrailerList, private var from: ToTrail?) {
    var list by mutableStateOf(first); private set
    /** Those found, in turn: a new list each time, never one read while it is added to. */
    var ready by mutableStateOf<List<Trailing>>(emptyList()); private set
    /** Every title of the list was looked at. */
    var ended by mutableStateOf(false); private set
    var failed by mutableStateOf<String?>(null); private set
    /** The one the page is on, kept while another page is over it. */
    var at by mutableIntStateOf(0)
    var muted by mutableStateOf(false)
    private val waiting = ArrayDeque<ToTrail>(); private var page = 0; private var more = true; private val seen = HashSet<String>()
    private var job: Job? = null

    fun choose(l: TrailerList) { if (l == list) return; job?.cancel(); list = l; from = null; ready = emptyList(); waiting.clear(); seen.clear(); page = 0; more = true; ended = false; failed = null; at = 0; want(3) }
    fun again() { failed = null; want(at + 3) }

    /** At least [n] ready, where there are as many. */
    fun want(n: Int) {
        if (job?.isActive == true || ended || failed != null || ready.size >= n) return
        job = store.scope.launch {
            try {
                while (ready.size < n && !ended) {
                    from?.let { f -> from = null; if (seen.add(f.title.key)) trailing(f, true)?.let { ready += it } ?: run { store.notice = tr("No trailer of {1} plays here", f.title.name) } }
                    if (ready.size >= n) break
                    if (waiting.isEmpty()) {
                        if (!more) { ended = true; break }
                        val (l, on) = store.explore.toTrail(list, ++page); more = on
                        // Opened at one of the row: on from it, those before it after.
                        waiting += l.filter { it.title.key !in seen }; if (waiting.isEmpty()) continue
                    }
                    // Three at once, put in as they stand in the list.
                    val some = List(minOf(3, waiting.size)) { waiting.removeFirst() }.filter { seen.add(it.title.key) }
                    coroutineScope { some.map { async { trailing(it, false) } }.awaitAll() }.forEach { if (it != null) ready += it }
                }
            } catch (e: TimeoutCancellationException) { failed = tr("It took too long to answer") } catch (e: CancellationException) { throw e }
            catch (e: Throwable) { page = (page - 1).coerceAtLeast(0); failed = e.message ?: tr("Couldn't be reached") }
        }
    }

    /** [x] with its trailer; null for one that has none. [chosen]: opened by the person, so what else plays of it here is taken too. */
    private suspend fun trailing(x: ToTrail, chosen: Boolean): Trailing? = if (x.tube != null) { if (store.platform.playsTube && store.trailers.embeds(x.tube)) Trailing(x, x.told, "", emptyList(), store.platform.now()) else null } else try {
        withTimeout(25_000) {
            val d = store.known(x.title) ?: store.details(x.title)
            val imdb = (d.ids["imdb"] ?: store.idsOf(x.title, d, x.title.isFilm)["imdb"])?.takeIf { it.startsWith("tt") }
            val video = imdb?.let { store.trailers.imdbVideo(it) }?.let { "imdb:$it" }
            val links = video?.let { store.trailers.streams(it).links }.orEmpty()
            if (video != null && links.isNotEmpty()) Trailing(x, d, video, links, store.platform.now())
            else if (!chosen) null
            else store.trailerSoon(x.title, d).await().let { f -> f.data?.let { data -> f.streams?.links?.takeIf { it.isNotEmpty() }?.let { Trailing(x, d, data, it, store.platform.now()) } } }
        }
    } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    /** [t]'s files: IMDb's addresses work for a while only, so old ones are asked for again. */
    suspend fun links(t: Trailing): List<Stream> {
        if (store.platform.now() - t.at < 30 * 60_000L) return t.links
        val got = try { store.trailers.streams(t.video).links } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
        if (got.isNotEmpty()) { t.links = got; t.at = store.platform.now() }
        return t.links
    }
}

/** When it is out: In cinemas 15 Jan 2027, Starts 19 Jan 2027 (a show), Out 18 Dec 2026; its year where the day isn't known. */
internal fun outLine(x: ToTrail, today: Long): String? {
    val d = x.day ?: return x.title.year?.toString(); val say = dayText(d.toInt())
    return if (d <= today) tr("Out {1}", say) else if (x.title.isFilm) tr("In cinemas {1}", say) else tr("Starts {1}", say)
}
private fun aboutLine(t: Trailing, today: Long) = listOfNotNull(outLine(t.of, today), t.details?.tags?.take(2)?.joinToString(", ") { tr(it) }?.ifEmpty { null }, t.details?.minutes?.takeIf { it > 0 }?.let { m -> if (m >= 60) tr("{1} h {2} min", m / 60, m % 60) else tr("{1} min", m) }).joinToString(" · ")

/** Explore's row of them: wide pictures to press, each with when it is out; See all opens the feed at its first. */
@Composable
fun TrailersRow(all: List<ToTrail>, edge: Dp, nav: Nav, list: TrailerList = TrailerList.Soon, onFocus: (Title) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val tv = store.platform.isTv; val r = store.prefs.corners.dp.dp
    val today = dayNow(store.platform.now()); val drag = rememberLazyListState(); val w = if (LocalWide.current) 248.dp else 216.dp
    fun open(x: ToTrail?) { nav.leftFrom = x?.let { "trailer " + it.title.key }; nav.push(Screen.Trailers(TrailerFeed(store, list, x))) }
    Column(Modifier.padding(bottom = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge - 10.dp, bottom = 8.dp).height(32.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Txt(tr("Trailers"), type.row, Modifier.weight(1f)); SeeAll { open(null) } }
        Margins(edge, edge, snapped = tv) { LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = edge, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(all, key = { it.title.key }) { x ->
                val said = tr("Trailer") + ": " + x.title.name
                Column(Modifier.width(w).then(if (tv) Modifier else Modifier.pressable(r) { open(x) })) {
                    Box((if (tv) Modifier.leftFrom(nav, "trailer " + x.title.key).pressable(r, onFocus = { onFocus(x.title) }) { open(x) } else Modifier).semantics { contentDescription = said }.size(w, w * .5625f).clip(RoundedCornerShape(r)).background(Ink.raised), Alignment.Center) {
                        coil3.compose.AsyncImage(x.art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        Box(Modifier.size(42.dp).smokeGlass(CircleShape, Color.Black.copy(alpha = .55f), BUTTON_VEIL), Alignment.Center) { Icon(Icons.play, 17.dp, Color.White, Modifier.offset(x = 1.dp)) }
                    }
                    Txt(x.title.name, type.label, Modifier.padding(top = 9.dp), 1)
                    outLine(x, today)?.let { Txt(it, type.small, Modifier.padding(top = 1.dp), 1) }
                }
            }
        } }
    }
}

/** The feed: a trailer a page, the one shown playing in one player that goes along. Upright, its whole picture with its words under it; lying, wide or on a TV it fills the screen, and its words fade. */
@Composable
fun TrailersScreen(s: Screen.Trailers, nav: Nav) {
    val store = LocalStore.current; val feed = s.feed; val scope = rememberCoroutineScope(); val tv = store.platform.isTv
    val player = store.platform.rememberPreview() ?: store.platform.rememberQuietPlayer(16, false)
    // How many as this was last drawn, so that it never changes while the pages are laid out.
    val pages = rememberUpdatedState(feed.ready.size + if (feed.ended) 0 else 1)
    val pager = rememberPagerState(feed.at) { pages.value }
    val on = pager.settledPage; val now = feed.ready.getOrNull(on)
    val ring = remember { FocusRequester() }
    var paused by remember { mutableStateOf(false) }; var stirred by remember { mutableIntStateOf(0) }; var awake by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { if (store.music.player.playing) store.music.player.pause() }
    DisposableEffect(Unit) { store.platform.keepAwake(true); onDispose { store.platform.keepAwake(false); player.release() } }
    LaunchedEffect(on, feed.list, feed.failed) { feed.at = on; feed.want(on + 4) }
    fun turn(by: Int) { val to = pager.targetPage + by; if (to in 0 until pager.pageCount) scope.launch { if (store.light) pager.scrollToPage(to) else pager.animateScrollToPage(to) } }
    // YouTube's player, for those that are its: one for them all, told the next one's video.
    val tubes = remember { TubeTurn(store) { nav.open(store, tr("Trailer"), it) } }
    DisposableEffect(tubes) { onDispose { tubes.close() } }
    val covers = nav.sheet != null || nav.saveTo != null || nav.link != null || nav.party != null
    LaunchedEffect(tubes.player, covers) { tubes.player?.covered(covers) }
    LaunchedEffect(tubes, feed.muted) { tubes.mute(feed.muted) }
    // The one shown, opened; the one before it stops at once.
    var fails by remember { mutableIntStateOf(0) }; var opened by remember { mutableStateOf<Trailing?>(null) }
    LaunchedEffect(now, player) {
        val t = now ?: return@LaunchedEffect
        paused = false; stirred++
        if (t.tube != null) {
            player.pause(); opened = null
            when (tubes.play(t.tube!!, feed.muted)) { TubeTurn.End.Ended -> fails = 0; TubeTurn.End.Failed -> if (++fails > 2) return@LaunchedEffect }
            snapshotFlow { nav.sheet == null && nav.saveTo == null && !pager.isScrollInProgress }.first { it }
            turn(1); return@LaunchedEffect
        }
        tubes.stop()
        val links = feed.links(t); if (links.isEmpty()) return@LaunchedEffect
        val most = if (store.platform.metered || store.platform.lowMemory) 480 else if (store.platform.hasWindow || tv) 1080 else 720
        player.mute(feed.muted); player.open(ranked(links, most).first(), emptyList(), 0, false, most, links); opened = t
    }
    LaunchedEffect(player, feed.muted) { player.mute(feed.muted) }
    // At its end, or where it won't play, the next: but not on and on where none does (no connection).
    LaunchedEffect(player, now) {
        if (now == null || now.tube != null) return@LaunchedEffect
        // Its own end, not the one before's still told.
        snapshotFlow { opened === now && player.failure == null && !player.ended }.first { it }
        snapshotFlow { if (player.failure != null) 2 else if (player.showing && player.ended) 1 else 0 }.first { it > 0 }.let { how ->
            if (how == 2) { if (++fails > 2) return@LaunchedEffect } else fails = 0
            snapshotFlow { nav.sheet == null && nav.saveTo == null && !pager.isScrollInProgress }.first { it }
            turn(1)
        }
    }
    // Under another app, or a page of its own, it waits.
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(player) { life.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }.distinctUntilChanged().collect { up -> tubes.away(!up); if (now?.tube != null) return@collect; if (!up) player.pause() else if (!paused && !player.going && !player.ended && now != null) player.play() } }
    fun hold() { if (now?.tube != null) { scope.launch { tubes.toggle() }; return }; if (player.going) { player.pause(); paused = true } else { player.play(); paused = false }; stirred++ }
    fun details(t: Trailing) = nav.push(Screen.DetailsOf(t.title))
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown || nav.sheet != null) return@onPreviewKeyEvent false
        val hid = !awake; stirred++
        when (e.key) {
            Key.DirectionDown, Key.PageDown -> { turn(1); true }
            Key.DirectionUp, Key.PageUp -> { turn(-1); true }
            Key.Spacebar, Key.MediaPlayPause -> { hold(); true }
            Key.M -> { feed.muted = !feed.muted; true }
            // Words gone, the first press only brings them back.
            Key.DirectionCenter, Key.Enter, Key.DirectionLeft, Key.DirectionRight -> hid
            else -> false
        }
    }.pointerInput(Unit) {
        // A wheel or a touchpad: one trailer a turn of it, not a page dragged along by the pixel.
        var last = 0L
        awaitPointerEventScope { while (true) { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            if (e.type == PointerEventType.Move) stirred++
            if (e.type == PointerEventType.Scroll) { val by = e.changes.sumOf { it.scrollDelta.y.toDouble() }; val at = e.changes.first().uptimeMillis; e.changes.forEach { it.consume() }; if (kotlin.math.abs(by) > .2 && at - last > 420) { last = at; stirred++; turn(if (by > 0) 1 else -1) } }
        } }
    }) {
        val full = maxWidth > maxHeight || tv; val tall = maxHeight; val w = maxWidth
        // Its words stay while something is done, and while it is paused; upright they always do.
        LaunchedEffect(stirred, full, paused, now?.tube) { awake = true; if (full && !paused && now?.tube == null) { delay(4_500); awake = false } }
        // The page that looks has its place for a key: with one of its own the pager went along with it to the end, past every trailer found.
        // A short swipe turns it, also where a slow device saw little of it: not half a page as a pager's own.
        VerticalPager(pager, Modifier.fillMaxSize(), flingBehavior = PagerDefaults.flingBehavior(pager, snapPositionalThreshold = .1f), contentPadding = PaddingValues(bottom = if (full) 0.dp else 58.dp), userScrollEnabled = !store.platform.hasWindow, beyondViewportPageCount = 1, key = { feed.ready.getOrNull(it)?.title?.key ?: " next $it" }) { i ->
            val t = feed.ready.getOrNull(i)
            Box(Modifier.fillMaxSize().background(Color(0xFF0B0C0F))) {
                if (t == null) Looking(feed) else {
                    // Once it is opened: what the player shows before that is still the last one's.
                    val here = i == on && opened === t
                    // YouTube's player in its page, as the app's own: a swipe that begins on it is the feed's, a press its own.
                    val tube = tubes.player?.takeIf { i == on && t.tube != null }?.let { it to (tubes.shown == t.tube) }
                    if (t.tube != null && full) SideTrailer(t, tube, tubePlace(w, tall), nav, if (i == on) Modifier.focusRequester(ring) else Modifier) { details(t) }
                    else if (full) FullTrailer(t, here, player, Modifier.clickable(remember { MutableInteractionSource() }, null, enabled = !tv) { if (store.platform.hasWindow) hold() else if (awake) awake = false else stirred++ })
                    else UprightTrailer(t, here, player, tube, w, tall - 58.dp, feed, paused, nav, { hold() }) { details(t) }
                }
            }
        }
        val shown by animateFloatAsState(if (!full || awake) 1f else 0f, tween(if (awake) 180 else 700))
        if (full && now != null && now.tube == null) FullWords(now, feed.ready.getOrNull(on + 1), player, feed, ring, nav, shown, { turn(1) }) { details(now) }
        // The way back, whose trailers, and the sound: over all of them.
        if (shown > .01f) Row(Modifier.fillMaxWidth().graphicsLayer { alpha = shown }.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(horizontal = if (full) 28.dp else 16.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BackKey(nav)
            if (!tv) { ListChip(feed, nav); Spacer(Modifier.weight(1f)); SoundKey(feed) }
        }
    }
    if (store.platform.keys) LaunchedEffect(now != null) { if (now != null) { delay(80); ring.take() } }
}

/** While the next is looked for; why there is none. */
@Composable
private fun Looking(feed: TrailerFeed) = Column(Modifier.fillMaxSize().padding(40.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    val why = feed.failed
    if (why == null) Busy() else { Txt(why, LocalType.current.body.copy(color = ON_ART), maxLines = 4); Button(tr("Try again"), Icons.refresh) { feed.again() } }
}

/** Whose trailers these are, pressed for another list. */
@Composable
private fun ListChip(feed: TrailerFeed, nav: Nav, modifier: Modifier = Modifier) = Row(modifier.pressable(22.dp) {
    nav.sheet = Sheet(tr("Trailers"), null, feed.list.beside.map { l -> l.label to { feed.choose(l) } }, feed.list.beside.indexOf(feed.list))
}.smokeGlass(RoundedCornerShape(22.dp), Color.Black.copy(alpha = .45f)).height(44.dp).padding(start = 18.dp, end = 14.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) { Txt(feed.list.label, LocalType.current.label.copy(color = ON_ART), maxLines = 1); Icon(Icons.down, 14.dp, ON_ART) }

@Composable
private fun SoundKey(feed: TrailerFeed) = DarkKey(if (feed.muted) Icons.mute else Icons.sound, if (feed.muted) tr("Unmute") else tr("Mute")) { feed.muted = !feed.muted }

/** A round sign on the dark, whatever the app's colours. */
@Composable
private fun DarkKey(icon: ImageVector, tip: String, modifier: Modifier = Modifier, lit: Boolean = false, onClick: () -> Unit) =
    Box(modifier.pressable(22.dp, onClick = onClick).semantics { contentDescription = tip }.size(44.dp).background(if (lit) Ink.pandan else Color.White.copy(alpha = .16f), CircleShape), Alignment.Center) { Icon(icon, 18.dp, if (lit) Ink.on else ON_ART) }

/** Its picture until the video shows, then the video, faded in. */
@Composable
private fun TrailerPicture(t: Trailing, here: Boolean, player: Player, modifier: Modifier) {
    val store = LocalStore.current
    Box(modifier.background(Color.Black), Alignment.Center) {
        coil3.compose.AsyncImage(t.details?.background ?: t.of.art, null, Modifier.fillMaxSize(), contentScale = if (t.tube != null) ContentScale.Crop else ContentScale.Fit)
        if (here) {
            val seen by animateFloatAsState(if (player.showing) 1f else 0f, tween(if (store.light) 0 else 350))
            store.platform.Video(player, Modifier.fillMaxSize().graphicsLayer { alpha = seen })
        }
    }
}

@Composable
private fun Along(player: Player, modifier: Modifier) {
    val part = if (player.durationMs > 0) (player.positionMs.toFloat() / player.durationMs).coerceIn(0f, 1f) else 0f
    Box(modifier.height(3.dp).background(Color.White.copy(alpha = .22f))) { Box(Modifier.fillMaxHeight().fillMaxWidth(part).background(ON_ART)) }
}

/** On a phone held upright: the whole picture a little above the middle, and under it what it is. */
@Composable
private fun UprightTrailer(t: Trailing, here: Boolean, player: Player, tube: Pair<TubePlayer, Boolean>?, w: Dp, h: Dp, feed: TrailerFeed, paused: Boolean, nav: Nav, hold: () -> Unit, details: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val today = dayNow(store.platform.now())
    Colours(t.title, w, h)
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .35f), .55f to Color.Black.copy(alpha = .6f), 1f to Color.Black.copy(alpha = .88f))))
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(h * .2f + 24.dp))
        Box(Modifier.fillMaxWidth().height(w * .5625f)) {
            Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClick = hold), Alignment.Center) {
                TrailerPicture(t, here, player, Modifier.fillMaxSize())
                if (here && paused) Box(Modifier.size(58.dp).smokeGlass(CircleShape, Color.Black.copy(alpha = .55f), BUTTON_VEIL), Alignment.Center) { Icon(Icons.play, 24.dp, Color.White, Modifier.offset(x = 1.dp)) }
                if (here) Along(player, Modifier.align(Alignment.BottomStart).fillMaxWidth())
            }
            tube?.let { TubeIn(it, w) }
        }
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 20.dp).padding(top = 18.dp)) {
            Txt(t.title.name, type.title.copy(color = ON_ART), maxLines = 2)
            Txt(aboutLine(t, today), type.small.copy(color = ON_ART.copy(alpha = .9f), fontSize = 13.5.sp), Modifier.padding(top = 6.dp), 2)
            t.details?.plot?.takeIf { it.isNotBlank() }?.let { Txt(it, type.body.copy(color = ON_ART.copy(alpha = .72f)), Modifier.padding(top = 9.dp), 3) }
            Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { TrailerKeys(t, nav, Modifier, details) }
            if (t.tube != null) Txt(tr("Played by YouTube"), type.small.copy(color = ON_ART.copy(alpha = .6f)), Modifier.padding(top = 14.dp), 1)
        }
    }
}

@Composable
private fun RowScope.TrailerKeys(t: Trailing, nav: Nav, entry: Modifier, details: () -> Unit) {
    val store = LocalStore.current; val kept = store.isSaved(t.title) || store.saved.collections.any { c -> c.items.any { it.key == t.title.key } }
    Ivory(tr("Details"), null, entry, over = true, onClick = details)
    DarkKey(if (kept) Icons.bookmark else Icons.plus, if (kept) tr("In Library") else tr("Save to"), lit = kept) { nav.saveTo = t.title }
    if (shareable(store, t.title)) DarkKey(Icons.share, tr("Share")) { shareTitle(store, nav, t.title) }
}

/** Where YouTube's player is on a page [w] by [h] that lies, or a computer's: at the left, its words beside it. */
private fun tubePlace(w: Dp, h: Dp): DpRect {
    val across = minOf((w - 76.dp) * .64f, (h - 96.dp) * 16f / 9f); val high = across * .5625f; val top = maxOf(72.dp, (h - high) / 2)
    return DpRect(28.dp, top, 28.dp + across, top + high)
}
/** YouTube's player where its page's picture is, nothing of the app's on it; aside, by more than [w], until it has this one's video. */
@Composable
private fun TubeIn(tube: Pair<TubePlayer, Boolean>, w: Dp) = Box(Modifier.fillMaxSize().clipToBounds()) { tube.first.Page(Modifier.absoluteOffset(x = if (tube.second) 0.dp else w * 2).fillMaxSize().background(Color.Black).testTag("tube")) }
/** A trailer YouTube plays, lying or on a computer: its picture where the player comes ([at]), what it is and its buttons beside it, never on it. */
@Composable
private fun SideTrailer(t: Trailing, tube: Pair<TubePlayer, Boolean>?, at: DpRect, nav: Nav, entry: Modifier, details: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val today = dayNow(store.platform.now()); val low = at.height < 320.dp
    Box(Modifier.fillMaxSize()) {
        coil3.compose.AsyncImage(t.of.art, null, Modifier.absoluteOffset(at.left, at.top).size(at.width, at.height).background(Color.Black), contentScale = ContentScale.Crop)
        tube?.let { Box(Modifier.absoluteOffset(at.left, at.top).size(at.width, at.height)) { TubeIn(it, at.right * 2) } }
        Column(Modifier.fillMaxSize().absolutePadding(left = at.right + 24.dp, right = 24.dp, top = at.top, bottom = 12.dp).focusGroup()) {
            Txt(t.title.name, type.title.copy(color = ON_ART, fontSize = if (low) 21.sp else 30.sp, lineHeight = if (low) 25.sp else 35.sp), maxLines = if (low) 2 else 3)
            Txt(aboutLine(t, today), type.small.copy(color = ON_ART.copy(alpha = .9f)), Modifier.padding(top = 6.dp), 2)
            t.details?.plot?.takeIf { it.isNotBlank() }?.let { Txt(it, type.body.copy(color = ON_ART.copy(alpha = .78f)), Modifier.padding(top = 8.dp), if (low) 3 else 8) }
            Row(Modifier.padding(top = if (low) 12.dp else 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { TrailerKeys(t, nav, entry, details) }
            Txt(tr("Played by YouTube"), type.small.copy(color = ON_ART.copy(alpha = .6f)), Modifier.padding(top = 12.dp), 1)
        }
    }
}

/** Lying, on a computer or a TV: the trailer fills the screen, whole. */
@Composable
private fun FullTrailer(t: Trailing, here: Boolean, player: Player, modifier: Modifier) = TrailerPicture(t, here, player, modifier.fillMaxSize())

/** Over it: what it is and its buttons at the foot, what comes next beside them, and how far it is. */
@Composable
private fun BoxWithConstraintsScope.FullWords(t: Trailing, next: Trailing?, player: Player, feed: TrailerFeed, ring: FocusRequester, nav: Nav, shown: Float, go: () -> Unit, details: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val today = dayNow(store.platform.now()); val low = maxHeight < 480.dp; val tv = store.platform.isTv
    // A remote's or a keyboard's focus stays on them while they can't be seen (gone with them, its keys would do nothing); a finger passes through.
    if (shown > .01f || store.platform.keys) Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown }) {
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(.62f).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .82f)))))
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(horizontal = if (low) 28.dp else 48.dp).padding(bottom = if (low) 22.dp else 38.dp), Arrangement.spacedBy(40.dp), Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Txt(t.title.name, type.title.copy(color = ON_ART, fontSize = if (low) 25.sp else 38.sp, lineHeight = if (low) 29.sp else 42.sp), maxLines = 2)
                Txt(aboutLine(t, today), type.label.copy(color = ON_ART.copy(alpha = .92f)), Modifier.padding(top = 6.dp), 1)
                t.details?.plot?.takeIf { it.isNotBlank() }?.let { Txt(it, type.body.copy(color = ON_ART.copy(alpha = .8f)), Modifier.padding(top = 8.dp).widthIn(max = 640.dp), if (low) 1 else 2) }
                Row(Modifier.padding(top = if (low) 12.dp else 18.dp).focusGroup(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    TrailerKeys(t, nav, Modifier.focusRequester(ring), details)
                    // A remote's Up and Down go from trailer to trailer: what is at the top for a mouse is here for it.
                    if (tv) { SoundKey(feed); ListChip(feed, nav) }
                }
            }
            if (next != null && !low) Column(Modifier.width(210.dp).then(if (tv) Modifier else Modifier.pressable(12.dp, onClick = go))) {
                Txt(tr("Next trailer"), type.small.copy(color = ON_ART.copy(alpha = .85f)), Modifier.padding(bottom = 8.dp), 1)
                coil3.compose.AsyncImage(next.of.art ?: next.details?.background, null, Modifier.size(210.dp, 118.dp).clip(RoundedCornerShape(12.dp)).background(Ink.raised), contentScale = ContentScale.Crop)
                Txt(next.title.name, type.small.copy(color = ON_ART, fontWeight = FontWeight.Bold), Modifier.padding(top = 8.dp), 1)
            }
        }
        Along(player, Modifier.align(Alignment.BottomStart).fillMaxWidth())
    }
}
