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
        Box(Modifier.pressable(22.dp) { filters() }.size(44.dp).background(if (seek.any) Ink.pandan else Ink.raised, androidx.compose.foundation.shape.RoundedCornerShape(22.dp)), Alignment.Center) { Icon(Icons.options, 20.dp, if (seek.any) Ink.on else Ink.ivory) }
    }
    pullMark() }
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
    val about = if (d != null) store.explore.about(start) else null
    val seeker = screen.seeker ?: remember { Seeker(store, start) }.also { screen.seeker = it }
    // Once it has been looked at for a moment; by its own name alone where nothing more is told.
    LaunchedEffect(d != null, error != null) { if (d != null || error != null) { delay(500); seeker.run(about?.names ?: store.explore.about(start)?.names ?: listOf(start.name), t.year) } }
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { if (screen.opened == null || !back.take()) first.take() }
    val picture = rememberAmbient(t, wide, d?.background ?: t.poster)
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
                about?.trailer?.let { url -> Button(tr("Trailer"), Icons.forward, modifier = if (wide) Modifier else Modifier.weight(1f)) { if (store.platform.isTv || !store.platform.openPage(url)) nav.link = tr("Trailer") to url } }
                if (seeker.done && best == null) Button(tr("Search"), Icons.search, modifier = if (wide) Modifier else Modifier.weight(1f)) { search() }
            }
            if (error != null) Column(Modifier.padding(top = 14.dp)) { Txt(error!!, type.body.copy(color = Ink.chili), maxLines = 3); Spacer(Modifier.height(10.dp)); Button(tr("Try again")) { attempt++ } }
            if (d == null && error == null) Column(Modifier.padding(top = 22.dp).widthIn(max = 620.dp), Arrangement.spacedBy(10.dp)) { for (part in listOf(1f, .94f, .6f)) Bone(Modifier.fillMaxWidth(part).height(13.dp)) }
            d?.plot?.let { var all by remember { mutableStateOf(false) }; Txt(it, type.body.copy(color = Ink.ivory.copy(alpha = .8f)), Modifier.padding(top = 18.dp).widthIn(max = 620.dp).then(if (store.platform.isTv) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { all = !all } }), if (all) 60 else if (wide) 5 else 4) }
            val line = d?.let { (it.tags.take(4).map { g -> tr(g) } + listOfNotNull(about?.seasons, it.status?.let { s -> tr(s) })).joinToString("   ") }.orEmpty()
            if (line.isNotEmpty()) Txt(line, type.small, Modifier.padding(top = 12.dp), 2)
        }
    }
    val page = androidx.compose.foundation.lazy.rememberLazyListState()
    Box { Margins(200.dp, 110.dp) { LazyColumn(Modifier.fillMaxSize().ambient(picture), page, contentPadding = PaddingValues(bottom = 60.dp)) {
        item(key = "head") {
            if (wide) Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 48.dp, bottom = 30.dp), Arrangement.spacedBy(40.dp), Alignment.Top) { head(Modifier.weight(1f)); Poster(t, 208.dp, 312.dp) }
            else BoxWithConstraints {
                val w = maxWidth; val art = d?.background; val h = if (art != null) w * .72f + barHeight() else minOf(w * 1.05f, 440.dp)
                Box(Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(.45f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }) { Poster(t, w, h, url = art ?: t.poster, radius = 0.dp) }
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
        if (!d?.cast.isNullOrEmpty()) item(key = "cast") { CastRow(d.cast, t, edge) }
        if (!d?.related.isNullOrEmpty()) item(key = "related") { TitleRow(tr("More like this"), d.related, cardWidth(), edge, {}) { nav.push(Screen.DetailsOf(it)) } }
    } }
    BackBar(nav, page) }
}
