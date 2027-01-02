package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

/*
 * Bookmarks: a manga's page, a novel's paragraph or a moment of a video, kept with one press in the reader or the player
 * (a lit key there says one is kept where it is; pressed again, it goes). A title's are on its page, above its episodes or chapters;
 * all of them in the Library's Bookmarks. Each opens straight at its place; a note of the person's own can go with it.
 */

/** Where [b] is, in a few words: "Chapter 42  ·  Page 7", "S1 E5  ·  18:42", a film's moment alone. */
fun bookmarkWhere(b: Bookmark): String = when {
    b.video -> listOfNotNull(episodeOf(b), clock(b.ms)).joinToString("  ·  ")
    b.manga -> listOfNotNull(chapterName(b), tr("Page {1}", b.page + 1)).joinToString("  ·  ")
    // A paragraph says itself by its first words, where there are any.
    else -> listOfNotNull(chapterName(b), if (b.words.isNullOrBlank()) tr("{1}% read", (b.within * 100).toInt()) else null).joinToString("  ·  ")
}
/**
 * A video's episode: S1 E5 by its numbers, else its source's name for it (issue 44: an episode with no number said only its time).
 * Not a film's ("Full movie", the film's own name), nor the title's own name.
 */
private fun episodeOf(b: Bookmark) = place(b.season, b.number)
    ?: b.name?.trim()?.takeIf { it.isNotEmpty() && !b.title.isFilm && !it.equals(b.title.name.trim(), ignoreCase = true) }
/** [b] numbered by its place among [all], its title's episodes, where its source gave it neither a number nor a name and there are several. */
internal fun numberedAmong(b: Bookmark, all: List<Episode>): Bookmark {
    if (!b.video || b.number != null || !b.name.isNullOrBlank()) return b
    val at = all.indexOfFirst { it.data == b.data }
    return if (all.size > 1 && at >= 0) b.copy(number = at + 1) else b
}
private fun chapterName(b: Bookmark) = b.name?.takeIf { it.isNotBlank() } ?: b.number?.let { tr("Chapter {1}", it) }

/** Where [b] opens: its chapter at its page or paragraph, or its episode at its moment; the title's other chapters or episodes come with it. */
fun openBookmark(b: Bookmark): Screen = when {
    b.manga -> Screen.Read(b.title, listOf(b.episode()), 0, b.page + 1, partial = true, startWithin = b.within)
    b.novel -> Screen.Novel(b.title, listOf(b.episode()), 0, b.within, partial = true, startChar = b.mark?.from ?: 0)
    else -> Screen.Play(b.title, listOf(b.episode()), 0, b.ms, null, partial = true)
}

/**
 * Kept, or taken away where one already is at that place; what was done said over the page, a press on it adding a note.
 * Its picture made as it is kept, but in a private space (the picture would lie in the app's files unsealed) ([BookmarkPictures]): of [page], a manga page's file, where it was on screen; or [player]'s frame.
 */
fun markHere(store: Store, nav: Nav, b: Bookmark, page: String? = null, player: Player? = null) {
    when (store.toggleBookmark(b)) {
        true -> { val key = store.bookmarkKeyOf(b); store.tell(tr("Bookmarked. Press here to add a note"), Icons.bookmark) { nav.noting = key }
            if (store.space == null) store.scope.launch { runCatching { if (!page.isNullOrEmpty()) BookmarkPictures.ofPage(store.platform, key, page, b.within) else if (player != null) BookmarkPictures.ofFrame(store.platform, key, player) } } }
        false -> { store.notice = tr("Bookmark removed"); store.forgetBookmarkPicture(store.bookmarkKeyOf(b)) }
    }
}

/**
 * A chapter bookmarked in Mihon (or an episode in Aniyomi), as a bookmark here: at its start, as theirs are of the whole chapter. What opens
 * it is made as the manga host gives it, without its date: by that it is known for one whose title's page wasn't seen yet ([settledBookmarks]).
 */
internal fun broughtBookmark(t: Title, c: MihonBackup.Chapter, at: Long, now: Long): Bookmark {
    val o = buildJsonObject { put("url", c.url); put("name", c.name); put("number", c.number.toDouble()); put("scanlator", c.by) }
    return Bookmark(t, o.toString(), c.name.ifBlank { null }, null, MangaParts.numberOf(o)?.takeIf { it == kotlin.math.floor(it) }?.toInt(), at = at, changed = now)
}
private fun brought(b: Bookmark) = chapterAddress(b.data) != null && runCatching { "date" !in Json.parseToJsonElement(b.data).jsonObject }.getOrDefault(false)
/**
 * [all] with those a backup brought ([broughtBookmark]) under [pre] (a profile's title) as the title's own chapters, now that they are known
 * ([episodes]): the reader's key is lit at them then, and takes them away. One the person kept at the same place since stays instead. Null where nothing changes.
 */
internal fun settledBookmarks(all: Map<String, Bookmark>, pre: String, episodes: List<Episode>, now: Long): Map<String, Bookmark>? {
    val waiting = all.filter { (k, b) -> k.startsWith(pre) && brought(b) }
    if (waiting.isEmpty()) return null
    val byAddress = HashMap<String, Episode>(); for (e in episodes) chapterAddress(e.data)?.let { byAddress.getOrPut(it) { e } }
    val out = LinkedHashMap(all); var moved = false
    for ((k, b) in waiting) {
        val e = byAddress[chapterAddress(b.data)] ?: continue
        val x = b.copy(data = e.data, name = e.name, season = e.season, number = e.number, changed = maxOf(now, b.changed + 1))
        val key = pre + bookmarkPlace(x)
        if (key == k) continue
        out.remove(k); if (key !in out) out[key] = x; moved = true
    }
    return if (moved) out else null
}

/** Those of [came] that aren't a chapter's start [there] already has: kept by the same address, one as a backup says it and one as its source does. */
internal fun startsOnce(came: Map<String, Bookmark>, there: Map<String, Bookmark>): Map<String, Bookmark> {
    fun start(b: Bookmark) = if (b.page == 0 && b.ms < 1000 && b.mark == null) chapterAddress(b.data)?.let { b.title.key + "|" + it } else null
    val had = there.values.mapNotNullTo(HashSet(), ::start)
    return came.filterValues { b -> start(b)?.let { it !in had } != false }
}
/** [came] and [there] as one: a chapter's start in both once, the one there, or the one with a note where only that has one. */
internal fun joinedBookmarks(came: Map<String, Bookmark>, there: Map<String, Bookmark>): Map<String, Bookmark> {
    val noted = startsOnce(came.filter { (k, b) -> b.note.isNotEmpty() && there[k]?.note.isNullOrEmpty() }, there.filterValues { it.note.isNotEmpty() })
    return startsOnce(came - noted.keys, there + noted) + startsOnce(there, noted) + noted
}

/** What takes [b] away says. */
private fun removes(b: Bookmark?) = if (b?.mark != null) tr("Remove highlight") else tr("Remove bookmark")

/** Held (or its menu key): open it ([open], where it is opened otherwise than as a page of its own), its note, or take it away. */
fun bookmarkSheet(store: Store, nav: Nav, key: String, b: Bookmark, open: () -> Unit = { nav.push(openBookmark(b)) }) {
    val (w, h) = if (b.video) MENU_WIDE else MENU_TALL
    nav.sheet = menuOf(bookmarkWhere(b).ifEmpty { b.title.name }, dayText(localDay(b.at)), listOf(
        Doing(tr("Open"), if (b.video) Icons.play else Icons.book) { open() },
        Doing(if (b.note.isEmpty()) tr("Add a note") else tr("Edit note"), Icons.edit) { nav.noting = key },
        Doing(removes(b), Icons.bin, danger = true) { store.removeBookmark(key); store.forgetBookmarkPicture(key) },
    ), main = true, over = b.title.name, note = b.note.ifEmpty { b.words }?.ifBlank { null }) {
        if (b.novel) posterArt(b.title)() else BookmarkPicture(key, b, Modifier.size(w, h).graphicsLayer { clip = true; shape = RoundedCornerShape(if (b.video) 12.dp else 8.dp) }, timed = false)
    }
}

/** A bookmark's note, written or changed; it can be taken away from here too. */
@Composable
fun BoxScope.NotePanel(key: String, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val b = store.bookmarked[key]
    fun close() { if (nav.noting == key) { nav.noting = null; nav.closedSheet++ } }
    val note = remember { TextFieldState().apply { b?.note?.takeIf { it.isNotEmpty() }?.let { setTextAndPlaceCursorAtEnd(it) } } }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.take() }
    fun done() { store.noteBookmark(key, note.text.toString()); close() }
    Panel(::close, slide, nav.noting == key) {
        Txt(tr("Note"), type.title, Modifier.padding(horizontal = 24.dp))
        if (b != null) Txt(b.title.name + "  ·  " + bookmarkWhere(b), type.small, Modifier.padding(horizontal = 24.dp), 2)
        Field(note, tr("Your note"), Modifier.padding(horizontal = 24.dp).fillMaxWidth().focusRequester(field), ImeAction.Done, ground = Ink.line) { done() }
        Button(tr("Save"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { done() }
        Button(removes(b), null, Look.Danger, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { store.removeBookmark(key); store.forgetBookmarkPicture(key); close() }
    }
}

/**
 * One bookmark: where it is, its paragraph's first words, and its note (else the day it was kept). Pressed, it opens there; held, its sheet.
 * A manga page's or a video's has its picture on top (Lims, Discord): the page as it was on screen, or the frame, with its time over it.
 */
@Composable
fun BookmarkCard(key: String, b: Bookmark, w: Dp, nav: Nav, modifier: Modifier = Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    if (!b.novel) return Column(modifier.width(PICTURED_CARD).pressable(14.dp, onLong = { bookmarkSheet(store, nav, key, b) }) { nav.push(openBookmark(b)) }
        .background(Ink.raised, RoundedCornerShape(14.dp))) {
        BookmarkPicture(key, b, Modifier.fillMaxWidth().height(if (b.manga) 150.dp else PICTURED_CARD * 9 / 16))
        Column(Modifier.padding(horizontal = 11.dp, vertical = 9.dp), Arrangement.spacedBy(3.dp)) {
            // A manga's chapter by its number, where it has one: its source's name for it ("EPISODE 86 (ch. 86)") was cut off on a card.
            Txt(if (b.manga && b.number != null) tr("Chapter {1}", b.number) + "  ·  " + tr("Page {1}", b.page + 1) else bookmarkWhere(b), type.label, maxLines = 2)
            if (b.note.isNotEmpty()) Txt(b.note, type.small.copy(color = Ink.ivory, fontStyle = FontStyle.Italic), maxLines = 2)
            else Txt(dayText(localDay(b.at)), type.small, maxLines = 1)
        }
    }
    Column(modifier.width(w).pressable(14.dp, onLong = { bookmarkSheet(store, nav, key, b) }) { nav.push(openBookmark(b)) }
        .background(Ink.raised, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.bookmark, 16.dp, Ink.pandan)
            Txt(bookmarkWhere(b), type.label, Modifier.weight(1f), 1)
        }
        b.words?.takeIf { it.isNotBlank() }?.let { if (b.mark != null) Txt(highlighted(it, b.mark.pen), type.small.copy(color = Ink.ivory), maxLines = 3) else Txt(it, type.small, maxLines = 2) }
        if (b.note.isNotEmpty()) Txt(b.note, type.small.copy(color = Ink.ivory, fontStyle = FontStyle.Italic), maxLines = 2)
        else Txt(dayText(localDay(b.at)), type.small, maxLines = 1)
    }
}
/** A card with a picture: two along a phone's width. */
private val PICTURED_CARD = 180.dp

/**
 * A bookmark's picture, as this device keeps it; a manga page's fetched again where it was kept on another device (pictures don't sync),
 * the title's poster meanwhile and where there is none (a video's kept elsewhere, any in a private space). A video's time over it.
 */
@Composable
private fun BookmarkPicture(key: String, b: Bookmark, modifier: Modifier, /** A video's time over it. */ timed: Boolean = true) {
    val store = LocalStore.current; val type = LocalType.current; val context = LocalPlatformContext.current
    val path = remember(key, store.space == null) { if (store.space == null) BookmarkPictures.path(store.platform, key) else null }
    val made = BookmarkPictures.made[key] ?: 0
    val there by produceState(false, path, made) { value = path != null && withContext(Dispatchers.Default) { store.platform.fileThere(path) } }
    LaunchedEffect(key, there) { if (!there && b.manga) { delay(400); BookmarkPictures.fetch(store, key, b) } }
    BoxWithConstraints(modifier.background(Ink.line), Alignment.BottomEnd) {
        if (there && path != null) AsyncImage(remember(path, made) { ImageRequest.Builder(context).data("file://$path").memoryCacheKey("$path#$made").build() }, null,
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
        else Poster(b.title, maxWidth, maxHeight, radius = 0.dp)
        if (b.video && timed) Txt(clock(b.ms), type.small.copy(color = Color.White), Modifier.padding(6.dp).background(Color.Black.copy(alpha = .62f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp), 1)
    }
}

/** Bookmarks can be put in it: not in Live TV, nor in a video kept to this device, as they sync. */
val Title.canBeMarked get() = source != LIVE && type != "Live" && !onDevice

/** A player that can keep the frame it shows, as a JPEG at [path]: false where it can't (none yet, or a protected one). */
interface TakesFrames { suspend fun frame(path: String): Boolean }

/** Rows [top] to [bottom] (exclusive) of the picture at [path] as a JPEG, [most] across at most; null where it can't be read. */
internal expect suspend fun pictureSlice(path: String, top: Int, bottom: Int, most: Int): ByteArray?

/**
 * Bookmarks' pictures (Lims, Discord): kept on the device that made them, as small JPEGs in the app's files, and in its backups;
 * not synced (pictures of 3000 bookmarks would weigh on sync). Another device fetches a manga page's again from its source.
 */
object BookmarkPictures {
    private const val DIR = "bookmark-pictures"
    /** Its name in a backup's files: "bookmark-" and its own. */
    private const val IN_BACKUP = "bookmark-"
    private const val PAGE_PX = 360
    private const val FRAME_PX = 480
    /** Made in this run, by key: the card reads it again. */
    val made = mutableStateMapOf<String, Int>()
    private val tried = mutableSetOf<String>()
    private val one = Mutex()
    fun name(key: String) = md5(key).take(20) + ".jpg"
    fun path(p: Platform, key: String) = p.dataPath("$DIR/" + name(key))
    private suspend fun keep(p: Platform, key: String, bytes: ByteArray): Boolean {
        val at = path(p, key) ?: return false
        p.writeBytes(at, bytes); made[key] = (made[key] ?: 0) + 1; return true
    }
    /** Of a manga's page at [file]: a square of it from where it was on screen ([within], how far down it), a whole page shorter than that. */
    suspend fun ofPage(p: Platform, key: String, file: String, within: Float): Boolean {
        val (w, h) = pageDims(file) ?: return false
        if (w <= 0 || h <= 0) return false
        val top = (within.coerceIn(0f, 1f) * h).toInt().coerceAtMost((h - w).coerceAtLeast(0))
        return keep(p, key, pictureSlice(file, top, top + w, PAGE_PX) ?: return false)
    }
    /** Of what [player] shows now. */
    suspend fun ofFrame(p: Platform, key: String, player: Player): Boolean {
        val f = player as? TakesFrames ?: return false
        val at = path(p, key) ?: return false
        val raw = "$at.frame.jpg"
        try {
            if (!f.frame(raw)) return false
            val (_, h) = pageDims(raw) ?: return false
            return keep(p, key, pictureSlice(raw, 0, h, FRAME_PX) ?: return false)
        } finally { runCatching { p.delete(raw) } }
    }
    /** Kept on another device: a manga page's fetched again, one at a time, once a run; a video's can't be. */
    suspend fun fetch(store: Store, key: String, b: Bookmark) {
        if (!b.manga || store.space != null || !tried.add(key)) return
        one.withLock {
            try {
                val page = store.mangaPages(b.title, b.episode()).getOrNull(b.page) ?: return
                ofPage(store.platform, key, store.mangaImage(b.title, page), b.within)
            } catch (e: CancellationException) { tried.remove(key); throw e } catch (_: Throwable) {}
        }
    }
    suspend fun forget(p: Platform, key: String) { path(p, key)?.let { runCatching { p.delete(it) } }; made.remove(key) }
    /** Those of bookmarks gone (here or on another device) let go. */
    suspend fun sweep(p: Platform, keys: Collection<String>) {
        val dir = p.dataPath(DIR) ?: return
        val names = keys.map(::name).toHashSet()
        p.filesIn(dir).filter { it.substringAfterLast('/').substringAfterLast('\\') !in names }.forEach { runCatching { p.delete(it) } }
    }
    /** Into a backup's files: each one there of [keys], as text. */
    suspend fun forBackup(p: Platform, keys: Collection<String>): Map<String, String> = keys.mapNotNull { k ->
        path(p, k)?.let { p.readBytes(it) }?.takeIf { it.isNotEmpty() }?.let { IN_BACKUP + name(k) to Base64.encode(it) }
    }.toMap()
    /** From a backup's files: those not here. */
    suspend fun restore(p: Platform, files: Map<String, String>) {
        val dir = p.dataPath(DIR) ?: return
        for ((f, text) in files) {
            val n = f.removePrefix(IN_BACKUP)
            if (!f.startsWith(IN_BACKUP) || !n.endsWith(".jpg") || '/' in n || '\\' in n) continue
            val at = "$dir/$n"
            if (!p.fileThere(at)) runCatching { p.writeBytes(at, Base64.decode(text)) }
        }
    }
}

/** On a title's page, above its episodes or chapters: its bookmarks, newest first, where it has any. */
@Composable
fun BookmarksRow(marks: List<Pair<String, Bookmark>>, nav: Nav, edge: Dp) {
    val type = LocalType.current
    Column(Modifier.padding(bottom = 18.dp)) {
        Row(Modifier.padding(start = edge, end = edge, bottom = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Txt(tr("Bookmarks"), type.row)
            Txt(marks.size.toString(), type.small)
        }
        Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(marks, key = { it.first }) { (k, b) -> BookmarkCard(k, b, 220.dp, nav) }
        } }
    }
}

/** The Library's Bookmarks ([Nav.shelf]). */
const val BOOKMARKS_SHELF = "bookmarks"

/** The Library's Bookmarks: every title with any, the one kept last first; each its name (to its page), then its bookmarks along a row. */
@Composable
fun BookmarksShelf(nav: Nav, all: List<Pair<String, Bookmark>>, edge: Dp) {
    val store = LocalStore.current; val type = LocalType.current
    if (all.isEmpty()) return PhoneScroll(nav) {
        EmptyPage(Icons.bookmarks, tr("No bookmarks yet"), tr("Keep a page, a paragraph or a moment with the bookmark key while you read or watch."), emptyList()) {
            // A TV has no arrow back on the page: something for its remote to be on.
            if (store.platform.isTv) Button(tr("Back"), Icons.back, modifier = Modifier.focusRequester(nav.entry)) { nav.backToShelves() }
        }
    }
    val titles = remember(all) { all.groupBy { it.second.title.key }.values.toList() }
    // The pictures of bookmarks gone, here or on another device, let go.
    LaunchedEffect(Unit) { runCatching { BookmarkPictures.sweep(store.platform, store.saved.bookmarks.keys) } }
    Txt(counted(all.size, "bookmark") + "  ·  " + counted(titles.size, "title"), type.small, Modifier.padding(start = edge, end = edge, bottom = 6.dp), 1)
    Margins(14.dp, 70.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().scrollBar(barred), barred, contentPadding = PaddingValues(top = 8.dp, bottom = 110.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        items(titles, key = { it[0].second.title.key }) { marks ->
            val t = marks[0].second.title
            Column {
                Row(Modifier.padding(start = edge, end = edge, bottom = 10.dp).then(if (marks === titles[0]) Modifier.focusRequester(nav.entry) else Modifier).pressable(12.dp) { nav.push(Screen.DetailsOf(t)) }.padding(4.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Poster(t, 40.dp, 58.dp, radius = 7.dp)
                    Column(Modifier.weight(1f, fill = false)) {
                        Txt(t.name, type.label, maxLines = 2)
                        Txt(counted(marks.size, "bookmark"), type.small, maxLines = 1)
                    }
                    Icon(Icons.forward, 14.dp, Ink.ivory.copy(alpha = .6f))
                }
                Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(marks, key = { it.first }) { (k, b) -> BookmarkCard(k, b, 220.dp, nav) }
                } }
            }
        }
    } }
}

/** A bookmark's line on a bar of pages or of time. */
internal val BOOKMARK_TICK get() = Hue.orange
/** How near a moment of a video one already kept counts as there: pressed again, that one goes. */
internal const val BOOKMARK_NEAR_MS = 5000L
/** The longest note a bookmark keeps. */
internal const val BOOKMARK_NOTE_MOST = 500
