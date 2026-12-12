package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun LibraryScreen(nav: Nav, under: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val mine = store.saved.collections
    val shown = nav.shelf?.let { id -> mine.firstOrNull { it.id == id } }
    // Everything saved anywhere, and My list by category ([Media]): it opens on the one in use, All beside it.
    val all = remember(store.saved.library, mine) { libraryAll(store) }
    val sorted = remember(store.saved.library, store.prefs.placed) {
        val by = store.saved.library.filter(store::opensHere).groupBy { store.prefs.mediaOfTitleAlways(it, store.source(it.source)) }
        Media.entries.mapNotNull { m -> by[m]?.let { m to it } }
    }
    val media = store.prefs.mediaNow
    // Without categories it opens on All, the kinds beside it.
    if (store.prefs.categories) remember(media) { if (nav.libraryFor != media) { nav.libraryFor = media; if (nav.shelf == null || nav.shelf!!.startsWith("media:")) nav.shelf = if (sorted.any { it.first == media }) "media:" + media.name else null } }
    val kind = nav.shelf?.takeIf { it.startsWith("media:") }?.let { Media.of(it.removePrefix("media:")) }
    val list = shown?.items?.filter(store::opensHere) ?: kind?.let { k -> sorted.firstOrNull { it.first == k }?.second } ?: all
    // A tracker's lists: "tracker:<id>", then which kind and which shelf.
    val lists = store.trackers.lists
    val on = nav.shelf?.takeIf { it.startsWith("tracker:") }?.split(':')?.let { p -> Tracker.entries.firstOrNull { it.id == p.getOrNull(1) }?.takeIf { it in store.trackers.logins }?.let { t -> Triple(t, p.getOrNull(2), p.getOrNull(3)) } }
    val onAll = shown == null && on == null && (kind == null || sorted.none { it.first == kind })
    val trackers = store.trackers.logins.keys.sortedBy { it.ordinal }
    Column(if (under) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearOfTop().padding(top = 28.dp)) {
        // One row a remote goes along: All, the categories, the trackers, the collections, a new one; a thin line between each kind of chip.
        Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(start = edge, end = edge, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            item(key = " all") { Chip(tr("All"), onAll, if (onAll && list.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier, count = all.size) { nav.shelf = null } }
            if (sorted.isNotEmpty()) item(key = " line media") { Parting() }
            items(sorted, key = { "media:" + it.first.name }) { (k, titles) -> TileChip(k.label, on == null && kind == k, titles.size, tile = { HueTile(k.icon, k.color, 24.dp) }) { nav.shelf = "media:" + k.name } }
            if (trackers.isNotEmpty()) item(key = " line trackers") { Parting() }
            items(trackers, key = { "tracker:" + it.id }) { t -> TileChip(t.label, on?.first == t, null, tile = { Initial(t) }) { if (on?.first == t) lists.pull(true) else { nav.shelf = "tracker:" + t.id; lists.pull() } } }
            item(key = " line mine") { Parting() }
            items(mine, key = { it.id }) { c ->
                Chip(c.label, shown?.id == c.id, if (shown?.id == c.id && list.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier, count = c.items.count(store::opensHere), onLong = { collectionSheet(store, nav, c) }) { nav.shelf = c.id }
            }
            item(key = " new") { NewChip { nav.naming = Naming() } }
        } }
        if (on != null) return@Column TrackerShelves(nav, on.first, on.second, on.third, edge)
        // A collection chosen: its name, how many, and what holding its chip does, for a mouse and for those who never hold.
        if (shown != null) CollectionStrip(store, nav, shown, list.size, Modifier.padding(start = edge, end = edge, bottom = 4.dp))
        if (list.isEmpty()) Empty(if (shown != null) tr("Titles you save to {1} show up here.", shown.label) else tr("Titles you save show up here."), Modifier.padding(start = edge, end = edge, top = 8.dp))
        // As many across as fit (three at least on a phone), each widened to fill the row: no gap beside them.
        else BoxWithConstraints(Modifier.fillMaxWidth()) { val (cols, w) = filling(maxWidth - edge * 2, cardWidth(), 14.dp, if (wide) 1 else 3)
        Margins(14.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); LazyVerticalGrid(GridCells.Fixed(cols), Modifier.scrollBar(barred), barred, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            items(list, key = { it.key }) { t -> PosterCard(t, w, if (t === list[0]) Modifier.focusRequester(nav.entry) else Modifier) { nav.push(Screen.DetailsOf(t)) } }
        } } }
    }
}

/** Everything saved that opens here: My list and every collection, a title once. What All and the switch's My list count. */
internal fun libraryAll(store: Store) = (store.saved.library + store.saved.collections.flatMap { it.items }).distinctBy { it.key }.filter(store::opensHere)

/** A collection's own: rename it, or delete it (asked first). Its chip held, or its strip's buttons. */
private fun collectionSheet(store: Store, nav: Nav, c: OwnList) {
    nav.sheet = Sheet(c.label, counted(c.items.size, "title"), listOf(tr("Rename") to { nav.naming = Naming(c.id) }, tr("Delete") to { deleteCollection(store, nav, c) }))
}

private fun deleteCollection(store: Store, nav: Nav, c: OwnList) {
    nav.sheet = Sheet(tr("Delete {1}?", c.label), tr("Only the collection goes. The titles stay in your other lists."), listOf(tr("Keep it") to {}, tr("Delete it") to { if (nav.shelf == c.id) nav.shelf = null; store.deleteCollection(c.id) }))
}

/** A chip with its mark on a tile of its colour before its name, and how many it holds. */
@Composable
private fun TileChip(text: String, on: Boolean, count: Int?, modifier: Modifier = Modifier, tile: @Composable () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current
    Row(modifier.pressable(18.dp, onClick = onClick).background(if (on) Ink.ivory else Ink.raised, RoundedCornerShape(18.dp)).height(36.dp).padding(start = 6.dp, end = 15.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        tile()
        Txt(text, type.small.copy(color = if (on) Ink.base else Ink.ivory))
        if (count != null) Txt(count.toString(), type.small.copy(color = (if (on) Ink.base else Ink.ivory).copy(alpha = .55f), fontSize = 11.sp))
    }
}

/** A tracker's mark: its first letter on a tile of its colour. Its name is its own, in every language. */
@Composable
private fun Initial(t: Tracker) {
    val hue = when (t) { Tracker.Trakt -> Hue.red; Tracker.Simkl -> Hue.slate; Tracker.AniList -> Hue.telegram; Tracker.Mal -> Hue.blue; Tracker.Tmdb -> Hue.teal }
    Box(Modifier.size(24.dp).background(hue.copy(alpha = if (Ink.light) .14f else .2f), RoundedCornerShape(8.dp)), Alignment.Center) {
        Txt(t.label.take(1), LocalType.current.small.copy(color = hue, fontWeight = FontWeight.Black, fontSize = 12.sp, textAlign = TextAlign.Center))
    }
}

/** The thin line between the kinds of chips. */
@Composable
private fun Parting() = Box(Modifier.size(1.dp, 22.dp).background(Ink.line))

/** + New collection: drawn with a dashed line, as something to add. */
@Composable
private fun NewChip(onClick: () -> Unit) {
    val type = LocalType.current
    val dash = Ink.ivory.copy(alpha = .3f)
    Row(Modifier.pressable(18.dp, onClick = onClick).drawBehind {
        val w = 1.dp.toPx()
        drawRoundRect(dash, topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2), size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w), cornerRadius = CornerRadius(size.height / 2),
            style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
    }.height(36.dp).padding(start = 12.dp, end = 15.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Icon(Icons.plus, 14.dp, Ink.mute)
        Txt(tr("New collection"), type.small.copy(color = Ink.mute))
    }
}

/** The collection chosen: its mark, name and how many, then Rename and Delete. */
@Composable
private fun CollectionStrip(store: Store, nav: Nav, c: OwnList, n: Int, modifier: Modifier) {
    val type = LocalType.current; val wide = LocalWide.current
    Row(modifier.widthIn(max = 900.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        HueTile(Icons.library, Ink.pandan, 36.dp)
        Column(Modifier.weight(1f)) {
            Txt(c.label, type.label, maxLines = 1)
            Txt(counted(n, "title"), type.small, maxLines = 1)
        }
        // On a phone their marks alone, named for those who can't see them; beside a page of room, their words too.
        if (wide) {
            Button(tr("Rename"), Icons.edit) { nav.naming = Naming(c.id) }
            Button(tr("Delete"), null, Look.Danger) { deleteCollection(store, nav, c) }
        } else {
            PlayerKey(Icons.edit, tr("Rename"), 40, Ink.ivory) { nav.naming = Naming(c.id) }
            PlayerKey(Icons.bin, tr("Delete"), 40, Ink.chili) { deleteCollection(store, nav, c) }
        }
    }
}

/** Nothing here yet: what shows up, and how to put something in. */
@Composable
private fun Empty(text: String, modifier: Modifier) {
    val type = LocalType.current
    Row(modifier.widthIn(max = 900.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        HueTile(Icons.library, Ink.pandan, 36.dp)
        Column(Modifier.weight(1f)) {
            Txt(text, type.label, maxLines = 3)
            Txt(tr("Hold a poster anywhere and choose Save to."), type.small, Modifier.padding(top = 3.dp), 3)
        }
    }
}

/** What [t] holds for this profile, by shelf, anime and manga apart; a title opens its page, or a search where Explore doesn't know it. */
@Composable
private fun TrackerShelves(nav: Nav, t: Tracker, kindWord: String?, shelfWord: String?, edge: Dp) {
    val store = LocalStore.current; val type = LocalType.current
    val lists = store.trackers.lists
    val all = lists.all[t].orEmpty()
    val kinds = remember(all) { listOfNotNull("Anime".takeIf { all.any { !it.manga } }, "Manga".takeIf { all.any { it.manga } }) }
    val kind = kindWord?.takeIf { it in kinds } ?: kinds.firstOrNull()
    val ofKind = remember(all, kind) { all.filter { it.manga == (kind == "Manga") } }
    val shelves = remember(ofKind) { OnList.entries.filter { s -> ofKind.any { it.shelf == s } } }
    val shelf = shelves.firstOrNull { it.name == shelfWord } ?: shelves.firstOrNull()
    val shown = remember(ofKind, shelf) { ofKind.filter { it.shelf == shelf }.sortedByDescending { it.at } }
    fun go(k: String?, s: OnList?) { nav.shelf = "tracker:${t.id}:${k.orEmpty()}:${s?.name.orEmpty()}" }
    Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(start = edge, end = edge, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        // Trakt and Simkl hold films and series, which aren't anime here: one kind, no choice.
        if (t == Tracker.AniList || t == Tracker.Mal) if (kinds.size > 1) {
            items(kinds, key = { "k$it" }) { k -> Chip(tr(k), k == kind) { go(k, null) } }
            item(key = " line") { Parting() }
        }
        items(shelves, key = { "s" + it.name }) { s -> Chip(s.label(kind == "Manga"), s == shelf, count = ofKind.count { it.shelf == s }) { go(kind, s) } }
    } }
    val busy = t in lists.busy
    // Pulled down, or its chip pressed again: asked now.
    val (pulls, pullMark) = rememberPull(busy) { lists.pull(true) }
    if (shown.isEmpty()) Txt(if (busy) tr("One moment") else if (t in lists.failed) tr("{1} can't be reached", t.label) else tr("Nothing is on your {1} lists yet.", t.label), type.body, Modifier.padding(horizontal = edge), 3)
    else BoxWithConstraints(Modifier.fillMaxWidth()) { val (cols, w) = filling(maxWidth - edge * 2, cardWidth(), 14.dp, if (LocalWide.current) 1 else 3)
    Margins(14.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); LazyVerticalGrid(GridCells.Fixed(cols), Modifier.then(pulls).scrollBar(barred), barred, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        items(shown, key = { it.title.key }) { x ->
            PosterCard(x.title, w, if (x === shown[0]) Modifier.focusRequester(nav.entry) else Modifier, progress = if (x.total != null && x.seen != null && x.shelf != OnList.Completed) (x.seen.toFloat() / x.total).coerceIn(0f, 1f) else null,
                note = x.line, keep = x.title.explored) { nav.openListed(store, x.title) }
        }
    } }; pullMark() }
}
