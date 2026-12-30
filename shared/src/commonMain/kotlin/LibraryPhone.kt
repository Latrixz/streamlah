package com.streamlah

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The Library on a phone (design boards library-premium, library-planner, library-books, library-downloads, library-empty; the owner chose
 * A, Spotlight): its shelves as words, the next to watch as one big picture with the rest behind it, the week as a strip of days, and
 * Downloads a page of its own behind an icon. A wide screen's is LibraryWide.kt's.
 */

/** A phone's edge. */
private val EDGE = 20.dp
/** On a picture, whatever the theme: ivory words, and the ink of a button of ivory. */
internal val ON_ART = Color(0xFFF5F1E8)
internal val ART_INK = Color(0xFF0B0C0F)

/** The order of a list: an arrow down and one up. */
internal val sortIcon by lazy { Icons.huge("M7 4V20M7 20L4 17M7 20L10 17M17 20V4M17 4L14 7M17 4L20 7") }

/** An audiobook, by where it is kept: heard, not watched. */
internal fun Store.heard(t: Title) = !t.read && prefs.mediaOfTitleAlways(t, source(t.source)) == Media.Audiobooks

/** Next to watch, to read or to listen, by what [titles] mostly are. */
internal fun nextWordOf(store: Store, titles: List<Title>): String =
    if (titles.isNotEmpty() && titles.count(store::heard) * 2 > titles.size) tr("Next to listen") else nextWord(readsMostly(titles))

/** The Library's list, or its Downloads as a page of its own, gone back from by its arrow, Back or the Library's tab. */
@Composable
internal fun LibraryPhone(nav: Nav, kept: SaveableStateHolder) {
    val store = LocalStore.current
    LibraryOpens(nav)
    val part = libraryPart(nav)
    store.platform.BackHandler(part != LibraryPart.Mine && nav.stack.isEmpty() && (nav.tab == Tab.Library || nav.tab == Tab.Downloads)) { nav.backToShelves() }
    AnimatedContent(part, Modifier.fillMaxSize().clipToBounds(), transitionSpec = {
        if (store.light) return@AnimatedContent EnterTransition.None togetherWith ExitTransition.None
        val way = if (targetState != LibraryPart.Mine) SlideDirection.Start else SlideDirection.End
        val time = tween<IntOffset>(300, easing = FastOutSlowInEasing)
        slideIntoContainer(way, time) togetherWith slideOutOfContainer(way, time)
    }) { down ->
        kept.SaveableStateProvider(down.at) {
            if (down == LibraryPart.Downloads) DownloadsPhone(nav)
            else if (down != LibraryPart.Mine) LibraryOver(nav, down)
            // Its name and its switch go up as the posters are scrolled, and come back as they are scrolled down.
            else TopHides(true, nav.shelfUnder, Modifier.fillMaxSize().clearOfTop()) {
                Column(Modifier.fillMaxSize().padding(top = 18.dp)) {
                    BoxWithConstraints(Modifier.goesWithTop()) {
                        val said = LocalType.current.title.copy(fontSize = 28.sp, lineHeight = 32.sp); val measurer = rememberTextMeasurer(); val name = tr("Library")
                        // The Wheel has ··· beside its tabs.
                        val go = nav.libraryMenu; val dots = !wheelOn()
                        // A narrow phone or a long name: Bookmarks goes under ··· rather than the name being cut.
                        val keys = 2 + (if (bellHere(store)) 1 else 0) + (if (dots) 1 else 0)
                        val tucked = with(LocalDensity.current) { measurer.measure(name, said, maxLines = 1).size.width.toDp() } + EDGE + 12.dp + 46.dp * keys > maxWidth
                        SideEffect { nav.marksTucked = tucked }
                        Row(Modifier.padding(start = EDGE, end = 10.dp, bottom = 6.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                            Txt(name, said, Modifier.weight(1f), 1)
                            UpdatesAndBookmarks(nav, marks = !tucked)
                            DownloadsKey(nav)
                            if (go != null && dots) PlayerKey(Icons.dots, tr("More options"), 44, Ink.ivory, go)
                        }
                    }
                    LibraryScreen(nav, under = true)
                }
            }
        }
    }
}

/** The way to Downloads: how many titles are kept, and how far what is coming has come, drawn round it. Its count is quiet: news is the bell's. */
@Composable
internal fun DownloadsKey(nav: Nav, modifier: Modifier = Modifier) {
    val all = LocalStore.current.downloads
    val n = all.all.filter { it.state == Saved2.Done }.distinctBy { it.title.key }.size
    val coming = all.running
    LibraryKey(Icons.download, tr("Downloads"), modifier, n, small = coming.isNotEmpty(),
        ring = if (coming.isEmpty()) Modifier else Modifier.downloadRing(Saved2.Running, coming.sumOf { it.part.toDouble() }.toFloat() / coming.size, 2.dp)) { nav.downloadsPart = true }
}

/** Where a remote comes to the shelves from below: the one open ([LibraryTop]). */
internal val LocalShelfOpen = compositionLocalOf<FocusRequester?> { null }

/** One of the shelves on a phone: its name, the chosen one bright over a line of the accent and saying how many it holds ([always]: chosen or not); a category's mark in its colour before it. */
@Composable
internal fun ShelfWord(text: String, on: Boolean, modifier: Modifier = Modifier, count: Int? = null, always: Boolean = false, mark: Media? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    val lit by animateFloatAsState(if (on) 1f else 0f, tween(if (LocalStore.current.light) 0 else 200))
    val line = Ink.pandan
    val open = LocalShelfOpen.current
    Row(modifier.then(if (on && open != null) Modifier.focusRequester(open) else Modifier).pressable(10.dp, onLong = onLong, onClick = onClick).drawBehind {
        if (lit > 0f) { val h = 2.5.dp.toPx(); val w = size.width * lit; drawRoundRect(line, Offset((size.width - w) / 2, size.height - h), Size(w, h), CornerRadius(h / 2)) }
    }.height(40.dp).padding(horizontal = 1.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        mark?.let { Icon(it.icon, 16.dp, it.color) }
        Txt(text, type.label.copy(fontSize = 15.sp, color = if (on) Ink.ivory else Ink.ivory.copy(alpha = .6f)), maxLines = 1)
        if (count != null && count > 0 && (on || always)) Txt(count.toString(), type.small.copy(color = if (always && !on) Ink.pandan else Ink.mute, fontSize = 11.sp), maxLines = 1)
    }
}

/** Planner | All titles, quieter than what plays, and beside it the order they are in: pressed, another is chosen. */
@Composable
internal fun ViewRow(grid: Boolean, pick: ((Boolean) -> Unit)?, order: String?, sort: (() -> Unit)?) {
    val type = LocalType.current
    Row(Modifier.goesWithTop().fillMaxWidth().padding(start = EDGE - 3.dp, end = EDGE, top = 2.dp, bottom = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (pick != null) SlidingChoice(listOf(tr("Planner"), tr("All titles")), if (grid) 1 else 0, height = 40.dp, quiet = true) { pick(it == 1) }
        BoxWithConstraints(Modifier.weight(1f), Alignment.CenterEnd) {
            val said = type.small.copy(fontSize = 13.sp); val measurer = rememberTextMeasurer()
            // Where its name would be cut (Tamil's beside a long switch), the sign alone.
            val fits = order == null || sort == null || with(LocalDensity.current) { measurer.measure(order, said, maxLines = 1).size.width.toDp() } + 31.dp <= maxWidth
            if (order != null) Row((if (sort != null) Modifier.pressable(12.dp, onClick = sort) else Modifier).then(if (fits) Modifier else Modifier.semantics { contentDescription = order }).height(36.dp).padding(horizontal = if (fits) 4.dp else 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                if (sort != null) Icon(sortIcon, if (fits) 15.dp else 18.dp, Ink.mute)
                if (fits) Txt(order, said, Modifier.weight(1f, fill = false), 1)
            }
        }
    }
}

/**
 * A planner on a phone: the first of Next to watch as one big picture that plays, the rest behind it as whole posters (held, put in order,
 * as a wide screen's), then the week, a strip of days and what each brings; for manga and novels their new chapters instead, and nothing for audiobooks.
 */
@Composable
internal fun ColumnScope.PhonePlanner(nav: Nav, id: String, next: NextOf, week: List<Title>, order: String?, top: (@Composable () -> Unit)?, add: (() -> Unit)?) {
    val store = LocalStore.current
    val reading = remember(next.titles, id) { readsMostly(next.titles) || id == "$MY_PLAN:Manga" || id == "$MY_PLAN:Novels" }
    val books = remember(next.titles, id) { id == "$MY_PLAN:Audiobooks" || next.titles.isNotEmpty() && next.titles.count(store::heard) * 2 > next.titles.size }
    val airing = remember(week) { week.filter { airs(it) && !store.heard(it) } }
    LaunchedEffect(id, airing.size) { store.airingSoon(airing) }
    var now by remember { mutableLongStateOf(store.platform.now()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = store.platform.now() } }
    val thisDay = (now + zoneOffsetMs(now)).floorDiv(DAY_MS)
    val days = remember(airing, store.airing, thisDay) { week(airing, store.airing, thisDay - 1, thisDay + 5) }
    // Whatever is in the list, all of it seen: said, in place of the big picture. A collection keeps those seen; My list's leaves them out.
    val caught = remember(next.titles, store.saved.history, store.saved.marks) { next.titles.none { t -> store.progress(t)?.caughtUp?.not() ?: (store.marks(t).values.none { it >= 1f } || t.read && store.unread(t) > 0) } }
    val first = next.titles.firstOrNull().takeIf { !caught }
    ViewRow(false, { store.pickView(id, it) }, order ?: (next.sort?.label ?: tr("Your own order")).takeIf { next.titles.size > 1 }, { sortSheet(nav, next) }.takeIf { next.sortBy != null })
    val (pulls, pullMark) = rememberPull(store.updating != null) { store.scope.launch { store.updateLibrary(true, week.filter { it.forReading }) } }
    Box(Modifier.fillMaxWidth().weight(1f)) {
        Margins(14.dp, 90.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().then(if (reading) pulls else Modifier).scrollBar(barred), barred, contentPadding = PaddingValues(top = 8.dp, bottom = 120.dp)) {
            item(key = " first") {
                if (first != null) NextCard(nav, next, first, nextWordOf(store, next.titles))
                else EmptyPage(Icons.check, tr("All caught up"),
                    if (books) tr("You have heard everything here.") else if (reading) tr("You have read everything here. New chapters will show up by themselves.") else tr("You have watched everything here. New episodes will show up by themselves."),
                    week.take(2)) { Ivory(tr("Find something"), Icons.search, Modifier.focusRequester(nav.entry)) { findSomething(nav) } }
            }
            if (top != null) item(key = " top") { top() }
            val rest = if (first != null) next.titles.drop(1) else next.titles
            if (rest.isNotEmpty() || add != null) item(key = " then") {
                if (rest.isNotEmpty()) Heading(if (first != null) tr("Then") else nextWordOf(store, next.titles), null, EDGE, Modifier.padding(top = 24.dp), see = { nav.push(Screen.PlanAll(id)) }.takeIf { next.titles.size > 1 })
                else Spacer(Modifier.height(20.dp))
                if (books) BookRows(nav, next, rest, add)
                // Nothing behind the big one: a button, not a row of one empty tile.
                else if (rest.isEmpty()) Row(Modifier.padding(horizontal = EDGE)) { Button(tr("Add titles"), Icons.plus, onClick = add!!) }
                else UpNext(nav, id, next, EDGE, add, after = if (first != null) 1 else 0)
            }
            if (reading) item(key = " chapters") {
                Heading(tr("New chapters"), null, EDGE, Modifier.padding(top = 26.dp), see = { nav.shelf = UPDATES_SHELF })
                PlannedChapters(nav, week.filter { it.forReading }, EDGE)
            }
            if (!books && airing.isNotEmpty()) item(key = " week") {
                Heading(tr("This week"), null, EDGE, Modifier.padding(top = 26.dp))
                if (days.none { it.second.isNotEmpty() }) Txt(if (store.airingBusy) tr("Looking for this week's episodes") else tr("Nothing new is due this week"), LocalType.current.body, Modifier.padding(horizontal = EDGE, vertical = 4.dp), 2)
                else PhoneWeek(nav, days, thisDay, now)
            }
        } }
        if (reading) pullMark()
    }
}

/** Planner or All titles of [id], a collection's or one of My list's or a tracker's, kept. */
internal fun Store.pickView(id: String, grid: Boolean) = if (isPlan(id)) showMyGrid(id, grid) else showGrid(id, grid)

/** To Search, over everything there is. */
internal fun findSomething(nav: Nav) { nav.stack.clear(); nav.searchHere = false; nav.searchExplore = false; nav.tab = Tab.Search }

/** What the big picture of [NextCard] and a wide screen's shows of a title: its wide picture ([art]; [cover]: it has none), and its [logo], or its name in [words]. */
internal class NextLook(val art: String?, val cover: Boolean, val logo: String?, val words: Boolean, val fail: () -> Unit)

/** [t]'s wide picture (its source's, else TMDB's) and logo, looked for as it comes up; a book has neither: its whole cover shows. */
@Composable
internal fun rememberNextLook(t: Title, p: Progress?, book: Boolean): NextLook {
    val store = LocalStore.current; val private = store.space != null
    var art by remember(t.key) { mutableStateOf(if (book) null else p?.backdrop ?: store.known(t)?.background ?: if (private) null else store.explore.backdropKnown(t)) }
    var looked by remember(t.key) { mutableStateOf(book || art != null) }
    // Its logo: null while it is looked for, "" where it has none, and in words where the person keeps its source's own name.
    val plain = book || store.prefs.posters.siteNames && !t.explored
    var logo by remember(t.key) { mutableStateOf(if (plain) "" else store.explore.logos.of(t.key)) }
    var words by remember(t.key) { mutableStateOf(logo == "") }
    LaunchedEffect(t.key) { if (logo == null) { delay(1500); if (logo == null) words = true } }
    LaunchedEffect(t.key) {
        if (looked && logo != null) return@LaunchedEffect
        val d = store.known(t) ?: try { store.details(t) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        launch {
            if (art == null && !book) art = d?.background ?: (if (private) null else try { store.explore.backdropFor(t, d) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }) ?: p?.art?.takeIf { it != t.poster }
            looked = true
        }
        if (logo == null) {
            val got = if (private) d?.logo else try { store.logoFor(t, d, t.isFilm) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            if (!private && (d != null || got != null)) store.explore.logos.keep(t.key, got)
            logo = got.orEmpty(); if (got == null) words = true
        }
    }
    return NextLook(art, looked && art == null, logo, words || logo == "") { words = true }
}

/** Next to watch's first: its wide picture (its source's, else TMDB's) with its logo and what is next, and a button that plays. A book, or one with no wide picture, shows its whole cover over its own colours. Pressed beside the button, its page; held, what else there is. */
@Composable
private fun NextCard(nav: Nav, next: NextOf, t: Title, word: String) {
    val store = LocalStore.current; val type = LocalType.current
    val p = store.progress(t); val heard = store.heard(t); val book = t.read || heard
    val look = rememberNextLook(t, p, book); val art = look.art; val cover = look.cover
    val part = partOf(p)
    fun open() { next.open?.invoke(t) ?: nav.push(Screen.DetailsOf(t)) }
    fun more() = upNextSheet(nav, store, listOf(t), 0, next.remove?.takeIf { next.removable(t) }, next.open)
    val round = RoundedCornerShape(26.dp)
    BoxWithConstraints(Modifier.padding(horizontal = EDGE - 4.dp).fillMaxWidth().widthIn(max = 560.dp)) {
        val w = maxWidth; val h = if (book) 250.dp else 290.dp
        Box(Modifier.fillMaxWidth().height(h).pressable(26.dp, onLong = ::more) { open() }.clip(round).background(Color(0xFF16181D)).border(1.dp, Color.White.copy(alpha = .08f), round)) {
            if (art != null) {
                // Its poster's colours while the picture comes, and where it won't.
                Colours(t, w, h)
                coil3.compose.AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .06f), .35f to Color.Black.copy(alpha = .12f), 1f to Color.Black.copy(alpha = .9f))))
            } else { Colours(t, w, h); Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (Ink.light) .7f else .55f))) }
            Row(Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(18.dp), Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Txt(word, type.small.copy(color = ON_ART.copy(alpha = .78f), fontSize = 13.sp), maxLines = 1)
                    val l = look.logo
                    if (look.words) Txt(t.name, type.title.copy(color = ON_ART, fontSize = if (cover) 23.sp else 30.sp, lineHeight = if (cover) 27.sp else 34.sp), Modifier.padding(top = 4.dp), if (cover) 4 else 2)
                    else Box(Modifier.padding(top = 8.dp).height(62.dp).widthIn(max = 230.dp), Alignment.CenterStart) {
                        if (l != null) coil3.compose.AsyncImage(l, t.name, Modifier.fillMaxHeight(), alignment = Alignment.CenterStart, contentScale = ContentScale.Fit, onError = { look.fail() })
                    }
                    Txt(nextLine(store, t, p, part, next.note), type.body.copy(color = ON_ART.copy(alpha = .82f)), Modifier.padding(top = 5.dp), 2)
                    if (part > 0f) Box(Modifier.padding(top = 9.dp).fillMaxWidth(if (cover) 1f else .55f).height(4.dp).seenPart(part))
                    val (say, icon) = nextButton(t, p, part, heard)
                    Ivory(say, icon, Modifier.padding(top = 14.dp).focusRequester(nav.entry), over = true) { playNext(nav, store, t, next.open) }
                }
                if (cover) Poster(t, 136.dp, 204.dp, Modifier.align(Alignment.CenterVertically), radius = 12.dp)
            }
        }
    }
}

/** How much of it was watched, on a picture. */
internal fun Modifier.seenPart(part: Float) = drawBehind {
    val r = CornerRadius(size.height / 2); drawRoundRect(Color.White.copy(alpha = .22f), cornerRadius = r)
    drawRoundRect(Ink.pandan, Offset(if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width * (1 - part) else 0f, 0f), Size(size.width * part, size.height), r)
}

/** What the big picture's button says and shows. */
internal fun nextButton(t: Title, p: Progress?, part: Float, heard: Boolean): Pair<String, ImageVector> =
    when { p == null || p.caughtUp -> tr("Details") to Icons.info; t.read -> tr("Read") to Icons.book; heard -> tr("Listen") to BookIcons.headphones; part > 0f -> tr("Resume") to Icons.play; else -> tr("Play") to Icons.play }

/** How far in [p] is, 0 where it isn't partway. */
internal fun partOf(p: Progress?) = if (p != null && p.durationMs > 0 && !p.caughtUp && p.positionMs < p.durationMs) (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f

/** What is next of [t], in a line: a new one out, where it was left, or not started. */
internal fun nextLine(store: Store, t: Title, p: Progress?, part: Float, note: ((Title) -> String?)?): String {
    if (p == null) return note?.invoke(t) ?: tr("Not started")
    val lines = watchedLine(p, part)
    val fresh = if (t.read) store.unread(t).takeIf { it > 0 }?.let { counted(it, "new chapter") } else tr("New episode").takeIf { p.newEpisode }
    return (if (p.caughtUp) listOf(tr("Caught up")) else if (t.read) lines + listOfNotNull(fresh) else listOfNotNull(fresh) + lines).joinToString("  ·  ")
}

/** [t]'s poster as nothing but its colours, filling [w] by [h]: drawn a few points wide and stretched, with no blur to pay for. */
@Composable
internal fun Colours(t: Title, w: Dp, h: Dp) = Box(Modifier.fillMaxSize().clipToBounds(), Alignment.Center) {
    val s = maxOf(w / 8.dp, h / 12.dp) * 1.1f
    Poster(t, 8.dp, 12.dp, Modifier.graphicsLayer { scaleX = s; scaleY = s }, radius = 0.dp, standIn = {})
}

/** The one button that matters on a page: ivory. */
@Composable
internal fun Ivory(text: String, icon: ImageVector?, modifier: Modifier = Modifier, /** On a picture, dark in a light app too. */ over: Boolean = false, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val dark = Ink.light && !over; val ground = if (dark) Ink.ivory else ON_ART; val ink = if (dark) Ink.base else ART_INK
    Row(modifier.pressable(22.dp, onLong = onLong, onClick = onClick).background(ground, RoundedCornerShape(22.dp)).heightIn(min = 44.dp).padding(start = if (icon == null) 20.dp else 16.dp, end = 20.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        icon?.let { Icon(it, 17.dp, ink) }
        Txt(text, LocalType.current.label.copy(color = ink, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

/** A goal's parts, each its words, how it goes and that in its colour: the week's, then the day to finish by. */
internal fun goalLines(g: Goal, left: Int, reads: Boolean, today: Long, /** The week named beside it already. */ short: Boolean = false): List<Triple<String, String, Color>> = buildList {
    val seen = g.seenIn(mondayOf(today)); val behind = goalBehind(g, today)
    if (g.perWeek > 0) add(Triple(if (short) (if (reads) tr("{1} of {2} chapters", seen, g.perWeek) else tr("{1} of {2} episodes", seen, g.perWeek)) else if (reads) tr("This week: {1} of {2} chapters", seen, g.perWeek) else tr("This week: {1} of {2} episodes", seen, g.perWeek),
        when { seen >= g.perWeek -> tr("Done for this week"); behind == 0 -> tr("On track"); else -> tr("{1} to catch up", behind) }, if (seen >= g.perWeek || behind == 0) Ink.pandan else Color(0xFFFF8A3D)))
    if (g.by > 0) {
        val days = (g.by - today).toInt()
        add(Triple(if (reads) tr("Read it all by {1}", dayText(g.by.toInt())) else tr("Watch it all by {1}", dayText(g.by.toInt())),
            when { left == 0 -> if (reads) tr("All read") else tr("All watched"); days < 0 -> tr("The day has passed, {1} left", counted(left, "title")); else -> tr("{1} left, {2} to go", counted(left, "title"), counted(days + 1, "day")) }, Ink.mute))
    }
}

/** A ring as far as [part] in [hue]. */
internal fun Modifier.goalRing(part: Float, hue: Color, thick: Dp) = drawBehind {
    val w = thick.toPx(); val tl = Offset(w / 2, w / 2); val sz = Size(size.width - w, size.height - w)
    drawArc(Ink.ivory.copy(alpha = .14f), 0f, 360f, false, tl, sz, style = Stroke(w))
    if (part > 0f) drawArc(hue, -90f, 360f * part, false, tl, sz, style = Stroke(w, cap = StrokeCap.Round))
}

/** A collection's goal in a line: a ring as far as the week is, what it is against, and how it goes. Pressed, it is changed. */
@Composable
internal fun GoalLine(nav: Nav, id: String, g: Goal, left: Int, reads: Boolean) {
    val type = LocalType.current; val today = LocalStore.current.thisDay()
    val seen = g.seenIn(mondayOf(today)); val lines = goalLines(g, left, reads, today)
    if (lines.isEmpty()) return
    val part = if (g.perWeek > 0) (seen.toFloat() / g.perWeek).coerceIn(0f, 1f) else null
    val hue = lines[0].third
    Row(Modifier.padding(start = EDGE - 4.dp, end = EDGE - 4.dp, top = 12.dp).fillMaxWidth().pressable(20.dp) { nav.goalFor = id }.background(Ink.raised, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (part != null) Box(Modifier.size(38.dp).goalRing(part, hue, 4.5.dp)) else Icon(Icons.clock, 22.dp, Ink.pandan)
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            for ((name, how, c) in lines) Column { Txt(name, type.label, maxLines = 2); Txt(how, type.small.copy(color = c), Modifier.padding(top = 2.dp), 2) }
        }
        Icon(Icons.forward, 15.dp, Ink.mute)
    }
}

/** An audiobook's queue: a line each, its cover whole, with a button that plays it. */
@Composable
private fun BookRows(nav: Nav, next: NextOf, rest: List<Title>, add: (() -> Unit)?) {
    val store = LocalStore.current; val type = LocalType.current
    Column(Modifier.padding(horizontal = EDGE).focusGroup()) {
        for (t in rest.take(BOOKS_MOST)) key(t.key) {
            val p = store.progress(t); val part = if (p != null && p.durationMs > 0) (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f
            Row(Modifier.fillMaxWidth().pressable(12.dp, onLong = { upNextSheet(nav, store, listOf(t), 0, next.remove?.takeIf { next.removable(t) }, next.open) }) { next.open?.invoke(t) ?: nav.push(Screen.DetailsOf(t)) }.padding(vertical = 7.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Poster(t, 46.dp, 69.dp, radius = 8.dp)
                Column(Modifier.weight(1f)) { Txt(t.name, type.label, maxLines = 2); Txt(nextLine(store, t, p, part, next.note), type.small, Modifier.padding(top = 2.dp), 1) }
                if (p != null && !p.caughtUp) RoundKey(BookIcons.headphones, tr("Listen")) { playNext(nav, store, t, next.open) }
            }
        }
        if (add != null) Row(Modifier.padding(top = 8.dp)) { Button(tr("Add titles"), Icons.plus, onClick = add) }
    }
}
/** How many audiobooks the queue shows: the rest behind See all. */
private const val BOOKS_MOST = 8

/** A round button at a line's end. */
@Composable
internal fun RoundKey(icon: ImageVector, tip: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.pressable(20.dp, onClick = onClick).semantics { contentDescription = tip }.size(40.dp).background(Ink.raised, CircleShape), Alignment.Center) { Icon(icon, 16.dp, Ink.ivory) }

/** The week on a phone: its days in a strip, today's lit, a dot under one that brings something; then those days, each with its episodes. A day pressed shows it alone, and again all of them. */
@Composable
private fun PhoneWeek(nav: Nav, days: List<Pair<Long, List<DueEpisode>>>, thisDay: Long, now: Long) {
    val store = LocalStore.current; val type = LocalType.current
    var only by remember(thisDay) { mutableStateOf<Long?>(null) }
    Row(Modifier.padding(horizontal = EDGE - 6.dp).fillMaxWidth().focusGroup()) {
        for ((day, dues) in days) {
            val today = day == thisDay; val lit = only == day || only == null && today
            Column(Modifier.weight(1f).then(if (dues.isNotEmpty()) Modifier.pressable(14.dp) { only = if (only == day) null else day } else Modifier)
                .background(if (lit) Ink.ivory.copy(alpha = .1f) else Color.Transparent, RoundedCornerShape(14.dp)).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Txt(dayWord(day), type.small.copy(fontSize = 11.sp, color = if (today) Ink.pandan else Ink.mute), maxLines = 1)
                Txt(today(day * DAY_MS)[2].toString(), type.row.copy(color = if (dues.isNotEmpty() || today) Ink.ivory else Ink.mute), Modifier.padding(top = 2.dp))
                Box(Modifier.padding(top = 5.dp).size(5.dp).background(if (dues.isNotEmpty()) Ink.pandan else Color.Transparent, CircleShape))
            }
        }
    }
    Column(Modifier.padding(horizontal = EDGE).focusGroup()) {
        for ((day, dues) in days) {
            if (dues.isEmpty() || only != null && only != day) continue
            Txt(if (day == thisDay) tr("Today") else tr("{1} {2}", dayWord(day), today(day * DAY_MS)[2]), type.small.copy(fontSize = 13.sp), Modifier.padding(top = 16.dp, bottom = 4.dp))
            for (d in dues) key(d.title.key) {
                val out = d.aired.out(now); val p = store.progress(d.title)
                Row(Modifier.fillMaxWidth().pressable(12.dp) { nav.push(Screen.DetailsOf(d.title)) }.padding(vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    WidePicture(d.title, p)
                    Column(Modifier.weight(1f)) {
                        Txt(d.title.name, type.label, maxLines = 2)
                        Txt(dueLine(d, now), type.small.copy(color = if (out) Ink.pandan else Ink.mute), Modifier.padding(top = 2.dp), 2)
                    }
                    if (out && p != null && !p.caughtUp) RoundKey(Icons.play, tr("Play")) { playNext(nav, store, d.title) }
                }
            }
        }
    }
}

/** A show's wide picture for a line of the week; its poster whole, over its own colours, where it has none. */
@Composable
internal fun WidePicture(t: Title, p: Progress?, w: Dp = 112.dp, h: Dp = 63.dp, radius: Dp = 12.dp) {
    val store = LocalStore.current; val private = store.space != null
    val art by produceState(p?.backdrop ?: store.known(t)?.background ?: if (private) null else store.explore.backdropKnown(t), t.key) {
        if (value == null && !private) value = try { store.explore.backdropFor(t, store.known(t)) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    }
    Box(Modifier.size(w, h).clip(RoundedCornerShape(radius)).background(Ink.raised), Alignment.Center) {
        Colours(t, w, h)
        val a = art
        if (a != null) coil3.compose.AsyncImage(a, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else { Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .4f))); Poster(t, (h - 6.dp) / 1.5f, h - 6.dp, radius = 5.dp) }
    }
}

/** Three covers fanned out: [ghosts], two titles' own, faint, and before them what the page is for. */
@Composable
internal fun Fan(icon: ImageVector, ghosts: List<Title>, modifier: Modifier = Modifier) =
        Box(modifier.size(250.dp, 178.dp), Alignment.Center) {
            for (i in 0..1) Box(Modifier.offset(x = if (i == 0) (-60).dp else 60.dp, y = 8.dp).rotate(if (i == 0) -9f else 9f).size(100.dp, 150.dp).background(Ink.raised, RoundedCornerShape(14.dp)).border(1.dp, Ink.ivory.copy(alpha = .08f), RoundedCornerShape(14.dp))) {
                ghosts.getOrNull(i)?.let { Poster(it, 100.dp, 150.dp, Modifier.graphicsLayer { alpha = .42f }, radius = 14.dp, standIn = {}) }
            }
            Box(Modifier.size(104.dp, 156.dp).background(Ink.panel, RoundedCornerShape(16.dp)).background(Ink.ivory.copy(alpha = .05f), RoundedCornerShape(16.dp)).border(1.dp, Ink.ivory.copy(alpha = .14f), RoundedCornerShape(16.dp)), Alignment.Center) { Icon(icon, 34.dp, Ink.pandan) }
        }

/** A page with nothing on it yet: three covers fanned out with what it is for on the first ([ghosts], two titles' own behind it), a line on what comes here, and its [buttons]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyPage(icon: ImageVector, name: String, about: String, ghosts: List<Title>, buttons: @Composable FlowRowScope.() -> Unit) {
    if (LocalWide.current) return EmptyWide(icon, name, about, ghosts, buttons = buttons)
    val type = LocalType.current
    Column(Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Fan(icon, ghosts)

        Txt(name, type.title.copy(fontSize = 23.sp, lineHeight = 27.sp, textAlign = TextAlign.Center), Modifier.padding(top = 14.dp), 3)
        Txt(about, type.body.copy(textAlign = TextAlign.Center), Modifier.padding(top = 6.dp).widthIn(max = 320.dp), 5)
        FlowRow(Modifier.padding(top = 18.dp).focusGroup(), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(10.dp), content = buttons)
    }
}

/** The Library with nothing saved in it, of [kind] or at all: what it is for, the way to find something or bring a list, and what is popular now, saved by its plus. */
@Composable
internal fun LibraryNothing(nav: Nav, kind: Media?) {
    val store = LocalStore.current
    var popular by remember(kind) { mutableStateOf<List<Title>>(emptyList()) }
    LaunchedEffect(kind) {
        popular = try { when (kind) {
            null, Media.Films -> store.explore.popular(null)
            Media.Anime -> store.explore.popular(FILL_ANIME)
            Media.Manga, Media.Novels -> store.explore.popularReads(kind.exploring!!)
            else -> emptyList()
        } } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
    }
    PhoneScroll(nav) {
        EmptyPage(Icons.library, tr("Your list starts here"), when (kind) {
            null, Media.Films -> tr("Save a film or show and it waits here, with its new episodes.")
            Media.Anime -> tr("Save an anime and it waits here, with its new episodes.")
            Media.Shorts -> tr("Save a short drama and it waits here.")
            Media.Manga -> tr("Save a manga and it waits here, with its new chapters.")
            Media.Novels -> tr("Save a novel and it waits here, with its new chapters.")
            Media.Audiobooks -> tr("Save an audiobook and it waits here, at the minute you left it.")
            else -> tr("Titles you save show up here.")
        }, popular) {
            Ivory(tr("Find something"), Icons.search, Modifier.focusRequester(nav.entry)) { findSomething(nav) }
            Button(tr("Import a list")) { store.pickText { store.importList(null, it, kind?.takeIf { k -> k == Media.Manga || k == Media.Novels }) } }
            if ((kind == null || kind == Media.Novels) && store.ownBooks.can) Button(tr("Import EPUB books")) { importBooks(store) }
        }
        if (popular.isNotEmpty()) PlusRow(nav, tr("Popular now"), tr("My list"), popular, { findSomething(nav) }) { store.toggleSaved(it) }
    }
}

/** A collection with nothing in it ([from]: what is saved elsewhere, put in by its plus). */
@Composable
internal fun CollectionNothing(nav: Nav, c: OwnList, from: List<Title>, fill: () -> Unit) {
    val store = LocalStore.current
    PhoneScroll(nav) {
        EmptyPage(Icons.plus, tr("{1} is empty", c.label), tr("Pick from what you saved, or let it fill itself from a list."), from) {
            Ivory(tr("Add titles"), Icons.plus, Modifier.focusRequester(nav.entry)) { nav.addingTo = c.id }
            Button(tr("Fill it"), Icons.sparkle, onClick = fill)
        }
        if (from.isNotEmpty()) PlusRow(nav, tr("From your list"), c.label, from, { nav.addingTo = c.id }) { store.toggleIn(c.id, it) }
    }
}

@Composable
internal fun PhoneScroll(nav: Nav, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().then(if (LocalWide.current && libraryPart(nav) == LibraryPart.Mine) Modifier.upToShelves(nav) else Modifier).scrollsDown().padding(bottom = if (LocalStore.current.platform.isTv) 24.dp else 120.dp), content = content)

/** Scrolled as one. */
@Composable
internal fun Modifier.scrollsDown() = verticalScroll(rememberScrollState())

/** Posters each with a plus that takes it in ([put]); pressed elsewhere, its page. */
@Composable
private fun PlusRow(nav: Nav, name: String, into: String, titles: List<Title>, see: () -> Unit, put: (Title) -> Unit) {
    val type = LocalType.current; val r = LocalStore.current.prefs.corners.dp.dp; val wide = LocalWide.current; val edge = if (wide) WIDE_EDGE else EDGE
    // With a remote, OK takes it in and holding opens its page: a plus of its own on the poster would be a hard one to come to.
    val tv = LocalStore.current.platform.isTv; val w = if (tv) minOf(cardWidth(true), 112.dp) else if (wide) minOf(cardWidth(true), 150.dp) else cardWidth(true)
    Heading(name, null, edge, Modifier.padding(top = if (wide) 18.dp else 30.dp), see = see)
    Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = edge, vertical = if (wide) 6.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(titles.take(20), key = { it.key }) { t ->
            Column(Modifier.width(w).pressable(r, onLong = if (tv) ({ nav.push(Screen.DetailsOf(t)) }) else null) { if (tv) put(t) else nav.push(Screen.DetailsOf(t)) }) {
                Box { WholePoster(t, w, w * 1.5f, r)
                    Box(Modifier.align(Alignment.BottomEnd).padding(6.dp).then(if (tv) Modifier else Modifier.pressable(17.dp) { put(t) }).semantics { contentDescription = tr("Add to {1}", into) }.size(34.dp).background(Color.Black.copy(alpha = .66f), CircleShape), Alignment.Center) { Icon(Icons.plus, 16.dp, Color.White) } }
                Txt(t.name, type.small.copy(color = Ink.ivory), Modifier.padding(top = 8.dp), 1)
                t.year?.let { Txt(it.toString(), type.small, Modifier.padding(top = 1.dp)) }
            }
        }
    } }
}
