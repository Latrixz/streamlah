package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/*
 * Import from Mihon, Aniyomi or Kototoro, on a page of its own (as Sync's): what the backup holds first, nothing added yet; then the import, step
 * by step, which goes on when the page is left; then what it did. Outside a private space its NSFW titles have a card of their
 * own: kept, sealed, for the space (its drop box, Space.kt), put in it now with its password, or left out.
 */

enum class MihonPhase { Review, Working, Asking, Done }
/** What becomes of a backup's NSFW titles, outside a private space. */
enum class NsfwWay { Keep, Now, Out }

/** How far an import is, and what it did ([Store.importMihon]). */
class MihonCounts {
    var library by mutableStateOf(false)
    var mine by mutableIntStateOf(0); var lists by mutableIntStateOf(0); var chapters by mutableIntStateOf(0); var bookmarks by mutableIntStateOf(0)
    var opening by mutableStateOf<Pair<Int, Int>?>(null)
    var reading by mutableIntStateOf(0)
    var missing by mutableStateOf<List<String>>(emptyList())
    var done by mutableStateOf(false)
}

/** A Mihon backup on its page: [canKeep], the profile has a private space that can be left things. */
class MihonImport(val plan: Store.MihonPlan, val canKeep: Boolean) {
    var phase by mutableStateOf(MihonPhase.Review)
    var way by mutableStateOf(if (canKeep) NsfwWay.Keep else NsfwWay.Now)
    val counts = MihonCounts()
    /** Inside a private space: its titles that aren't NSFW ([Store.MihonPlan.others]) go into the profile's library, not the space; and how many did. */
    var othersOut by mutableStateOf(true)
    var movedOut by mutableStateOf<Int?>(null)
    /** Its titles of sources that Streamlah can't open ([Store.MihonPlan.closed]) come into the library all the same. */
    var keepClosed by mutableStateOf(true)
    /** Those read or watched there but never saved ([MihonBackup.unsaved]) come too, into Keep reading and Keep watching. */
    var keepUnsaved by mutableStateOf(true)
    /** Its NSFW titles, those only read among them where they come too; null for none. */
    val nsfw get() = plan.nsfw?.let { if (keepUnsaved) it else it.withoutUnsaved() }?.takeIf { it.titles > 0 }
    var installing by mutableStateOf(false)
    var installed by mutableStateOf<List<String>>(emptyList())
    /** NSFW titles kept for the space, put in it now: null until so. */
    var kept by mutableStateOf<Int?>(null)
    var putIn by mutableStateOf<Int?>(null)
    /** Its space's box was shown for "Put them in now". */
    var asked by mutableStateOf(false)
    /** What it did, said whole: as the import said it before it had a page. */
    var said by mutableStateOf("")
}

@Composable
fun MihonImportPage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val m = store.mihon ?: run { LaunchedEffect(Unit) { nav.pop() }; return }
    val p = m.plan; val b = p.backup; val nsfw = remember(m, m.keepUnsaved) { m.nsfw }
    val edge = if (wide) 28.dp else 20.dp
    val first = remember { FocusRequester() }
    val list = rememberLazyListState()
    FirstFocus(first, m.phase)
    // "Put them in now": the private space's box, as everywhere; closed, the titles go in as it opens, or are kept for it.
    LaunchedEffect(m.phase) { if (m.phase == MihonPhase.Asking && !m.asked) { m.asked = true; store.waitForSpace(nsfw); nav.spaceAsk = false } }
    LaunchedEffect(m.phase, nav.spaceAsk) {
        if (m.phase != MihonPhase.Asking || !m.asked || nav.spaceAsk != null) return@LaunchedEffect
        if (store.space != null) m.phase = MihonPhase.Working else store.forSpaceNow(m, false)
    }
    fun go(install: Boolean) { store.scope.launch { store.runMihon(m, install) } }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 110.dp) { val middle = centred(780.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 190.dp)) { grouped(10.dp) {
        when (m.phase) {
            MihonPhase.Review -> {
                item { PageHead(tr("Import your library"), nav, tr("What your backup holds. Nothing is added until you import it")) }
                library(b, if (p.others != null && m.othersOut) tr("NSFW titles into this private space, the rest into your library") else if (store.space != null) tr("Into this private space's My list, its categories as lists of their own") else tr("Into My list, its categories as lists of their own"),
                    b.bookmarks)
                if (p.install.isNotEmpty()) {
                    heading(tr("Sources to install"))
                    for (x in p.install) item(contentType = SettingRow) { Pick(x.second.name.removePrefix("Tachiyomi: "), false, opens = false) {} }
                    // QuickNovel's has none: LNReader's own list gives them.
                    if (b.app != QUICKNOVEL) aside(tr("From the lists of extensions in your backup"))
                }
                if (p.missing.isNotEmpty()) {
                    heading(tr("Not found here"))
                    for (x in p.missing) item(contentType = SettingRow) { Pick(x, false, opens = false) {} }
                    aside(tr("Their titles are kept all the same. They open once a source of theirs is installed in Extensions"))
                }
                // Of all it holds, NSFW ones too: one answer for both.
                val unsaved = b.unsaved.size + (p.nsfw?.unsaved?.size ?: 0)
                if (unsaved > 0) {
                    heading(tr("{1} titles in your history that aren't in your library", unsaved))
                    item(contentType = SettingRow) { Pick(tr("Bring them too"), m.keepUnsaved, note = tr("With the place you were at, but not in My list")) { m.keepUnsaved = true } }
                    item(contentType = SettingRow) { Pick(tr("Leave them out"), !m.keepUnsaved) { m.keepUnsaved = false } }
                    aside(tr("Those whose source isn't installed open once it is"))
                }
                if (p.closed.isNotEmpty()) {
                    heading(tr("{1} titles that Streamlah can't open", p.closed.size))
                    item(contentType = SettingRow) { Pick(tr("Keep them in my library"), m.keepClosed, note = tr("Their names and covers stay, but they don't open")) { m.keepClosed = true } }
                    item(contentType = SettingRow) { Pick(tr("Leave them out"), !m.keepClosed) { m.keepClosed = false } }
                    aside(tr("From sources only the other app has: {1}", p.closed.groupBy { b.sources[it.source] ?: it.source }.entries.sortedByDescending { it.value.size }.joinToString(", ") { it.key }))
                }
                p.others?.let { o ->
                    heading(tr("{1} titles that aren't NSFW", if (m.keepUnsaved) o.titles else o.library.size))
                    item(contentType = SettingRow) { Pick(tr("Put them in my library"), m.othersOut, note = tr("Outside this private space")) { m.othersOut = true } }
                    item(contentType = SettingRow) { Pick(tr("Put them in this private space too"), !m.othersOut) { m.othersOut = false } }
                }
                if (nsfw != null) {
                    heading(tr("{1} NSFW titles", nsfw.titles))
                    if (m.canKeep) item(contentType = SettingRow) { Pick(tr("Keep them for my private space"), m.way == NsfwWay.Keep, note = tr("Locked here. They're in it the next time you open it")) { m.way = NsfwWay.Keep } }
                    item(contentType = SettingRow) { Pick(tr("Put them in now"), m.way == NsfwWay.Now, note = tr("Asks for your private space's password, or makes one")) { m.way = NsfwWay.Now } }
                    item(contentType = SettingRow) { Pick(tr("Leave them out"), m.way == NsfwWay.Out) { m.way = NsfwWay.Out } }
                    aside(tr("NSFW by their source or their genres. They belong in your private space"))
                }
            }
            MihonPhase.Working, MihonPhase.Asking -> {
                item { PageHead(tr("Importing"), nav, tr("It goes on if you leave this page")) }
                if (p.install.isNotEmpty() && (m.installing || m.installed.isNotEmpty())) item(contentType = SettingRow) {
                    Pick(if (m.installing) tr("Installing sources") else tr("Sources installed"), !m.installing, note = p.install.joinToString(", ") { it.second.name.removePrefix("Tachiyomi: ") }, opens = false, trail = if (m.installing) { { Busy(width = 34.dp, blob = 16.dp) } } else null) {}
                }
                item(contentType = SettingRow) { step(tr("My list and its lists"), m.counts.library, if (m.counts.library) tr("{1} titles added", m.counts.mine) else null) }
                item(contentType = SettingRow) {
                    val o = m.counts.opening
                    step(if (b.plain) tr("Keep reading") else tr("Keep reading and watching"), m.counts.done, if (o != null && !m.counts.done) tr("Opening your titles at their sources, {1} of {2}", o.first, o.second) else null)
                }
                if (nsfw != null && m.way == NsfwWay.Keep && m.kept != null) item(contentType = SettingRow) { step(tr("Kept for your private space"), true, counted(m.kept ?: 0, "title")) }
                if (nsfw != null && m.way == NsfwWay.Now && m.counts.done) item(contentType = SettingRow) { step(tr("Putting them in your private space"), false, null) }
                aside(tr("Your library is kept as soon as its step is done: leave now, and only what is left waits"), top = 6.dp)
            }
            MihonPhase.Done -> {
                val c = m.counts
                item { PageHead(if (c.mine + c.reading + c.lists + c.chapters + c.bookmarks + (m.putIn ?: 0) > 0) tr("Your library is here") else tr("Import your library"), nav, tr("New chapters since your backup show in Updates")) }
                item(contentType = SettingRow) { Pick(tr("My list"), false, value = c.mine.toString(), opens = false) {} }
                if (c.lists > 0) item(contentType = SettingRow) { Pick(tr("Lists named as your categories"), false, value = c.lists.toString(), opens = false) {} }
                item(contentType = SettingRow) { Pick(if (b.plain) tr("Keep reading") else tr("Keep reading and watching"), false, value = c.reading.toString(), opens = false) {} }
                item(contentType = SettingRow) { Pick(if (b.plain) tr("Chapters marked read") else tr("Chapters and episodes marked"), false, value = c.chapters.toString(), opens = false) {} }
                if (c.bookmarks > 0) item(contentType = SettingRow) { Pick(tr("Bookmarks"), false, value = c.bookmarks.toString(), opens = false) {} }
                m.movedOut?.let { n -> item(contentType = SettingRow) { Pick(tr("Put in your library, outside this private space"), false, value = n.toString(), opens = false) {} } }
                if (nsfw != null) item(contentType = SettingRow) {
                    val n = nsfw.titles
                    when {
                        m.putIn != null -> Pick(tr("Put in your private space"), false, value = (m.putIn ?: 0).toString(), opens = false) {}
                        m.way == NsfwWay.Keep && (m.kept ?: 0) > 0 -> Pick(tr("Kept for your private space"), false, value = n.toString(), opens = false) {}
                        else -> Pick(tr("NSFW titles left out"), false, value = n.toString(), opens = false) {}
                    }
                }
                if (c.mine + c.reading + c.lists + c.chapters + c.bookmarks == 0 && b.library.isNotEmpty()) aside(tr("Everything in that backup is here already."), top = 6.dp)
                if (c.missing.isNotEmpty()) {
                    heading(tr("Not found here"))
                    for (x in c.missing) item(contentType = SettingRow) { Pick(x, false, opens = false) {} }
                    aside(tr("Their titles are kept all the same. They open once a source of theirs is installed in Extensions"))
                }
                if (b.placed) aside(tr("What you read and watched is marked as each title is opened or updated, by how far you were: it may be a little off"), top = 6.dp)
                if (!store.platform.reads) aside(tr("Manga can't be read on this device. Import it on another, and sync brings it here."), top = 6.dp)
            }
        }
    } } }
        // Its buttons on a bar of their own at the bottom, in sight however long the page is.
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Ink.base.copy(alpha = 0f), Ink.base, Ink.base))).navigationBarsPadding(), Alignment.Center) {
            FlowRow(Modifier.widthIn(max = 780.dp).fillMaxWidth().padding(start = edge, end = edge, top = 26.dp, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val fill = if (wide) Modifier else Modifier.fillMaxWidth()
                when (m.phase) {
                    MihonPhase.Review -> if (p.install.isNotEmpty()) {
                        Button(tr("Install {1} and import", p.install.size), Icons.download, Look.Primary, fill.focusRequester(first)) { go(true) }
                        Button(tr("Import without them"), modifier = fill) { go(false) }
                    } else Button(tr("Import"), null, Look.Primary, fill.focusRequester(first)) { go(false) }
                    MihonPhase.Working, MihonPhase.Asking -> Button(tr("Go on in the background"), null, Look.Plain, fill.focusRequester(first)) { nav.pop() }
                    MihonPhase.Done -> {
                        Button(tr("Open My list"), Icons.library, Look.Primary, fill.focusRequester(first)) { store.mihon = null; nav.stack.clear(); nav.shelf = null; nav.downloadsPart = false; nav.tab = Tab.Library }
                        val news = newUnread(store)
                        if (news > 0) Button(tr("Updates: {1}", news), modifier = fill) { store.mihon = null; nav.stack.clear(); nav.shelf = UPDATES_SHELF; nav.downloadsPart = false; nav.tab = Tab.Library }
                    }
                }
            }
        }
    }
}

/** What the backup's library holds: titles, categories, chapters read. */
private fun LazyListScope.library(b: MihonBackup, note: String, bookmarks: Int) {
    heading(tr("Your library"))
    item(contentType = SettingRow) { Pick(tr("Titles"), false, value = b.library.size.toString(), opens = false) {} }
    // Of what kinds, where there is more than manga.
    if (!b.plain) for ((name, n) in b.kinds) if (n > 0) item(contentType = SettingRow) { Pick(name, false, value = n.toString(), opens = false) {} }
    if (b.usedCategories.isNotEmpty()) item(contentType = SettingRow) { Pick(tr("Categories"), false, value = b.usedCategories.size.toString(), opens = false) {} }
    if (b.chaptersRead > 0 || b.plain) item(contentType = SettingRow) { Pick(tr("Chapters read"), false, value = b.chaptersRead.toString(), opens = false) {} }
    if (b.episodesSeen > 0) item(contentType = SettingRow) { Pick(tr("Episodes watched"), false, value = b.episodesSeen.toString(), opens = false) {} }
    if (bookmarks > 0) item(contentType = SettingRow) { Pick(tr("Bookmarks"), false, value = bookmarks.toString(), opens = false) {} }
    aside(note)
    if (b.placed) aside(tr("What you read and watched is marked as each title is opened or updated, by how far you were: it may be a little off"))
}

/** A step of the import: done (a tick), under way, or waiting. */
@Composable
private fun step(name: String, done: Boolean, note: String?) = Pick(name, done, note = note, opens = false) {}
