package com.streamlah

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The Library on a TV, a computer and a tablet (design boards library-tv, library-wide, library-empty; a phone's is LibraryPhone.kt's): one
 * line on top with its name, its shelves, how it shows and Downloads; the next to watch as a big picture with the rest of the queue beside
 * it, and under them the week, all on a TV's first screen. Downloads are a page of their own behind the line's icon.
 */

/** A wide page's edge. */
internal val WIDE_EDGE = 28.dp

/** The Library's list, or its Downloads, Updates or Bookmarks, gone back from by its arrow, Back or the Library's tab. */
@Composable
internal fun LibraryWide(nav: Nav, kept: SaveableStateHolder) {
    val store = LocalStore.current; val still = store.light || store.platform.isTv
    LibraryOpens(nav)
    val part = libraryPart(nav)
    store.platform.BackHandler(part != LibraryPart.Mine && nav.stack.isEmpty() && (nav.tab == Tab.Library || nav.tab == Tab.Downloads)) { nav.backToShelves() }
    // With a remote or keys: into Downloads, Updates or Bookmarks on what is first there, and back from them on the icon that opened them (after the page's own
    // first: the focus coming into the page from nowhere is always led to that one).
    if (store.platform.keys) { var was by remember { mutableStateOf(part) }
        LaunchedEffect(part) { if (was != part) { val left = was; was = part; delay(if (still) 60 else 340); nav.entry.take()
            if (part == LibraryPart.Mine) (when (left) { LibraryPart.Updates -> nav.bellAt; LibraryPart.Bookmarks -> nav.marksAt; else -> nav.downloadsAt }).take() } } }
    // A page opened from here left, or a sheet closed, a remote is where it was: it was on the profile's picture, as the first thing on the screen.
    if (store.platform.keys) {
        // Coming in from nowhere is always led to the page's first (where it is on the screen): there, then to what was left, twice should it not be.
        suspend fun back() {
            // The videos already on this device find their own place again.
            if (nav.downloadsPart && store.deviceOpen) return
            delay(60); if (nav.leftFrom == null) { nav.entry.take(); return }
            runCatching { nav.entry.requestFocus() }; if (nav.leftAt.take()) nav.leftAt.take() else nav.entry.take()
            nav.leftFrom = null
        }
        DisposableEffect(Unit) { onDispose { nav.libraryLeft = nav.stack.isNotEmpty() } }
        LaunchedEffect(Unit) { if (nav.libraryLeft) { nav.libraryLeft = false; back() } }
        var seen by remember { mutableIntStateOf(nav.closedSheet) }
        LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; if (part == LibraryPart.Mine && nav.sheet == null && nav.stack.isEmpty()) back() } }
    }
    AnimatedContent(part, Modifier.fillMaxSize().clearOfTop().clipToBounds(), transitionSpec = {
        // A TV: at once (the whole page sliding is two big layers a frame on its graphics).
        if (still) return@AnimatedContent EnterTransition.None togetherWith ExitTransition.None
        val way = if (targetState != LibraryPart.Mine) SlideDirection.Start else SlideDirection.End
        val time = tween<IntOffset>(300, easing = FastOutSlowInEasing)
        slideIntoContainer(way, time) togetherWith slideOutOfContainer(way, time)
    }) { down ->
        Box(Modifier.fillMaxSize().padding(top = 20.dp)) { kept.SaveableStateProvider(down.at) { when (down) { LibraryPart.Downloads -> DownloadsScreen(nav, under = true); LibraryPart.Mine -> LibraryScreen(nav, under = true); else -> LibraryOver(nav, down) } } }
    }
}

/** The Library's one line: its name (where it is [under] its tab), its shelves, a new collection, how the one open shows ([grid], [pick]), Downloads and ···. In a narrow window the shelves are on a line of their own. */
@Composable
internal fun LibraryTop(nav: Nav, under: Boolean, grid: Boolean, pick: ((Boolean) -> Unit)?, menu: (() -> Unit)?, shelves: LazyListScope.() -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
    val type = LocalType.current; val lines = maxWidth < 760.dp && under
    @Composable fun Shelves(modifier: Modifier, edge: Dp) = Margins(edge, 40.dp) { val drag = rememberLazyListState(); val open = remember { FocusRequester() }
        // Down from any of them comes to what the shelf shows (nearest was a button at the page's other end), and up again to the one open.
        // More of them than there is room for: those at the ends fade, taller than they are so a remote's ring stays whole.
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        CompositionLocalProvider(LocalShelfOpen provides open) { Box(modifier.height(44.dp), Alignment.Center) { LazyRow(Modifier.fillMaxWidth().requiredHeight(54.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent(); val fade = 28.dp.toPx() / size.width
            val stops = arrayOf(0f to if (drag.canScrollBackward) Color.Transparent else Color.Black, fade * .6f to Color.Black, 1f - fade to Color.Black, 1f to if (drag.canScrollForward) Color.Transparent else Color.Black)
            if (drag.canScrollBackward || drag.canScrollForward) drawRect(Brush.horizontalGradient(*stops, startX = if (rtl) size.width else 0f, endX = if (rtl) 0f else size.width), blendMode = BlendMode.DstIn)
        }.mouseDrags(drag).focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Down) nav.entry.requestFocus() } }.focusRequester(nav.shelvesAt).focusRestorer(open).focusGroup(), drag, PaddingValues(start = edge, end = 16.dp), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            shelves()
            item(key = " new") { Box(Modifier.pressable(18.dp) { nav.naming = Naming() }.semantics { contentDescription = tr("New collection") }.size(36.dp), Alignment.Center) { Icon(Icons.plus, 17.dp, Ink.ivory.copy(alpha = .6f)) } }
        } } } }
    @Composable fun Name() = Txt(tr("Library"), type.title.copy(fontSize = 26.sp, lineHeight = 30.sp), Modifier.padding(start = WIDE_EDGE), maxLines = 1)
    @Composable fun Keys() = Row(Modifier.padding(end = WIDE_EDGE - 10.dp).focusGroup(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        if (pick != null) SlidingChoice(listOf(tr("Planner"), tr("All titles")), if (grid) 1 else 0, Modifier.padding(end = 8.dp), height = 38.dp, quiet = true) { pick(it == 1) }
        if (under) UpdatesAndBookmarks(nav)
        if (under) DownloadsKey(nav, Modifier.focusRequester(nav.downloadsAt))
        if (menu != null && !wheelOn()) Box(Modifier.leftFrom(nav, "menu", menu = true)) { PlayerKey(Icons.dots, tr("More options"), 44, Ink.ivory) { nav.leftFrom = "menu"; menu() } }
    }
    if (lines) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Name(); Spacer(Modifier.weight(1f)); Keys() }
        Shelves(Modifier.fillMaxWidth(), WIDE_EDGE)
    } else Row(verticalAlignment = Alignment.CenterVertically) {
        if (under) Name()
        Shelves(Modifier.weight(1f), if (under) 22.dp else WIDE_EDGE)
        Keys()
    }
}

/** [from], in the Library or its Downloads, is where a page was opened from: a remote comes back to it. */
internal fun Modifier.leftFrom(nav: Nav, from: String, /** A menu opens from it, the page staying: seen as it changes (a grid of posters would be made anew at each one opened). */ menu: Boolean = false) =
    if ((if (menu) nav.leftFrom else androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { nav.leftFrom }) == from) focusRequester(nav.leftAt) else this

/** Up out of it goes to the Library's shelves, the one open: nearest by the eye, but not by where they lie. */
internal fun Modifier.upToShelves(nav: Nav) = focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Up) nav.shelvesAt.requestFocus() } }.focusGroup()

/** How tall a line of the queue is, and its heading. */
private val LINE = 62.dp
private val HEAD = 34.dp

/**
 * A planner on a wide screen: the first of Next to watch as one big picture that plays, the queue behind it in lines beside it (held, put in
 * order where they are, the rest on a page of their own), and the week under them; for manga and novels their new chapters. The picture
 * takes what the week leaves of the screen, so a TV shows all of it without going down.
 */
@Composable
internal fun ColumnScope.WidePlanner(nav: Nav, id: String, next: NextOf, week: List<Title>, order: String?, goal: (@Composable () -> Unit)?, add: (() -> Unit)?) {
    val store = LocalStore.current; val type = LocalType.current; val tv = store.platform.isTv
    val reading = remember(next.titles, id) { readsMostly(next.titles) || id == "$MY_PLAN:Manga" || id == "$MY_PLAN:Novels" }
    val books = remember(next.titles, id) { id == "$MY_PLAN:Audiobooks" || next.titles.isNotEmpty() && next.titles.count(store::heard) * 2 > next.titles.size }
    val airing = remember(week) { week.filter { airs(it) && !store.heard(it) } }
    LaunchedEffect(id, airing.size) { store.airingSoon(airing) }
    // Today, again at midnight should the page stay open.
    var now by remember { mutableLongStateOf(store.platform.now()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = store.platform.now() } }
    val thisDay = (now + zoneOffsetMs(now)).floorDiv(DAY_MS)
    val days = remember(airing, store.airing, thisDay) { week(airing, store.airing, thisDay - 1, thisDay + 5) }
    val due = days.any { it.second.isNotEmpty() }
    val caught = remember(next.titles, store.saved.history, store.saved.marks) { allSeen(store, next.titles) }
    val first = next.titles.firstOrNull().takeIf { !caught }
    // Its sort, for ··· on the page's top line.
    DisposableEffect(next) { nav.planning = next; onDispose { if (nav.planning === next) nav.planning = null } }
    val read = remember(week) { week.filter { it.forReading } }
    val (pulls, pullMark) = rememberPull(store.updating != null) { store.scope.launch { store.updateLibrary(true, read) } }
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        val edge = WIDE_EDGE; val room = maxWidth - edge * 2; val columns = !tv && maxWidth >= 860.dp
        val shown = !books && airing.isNotEmpty()
        val cardW = if (tv) (room - 14.dp * 4) / 5 else 168.dp
        // What goes under the picture, and what that leaves it: at least a picture's worth, at most one as wide as it is.
        val under = (if (reading) 132.dp else 0.dp) + (if (!shown) (if (goal != null && !reading) 44.dp else 0.dp) else if (!due) 66.dp else if (columns) 262.dp else HEAD + cardW * .5625f + 54.dp)
        val foot = if (tv) 18.dp else 24.dp
        val big = ((maxHeight - under - foot - 22.dp).coerceAtMost(room * .63f * .58f)).coerceAtLeast(216.dp).coerceAtMost(470.dp)
        Margins(14.dp, foot, snapped = tv) { val barred = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().then(if (reading) pulls else Modifier).scrollBar(barred), barred, contentPadding = PaddingValues(top = 8.dp, bottom = if (tv) foot - 6.dp else 100.dp)) {
            item(key = " next") {
                // Nothing behind it and nothing to add (a tracker's one title): the picture alone.
                val alone = next.titles.isEmpty() || first != null && next.titles.size < 2 && add == null
                Row(Modifier.padding(horizontal = edge).height(big), Arrangement.spacedBy(22.dp)) {
                    // Up from it: its shelf.
                    Box(Modifier.weight(if (alone) 1f else .63f).fillMaxHeight().upToShelves(nav), Alignment.CenterStart) { if (first != null) NextWide(nav, next, first, nextWordOf(store, next.titles), Modifier.fillMaxSize())
                    else
                        EmptyWide(Icons.check, tr("All caught up"),
                            if (books) tr("You have heard everything here.") else if (reading) tr("You have read everything here. New chapters will show up by themselves.") else tr("You have watched everything here. New episodes will show up by themselves."),
                            week.take(2), PaddingValues(0.dp)) { Ivory(tr("Find something"), Icons.search, Modifier.focusRequester(nav.entry)) { findSomething(nav) } }
                    }
                    if (!alone) Queue(nav, id, next, if (first != null) 1 else 0, order, add, big, Modifier.weight(.37f))
                }
            }
            if (reading) item(key = " chapters") {
                WideHeading(tr("New chapters"), { nav.shelf = UPDATES_SHELF }) { if (!shown) goal?.invoke(); UpdatedWhen(read); UpdateChip(read) }
                ChapterCards(nav, read)
            }
            if (shown) item(key = " week") {
                // A remote's Down goes past Month, to what the week brings; Up from there is Month.
                val inWeek = remember { FocusRequester() }
                WideHeading(tr("This week"), { nav.push(Screen.Calendar(planMedia(id) ?: libraryOwn(store))) }, tr("Month"), below = inWeek.takeIf { due }) { goal?.invoke() }
                if (!due) Txt(if (store.airingBusy) tr("Looking for this week's episodes") else tr("Nothing new is due this week"), type.body, Modifier.padding(horizontal = edge), 1)
                else Box(Modifier.focusRequester(inWeek).focusGroup()) { if (columns) WeekAcross(nav, days, thisDay, now) else WeekCards(nav, days, thisDay, now, cardW) }
            }
            else if (!reading && goal != null) item(key = " goal") { WideHeading("", null) { goal() } }
        } }
        if (reading) pullMark()
    }
}

/** Whatever is in [titles], all of it seen: a collection keeps those seen, My list's planner leaves them out. */
internal fun allSeen(store: Store, titles: List<Title>) = titles.none { t -> store.progress(t)?.caughtUp?.not() ?: (store.marks(t).values.none { it >= 1f } || t.read && store.unread(t) > 0) }

/** A part's name with what belongs to it at the line's other end. */
@Composable
internal fun WideHeading(text: String, see: (() -> Unit)?, /** What [see] is called, where it isn't See all. */ word: String? = null, /** Where a remote's Down goes in place of [see]. */ below: FocusRequester? = null, end: @Composable RowScope.() -> Unit) = Row(Modifier.then(if (below == null) Modifier else Modifier.focusProperties { onEnter = { if (requestedFocusDirection == FocusDirection.Down) below.requestFocus() } }).fillMaxWidth().padding(start = WIDE_EDGE, end = if (see == null) WIDE_EDGE else WIDE_EDGE - 10.dp, top = 14.dp, bottom = 4.dp).heightIn(min = 32.dp).focusGroup(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Txt(text, LocalType.current.row, maxLines = 1); Spacer(Modifier.weight(1f)); end(); see?.let { SeeAll(word = word ?: tr("See all"), onClick = it) }
}

/**
 * Next to watch's first on a wide screen: its wide picture with its logo and what is next, Play (a remote comes in on it; held, what else
 * there is) and Details. A book, or one with no wide picture, shows its whole cover over its own colours. A mouse pressing beside them opens its page.
 */
@Composable
private fun NextWide(nav: Nav, next: NextOf, t: Title, word: String, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val p = store.progress(t); val heard = store.heard(t); val book = t.read || heard; val part = partOf(p)
    val look = rememberNextLook(t, p, book); val art = look.art; val cover = look.cover
    fun open() { next.open?.invoke(t) ?: nav.push(Screen.DetailsOf(t)) }
    fun more() = upNextSheet(nav, store, listOf(t), 0, next.remove?.takeIf { next.removable(t) }, next.open)
    val round = RoundedCornerShape(22.dp); val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    BoxWithConstraints(modifier.then(if (store.platform.isTv) Modifier else Modifier.focusProperties { canFocus = false }.pressable(22.dp, onLong = ::more) { open() }).clip(round).background(Color(0xFF16181D)).border(1.dp, Color.White.copy(alpha = .08f), round)) {
        val w = maxWidth; val h = maxHeight; val large = h > 320.dp
        Colours(t, w, h)
        if (art != null) {
            coil3.compose.AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .3f to Color.Black.copy(alpha = .08f), 1f to Color.Black.copy(alpha = .85f))))
            // Darker on the words' side, so a bright picture's don't drown.
            val side = listOf(Color.Black.copy(alpha = .5f), Color.Transparent); Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(if (rtl) side.asReversed() else side)))
        } else Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (Ink.light) .7f else .55f)))
        Row(Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(20.dp), Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Txt(word, type.small.copy(color = ON_ART.copy(alpha = .78f), fontSize = 13.sp), maxLines = 1)
                val l = look.logo
                if (look.words) Txt(t.name, type.title.copy(color = ON_ART, fontSize = if (large) 38.sp else 28.sp, lineHeight = if (large) 42.sp else 32.sp), Modifier.padding(top = 3.dp), 2)
                else Box(Modifier.padding(top = 8.dp).height(if (large) 92.dp else 58.dp).widthIn(max = if (large) 340.dp else 230.dp), Alignment.CenterStart) {
                    if (l != null) coil3.compose.AsyncImage(l, t.name, Modifier.fillMaxHeight(), alignment = Alignment.CenterStart, contentScale = ContentScale.Fit, onError = { look.fail() })
                }
                Txt(nextLine(store, t, p, part, next.note), type.body.copy(color = ON_ART.copy(alpha = .82f)), Modifier.padding(top = 5.dp), 1)
                if (part > 0f) Box(Modifier.padding(top = 8.dp).widthIn(max = 260.dp).fillMaxWidth(.6f).height(4.dp).seenPart(part))
                val (say, icon) = nextButton(t, p, part, heard); val plays = p != null && !p.caughtUp
                Row(Modifier.padding(top = 13.dp).focusGroup(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Ivory(say, icon, Modifier.focusRequester(nav.entry), over = true, onLong = ::more) { playNext(nav, store, t, next.open) }
                    // A narrow picture has room for its sign alone.
                    val said = tr("Details"); val slim = w < 420.dp
                    if (plays) Box(Modifier.pressable(22.dp) { open() }.then(if (slim) Modifier.semantics { contentDescription = said } else Modifier).background(Color.White.copy(alpha = .16f), RoundedCornerShape(22.dp)).height(44.dp).padding(horizontal = if (slim) 14.dp else 18.dp), Alignment.Center) { if (slim) Icon(Icons.info, 17.dp, ON_ART) else Txt(said, type.label.copy(color = ON_ART), maxLines = 1) }
                }
            }
            if (cover) { val tall = minOf(h - 40.dp, 300.dp); Poster(t, tall / 1.5f, tall, Modifier.align(Alignment.CenterVertically), radius = 12.dp) }
        }
    }
}

/**
 * The queue behind the big picture, numbered on from it: as many lines as there is room for in [high], the rest behind See all. Held, one is
 * put in order where it is (Arrange.kt), up and down, the queue's first [ROW_MOST] going under it; its Details and Remove and Done are on
 * the heading's line meanwhile.
 */
@Composable
private fun Queue(nav: Nav, id: String, next: NextOf, /** Those before it: the big picture's one, or none where all is seen. */ after: Int, order: String?, add: (() -> Unit)?, high: Dp, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val tv = store.platform.isTv
    val before = remember(next.titles, after) { next.titles.take(after) }; val all = remember(next.titles, after) { next.titles.drop(after) }
    val fit = ((high - HEAD - 6.dp) / LINE).toInt().coerceAtLeast(2); val row = all.take(ROW_MOST)
    val arrange = next.arrange; val see = remember { FocusRequester() }
    val grid = rememberLazyGridState()
    BoxWithConstraints(modifier) {
        val arr = rememberGridArranging(grid, 1, maxWidth, 0.dp, 0.dp, { row.map { it.key } }) { l -> arrange?.invoke(before.map { it.key } + l + all.drop(ROW_MOST).map { it.key }) }
        val moving = arr.moving; val held = row.firstOrNull { it.key == moving }
        // Put down past what shows here: the queue is back at its top, a remote on See all, where the rest are.
        var was by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(moving) { val k = was; was = moving; if (moving == null && k != null) { grid.scrollToItem(0); if (store.platform.keys && arr.order.indexOf(k) >= fit) { delay(40); see.take() } } }
        val shown = if (moving != null) arr.shown(row) { it.key } else all.take(fit)
        fun details(t: Title) { next.open?.invoke(t) ?: nav.push(Screen.DetailsOf(t)) }
        val remove = next.remove
        Column {
            Row(Modifier.fillMaxWidth().height(HEAD).focusGroup(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (held != null) {
                    HeadKey(Icons.info, detailsWord(held)) { arr.done(); details(held) }
                    if (remove != null && next.removable(held)) HeadKey(Icons.bin, remove.first, Ink.chili) { arr.without(held.key); remove.second(held) }
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.pressable(16.dp) { arr.done() }.background(Ink.ivory, RoundedCornerShape(16.dp)).height(32.dp).padding(horizontal = 14.dp), Alignment.Center) { Txt(tr("Done"), type.small.copy(color = Ink.base, fontWeight = FontWeight.Bold), maxLines = 1) }
                } else {
                    Txt(if (after > 0) (if (all.isEmpty()) "" else tr("Then")) else nextWordOf(store, next.titles), type.row, maxLines = 1)
                    Txt(order ?: next.sort?.let { tr("Sort: {1}", it.label) }.orEmpty(), type.small, Modifier.weight(1f).padding(top = 3.dp), 1)
                    if (next.titles.size > 1) SeeAll(Modifier.focusRequester(see)) { nav.push(Screen.PlanAll(id)) }
                }
            }
            LazyVerticalGrid(GridCells.Fixed(1), Modifier.weight(1f).focusGroup(), grid, contentPadding = PaddingValues(top = 6.dp), userScrollEnabled = moving != null) {
                itemsIndexed(shown, key = { _, t -> t.key }) { i, t ->
                    val p = store.progress(t); val part = partOf(p); val plays = p != null && !p.caughtUp
                    fun hold() { if (arrange != null) arr.hold(t.key) else { nav.leftFrom = "queue " + t.key; upNextSheet(nav, store, listOf(t), 0, remove?.takeIf { next.removable(t) }, next.open) } }
                    Box(if (arrange != null) arranged(arr, t.key, row) else Modifier) {
                        // A remote's OK plays, as on the big picture; a mouse has a button for that, and its press opens the page.
                        Row(Modifier.fillMaxWidth().height(LINE).padding(vertical = 2.dp).leftFrom(nav, "queue " + t.key, menu = true).pressable(12.dp, onLong = ::hold) { nav.leftFrom = "queue " + t.key; if (moving != null) { if (t.key == moving) arr.done() else arr.moving = t.key } else if (tv) playNext(nav, store, t, next.open) else details(t) }
                            .then(if (t.key == moving) Modifier.background(Ink.raised, RoundedCornerShape(12.dp)) else Modifier).padding(horizontal = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Txt((i + 1 + after).toString(), type.label.copy(color = Ink.mute, textAlign = TextAlign.Center), Modifier.widthIn(min = 18.dp), 1)
                            Poster(t, 35.dp, 52.5.dp, radius = 6.dp)
                            Column(Modifier.weight(1f)) { Txt(t.name, type.label, maxLines = 1); Txt(nextLine(store, t, p, part, next.note), type.small, Modifier.padding(top = 1.dp), 1) }
                            if (!tv && plays && moving == null) { val (say, icon) = nextButton(t, p, part, store.heard(t)); RoundKey(icon, say) { playNext(nav, store, t, next.open) } }
                        }
                        ArrangeArrows(arr, t.key)
                    }
                }
                if (add != null && moving == null && shown.size < fit) item(key = " add") {
                    Row(Modifier.fillMaxWidth().height(LINE).padding(vertical = 2.dp).pressable(12.dp, onClick = add).padding(horizontal = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Spacer(Modifier.width(18.dp))
                        Box(Modifier.size(35.dp, 52.5.dp).background(Ink.raised, RoundedCornerShape(6.dp)), Alignment.Center) { Icon(Icons.plus, 15.dp, Ink.mute) }
                        Txt(tr("Add titles"), type.label.copy(color = Ink.mute), maxLines = 1)
                    }
                }
            }
        }
    }
}

/** A round sign on a heading's line. */
@Composable
private fun HeadKey(icon: ImageVector, tip: String, tint: Color = Ink.ivory, onClick: () -> Unit) =
    Box(Modifier.pressable(16.dp, onClick = onClick).semantics { contentDescription = tip }.size(32.dp).background(Ink.raised, RoundedCornerShape(16.dp)), Alignment.Center) { Icon(icon, 15.dp, tint) }

/** The week on a TV or a narrow window: a card for each day's episode in a row, its day on its picture; two on a day are two cards. */
@Composable
internal fun WeekCards(nav: Nav, days: List<Pair<Long, List<DueEpisode>>>, thisDay: Long, now: Long, w: Dp) {
    val store = LocalStore.current; val tv = store.platform.isTv; val type = LocalType.current; val r = store.prefs.corners.dp.dp
    val all = remember(days) { days.flatMap { (day, dues) -> dues.map { day to it } } }
    Margins(WIDE_EDGE, WIDE_EDGE, snapped = store.platform.isTv) { val drag = rememberLazyListState(); LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = WIDE_EDGE, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(all, key = { (day, d) -> "$day" + d.title.key + d.aired.episode }) { (day, d) ->
            val out = d.aired.out(now); val lit = day == thisDay
            // A remote's ring is round the picture; a mouse presses the words too.
            val line = dueLine(d, now); val from = "week $day " + d.title.key; fun open() { nav.leftFrom = from; nav.push(Screen.DetailsOf(d.title)) }
            Column(Modifier.width(w).then(if (tv) Modifier else Modifier.pressable(r, onLong = { dueMenu(store, nav, d, now) }) { open() })) {
                Box(if (tv) Modifier.leftFrom(nav, from).pressable(r, onLong = { dueMenu(store, nav, d, now) }) { open() }.semantics { contentDescription = d.title.name + ", " + line } else Modifier) {
                    WidePicture(d.title, store.progress(d.title), w, w * .5625f, r)
                    Txt(dayName(day, thisDay), type.small.copy(color = if (lit) Ink.on else Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold), Modifier.padding(7.dp).background(if (lit) Ink.pandan else Color.Black.copy(alpha = .72f), RoundedCornerShape(9.dp)).padding(horizontal = 8.dp, vertical = 2.dp), 1)
                }
                Txt(d.title.name, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.Bold), Modifier.padding(top = 7.dp), 1)
                Txt(line, type.small.copy(color = if (out) Ink.pandan else Ink.mute, fontSize = 11.5.sp), Modifier.padding(top = 1.dp), 1)
            }
        }
    } }
}

/** A computer's week: seven days beside each other, each under a line of its own (today's in the accent), with a picture for what comes. */
@Composable
internal fun WeekAcross(nav: Nav, days: List<Pair<Long, List<DueEpisode>>>, thisDay: Long, now: Long) {
    val store = LocalStore.current; val type = LocalType.current; val r = store.prefs.corners.dp.dp
    Row(Modifier.padding(horizontal = WIDE_EDGE).padding(top = 4.dp).fillMaxWidth().focusGroup(), Arrangement.spacedBy(14.dp)) {
        for ((day, dues) in days) BoxWithConstraints(Modifier.weight(1f)) { val w = maxWidth
            val lit = day == thisDay; val ink = if (dues.isEmpty() && !lit) Ink.mute.copy(alpha = .7f) else Ink.ivory
            Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().height(if (lit) 2.dp else 1.dp).background(if (lit) Ink.pandan else Ink.ivory.copy(alpha = .14f)))
                Txt(if (lit) tr("Today") else dayWord(day), type.small.copy(color = if (lit) Ink.pandan else Ink.mute), Modifier.padding(top = 9.dp), 1)
                Txt(today(day * DAY_MS)[2].toString(), type.row.copy(color = ink), Modifier.padding(bottom = 8.dp), 1)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { for (d in dues) key(d.title.key) { val out = d.aired.out(now)
                    Column(Modifier.fillMaxWidth().pressable(r, onLong = { dueMenu(store, nav, d, now) }) { nav.push(Screen.DetailsOf(d.title)) }) {
                        WidePicture(d.title, store.progress(d.title), w, w * .5625f, r)
                        Txt(d.title.name, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.Bold), Modifier.padding(top = 7.dp), 2)
                        Txt(dueLine(d, now), type.small.copy(color = if (out) Ink.pandan else Ink.mute, fontSize = 11.5.sp), Modifier.padding(top = 1.dp), 2)
                    }
                } }
            }
        }
    }
}

/** A reading planner's new chapters as a row of covers, each with its chapter and the day it was found: pressed, it opens in its reader; held, what else there is. */
@Composable
private fun ChapterCards(nav: Nav, titles: List<Title>) {
    val store = LocalStore.current; val type = LocalType.current
    val ours = remember(titles) { titles.associateBy { it.key } }
    val news = remember(store.chapterLog.news, ours) { store.chapterLog.news.mapNotNull { n -> ours[n.key]?.let { it to n } }.distinctBy { it.second.key + "|" + it.second.id }.take(PLANNED_NEWS) }
    if (news.isEmpty()) return Txt(tr("No new chapters yet"), type.body, Modifier.padding(horizontal = WIDE_EDGE), 1)
    val now = store.platform.now()
    Margins(WIDE_EDGE, WIDE_EDGE, snapped = store.platform.isTv) { val drag = rememberLazyListState(); LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = WIDE_EDGE, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(news, key = { (_, n) -> n.key + "|" + n.id }) { (t, n) ->
            val e = n.episode; val read = store.marks(t)[n.id] == 1f; val dim = if (read) .5f else 1f
            fun menu() { val kept = store.downloads.of(t, n.data)
                nav.sheet = menuOf(t.name, e.label, listOf(Doing(tr("Read"), Icons.book) { readNew(nav, t, e) },
                    if (kept == null || kept.state == Saved2.Failed) Doing(tr("Download"), Icons.download) { store.downloads.add(t, listOf(e), false, t.poster, store.prefs.downloadSize) } else null,
                    Doing(detailsWord(t), Icons.info) { nav.push(Screen.DetailsOf(t)) }), main = true, art = posterArt(t)) }
            Row(Modifier.width(210.dp).pressable(14.dp, onLong = ::menu) { readNew(nav, t, e) }.background(Ink.raised, RoundedCornerShape(14.dp)).padding(8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Poster(t, 46.dp, 69.dp, radius = 7.dp)
                Column(Modifier.weight(1f)) {
                    Txt(t.name, type.label.copy(color = Ink.ivory.copy(alpha = dim)), maxLines = 1)
                    Txt(e.label, type.small.copy(color = if (read) Ink.mute else Ink.pandan), Modifier.padding(top = 1.dp), 1)
                    Txt(when (localDay(n.at) - localDay(now)) { 0 -> tr("Today"); -1 -> tr("Yesterday"); else -> dayText(localDay(n.at)) }, type.small, Modifier.padding(top = 3.dp), 1)
                }
            }
        }
    } }
}

/** A collection's goal at the end of a heading's line: a ring as far as the week is, how many, how it goes, and the day to finish by. Pressed, it is changed. */
@Composable
internal fun GoalBit(nav: Nav, id: String, g: Goal, left: Int, reads: Boolean) {
    val type = LocalType.current; val today = LocalStore.current.thisDay()
    val lines = goalLines(g, left, reads, today, short = true); if (lines.isEmpty()) return
    Row(Modifier.pressable(14.dp) { nav.goalFor = id }.heightIn(min = 32.dp).padding(horizontal = 6.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
        lines.forEachIndexed { i, (name, how, hue) ->
            if (i == 0 && g.perWeek > 0) Box(Modifier.size(20.dp).goalRing((g.seenIn(mondayOf(today)).toFloat() / g.perWeek).coerceIn(0f, 1f), hue, 3.dp)) else Icon(Icons.clock, 17.dp, Ink.pandan, Modifier.padding(start = if (i > 0) 8.dp else 0.dp))
            Txt(name, type.small.copy(color = Ink.ivory), maxLines = 1)
            // Two of them: the day alone, how many are left is in the goal itself.
            if (i == 0) Txt(how, type.small.copy(color = hue, fontWeight = FontWeight.Bold), maxLines = 1)
        }
    }
}

/** [EmptyPage] on a wide screen: its covers on the left, what it is for and its buttons beside them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyWide(icon: ImageVector, name: String, about: String, ghosts: List<Title>, room: PaddingValues = PaddingValues(horizontal = WIDE_EDGE, vertical = 6.dp), buttons: @Composable FlowRowScope.() -> Unit) {
    val type = LocalType.current
    BoxWithConstraints(Modifier.fillMaxWidth().padding(room)) { val s = if (maxWidth < 620.dp) .78f else .95f
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(30.dp)) {
            Box(Modifier.size(250.dp * s, 182.dp * s), Alignment.Center) { Fan(icon, ghosts, Modifier.requiredSize(250.dp, 178.dp).scale(s)) }
            Column(Modifier.weight(1f)) {
                Txt(name, type.title.copy(fontSize = 25.sp, lineHeight = 30.sp), maxLines = 2)
                Txt(about, type.body, Modifier.padding(top = 6.dp).widthIn(max = 440.dp), 3)
                FlowRow(Modifier.padding(top = 16.dp).focusGroup(), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(10.dp), content = buttons)
            }
        }
    }
}
