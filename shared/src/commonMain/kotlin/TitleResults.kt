package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the new Search shows of [run]: its titles joined, and the person's own shelves of that name. */
@Stable
class TitleView(val run: TitleRun?, val joined: JoinedTitles, val shelves: List<NamedShelf>, /** In lines under each category's name: everywhere was asked. */ val grouped: Boolean) {
    /** Nothing shows, though something may yet. */
    val empty get() = joined.titles.isEmpty()
}

/**
 * [run]'s titles, joined off the main thread as more come: with Explore's filters ([kind], [year], and [named] where a source can't answer
 * them itself) and the category ([media]; [everywhere]: all, in lines of their own), and what those left out where [aside] is asked for ([sifted]).
 */
@Composable
fun rememberTitles(run: TitleRun?, xf: Screen.ExploreFind?, media: Media, everywhere: Boolean, named: Set<String>?, aside: Boolean): TitleView {
    val store = LocalStore.current; val prefs = store.prefs
    // Explore's titles are this search's where they are for its words, or for its English name.
    val pager = xf?.pager?.takeIf { run != null && (xf.asked == run.query || xf.asked == run.english) }
    LaunchedEffect(run, pager) { if (run != null && pager != null) store.titles.explored(run, pager) }
    // AniList has nothing by a name in Thai: asked again by its English one.
    val english = run?.english
    LaunchedEffect(run, english, pager?.items?.isEmpty(), xf?.failed) { if (run != null && xf != null && english != null && xf.asked == run.query && (pager?.items?.isEmpty() == true || xf.failed != null)) xf.ask(store, english) }
    // TMDB has few names in many languages: what it has by the English one comes after what it had by the words typed.
    LaunchedEffect(run, english, pager) { if (run != null && xf != null && pager != null && english != null && xf.asked == run.query && joinName(english) != joinName(run.query) && pager.items.isNotEmpty() && run.exploreToo == null)
        try { store.titles.exploredToo(run, store.explore.find(xf.what, english, xf.seek, xf.kind)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { } }
    // Names in the app's language and in the sources', once the first have answered.
    var names by remember(run) { mutableIntStateOf(0) }
    val known = run?.arrivals?.filter { it.source == null }?.sumOf { it.items.size } ?: 0
    LaunchedEffect(run, english, known, run?.arrivals?.isNotEmpty()) { if (run != null && run.arrivals.isNotEmpty() && xf?.what?.tmdb != false && store.nameTitles(english ?: run.query, run.arrivals.filter { it.source == null }.flatMap { it.items })) names++ }
    val shelves = remember(run, english) { if (run == null || xf?.what?.tmdb == false) emptyList() else store.shelvesNamed(run.query, english) }
    var joined by remember(run) { mutableStateOf(JoinedTitles()) }
    val arrivals = run?.arrivals.orEmpty(); val kind = xf?.kind; val year = xf?.seek?.year; val seeing = store.sources
    LaunchedEffect(run, arrivals, english, kind, year, named, aside, names, media, everywhere) {
        if (run == null) return@LaunchedEffect
        val called = arrivals.filter { it.source == null }.flatMap { it.items }.associate { it.key to store.explore.namesOf(it) }
        val popular = arrivals.filter { it.source == null }.flatMap { it.items }.mapNotNull { t -> store.explore.popularityOf(t)?.let { t.key to it } }.toMap()
        joined = withContext(Dispatchers.Default) {
            val place: ((Title, Source?) -> Media)? = if (everywhere && prefs.categories) ({ t, s -> prefs.mediaOfTitle(t, s) }) else null
            fun join(keeps: (Title, Source?) -> Boolean) = joinTitles(arrivals, run.query, english, { called[it.key].orEmpty() }, keeps, place, { it.audiobooks }, { popular[it.key] })
            // Explore's own are sifted by its filters already; a source's by what it says of them.
            val kept = join { t, s -> s == null || !(!everywhere && prefs.aside(t, s, media)) && searchFits(t, kind, year, named) && (kind == null || !channelOf(t, run.query)) }
            if (kept.aside == 0) kept else sifted(kept, join { _, _ -> true }, aside)
        }
    }
    return remember(run, joined, shelves, everywhere, seeing.isEmpty()) { TitleView(run, joined, shelves, everywhere && prefs.categories) }
}

/** Asks the others, then for the next pages, as the end of [list] comes into sight. */
@Composable
fun AsTheEndComes(list: LazyListState, run: TitleRun?) {
    val store = LocalStore.current
    LaunchedEffect(list, run) {
        if (run != null) snapshotFlow { val at = list.layoutInfo; Triple((at.visibleItemsInfo.lastOrNull()?.index ?: 0) >= at.totalItemsCount - 2 && at.totalItemsCount > 1, run.waiting, if (run.busy) -1 else run.arrivals.size) }
            .collect { (end, waiting, _) -> if (end) { if (waiting) store.titles.more() else store.titles.deeper() } }
    }
}

/**
 * [shelves] without those a film series' card above already is: a folder, or a catalog of films, of the same name ([sameSeries]).
 * None until the cards are known, so that none goes from under a finger or the focus; all where no card shows ([series] null).
 */
fun shelvesBeside(shelves: List<NamedShelf>, series: SeriesSought?): List<NamedShelf> {
    if (series == null || shelves.isEmpty()) return shelves
    val cards = series.names ?: return emptyList()
    return shelves.filter { s -> s.row != null && exploredAs(s.row.catalog.type) != "movie" || cards.none { sameSeries(it, s.name) } }
}

/** Which of [v]'s parts (each category's by its name, "" where they aren't apart, "besides") are laid out for wide pictures ([Shapes.most]). */
@Composable
fun acrossIn(v: TitleView): Set<String> {
    val parts = remember(v) { (if (v.grouped) v.joined.titles.groupBy { it.media?.name ?: "" } else mapOf("" to v.joined.titles)) + if (v.empty) mapOf("besides" to v.joined.besides) else emptyMap() }
    val out = HashSet<String>()
    for ((at, l) in parts) key(at) { if (Shapes.most(remember(l) { l.take(12).map { it.title } })) out += at }
    return out
}

/** Every part of what was found laid out for landscape pictures, as chosen above it. */
val EVERY_PART: Set<String> = object : AbstractSet<String>() { override val size = 0; override fun iterator() = emptyList<String>().iterator(); override fun contains(element: String) = true }
/** What [PosterLook.across] calls a search of every source in [media]; of all categories, null. */
fun everywhereIn(media: Media?) = "in:" + (media?.name ?: "all")

/** The new Search's results: the person's shelves so named, then a poster a title; what sources sent besides at the end. [fill]: how many go across and how wide each is, for wide pictures ([across], of [acrossIn]) or posters. */
fun LazyListScope.titleResults(v: TitleView, series: SeriesSought?, store: Store, nav: Nav, across: Set<String>, fill: (Boolean) -> Pair<Int, Dp>, edge: Dp, found: FocusRequester, back: FocusRequester) {
    val run = v.run ?: return
    val shelves = shelvesBeside(v.shelves, series)
    if (shelves.isNotEmpty()) item(key = " shelves", contentType = 2) { ShelfRow(shelves, store, nav, edge, back) }
    fun lines(at: String, titles: List<OneTitle>, lead: Boolean) { val lying = at in across; val (columns, eachW) = fill(lying); val rows = titles.chunked(columns); items(rows.size, key = { "$at|" + rows[it][0].key }, contentType = { 1 }) { i ->
        Row(Modifier.padding(start = edge, end = edge, bottom = 20.dp), Arrangement.spacedBy(14.dp)) {
            for (f in rows[i]) key(f.key) {
                val t = f.title; val id = "t:" + f.key
                PosterCard(t, eachW, (if (nav.foundOpened == id) Modifier.focusRequester(back) else if (lead && f === titles[0]) Modifier.focusRequester(found) else Modifier).testTag("foundTitle"), note = listOfNotNull(t.year?.toString(), f.sources.size.takeIf { it > 1 }?.let { counted(it, "source") }).joinToString("  ·  ").ifEmpty { null }, called = tmdbLanguage(Lang.code)?.let { store.explore.nameIn(t, it) }, tall = cardTall(lying), whole = true) { store.searched(run.query); nav.foundOpened = id; nav.openFound(store, f, run) }
            }
        }
    } }
    fun heading(id: String, text: String) = item(key = " h$id", contentType = 3) { Txt(text, LocalType.current.row, Modifier.padding(start = edge, end = edge, top = 4.dp, bottom = 10.dp)) }
    if (v.grouped) { val by = v.joined.titles.groupBy { it.media }; by.entries.forEachIndexed { i, (m, l) -> if (by.size > 1 && m != null) heading(m.name, m.label); lines(m?.name ?: "", l, i == 0) } }
    else lines("", v.joined.titles, true)
    // Many sources send what is popular with them to any words: not shown beside what was looked for.
    if (!run.busy && v.empty && v.joined.besides.isNotEmpty()) { heading("besides", tr("Also from your sources")); lines("besides", v.joined.besides, v.empty) }
    if (run.busy && v.empty) item(key = " bones", contentType = 4) { Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(14.dp)) { val (columns, eachW) = fill(false); repeat(columns) { Bone(Modifier.size(eachW, eachW * 1.5f), 10.dp) } } }
    item(key = " foot", contentType = 5) { Foot(run, v, store, nav, edge) }
}

/** What is under the last title: that more is looked for, or that nothing was found and what to do, and who wasn't asked. */
@Composable
private fun Foot(run: TitleRun, v: TitleView, store: Store, nav: Nav, edge: Dp) {
    val type = LocalType.current; val none = v.empty && v.joined.besides.isEmpty()
    Column(Modifier.fillMaxWidth().padding(horizontal = edge, vertical = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        if (run.busy) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { Busy(Modifier.width(30.dp)); Txt(if (v.empty) tr("Searching…") else tr("Still looking…"), type.small) }
        else if (run.total == 0 && run.skipped.isEmpty() && store.sources.isEmpty()) {
            if (none) Txt(tr("Add somewhere to watch from"), type.label, maxLines = 2)
            Button(tr("Add a source"), Icons.plus, Look.Primary) { nav.push(Screen.Extensions()) }
        } else if (none) {
            Txt(if (run.total > 0 && run.failed == run.total) tr("{1} didn't answer. Try again in a moment.", tr("The sources")) else tr("Nothing found for “{1}”.", run.query), type.label, maxLines = 3)
            Txt(tr("Check the spelling, or try its English name."), type.small, maxLines = 3)
        }
        // One line, for the first of them: a search goes on without stopping at a site's check.
        store.sources.firstOrNull { store.checkOf(it) != null && (store.prefs.mediaNow in store.prefs.mediaOf(it) || nav.searchAll) }?.let { s -> CheckBar(s, Modifier.widthIn(max = 620.dp)) { store.titles.askAgain(s) } }
        if (!run.busy && run.skipped.isNotEmpty()) {
            Txt(tr("Not asked, as they haven't answered lately: {1}", counted(run.skipped.size, "source")), type.small, maxLines = 3)
            Chip(tr("Ask them too"), false) { store.titles.askSkipped() }
        }
    }
}

private val shelfHues = listOf(Color(0xFF6D4BB0), Color(0xFF9A5233), Color(0xFF2F7768), Color(0xFF3B5BA9), Color(0xFF93415A))
/** The Nuvio folders and add-ons' catalogs named so, in one low line: a press opens the whole of one. */
@Composable
private fun ShelfRow(shelves: List<NamedShelf>, store: Store, nav: Nav, edge: Dp, back: FocusRequester) {
    val type = LocalType.current; val state = rememberLazyListState(); val shape = RoundedCornerShape(14.dp)
    LazyRow(Modifier.fillMaxWidth().padding(bottom = 18.dp), state, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(shelves.size, key = { it }) { i ->
            val s = shelves[i]; val id = "s:$i"; val hue = shelfHues[(plainTitle(s.name).hashCode() and 0xffff) % shelfHues.size]
            Column((if (nav.foundOpened == id) Modifier.focusRequester(back) else Modifier).pressable(14.dp) {
                nav.foundOpened = id
                if (s.folder != null) nav.openFolder(store, s.folder) else s.row?.let { r -> nav.push(Screen.Listing(s.name, r.addon.name, Pager(store.scope, null) { n -> store.addonShelfPage(r, n) })) }
            }.testTag("foundShelf").widthIn(min = 150.dp, max = 260.dp).height(56.dp).background(Brush.linearGradient(listOf(hue, hue.copy(alpha = .35f))), shape).padding(horizontal = 14.dp), Arrangement.Center) {
                Txt(s.name, type.label.copy(color = Color.White, fontWeight = FontWeight.Bold), maxLines = 1)
                if (s.note != null) Txt(s.note, type.small.copy(color = Color.White.copy(alpha = .8f)), maxLines = 1)
            }
        }
    }
}

/** Opens a title found where it is best watched or read from, with the others to choose from there. */
fun Nav.openFound(store: Store, f: OneTitle, run: TitleRun) {
    val at = store.placesOf(f); val first = at.first()
    val names = (listOf(f.title.name) + at.map { it.title.name } + store.explore.namesOf(f.title)).distinct()
    for (a in at) if (a.season == null) store.tellFound(a.title, f.title)
    push(Screen.DetailsOf(first.title).also { if (first.source != null) it.places = TitlePlaces(f.title, at, names, run.asked, store) })
}

/** The sources that have the title on [screen], the one in use ticked: one chosen takes its page's place. The others are asked while it is open. */
fun choosePlace(screen: Screen.DetailsOf, places: TitlePlaces, store: Store, nav: Nav) {
    // What is watched: each with what tells it from another of its name.
    if (!places.title.read) { nav.placesFor = PlacesView(places, screen, null); return }
    val lines = mutableStateListOf<Pair<String, () -> Unit>>(); val ats = ArrayList<TitleAt>()
    fun add(a: TitleAt) {
        ats += a
        lines += (a.source?.name ?: tr("Explore")) to { places.stop(); if (a.season == null) store.tellFound(a.title, places.title); if (a.title.key != screen.title.key) nav.replace(screen, Screen.DetailsOf(a.title).also { it.places = places }) }
    }
    places.all.sortedBy { it.source == null }.forEach(::add); places.look()
    val sheet = Sheet(tr("Sources"), if (places.left != 0) tr("Still looking…") else null, lines, ats.indexOfFirst { it.title.key == screen.title.key }, coming = { places.left != 0 },
        aside = { i -> ats.getOrNull(i)?.let { a -> listOfNotNull(a.season?.let { tr("Season {1}", it) }, a.title.dub?.joinToString(" · ") { tr(it) } ?: a.title.quality).joinToString(" · ").ifEmpty { null } } },
        leads = { i -> ats.getOrNull(i)?.source?.let { s -> SheetLead(s.name, s.iconUrl) } ?: SheetLead("", icon = Icons.compass) })
    nav.sheet = sheet
    store.scope.launch {
        // What the rest find joins the end of the open list; put away, they are asked no more.
        snapshotFlow { (nav.sheet === sheet) to places.all }.let { f -> try { f.collect { (open, all) ->
            if (!open) throw Closed
            for (a in all) if (ats.none { it.title.key == a.title.key }) add(a)
        } } catch (_: Closed) { places.stop() } }
    }
}
private object Closed : RuntimeException()
