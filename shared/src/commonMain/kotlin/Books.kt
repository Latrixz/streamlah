package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*

/** Whether Audiobooks is a category here: once a source is in it ([Store.booksHere]); until then it isn't offered. */
object Books {
    var here: () -> Boolean = { false }
    /** What a book's parts are, as songs: their source in Music's player. */
    const val SOURCE = "book"
    /** Speeds a book can be heard at. */
    val speeds = listOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
    /** The sleep timer's choices, in minutes; 0 for the end of the part playing. */
    val sleeps = listOf(15, 30, 45, 60, 0)
}

object BookIcons {
    val headphones = Icons.huge("M4 17V12C4 7.58172 7.58172 4 12 4C16.4183 4 20 7.58172 20 12V17", "M4 15.5C4 14.6716 4.67157 14 5.5 14H7V20H5.5C4.67157 20 4 19.3284 4 18.5V15.5Z", "M20 15.5C20 14.6716 19.3284 14 18.5 14H17V20H18.5C19.3284 20 20 19.3284 20 18.5V15.5Z")
    /** Back half a minute: a ring turning back. */
    val back = Icons.huge("M3.5 12A8.5 8.5 0 1 0 6.1 5.9", "M6.5 2.5V6.5H2.5")
    /** On half a minute: a ring turning on. */
    val ahead = Icons.huge("M20.5 12A8.5 8.5 0 1 1 17.9 5.9", "M17.5 2.5V6.5H21.5")
    val moon = Icons.huge("M21.5 14.08A9 9 0 1 1 9.92 2.5A7 7 0 0 0 21.5 14.08Z")
}

/**
 * Audiobooks heard as Music is, not watched: a book's parts are the queue of Music's player, so it plays on with the screen off,
 * with the lock screen's buttons and the next part following by itself. Where it was left goes to Keep watching (Keep listening
 * in Audiobooks), as a video's does, and syncs with it. Its speed is the person's (Prefs.listenSpeed); a sleep timer pauses it.
 */
class BookPlayer(private val store: Store) : MusicSource {
    override val id = Books.SOURCE
    override val name get() = Media.Audiobooks.label
    override suspend fun home() = emptyList<MusicShelf>()
    override suspend fun search(query: String) = MusicFound()
    override suspend fun page(item: MusicItem): MusicPage = throw MusicError(tr("Its source is not here"))

    private val player get() = store.music.player
    /** The book that plays, and its parts in order. */
    var book by mutableStateOf<Title?>(null); private set
    var parts by mutableStateOf<List<Episode>>(emptyList()); private set
    /** When the sleep timer pauses it (the device's clock); null for none. At the end of the part is [MusicPlayer.holdAfter]. */
    val sleepAt get() = player.sleepAt
    private var keeping: Job? = null
    private var kept = -1L
    /** Whose [book] is: the profile, or its private space, it was opened in ([Store.keepsFor]). */
    private var whose: Whose? = null

    /** A book's part the person chose to play: it is heard here, where [s] is a book and the device can play sound; true where so. */
    fun listen(s: Screen.Play): Boolean {
        if (s.feed != null || !isBook(s.title) || store.platform.audio() == null) return false
        play(s.title, s.episodes, s.index, s.startMs, s.art, s.partial)
        return true
    }

    /** A novel's chapter kept as sound whose file isn't here (another device's, or removed since): the novel, opened at it. */
    fun readInstead(s: Screen.Play): Screen.Novel? {
        val e = s.episodes.getOrNull(s.index) ?: return null
        return if (s.title.spoken && store.downloads.local(s.title, e.data) == null) Screen.Novel(novelOf(s.title), listOf(e), 0, partial = true) else null
    }

    /** [t] is a book: its source is heard as one ([Prefs.heardAsBook]), or it was found in the folder of downloaded ones. */
    fun isBook(t: Title) = !t.trailer && t.source != LIVE && if (t.source == DIRECT) t.spoken || store.downloads.foundBook(t) else store.source(t.source)?.let { store.prefs.heardAsBook(it) } == true

    /** Plays [t]'s part [index] of [episodes] from [startMs]; where they are only the one to start ([partial]), the rest are asked for. */
    fun play(t: Title, episodes: List<Episode>, index: Int, startMs: Long, art: String?, partial: Boolean) {
        val e = episodes.getOrNull(index) ?: return
        val p = player
        // The same part already here: only its player shown.
        if (book?.key == t.key && p.now?.source == Books.SOURCE && p.now?.id == e.data) { if (!p.playing) p.resume(); p.open = true; return }
        save()
        val by = store.whose
        store.scope.launch {
            val here = if (t.spoken) store.downloads.spokenParts(t) else null
            val d = if (here == null && (partial || episodes.size < 2)) runCatching { store.details(t) }.getOrNull() else null
            val all = here?.ifEmpty { null } ?: d?.episodes?.takeIf { it.isNotEmpty() }?.let { queue(it, it.firstOrNull { x -> x.data == e.data } ?: it.first()) } ?: episodes
            val at = all.indexOfFirst { it.data == e.data }.takeIf { it >= 0 } ?: 0
            val told = d?.title?.takeIf { it.poster != null } ?: t
            // The poster it shows with elsewhere; one its site gives only with headers is asked for with them on the lock screen too.
            val cover = store.coverOf(t) ?: store.standInOf(t) ?: told.poster ?: art
            told.poster?.let { OwnPictures.asks(it, told.posterHeaders); wholePicture(it)?.let { w -> OwnPictures.asks(w, told.posterHeaders) } }
            coverNow = cover
            book = t; parts = all; kept = -1L; whose = by
            p.rateOf = { s -> if (s.source == Books.SOURCE) store.prefs.listenSpeed else 1f }
            p.stopping = ::save
            p.play(all.mapIndexed { i, x -> song(t, x, i, cover) }, at, startMs = startMs)
            p.open = true
            keep()
        }
    }

    private var coverNow: String? = null
    /** More of [t]'s chapters were saved as sound: where it is the book playing, they take their places among its parts. */
    fun joined(t: Title) {
        val b = book ?: return
        if (b.key != t.key || player.now?.source != Books.SOURCE) return
        val all = store.downloads.spokenParts(b); val had = parts.mapTo(HashSet()) { it.data }
        if (all.none { it.data !in had }) return
        // A part whose file was taken away meanwhile stays until the book is played again.
        val now = ArrayList(parts); val new = ArrayList<Pair<Int, Song>>()
        for ((i, e) in all.withIndex()) if (e.data !in had) {
            val before = all.subList(0, i).lastOrNull { x -> now.any { it.data == x.data } }
            val at = if (before == null) 0 else now.indexOfFirst { it.data == before.data } + 1
            now.add(at, e); new += at to song(b, e, at, coverNow)
        }
        parts = now; player.join(new)
    }

    private fun song(t: Title, e: Episode, i: Int, art: String?) = Song(e.data, partName(e, i), Books.SOURCE, artist = bookName(t.name), album = bookName(t.name), art = e.poster ?: art)

    /** A part's streams, as its source gives them (its own download, where there is one). */
    internal var linksOf: suspend (Title, String) -> List<Stream> = { b, d -> store.streams(b, d).links.ifEmpty { store.links(b, d).links } }

    /** A part's stream: the best its source gives that plays as sound. */
    override suspend fun stream(t: Song): MusicStream {
        val b = book ?: throw MusicError(tr("Its source is not here"))
        val links = linksOf(b, t.id)
        val l = links.filter { !it.drm && !it.torrent }.maxByOrNull { it.quality } ?: throw MusicError(tr("No streams found"))
        return MusicStream(l.url, l.headers)
    }

    /** A part began: it comes first in Keep watching. Told by Music's player. */
    fun started(s: Song) {
        val b = book ?: return; val e = parts.firstOrNull { it.data == s.id } ?: return
        kept = -1L
        store.keepsFor(whose, "open|" + b.key) { store.opened(b, e) }
    }

    /** Where it is, kept now and then while it plays, and as it pauses, stops or another part begins. */
    private fun keep() {
        keeping?.cancel()
        keeping = store.scope.launch {
            while (isActive) {
                delay(2_000)
                val p = player
                if (p.now?.source != Books.SOURCE) break
                if (p.playing && kotlin.math.abs(p.positionMs - kept) >= 15_000 || !p.playing && p.positionMs != kept) save()
            }
        }
    }

    fun save() {
        val p = player; val b = book ?: return
        val s = p.now?.takeIf { it.source == Books.SOURCE } ?: return
        val e = parts.firstOrNull { it.data == s.id } ?: return
        if (p.positionMs <= 0 || p.durationMs <= 0) return
        kept = p.positionMs
        val at = p.positionMs; val of = p.durationMs
        store.keepsFor(whose, b.key + "|" + e.id) { store.watched(b, e, at, of) }
    }

    fun skip(ms: Long) { val p = player; p.seek((p.positionMs + ms).coerceIn(0, (p.durationMs - 1_000).coerceAtLeast(0))) }

    fun speed(x: Float) { store.setPrefs { it.copy(listenSpeed = x) }; player.rate(x) }

    /** Pauses after [minutes], or at the end of the part (0); null for no timer. */
    fun sleep(minutes: Int?) = player.sleep(minutes)
}

/** Keep watching's name in [media]: Keep reading for manga and novels, Keep listening for audiobooks. */
fun keepWord(media: Media) = when (media) { Media.Manga, Media.Novels -> tr("Keep reading"); Media.Audiobooks -> tr("Keep listening"); else -> tr("Keep watching") }

/** A book's name as said: "… Audiobook" as its sites end it, without. */
fun bookName(name: String) = name.trim().replace(Regex("\\s*[-–—|:]?\\s*\\(?(unabridged )?audio ?book\\)?\\s*$", RegexOption.IGNORE_CASE), "").ifEmpty { name }

/** A part's name: its own (GoldenAudiobooks' Part 3), or Chapter 3 where it is only a number. */
fun partName(e: Episode, i: Int) = e.name?.trim()?.takeIf { it.isNotEmpty() && it.toIntOrNull() == null } ?: tr("Chapter {1}", e.number ?: e.name?.trim()?.toIntOrNull() ?: (i + 1))

/** What a book's player shows instead of the queue: its parts. */
private enum class BookPart { Cover, Parts }

/** A book heard: its cover, the part and where in it, back and on half a minute, its speed, the sleep timer and its parts. */
@Composable
fun BookPlayingScreen(modifier: Modifier = Modifier) {
    val store = LocalStore.current; val p = store.music.player; val type = LocalType.current; val b = store.books
    val s = p.now ?: return
    val wide = LocalWide.current
    var part by remember { mutableStateOf(BookPart.Cover) }
    store.platform.BackHandler(true) { if (part != BookPart.Cover && !wide) part = BookPart.Cover else p.open = false }
    val nav = remember { NavHolder.nav }
    val first = remember { androidx.compose.ui.focus.FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    Box(modifier.fillMaxSize().coverLight(s.album ?: s.title, s.art, .95f)) {
        Column(Modifier.fillMaxSize().clearOfTop().navigationBarsPadding().padding(horizontal = if (wide) 40.dp else 22.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Tap(Icons.down, size = 26.dp, said = tr("Close")) { p.open = false }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Txt(tr("Listening to"), type.small.copy(textAlign = TextAlign.Center, color = Ink.ivory.copy(alpha = .7f)))
                    Txt(s.album ?: "", type.label.copy(textAlign = TextAlign.Center))
                }
                Tap(MusicIcons.dots, said = tr("More")) { nav?.let { n -> bookSheet(store, n) } }
            }
            val controls: @Composable ColumnScope.() -> Unit = {
                Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
                    Txt(s.title, type.title.copy(fontSize = 24.sp, lineHeight = 28.sp), maxLines = 2)
                    Txt(s.album ?: "", type.body.copy(color = Ink.ivory.copy(alpha = .7f), fontSize = 16.sp), maxLines = 2)
                }
                Box(Modifier.padding(top = 12.dp)) { SeekBar(p.positionMs, p.durationMs, false) { p.seek(it) } }
                // Its buttons lie left to right, whatever is read, as the player's do.
                CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) { Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Tap(Icons.previous, size = 26.dp, said = tr("Chapter before")) { p.previous() }
                    Jump(BookIcons.back, tr("{1} seconds back", 30)) { b.skip(-30_000) }
                    Box(Modifier.focusRequester(first).pressable(34.dp) { p.toggle() }.size(68.dp).background(Ink.ivory, CircleShape), Alignment.Center) {
                        if (p.buffering && p.playing) Busy(Modifier.width(38.dp)) else Icon(if (p.playing) Icons.pause else Icons.play, 30.dp, Ink.base)
                    }
                    Jump(BookIcons.ahead, tr("{1} seconds ahead", 30)) { b.skip(30_000) }
                    Tap(Icons.next, size = 26.dp, said = tr("Next chapter")) { p.next() }
                } }
                // Its speed and the sleep timer at one side, its parts at the other.
                Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    val speed = store.prefs.listenSpeed
                    Pill(Icons.speed, speedLabel(speed), speed != 1f) { nav?.let { n -> speedSheet(store, n) } }
                    val clock by produceState(store.platform.now(), b.sleepAt) { while (b.sleepAt != null) { value = store.platform.now(); delay(1_000) } }
                    val sleep = b.sleepAt?.let { length((it - clock).coerceAtLeast(0)) } ?: if (p.holdAfter) tr("End of the chapter") else tr("Sleep")
                    Pill(BookIcons.moon, sleep, b.sleepAt != null || p.holdAfter) { nav?.let { n -> sleepSheet(store, n) } }
                    Spacer(Modifier.weight(1f))
                    if (!wide) Tap(MusicIcons.queue, part == BookPart.Parts, 20.dp, said = tr("Chapters")) { part = if (part == BookPart.Parts) BookPart.Cover else BookPart.Parts }
                }
            }
            if (wide) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(40.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                    BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth(), contentAlignment = Alignment.Center) { val size = minOf(maxWidth, maxHeight, 420.dp); BookCover(s.album ?: s.title, s.art, size) }
                    controls()
                }
                Box(Modifier.weight(1f).fillMaxHeight().padding(bottom = 16.dp)) { PartsList() }
            } else Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                    when (part) {
                        BookPart.Cover -> BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { BookCover(s.album ?: s.title, s.art, minOf(maxWidth, maxHeight)) }
                        BookPart.Parts -> PartsList()
                    }
                }
                controls()
            }
        }
    }
}

/** A book's cover; headphones where it has none. */
@Composable
private fun BookCover(name: String, url: String?, size: Dp) {
    if (url != null) return Art(name, url, size, radius = 10.dp)
    Box(Modifier.size(size).background(if (Ink.light) Ink.line else Ink.raised, RoundedCornerShape(10.dp)), Alignment.Center) { Icon(BookIcons.headphones, size * .3f, Ink.mute.copy(alpha = .7f)) }
}

/** Back or on half a minute: its ring, and 30 in it. */
@Composable
private fun Jump(icon: ImageVector, said: String, onClick: () -> Unit) {
    val type = LocalType.current
    Box(Modifier.pressable(26.dp, onClick = onClick).size(52.dp).semanticsSaid(said), Alignment.Center) {
        Icon(icon, 34.dp, Ink.ivory)
        Txt("30", type.small.copy(fontSize = 10.sp, color = Ink.ivory, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), Modifier.padding(top = 2.dp))
    }
}

private fun Modifier.semanticsSaid(said: String) = semantics { contentDescription = said }

/** A small round-ended button with its sign and what it is set to; in the accent while it is set. */
@Composable
private fun Pill(icon: ImageVector, words: String, on: Boolean, onClick: () -> Unit) {
    val type = LocalType.current
    val tint = if (on) Ink.pandan else Ink.ivory
    Row(Modifier.pressable(18.dp, onClick = onClick).background(Ink.ivory.copy(alpha = if (on) .14f else .08f), RoundedCornerShape(18.dp)).padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Icon(icon, 16.dp, tint); Txt(words, type.small.copy(color = tint, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
    }
}

/** The book's parts: the one playing lit, those heard marked; a touch plays one. */
@Composable
private fun PartsList() {
    val store = LocalStore.current; val p = store.music.player; val type = LocalType.current
    val q = p.queue
    val book = store.books.book
    val marks = book?.let { store.marks(it) }.orEmpty()
    // The one playing in sight, with two before it (and the heading, near the start).
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (q.at - 1).coerceAtLeast(0))
    LazyColumn(Modifier.fillMaxSize().scrollBar(list), list) {
        item { Txt(tr("Chapters"), type.row.copy(fontSize = 19.sp), Modifier.padding(vertical = 10.dp)) }
        itemsIndexed(q.songs, key = { i, s -> "p$i" + s.id }) { i, s ->
            val e = store.books.parts.firstOrNull { it.data == s.id }
            val heard = e?.let { marks[it.id] } ?: 0f
            Row(Modifier.fillMaxWidth().pressable(8.dp) { p.playAt(i) }.background(if (i == q.at) Ink.ivory.copy(alpha = .08f) else Color.Transparent, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 12.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Box(Modifier.width(28.dp), Alignment.Center) {
                    if (i == q.at) Icon(if (p.playing) BookIcons.headphones else Icons.pause, 18.dp, Ink.pandan)
                    else if (heard >= FINISHED) Icon(Icons.check, 16.dp, Ink.mute)
                    else Txt("${i + 1}", type.small.copy(color = Ink.mute))
                }
                Txt(s.title, type.label.copy(color = if (i == q.at) Ink.pandan else if (heard >= FINISHED) Ink.mute else Ink.ivory), Modifier.weight(1f), maxLines = 2)
                if (heard > 0f && heard < FINISHED) Box(Modifier.width(40.dp).height(3.dp).background(Ink.ivory.copy(alpha = .2f), RoundedCornerShape(2.dp))) { Box(Modifier.fillMaxWidth(heard).fillMaxHeight().background(Ink.ivory, RoundedCornerShape(2.dp))) }
            }
        }
    }
}

private fun speedSheet(store: Store, nav: Nav) {
    val now = store.prefs.listenSpeed
    nav.sheet = Sheet(tr("Speed"), null, Books.speeds.map { x -> (if (x == 1f) tr("Normal") else speedLabel(x)) to { store.books.speed(x) } }, chosen = Books.speeds.indexOf(now))
}

internal fun sleepSheet(store: Store, nav: Nav) {
    val b = store.books; val p = store.music.player
    val on = b.sleepAt != null || p.holdAfter
    nav.sheet = Sheet(tr("Sleep timer"), if (p.now?.source == Books.SOURCE) tr("It pauses, and where you were is kept") else null, Books.sleeps.filter { it != 0 || p.now?.live != true }.map { m -> (if (m == 0) (if (p.now?.source == Books.SOURCE) tr("End of the chapter") else tr("End of the song")) else tr("After {1} minutes", m)) to { b.sleep(m) } } +
        listOfNotNull(if (on) tr("Turn off") to { b.sleep(null) } else null), chosen = if (p.holdAfter) Books.sleeps.indexOf(0) else -1)
}

/** What else for the book: its page, or stopping. */
private fun bookSheet(store: Store, nav: Nav) {
    val b = store.books.book ?: return
    nav.sheet = menuOf(bookName(b.name), null, listOf(
        Doing(tr("The title's page"), Icons.info) { store.music.player.open = false; nav.push(Screen.DetailsOf(b)) },
        Doing(tr("Stop"), Icons.close, 2) { store.music.player.stop() },
    ), art = posterArt(b))
}
