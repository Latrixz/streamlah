package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The keys beside the Library's name (Lims, Discord; design board library-header-keys, A): Updates' bell with how many new chapters aren't
 * read, Bookmarks and Downloads, each opening a page of its own over the Library. The shelves under them are of titles only.
 */

/** What the Library's place shows: its shelves, or one of the pages opened from its keys. */
internal enum class LibraryPart(val at: String) { Mine("library-mine"), Downloads("library-downloads"), Updates("library-updates"), Bookmarks("library-bookmarks") }

internal fun libraryPart(nav: Nav) = when {
    nav.downloadsPart -> LibraryPart.Downloads
    nav.shelfOver == UPDATES_SHELF -> LibraryPart.Updates
    nav.shelfOver == BOOKMARKS_SHELF -> LibraryPart.Bookmarks
    else -> LibraryPart.Mine
}

/** Back to the Library's shelves from a page opened by its keys. */
internal fun Nav.backToShelves() { if (downloadsPart) downloadsPart = false else shelfOver = null }

/** A category's Library opens on that category's titles; another category chosen, a page of the last one's is left. */
@Composable
internal fun LibraryOpens(nav: Nav) {
    val store = LocalStore.current; val media = libraryOwn(store)
    if (media != null) remember(media) { if (nav.libraryFor != media) {
        // The very first time, a page asked for before the Library was ever seen (Updates, after an import) stays.
        val over = nav.shelfOver.takeIf { nav.libraryFor == null }
        nav.libraryFor = media; nav.shelf = "media:" + media.name; nav.shelfOver = over
    } }
}

/** Whether new chapters can come here: where there is manga or novels to read ([own]: a category's Library), never where all is watched or heard. */
@Composable
internal fun bellHere(store: Store): Boolean {
    val own = libraryOwn(store); val reads = setOf(Media.Manga, Media.Novels)
    return !Lite.on && if (own != null) own in reads else {
        val shown = store.prefs.mediaShown().any { it in reads }
        shown || remember(store.saved.library, store.saved.collections) { libraryAll(store).any { it.forReading } }
    }
}

/** One of the keys: its sign, its name under a mouse, and a [count] at its corner, in the accent and glowing where it is news ([bright]). */
@Composable
internal fun LibraryKey(icon: ImageVector, name: String, modifier: Modifier = Modifier, count: Int = 0, bright: Boolean = false, small: Boolean = false, ring: Modifier = Modifier, go: () -> Unit) {
    val desk = LocalStore.current.platform.hasWindow; val type = LocalType.current
    var over by remember { mutableStateOf(false) }
    Box(modifier.then(if (!desk) Modifier else Modifier.pointerInput(Unit) {
        awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); when (e.type) { PointerEventType.Enter -> over = true; PointerEventType.Exit, PointerEventType.Press -> over = false } } }
    }).pressable(22.dp) { over = false; go() }.semantics { contentDescription = name }.size(44.dp), Alignment.Center) {
        Box(Modifier.size(34.dp).then(ring), Alignment.Center) { Icon(icon, if (small) 17.dp else 22.dp, Ink.ivory) }
        if (count > 0) {
            val glow = Ink.pandan
            val quiet = Ink.ivory.copy(alpha = .24f).compositeOver(Ink.base.copy(alpha = 1f))
            Box(Modifier.align(Alignment.TopEnd).padding(top = 1.dp).then(if (!bright) Modifier else Modifier.drawBehind {
                val r = size.maxDimension * .95f
                drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = .5f), Color.Transparent), Offset(size.width / 2, size.height / 2), r), r)
            }).heightIn(min = 16.dp).widthIn(min = 16.dp).background(if (bright) glow else quiet, RoundedCornerShape(8.dp)).padding(horizontal = 4.dp), Alignment.Center) {
                Txt(if (count > 99) "99+" else count.toString(), type.small.copy(color = if (bright) Ink.on else Ink.ivory, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Black), maxLines = 1)
            }
        }
        if (over) HoverTip(name)
    }
}

/** Updates' bell (where there is something to read) and Bookmarks, always there: empty, their pages say what comes there. */
@Composable
internal fun UpdatesAndBookmarks(nav: Nav, /** Bookmarks too: not where there is no room, its line is under ··· then. */ marks: Boolean = true) {
    val store = LocalStore.current
    if (bellHere(store)) LibraryKey(Icons.bell, tr("Updates"), Modifier.focusRequester(nav.bellAt), if (store.prefs.orders.updatesCount) newUnread(store, libraryOwn(store)) else 0, bright = true) { nav.shelf = UPDATES_SHELF }
    if (marks) LibraryKey(Icons.bookmarks, tr("Bookmarks"), Modifier.focusRequester(nav.marksAt)) { nav.shelf = BOOKMARKS_SHELF }
}

/** Updates or Bookmarks, a page of its own over the Library: its name with the way back, then what it holds, of the category whose Library this is. */
@Composable
internal fun LibraryOver(nav: Nav, part: LibraryPart) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val tv = store.platform.isTv
    val own = libraryOwn(store); val name = if (part == LibraryPart.Updates) tr("Updates") else tr("Bookmarks")
    val marks = if (part == LibraryPart.Bookmarks) store.bookmarks().filter { own == null || store.prefs.mediaOfTitleAlways(it.second.title, store.source(it.second.title.source)) == own } else emptyList()
    WheelSides(nav, Tab.Library, null, null, on = libraryPart(nav) == part)
    // Nothing on the page to press: the way back is where a keyboard comes in (a TV has no arrow, so a button there).
    val back = if (part == LibraryPart.Bookmarks && marks.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier
    Column(if (wide) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearOfTop().padding(top = 18.dp)) {
        if (wide) Row(Modifier.fillMaxWidth().padding(start = if (!tv) WIDE_EDGE - 8.dp else WIDE_EDGE, end = WIDE_EDGE, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BackKey(nav, back) { nav.backToShelves() }
            Txt(name, type.title.copy(fontSize = 26.sp, lineHeight = 30.sp), Modifier.heightIn(min = 40.dp).wrapContentHeight(), maxLines = 1)
        } else Row(Modifier.padding(start = 10.dp, end = 20.dp, bottom = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Box(back.pressable(22.dp) { nav.backToShelves() }.semantics { contentDescription = tr("Back") }.size(44.dp), Alignment.Center) { Icon(Icons.back, 21.dp) }
            Txt(name, type.title.copy(fontSize = 28.sp, lineHeight = 32.sp), Modifier.weight(1f), 1)
        }
        val edge = if (wide) WIDE_EDGE else 20.dp
        if (part == LibraryPart.Updates) UpdatesShelf(nav, edge, own) else BookmarksShelf(nav, marks, edge)
    }
}
