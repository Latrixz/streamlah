package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** The library's Updates ([Nav.shelf]): the new chapters its update found. */
const val UPDATES_SHELF = "updates"

/** What a collection's Hide from All says, as it is now. */
internal fun hideWord(c: OwnList) = if (c.hidden) tr("Show in All") else tr("Hide from All")
/** What pressing it does: a closed eye hides the collection from All, an open one shows it there again. */
internal fun hideIcon(c: OwnList) = if (c.hidden) Icons.view else Icons.viewOff
/** Pressed: hidden from All or shown there again, and said, as from inside the collection nothing else changes (Discord: "the eye does nothing"). */
internal fun toggleHidden(store: Store, c: OwnList) {
    store.setHidden(c.id, !c.hidden)
    store.notice = if (c.hidden) tr("Its titles show in All again") else tr("Hidden from All: its titles show only here")
}

/** New chapters found of what is saved, not read yet: Updates' count. */
internal fun newUnread(store: Store, /** A kind's Library's: its titles only. */ kind: Media? = null): Int {
    val saved = libraryAll(store).filter { kind == null || store.prefs.mediaOfTitleAlways(it, store.source(it.source)) == kind }.associateBy { it.key }
    return store.chapterLog.news.count { n -> saved[n.key]?.let { store.marks(it)[n.id] != 1f } == true }
}

/** [list] in the person's order, narrowed to what they chose to see only ([Prefs.librarySort], [Prefs.libraryOnly]). */
internal fun arrangedLibrary(store: Store, list: List<Title>): List<Title> {
    val p = store.prefs
    if (p.librarySort == LibrarySort.Saved && p.libraryOnly.isEmpty()) return list
    val last = store.saved.history.associate { it.title.key to it.at }
    val kept = if (LibraryOnly.Downloaded in p.libraryOnly) store.downloads.all.filter { it.state == Saved2.Done }.map { it.title.key }.toHashSet() else emptySet()
    return arrangeLibrary(list, p.librarySort, p.libraryOnly, store::unread, { it.key in kept }, { last[it.key] != null || store.marks(it).isNotEmpty() },
        { last[it.key] ?: 0L }, { store.shelved(it)?.latestAt ?: 0L })
}

/** A chapter opened in its reader, the others asked for there. */
internal fun readNew(nav: Nav, t: Title, e: Episode) =
    nav.push(if (t.type == NovelParts.KIND) Screen.Novel(t, listOf(e), 0, partial = true) else Screen.Read(t, listOf(e), 0, 0, partial = true))

/** Update now, and while it goes how far it is, pressed to stop it: [list] alone, or the whole library (of one [kind]) where it is null. */
@Composable
internal fun UpdateChip(list: List<Title>?, modifier: Modifier = Modifier, kind: Media? = null) {
    val store = LocalStore.current
    val going = store.updating
    Chip(going?.let { (a, b) -> tr("Stop updating ({1} of {2})", a, b) } ?: tr("Update now"), false, modifier, icon = if (going == null) Icons.refresh else Icons.close) {
        if (going == null) store.scope.launch { store.updateLibrary(true, list, kind) } else store.stopUpdate()
    }
}

/** The collections that hold manga or novels: those whose update can be turned off. */
internal fun updatable(store: Store) = store.saved.collections.filter { c -> c.items.any { it.forReading } }
/** How many of them update, of how many, those in no collection among them. */
internal fun updatedCount(store: Store): String { val all = updatable(store); return tr("{1} of {2}", all.count { it.updates } + (if (store.prefs.orders.updateLoose) 1 else 0), all.size + 1) }

/** Which collections update, beside Update now: only where there are any. */
@Composable
internal fun WhichUpdateChip(nav: Nav) {
    if (updatable(LocalStore.current).isNotEmpty()) Chip(tr("Collections to update"), false, after = Icons.down) { nav.whichUpdate = true }
}

/** Which collections are asked for new chapters when the whole library is (Shadow Monarch: "which list to update, which to don't"). */
@Composable
fun BoxScope.WhichUpdatePanel(nav: Nav, slide: Modifier) {
    val store = LocalStore.current
    fun close() { if (nav.whichUpdate != null) { nav.whichUpdate = null; nav.closedSheet++ } }
    val first = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    val all = updatable(store); val loose = store.prefs.orders.updateLoose
    val placed = remember(store.saved.collections) { store.saved.collections.flatMapTo(HashSet()) { c -> c.items.map { it.key } } }
    val alone = remember(store.saved.library, placed) { store.saved.library.count { it.forReading && it.key !in placed } }
    Panel(::close, slide, nav.whichUpdate != null) {
        MenuHead(null, tr("Collections to update"), null, Modifier.padding(horizontal = 24.dp), signArt(Icons.refresh, Hue.pink))
        Txt(tr("Everything in a ticked collection is checked for new chapters. Update now inside a collection always checks it."), LocalType.current.small, Modifier.padding(horizontal = 24.dp), 6)
        LazyColumn(Modifier.weight(1f, fill = false).padding(horizontal = 24.dp)) { item { MenuCard(
            listOf(MenuRow(tr("Titles in no collection"), note = counted(alone, "title"), tick = loose, focus = first) { store.setPrefs { p -> p.copy(orders = p.orders.copy(updateLoose = !loose)) } }) +
                all.map { c -> MenuRow(c.label, note = counted(c.items.count { it.forReading }, "title"), tick = c.updates) { store.setUpdates(setOf(c.id), !c.updates) } }) } }
        // Only one of many: none, then that one.
        val every = loose && all.all { it.updates }
        Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp)) {
            Button(if (every) tr("Select none") else tr("Select all"), modifier = Modifier.fillMaxWidth()) { store.setPrefs { p -> p.copy(orders = p.orders.copy(updateLoose = !every)) }; store.setUpdates(all.mapTo(HashSet()) { it.id }, !every) }
            Button(tr("Done"), null, Look.Primary, Modifier.fillMaxWidth()) { close() }
        }
    }
}

/** When the library was last updated, quietly. */
@Composable
internal fun UpdatedWhen(modifier: Modifier = Modifier) {
    val store = LocalStore.current
    val at = store.chapterLog.at
    if (at > 0 && store.updating == null) Txt(tr("Last updated {1}", ago(store.platform.now() - at)), LocalType.current.small, modifier, 1)
}

/**
 * Above a shelf that holds manga or novels, in one row a remote goes along: Update (this shelf, or the whole library from All),
 * Unread, Downloaded and Started (each narrowing it, together), and its order.
 */
@Composable
internal fun LibraryTools(nav: Nav, list: List<Title>, whole: Boolean, edge: Dp, /** All of one kind's Library: that kind alone is updated. */ kind: Media? = null) {
    val store = LocalStore.current
    val p = store.prefs
    Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(start = edge, end = edge, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        item(key = "update") { UpdateChip(list.takeIf { !whole }, kind = kind) }
        if (whole) item(key = "which") { WhichUpdateChip(nav) }
        item(key = "line") { Parting() }
        items(LibraryOnly.entries, key = { "only" + it.name }) { o ->
            Chip(o.label, o in p.libraryOnly) { store.setPrefs { it.copy(libraryOnly = if (o in it.libraryOnly) it.libraryOnly - o else it.libraryOnly + o) } }
        }
        item(key = "order") {
            Chip(p.librarySort.label, false, after = Icons.down) {
                nav.sheet = Sheet(tr("Order"), null, LibrarySort.entries.map { o -> o.label to { store.setPrefs { it.copy(librarySort = o) } } }, chosen = p.librarySort.ordinal)
            }
        }
        item(key = "when") { UpdatedWhen(Modifier.padding(start = 4.dp)) }
    } }
}

/** How many of a collection's new chapters its planner shows; the rest are in Updates (its See all). */
const val PLANNED_NEWS = 8

/**
 * A planner's New chapters, for a collection of manga and novels ([titles]): Update for them alone and when the library was last
 * updated, then the chapters the update found of them, the newest first, as Updates has them (pressed, one opens in its reader).
 */
@Composable
internal fun PlannedChapters(nav: Nav, titles: List<Title>, edge: Dp) {
    val store = LocalStore.current; val type = LocalType.current
    val ours = remember(titles) { titles.associateBy { it.key } }
    val news = remember(store.chapterLog.news, ours) { store.chapterLog.news.mapNotNull { n -> ours[n.key]?.let { it to n } }.take(PLANNED_NEWS) }
    // By the day they were found, as Updates has them. A wide screen's are cards in a row ([WidePlanner]).
    Column(Modifier.padding(horizontal = edge), Arrangement.spacedBy(6.dp)) {
        Row(Modifier.padding(bottom = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Box(Modifier.weight(1f)) { UpdatedWhen() }; UpdateChip(titles) }
        if (news.isEmpty()) Txt(tr("No new chapters yet"), type.body, Modifier.padding(vertical = 4.dp), 2)
        for ((day, some) in news.groupBy { localDay(it.second.at) }) {
            Txt(dayText(day), type.small.copy(fontSize = 13.sp), Modifier.padding(top = 8.dp, bottom = 2.dp))
            for ((t, n) in some) key(lineKey(n)) { NewChapterLine(nav, t, n, Modifier, null, {}) {} }
        }
    }
}

/**
 * Updates, as Mihon's: the new chapters the library's update found of what is saved, the newest first, by the day they were
 * found. Pressed, one opens in its reader; its key downloads it. Read ones are dimmed. Pulled down, the library is updated.
 * Select (or a line held) chooses many at once, a day's heading all of that day's, to be marked read or not read or downloaded
 * together (Discord, anandver: bulk selecting as read).
 */
@Composable
internal fun UpdatesShelf(nav: Nav, edge: Dp, /** A kind's Library's: its titles' chapters only (manga's in Manga, novels' in Novels). */ kind: Media? = null) {
    val store = LocalStore.current; val type = LocalType.current
    val saved = remember(store.saved.library, store.saved.collections, kind) { libraryAll(store).filter { kind == null || store.prefs.mediaOfTitleAlways(it, store.source(it.source)) == kind }.associateBy { it.key } }
    val news = remember(store.chapterLog.news, saved) { store.chapterLog.news.mapNotNull { n -> saved[n.key]?.let { it to n } } }
    // The chapters chosen, by their lines' keys; null when not choosing. Back stops it.
    var picked by remember { mutableStateOf<Set<String>?>(null) }
    store.platform.BackHandler(picked != null) { picked = null }
    if (news.isEmpty()) return UpdatesNothing(nav, saved.values.filter { it.forReading }, kind)
    // Along where they don't all fit (a phone, a long language).
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = edge, end = edge, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        UpdateChip(null, Modifier, kind)
        if (picked == null) Chip(tr("Select"), false, icon = Icons.check) { picked = emptySet() }
        WhichUpdateChip(nav)
        UpdatedWhen()
    }
    picked?.let { p -> ChapterPickBar(store, news, p, { picked = it }, Modifier.padding(start = edge, end = edge, top = 4.dp, bottom = 4.dp)) }
    fun toggle(keys: Collection<String>) { picked = picked?.let { if (keys.all { k -> k in it }) it - keys.toSet() else it + keys } }
    val (pulls, pullMark) = rememberPull(store.updating != null) { store.scope.launch { store.updateLibrary(true, kind = kind) } }
    val days = remember(news) { news.groupBy { localDay(it.second.at) }.toList() }
    Box(Modifier.fillMaxSize()) {
        Margins(14.dp, 70.dp) { val listState = rememberLazyListState(); LazyColumn(Modifier.then(pulls).scrollBar(listState), listState, contentPadding = PaddingValues(edge, 6.dp, edge, 110.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((day, some) in days) {
                // Choosing, a day's heading chooses all its chapters, or lets them go.
                item(key = "d$day") { val keys = some.map { (_, n) -> lineKey(n) }
                    val all = picked?.let { p -> keys.all { it in p } }
                    Row(Modifier.padding(top = 12.dp, bottom = 4.dp).then(if (all != null) Modifier.pressable(10.dp) { toggle(keys) } else Modifier), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        if (all != null) PickMark(all, 22.dp)
                        Txt(dayText(day), type.label)
                    } }
                items(some, key = { (_, n) -> lineKey(n) }) { (t, n) -> val chosen = picked?.let { lineKey(n) in it }
                    NewChapterLine(nav, t, n, if (n === news[0].second) Modifier.focusRequester(nav.entry) else Modifier, chosen,
                        { if (picked == null) picked = setOf(lineKey(n)) else toggle(listOf(lineKey(n))) }) { toggle(listOf(lineKey(n))) } }
            }
        } }
        pullMark()
    }
}

/** Updates with no new chapters: found by themselves or by Update now, or, with nothing saved to read, the way to something. */
@Composable
private fun UpdatesNothing(nav: Nav, saved: List<Title>, kind: Media?) {
    val store = LocalStore.current; val going = store.updating
    PhoneScroll(nav) {
        if (saved.isEmpty()) EmptyPage(Icons.bell, tr("Nothing to follow yet"), tr("Save a manga or novel, and its new chapters come here."), emptyList()) {
            Ivory(tr("Find something"), Icons.search, Modifier.focusRequester(nav.entry)) { findSomething(nav) }
        } else EmptyPage(Icons.bell, tr("No new chapters yet"), if (store.prefs.libraryEvery == 0) tr("Press Update now to check the manga and novels you save for new chapters.")
            else tr("The manga and novels you save are checked for new chapters by themselves. Press Update now to check at once."), saved) {
            Ivory(going?.let { (a, b) -> tr("Stop updating ({1} of {2})", a, b) } ?: tr("Update now"), if (going == null) Icons.refresh else Icons.close, Modifier.focusRequester(nav.entry)) {
                if (going == null) store.scope.launch { store.updateLibrary(true, kind = kind) } else store.stopUpdate()
            }
            if (updatable(store).isNotEmpty()) Button(tr("Collections to update")) { nav.whichUpdate = true }
            UpdatedWhen(Modifier.align(Alignment.CenterVertically))
        }
    }
}

/** A new chapter's line, by its title and chapter. */
private fun lineKey(n: NewChapter) = n.key + "|" + n.id

/** Being chosen: a tick on a round where it is, an empty round where it isn't. */
@Composable
internal fun PickMark(chosen: Boolean, size: Dp) =
    Box(Modifier.size(size).semantics { selected = chosen }.background(if (chosen) Ink.pandan else Color(0x33000000), CircleShape)
        .border(2.dp, if (chosen) Ink.pandan else Ink.ivory.copy(alpha = .7f), CircleShape), Alignment.Center) {
        if (chosen) Icon(Icons.check, size * .6f, Ink.on)
    }

/**
 * Choosing chapters in Updates: how many are chosen, all or none, and what is done with them at once — marked read or not read,
 * or downloaded (those not kept yet). A remote comes up to it from the lines.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ChapterPickBar(store: Store, news: List<Pair<Title, NewChapter>>, picked: Set<String>, set: (Set<String>?) -> Unit, modifier: Modifier) {
    val type = LocalType.current
    val chosen = news.filter { lineKey(it.second) in picked }; val n = chosen.size
    val every = n == news.size
    fun read(t: Title, c: NewChapter) = store.marks(t)[c.id] == 1f
    val unread = chosen.filter { (t, c) -> !read(t, c) }; val done = chosen.filter { (t, c) -> read(t, c) }
    val fetch = chosen.filter { (t, c) -> store.downloads.of(t, c.data)?.state.let { it == null || it == Saved2.Failed } }
    fun each(these: List<Pair<Title, NewChapter>>, act: (Title, List<Episode>) -> Unit) = these.groupBy({ it.first.key }).values.forEach { l -> act(l[0].first, l.map { it.second.episode }) }
    Column(modifier.widthIn(max = 900.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(start = 6.dp, end = 8.dp, top = 6.dp, bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            PlayerKey(Icons.close, tr("Cancel"), 40, Ink.ivory) { set(null) }
            Txt(if (n == 0) tr("Choose chapters") else tr("{1} selected", n), type.label, Modifier.weight(1f), 2)
            Button(if (every) tr("Select none") else tr("Select all")) { set(if (every) emptySet() else news.map { lineKey(it.second) }.toSet()) }
        }
        FlowRow(Modifier.padding(start = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(tr("Mark as read"), Icons.check, enabled = unread.isNotEmpty()) { each(unread) { t, e -> store.setWatched(t, e, true) }; set(null) }
            Button(tr("Mark as not read"), enabled = done.isNotEmpty()) { each(done) { t, e -> store.setWatched(t, e, false) }; set(null) }
            Button(tr("Download"), Icons.download, enabled = fetch.isNotEmpty()) {
                each(fetch) { t, e -> store.downloads.add(t, e, false, t.poster, store.prefs.downloadSize) }; set(null)
            }
        }
    }
}

/**
 * One new chapter: its title's poster and name, the chapter, and its download (a tick once kept). Being [chosen] (null when not
 * choosing): a round mark in its download's place, pressed chosen or let go; held, it starts choosing ([onLong]).
 */
@Composable
private fun NewChapterLine(nav: Nav, t: Title, n: NewChapter, modifier: Modifier, chosen: Boolean?, onLong: () -> Unit, toggle: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val e = n.episode
    // Read ones dimmed, with a tick.
    val read = store.marks(t)[n.id] == 1f
    val kept = store.downloads.of(t, n.data)
    val dim = if (read) .5f else 1f
    Row(Modifier.widthIn(max = 900.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Row(modifier.weight(1f).pressable(14.dp, onLong = onLong) { if (chosen != null) toggle() else readNew(nav, t, e) }
            .background(if (chosen == true) Ink.pandan.copy(alpha = .16f) else Ink.raised, RoundedCornerShape(14.dp))
            .then(if (chosen == true) Modifier.border(2.dp, Ink.pandan, RoundedCornerShape(14.dp)) else Modifier).padding(8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Poster(t, 40.dp, 58.dp, radius = 8.dp)
            Column(Modifier.weight(1f)) {
                Txt(t.name, type.label.copy(color = Ink.ivory.copy(alpha = dim)), maxLines = 1)
                Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                if (read) Icon(Icons.check, 13.dp, Ink.pandan.copy(alpha = .8f))
                Txt(e.label, type.small.copy(color = Ink.ivory.copy(alpha = .7f * dim)), maxLines = 1)
            }
            }
            if (chosen != null) PickMark(chosen, 26.dp)
        }
        if (chosen == null) when (kept?.state) {
            Saved2.Done -> Box(Modifier.size(40.dp), Alignment.Center) { Icon(Icons.check, 20.dp, Ink.pandan) }
            null, Saved2.Failed -> PlayerKey(Icons.download, tr("Download"), 40, Ink.ivory) { store.downloads.add(t, listOf(e), false, t.poster, store.prefs.downloadSize) }
            else -> Box(Modifier.size(40.dp), Alignment.Center) { Icon(Icons.download, 20.dp, Ink.ivory.copy(alpha = .4f)) }
        }
    }
}
