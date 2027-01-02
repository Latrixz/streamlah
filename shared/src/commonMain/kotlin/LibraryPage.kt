package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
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
    // A Home for each kind: each kind's Library is its own alone (GitHub issues 29 and 43, Wisso2278: Novels' showed the dramas, then a new
    // collection, the bookmarks and My list's count of every kind). There it holds only that kind's: its own chip (no All, no other kind's),
    // its collections, Updates, Completed and Bookmarks. Without categories it opens on All, the kinds beside it, as before.
    val own = libraryOwn(store)
    val ofOwn = { t: Title -> own == null || store.prefs.mediaOfTitleAlways(t, store.source(t.source)) == own }
    val mine = store.saved.collections
    // Its collections: those holding something of its kind, an empty one made in it (or before collections kept a kind) and the one chosen.
    val mineHere = if (own == null) mine else mine.filter { c -> c.id == nav.shelfUnder || c.isOf(own) { store.prefs.mediaOfTitleAlways(it, store.source(it.source)) } }
    // Everything saved anywhere (My list and the collections, but those hidden from All), and by category ([Media]).
    val every = remember(store.saved.library, mine, own, store.prefs.placed) { outOfHidden(libraryAll(store), mine).filter(ofOwn) }
    // Shelves the person hid ([LibraryShelvesPanel]): a kind's titles are out of All with it; the one that is open stays till it is left.
    val order = store.prefs.orders; val off = order.shelvesOff
    fun offShelf(id: String) = id in off && nav.shelfUnder?.let { it == id || it.startsWith("$id:") } != true
    val all = remember(every, off) { if (own != null || off.none { it.startsWith("media:") }) every else every.filter { "media:" + store.prefs.mediaOfTitleAlways(it, store.source(it.source)).name !in off } }
    val sorted = remember(every, store.prefs.placed) {
        val by = every.groupBy { store.prefs.mediaOfTitleAlways(it, store.source(it.source)) }
        Media.entries.mapNotNull { m -> by[m]?.let { m to it } }
    }
    LibraryOpens(nav)
    // Its kind's chip alone, empty where nothing of it is saved yet; the shelf on it where no other is chosen (a collection deleted).
    val hidesMain = mainOff(order, own, mineHere)
    val kinds = if (own == null) sorted.filter { !offShelf("media:" + it.first.name) } else if (hidesMain) emptyList() else listOf(own to all)
    // Completed: what the profile finished, films and shows ([Saved.done]).
    val finished = store.completed { ofOwn(it) }
    // The person's own EPUB books, in All's Library and Novels' own.
    val takesBooks = store.ownBooks.can && (own == null || own == Media.Novels)
    val books = remember(store.ownBooks.books, store.saved.profile, takesBooks) { if (takesBooks) store.ownBooks.of(store.profile.id).size else 0 }
    val trackers = store.trackers.shown.keys.sortedBy { it.ordinal }
    // All hidden (or a kind's own tab), what is in no collection that shows has a shelf of its own, so nothing saved seems lost.
    val loose = remember(all, mineHere, hidesMain) { if (hidesMain) looseOf(all, mineHere) else emptyList() }
    // The shelves that show, in the person's own order; as it was before they had one: kinds, Completed, Your books, trackers, collections.
    val ids = shelvesInOrder(order, mine, kinds.map { "media:" + it.first.name } + listOfNotNull(DONE_SHELF.takeIf { (finished.isNotEmpty() || nav.shelfUnder == it) && !offShelf(it) }, BOOKS_SHELF.takeIf { (books > 0 || nav.shelfUnder == it) && !offShelf(it) }) +
        trackers.map { "tracker:" + it.id }.filter { !offShelf(it) } + mineHere.filter { !it.away || it.id == nav.shelfUnder }.map { it.id } + listOfNotNull(LOOSE_SHELF.takeIf { loose.isNotEmpty() }), own)
    // The one open. With All hidden, what would open it (nothing chosen, a collection deleted) opens the first that shows.
    val at = nav.shelfUnder.let { a -> if (!hidesMain || a != null && (a in ids || a.startsWith("tracker:") && a.split(':').take(2).joinToString(":") in ids)) a else ids.firstOrNull() }
    val shown = at?.let { id -> mineHere.firstOrNull { it.id == id } }
    val atLoose = hidesMain && at == LOOSE_SHELF
    val elsewhere = at.let { it == DONE_SHELF || it == BOOKS_SHELF || it?.startsWith("tracker:") == true }
    val kind = if (own != null && shown == null && !elsewhere && !atLoose) own else at?.takeIf { it.startsWith("media:") }?.let { Media.of(it.removePrefix("media:")) }
    val list = shown?.items?.filter { store.opensHere(it) && ofOwn(it) } ?: loose.takeIf { atLoose } ?: kind?.let { k -> kinds.firstOrNull { it.first == k }?.second } ?: all
    // A tracker's lists: "tracker:<id>", then which kind and which shelf.
    val lists = store.trackers.lists
    val on = at?.takeIf { it.startsWith("tracker:") }?.split(':')?.let { p -> Tracker.entries.firstOrNull { it.id == p.getOrNull(1) }?.takeIf { it in store.trackers.shown }?.let { t -> Triple(t, p.getOrNull(2), p.getOrNull(3)) } }
    // Pressed, a tracker's shelf asks for its lists; come to by itself, here.
    if (on != null && at != nav.shelfUnder) LaunchedEffect(at) { lists.pull() }
    val atDone = at == DONE_SHELF; val atBooks = at == BOOKS_SHELF
    val onAll = !atDone && !atBooks && !atLoose && shown == null && on == null && (kind == null || kinds.none { it.first == kind })
    // My list's All, or a category of it: its posters, or as a planner, the switch at the chips' end. 
    val planId = when { shown != null || on != null || atDone || atBooks || atLoose || list.isEmpty() -> null; onAll -> MY_PLAN; kind != null -> "$MY_PLAN:${kind.name}"; else -> null }
    val planner = planId != null && !store.myPlan(planId).grid
    val reading = list.any { it.forReading }
    // How what is open shows, and changing it, where it can be either.
    val planned = if (shown != null) !shown.grid && list.isNotEmpty() else planner; val either = (shown?.id?.takeIf { list.isNotEmpty() } ?: planId)
    // Posters chosen to be done with at once (Select: Discord, anandver): their keys, null when not choosing. Left on another shelf; Back stops it.
    var picked by remember(at) { mutableStateOf<Set<String>?>(null) }
    store.platform.BackHandler(picked != null) { picked = null }
    val pickable = !planned && list.isNotEmpty() && (shown != null || !elsewhere)
    val mine0 = shown == null && on == null && !atDone && !atBooks
    // Under ··· beside the page's name: a new collection from any shelf (a wide screen has it after the shelves), and all a collection's own tools.
    // The order is beside the switch on a phone, and here on a wide screen.
    val menu: (() -> Unit)? = {
        val made = Doing(tr("New collection"), Icons.plus, 2) { nav.naming = Naming() }.takeIf { !wide }
        val kept = Doing(tr("Bookmarks"), Icons.bookmarks) { nav.shelf = BOOKMARKS_SHELF }.takeIf { !wide && nav.marksTucked }
        val choose = Doing(tr("Select"), Icons.selectAll) { picked = emptySet() }.takeIf { pickable }
        val order = if (!wide && !atLoose || list.isEmpty()) null else if (planned) nav.planning?.takeIf { it.sortBy != null }?.let { n -> Doing(tr("Sort"), sortIcon, value = n.sort?.label ?: tr("Your own order")) { sortSheet(nav, n) } }
            else if (reading) null else Doing(tr("Order"), sortIcon, value = (store.prefs.librarySort.takeIf { it in watchSorts } ?: LibrarySort.Saved).label) { watchSheet(store, nav) }
        // Which shelves show and their order; inside a private space, titles brought in from outside.
        val which = Doing(tr("Shelves of the Library"), Icons.lines, 2) { nav.libraryShelves = true }
        // A TV's own category, pressed, chooses another: hidden, from here.
        val other = Doing(tr("Categories"), Icons.library, 2) { kindSheet(store, nav) }.takeIf { hidesMain && own != null && store.platform.isTv }
        val bring = Doing(tr("Choose titles to move in"), Icons.lock, 2) { nav.bringingIn = true }.takeIf { store.space != null }
        val import = Doing(tr("Import EPUB books"), Icons.book, 2) { importBooks(store) }.takeIf { takesBooks }
        if (shown != null) {
            val c = shown
            val all0 = listOf(Doing(tr("Add titles"), Icons.plus) { nav.addingTo = c.id }.takeIf { wide }, choose, order, kept, Doing(tr("Fill it"), Icons.sparkle) { fillSheet(store, nav, c) }, Doing(tr("Goal"), Icons.clock) { nav.goalFor = c.id }, Doing(tr("Rename"), Icons.edit, 2) { nav.naming = Naming(c.id) },
                Doing(tr("Export or import"), Icons.elsewhere, 2) { exportSheet(store, nav, c.label, c.items.filter(store::opensHere), c.id) }, hideDoing(store, c), which, other, bring, made, Doing(tr("Delete"), Icons.bin, danger = true) { deleteCollection(store, nav, c) })
            nav.sheet = menuOf(c.label, aboutCollection(c, list.size), all0, art = titlesArt(list))
        } else if (mine0) {
            val name = if (atLoose) tr("Not in a collection") else if (onAll) tr("My list") else kind?.label ?: tr("My list")
            nav.sheet = menuOf(name, counted(list.size, "title"), listOf(choose, order, kept, which, other, bring, made, import,
                Doing(tr("Export or import"), Icons.elsewhere, 2) { exportSheet(store, nav, name, list, null, kind?.takeIf { it == Media.Manga || it == Media.Novels }) }), art = titlesArt(list))
        } else if (atBooks) nav.sheet = menuOf(tr("Your books"), counted(books, "book"), listOf(import, kept, which, other, made), art = signArt(Icons.book))
        else nav.sheet = menuOf(tr("Library"), null, listOf(kept, which, other, made), art = null)
    }
    if (under) { val now = rememberUpdatedState(menu); val has = menu != null; DisposableEffect(has) { nav.libraryMenu = if (has) { { now.value?.invoke() } } else null; onDispose { nav.libraryMenu = null } } }
    // Under the Wheel: Select and the same menu, beside the tabs (Done while choosing).
    if (under) WheelSides(nav, Tab.Library, if (picked != null) Side(Icons.check, tr("Done"), lit = true) { picked = null } else Side(Icons.selectAll, tr("Select")) { picked = emptySet() }.takeIf { pickable },
        menu?.let { m -> Side(Icons.dots, tr("More options")) { m() } }, on = libraryPart(nav) == LibraryPart.Mine)
    // What a remote was on is gone with the first title put in, or the last taken out: on what is there now.
    if (wide && store.platform.keys) { var had by remember { mutableStateOf(Triple(nav.shelfUnder, at, list.isEmpty())) }; LaunchedEffect(nav.shelfUnder, at, list.isEmpty()) { val now = Triple(nav.shelfUnder, at, list.isEmpty()); if (now.first == had.first && now != had) { kotlinx.coroutines.delay(80); nav.entry.take() }; had = now } }
    Column(if (under) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearOfTop().padding(top = 28.dp)) {
        // The shelves as words, the one open bright over a line of the accent and saying how many it holds: All, the categories (their marks in
        // their colours, as people missed them), Completed once there is any, the trackers, the collections. Updates and Bookmarks are keys above ([UpdatesAndBookmarks]).
        val shelves: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
            if (own == null && !hidesMain) item(key = " all") { ShelfWord(tr("All"), onAll, Modifier.leftFrom(nav, "shelf $ALL_SHELF", menu = true), count = all.size, onLong = if (mineHere.none { !it.away }) null else ({ nav.leftFrom = "shelf $ALL_SHELF"; plainShelfSheet(store, nav, ALL_SHELF, tr("All")) })) { nav.shelf = null } }
            val byKind = kinds.associateBy { "media:" + it.first.name }; val byTracker = trackers.associateBy { "tracker:" + it.id }; val byId = mineHere.associateBy { it.id }
            for (id in ids) item(key = if (id == DONE_SHELF || id == BOOKS_SHELF || id == LOOSE_SHELF) " $id" else id) {
                val c = byId[id]; val t = byTracker[id]; val k = byKind[id]
                when {
                    c != null -> ShelfWord(c.label, shown?.id == c.id, Modifier.leftFrom(nav, "shelf " + c.id, menu = true), count = c.items.count { store.opensHere(it) && ofOwn(it) }, onLong = { nav.leftFrom = "shelf " + c.id; collectionSheet(store, nav, c) }) { nav.shelf = c.id }
                    t != null -> ShelfWord(t.label, on?.first == t, Modifier.leftFrom(nav, "shelf $id", menu = true), onLong = { nav.leftFrom = "shelf $id"; plainShelfSheet(store, nav, id, t.label) }) { if (on?.first == t) lists.pull(true) else { nav.shelf = id; lists.pull() } }
                    k != null -> { val (m, titles) = k; ShelfWord(m.label, on == null && kind == m, Modifier.leftFrom(nav, "shelf " + m.name, menu = true), count = titles.size, mark = m, onLong = { if (titles.isNotEmpty()) { nav.leftFrom = "shelf " + m.name; categorySheet(store, nav, m, titles, if (own == null) id else mainShelf(own).takeIf { mineHere.any { c -> !c.away } }) } }) {
                        // A TV's own category, open already: pressed, another is chosen (Streamlah TV had a pill of them here).
                        if (own != null && on == null && shown == null && !elsewhere && store.platform.isTv) { nav.leftFrom = "shelf " + m.name; kindSheet(store, nav) } else nav.shelf = id } }
                    id == LOOSE_SHELF -> ShelfWord(tr("Not in a collection"), atLoose, Modifier.leftFrom(nav, "shelf $id", menu = true), count = loose.size, onLong = { nav.leftFrom = "shelf $id"; plainShelfSheet(store, nav, null, tr("Not in a collection")) }) { nav.shelf = LOOSE_SHELF }
                    id == DONE_SHELF -> ShelfWord(tr("Completed"), atDone, if (atDone && finished.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier.leftFrom(nav, "shelf $id", menu = true), count = finished.size, onLong = { nav.leftFrom = "shelf $id"; plainShelfSheet(store, nav, id, tr("Completed")) }) { nav.shelf = DONE_SHELF }
                    else -> ShelfWord(tr("Your books"), atBooks, if (atBooks && books == 0) Modifier.focusRequester(nav.entry) else Modifier, count = books) { nav.shelf = BOOKS_SHELF }
                }
            }
        }
        if (wide) LibraryTop(nav, under, !planned, either?.takeIf { picked == null }?.let { id -> { grid -> store.pickView(id, grid) } }, menu, shelves)
        else Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.goesWithTop().padding(bottom = 10.dp).fillMaxWidth().mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(start = edge, end = edge), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically, content = shelves) }
        // Offered once, on My list: the ready-made collections that fill themselves, for what there are three or more of.
        if (shown == null && on == null && !store.prefs.fillOffered) {
            val offer = remember(all, mine, store.origins, store.prefs.placed) { readyFills.filter { (code, _) -> mine.none { it.fill == code } }.map { (code, name) -> Triple(code, name, all.count { store.fillOf(it) == code }) }.filter { it.third >= 3 } }
            if (offer.isNotEmpty()) FillOffer(store, offer, Modifier.padding(start = edge, end = edge, bottom = 14.dp))
        }
        if (atDone) return@Column CompletedShelf(nav, finished, edge)
        if (atBooks) return@Column BooksShelf(nav, edge)
        if (on != null) return@Column TrackerShelves(nav, on.first, on.second, on.third, edge)
        // Opened as a planner (Up next, This week), unless All titles was chosen for it.
        if (shown != null && !shown.grid && list.isNotEmpty()) return@Column CollectionPlanner(nav, shown, ofOwn.takeIf { own != null })
        // Nothing here yet: what it is for, and titles to begin with.
        if (list.isEmpty() && picked == null) {
            if (!wide && !under && menu != null) Row(Modifier.padding(start = edge, end = edge)) { Spacer(Modifier.weight(1f)); PlayerKey(Icons.dots, tr("More options"), 36, Ink.ivory, menu) }
            return@Column if (shown != null) CollectionNothing(nav, shown, all.filter { t -> shown.items.none { it.key == t.key } }) { fillSheet(store, nav, shown) } else LibraryNothing(nav, kind)
        }
        // Without the page's name above it (a test's), ··· where the chips end.
        if (!wide && !under && menu != null) Row(Modifier.padding(start = edge, end = edge, bottom = 4.dp)) { Spacer(Modifier.weight(1f)); PlayerKey(Icons.dots, tr("More options"), 36, Ink.ivory, menu) }
        if (planId != null) {
            if (planner) return@Column MyListPlanner(nav, planId, list)
        }
        // A phone's Planner | All titles, the posters' order beside it (where there is manga or novels, their own tools below have it).
        if (!wide && picked == null) (shown?.id ?: planId)?.let { id ->
            val sort = store.prefs.librarySort.takeIf { it in watchSorts } ?: LibrarySort.Saved
            ViewRow(true, { store.pickView(id, it) }, sort.label.takeIf { !reading }, { watchSheet(store, nav) }.takeIf { !reading })
        }
        // Where it holds manga or novels: Update, what it shows only, and its order, as Mihon's library has them; pulled down, it is updated.
        val arranged = if (!reading) watchSorted(list, store.prefs.librarySort) else arrangedLibrary(store, list)
        if (reading) LibraryTools(nav, list, onAll, edge, own, arranged.size)
        picked?.let { p -> PickBar(store, nav, shown, onAll, arranged, p, { picked = it }, Modifier.padding(start = edge, end = edge, top = 4.dp, bottom = 4.dp)) }
        fun toggle(t: Title) { picked = picked?.let { if (t.key in it) it - t.key else it + t.key } }
        val (pulls, pullMark) = rememberPull(store.updating != null) { if (reading) store.scope.launch { store.updateLibrary(true, list.takeIf { !onAll }, own) } }
        if (list.isEmpty()) Empty(if (shown != null) tr("Titles you save to {1} show up here.", shown.label) else tr("Titles you save show up here."), Modifier.padding(start = edge, end = edge, top = 8.dp))
        else if (arranged.isEmpty()) Txt(tr("Nothing here matches what you chose to show"), type.body, Modifier.padding(start = edge, end = edge, top = 12.dp), 3)
        // As many across as fit (three at least on a phone), each widened to fill the row: no gap beside them.
        else BoxWithConstraints(Modifier.fillMaxWidth()) { val across = !reading && Shapes.most(arranged); val (cols, w) = filling(maxWidth - edge * 2, gridCard(), across, if (wide) 1 else if (across) 2 else 3)
        Margins(14.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            // Put in another order, or narrowed, it starts at its top: kept where it was, the grid would go after the poster that
            // was first, wherever the new order put it, and the same order looked different each time (Discord: "Sorting manga is not correct").
            val order = store.prefs.librarySort to LibraryOnly.entries.map(store.prefs::narrowed)
            var was by remember { mutableStateOf(order) }
            LaunchedEffect(order) { if (order != was) { was = order; barred.scrollToItem(0) } }
            LazyVerticalGrid(GridCells.Fixed(cols), Modifier.then(if (reading) pulls else Modifier).scrollBar(barred), barred, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            // Choosing, a poster pressed or held is chosen or let go; otherwise held, its Select begins choosing with it.
            itemsIndexed(arranged, key = { _, t -> t.key }) { at, t -> val chosen = picked?.let { t.key in it }
                CompositionLocalProvider(LocalPick provides (if (picked == null) { x: Title -> picked = setOf(x.key) } else null)) {
                PosterCard(t, w, (if (t === arranged[0]) Modifier.focusRequester(nav.entry) else Modifier).leftFrom(nav, "poster " + t.key).then(if (wide && !reading && picked == null && at < cols * .6f) Modifier.focusProperties { up = nav.shelvesAt } else Modifier), done = store.done(t) != null, tall = cardTall(across), whole = !reading,
                    badge = if (t.forReading) store.unread(t).takeIf { it > 0 }?.toString() else null, marks = false, chosen = chosen,
                    onLong = if (chosen != null) ({ toggle(t) }) else null) { if (chosen != null) toggle(t) else { nav.leftFrom = "poster " + t.key; nav.push(Screen.DetailsOf(t)) } } } }
        } }; pullMark() }
    }
}

/** In a kind's Home (categories on), the kind whose Library this is: it holds that kind's alone (GitHub issues 29, 43). Null with One Home for everything, or one Library for all of them ([Orders.oneLibrary]). */
internal fun libraryOwn(store: Store): Media? = store.prefs.mediaNow.takeIf { store.prefs.categories && !store.prefs.orders.oneLibrary }

/** The orders a shelf of films and shows can be in: those of [LibrarySort] that aren't about reading. */
val watchSorts = listOf(LibrarySort.Saved, LibrarySort.First, LibrarySort.Name, LibrarySort.Year)

/** [list] (newest saved first) in [sort]'s order, where that is one of [watchSorts]. */
fun watchSorted(list: List<Title>, sort: LibrarySort) = if (sort in watchSorts) arrangeLibrary(list, sort, emptySet(), { 0 }, { false }, { false }, { 0L }, { 0L }) else list

/** Their order chosen. */
private fun watchSheet(store: Store, nav: Nav) {
    nav.sheet = Sheet(tr("Order"), null, watchSorts.map { o -> o.label to { store.setPrefs { it.copy(librarySort = o) } } }, chosen = watchSorts.indexOf(store.prefs.librarySort).coerceAtLeast(0))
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
    BoxWithConstraints(Modifier.fillMaxWidth()) { val across = Shapes.most(remember(shown) { shown.take(12).map { it.title } }); val (cols, w) = filling(maxWidth - edge * 2, gridCard(), across, if (wide) 1 else if (across) 2 else 3)
    Margins(14.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); LazyVerticalGrid(GridCells.Fixed(cols), Modifier.scrollBar(barred), barred, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        items(shown, key = { it.title.key }) { x ->
            val day = dayText(localDay(x.at))
            val note = if (x.film) day else listOf(counted(x.episodes, "episode"), day).joinToString("  ·  ")
            val badge = listOfNotNull(if (x.airing) tr("Up to date") else null, if (x.times > 1) tr("{1}×", x.times) else null).joinToString("  ·  ").ifEmpty { null }
            PosterCard(x.title, w, if (x === shown[0]) Modifier.focusRequester(nav.entry) else Modifier, note = note, badge = badge, done = true, marks = false, tall = cardTall(across), whole = true) { nav.push(Screen.DetailsOf(x.title)) }
        }
    } } }
}

/** Everything saved that opens here: My list and every collection, a title once. What All and the switch's My list count. */
internal fun libraryAll(store: Store) = (store.saved.library + store.saved.collections.flatMap { it.items }).distinctBy { it.key }.filter(store::opensHere)

/** A collection's own: rename it, or delete it (asked first). Its chip held, or its strip's buttons. */
/** A shelf's Hide: it leaves the Library's shelves, and its titles All ([hideShelf]). */
private fun hideShelfDoing(store: Store, nav: Nav, id: String) = Doing(tr("Hide this shelf"), Icons.viewOff, 2) { hideShelf(store, nav, id) }
/** Completed's or a tracker's, held: hidden, or all the shelves put in order. */
internal fun plainShelfSheet(store: Store, nav: Nav, /** Null where it can't be hidden. */ id: String?, name: String) {
    nav.sheet = menuOf(name, null, listOf(id?.let { hideShelfDoing(store, nav, it) }, Doing(tr("Shelves of the Library"), Icons.lines, 2) { nav.libraryShelves = true }), art = signArt(Icons.library))
}
private fun collectionSheet(store: Store, nav: Nav, c: OwnList) {
    nav.sheet = menuOf(c.label, counted(c.items.size, "title"), listOf(Doing(tr("Rename"), Icons.edit, 2) { nav.naming = Naming(c.id) }, hideDoing(store, c), hideShelfDoing(store, nav, c.id), Doing(tr("Shelves of the Library"), Icons.lines, 2) { nav.libraryShelves = true }, Doing(tr("Delete"), Icons.bin, danger = true) { deleteCollection(store, nav, c) }), art = titlesArt(c.items.filter(store::opensHere)))
}
private fun hideDoing(store: Store, c: OwnList) = Doing(hideWord(c), if (c.hidden) Icons.view else Icons.viewOff, 2) { toggleHidden(store, c) }

private fun deleteCollection(store: Store, nav: Nav, c: OwnList) {
    fun gone(titles: Boolean) { if (nav.shelf == c.id) nav.shelf = null; store.deleteCollection(c.id, titles) }
    // Its titles stay in My list, or go with it (all of a backup's category at once): those in another collection stay there.
    nav.sheet = Sheet(tr("Delete {1}?", c.label), if (c.items.isEmpty()) null else tr("Its titles can stay in My list, or go with it and leave Keep watching too. Those in another collection stay there."),
        listOf(tr("Keep it") to {}) + (if (c.items.isEmpty()) listOf(tr("Delete it") to { gone(false) }) else listOf(tr("Delete it, keep its titles") to { gone(false) }, tr("Delete it and its titles") to { gone(true) })))
}

/** A category of My list held: all of it taken out at once (asked first). Those in a collection stay there. */
/** Another category's Library, chosen here; Home's own choice leads Home. */
private fun kindSheet(store: Store, nav: Nav) {
    val all = store.prefs.mediaPill(); if (all.size < 2) return
    nav.sheet = Sheet(tr("Categories"), null, all.map { m -> m.label to { nav.shelf = null; store.useMedia(m) } }, chosen = all.indexOf(store.prefs.mediaNow))
}

private fun categorySheet(store: Store, nav: Nav, k: Media, titles: List<Title>, /** What hides it, where it can be. */ hides: String?) {
    nav.sheet = menuOf(k.label, counted(titles.size, "title"), listOf(hides?.let { hideShelfDoing(store, nav, it) }, Doing(tr("Shelves of the Library"), Icons.lines, 2) { nav.libraryShelves = true }, Doing(tr("Remove all from My list"), Icons.bin, danger = true) {
        nav.sheet = Sheet(tr("Remove {1} from My list?", counted(titles.size, "title")), tr("They leave Keep watching too. Those in a collection stay there."), listOf(tr("Keep them") to {}, tr("Remove them") to { store.unsave(titles); store.leaveWatching(titles) }))
    }), art = titlesArt(titles))
}

/** A thin line between kinds of chips. */
@Composable
internal fun Parting() = Box(Modifier.size(1.dp, 22.dp).background(Ink.line))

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
            val away = chosen.filter { store.canMove(it) }
            if (store.sources.size > 1) Button(tr("Move to another source"), Icons.elsewhere, enabled = away.isNotEmpty()) { set(null); nav.moveTitles(store, null, away) }
            if (store.space != null) Button(tr("Move out of this space"), Icons.unlock, enabled = n > 0) {
                nav.sheet = Sheet(tr("Move {1} out of this space?", counted(n, "title")), tr("They show in your library again, here and on your other devices."), listOf(tr("Keep them") to {}, tr("Move them out") to { store.bringOut(chosen); set(null) }))
            }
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
    val wide = LocalWide.current
    // On a wide screen the switch is at the chips' end, one line for both.
    if (choose || grid || wide && planned) Row(verticalAlignment = Alignment.CenterVertically) { if (choose || grid) Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.weight(1f).mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(start = edge, end = edge, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (choose) items(kinds, key = { "k$it" }) { k -> Chip(tr(k), k == kind) { go(k, null) } }
        if (grid) {
            if (choose) item(key = " line") { Parting() }
            items(shelves, key = { "s" + it.name }) { s -> Chip(s.label(kind == "Manga"), s == shelf, count = ofKind.count { it.shelf == s }) { go(kind, s) } }
        }
    } } else Spacer(Modifier.weight(1f))
        if (wide && planned) PlanSwitch(grid, Modifier.padding(start = 12.dp, end = edge, bottom = if (choose || grid) 14.dp else 4.dp)) { store.showMyGrid(plan, it) }
    }
    if (planned && !wide && grid) ViewRow(true, { store.showMyGrid(plan, it) }, null, null)
    if (!grid) return TrackerPlanner(nav, t)
    val busy = t in lists.busy
    // Pulled down, or its chip pressed again: asked now.
    val (pulls, pullMark) = rememberPull(busy) { lists.pull(true) }
    if (shown.isEmpty()) Txt(if (busy) tr("One moment") else if (t in lists.failed) tr("{1} can't be reached", t.label) else tr("Nothing is on your {1} lists yet.", t.label), type.body, Modifier.padding(horizontal = edge), 3)
    else BoxWithConstraints(Modifier.fillMaxWidth()) { val (cols, w) = filling(maxWidth - edge * 2, gridCard(), false, if (LocalWide.current) 1 else 3)
    Margins(14.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); LazyVerticalGrid(GridCells.Fixed(cols), Modifier.then(pulls).scrollBar(barred), barred, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        items(shown, key = { it.title.key }) { x ->
            PosterCard(x.title, w, if (x === shown[0]) Modifier.focusRequester(nav.entry) else Modifier, progress = if (x.total != null && x.seen != null && x.shelf != OnList.Completed) (x.seen.toFloat() / x.total).coerceIn(0f, 1f) else null,
                note = x.line, keep = x.title.explored, tracked = t to x, marks = false) { nav.openListed(store, x.title) }
        }
    } }; pullMark() }
}
