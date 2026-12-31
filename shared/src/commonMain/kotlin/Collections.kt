package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** A list of the person's own, besides My list. */
@Serializable @Immutable data class OwnList(val id: String, val name: String, val items: List<Title> = emptyList(),
    /** Its Up next, as the person put it: the titles' keys, md5'd as sync names them ([orderKey]). Those not in it follow, the first saved first. */
    val order: List<String> = emptyList(),
    /** Opened as its posters (All titles), not as a planner. */
    val grid: Boolean = false,
    /** What it fills itself with ([fills]): a country's shows (KR), anime or films; what is saved from there goes in, now and later. */
    val fill: String? = null,
    /** Taken out of it by the person while it fills itself, by md5 of the title's key: not put back. */
    val left: List<String> = emptyList(),
    /** What the person means to watch of it: episodes a week, a day to finish by ([Goal]). */
    val goal: Goal? = null,
    /** Its titles kept out of the library's All and its categories (as Mihon hides a category): seen only in it. */
    val hidden: Boolean = false,
    /** Next to watch kept sorted ([PlanSort]'s id, "shuffle:<seed>" for Shuffle): [order] then holds only what was moved by hand since. */
    val sort: String? = null,
    /** The kind whose Home it was made in ([Media]'s name; GitHub issue 43): empty, it shows only in that kind's Library. Null: made before, or with One Home for everything. */
    val media: String? = null,
    /** Its manga and novels are asked for new chapters when the whole library is ([updatedOf]). */
    val updates: Boolean = true,
    /** Its shelf isn't shown in the Library, and its titles are out of All ([LibraryShelvesPanel]). */
    val away: Boolean = false,
    /** Where its shelf is among the Library's, from 1; 0 never moved ([shelfPlace]). */
    val place: Int = 0,
) {
    val label get() = name.ifBlank { tr("New collection") }
    /** Its titles as Up next has them: the person's order, then the rest as they were saved, a new one last. */
    /** Worked out once for each change of it: hundreds of titles, read on every page drawn (each md5 once, not once a comparison). */
    val planned: List<Title> by lazy {
        if (order.isEmpty()) return@lazy items.asReversed()
        val at = HashMap<String, Int>(order.size * 2).apply { order.forEachIndexed { i, k -> put(k, i) } }
        val keys = items.associate { it.key to md5(it.key) }
        val (put, rest) = items.partition { keys[it.key] in at }
        put.sortedBy { at[keys[it.key]] } + rest.asReversed()
    }
    /** [t] moved [by] places along Up next (one earlier is -1), kept there as the order. */
    fun moved(t: Title, by: Int): OwnList {
        val l = planned.toMutableList(); val i = l.indexOfFirst { it.key == t.key }
        if (i < 0) return this
        val j = (i + by).coerceIn(0, l.lastIndex); if (i == j) return this
        l.add(j, l.removeAt(i))
        return copy(order = l.map { md5(it.key) })
    }
}

/**
 * A collection's goal: [perWeek] episodes a week (0 none), and [by], the day to have watched it all by (days since 1970, 0 none).
 * [seen]: the episodes of it watched to the end in the week from Monday [week], md5 of "title key|episode", to count against [perWeek].
 */
@Serializable data class Goal(val perWeek: Int = 0, val by: Long = 0, val week: Long = 0, val seen: List<String> = emptyList()) {
    val on get() = perWeek > 0 || by > 0
    /** How many watched in the week from [monday]. */
    fun seenIn(monday: Long) = if (week == monday) seen.size else 0
    /** [episode] watched to the end in the week from [monday]: counted once. */
    fun counted(episode: String, monday: Long) = if (week != monday) copy(week = monday, seen = listOf(episode)) else if (episode in seen) this else copy(seen = (seen + episode).takeLast(200))
}
/** The Monday of [day]'s week (both days since 1970). */
fun mondayOf(day: Long) = day - weekday(day)
/** Episodes a week a goal can ask for. */
val goalPaces = listOf(3, 5, 7, 10, 14, 21)
/** Chapters a week, for a collection of manga and novels: read faster than episodes are watched. */
val readingPaces = listOf(5, 10, 20, 35, 50, 70)
/** How a week's goal stands on [day]: met, on track (as many as the days gone ask), or how many short of where it should be by now. */
fun goalBehind(g: Goal, day: Long): Int {
    val seen = g.seenIn(mondayOf(day)); if (seen >= g.perWeek) return 0
    val due = (g.perWeek * (weekday(day) + 1) + 6) / 7
    return maxOf(0, due - seen)
}

/** Where a show is from ([c], a country's code, "" where TMDB didn't say), as asked at [at]. */
@Serializable data class Origin(val c: String, val at: Long)

const val FILL_ANIME = "anime"
const val FILL_FILMS = "films"
/** What a collection can fill itself with: a country's shows (as TMDB says where a show is from), anime, films. */
val fills = listOf("KR", "CN", "TW", "JP", "TH", "PH", FILL_ANIME, FILL_FILMS)
fun fillLabel(code: String) = when (code) { FILL_ANIME -> tr("Anime"); FILL_FILMS -> tr("Films"); else -> trackerFill(code)?.let { (t, shelf) -> tr("{1} on {2}", shelf.label(false), t.label) } ?: exploreCountries[code]?.let { tr(it) } ?: code }
/** A collection filled from a tracker's list: "tracker:<its id>:<the list>" (tracker:anilist:Watching). */
fun trackerFillCode(t: Tracker, shelf: OnList) = "tracker:${t.id}:${shelf.name}"
fun trackerFill(code: String): Pair<Tracker, OnList>? {
    if (!code.startsWith("tracker:")) return null
    val (id, shelf) = code.removePrefix("tracker:").split(':').takeIf { it.size == 2 } ?: return null
    return (Tracker.entries.firstOrNull { it.id == id } ?: return null) to (OnList.entries.firstOrNull { it.name == shelf } ?: return null)
}
/** A tracker's lists a collection can be filled from. */
val trackerFillShelves = listOf(OnList.Watching, OnList.Planning, OnList.Paused)
/** A tracker's titles on [shelf] that a collection can hold: not manga, nor what Explore can't open. */
fun trackerFillTitles(all: List<Listed>, shelf: OnList) = all.filter { it.shelf == shelf && !it.manga && it.title.source != TRACKED }.map { it.title }
/** What Explore finds for a collection filling itself with [fill]: AniList's for anime (and an anime tracker's list), else TMDB's films and shows. */
fun fillFinds(fill: String?) = if (fill == FILL_ANIME || trackerFill(fill.orEmpty())?.first.let { it == Tracker.AniList || it == Tracker.Mal }) Exploring.Anime else Exploring.Films
/** What a collection mostly of manga and novels ([readsMostly]) finds: AniList's novels where most of what it reads are, else its manga. */
fun readsFinds(items: List<Title>) = if (items.count { it.type == NovelParts.KIND } * 2 > items.count { it.read }) Exploring.Novels else Exploring.Manga
/** What popular titles a collection's picker shows ([Explore.popular]): anime, a country's shows or films as it fills, else this week's. */
fun fillPopular(fill: String?) = if (fillFinds(fill) == Exploring.Anime) FILL_ANIME else fill?.takeIf { it in fills }
/** The collections offered once, ready made, each filling itself. */
val readyFills = listOf("KR" to "Korean dramas", "CN" to "Chinese shows", FILL_ANIME to "Anime", "TH" to "Thai shows")
/** [all] that [c] would take in, filling itself, and doesn't hold yet ([fillOf] says what each fills). */
fun OwnList.toFill(all: List<Title>, fillOf: (Title) -> String?, tracked: (Tracker) -> List<Listed>? = { null }): List<Title> {
    val f = fill ?: return emptyList()
    val have = items.map { it.key }.toHashSet(); val gone = left.toHashSet()
    // From a tracker's list: what is on it, where its lists are here (signed in).
    val from = trackerFill(f)?.let { (t, shelf) -> trackerFillTitles(tracked(t) ?: return emptyList(), shelf) } ?: all.filter { fillOf(it) == f }
    return from.filter { it.key !in have && md5(it.key) !in gone }.distinctBy { it.key }
}

/** My list's All as a planner; a category's is "$MY_PLAN:<Media>", a tracker's "tracker:<id>". */
const val MY_PLAN = "mine"
/** A planner of [Saved.plans] (My list's, a tracker's), not a collection's (whose ids begin "c"). */
fun isPlan(id: String) = id == MY_PLAN || id.startsWith("$MY_PLAN:") || id.startsWith("tracker:")

/** A tracker's titles for its planner: what is being watched (the latest first), then what is planned; not manga, nor what Explore can't open. */
fun trackerNext(all: List<Listed>): List<Listed> = all.filter { !it.manga && it.title.source != TRACKED }.let { l ->
    l.filter { it.shelf == OnList.Watching }.sortedByDescending { it.at } + l.filter { it.shelf == OnList.Planning }.sortedByDescending { it.at } }

/** [mine] and the trackers' shows still on their lists ([trackerNext], on hold too), each once: a show in both by the same name is [mine]'s. */
fun withTracked(mine: List<Title>, lists: Collection<List<Listed>>): List<Title> {
    val names = mine.map { plainName(it.name) }.toHashSet()
    val more = lists.flatMap { l -> trackerNext(l).map { it.title } + l.filter { !it.manga && it.title.source != TRACKED && it.shelf == OnList.Paused }.map { it.title } }
    return mine + more.filter { names.add(plainName(it.name)) }
}

/** Of [titles], what My list's Next to watch has: not watched to the end, nor manga, live or music. */
fun myOpen(titles: List<Title>, progress: (Title) -> Progress?, /** Manga's or novels' own planner. */ reads: Boolean = false, watchedAny: (Title) -> Boolean) =
    titles.filter { t -> t.read == reads && t.type != "Live" && t.type != "Music" && (progress(t) != null || !watchedAny(t)) }

/**
 * My list's Next to watch: [titles] in the person's [order], then those partway (the latest watched first), then those not started (the first saved first).
 * What was watched to the end is left out (no place in Keep watching, its episodes marked), and what isn't watched: manga, live, music.
 */
fun myNext(titles: List<Title>, order: List<String>, progress: (Title) -> Progress?, reads: Boolean = false, watchedAny: (Title) -> Boolean): List<Title> {
    val open = myOpen(titles, progress, reads, watchedAny)
    val at = HashMap<String, Int>(order.size * 2).apply { order.forEachIndexed { i, k -> put(k, i) } }
    val keys = open.associate { it.key to md5(it.key) }
    val (put, rest) = open.partition { keys[it.key] in at }
    val (going, fresh) = rest.partition { progress(it) != null }
    val last = going.associate { it.key to progress(it)!!.at }
    return put.sortedBy { at[keys[it.key]] } + going.sortedByDescending { last[it.key] } + fresh.asReversed()
}

/** A collection to name: a new one (holding [title] if there is one), or [id] renamed. [group]: Live TV's own group of channels, holding [channel]; [channel] alone: that channel renamed. */
@Immutable data class Naming(val id: String? = null, val title: Title? = null, val group: Boolean = false, val channel: Channel? = null, /** A device that syncs, by its id, and its own name. */ val device: Pair<String, String>? = null,
    /** A group of Stremio add-ons ([AddonGroup]). */ val addons: Boolean = false,
    /** Many titles chosen in the Library, put in the new collection; [move]d there, out of everywhere else. */ val titles: List<Title> = emptyList(), val move: Boolean = false,
    /** A website added by its address ([WebsiteKeeper]), [id] renamed. */ val site: Boolean = false,
    /** A new playlist of Music's, opened once it is made. */ val playlist: Boolean = false,
    /** The phone remote's, added with a code: a phone by its id (on a screen), or a screen by its line (on a phone). */ val phone: String? = null, val screen: String? = null)

/** Beside the page, or up from the bottom of a phone; Back closes it. */
@Composable
internal fun BoxScope.Panel(close: () -> Unit, slide: Modifier, here: Boolean, content: @Composable ColumnScope.() -> Unit) {
    LocalStore.current.platform.BackHandler(here, close)
    Drawer(close, slide, 360.dp, .85f, fit = true, modifier = Modifier.padding(bottom = 24.dp), arrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically), content = content)
}

/** Belongs to [kind]'s Library: it holds something of it, or is empty and was made in its Home (or before collections kept a kind). */
internal fun OwnList.isOf(kind: Media, kindOf: (Title) -> Media) = if (items.isEmpty()) media == null || media == kind.name else items.any { kindOf(it) == kind }

/**
 * Where a title goes: My list, the person's own collections, or a new one. Ticks are kept here until Done, as a person found it saved
 * when they only looked: Done saves them, Back or closing it otherwise leaves the Library as it was.
 */
@Composable
fun BoxScope.SaveToPanel(t: Title, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    fun close() { if (nav.saveTo == t) { nav.saveTo = null; nav.closedSheet++ } }
    val first = remember { FocusRequester() }
    // Where it goes by itself is ticked, and can be unticked for a collection alone.
    // Saved already (this one, the same title from another source, or on a tracker's list), it says where, and ticks nothing unasked.
    val had = remember { store.savedWhere(t) }
    var mine by remember { mutableStateOf(store.isSaved(t) || !had.any) }
    val ticked = remember { mutableStateMapOf<String, Boolean>() }
    fun inIt(c: OwnList) = ticked[c.id] ?: c.items.any { it.key == t.key }
    // Its kind's collections alone where each kind has a Home, as the Library there (wissem2410, Discord); the others under a line that shows
    // them, as a collection of several kinds may be wanted. One it is in, or ticked in, always shows.
    val kindOf = store.prefs.mediaOfTitleAlways(t, store.source(t.source)); val split = store.prefs.categories
    val ofIts = remember(store.saved.collections, kindOf, split, store.prefs.placed) { store.saved.collections.filter { c -> !split || c.items.any { it.key == t.key } || c.isOf(kindOf) { store.prefs.mediaOfTitleAlways(it, store.source(it.source)) } }.mapTo(HashSet()) { it.id } }
    var others by remember { mutableStateOf(false) }
    // New collections named here: made at Done, those still ticked.
    val named = remember { mutableStateListOf<Pair<String, Boolean>>() }
    LaunchedEffect(Unit) { first.take() }
    val where = remember(t.key, store.savedMarks, store.trackers.lists.all) { store.savedWhere(t) }
    // Its trackers: those it is on by name are known; the others are asked, each row saying what came of it.
    val on = remember(where) { where.tracked.toMap() }
    val found = remember { mutableStateMapOf<Tracker, OnTracker>() }; val goes = remember { mutableStateMapOf<Tracker, Goes>() }
    var open by remember { mutableStateOf<Tracker?>(null) }
    val signedIn = store.trackers.shown.keys
    LaunchedEffect(signedIn) { store.findOnTrackers(t, signedIn.filter { it !in on && it !in found && takes(it, t) != TrackerTakes.No }) { found[it.tracker] = it } }
    // One that may not take it (a plain series that may be an anime) comes last, once it is found.
    val rows = (signedIn + on.keys).sortedBy { it.ordinal }.let { l -> val sure = l.filter { it in on || takes(it, t) == TrackerTakes.Sure }; sure + l.filter { it !in sure && found[it]?.x != null } }
    val name = remember { TextFieldState() }
    fun create() { val n = name.text.toString().trim(); if (n.isNotEmpty()) { named += n to true; name.clearText() } }
    fun done() {
        create()
        if (mine != store.isSaved(t)) store.toggleSaved(t)
        for (c in store.saved.collections) ticked[c.id]?.let { on -> if (on != c.items.any { it.key == t.key }) store.toggleIn(c.id, t) }
        for ((n, on) in named) if (on) store.newCollection(n, t)
        if (goes.isNotEmpty()) store.sendToTrackers(goes.values.toList())
        close()
    }
    Panel(::close, slide, nav.saveTo == t) {
        MenuHead(tr("Save to"), t.name, t.year?.toString(), Modifier.padding(horizontal = 24.dp), posterArt(t))
        if (had.any) AlreadySaved(had, Modifier.padding(horizontal = 24.dp))
        Margins(60.dp, 60.dp) { val barred = androidx.compose.foundation.lazy.rememberLazyListState(); LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(24.dp, 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // My list goes by its category by itself, named and counted as the Library's chip of it is (Movies & Dramas, Anime, Manga).
            // Counted as it will be when Done is pressed.
            val count = store.saved.library.count { it.key != t.key && store.opensHere(it) && store.prefs.mediaOfTitleAlways(it, store.source(it.source)) == kindOf } + (if (mine) 1 else 0)
            fun row(c: OwnList): MenuRow { val on = inIt(c); return MenuRow(c.label, note = counted(c.items.count { it.key != t.key } + (if (on) 1 else 0), "title"), tick = on) { ticked[c.id] = !on } }
            val (here, rest) = store.saved.collections.partition { it.id in ofIts }
            item(key = " places") { MenuCard(listOf(MenuRow(kindOf.label, note = tr("Automatic") + "  ·  " + counted(count, "title"), tick = mine, focus = first) { mine = !mine }) +
                here.map(::row) + named.mapIndexed { i, (n, on) -> MenuRow(n, note = counted(if (on) 1 else 0, "title"), tick = on) { named[i] = n to !on } }) }
            // Closed again, those ticked there stay in sight.
            if (rest.isNotEmpty()) item(key = " others") { MenuCard(listOf(MenuRow(tr("Other collections ({1})", rest.size), Icons.library, value = if (others) tr("Hide") else tr("Show"), valueHue = Ink.pandan) { others = !others }) +
                rest.filter { others || ticked[it.id] == true }.map(::row)) }
            // The person's trackers that take it: the list it is on there, or Add; the lists open in the row itself, so no tick is lost.
            if (rows.isNotEmpty()) item(key = " trackers") { Txt(tr("On your trackers"), type.small.copy(fontWeight = FontWeight.Bold), Modifier.padding(top = 10.dp, bottom = 2.dp)) }
            items(rows, key = { " " + it.id }) { tk ->
                TrackerRow(tk, on[tk]?.let { OnTracker(tk, it, true) } ?: found[tk], goes[tk], open == tk, onOpen = { open = if (it) tk else null }) { g -> if (g == null) goes.remove(tk) else goes[tk] = g }
            }
        } }
        Row(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Field(name, tr("New collection"), Modifier.weight(1f), ImeAction.Done, ground = Ink.line) { create() }
            Button("", Icons.plus, Look.Primary) { create() }
        }
        // A name typed and left: Done makes that collection too, rather than letting it go.
        Button(tr("Done"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { done() }
    }
}

/** Saying where a title opened in Save to is saved already: so the same one isn't saved twice from another source. */
@Composable
private fun AlreadySaved(w: SavedWhere, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val shape = RoundedCornerShape(14.dp)
    val from = w.from?.let { store.source(it.source)?.name }
    Column(modifier.fillMaxWidth().background(Ink.pandan.copy(alpha = .14f), shape).border(1.dp, Ink.pandan.copy(alpha = .45f), shape).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(3.dp)) {
        Txt(if (from != null) tr("Already saved from {1}", from) else tr("Already saved"), type.label, maxLines = 2)
        Txt(savedPlaces(w).joinToString("  ·  "), type.small, maxLines = 3)
    }
}

/** The names of where [w] is: My list, each collection, each tracker's list. */
fun savedPlaces(w: SavedWhere): List<String> = listOfNotNull(tr("My list").takeIf { w.mine != null }) + w.collections.map { it.first.label } +
    w.tracked.map { (tk, x) -> tr("{1} on {2}", x.shelf.label(x.manga), tk.label) }

/** Where a title is saved, under the buttons on its page: My list, each collection, each tracker's list. Pressed, Save to, or that tracker's lists. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SavedPlaces(w: SavedWhere, nav: Nav, modifier: Modifier, /** On its page: its episodes, so that how many are watched can be changed too. */ d: Details? = null) {
    if (!w.any) return
    val store = LocalStore.current; val type = LocalType.current
    Column(modifier, Arrangement.spacedBy(8.dp)) {
        w.from?.let { f -> store.source(f.source)?.name }?.let { Txt(tr("Saved from {1}", it), type.small, maxLines = 1) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val save = { nav.saveTo = w.of }
            if (w.mine != null) Place(tr("My list"), null, save)
            for ((c, _) in w.collections) Place(c.label, null, save)
            for ((tk, x) in w.tracked) Place(tr("{1} on {2}", x.shelf.label(x.manga), tk.label), tk) { if (x.ref == null) save() else if (d != null && d.episodes.isNotEmpty() && tk != Tracker.Tmdb) nav.tracking = TrackingOf(w.of, d, tk) else nav.trackedSheet(store, tk, x) }
        }
    }
}

@Composable
private fun Place(name: String, tracker: Tracker?, onClick: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(14.dp)
    Row(Modifier.pressable(14.dp, onClick = onClick).background(Ink.raised, shape).border(1.dp, Ink.line, shape).padding(horizontal = 11.dp, vertical = 6.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        if (tracker != null) TrackerLogo(tracker, 14.dp) else Box(Modifier.size(8.dp).background(Ink.pandan, androidx.compose.foundation.shape.CircleShape))
        Txt(name, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

/**
 * Titles put in [id] from the Library's planner, each in or out at once (a new one goes to the end of Up next): what is popular now
 * (as the collection fills itself: anime, a country's shows, films), what is saved elsewhere and not in it yet, and, typed, a search
 * of those and of Explore's (TMDB's, or AniList's for anime).
 */
@Composable
fun BoxScope.AddToPanel(id: String, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    fun close() { if (nav.addingTo == id) { nav.addingTo = null; nav.closedSheet++ } }
    val c = store.saved.collections.firstOrNull { it.id == id }
    // Those that were out of it as it opened: one put in stays listed, ticked, to take out again.
    // Mostly manga or novels: AniList's of those, and of what is saved only those read.
    val reads = remember(id) { readsMostly(c?.items.orEmpty()) }
    val those = remember(id) { c?.items.orEmpty().map { it.key }.toHashSet().let { had -> libraryAll(store).filter { it.key !in had && (!reads || it.read) } } }
    val finds = remember(id) { if (reads) readsFinds(c?.items.orEmpty()) else fillFinds(c?.fill) }
    val query = remember { TextFieldState() }
    val q = query.text.toString().trim()
    var popular by remember { mutableStateOf<List<Title>>(emptyList()) }
    LaunchedEffect(id) { popular = try { if (reads) store.explore.popularReads(finds) else store.explore.popular(fillPopular(c?.fill)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { emptyList() } }
    // What Explore finds by the name typed, asked a moment after the typing stops; null while it is asked.
    var found by remember { mutableStateOf<List<Title>?>(emptyList()) }; var failed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(q) {
        failed = null
        if (q.length < 2) { found = emptyList(); return@LaunchedEffect }
        found = null; kotlinx.coroutines.delay(450)
        found = try { store.explore.find(finds, q).items } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { failed = e.message; emptyList() }
    }
    val mine = remember(q, those) { if (q.isEmpty()) those else those.filter { it.name.contains(q, ignoreCase = true) } }
    val more = remember(mine, found) { val have = mine.map { it.key }.toHashSet(); found.orEmpty().filter { have.add(it.key) } }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    fun inIt(t: Title) = c?.items?.any { it.key == t.key } == true
    Panel(::close, slide, nav.addingTo == id) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Txt(tr("Add to {1}", c?.label.orEmpty()), type.title, maxLines = 2)
            Txt(if (reads) tr("Goes to the end of Next to read") else tr("Goes to the end of Next to watch"), type.small, Modifier.padding(top = 4.dp), 2)
        }
        Field(query, when (finds) { Exploring.Anime -> tr("Search anime"); Exploring.Manga -> tr("Name of a manga"); Exploring.Novels -> tr("Name of a novel"); else -> tr("Search films and shows") }, Modifier.padding(horizontal = 24.dp).fillMaxWidth(), ImeAction.Search, ground = Ink.line,
            onClear = { query.clearText() }) { }
        Margins(60.dp, 60.dp) { val barred = androidx.compose.foundation.lazy.rememberLazyListState(); LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(24.dp, 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            var firstGiven = false
            fun mark(): Modifier = if (firstGiven) Modifier else { firstGiven = true; Modifier.focusRequester(first) }
            if (q.isEmpty() && popular.isNotEmpty()) item(key = " popular") {
                val m = mark()
                Column(Modifier.padding(bottom = 6.dp)) {
                    Txt(tr("Popular now"), type.label, Modifier.padding(bottom = 8.dp))
                    androidx.compose.foundation.lazy.LazyRow(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(popular, key = { it.key }) { t -> PickPoster(t, inIt(t), if (t === popular[0]) m else Modifier) { store.toggleIn(id, t) } }
                    }
                }
            }
            if (q.isEmpty() && those.isNotEmpty()) item(key = " saved") { Txt(tr("From what you've saved"), type.label, Modifier.padding(top = 4.dp)) }
            items(mine, key = { "s" + it.key }) { t -> PickRow(t, inIt(t), if (t === mine[0]) mark() else Modifier) { store.toggleIn(id, t) } }
            items(more, key = { "f" + it.key }) { t -> PickRow(t, inIt(t), if (t === more[0] && mine.isEmpty()) mark() else Modifier) { store.toggleIn(id, t) } }
            val said = when {
                q.isEmpty() && those.isEmpty() -> tr("Everything you've saved is in here already. Search to find more.")
                q.length >= 2 && found == null -> tr("Searching")
                failed != null -> failed
                q.length >= 2 && mine.isEmpty() && more.isEmpty() -> tr("Nothing found")
                else -> null
            }
            if (said != null) item(key = " said") { Txt(said, type.body, maxLines = 3) }
        } }
        Button(tr("Done"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { close() }
    }
}

/** A title to put in a collection or take out: its picture, name and year, and whether it is in. */
@Composable
internal fun PickRow(t: Title, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).background(Ink.line, RoundedCornerShape(14.dp)).padding(10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Poster(t, 36.dp, 54.dp, radius = 7.dp)
        Column(Modifier.weight(1f)) { Txt(t.name, type.label, maxLines = 2); t.year?.let { Txt(it.toString(), type.small, Modifier.padding(top = 2.dp)) } }
        Tick(on)
    }
}

/** One of what is popular: its picture with a tick on it where it is in, its name under it. */
@Composable
private fun PickPoster(t: Title, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    val lift = rememberCardLift()
    Column(modifier.width(92.dp).pressable(10.dp, picture = lift, onClick = onClick)) {
        Box(Modifier.lifted(lift, 10.dp)) { Poster(t, 92.dp, 138.dp, radius = 10.dp); Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) { Tick(on, ground = true) } }
        Txt(t.name, type.small, Modifier.padding(top = 6.dp), 2)
    }
}

/** In or not: a ticked box, or an empty one ([ground]: on a picture, a dark ground under the empty one). */
@Composable
internal fun Tick(on: Boolean, ground: Boolean = false) =
    Box(Modifier.size(24.dp).then(if (on) Modifier.background(Ink.pandan, RoundedCornerShape(7.dp)) else if (ground) Modifier.background(Ink.base.copy(alpha = .6f), RoundedCornerShape(7.dp)).border(2.dp, Ink.ivory, RoundedCornerShape(7.dp)) else Modifier.border(2.dp, Ink.mute, RoundedCornerShape(7.dp))), Alignment.Center) { if (on) Icon(Icons.check, 15.dp, Ink.on) }

/**
 * A collection's goal: episodes a week (none, or 3 to 21), and a day to have watched it all by (none, this Sunday, in two weeks,
 * in a month). Each is set at once; the planner shows how it stands.
 */
@Composable
fun BoxScope.GoalPanel(id: String, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    fun close() { if (nav.goalFor == id) { nav.goalFor = null; nav.closedSheet++ } }
    val c = store.saved.collections.firstOrNull { it.id == id }
    val g = c?.goal ?: Goal()
    val reads = remember(c?.items) { readsMostly(c?.items.orEmpty()) }
    val today = store.thisDay()
    // The days to finish by, as they fall from today: this Sunday (next week's, on a Sunday), two weeks on, four.
    val sunday = mondayOf(today) + 6 + (if (weekday(today) == 6) 7 else 0)
    val days = listOf(0L, sunday, today + 14, today + 30)
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    Panel(::close, slide, nav.goalFor == id) {
        MenuHead(null, tr("A goal for {1}", c?.label.orEmpty()), tr("The planner shows how you're doing"), Modifier.padding(horizontal = 24.dp), titlesArt(c?.items.orEmpty().filter(store::opensHere)))
        Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp)) {
            Txt(if (reads) tr("Chapters a week") else tr("Episodes a week"), type.label)
            // A pace set before that the list hasn't (chosen as episodes, then the collection came to be read): kept, shown in its place.
            val paces = (listOf(0) + if (reads) readingPaces else goalPaces).let { l -> if (g.perWeek in l) l else (l + g.perWeek).sorted() }
            Box(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState())) {
                SlidingChoice(paces.map { if (it == 0) tr("Off") else it.toString() }, paces.indexOf(g.perWeek).coerceAtLeast(0), Modifier.focusRequester(first), ground = Ink.line) { store.setGoal(id, paces[it], g.by) }
            }
        }
        // The days to finish by, each with its date: too long for one pill, a line each.
        Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp)) {
            Txt(if (reads) tr("Read it all by") else tr("Watch it all by"), type.label)
            MenuCard(listOf(tr("No date"), tr("This Sunday"), tr("In two weeks"), tr("In a month")).mapIndexed { i, name ->
                MenuRow(name, note = if (i > 0) dayText(days[i].toInt()) else null, one = g.by == days[i]) { store.setGoal(id, g.perWeek, days[i]) } })
            // A day chosen before, that the choices have moved on from: said, as it stands.
            if (g.by > 0 && g.by !in days) Txt(tr("Set for {1}", dayText(g.by.toInt())), type.small)
        }
        Button(tr("Done"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { close() }
    }
}

/** A name for a new collection, or a new name for one. */
@Composable
fun BoxScope.NamePanel(n: Naming, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val old = n.id?.takeIf { !n.group && !n.site }?.let { id -> store.saved.collections.firstOrNull { it.id == id } }
    val oldGroup = n.id?.takeIf { n.group }?.let { id -> store.prefs.liveGroups.firstOrNull { it.id == id } }
    val oldAddons = n.id?.takeIf { n.addons }?.let { id -> store.prefs.addonGroups.firstOrNull { it.id == id } }
    val oldSite = n.id?.takeIf { n.site }?.let { id -> store.websites.all.firstOrNull { it.id == id } }
    // A channel its playlist no longer lists ([LiveTv.rename]).
    val channel = n.channel?.takeIf { !n.group }
    val phone = n.phone?.let { id -> store.remoteHost.kept.phones.firstOrNull { it.id == id } }; val screen = n.screen?.let { store.saved.remotes[it] }; val called = n.device != null || phone != null || screen != null
    fun close() { if (nav.naming == n) { nav.naming = null; nav.closedSheet++ } }
    val name = remember { TextFieldState().apply { (phone?.let(store.remoteHost::nameOf) ?: screen?.let { it.called.ifEmpty { it.name } } ?: old?.name ?: oldGroup?.name ?: oldAddons?.name ?: oldSite?.shown ?: channel?.title?.name ?: n.device?.let { (id, own) -> store.sync.nameOf(id, own) })?.let { setTextAndPlaceCursorAtEnd(it) } } }
    val field = remember { FocusRequester() }
    val wide = LocalWide.current
    LaunchedEffect(Unit) { field.take() }
    fun done() {
        val s = name.text.toString().trim()
        n.device?.let { (id, own) -> store.sync.rename(id, if (s == own) "" else s); close(); return }
        if (phone != null) { store.remoteHost.rename(phone.id, s); close(); return }
        if (screen != null) { store.keepRemote(screen.copy(called = if (s == screen.name) "" else s.take(40))); close(); return }
        if (s.isEmpty()) return
        if (channel != null) { store.live.rename(channel, s); close(); return }
        if (n.playlist) { close(); val id = store.music.newList(s); if (wide && !store.platform.isTv) store.music.pane = id else nav.push(Screen.OwnMusic(id)); return }
        if (n.site) { oldSite?.let { w -> store.scope.launch { store.websites.rename(w, s) } }; close(); return }
        if (n.addons) { if (oldAddons != null) store.renameAddonGroup(oldAddons.id, s) else nav.push(Screen.Shelves(ADDON_GROUP + store.newAddonGroup(s))); close(); return }
        if (n.group) { if (oldGroup != null) store.live.setGroup(oldGroup.id) { it.copy(name = s.take(40)) } else store.live.newGroup(s, n.channel) }
        else if (old != null) store.renameCollection(old.id, s) else if (n.move) nav.shelf = store.newCollection(s).also { store.moveTo(it, n.titles) } else nav.shelf = store.newCollection(s, n.title, n.titles)
        close()
    }
    Panel(::close, slide, nav.naming == n) {
        Txt(if (old != null || oldGroup != null || oldAddons != null || oldSite != null || channel != null || called) tr("Rename") else if (n.playlist) tr("New playlist") else if (n.addons) tr("New group of add-ons") else if (n.group) tr("New group") else tr("New collection"), type.title, Modifier.padding(horizontal = 24.dp))
        if (called) Txt(if (phone == null && store.sync.on) tr("Shown on all your devices. Leave it empty for the name it gives itself.") else tr("Leave it empty for the name it gives itself."), type.small, Modifier.padding(horizontal = 24.dp), 3)
        Field(name, if (called) tr("Device name") else if (oldSite != null) siteName(oldSite.address) else if (channel != null) nameOfAddress(directUrl(channel.title.url)) else if (n.playlist) tr("Playlist name") else if (n.group || n.addons) tr("Group name") else tr("Collection name"), Modifier.padding(horizontal = 24.dp).fillMaxWidth().focusRequester(field), ImeAction.Done, ground = Ink.line) { done() }
        Button(tr("Save"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { done() }
    }
}

/** The person's own groups of Live TV's channels, [c] in or out of each at once, and a new one. */
@Composable
fun BoxScope.GroupPanel(c: Channel, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    fun close() { if (nav.groupFor == c) { nav.groupFor = null; nav.closedSheet++ } }
    val first = remember { FocusRequester() }
    val name = remember { TextFieldState() }
    // Favourites first.
    val groups = store.live.allGroups()
    LaunchedEffect(Unit) { first.take() }
    fun create() { val n = name.text.toString().trim(); if (n.isNotEmpty()) { store.live.newGroup(n, c); name.clearText() } }
    Panel(::close, slide, nav.groupFor == c) {
        MenuHead(tr("Add to a group"), c.title.name, null, Modifier.padding(horizontal = 24.dp)) { ChannelLogo(c, 56.dp) }
        if (groups.isNotEmpty()) Margins(60.dp, 60.dp) { val barred = androidx.compose.foundation.lazy.rememberLazyListState(); LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(24.dp, 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { MenuCard(groups.map { g -> MenuRow(g.name, note = counted(g.keys.size, "channel"), tick = c.title.key in g.keys, focus = if (g === groups[0]) first else null) { store.live.toggleIn(g.id, c) } }) }
        } }
        Row(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Field(name, tr("New group"), Modifier.weight(1f).then(if (groups.isEmpty()) Modifier.focusRequester(first) else Modifier), ImeAction.Done, ground = Ink.line) { create() }
            Button("", Icons.plus, Look.Primary) { create() }
        }
        // A name typed and left: Done makes that group too, rather than letting it go.
        Button(tr("Done"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { create(); close() }
    }
}
