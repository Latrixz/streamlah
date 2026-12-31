package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The calendar (the Library's This week, then Month): when the episodes of the person's shows come out, a month at a time, each day
 * wearing its show's picture, the day chosen in full beside it or under it. Their shows are what they saved, what a tracker lists and
 * what they watched in the last [WATCHED_DAYS] days ([watchedLately]), but those they hid. The dates are [Store.airing]'s (Airing.kt).
 */

/** A show watched within so many days is in the calendar though it is saved nowhere; later it goes by itself. */
const val WATCHED_DAYS = 90
/** How many days past today a phone's week goes on, scrolled sideways. */
internal const val WEEKS_ON = 27L

/** A show's mark in [Orders.offCalendar]: of its name as lists are matched by, so it is hidden whichever source it is from; not the name itself. */
fun calendarMark(t: Title) = sha256("calendar:" + plainName(t.name)).take(16)
fun Store.offCalendar(t: Title) = prefs.orders.offCalendar.let { it.isNotEmpty() && calendarMark(t) in it }
fun Store.setOffCalendar(t: Title, off: Boolean) { val m = calendarMark(t); setPrefs { p -> p.copy(orders = p.orders.copy(offCalendar = p.orders.offCalendar.let { if (off) it + m else it - m })) } }

/** The shows watched in the last [WATCHED_DAYS] days, the latest first. */
fun Store.watchedLately(): List<Title> { val since = platform.now() - WATCHED_DAYS * DAY_MS; return saved.history.filter { it.at >= since && airs(it.title) && it.title.source != TRACKED && !it.title.ownBook }.map { it.title } }
@Composable
internal fun rememberLately(): List<Title> { val store = LocalStore.current; val l = remember(store.saved.history) { store.watchedLately().sortedBy { it.key } }; return remember(l) { l } }
/** [titles], then those of [watched] whose names aren't among them. */
internal fun withWatched(titles: List<Title>, watched: List<Title>): List<Title> {
    if (watched.isEmpty()) return titles
    val names = titles.mapTo(HashSet()) { plainName(it.name) }
    return titles + watched.filter { names.add(plainName(it.name)) }
}
/** The category a planner is of ("$MY_PLAN:Anime"); null for All's, a collection's or a tracker's. */
internal fun planMedia(id: String): Media? = id.substringAfter("$MY_PLAN:", "").takeIf { it.isNotEmpty() }?.let { Media.of(it) }
internal fun Store.kindOf(t: Title) = prefs.mediaOfTitleAlways(t, source(t.source))

/** What the calendar is of: the person's shows ([theirs]) and the films they saved that come out about now, of [media] or all. */
internal fun Store.calendarTitles(media: Media?, hidden: Boolean = false): List<Title> {
    val today = dayNow(platform.now())
    val shows = theirs(hidden).map { it.title }
    val names = shows.mapTo(HashSet()) { plainName(it.name) }
    val films = (libraryAll(this) + trackers.lists.all.values.flatMap { l -> l.filter { !it.manga }.map { it.title } })
        .filter { filmNear(it, today) && it.source != TRACKED && opensHere(it) && names.add(plainName(it.name)) && (hidden || !offCalendar(it)) }
    return (shows + films).let { l -> if (media == null) l else l.filter { kindOf(it) == media } }
}

/** A month as the calendar draws it: its first day, how many it has, and the days shown, whole weeks from a Monday. */
@Immutable internal class MonthOf(val year: Int, val month: Int) {
    val first = epochDay(year, month, 1).toLong()
    val last = (if (month == 12) epochDay(year + 1, 1, 1) else epochDay(year, month + 1, 1)).toLong() - 1
    val from = mondayOf(first)
    val to = mondayOf(last) + 6
    val weeks = ((to - from + 1) / 7).toInt()
}
/** The month [on] months from [today]'s. */
internal fun monthFrom(today: Long, on: Int): MonthOf { val (y, m) = today(today * DAY_MS); val n = y * 12 + (m - 1) + on; return MonthOf(n.floorDiv(12), n.mod(12) + 1) }

/** Which of a day's [dues] gives it its picture: a film, else the show with the fewest days in the month ([days]), so a daily one doesn't fill it. */
internal fun dayFace(dues: List<DueEpisode>, days: Map<String, Int>): DueEpisode? = dues.minWithOrNull(compareBy({ !it.title.isFilm }, { days[it.title.key] ?: 0 }, { it.aired.at }))

/** What a show has still to come of the season shown ([season], null where it has none), of what its source hasn't listed. */
internal fun Store.toCome(t: Title, listed: List<Episode>, season: Int?): List<Aired> {
    val eps = airing[t.key]?.eps ?: return emptyList(); val now = platform.now()
    val last = listed.mapNotNull { it.number }.maxOrNull() ?: 0
    return eps.filter { !it.out(now) && it.episode != FILM_DAY && (season == null || it.season == null || it.season == season) && !(it.episode <= last && (season != null || it.season == null)) }.sortedBy { it.at }
}

/** A line of a day: its picture, name and what comes, with Play where one is out to go on with. Held, what else there is ([dueMenu]). */
@Composable
internal fun DueLine(nav: Nav, d: DueEpisode, now: Long, modifier: Modifier = Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val out = d.aired.out(now); val p = store.progress(d.title); val from = "due ${d.aired.day} " + d.title.key
    Row(modifier.fillMaxWidth().leftFrom(nav, from).pressable(12.dp, onLong = { dueMenu(store, nav, d, now) }) { nav.leftFrom = from; nav.push(Screen.DetailsOf(d.title)) }.padding(vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        WidePicture(d.title, p)
        Column(Modifier.weight(1f)) {
            Txt(d.title.name, type.label, maxLines = 2)
            Txt(dueLine(d, now), type.small.copy(color = if (out) Ink.pandan else Ink.mute), Modifier.padding(top = 2.dp), 2)
        }
        if (out && p != null && !p.caughtUp) RoundKey(Icons.play, tr("Play")) { playNext(nav, store, d.title) }
    }
}

/** What can be done with a show of the week or the calendar, held: on with it, its page, saved, or hidden from there. */
internal fun dueMenu(store: Store, nav: Nav, d: DueEpisode, now: Long) {
    val t = d.title; val p = store.progress(t); val goes = p != null && !p.caughtUp
    val where = p?.let { place(it.season?.takeIf { s -> s > 1 }, it.number) }
    nav.sheet = menuOf(t.name, dueLine(d, now) + " · " + dayDate(d.aired.day, dayNow(now)), listOf(
        if (goes) Doing(if (where != null) tr("Resume {1}", where) else tr("Resume"), Icons.play) { playNext(nav, store, t) } else null,
        Doing(tr("Details"), Icons.info) { nav.push(Screen.DetailsOf(t)) },
        Doing(tr("Save to"), Icons.library) { nav.saveTo = t },
        Doing(tr("Hide from the calendar"), Icons.viewOff, 2, note = tr("You can show it again from its page")) { store.setOffCalendar(t, true) }), main = true, art = posterArt(t))
}

/** The days a phone's week is scrolled through ([phoneWeek]): the one under the strip is lit in it, and one pressed there is gone to. */
internal class WeekScroll(val list: LazyListState, private val go: (suspend () -> Unit) -> Unit, private val still: () -> Boolean, private val slack: Int) {
    private var picked by mutableStateOf<Long?>(null)
    /** Where the list came to rest for [picked]: a last day can't come up to the strip, and is lit all the same till the list is moved. */
    private var rest by mutableStateOf<Pair<Int, Int>?>(null)
    private var going by mutableStateOf(false)
    private val at get() = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
    private val strip get() = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == WEEK_STRIP }
    /** Whether days have gone in under the strip. */
    val under by derivedStateOf { strip?.let { s -> list.layoutInfo.visibleItemsInfo.any { it.index > s.index && it.offset < s.offset + s.size } } == true }
    /** The day under the strip; null while the strip is still on its way up: today's then. */
    val day: Long? by derivedStateOf {
        if (picked != null && (going || at == rest)) picked
        else strip?.takeIf { under }?.let { s -> list.layoutInfo.visibleItemsInfo.firstOrNull { it.index > s.index && it.offset + it.size > s.offset + s.size + slack }?.key as? Long }
    }
    /** To the [n]th day of those with something, [day]. */
    fun to(day: Long, n: Int) { val s = strip ?: return; go {
        picked = day; going = true
        try { if (still()) list.scrollToItem(s.index + 1 + n, -s.size) else list.animateScrollToItem(s.index + 1 + n, -s.size) } finally { rest = at; going = false }
    } }
}
private const val WEEK_STRIP = " week days"

@Composable
internal fun rememberWeekScroll(list: LazyListState): WeekScroll {
    val store = LocalStore.current; val scope = rememberCoroutineScope(); val slack = with(LocalDensity.current) { 14.dp.roundToPx() }
    return remember(list) { WeekScroll(list, { work -> scope.launch { work() } }, { store.light }, slack) }
}

/**
 * A phone's week and the three after it, in the page's own list: a strip of days that stays at the top, and under it every day that brings
 * something, one after another. Scrolled down, the strip goes along to the day come to; a day pressed in the strip is gone to.
 */
internal fun LazyListScope.phoneWeek(nav: Nav, scroll: WeekScroll, days: List<Pair<Long, List<DueEpisode>>>, thisDay: Long, now: Long) {
    val with = days.filter { it.second.isNotEmpty() }
    stickyHeader(key = WEEK_STRIP) { WeekStrip(scroll, days, with.map { it.first }, thisDay) }
    items(with, key = { it.first }) { (day, dues) ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).focusGroup()) {
            Txt(if (day == thisDay) tr("Today") else tr("{1} {2}", dayWord(day), today(day * DAY_MS)[2]), LocalType.current.small.copy(fontSize = 13.sp), Modifier.padding(top = 16.dp, bottom = 4.dp))
            for (d in dues) key(d.title.key) { DueLine(nav, d, now) }
        }
    }
}

@Composable
private fun WeekStrip(scroll: WeekScroll, days: List<Pair<Long, List<DueEpisode>>>, with: List<Long>, thisDay: Long) {
    val type = LocalType.current; val store = LocalStore.current; val on = scroll.day ?: thisDay
    BoxWithConstraints(Modifier.fillMaxWidth().then(if (scroll.under) Modifier.groundHere() else Modifier)) {
        val drag = rememberLazyListState(); val w = (maxWidth - 28.dp) / 6.6f
        // Along to the day come to, with the one before it still seen.
        LaunchedEffect(on) { val n = (days.indexOfFirst { it.first == on } - 1).coerceAtLeast(0); if (store.light) drag.scrollToItem(n) else drag.animateScrollToItem(n) }
        LazyRow(Modifier.fillMaxWidth().mouseDrags(drag).focusGroup(), drag, contentPadding = PaddingValues(horizontal = 14.dp)) {
            items(days, key = { it.first }) { (day, dues) ->
                val today = day == thisDay
                Column(Modifier.width(w).semantics { selected = on == day }.then(if (dues.isNotEmpty()) Modifier.pressable(14.dp) { scroll.to(day, with.indexOf(day)) } else Modifier)
                    .background(if (on == day) Ink.ivory.copy(alpha = .1f) else Color.Transparent, RoundedCornerShape(14.dp)).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Txt(dayWord(day), type.small.copy(fontSize = 11.sp, color = if (today) Ink.pandan else Ink.mute), maxLines = 1)
                    Txt(today(day * DAY_MS)[2].toString(), type.row.copy(color = if (dues.isNotEmpty() || today) Ink.ivory else Ink.mute), Modifier.padding(top = 2.dp))
                    Box(Modifier.padding(top = 5.dp).size(5.dp).background(if (dues.isNotEmpty()) Ink.pandan else Color.Transparent, CircleShape))
                }
            }
        }
    }
}

/** The week of what is watched, for someone who has saved nothing: nothing in it where none of that has an episode near. */
internal class Watched(val days: List<Pair<Long, List<DueEpisode>>>, val thisDay: Long, val now: Long) { val any = days.any { it.second.isNotEmpty() } }
@Composable
internal fun rememberWatchedWeek(kind: Media?): Watched {
    val store = LocalStore.current; val lately = rememberLately(); val off = store.prefs.orders.offCalendar; val wide = LocalWide.current
    val shows = remember(lately, off, kind) { withWatched(emptyList(), lately.filter { !store.offCalendar(it) && (kind == null || store.kindOf(it) == kind) }) }
    LaunchedEffect(shows.size) { if (shows.isNotEmpty()) store.airingSoon(shows) }
    val now = rememberMinute(); val thisDay = dayNow(now)
    val days = remember(shows, store.airing, thisDay) { week(shows, store.airing, thisDay - 1, thisDay + if (wide) 5 else WEEKS_ON) }
    return remember(days, now) { Watched(days, thisDay, now) }
}
/** On a wide screen, under the Library's invitation to save. */
@Composable
internal fun WideWatchedWeek(nav: Nav, kind: Media?, w: Watched) {
    if (!w.any) return
    val store = LocalStore.current
    val inWeek = remember { FocusRequester() }
    WideHeading(tr("This week"), { nav.push(Screen.Calendar(kind)) }, tr("Month"), below = inWeek) {}
    BoxWithConstraints(Modifier.focusRequester(inWeek).focusGroup()) { if (!store.platform.isTv && maxWidth >= 860.dp) WeekAcross(nav, w.days, w.thisDay, w.now) else WeekCards(nav, w.days, w.thisDay, w.now, if (store.platform.isTv) (maxWidth - WIDE_EDGE * 2 - 56.dp) / 5 else 168.dp) }
}

/** What is still to come of a show, under its episodes: quieter, each with its day; pressed, that day in the calendar. */
@Composable
internal fun StillToCome(t: Title, eps: List<Aired>, stand: String?, edge: Dp, columns: Int, pictures: Boolean, open: (Long) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val today = dayNow(store.platform.now())
    Column(Modifier.padding(start = edge, end = edge, top = 18.dp, bottom = 10.dp)) {
        Txt(tr("Still to come"), type.row, Modifier.padding(bottom = 8.dp))
        eps.take(6).chunked(columns.coerceIn(1, 3)).forEach { line -> Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), Arrangement.spacedBy(10.dp)) {
            for (e in line) Row(Modifier.weight(1f).pressable(14.dp) { open(e.day) }.background(Ink.raisedAt(.6f), RoundedCornerShape(14.dp)).padding(start = if (pictures) 6.dp else 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp).heightIn(min = 44.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                if (pictures) Box(Modifier.alpha(.7f)) { EpisodePicture(t, null, 104.dp, stand, out = false) }
                Column(Modifier.weight(1f)) {
                    Txt(tr("Episode {1}", e.episode), type.label.copy(color = Ink.ivory.copy(alpha = .75f)), maxLines = 1)
                    val n = e.day - today
                    val time = if (e.timed) (e.at + zoneOffsetMs(e.at)).mod(DAY_MS) / 60_000L else null
                    Txt(listOfNotNull(if (n in 0..1) dayDate(e.day, today) else dayText(e.day.toInt()), if (n in 0..1) time?.let(::dayTime) else tr("In {1} days", n)).joinToString(" · "), type.small, Modifier.padding(top = 1.dp), 2)
                }
            }
            repeat(columns.coerceIn(1, 3) - line.size) { Spacer(Modifier.weight(1f)) }
        } }
    }
}

/** The calendar: a month of posters, the day chosen under it (a phone), or beside it with the days saying their show (wider). */
@Composable
fun CalendarScreen(s: Screen.Calendar, nav: Nav) {
    val store = LocalStore.current; val off = store.prefs.orders.offCalendar; val lately = rememberLately()
    val now = rememberMinute(); val thisDay = dayNow(now)
    val lists = store.trackers.lists.all
    val all = remember(store.saved.library, store.saved.collections, lists, lately, s.media, store.prefs.placed, thisDay) { store.calendarTitles(s.media, hidden = true) }
    val titles = remember(all, off) { all.filter { !store.offCalendar(it) } }
    // Those not asked today, a few at a time while the page is open.
    LaunchedEffect(titles.size) { try { while (store.refreshAiring(titles)) delay(8_000) } catch (e: CancellationException) { throw e } catch (_: Throwable) {} }
    // Opened on a day (an episode still to come): its month.
    LaunchedEffect(s) { if (!s.placed) { s.placed = true; s.day?.let { d -> val a = today(d * DAY_MS); val b = today(thisDay * DAY_MS); s.month = ((a[0] * 12 + a[1]) - (b[0] * 12 + b[1])).coerceIn(-1, 2) } } }
    val month = remember(thisDay, s.month) { monthFrom(thisDay, s.month) }
    val days = remember(titles, store.airing, month) { week(titles, store.airing, month.from, month.to) }
    val often = remember(days) { HashMap<String, Int>().also { m -> days.forEach { (_, l) -> l.forEach { d -> m[d.title.key] = (m[d.title.key] ?: 0) + 1 } } } }
    // The day chosen, else today; in another month, its first day that brings something.
    val chosen = s.day?.takeIf { it in month.from..month.to } ?: thisDay.takeIf { s.month == 0 } ?: days.firstOrNull { it.first in month.first..month.last && it.second.isNotEmpty() }?.first ?: month.first
    fun turn(by: Int) { val to = (s.month + by).coerceIn(-1, 2); if (to != s.month) { s.month = to; s.day = null } }
    val view = CalendarView(s, month, days, often, chosen, thisDay, now, all.size - titles.size, store.airingBusy, ::turn) { for (t in all) if (store.offCalendar(t)) store.setOffCalendar(t, false) }
    BoxWithConstraints(Modifier.fillMaxSize().ground().clearOfTop()) {
        if (LocalWide.current && maxWidth >= 760.dp && maxHeight >= 440.dp) WideCalendar(nav, view, maxWidth, maxHeight) else PhoneCalendar(nav, view, maxWidth)
    }
}

/** What the calendar shows, for either of its layouts. */
internal class CalendarView(val s: Screen.Calendar, val month: MonthOf, val days: List<Pair<Long, List<DueEpisode>>>, val often: Map<String, Int>, val chosen: Long, val thisDay: Long, val now: Long,
    /** How many are hidden. */ val hidden: Int, val busy: Boolean, val turn: (Int) -> Unit, val showHidden: () -> Unit) {
    val dues get() = days.firstOrNull { it.first == chosen }?.second.orEmpty()
}

/** January 2027, as a language heads a month with it: its own phrase each, as some say the month otherwise in a date. */
internal fun monthTitle(m: MonthOf) = when (m.month) {
    1 -> tr("January {1}", m.year); 2 -> tr("February {1}", m.year); 3 -> tr("March {1}", m.year); 4 -> tr("April {1}", m.year); 5 -> tr("May {1}", m.year); 6 -> tr("June {1}", m.year)
    7 -> tr("July {1}", m.year); 8 -> tr("August {1}", m.year); 9 -> tr("September {1}", m.year); 10 -> tr("October {1}", m.year); 11 -> tr("November {1}", m.year); else -> tr("December {1}", m.year)
}

/** The month's name, and the months before and after it. */
@Composable
private fun MonthTurner(v: CalendarView, modifier: Modifier = Modifier) = Row(modifier.focusGroup(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Txt(monthTitle(v.month), LocalType.current.row, Modifier.weight(1f, fill = false).padding(end = 6.dp), 1)
    if (v.s.month != 0) Box(Modifier.pressable(16.dp) { v.turn(-v.s.month) }.background(Ink.raised, RoundedCornerShape(16.dp)).height(32.dp).padding(horizontal = 12.dp), Alignment.Center) { Txt(tr("Today"), LocalType.current.small.copy(color = Ink.ivory), maxLines = 1) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Turn(if (rtl) Icons.forward else Icons.back, tr("Previous month"), v.s.month > -1) { v.turn(-1) }
    Turn(if (rtl) Icons.back else Icons.forward, tr("Next month"), v.s.month < 2) { v.turn(1) }
}
@Composable
private fun Turn(icon: androidx.compose.ui.graphics.vector.ImageVector, tip: String, on: Boolean, go: () -> Unit) =
    Box(Modifier.pressable(18.dp) { if (on) go() }.semantics { contentDescription = tip }.size(36.dp).background(Ink.raised, CircleShape), Alignment.Center) { Icon(icon, 15.dp, if (on) Ink.ivory else Ink.mute.copy(alpha = .5f)) }

@Composable
private fun WeekNames(gap: Dp) = Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), Arrangement.spacedBy(gap)) {
    for (i in 0..6) Txt(dayWord(4L + i), LocalType.current.small.copy(fontSize = 11.sp), Modifier.weight(1f).padding(start = 4.dp), 1)
}

/** A day of the month: its show's picture, its number, and how many more it has; with [words], the show and which episode. */
@Composable
private fun DayCell(v: CalendarView, day: Long, dues: List<DueEpisode>, w: Dp, h: Dp, words: Boolean, modifier: Modifier, choose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val r = if (words) 12.dp else 9.dp; val shape = RoundedCornerShape(r)
    val face = remember(dues, v.often) { dayFace(dues, v.often) }
    val lit = day == v.chosen; val isToday = day == v.thisDay; val inMonth = day in v.month.first..v.month.last
    val dim = if (day < v.thisDay && !lit) .4f else if (!inMonth && !lit) .55f else 1f
    val said = listOf(dayText(day.toInt()), counted(dues.size, "episode")).joinToString(", ")
    Box(modifier.pressable(r, onFocus = if (store.platform.isTv) ({ v.s.day = day }) else null, onClick = choose).semantics { contentDescription = said }.size(w, h).clip(shape).background(Ink.raisedAt(if (face == null) .55f else 1f))
        .then(if (lit) Modifier.border(2.dp, Ink.ivory, shape) else if (isToday) Modifier.border(2.dp, Ink.pandan, shape) else Modifier)) {
        if (face != null) {
            Box(Modifier.fillMaxSize().alpha(dim)) {
                if (words) WidePicture(face.title, store.progress(face.title), w, h, 0.dp) else Poster(face.title, w, h, radius = 0.dp)
                // Dark at the top for the number, and at the foot for the words.
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .6f), .42f to Color.Black.copy(alpha = .08f), .55f to Color.Black.copy(alpha = if (words) .25f else .08f), 1f to Color.Black.copy(alpha = if (words) .85f else .35f))))
            }
            if (words) Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp).alpha(dim.coerceAtLeast(.6f))) {
                Txt(face.title.name, type.small.copy(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold), maxLines = if (h > 96.dp) 2 else 1)
                Txt(if (face.title.isFilm) tr("Film") else place(face.aired.season?.takeIf { it > 1 }, face.aired.episode).orEmpty() + (face.until?.let { "–$it" } ?: ""), type.small.copy(color = Color.White.copy(alpha = .8f), fontSize = 11.sp), maxLines = 1)
            }
        }
        Txt(today(day * DAY_MS)[2].toString(), type.small.copy(color = if (face != null) Color.White else if (isToday) Ink.pandan else Ink.mute, fontSize = if (words) 14.sp else 12.sp, fontWeight = FontWeight.Bold), Modifier.align(Alignment.TopStart).padding(start = if (words) 9.dp else 6.dp, top = if (words) 6.dp else 3.dp).alpha(if (inMonth || face != null) 1f else .5f))
        if (dues.size > 1) Txt("+${dues.size - 1}", type.small.copy(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold), Modifier.align(if (words) Alignment.TopEnd else Alignment.BottomEnd).padding(if (words) 7.dp else 4.dp).background(Color.Black.copy(alpha = .72f), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 1.dp), 1)
    }
}

/** A day in words: Today, or Fri · 15 Jan 2027; under it what it brings. */
private fun dayHead(day: Long, thisDay: Long) = if (day == thisDay) tr("Today") else dayWord(day) + " · " + dayText(day.toInt())
private fun daySays(dues: List<DueEpisode>): String {
    val films = dues.count { it.title.isFilm }; val eps = dues.filter { !it.title.isFilm }.sumOf { d -> d.until?.let { it - d.aired.episode + 1 }?.coerceAtLeast(1) ?: 1 }
    return listOfNotNull(films.takeIf { it > 0 }?.let { counted(it, "film") }, eps.takeIf { it > 0 }?.let { counted(it, "episode") }).joinToString(" · ")
}
@Composable
private fun NothingDue(v: CalendarView, modifier: Modifier = Modifier) = Txt(if (v.busy && v.days.none { it.second.isNotEmpty() }) tr("Looking up the dates of your shows") else tr("Nothing of yours comes out this day"), LocalType.current.body, modifier, 3)
/** How many were hidden from it, and all of them back. */
@Composable
private fun HiddenLine(v: CalendarView, modifier: Modifier = Modifier) { if (v.hidden > 0) Box(modifier) { Button(tr("Show the hidden ones again ({1})", v.hidden), Icons.view, onClick = v.showHidden) } }

@Composable
private fun PhoneCalendar(nav: Nav, v: CalendarView, width: Dp) {
    val type = LocalType.current; val edge = 20.dp; val gap = 5.dp; val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val w = (width - edge * 2 - gap * 6) / 7; val h = (w * 1.4f).coerceAtMost(104.dp)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { BackKey(nav); Txt(tr("Calendar"), type.title, Modifier.weight(1f), 1) }
        val list = rememberLazyListState()
        Margins(14.dp, 60.dp) { LazyColumn(Modifier.fillMaxSize().scrollBar(list), list, contentPadding = PaddingValues(start = edge, end = edge, bottom = 60.dp)) {
            item(key = "month") { MonthTurner(v, Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp)) }
            // Swiped sideways, the month turns.
            item(key = "days") { Column(Modifier.focusGroup().pointerInput(rtl) { var went = 0f; detectHorizontalDragGestures(onDragStart = { went = 0f }, onDragEnd = { if (kotlin.math.abs(went) > 56.dp.toPx()) v.turn(if ((went < 0) != rtl) 1 else -1) }) { c, by -> c.consume(); went += by } }) {
                WeekNames(gap)
                v.days.chunked(7).forEach { line -> Row(Modifier.padding(bottom = gap), Arrangement.spacedBy(gap)) { for ((day, dues) in line) key(day) { DayCell(v, day, dues, w, h, false, Modifier) { v.s.day = day } } } }
            } }
            item(key = "head") { Row(Modifier.padding(top = 16.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Txt(dayHead(v.chosen, v.thisDay), type.label, maxLines = 1); Txt(daySays(v.dues), type.small, maxLines = 1) } }
            if (v.dues.isEmpty()) item(key = "none") { NothingDue(v, Modifier.padding(top = 4.dp)) }
            items(v.dues, key = { it.title.key }) { DueLine(nav, it, v.now) }
            item(key = "hidden") { HiddenLine(v, Modifier.padding(top = 18.dp)) }
        } }
    }
}

/** The month at the left, as tall as the window; the day chosen at the right. A remote goes from day to day, each showing beside it, and OK goes into it. */
@Composable
private fun WideCalendar(nav: Nav, v: CalendarView, width: Dp, height: Dp) {
    val store = LocalStore.current; val type = LocalType.current; val tv = store.platform.isTv; val edge = 28.dp; val gap = 8.dp
    val side = (width * .29f).coerceIn(250.dp, 400.dp); val room = width - edge * 2 - side - 40.dp
    val w = (room - gap * 6) / 7; val h = ((height - 150.dp - gap * (v.month.weeks - 1)) / v.month.weeks).coerceIn(62.dp, w * 1.15f)
    val at = remember { FocusRequester() }; val inDay = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { if (nav.leftFrom?.startsWith("due ") == true) { delay(60); if (runCatching { nav.leftAt.requestFocus() }.getOrDefault(false)) return@LaunchedEffect }; at.take() }
    // Fewer than fit (a low window): the month scrolls.
    Row(Modifier.fillMaxSize().padding(start = edge, end = edge, top = if (tv) 18.dp else 24.dp), Arrangement.spacedBy(40.dp)) {
        Column(Modifier.width(room).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { BackKey(nav); Txt(tr("Calendar"), type.title, Modifier.weight(1f), 1); MonthTurner(v) }
            WeekNames(gap)
            Column(Modifier.weight(1f).scrollsDown().focusGroup().padding(bottom = 18.dp), Arrangement.spacedBy(gap)) {
                v.days.chunked(7).forEach { line -> Row(horizontalArrangement = Arrangement.spacedBy(gap)) { for ((day, dues) in line) key(day) {
                    DayCell(v, day, dues, w, h, true, if (day == v.chosen) Modifier.focusRequester(at) else Modifier) { v.s.day = day; if (store.platform.keys && dues.isNotEmpty()) runCatching { inDay.requestFocus() } } } } }
            }
        }
        val list = rememberLazyListState(); LaunchedEffect(v.chosen) { list.scrollToItem(0) }
        LazyColumn(Modifier.width(side).fillMaxHeight().focusGroup().scrollBar(list), list, contentPadding = PaddingValues(top = 6.dp, bottom = 40.dp)) {
            item(key = "head") { Txt(dayHead(v.chosen, v.thisDay), type.row, maxLines = 1); Txt(daySays(v.dues), type.small, Modifier.padding(top = 3.dp, bottom = 14.dp), 1) }
            if (v.dues.isEmpty()) item(key = "none") { NothingDue(v) }
            val face = dayFace(v.dues, v.often)
            if (face != null) item(key = "face " + face.title.key) { DayFirst(nav, v, face, side, Modifier.focusRequester(inDay)) }
            items(v.dues.filter { it !== face }, key = { it.title.key }) { DueLine(nav, it, v.now) }
            item(key = "hidden") { HiddenLine(v, Modifier.padding(top = 22.dp)) }
        }
    }
}

/** The day's first at the side of a wide calendar: its picture large, what comes, and Play or its page. */
@Composable
private fun DayFirst(nav: Nav, v: CalendarView, d: DueEpisode, w: Dp, entry: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val p = store.progress(d.title); val out = d.aired.out(v.now)
    val from = "due ${d.aired.day} " + d.title.key
    fun open() { nav.leftFrom = from; nav.push(Screen.DetailsOf(d.title)) }
    Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
        Box(if (store.platform.isTv) Modifier else Modifier.pressable(16.dp, onLong = { dueMenu(store, nav, d, v.now) }) { open() }) { WidePicture(d.title, p, w, w * .5625f, 16.dp) }
        Txt(d.title.name, type.row, Modifier.padding(top = 11.dp), 2)
        Txt(dueLine(d, v.now), type.small.copy(color = if (out && !d.title.isFilm) Ink.pandan else Ink.mute), Modifier.padding(top = 3.dp), 2)
        val goes = p != null && !p.caughtUp
        Row(Modifier.padding(top = 12.dp).focusGroup(), Arrangement.spacedBy(10.dp)) {
            if (goes) Ivory(tr("Resume"), Icons.play, entry, onLong = { dueMenu(store, nav, d, v.now) }) { playNext(nav, store, d.title) }
            if (goes) Button(tr("Details"), modifier = Modifier.leftFrom(nav, from), onLong = { dueMenu(store, nav, d, v.now) }) { open() } else Ivory(tr("Details"), null, entry.leftFrom(nav, from), onLong = { dueMenu(store, nav, d, v.now) }) { open() }
        }
    }
}
