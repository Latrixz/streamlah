package com.streamlah

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What there is to watch or read, whatever the source, in the category in use: films and shows, anime, or manga. */
@Composable
fun ExploreScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val media = store.prefs.mediaNow
    // Without categories, Explore's own tabs choose, as before there were categories.
    val split = store.prefs.categories
    val what = if (split) media.exploring ?: return NothingToExplore(nav, media) else store.prefs.exploringNow
    val x = store.explore; val anime = !what.tmdb; val shorts = what == Exploring.Shorts
    val asked = nav.seek.of(what, store.prefs, store.adult)
    // Inside a private space, Explore is NSFW alone: its NSFW extensions' rows, then AniList's titles for adults (Explore asks for those alone
    // there) for anime, manga and novels. Films and shows have only the extensions' rows: TMDB keeps next to none, and the collections and add-ons none.
    val nsfwOnly = store.adult && what.tmdb
    // A Nuvio collection's rows, among films and shows while no filter is chosen: in place of Explore's own, or not at all, as the person chose (Show in Explore).
    LaunchedEffect(store.saved.profile) { store.loadNuvio() }
    val collected = remember(store.nuvio, store.saved.addons, store.saved.keys.tmdb, what, store.adult) { if (what == Exploring.Films && !store.adult) store.nuvioShown() else emptyList() }
    // The Stremio add-ons' catalogs of what it explores (films and series, or anime), each add-on's as its source on Home has them.
    val addonTypes = when (what) { Exploring.Films -> setOf("movie", "series"); Exploring.Anime -> setOf("anime"); else -> emptySet() }
    val addonAll = remember(store.saved.addons, addonTypes, store.adult) { if (addonTypes.isEmpty() || store.adult) emptyList() else store.addonShelves(addonTypes) }
    // What it shows, of the catalogs turned on in Settings that have something of this: the collection (one comes built in), the add-ons',
    // a tracker's, TMDB's or AniList's. With two or more there is a switch between them at the top.
    val views = store.prefs.catalogsFor(what, collected.isNotEmpty(), addonAll.isNotEmpty(), store.adult)
    val view = store.prefs.catalogShown(what, views); val own = view == Catalog.own(what)
    val addonsView = view == Catalog.Addons
    val switching = views.size > 1
    val seek = asked.on(view, what)
    val shelves = if (view == Catalog.Nuvio && !seek.any) collected else emptyList()
    LaunchedEffect(what, seek, Lang.code, shelves.isEmpty(), view, nsfwOnly) { if (shelves.isEmpty() && !addonsView && !nsfwOnly) x.load(what, seek, from = if (view == Catalog.Nuvio) Catalog.own(what) else view) }
    // The person's own, first in the catalog of the tracker it is on: what they plan to watch or read, and what Trakt recommends. Not with
    // a filter chosen, nor in a private space. MyAnimeList's is with AniList's while its own catalog is off.
    val mine = remember(store.trackers.lists.all, store.trackers.shown.keys, view, views, what, seek, store.prefs.explorer.mine, store.space) {
        if (!store.prefs.explorer.mine || seek.any || store.space != null) emptyList()
        else listOfNotNull(view.tracker, Tracker.Mal.takeIf { view == Catalog.AniList && Catalog.Mal !in views }).filter { it in store.trackers.shown }
            .map { t -> t to plannedIn(store.trackers.lists.all[t].orEmpty(), what).map(::openable).filter { it.poster != null }.distinctBy { it.url } }.filter { it.second.isNotEmpty() }
    }
    val picksOn = view == Catalog.Trakt && store.prefs.explorer.mine && !seek.any && store.space == null
    LaunchedEffect(view, picksOn, store.trackers.logins.keys) { if (view.tracker in store.trackers.shown) store.trackers.lists.pull(); if (picksOn) x.catalogs.loadPicks() }
    val traktPicks = if (picksOn && Tracker.Trakt in store.trackers.shown) x.catalogs.picks else emptyList()
    // Not signed in to the tracker whose catalog this is: a line to do so, after the first row.
    val linking = view.tracker?.takeIf { view.apart && store.prefs.explorer.mine && store.space == null && it.client.isNotEmpty() && it !in store.trackers.logins }
    // For you first among Explore's own rows, while no filter is chosen: films and shows', or anime's.
    FollowForYou()
    val fyPicks = if (own && !seek.any && store.space == null && (what == Exploring.Films || what == Exploring.Anime)) store.forYou.of(what == Exploring.Anime) else Picks.None
    val fyRow = fyPicks.all.take(20).takeIf { it.size >= 4 }.orEmpty()
    val rows = if (shelves.isEmpty() && !addonsView && !nsfwOnly) x.rows else emptyList(); val shown = if (store.prefs.banner && shelves.isEmpty() && !addonsView && !nsfwOnly) x.lead else emptyList()
    // Add-ons: a row of each catalog, each paged as it is seen; all the add-ons' (Cinemeta's rows once, its own before those of an
    // add-on that only plays) or one add-on's, chosen by its chip. A row that came back empty or failed isn't shown.
    // Narrowed to a genre or a year, those that can answer it: their manifests say which, with the words they have for it.
    if (addonsView) LaunchedEffect(addonAll) { store.loadAddonGenres() }
    val askable = remember(addonAll, store.addonGenres) { if (addonAll.isEmpty()) emptyList() else store.addonAsked(addonTypes) }
    val addonsHere = remember(addonAll) { addonAll.map { it.addon }.distinctBy { it.base } }
    val picked = nav.addonPicked?.takeIf { b -> addonsHere.any { it.base == b } }
    val askWords = remember(askable, picked) { askable.filter { picked == null || it.first.addon.base == picked }.flatMap { it.second }.mapNotNull(::askedAs).distinct() }
    val asking = nav.addonAsk?.takeIf { addonsView }
    val addonListed = remember(addonAll, askable, asking) { if (asking == null) addonAll else askable.mapNotNull { (r, g) -> r.asking(g, asking) } }
    val addonPagers = remember(addonListed) { nav.addonPagers?.takeIf { it.first == addonListed }?.second ?: addonListed.associate { r -> r.key to Pager(store.scope, null) { n -> store.addonShelfPage(r, n) } }.also { nav.addonPagers = addonListed to it } }
    val addonShown = remember(addonListed, picked, Lang.code) {
        val keyOf = { r: AddonRow -> (r.catalog.at ?: r.addon.base) + "|" + r.catalog.type + "|" + r.catalog.id }
        val own = addonListed.filter { it.catalog.at == null }.mapTo(HashSet(), keyOf)
        val l = if (picked != null) addonListed.filter { it.addon.base == picked } else addonListed.filter { it.catalog.at == null || keyOf(it) !in own }.distinctBy(keyOf)
        // Its name says of what kind where there are two (films and series), and whose where that isn't enough.
        val taken = HashSet<String>()
        l.map { r ->
            // An add-on's own kind (HdHub's) isn't said: its rows' names say it ("Featured Movies").
            val n = if (addonTypes.size > 1 && r.catalog.type in addonTypes) "${r.name} · ${catalogKind(r.catalog.type)}" else r.name
            r to (sequenceOf(n, "$n · ${r.addon.name}") + generateSequence(2) { it + 1 }.map { "$n · ${r.addon.name} · $it" }).first { taken.add(it) }
        }
    }
    val addonRows = if (addonsView) addonShown.filter { (r, _) -> addonPagers.getValue(r.key).let { p -> p.items.isNotEmpty() || p.more && p.failed == null } } else emptyList()
    // Trailers to swipe through (TrailerFeed.kt), in every catalog of films and shows, whoever's rows these are: asked for once there are any.
    // Anime's are YouTube's, in its own player: where that can be shown (not on a TV).
    val animeTrails = what == Exploring.Anime && store.platform.playsTube
    val trails = (what == Exploring.Films || animeTrails) && !seek.any && asking == null && (picked == null || !addonsView) && store.space == null && !nsfwOnly
    val rowsThere = rows.isNotEmpty() || shelves.isNotEmpty() || addonRows.isNotEmpty()
    LaunchedEffect(trails, animeTrails, rowsThere) { if (trails && rowsThere) { if (animeTrails) x.findAnimeTrailers() else x.findTrailers() } }
    val trailers = if (trails) { if (animeTrails) x.animeTrailers else x.trailers } else emptyList()
    // The catalogs that show with nothing chosen and can't answer what is: how many is said, so that none seems lost.
    val unasked = if (asking == null) 0 else addonAll.filter { picked == null || it.addon.base == picked }.map { it.key.substringAfter('|') }.distinct().let { all -> val can = addonShown.map { it.first.key.substringBeforeLast('|').substringAfter('|') }.toSet(); all.count { it !in can } }
    val edge = if (wide) 28.dp else 20.dp; val cardW = cardWidth(true)
    val tab = remember { FocusRequester() }
    val first = nav.entry; val back = remember { FocusRequester() }; val start = remember { FocusRequester() }
    val list = rememberAheadState(); val scope = rememberCoroutineScope()
    val top by remember { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 260 } }
    val bannered = shown.isNotEmpty() || rows.isEmpty() && shelves.isEmpty() && !addonsView && !nsfwOnly && store.prefs.banner && x.failed == null
    LaunchedEffect(Unit) { nav.banner = 0 }
    LaunchedEffect(top, bannered) { nav.stage = top && bannered; if (!bannered) nav.art = null }
    LaunchedEffect(bannered, rows.isEmpty()) { if (!bannered) rows.firstOrNull()?.pager?.items?.firstOrNull()?.let { nav.lead = it } }
    // Lighter graphics (a TV's own): the picture behind the page stays the banner's, not turning to each poster reached.
    val onFocus = remember(store.light) { { t: Title -> if (!nav.stage && !store.light) nav.lead = t } }
    // After the first row of a collection or of the add-ons, before the rows of the others.
    fun androidx.compose.foundation.lazy.LazyListScope.trailersRow() { if (trailers.isNotEmpty()) item(key = " trailers", contentType = 4) { TrailersRow(trailers, edge, nav, if (animeTrails) TrailerList.AnimeSoon else TrailerList.Soon, onFocus) } }
    // Which of the choices was opened: the focus goes back to it.
    val drops = remember { List(8) { FocusRequester() } }; var drop by remember { mutableIntStateOf(-1) }
    if (store.platform.keys) {
        var had by remember { mutableStateOf(false) }
        LaunchedEffect(rows.isNotEmpty()) { if (rows.isNotEmpty() && !had) { had = true; if (nav.opened == null || !back.take()) first.take() } }
        LaunchedEffect(nav.closedSheet) { if (drop >= 0) { drops[drop].take(); drop = -1 } }
    }
    store.platform.BackHandler(!top) { scope.launch { list.scrollToItem(0); first.take() } }
    fun pick(n: Int, name: String, all: List<Pair<String, () -> Unit>>, at: Int) { drop = if (wide && n != 4) 7 else n; nav.sheet = Sheet(name, null, all, at) }
    val ani = AniFilters(what, seek) { f -> nav.seek = f(nav.seek) }
    fun reset() { nav.seek = Seek(); store.setPrefs { it.copy(exploreLanguage = null, exploreCountry = null) } }
    // Inside a private space, its NSFW extensions' own rows first (two of each, as their Home has them; those of the category in use), each
    // saying whose it is: the catalogue there is what can be played there. Added as each extension answers; one that fails is left out.
    val adultHere = remember(store.space, store.saved.installed, store.saved.addons, media, split) { if (split) store.prefs.sourcesIn(store.adultSources, media) else store.adultSources }
    // Nothing is asked where there are none (outside a space, always).
    var adultAsked by remember(adultHere) { mutableStateOf(adultHere.isEmpty()) }
    val adultRows = if (adultHere.isEmpty()) emptyList() else produceState(emptyList<Triple<Source, Row, Pager?>>(), adultHere) {
        value = emptyList()
        for (s in adultHere) {
            val got = try { store.rowsFor(s) } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
            value = value + got.filter { it.items.isNotEmpty() }.take(2).map { r -> Triple(s, r, store.pages(r, s, kept = false)) }
        }
        adultAsked = true
    }.value
    // With two catalogs or more, a switch between them, one press from any; in the head beside the category on a computer or television,
    // on a phone a line of its own beneath it, as wide as the screen.
    val viewNames = views.map { it.label }
    fun show(i: Int) = store.setPrefs { it.showing(what, views[i]) }
    // Another category without leaving Explore (Home's button goes to Home): of those Explore has something for.
    val explorable = if (split) store.prefs.mediaShown().filter { it.exploring != null } else emptyList()
    // On a phone's picture one button stands for them all.
    // All of them in one panel that stays open while they are chosen, the rows changing behind it.
    val filterable = if (addonsView) askWords.isNotEmpty() || asking != null else !nsfwOnly; val filtered = if (addonsView) asking != null else seek.any
    fun filters() { drop = 7; if (addonsView) { nav.filters = FilterPanel({ addonFilters(askWords, nav.addonAsk) { nav.addonAsk = it } }) { nav.addonAsk = null }; return }; nav.filters = FilterPanel({ seekGroups(store, what, nav.seek.of(what, store.prefs, store.adult).on(view, what), { f -> nav.seek = f(nav.seek) },
        language = { l -> if (what.tmdb) store.setPrefs { it.copy(exploreLanguage = l) } else nav.seek = nav.seek.copy(language = l) }, country = { c -> store.setPrefs { it.copy(exploreCountry = c) } }, from = view) }) { reset() } }
    val open: (Title) -> Unit = { nav.openCatalogued(store, it) }
    val (pulls, pullMark) = rememberPull(x.busy) { x.load(what, seek, again = true, from = if (view == Catalog.Nuvio) Catalog.own(what) else view); if (mine.isNotEmpty()) store.trackers.lists.pull(true) }
    // Another category, other filters.
    val tabs = if (split) emptyList() else listOf(Exploring.Films to tr("Films & shows"), Exploring.Shorts to Media.Shorts.label, Exploring.Anime to tr("Anime"), Exploring.Manga to tr("Manga"), Exploring.Novels to Media.Novels.label).filter { (k, _) -> Media.entries.none { it.exploring == k && !it.on } }
    fun go(k: Exploring) { if (k != what) store.setPrefs { it.exploring(k) } }
    // A phone's pill for them: the category (the tabs' choice, without categories), a touch choosing another.
    fun pickMedia() = if (split) pick(4, tr("Categories"), explorable.map { m -> m.label to { store.useMedia(m) } }, explorable.indexOf(media))
        else pick(4, tr("Explore"), tabs.map { (k, name) -> name to { go(k) } }, tabs.indexOfFirst { it.first == what })
    // The pill: what it explores, a touch choosing another; none where there is nothing else.
    val pill = if (split) (if (explorable.size > 1) media to media.label else null) else (Media.entries.firstOrNull { it.exploring == what } ?: Media.Films) to (tabs.firstOrNull { it.first == what }?.second ?: "")
    // The filters in use, in the order Filters lists them, each with how it is taken away.
    val inUse = if (addonsView) listOfNotNull(asking?.let { askedShown(it) to { nav.addonAsk = null } }) else listOfNotNull(
        seek.genre?.let { tr(it) to { nav.seek = nav.seek.copy(genre = null) } }, seek.topic?.let { tr(it) to { nav.seek = nav.seek.copy(topic = null) } },
        seek.year?.let { "$it" to { nav.seek = nav.seek.copy(year = null) } }, seek.rating?.let { tr("★ {1} and up", it) to { nav.seek = nav.seek.copy(rating = null) } },
        seek.language?.let { tr(exploreLanguages.getValue(it)) to { if (what.tmdb) store.setPrefs { p -> p.copy(exploreLanguage = null) } else nav.seek = nav.seek.copy(language = null) } }, seek.country?.let { countryShown(it) to { store.setPrefs { p -> p.copy(exploreCountry = null) } } },
    ) + ani.inUse()
    var was by remember { mutableStateOf(what) }
    LaunchedEffect(what) { if (was != what) { was = what; nav.seek = Seek(); nav.addonAsk = null } }
    // Its buttons on a phone are glass over the page; under the Wheel the top has only its name, which needs the dark.
    val wheeled = wheelOn()
    val head = if (wide || wheeled) null else rememberHeadBehind()
    Box { Margins(60.dp, 64.dp) { LazyColumn(Modifier.fillMaxSize().keptBehind(head).then(pulls).scrollBar(list), list, contentPadding = PaddingValues(bottom = 110.dp)) {
        item(key = "head", contentType = 1) {
            Column {
                val head = @Composable {
                    Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).clearOfTop().padding(top = if (wide) 18.dp else 10.dp, bottom = if (wide) 0.dp else 14.dp).focusProperties { onEnter = { if (requestedFocusDirection == FocusDirection.Up) tab.requestFocus() } }.focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        // What it explores, one pill as on a phone (the category in use, or Explore's own tabs without categories); then one Filters button, and only the filters in use, each taken away with a press.
                        pill?.let { (m, name) -> item { Chip(name, false, Modifier.focusRequester(drops[4]).focusRequester(tab).then(if (shown.isEmpty()) Modifier.focusRequester(first) else Modifier), icon = m.icon, iconTint = m.color, after = Icons.down, overArt = true) { pickMedia() } } }
                        // Beside the add-ons' catalogs, whose Filters come once their manifests are read, the switch is where the head is entered.
                        if (switching) item { SlidingChoice(viewNames, views.indexOf(view), (if (pill == null && addonsView) Modifier.focusRequester(tab).focusRequester(first) else Modifier).overArt(RoundedCornerShape(18.dp)), 36.dp, androidx.compose.ui.graphics.Color.Transparent, bright = Ink.glass) { show(it) } }
                        if (filterable) item(key = "filters") { Chip(tr("Filters"), filtered, Modifier.focusRequester(drops[7]).then(if (pill == null && !addonsView) Modifier.focusRequester(tab).then(if (shown.isEmpty()) Modifier.focusRequester(first) else Modifier) else Modifier), icon = Icons.options, overArt = true) { filters() } }
                        if (filterable) for ((name, off) in inUse) item(key = "off-$name") { Chip(name, true, after = Icons.close) { off(); scope.launch { drops[7].take() } } }
                    } }
                }
                if (wide) head()
                // On a phone they stay at the top, over the picture.
                else if (!bannered) Spacer(Modifier.clearOfTop().height(if (switching) 122.dp else 68.dp))
                // The banner goes as it likes as it is scrolled away; its bones only fade.
                if (shown.isNotEmpty()) Banner(shown, nav, edge, Modifier.focusRequester(first), list, onOpen = open) else if (bannered) Box(if (wide) Modifier else Modifier.fadesAway(list, 420.dp)) { BannerBones(edge) }
                Spacer(Modifier.height(if (!bannered) 26.dp else if (wide) 4.dp else 22.dp))
            }
        }
        items(adultRows.size, key = { "nsfw-" + adultRows[it].first.id + "|" + adultRows[it].second.name }, contentType = { 0 }) { i ->
            val (src, r, p) = adultRows[i]
            TitleRow(r.name, p?.items ?: r.items, cardW, edge, onFocus, if (i == 0) start else null, null, nav.opened to back, p, onAll = p?.let { pg -> { nav.push(Screen.Listing(r.name, src.name, pg)) } }, whose = src.name) { t -> nav.opened = src.id + r.name + t.key; open(t) }
        }
        nuvioRows(shelves, nav, store, cardW, edge, start, back) { trailersRow() }
        // Add-ons: a chip for each add-on (all of them first), then the rows, each saying whose it is.
        if (addonsView && addonsHere.size > 1) item(key = "addon-chips", contentType = 2) {
            Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).padding(bottom = 18.dp).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                item { Chip(tr("All"), picked == null, if (pill == null && !switching) Modifier.focusRequester(tab).focusRequester(first) else Modifier) { nav.addonPicked = null } }
                items(addonsHere.size, key = { addonsHere[it].base }) { i -> val a = addonsHere[i]; Chip(a.name, picked == a.base) { nav.addonPicked = a.base } }
            } }
        }
        addonRows.forEachIndexed { i, (r, name) -> item(key = "addon-" + r.key, contentType = 0) {
            val p = addonPagers.getValue(r.key)
            TitleRow(name, p.items, cardW, edge, onFocus, if (i == 0) start else null, null, nav.opened to back, p, onAll = { nav.push(Screen.Listing(name, r.addon.name, p)) }, whose = if (picked == null) r.addon.name else null) { t -> nav.opened = name + t.key; open(t) }
        }; if (i == 0) trailersRow() }
        if (asking != null && addonRows.isEmpty()) item(key = "addon-none", contentType = 3) { Txt(tr("Nothing matches these choices"), type.body, Modifier.padding(horizontal = edge).padding(bottom = 18.dp), 2) }
        if (unasked > 0) item(key = "addon-unasked", contentType = 3) { Txt(tr("{1} can't be filtered this way", counted(unasked, "catalog")), type.small, Modifier.padding(horizontal = edge).padding(top = 4.dp, bottom = 24.dp), 3) }
        // The person's own lists first, each with its tracker's mark.
        for ((n, m) in mine.withIndex()) item(key = " mine " + m.first.id, contentType = 0) {
            val (t, all) = m; val name = if (what == Exploring.Manga || what == Exploring.Novels) tr("Your plan to read") else tr("Your plan to watch"); val id = t.id + name
            TitleRow(name, all.take(30), cardW, edge, onFocus, if (n == 0) start else null, null, nav.opened?.takeIf { it.startsWith(t.id) }?.removePrefix(t.id) to back, onAll = { nav.push(Screen.Listing(name, t.label, Pager(store.scope, Page(all, false)) { Page(emptyList(), false) })) }, mark = t, marks = false) { x -> nav.opened = id + x.key; open(x) }
        }
        if (traktPicks.isNotEmpty()) item(key = " picks", contentType = 0) {
            val name = tr("Recommended for you")
            TitleRow(name, traktPicks.take(30), cardW, edge, onFocus, if (mine.isEmpty()) start else null, null, nav.opened to back, onAll = { nav.push(Screen.Listing(name, "Trakt", Pager(store.scope, Page(traktPicks, false)) { Page(emptyList(), false) })) }, mark = Tracker.Trakt) { t -> nav.opened = name + t.key; open(t) }
        }
        if (fyRow.isNotEmpty() && rows.isNotEmpty()) item(key = " for you", contentType = 0) {
            val name = tr("For you")
            TitleRow(name, fyRow.map { it.title }, cardW, edge, onFocus, if (shelves.isEmpty() && mine.isEmpty()) start else null, null, nav.opened to back, note = { t -> likeNote(fyPicks.pick(t)) }, onAll = { nav.push(forYouPage(store, fyPicks)) }) { t -> nav.opened = name + t.key; open(t) }
        }
        if (rows.isNotEmpty()) trailersRow()
        val lone = shelves.isEmpty() && fyRow.isEmpty() && mine.isEmpty() && traktPicks.isEmpty()
        rows.forEachIndexed { i, r ->
            // A genre's row, asked for as it is reached, is left out where it came back empty or couldn't be read.
            if (r.pager.items.isNotEmpty() || r.pager.more && r.pager.failed == null) item(key = r.name, contentType = 0) {
                TitleRow(r.name, r.pager.items, cardW, edge, onFocus, if (i == 0 && lone) start else null, null, nav.opened to back, r.pager, onAll = { nav.push(Screen.Listing(r.name, if (view == Catalog.Nuvio) Catalog.own(what).label else view.label, r.pager)) }, whose = r.whose) { t -> nav.opened = r.name + t.key; open(t) }
            }
            if (i == 0 && linking != null) item(key = " link", contentType = 3) { LinkTracker(linking, Modifier.padding(start = edge, end = edge, bottom = 24.dp)) { nav.push(Screen.Setting(Part.Trackers)) } }
        }
        // Films and shows in a private space: bones while its NSFW extensions answer; with none (or nothing from them), what fills it, a press away.
        if (nsfwOnly && adultRows.isEmpty()) {
            if (!adultAsked) item(key = "bones") { Column(Modifier.padding(horizontal = edge)) {
                Bone(Modifier.padding(bottom = 10.dp).size(150.dp, 20.dp)); Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 3) { Bone(Modifier.size(cardW, cardW * 1.5f), 10.dp) } }
            } }
            else item(key = "add nsfw") { Column(Modifier.padding(horizontal = edge, vertical = 30.dp).widthIn(max = 620.dp)) {
                Txt(tr("Here in your private space, Explore shows the rows of your NSFW extensions. Add some, and they show here."), type.body, maxLines = 4)
                Spacer(Modifier.height(16.dp))
                Button(tr("Add NSFW extensions"), Icons.plus, Look.Primary, Modifier.focusRequester(start)) { nav.push(Screen.Extensions()) }
            } }
        }
        if (rows.isEmpty() && shelves.isEmpty() && !addonsView && !nsfwOnly) {
            val why = x.failed
            if (why != null) item(key = "failed") { NotReached(why, x.blocked, nav, Modifier.padding(horizontal = edge, vertical = 30.dp)) { x.load(what, seek, true) } }
            else item(key = "bones") { Column(Modifier.padding(horizontal = edge)) {
                Bone(Modifier.padding(bottom = 10.dp).size(150.dp, 20.dp)); Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 3) { Bone(Modifier.size(cardW, cardW * 1.5f), 10.dp) } }
            } }
        }
    } }
    // Under the Wheel its two buttons are the category and Filters, beside the tabs: the top keeps only its name.
    WheelSides(nav, Tab.Explore, pill?.let { (m, name) -> Side(m.icon, name) { pickMedia() } }, if (filterable) Side(Icons.options, tr("Filters"), lit = filtered) { filters() } else null)
    if (!wide && wheeled) HeadBar(list, edge, null, if (switching) { { SwitchLine(viewNames, views.indexOf(view), overArt = true) { show(it) } } } else null) { Txt(Tab.Explore.label, LocalType.current.title, Modifier.weight(1f)) }
    else if (!wide) HeadBar(list, edge, head, if (switching) { { SwitchLine(viewNames, views.indexOf(view), overArt = true) { show(it) } } } else null) {
        // What it explores, a pill as the buttons beside it (to read over the picture), a touch choosing another and staying here:
        // the category in use (also chosen on Home's button), or without categories Explore's own tabs, which didn't fit beside search and filters.
        val (pillOf, pillName) = pill ?: (media to media.label)
        val choices = pill != null
        Row(Modifier.weight(1f), Arrangement.Start, Alignment.CenterVertically) { Row((if (choices) Modifier.pressable(22.dp) { pickMedia() } else Modifier).height(44.dp).then(if (head != null) Modifier.glassy(RoundedCornerShape(22.dp)) else Modifier.background(Ink.raised, RoundedCornerShape(22.dp))).padding(start = 14.dp, end = if (choices) 12.dp else 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Icon(pillOf.icon, 18.dp, pillOf.color)
            Txt(pillName, LocalType.current.small.copy(color = Ink.ivory), Modifier.weight(1f, fill = false))
            if (choices) Icon(Icons.down, 16.dp, Ink.ivory.copy(alpha = .7f))
        }
        }
        val filtersName = tr("Filters")
        if (filterable) Box(Modifier.pressable(22.dp) { filters() }.semantics { contentDescription = filtersName }.size(44.dp).then(if (head != null && !filtered) Modifier.glassy(RoundedCornerShape(22.dp)) else Modifier.background(if (filtered) Ink.pandan else Ink.raised, RoundedCornerShape(22.dp))), Alignment.Center) { Icon(Icons.options, 20.dp, if (filtered) Ink.on else Ink.ivory) }
    }
    if (store.christmasDressed) FairyLights(Modifier.align(Alignment.TopCenter).statusBarsPadding())
    pullMark() }
}

/** [x] as Explore opens it: a manga planned on AniList by its number there. */
private fun openable(x: Listed): Title = x.title.let { t -> t.url.removePrefix("anilist-manga/").takeIf { t.source == TRACKED && it != t.url }?.let { t.copy(source = ANILIST, url = it, type = if (x.novel) NovelParts.KIND else t.type) } ?: t }

/** In a tracker's catalog, for one not signed in there: what signing in would add, and the way to it. */
@Composable
private fun LinkTracker(t: Tracker, modifier: Modifier, open: () -> Unit) {
    val type = LocalType.current
    Row(modifier.widthIn(max = 560.dp).fillMaxWidth().pressable(20.dp, onClick = open).background(Ink.raised, RoundedCornerShape(20.dp)).padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        TrackerLogo(t, 36.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { Txt(tr("Have a {1} account?", t.label), type.label, maxLines = 2); Txt(tr("Sign in to see your lists here"), type.small, maxLines = 2) }
        Icon(Icons.forward, 18.dp, Ink.mute)
    }
}

/** Explore's filters of a search, [s]'s own (Explore's search page, and Search's Explore): what opens the sheet of them, and those in use, each taken away with a press. */
fun findFilters(store: Store, nav: Nav, s: Screen.ExploreFind): Pair<() -> Unit, List<Pair<String, () -> Unit>>> {
    val seek = s.seek
    val ani = AniFilters(s.what, seek) { f -> s.seek = f(s.seek) }
    // All of them in one panel that stays open while they are chosen.
    fun filters() { nav.filters = FilterPanel({ seekGroups(store, s.what, s.seek, { f -> s.seek = f(s.seek) }, ahead = 1) }) { s.seek = Seek(); s.kind = null } }
    val inUse = listOfNotNull(
        seek.genre?.let { tr(it) to { s.seek = s.seek.copy(genre = null) } }, seek.topic?.let { tr(it) to { s.seek = s.seek.copy(topic = null) } }, seek.year?.let { "$it" to { s.seek = s.seek.copy(year = null) } },
        seek.rating?.let { tr("★ {1} and up", it) to { s.seek = s.seek.copy(rating = null) } }, seek.language?.let { tr(exploreLanguages.getValue(it)) to { s.seek = s.seek.copy(language = null) } },
        seek.country?.let { countryShown(it) to { s.seek = s.seek.copy(country = null) } },
    ) + ani.inUse()
    return ::filters to inUse
}

/** AniList's own filters in use, for anime and manga ([seekGroups] lists them all): its format, where it stands, and an anime's season; [set] changes what is chosen. */
private class AniFilters(val what: Exploring, val seek: Seek, val set: ((Seek) -> Seek) -> Unit) {
    private val manga get() = what != Exploring.Anime
    /** None for light novels: they are all one. */
    private val formats get() = when (what) { Exploring.Anime -> animeFormats; Exploring.Manga -> mangaFormats; else -> null }
    /** Those in use (Topic is among the others'), each taken away with a press. */
    fun inUse(): List<Pair<String, () -> Unit>> = listOfNotNull(
        seek.format?.let { formats?.get(it) }?.let { tr(it) to { set { s -> s.copy(format = null) } } },
        seek.status?.let { tr(aniStatus(it, manga)) to { set { s -> s.copy(status = null) } } },
        seek.season?.let { aniSeasons[it] }?.let { tr(it) to { set { s -> s.copy(season = null) } } },
    )
}

/** One of a few, side by side in one pill: films, shows or both. */
@Composable
private fun Segments(all: List<Pair<String, Boolean>>, onPick: (Int) -> Unit) = SlidingChoice(all.map { it.first }, all.indexOfFirst { it.second }.coerceAtLeast(0), pick = onPick)

/** Explore's search: titles by name from TMDB, or AniList for anime, as SkyStream Dev's; searched once typing rests. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExploreFindScreen(s: Screen.ExploreFind, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp
    val card = gridCard(); val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val field = remember { FocusRequester() }; val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current; val keys = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { if (s.opened == null || !back.take()) field.take() }
    var made by remember { mutableIntStateOf(0) }
    suspend fun ask(q: String) = s.ask(store, q)
    // Typing searches once it rests; the keyboard's search key, and a filter, at once.
    LaunchedEffect(Unit) {
        var had = made; var hadSeek = Triple(s.seek, s.kind, s.order)
        snapshotFlow { Triple(s.query.text.toString().trim(), made, Triple(s.seek, s.kind, s.order)) }.collectLatest { (q, m, f) ->
            if (m == had && f == hadSeek) { delay(700); if (q.length == 1) return@collectLatest }
            had = m; hadSeek = f; ask(q)
        }
    }
    // Explore's filters, its own: a sheet to choose from, as Explore's.
    val seek = s.seek
    val (filters, inUse) = findFilters(store, nav, s)
    val anime = !s.what.tmdb; val shorts = s.what == Exploring.Shorts
    fun make(q: String) { if (q.isBlank()) return; if (s.query.text.toString() != q) s.query.setTextAndPlaceCursorAtEnd(q); store.searched(q); made++; keys?.hide(); if (!store.platform.keys) focus.clearFocus() }
    if (store.platform.keys) LaunchedEffect(made) { if (made > 0) { snapshotFlow { s.pager?.items?.isNotEmpty() == true }.first { it }; first.take() } }
    LaunchedEffect(grid, s.pager) {
        val p = s.pager ?: return@LaunchedEffect
        snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to p.items.size }.collect { (last, size) -> if (p.failed == null && last >= size - 18) p.next() }
    }
    val tall = 1.5f
    Column(Modifier.fillMaxSize().ground().clearOfTop().padding(top = if (wide) 28.dp else 14.dp)) {
        // The box at the top, beside the way back: what this page is for says itself.
        Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BackKey(nav)
            Field(s.query, when (s.what) { Exploring.Films -> tr("Name of a film or show"); Exploring.Shorts -> tr("Name of a short drama"); Exploring.Anime -> tr("Name of an anime"); Exploring.Manga -> tr("Name of a manga"); Exploring.Novels -> tr("Name of a novel") }, Modifier.weight(1f, fill = false).widthIn(max = 760.dp).fillMaxWidth().focusRequester(field), icon = Icons.search, onClear = { s.query.setTextAndPlaceCursorAtEnd("") }, badge = if (anime) "AniList" else "TMDB") { make(s.query.text.toString().trim()) }
        }
        val drag = rememberLazyListState()
        LazyRow(Modifier.mouseDrags(drag).padding(top = 16.dp, bottom = 10.dp).focusGroup(), drag, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!anime && !shorts) {
                item { Segments(listOf(tr("All") to (s.kind == null), tr("Films") to (s.kind == "movie"), tr("Shows") to (s.kind == "tv"))) { s.kind = listOf(null, "movie", "tv")[it] } }
                item { Spacer(Modifier.width(4.dp)) }
            }
            if (s.what.filtered(store.adult)) item { Chip(tr("Filters"), seek.any, icon = Icons.options) { filters() } }
            for ((name, off) in inUse) item(key = "off-$name") { Chip(name, true, after = Icons.close) { off() } }
            // Nothing typed: all that fits the filters, in an order to choose.
            if (seek.any && s.query.text.isBlank()) item(key = " order") { SlidingChoice(FindOrder.entries.map { it.label }, s.order.ordinal, height = 36.dp) { s.order = FindOrder.entries[it] } }
        }
        val p = s.pager; val typed = s.query.text.isBlank() && !seek.any
        // As many across as fit (three at least on a phone), each widened to fill the row: no gap beside them.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) { val (cols, w) = filling(maxWidth - edge * 2, card, false, if (wide) 1 else 3)
        Margins(14.dp, 70.dp) { androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            androidx.compose.foundation.lazy.grid.GridCells.Fixed(cols), Modifier.fillMaxSize().scrollBar(grid), grid, PaddingValues(edge, 8.dp, edge, 60.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // The film series the words name, atop the films found ("marvel", "fast and furious").
            if (!typed && s.asked.isNotEmpty() && s.what == Exploring.Films && s.kind != "tv") item(key = " series", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { SeriesFound(rememberSeries(s.asked), 0.dp, nav) }
            if (typed) {
                // Nothing typed: what was searched before, the Search tab's too.
                val before = store.saved.searches.take(12)
                if (before.isNotEmpty()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(top = 10.dp), Arrangement.spacedBy(14.dp)) {
                        Txt(tr("Searched before"), type.row)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { for (q in before) Chip(q, false, icon = Icons.clock) { make(q) } }
                    }
                }
            } else if (s.failed != null) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { Txt(s.failed!!, type.body, maxLines = 4) }
            else if (p == null) { if (s.busy) items(14, contentType = { 1 }) { Bone(Modifier.size(w, w * tall), 10.dp) } }
            else if (p.items.isEmpty() && !p.more) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { Txt(if (s.asked.isEmpty()) tr("Nothing matches these choices") else tr("Nothing found for “{1}”.", s.asked), type.body) }
            else {
                val items = p.items
                items(items.size, key = { items[it].url }, contentType = { 0 }) { i ->
                    val t = items[i]
                    PosterCard(t, w, if (s.opened == t.key) Modifier.focusRequester(back) else if (i == 0) Modifier.focusRequester(first) else Modifier, tall = tall) { if (s.asked.isNotEmpty()) store.searched(s.asked); s.opened = t.key; nav.push(Screen.DetailsOf(t)) }
                }
                if (p.more) items(7, contentType = { 1 }) { Bone(Modifier.size(w, w * tall), 10.dp) }
            }
        } } }
    }
}

/** A title of Explore's: what is known of it, and which sources have it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExploredScreen(screen: Screen.DetailsOf, nav: Nav) {
    val start = screen.title
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    var error by remember { mutableStateOf<String?>(null) }; var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { store.opensPage(start) }
    LaunchedEffect(attempt) { error = null; if (screen.details == null) try { screen.details = store.details(start) } catch (e: CancellationException) { throw e } catch (t: Throwable) { error = t.message ?: tr("Could not open this title") } }
    val d = screen.details; val t = d?.title ?: start
    // Its trailer, looked for at once rather than once its details are there.
    LaunchedEffect(Unit) { if (!start.read) store.trailerSoon(start) }
    val about = if (d != null) store.explore.about(start) else null
    val seeker = screen.seeker ?: remember { Seeker(store, start) }.also { screen.seeker = it }
    // Once it has been looked at for a moment; by its own name alone where nothing more is told.
    LaunchedEffect(d != null, error != null) { if (d != null || error != null) { delay(500); seeker.run(about?.names ?: store.explore.about(start)?.names ?: listOf(start.name), t.year) } }
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { if (screen.opened == null || !back.take()) first.take() }
    // Wide, its trailer plays behind the page where its art was: the art goes meanwhile.
    val hero = remember(t.key) { Hero(!store.prefs.trailerSound, store.prefs.trailer.dubbed) }
    val art = rememberTitleArt(screen, d, error != null)
    val picture = rememberAmbient { art.light(t, wide && !hero.showing) }
    val edge = if (wide) 56.dp else 20.dp
    fun watch(at: Title, from: String) { screen.opened = from; if (from != "watch") store.choseCard(at); store.lend(at, t.poster, d?.background); store.startIn(at, store.prefs.mediaNow); nav.push(Screen.DetailsOf(at.copy(poster = at.poster ?: t.poster))) }
    /** Watch: a film plays at once (its page with Play on it was a second press, and a second wait); a series' page opens, to choose an episode, as all do from Watch on's cards. */
    fun watchBest(at: Title) {
        if (!start.isFilm || t.read) { watch(at, "watch"); return }
        screen.opened = "watch"; store.lend(at, t.poster, d?.background); store.startIn(at, store.prefs.mediaNow)
        val own = at.copy(poster = at.poster ?: t.poster)
        nav.push(store.known(own)?.let { k -> filmPlay(store, own, k) ?: Screen.DetailsOf(own) } ?: Screen.Opening(own, film = true))
    }
    // The stream add-ons' film, pressed in Watch on: its streams listed here at once, by add-on, as Play held lists them on its own page.
    val scope = rememberCoroutineScope()
    fun choose(at: Title, from: String) {
        store.choseCard(at); screen.opened = from; store.lend(at, t.poster, d?.background); store.startIn(at, store.prefs.mediaNow)
        val own = at.copy(poster = at.poster ?: t.poster); val film = Episode(own.name, null, null, own.url, null, null, null)
        chooseStream(store, nav, scope, own, own.url, film) { chosen -> nav.push(Screen.Play(own, listOf(film), 0, store.progress(own)?.positionMs ?: 0, d?.background, chosen = chosen)) }
    }
    fun search() { nav.searchFor(t.name) }
    // The stream add-ons, asked by the title's IMDb id, before the sources that are searched by name.
    // An anime with no IMDb id (AniList's): by its Kitsu id, as anime add-ons know it.
    val kitsu by produceState<String?>(null, d) { val a = d?.ids?.get("anilist"); if (a != null && d.ids["imdb"] == null && !t.read) value = store.kitsuOf(a) }
    val viaAddons = (d?.ids?.get("imdb") ?: kitsu)?.let { store.viaAddons(t, it) }
    // Nuvio's scrapers by the same IMDb id, given TMDB's number where Explore has it.
    val viaNuvio = d?.ids?.get("imdb")?.let { store.viaNuvio(t, it, d.ids["tmdb"] ?: t.url.substringAfter('/').takeIf { t.source == TMDB && it.all(Char::isDigit) }) }
    // In the person's order (Watch on's cards held and arranged), else Nuvio, Stremio, then the rest as they were found.
    // With none of their kind added, Nuvio and Stremio are there all the same: pressed, they open Extensions where theirs are added.
    val adding = if (t.read) emptyMap() else listOfNotNull(
        if (store.hasNuvio) null else Kind.Nuvio to (Source(NUVIO, "nuvio", null, false, emptyList(), null, listOf("Movie", "TvSeries"), NUVIO_STREAMS) to t),
        if (store.hasStremio) null else Kind.Stremio to (Source(STREMIO, "stremio", null, false, emptyList(), null, listOf("Movie", "TvSeries"), ADDON_STREAMS) to t),
    ).associate { (k, v) -> v.first.id to (k to v) }
    val found = store.inWatchOrder((listOfNotNull(viaNuvio, viaAddons) + adding.values.map { it.second } + seeker.found.filter { it.first.server == null }).distinctBy { it.first.id }) { it.first.id }
    val best = found.firstOrNull { it.first.id !in adding }
    // What Watch opens, asked of its source while this page is read: its episodes, or its film, are there at the press. Asked only then,
    // it waited behind the other sources still being searched (the owner's iPhone, Eclipsia).
    if (store.earlyOnPages) LaunchedEffect(best?.first?.id) { best?.let { (_, at) -> delay(300); store.readyPage(at) } }
    // The same title on one of the person's own servers, by TMDB's number where a share knows it.
    val owned by produceState<Pair<MediaServer, Title>?>(null, d) { if (d != null && !t.read && store.saved.servers.isNotEmpty()) value = store.library.owned(t.name, t.year, d.ids + listOfNotNull(if (t.source == TMDB) "tmdb" to t.url.substringAfter('/') else null)).firstOrNull() }
    val series = rememberSeries(t, d)
    // How its name is shown, for the poster beside it ([sidePoster]).
    var named by remember(t.key) { mutableStateOf(0) }
    val page = androidx.compose.foundation.lazy.rememberLazyListState()
    val bar = rememberNameBar(t, page)
    val head = @Composable { m: Modifier ->
        Column(m) {
            Box(bar.ofName) { TitleName(t, d) { how, logo -> named = how; bar.named(how, logo) } }
            // Its scores on IMDb, Rotten Tomatoes, Metacritic, TMDB and the rest, as a source's title shows them; its own score among them, not beside. Each opens its page in StreamLah's own browser.
            val scores by produceState(emptyList<Score>(), d) { if (d != null) value = store.scoresOf(t, d) { value = it } }
            Meta(if (scores.isNotEmpty()) t.copy(score = null) else t, d?.minutes, Modifier.padding(top = 12.dp), d?.rating)
            ArrivingPart(scores.isNotEmpty()) { Scores(scores, Modifier.padding(top = 10.dp)) { s -> s.page?.let { nav.push(Screen.Site(it)) } } }
            // The series it is in: Part 5 of 10 · its collection, and a universe's.
            ArrivingPart(series.second.isNotEmpty()) { SeriesLines(t, series, nav, Modifier.padding(top = 10.dp).widthIn(max = 620.dp)) }
            about?.line?.let { Txt(it, type.label.copy(color = Ink.ivory.copy(alpha = .8f)), Modifier.padding(top = 10.dp), 2) }
            FlowRow((if (wide) Modifier else Modifier.fillMaxWidth()).padding(top = 20.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(10.dp)) {
                Button(if (best != null) (if (t.read) tr("Read") else tr("Watch")) else if (seeker.done) tr("Not on your sources") else tr("Looking for it"), if (t.read) Icons.book else Icons.play, Look.Primary, (if (wide) Modifier else Modifier.fillMaxWidth()).focusRequester(first), best != null) { best?.let { watchBest(it.second) } }
                owned?.let { (s, at) -> Button(tr("On {1}", s.name), Icons.library, modifier = if (wide) Modifier else Modifier.weight(1f)) { watch(at, "owned") } }
                if (d != null && !t.read) TrailerButton(t, d, nav, if (wide) Modifier else Modifier.weight(1f))
                if (shareable(store, t)) Button(tr("Share"), Icons.share, modifier = if (wide) Modifier else Modifier.weight(1f)) { shareTitle(store, nav, t) }
                // A remote reaches the trailer's language, Fullscreen and sound here, not at the top.
                if (wide && store.platform.isTv) HeroKeys(hero, nav, inRow = true) { first.take() }
                // Where Simkl's catalog brought it: its page there, as Simkl asks of who shows its titles.
                store.explore.catalogs.simklPage(start)?.let { page -> Button(tr("View on {1}", "Simkl"), Icons.forward, modifier = if (wide) Modifier else Modifier.weight(1f)) { nav.open(store, "Simkl", page) } }
                // MangaBaka's own titles say whose they are, as it asks: a line of its own on a phone, where half of one cut its name.
                if (t.source == BAKA) Button(tr("View on {1}", "MangaBaka"), Icons.forward, modifier = if (wide) Modifier else Modifier.fillMaxWidth()) { nav.open(store, "MangaBaka", bakaPage(t)) }
                if (seeker.done && best == null) Button(tr("Search"), Icons.search, modifier = if (wide) Modifier else Modifier.weight(1f)) { search() }
            }
            if (error != null) Column(Modifier.padding(top = 14.dp).widthIn(max = 620.dp)) { Said(error!!, false); Spacer(Modifier.height(10.dp)); Button(tr("Try again")) { attempt++ } }
            if (d == null && error == null) Column(Modifier.padding(top = 22.dp).widthIn(max = 620.dp), Arrangement.spacedBy(10.dp)) { for (part in listOf(1f, .94f, .6f)) Bone(Modifier.fillMaxWidth(part).height(13.dp)) }
            d?.plot?.let { var all by remember { mutableStateOf(false) }; Copyable { Txt(remember(it) { story(it) }, type.body.copy(color = Ink.ivory.copy(alpha = .8f)), Modifier.padding(top = 18.dp).widthIn(max = 620.dp).then(if (store.platform.isTv) Modifier else Modifier.tappedOver { all = !all }), if (all) 60 else if (wide) 5 else 4) } }
            val line = d?.let { (it.tags.take(4).map { g -> tr(g) } + listOfNotNull(about?.seasons, it.status?.let { s -> tr(if (s == "Completed") "Ended" else s) })).joinToString("   ") }.orEmpty()
            if (line.isNotEmpty()) Txt(line, type.small, Modifier.padding(top = 12.dp), 2)
        }
    }
    Box(Modifier.fillMaxSize().ambient(picture)) { if (wide && !t.read) PageTrailer(t, d, hero, page); Margins(200.dp, 110.dp) { LazyColumn(Modifier.fillMaxSize().underBar(bar).scrollBar(page), page, contentPadding = PaddingValues(bottom = 60.dp)) {
        item(key = "head") {
            if (wide) WideHero(hero) { poster -> Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 48.dp, bottom = 30.dp), Arrangement.spacedBy(40.dp), Alignment.Top) { head(Modifier.weight(1f)); SidePoster(t, sidePoster(named, art.wide, art.settled), poster) } }
            else BoxWithConstraints {
                val w = maxWidth; val h = if (art.tall) minOf(w * 1.05f, 440.dp) else w * .72f + barHeight()
                PhoneHero(t, d, w, h, art, edge, nav)
                Column(Modifier.padding(start = edge, end = edge, top = h - 64.dp, bottom = 20.dp)) { head(Modifier.fillMaxWidth()) }
            }
        }
        // Steady under a remote: the line is there from the start.
        item(key = "where") {
            Column(Modifier.padding(bottom = 26.dp)) {
                Row(Modifier.padding(start = edge, end = edge, bottom = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Txt(if (t.read) tr("Read on") else tr("Watch on"), type.row)
                    Txt(when { store.sources.isEmpty() -> tr("Add extensions first"); seeker.done && best == null -> tr("None of your sources has it"); seeker.done -> counted(found.count { it.first.id !in adding }, "source"); seeker.left > 0 -> tr("{1} still to ask", counted(seeker.left, "source")); else -> "" }, type.small)
                }
                // Held, a card is arranged as a television's home row is (Arrange.kt): the order is the person's, for every title.
                val drag = rememberLazyListState(); val cardW = 240.dp
                val arr = rememberRowArranging(drag, cardW, 10.dp, { found.map { it.first.id } }) { store.arrangeWatch(it) }
                val moving = arr.moving
                if (moving != null) {
                    Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Txt(tr("Drag it into place, or use the arrows"), type.small, Modifier.weight(1f), 2)
                        Button(tr("Done"), Icons.check, Look.Primary) { arr.done() }
                    }
                }
                val shown = arr.shown(found) { it.first.id }
                // A card that comes in front of the others (Nuvio's, once the title's IMDb id is known) is shown: the row isn't
                // left on the one that was first, the new one hidden off its start.
                val first = shown.firstOrNull()?.first?.id
                LaunchedEffect(first) { if (first != null && moving == null && drag.firstVisibleItemIndex <= 1) drag.scrollToItem(0) }
                if (found.isNotEmpty()) Margins(edge, edge) { LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(horizontal = edge, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(shown.size, key = { shown[it].first.id }) { i ->
                        val (s, at) = shown[i]; val me = s.id == moving
                        // The gesture isn't started again as sources answer (the row grows while they are asked): a drag goes on to its end.
                        Box(arranged(arr, s.id, Unit).width(cardW)) {
                            Row((if (screen.opened == s.id) Modifier.focusRequester(back) else Modifier).fillMaxWidth().pressable(16.dp, onLong = { arr.hold(s.id) }) {
                                if (moving != null) { if (me) arr.done() else arr.moving = s.id }
                                else if (s.id in adding) nav.push(Screen.Extensions(adding.getValue(s.id).first))
                                else if (s.byId && at.url.startsWith("movie|")) choose(at, s.id) else watch(at, s.id)
                            }.background(Ink.raised, RoundedCornerShape(16.dp)).then(if (me) Modifier.border(2.dp, Ink.pandan, RoundedCornerShape(16.dp)) else Modifier).padding(start = 12.dp, end = 18.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                Logo(store.homeSources.firstOrNull { it.id == s.id }?.iconUrl ?: s.iconUrl, s.name, 36.dp)
                                Column(Modifier.weight(1f)) { Txt(s.name, type.label, maxLines = 1); Txt(if (s.id in adding) tr("Add extensions") else listOfNotNull(at.year?.toString(), qualityTag(at.quality), dubTag(at.dub), s.lang?.uppercase()).joinToString("  ·  ").ifEmpty { at.name }, type.small, Modifier.padding(top = 2.dp), 1) }
                            }
                            ArrangeArrows(arr, s.id)
                        }
                    }
                } } else if (!seeker.done) Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(10.dp)) { repeat(if (wide) 4 else 2) { Bone(Modifier.size(150.dp, 60.dp), 16.dp) } }
            }
        }
        if (!d?.facts.isNullOrEmpty()) item(key = "facts") { Facts(d.facts, edge) }
        if (!d?.cast.isNullOrEmpty()) item(key = "cast") { CastRow(d.cast, t, edge, store.explore.castOpens(t, d.ids, nav)) }
        if (!d?.family.isNullOrEmpty()) item(key = "family") { val how = remember(d) { d.family.associate { it.second.key to it.first } }; TitleRow(tr("Related"), d.family.map { it.second }, cardWidth(), edge, {}, note = { how[it.key] }) { nav.push(Screen.DetailsOf(it)) } }
        if (series.second.isNotEmpty()) item(key = "series") { SeriesRow(series, edge, nav) }
        // In this profile's order: those that fit it best first, a few marked For you; those it saw at the end, ticked.
        if (!d?.related.isNullOrEmpty()) item(key = "related") {
            val fy = if (store.space == null) store.forYou.of(t.source == ANILIST) else Picks.None
            val (order, marked, seen) = remember(d.related, fy) { fy.arrange(d.related) }
            // Put in order once For you is known: a row of its own then, from its start, not kept where the first order had it.
            key(order.map { it.key }) { TitleRow(tr("More like this"), order, cardWidth(), edge, {}, badge = { if (it.key in marked) tr("For you") else null }, done = { it.key in seen }) { nav.push(Screen.DetailsOf(it)) } }
        }
    } }
    BackBar(nav, page, bar, start = first) { m -> if (wide && page.firstVisibleItemIndex == 0) HeroKeys(hero, nav, m) } }
}

/** More that is known of a title (its studio, when it aired, who made it, its other names), a few to a line. Each takes a remote's focus, so it goes through them; elsewhere they can be chosen and copied. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Facts(facts: List<Pair<String, String>>, edge: androidx.compose.ui.unit.Dp) {
    val type = LocalType.current; val wide = LocalWide.current
    Column(Modifier.padding(start = edge, end = edge, bottom = 26.dp)) {
        Txt(tr("Details"), type.row, Modifier.padding(bottom = 14.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = 10.dp; val across = if (wide) maxOf(2, (maxWidth / 230.dp).toInt()).coerceAtMost(5) else 2
            val w = (maxWidth - gap * (across - 1)) / across
            // A remote goes through them one by one; elsewhere their words can be chosen and copied (another of its names, to search by), which a press would take.
            val tv = LocalStore.current.platform.keyed
            Copyable { FlowRow(Modifier.focusGroup(), Arrangement.spacedBy(gap), Arrangement.spacedBy(gap)) {
                for ((name, value) in facts) Column(Modifier.width(w).then(if (tv) Modifier.pressable(14.dp) {} else Modifier).background(Ink.raised, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 11.dp)) {
                    Txt(name, type.small.copy(color = Ink.mute), maxLines = 1)
                    Txt(value, type.label, Modifier.padding(top = 3.dp), 4)
                }
            } }
        }
    }
}

/** A category Explore has nothing of yet: novels, and music (whose own page is its Home). */
@Composable
private fun NothingToExplore(nav: Nav, media: Media) {
    val type = LocalType.current; val wide = LocalWide.current; val first = nav.entry
    val store = LocalStore.current
    if (store.platform.keys) LaunchedEffect(media) { first.take() }
    Box(Modifier.fillMaxSize().ground()) {
        Column(if (wide) Modifier.align(Alignment.CenterStart).padding(start = 48.dp).widthIn(max = 480.dp) else Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 130.dp)) {
            Box(Modifier.padding(bottom = 22.dp).size(64.dp).background(media.color.copy(alpha = .18f), RoundedCornerShape(20.dp)), Alignment.Center) { Icon(media.icon, 30.dp, media.color) }
            Txt(tr("Explore has nothing for {1} yet", media.label), type.hero, maxLines = 3)
            Txt(tr("Your sources' own pages are on Home."), type.body, Modifier.padding(top = 14.dp, bottom = 24.dp), 3)
            Button(tr("Go to {1}", media.label), media.icon, Look.Primary, Modifier.focusRequester(first)) { nav.tab = Tab.Home }
        }
    }
}
