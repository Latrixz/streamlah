package com.streamlah

import androidx.compose.animation.core.snap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What the TV's still top shows: the title the remote is on, its picture ([wide] a backdrop or an episode's, else its poster),
 * the row it is in, and its year, score, quality and place.
 */
internal class TvLead(val title: Title, val picture: String?, val wide: Boolean, val kicker: String, val line: List<String>, val part: Float = 0f, /** One of Live TV's: its logo, not a picture. */ val channel: Channel? = null)

/**
 * Streamlah TV's Home ([Lite]): still and premium, drawn for a slow television. A still top describes the title the remote is on and
 * changes only once it has rested there (one quick fade); under it Keep watching and the source's rows, whose posters never grow,
 * cast no shadows and lie on no glass, and which jump to the card in focus rather than sliding: a press is a frame or two, not twenty.
 */
@Composable
fun TvHome(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    val media = store.prefs.mediaNow
    if (store.homeSources.isEmpty()) return Welcome(nav)
    if (store.mediaSources.isEmpty()) return NoneHere(nav, media)
    LaunchedEffect(store.current?.id) { if (store.current != null && store.rowsOf != store.current?.id) store.showHome() }
    val rows = store.rows
    val watching = remember(store.saved.history, store.trackers.lists.all, store.trackers.lists.hidden, media, store.prefs.placed) { store.watchingIn(media, false) }
    // Live TV's row, as the other Home has it: in Movies & Dramas alone, never in a private space (the playlists are the profile's, outside it).
    val liveHere = Feature.Live.on && store.prefs.liveHome && media == Media.Films && store.space == null
    if (liveHere) LaunchedEffect(store.ready, store.saved.playlists.size) { if (store.ready) store.live.startRow() }
    val mine = rememberHomeShelf(nav, media, watching)
    // The one the remote is on, and what the top shows: that one once it has rested on it a moment. Another category begins with its own.
    var lead by remember(media) { mutableStateOf<TvLead?>(null) }
    var shown by remember(media) { mutableStateOf<TvLead?>(null) }
    LaunchedEffect(lead) { if (shown == null) shown = lead else { delay(350); shown = lead } }
    // A title whose source gives only its poster: the top was the page's black with the poster small at its corner (the owner). Its
    // wide picture is found as Spotlight's top finds it, once the remote rests on it: TMDB's by its name, else its page's own, else
    // TMDB's by the ids its page gives. Not in a private space, which asks TMDB nothing.
    val pictures = coil3.compose.LocalPlatformContext.current
    LaunchedEffect(shown) {
        val l = shown?.takeIf { !it.wide && it.channel == null && store.space == null } ?: return@LaunchedEffect
        val t = l.title
        suspend fun <T> tried(f: suspend () -> T?): T? = try { f() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
        val art = store.explore.backdropKnown(t) ?: tried { store.explore.backdropFor(t, null) }
            ?: tried { store.details(t) }?.let { d -> d.background?.takeIf { Shapes.measure(pictures, t, it) != false } ?: tried { store.explore.backdropFor(t, d) } }
        // None anywhere: the poster itself, cut wide as Keep watching's cards are, rather than black.
        if (shown === l) shown = TvLead(t, art ?: l.picture ?: return@LaunchedEffect, true, l.kicker, l.line, l.part)
    }
    // The episode's picture of the card the remote rests on, where neither its source nor another device gave one: this Home finds them so
    // where memory is short, not for the whole row ahead.
    LaunchedEffect(lead) { val k = lead?.title?.key; val p = watching.firstOrNull { it.first.title.key == k && it.second == null }?.first
        if (p != null && media != Media.Shorts && store.prefs.cards(store.platform) == WatchCards.Wide) { delay(900); store.findStill(p) } }
    val first = remember { FocusRequester() }
    val watchStart = remember { FocusRequester() }; val cardsRow = remember { FocusRequester() }; val all = remember { FocusRequester() }
    val list = rememberLazyListState(); val along = rememberLazyListState()
    // My list's row: its cards, its View more, where it is along; and the focus on its cards, which have the collections' names over them too.
    val mineCards = remember { FocusRequester() }; val mineStart = remember { FocusRequester() }; val mineAll = remember { FocusRequester() }; val mineAlong = rememberLazyListState(); val mineIn = remember { booleanArrayOf(false) }
    var mineWas by remember { mutableStateOf(mine?.id) }; LaunchedEffect(mine?.id) { if (mineWas != mine?.id) { if (mineWas != null) mineAlong.scrollToItem(0); mineWas = mine?.id } }
    // What was pressed before the page now left, for the remote to come back to.
    val back = remember { FocusRequester() }; var pressedId by remember { mutableStateOf<String?>(null) }
    fun Modifier.pressedOne(id: String) = if (pressedId == id) focusRequester(back) else this
    val scope = rememberCoroutineScope()
    val keepName = keepWord(media)
    // At first, the first of Keep watching, else of the first row.
    // Again when the rows come anew (a source's Home loaded again), unless the remote is already somewhere on the page.
    var inside by remember { mutableStateOf(false) }
    LaunchedEffect(watching.firstOrNull()?.first?.title?.key, rows.firstOrNull()?.items?.firstOrNull()?.key, rows.size, store.current?.id) {
        if (lead == null) (watching.firstOrNull()?.first?.let { watchLead(it, keepName) } ?: rows.firstOrNull()?.let { r -> r.items.firstOrNull()?.let { titleLead(it, said(r.name)) } })?.let { lead = it; shown = it }
        if (watching.isNotEmpty() || rows.isNotEmpty()) if (!inside) {
            // Come back to from a page: on what was pressed. The row's first card, asked for, isn't even drawn where the row was moved along,
            // and nothing had the focus. One just watched is the row's first now: the row goes to it.
            val id = nav.opened; nav.opened = null
            val at = if (id == null) -1 else watching.indexOfFirst { WATCHED + it.first.title.key == id }
            val saved = if (id == null) -1 else mine?.titles?.indexOfFirst { MINE + it.key == id } ?: -1
            pressedId = id?.takeIf { at >= 0 || saved >= 0 || it == WATCHED && watching.isNotEmpty() || rows.any { r -> it.startsWith(r.name) } }
            delay(100)
            if (at >= 0 && along.layoutInfo.visibleItemsInfo.none { it.index == at }) along.scrollToItem(at)
            if (saved >= 0 && mineAlong.layoutInfo.visibleItemsInfo.none { it.index == saved }) mineAlong.scrollToItem(saved)
            if (pressedId == null || !back.take()) { if (along.firstVisibleItemIndex > 0) along.scrollToItem(0); first.take() }
        }
    }
    // Keep watching come where there was none (back from the first video in a category): the list kept its place by its first row's key,
    // and the new row lay above the screen.
    LaunchedEffect(watching.isEmpty()) { if (watching.isNotEmpty() && list.firstVisibleItemIndex <= 1) list.scrollToItem(0) }
    // Back climbs to the top before it leaves.
    // Its first row in focus rests a little down ([Snapped]): that is the top too, or the first Back did nothing that could be seen (GitHub issue 70).
    val near = with(LocalDensity.current) { 58.dp.roundToPx() }
    val top by remember(near) { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset <= near } }
    // (Not with the choice of category over it, which Back puts away: it went to the top behind it, and the choice stayed.)
    store.platform.BackHandler(!top && !nav.mediaOpen) { scope.launch { list.scrollToItem(0); first.take() } }
    // What is on Home and in what order, as the person put it (Settings › Appearance › Home rows): of its parts, those this Home has.
    val live = liveHere && store.live.any
    // Its channels come after the first row has the focus, above it and so out of sight: while nothing has been pressed, Home begins at its top again.
    val pressed = remember(media) { booleanArrayOf(false) }
    LaunchedEffect(live && store.live.channels.isNotEmpty()) { if (live && store.live.channels.isNotEmpty() && !pressed[0] && nav.stack.isEmpty() && nav.sheet == null && list.firstVisibleItemIndex <= 1) { delay(100); list.scrollToItem(0); if (inside) first.take() } }
    // A menu of Keep watching's closed: the remote is back on the card it was held on, not in the corner; on the first where that one went.
    val held = remember { arrayOfNulls<FocusRequester>(1) }
    LaunchedEffect(nav.closedSheet) { val b = held[0]; held[0] = null; if (b != null && nav.sheet == null && nav.stack.isEmpty()) {
        // Until it is there: the menu, still sliding away, keeps the focus or takes it along as it goes.
        for (i in 0 until 20) { runCatching { (if (i < 12) b else first).requestFocus() }; delay(60); if (inside) break }
    } }
    val lines = store.prefs.homeLines(store.current?.id, rows.map { it.name }).filter { l -> !store.prefs.hidden(store.current?.id, l) && when (l) {
        is HomeLine.Part -> l.part == HomePart.Live && live || l.part == HomePart.Watching && watching.isNotEmpty()
        is HomeLine.Of -> true; is HomeLine.Mine -> mine != null; is HomeLine.Friend -> false } }
        // All of the source's rows hidden for a phone's Home, which has others: they are what this one is made of.
        .let { l -> if (l.none { it is HomeLine.Of } && l.none { it is HomeLine.Part && it.part == HomePart.Watching }) l + rows.map { HomeLine.Of(it.name) } else l }
    val byName = rows.associateBy { it.name }
    BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent { pressed[0] = true; false }.onFocusChanged { inside = it.hasFocus }) {
        // As Settings › Appearance has the cards: how big, their corners, names, tags and scores, and the room between them.
        val look = cardLook; val compact = store.prefs.compact
        val big = store.prefs.posterSizeOn(store.platform) / 100f * (if (compact) .9f else 1f); val gap = if (compact) 10.dp else 16.dp
        val cardW = 124.dp * big
        // Keep watching's are its own size ([Prefs.watchSizeOn]), no bigger than the rows' unless that was chosen.
        val watchBig = store.prefs.watchSizeOn(store.platform) / 100f * (if (compact) .9f else 1f)
        val tallest = if (watching.isEmpty()) cardW * 1.5f else maxOf(cardW * 1.5f, if (store.prefs.cards(store.platform) == WatchCards.Posters || media == Media.Shorts) 186.dp * watchBig else 130.5f.dp * watchBig)
        // Live TV's name stands higher over its row than the others' ([LiveRow]).
        val above = if (live) 58.dp else 36.dp
        // The collections' names, over My list's cards.
        val names = if (mine?.collections.isNullOrEmpty()) 0.dp else 44.dp
        // The top gives way to bigger posters, so a row of them is seen whole under it; where too little of it would be left, it goes.
        val heroH = if (!store.prefs.banner) 0.dp else minOf(maxHeight * (if (store.prefs.bannerSize == BannerSize.Low) .38f else .52f), maxHeight - tallest - maxOf(above, 36.dp + names) - if (look.names == Names.Below) 30.dp else 10.dp).takeIf { it >= 158.dp } ?: 0.dp
        val edge = 48.dp
        if (heroH > 0.dp) TvHero(shown, Modifier.fillMaxWidth().height(heroH).testTag("tvTop"))
        Column(Modifier.fillMaxSize()) {
            // The source and the category, at the top: Up from the first row comes to them.
            Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                val round = RoundedCornerShape(22.dp); val ground = Ink.raised.compositeOver(Ink.base)
                SourcePill(nav)
                if (store.prefs.orders.homeSearch) HomeSearch(nav, Modifier.background(ground, round), 44.dp)
                // A remote can't pull the list down: this asks the source again, the trackers and Live TV with it, as the other Home's does.
                Box(Modifier.pressable(22.dp) { store.showHome(); store.trackers.lists.pull(true); if (liveHere) store.live.reload() }.size(44.dp).background(ground, round).semantics { contentDescription = tr("Refresh") }.testTag("tvRefresh"), Alignment.Center) {
                    if (store.homeLoading) Busy(width = 22.dp, blob = 22.dp) else Icon(Icons.refresh, 19.dp) }
                // The way out of a private space, while one is open.
                SpaceButton(nav, Modifier.size(44.dp).background(ground, round))
                // Put away (Categories on Home), they are still on Home's button.
                val kinds = if (store.prefs.orders.homeKinds) store.prefs.mediaPill() else emptyList()
                // On a ground of its own, not see-through: over a bright picture the words not chosen were lost.
                Box(Modifier.weight(1f), Alignment.CenterEnd) { if (kinds.size > 1) SlidingChoice(kinds.map { it.label }, kinds.indexOf(media).coerceAtLeast(0), height = 40.dp, ground = Ink.raised.compositeOver(Ink.base)) { i -> store.useMedia(kinds[i]) } }
                // The clock in the line, beside the pill: in the corner over the page, as on the other Home, it lay on the last category.
                if (store.platform.isTv && store.prefs.tvClock) TvClock(Modifier, Ink.raised.compositeOver(Ink.base))
            }
            Spacer(Modifier.height((if (heroH > 0.dp) heroH - 64.dp else 18.dp) - 8.dp))
            // A row's cards come up to just under the top, its name above them; each move along it a jump.
            Snapped(above, { if (mineIn[0]) maxOf(above, 36.dp + names) else above }) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth().focusGroup(), list, PaddingValues(top = 8.dp /* The ring round View more, on the first row's own line, was cut at the list's edge. */, bottom = 200.dp)) {
                    for ((n, line) in lines.withIndex()) when (line) {
                        is HomeLine.Friend -> {}
                        // What is saved and not watched yet, a collection's where one is chosen (MyListRow.kt).
                        is HomeLine.Mine -> mine?.let { row -> item(key = MINE, contentType = 4) {
                            val name = tr("My list"); val start = if (n == 0) first else mineStart
                            val across = Shapes.most(row.titles); val w = if (across) wideCard(cardW) else cardW
                            TvRow(name, edge, more = {
                                Row(Modifier.focusRequester(mineAll).focusProperties { down = mineCards; if (Lang.rtl) right = mineCards else left = mineCards }.pressable(16.dp) { nav.openShelf(store, media, row) }.padding(horizontal = 10.dp, vertical = 3.dp).testTag("tvMineAll"), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Txt(tr("View more"), type.small); Icon(Icons.forward, 14.dp, Ink.mute) }
                            }, under = { ShelfChips(row, edge, mineCards, snapped = true) { nav.chooseShelf(store, it) } }) {
                                LazyRow(Modifier.onFocusChanged { mineIn[0] = it.hasFocus }.focusRequester(mineCards).focusRestorer(start).focusGroup(), mineAlong, contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(gap)) {
                                    items(row.titles.size, key = { row.titles[it].key }, contentType = { 0 }) { i ->
                                        val t = row.titles[i]
                                        TvPosterCard(t, w, cardTall(across), look, (if (i == 0) Modifier.focusRequester(start) else Modifier).pressedOne(MINE + t.key).then(if (i == row.titles.lastIndex) Modifier.focusProperties { if (Lang.rtl) left = mineAll else right = mineAll } else Modifier), onFocus = { lead = titleLead(t, name) }) { nav.opened = MINE + t.key; nav.push(Screen.DetailsOf(t)) }
                                    }
                                }
                            }
                        } }
                        is HomeLine.Part -> if (line.part == HomePart.Live) item(key = " live", contentType = 3) { LiveRow(nav, edge, if (n == 0) first else null) { c -> lead = TvLead(c.title, c.title.poster, false, tr("Live TV"), emptyList(), channel = c) } }
                        else item(key = " watching", contentType = 1) {
                            val cards = store.prefs.cards(store.platform); val tall = media == Media.Shorts || cards == WatchCards.Posters && !Shapes.row(watching.map { it.first.title }, asChosen = false)
                            val start = if (n == 0) first else watchStart
                            TvRow(keepName, edge, more = {
                                // All of it on its own page: Right from the last card comes here, or Up from one under it; Down goes back to the cards.
                                Row(Modifier.focusRequester(all).focusProperties { down = cardsRow; if (Lang.rtl) right = cardsRow else left = cardsRow }.pressedOne(WATCHED).pressable(16.dp) { nav.opened = WATCHED; nav.push(Screen.Watching(media)) }.padding(horizontal = 10.dp, vertical = 3.dp).testTag("tvWatchAll"), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Txt(tr("View more"), type.small); Icon(Icons.forward, 14.dp, Ink.mute) }
                            }) {
                                LazyRow(Modifier.focusRequester(cardsRow).focusRestorer(start).focusGroup(), along, contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(gap)) {
                                    items(watching.size, key = { watching[it].first.title.key }, contentType = { 0 }) { i ->
                                        val (p, from) = watching[i]
                                        TvWatchCard(p, tall, cards == WatchCards.Backdrops, (if (tall) 124.dp else 232.dp) * watchBig, look, (if (i == 0) Modifier.focusRequester(start) else Modifier).pressedOne(WATCHED + p.title.key).then(if (i == watching.lastIndex) Modifier.focusProperties { if (Lang.rtl) left = all else right = all } else Modifier), onFocus = { lead = watchLead(p, keepName) },
                                            onLong = { back -> held[0] = back; nav.watchSheet(store, p, from, false) {} }) { nav.opened = WATCHED + p.title.key; nav.playWatched(store, p, from) }
                                    }
                                }
                            }
                        }
                        is HomeLine.Of -> byName[line.name]?.let { row -> item(key = row.name, contentType = 2) {
                            val pager = store.pages(row)
                            val items = pager?.items ?: row.items
                            val name = said(row.name)
                            // As wide as its source's pictures are, as on the other Home.
                            val across = Shapes.row(items); val w = if (across) wideCard(cardW) else cardW
                            TvRow(name, edge) {
                                LazyRow(Modifier.then(if (n == 0) Modifier.focusRestorer(first) else Modifier).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(gap)) {
                                    items(items.size, key = { items[it].key }, contentType = { 0 }) { i ->
                                        val t = items[i]
                                        // Near its end, the next page of a row that has more.
                                        if (pager != null && i >= items.size - 6) LaunchedEffect(items.size) { pager.next() }
                                        TvPosterCard(t, w, cardTall(across), look, (if (n == 0 && i == 0) Modifier.focusRequester(first) else Modifier).pressedOne(row.name + t.key), onFocus = { lead = titleLead(t, name) }) { nav.opened = row.name + t.key; nav.push(Screen.DetailsOf(t)) }
                                    }
                                }
                            }
                        } }
                    }
                    if (rows.isEmpty() && store.homeLoading) item(key = " loading") { Box(Modifier.fillMaxWidth().padding(top = 24.dp), Alignment.Center) { Busy() } }
                    if (rows.isEmpty() && !store.homeLoading && store.homeError != null) item(key = " error") {
                        Txt(store.homeError.orEmpty(), type.body.copy(color = Ink.mute), Modifier.padding(horizontal = edge, vertical = 24.dp), maxLines = 3)
                    }
                }
            }
        }
    }
}

private fun watchLead(p: Progress, kicker: String): TvLead {
    val part = if (p.durationMs > 0) (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f
    val wide = p.backdrop ?: p.art?.takeIf { it != p.title.poster }
    return TvLead(p.title, wide ?: p.title.poster, wide != null, kicker, listOfNotNull(p.title.year?.toString()) + watchedLine(p, part), part)
}

private fun titleLead(t: Title, kicker: String) =
    TvLead(t, t.poster, false, kicker, listOfNotNull(t.year?.toString(), t.score?.takeIf { it > 0 }?.let { "★ " + ((it * 10).toInt() / 10.0) }, t.quality))

/** The still top: the picture at the right, faded into the page by one gradient drawn once, the words at the left. */
@Composable
private fun TvHero(lead: TvLead?, modifier: Modifier) {
    val type = LocalType.current
    BoxWithConstraints(modifier) {
        val w = maxWidth; val h = maxHeight
        // A source's own picture that is wide lies across it too, until a better one is found (none is in a private space).
        val across = lead == null || lead.wide || lead.picture?.let { Shapes.wide[it] } == true
        // Changed in one frame, never faded: a fade is drawn off-screen first, two big layers a frame, and on a TV's chip each such
        // frame took 50 to 100 ms (the projector, 24 presses: every frame late). The pause before it changes keeps it calm.
        if (lead != null) key(lead) {
            val l = lead
            Box(Modifier.fillMaxSize()) {
                if (l.channel != null) Box(Modifier.align(Alignment.BottomEnd).padding(end = 64.dp, bottom = 16.dp)) { ChannelLogo(l.channel, minOf(h - 96.dp, 150.dp)) }
                else if (across) Poster(l.title, w * .7f, h, Modifier.align(Alignment.TopEnd), url = l.picture, radius = 0.dp)
                // Upright, under the top's pills and clear of the first row.
                else Poster(l.title, (h - 96.dp) * 2f / 3f, h - 96.dp, Modifier.align(Alignment.TopEnd).padding(top = 80.dp, end = 64.dp), url = l.picture, radius = 14.dp)
            }
        }
        // The page's own colour over the picture's left edge and its foot, and only there: where no picture lies the ground is the page's
        // own. Drawn once for its size; two layers over the whole top had made every frame of the projector's late with the rest.
        if (across) Box(Modifier.fillMaxSize().drawWithCache {
            val ground = Ink.base
            val left = size.width * .3f; val edge = size.width * .3f; val foot = size.height * .4f
            val across = Brush.horizontalGradient(0f to ground, 1f to ground.copy(alpha = 0f), startX = left, endX = left + edge)
            val down = Brush.verticalGradient(0f to Color.Transparent, 1f to ground, startY = size.height - foot, endY = size.height)
            onDrawBehind {
                // From a little before the picture's edge: begun on it, the edge's half pixel showed as a light line down the top.
                drawRect(across, Offset(left - 3f, 0f), Size(edge + 3f, size.height))
                drawRect(down, Offset(left, size.height - foot), Size(size.width - left, foot))
            }
        })
        // Its words over that shade.
        if (lead != null) key(lead) {
            val l = lead
            // Low (chosen so, or beside bigger posters): fewer words, so none lies under the line at the top.
            val low = h < 200.dp
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.align(Alignment.BottomStart).padding(start = 48.dp, bottom = if (low) 12.dp else 20.dp).widthIn(max = w * .5f)) {
                    if (!low) Txt(l.kicker.uppercase(), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp), maxLines = 1)
                    Txt(l.title.name, type.hero.copy(color = Ink.ivory, fontSize = if (low) 28.sp else 40.sp, lineHeight = if (low) 32.sp else 44.sp, fontWeight = FontWeight.Black), Modifier.padding(top = 6.dp), maxLines = if (h < 240.dp) 1 else 2)
                    if (l.line.isNotEmpty()) Row(Modifier.padding(top = if (low) 8.dp else 12.dp), Arrangement.spacedBy(8.dp)) {
                        for (bit in l.line) Box(Modifier.background(Ink.raised, RoundedCornerShape(6.dp)).padding(horizontal = 9.dp, vertical = 4.dp)) { Txt(bit, type.small.copy(color = Ink.ivory), maxLines = 1) }
                    }
                }
            }
        }
    }
}

/** Before a title's key, one of Keep watching's cards ([Nav.opened]); alone, its View more. */
private const val WATCHED = " watching"
/** The same, of My list's row. */
private const val MINE = " mine"

/** A row's name and its cards. */
@Composable
private fun TvRow(name: String, edge: Dp, /** At the end of its name's line. */ more: (@Composable () -> Unit)? = null, /** Between its name and its cards. */ under: (@Composable () -> Unit)? = null, cards: @Composable () -> Unit) {
    val type = LocalType.current
    Column(Modifier.fillMaxWidth().padding(bottom = 22.dp)) {
        if (more == null) Txt(name, type.row, Modifier.padding(start = edge, bottom = 10.dp), maxLines = 1)
        else Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Txt(name, type.row, Modifier.weight(1f), maxLines = 1); more() }
        under?.invoke()
        Margins(edge, edge, snapped = true) { cards() }
    }
}

/** A poster and its name, the ring drawn round it in focus: nothing grows, nothing is shaded. Held, it lifts out of its row with what can be done with it (Lift.kt), as everywhere else. */
@Composable
private fun TvPosterCard(t: Title, w: Dp, /** Height over width. */ tall: Float, look: CardLook, modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current; val lifter = LocalLifter.current
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }; val back = remember { FocusRequester() }; val open by rememberUpdatedState(onClick); val over = remember { mutableStateOf(false) }
    // Watched already: as on every other poster (PosterCard).
    val watched = look.seen != SeenLook.Plain && LocalStore.current.watchedMarks.has(t, remember(t.name) { plainTitle(t.name) }); val grey = watched && look.seen == SeenLook.Grey
    Column(Modifier.width(w)) {
        Box(Modifier.onPlaced { at[0] = it }.drawWithContent { if (lifter?.now?.token !== at) drawContent() }.focusRequester(back).then(modifier).then(if (look.nameTags || grey) Modifier.watched(over) else Modifier).pressable(look.corners + 2.dp, onFocus = onFocus, hoverRing = false,
            onLong = lifter?.let { l -> { at[0]?.takeIf { it.isAttached }?.let { c -> l.now = Lift(t, c.boundsInRoot(), { open() }, true, back, at) }; Unit } }, onClick = onClick).testTag("tvPoster")) {
            WholePoster(t, w, w * tall, look.corners, if (grey) ({ !over.value }) else null, ask = false)
            val star = if (look.scores && !watched) shownStar(t.score) else null
            PosterTags(t, w, look, 0.dp, star != null, look.nameTags && over.value, low = look.names != Names.On)
            if (star != null) ScoreTag(star, Modifier.align(Alignment.TopEnd))
            if (watched) SeenTick(Modifier.align(Alignment.TopEnd))
            if (look.names == Names.On) Txt(look.nameOf(t), type.small.copy(color = Color.White), Modifier.align(Alignment.BottomStart).width(w).drawWithCache {
                val shade = Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))); val r = CornerRadius(look.corners.toPx())
                onDrawBehind { drawRoundRect(shade, Offset(0f, -18.dp.toPx()), Size(size.width, size.height + 18.dp.toPx()), r) }
            }.padding(start = 9.dp, end = 9.dp, top = 6.dp, bottom = 9.dp), 2)
        }
        if (look.names == Names.Below) Txt(look.nameOf(t), type.small.copy(color = Ink.ivory), Modifier.padding(top = 8.dp), maxLines = 1)
    }
}

/**
 * Where a person stopped, wide: the episode's or the title's own picture ([backdrops]: the title's first), how far along, and what is next.
 * [tall] (Shorts, upright videos, or posters chosen for Keep watching): the show's poster standing, as the rows' beside it.
 */
@Composable
private fun TvWatchCard(p: Progress, tall: Boolean, backdrops: Boolean, w: Dp, look: CardLook, modifier: Modifier, onFocus: () -> Unit, onLong: (FocusRequester) -> Unit, onClick: () -> Unit) {
    val type = LocalType.current; val back = remember { FocusRequester() }
    val part = if (p.title.type != "Live" && p.durationMs > 0) (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f
    val order = LocalStore.current.watchPictures(p, tall, backdrops)
    Column(Modifier.width(w)) {
        Box(Modifier.focusRequester(back).then(modifier).pressable(look.corners + 2.dp, onFocus = onFocus, onLong = { onLong(back) }, hoverRing = false, onClick = onClick).testTag("tvWatch")) {
            if (tall && p.title.poster != null) WholePoster(p.title, w, w * 1.5f, look.corners, or = order)
            else Poster(p.title, w, if (tall) w * 1.5f else w * .5625f, url = order.firstOrNull { it != null }, radius = look.corners, or = order)
            if (part > 0f && !p.caughtUp) Box(Modifier.align(Alignment.BottomStart).padding(10.dp).size(w - 20.dp, 4.dp).drawWithCache {
                val r = CornerRadius(size.height / 2)
                onDrawBehind { drawRoundRect(Color(0xB3000000), cornerRadius = r); drawRoundRect(Ink.pandan, size = Size(size.width * part, size.height), cornerRadius = r) }
            })
        }
        Txt(p.title.name, type.small.copy(color = Ink.ivory), Modifier.padding(top = 8.dp), maxLines = 1)
        Txt(watchedLine(p, part).joinToString("  ·  "), type.small, Modifier.padding(top = 1.dp), maxLines = 1)
    }
}

/** Up and down bring a row's cards to just under the top ([before] for its name above them), at once rather than sliding. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Snapped(before: Dp, /** For the row the focus is in now, where one has more over its cards. */ now: () -> Dp, content: @Composable () -> Unit) {
    val density = LocalDensity.current; val over by rememberUpdatedState(now)
    val spec = remember(before, density) {
        object : BringIntoViewSpec {
            @Suppress("OVERRIDE_DEPRECATION") override val scrollAnimationSpec = snap<Float>()
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = offset - with(density) { over().toPx() }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}
