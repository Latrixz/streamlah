package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** One of the Library's shelves beside All: a kind ("media:Manga"), Completed, Your books, a tracker ("tracker:anilist") or a collection (its id). */
internal class ShelfLine(val id: String, val name: String, val on: Boolean)

/** All, where the Library has every kind; a kind's own tab in its own Library. In [Orders.shelvesOff] where it is hidden ([mainOff]): each kind's by itself. */
internal const val ALL_SHELF = "all"
internal fun mainShelf(own: Media?) = if (own == null) ALL_SHELF else "own:" + own.name

/** What has no place to show while All is hidden: saved titles in no collection that shows. There only then, and only with something in it. */
internal const val LOOSE_SHELF = "loose"

/** All (a kind's own tab) is hidden, as the person chose: only while a collection shows ([here]: the Library's own). With the last one gone or hidden it is back by itself. */
internal fun mainOff(o: Orders, own: Media?, here: List<OwnList>) = mainShelf(own) in o.shelvesOff && here.any { !it.away }

/** Those of [all] in no collection that shows. */
internal fun looseOf(all: List<Title>, here: List<OwnList>): List<Title> { val kept = here.filter { !it.away }.flatMapTo(HashSet()) { c -> c.items.map { it.key } }; return all.filter { it.key !in kept } }

/** The collections of the Library that is open: all, or those of its kind. */
private fun collectionsHere(store: Store, own: Media?) = store.saved.collections.let { l -> if (own == null) l else l.filter { c -> c.isOf(own) { store.prefs.mediaOfTitleAlways(it, store.source(it.source)) } } }

/** All's own line, or a kind's in its Library (Silent Monarch, Discord: "if collections there add an option to hide"): null while no collection shows, as it can't be hidden then. */
internal fun mainLine(store: Store): ShelfLine? {
    val own = libraryOwn(store); val id = mainShelf(own)
    return if (collectionsHere(store, own).none { !it.away }) null else ShelfLine(id, own?.label ?: tr("All"), id !in store.prefs.orders.shelvesOff)
}

/** Where shelf [id] is among them, as the person put it ([Store.arrangeShelves]); one never moved, or new, after those that were. */
internal fun shelfPlace(o: Orders, mine: List<OwnList>, id: String): Int = (mine.firstOrNull { it.id == id }?.place ?: o.shelfPlaces[id] ?: 0).takeIf { it > 0 } ?: Int.MAX_VALUE

/**
 * [ids] (as the Library had them: kinds, Completed, Your books, trackers, collections) in the person's order. A kind's own Library ([own])
 * begins with that kind, as another's does with All: [LibraryShelvesPanel] doesn't list it there, so it had no place and went last once
 * anything else was moved (Lims, Discord). For the same reason kinds stay first in one Library for all, until one of them is moved.
 */
internal fun shelvesInOrder(o: Orders, mine: List<OwnList>, ids: List<String>, own: Media? = null): List<String> {
    val kindsMoved = o.shelfPlaces.any { it.key.startsWith("media:") && it.value > 0 }
    val at = ids.associateWith { if (it.startsWith("media:") && (!kindsMoved || it == "media:" + own?.name)) 0 else shelfPlace(o, mine, it) }
    return if (at.values.all { it == 0 || it == Int.MAX_VALUE }) ids else ids.sortedBy { at[it] }
}

/** Every shelf there is to show or hide, in order: those with something in them, hidden ones too. Kinds only where the Library has them side by side. */
internal fun shelfLines(store: Store): List<ShelfLine> {
    val o = store.prefs.orders; val mine = store.saved.collections; val own = libraryOwn(store)
    val names = LinkedHashMap<String, String>()
    if (own == null) { val there = libraryAll(store).mapTo(HashSet()) { store.prefs.mediaOfTitleAlways(it, store.source(it.source)) }; for (m in Media.entries) if (m in there) names["media:" + m.name] = m.label }
    if (store.completed { true }.isNotEmpty()) names[DONE_SHELF] = tr("Completed")
    if (store.ownBooks.can && store.ownBooks.of(store.profile.id).isNotEmpty()) names[BOOKS_SHELF] = tr("Your books")
    for (t in store.trackers.shown.keys.sortedBy { it.ordinal }) names["tracker:" + t.id] = t.label
    for (c in mine) names[c.id] = c.label
    val here = collectionsHere(store, own)
    if (mainOff(o, own, here)) {
        fun kind(t: Title) = store.prefs.mediaOfTitleAlways(t, store.source(t.source))
        val all = outOfHidden(libraryAll(store), mine).filter { if (own != null) kind(it) == own else "media:" + kind(it).name !in o.shelvesOff }
        if (looseOf(all, here).isNotEmpty()) names[LOOSE_SHELF] = tr("Not in a collection")
    }
    val away = mine.filter { it.away }.mapTo(HashSet()) { it.id }
    return shelvesInOrder(o, mine, names.keys.toList()).map { ShelfLine(it, names[it].orEmpty(), it !in o.shelvesOff && it !in away) }
}

/** How many of them show, of how many. */
internal fun shelvesShown(store: Store): String { val all = listOfNotNull(mainLine(store)) + shelfLines(store); return tr("{1} of {2}", all.count { it.on }, all.size) }

/** Shelf [id] hidden, from its own menu; said, with where it comes back. */
internal fun hideShelf(store: Store, nav: Nav, id: String) {
    if (nav.shelf == id) nav.shelf = null
    store.showShelf(id, false)
    store.notice = tr("Hidden. Bring it back under ··· in the Library, Shelves of the Library")
}

/**
 * Which shelves the Library shows, and in what order (Discord, Silent Monarch: "hide any stuff… like hide simkl/anilist entries", "hiding
 * category also needed", "adjusting the category pill here & there"): dragged by their handles, switched off by their name. A kind or a
 * collection that is off has its titles out of All too. All itself can be off once there is a collection ([mainLine]). Where each kind has a Home, one Library for every kind is chosen here as well.
 */
@Composable
fun BoxScope.LibraryShelvesPanel(nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val p = store.prefs
    fun close() { if (nav.libraryShelves != null) { nav.libraryShelves = null; nav.closedSheet++ } }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    val main = mainLine(store)
    val all = shelfLines(store); val by = all.associateBy { it.id }; val order = all.map { it.id }
    Panel(::close, slide, nav.libraryShelves != null) {
        MenuHead(null, tr("Shelves of the Library"), null, Modifier.padding(horizontal = 24.dp), signArt(Icons.library, Hue.blue))
        Txt(tr("Drag to put them in order. Titles on a hidden shelf leave All too. Nothing is deleted."), type.small, Modifier.padding(horizontal = 24.dp), 6)
        if (store.platform.isTv && all.isNotEmpty()) Txt(tr("Press OK on a handle, move it with Up and Down, and press OK again"), type.small, Modifier.padding(horizontal = 24.dp), 3)
        val above = listOfNotNull(
            if (p.categories) MenuRow(tr("Every kind in one Library"), Icons.library, toggle = p.orders.oneLibrary, focus = first) { store.setOneLibrary(!p.orders.oneLibrary); nav.shelf = null } else null,
            main?.let { m -> MenuRow(m.name, libraryOwn(store)?.icon ?: Icons.lines, tr("Off, titles in no collection get a shelf of their own"), toggle = m.on, focus = first.takeIf { !p.categories }) { store.showShelf(m.id, !m.on) } })
        if (above.isNotEmpty()) MenuCard(above, Modifier.padding(horizontal = 24.dp))
        val grid = rememberLazyGridState()
        if (all.isEmpty()) Txt(tr("Shelves show up here once something is saved."), type.body, Modifier.padding(horizontal = 24.dp), 3)
        else BoxWithConstraints(Modifier.weight(1f, fill = false).padding(horizontal = 16.dp)) {
            val a = rememberGridArranging(grid, 1, maxWidth, 0.dp, 0.dp, { order }) { got -> if (got != order) store.arrangeShelves(got) }
            // Let go, it is kept.
            LaunchedEffect(a.order, a.dragging) { if (a.moving != null && !a.dragging) { delay(400); if (a.order != order) store.arrangeShelves(a.order.toList()) } }
            LazyVerticalGrid(GridCells.Fixed(1), Modifier.fillMaxWidth(), grid, contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 10.dp)) {
                itemsIndexed(a.shown(order) { it }, key = { _, k -> k }) { i, k ->
                    val s = by[k] ?: return@itemsIndexed; val me = a.moving == k; val shape = RoundedCornerShape(16.dp)
                    Box(arranged(a, k, order)) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).background(if (me) Ink.raised else Ink.lineAt(.45f), shape).then(if (me) Modifier.border(1.5.dp, Ink.pandan, shape) else Modifier).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.then(if (i == 0 && above.isEmpty()) Modifier.focusRequester(first) else Modifier).pressable(14.dp) { if (me) a.done() else { a.done(); a.hold(k) } }.semantics { contentDescription = tr("Move {1}", s.name) }.pointerInput(k) {
                                detectDragGestures({ a.hold(k); a.dragStart(k) }, { a.dragEnd() }, { a.dragEnd() }) { ch, d -> ch.consume(); a.dragAt += d; a.follow(); if (!a.pushing && a.edge() != 0f) a.pushing = true }
                            }.size(46.dp), Alignment.Center) { Icon(MusicIcons.grip, 19.dp, if (me) Ink.pandan else Ink.mute) }
                            // It comes and goes with All: nothing to switch.
                            if (k == LOOSE_SHELF) Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 8.dp)) {
                                Txt(s.name, type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 2)
                                Txt(tr("Shown while {1} is hidden", main?.name ?: tr("All")), type.small, maxLines = 3)
                            } else Row(Modifier.weight(1f).pressable(14.dp) { if (s.on && nav.shelf == k) nav.shelf = null; store.showShelf(k, !s.on) }.semantics { stateDescription = if (s.on) tr("On") else tr("Off") }.heightIn(min = 50.dp).padding(horizontal = 8.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                Txt(s.name, type.label.copy(color = if (s.on) Ink.ivory else Ink.mute, fontWeight = FontWeight.SemiBold), Modifier.weight(1f), 2)
                                Toggle(s.on)
                            }
                        }
                        ArrangeArrows(a, k)
                    }
                }
            }
        }
        Button(tr("Done"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { close() }
    }
}
