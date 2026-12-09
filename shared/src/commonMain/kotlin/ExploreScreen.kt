package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What there is to watch, whatever the source: films and shows, or anime. */
@Composable
fun ExploreScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val x = store.explore; val anime = store.prefs.exploreAnime
    val seek = nav.seek.copy(language = if (anime) null else store.prefs.exploreLanguage)
    LaunchedEffect(anime, seek, Lang.code) { x.load(anime, seek) }
    val rows = x.rows; val shown = if (store.prefs.banner) x.lead else emptyList()
    val edge = if (wide) 28.dp else 20.dp; val cardW = cardWidth(true)
    val tab = remember { FocusRequester() }
    val first = nav.entry; val back = remember { FocusRequester() }; val start = remember { FocusRequester() }
    val list = rememberAheadState(); val scope = rememberCoroutineScope()
    val top by remember { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 260 } }
    val bannered = shown.isNotEmpty() || rows.isEmpty() && store.prefs.banner && x.failed == null
    LaunchedEffect(Unit) { nav.banner = 0 }
    LaunchedEffect(top, bannered) { nav.stage = top && bannered; if (!bannered) nav.art = null }
    LaunchedEffect(bannered, rows.isEmpty()) { if (!bannered) rows.firstOrNull()?.pager?.items?.firstOrNull()?.let { nav.lead = it } }
    val onFocus = remember { { t: Title -> if (!nav.stage) nav.lead = t } }
    // Which of the choices was opened: the focus goes back to it.
    val drops = remember { List(4) { FocusRequester() } }; var drop by remember { mutableIntStateOf(-1) }
    if (store.platform.keys) {
        var had by remember { mutableStateOf(false) }
        LaunchedEffect(rows.isNotEmpty()) { if (rows.isNotEmpty() && !had) { had = true; if (nav.opened == null || !back.take()) first.take() } }
        LaunchedEffect(nav.closedSheet) { if (drop >= 0) { drops[drop].take(); drop = -1 } }
    }
    store.platform.BackHandler(!top) { scope.launch { list.scrollToItem(0); first.take() } }
    fun pick(n: Int, name: String, all: List<Pair<String, () -> Unit>>, at: Int) { drop = n; nav.sheet = Sheet(name, null, all, at) }
    val kinds = if (anime) animeGenres else genres.keys.toList()
    val genreNow = seek.genre?.let { tr(it) } ?: tr("Genre"); val yearNow = seek.year?.toString() ?: tr("Year"); val ratingNow = seek.rating?.let { tr("★ {1} and up", it) } ?: tr("Rating"); val languageNow = seek.language?.let { tr(exploreLanguages.getValue(it)) } ?: tr("Language")
    fun pickGenre() = pick(0, tr("Genre"), listOf(tr("All") to { nav.seek = nav.seek.copy(genre = null) }) + kinds.map { g -> tr(g) to { nav.seek = nav.seek.copy(genre = g) } }, seek.genre?.let { kinds.indexOf(it) + 1 } ?: 0)
    fun pickYear() { val years = (store.platform.today().take(4).toInt() downTo 1960).toList(); pick(1, tr("Year"), listOf(tr("Any") to { nav.seek = nav.seek.copy(year = null) }) + years.map { y -> "$y" to { nav.seek = nav.seek.copy(year = y) } }, seek.year?.let { years.indexOf(it) + 1 } ?: 0) }
    fun pickRating() { val marks = listOf(9, 8, 7, 6, 5); pick(2, tr("Rating"), listOf(tr("Any") to { nav.seek = nav.seek.copy(rating = null) }) + marks.map { r -> tr("★ {1} and up", r) to { nav.seek = nav.seek.copy(rating = r) } }, seek.rating?.let { marks.indexOf(it) + 1 } ?: 0) }
    fun pickLanguage() { val codes = exploreLanguages.keys.toList(); pick(3, tr("Made in"), listOf(tr("Any language") to { store.setPrefs { it.copy(exploreLanguage = null) } }) + codes.map { c -> tr(exploreLanguages.getValue(c)) to { store.setPrefs { it.copy(exploreLanguage = c) } } }, seek.language?.let { codes.indexOf(it) + 1 } ?: 0) }
    fun reset() { nav.seek = Seek(); store.setPrefs { it.copy(exploreLanguage = null) } }
    // On a phone's picture one button stands for them all.
    fun filters() { nav.sheet = Sheet(tr("Filters"), null, listOfNotNull(
        (tr("Genre") + seek.genre?.let { "  ·  " + tr(it) }.orEmpty()) to { pickGenre() }, (tr("Year") + seek.year?.let { "  ·  $it" }.orEmpty()) to { pickYear() }, (tr("Rating") + seek.rating?.let { "  ·  " + tr("★ {1} and up", it) }.orEmpty()) to { pickRating() },
        if (anime) null else (tr("Language") + seek.language?.let { "  ·  " + tr(exploreLanguages.getValue(it)) }.orEmpty()) to { pickLanguage() }, if (seek.any) tr("Reset") to { reset() } else null)) }
    val open: (Title) -> Unit = { nav.push(Screen.DetailsOf(it)) }
    fun find() = nav.push(Screen.ExploreFind(anime))
    val (pulls, pullMark) = rememberPull(x.busy) { x.load(anime, seek, again = true) }
    Box { Margins(60.dp, 64.dp) { LazyColumn(Modifier.fillMaxSize().then(pulls), list, contentPadding = PaddingValues(bottom = 110.dp)) {
        item(key = "head", contentType = 1) {
            Column {
                val head = @Composable {
                    Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).clearOfTop().padding(top = if (wide) 18.dp else 10.dp, bottom = if (wide) 0.dp else 14.dp).focusProperties { onEnter = { if (requestedFocusDirection == FocusDirection.Up) tab.requestFocus() } }.focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        item { Chip(tr("Films & shows"), !anime, (if (!anime) Modifier.focusRequester(tab) else Modifier).then(if (shown.isEmpty() && !anime) Modifier.focusRequester(first) else Modifier)) { nav.seek = Seek(); store.setPrefs { it.copy(exploreAnime = false) } } }
                        item { Chip(tr("Anime"), anime, (if (anime) Modifier.focusRequester(tab) else Modifier).then(if (shown.isEmpty() && anime) Modifier.focusRequester(first) else Modifier)) { nav.seek = Seek(); store.setPrefs { it.copy(exploreAnime = true) } } }
                        item { Spacer(Modifier.width(6.dp)) }
                        item { Chip(genreNow, seek.genre != null, Modifier.focusRequester(drops[0])) { pickGenre() } }
                        item { Chip(yearNow, seek.year != null, Modifier.focusRequester(drops[1])) { pickYear() } }
                        item { Chip(ratingNow, seek.rating != null, Modifier.focusRequester(drops[2])) { pickRating() } }
                        if (!anime) item { Chip(languageNow, seek.language != null, Modifier.focusRequester(drops[3])) { pickLanguage() } }
                        if (seek.any) item { Chip(tr("Reset"), false) { reset() } }
                        item { Spacer(Modifier.width(6.dp)) }
                        item { Box(Modifier.pressable(22.dp) { find() }.size(44.dp).background(Ink.raised, RoundedCornerShape(22.dp)), Alignment.Center) { Icon(Icons.search, 19.dp) } }
                    } }
                }
                if (wide) head()
                // On a phone they stay at the top, over the picture.
                else if (!bannered) Spacer(Modifier.clearOfTop().height(68.dp))
                Box(if (wide) Modifier else Modifier.fadesAway(list, 420.dp)) { if (shown.isNotEmpty()) Banner(shown, nav, edge, Modifier.focusRequester(first), open) else if (bannered) BannerBones(edge) }
                Spacer(Modifier.height(if (!bannered) 26.dp else if (wide) 4.dp else 22.dp))
            }
        }
        items(rows.size, key = { rows[it].name }, contentType = { 0 }) { i ->
            val r = rows[i]
            TitleRow(r.name, r.pager.items, cardW, edge, onFocus, if (i == 0) start else null, null, nav.opened to back, r.pager, onAll = { nav.push(Screen.Listing(r.name, if (anime) "AniList" else "TMDB", r.pager)) }) { t -> nav.opened = r.name + t.key; open(t) }
        }
        if (rows.isEmpty()) {
            val why = x.failed
            if (why != null) item(key = "failed") { Column(Modifier.padding(horizontal = edge, vertical = 30.dp)) { Txt(why, type.body, maxLines = 4); Spacer(Modifier.height(16.dp)); Button(tr("Try again"), null, Look.Primary) { x.load(anime, seek, true) } } }
            else item(key = "bones") { Column(Modifier.padding(horizontal = edge)) {
                Bone(Modifier.padding(bottom = 10.dp).size(150.dp, 20.dp)); Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 3) { Bone(Modifier.size(cardW, cardW * 1.5f), 10.dp) } }
            } }
        }
    } }
    if (!wide) HeadBar(list, edge) {
        Chip(tr("Films & shows"), !anime) { if (anime) { nav.seek = Seek(); store.setPrefs { it.copy(exploreAnime = false) } } }
        Chip(tr("Anime"), anime) { if (!anime) { nav.seek = Seek(); store.setPrefs { it.copy(exploreAnime = true) } } }
        Spacer(Modifier.weight(1f))
        Box(Modifier.pressable(22.dp) { find() }.size(44.dp).background(Ink.raised, RoundedCornerShape(22.dp)), Alignment.Center) { Icon(Icons.search, 19.dp) }
        Box(Modifier.pressable(22.dp) { filters() }.size(44.dp).background(if (seek.any) Ink.pandan else Ink.raised, androidx.compose.foundation.shape.RoundedCornerShape(22.dp)), Alignment.Center) { Icon(Icons.options, 20.dp, if (seek.any) Ink.on else Ink.ivory) }
    }
    pullMark() }
}

/** Explore's search: titles by name from TMDB, or AniList for anime, as SkyStream Dev's; searched once typing rests. */
@Composable
fun ExploreFindScreen(s: Screen.ExploreFind, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp
    val cardW = cardWidth(); val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val field = remember { FocusRequester() }; val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current; val keys = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { if (s.opened == null || !back.take()) field.take() }
    var made by remember { mutableIntStateOf(0) }
    suspend fun ask(q: String) {
        val key = Triple(q, s.seek, s.kind)
        if (key == s.askedFor && (s.pager != null || q.isEmpty())) return
        s.asked = q; s.askedFor = key; s.failed = null; s.pager = null
        if (q.isEmpty()) return
        s.busy = true
        try { s.pager = store.explore.find(s.anime, q, s.seek, s.kind) } catch (e: TimeoutCancellationException) { s.failed = tr("It took too long to answer") } catch (e: CancellationException) { if (s.askedFor == key) s.askedFor = null; throw e } catch (t: Throwable) { s.failed = t.message ?: tr("Couldn't be reached") } finally { s.busy = false }
    }
    // Typing searches once it rests; the keyboard's search key, and a filter, at once.
    LaunchedEffect(Unit) {
        var had = made; var hadSeek = s.seek to s.kind
        snapshotFlow { Triple(s.query.text.toString().trim(), made, s.seek to s.kind) }.collectLatest { (q, m, f) ->
            if (m == had && f == hadSeek) { delay(700); if (q.length == 1) return@collectLatest }
            had = m; hadSeek = f; ask(q)
        }
    }
    // Explore's filters, its own: a sheet to choose from, as Explore's.
    val seek = s.seek
    fun pick(name: String, all: List<Pair<String, () -> Unit>>, at: Int) { nav.sheet = Sheet(name, null, all, at) }
    val kinds = if (s.anime) animeGenres else genres.keys.toList()
    fun pickGenre() = pick(tr("Genre"), listOf(tr("All") to { s.seek = s.seek.copy(genre = null) }) + kinds.map { g -> tr(g) to { s.seek = s.seek.copy(genre = g) } }, seek.genre?.let { kinds.indexOf(it) + 1 } ?: 0)
    fun pickYear() { val years = (store.platform.today().take(4).toInt() + 1 downTo 1960).toList(); pick(tr("Year"), listOf(tr("Any") to { s.seek = s.seek.copy(year = null) }) + years.map { y -> "$y" to { s.seek = s.seek.copy(year = y) } }, seek.year?.let { years.indexOf(it) + 1 } ?: 0) }
    fun pickRating() { val marks = listOf(9, 8, 7, 6, 5); pick(tr("Rating"), listOf(tr("Any") to { s.seek = s.seek.copy(rating = null) }) + marks.map { r -> tr("★ {1} and up", r) to { s.seek = s.seek.copy(rating = r) } }, seek.rating?.let { marks.indexOf(it) + 1 } ?: 0) }
    fun pickLanguage() { val codes = exploreLanguages.keys.toList(); pick(tr("Made in"), listOf(tr("Any language") to { s.seek = s.seek.copy(language = null) }) + codes.map { c -> tr(exploreLanguages.getValue(c)) to { s.seek = s.seek.copy(language = c) } }, seek.language?.let { codes.indexOf(it) + 1 } ?: 0) }
    fun make(q: String) { if (q.isBlank()) return; if (s.query.text.toString() != q) s.query.setTextAndPlaceCursorAtEnd(q); store.searched(q); made++; keys?.hide(); if (!store.platform.keys) focus.clearFocus() }
    if (store.platform.keys) LaunchedEffect(made) { if (made > 0) { snapshotFlow { s.pager?.items?.isNotEmpty() == true }.first { it }; first.take() } }
    LaunchedEffect(grid, s.pager) {
        val p = s.pager ?: return@LaunchedEffect
        snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to p.items.size }.collect { (last, size) -> if (p.failed == null && last >= size - 18) p.next() }
    }
    val tall = 1.5f
    Column(Modifier.fillMaxSize().ground().clearOfTop().padding(top = 28.dp)) {
        PageName(tr("Search"), nav, Modifier.padding(horizontal = edge))
        Txt(if (s.anime) "AniList" else "TMDB", type.small, Modifier.padding(start = edge, top = 4.dp, bottom = 12.dp))
        Field(s.query, if (s.anime) tr("Name of an anime") else tr("Name of a film or show"), Modifier.padding(horizontal = edge).widthIn(max = 760.dp).fillMaxWidth().focusRequester(field), icon = Icons.search, onClear = { s.query.setTextAndPlaceCursorAtEnd("") }) { make(s.query.text.toString().trim()) }
        val drag = rememberLazyListState()
        LazyRow(Modifier.mouseDrags(drag).padding(top = 14.dp, bottom = 10.dp).focusGroup(), drag, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!s.anime) {
                item { Chip(tr("All"), s.kind == null) { s.kind = null } }
                item { Chip(tr("Films"), s.kind == "movie") { s.kind = "movie" } }
                item { Chip(tr("Shows"), s.kind == "tv") { s.kind = "tv" } }
                item { Spacer(Modifier.width(6.dp)) }
            }
            item { Chip(seek.genre?.let { tr(it) } ?: tr("Genre"), seek.genre != null) { pickGenre() } }
            item { Chip(seek.year?.toString() ?: tr("Year"), seek.year != null) { pickYear() } }
            item { Chip(seek.rating?.let { tr("★ {1} and up", it) } ?: tr("Rating"), seek.rating != null) { pickRating() } }
            if (!s.anime) item { Chip(seek.language?.let { tr(exploreLanguages.getValue(it)) } ?: tr("Language"), seek.language != null) { pickLanguage() } }
            if (seek.any || s.kind != null) item { Chip(tr("Reset"), false) { s.seek = Seek(); s.kind = null } }
        }
        val p = s.pager; val typed = s.query.text.isBlank()
        Margins(14.dp, 70.dp) { androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            androidx.compose.foundation.lazy.grid.GridCells.Adaptive(cardW), Modifier.weight(1f).fillMaxWidth(), grid, PaddingValues(edge, 8.dp, edge, 60.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (typed) {
                // Nothing typed: what was searched before, the Search tab's too.
                val before = store.saved.searches.take(12)
                if (before.isNotEmpty()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { Txt(tr("Searched before"), type.row) }
                items(before.size, span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { i -> Pick(before[i], false, icon = Icons.search) { make(before[i]) } }
            } else if (s.failed != null) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { Txt(s.failed!!, type.body, maxLines = 4) }
            else if (p == null) { if (s.busy) items(14, contentType = { 1 }) { Bone(Modifier.size(cardW, cardW * tall), 10.dp) } }
            else if (p.items.isEmpty() && !p.more) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { Txt(tr("Nothing found for “{1}”.", s.asked), type.body) }
            else {
                val items = p.items
                items(items.size, key = { items[it].url }, contentType = { 0 }) { i ->
                    val t = items[i]
                    PosterCard(t, cardW, if (s.opened == t.key) Modifier.focusRequester(back) else if (i == 0) Modifier.focusRequester(first) else Modifier, tall = tall) { store.searched(s.asked); s.opened = t.key; nav.push(Screen.DetailsOf(t)) }
                }
                if (p.more) items(7, contentType = { 1 }) { Bone(Modifier.size(cardW, cardW * tall), 10.dp) }
            }
        } }
    }
}

/** A title of Explore's: what is known of it, and which sources have it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExploredScreen(screen: Screen.DetailsOf, nav: Nav) {
    val start = screen.title
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    var error by remember { mutableStateOf<String?>(null) }; var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) { error = null; if (screen.details == null) try { screen.details = store.details(start) } catch (e: CancellationException) { throw e } catch (t: Throwable) { error = t.message ?: tr("Could not open this title") } }
    val d = screen.details; val t = d?.title ?: start
    // Its trailer, looked for at once rather than once its details are there.
    LaunchedEffect(Unit) { store.trailerSoon(start) }
    val about = if (d != null) store.explore.about(start) else null
    val seeker = screen.seeker ?: remember { Seeker(store, start) }.also { screen.seeker = it }
    // Once it has been looked at for a moment; by its own name alone where nothing more is told.
    LaunchedEffect(d != null, error != null) { if (d != null || error != null) { delay(500); seeker.run(about?.names ?: store.explore.about(start)?.names ?: listOf(start.name), t.year) } }
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { if (screen.opened == null || !back.take()) first.take() }
    // Wide, its trailer plays behind the page where its art was: the art goes meanwhile.
    val hero = remember(t.key) { Hero(!store.prefs.trailerSound) }
    val picture = rememberAmbient { val art = d?.background ?: t.poster; if (art != null) Light(t, art, wide && !hero.showing) else null }
    val edge = if (wide) 56.dp else 20.dp
    fun watch(at: Title, from: String) { screen.opened = from; nav.push(Screen.DetailsOf(at.copy(poster = at.poster ?: t.poster))) }
    fun search() { nav.stack.clear(); nav.query.setTextAndPlaceCursorAtEnd(t.name); nav.foundOpened = null; nav.searchHere = false; nav.tab = Tab.Search; store.find(t.name, null) }
    // The stream add-ons, asked by the title's IMDb id, before the sources that are searched by name.
    val viaAddons = d?.ids?.get("imdb")?.let { store.viaAddons(t, it) }
    val found = listOfNotNull(viaAddons) + seeker.found.filter { it.first.server == null }; val best = found.firstOrNull()
    // The same title on one of the person's own servers, by TMDB's number where a share knows it.
    val owned by produceState<Pair<MediaServer, Title>?>(null, d) { if (d != null && store.saved.servers.isNotEmpty()) value = store.library.owned(t.name, t.year, d.ids + listOfNotNull(if (t.source == TMDB) "tmdb" to t.url.substringAfter('/') else null)).firstOrNull() }
    val head = @Composable { m: Modifier ->
        Column(m) {
            Txt(t.name, type.hero, maxLines = 3)
            Meta(t, d?.minutes, Modifier.padding(top = 12.dp), d?.rating)
            about?.line?.let { Txt(it, type.label.copy(color = Ink.ivory.copy(alpha = .8f)), Modifier.padding(top = 10.dp), 2) }
            FlowRow((if (wide) Modifier else Modifier.fillMaxWidth()).padding(top = 20.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(10.dp)) {
                Button(if (best != null) tr("Watch") else if (seeker.done) tr("Not on your sources") else tr("Looking for it"), Icons.play, Look.Primary, (if (wide) Modifier else Modifier.fillMaxWidth()).focusRequester(first), best != null) { best?.let { watch(it.second, "watch") } }
                owned?.let { (s, at) -> Button(tr("On {1}", s.name), Icons.library, modifier = if (wide) Modifier else Modifier.weight(1f)) { watch(at, "owned") } }
                if (d != null) TrailerButton(t, d, nav, if (wide) Modifier else Modifier.weight(1f))
                // A remote reaches the trailer's sound here, not at the top.
                if (wide && store.platform.isTv) HeroSound(hero, inRow = true) { first.take() }
                if (seeker.done && best == null) Button(tr("Search"), Icons.search, modifier = if (wide) Modifier else Modifier.weight(1f)) { search() }
            }
            if (error != null) Column(Modifier.padding(top = 14.dp).widthIn(max = 620.dp)) { Said(error!!, false); Spacer(Modifier.height(10.dp)); Button(tr("Try again")) { attempt++ } }
            if (d == null && error == null) Column(Modifier.padding(top = 22.dp).widthIn(max = 620.dp), Arrangement.spacedBy(10.dp)) { for (part in listOf(1f, .94f, .6f)) Bone(Modifier.fillMaxWidth(part).height(13.dp)) }
            d?.plot?.let { var all by remember { mutableStateOf(false) }; Txt(it, type.body.copy(color = Ink.ivory.copy(alpha = .8f)), Modifier.padding(top = 18.dp).widthIn(max = 620.dp).then(if (store.platform.isTv) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { all = !all } }), if (all) 60 else if (wide) 5 else 4) }
            val line = d?.let { (it.tags.take(4).map { g -> tr(g) } + listOfNotNull(about?.seasons, it.status?.let { s -> tr(s) })).joinToString("   ") }.orEmpty()
            if (line.isNotEmpty()) Txt(line, type.small, Modifier.padding(top = 12.dp), 2)
        }
    }
    val page = androidx.compose.foundation.lazy.rememberLazyListState()
    Box(Modifier.fillMaxSize().ambient(picture)) { if (wide) PageTrailer(t, d, hero, page); Margins(200.dp, 110.dp) { LazyColumn(Modifier.fillMaxSize(), page, contentPadding = PaddingValues(bottom = 60.dp)) {
        item(key = "head") {
            if (wide) WideHero(hero) { poster -> Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 48.dp, bottom = 30.dp), Arrangement.spacedBy(40.dp), Alignment.Top) { head(Modifier.weight(1f)); Poster(t, 208.dp, 312.dp, poster) } }
            else BoxWithConstraints {
                val w = maxWidth; val art = d?.background; val h = if (art != null) w * .72f + barHeight() else minOf(w * 1.05f, 440.dp)
                PhoneHero(t, d, w, h, art ?: t.poster, edge)
                Column(Modifier.padding(start = edge, end = edge, top = h - 64.dp, bottom = 20.dp)) { head(Modifier.fillMaxWidth()) }
            }
        }
        // Steady under a remote: the line is there from the start.
        item(key = "where") {
            Column(Modifier.padding(bottom = 26.dp)) {
                Row(Modifier.padding(start = edge, end = edge, bottom = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Txt(tr("Watch on"), type.row)
                    Txt(when { store.sources.isEmpty() -> tr("Add extensions first"); seeker.done && found.isEmpty() -> tr("None of your sources has it"); seeker.done -> counted(found.size, "source"); seeker.left > 0 -> tr("{1} still to ask", counted(seeker.left, "source")); else -> "" }, type.small)
                }
                if (found.isNotEmpty()) Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(found.size, key = { found[it].first.id }) { i ->
                        val (s, at) = found[i]
                        Row((if (screen.opened == s.id) Modifier.focusRequester(back) else Modifier).pressable(16.dp) { watch(at, s.id) }.background(Ink.raised, RoundedCornerShape(16.dp)).padding(start = 12.dp, end = 18.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Logo(store.homeSources.firstOrNull { it.id == s.id }?.iconUrl ?: s.iconUrl, s.name, 36.dp)
                            Column(Modifier.widthIn(max = 190.dp)) { Txt(s.name, type.label); Txt(listOfNotNull(at.year?.toString(), qualityTag(at.quality), dubTag(at.dub), s.lang?.uppercase()).joinToString("  ·  ").ifEmpty { at.name }, type.small, Modifier.padding(top = 2.dp)) }
                        }
                    }
                } } else if (!seeker.done) Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(10.dp)) { repeat(if (wide) 4 else 2) { Bone(Modifier.size(150.dp, 60.dp), 16.dp) } }
            }
        }
        if (!d?.cast.isNullOrEmpty()) item(key = "cast") { CastRow(d.cast, t, edge, store.explore.castOpens(t, d.ids, nav)) }
        if (!d?.related.isNullOrEmpty()) item(key = "related") { TitleRow(tr("More like this"), d.related, cardWidth(), edge, {}) { nav.push(Screen.DetailsOf(it)) } }
    } }
    BackBar(nav, page) { m -> if (wide && page.firstVisibleItemIndex == 0) HeroSound(hero, m) } }
}
