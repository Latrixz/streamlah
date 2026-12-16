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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Bookmarks: a manga's page, a novel's paragraph or a moment of a video, kept with one press in the reader or the player
 * (a lit key there says one is kept where it is; pressed again, it goes). A title's are on its page, above its episodes or chapters;
 * all of them in the Library's Bookmarks. Each opens straight at its place; a note of the person's own can go with it.
 */

/** Where [b] is, in a few words: "Chapter 42  ·  Page 7", "S1 E5  ·  18:42", a film's moment alone. */
fun bookmarkWhere(b: Bookmark): String = when {
    b.video -> listOfNotNull(place(b.season, b.number), clock(b.ms)).joinToString("  ·  ")
    b.manga -> listOfNotNull(chapterName(b), tr("Page {1}", b.page + 1)).joinToString("  ·  ")
    // A paragraph says itself by its first words, where there are any.
    else -> listOfNotNull(chapterName(b), if (b.words.isNullOrBlank()) tr("{1}% read", (b.within * 100).toInt()) else null).joinToString("  ·  ")
}
private fun chapterName(b: Bookmark) = b.name?.takeIf { it.isNotBlank() } ?: b.number?.let { tr("Chapter {1}", it) }

/** Where [b] opens: its chapter at its page or paragraph, or its episode at its moment; the title's other chapters or episodes come with it. */
fun openBookmark(b: Bookmark): Screen = when {
    b.manga -> Screen.Read(b.title, listOf(b.episode()), 0, b.page + 1, partial = true, startWithin = b.within)
    b.novel -> Screen.Novel(b.title, listOf(b.episode()), 0, b.within, partial = true)
    else -> Screen.Play(b.title, listOf(b.episode()), 0, b.ms, null, partial = true)
}

/** Kept, or taken away where one already is at that place; what was done said over the page, a press on it adding a note. */
fun markHere(store: Store, nav: Nav, b: Bookmark) {
    when (store.toggleBookmark(b)) {
        true -> { val key = store.bookmarkKeyOf(b); store.tell(tr("Bookmarked. Press here to add a note"), Icons.bookmark) { nav.noting = key } }
        false -> store.notice = tr("Bookmark removed")
        null -> store.notice = tr("Bookmarks aren't kept in a private space")
    }
}

/** Held (or its menu key): open it, its note, or take it away. */
fun bookmarkSheet(store: Store, nav: Nav, key: String, b: Bookmark) {
    nav.sheet = Sheet(bookmarkWhere(b), b.note.ifEmpty { null }, listOf(
        tr("Open") to { nav.push(openBookmark(b)) },
        (if (b.note.isEmpty()) tr("Add a note") else tr("Edit note")) to { nav.noting = key },
        tr("Remove bookmark") to { store.removeBookmark(key) },
    ))
}

/** A bookmark's note, written or changed; it can be taken away from here too. */
@Composable
fun BoxScope.NotePanel(key: String, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val b = store.saved.bookmarks[key]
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
        Button(tr("Remove bookmark"), null, Look.Plain, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { store.removeBookmark(key); close() }
    }
}

/** One bookmark: where it is, its paragraph's first words, and its note (else the day it was kept). Pressed, it opens there; held, its sheet. */
@Composable
fun BookmarkCard(key: String, b: Bookmark, w: Dp, nav: Nav, modifier: Modifier = Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    Column(modifier.width(w).pressable(14.dp, onLong = { bookmarkSheet(store, nav, key, b) }) { nav.push(openBookmark(b)) }
        .background(Ink.raised, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.bookmark, 16.dp, Ink.pandan)
            Txt(bookmarkWhere(b), type.label, Modifier.weight(1f), 1)
        }
        b.words?.takeIf { it.isNotBlank() }?.let { Txt(it, type.small, maxLines = 2) }
        if (b.note.isNotEmpty()) Txt(b.note, type.small.copy(color = Ink.ivory, fontStyle = FontStyle.Italic), maxLines = 2)
        else Txt(dayText(localDay(b.at)), type.small, maxLines = 1)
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
    if (all.isEmpty()) return Row(Modifier.padding(start = edge, end = edge, top = 8.dp).widthIn(max = 900.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        HueTile(Icons.bookmark, Hue.orange, 36.dp)
        Column(Modifier.weight(1f)) {
            Txt(tr("No bookmarks yet"), type.label, maxLines = 3)
            Txt(tr("Keep a page, a paragraph or a moment with the bookmark key while you read or watch."), type.small, Modifier.padding(top = 3.dp), 4)
        }
    }
    val titles = remember(all) { all.groupBy { it.second.title.key }.values.toList() }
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
