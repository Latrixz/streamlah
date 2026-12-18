package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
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
internal fun newUnread(store: Store): Int {
    val saved = libraryAll(store).associateBy { it.key }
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

/** Update now (how far it is while it goes): [list] alone, or the whole library where it is null. */
@Composable
private fun UpdateChip(list: List<Title>?, modifier: Modifier = Modifier) {
    val store = LocalStore.current
    val going = store.updating
    Chip(going?.let { (a, b) -> tr("Updating {1} of {2}", a, b) } ?: tr("Update now"), false, modifier, icon = Icons.refresh) {
        if (going == null) store.scope.launch { store.updateLibrary(true, list) }
    }
}

/** When the library was last updated, quietly. */
@Composable
private fun UpdatedWhen(modifier: Modifier = Modifier) {
    val store = LocalStore.current
    val at = store.chapterLog.at
    if (at > 0 && store.updating == null) Txt(tr("Last updated {1}", ago(store.platform.now() - at)), LocalType.current.small, modifier, 1)
}

/**
 * Above a shelf that holds manga or novels, in one row a remote goes along: Update (this shelf, or the whole library from All),
 * Unread, Downloaded and Started (each narrowing it, together), and its order.
 */
@Composable
internal fun LibraryTools(nav: Nav, list: List<Title>, whole: Boolean, edge: Dp) {
    val store = LocalStore.current
    val p = store.prefs
    Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(start = edge, end = edge, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        item(key = "update") { UpdateChip(list.takeIf { !whole }) }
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

/**
 * Updates, as Mihon's: the new chapters the library's update found of what is saved, the newest first, by the day they were
 * found. Pressed, one opens in its reader; its key downloads it. Read ones are dimmed. Pulled down, the library is updated.
 */
@Composable
internal fun UpdatesShelf(nav: Nav, edge: Dp) {
    val store = LocalStore.current; val type = LocalType.current
    val saved = remember(store.saved.library, store.saved.collections) { libraryAll(store).associateBy { it.key } }
    val news = remember(store.chapterLog.news, saved) { store.chapterLog.news.mapNotNull { n -> saved[n.key]?.let { it to n } } }
    Row(Modifier.padding(start = edge, end = edge, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        UpdateChip(null, if (news.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier)
        UpdatedWhen()
    }
    if (news.isEmpty()) return Row(Modifier.padding(start = edge, end = edge, top = 8.dp).widthIn(max = 900.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        HueTile(Icons.refresh, Hue.pink, 36.dp)
        Column(Modifier.weight(1f)) {
            Txt(tr("No new chapters yet"), type.label, maxLines = 3)
            Txt(if (store.prefs.libraryEvery == 0) tr("Press Update now to check the manga and novels you save for new chapters.")
                else tr("The manga and novels you save are checked for new chapters by themselves. Press Update now to check at once."), type.small, Modifier.padding(top = 3.dp), 4)
        }
    }
    val (pulls, pullMark) = rememberPull(store.updating != null) { store.scope.launch { store.updateLibrary(true) } }
    val days = remember(news) { news.groupBy { localDay(it.second.at) }.toList() }
    Box(Modifier.fillMaxSize()) {
        Margins(14.dp, 70.dp) { val listState = rememberLazyListState(); LazyColumn(Modifier.then(pulls).scrollBar(listState), listState, contentPadding = PaddingValues(edge, 6.dp, edge, 110.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((day, some) in days) {
                item(key = "d$day") { Txt(dayText(day), type.label, Modifier.padding(top = 12.dp, bottom = 4.dp)) }
                items(some, key = { (_, n) -> n.key + "|" + n.id }) { (t, n) -> NewChapterLine(nav, t, n, if (n === news[0].second) Modifier.focusRequester(nav.entry) else Modifier) }
            }
        } }
        pullMark()
    }
}

/** One new chapter: its title's poster and name, the chapter, and its download (a tick once kept). */
@Composable
private fun NewChapterLine(nav: Nav, t: Title, n: NewChapter, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val e = n.episode
    // Read ones dimmed, with a tick.
    val read = store.marks(t)[n.id] == 1f
    val kept = store.downloads.of(t, n.data)
    val dim = if (read) .5f else 1f
    Row(Modifier.widthIn(max = 900.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Row(modifier.weight(1f).pressable(14.dp) { readNew(nav, t, e) }.background(Ink.raised, RoundedCornerShape(14.dp)).padding(8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Poster(t, 40.dp, 58.dp, radius = 8.dp)
            Column(Modifier.weight(1f)) {
                Txt(t.name, type.label.copy(color = Ink.ivory.copy(alpha = dim)), maxLines = 1)
                Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                if (read) Icon(Icons.check, 13.dp, Ink.pandan.copy(alpha = .8f))
                Txt(e.label, type.small.copy(color = Ink.ivory.copy(alpha = .7f * dim)), maxLines = 1)
            }
            }
        }
        when (kept?.state) {
            Saved2.Done -> Box(Modifier.size(40.dp), Alignment.Center) { Icon(Icons.check, 20.dp, Ink.pandan) }
            null, Saved2.Failed -> PlayerKey(Icons.download, tr("Download"), 40, Ink.ivory) { store.downloads.add(t, listOf(e), false, t.poster, store.prefs.downloadSize) }
            else -> Box(Modifier.size(40.dp), Alignment.Center) { Icon(Icons.download, 20.dp, Ink.ivory.copy(alpha = .4f)) }
        }
    }
}
