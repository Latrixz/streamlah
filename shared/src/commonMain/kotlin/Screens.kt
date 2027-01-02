package com.streamlah

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.sp

import androidx.compose.ui.draw.blur

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

import androidx.compose.foundation.border

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween

import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.togetherWith
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.isSecondaryPressed
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.input.clearText
import kotlinx.coroutines.CancellationException

/** Focus lands on [this] once it exists: list items are composed after the first layout. */
suspend fun FocusRequester.take(): Boolean { repeat(20) { delay(50); if (runCatching { requestFocus() }.getOrDefault(false) == true) return true }; return false }

/** The button at the top of Home that searches the source in use (Settings › Appearance › Search on Home). */
@Composable
internal fun HomeSearch(nav: Nav, ground: Modifier, size: Dp) {
    Box(Modifier.pressable(size / 2) { nav.searchSource() }.size(size).then(ground).semantics { contentDescription = tr("Search") }.testTag("homeSearch"), Alignment.Center) { Icon(Icons.search, 19.dp) }
}

@Composable
fun HomeScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val rows = store.rows
    // The logos of the first titles of the first rows, looked for out of sight (not on a TV), their pictures fetched: their pages draw them at once.
    val logoContext = coil3.compose.LocalPlatformContext.current
    LaunchedEffect(rows) {
        delay(1500)
        store.logosAhead(rows.take(4).flatMap { it.items.take(8) }) { url ->
            coil3.SingletonImageLoader.get(logoContext).enqueue(coil3.request.ImageRequest.Builder(logoContext).data(url).build())
        }
    }
    val saved = store.saved.history
    val tracked = store.trackers.lists
    // Its own first, then what the trackers say is partway through, newest first; a title once.
    // Only the category's: films and dramas, anime, manga or novels.
    val media = store.prefs.mediaNow
    // Live TV is a film and drama thing: its row only there. Never in a private space: the playlists are the profile's, outside it.
    val liveHere = Feature.Live.on && store.prefs.liveHome && media == Media.Films && store.space == null
    val kept = remember(saved, tracked.all, tracked.hidden, media, store.prefs.placed) { store.watchingIn(media, false) }
    // New episodes of the person's shows (NewEpisodes.kt): the minute, again each minute, for what is out by now.
    var clock by remember { mutableLongStateOf(store.platform.now()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); clock = store.platform.now() } }
    // What is watched, as a list that changes with its shows and not with each minute of them.
    val lately = remember(store.saved.history) { store.watchedLately().sortedBy { it.key } }
    val mine = remember(store.saved.library, store.saved.collections, tracked.all, lately, store.prefs.orders.offCalendar) { store.theirs(watched = lately) }
    val minesHere = remember(mine, media, store.prefs.placed) { store.theirsIn(mine, media) }
    val airing = store.airing
    // Keep watching: what has an episode out today first, marked New · E10.
    val (watching, freshTags) = remember(kept, airing, clock) { freshFirst(kept, airing, clock) }
    val mineRow = rememberHomeShelf(nav, media, watching)
    val homeOff = store.prefs.homeOff
    val out = remember(minesHere, airing, clock, watching) { justOut(minesHere, airing, clock, watching.map { it.first.title.key }.toSet()) }
    val coming = remember(minesHere, airing, clock) { comingUp(minesHere, airing, clock) }
    // The banner's first slides, two at most: what of the person's is out today.
    val today = remember(minesHere, airing, clock, homeOff) { if (HomePart.Banner in homeOff) emptyList() else outToday(minesHere, airing, clock).take(2) }
    // For you: worked out as the profile's watching changes; this kind's (films and shows, or anime).
    FollowForYou()
    val fyKind = forYouKind(media, store.prefs.categories)
    val fy = if (fyKind == null || store.space != null) Picks.None else store.forYou.of(fyKind)
    // Enough was finished and never rated: a card under For you asks, until it is closed.
    val toRate = rememberToRate()
    val rates = toRate.size >= RATE_FROM && store.saved.profile !in store.saved.rateAway
    if (store.homeSources.isEmpty()) return Welcome(nav)
    if (store.mediaSources.isEmpty()) return NoneHere(nav, media)
    // Another category, or its source, chosen elsewhere (Settings, another device): its rows come.
    LaunchedEffect(store.current?.id) { if (store.current != null && store.rowsOf != store.current?.id) store.showHome() }
    val first = nav.entry
    val edge = if (wide) 28.dp else 20.dp
    // Spotlight (Settings › Appearance › Home style): the title in focus fills the top, the rows stepping up under it.
    val spot = wide && store.prefs.homeStyle == HomeStyle.Spotlight && store.platform.spotlights
    // There a row's posters, names under them and the next row's name below fit under the top, however low the window.
    val windowH = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() }
    fun fits(w: Dp) = if (spot && windowH > 0.dp) minOf(w, (spotRowsRoom(windowH, store.platform.isTv) / 1.5f).coerceAtLeast(84.dp)) else w
    val cardW = fits(cardWidth(true))
    // Keep watching's own size on a TV: its posters', and where one was chosen its pictures' too, which are else always the same.
    val watchW = fits(cardWidth(true) * (store.prefs.watchSizeOn(store.platform).toFloat() / store.prefs.posterSizeOn(store.platform)))
    val watchBig = if (store.platform.isTv && store.prefs.posters.watchSize > 0) store.prefs.posters.watchSize / 100f else 1f
    val open: (Title) -> Unit = { nav.push(Screen.DetailsOf(it)) }
    val back = remember { FocusRequester() }
    val shown = remember(rows, store.prefs.banner, today) { if (store.prefs.banner) (today.map { it.title } + featured(rows)).distinctBy { it.key } else emptyList() }
    val bannerTags = remember(today) { val w = tr("Out today · from your Library"); today.associate { it.title.key to w } }
    // As the app opens: the dates of the person's shows, then what came out since this device last said so.
    LaunchedEffect(store.ready) { if (store.ready) { delay(4_000); store.arrivals.look() } }
    // Home has its row's channels alone: every channel comes when Live TV's page opens.
    if (liveHere) LaunchedEffect(store.ready, store.saved.playlists.size) { if (store.ready) store.live.startRow() }
    if (store.platform.keys) LaunchedEffect(nav.closedSheet) { if (nav.closedSheet > 0 && nav.stack.isEmpty() && !back.take()) first.take() }
    // Down from the wide banner comes to the start of the row below, not to what lies under its middle.
    val starts = remember { List(3) { FocusRequester() } }
    val clear = remember { FocusRequester() }
    val list = rememberAheadState()
    val scope = rememberCoroutineScope()
    // "See them": down to Just out for you.
    val headRoom = with(androidx.compose.ui.platform.LocalDensity.current) { (if (wide) 24.dp else 96.dp).roundToPx() }
    LaunchedEffect(store.arrivals.seeing) {
        if (store.arrivals.seeing == 0) return@LaunchedEffect
        list.scrollToItem(0)
        repeat(40) {
            list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == " just out" }?.let { list.animateScrollToItem(it.index, -headRoom); return@LaunchedEffect }
            if (!list.canScrollForward) return@LaunchedEffect
            list.scrollBy(500f)
        }
    }
    val top by remember { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 260 } }
    // Without a banner there is no art to show sharp: the card in focus lights the room, the first one to begin with.
    // Its site asks for a person and there is nothing of it to show: said first of all, where the banner would be, not under Keep watching
    // and For you, out of sight. Once it was asked again and is looking, as ever.
    val asksFirst = rows.isEmpty() && store.checkOf(store.current).let { it == true || it == false && store.homeError != null }
    val bannered = shown.isNotEmpty() || (rows.isEmpty() && store.prefs.banner && store.homeError == null && !asksFirst)
    LaunchedEffect(top, bannered, spot) { if (!spot) { nav.stage = top && bannered; if (!bannered) nav.art = null } }
    LaunchedEffect(bannered, store.current?.id, rows.isEmpty(), spot) { if (!bannered && !spot) rows.firstOrNull()?.items?.firstOrNull()?.let { nav.lead = it } }
    // Rows below the banner light the room with the card in focus.
    // Lighter graphics (a TV's own): the picture behind the page stays the banner's, not turning to each poster reached.
    val onFocus = remember(store.light, spot) { { t: Title -> if (spot || !nav.stage && !store.light) nav.lead = t } }
    // Christmas, 1 to 25 December: the films behind the row and the days (fetched once a run; nothing without a TMDB key).
    LaunchedEffect(store.christmasNow) { if (store.christmasNow) store.explore.loadChristmas() }
    var homeTop by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(nav.homeTop) }
    LaunchedEffect(nav.homeTop) { if (homeTop != nav.homeTop) { homeTop = nav.homeTop; list.scrollToItem(0) } }
    if (store.platform.keys) LaunchedEffect(rows.isNotEmpty(), store.current?.id) { if (rows.isNotEmpty()) { if (nav.opened == null || !back.take()) first.take() } }
    // Back climbs to the top before it leaves.
    store.platform.BackHandler(!top) { scope.launch { list.scrollToItem(0); first.take() } }
    val round = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)
    val buttons: @Composable RowScope.() -> Unit = {
        // To join one, or see the one this is in.
        val party = store.party.active
        val toParty = { nav.partyPlay = null; nav.party = PartyView.Room }
        // A remote and a mouse can't pull the list down: this asks the source again.
        @Composable fun Refresh(m: Modifier) {
            // While Home is asked again, the blob where the arrow was.
            Box(m.pressable(22.dp) { store.showHome(); store.trackers.lists.pull(true); if (liveHere) store.live.reload() }, Alignment.Center) { if (store.homeLoading) Busy(width = 22.dp, blob = 22.dp) else Icon(Icons.refresh, 19.dp) } }
        @Composable fun Me(size: Dp) = Box { Box(Modifier.avatarSpot(nav.flight, false).pressable(size / 2) { nav.openProfile(store) }) { Avatar(store.profile, size, moving = store.cornerMoves) }
                    if (store.christmasDressed) SantaHat(size, Modifier.align(Alignment.TopStart).offset((-7).dp, (-8).dp))
                    RequestDot(Modifier.align(Alignment.TopEnd)) }
        // On a phone's side and a tablet, too: at the far end, as it is held upright.
        val below = LocalTabsBelow.current
        @Composable fun Party() = Box(Modifier.pressable(22.dp) { toParty() }.size(44.dp).background(if (party) Ink.pandan else Ink.raised, round), Alignment.Center) { Icon(Icons.people, 20.dp, if (party) Ink.on else Ink.ivory) }
        if (wide) Row(if (below) Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End)) else Modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            SourcePill(nav, if (shown.isEmpty()) Modifier.focusRequester(first) else Modifier)
            if (store.prefs.orders.homeSearch) HomeSearch(nav, Modifier.background(Ink.raised, round), 44.dp)
            if (store.platform.keys) Refresh(Modifier.size(44.dp).background(Ink.raised, round))
            if (!below) Party()
            SpaceButton(nav, Modifier.size(44.dp).background(Ink.raised, round))
            ChristmasChip(nav, small = false)
            if (below) { Spacer(Modifier.weight(1f)); Party(); Me(40.dp) }
        } else {
            // A phone: the source as a pill that says which it is, and the party and the profile together in one.
            Box(Modifier.weight(1f)) { SourcePill(nav, if (shown.isEmpty()) Modifier.focusRequester(first) else Modifier, glass = true) }
            Row(Modifier.glassy(round).padding(3.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                if (store.prefs.orders.homeSearch) HomeSearch(nav, Modifier, 38.dp)
                ChristmasChip(nav, small = true)
                if (store.platform.keys) Refresh(Modifier.size(38.dp))
                SpaceButton(nav, Modifier.size(38.dp))
                Box(Modifier.pressable(19.dp) { toParty() }.size(38.dp).background(if (party) Ink.pandan else Color.Transparent, CircleShape), Alignment.Center) {
                    Icon(Icons.people, 20.dp, if (party) Ink.on else Ink.pandan)
                }
                Box(Modifier.padding(horizontal = 4.dp).size(1.dp, 20.dp).background(Ink.ivory.copy(alpha = .22f)))
                // A phone has no rail to carry the picture.
                Me(38.dp)
            }
        }
    }
    // Up and down keep a row's header above it and its titles below.
    // The trackers' lists too, for what they add to Keep watching.
    val (pulls, pullMark) = rememberPull(store.homeLoading) { store.showHome(); store.trackers.lists.pull(true); if (liveHere) store.live.reload() }
    // Friends' other rows, as this profile placed them (FriendsMePage): those on, in their order.
    val me = store.friends.book().me
    fun HomeRows.friendRow(r: FriendRow) { when (r) {
        FriendRow.Plans -> item(key = " plans", contentType = 12) { PlansRow(nav, edge) }
        FriendRow.Watched -> item(key = " friends watched", contentType = 11) { FriendsWatched(nav, edge) }
        FriendRow.Picks -> item(key = " friend picks", contentType = 13) { FriendPicks(nav, edge) }
    } }
    fun HomeRows.friendsNow() {
        // The profile's friends here now, first under the banner (no row when none is).
        item(key = " friends", contentType = 10) { FriendsOnline(nav, edge) }
    }
    fun HomeRows.liveRow() {
        // Live TV under the banner, where there are channels and it is wanted.
        if (liveHere && store.live.any) item(key = " live", contentType = 9) { Box(Modifier.kept()) { LiveRow(nav, edge) } }
    }
    fun HomeRows.watchingRow() {
        // Keep watching, the categories, then the source's own rows.
        if (watching.isNotEmpty()) item(key = " watching", contentType = 4) {
            Column(Modifier.kept().padding(bottom = 22.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 10.dp).height(32.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Txt(keepWord(media), type.row, Modifier.weight(1f))
                    // All of it, as a grid (Clear all is there). Right from the last card comes here; down goes back.
                    if (watching.isNotEmpty()) Row(Modifier.focusRequester(clear).focusProperties { down = starts[0] }.pressable(16.dp) { nav.push(Screen.Watching(media)) }.padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Txt(tr("View more"), type.small); Icon(Icons.forward, 14.dp, Ink.mute) }
                }
                // As posters where the person chose them, unless most of them are wide themselves (as any row's);
                // manga, novels and audiobooks always so, as their covers are, and short dramas, made to be held upright.
                val reading = media == Media.Manga || media == Media.Novels
                val cards = store.prefs.cards(store.platform); val posters = reading || media == Media.Audiobooks || media == Media.Shorts || cards == WatchCards.Posters && !Shapes.row(watching.map { it.first.title }, asChosen = false)
                val wideW = if (posters) watchW else if (store.platform.hasWindow && wide) 296.dp else if (wide) (206.dp * watchBig).let { if (spot && watchBig > 1f) minOf(it, maxOf(206.dp, watchW * 1.5f * 16f / 9f)) else it } else 190.dp.let { if (spot && !posters) minOf(it, cardW * 1.5f * 16f / 9f) else it }
                val along = rememberAheadState(); Sideways(along, 82.dp) { Margins(edge, edge) { LazyRow(Modifier.focusRestorer(starts[0]).focusGroup(), along, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(watching.size, key = { watching[it].first.title.key }, contentType = { 0 }) { i ->
                        val (p, from) = watching[i]; val t = p.title; val id = " watching" + t.key
                        WatchCard(p, wideW, 0, (if (i == 0) Modifier.focusRequester(starts[0]) else Modifier).then(if (i == watching.lastIndex) Modifier.focusProperties { right = clear } else Modifier).then(if (nav.opened == id) Modifier.focusRequester(back) else Modifier), { onFocus(t) }, {
                            // Taken out, the focus goes to the card beside it, not back to the top of Home (the page went up).
                            val near = (watching.getOrNull(i + 1) ?: watching.getOrNull(i - 1))?.first?.title?.key
                            nav.opened = id; nav.watchSheet(store, p, from, false) { nav.opened = near?.let { " watching" + it } }
                        }, posters, !reading && cards == WatchCards.Backdrops, freshTags[t.key]) { nav.opened = id; nav.playWatched(store, p, from) }
                    }
                } } }
            }
        }
    }
    // Christmas films, 1 to 25 December, after Keep watching (at the end where that is hidden): TMDB's, with the whole on its own page. Only in Movies.
    var christmased = false
    // What is saved and not watched yet, a collection's where one is chosen (MyListRow.kt).
    fun HomeRows.mineRow() {
        val row = mineRow ?: return
        item(key = " mine", contentType = 18) {
            val name = tr("My list")
            Box(Modifier.kept()) { TitleRow(name, row.titles, cardW, edge, onFocus, null, null, nav.opened to back, marks = false, onAll = { nav.openShelf(store, media, row) },
                under = { cards -> ShelfChips(row, edge, cards) { nav.chooseShelf(store, it) } }, which = row.id) { t -> nav.opened = name + t.key; open(t) } }
        }
    }
    fun HomeRows.christmasRow() {
        val l = store.explore.christmasTitles
        if (christmased || !store.christmasNow || media != Media.Films || l.size < 4) return
        christmased = true
        item(key = " christmas", contentType = 17) {
            val name = tr("Christmas films")
            Box(Modifier.kept()) { TitleRow(name, l.take(20), cardW, edge, onFocus, null, null, nav.opened to back, onAll = { nav.push(christmasPage(store)) }) { t -> nav.opened = name + t.key; open(t) } }
        }
    }
    // Just out's cards wear the episode (New · E1–8) and say when it came out; Coming's wear the day it is due and say which.
    fun HomeRows.freshRow(key: String, name: String, all: List<Fresh>, due: Boolean) {
        if (all.isNotEmpty()) item(key = key, contentType = 14) {
            val byKey = remember(all) { all.associateBy { it.title.key } }
            Box(Modifier.kept()) { TitleRow(name, all.map { it.title }, cardW, edge, onFocus, null, null, nav.opened to back, note = { t -> byKey[t.key]?.let { if (due) it.dueLine() else it.outLine(clock) } },
                badge = { t -> byKey[t.key]?.let { if (due) it.dueBadge(clock) else it.outBadge() } }, marks = false) { t -> nav.opened = name + t.key; open(t) } }
        }
    }
    // For you, and Because you watched: suggestions, each saying which of the profile's titles it is like.
    fun HomeRows.forYouRow() {
        val l = fy.all.take(20)
        if (l.size >= 4) item(key = " for you", contentType = 15) {
            val name = tr("For you")
            Box(Modifier.kept()) { TitleRow(name, l.map { it.title }, cardW, edge, onFocus, null, null, nav.opened to back, note = { t -> likeNote(fy.pick(t)) }, onAll = { nav.push(forYouPage(store, fy)) }) { t -> nav.opened = name + t.key; open(t) } }
        }
        if (l.size >= 4 && rates) item(key = " rate", contentType = 18) { Box(Modifier.kept()) { RateCard(toRate, nav, Modifier.padding(start = edge, end = edge, bottom = 26.dp)) } }
    }
    fun HomeRows.becauseRows() {
        for ((seed, l) in fy.rows) item(key = " because $seed", contentType = 16) {
            val name = tr("Because you watched {1}", seed)
            Box(Modifier.kept()) { TitleRow(name, l.take(20).map { it.title }, cardW, edge, onFocus, null, null, nav.opened to back) { t -> nav.opened = name + t.key; open(t) } }
        }
    }
    fun HomeRows.categoryRows() {
        val categories = store.current?.let { store.categories[it.id] }.orEmpty()
        // Its place is held where the source is known to have them.
        if (store.homeError == null && !asksFirst && store.current?.let { it.id in store.saved.categorised && it.id !in store.silent && (rows.isEmpty() || store.categories[it.id] == null) } == true) item(key = "categories to come", contentType = 8) {
            Column(Modifier.padding(start = edge, bottom = 26.dp)) { Txt(tr("Categories"), type.row, Modifier.padding(bottom = 12.dp)); Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { repeat(if (wide) 5 else 3) { Bone(Modifier.size(140.dp, 56.dp), 16.dp) } } }
        }
        if (categories.isNotEmpty() && rows.isNotEmpty()) item(key = "categories", contentType = 3) {
            Column(Modifier.kept().padding(bottom = 26.dp)) {
                Txt(tr("Categories"), type.row, Modifier.padding(start = edge, bottom = 12.dp))
                val names = remember(categories, Labels.called, Labels.meant, Labels.on) { saidAll(categories.map { it.name }) }
                Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusRestorer(starts[1]).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(categories.size, key = { categories[it].id }, contentType = { 0 }) { i ->
                        CategoryTile(names[i], categories[i].name, if (i == 0) Modifier.focusRequester(starts[1]) else Modifier) { store.current?.let { nav.push(Screen.InCategory(it, categories[i])) } }
                    }
                } }
            }
        }
    }
    fun HomeRows.sourceRow(row: Row, lead: Boolean) {
        item(key = row.name, contentType = 0) {
            val pager = store.pages(row)
            Box(Modifier.kept()) { TitleRow(row.name, pager?.items ?: row.items, cardW, edge, onFocus, if (lead) starts[2] else null, null, nav.opened to back, pager,
                onAll = if (pager == null) null else ({
                    // A website's list with filters: its category, the site's filters with it.
                    val src = store.current
                    val c = src?.takeIf { it.server != null }?.let { s -> store.categories[s.id]?.firstOrNull { it.name == row.name } }
                    if (src != null && c != null) nav.push(Screen.InCategory(src, c)) else nav.push(Screen.Listing(row.name, src?.name.orEmpty(), pager))
                }),
            ) { t -> nav.opened = row.name + t.key; open(t) } }
        }
    }
    fun HomeRows.lines() {
        // In the order the person put them for this source (Settings → Appearance → Home rows): Live TV and Keep watching
        // among its own rows where they were dragged; those hidden left out.
        val byName = rows.associateBy { it.name }
        var leadRow = true
        val theirs = store.friendLines()
        if (asksFirst) item(key = "check") { CheckCard(store.current!!, nav, Modifier.padding(start = edge, end = edge, top = 20.dp, bottom = 44.dp)) }
        // The rows kept from before are shown, and its site asks for a person before it gives new ones.
        store.current?.let { s -> val asks = store.checkOf(s); if (rows.isNotEmpty() && (asks == true || asks == false && !store.homeLoading)) item(key = "check") { CheckBar(s, Modifier.padding(start = edge, end = edge, bottom = 18.dp)) } }
        for (l in store.prefs.homeLines(store.current?.id, rows.map { it.name }, theirs)) if (!store.prefs.hidden(store.current?.id, l, theirs)) when (l) {
            is HomeLine.Friend -> friendRow(l.row)
            is HomeLine.Mine -> mineRow()
            is HomeLine.Part -> when (l.part) { HomePart.Friends -> friendsNow(); HomePart.Live -> liveRow(); HomePart.Watching -> { watchingRow(); christmasRow() }; HomePart.Categories -> categoryRows(); HomePart.Rows, HomePart.Banner -> {}
                HomePart.JustOut -> freshRow(" just out", tr("Just out for you"), out, false); HomePart.Coming -> freshRow(" coming", tr("Coming this week"), coming, true)
                HomePart.ForYou -> forYouRow(); HomePart.Because -> becauseRows() }
            is HomeLine.Of -> byName[l.name]?.let { sourceRow(it, leadRow); leadRow = false }
        }
        christmasRow()
        if (rows.isEmpty() && !asksFirst) {
            if (store.homeError != null) item(key = "error") {
                Column(Modifier.fillMaxWidth().padding(edge, 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    // A safe start left Home's source out: opened when asked, or another chosen above.
                    if (store.skippedHome != null && store.skippedHome == store.current?.id) { Txt(store.homeError!!, type.body, maxLines = 4); Spacer(Modifier.height(14.dp)); Button(tr("Open it"), look = Look.Primary) { store.openSkippedHome() }; return@Column }
                    val blocked = rememberBlocked(store.homeError) { store.showHome() }
                    Txt(blocked?.let(::blockedSaid) ?: store.homeError!!, type.body, maxLines = 4); Spacer(Modifier.height(14.dp))
                    HomeWays(store, nav, blocked != null)
                }
            } else item(key = "bones") {
                Column(Modifier.padding(horizontal = edge)) {
                    Bone(Modifier.padding(bottom = 10.dp).size(150.dp, 20.dp)); Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 3) { Bone(Modifier.size(cardW, cardW * 1.5f), 10.dp) } }
                }
            }
        }
    }
    val head = if (wide) null else rememberHeadBehind()
    if (spot) Box { SpotlightHome(nav, SpotLines().apply { lines() }.all, (today.map { it.title } + featured(rows)).firstOrNull() ?: watching.firstOrNull()?.first?.title ?: rows.firstOrNull()?.items?.firstOrNull(),
        edge, first, buttons, { t -> watching.firstOrNull { it.first.title.key == t.key }?.let { (p, from) -> { nav.playWatched(store, p, from) } } }, open)
        if (store.christmasDressed) FairyLights(Modifier.align(Alignment.TopCenter).statusBarsPadding()) } else
    Box { Margins(60.dp, 64.dp) { LazyColumn(Modifier.fillMaxSize().keptBehind(head).then(pulls).scrollBar(list), list, contentPadding = PaddingValues(bottom = 110.dp)) {
        item(key = "banner", contentType = 1) {
            Column {
                if (wide) Row(Modifier.clearOfTop().padding(start = edge, end = edge, top = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { buttons() }
                // On a phone they stay at the top, over the picture.
                else if (!bannered) Spacer(Modifier.clearOfTop().height(68.dp))
                // The banner goes as it likes as it is scrolled away; its bones only fade.
                if (shown.isNotEmpty()) Banner(shown, nav, edge, Modifier.focusRequester(first), list, bannerTags, open) else if (bannered) Box(if (wide) Modifier else Modifier.fadesAway(list, 420.dp)) { BannerBones(edge) }
                Spacer(Modifier.height(if (!bannered) 26.dp else if (wide) 4.dp else 22.dp))
            }
        }
        ListRows(this).lines()
    } }
    if (store.christmasDressed) FairyLights(Modifier.align(Alignment.TopCenter).statusBarsPadding())
    // Islands and Wheel: the source, the party, the space and the profile are at the bottom (Islands.kt, Wheel.kt); the top keeps only the days to Christmas, and Search where it is wanted there.
    if (!wide) { if (store.prefs.dock != Dock.Islands && store.prefs.dock != Dock.Wheel) HeadBar(list, edge, head, content = buttons) else if (store.christmasNow || store.prefs.orders.homeSearch) HeadBar(list, edge, head) {
        ChristmasChip(nav, small = false)
        if (store.prefs.orders.homeSearch) { Spacer(Modifier.weight(1f)); HomeSearch(nav, Modifier.glassy(round), 44.dp) }
    } }
    pullMark() }
}

/** Before there is a source: what there is to watch, going by. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Welcome(nav: Nav) {
    val type = LocalType.current; val first = nav.entry; val wide = LocalWide.current
    val store = LocalStore.current; val x = store.explore
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    // Inside a private space: its own, with no posters going by (whose would they be?).
    if (store.space != null) return SpaceWelcome(nav)
    LaunchedEffect(Unit) { x.load(if (x.hasKey && store.prefs.exploring.tmdb) Exploring.Films else Exploring.Anime, Seek()) }
    val titles = remember(x.rows) { x.rows.flatMap { it.pager.items }.filter { it.poster != null }.distinctBy { it.poster } }
    Box(Modifier.fillMaxSize().ground().clipToBounds()) {
        if (titles.size >= 12) Wall(titles, if (wide) Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.66f) else Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight(.62f))
        // Gone by where the words are.
        Box(Modifier.fillMaxSize().drawBehind {
            if (wide) { val rtl = Lang.rtl; drawRect(Brush.horizontalGradient(0f to Ink.base, .36f to Ink.base, .62f to Ink.base.copy(alpha = .55f), 1f to Ink.base.copy(alpha = .12f), startX = if (rtl) size.width else 0f, endX = if (rtl) 0f else size.width)); drawRect(Brush.verticalGradient(0f to Ink.base.copy(alpha = .7f), .2f to Color.Transparent, .75f to Color.Transparent, 1f to Ink.base)) }
            else drawRect(Brush.verticalGradient(0f to Ink.base.copy(alpha = .45f), .16f to Color.Transparent, .28f to Ink.base.copy(alpha = .15f), .44f to Ink.base.copy(alpha = .72f), .55f to Ink.base))
        })
        Column(if (wide) Modifier.align(Alignment.CenterStart).padding(start = 48.dp).widthIn(max = 460.dp) else Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 120.dp)) {
            Row(verticalAlignment = Alignment.Top) { Logo(30.dp, Modifier.padding(bottom = 26.dp)); if (store.christmasDressed) Holly(20.dp, Modifier.padding(start = 6.dp).offset(y = (-6).dp)) }
            Txt(if (store.platform.hour in 5..16) tr("What are you\nwatching today?") else tr("What are you\nwatching tonight?"), type.hero, maxLines = 3)
            // Said plainly on a new install (GitHub issue 38): no sources come with the app, and it can't load any by itself.
            Txt(tr("Streamlah comes with no sources and can't load any by itself. Add extensions to fill this screen."), type.body, Modifier.padding(top = 14.dp, bottom = 24.dp), 4)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(tr("Add extensions"), Icons.plus, Look.Primary, Modifier.focusRequester(first)) { nav.adding = Adding() }
                Button(tr("Explore"), Icons.compass) { nav.tab = Tab.Explore }
            }
        }
    }
}

/** A private space with nothing in it yet: what it is, and the ways to fill it or to leave it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpaceWelcome(nav: Nav) {
    val type = LocalType.current; val first = nav.entry; val wide = LocalWide.current
    val store = LocalStore.current
    val hue = Color(0xFF8E6CFF)
    Box(Modifier.fillMaxSize().ground().clipToBounds().drawBehind {
        drawRect(Brush.radialGradient(listOf(hue.copy(alpha = .26f), Color.Transparent), androidx.compose.ui.geometry.Offset(size.width * (if (Lang.rtl) .2f else .8f), size.height * .3f), size.minDimension * .9f))
    }) {
        // A large lock, faint, where the posters would be.
        Box(if (wide) Modifier.align(Alignment.CenterEnd).padding(end = 120.dp) else Modifier.align(Alignment.TopCenter).padding(top = 110.dp)) { Icon(Icons.lock, if (wide) 220.dp else 150.dp, hue.copy(alpha = .16f)) }
        Column(if (wide) Modifier.align(Alignment.CenterStart).padding(start = 48.dp).widthIn(max = 480.dp) else Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 120.dp)) {
            Box(Modifier.padding(bottom = 22.dp).size(64.dp).background(hue.copy(alpha = .18f), RoundedCornerShape(20.dp)), Alignment.Center) { Icon(Icons.unlock, 30.dp, hue) }
            Txt(tr("Your private space"), type.hero, maxLines = 3)
            Txt(tr("Only you can see what's here. NSFW extensions and Hentai in Explore show only in this space."), type.body, Modifier.padding(top = 14.dp, bottom = 20.dp), 4)
            // What to do, in order, each a way to do it: a remote goes down them.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                var n = 0
                StepLine(++n, tr("Add NSFW extensions"), Icons.plus, Modifier.focusRequester(first), main = true) { nav.push(Screen.Extensions()) }
                if (store.outsideExtensions.isNotEmpty()) StepLine(++n, tr("Or move yours in from your profile"), Icons.puzzle) { nav.push(Screen.Setting(Part.Space)) }
                // Those saved before there was a space: one just made takes none by itself ([Store.bringNsfwIn]).
                var titles by remember { mutableIntStateOf(0) }
                LaunchedEffect(store.space?.outside) { titles = store.nsfwOutside().size }
                if (titles > 0) StepLine(++n, tr("Move NSFW titles in"), Icons.library) { store.scope.launch { store.bringNsfwIn() } }
                StepLine(++n, tr("Lock it when you're done"), Icons.lock) { leaveSpace(store, nav) }
            }
        }
    }
}

/** A category with no source in it: where to get one, or the sources that could be shown here. */
@Composable
internal fun NoneHere(nav: Nav, media: Media) {
    val type = LocalType.current; val first = nav.entry; val wide = LocalWide.current
    val store = LocalStore.current
    if (store.platform.keys) LaunchedEffect(media) { first.take() }
    val hidden = store.prefs.hiddenIn(store.homeSources, media)
    Box(Modifier.fillMaxSize().ground().drawBehind { drawRect(Brush.radialGradient(listOf(media.color.copy(alpha = .22f), Color.Transparent), androidx.compose.ui.geometry.Offset(size.width * .7f, 0f), size.width * .9f)) }) {
        Column(if (wide) Modifier.align(Alignment.CenterStart).padding(start = 48.dp).widthIn(max = 480.dp) else Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 130.dp)) {
            Box(Modifier.padding(bottom = 22.dp).size(64.dp).background(media.color.copy(alpha = .18f), RoundedCornerShape(20.dp)), Alignment.Center) { Icon(media.icon, 30.dp, media.color) }
            Txt(tr("Nothing in {1} yet", media.label), type.hero, maxLines = 3)
            Txt(if (hidden.isNotEmpty()) tr("{1} could show here. Show them in Sources, or add extensions.", counted(hidden.size, "source")) else tr("Add extensions that have it to fill this screen."), type.body, Modifier.padding(top = 14.dp, bottom = 24.dp), 3)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(tr("Add extensions"), Icons.plus, Look.Primary, Modifier.focusRequester(first)) { nav.adding = Adding(media) }
                if (hidden.isNotEmpty()) Button(tr("Sources"), Icons.sources) { nav.push(Screen.PickSource) }
            }
        }
    }
}

/** Columns of posters, drifting by turns up and down; still on a small box. */
@Composable
private fun Wall(titles: List<Title>, modifier: Modifier) = BoxWithConstraints(modifier) {
    val store = LocalStore.current; val still = store.light
    val w = if (maxWidth < 500.dp) 112.dp else 150.dp; val h = w * 1.5f; val gap = 14.dp
    val columns = (maxWidth / (w + gap)).toInt() + 2; val each = (maxHeight / (h + gap)).toInt() + 2
    val drift = if (store.still) null else androidx.compose.animation.core.rememberInfiniteTransition().animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(each * 9000, easing = androidx.compose.animation.core.LinearEasing)))
    val come = remember { androidx.compose.animation.core.Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { come.animateTo(1f, androidx.compose.animation.core.tween(900)) }
    Row(Modifier.align(Alignment.Center).requiredWidth((w + gap) * columns).graphicsLayer { rotationZ = -7f; scaleX = 1.12f; scaleY = 1.12f; alpha = come.value }, Arrangement.spacedBy(gap)) {
        for (c in 0 until columns) Column(Modifier.requiredHeight((h + gap) * each).wrapContentHeight(Alignment.Top, unbounded = true).graphicsLayer {
            val whole = (h + gap).toPx() * each; val p = drift?.value ?: .3f
            translationY = if (c % 2 == 0) -whole * p else -whole * (1 - p)
        }, Arrangement.spacedBy(gap)) {
            // Twice over, so that its end meets its beginning.
            repeat(2) { for (r in 0 until each) Poster(titles[(c * each + r) % titles.size], w, h, radius = 14.dp) }
        }
    }
}

@Composable
fun DetailsScreen(screen: Screen.DetailsOf, nav: Nav) {
    val start = screen.title
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current // A hold felt, as a held poster is (combinedClickable buzzes its own).
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val first = remember { FocusRequester() }
    LaunchedEffect(attempt) {
        error = screen.failed; screen.failed = null
        if (error != null) return@LaunchedEffect
        if (screen.details == null) screen.details = store.known(start)
        if (screen.details == null) try { screen.details = store.details(start) } catch (e: CancellationException) { throw e } catch (t: Throwable) { store.checkClock(); error = t.message ?: tr("Could not open this title") }
    }
    val blocked = rememberBlocked(error) { attempt++ }
    val d = screen.details
    if (d != null) screen.places?.let { p -> if (p.all.none { it.title.key == start.key && it.season != null }) remember(d) { store.tellFound(d.title, p.title) } }
    LaunchedEffect(Unit) { store.opensPage(start) }
    // Not a title but a list of them (a website's service's or person's page): its page of titles in this one's place.
    LaunchedEffect(d) {
        val listed = d?.listing ?: return@LaunchedEffect
        val src = store.source(start.source) ?: return@LaunchedEffect
        store.pages(Row(d.title.name, listed, section = start.url, more = true), src, kept = false)?.let { nav.replace(screen, Screen.Listing(d.title.name, src.name, it)) }
    }
    // The series a film is in, by its TMDB id or the one its name was matched to.
    val series = rememberSeries(start, d)
    // Which title it is, ready for the player's skips.
    val reading = start.read; val novel = start.type == NovelParts.KIND
    // Its trailer, looked for at once rather than once its details are there.
    LaunchedEffect(Unit) { if (!reading && !novel && start.type != "Live" && start.source != DIRECT && start.source != LIVE) store.trailerSoon(start) }
    LaunchedEffect(d) { if (d != null && d.episodes.isNotEmpty() && store.prefs.skips && !reading) store.idsOf(start, d, false) }
    PlacesLook(screen, d, error != null)
    // Which show it is, from its name, while its source still fetches its episodes: their pictures come with them.
    LaunchedEffect(Unit) { if (!reading && !novel) store.matchSoon(start) }
    val tile = remember { FocusRequester() }
    // Which button's choices are open: the focus goes back to it.
    val tools = remember { List(6) { FocusRequester() } }
    var tool by remember { mutableIntStateOf(-1) }
    if (store.platform.keys) {
        LaunchedEffect(error != null) { first.take() }
        LaunchedEffect(nav.closedSheet) { if (nav.closedSheet > 0 && nav.sheet == null && nav.stack.lastOrNull() === screen) { if (tool >= 0) tools[tool].take() else tile.take(); tool = -1 } }
        LaunchedEffect(d != null) { if (d != null && screen.opened != null) tile.take() }
    }
    // Issue 45: the name its site writes, whole where its row or its page tells it, kept where the person asked (Title page, Source's own name).
    // Kept with it whatever is shown: its page may call it by another of its names (Tantara is Show Business on Cinemeta), and a trailer is found by any (issue 53).
    val t = (d?.title?.let { if (start.explored || start.name.isBlank()) it else { val whole = start.full ?: it.full ?: start.name; it.copy(name = if (store.prefs.posters.siteNames) whole else it.name, full = whole.takeIf { w -> w != it.name }) } } ?: start).let { screen.places?.postered(it) ?: it }
    // Wide, its trailer plays behind the page where its art was: the art goes meanwhile.
    val hero = remember(start.key) { Hero(!store.prefs.trailerSound, store.prefs.trailer.dubbed) }
    // Its picture: its poster, and over it the source's wide one, else TMDB's where it is surely this title.
    val art = rememberTitleArt(screen, d, error != null) { of ->
        // By the ids its name was matched to where its page gives none, as its logo is found: "Naruto - Season 1" (CineTv) is no name on TMDB, so it had only its poster.
        store.explore.backdropFor(t, of) ?: of?.ids?.takeIf { it["imdb"]?.startsWith("tt") != true && it["tmdb"] == null }?.let { store.idsOf(t, of, t.isFilm || of.episodes.isEmpty()) }
            ?.takeIf { it["imdb"]?.startsWith("tt") == true || it["tmdb"] != null }?.let { store.explore.backdropFor(t, of, it) }
    }
    // How its name is shown (0 while its logo is looked for, 1 its logo, 2 in words): the poster beside a wide picture and a logo is left out ([Prefs.hideSidePoster]).
    var named by remember(start.key) { mutableStateOf(0) }
    val picture = rememberAmbient { art.light(t, wide && !hero.showing) }
    val edge = if (wide) 56.dp else 20.dp
    // A manga's chapters from more than one group: all of them first, then each group's.
    val groups = remember(d) { val by = d?.episodes.orEmpty().groupBy { Pair(it.season, it.dub) }; if (reading && !novel && by.size > 1) mapOf(ALL_CHAPTERS to d!!.episodes) + by else by }
    val progress = store.progress(start)
    val group = screen.group ?: remember(d) { d?.episodes?.firstOrNull { it.data == progress?.data }?.let { Pair(it.season, it.dub) } ?: groups.keys.firstOrNull() }
    val episodes = groups[group].orEmpty()
    val looks = store.looks(start)
    // Its episodes' pictures, or where the show is known and they have none yet, its own picture standing in for them.
    // Its background, else its poster (Kisskh gives no background, and its posters are wide).
    val stand = d?.background ?: d?.title?.poster ?: start.poster
    val pictured = remember(episodes, looks, stand) { looks != null && (episodes.any { looks.of(it)?.picture != null } || stand != null && episodes.any { looks.of(it) != null }) }
    // As the person has episodes laid out; numbers only where each has one.
    val layout = if (reading || novel) EpisodeLayout.Automatic else store.prefs.posters.episodes
    val dense = remember(episodes, pictured, layout) { when (layout) {
        EpisodeLayout.Automatic -> !pictured && numbersOnly(episodes)
        EpisodeLayout.Numbers -> episodes.all { it.number != null }
        else -> false
    } }
    val cards = layout == EpisodeLayout.Cards
    // Wide, three to a line; two where each one's picture, score or words need the room and the window is under 1250 wide.
    val windowW = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() }
    val rich by remember(episodes, pictured) { derivedStateOf { pictured || episodes.any { store.episodeScore(start, it) != null || store.episodePlot(start, it) != null } } }
    // Cards are one line, which goes along.
    val columns = if (cards) maxOf(1, episodes.size) else if (dense) (if (wide) 10 else 5) else if (wide) (if (windowW >= 1250.dp || !rich) 3 else 2) else 1
    // Newest first or oldest, as last chosen for a title of its category (Discord: it went back to oldest on coming again).
    val newest = store.mediaOf(start) in store.prefs.orders.newestFirst
    val ordered = remember(episodes, newest) { if (newest) episodes.asReversed() else episodes }
    val pages = remember(ordered, dense) { pagesOf(ordered, if (!dense) 30 else if (ordered.size > 500) 100 else 50) }
    val page = (if (screen.page >= 0) screen.page else remember(pages) { pages.indexOfFirst { p -> p.any { it.data == progress?.data } } }).coerceIn(0, pages.size - 1)
    // Searched: those whose number begins so, or whose name says it, all of them rather than a range.
    val q = screen.find.text.toString().trim()
    val found = remember(ordered, q) { if (q.isEmpty()) null else ordered.filter { e -> e.number?.toString()?.startsWith(q) == true || e.full().contains(q, ignoreCase = true) } }
    val lines = remember(pages, page, columns, found) { (found ?: pages[page]).chunked(columns) }
    // Its episodes' pictures where they can be had (anime's a page at a time).
    LaunchedEffect(d, pages[page]) { if (d != null && d.episodes.isNotEmpty() && !reading) store.findLooks(start, d, d.episodes, pages[page]) }
    // Each episode's score and what it is about, from IMDb: all of them at once.
    LaunchedEffect(d) { if (d != null && d.episodes.isNotEmpty() && !reading) store.findEpisodeScores(start, d, d.episodes) }
    // What is still to come of it, and when ([StillToCome]).
    LaunchedEffect(d) { if (d != null && d.episodes.isNotEmpty() && !d.ended && airs(start) && start.source != DIRECT && !start.ownBook) store.airingSoon(listOf(start)) }
    // An anime's filler, mixed and recap episodes (Jikan's, else animefillerlist.com's).
    LaunchedEffect(d) { if (d != null && d.episodes.isNotEmpty() && !reading) store.findFiller(start, d, d.episodes) }
    // The season map, open under the tools; its episodes those of the dub chosen, each once.
    var mapOpen by remember(start.key) { mutableStateOf(false) }
    val mapped = remember(d, group) { d?.episodes.orEmpty().let { all -> all.filter { it.dub == group?.second }.ifEmpty { all } } }
    val scored = !reading && (mapped.count { store.episodeScore(start, it) != null } >= 2 || mapped.any { episodeKind(start, it) != null })
    val list = rememberLazyListState()
    val bar = rememberNameBar(t, list)
    val scope = rememberCoroutineScope()
    val marks = store.marks(start)
    fun keep(own: Title, list: List<Episode>, film: Boolean, art: String?) = askDownload(store, nav, own, listOf(((if (list.size == 1) place(list[0].season, list[0].number) ?: list[0].name else null) ?: counted(list.size, if (reading) "chapter" else "episode")) to list), film, art, reading, // What is still to come isn't offered with the rest.
        pool = if (film) emptyList() else episodes.filter { e -> e in list || !store.ahead(start, e, null) })
    // Its extension plays it itself (CloudStream's CustomMedia: a game): its own code opens what it shows, with no player
    // waiting on it, and nothing of the same name looked for in the other sources. What it gives to play after all plays.
    val ownPlay = d?.title?.type == OWN_PLAY
    var opening by remember { mutableStateOf(false) }
    fun playOwn(e: Episode) {
        if (opening) return
        opening = true
        scope.launch {
            try {
                val got = store.streams(t.copy(url = start.url), e.data)
                if (got.links.isNotEmpty()) nav.push(Screen.Play(t.copy(url = start.url), listOf(e), 0, 0, d?.background, chosen = got to got.links[0]))
            } catch (x: CancellationException) { throw x } catch (x: Throwable) { store.notice = (x as? EngineError)?.message ?: tr("Could not find streams") } finally { opening = false }
        }
    }
    /** Opened from Search: the player knows who else has it ([nextSource]). */
    fun ofPlaces(s: Screen.Play) = s.also { screen.places?.takeIf { !it.title.read }?.let { p -> s.places = p; s.fresh = progress == null; p.begin(screen.title) } }
    fun playAt(e: Episode, chosen: Pair<Streams, Stream>? = null, preview: Boolean = false) {
        screen.opened = e.data
        if (ownPlay) { playOwn(e); return }
        if (novel) { val all = d!!.episodes; val left = progress?.takeIf { it.data == e.data && !finished(it.positionMs, it.durationMs) }; nav.push(Screen.Novel(t.copy(url = start.url), all, all.indexOf(e), left?.within ?: 0f).also { it.preview = preview }); return }
        if (reading) { val all = episodes; val left = progress?.takeIf { it.data == e.data && !finished(it.positionMs, it.durationMs) }; nav.push(Screen.Read(t.copy(url = start.url), all, all.indexOf(e), left?.positionMs?.toInt() ?: 0, startWithin = left?.within ?: 0f).also { it.preview = preview }); return }
        val line = queue(d!!.episodes, e); nav.push(ofPlaces(Screen.Play(t.copy(url = start.url), line, line.indexOf(e), progress?.takeIf { it.data == e.data }?.positionMs ?: 0, d?.background, chosen = chosen)).also { it.preview = preview }) }
    /** A phone or tablet, and what a TV or computer could play from its own sources (RemoteUi.kt). */
    val toScreens = store.platform.mobile && !reading && !novel && !ownPlay && t.type != "Live" && start.source != DIRECT && start.source != LIVE && !t.trailer
    /** What is kept of it here at all: with history off, or played by its extension itself, a preview is no different. */
    val keepsPlace = store.prefs.history && !ownPlay && t.type != "Live" && !t.trailer
    fun whereNow(): Episode? = hereIn(d!!.episodes, progress, marks)
    fun previewNote(here: Episode?) = here?.let { tr("Your place stays at {1}", atSaid(it, reading)) } ?: if (reading) tr("Not added to Keep reading") else tr("Not added to Keep watching")
    /** An episode on top of a menu: its picture and name. */
    fun headOf(e: Episode, main: androidx.compose.ui.graphics.vector.ImageVector, under: String? = null, notes: Map<Int, String> = emptyMap()): SheetHead {
        val seen = marks[e.id] == 1f
        // Its picture and name as its line has them: TMDB's name only where its source gives none, and neither shown early where spoilers are hidden.
        val look = looks?.of(e); val hidden = store.prefs.spoilers && !seen && progress?.data != e.data
        val name = ownTitle(e.name, e.number)?.takeIf { numberInName(e.name) == null } ?: look?.name?.takeIf { !hidden && !reading }
        val number = shownNumber(e)?.let { if (reading) tr("Chapter {1}", it) else tr("Episode {1}", it) }
        val season = e.season?.takeIf { it > 0 && !reading }?.let { tr("Season {1}", it) }
        val over = listOfNotNull(season, number.takeIf { name != null }).joinToString("  ·  ").ifEmpty { null } ?: t.name
        return SheetHead(over, name ?: number ?: e.label, under, main, notes) {
                if (reading) Poster(start, MENU_TALL.first, MENU_TALL.second, url = d?.title?.poster ?: start.poster, radius = 8.dp)
                else Box {
                    val (w, h) = MENU_WIDE
                    if (hidden && store.light) Box(Modifier.size(w, h).background(Ink.line, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)), Alignment.Center) { Icon(Icons.play, 18.dp, Ink.mute) }
                    else Poster(start.copy(posterHeaders = if (look?.picture != null) null else start.posterHeaders, name = ""), w, h, if (hidden) Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).blur(16.dp) else Modifier, url = look?.picture ?: e.poster ?: stand, radius = 12.dp, or = listOf(stand))
                    marks[e.id]?.takeIf { it > 0f && !seen }?.let { Box(Modifier.align(Alignment.BottomStart).padding(7.dp).size(w - 14.dp, 4.dp).farLine(it)) }
                }
        }
    }
    /** An episode pressed. Where the person asked for it, one out of order says so first: looked at only, or the place moved there (Lims, Discord). */
    fun press(e: Episode) {
        val here = if (keepsPlace && store.prefs.orders.askPlace) whereNow() else null
        val way = if (!keepsPlace || !store.prefs.orders.askPlace) Way2.Here else wayTo(if (group == ALL_CHAPTERS) episodes else queue(d!!.episodes, e), here, e)
        if (way == Way2.Here) { playAt(e); return }
        screen.opened = e.data
        val look = Triple(tr("Preview only"), eyeOn, { playAt(e, preview = true) }); val sign = if (reading) Icons.book else Icons.play
        val go = Triple(if (way != Way2.Start) tr("Move my place here") else if (reading) tr("Start reading") else tr("Start watching"), sign, { playAt(e) })
        // Going back is mostly to look, going on mostly meant.
        val both = if (way == Way2.Back) listOf(look, go) else listOf(go, look)
        val left = progress?.takeIf { !reading && here != null && it.data == here.data && it.durationMs > 0 && !it.caughtUp }?.let { ((it.durationMs - it.positionMs) / 60_000).toInt() } ?: 0
        nav.sheet = Sheet(e.full(), null, both.map { it.first to it.third }, marks = { i -> both.getOrNull(i)?.let { SheetMark(it.second, Hue.slate, i) } },
            head = headOf(e, both[0].second, here?.let { listOfNotNull(youAt(it, reading), if (left > 0) tr("{1} min left", left) else null).joinToString("  ·  ") }, mapOf(both.indexOf(look) to previewNote(here))))
    }
    /** An episode's choices, held: play it, mark it, download it; what it is about above them. */
    fun episodeSheet(e: Episode) {
        screen.opened = e.data
        val seen = marks[e.id] == 1f; val line = if (group == ALL_CHAPTERS) episodes else queue(d!!.episodes, e); val before = line.take(line.indexOf(e) + 1)
        // What there is to do: to play it, in one card, then to mark it, in another; each with its sign.
        val doing = listOfNotNull<Triple<androidx.compose.ui.graphics.vector.ImageVector, Int, Pair<String, () -> Unit>>>(
            Triple(if (reading) Icons.book else Icons.play, 0, (if (reading) tr("Read") else tr("Play")) to { playAt(e) }),
            if (keepsPlace) Triple(eyeOn, 1, tr("Preview only") to { playAt(e, preview = true) }) else null,
            if (toScreens) Triple(Icons.tv, 1, tr("Play on a TV or computer") to { val line = queue(d!!.episodes, e); store.remoteAsk(Screen.Play(t.copy(url = start.url), line, line.indexOf(e), progress?.takeIf { it.data == e.data }?.positionMs ?: 0, d?.background))?.let { nav.remote = RemoteView.Pick(it) }; Unit }) else null,
            // Its streams listed first: one picked plays here, its ↗ in another app (Discord: a server and another player for any episode).
            if (reading || novel || ownPlay) null else Triple(Icons.lines, 1, tr("Choose the stream") to { chooseStream(store, nav, scope, t.copy(url = start.url), e.data, e) { playAt(e, it); screen.opened = null } }),
            if (start.ownBook) null else store.downloads.of(start, e.data).let { k -> Triple(Icons.download, 1, if (k == null) tr("Download") to { keep(t.copy(url = start.url), listOf(e), false, d?.background ?: t.poster) } else tr("Its download") to { downloadSheet(store, nav, k) }) },
            Triple(Icons.check, 2, (if (reading) (if (seen) tr("Mark as not read") else tr("Mark as read")) else if (seen) tr("Mark as not watched") else tr("Mark as watched")) to { store.setWatched(start, listOf(e), !seen, d) }),
            if (before.size > 1) Triple(Icons.checks, 2, (if (reading) tr("Mark all up to here as read") else tr("Mark all up to here as watched")) to { store.setWatched(start, before, true, d) }) else null,
        )
        val previewAt = doing.indexOfFirst { it.first === eyeOn }
        nav.sheet = Sheet(e.full(), store.episodePlot(start, e), doing.map { it.third }, marks = { i -> doing.getOrNull(i)?.let { SheetMark(it.first, Hue.slate, it.second) } },
            head = headOf(e, doing[0].first, notes = if (previewAt < 0) emptyMap() else mapOf(previewAt to previewNote(whereNow()))))
    }
    val hasTools = episodes.size > 1 || groups.size > 6
    // Each season's poster (TMDB's, Roni after Nuvio); one it has none of has the show's own, where most have theirs. However many
    // seasons there are: without them they are pills, or a list to choose from past six (Discord, jeckson).
    val seasonArt = remember(groups, looks, reading) { if (reading || groups.size < 2) null else looks?.posters?.let { seasonPosters(groups.keys.map { it.first ?: looks.unnumbered }, it, d?.title?.poster ?: start.poster) } }
    val seasonRow = groups.size in 2..6 || seasonArt != null
    // A phone's Subbed and Dubbed of one season: a sliding pill under the count, not chips above it.
    val dubPill = !wide && hasTools && !reading && groups.size in 2..3 && groups.keys.all { it.second != null } && groups.keys.distinctBy { it.first }.size == 1
    // Its bookmarks, kept from its page or the one it was opened from elsewhere (the same title by another address).
    val bookmarked = (store.bookmarks(start) + (if (t.key != start.key) store.bookmarks(t) else emptyList())).sortedByDescending { it.second.at }
    // What comes before the episodes.
    val before = 1 + (if (bookmarked.isEmpty()) 0 else 1) + (if (d?.cast.isNullOrEmpty()) 0 else 1) + (if (seasonRow && !dubPill) 1 else 0) + (if (hasTools) 1 else 0) + (if (mapOpen && scored) 1 else 0)
    // Where the lines of episodes really begin in the list: [before] is a guess, as the page above them changes with the title.
    val lineKeys by rememberUpdatedState(lines.map { it[0].data })
    suspend fun toLine(line: Int, offset: Int = 0) {
        list.scrollToItem((before + line).coerceAtLeast(0), offset)
        repeat(3) {
            withFrameNanos { }
            val seen = list.layoutInfo.visibleItemsInfo
            val hit = seen.firstOrNull { it.key in lineKeys }
            if (hit == null) { list.scrollToItem((seen.lastOrNull()?.index ?: 0) + 1); return@repeat }
            val first = hit.index - lineKeys.indexOf(hit.key)
            if (seen.none { it.index == first + line } || offset != 0) list.scrollToItem((first + line).coerceAtLeast(0), offset)
            return
        }
    }
    // The one asked for by its number: lit a moment, as a mouse puts no ring on what has the focus.
    var lit by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(lit) { if (lit != null) { kotlinx.coroutines.delay(2200); lit = null } }
    fun reach(e: Episode, line: Int) {
        screen.opened = e.data
        scope.launch {
            if (list.layoutInfo.visibleItemsInfo.none { it.key == lineKeys.getOrNull(line) }) toLine((line - 1).coerceAtLeast(0))
            tile.take()
        }
    }
    /** Where this person is in the show: the episode Play would play. Nothing seen yet, nowhere. */
    val here = progress?.let { p -> episodes.firstOrNull { it.data == p.data } } ?: if (episodes.any { marks[it.id] == 1f }) episodes.firstOrNull { marks[it.id] != 1f } else null
    // Ready for Play: asked for once this person has stayed a moment.
    val likely = if (d == null) null else if (d.episodes.isEmpty()) d.movieData else (here ?: queue(d.episodes, episodes.first()).firstOrNull { marks[it.id] != 1f })?.data
    // Not one its extension plays itself: asking for its streams would start it.
    LaunchedEffect(likely) { if (likely != null && !ownPlay) { delay(store.earlyAfterMs); store.prepare(t, likely, onPage = true) } }
    DisposableEffect(likely) { onDispose { likely?.let(store::leftPage) } }
    val hereLine = if (here == null) -1 else lines.indexOfFirst { here in it }
    /** [choose]: held (or right-clicked), its streams are listed here first, and the one picked plays. */
    fun play(choose: Boolean = false, there: Boolean = false) {
        if (d == null) return
        // Where it stands, else the first one not seen yet.
        val e = if (d.episodes.isEmpty()) null else d.episodes.firstOrNull { it.data == progress?.data } ?: queue(d.episodes, episodes.first()).let { q -> q.firstOrNull { marks[it.id] != 1f } ?: q.first() }
        val data = e?.data ?: d.movieData ?: return
        if (ownPlay) { playOwn(e ?: Episode(t.name, null, null, data, null, null, null)); return }
        if (there) {
            val s = if (e == null) Screen.Play(t.copy(url = start.url), listOf(Episode(t.name, null, null, data, null, null, null)), 0, progress?.positionMs ?: 0, d.background)
                else queue(d.episodes, e).let { q -> Screen.Play(t.copy(url = start.url), q, q.indexOf(e), progress?.takeIf { it.data == e.data }?.positionMs ?: 0, d.background) }
            store.remoteAsk(s)?.let { nav.remote = RemoteView.Pick(it) }; return
        }
        fun go(chosen: Pair<Streams, Stream>?) {
            if (e == null) nav.push(ofPlaces(Screen.Play(t.copy(url = start.url), listOf(Episode(t.name, null, null, data, null, null, null)), 0, progress?.positionMs ?: 0, d.background, chosen = chosen)))
            else { playAt(e, chosen); screen.opened = null }
        }
        if (choose) chooseStream(store, nav, scope, t.copy(url = start.url), data, e ?: Episode(t.name, null, null, data, null, null, null), ::go) else go(null)
    }
    Box(Modifier.fillMaxSize().ambient(picture)) { if (wide && !ownPlay) PageTrailer(t.copy(url = start.url), d, hero, list); Margins(200.dp, 110.dp) { LazyColumn(Modifier.fillMaxSize().underBar(bar).scrollBar(list), list, contentPadding = PaddingValues(bottom = 60.dp)) {
        item(key = "head") {
            val head = @Composable { m: Modifier ->
                Column(m) {
                    Box(bar.ofName) { TitleName(t, d, error != null) { how, logo -> named = how; bar.named(how, logo) } }
                    // Its age rating: its source's, else TMDB's by the ids the source gives.
                    val rating by produceState(d?.rating, d) { value = d?.rating ?: d?.let { store.ratingOf(t, it).first } }
                    // Its scores on IMDb, Rotten Tomatoes (critics and audience), Metacritic, TMDB, Trakt, AniList and MyAnimeList, each by its name; a title from TMDB or AniList shows its own score among them, not beside.
                    // Each opens its page there in StreamLah's own browser ([SiteBrowser]): a television's too, moved by its pointer.
                    val scores by produceState(emptyList<Score>(), d) { if (d != null) value = store.scoresOf(t, d) { value = it } }
                    Meta(if (t.explored && scores.isNotEmpty()) t.copy(score = null) else t, d?.minutes, Modifier.padding(top = 12.dp), rating)
                    ArrivingPart(scores.isNotEmpty()) { Scores(scores, Modifier.padding(top = 10.dp)) { s -> s.page?.let { nav.push(Screen.Site(it)) } } }
                    // A film seen to its end, or marked so, and a show finished (Completed): it says so here, as its episodes do for a show.
                    val doneHere = store.done(start)
                    val filmSeen = d != null && !reading && d.episodes.isEmpty() && d.movieData != null && store.filmWatched(start)
                    val showDone = d != null && !reading && !novel && d.episodes.isNotEmpty() && doneHere != null
                    val doneWord = if (filmSeen) doneHere?.let { tr("Watched · {1}", dayText(localDay(it.at))) } ?: tr("Watched")
                        else if (showDone) (if (doneHere!!.airing) tr("Up to date · {1}", counted(d!!.episodes.size, "episode")) else tr("Completed · {1}", counted(d!!.episodes.size, "episode"))) else null
                    // The series it is in: Part 5 of 10 · its collection, and a universe's.
                    ArrivingPart(series.second.isNotEmpty()) { SeriesLines(start, series, nav, Modifier.padding(top = 10.dp).widthIn(max = 620.dp)) }
                    if (doneWord != null) Row(Modifier.padding(top = 10.dp).background(Ink.pandan.copy(alpha = .14f), RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.check, 14.dp, Ink.pandan); Txt(doneWord, type.small.copy(color = Ink.pandan, fontWeight = FontWeight.SemiBold), Modifier.padding(start = 6.dp), maxLines = 1)
                    }
                    val where = remember(start.key, store.savedMarks, store.trackers.lists.all) { store.savedWhere(start) }
                    // Kept for when there is no connection: a film at once, of a show which of its episodes is asked.
                    val film = d != null && d.episodes.isEmpty() && d.movieData != null
                    val kept by remember(d) { derivedStateOf { if (film) store.downloads.of(start, d?.movieData.orEmpty())?.let { it.state to (it.part * 100).toInt() / 100f } else null } }
                    fun askKeep() {
                        if (d == null) return
                        tool = 2
                        val own = t.copy(url = start.url); val art = d.background ?: t.poster
                        if (film) { val k = store.downloads.of(start, d.movieData!!); if (k == null) keep(own, listOf(Episode(t.name, null, null, d.movieData, null, null, null)), true, art) else downloadSheet(store, nav, k) }
                        else {
                            fun free(l: List<Episode>) = l.filter { store.downloads.of(start, it.data) == null }
                            val left = free(episodes); val unseen = left.filter { marks[it.id] != 1f }; val next = queue(d.episodes, here ?: episodes.first()).let { q -> q.drop(q.indexOfFirst { it.data == (here ?: episodes.first()).data }.coerceAtLeast(0)) }
                            // Which of them, how large and whether it fits: one panel, the next one chosen.
                            askDownload(store, nav, own, listOfNotNull(
                                free(next).firstOrNull()?.let { e -> (place(e.season, e.number) ?: e.name ?: tr("The next one")) to listOf(e) },
                                free(next).take(5).takeIf { it.size == 5 }?.let { l -> tr("Next 5") to l },
                                if (unseen.size in 2 until left.size) (if (reading) tr("Not read ({1})", unseen.size) else tr("Not watched ({1})", unseen.size)) to unseen else null,
                                if (left.size > 1) tr("All {1}", left.size) to left else null,
                            ), false, art, reading, hint = tr("To download just one, hold it on the title's page"), seeKept = store.downloads.all.any { it.title.key == start.key }, pool = episodes)
                        }
                    }
                    // A film marked watched, or a show completed, without playing it to its end; or taken back, asked first.
                    val seenAll = if (film) filmSeen else showDone
                    val seenWord = if (seenAll) tr("Mark as not watched") else if (film) tr("Mark as watched") else tr("Mark as completed")
                    fun askSeen() {
                        if (d == null) return
                        if (seenAll) nav.sheet = Sheet(tr("Mark as not watched?"), if (film) tr("It leaves Completed") else tr("The marks on all {1} go, and it leaves Completed", counted(d.episodes.size, "episode")), listOf(
                            tr("Mark as not watched") to { if (film) store.setFilmWatched(start, d.movieData!!, false) else store.setCompleted(start, d, false) }, tr("Keep it") to {}))
                        else if (film) store.setFilmWatched(start, d.movieData!!, true)
                        else nav.sheet = Sheet(tr("Mark as completed?"), tr("All {1} are marked watched", counted(d.episodes.size, "episode")), listOf(tr("Mark as completed") to { store.setCompleted(start, d, true) }, tr("Not now") to {}))
                    }
                    val live = t.type == "Live"
                    val watched = !reading && !novel && !ownPlay && !live
                    val keeps = error == null && !live && !ownPlay && !start.ownBook
                    val together = error == null && !live && !reading && !ownPlay && store.source(t.source)?.let { it.addon == null } == true
                    val tasted = error == null && d != null && watched && store.tellsTaste(start)
                    val befriended = store.friends.book().friends.isNotEmpty() && !live && start.source != DIRECT && !start.ownBook
                    val page = d?.ids?.get("web")?.takeIf { it.startsWith("http") } ?: store.sitePage(start)
                    // The same title on one of the person's own servers.
                    val owned by produceState<Pair<MediaServer, Title>?>(null, d) { if (d != null && !reading && store.servers.isNotEmpty() && store.source(start.source)?.server == null) value = store.library.owned(d.title.name, d.title.year ?: start.year, d.ids).firstOrNull() }
                    // Down goes to the episode one is at, past what is between.
                    val past = Modifier.onPreviewKeyEvent { k ->
                        if (k.key != Key.DirectionDown || hereLine < 0) false else { if (k.type == KeyEventType.KeyDown) reach(here!!, hereLine); true }
                    }
                    // What else can be done with it: one line of the most used, each with its name, the rest behind More. The same everywhere.
                    val (seeking, trailer) = rememberTrailer(t.copy(url = start.url), d.takeIf { watched && start.source != DIRECT && start.source != LIVE }, nav)
                    val whole by remember(d, episodes) { derivedStateOf { d != null && episodes.isNotEmpty() && store.downloads.all.count { it.state == Saved2.Done && it.title.key == start.key } >= episodes.size && episodes.all { store.downloads.of(start, it.data)?.state == Saved2.Done } } }
                    val got = whole || kept?.first == Saved2.Done
                    // Opened from Search: how many sources have it, and the choice of them; one alone, by its name, where others could be asked.
                    val places = screen.places
                    // By link, to anyone: in a phone's line; behind More on a computer and a TV, where the line has no room beside Play.
                    val moves = offersMove(start)
                    val share = if (shareable(store, start)) Act(Icons.share, tr("Share"), hue = Hue.teal) { shareTitle(store, nav, t.copy(url = start.url, source = start.source)) } else null
                    val acts = listOfNotNull(
                        places?.takeIf { p -> p.count > 1 || store.sources.count { seeks(p.title, it) } > 1 }?.let { p -> Act(Icons.sources, if (p.count > 1) counted(p.count, "source") else store.source(start.source)?.name ?: tr("Sources"), focus = tools[5]) { tool = 5; choosePlace(screen, p, store, nav) } },
                        Act(if (where.any) Icons.bookmark else Icons.plus, if (where.any) tr("In Library") else tr("My list"), where.any) { nav.saveTo = store.prefs.keptAs(start, d, store.source(start.source)) },
                        // Its place held while it is looked for: the others don't move when it is found.
                        if (error == null && watched && start.source != DIRECT && start.source != LIVE && (seeking || trailer != null)) Act(Icons.film, tr("Trailer"), ready = trailer != null) { trailer?.invoke() } else null,
                        if (keeps && (d == null || film || d.episodes.isNotEmpty())) Act(if (got) Icons.check else Icons.download, if (got) tr("Downloaded") else tr("Download"), got || kept?.first == Saved2.Running, d != null, Modifier.downloadRing(kept?.first, kept?.second ?: 0f, 2.dp), tools[2]) { askKeep() } else null,
                        share.takeIf { !wide },
                        if (together) Act(Icons.people, tr("Watch party"), store.party.active) { nav.partyPlay = ::play; nav.party = PartyView.Room } else null,
                        owned?.let { (s, at) -> Act(Icons.library, tr("On {1}", s.name), hue = Hue.violet) { nav.push(Screen.DetailsOf(at)) } },
                        if (error == null && d != null && watched && (film || d.episodes.isNotEmpty())) Act(Icons.check, seenWord, seenAll, hue = Hue.green) { askSeen() } else null,
                        // What For you is told of it; pressed again, taken back.
                        if (tasted) Act(Icons.heart, tr("I like it"), store.saidOf(start) == true, hue = Hue.pink) { store.likeIt(start) } else null,
                        if (tasted) (seenAll || store.watchedMarks.has(start)).let { seen -> Act(Icons.close, if (seen) tr("Didn't like it") else tr("Not interested"), store.saidOf(start) == false, hue = Hue.slate) { store.dislikeIt(start, seen) } } else null,
                        share.takeIf { wide },
                        if (start.type == NovelParts.KIND) Act(Icons.translate, tr("Glossary"), hue = Hue.amber) { nav.glossaryOf = start } else null,
                        if (befriended) Act(Icons.chat, tr("Send to a friend"), hue = Hue.pink) { sendToFriend(store, nav, t.copy(url = start.url, source = start.source)) } else null,
                        if (!live && start.source != DIRECT && !start.ownBook) Act(Icons.search, tr("Search every source"), hue = Hue.blue) { nav.searchEverywhere(store, t.name) } else null,
                        if (moves && (error == null || blocked != null || wantsSite(error!!))) Act(Icons.elsewhere, tr("Move to another source"), hue = Hue.violet) { nav.moveFor = MoveView(store, start, screen) } else null,
                        // Hidden from the calendar there: shown again from here.
                        if (store.offCalendar(start)) Act(Icons.calendar, tr("Show in the calendar"), hue = Hue.green) { store.setOffCalendar(start, false) } else null,
                        page?.let { web -> Act(Icons.globe, tr("Open the site"), hue = Hue.teal) { nav.openSite(store, scope, start, web) { attempt++ } } },
                    )
                    // Wide, that line goes under Play where it doesn't fit beside it (Tamil): Down from Play goes to it first.
                    var under by remember { mutableStateOf(false) }; var onPlay by remember { mutableStateOf(false) }; val density = androidx.compose.ui.platform.LocalDensity.current
                    FlowRow((if (wide) { if (under && onPlay) Modifier else past } else Modifier.fillMaxWidth()).padding(top = 20.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        if (error != null && start.ownBook) OwnBookKeys(first) { attempt++ }
                        else if (error != null) { if (blocked != null) Button(tr("Secure DNS"), null, Look.Primary) { nav.openSetting(Part.Network) } else SiteButton(error, start.source, start) { attempt++ }; 
                            // Its source gone or silent: what was read or watched isn't lost, and goes on elsewhere.
                            val onward = moves && blocked == null && !wantsSite(error)
                            if (onward) Button(tr("Move to another source"), Icons.elsewhere, Look.Primary, Modifier.focusRequester(first)) { nav.moveFor = MoveView(store, start, screen) }
                            Button(tr("Try again"), null, if (onward || blocked != null || wantsSite(error)) Look.Plain else Look.Primary, if (onward) Modifier else Modifier.focusRequester(first)) { attempt++ }; CheckButton(error, source = start.source) { attempt++ } }
                        else {
                            val playable = d != null && (d.movieData != null || d.episodes.isNotEmpty())
                            Button(
                                if (reading) { if (d != null && !playable) tr("Nothing to read yet") else progress?.let { p -> (if (p.positionMs > 0 && !p.caughtUp) tr("Continue") else tr("Read")) + (p.episode?.let { "  ·  $it" } ?: "") } ?: tr("Read") }
                                else if (d != null && !playable) tr("Nothing to play yet") else progress?.let { p -> (if (p.positionMs > 0 && !p.caughtUp) tr("Resume") else tr("Play")) + (place(p.season, p.number)?.let { "  $it" } ?: "") } ?: (if (filmSeen) tr("Play again") else if (showDone) tr("Watch again") else tr("Play")),
                                if (reading) Icons.book else Icons.play, Look.Primary, (if (wide) Modifier.onFocusChanged { onPlay = it.hasFocus } else if (toScreens && playable) Modifier.weight(1f) else Modifier.fillMaxWidth()).then(progress?.takeIf { !reading && !it.caughtUp && it.positionMs > 0 && it.durationMs > 0 }?.let { Modifier.playedPart(it.positionMs.toFloat() / it.durationMs) } ?: Modifier).focusRequester(first), playable,
                                onLong = if (reading) null else ({ if (playable) play(choose = true) }),
                            ) { play() }
                            // On a TV or computer instead, this phone its remote.
                            if (toScreens && playable) Box(Modifier.pressable(24.dp) { play(there = true) }.semantics { contentDescription = tr("Play on a TV or computer") }.size(48.dp).background(Ink.raised, RoundedCornerShape(24.dp)), Alignment.Center) { Icon(Icons.tv, 21.dp, if (store.remote.on != null) Ink.pandan else Ink.ivory) }
                        }
                        if (wide) {
                            WideActs(t.name, nav, acts, tools[4], { tool = 4 }, Modifier.onPlaced { under = it.positionInParent().y > with(density) { 30.dp.toPx() } })
                            // A remote reaches the trailer's language, Fullscreen and sound here, not at the top: last, so nothing moves as they come.
                            if (store.platform.isTv) HeroKeys(hero, nav, inRow = true) { first.take() }
                        }
                    }
                    if (!wide) ActRow(t.name, nav, past.padding(top = 12.dp), acts)
                    PlaceLine(screen, nav, Modifier.padding(top = 14.dp).widthIn(max = 620.dp))
                    MovedBand(start, nav, Modifier.padding(top = 14.dp).widthIn(max = 620.dp))
                    SavedPlaces(where, nav, Modifier.padding(top = 14.dp).widthIn(max = 620.dp), d)
                    // Watched along with friends: where each of them is, and the next one together.
                    AlongBand(nav, t, Modifier.padding(top = 16.dp).widthIn(max = 620.dp))
                    // Where it stands on the trackers, changed there from here; what they count as done is marked here too.
                    TrackedBand(nav, start, d, where, Modifier.padding(top = 12.dp).widthIn(max = 620.dp))
                    if (error != null) Said(blocked?.let(::blockedSaid) ?: error!!, false, Modifier.padding(top = 14.dp).widthIn(max = 620.dp))
                    if (error != null && moves) Txt(listOfNotNull(remember(start.key, progress) { store.placeIn(start) }?.takeUnless { start.isFilm }?.let { youAt(it, reading) }, tr("Nothing of it is lost")).joinToString("  ·  "), type.body, Modifier.padding(top = 10.dp).widthIn(max = 620.dp), 3)
                    if (d == null && error == null) BookComing(start)
                    if (d == null && error == null) Column(Modifier.padding(top = 22.dp).widthIn(max = 620.dp), Arrangement.spacedBy(10.dp)) {
                        for (part in listOf(1f, .94f, .6f)) Bone(Modifier.fillMaxWidth(part).height(13.dp))
                    }
                    d?.plot?.let { var all by remember { mutableStateOf(false) }; Copyable { Txt(remember(it) { story(it) }, type.body.copy(color = Ink.ivory.copy(alpha = .8f)), Modifier.padding(top = 18.dp).widthIn(max = 620.dp).then(if (store.platform.isTv) Modifier else Modifier.tappedOver { all = !all }), if (all) 60 else if (wide) 5 else 4) } }
                    // Its kinds: a quiet line on a phone, as pills where there is room.
                    if (!wide && !d?.tags.isNullOrEmpty()) Txt(saidAll(d.tags.take(6)).joinToString("  ·  "), type.small, Modifier.padding(top = 8.dp), maxLines = 2)
                    else if (!d?.tags.isNullOrEmpty()) FlowRow(Modifier.padding(top = 14.dp).widthIn(max = 620.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                        for (g in saidAll(d.tags.take(6))) Box(Modifier.background(Ink.ivory.copy(alpha = .08f), RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 5.dp)) { Txt(g, type.small.copy(color = Ink.ivory.copy(alpha = .85f), fontWeight = FontWeight.SemiBold)) }
                    }
                }
            }
            if (wide) WideHero(hero) { poster -> Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 48.dp, bottom = 30.dp), Arrangement.spacedBy(40.dp), Alignment.Top) {
                head(Modifier.weight(1f)); SidePoster(t, sidePoster(named, art.wide, art.settled), poster)
            } } else BoxWithConstraints {
                // Its picture from edge to edge, gone by where the words are; its trailer in it where one plays.
                val w = maxWidth; val h = if (art.tall) minOf(w * 1.05f, 440.dp) else w * .72f + barHeight()
                PhoneHero(t.copy(url = start.url), d, w, h, art, edge, nav)
                Column(Modifier.padding(start = edge, end = edge, top = h - 64.dp, bottom = 20.dp)) { head(Modifier.fillMaxWidth()) }
            }
        }
        if (bookmarked.isNotEmpty()) item(key = "bookmarks") { BookmarksRow(bookmarked, nav, edge) }
        if (d == null && error == null) item(key = "bones") {
            Column(Modifier.padding(horizontal = edge), Arrangement.spacedBy(10.dp)) {
                repeat(3) { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { repeat(if (wide) 3 else 1) { Bone(Modifier.weight(1f).height(58.dp), 14.dp) } } }
            }
        }
        if (!d?.cast.isNullOrEmpty()) item(key = "cast") {
            // Names alone (Cinemeta's) get their faces from TMDB as they come.
            val cast by produceState(d.cast, d) { value = store.castOf(t, d) }
            CastRow(cast, t, edge, store.explore.castOpens(t, d.ids, nav))
        }
        if (seasonRow && !dubPill) item(key = "groups") {
            val pictures = seasonArt != null && store.prefs.posters.seasons
            // Seasons with posters: as those, or in words (Discord, genome).
            if (seasonArt != null) SeasonHead(pictures, edge, wide) { on -> store.setPrefs { it.copy(posters = it.posters.copy(seasons = on)) } }
            // Many seasons: at the one being watched.
            Margins(edge, edge) { val drag = rememberLazyListState(if (groups.size > 6) groups.keys.indexOf(group).coerceAtLeast(0) else 0); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).padding(bottom = 16.dp).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(groups.keys.toList()) { i, g ->
                    val score = if (reading) null else store.averageScore(start, groups[g]!!)?.let { shownScore(it) to scoreInk(it) }
                    if (pictures) SeasonPoster(start, seasonArt!![i], groupName(g), score, g == group, if (wide) 132.dp else 112.dp) { screen.group = g; screen.page = 0 }
                    else Chip(groupName(g), g == group, tail = score) { screen.group = g; screen.page = 0 }
                }
            } }
        }
        if (hasTools) item(key = "tools", contentType = 4) {
            fun order(on: Boolean) { val m = store.mediaOf(start); store.setPrefs { it.copy(orders = it.orders.copy(newestFirst = if (on) it.orders.newestFirst + m else it.orders.newestFirst - m)) }; screen.page = 0 }
            val layoutKey = @Composable {
                if (!reading && !novel) NamedBelow(tr("Episode layout")) { Box(Modifier.focusRequester(tools[3]).pressable(23.dp) {
                    tool = 3
                    nav.sheet = Sheet(tr("Episode layout"), tr("Automatic is a list, or numbers where episodes have no pictures"), EpisodeLayout.entries.map { x -> x.label to { store.setPrefs { it.copy(posters = it.posters.copy(episodes = x)) }; screen.page = -1 } },
                        layout.ordinal, leads = { i -> EpisodeLayout.entries.getOrNull(i)?.let { SheetLead("", icon = it.icon) } })
                }.size(46.dp).background(Ink.raised, RoundedCornerShape(23.dp)).semantics { contentDescription = tr("Episode layout") }, Alignment.Center) { Icon(if (cards) Icons.along else if (dense) Icons.grid else Icons.lines, 20.dp) } }
            }
            val narrow = @Composable {
                if (!seasonRow && groups.size > 6 && group != null) Drop(groupName(group), Modifier.focusRequester(tools[0])) {
                    tool = 0; val all = groups.keys.toList()
                    // Each season's average score at its end, in its colour.
                    val averages = all.map { g -> if (reading || g == ALL_CHAPTERS) null else store.averageScore(start, groups[g]!!) }
                    nav.sheet = Sheet(if (ALL_CHAPTERS in groups) tr("Scanlation group") else tr("Season"), null, all.map { g -> (if (g == ALL_CHAPTERS) groupName(g) else groupName(g) + "   ·   " + counted(groups[g]!!.size, if (reading) "chapter" else "episode")) to { screen.group = g; screen.page = 0 } }, all.indexOf(group),
                        aside = { i -> averages[i]?.let(::shownScore) }, asideHue = { i -> averages[i]?.let(::scoreInk) })
                }
                if (pages.size > 1 && found == null) Drop(rangeLabel(pages[page], page * pages[0].size), Modifier.focusRequester(tools[1])) {
                    tool = 1
                    nav.sheet = Sheet(tr("Episodes"), null, pages.mapIndexed { i, p -> rangeLabel(p, i * pages[0].size) + (if (p.any { it.data == progress?.data }) "   ·   " + tr("You are here") else "") to { screen.page = i } }, page)
                }
                if (scored) Chip(tr("Season map"), mapOpen, icon = Icons.grid) { mapOpen = !mapOpen }
                // Many of them: searched by number or name as it is typed; a number, entered, goes straight to it.
                if (episodes.size > 12) {
                    val asked = screen.find
                    Field(asked, if (reading) tr("Search chapters") else tr("Search episodes"), Modifier.width(220.dp), ImeAction.Go, icon = Icons.search, onClear = { asked.clearText() }) {
                        val n = asked.text.toString().trim().toIntOrNull() ?: return@Field
                        val e = episodes.firstOrNull { it.number == n } ?: episodes.getOrNull(n - 1)?.takeIf { it.number == null }
                        if (e == null) { store.notice = if (reading) tr("There is no chapter {1} here", n) else tr("There is no episode {1} here", n); return@Field }
                        asked.clearText()
                        val p = pages.indexOfFirst { e in it }; val at = pages[p].indexOf(e) / columns
                        screen.page = p; screen.opened = e.data; lit = e.data
                        scope.launch { withFrameNanos { }; toLine(at, -120); tile.take() }
                    }
                }
            }
            // A phone's: the count, and its order and layout as round buttons; what narrows a long one on a line beneath.
            if (!wide) Column(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 14.dp), Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Txt(if (reading) tr("{1} chapters", episodes.size) else tr("{1} episodes", episodes.size), type.row, Modifier.weight(1f))
                    val said = if (newest) tr("Newest first") else tr("Oldest first")
                    Box(Modifier.pressable(23.dp) { order(!newest); store.notice = if (newest) tr("Oldest first") else tr("Newest first") }.size(46.dp).background(Ink.raised, RoundedCornerShape(23.dp)).semantics { contentDescription = said }, Alignment.Center) { Icon(if (newest) Icons.newest else Icons.oldest, 20.dp) }
                    layoutKey()
                }
                if (dubPill) groups.keys.toList().let { all -> SlidingChoice(all.map { said(it.second.orEmpty()) }, all.indexOf(group).coerceAtLeast(0), Modifier.fillMaxWidth(), 44.dp, fill = true) { screen.group = all[it]; screen.page = 0 } }
                if (scored || episodes.size > 12 || pages.size > 1 || !seasonRow && groups.size > 6) FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { narrow() }
            }
            else FlowRow(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 14.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Txt(if (reading) tr("{1} chapters", episodes.size) else tr("{1} episodes", episodes.size), type.row, Modifier.padding(end = 6.dp))
                OrderSwitch(newest, ::order)
                layoutKey()
                narrow()
            }
        }
        if (mapOpen && scored) item(key = "season map") {
            SeasonMap(start, mapped, here, { marks[it.id] == 1f }, Modifier.padding(start = edge - 4.dp, end = edge, bottom = 18.dp)) { e -> episodeSheet(e) }
        }
        // What is still to come of the season shown: after its last, or before it with the newest first.
        val toCome = if (found != null || reading) emptyList() else store.toCome(start, episodes, group?.first)
        val comes: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = { if (toCome.isNotEmpty()) item(key = "to come") { StillToCome(start, toCome, if (dense) null else stand, edge, if (cards) 1 else columns, !dense) { nav.push(Screen.Calendar(null, it)) } } }
        if (newest && page == 0) comes()
        if (episodes.isNotEmpty()) items(lines.size, key = { lines[it][0].data }, contentType = { if (cards) 8 else if (dense) 6 else 5 }) { n ->
            val line = lines[n]
            val keepOne = { e: Episode -> val k = store.downloads.of(start, e.data); if (k == null) keep(t.copy(url = start.url), listOf(e), false, d?.background ?: t.poster) else downloadSheet(store, nav, k) }
            if (cards) { EpisodeCards(start, line, looks, stand, progress?.data, screen.opened, lit, tile, marks, edge, if (store.platform.isTv) null else keepOne, { episodeSheet(it) }) { press(it) }; return@items }
            // Side by side, each as tall as the tallest (what each is about runs to its own length).
            Row(Modifier.padding(horizontal = edge, vertical = 5.dp).then(if (columns > 1 && !dense) Modifier.height(IntrinsicSize.Max) else Modifier), Arrangement.spacedBy(10.dp)) {
                for (e in line) EpisodeTile(start, e, dense, if (pictured) looks?.of(e) ?: EpisodeLook(null, null, null) else null, stand, if (store.platform.isTv || start.ownBook) null else ({ keepOne(e) }), progress?.data == e.data, Modifier.weight(1f).then(if (screen.opened == e.data) Modifier.focusRequester(tile) else Modifier).found(lit == e.data), marks[e.id] ?: 0f, {
                    episodeSheet(e)
                }) { press(e) }
                repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (!newest && page == pages.lastIndex) comes()
        if (found != null && found.isEmpty()) item(key = "none found") { Txt(tr("Nothing found"), type.small, Modifier.padding(horizontal = edge, vertical = 10.dp)) }
        if (found == null && page < pages.lastIndex) item(key = "next range", contentType = 7) {
            val next = pages[page + 1]
            Row(Modifier.padding(horizontal = edge, vertical = 10.dp)) { Drop(tr("Continue to {1}", rangeLabel(next, (page + 1) * pages[0].size)), Modifier) {
                screen.page = page + 1
                screen.opened = next[0].data
                scope.launch { withFrameNanos { }; toLine(0); tile.take() }
            } }
        }
        if (series.second.isNotEmpty()) item(key = "series") {
            Spacer(Modifier.height(26.dp))
            SeriesRow(series, edge, nav)
        }
        if (!d?.related.isNullOrEmpty()) item(key = "related") {
            Spacer(Modifier.height(26.dp))
            TitleRow(tr("More like this"), d.related, cardWidth(), edge, {}) { nav.push(Screen.DetailsOf(it)) }
        }
    } }
    BackBar(nav, list, bar, start = first) { m -> Row(m, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (wide && list.firstVisibleItemIndex == 0) HeroKeys(hero, nav)
        BarKeep(bar, start) { nav.saveTo = store.prefs.keptAs(start, d, store.source(start.source)) }
    } } }
}

/** The choice of all a manga's chapters, where they are from more than one group. */
private val ALL_CHAPTERS = Pair<Int?, String?>(null, "\u0000all")

/** Over a show's seasons: how they are shown, as posters or in words. On a wide screen the switch is by the heading, over the first seasons, where a remote's Up comes to it. */
@Composable
private fun SeasonHead(pictures: Boolean, edge: Dp, wide: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Txt(tr("Season"), LocalType.current.row, if (wide) Modifier else Modifier.weight(1f))
        SlidingChoice(listOf(tr("Posters"), tr("Text")), if (pictures) 0 else 1, Modifier.focusGroup(), 36.dp) { set(it == 0) }
    }
}

/**
 * A season as its poster: the chosen one ringed in the accent, its average score at the picture's corner as on any poster,
 * its name in the middle under it, bright where chosen. With Scores on posters off, the score is beside the name.
 */
@Composable
private fun SeasonPoster(t: Title, poster: String, name: String, score: Pair<String, Color>?, chosen: Boolean, w: Dp, open: () -> Unit) {
    val type = LocalType.current
    val lift = rememberCardLift()
    val onPicture = LocalStore.current.prefs.posters.scores
    // The ring's room is taken from the picture, all round: chosen or not a poster is as tall, and the names are on one line.
    val inset = if (chosen) 4.dp else 0.dp
    Column(Modifier.width(w).pressable(14.dp, grows = true, shade = false, picture = lift, onClick = open), Arrangement.spacedBy(8.dp)) {
        Box(Modifier.lifted(lift, 14.dp).then(if (chosen) Modifier.border(2.5.dp, Ink.pandan, RoundedCornerShape(14.dp)) else Modifier).padding(inset)) {
            Poster(t, w - inset * 2, w * 1.5f - inset * 2, url = poster, radius = if (chosen) 10.dp else 14.dp)
            if (score != null && onPicture) ScoreTag(score.first, Modifier.align(Alignment.TopEnd))
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            Txt(name, type.small.copy(color = if (chosen) Ink.ivory else Ink.ivory.copy(alpha = .55f), fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.weight(1f, fill = false))
            if (score != null && !onPicture) Txt(score.first, type.small.copy(color = score.second, fontWeight = FontWeight.Bold))
        }
    }
}

/** A group of episodes as its chip says it: its season, its dub or a chapter's group, or all of a manga's chapters. */
private fun groupName(g: Pair<Int?, String?>) = if (g == ALL_CHAPTERS) tr("All chapters") else listOfNotNull(g.first?.let { tr("Season {1}", it) }, g.second).joinToString(" · ").ifEmpty { tr("Episodes") }

/** "1-100" by the episodes' own numbers, where they have them. */
fun rangeLabel(page: List<Episode>, start: Int): String {
    val a = page.first().number ?: (start + 1); val b = page.last().number ?: (start + page.size)
    return if (a == b) "$a" else "$a–$b"
}

/** Lit with the colour, fading in and out: the episode just gone to. */
@Composable
private fun Modifier.found(on: Boolean): Modifier {
    val a by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, androidx.compose.animation.core.tween(if (on) 200 else 600))
    return if (a == 0f) this else drawWithContent {
        drawContent()
        val w = 2.5.dp.toPx()
        drawRoundRect(Ink.pandan.copy(alpha = a), androidx.compose.ui.geometry.Offset(-w, -w), androidx.compose.ui.geometry.Size(size.width + 2 * w, size.height + 2 * w), androidx.compose.ui.geometry.CornerRadius(14.dp.toPx() + w), androidx.compose.ui.graphics.drawscope.Stroke(w))
    }
}

@Composable
private fun EpisodeTile(of: Title, e: Episode, dense: Boolean, /** Its picture and name from TMDB, where the list has pictures. */ look: EpisodeLook?, stand: String?, onKeep: (() -> Unit)?, current: Boolean, modifier: Modifier, mark: Float, onLong: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
    val seen = mark >= 1f
    // Spoilers hidden (Settings → Appearance → Home): one not watched yet has its picture blurred and only its number for a name.
    val hidden = LocalStore.current.prefs.spoilers && !seen && !current
    // A thin line for how far; watched ones step back and carry a tick.
    val far = if (mark > 0f && !seen) Modifier.drawBehind { drawRoundRect(Ink.pandan, androidx.compose.ui.geometry.Offset(14.dp.toPx(), size.height - 7.dp.toPx()), androidx.compose.ui.geometry.Size((size.width - 28.dp.toPx()) * mark, 3.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())) } else Modifier
    if (dense) Box(modifier.pressable(14.dp, onLong = onLong, onClick = onClick).background(if (current) Ink.pandan else Ink.raised, shape).then(far).height(50.dp), Alignment.Center) {
        Txt(shownNumber(e).orEmpty(), type.row.copy(color = if (current) Ink.on else if (seen || LocalStore.current.ahead(of, e, look)) Ink.mute else Ink.ivory))
        if (seen && !current) Icon(Icons.check, 12.dp, Ink.pandan, Modifier.align(Alignment.TopEnd).padding(5.dp))
        if (!current) Box(Modifier.align(Alignment.BottomEnd).padding(5.dp)) { KeptMark(of, e) }
    } else {
    val store = LocalStore.current
    // Its score beside its number, and what it is about under its name (blurred where spoilers are hidden).
    val score = store.episodeScore(of, e)
    val kind = episodeKind(of, e)
    val plot = store.episodePlot(of, e)
    // When its source put it up, where it says (Discord, Lims: "Yesterday", or its date).
    val put = store.outLine(of, e, look); val ahead = mark == 0f && store.ahead(of, e, look)
    val plotLines = if (store.platform.isTv || LocalWide.current) 3 else 2
    Row(modifier.fillMaxHeight().pressable(14.dp, onLong = onLong, onClick = onClick).background(Ink.raised, shape).then(far).heightIn(min = if (look != null) 84.dp else 58.dp).padding(start = if (look != null) 6.dp else 16.dp, end = 16.dp, top = if (plot != null || put != null) 6.dp else 0.dp, bottom = if (plot != null || put != null) 8.dp else 0.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (look != null) {
            // Lighter graphics: a plain cover in place of the blur, which a TV's processor paid for on every press.
            // The one to play next carries a play button on its picture; one seen, a tick in its corner.
            Box {
                if (hidden && LocalStore.current.light) Box(Modifier.size(128.dp, 72.dp).background(Ink.base, androidx.compose.foundation.shape.RoundedCornerShape(10.dp)), Alignment.Center) { if (!current && !ahead) Icon(Icons.play, 18.dp, Ink.mute) }
                else Box(if (hidden) Modifier.blur(16.dp).alpha(.7f) else Modifier) { EpisodePicture(of, look, 128.dp, stand, out = !ahead) }
                if (current && !ahead) Box(Modifier.align(Alignment.Center).size(34.dp).background(Ink.pandan, androidx.compose.foundation.shape.CircleShape), Alignment.Center) { Icon(Icons.play, 16.dp, Ink.on, Modifier.offset(x = 1.dp)) }
                else if (seen) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).background(Ink.base.copy(alpha = .8f), androidx.compose.foundation.shape.CircleShape), Alignment.Center) { Icon(Icons.check, 12.dp, Ink.pandan) }
            }
            // The number above its name; alone where it has none.
            val named = lookTitle(of, e, look)?.takeIf { !hidden }
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                if (named != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Its score has its room first; the number gives way.
                    shownNumber(e)?.let { Txt(tr("Episode {1}", it), type.small.copy(color = if (current) Ink.pandan else Ink.mute), Modifier.weight(1f, fill = false)) }
                    score?.let { EpisodeScoreTag(it) }
                    kind?.let { EpisodeKindPill(it) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(if (hidden) shownNumber(e)?.let { tr("Episode {1}", it) } ?: e.label else lookName(of, e, look), if (seen) type.label.copy(color = Ink.mute) else type.label, Modifier.weight(1f, fill = false), maxLines = 2)
                    if (named == null) { score?.let { EpisodeScoreTag(it) }; kind?.let { EpisodeKindPill(it) } }
                }
                EpisodeLines(put, plot, hidden, plotLines, Modifier.padding(top = 2.dp))
            }
        } else {
            // The number once: beside a title, or within "Episode 5" when there is none.
            val title = ownTitle(e.name, e.number)?.takeIf { !hidden }
            if (title != null) Txt(e.number?.toString() ?: "•", type.row.copy(color = if (current) Ink.pandan else Ink.mute))
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(title ?: e.number?.let { tr("Episode {1}", it) } ?: e.label, if (seen) type.label.copy(color = Ink.mute) else type.label, Modifier.weight(1f, fill = false))
                    score?.let { EpisodeScoreTag(it) }
                    kind?.let { EpisodeKindPill(it) }
                }
                EpisodeLines(put, plot, hidden, plotLines)
            }
        }
        if (look == null) { if (current && !ahead) Icon(Icons.play, 16.dp, Ink.pandan) else if (seen) Icon(Icons.check, 16.dp, Ink.pandan) }
        if (onKeep == null || ahead) KeptMark(of, e) else Box(Modifier.offset(x = 10.dp).pressable(20.dp, onClick = onKeep).size(40.dp), Alignment.Center) {
            val store = LocalStore.current
            val there by remember(of.key, e.data) { derivedStateOf { store.downloads.of(of, e.data) != null } }
            if (there) KeptMark(of, e) else Icon(Icons.download, 17.dp, Ink.mute)
        }
    }
    }
}

/**
 * Seasons' posters, for [seasons] in turn: each its own of [found] (by season), one without the show's own ([show]). Null where
 * fewer than half have theirs: a row of one picture over and over says less than their names.
 */
internal fun seasonPosters(seasons: List<Int>, found: Map<Int, String>, show: String?): List<String>? {
    val own = seasons.map(found::get)
    if (own.count { it != null } * 2 < own.size.coerceAtLeast(1)) return null
    return own.map { it ?: show ?: return null }
}

/** [EpisodeLayout.Cards]: a page of episodes in a row along, come in at the one gone to ([opened]) or the one to play next. */
@Composable
private fun EpisodeCards(of: Title, line: List<Episode>, looks: Store.Looks?, stand: String?, current: String?, opened: String?, lit: String?, tile: FocusRequester, marks: Map<String, Float>, edge: Dp,
    onKeep: ((Episode) -> Unit)?, onLong: (Episode) -> Unit, open: (Episode) -> Unit) = key(line[0].data, line.size) {
    fun at(data: String?) = line.indexOfFirst { it.data == data }
    val row = rememberLazyListState(at(opened).takeIf { it >= 0 } ?: at(current).coerceAtLeast(0))
    // One gone to by its number, while the row is there.
    LaunchedEffect(lit) { val i = at(lit); if (i >= 0) row.scrollToItem(i) }
    BoxWithConstraints {
        val w = if (LocalWide.current) 330.dp else minOf(maxWidth * .8f, 330.dp)
        Margins(edge, edge) { LazyRow(Modifier.mouseDrags(row).focusGroup(), row, PaddingValues(horizontal = edge, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(line, key = { it.data }) { e ->
                EpisodeCard(of, e, looks?.of(e), stand, w, e.data == current, marks[e.id] ?: 0f, Modifier.then(if (opened == e.data) Modifier.focusRequester(tile) else Modifier).found(lit == e.data), onKeep?.let { k -> { k(e) } }, { onLong(e) }) { open(e) }
            }
        } }
    }
}

/** An episode as a card: its picture (the show's own, dimmed, where it has none), its number, score, name and what it is about over its foot. */
@Composable
private fun EpisodeCard(of: Title, e: Episode, look: EpisodeLook?, stand: String?, w: Dp, current: Boolean, mark: Float, modifier: Modifier, onKeep: (() -> Unit)?, onLong: () -> Unit, open: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val shape = RoundedCornerShape(14.dp)
    val seen = mark >= 1f; val hidden = store.prefs.spoilers && !seen && !current
    val h = w * .62f; val accent = Ink.pandan
    // Over a picture, whatever the theme.
    val white = Color(0xFFF5F1E8); val dark = Color(0xFF0B0C0F)
    val score = store.episodeScore(of, e); val kind = episodeKind(of, e); val plot = store.episodePlot(of, e)
    val put = store.outLine(of, e, look); val ahead = mark == 0f && store.ahead(of, e, look)
    Box(modifier.size(w, h).pressable(14.dp, onLong = onLong, onClick = open).clip(shape).background(Color(0xFF1E2027))) {
        val pic = look?.picture
        if (pic != null && !(hidden && store.light)) Box((if (hidden) Modifier.blur(16.dp) else Modifier).then(if (ahead) Modifier.alpha(.4f) else Modifier)) { Poster(of.copy(posterHeaders = null, name = ""), w, h, url = pic, radius = 0.dp) }
        else if (pic == null && stand != null) Box(Modifier.alpha(.4f)) { Poster(of.copy(posterHeaders = if (stand == of.poster) of.posterHeaders else null, name = ""), w, h, url = stand, radius = 0.dp) }
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(0f to dark.copy(alpha = 0f), .3f to dark.copy(alpha = .12f), 1f to dark.copy(alpha = .94f)))
            if (mark > 0f && !seen) drawRoundRect(accent, androidx.compose.ui.geometry.Offset(14.dp.toPx(), size.height - 7.dp.toPx()), androidx.compose.ui.geometry.Size((size.width - 28.dp.toPx()) * mark, 3.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
        })
        if (current && !ahead) Box(Modifier.align(Alignment.TopStart).padding(10.dp).size(34.dp).background(accent, androidx.compose.foundation.shape.CircleShape), Alignment.Center) { Icon(Icons.play, 16.dp, Ink.on, Modifier.offset(x = 1.dp)) }
        else if (seen) Box(Modifier.align(Alignment.TopStart).padding(10.dp).size(26.dp).background(dark.copy(alpha = .7f), androidx.compose.foundation.shape.CircleShape), Alignment.Center) { Icon(Icons.check, 14.dp, white) }
        if (pic == null && stand == null && !current && !ahead) Icon(Icons.play, 26.dp, white.copy(alpha = .4f), Modifier.align(Alignment.Center).offset(y = (-24).dp))
        val named = lookTitle(of, e, look)?.takeIf { !hidden }
        val number = shownNumber(e)?.let { tr("Episode {1}", it) }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 14.dp, bottom = 13.dp), Arrangement.spacedBy(3.dp)) {
            if (named != null && number != null || score != null || kind != null || put != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                listOfNotNull(number.takeIf { named != null }, put).joinToString(" · ").takeIf { it.isNotEmpty() }?.let { Txt(it, type.small.copy(color = white.copy(alpha = .82f)), Modifier.weight(1f, fill = false)) }
                score?.let { EpisodeScoreTag(it, dark = true) }
                kind?.let { EpisodeKindPill(it, dark = true) }
            }
            Txt(named ?: number ?: e.label, type.label.copy(color = white), maxLines = if (plot == null) 2 else 1)
            if (plot != null && !(hidden && store.light)) Txt(plot, type.small.copy(color = white.copy(alpha = .75f), fontSize = 11.5.sp, lineHeight = 15.5.sp), if (hidden) Modifier.blur(5.dp) else Modifier, 2)
        }
        if (current) Box(Modifier.fillMaxSize().border(2.5.dp, accent, shape))
        if (onKeep == null || ahead) Box(Modifier.align(Alignment.TopEnd).padding(10.dp)) { KeptMark(of, e) }
        else Box(Modifier.align(Alignment.TopEnd).padding(6.dp).pressable(20.dp, onClick = onKeep).size(40.dp).padding(4.dp).background(dark.copy(alpha = .62f), androidx.compose.foundation.shape.CircleShape), Alignment.Center) {
            val there by remember(of.key, e.data) { derivedStateOf { store.downloads.of(of, e.data) != null } }
            if (there) KeptMark(of, e) else Icon(Icons.download, 17.dp, white)
        }
    }
}

/** An episode's picture from TMDB, 16:9 and [w] wide; a plain tile where it has none. Its source's headers aren't sent there. */
@Composable
fun EpisodePicture(of: Title, look: EpisodeLook?, w: Dp, /** The show's own picture, for an episode with none of its own yet. */ stand: String? = null, /** Out, to play: without its sign where it is still to come. */ out: Boolean = true) {
    val h = w * 9 / 16
    val pic = look?.picture
    // No picture of its own (none uploaded yet): the show's, dimmed, so it isn't taken for the episode's.
    if (pic == null && stand != null) Box(Modifier.size(w, h), Alignment.Center) {
        Box(Modifier.alpha(.4f)) { Poster(of.copy(posterHeaders = null, name = ""), w, h, url = stand, radius = 10.dp) }
        if (out) Icon(Icons.play, 18.dp, Ink.ivory)
    }
    else if (pic == null) Box(Modifier.size(w, h).background(Ink.ivory.copy(alpha = .07f), androidx.compose.foundation.shape.RoundedCornerShape(10.dp)), Alignment.Center) { if (out) Icon(Icons.play, 18.dp, Ink.mute) }
    // Still to come, though TMDB has its picture already: dimmed as the others to come are, so it doesn't look ready to watch.
    else Box(if (out) Modifier else Modifier.alpha(.4f)) { Poster(of.copy(posterHeaders = null, name = ""), w, h, url = pic, radius = 10.dp) }
}

/** An episode's own name beside its picture: its source's, else TMDB's (a pack's file names give way to TMDB's); null where it has only a number. */
fun lookTitle(of: Title, e: Episode, look: EpisodeLook?): String? {
    val own = if (numberInName(e.name) != null) null else ownTitle(e.name, e.number)
    return if (of.source == DIRECT) look?.name ?: own else own ?: look?.name
}
/** Its number as its name has it ("29.1"), else as the source counts it. */
fun shownNumber(e: Episode): String? = numberInName(e.name) ?: e.number?.toString()
/** What an episode is called beside its picture: its own name, else "Episode 29.1" by the number it is shown with. */
fun lookName(of: Title, e: Episode, look: EpisodeLook?): String = lookTitle(of, e, look) ?: shownNumber(e)?.let { tr("Episode {1}", it) } ?: e.label

/** A button that opens choices, and says which is set. */
@Composable
private fun Drop(text: String, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    Row(modifier.pressable(24.dp, onClick = onClick).background(Ink.raised, androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).height(46.dp).padding(start = 20.dp, end = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Txt(text, type.label); Icon(Icons.down, 16.dp, Ink.mute)
    }
}

/** A title's name as two places would both write it: no season, no year in brackets, only its letters and digits ("Marvel's WandaVision - Season 1" → "marvelswandavision"). */
/** Kept among what a source found: of the kind and year asked where it says them, and where Explore found it by name ([named], with a filter a source can't answer), or by one of its two ("Capture Her - Captain Han"). */
internal fun searchFits(t: Title, kind: String?, year: Int?, named: Set<String>?) =
    (kind == null || t.type == null || t.type != "Live" && t.isFilm == (kind == "movie")) && (year == null || t.year == null || t.year == year) && (named == null || (listOf(t.name) + t.name.split(" - ", " – ", " / ")).any { searchName(it) in named })
/** The names of what Explore found, and [more] of each (anime's other names), as [searchFits] matches them. */
internal fun searchNames(found: List<Title>, more: (Title) -> List<String>): Set<String> = found.flatMapTo(HashSet()) { t -> (listOf(t.name) + more(t)).map(::searchName) }
internal fun searchName(name: String) = name.lowercase().replace(Regex("\\s*[-–:(]?\\s*(season|series|part)\\s*\\d+.*$"), "").replace(Regex("\\(\\d{4}\\)"), "").filter { it.isLetterOrDigit() }

/** What [Nav.foundOpened] says of a title of Search's Explore. */
internal const val EXPLORED = "\u0000explore"

@Composable
fun SearchScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val finder = store.finder
    // Explore alone, or one source (chosen here, else the one in use), or many.
    val media = store.prefs.mediaNow
    // What Explore searches: the category's (TMDB's films and shows, AniList's anime…), else Explore's own choice; Music has none.
    val explorable = if (media == Media.Music) null else if (store.prefs.categories) media.exploring else store.prefs.exploringNow
    val exploreOnly = nav.searchExplore && explorable != null
    val here = if (exploreOnly || !nav.searchHere) null else nav.searchOne?.let { id -> store.sources.firstOrNull { it.id == id } } ?: store.current
    // The category's sources, unless every one is asked; Music has none of its own here.
    val all = nav.searchAll || media == Media.Music || !store.prefs.categories
    val scope = if (exploreOnly) " explore" else here?.id ?: if (all) "*" else media.name
    // Explore's titles beside the sources', or alone; none with one source, nor where TMDB has no key (unless asked for alone, to say so).
    // Its filters are on the page whatever is searched: with one source they narrow its titles (a film or a show, the year).
    val xf = explorable?.let { nav.searchFind(it) }
    // What a source doesn't say of its titles (their genre, country, language, rating…) Explore knows: with such a filter, Explore is asked
    // with one source too, and a source's titles are kept where Explore found them by name.
    val deep = xf != null && xf.seek.copy(year = null) != Seek()
    // No filters, nor genre cards, for films and shows in a private space: TMDB has next to nothing NSFW. All | Films | Shows stays.
    val filterable = xf != null && xf.what.filtered(store.adult)
    // Nothing typed: genres to begin with, and with a filter chosen all that Explore has for it (FindByFilters.kt).
    val bare by remember { derivedStateOf { nav.query.text.isBlank() } }
    val browses = bare && filterable
    val browsing = browses && xf?.seek?.any == true
    val asksExplore = explorable != null && (here == null || deep || browsing) && (exploreOnly || !explorable.tmdb || store.explore.hasKey || browsing)
    var aside by remember { mutableStateOf(false) }
    // Each title once, the best sources first (TitleSearch.kt), unless the person has Search as it was; one source, or Explore alone, is a page of its own either way.
    val once = !store.prefs.orders.rowsSearch && !exploreOnly && here == null
    val run = store.titles.run.takeIf { once }
    // Its page left (a title opened, another tab), it is asked no more; come back to, it goes on.
    DisposableEffect(once) { if (once) store.titles.go(); onDispose { if (once) store.titles.pause() } }
    val first = nav.entry
    val found = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    // Coming back, the field stays out of the way until the title has the focus again.
    var settled by remember { mutableStateOf(nav.foundOpened == null) }
    LaunchedEffect(Unit) {
        if (nav.sent) Unit // Searched for below.
        else if (nav.foundOpened != null) { if (!back.take()) found.take(); settled = true; nav.foundOpened = null }
        // Titles by filters alone, or genres to choose from: a phone's keyboard would cover them, and comes with a touch of the box.
        else if (browsing && store.platform.keys) { if (!found.take()) first.take() }
        else if (browses && store.platform.mobile && !store.platform.keys) Unit
        else if ((if (once) store.titles.run?.arrivals.isNullOrEmpty() else finder.results.isEmpty()) || nav.query.text.isBlank()) {
            // A phone's keyboard rises once the page has slid in, not with it: both at once, every frame laid out again, stuttered on an iPhone.
            if (store.platform.mobile && !store.light) delay(320)
            first.take()
        }
        else if (store.platform.keys) found.take()
    }
    // It searches once typing rests: people also put the keyboard away without pressing its search key.
    // Read outside composition: typing redraws the field and nothing else.
    val asked = remember { mutableStateOf(nav.query.text.toString() to scope) }
    fun go(other: String? = null) { val q = nav.query.text.toString(); asked.value = q to scope; aside = false; if (once) store.findTitles(q, other, all, explorable, asksExplore) else if (!exploreOnly) store.find(q, here, other, all) }
    // Explore is asked what the sources are, and again as its filters change.
    if (xf != null && asksExplore) LaunchedEffect(xf) { snapshotFlow { listOf(asked.value.first.trim(), xf.seek, xf.kind, xf.order) }.collectLatest { l -> xf.ask(store, l[0] as String) } }
    val hint = remember { FocusRequester() }
    val where = remember { FocusRequester() }
    // A sheet opened from Where or Filters gives the focus back to what opened it as it closes: left to the window, it went to the box, which opened what it suggests.
    val filtersAt = remember { FocusRequester() }
    var opener by remember { mutableStateOf<FocusRequester?>(null) }
    val ui = rememberCoroutineScope()
    LaunchedEffect(nav.closedSheet) { opener?.let { o -> opener = null
        // Filters closed on what they found, with nothing typed: a remote goes on to the first of it.
        if (o === filtersAt && browsing && store.platform.isTv && xf?.pager?.items?.isNotEmpty() == true && found.take()) return@let
        o.take() } }
    // The rows of the person's own sources that say the one filter chosen.
    val sourceRows = nav.sourceRows ?: remember { SourceRows(store) }.also { nav.sourceRows = it }
    LaunchedEffect(browsing, xf?.seek, scope, store.sources.size) { if (browsing && xf != null) sourceRows.ask(media, all || exploreOnly, here, xf.seek) }
    // What is suggested shows while typing, and until a search is made.
    var typed by remember { mutableStateOf(nav.query.text.toString()) }
    var open by remember { mutableStateOf(nav.query.text.isBlank()) }
    var known by remember { mutableStateOf<List<Hint>>(emptyList()) }
    var made by remember { mutableIntStateOf(0) }
    /** Where the profile's private space opens by its password searched for: typed, it opens it, and is neither searched nor kept. */
    suspend fun spaceOpened(q: String): Boolean {
        if (store.spaceWay != SpaceWay.Search || store.space != null || q.trim().length < SPACE_SHORTEST || !store.openSpaceBySearch(q.trim())) return false
        nav.query.clearText(); typed = ""; open = false; return true
    }
    LaunchedEffect(Unit) {
        snapshotFlow { nav.query.text.toString() }.collectLatest { q ->
            if (q == typed) return@collectLatest
            typed = q; open = q != asked.value.first || q.isBlank(); if (q.isBlank()) known = emptyList()
            delay(350); if (spaceOpened(q)) return@collectLatest; known = store.known(q)
        }
    }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keys = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    // Moved to with the arrows, the box shows what it has to suggest; put there by the app itself, it doesn't.
    var quiet by remember { mutableStateOf(true) }
    // A computer's window gives the box the focus back after a press elsewhere: there it opens what it suggests when pressed or typed in, not as it gets the focus.
    val mouse = store.platform.hasWindow && !store.platform.isTv
    var entered by remember { mutableStateOf(false) }; var inBox by remember { mutableStateOf(false) }; var inCard by remember { mutableStateOf(false) }
    var spaceTried by remember { mutableStateOf(false) }
    // Moved away from both, the card goes. A moment's wait: between two of its lines neither has the focus.
    LaunchedEffect(inBox || inCard, nav.sheet == null) {
        if (inBox || inCard || nav.sheet != null) { entered = true; return@LaunchedEffect }
        if (entered) { delay(120); open = false; entered = false }
    }
    fun make(q: String, other: String? = null) {
        if (q.isBlank()) return
        // Where the profile's private space opens by its password searched for: that opens it, and isn't searched or kept.
        if (other == null && store.spaceWay == SpaceWay.Search && store.space == null && q.length >= SPACE_SHORTEST && !spaceTried) {
            spaceTried = true
            store.scope.launch { try { if (store.openSpaceBySearch(q)) { nav.query.clearText(); typed = ""; open = false; keys?.hide() } else make(q) } finally { spaceTried = false } }
            return
        }
        quiet = true
        if (nav.query.text.toString() != q) nav.query.setTextAndPlaceCursorAtEnd(q)
        typed = q; open = false; store.searched(q); go(other); made++
        // A computer's box keeps the focus: cleared, the window gave it back, and its coming back opened the card again.
        keys?.hide(); if (store.platform.isTv) first.requestFocus() else if (!store.platform.hasWindow) focus.clearFocus()
    }
    fun close() { open = false; keys?.hide(); focus.clearFocus() }
    // Come with its words (Search every source): searched for, and a phone's keyboard stays away until the box is touched (wissem2410, Discord).
    // A remote waits in the box, with nothing suggested over the page, and goes on to the first title found.
    LaunchedEffect(nav.sent) {
        if (!nav.sent) return@LaunchedEffect
        nav.sent = false; typed = nav.query.text.toString(); open = false; store.titles.clearNow(); go()
        if (store.platform.keys) ui.launch { first.take(); open = false; made++ } else if (inBox || inCard) close()
    }
    // Asked for again by pressing the box: the text may be older than what is known.
    var pressed by remember { mutableIntStateOf(0) }
    LaunchedEffect(pressed) { if (pressed > 0 && typed.isNotBlank()) known = store.known(typed) }
    // On a remote the first title found takes the focus, once.
    if (store.platform.keys) LaunchedEffect(made) { if (made > 0) { snapshotFlow { finder.results.isNotEmpty() || once && store.titles.run?.arrivals?.any { a -> a.items.isNotEmpty() } == true || xf?.pager?.items?.isNotEmpty() == true }.first { it }; found.take() } }
    // Nothing typed, the searches made before are on the page itself (but under Streamlah TV's keys).
    val underKeys = Lite.on && store.prefs.orders.tvKeys
    val lines = remember(typed, known, open, store.saved.searches, underKeys) { if (open && settled && (underKeys || typed.isNotBlank())) hints(typed, store.saved.searches, store.saved.history.map { it.title }, store.saved.library, known) else emptyList() }
    // Gone with the focus in it, it has nothing left to tell that by.
    LaunchedEffect(lines.isEmpty()) { if (lines.isEmpty()) inCard = false }
    LaunchedEffect(scope) {
        snapshotFlow { nav.query.text.toString() }.collectLatest { q ->
            if (asked.value == (q to scope)) return@collectLatest
            // Suggestions are quicker to choose from than to search past.
            delay(if (asked.value.second != scope) 0 else if (store.prefs.hints) 1400 else 900)
            if (spaceOpened(q)) return@collectLatest
            if (q.trim().length >= 2 || q.isBlank()) go()
        }
    }
    LaunchedEffect(once, all, media, store.sources.size) { if (once) store.rankSources(all) }
    // Where it looks: every source, the category's, Explore alone, or any one source; the chip's, or the Wheel's left button.
    fun pickWhere() {
        // The source in use first among them, after Explore only.
        val here0 = (if (all) store.sources else store.sources.filter { media in store.prefs.mediaOf(it) })
        // The new Search's order, its first ones marked so: how else would one know who is asked first.
        val pool = if (once) here0.sortedBy { store.searchRank(it.id) } else here0.sortedBy { it.id != store.current?.id }
        val early = if (!once || pool.size <= BEST_SOURCES + 2) emptySet() else pool.take(BEST_SOURCES).filter { store.searchRank(it.id) < BEST_SOURCES }.map { it.id }.toSet()
        val ways = listOfNotNull<Triple<String, Boolean, () -> Unit>>(
            Triple(tr("Everywhere"), !exploreOnly && here == null && all) { nav.searchHere = false; nav.searchExplore = false; nav.searchAll = true },
            if (media != Media.Music && store.prefs.categories) Triple(media.label, !exploreOnly && here == null && !all) { nav.searchHere = false; nav.searchExplore = false; nav.searchAll = false } else null,
            if (explorable != null) Triple(tr("Explore only"), exploreOnly) { nav.searchHere = false; nav.searchExplore = true } else null,
        ) + pool.map { src -> Triple(src.name, here?.id == src.id) { nav.searchHere = true; nav.searchOne = src.id; nav.searchExplore = false } }
        val leads = listOfNotNull(SheetLead("", icon = Icons.globe), if (media != Media.Music && store.prefs.categories) SheetLead("", icon = media.icon) else null, if (explorable != null) SheetLead("", icon = Icons.compass) else null) +
            pool.map { src -> SheetLead(src.name, store.homeSources.firstOrNull { it.id == src.id }?.iconUrl ?: src.iconUrl, tag = if (src.id == store.current?.id) tr("In use") else if (src.id in early) tr("Searched first") else null) }
        nav.sheet = Sheet(tr("Search where"), null, ways.map { (n, _, go) -> n to go }, ways.indexOfFirst { it.second }, leads = { leads.getOrNull(it) },
            // Many sources (a tester's 251): one is found by its name, not scrolled to (Discord #general).
            find = if (pool.size > 8) tr("Find a source") else null)
    }
    // Under the Wheel, Where and Filters are its two buttons, not chips here.
    val wheeled = wheelOn()
    WheelSides(nav, Tab.Search, Side(Icons.sources, tr("Search where")) { pickWhere() }, xf?.takeIf { filterable }?.let { f -> Side(Icons.options, tr("Filters"), lit = f.seek.any) { findFilters(store, nav, f).first() } })
    val edge = if (wide) 28.dp else 20.dp
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Searched in one source, its own size.
        val card = gridCard(here?.id); val cardW = card.least
        // Streamlah TV: the box, a remote's own keys and what is suggested on the left, what is found on the right (design board tv-lite-search).
        // Without its keys (Settings › Appearance › Keys on the Search page), the page is the other app's, its box typed in with the system's keyboard or a remote app's.
        val tvKeys = Lite.on && store.prefs.orders.tvKeys
        val roomH = maxHeight
        // One source's page: as many across as fit (three at least on a phone), each widened to fill the row. Beside the keys, of what they leave.
        val across = maxWidth - edge * 2 - if (tvKeys) TV_KEYS_WIDTH + edge else 0.dp
        fun fill(lying: Boolean) = filling(across, card, lying, if (wide) 1 else if (lying) 2 else 3)
        val (columns, eachW) = fill(false)
        val box: @Composable (Modifier) -> Unit = { m -> Field(nav.query, if (here != null) tr("Search {1}", here.name) else if (all) tr("Search every source") else tr("Search {1}", media.label), m.onFocusChanged { inBox = it.hasFocus; if (!it.isFocused) quiet = false else if (quiet) quiet = false else if (!open && settled && !mouse) { open = true; pressed++ } }.focusProperties { canFocus = settled; if (lines.isNotEmpty() && !tvKeys) down = hint }, icon = Icons.search, onClear = { nav.query.setTextAndPlaceCursorAtEnd("") }, busy = if (exploreOnly) xf?.busy == true else if (once) run?.busy == true else finder.busy, onPress = { if (!open) { open = true; pressed++ } }) { make(nav.query.text.toString().trim()) } }
        // What can be done with a search made before.
        fun recentMenu(q: String) = menuOf(q, null, listOf(Doing(tr("Search for it"), Icons.search) { make(q) }, Doing(tr("Put it in the box"), Icons.edit) { nav.query.setTextAndPlaceCursorAtEnd(q); first.requestFocus() },
            Doing(tr("Remove it"), Icons.close, danger = true) { store.forgetSearch(q) }, Doing(tr("Remove all searches"), Icons.bin, danger = true) { store.clearSearches() }), main = true, art = null)
        val hints: @Composable (Modifier, Dp) -> Unit = { m, most -> HintPanel(
                lines, hint, where, { if (store.platform.isTv) first.requestFocus() }, m.onFocusChanged { inCard = it.hasFocus }, if (typed.isBlank()) ({ store.clearSearches(); first.requestFocus(); Unit }) else null,
                onFill = { nav.query.setTextAndPlaceCursorAtEnd(it.text); first.requestFocus() }, onRemove = { store.forgetSearch(it.text) },
                onLong = { h ->
                    if (h.kind == HintKind.Known) { nav.query.setTextAndPlaceCursorAtEnd(h.text); first.requestFocus() }
                    else nav.sheet = recentMenu(h.text)
                },
                most = most,
            ) { h -> if (h.title != null) { store.searched(h.text); nav.push(Screen.DetailsOf(h.title)) }
                // A film or show known by its IMDb id opens at once: nothing to search for first.
                else if (once && h.imdb != null && xf?.what?.tmdb == true && store.explore.hasKey) { store.searched(h.text); close(); store.scope.launch { val t = try { withTimeoutOrNull(3_000) { store.explore.byImdb(h.imdb) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }; if (!ui.isActive) return@launch; if (t != null) nav.push(Screen.DetailsOf(t)) else make(h.text) } }
                else make(h.text, if (h.kind == HintKind.Known && foreign(typed)) typed.trim() else null) }
        }
        Row(Modifier.fillMaxSize()) {
        if (tvKeys) TvSearchKeys(nav.query, first, box, { if (lines.isNotEmpty()) hints(Modifier.padding(top = 12.dp).fillMaxWidth(), roomH - TV_KEYS_HEIGHT - 28.dp - 12.dp - 20.dp) }, Modifier.padding(start = edge, top = 28.dp))
        // Pressing anywhere else puts the card away.
        // Beside Streamlah TV's keys, what is found is a place of its own: the remote comes back from the keys to what it was on.
        Column(Modifier.weight(1f).fillMaxHeight().then(if (tvKeys) Modifier.focusRestorer().focusGroup() else Modifier).pointerInput(Unit) { detectTapGestures { close() } }.clearOfTop().padding(top = 28.dp)) {
            // Come from a title page: a way back to it, beside the box (Back and Esc go there too).
            val backTo = nav.backTo
            val (filters, inUse) = if (xf != null) findFilters(store, nav, xf) else null to emptyList()
            val filtersKey: @Composable (Modifier) -> Unit = { m -> if (xf != null && filterable && !wheeled) FiltersButton(xf.seek.any, m.focusRequester(filtersAt)) { opener = filtersAt; filters?.invoke() } }
            // Where it looks, one pill: every source, the category's, Explore alone, or any one source.
            val whereName = if (exploreOnly) tr("Explore only") else here?.name ?: if (all) tr("Everywhere") else if (once) media.shortLabel else media.label
            val wherePill: @Composable (Modifier) -> Unit = { m -> if (!wheeled) Chip(whereName, false, m.focusRequester(where).focusProperties { if (lines.isNotEmpty() && !wide) up = hint }, after = Icons.down) { opener = where; pickWhere() } }
            // Films or shows, where Explore has both.
            val kindPill: @Composable (Modifier) -> Unit = { m -> if (xf != null && xf.what == Exploring.Films) SlidingChoice(listOf(tr("All"), tr("Films"), tr("Shows")), listOf(null, "movie", "tv").indexOf(xf.kind), m, height = 36.dp) { xf.kind = listOf(null, "movie", "tv")[it] } }
            // With room, all of them in one line, which wraps in a long language; on a phone the box and Filters, the rest beneath.
            if (!tvKeys && wide) FlowRow(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(8.dp)) {
                if (backTo != null && !store.platform.isTv) BackKey(nav, Modifier.align(Alignment.CenterVertically)) { nav.comeBack() }
                box(Modifier.width(440.dp).focusRequester(first)); filtersKey(Modifier)
                wherePill(Modifier.align(Alignment.CenterVertically)); kindPill(Modifier.align(Alignment.CenterVertically))
            }
            else if (!tvKeys) Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                if (backTo != null && !store.platform.isTv) BackKey(nav) { nav.comeBack() }
                box(Modifier.weight(1f, fill = false).widthIn(max = 760.dp).fillMaxWidth().focusRequester(first)); filtersKey(Modifier)
            }
            val list = rememberAheadState()
            val results = if (once) emptyList() else finder.results
            val matching = if (once && deep) xf?.pager?.takeIf { run != null && (xf.asked == run.query || xf.asked == run.english) } else null
            val titles = rememberTitles(run, xf.takeIf { asksExplore }, media, all, matching?.let { p -> searchNames(run?.arrivals?.filter { it.source == null }?.flatMap { it.items }.orEmpty().ifEmpty { p.items }) { store.explore.about(it)?.names.orEmpty() } }, aside)
            AsTheEndComes(list, run)
            // Laid out for wide pictures where most of what was found has them.
            val lyingNow = if (once) acrossIn(titles) else emptySet()
            val oneFound = if (here != null) results.singleOrNull()?.pager?.items.orEmpty() else emptyList()
            val oneNow = Shapes.most(oneFound)
            // Or as chosen above them, where there are landscape pictures: for the source searched, or for the category.
            val shapeOf = if (here != null) here.id else everywhereIn(media.takeIf { !all }); val shapeNow = if (here != null) oneNow else lyingNow.isNotEmpty()
            val chose = store.acrossOf(shapeOf); val shape = chose ?: shapeNow
            val lying = if (chose == null) lyingNow else if (chose) EVERY_PART else emptySet(); val oneLies = chose ?: oneNow
            val shapes = Shapes.any(if (once) remember(titles) { titles.joined.titles.ifEmpty { titles.joined.besides }.take(24).map { it.title } } else oneFound)
            // The film series the words name, atop what was found ("marvel", "fast and furious").
            // Not with a filter it can't answer (a film series has no country, genre or language of its own), nor with Shows chosen.
            val sought = if (once) run?.query.orEmpty() else finder.query
            val series = rememberSeries(if (sought.isNotEmpty() && here == null && !exploreOnly && (all || media == Media.Films) && (!deep || aside) && xf?.kind != "tv") run?.english ?: sought else null)
            // The card lies over what is beneath it, which waits until it goes.
            val over = lines.isNotEmpty() && !tvKeys
            Box(Modifier.weight(1f).fillMaxWidth()) {
            Margins(56.dp, 64.dp) { LazyColumn(
                Modifier.fillMaxSize().padding(top = 4.dp).focusProperties { if (over) canFocus = false }.focusProperties { onEnter = { if (over) cancelFocusChange() } }.focusGroup().scrollBar(list), list,
                contentPadding = PaddingValues(top = 10.dp, bottom = 110.dp),
            ) {
            // Searched in a category, what a source that has both films and anime sends of the other is held aside.
            // Explore's filters narrow a source's titles too, by what it says of them (a film or a show, its year): one that says nothing stays, after those that fit.
            val kind = xf?.kind; val year = xf?.seek?.year
            // Explore's titles for these words and filters, once it has answered; their names (and anime's other names), as a source would write them.
            val known = xf?.pager?.takeIf { asksExplore && xf.asked.isNotEmpty() && xf.asked == finder.query }
            val named = if (deep && known != null) searchNames(known.items) { store.explore.about(it)?.names.orEmpty() } else null
            fun fits(t: Title) = searchFits(t, kind, year, named)
            fun said(t: Title) = (kind == null || t.type != null) && (year == null || t.year != null)
            fun shown(r: Found) = if (aside) r.pager.items else r.pager.items.filter { !(here == null && !all && store.prefs.aside(it, r.source, media)) && fits(it) }.sortedBy { if (said(it)) 0 else 1 }
            val held = if (once) titles.joined.aside else if (exploreOnly) 0 else results.sumOf { r -> r.pager.items.size - shown(r).size }
            val xp = xf?.pager?.takeIf { asksExplore && here == null && (xf.asked.isNotEmpty() && xf.asked == finder.query || exploreOnly) }
            // Found by filters alone with room for it, those in use stand by the order of what they found: a line less on a television.
            val beside = browsing && wide && !tvKeys
            item(key = " where") { Column(Modifier.padding(start = edge, end = edge, top = if (wide && !tvKeys) 0.dp else 6.dp, bottom = if (wide && !tvKeys && (beside || inUse.isEmpty())) 10.dp else 18.dp), Arrangement.spacedBy(10.dp)) {
                // Read on a few pages for names to match: a filter sifts Explore's pages thin.
                if (deep && known != null && known.more && known.items.size < 60) LaunchedEffect(known, known.items.size) { known.next() }
                // Where, films or shows, and Explore's filters in use (each taken away with a press), in one line that wraps:
                // a row that scrolls would cut the ring of the chip the focus is on.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Streamlah TV: the category, as at Home's top; searched again in it.
                    if (Lite.on) store.prefs.mediaPill().let { kinds -> if (kinds.size > 1) SlidingChoice(kinds.map { it.label }, kinds.indexOf(media).coerceAtLeast(0), height = 36.dp) { i -> store.useMedia(kinds[i]) } }
                    if (tvKeys || !wide) { wherePill(Modifier); kindPill(Modifier) }
                    if (xf != null) {
                        if (tvKeys && filterable) Chip(tr("Filters"), xf.seek.any, Modifier.focusRequester(filtersAt), icon = Icons.options) { opener = filtersAt; filters?.invoke() }
                        // Taken away, the chip goes with the focus in it: Filters has it then, not the box.
                        if (!beside) for ((name, off) in inUse) key("off-$name") { Chip(name, true, after = Icons.close) { off(); ui.launch { filtersAt.take() } } }
                    }
                    // One press, not a menu; chosen as it would be anyway, it goes by the pictures again.
                    if (!bare && (once || here != null) && (shapes || shape && chose != null)) SlidingChoice(listOf(tr("Portrait posters"), tr("Landscape posters")), if (shape) 1 else 0, Modifier.testTag("shapes"), height = 36.dp) { i -> store.choseAcross(shapeOf, i == 1, (i == 1) == shapeNow) }
                    if (held > 0 && !bare) Chip(if (aside) tr("Hide them again") else tr("Show {1} left out by filters", held), aside) { aside = !aside }
                    // Each title once: how many sources have been asked, and a way to ask those left where it stops at the best (a TV, mobile data), rather than only at the end of what was found.
                    if (once && run != null && !bare && run.total > 1) {
                        Txt(if (run.busy) tr("Searching {1} of {2} sources", run.answered, run.total) else if (run.waiting) tr("Searched {1} of {2} sources", run.answered, run.total)
                            else if (run.failed > 0) tr("Searched {1} sources, {2} didn't answer", run.total, run.failed) else tr("Searched {1} sources", run.total),
                            type.small, Modifier.align(Alignment.CenterVertically).padding(start = 8.dp))
                        // It goes as it is pressed: the focus goes on to what was found, not to the box.
                        if (run.waiting && !run.busy) Chip(tr("Search the rest"), false, Modifier.testTag("searchRest"), icon = Icons.search) { store.titles.more(); if (store.platform.keys) ui.launch { found.take() } }
                    }
                    if (finder.query.isNotEmpty() && !exploreOnly && !once) Txt(
                        if (finder.busy) tr("Searching {1} of {2} sources", finder.answered, finder.total) else if (finder.total > 1) if (finder.failed > 0) tr("Searched {1} sources, {2} didn't answer", finder.total, finder.failed) else tr("Searched {1} sources", finder.total) else "",
                        type.small, Modifier.align(Alignment.CenterVertically).padding(start = 8.dp),
                    )
                }
            } }
                if (bare) {
                    if (browsing && xf != null) foundByFilters(xf, sourceRows, nav, store, columns, eachW, cardW, edge, wide, found, back, kind, if (beside) inUse.map { (name, off) -> name to { off(); ui.launch { filtersAt.take() }; Unit } } else emptyList())
                    else {
                        val before = store.saved.searches.take(10)
                        if (before.isNotEmpty() && !tvKeys) item(key = " recent") { RecentSearches(before, edge, { store.clearSearches(); if (store.platform.keys) first.requestFocus() }, { q -> nav.sheet = recentMenu(q) }) { make(it) } }
                        if (browses && xf != null && (!xf.what.tmdb || store.explore.hasKey)) item(key = " genres") {
                            GenreCards(xf.what, xf.kind, if (!wide) 2 else if (tvKeys) 3 else 4, edge, { opener = filtersAt; filters?.invoke() }) { g ->
                                xf.seek = xf.seek.copy(genre = g); keys?.hide()
                                // The card goes with the focus on it: Filters holds it until the first title has come.
                                if (store.platform.keys) ui.launch { filtersAt.take(); withTimeoutOrNull(20_000) { snapshotFlow { xf.pager?.items?.isNotEmpty() == true && xf.asked.isEmpty() }.first { it }; found.take() } }
                            }
                        }
                    }
                    return@LazyColumn
                }
                if (series != null) item(key = " series") { SeriesFound(series, edge, nav) }
                if (once) titleResults(titles, series, store, nav, lying, ::fill, edge, found, back)
                else if (exploreOnly && xf != null) {
                    // Explore alone: all it found, as a page, as Explore's search page has it.
                    val p = xf.pager
                    if (xf.failed != null) item(key = " failed") { Txt(xf.failed!!, type.body, Modifier.padding(horizontal = edge), 4) }
                    else if (p == null) { if (xf.busy) item(key = " busy") { Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 3) { Bone(Modifier.size(cardW, cardW * 1.5f), 10.dp) } } } }
                    else if (p.items.isEmpty() && !p.more) item(key = " none") { Txt(tr("Nothing found for “{1}”.", xf.asked), type.body, Modifier.padding(horizontal = edge), 2) }
                    else {
                        titlePage(p, columns, eachW, edge, nav.foundOpened, back, found, { EXPLORED + it.key }) { t -> store.searched(xf.asked); nav.foundOpened = EXPLORED + t.key; nav.push(Screen.DetailsOf(t)) }
                    }
                } else {
                // Explore's titles first: each opens its page, which says which sources have it; See all, Explore's search page with the same words and filters.
                if (xp != null && xp.items.isNotEmpty() && xf != null) item(key = " explore") {
                    TitleRow(tr("Explore"), xp.items, cardW, edge, {}, found, back = nav.foundOpened?.removePrefix(EXPLORED)?.let { tr("Explore") + it } to back, pager = xp, whose = if (xf.what.tmdb) "TMDB" else "AniList",
                        onAll = { xf.query.setTextAndPlaceCursorAtEnd(xf.asked); xf.opened = null; nav.push(xf) }) { store.searched(finder.query); nav.foundOpened = EXPLORED + it.key; nav.push(Screen.DetailsOf(it)) }
                }
                val firstHere = xp == null || xp.items.isEmpty()
                if (here != null && results.size == 1) {
                    // One source: all of it, as a page.
                    val pager = results[0].pager; val mine = shown(results[0])
                    val (columns, eachW) = fill(oneLies)
                    items(mine.chunked(columns), key = { it[0].url }, contentType = { 1 }) { line ->
                        Row(Modifier.padding(start = edge, end = edge, bottom = 20.dp), Arrangement.spacedBy(14.dp)) {
                            for (t in line) {
                                val id = results[0].source.id + t.key
                                PosterCard(t, eachW, if (nav.foundOpened == id) Modifier.focusRequester(back) else if (t === mine[0]) Modifier.focusRequester(found) else Modifier, tall = cardTall(oneLies), whole = true) { store.searched(finder.query); nav.foundOpened = id; nav.push(Screen.DetailsOf(t)) }
                            }
                        }
                    }
                    if (pager.more) item(key = " more") { LaunchedEffect(pager.items.size) { pager.next() }; Box(Modifier.fillMaxWidth().padding(20.dp), Alignment.Center) { Busy() } }
                } else items(results.size, key = { results[it].source.id }, contentType = { 0 }) { i ->
                    val r = results[i]
                    val mine = shown(r)
                    if (mine.isEmpty()) return@items
                    TitleRow(r.source.name, mine, cardW, edge, {}, if (i == 0 && firstHere) found else null, back = nav.foundOpened?.removePrefix(r.source.id)?.let { r.source.name + it } to back, pager = r.pager,
                        onAll = { nav.push(Screen.Listing(r.source.name, "“${finder.query}”", r.pager)) }) { store.searched(finder.query); nav.foundOpened = r.source.id + it.key; nav.push(Screen.DetailsOf(it)) }
                }
                if (finder.busy && results.isEmpty()) item(key = " busy") { Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 3) { Bone(Modifier.size(cardW, cardW * 1.5f), 10.dp) } } }
                else if (finder.query.isNotEmpty() && results.isEmpty() && firstHere) item(key = " none") {
                    Txt(if (finder.total == 0) tr("Add a source first, then search.") else if (finder.failed == finder.total) tr("{1} didn't answer. Try again in a moment.", if (here != null) here.name else tr("The sources")) else tr("Nothing found for “{1}”.", finder.query), type.body, Modifier.padding(horizontal = edge), 2)
                }
                }
            } }
            if (over) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } })
            // Its password typed here, a private space on its way: said, as it may wait a moment for sync.
            if (store.spaceComing) Busy(Modifier.padding(start = edge, top = 18.dp).semantics { contentDescription = tr("Opening") })
            else if (lines.isNotEmpty() && !tvKeys) hints(Modifier.padding(start = edge, end = edge, top = 10.dp).widthIn(max = 760.dp).fillMaxWidth(), Dp.Infinity)
            }
        }
        }
    }
    store.platform.BackHandler(lines.isNotEmpty() && typed.isNotBlank()) { quiet = true; open = false; first.requestFocus() }
}

/**
 * What one stream of [t]'s can do besides playing here: its link or name copied, played or downloaded in another app.
 * A torrent is made a link first where it is played elsewhere; its magnet is what is copied and downloaded.
 */
/**
 * [elsewhere]: with Play and Download in another app (not in the player's own list of streams, which has its own line to play
 * elsewhere). [download]: with Download this stream, into Downloads (not where it is downloaded already, or can't be).
 */
fun heldStream(store: Store, scope: kotlinx.coroutines.CoroutineScope, t: Title, episode: Episode, l: Stream, subtitles: List<Subtitle>, elsewhere: Boolean = true, download: Boolean = false): Held {
    val p = store.platform
    // A computer's players too (VLC, PotPlayer, mpv, IINA: issue 31); it says so where there is none.
    val other = elsewhere && !l.drm && (p.androidHost || p.hasWindow)
    fun copied(text: String, said: String) { store.notice = if (p.copy(text)) said else tr("This device can't copy") }
    val copyLink = { copied(l.url, tr("Link copied")) }
    val playOther = {
        // The app is put away for the other player, and a private space with it: what was watched is still whose it was opened by.
        val by = store.whose
        scope.launch {
            val s = try { store.torrents.playable(l, episode.season, episode.number) } catch (e: CancellationException) { throw e } catch (e: Throwable) { store.notice = e.message ?: tr("Could not play it"); null }
            if (s != null && !p.playElsewhere(s, subtitles.distinctBy { it.url }, t.name, store.progress(t)?.takeIf { it.data == episode.data }?.positionMs ?: 0, if (p.androidHost) null else store.prefs.player) { at, of -> if (at > 0 && of > 0) store.keepsFor(by, t.key + "|" + episode.id) { store.watched(t, episode, at, of) } })
                store.notice = tr("There is no other player here")
        }
        Unit
    }
    // This one and no other (a film is one without an episode's number): what [Downloads] does with a stream named.
    val save = if (download && l.type != "DASH" && store.torrents.saveable(l)) ({ store.downloads.add(t, listOf(episode), episode.number == null && episode.season == null, t.poster, 0, l.name) }) else null
    val mine = listOfNotNull<Pair<androidx.compose.ui.graphics.vector.ImageVector, Pair<String, () -> Unit>>>(
        Icons.link to (tr("Copy the link") to copyLink),
        Icons.copy to (tr("Copy the name") to { copied(l.name, tr("Name copied")) }),
        save?.let { Icons.download to (tr("Download this stream") to it) },
        if (other) Icons.elsewhere to (tr("Play in another app") to playOther) else null,
        if (elsewhere && p.androidHost && !l.drm) Icons.box to (tr("Download in another app") to { if (!p.downloadElsewhere(l, t.name)) store.notice = tr("There is no app here to download with") }) else null,
    )
    val from = whose(store, l)
    return Held(l, mine.map { it.second } + from,
        // A computer's mouse has them at the row's end; a television and a phone hold the row for the rest, and have another
        // app's at its end too, as one tap (Discord: a server played in another app without the player's setting changed).
        if (!p.hasWindow || p.isTv) listOfNotNull(if (other) RowAction(Icons.elsewhere, tr("Play in another app"), playOther) else null) else listOfNotNull(
            RowAction(Icons.copy, tr("Copy the link"), copyLink),
            save?.let { RowAction(Icons.download, tr("Download this stream"), it) },
            if (other) RowAction(Icons.elsewhere, tr("Play in another app"), playOther) else null,
        ), signs = mine.map { it.first } + from.indices.map { if (it == 0) Icons.up else Icons.down }, own = mine.size)
}

/** What gave [l] (a scraper, an add-on, an extension's server) put first or last from now on, or no longer: the person's words for it (Settings → Player). */
fun whose(store: Store, l: Stream): List<Pair<String, () -> Unit>> {
    val f = l.from?.trim()?.ifEmpty { null } ?: return emptyList()
    val first = store.playsFirst(l); val last = store.says(f, last = true)
    return listOf(
        if (first) tr("Don't play {1} first", f) to { store.putFirst(l, false); store.notice = tr("{1} no longer plays first", f) }
        else tr("Play {1} first", f) to { store.putFirst(l, true); store.notice = tr("{1} plays first now", f) },
        if (last) tr("Don't play {1} last", f) to { store.playFirst(f, false, last = true); store.notice = tr("{1} no longer plays last", f) }
        else tr("Play {1} last", f) to { store.putFirst(l, false); store.playFirst(f, true, last = true); store.notice = tr("{1} plays last now", f) },
    )
}

/**
 * A title pressed in one of Explore's catalogs: its page, an add-on's or a source's as much as TMDB's, never a search. One a tracker
 * knows only by its own number is looked for on AniList or TMDB first ([Store.catalogued]); nothing opens if the person has gone on.
 */
fun Nav.openCatalogued(store: Store, t: Title) {
    if (t.source != TRACKED) { push(Screen.DetailsOf(t)); return }
    val from = stack.lastOrNull(); val on = tab
    store.scope.launch {
        val known = try { store.catalogued(t) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        if (stack.lastOrNull() !== from || tab != on) return@launch
        if (known != null) push(Screen.DetailsOf(known)) else store.notice = tr("{1} not found", t.name)
    }
}

/** A title from a tracker: its page where Explore knows it, else a search of the sources by its name. */
fun Nav.openListed(store: Store, t: Title) {
    if (t.explored) { push(Screen.DetailsOf(t)); return }
    searchFor(t.name)
}

/**
 * Its streams, listed to pick one from before anything plays. They show as they are found (a source that looks in many
 * places takes up to a minute), and one may be picked meanwhile; closing the list stops the search.
 */
internal fun chooseStream(store: Store, nav: Nav, scope: kotlinx.coroutines.CoroutineScope, t: Title, data: String, episode: Episode, go: (Pair<Streams, Stream>) -> Unit) {
    val rows = mutableStateListOf<Pair<String, () -> Unit>>()
    val found = ArrayList<Stream>(); val subtitles = ArrayList<Subtitle>()
    var more = false
    val asking = mutableStateOf(true)
    val about = listOfNotNull(t.year?.toString(), episode.takeIf { it.season != null || it.number != null }?.full()).joinToString("  ·  ").ifEmpty { null }
    val sheet = Sheet(tr("Which stream?"), tr("Asking for its streams"), rows, coming = { asking.value }, streams = true, held = { i -> found.getOrNull(i)?.let { heldStream(store, scope, t, episode, it, subtitles, download = true) } }, stream = { found.getOrNull(it) }, about = t, aboutNote = about)
    fun add(l: Stream) {
        if (found.any { it.url == l.url }) return
        found += l
        rows += listOfNotNull(l.name, l.quality.takeIf { it > 0 && !l.name.contains("${it}p", true) }?.let { "${it}p" }).joinToString("  ·  ") to { go(Streams(found.toList(), subtitles.distinctBy { it.url }, more) to l) }
    }
    nav.sheet = sheet
    val job = scope.launch {
        // Why there are none, where it is ours to say (only torrents, which this device can't play now; an add-on that refused).
        var why: String? = null
        val got = try { store.linksAsFound(t, data) { l, s -> l?.let(::add); s?.let { subtitles += it } } } catch (e: CancellationException) { throw e } catch (e: Throwable) { why = (e as? EngineError)?.message; null }
        got?.let { g -> more = g.more; g.subtitles.forEach { subtitles += it }; g.links.forEach(::add) }
        asking.value = false
        // A video on YouTube an add-on gave (a trailer, mostly): YouTube's own player shows it.
        val tubes = store.tubes[data].orEmpty()
        tubes.forEach { v -> rows += v.name.let { if (it.contains("YouTube", true)) it else "$it  ·  YouTube" } to { nav.playTube(store, t, v) } }
        if (found.isEmpty() && tubes.isEmpty() && nav.sheet === sheet) { nav.sheet = null; nav.closedSheet++; store.notice = why ?: store.onlyTorrents(data) ?: store.scrapersWhy(data) ?: tr("Could not find streams") }
        // Torrents it gave that can't play here: said last, so that they aren't thought missing.
        else {
            // The add-ons that gave nothing, each with why (pressed, in full).
            store.addonsSaid[data].orEmpty().forEach { a -> rows += a.name + "  ·  " + a.why.lineSequence().first() to { store.notice = a.name + "\n" + a.why + if (a.torrents > 0) "\n" + store.leftOutWhy() else "" } }
            store.leftOutBeside(data).takeIf { it > 0 }?.let { n -> rows += tr("Torrents not shown ({1})", n) to { store.notice = store.leftOutWhy() } }
        }
    }
    // Closed, or one picked: what is still being looked for isn't wanted.
    scope.launch { snapshotFlow { nav.sheet === sheet }.first { !it }; job.cancel() }
}

/**
 * Keep watching in category [media]: its own, then what the trackers say is partway through, newest first; a title once.
 * Home's row has the newest 24 ([all] false); its own page has everything.
 */
fun Store.watchingIn(media: Media, all: Boolean): List<Pair<Progress, Pair<Tracker, Listed>?>> {
    fun ours(t: Title) = mediaOf(t) == media
    val of = medias()
    val own = keepWatching().filter { of(it) == media }.let { if (all) it else it.take(20) }
    val more = if (!prefs.orders.trackers) emptyList() else trackers.lists.upNext(saved.history.map { it.title }, platform.now() - 90 * 24 * 3_600_000L).filter { ours(it.second.asProgress().title) }.let { if (all) it else it.take(12) }
    val both = (own.map { it to null } + more.map { (t, x) -> x.asProgress() to (t to x) }).sortedByDescending { it.first.at }.distinctBy { it.first.title.key }
    return if (all) both else both.take(24)
}

/** A Keep watching card pressed: it plays on, or (caught up) its page; a tracker's opens its page or searches for it. */
fun Nav.playWatched(store: Store, p: Progress, from: Pair<Tracker, Listed>?) {
    if (from != null) openListed(store, p.title) else if (p.caughtUp) push(Screen.DetailsOf(p.title)) else push(resume(p))
}

/** A Keep watching card held: play, its page, or out of Keep watching; on its own page ([page]) all of it too. Taken out, [gone] (the focus to the card beside it). */
fun Nav.watchSheet(store: Store, p: Progress, from: Pair<Tracker, Listed>?, page: Boolean, gone: () -> Unit = {}) {
    val t = p.title
    // What is read is in chapters, as its card says, and out of Keep reading.
    val where = if (t.read || t.spoken) p.number?.let { tr("Chapter {1}", it) } else place(p.season, p.number)
    // A novel's chapters kept as sound are in Keep reading too, where Audiobooks isn't shown.
    val reading = t.read || t.spoken && store.mediaOf(p) == Media.Novels
    val out = if (reading) tr("Remove from Keep reading") else tr("Remove from Keep watching")
    // Its picture with how far over the choices; going on is the big one, its page the plain one, taking it out in red.
    sheet = if (from != null) Sheet(t.name, listOfNotNull(where, tr("From {1}", from.first.label)).joinToString("  ·  "), listOf(
        (if (t.explored) detailsWord(t) else tr("Search")) to { playWatched(store, p, from) },
        out to { gone(); store.trackers.lists.hide(from.first, from.second) },
    ), watched = p, looks = { if (it == 0) Look.Primary else Look.Danger })
    else {
        val left = if (!t.read && !p.caughtUp && p.positionMs > 0 && p.durationMs > p.positionMs) (p.durationMs - p.positionMs) / 60_000 else 0
        val on = if (t.read) null else where
        val go = if (t.read) (if (p.positionMs > 0) tr("Read on") else tr("Read"))
            else if (p.positionMs > 0 && t.type != "Live") on?.let { tr("Resume {1}", it) } ?: tr("Resume") else on?.let { tr("Play {1}", it) } ?: tr("Play")
        val all = listOfNotNull(
            if (p.caughtUp) null else (go to { playWatched(store, p, null) }) to Look.Primary,
            (detailsWord(t) to { push(Screen.DetailsOf(t)) }) to (if (p.caughtUp) Look.Primary else Look.Plain),
            (out to { gone(); store.forget(t) }) to Look.Danger,
            if (page && store.saved.history.size > 1) ((if (reading) tr("Clear all of Keep reading") else tr("Clear all of Keep watching")) to { clearWatching(store, store.mediaOf(p)) }) to Look.Danger else null,
        )
        Sheet(t.name, listOfNotNull(where, if (left > 0) tr("{1} min left", left) else null, if (t.ownBook) tr("Your books") else if (t.spoken) Media.Audiobooks.label else t.source.substringAfter('/')).joinToString("  ·  "), all.map { it.first }, watched = p, looks = { all[it].second })
    }
}

/** Keep watching of category [media] cleared, asked first; Keep reading's for manga and novels. */
fun Nav.clearWatching(store: Store, media: Media) {
    val reading = media == Media.Manga || media == Media.Novels
    sheet = Sheet(
        if (reading) tr("Clear Keep reading?") else tr("Clear Keep watching?"),
        if (reading) tr("Where you stopped goes for all of them. The marks on read chapters and My list stay.") else tr("Where you stopped goes for all of them. The marks on watched episodes and My list stay."),
        listOf(tr("Keep it") to {}, tr("Clear all") to { opened = null; store.clearWatching(media); store.notice = tr("Cleared") }),
    )
}

/** All of Keep watching in a category, as a grid: as many across as fit, the cards as Home's are; Clear all here. */
@Composable
fun WatchingScreen(s: Screen.Watching, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp
    val tracked = store.trackers.lists
    val all = remember(store.saved.history, tracked.all, tracked.hidden, s.media, store.prefs.placed) { store.watchingIn(s.media, true) }
    val reading = s.media == Media.Manga || s.media == Media.Novels
    val cards = store.prefs.cards(store.platform); val posters = reading || s.media == Media.Audiobooks || s.media == Media.Shorts || cards == WatchCards.Posters && !Shapes.row(all.map { it.first.title }, asChosen = false)
    val card = gridCard()
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    val grid = rememberAheadGrid()
    if (store.platform.keys) LaunchedEffect(Unit) { if (s.opened == null || !back.take()) first.take() }
    // A sheet closed: the focus back on its card, or the one beside it where it was taken out.
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; if (s.opened != null && !back.take()) first.take() } } }
    // The last one gone: nothing left to show here.
    LaunchedEffect(all.isEmpty()) { if (all.isEmpty()) nav.pop() }
    Column(Modifier.fillMaxSize().ground().clearOfTop().padding(top = 28.dp)) {
        Row(Modifier.fillMaxWidth().padding(end = edge), verticalAlignment = Alignment.CenterVertically) {
            PageName(keepWord(s.media), nav, Modifier.weight(1f).padding(start = edge))
            if (store.saved.history.isNotEmpty()) Row(Modifier.pressable(16.dp) { nav.clearWatching(store, s.media) }.padding(horizontal = 10.dp, vertical = 6.dp)) { Txt(tr("Clear all"), type.small) }
        }
        Txt(counted(all.size, "title"), type.small, Modifier.padding(start = edge, top = 4.dp, bottom = 8.dp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) { val (cols, w) = if (posters) filling(maxWidth - edge * 2, card, false, if (wide) 1 else 3) else filling(maxWidth - edge * 2, if (wide) 240.dp else 160.dp, 14.dp, 1)
        Margins(14.dp, 70.dp) { LazyVerticalGrid(
            GridCells.Fixed(cols), Modifier.fillMaxSize().scrollBar(grid), grid, PaddingValues(edge, 10.dp, edge, 60.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(all.size, key = { all[it].first.title.key }, contentType = { 0 }) { i ->
                val (p, from) = all[i]; val id = p.title.key
                WatchCard(p, w, 0, if (s.opened == id) Modifier.focusRequester(back) else if (i == 0) Modifier.focusRequester(first) else Modifier, {}, {
                    val near = (all.getOrNull(i + 1) ?: all.getOrNull(i - 1))?.first?.title?.key
                    s.opened = id; nav.watchSheet(store, p, from, true) { s.opened = near }
                }, posters, !reading && cards == WatchCards.Backdrops) { s.opened = id; nav.playWatched(store, p, from) }
            }
        } } }
    }
}

/** [name] copied, and said so. */
/**
 * A title's name at the top of its page (a source's, and Explore's): its logo where TMDB or its add-on has one (as the pause shows it),
 * else, or on a light page where most are white, its name in words. Held (or a right click with a mouse), the name is copied: to look it up elsewhere without typing it. On a television only where there is a mouse.
 */
@Composable
fun TitleName(t: Title, d: Details?, failed: Boolean = false, named: (Int, String?) -> Unit = { _, _ -> }) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val copies = if (!store.platform.mouse) Modifier else Modifier.pointerInput(t.name) {
        awaitEachGesture {
            // Not awaitFirstDown: it passes over a mouse's other button.
            var press = awaitPointerEvent()
            while (press.type != androidx.compose.ui.input.pointer.PointerEventType.Press || press.changes.any { it.isConsumed }) press = awaitPointerEvent()
            if (press.buttons.isSecondaryPressed) { press.changes.forEach { it.consume() }; copyName(store, t.name) }
            else {
                // Let go, or taken by a scroll, before the time: not held.
                var ended = false
                withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation(); ended = true }
                if (!ended) { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); copyName(store, t.name) }
            }
        }
    }
    // A source's title that doesn't say what it is (most): found by its name, as its scores and the pause find it. Explore's: by the ids it has (an add-on's film by its IMDb id).
    // Looked for (or known) and the answer in: null where it has none. Found before on this device ([TitleLogos]): at once.
    // Looked for as its page opens, beside its details: a title from TMDB by its number, a source's by its name.
    val key = remember { t.key }
    val kept = remember { store.explore.logos.of(key) }
    val found by produceState(if (d?.logo != null) true to d.logo else if (kept != null) true to kept.ifEmpty { null } else false to null, d) {
        if (t.read || t.type == "Live") { value = true to d?.logo; return@produceState }
        val film = if (d == null) t.isFilm else t.isFilm || d.episodes.isEmpty()
        val got = store.logoFor(t, d, film)
        // Without its details, only a logo found is an answer: they may still bring one.
        if (d == null && got == null) return@produceState
        value = true to got
        if (d != null || got != null) store.explore.logos.keep(key, got)
    }
    val logo = found.second
    var noLogo by remember(logo) { mutableStateOf(false) }
    // Its place kept as its page opens while the logo is looked for. Once its name is shown in words it stays so on this visit:
    // a logo found after that is drawn the next time, never in place of the words before one's eyes.
    // Kept in words where the person asked for its source's own name (issue 45): a logo is TMDB's name.
    var words by remember { mutableStateOf(Ink.light || (store.prefs.posters.siteNames && !t.explored)) }
    var late by remember { mutableStateOf(false) }
    val wanted = when { logo != null && !noLogo -> 1; found.first -> 2; else -> null }
    // Its details still coming (a website's take seconds, and its ids come with them): held until they are (a site's first title, ten seconds and more), 30 s at most,
    // then 1.5 s for the logo they lead to. One its source gives no id (a website's) is matched by its name first and TMDB asked for its pictures after,
    // near two seconds together: held while that is looked for, 6 s at most (1.5 s showed its name in words the first time, its logo only the next).
    // One that has none is in words as soon as that is known.
    val byName = d != null && d.ids["imdb"]?.startsWith("tt") != true && d.ids["tmdb"] == null
    LaunchedEffect(wanted == null, d == null) { if (wanted == null) { delay(if (d == null) 30_000 else if (byName) 6000 else 1500); late = true } }
    // Its details failed: in words at once.
    val shows = if (words) 2 else wanted ?: if (late || failed) 2 else 0
    if (shows == 2 && !words) SideEffect { words = true }
    SideEffect { named(shows, logo) }
    val height = if (wide) 120.dp else 96.dp
    Arriving(shows) { what ->
        when (what) {
            0 -> Spacer(Modifier.height(height + 8.dp))
            // The logo's room held while its picture comes, and the picture faded in.
            1 -> {
                var shown by remember(logo) { mutableStateOf(false) }
                val alpha by androidx.compose.animation.core.animateFloatAsState(if (shown || store.light) 1f else 0f, tween(if (store.light) 0 else 320), label = "logo")
                coil3.compose.AsyncImage(logo, t.name, copies.padding(vertical = 4.dp).height(height).widthIn(max = if (wide) 460.dp else 300.dp).graphicsLayer { this.alpha = alpha },
                    alignment = Alignment.CenterStart, contentScale = androidx.compose.ui.layout.ContentScale.Fit, onSuccess = { shown = true }, onError = { noLogo = true })
            }
            else -> Txt(t.name, type.hero, copies, maxLines = if (store.prefs.posters.siteNames) 5 else 3)
        }
    }
}

/**
 * Whether a wide title page shows its poster beside its head: always where the person keeps it ([Prefs.hideSidePoster] off), never where they
 * want none ([PosterLook.noPoster]);
 * else only where its name is in words, or it has no wide picture of its own (its poster is then the only picture of it).
 * Neither known yet ([named] 0, [artKnown] false, [TitleArt.settled]): not yet, so it doesn't come and go.
 */
@Composable
fun sidePoster(named: Int, art: String?, artKnown: Boolean): Boolean {
    val store = LocalStore.current
    if (store.prefs.hideSidePoster && store.prefs.posters.noPoster) return false
    return !store.prefs.hideSidePoster || named == 2 || artKnown && art == null && named != 0
}

/** A wide title page's poster beside its head, coming and going as [shown] says (at once where graphics are light). */
@Composable
fun SidePoster(t: Title, shown: Boolean, modifier: Modifier) {
    val store = LocalStore.current
    val poster = modifier.testTag("side poster")
    if (store.light) { if (shown) Poster(t, 208.dp, 312.dp, poster); return }
    androidx.compose.animation.AnimatedVisibility(shown, enter = androidx.compose.animation.fadeIn(tween(320, 80)) + androidx.compose.animation.expandHorizontally(tween(320)),
        exit = androidx.compose.animation.fadeOut(tween(160)) + androidx.compose.animation.shrinkHorizontally(tween(260))) { Poster(t, 208.dp, 312.dp, poster) }
}

/**
 * What comes to a title's page as it is found (its logo or name, its scores, its series): faded in, the page below gliding down to make room,
 * not jumping. At once where graphics are light ([Store.light]).
 */
@Composable
fun <S> Arriving(state: S, content: @Composable (S) -> Unit) {
    val store = LocalStore.current
    if (store.light) { content(state); return }
    androidx.compose.animation.AnimatedContent(state, transitionSpec = {
        (androidx.compose.animation.fadeIn(tween(320, 60)) togetherWith androidx.compose.animation.fadeOut(tween(120))) using androidx.compose.animation.SizeTransform(clip = false) { _, _ -> tween(320) }
    }, contentAlignment = Alignment.TopStart, label = "arriving") { content(it) }
}

/** A part of a title's page that comes later ([Arriving]): faded in and opened downwards when [visible]. */
@Composable
fun ArrivingPart(visible: Boolean, content: @Composable () -> Unit) {
    val store = LocalStore.current
    if (store.light) { if (visible) content(); return }
    androidx.compose.animation.AnimatedVisibility(visible, enter = androidx.compose.animation.fadeIn(tween(320, 80)) + androidx.compose.animation.expandVertically(tween(320), expandFrom = Alignment.Top),
        exit = androidx.compose.animation.fadeOut(tween(120)) + androidx.compose.animation.shrinkVertically(tween(220))) { content() }
}

fun copyName(store: Store, name: String) { store.notice = if (store.platform.copy(name)) tr("Name copied") else tr("This device can't copy") }

/** [t]'s page on the site its extension takes it from; none for a link played directly, a live channel, what Explore found, a Stremio add-on's or a media server's. */
fun Store.sitePage(t: Title): String? = if (t.source == DIRECT || t.source == LIVE || t.ownBook || t.explored || source(t.source)?.let { it.addon != null || it.server != null } == true) null else t.siteAddress

/** A round button's name under it while it is under the mouse or a remote's focus: the round ones have no words of their own. The name takes no room, so nothing moves when it shows. */
@Composable
private fun NamedBelow(name: String, content: @Composable () -> Unit) {
    var focused by remember { mutableStateOf(false) }; var hovered by remember { mutableStateOf(false) }
    val type = LocalType.current; val lit = focused || hovered
    Box(Modifier.zIndex(if (lit) 2f else 0f).onFocusChanged { focused = it.hasFocus }.pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
        if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Enter) hovered = true else if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Exit) hovered = false } } }) {
        content()
        if (lit && !LocalStore.current.platform.hasTouch && (hovered || LocalStore.current.prefs.focusNames || !LocalStore.current.platform.isTv)) Box(Modifier.align(Alignment.BottomCenter).layout { m, _ -> val p = m.measure(androidx.compose.ui.unit.Constraints())
            layout(0, 0) { p.place(-p.width / 2, 6.dp.roundToPx()) } }.thickPane(RoundedCornerShape(8.dp), Ink.base.copy(alpha = .85f)).padding(horizontal = 8.dp, vertical = 3.dp)) {
            Txt(name, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold), maxLines = 1)
        }
    }
}

/** One thing to do with a title, in the line of them ([ActRow], [WideActs]): [lit] where it is so already, [ready] once it can be done, [ring] around its picture. [hue]: its tile's in More, where it can go; null for the most used, which stay in the line. */
private class Act(val icon: androidx.compose.ui.graphics.vector.ImageVector, val name: String, val lit: Boolean = false, val ready: Boolean = true, val ring: Modifier = Modifier, val focus: FocusRequester? = null, val hue: Color? = null, val run: () -> Unit)

/**
 * What can be done with a title, on a phone: an even line, each its picture with its name beneath. More than five, or a name too long to stand
 * there whole (Tamil): the first four at most, and More, which opens the rest in words.
 */
@Composable
private fun ActRow(title: String, nav: Nav, modifier: Modifier, all: List<Act>) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val style = LocalType.current.small.copy(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer(); val density = androidx.compose.ui.platform.LocalDensity.current
    fun whole(a: Act, of: Int): Boolean {
        val w = with(density) { (maxWidth / of - 4.dp).roundToPx() }
        val m = measurer.measure(a.name, style, constraints = androidx.compose.ui.unit.Constraints(maxWidth = w))
        return m.lineCount <= 2 && m.multiParagraph.intrinsics.minIntrinsicWidth <= w
    }
    val every = all.size <= 5 && all.all { it.hue == null || whole(it, all.size) }
    val line = if (every) all else all.take(4).filter { it.hue == null || whole(it, 5) }
    val rest = all - line.toSet()
    val shown = if (rest.isEmpty()) line else line + Act(Icons.dots, tr("More")) { nav.sheet = menuOf(title, null, rest.map { Doing(it.name, if (it.lit) Icons.check else it.icon, run = it.run) }, art = null) }
    Row(Modifier.fillMaxWidth()) {
        for (a in shown) ActKey(a, style, Modifier.weight(1f), 2.dp)
    }
}

/** One of a line of them: its picture, its name beneath. Dimmed by a layer that is always there: Modifier.alpha is none at 1, and with it gone once the key was ready, its light and ring were drawn no more. */
@Composable
private fun ActKey(a: Act, style: androidx.compose.ui.text.TextStyle, modifier: Modifier, side: Dp) =
    Column(modifier.then(if (a.focus != null) Modifier.focusRequester(a.focus) else Modifier).pressable(14.dp) { if (a.ready) a.run() }.graphicsLayer { alpha = if (a.ready) 1f else .4f }.padding(horizontal = side, vertical = 6.dp),
        Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
        Box(Modifier.size(34.dp).then(a.ring), Alignment.Center) { Icon(a.icon, 23.dp, if (a.lit) Ink.pandan else Ink.ivory) }
        Txt(a.name, style.copy(color = if (a.lit) Ink.pandan else Ink.ivory.copy(alpha = .75f)), maxLines = 3)
    }

/**
 * The same line beside Play, on a computer and a TV: the most used always, the rest behind More (one alone
 * stands in the line). More opens a small menu at it; on a TV the panel, which a remote goes along ([opens]: said first, for the focus
 * to come back to [more]).
 */
@Composable
private fun WideActs(title: String, nav: Nav, all: List<Act>, more: FocusRequester, opens: () -> Unit, modifier: Modifier) {
    val tv = LocalStore.current.platform.isTv
    val style = LocalType.current.small.copy(fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    val less = all.filter { it.hue != null }; val rest = if (less.size > 1) less else emptyList(); val line = all - rest.toSet()
    var open by remember { mutableStateOf(false) }
    val key = Modifier.widthIn(min = if (tv) 72.dp else 84.dp, max = 140.dp)
    FlowRow(modifier, Arrangement.spacedBy(2.dp), Arrangement.spacedBy(4.dp)) {
        for (a in line) ActKey(a, style, key, 6.dp)
        if (rest.isNotEmpty()) Box {
            ActKey(Act(Icons.dots, tr("More"), focus = more) {
                if (tv) { opens(); nav.sheet = menuOf(title, null, rest.map { Doing(it.name, if (it.lit) Icons.check else it.icon, run = it.run) }, art = null) } else open = true
            }, style, key, 6.dp)
            if (open) MoreMenu(rest.map { MenuLine(it.name, it.icon, lit = it.lit, does = it.run) }) { open = false }
        }
    }
}

/** How far one is, along the foot of the button that goes on from there; from the right where the language is. */
private fun Modifier.playedPart(part: Float) = drawWithContent {
    drawContent()
    val round = androidx.compose.ui.graphics.Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, androidx.compose.ui.geometry.CornerRadius(size.height / 2))) }
    val w = size.width * part.coerceIn(0f, 1f); val h = 4.dp.toPx()
    drawContext.canvas.save(); drawContext.canvas.clipPath(round)
    drawRect(Ink.on.copy(alpha = .5f), androidx.compose.ui.geometry.Offset(if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - w else 0f, size.height - h), androidx.compose.ui.geometry.Size(w, h)); drawContext.canvas.restore()
}

/** Oldest first or newest first: a sliding pill ([SlidingChoice]), each half a stop for a remote. */
@Composable
private fun OrderSwitch(newest: Boolean, set: (Boolean) -> Unit) =
    SlidingChoice(listOf(tr("Oldest first"), tr("Newest first")), if (newest) 1 else 0, height = 46.dp) { set(it == 1) }
