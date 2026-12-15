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
    val on = nav.shelf?.takeIf { it.startsWith("tracker:") }?.split(':')?.let { p -> Tracker.entries.firstOrNull { it.id == p.getOrNull(1) }?.takeIf { it in store.trackers.shown }?.let { t -> Triple(t, p.getOrNull(2), p.getOrNull(3)) } }
    // Completed: what the profile finished, films and shows ([Saved.done]).
    val finished = store.completed()
    val atDone = nav.shelf == DONE_SHELF
    val onAll = !atDone && shown == null && on == null && (kind == null || sorted.none { it.first == kind })
    val trackers = store.trackers.shown.keys.sortedBy { it.ordinal }
    Column(if (under) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearOfTop().padding(top = 28.dp)) {
        // One row a remote goes along: All, the categories, the trackers, the collections, a new one; a thin line between each kind of chip.
        Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(start = edge, end = edge, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            item(key = " all") { Chip(tr("All"), onAll, if (onAll && list.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier, count = all.size) { nav.shelf = null } }
            if (sorted.isNotEmpty()) item(key = " line media") { Parting() }
            items(sorted, key = { "media:" + it.first.name }) { (k, titles) -> TileChip(k.label, on == null && kind == k, titles.size, tile = { HueTile(k.icon, k.color, 24.dp) }) { nav.shelf = "media:" + k.name } }
            // What was finished, films and shows: after what is saved, before the trackers' lists.
            item(key = " line done") { Parting() }
            item(key = " done") { TileChip(tr("Completed"), atDone, finished.size, if (atDone && finished.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier, tile = { HueTile(Icons.check, Ink.pandan, 24.dp) }) { nav.shelf = DONE_SHELF } }
            if (trackers.isNotEmpty()) item(key = " line trackers") { Parting() }
            items(trackers, key = { "tracker:" + it.id }) { t -> TileChip(t.label, on?.first == t, null, tile = { Initial(t) }) { if (on?.first == t) lists.pull(true) else { nav.shelf = "tracker:" + t.id; lists.pull() } } }
            item(key = " line mine") { Parting() }
            items(mine, key = { it.id }) { c ->
                Chip(c.label, shown?.id == c.id, if (shown?.id == c.id && list.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier, count = c.items.count(store::opensHere), onLong = { collectionSheet(store, nav, c) }) { nav.shelf = c.id }
            }
            item(key = " new") { NewChip { nav.naming = Naming() } }
        } }
        // Offered once, on My list: the ready-made collections that fill themselves, for what there are three or more of.
        if (shown == null && on == null && !store.prefs.fillOffered) {
            val offer = remember(all, mine, store.origins, store.prefs.placed) { readyFills.filter { (code, _) -> mine.none { it.fill == code } }.map { (code, name) -> Triple(code, name, all.count { store.fillOf(it) == code }) }.filter { it.third >= 3 } }
            if (offer.isNotEmpty()) FillOffer(store, offer, Modifier.padding(start = edge, end = edge, bottom = 14.dp))
        }
        if (atDone) return@Column CompletedShelf(nav, finished, edge)
        if (on != null) return@Column TrackerShelves(nav, on.first, on.second, on.third, edge)
        // A collection chosen: its name, how many, and what holding its chip does, for a mouse and for those who never hold.
        if (shown != null) CollectionStrip(store, nav, shown, list.size, Modifier.padding(start = edge, end = edge, bottom = 4.dp))
        // Opened as a planner (Up next, This week), unless All titles was chosen for it.
        if (shown != null && !shown.grid && list.isNotEmpty()) return@Column CollectionPlanner(nav, shown, edge)
        // My list's All, or a category of it (not Manga, which has no episodes to plan): its posters, or as a planner, the switch where all can see it.
        val planId = when { shown != null || list.isEmpty() -> null; onAll -> MY_PLAN; kind != null && kind != Media.Manga -> "$MY_PLAN:${kind.name}"; else -> null }
        if (planId != null) {
            val grid = store.myPlan(planId).grid
            PlanSwitch(grid, Modifier.padding(start = edge, end = edge, bottom = 4.dp)) { store.showMyGrid(planId, it) }
            if (!grid) return@Column MyListPlanner(nav, planId, list, edge)
        }
        if (list.isEmpty()) Empty(if (shown != null) tr("Titles you save to {1} show up here.", shown.label) else tr("Titles you save show up here."), Modifier.padding(start = edge, end = edge, top = 8.dp))
        // As many across as fit (three at least on a phone), each widened to fill the row: no gap beside them.
        else BoxWithConstraints(Modifier.fillMaxWidth()) { val (cols, w) = filling(maxWidth - edge * 2, cardWidth(), 14.dp, if (wide) 1 else 3)
        Margins(14.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); LazyVerticalGrid(GridCells.Fixed(cols), Modifier.scrollBar(barred), barred, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            items(list, key = { it.key }) { t -> PosterCard(t, w, if (t === list[0]) Modifier.focusRequester(nav.entry) else Modifier, done = store.done(t) != null) { nav.push(Screen.DetailsOf(t)) } }
        } } }
    }
}

/** The library's Completed ([Nav.shelf]). */
const val DONE_SHELF = "done"

/** How Completed is in order ([Prefs.doneSort]). */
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
    val sort = store.prefs.doneSort
    val shown = remember(all, kind, sort) {
        val some = when (kind) { 1 -> all.filter { it.film }; 2 -> all.filter { !it.film }; else -> all }
        when (sort) { DoneSort.Newest -> some; DoneSort.Oldest -> some.asReversed(); DoneSort.Name -> some.sortedBy { it.title.name.lowercase() }; DoneSort.Score -> some.sortedByDescending { it.title.score ?: -1.0 } }
    }
    SlidingChoice(listOf(tr("All"), tr("Films"), tr("Shows")), kind, Modifier.padding(start = edge, end = edge, bottom = 4.dp).then(if (wide) Modifier.width(360.dp) else Modifier.fillMaxWidth()), fill = true) { kind = it }
    // How many, and the order they are in.
    Row(Modifier.padding(start = edge, end = edge, top = 6.dp).then(if (wide) Modifier.width(360.dp) else Modifier.fillMaxWidth()), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Txt(tr("{1} finished", counted(shown.size, "title")), type.small, Modifier.weight(1f, fill = false).padding(end = 12.dp), 1)
        Row(Modifier.pressable(18.dp) {
            nav.sheet = Sheet(tr("Order"), null, DoneSort.entries.map { o -> o.label to { store.setPrefs { it.copy(doneSort = o) } } }, chosen = sort.ordinal)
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

/** The collection chosen: its mark, name and how many, then Rename and Delete. */
@Composable
private fun CollectionStrip(store: Store, nav: Nav, c: OwnList, n: Int, modifier: Modifier) {
    val type = LocalType.current; val wide = LocalWide.current
    Column(modifier) {
    Row(Modifier.widthIn(max = 900.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        HueTile(Icons.library, Ink.pandan, 36.dp)
        Column(Modifier.weight(1f)) {
            Txt(c.label, type.label, maxLines = 1)
            Txt(c.fill?.let { tr("{1}, filling itself with {2}", counted(n, "title"), fillLabel(it)) } ?: counted(n, "title"), type.small, maxLines = 2)
        }
        // On a phone their marks alone, named for those who can't see them; beside a page of room, their words too.
        // Planner or All titles: beside them where there is room, under the strip on a phone.
        if (wide && n > 0) PlanSwitch(c)
        if (wide) {
            Button(tr("Fill it"), Icons.sparkle) { fillSheet(store, nav, c) }
            Button(tr("Goal"), Icons.fire) { nav.goalFor = c.id }
            Button(tr("Rename"), Icons.edit) { nav.naming = Naming(c.id) }
            Button(tr("Delete"), null, Look.Danger) { deleteCollection(store, nav, c) }
        } else {
            PlayerKey(Icons.sparkle, tr("Fill it"), 40, Ink.ivory) { fillSheet(store, nav, c) }
            PlayerKey(Icons.fire, tr("Goal"), 40, if (c.goal != null) Ink.pandan else Ink.ivory) { nav.goalFor = c.id }
            PlayerKey(Icons.edit, tr("Rename"), 40, Ink.ivory) { nav.naming = Naming(c.id) }
            PlayerKey(Icons.bin, tr("Delete"), 40, Ink.chili) { deleteCollection(store, nav, c) }
        }
    }
    if (!wide && n > 0) PlanSwitch(c, Modifier.padding(top = 8.dp))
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
    if (planned) PlanSwitch(grid, Modifier.padding(start = edge, end = edge, bottom = 4.dp)) { store.showMyGrid(plan, it) }
    if (!grid) return TrackerPlanner(nav, t, edge)
    val busy = t in lists.busy
    // Pulled down, or its chip pressed again: asked now.
    val (pulls, pullMark) = rememberPull(busy) { lists.pull(true) }
    if (shown.isEmpty()) Txt(if (busy) tr("One moment") else if (t in lists.failed) tr("{1} can't be reached", t.label) else tr("Nothing is on your {1} lists yet.", t.label), type.body, Modifier.padding(horizontal = edge), 3)
    else BoxWithConstraints(Modifier.fillMaxWidth()) { val (cols, w) = filling(maxWidth - edge * 2, cardWidth(), 14.dp, if (LocalWide.current) 1 else 3)
    Margins(14.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); LazyVerticalGrid(GridCells.Fixed(cols), Modifier.then(pulls).scrollBar(barred), barred, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        items(shown, key = { it.title.key }) { x ->
            PosterCard(x.title, w, if (x === shown[0]) Modifier.focusRequester(nav.entry) else Modifier, progress = if (x.total != null && x.seen != null && x.shelf != OnList.Completed) (x.seen.toFloat() / x.total).coerceIn(0f, 1f) else null,
                note = x.line, keep = x.title.explored, tracked = t to x) { nav.openListed(store, x.title) }
        }
    } }; pullMark() }
}
