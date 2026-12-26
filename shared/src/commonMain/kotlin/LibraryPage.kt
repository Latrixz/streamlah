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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(nav: Nav, under: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val media = store.prefs.mediaNow
    // A Home for each kind: each kind's Library is its own alone (GitHub issues 29 and 43, Wisso2278: Novels' showed the dramas, then a new
    // collection, the bookmarks and My list's count of every kind). There it holds only that kind's: its own chip (no All, no other kind's),
    // its collections, Updates, Completed and Bookmarks. Without categories it opens on All, the kinds beside it, as before.
    val own = libraryOwn(store)
    val ofOwn = { t: Title -> own == null || store.prefs.mediaOfTitleAlways(t, store.source(t.source)) == own }
    val mine = store.saved.collections
    // Its collections: those holding something of its kind, an empty one made in it (or before collections kept a kind) and the one chosen.
    val mineHere = if (own == null) mine else mine.filter { c -> c.id == nav.shelf || c.items.any(ofOwn) || c.items.isEmpty() && (c.media == null || c.media == own.name) }
    val shown = nav.shelf?.let { id -> mineHere.firstOrNull { it.id == id } }
    // Everything saved anywhere (My list and the collections, but those hidden from All), and by category ([Media]).
    val all = remember(store.saved.library, mine, own, store.prefs.placed) { outOfHidden(libraryAll(store), mine).filter(ofOwn) }
    val sorted = remember(all, store.prefs.placed) {
        val by = all.groupBy { store.prefs.mediaOfTitleAlways(it, store.source(it.source)) }
        Media.entries.mapNotNull { m -> by[m]?.let { m to it } }
    }
    if (store.prefs.categories) remember(media) { if (nav.libraryFor != media) { nav.libraryFor = media; nav.shelf = own?.let { "media:" + it.name } } }
    // Its kind's chip alone, empty where nothing of it is saved yet; the shelf on it where no other is chosen (a collection deleted).
    val kinds = if (own == null) sorted else listOf(own to all)
    val elsewhere = nav.shelf.let { it == DONE_SHELF || it == BOOKMARKS_SHELF || it == UPDATES_SHELF || it?.startsWith("tracker:") == true }
    val kind = if (own != null && shown == null && !elsewhere) own else nav.shelf?.takeIf { it.startsWith("media:") }?.let { Media.of(it.removePrefix("media:")) }
    val list = shown?.items?.filter { store.opensHere(it) && ofOwn(it) } ?: kind?.let { k -> kinds.firstOrNull { it.first == k }?.second } ?: all
    // A tracker's lists: "tracker:<id>", then which kind and which shelf.
    val lists = store.trackers.lists
    val on = nav.shelf?.takeIf { it.startsWith("tracker:") }?.split(':')?.let { p -> Tracker.entries.firstOrNull { it.id == p.getOrNull(1) }?.takeIf { it in store.trackers.shown }?.let { t -> Triple(t, p.getOrNull(2), p.getOrNull(3)) } }
    // Completed: what the profile finished, films and shows ([Saved.done]).
    val finished = store.completed().filter { ofOwn(it.title) }
    val atDone = nav.shelf == DONE_SHELF
    // Bookmarks: pages, paragraphs and moments the profile kept ([Saved.bookmarks]); its chip only where there are any, or it is open.
    val marks = store.bookmarks().filter { ofOwn(it.second.title) }
    val atMarks = nav.shelf == BOOKMARKS_SHELF
    // Updates: the new chapters the library's update found, where anything saved is read.
    val reads = remember(all) { all.any { it.forReading } }
    val atUpdates = nav.shelf == UPDATES_SHELF && reads
    val onAll = !atDone && !atMarks && !atUpdates && shown == null && on == null && (kind == null || kinds.none { it.first == kind })
    val trackers = store.trackers.shown.keys.sortedBy { it.ordinal }
    // My list's All, or a category of it: its posters, or as a planner, the switch at the chips' end. Manga and Novels have one on a phone only (a wide one's has no place yet for what there is to read).
    val planId = when { shown != null || on != null || atDone || atMarks || atUpdates || list.isEmpty() -> null; onAll -> MY_PLAN; kind != null && (!wide || kind != Media.Manga && kind != Media.Novels) -> "$MY_PLAN:${kind.name}"; else -> null }
    val planner = planId != null && !store.myPlan(planId).grid
    val reading = list.any { it.forReading }
    // Posters chosen to be done with at once (Select: Discord, anandver): their keys, null when not choosing. Left on another shelf; Back stops it.
    var picked by remember(nav.shelf) { mutableStateOf<Set<String>?>(null) }
    store.platform.BackHandler(picked != null) { picked = null }
    val pickable = !planner && list.isNotEmpty()
    // My list's own (a collection's are on its strip): its order where its posters show, and Export or import, under ··· beside the page's name.
    val mine0 = shown == null && on == null && !atDone && !atMarks && !atUpdates
    // A phone's: a new collection from any shelf, and all a collection's own tools ([CollectionStrip] on a wide screen); the order is beside the switch.
    val menu: (() -> Unit)? = if (!wide) { {
        val made = Doing(tr("New collection"), Icons.plus, 2) { nav.naming = Naming() }
        val choose = Doing(tr("Select"), Icons.selectAll) { picked = emptySet() }.takeIf { list.isNotEmpty() && (shown?.grid ?: !planner) }
        if (shown != null) {
            val c = shown
            val all0 = listOf(choose, Doing(tr("Fill it"), Icons.sparkle) { fillSheet(store, nav, c) }, Doing(tr("Goal"), Icons.clock) { nav.goalFor = c.id }, Doing(tr("Rename"), Icons.edit, 2) { nav.naming = Naming(c.id) },
                Doing(tr("Export or import"), Icons.elsewhere, 2) { exportSheet(store, nav, c.label, c.items.filter(store::opensHere), c.id) }, hideDoing(store, c), made, Doing(tr("Delete"), Icons.bin, danger = true) { deleteCollection(store, nav, c) })
            nav.sheet = menuOf(c.label, aboutCollection(c, list.size), all0, art = titlesArt(list))
        } else if (mine0) {
            val name = if (onAll) tr("My list") else kind?.label ?: tr("My list")
            nav.sheet = menuOf(name, counted(list.size, "title"), listOf(choose, made,
                Doing(tr("Export or import"), Icons.elsewhere, 2) { exportSheet(store, nav, name, list, null, kind?.takeIf { it == Media.Manga || it == Media.Novels }) }), art = titlesArt(list))
        } else nav.sheet = menuOf(tr("Library"), null, listOf(made), art = null)
    } } else if (!mine0) null else { {
        val name = if (onAll) tr("My list") else kind?.label ?: tr("My list")
        val sort = store.prefs.librarySort.takeIf { it in watchSorts } ?: LibrarySort.Saved
        val order = !planner && !reading && list.isNotEmpty()
        nav.sheet = menuOf(name, counted(list.size, "title"), listOf(
            Doing(tr("Order"), Icons.lines, value = sort.label) { nav.sheet = Sheet(tr("Order"), null, watchSorts.map { o -> o.label to { store.setPrefs { it.copy(librarySort = o) } } }, chosen = watchSorts.indexOf(sort)) }.takeIf { order },
            Doing(tr("Select"), Icons.selectAll) { picked = emptySet() }.takeIf { pickable },
            Doing(tr("Export or import"), Icons.elsewhere) { exportSheet(store, nav, name, list, null, kind?.takeIf { it == Media.Manga || it == Media.Novels }) }), art = titlesArt(list))
    } }
    if (under) { val now = rememberUpdatedState(menu); val has = menu != null; DisposableEffect(has) { nav.libraryMenu = if (has) { { now.value?.invoke() } } else null; onDispose { nav.libraryMenu = null } } }
    // Under the Wheel: Select and the same menu, beside the tabs (Done while choosing).
    if (under) WheelSides(nav, Tab.Library, if (picked != null) Side(Icons.check, tr("Done"), lit = true) { picked = null } else Side(Icons.selectAll, tr("Select")) { picked = emptySet() }.takeIf { pickable },
        menu?.let { m -> Side(Icons.dots, tr("More options")) { m() } }, on = !nav.downloadsPart)
    Column(if (under) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearOfTop().padding(top = 28.dp)) {
        // One row a remote goes along: All, the categories, the trackers, the collections, a new one; a thin line between each kind of chip.
        // Quiet words, only the chosen one lit and saying how many it holds — the categories keeping their coloured tiles, as people missed them; Planner | All titles at the row's end where there is room.
        val doneShown = finished.isNotEmpty() || atDone
        Row(Modifier.goesWithTop().padding(end = if (wide && planId != null) edge else 0.dp, bottom = if (wide) 14.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.weight(1f).mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(start = edge, end = edge), horizontalArrangement = Arrangement.spacedBy(if (wide) 4.dp else 20.dp), verticalAlignment = Alignment.CenterVertically) {
            if (own == null) item(key = " all") { ShelfChip(tr("All"), onAll, if (onAll && list.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier, count = all.size) { nav.shelf = null } }
            if (wide && (kinds.isNotEmpty() && own == null)) item(key = " line media") { Parting() }
            items(kinds, key = { "media:" + it.first.name }) { (k, titles) -> ShelfChip(k.label, on == null && kind == k, if (kind == k && shown == null && titles.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier, count = titles.size, mark = k, onLong = { if (titles.isNotEmpty()) categorySheet(store, nav, k, titles) }) { nav.shelf = "media:" + k.name } }
            // What was finished, films and shows: after what is saved, before the trackers' lists. Completed once something is.
            if (wide && (reads || doneShown || marks.isNotEmpty() || atMarks)) item(key = " line done") { Parting() }
            // New chapters say how many whether chosen or not: that is news.
            if (reads) item(key = " updates") { ShelfChip(tr("Updates"), atUpdates, count = newUnread(store, own).takeIf { it > 0 }, always = true) { nav.shelf = UPDATES_SHELF } }
            if (doneShown) item(key = " done") { ShelfChip(tr("Completed"), atDone, if (atDone && finished.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier, count = finished.size) { nav.shelf = DONE_SHELF } }
            if (marks.isNotEmpty() || atMarks) item(key = " bookmarks") { ShelfChip(tr("Bookmarks"), atMarks, if (atMarks && marks.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier, count = marks.size) { nav.shelf = BOOKMARKS_SHELF } }
            if (wide && (trackers.isNotEmpty())) item(key = " line trackers") { Parting() }
            items(trackers, key = { "tracker:" + it.id }) { t -> ShelfChip(t.label, on?.first == t) { if (on?.first == t) lists.pull(true) else { nav.shelf = "tracker:" + t.id; lists.pull() } } }
            if (wide) item(key = " line mine") { Parting() }
            items(mineHere, key = { it.id }) { c ->
                ShelfChip(c.label, shown?.id == c.id, if (shown?.id == c.id && list.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier, count = c.items.count { store.opensHere(it) && ofOwn(it) }, onLong = { collectionSheet(store, nav, c) }) { nav.shelf = c.id }
            }
            // A phone's is under ··· ([menu]).
            if (wide) item(key = " new") { NewChip { nav.naming = Naming() } }
        } }
        if (wide && planId != null) PlanSwitch(!planner, Modifier.padding(start = 12.dp)) { store.showMyGrid(planId, it) }
        }
        // Offered once, on My list: the ready-made collections that fill themselves, for what there are three or more of.
        if (shown == null && on == null && !store.prefs.fillOffered) {
            val offer = remember(all, mine, store.origins, store.prefs.placed) { readyFills.filter { (code, _) -> mine.none { it.fill == code } }.map { (code, name) -> Triple(code, name, all.count { store.fillOf(it) == code }) }.filter { it.third >= 3 } }
            if (offer.isNotEmpty()) FillOffer(store, offer, Modifier.padding(start = edge, end = edge, bottom = 14.dp))
        }
        if (atDone) return@Column CompletedShelf(nav, finished, edge)
        if (atMarks) return@Column BookmarksShelf(nav, marks, edge)
        if (atUpdates) return@Column UpdatesShelf(nav, edge, own)
        if (on != null) return@Column TrackerShelves(nav, on.first, on.second, on.third, edge)
        // A collection chosen: its name, how many, and what holding its chip does, for a mouse and for those who never hold.
        if (shown != null && wide) CollectionStrip(store, nav, shown, list.size, Modifier.padding(start = edge, end = edge, bottom = 4.dp), { picked = emptySet() }.takeIf { shown.grid && picked == null })
        // Opened as a planner (Up next, This week), unless All titles was chosen for it.
        if (shown != null && !shown.grid && list.isNotEmpty()) return@Column CollectionPlanner(nav, shown, edge, ofOwn.takeIf { own != null })
        // A phone with nothing here yet: what it is for, and titles to begin with.
        if (!wide && list.isEmpty() && picked == null) {
            if (!under && menu != null) Row(Modifier.padding(start = edge, end = edge)) { Spacer(Modifier.weight(1f)); PlayerKey(Icons.dots, tr("More options"), 36, Ink.ivory, menu) }
            return@Column if (shown != null) CollectionNothing(nav, shown, all.filter { t -> shown.items.none { it.key == t.key } }) { fillSheet(store, nav, shown) } else LibraryNothing(nav, kind)
        }
        // A collection's order where its posters show (a shelf of manga or novels has its own below); My list's is under ··· ([menu]), as is its Export or import.
        if (wide && shown != null && !reading) ShelfBar(nav, null, list.isNotEmpty(), null, Modifier.padding(start = edge, end = edge, bottom = 6.dp))
        // Without the page's name above it (a test's), ··· where the chips end.
        if (!under && menu != null) Row(Modifier.padding(start = edge, end = edge, bottom = 4.dp)) { Spacer(Modifier.weight(1f)); PlayerKey(Icons.dots, tr("More options"), 36, Ink.ivory, menu) }
        if (planId != null) {
            if (planner) return@Column MyListPlanner(nav, planId, list, edge)
        }
        // A phone's Planner | All titles, the posters' order beside it (where there is manga or novels, their own tools below have it).
        if (!wide && picked == null) (shown?.id ?: planId)?.let { id ->
            val sort = store.prefs.librarySort.takeIf { it in watchSorts } ?: LibrarySort.Saved
            ViewRow(true, { store.pickView(id, it) }, sort.label.takeIf { !reading }, { nav.sheet = Sheet(tr("Order"), null, watchSorts.map { o -> o.label to { store.setPrefs { it.copy(librarySort = o) } } }, chosen = watchSorts.indexOf(sort)) }.takeIf { !reading })
        }
        // Where it holds manga or novels: Update, what it shows only, and its order, as Mihon's library has them; pulled down, it is updated.
        if (reading) LibraryTools(nav, list, onAll, edge)
        val arranged = if (!reading) watchSorted(list, store.prefs.librarySort) else arrangedLibrary(store, list)
        picked?.let { p -> PickBar(store, nav, shown, onAll, arranged, p, { picked = it }, Modifier.padding(start = edge, end = edge, top = 4.dp, bottom = 4.dp)) }
        fun toggle(t: Title) { picked = picked?.let { if (t.key in it) it - t.key else it + t.key } }
        val (pulls, pullMark) = rememberPull(store.updating != null) { if (reading) store.scope.launch { store.updateLibrary(true, list.takeIf { !onAll }) } }
        if (list.isEmpty()) Empty(if (shown != null) tr("Titles you save to {1} show up here.", shown.label) else tr("Titles you save show up here."), Modifier.padding(start = edge, end = edge, top = 8.dp))
        else if (arranged.isEmpty()) Txt(tr("Nothing here matches what you chose to show"), type.body, Modifier.padding(start = edge, end = edge, top = 12.dp), 3)
        // As many across as fit (three at least on a phone), each widened to fill the row: no gap beside them.
        else BoxWithConstraints(Modifier.fillMaxWidth()) { val (cols, w) = filling(maxWidth - edge * 2, cardWidth(), 14.dp, if (wide) 1 else 3)
        Margins(14.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            // Put in another order, or narrowed, it starts at its top: kept where it was, the grid would go after the poster that
            // was first, wherever the new order put it, and the same order looked different each time (Discord: "Sorting manga is not correct").
            val order = store.prefs.librarySort to store.prefs.libraryOnly
            var was by remember { mutableStateOf(order) }
            LaunchedEffect(order) { if (order != was) { was = order; barred.scrollToItem(0) } }
            LazyVerticalGrid(GridCells.Fixed(cols), Modifier.then(if (reading) pulls else Modifier).scrollBar(barred), barred, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            // Choosing, a poster pressed or held is chosen or let go; otherwise held, its Select begins choosing with it.
            items(arranged, key = { it.key }) { t -> val chosen = picked?.let { t.key in it }
                CompositionLocalProvider(LocalPick provides (if (picked == null) { x: Title -> picked = setOf(x.key) } else null)) {
                PosterCard(t, w, if (t === arranged[0]) Modifier.focusRequester(nav.entry) else Modifier, done = store.done(t) != null,
                    badge = if (t.forReading) store.unread(t).takeIf { it > 0 }?.toString() else null, marks = false, chosen = chosen,
                    onLong = if (chosen != null) ({ toggle(t) }) else null) { if (chosen != null) toggle(t) else nav.push(Screen.DetailsOf(t)) } } }
        } }; pullMark() }
    }
}

/** In a kind's Home (categories on), the kind whose Library this is: it holds that kind's alone (GitHub issues 29, 43). Null with One Home for everything. */
internal fun libraryOwn(store: Store): Media? = store.prefs.mediaNow.takeIf { store.prefs.categories }

/** The orders a shelf of films and shows can be in: those of [LibrarySort] that aren't about reading. */
val watchSorts = listOf(LibrarySort.Saved, LibrarySort.First, LibrarySort.Name, LibrarySort.Year)

/** [list] (newest saved first) in [sort]'s order, where that is one of [watchSorts]. */
fun watchSorted(list: List<Title>, sort: LibrarySort) = if (sort in watchSorts) arrangeLibrary(list, sort, emptySet(), { 0 }, { false }, { false }, { 0L }, { 0L }) else list

/** Above a shelf: how many it holds ([n], none where its strip says), its order ([order], films and shows), and Export or import ([export]). */
@Composable
private fun ShelfBar(nav: Nav, n: Int?, order: Boolean, export: (() -> Unit)?, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    if (n == null && !order && export == null) return
    val sort = store.prefs.librarySort.takeIf { it in watchSorts } ?: LibrarySort.Saved
    Row(modifier.widthIn(max = 900.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (n != null) Txt(counted(n, "title"), type.small, Modifier.weight(1f), 1) else Spacer(Modifier.weight(1f))
        if (order) Chip(sort.label, false, after = Icons.down) {
            nav.sheet = Sheet(tr("Order"), null, watchSorts.map { o -> o.label to { store.setPrefs { it.copy(librarySort = o) } } }, chosen = watchSorts.indexOf(sort))
        }
        if (export != null) Chip(tr("Export or import"), false, icon = Icons.paper, onClick = export)
    }
}

/** The library's Completed ([Nav.shelf]). */
const val DONE_SHELF = "done"

/** How Completed is in order ([Orders.done]). */
enum class DoneSort(val word: String) { Newest("Newest first"), Oldest("Oldest first"), Name("Title"), Score("Rating"); val label get() = tr(word) }

/**
 * Completed: films and shows finished, All | Films | Shows, in the person's order (newest finished first unless chosen); each with a tick,
 * the day, a show's episodes, Up to date where it still airs, and how many times where more than once.
 */
@Composable
private fun CompletedShelf(nav: Nav, all: List<Done>, edge: Dp) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    if (all.isEmpty()) return Row(Modifier.padding(start = edge, end = edge, top = 8.dp).widthIn(max = 900.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        HueTile(Icons.check, Ink.pandan, 36.dp)
        Column(Modifier.weight(1f)) {
            Txt(tr("Nothing finished yet"), type.label, maxLines = 3)
            Txt(tr("Films and shows you watch to the end come here. Or mark one on its page with the tick button."), type.small, Modifier.padding(top = 3.dp), 4)
        }
    }
    var kind by rememberSaveable { mutableIntStateOf(0) }
    val sort = store.prefs.orders.done
    val shown = remember(all, kind, sort) {
        val some = when (kind) { 1 -> all.filter { it.film }; 2 -> all.filter { !it.film }; else -> all }
        when (sort) { DoneSort.Newest -> some; DoneSort.Oldest -> some.asReversed(); DoneSort.Name -> some.sortedBy { it.title.name.lowercase() }; DoneSort.Score -> some.sortedByDescending { it.title.score ?: -1.0 } }
    }
    SlidingChoice(listOf(tr("All"), tr("Films"), tr("Shows")), kind, Modifier.padding(start = edge, end = edge, bottom = 4.dp).then(if (wide) Modifier.width(360.dp) else Modifier.fillMaxWidth()), fill = true) { kind = it }
    // How many, and the order they are in.
    Row(Modifier.padding(start = edge, end = edge, top = 6.dp).then(if (wide) Modifier.width(360.dp) else Modifier.fillMaxWidth()), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Txt(tr("{1} finished", counted(shown.size, "title")), type.small, Modifier.weight(1f, fill = false).padding(end = 12.dp), 1)
        Row(Modifier.pressable(18.dp) {
            nav.sheet = Sheet(tr("Order"), null, DoneSort.entries.map { o -> o.label to { store.setPrefs { it.copy(orders = it.orders.copy(done = o)) } } }, chosen = sort.ordinal)
        }.background(Ink.raised, RoundedCornerShape(18.dp)).height(36.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Txt(sort.label, type.small.copy(color = Ink.ivory), maxLines = 1); Icon(Icons.down, 14.dp, Ink.ivory.copy(alpha = .7f))
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) { val (cols, w) = filling(maxWidth - edge * 2, cardWidth(), 14.dp, if (wide) 1 else 3)
    Margins(14.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); LazyVerticalGrid(GridCells.Fixed(cols), Modifier.scrollBar(barred), barred, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        items(shown, key = { it.title.key }) { x ->
            val day = dayText(localDay(x.at))
            val note = if (x.film) day else listOf(counted(x.episodes, "episode"), day).joinToString("  ·  ")
            val badge = listOfNotNull(if (x.airing) tr("Up to date") else null, if (x.times > 1) tr("{1}×", x.times) else null).joinToString("  ·  ").ifEmpty { null }
            PosterCard(x.title, w, if (x === shown[0]) Modifier.focusRequester(nav.entry) else Modifier, note = note, badge = badge, done = true) { nav.push(Screen.DetailsOf(x.title)) }
        }
    } } }
}

/** Everything saved that opens here: My list and every collection, a title once. What All and the switch's My list count. */
internal fun libraryAll(store: Store) = (store.saved.library + store.saved.collections.flatMap { it.items }).distinctBy { it.key }.filter(store::opensHere)

/** A collection's own: rename it, or delete it (asked first). Its chip held, or its strip's buttons. */
private fun collectionSheet(store: Store, nav: Nav, c: OwnList) {
    nav.sheet = menuOf(c.label, counted(c.items.size, "title"), listOf(Doing(tr("Rename"), Icons.edit, 2) { nav.naming = Naming(c.id) }, hideDoing(store, c), Doing(tr("Delete"), Icons.bin, danger = true) { deleteCollection(store, nav, c) }), art = titlesArt(c.items.filter(store::opensHere)))
}
private fun hideDoing(store: Store, c: OwnList) = Doing(hideWord(c), if (c.hidden) Icons.view else Icons.viewOff, 2) { toggleHidden(store, c) }

private fun deleteCollection(store: Store, nav: Nav, c: OwnList) {
    fun gone(titles: Boolean) { if (nav.shelf == c.id) nav.shelf = null; store.deleteCollection(c.id, titles) }
    // Its titles stay in My list, or go with it (all of a backup's category at once): those in another collection stay there.
    nav.sheet = Sheet(tr("Delete {1}?", c.label), if (c.items.isEmpty()) null else tr("Its titles can stay in My list, or go with it and leave Keep watching too. Those in another collection stay there."),
        listOf(tr("Keep it") to {}) + (if (c.items.isEmpty()) listOf(tr("Delete it") to { gone(false) }) else listOf(tr("Delete it, keep its titles") to { gone(false) }, tr("Delete it and its titles") to { gone(true) })))
}

/** A category of My list held: all of it taken out at once (asked first). Those in a collection stay there. */
private fun categorySheet(store: Store, nav: Nav, k: Media, titles: List<Title>) {
    nav.sheet = menuOf(k.label, counted(titles.size, "title"), listOf(Doing(tr("Remove all from My list"), Icons.bin, danger = true) {
        nav.sheet = Sheet(tr("Remove {1} from My list?", counted(titles.size, "title")), tr("They leave Keep watching too. Those in a collection stay there."), listOf(tr("Keep them") to {}, tr("Remove them") to { store.unsave(titles); store.leaveWatching(titles) }))
    }), art = titlesArt(titles))
}

/** One of the Library's shelves: its name in quiet words, lit as a chosen chip is when chosen, then saying how many it holds ([always]: chosen or not). A category carries its [mark] on a tile of its colour before its name. */
@Composable
private fun ShelfChip(text: String, on: Boolean, modifier: Modifier = Modifier, count: Int? = null, always: Boolean = false, mark: Media? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    if (!LocalWide.current) return ShelfWord(text, on, modifier, count, always, mark, onLong, onClick)
    val type = LocalType.current
    Row(modifier.pressable(18.dp, onLong = onLong, onClick = onClick).background(if (on) Ink.ivory else Color.Transparent, RoundedCornerShape(18.dp)).height(36.dp).padding(start = if (mark == null) 14.dp else 6.dp, end = 14.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        mark?.let { HueTile(it.icon, it.color, 24.dp) }
        Txt(text, type.small.copy(color = if (on) Ink.base else Ink.ivory.copy(alpha = .78f)), maxLines = 1)
        if (count != null && (on || always)) Txt(count.toString(), type.small.copy(color = (if (on) Ink.base else Ink.ivory).copy(alpha = .55f), fontSize = 11.sp), maxLines = 1)
    }
}

/** The thin line between the kinds of chips. */
@Composable
internal fun Parting() = Box(Modifier.size(1.dp, 22.dp).background(Ink.line))

/** + New collection: a round + drawn with a dashed line, as something to add, named for those who can't see it. */
@Composable
private fun NewChip(onClick: () -> Unit) {
    val dash = Ink.ivory.copy(alpha = .3f)
    Box(Modifier.pressable(18.dp, onClick = onClick).semantics { contentDescription = tr("New collection") }.drawBehind {
        val w = 1.dp.toPx()
        drawRoundRect(dash, topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2), size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w), cornerRadius = CornerRadius(size.height / 2),
            style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
    }.size(36.dp), Alignment.Center) {
        Icon(Icons.plus, 15.dp, Ink.mute)
    }
}

/** What a collection fills itself with: the countries, anime, films, a list on a tracker signed in (Watching on AniList), or nothing. */
private fun fillSheet(store: Store, nav: Nav, c: OwnList) {
    val lists = store.trackers.lists.all
    val tracked = lists.entries.flatMap { (t, l) -> trackerFillShelves.filter { trackerFillTitles(l, it).isNotEmpty() }.map { trackerFillCode(t, it) } }
    // One filled from a list no longer here (signed out there) stays chosen, by its name.
    val codes = fills + tracked + listOfNotNull(c.fill?.takeIf { it !in fills && it !in tracked && trackerFill(it) != null })
    nav.sheet = Sheet(tr("Fill {1} with", c.label), tr("What you save from there, or what is on that list, goes in by itself, now and later"),
        codes.map { code -> fillLabel(code) to { store.setFill(c.id, code) } } + (tr("Nothing: I add them") to { store.setFill(c.id, null) }),
        chosen = c.fill?.let { codes.indexOf(it) } ?: codes.size)
}

/** Sort what you've saved? The ready-made collections, each with how many it would hold; made all at once, or put away. Once. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FillOffer(store: Store, offer: List<Triple<String, String, Int>>, modifier: Modifier) {
    val type = LocalType.current
    Column(modifier.widthIn(max = 900.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(16.dp), Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            HueTile(Icons.sparkle, Ink.pandan, 36.dp)
            Column(Modifier.weight(1f)) {
                Txt(tr("Sort what you've saved?"), type.label, maxLines = 2)
                Txt(tr("Collections that fill themselves by country, each with its planner"), type.small, Modifier.padding(top = 2.dp), 3)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((_, name, n) in offer) Row(Modifier.background(Ink.line, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Txt(tr(name), type.small.copy(color = Ink.ivory)); Txt(n.toString(), type.small.copy(color = Ink.ivory.copy(alpha = .55f), fontSize = 11.sp))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(tr("Make them"), Icons.plus, Look.Primary) { store.makeFilled(offer.map { it.first }) }
            Button(tr("Not now")) { store.setPrefs { it.copy(fillOffered = true) } }
        }
    }
}

/** How many a collection holds, what it fills itself with, and whether it is hidden from All. */
private fun aboutCollection(c: OwnList, n: Int) = listOfNotNull(c.fill?.let { tr("{1}, filling itself with {2}", counted(n, "title"), fillLabel(it)) } ?: counted(n, "title"), if (c.hidden) tr("Hidden from All") else null).joinToString("  ·  ")

/** The collection chosen, on a wide screen: its mark, name and how many, then Rename and Delete. A phone's tools are under ···. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CollectionStrip(store: Store, nav: Nav, c: OwnList, n: Int, modifier: Modifier, select: (() -> Unit)? = null) {
    val type = LocalType.current
    Column(modifier) {
    Column(Modifier.widthIn(max = 900.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        HueTile(Icons.library, Ink.pandan, 36.dp)
        Column(Modifier.weight(1f)) {
            Txt(c.label, type.label, maxLines = 1)
            Txt(aboutCollection(c, n), type.small, maxLines = 2)
        }
        if (n > 0) PlanSwitch(c)
    }
    // On a line of their own under the name, going on to another where they
    // don't fit (as on a TV, or in a long language), never cut short.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(tr("Fill it"), Icons.sparkle) { fillSheet(store, nav, c) }
        Button(tr("Goal"), Icons.fire) { nav.goalFor = c.id }
        Button(tr("Rename"), Icons.edit) { nav.naming = Naming(c.id) }
        Button(tr("Export or import"), Icons.paper) { exportSheet(store, nav, c.label, c.items.filter(store::opensHere), c.id) }
        select?.let { Button(tr("Select"), Icons.check, onClick = it) }
        Button(hideWord(c), hideIcon(c)) { toggleHidden(store, c) }
        Button(tr("Delete"), null, Look.Danger) { deleteCollection(store, nav, c) }
    }
    }
    }
}

/**
 * Choosing posters (Select): how many are chosen, all or none of those shown, and what is done with them at once — marked as
 * watched (manga and novels read), added to or moved to My list or a collection (a new one too), or removed from here or from the whole Library.
 * [here]: the collection shown, else My list (its All where [onAll]). A remote comes up to it from the posters.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PickBar(store: Store, nav: Nav, here: OwnList?, onAll: Boolean, shown: List<Title>, picked: Set<String>, set: (Set<String>?) -> Unit, modifier: Modifier) {
    val type = LocalType.current
    val chosen = shown.filter { it.key in picked }; val n = chosen.size
    val every = n == shown.size
    Column(modifier.widthIn(max = 900.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(start = 6.dp, end = 8.dp, top = 6.dp, bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            PlayerKey(Icons.close, tr("Cancel"), 40, Ink.ivory) { set(null) }
            Txt(if (n == 0) tr("Choose titles") else tr("{1} selected", n), type.label, Modifier.weight(1f), 2)
            Button(if (every) tr("Select none") else tr("Select all")) { set(if (every) emptySet() else shown.map { it.key }.toSet()) }
        }
        FlowRow(Modifier.padding(start = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Films and shows not yet finished; manga and novels with chapters not read (Discord, anandver: on manga too), every chapter
            // they have marked read. Each offered where such are shown, lit once one is chosen.
            val watch = chosen.filter { !it.read && it.type != "Live" && store.done(it) == null }
            val read = chosen.filter { it.read && (store.shelved(it) == null || store.unread(it) > 0) }
            if (watch.isNotEmpty() || n == 0 && shown.any { !it.read }) Button(tr("Mark as watched"), Icons.check, enabled = watch.isNotEmpty()) {
                store.markAllDone(watch); store.notice = tr("Marking {1} as watched", counted(watch.size, "title")); set(null)
            }
            if (read.isNotEmpty() || n == 0 && shown.any { it.read }) Button(tr("Mark as read"), Icons.check, enabled = read.isNotEmpty()) {
                store.markAllDone(read); store.notice = tr("Marking {1} as read", counted(read.size, "title")); set(null)
            }
            Button(tr("Add to"), Icons.plus, enabled = n > 0) { placeSheet(store, nav, here, onAll, chosen, false) { set(null) } }
            Button(tr("Move to"), Icons.library, enabled = n > 0) { placeSheet(store, nav, here, onAll, chosen, true) { set(null) } }
            Button(tr("Remove"), Icons.bin, Look.Danger, enabled = n > 0) { removeSheet(store, nav, here, chosen) { set(null) } }
        }
    }
}

/** Where the chosen go: My list or a collection, or a new one. [move]d, they stay only there, out of everywhere else in the Library. */
private fun placeSheet(store: Store, nav: Nav, here: OwnList?, onAll: Boolean, chosen: List<Title>, move: Boolean, done: () -> Unit) {
    val keys = chosen.map { it.key }.toSet()
    fun has(l: List<Title>) = l.count { it.key in keys } == keys.size
    // Moved into My list: out of the collections, from one, from All, or where some chosen are in one (a kind's shelf holds those too).
    val toMine = if (move) here != null || onAll || store.saved.collections.any { c -> c.items.any { it.key in keys } } else !has(store.saved.library)
    val places = listOfNotNull((tr("My list") to null as OwnList?).takeIf { toMine }) +
        store.saved.collections.filter { it.id != here?.id && (move || !has(it.items)) }.map { it.label to it }
    fun go(c: OwnList?) { if (move) store.moveTo(c?.id, chosen) else store.addTitles(c?.id, chosen); val name = c?.label ?: tr("My list"); store.notice = if (move) tr("Moved into {1}", name) else tr("Added to {1}", name); done() }
    nav.sheet = Sheet(if (move) tr("Move {1} to", counted(chosen.size, "title")) else tr("Add {1} to", counted(chosen.size, "title")), if (move) tr("They stay only there") else null,
        places.map { (name, c) -> name to { go(c) } } + (tr("New collection") to { nav.naming = Naming(titles = chosen, move = move); done() }),
        marks = { i -> SheetMark(if (i == places.size) Icons.plus else if (places[i].second == null) Icons.bookmark else Icons.library, Hue.slate, if (i == places.size) 2 else 1) },
        head = SheetHead(null, if (move) tr("Move {1} to", counted(chosen.size, "title")) else tr("Add {1} to", counted(chosen.size, "title")), art = titlesArt(chosen)))
}

/** The chosen out of here (the collection shown, or My list, a collection keeping its own), or out of the whole Library; asked first. */
private fun removeSheet(store: Store, nav: Nav, here: OwnList?, chosen: List<Title>, done: () -> Unit) {
    val keys = chosen.map { it.key }.toSet()
    val mine = store.saved.library.any { it.key in keys }
    val elsewhere = store.saved.collections.any { c -> c.id != here?.id && c.items.any { it.key in keys } } || (here != null && mine)
    val fromHere = if (here != null) (tr("Remove from {1}", here.label) to { store.removeFrom(here.id, chosen); done() })
        else (tr("Remove from {1}", tr("My list")) to { store.unsave(chosen); done() }).takeIf { mine }
    nav.sheet = Sheet(tr("Remove {1}?", counted(chosen.size, "title")), if (here == null && elsewhere && mine) tr("Those in a collection stay there.") else null,
        listOfNotNull(tr("Keep them") to {}, fromHere, (tr("Remove from the Library") to { store.removeEverywhere(chosen); done() }).takeIf { elsewhere || fromHere == null }))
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
private fun ColumnScope.TrackerShelves(nav: Nav, t: Tracker, kindWord: String?, shelfWord: String?, edge: Dp) {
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
    // Its anime, films and series as a planner, or its shelves: the switch under its chips, as My list's is. Manga has no episodes to plan.
    val plan = "tracker:" + t.id
    val planned = kind != "Manga" && trackerNext(all).isNotEmpty()
    val grid = !planned || store.myPlan(plan).grid
    // Trakt and Simkl hold films and series, which aren't anime here: one kind, no choice.
    val choose = (t == Tracker.AniList || t == Tracker.Mal) && kinds.size > 1
    if (choose || grid) Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(start = edge, end = edge, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (choose) items(kinds, key = { "k$it" }) { k -> Chip(tr(k), k == kind) { go(k, null) } }
        if (grid) {
            if (choose) item(key = " line") { Parting() }
            items(shelves, key = { "s" + it.name }) { s -> Chip(s.label(kind == "Manga"), s == shelf, count = ofKind.count { it.shelf == s }) { go(kind, s) } }
        }
    } }
    if (planned && !LocalWide.current) { if (grid) ViewRow(true, { store.showMyGrid(plan, it) }, null, null) }
    else if (planned) PlanSwitch(grid, Modifier.padding(start = edge, end = edge, bottom = 4.dp)) { store.showMyGrid(plan, it) }
    if (!grid) return TrackerPlanner(nav, t, edge)
    val busy = t in lists.busy
    // Pulled down, or its chip pressed again: asked now.
    val (pulls, pullMark) = rememberPull(busy) { lists.pull(true) }
    if (shown.isEmpty()) Txt(if (busy) tr("One moment") else if (t in lists.failed) tr("{1} can't be reached", t.label) else tr("Nothing is on your {1} lists yet.", t.label), type.body, Modifier.padding(horizontal = edge), 3)
    else BoxWithConstraints(Modifier.fillMaxWidth()) { val (cols, w) = filling(maxWidth - edge * 2, cardWidth(), 14.dp, if (LocalWide.current) 1 else 3)
    Margins(14.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); LazyVerticalGrid(GridCells.Fixed(cols), Modifier.then(pulls).scrollBar(barred), barred, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        items(shown, key = { it.title.key }) { x ->
            PosterCard(x.title, w, if (x === shown[0]) Modifier.focusRequester(nav.entry) else Modifier, progress = if (x.total != null && x.seen != null && x.shelf != OnList.Completed) (x.seen.toFloat() / x.total).coerceIn(0f, 1f) else null,
                note = x.line, keep = x.title.explored, tracked = t to x, marks = false) { nav.openListed(store, x.title) }
        }
    } }; pullMark() }
}
