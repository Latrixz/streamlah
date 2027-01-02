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
            // Manga's and novels' (a phone's): one with chapters still to read isn't done, though its place is long out of Keep reading.
            val reads = id == "$MY_PLAN:Manga" || id == "$MY_PLAN:Novels"
            val done = { t: Title -> store.marks(t).values.any { it >= 1f } && !(reads && store.unread(t) > 0) }
            if (plan.sort == null) myNext(titles, plan.order, store::progress, reads, done) else planSorted(myOpen(titles, store::progress, reads, done).asReversed(), plan.sort, plan.order, store.planFacts())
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
fun ColumnScope.CollectionPlanner(nav: Nav, c: OwnList, /** In a kind's Library, its titles of that kind only. */ only: ((Title) -> Boolean)? = null) {
    val store = LocalStore.current
    val next = rememberNextOf(nav, c.id, only = only) ?: return
    val titles = next.titles
    val left = remember(titles, store.saved.history, store.saved.marks) { titles.count { t -> store.progress(t) != null || store.marks(t).values.none { it >= 1f } } }
    Planner(nav, c.id, next, titles, top = c.goal?.let { g -> { if (LocalWide.current) GoalBit(nav, c.id, g, left, readsMostly(titles)) else GoalLine(nav, c.id, g, left, readsMostly(titles)) } }) { nav.addingTo = c.id }
}

/**
 * My list's All, or a category of it ([shown], [id] [MY_PLAN] or "$MY_PLAN:<Media>"), as a planner: what is partway or not started, in the person's order;
 * the week of every show in it. Adding is a search; one saved to My list alone goes from it.
 */
@Composable
fun ColumnScope.MyListPlanner(nav: Nav, id: String, shown: List<Title>) {
    val store = LocalStore.current
    val next = rememberNextOf(nav, id, shown) ?: return
    // All's week has the trackers' shows too, each once; and every one of them what is watched of it, saved or not.
    val lists = store.trackers.lists.all; val lately = rememberLately()
    val week = remember(shown, lists, id, lately) { withWatched(if (id == MY_PLAN) withTracked(shown, lists.values) else shown, planMedia(id).let { m -> if (m == null) lately else lately.filter { store.kindOf(it) == m } }) }
    Planner(nav, id, next, week) { nav.stack.clear(); nav.searchHere = false; nav.searchExplore = false; nav.tab = Tab.Search }
}

/** A tracker's list as a planner: what is being watched, then what is planned, in the tracker's order (moved there, not here); the week of those and of what is on hold. */
@Composable
fun ColumnScope.TrackerPlanner(nav: Nav, t: Tracker) {
    val store = LocalStore.current
    val next = rememberNextOf(nav, "tracker:" + t.id) ?: return
    val all = store.trackers.lists.all[t].orEmpty()
    val week = remember(all) { withTracked(emptyList(), listOf(all)) }
    Planner(nav, "tracker:" + t.id, next, week, order = tr("In {1}'s order", t.label), add = null)
}

/** Next to watch ([next]), then This week (of [week]'s shows), as this screen has them: a phone's, or a wide one's. [top]: the goal. */
@Composable
private fun ColumnScope.Planner(nav: Nav, id: String, next: NextOf, week: List<Title>, /** A word on its order where it isn't the person's (a tracker's). */ order: String? = null, top: (@Composable () -> Unit)? = null, add: (() -> Unit)?) {
    val store = LocalStore.current; val off = store.prefs.orders.offCalendar
    val shown = remember(week, off) { if (off.isEmpty()) week else week.filter { !store.offCalendar(it) } }
    if (LocalWide.current) WidePlanner(nav, id, next, shown, order, top, add) else PhonePlanner(nav, id, next, shown, order, top, add)
}

/**
 * Next to watch's sort ([PlanSort]): the person's own order or one kept sorted, chosen from a sheet (a remote goes through it as any).
 * Chosen again, the order starts over; the person's own keeps the order as it shows now.
 */
@Composable
private fun SortChip(nav: Nav, next: NextOf, modifier: Modifier = Modifier) {
    if (next.sortBy != null) Chip(tr("Sort: {1}", next.sort?.label ?: tr("Your own order")), false, modifier) { sortSheet(nav, next) }
}

internal fun sortSheet(nav: Nav, next: NextOf) {
    val go = next.sortBy ?: return
    val all = listOf<PlanSort?>(null) + PlanSort.entries
    nav.sheet = Sheet(tr("Sort"), null, all.map { s -> (s?.label ?: tr("Your own order")) to { go(s) } }, all.indexOf(next.sort))
}

/** "See all", at a part's name. */
@Composable
internal fun SeeAll(modifier: Modifier = Modifier, word: String = tr("See all"), onClick: () -> Unit) = Row(modifier.pressable(16.dp, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Txt(word, LocalType.current.small, maxLines = 1); Icon(Icons.forward, 14.dp, Ink.mute) }

/** A part's name, and a word on it: beside it where there is room, under it on a phone (a long language's is whole there). */
@Composable
internal fun Heading(text: String, note: String?, edge: Dp, modifier: Modifier = Modifier, /** What [see] is called, where it isn't See all. */ word: String? = null, see: (() -> Unit)? = null) {
    val type = LocalType.current
    @Composable fun See() = see?.let { SeeAll(word = word ?: tr("See all"), onClick = it) }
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

/** On a phone, what follows the big picture ([after]: how many show above it): whole posters in order, each where it was left; the last card adds more. A wide screen's is [WidePlanner]'s queue. */
@Composable
internal fun UpNext(nav: Nav, id: String, next: NextOf, edge: Dp, add: (() -> Unit)?, after: Int) {
    val store = LocalStore.current; val type = LocalType.current
    val before = remember(next.titles, after) { next.titles.take(after) }
    val all = remember(next.titles, after) { next.titles.drop(after) }
    val w = cardWidth(true); val h = w * 1.5f
    val arrange = next.arrange; val remove = next.remove; val removable = next.removable; val note = next.note; val open = next.open
    // Its first ones; the rest are on its own page.
    val titles = all.take(ROW_MOST); val more = all.size - titles.size
    val drag = rememberLazyListState()
    // Held, the row is arranged as Home's Live TV row is (Arrange.kt): dragged into place, or moved by the arrows or a remote's Left and Right.
    // Those past the row keep their places after it.
    val arr = rememberRowArranging(drag, w, 14.dp, { titles.map { it.key } }) { l -> arrange?.invoke(before.map { it.key } + l + all.drop(ROW_MOST).map { it.key }) }
    val moving = arr.moving
    val shown = arr.shown(titles) { it.key }
    fun details(t: Title) = open?.invoke(t) ?: nav.push(Screen.DetailsOf(t))
    fun held(t: Title, i: Int) { if (arrange != null) arr.hold(t.key) else upNextSheet(nav, store, titles, i, remove?.takeIf { removable(t) }, open) }
    fun pressed(t: Title) { if (moving == null) playNext(nav, store, t, open) else if (t.key == moving) arr.done() else arr.moving = t.key }
    // Arranging: Details and Remove for the one held, and Done, on a line of their own (a phone's narrow row keeps Done in reach).
    titles.firstOrNull { it.key == moving }?.let { t ->
        HeldBar(t, false, edge, { arr.done(); details(t) }, remove?.takeIf { removable(t) }?.let { (word, go) -> word to { arr.without(t.key); go(t) } }) { arr.done() }
        Txt(tr("Drag it into place, or use the arrows"), type.small, Modifier.padding(start = edge, end = edge, bottom = 6.dp), 2)
    }
    Margins(edge, edge) { LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = edge, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(shown, key = { _, t -> t.key }) { i, t ->
            val p = store.progress(t)
            Box((if (arrange != null) arranged(arr, t.key, titles) else Modifier).width(w)) {
                if (p != null) WatchCard(p, w, 0, Modifier, onFocus = {}, onLong = { held(t, i) }, posters = true) { pressed(t) }
                else Column(Modifier.width(w)) {
                    Box(Modifier.pressable(store.prefs.corners.dp.dp + 2.dp, onLong = { held(t, i) }, grows = true) { pressed(t) }) {
                        Poster(t, w, h, radius = store.prefs.corners.dp.dp + 2.dp)
                    }
                    Txt(t.name, type.small.copy(color = Ink.ivory), Modifier.padding(top = 9.dp), 2)
                    Txt(note?.invoke(t) ?: tr("Not started"), type.small, Modifier.padding(top = 1.dp))
                }
                // Over the picture's middle: the arrows that move it.
                ArrangeArrows(arr, t.key, -(20.dp))
            }
        }
        if (more > 0 && moving == null) item(key = " more") { MoreCard(w, h, more) { nav.push(Screen.PlanAll(id)) } }
        if (add != null && moving == null) item(key = " add") { AddCard(w, h, Modifier, add) }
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
internal fun playNext(nav: Nav, store: Store, t: Title, open: ((Title) -> Unit)? = null) {
    val p = store.progress(t)
    if (p != null && !p.caughtUp) nav.push(resume(p)) else open?.invoke(t) ?: nav.push(Screen.DetailsOf(t))
}

/** Held, where the row isn't arranged here (a tracker's, in its order): play it or its page, or out of the list. */
internal fun upNextSheet(nav: Nav, store: Store, titles: List<Title>, i: Int, remove: Pair<String, (Title) -> Unit>?, open: ((Title) -> Unit)? = null) {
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
internal fun dueLine(d: DueEpisode, now: Long): String {
    if (d.title.isFilm) return tr("Film")
    // A first season goes without saying: E10, not S1 E10.
    val which = place(d.aired.season?.takeIf { it > 1 }, d.aired.episode).orEmpty() + (d.until?.let { "–$it" } ?: "")
    val at = d.aired.at + zoneOffsetMs(d.aired.at)
    val mins = at.mod(DAY_MS) / 60_000L
    val time = dayTime(mins)
    return when { d.aired.out(now) -> tr("{1} · Out now", which); d.aired.timed -> "$which · $time"; else -> which }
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
    val tall = remember(all) { !wide || readsMostly(all) }
    val first = remember { FocusRequester() }; val sortAt = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BackKey(nav)
            Column(Modifier.weight(1f)) {
                Txt(if (wide) nextWord(tall) else nextWordOf(store, all), type.title, maxLines = 1)
                Txt(next.name, type.small, Modifier.padding(top = 3.dp), 1)
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val (cols, w) = if (tall) filling(maxWidth - edge * 2, gridCard(), false, if (wide) 2 else 3) else filling(maxWidth - edge * 2, if (store.platform.hasWindow && wide) 240.dp else if (wide) 200.dp else 150.dp, 14.dp, 2)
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
                            if (p != null) WatchCard(p, w, 0, mark, onFocus = {}, onLong = { held() }, posters = tall, placed = true) { pressed(t) }
                            else Column(mark.width(w)) {
                                Box(Modifier.pressable(store.prefs.corners.dp.dp + 2.dp, onLong = { held() }, grows = true) { pressed(t) }) { Poster(t, w, if (tall) w * 1.5f else w * .5625f, radius = store.prefs.corners.dp.dp + 2.dp) }
                                Txt(t.name, type.small.copy(color = Ink.ivory), Modifier.padding(top = 9.dp), 1)
                                Txt(next.note?.invoke(t) ?: tr("Not started"), type.small, Modifier.padding(top = 1.dp), 1)
                            }
                            PlaceMark(i, tall)
                            ArrangeArrows(arr, t.key, -(20.dp))
                        }
                    }
                } }
            }
        }
    }
}
