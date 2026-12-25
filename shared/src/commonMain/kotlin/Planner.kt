package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * A collection opened as a planner (the Library's Planner, beside All titles): Up next, its titles in the person's order,
 * each where it was left; then This week, the days around today and each one's new episodes of them (Airing.kt).
 */

/** Planner or All titles: how a collection opens, as it was last chosen ([OwnList.grid]), the one lit as a chosen chip is. */
@Composable
fun PlanSwitch(c: OwnList, modifier: Modifier = Modifier) { val store = LocalStore.current; PlanSwitch(c.grid, modifier) { store.showGrid(c.id, it) } }

/** Planner or All titles, [grid] the one lit; [pick] the other. */
@Composable
fun PlanSwitch(grid: Boolean, modifier: Modifier = Modifier, pick: (Boolean) -> Unit) =
    SlidingChoice(listOf(tr("Planner"), tr("All titles")), if (grid) 1 else 0, modifier, ground = Ink.line) { pick(it == 1) }

/** Mostly manga or novels: its cards are tall covers, as Keep reading's on their Home are, and its row is Next to read. */
fun readsMostly(titles: List<Title>) = titles.isNotEmpty() && titles.count { it.read } * 2 > titles.size

/** Next to watch, or Next to read where [reading]. */
fun nextWord(reading: Boolean) = if (reading) tr("Next to read") else tr("Next to watch")

/** How many of Next to watch its row shows: the rest are on its own page ([PlanAllScreen]), from "+N more" or See all. */
const val ROW_MOST = 20

/** A planner's Next to watch: its titles in order, how a new order is kept ([arrange], none where it isn't the person's), what takes one out where [removable]. */
@Immutable class NextOf(val name: String, val titles: List<Title>, val arrange: ((List<String>) -> Unit)?, val remove: Pair<String, (Title) -> Unit>?, val removable: (Title) -> Boolean,
    val note: ((Title) -> String?)? = null, val open: ((Title) -> Unit)? = null,
    /** The sort it is kept in (null: the person's own order), and choosing another; none for a tracker's, which keeps the tracker's. */
    val sort: PlanSort? = null, val sortBy: ((PlanSort?) -> Unit)? = null)

/** My list's titles for its planner [id]: All's (everything saved), or a category's. */
fun myPlanTitles(store: Store, id: String): List<Title> {
    val kind = id.substringAfter("$MY_PLAN:", "").takeIf { it.isNotEmpty() }?.let { Media.of(it) } ?: return libraryAll(store)
    // As the Library's chip of it: what is saved of it, in My list or a collection, but those hidden from All.
    return outOfHidden(libraryAll(store), store.saved.collections).filter { store.prefs.mediaOfTitleAlways(it, store.source(it.source)) == kind }
}

/** Next to watch of planner [id]: a collection's, My list's ([shown] its titles, where known) or a tracker's; null for one that is gone. */
@Composable
fun rememberNextOf(nav: Nav, id: String, shown: List<Title>? = null, /** A collection's titles kept to these (a kind's Library's). */ only: ((Title) -> Boolean)? = null): NextOf? {
    val store = LocalStore.current
    if (id.startsWith("tracker:")) {
        val t = Tracker.entries.firstOrNull { it.id == id.removePrefix("tracker:") } ?: return null
        val all = store.trackers.lists.all[t].orEmpty()
        val next = remember(all) { trackerNext(all) }
        val lines = remember(next) { next.associate { it.title.key to it.line } }
        // Held, one is taken off the tracker's list (asked first where what was watched goes with it).
        val off = tr("Remove from {1}", t.label) to { x: Title -> next.firstOrNull { it.title.key == x.key }?.let { nav.offTracker(store, t, it) }; Unit }
        return remember(next) { NextOf(t.label, next.map { it.title }, null, off, { x -> next.any { it.title.key == x.key && it.ref != null } }, { lines[it.key] }, { nav.openListed(store, it) }) }
    }
    if (isPlan(id)) {
        val titles = shown ?: remember(store.saved.library, store.saved.collections, store.prefs.placed, id) { myPlanTitles(store, id) }
        val plan = store.myPlan(id)
        val next = remember(titles, plan.order, plan.sort, store.saved.history, store.saved.marks, if (plan.sort != null) store.airing else null, if (plan.sort != null) store.episodeTotals else null) {
            val done = { t: Title -> store.marks(t).values.any { it >= 1f } }
            if (plan.sort == null) myNext(titles, plan.order, store::progress, done) else planSorted(myOpen(titles, store::progress, done).asReversed(), plan.sort, plan.order, store.planFacts())
        }
        val mine = remember(store.saved.library) { store.saved.library.map { it.key }.toHashSet() }
        val name = id.substringAfter("$MY_PLAN:", "").takeIf { it.isNotEmpty() }?.let { Media.of(it)?.label } ?: tr("My list")
        return NextOf(name, next, { l -> store.arrangeMine(id, l) }, (tr("Remove from {1}", tr("My list")) to { t: Title -> store.toggleSaved(t) }).takeIf { mine.isNotEmpty() }, { it.key in mine },
            sort = PlanSort.of(plan.sort), sortBy = { s -> store.sortPlan(id, s, next) })
    }
    val c = store.saved.collections.firstOrNull { it.id == id } ?: return null
    val titles = remember(c, store.saved.history, store.saved.marks, if (c.sort != null) store.airing else null, if (c.sort != null) store.episodeTotals else null) {
        if (c.sort == null) c.planned.filter(store::opensHere) else planSorted(c.items.asReversed().filter(store::opensHere), c.sort, c.order, store.planFacts())
    }.let { l -> if (only == null) l else l.filter(only) }
    return NextOf(c.label, titles, { l -> store.arrangeIn(c.id, l) }, tr("Remove from {1}", c.label) to { t -> store.toggleIn(c.id, t) }, { true },
        sort = PlanSort.of(c.sort), sortBy = { s -> store.sortPlan(c.id, s, titles) })
}

/** [c] as a planner: Up next, then This week. */
@Composable
fun CollectionPlanner(nav: Nav, c: OwnList, edge: Dp, /** In a kind's Library, its titles of that kind only. */ only: ((Title) -> Boolean)? = null) {
    val store = LocalStore.current
    val next = rememberNextOf(nav, c.id, only = only) ?: return
    val titles = next.titles
    val left = remember(titles, store.saved.history, store.saved.marks) { titles.count { t -> store.progress(t) != null || store.marks(t).values.none { it >= 1f } } }
    Planner(nav, c.id, next, titles, edge, top = c.goal?.let { g -> { GoalCard(nav, c.id, g, left, edge, readsMostly(titles)) } }) { nav.addingTo = c.id }
}

/** How a collection's goal stands: this week's episodes against it, and the titles left before the day to finish by. Opens the goal to change it. */
@Composable
private fun GoalCard(nav: Nav, id: String, g: Goal, left: Int, edge: Dp, /** Manga and novels: chapters, read. */ reads: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current
    val today = store.thisDay()
    Column(Modifier.padding(horizontal = edge).padding(bottom = 22.dp).widthIn(max = 900.dp).fillMaxWidth().pressable(16.dp) { nav.goalFor = id }
        .background(Ink.raised, RoundedCornerShape(16.dp)).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        if (g.perWeek > 0) {
            val seen = g.seenIn(mondayOf(today)); val behind = goalBehind(g, today)
            val (word, hue) = when { seen >= g.perWeek -> tr("Done for this week") to Ink.pandan; behind == 0 -> tr("On track") to Ink.pandan; else -> tr("{1} to catch up", behind) to Color(0xFFFF8A3D) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                HueTile(Icons.fire, Color(0xFFFF8A3D), 32.dp)
                Column(Modifier.weight(1f)) {
                    Txt(if (reads) tr("This week: {1} of {2} chapters", seen, g.perWeek) else tr("This week: {1} of {2} episodes", seen, g.perWeek), type.label, maxLines = 2)
                    Txt(word, type.small.copy(color = hue, fontWeight = FontWeight.Bold), Modifier.padding(top = 2.dp), 2)
                }
            }
            Box(Modifier.fillMaxWidth().height(6.dp).background(Ink.line, RoundedCornerShape(3.dp))) {
                if (seen > 0) Box(Modifier.fillMaxWidth((seen.toFloat() / g.perWeek).coerceAtMost(1f)).fillMaxHeight().background(Ink.pandan, RoundedCornerShape(3.dp)))
            }
        }
        if (g.by > 0) {
            val days = (g.by - today).toInt()
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                HueTile(Icons.clock, Ink.pandan, 32.dp)
                Column(Modifier.weight(1f)) {
                    Txt(if (reads) tr("Read it all by {1}", dayText(g.by.toInt())) else tr("Watch it all by {1}", dayText(g.by.toInt())), type.label, maxLines = 2)
                    Txt(when { left == 0 -> if (reads) tr("All read") else tr("All watched"); days < 0 -> tr("The day has passed, {1} left", counted(left, "title")); else -> tr("{1} left, {2} to go", counted(left, "title"), counted(days + 1, "day")) },
                        type.small, Modifier.padding(top = 2.dp), 2)
                }
            }
        }
    }
}

/**
 * My list's All, or a category of it ([shown], [id] [MY_PLAN] or "$MY_PLAN:<Media>"), as a planner: what is partway or not started, in the person's order;
 * the week of every show in it. Adding is a search; one saved to My list alone goes from it.
 */
@Composable
fun MyListPlanner(nav: Nav, id: String, shown: List<Title>, edge: Dp) {
    val store = LocalStore.current
    val next = rememberNextOf(nav, id, shown) ?: return
    // All's week has the trackers' shows too, each once.
    val lists = store.trackers.lists.all
    val week = remember(shown, lists, id) { if (id == MY_PLAN) withTracked(shown, lists.values) else shown }
    Planner(nav, id, next, week, edge) { nav.stack.clear(); nav.searchHere = false; nav.searchExplore = false; nav.tab = Tab.Search }
}

/** A tracker's list as a planner: what is being watched, then what is planned, in the tracker's order (moved there, not here); the week of those and of what is on hold. */
@Composable
fun TrackerPlanner(nav: Nav, t: Tracker, edge: Dp) {
    val store = LocalStore.current
    val next = rememberNextOf(nav, "tracker:" + t.id) ?: return
    val all = store.trackers.lists.all[t].orEmpty()
    val week = remember(all) { withTracked(emptyList(), listOf(all)) }
    Planner(nav, "tracker:" + t.id, next, week, edge, order = tr("In {1}'s order", t.label), add = null)
}

/** Next to watch ([next]: held, dragged or moved as Home's Live TV row is, its first [ROW_MOST] here and all on its own page), then This week (of [week]'s shows); the last card adds. */
@Composable
private fun Planner(nav: Nav, id: String, next: NextOf, week: List<Title>, edge: Dp, /** A word on its order where it isn't the person's (a tracker's); theirs says nothing until one is held. */ order: String? = null, top: (@Composable () -> Unit)? = null, add: (() -> Unit)?) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val titles = remember(week) { week.filter(::airs) }
    // The days' episodes: those not asked today are asked as the planner opens.
    LaunchedEffect(id, titles.size) { store.airingSoon(titles) }
    // Today, again at midnight should the page stay open.
    var now by remember { mutableLongStateOf(store.platform.now()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = store.platform.now() } }
    val thisDay = (now + zoneOffsetMs(now)).floorDiv(DAY_MS)
    val days = remember(titles, store.airing, thisDay) { week(titles, store.airing, thisDay - 1, thisDay + 5) }
    val reading = remember(next.titles) { readsMostly(next.titles) }
    // Manga and novels: pulled down, their new chapters are looked for, as in Updates.
    val (pulls, pullMark) = rememberPull(store.updating != null) { store.scope.launch { store.updateLibrary(true, next.titles) } }
    Box(Modifier.fillMaxSize()) {
    Margins(14.dp, 70.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().then(if (reading) pulls else Modifier).scrollBar(barred), barred, contentPadding = PaddingValues(top = 14.dp, bottom = 110.dp)) {
        if (top != null) item(key = " top") { top() }
        item(key = " up next") {
            // See all: every one on a page of their own, to arrange anywhere in it.
            Heading(nextWord(reading), order ?: next.sort?.let { tr("Sort: {1}", it.label) }, edge, see = { nav.push(Screen.PlanAll(id)) }.takeIf { next.titles.size > 1 })
            UpNext(nav, id, next, edge, add)
        }
        // Manga and novels have no episodes due: their new chapters in place of the week (a week too, for shows among them).
        if (reading) item(key = " chapters") {
            Heading(tr("New chapters"), null, edge, Modifier.padding(top = 26.dp), see = { nav.shelf = UPDATES_SHELF })
            PlannedChapters(nav, next.titles, edge)
        }
        if (!reading || titles.isNotEmpty()) item(key = " week") {
            Heading(tr("This week"), null, edge, Modifier.padding(top = 26.dp))
            val any = days.any { it.second.isNotEmpty() }
            if (!any) Txt(if (store.airingBusy) tr("Looking for this week's episodes") else tr("Nothing new is due this week"), type.body, Modifier.padding(horizontal = edge, vertical = 4.dp), 2)
            else if (wide) WeekColumns(nav, days, thisDay, now, edge) else WeekList(nav, days, thisDay, now, edge)
        }
    } }
    if (reading) pullMark()
    }
}

/**
 * Next to watch's sort ([PlanSort]): the person's own order or one kept sorted, chosen from a sheet (a remote goes through it as any).
 * Chosen again, the order starts over; the person's own keeps the order as it shows now.
 */
@Composable
private fun SortChip(nav: Nav, next: NextOf, modifier: Modifier = Modifier) {
    val go = next.sortBy ?: return
    val all = listOf<PlanSort?>(null) + PlanSort.entries
    Chip(tr("Sort: {1}", next.sort?.label ?: tr("Your own order")), false, modifier) {
        nav.sheet = Sheet(tr("Sort"), null, all.map { s -> (s?.label ?: tr("Your own order")) to { go(s) } }, all.indexOf(next.sort))
    }
}

/** A part's name, and a word on it: beside it where there is room, under it on a phone (a long language's is whole there). */
@Composable
private fun Heading(text: String, note: String?, edge: Dp, modifier: Modifier = Modifier, see: (() -> Unit)? = null) {
    val type = LocalType.current
    @Composable fun See() = see?.let { go -> Row(Modifier.pressable(16.dp, onClick = go).padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Txt(tr("See all"), type.small); Icon(Icons.forward, 14.dp, Ink.mute) } }
    if (LocalWide.current) Row(modifier.padding(start = edge, end = edge, bottom = 10.dp), Arrangement.spacedBy(10.dp), Alignment.Bottom) {
        Txt(text, type.row)
        if (note != null) Txt(note, type.small, Modifier.weight(1f).padding(bottom = 1.dp)) else Spacer(Modifier.weight(1f))
        See()
    } else Row(modifier.padding(start = edge, end = edge, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt(text, type.row)
            if (note != null) Txt(note, type.small, Modifier.padding(top = 2.dp), 2)
        }
        See()
    }
}

/** The collection's titles in order, each numbered and where it was left; the last card adds more. */
@Composable
private fun UpNext(nav: Nav, id: String, next: NextOf, edge: Dp, add: (() -> Unit)?) {
    val store = LocalStore.current; val wide = LocalWide.current; val type = LocalType.current
    val all = next.titles
    // Manga and novels as tall covers, Keep reading's size on their Home; else five or so across a computer's window, smaller than Home's, so This week shows too.
    val tall = remember(all) { readsMostly(all) }
    val w = if (tall) cardWidth(true) else if (store.platform.hasWindow && wide) 230.dp else if (wide) 200.dp else 190.dp
    val h = if (tall) w * 1.5f else w * .5625f
    val arrange = next.arrange; val remove = next.remove; val removable = next.removable; val note = next.note; val open = next.open
    // Its first ones; the rest are on its own page.
    val titles = all.take(ROW_MOST); val more = all.size - titles.size
    val drag = rememberLazyListState()
    // Held, the row is arranged as Home's Live TV row is (Arrange.kt): dragged into place, or moved by the arrows or a remote's Left and Right.
    // Those past the row keep their places after it.
    val arr = rememberRowArranging(drag, w, 14.dp, { titles.map { it.key } }) { l -> arrange?.invoke(l + all.drop(ROW_MOST).map { it.key }) }
    val moving = arr.moving
    val shown = arr.shown(titles) { it.key }
    fun details(t: Title) = open?.invoke(t) ?: nav.push(Screen.DetailsOf(t))
    fun held(t: Title, i: Int) { if (arrange != null) arr.hold(t.key) else upNextSheet(nav, store, titles, i, remove?.takeIf { removable(t) }, open) }
    fun pressed(t: Title) { if (moving == null) playNext(nav, store, t, open) else if (t.key == moving) arr.done() else arr.moving = t.key }
    // Arranging: Details and Remove for the one held, and Done, on a line of their own (a phone's narrow row keeps Done in reach).
    titles.firstOrNull { it.key == moving }?.let { t ->
        HeldBar(t, wide, edge, { arr.done(); details(t) }, remove?.takeIf { removable(t) }?.let { (word, go) -> word to { arr.without(t.key); go(t) } }) { arr.done() }
        Txt(tr("Drag it into place, or use the arrows"), type.small, Modifier.padding(start = edge, end = edge, bottom = 6.dp), 2)
    }
    Margins(edge, edge) { LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = edge, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(shown, key = { _, t -> t.key }) { i, t ->
            val p = store.progress(t)
            // A remote comes into the planner on the first.
            val first = if (i == 0 && moving == null) Modifier.focusRequester(nav.entry) else Modifier
            Box((if (arrange != null) arranged(arr, t.key, titles) else Modifier).width(w)) {
                if (p != null) WatchCard(p, w, 0, first, onFocus = {}, onLong = { held(t, i) }, posters = tall) { pressed(t) }
                else Column(first.width(w)) {
                    Box(Modifier.pressable(store.prefs.corners.dp.dp + 2.dp, onLong = { held(t, i) }, grows = true) { pressed(t) }) {
                        Poster(t, w, h, radius = store.prefs.corners.dp.dp + 2.dp)
                    }
                    Txt(t.name, type.small.copy(color = Ink.ivory), Modifier.padding(top = 9.dp), if (tall) 2 else 1)
                    Txt(note?.invoke(t) ?: tr("Not started"), type.small, Modifier.padding(top = 1.dp))
                }
                // Its place in the order: the first lit in the accent.
                Box(Modifier.padding(8.dp).size(24.dp).background(if (i == 0) Ink.pandan else androidx.compose.ui.graphics.Color.Black.copy(alpha = .7f), RoundedCornerShape(8.dp)), Alignment.Center) {
                    Txt((i + 1).toString(), type.small.copy(color = if (i == 0) Ink.on else androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Black, fontSize = 12.sp))
                }
                // Over the picture's middle: the arrows that move it.
                ArrangeArrows(arr, t.key, -(20.dp))
            }
        }
        if (more > 0 && moving == null) item(key = " more") { MoreCard(w, h, more) { nav.push(Screen.PlanAll(id)) } }
        if (add != null && moving == null) item(key = " add") { AddCard(w, h, if (titles.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier, add) }
    } }
}

/** Over Next to watch while [t] is held: its Episodes and details and its Remove (marks alone on a phone), going along where there isn't room, and Done always in reach. */
@Composable
private fun HeldBar(t: Title, wide: Boolean, edge: Dp, details: () -> Unit, remove: Pair<String, () -> Unit>?, done: () -> Unit) {
    val round = RoundedCornerShape(18.dp)
    Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Row(Modifier.weight(1f).scrollsAcross(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (wide) Button(detailsWord(t), Icons.info, onClick = details) else Box(Modifier.pressable(18.dp, onClick = details).size(36.dp).background(Ink.raised, round), Alignment.Center) { Icon(Icons.info, 16.dp) }
            remove?.let { (word, go) -> if (wide) Button(word, Icons.bin, Look.Danger, onClick = go) else Box(Modifier.pressable(18.dp, onClick = go).size(36.dp).background(Ink.raised, round), Alignment.Center) { Icon(Icons.bin, 16.dp, Ink.chili) } }
        }
        Button(tr("Done"), Icons.check, Look.Primary, onClick = done)
    }
}

/** "+34 more": the rest of Next to watch, on its own page; the size of a card's picture. */
@Composable
private fun MoreCard(w: Dp, h: Dp, n: Int, onClick: () -> Unit) {
    val type = LocalType.current
    Column(Modifier.width(w).height(h).pressable(14.dp, onClick = onClick).background(Ink.raised, RoundedCornerShape(14.dp)), Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Txt(tr("+{1} more", n), type.row)
        Txt(tr("See all"), type.small)
    }
}

/** "+ Add titles": drawn with a dashed line, as something to add, the size of a card's picture. */
@Composable
private fun AddCard(w: Dp, h: Dp, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current; val dash = Ink.ivory.copy(alpha = .3f)
    Column(modifier.width(w).height(h).pressable(14.dp, onClick = onClick).drawBehind {
        val s = 1.dp.toPx()
        drawRoundRect(dash, topLeft = androidx.compose.ui.geometry.Offset(s / 2, s / 2), size = androidx.compose.ui.geometry.Size(size.width - s, size.height - s), cornerRadius = CornerRadius(14.dp.toPx()),
            style = Stroke(s, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
    }, Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Icon(Icons.plus, 18.dp, Ink.mute)
        Txt(tr("Add titles"), type.small)
    }
}

/** Pressed: on from where it was left, or (not started, or caught up) its page ([open], a tracker's, finds it). */
private fun playNext(nav: Nav, store: Store, t: Title, open: ((Title) -> Unit)? = null) {
    val p = store.progress(t)
    if (p != null && !p.caughtUp) nav.push(resume(p)) else open?.invoke(t) ?: nav.push(Screen.DetailsOf(t))
}

/** Held, where the row isn't arranged here (a tracker's, in its order): play it or its page, or out of the list. */
private fun upNextSheet(nav: Nav, store: Store, titles: List<Title>, i: Int, remove: Pair<String, (Title) -> Unit>?, open: ((Title) -> Unit)? = null) {
    val t = titles[i]; val p = store.progress(t)
    val where = p?.let { place(it.season, it.number) }
    val go = if (p != null && !p.caughtUp) (if (p.positionMs > 0) where?.let { tr("Resume {1}", it) } ?: tr("Resume") else where?.let { tr("Play {1}", it) } ?: tr("Play")) to { playNext(nav, store, t, open) } else null
    val all = listOfNotNull(
        go?.let { it to Look.Primary },
        (detailsWord(t) to { open?.invoke(t) ?: nav.push(Screen.DetailsOf(t)) }) to (if (go == null) Look.Primary else Look.Plain),
        remove?.let { (word, go) -> (word to { go(t) }) to Look.Danger },
    )
    nav.sheet = Sheet(t.name, where, all.map { it.first }, watched = p, looks = { all[it].second })
}

/** Mon to Sun, short, as the week's columns are headed. */
internal fun dayWord(day: Long) = when (weekday(day)) { 0 -> tr("Mon"); 1 -> tr("Tue"); 2 -> tr("Wed"); 3 -> tr("Thu"); 4 -> tr("Fri"); 5 -> tr("Sat"); else -> tr("Sun") }

/** An episode as a day lists it: which, and when (an hour where AniList says one), or that it is out. */
private fun dueLine(d: DueEpisode, now: Long): String {
    // A first season goes without saying: E10, not S1 E10.
    val which = place(d.aired.season?.takeIf { it > 1 }, d.aired.episode).orEmpty() + (d.until?.let { "–$it" } ?: "")
    val at = d.aired.at + zoneOffsetMs(d.aired.at)
    val mins = at.mod(DAY_MS) / 60_000L
    val time = "${mins / 60}:${(mins % 60).toString().padStart(2, '0')}"
    return when { d.aired.out(now) -> tr("{1} · Out now", which); d.aired.timed -> "$which · $time"; else -> which }
}

/** A computer's or TV's week: a column a day, today lit, each episode a line that opens its title. */
@Composable
private fun WeekColumns(nav: Nav, days: List<Pair<Long, List<DueEpisode>>>, thisDay: Long, now: Long, edge: Dp) {
    val type = LocalType.current
    Row(Modifier.padding(horizontal = edge).widthIn(max = 1100.dp).fillMaxWidth().height(IntrinsicSize.Min).focusGroup(), Arrangement.spacedBy(8.dp)) {
        for ((day, dues) in days) {
            val lit = day == thisDay
            Column(Modifier.weight(1f).fillMaxHeight().heightIn(min = 150.dp).background(if (lit) Ink.pandan.copy(alpha = .08f) else Ink.raised, RoundedCornerShape(14.dp))
                .then(if (lit) Modifier.border(1.dp, Ink.pandan.copy(alpha = .4f), RoundedCornerShape(14.dp)) else Modifier).padding(8.dp), Arrangement.spacedBy(6.dp)) {
                Txt(capitals(if (lit) tr("Today") else dayWord(day)), type.small.copy(color = if (lit) Ink.pandan else Ink.mute, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = .8.sp))
                Txt(today(day * DAY_MS)[2].toString(), type.row.copy(fontSize = 21.sp), Modifier.padding(bottom = 4.dp))
                if (dues.isEmpty()) Txt(tr("Nothing new"), type.small.copy(color = Ink.mute.copy(alpha = .6f), fontSize = 11.sp), maxLines = 2)
                for (d in dues) DueChip(nav, d, now, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun DueChip(nav: Nav, d: DueEpisode, now: Long, modifier: Modifier) {
    val type = LocalType.current; val out = d.aired.out(now)
    Row(modifier.pressable(10.dp) { nav.push(Screen.DetailsOf(d.title)) }.background(Ink.line, RoundedCornerShape(10.dp)).padding(6.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Poster(d.title, 22.dp, 33.dp, radius = 5.dp)
        Column(Modifier.weight(1f)) {
            Txt(d.title.name, type.small.copy(color = Ink.ivory, fontSize = 11.5.sp), maxLines = 2)
            Txt(dueLine(d, now), type.small.copy(color = if (out) Ink.pandan else Ink.mute, fontSize = 10.5.sp), maxLines = 2)
        }
    }
}

/** A phone's week: the days that have episodes, each headed, a line each. */
@Composable
private fun WeekList(nav: Nav, days: List<Pair<Long, List<DueEpisode>>>, thisDay: Long, now: Long, edge: Dp) {
    val type = LocalType.current
    Column(Modifier.padding(horizontal = edge).focusGroup()) {
        for ((day, dues) in days) {
            if (dues.isEmpty()) continue
            val lit = day == thisDay
            val date = tr("{1} {2}", dayWord(day), today(day * DAY_MS)[2])
            Txt(capitals(if (lit) tr("Today") + " · " + date else date), type.small.copy(color = if (lit) Ink.pandan else Ink.mute, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = .8.sp), Modifier.padding(top = 14.dp, bottom = 6.dp))
            for (d in dues) Row(Modifier.fillMaxWidth().pressable(10.dp) { nav.push(Screen.DetailsOf(d.title)) }.padding(vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Poster(d.title, 30.dp, 45.dp, radius = 6.dp)
                Column(Modifier.weight(1f)) {
                    Txt(d.title.name, type.label)
                    Txt(dueLine(d, now), type.small.copy(color = if (d.aired.out(now)) Ink.pandan else Ink.mute))
                }
            }
        }
    }
}

/**
 * Next to watch in full (from its row's See all or "+34 more"): every one in order, numbered, as a grid. Held, one is dragged anywhere in it,
 * up, down or along (Arrange.kt), the page going up or down under it at its top and bottom; a remote moves it with all four arrows. A tracker's
 * stays in the tracker's order.
 */
@Composable
fun PlanAllScreen(s: Screen.PlanAll, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val next = rememberNextOf(nav, s.id) ?: return LaunchedEffect(Unit) { nav.leave(s) }
    val all = next.titles; val arrange = next.arrange; val remove = next.remove
    val edge = if (wide) 56.dp else 20.dp
    val tall = remember(all) { readsMostly(all) }
    val first = remember { FocusRequester() }; val sortAt = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BackKey(nav)
            Column(Modifier.weight(1f)) {
                Txt(nextWord(tall), type.title, maxLines = 1)
                Txt(next.name, type.small, Modifier.padding(top = 3.dp), 1)
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val (cols, w) = filling(maxWidth - edge * 2, if (tall) cardWidth() else if (store.platform.hasWindow && wide) 240.dp else if (wide) 200.dp else 150.dp, 14.dp, if (tall && !wide) 3 else 2)
            val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            val arr = rememberGridArranging(grid, cols, w, 14.dp, 20.dp, { all.map { it.key } }) { arrange?.invoke(it) }
            val moving = arr.moving
            val shown = arr.shown(all) { it.key }
            fun details(t: Title) = next.open?.invoke(t) ?: nav.push(Screen.DetailsOf(t))
            fun pressed(t: Title) { if (moving == null) playNext(nav, store, t, next.open) else if (t.key == moving) arr.done() else arr.moving = t.key }
            Column {
                val held = all.firstOrNull { it.key == moving }
                if (held != null) {
                    HeldBar(held, wide, edge, { arr.done(); details(held) }, remove?.takeIf { next.removable(held) }?.let { (word, go) -> word to { arr.without(held.key); go(held) } }) { arr.done() }
                    Txt(tr("Drag it anywhere, or use the arrows"), type.small, Modifier.padding(start = edge, end = edge, bottom = 6.dp), 2)
                } else Row(Modifier.padding(start = edge, end = edge, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Txt(if (arrange == null) tr("In {1}'s order", next.name) else if (next.sort != null) tr("Kept sorted: hold one to move it") else tr("Your order: hold one to move it"), type.small, Modifier.weight(1f), 2)
                    SortChip(nav, next, Modifier.focusRequester(sortAt))
                }
                Margins(14.dp, 70.dp) { LazyVerticalGrid(GridCells.Fixed(cols), Modifier.scrollBar(grid).focusGroup(), grid, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    gridItemsIndexed(shown, key = { _, t -> t.key }) { i, t ->
                        val p = store.progress(t)
                        // A remote's Up from the first line: to Sort, above it.
                        val mark = (if (i == 0 && moving == null) Modifier.focusRequester(first) else Modifier).then(if (i < cols && moving == null && next.sortBy != null) Modifier.focusProperties { up = sortAt } else Modifier)
                        fun held() { if (arrange != null) arr.hold(t.key) else nav.push(Screen.DetailsOf(t)) }
                        Box((if (arrange != null) arranged(arr, t.key, all) else Modifier).width(w)) {
                            if (p != null) WatchCard(p, w, 0, mark, onFocus = {}, onLong = { held() }, posters = tall) { pressed(t) }
                            else Column(mark.width(w)) {
                                Box(Modifier.pressable(store.prefs.corners.dp.dp + 2.dp, onLong = { held() }, grows = true) { pressed(t) }) { Poster(t, w, if (tall) w * 1.5f else w * .5625f, radius = store.prefs.corners.dp.dp + 2.dp) }
                                Txt(t.name, type.small.copy(color = Ink.ivory), Modifier.padding(top = 9.dp), 1)
                                Txt(next.note?.invoke(t) ?: tr("Not started"), type.small, Modifier.padding(top = 1.dp), 1)
                            }
                            Box(Modifier.padding(8.dp).size(24.dp).background(if (i == 0) Ink.pandan else Color.Black.copy(alpha = .7f), RoundedCornerShape(8.dp)), Alignment.Center) {
                                Txt((i + 1).toString(), type.small.copy(color = if (i == 0) Ink.on else Color.White, fontWeight = FontWeight.Black, fontSize = 12.sp))
                            }
                            ArrangeArrows(arr, t.key, -(20.dp))
                        }
                    }
                } }
            }
        }
    }
}
