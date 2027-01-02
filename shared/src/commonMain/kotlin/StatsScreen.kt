package com.streamlah

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Music's Statistics: how long, what most and when, in a week, a month, a year or all of it (PlayStats.kt counts it from Plays.kt's boxes).
 * Cards to swipe on top, lit by their covers; the days; the top of each list; when in the day. Beside Music's side list on a computer, else
 * a page of its own. From it: every play ([StatsPlaysScreen]), the whole lists ([StatsTopScreen]), and what was listened to elsewhere ([StatsImportScreen]).
 */

/** Music's side list: Statistics shown beside it ([MusicStore.pane]). */
const val STATS_PANE = "stats"
/** What Statistics shows: the same on the pages opened from it, and on the way back to it. */
class StatsView { var span by mutableStateOf(StatSpan.Week); var back by mutableIntStateOf(0); var rank by mutableStateOf(Rank.Songs); var byTime by mutableStateOf(false)
    fun use(s: StatSpan) { if (s != span) { span = s; back = 0 } } }

/** The profile's listening, read as the page opens and as it changes; null until then. */
@Composable
private fun rememberHistory(): PlayHistory? {
    val store = LocalStore.current; var h by remember { mutableStateOf<PlayHistory?>(null) }
    LaunchedEffect(store.plays.version, store.profile.id) { val boxes = store.plays.of(store.profile.id); h = withContext(Dispatchers.Default) { PlayHistory(boxes) } }
    DisposableEffect(Unit) { onDispose { store.plays.put() } }
    return h
}
@Composable
private fun rememberListening(h: PlayHistory?, v: StatsView, today: Int): Listening? {
    var l by remember { mutableStateOf<Listening?>(null) }
    LaunchedEffect(h, v.span, v.back, today) { if (h != null) l = withContext(Dispatchers.Default) { h.listening(stretch(v.span, today, v.back), today) } }
    return l
}
/** How long was listened this week, for the line that opens Statistics; null until it is known. */
@Composable
internal fun rememberThisWeek(): Long? {
    val store = LocalStore.current
    return produceState<Long?>(null, store.plays.version, store.profile.id) { val b = store.plays.of(store.profile.id); value = withContext(Dispatchers.Default) { val h = PlayHistory(b.filterKeys { it != MUSICOLET_BOX }); val w = stretch(StatSpan.Week, localDay(store.platform.now())); (w.from..w.to).sumOf { h.heardOn(it) } } }.value
}
/** Where nothing of the profile's is counted or shown: a private space is open. */
internal fun statsHere(store: Store) = store.space == null
internal fun openStats(nav: Nav, store: Store) { store.music.stats.back = 0; nav.push(Screen.Stats()) }

/** A week, month or year as it is called. */
internal fun stretchName(s: StatStretch, back: Int): String = when (s.span) {
    StatSpan.Week -> if (back == 0) tr("This week") else tr("{1} to {2}", dayText(s.from), dayText(s.to))
    StatSpan.Month -> civil(s.from).let { (y, m, _) -> monthTitle(MonthOf(y, m)) }
    StatSpan.Year -> "${civil(s.from).first}"
    StatSpan.All -> tr("All time")
}
private fun moreText(l: Listening): String? = l.more?.let { m -> val t = howLong(kotlin.math.abs(m)); val up = m >= 0
    if (kotlin.math.abs(m) < 60_000L) null else when (l.of.span) {
        StatSpan.Week -> if (up) tr("{1} more than the week before", t) else tr("{1} less than the week before", t)
        StatSpan.Month -> if (up) tr("{1} more than the month before", t) else tr("{1} less than the month before", t)
        else -> if (up) tr("{1} more than the year before", t) else tr("{1} less than the year before", t) } }
/** A time that is partly reckoned says so. */
private fun timeOf(ms: Long, about: Boolean) = if (about) "≈ " + howLong(ms) else howLong(ms)

/** The page where there is no side list: a phone, a television. */
@Composable
fun StatsScreen(nav: Nav) = StatsPage(nav, pane = false)

@Composable
internal fun StatsPage(nav: Nav, pane: Boolean) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val tv = store.platform.isTv; val m = store.music; val v = m.stats
    val edge = if (tv) 40.dp else if (wide) 28.dp else 20.dp
    val today = localDay(store.platform.now()); val h = rememberHistory(); val l = rememberListening(h, v, today)
    val first = remember { FocusRequester() }; val list = rememberLazyListState()
    // Empty, then not (sync brought some, or an import): what had the focus is gone, and it comes in again.
    FirstFocus(first, h?.empty)
    // Beside the side list the pictures may be far: known once, they stay known.
    val light = l?.top?.get(Rank.Artists)?.firstOrNull()?.let { artOf(it, Rank.Artists) } ?: l?.top?.get(Rank.Songs)?.firstOrNull()?.art
    val lit = if (store.light) null else rememberAmbient(light?.let { Title("", it, "music", it) }, wide, light)
    val history = { nav.push(Screen.StatsPlays()) }; val import = { nav.push(Screen.StatsImport()) }
    BoxWithConstraints(Modifier.fillMaxSize().ground().then(if (lit != null) Modifier.ambient(lit) else Modifier)) {
        val room = maxWidth - edge * 2
        LazyColumn(Modifier.fillMaxSize().scrollBar(list), list, contentPadding = PaddingValues(bottom = 190.dp)) {
            item(key = "head") {
                Row(Modifier.fillMaxWidth().clearOfTop().padding(start = if (pane || tv) edge else 14.dp, end = (edge - 8.dp).coerceAtLeast(0.dp), top = if (pane) 22.dp else if (tv) 24.dp else 12.dp, bottom = 14.dp), Arrangement.spacedBy(if (wide) 10.dp else 4.dp), Alignment.CenterVertically) {
                    if (!pane && !tv) BackKey(nav, Modifier.padding(end = 8.dp))
                    Txt(tr("Statistics"), if (wide) type.hero.copy(fontSize = 34.sp, lineHeight = 38.sp) else type.title.copy(fontSize = 24.sp), Modifier.weight(1f))
                    if (wide) { Button(tr("Import"), Icons.download, onClick = import); if (h?.empty == false) Button(tr("History"), Icons.clock, onClick = history) }
                    else { Tap(Icons.download, said = tr("Import listening history"), tint = Ink.ivory, onClick = import); if (h?.empty == false) Tap(Icons.clock, said = tr("History"), tint = Ink.ivory, onClick = history) }
                }
            }
            if (h == null) { item(key = "busy") { Box(Modifier.fillMaxWidth().padding(60.dp), Alignment.Center) { Busy() } }; return@LazyColumn }
            if (h.empty) { item(key = "none") { NothingYet(edge, first, store.prefs.history, import) }; return@LazyColumn }
            item(key = "span") { Spans(v, h, today, edge, room, first) }
            if (l == null) return@LazyColumn
            if (l.empty) { item(key = "quiet") { Txt(tr("Nothing was played then"), type.body, Modifier.fillMaxWidth().padding(horizontal = edge, vertical = 46.dp), 2) }; return@LazyColumn }
            item(key = "cards") { Cards(l, v, h, edge, room, nav) }
            item(key = "figures") { Figures(l, h, today, Modifier.padding(horizontal = edge).padding(top = 14.dp)) }
            if (l.bars.any { it.ms > 0 }) item(key = "days") { Days(l, v, h, Modifier.padding(horizontal = edge).padding(top = 14.dp)) }
            val ranks = Rank.entries.filter { l.top[it].orEmpty().isNotEmpty() }
            if (wide && !tv && room >= 820.dp) item(key = "tops") { Row(Modifier.padding(horizontal = edge).padding(top = 10.dp), Arrangement.spacedBy(28.dp)) {
                for (r in ranks) Column(Modifier.weight(1f)) { HeadingWith(topName(r), 0.dp, tr("See all")) { v.rank = r; nav.push(Screen.StatsTop()) }
                    l.by(r, false).take(5).forEachIndexed { i, x -> RankLine(i + 1, x, r, null, false, l.by(r, false), nav, asks = true) } } } }
            else for (r in ranks) {
                item(key = "h" + r.name) { HeadingWith(topName(r), edge, tr("See all")) { v.rank = r; nav.push(Screen.StatsTop()) } }
                val some = l.by(r, false)
                if (r == Rank.Songs && !tv) itemsIndexed(some.take(5), key = { _, x -> "s" + x.key }) { i, x -> Box(Modifier.padding(horizontal = edge)) { RankLine(i + 1, x, r, null, false, some, nav, asks = true) } }
                else item(key = "t" + r.name) { LazyRow(contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(some.take(if (tv) 12 else 10), key = { _, x -> x.key }) { i, x -> val art = pictureOf(x, r, asks = i < 6)
                        Tile(x.name, playsText(x.plays), if (tv) 150.dp else if (wide) 136.dp else 112.dp, round = r == Rank.Artists, onLong = { rankMenu(store, nav, x, r, art) }, cover = { Art(x.name, art, it, round = r == Rank.Artists, radius = 12.dp) }) { openRanked(store, nav, x, r, some) } } } }
            }
            if (l.hour != null) item(key = "hours") { Hours(l, Modifier.padding(horizontal = edge).padding(top = 26.dp)) }
            if (store.plays.hasImported(store.profile.id)) item(key = "note") { Txt(tr("Imported history counts for your statistics, not for frames."), type.small.copy(color = Ink.mute, fontWeight = FontWeight.Normal), Modifier.padding(horizontal = edge).padding(top = 24.dp), 3) }
        }
    }
}
private fun topName(r: Rank) = when (r) { Rank.Artists -> tr("Your top artists"); Rank.Albums -> tr("Your top albums"); Rank.Songs -> tr("Your top songs") }
internal fun playsText(n: Int) = if (n == 1) tr("{1} play", 1) else tr("{1} plays", grouped(n))

/** Nothing counted yet: what is, and the way to bring in what was listened to before. */
@Composable
private fun NothingYet(edge: Dp, first: FocusRequester, kept: Boolean, import: () -> Unit) { val type = LocalType.current
    Column(Modifier.fillMaxWidth().padding(horizontal = edge, vertical = 30.dp).background(Ink.raised, RoundedCornerShape(22.dp)).padding(horizontal = 24.dp, vertical = 34.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Icon(MusicIcons.chart, 34.dp, Ink.pandan)
        Txt(if (kept) tr("Play something") else tr("History is off"), type.title.copy(fontSize = 21.sp, textAlign = TextAlign.Center), maxLines = 2)
        Txt(if (kept) tr("Songs are counted from now on, on all your devices together. One counts once half of it, or 4 minutes, has played.") else tr("Nothing is counted while it is off in Settings."), type.body.copy(textAlign = TextAlign.Center), Modifier.widthIn(max = 420.dp), 6)
        Button(tr("Import listening history"), Icons.download, Look.Primary, Modifier.padding(top = 8.dp).focusRequester(first), onClick = import)
    } }

/** Week, Month, Year or All time, and the ones before. */
@Composable
private fun Spans(v: StatsView, h: PlayHistory, today: Int, edge: Dp, room: Dp, first: FocusRequester) { val type = LocalType.current; val wide = LocalWide.current
    val pill: @Composable (Modifier) -> Unit = { x -> SlidingChoice(StatSpan.entries.map { it.label }, v.span.ordinal, x, height = 42.dp, fill = !wide, focus = first) { v.use(StatSpan.entries[it]) } }
    val far = remember(h, v.span, today) { h.back(v.span, today) }; val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val turn: @Composable (Modifier) -> Unit = { x -> if (v.span != StatSpan.All) Row(x, if (wide) Arrangement.spacedBy(10.dp) else Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Turn(if (rtl) Icons.forward else Icons.back, tr("Previous period"), v.back < far) { v.back++ }
        Txt(stretchName(stretch(v.span, today, v.back), v.back), type.label.copy(fontSize = 15.sp, textAlign = TextAlign.Center), maxLines = 1)
        Turn(if (rtl) Icons.back else Icons.forward, tr("Next period"), v.back > 0) { v.back-- }
    } }
    if (wide && room >= 640.dp) Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(22.dp), Alignment.CenterVertically) { pill(Modifier); turn(Modifier) }
    else Column(Modifier.padding(horizontal = edge)) { pill(Modifier.fillMaxWidth()); turn(Modifier.fillMaxWidth().padding(top = 8.dp)) }
}
@Composable
private fun Turn(icon: ImageVector, tip: String, on: Boolean, go: () -> Unit) =
    Box(Modifier.pressable(20.dp) { if (on) go() }.semantics { contentDescription = tip }.size(40.dp), Alignment.Center) { Icon(icon, 16.dp, if (on) Ink.ivory else Ink.mute.copy(alpha = .4f)) }

// The cards

/** One of the cards on top: one thing to be proud of, its cover melting into its own colour. */
private class Proud(val over: String, val name: String, val under: String, val foot: String?, val rank: Rank? = null, val of: Ranked? = null, val open: () -> Unit)

@Composable
private fun Cards(l: Listening, v: StatsView, h: PlayHistory, edge: Dp, room: Dp, nav: Nav) {
    val store = LocalStore.current; val wide = LocalWide.current; val called = stretchName(l.of, v.back)
    val cards = buildList {
        add(Proud(tr("Time listened"), timeOf(l.ms, l.about), moreText(l) ?: if (l.of.span == StatSpan.All || l.of.span == StatSpan.Year) h.first?.let { tr("Counted since {1}", dayText(it)) } ?: "" else "", called) { nav.push(Screen.StatsPlays()) })
        fun top(r: Rank, over: String) = l.top[r]?.firstOrNull()?.let { x -> add(Proud(over, x.name, if (r == Rank.Artists) playsText(x.plays) + " · " + howLong(x.ms) else listOfNotNull(x.by, playsText(x.plays)).joinToString(" · "), called, r, x) { openRanked(store, nav, x, r, l.by(r, false)) }) }
        top(Rank.Artists, tr("Top artist")); top(Rank.Songs, tr("Top song")); top(Rank.Albums, tr("Top album"))
        l.fresh.firstOrNull()?.let { x -> add(Proud(tr("New to you"), if (l.fresh.size == 1) x.name else tr("{1} new artists", l.fresh.size), if (l.fresh.size == 1) playsText(x.plays) else tr("Most played: {1}", x.name), called, Rank.Artists, x) { openRanked(store, nav, x, Rank.Artists, l.fresh) }) }
    }
    val w = if (wide) 330.dp else (room - if (cards.size > 1) 18.dp else 0.dp); val tall = if (wide) 196.dp else 204.dp
    val row = rememberLazyListState(); LaunchedEffect(l.of) { row.scrollToItem(0) }
    Column(Modifier.padding(top = 14.dp)) {
        LazyRow(state = row, contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(12.dp), flingBehavior = if (wide) androidx.compose.foundation.gestures.ScrollableDefaults.flingBehavior() else rememberSnapFlingBehavior(row, androidx.compose.foundation.gestures.snapping.SnapPosition.Start)) {
            itemsIndexed(cards, key = { i, _ -> i }) { _, c -> ProudCard(c, l, w, tall) }
        }
        if (!wide && cards.size > 1) { val on by remember(cards.size) { derivedStateOf { if (!row.canScrollForward && row.firstVisibleItemIndex > 0) cards.lastIndex else row.firstVisibleItemIndex + if (row.firstVisibleItemScrollOffset > 200) 1 else 0 } }
            Row(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp), Arrangement.spacedBy(6.dp)) { cards.indices.forEach { i -> Box(Modifier.size(if (i == on) 16.dp else 6.dp, 6.dp).background(if (i == on) Ink.pandan else Ink.mute.copy(alpha = .35f), CircleShape)) } } }
    }
}
@Composable
private fun ProudCard(c: Proud, l: Listening, w: Dp, tall: Dp) {
    val type = LocalType.current; val art = c.of?.let { pictureOf(it, c.rank!!, asks = true) }; val shape = RoundedCornerShape(22.dp); val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val own by rememberCoverColour(art); val plain = own == Ink.base
    val tone = if (c.rank == null) lerp(Ink.pandan, if (Ink.light) Color.White else Color.Black, if (Ink.light) .78f else .74f) else if (plain) Ink.raised.compositeOn(Ink.base) else own
    val deep = lerp(tone, if (Ink.light) Color.White else Color.Black, .32f)
    Box(Modifier.pressable(22.dp, onClick = c.open).size(w, tall).clip(shape).background(Brush.linearGradient(listOf(tone, deep))).border(1.dp, Ink.ivory.copy(alpha = .1f), shape)) {
        if (c.rank == null) { val line = lerp(tone, Ink.pandan, .5f); val most = l.bars.maxOfOrNull { it.ms } ?: 0
            if (most > 0) Box(Modifier.fillMaxSize().padding(bottom = 46.dp, top = 104.dp).drawBehind { bars(l.bars.map { it.ms }, most, { line }, rtl) }) }
        else if (art != null) Box(Modifier.align(Alignment.CenterEnd).size(tall)) {
            Art(c.name, art, tall, radius = 0.dp)
            Box(Modifier.fillMaxSize().drawBehind { val a = arrayOf(0f to tone, .25f to tone.copy(alpha = .86f), 1f to tone.copy(alpha = .05f)); drawRect(if (rtl) Brush.horizontalGradient(*a, startX = size.width, endX = 0f) else Brush.horizontalGradient(*a)) })
        }
        Column(Modifier.fillMaxHeight().width(if (c.rank == null) w else w * .68f).padding(18.dp)) {
            Txt(c.over, type.small.copy(color = Ink.ivory.copy(alpha = .8f), fontSize = 13.sp))
            val big = if (c.rank == null) 32.sp else if (c.name.length > 22) 19.sp else 24.sp
            Txt(c.name, type.title.copy(fontSize = big, lineHeight = big * 1.14f, color = Ink.ivory), Modifier.padding(top = 5.dp), if (c.rank == null) 1 else 3)
            if (c.under.isNotEmpty()) Txt(c.under, type.small.copy(color = Ink.ivory.copy(alpha = .86f), fontSize = 12.5.sp), Modifier.padding(top = 4.dp), if (c.rank == null) 1 else 2)
            Spacer(Modifier.weight(1f))
            c.foot?.let { Txt(it, type.small.copy(color = Ink.ivory.copy(alpha = .8f))) }
        }
    }
}
private fun Color.compositeOn(x: Color) = androidx.compose.ui.graphics.Color(red * alpha + x.red * (1 - alpha), green * alpha + x.green * (1 - alpha), blue * alpha + x.blue * (1 - alpha))

/** How many plays, songs and artists; what today has, and how many days in a row. */
@Composable
private fun Figures(l: Listening, h: PlayHistory, today: Int, modifier: Modifier) { val type = LocalType.current
    Column(modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)).padding(vertical = 14.dp)) {
        Row(Modifier.height(IntrinsicSize.Min)) { listOf(l.plays to tr("Plays"), l.songs to Rank.Songs.label, l.artists to Rank.Artists.label).forEachIndexed { i, (n, label) ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 4.dp).background(Ink.line))
            Column(Modifier.weight(1f).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) { Txt(grouped(n), type.title.copy(fontSize = 22.sp)); Txt(label, type.small, Modifier.padding(top = 2.dp)) }
        } }
        val now = h.heardOn(today); val run = h.run(today)
        val words = listOfNotNull(if (now >= 60_000L) tr("{1} today", howLong(now)) else null, if (run >= 2) tr("{1} days in a row", run) else null)
        if (words.isNotEmpty()) Txt(words.joinToString("  ·  "), type.small.copy(color = Ink.pandan, textAlign = TextAlign.Center), Modifier.fillMaxWidth().padding(top = 12.dp, start = 14.dp, end = 14.dp), 2)
    } }

// The charts

private fun androidx.compose.ui.graphics.drawscope.DrawScope.bars(all: List<Long>, most: Long, colour: (Int) -> Color, rtl: Boolean) {
    val step = size.width / all.size.coerceAtLeast(1); val w = (step * .68f).coerceAtMost(26.dp.toPx())
    all.forEachIndexed { i, ms -> if (ms > 0) { val high = (size.height * (ms.toFloat() / most)).coerceAtLeast(2.dp.toPx()); val at = if (rtl) all.lastIndex - i else i
        drawRoundRect(colour(i), Offset(at * step + (step - w) / 2, size.height - high), Size(w, high), CornerRadius(minOf(w / 2, 4.dp.toPx()))) } }
}
/** Bars with what the one pressed, under the mouse or chosen with a remote's Left and Right is, said above ([say]; null for none). */
@Composable
private fun Bars(all: List<Long>, label: (Int) -> String?, high: Dp, lines: Boolean, say: (Int?) -> String?) {
    val type = LocalType.current; var on by remember(all) { mutableStateOf<Int?>(null) }; var lit by remember { mutableStateOf(false) }
    val store = LocalStore.current; val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl; val most = (all.maxOrNull() ?: 0).coerceAtLeast(1)
    // A line at a round number of hours, or of minutes where it is less than one.
    val step = listOf(10L, 20, 30, 60, 120, 180, 360, 720, 1440, 2880, 7200, 14_400, 43_200).map { it * 60_000L }.firstOrNull { most / it <= 2 } ?: most
    val marks = if (!lines) emptyList() else (1..2).map { it * step }.filter { it <= most }
    fun at(x: Float, w: Float) = ((if (rtl) w - x else x) / w * all.size).toInt().takeIf { it in all.indices }
    val words = say(on)
    Column {
        if (words != null) Txt(words, type.small.copy(color = if (on != null) Ink.ivory else Ink.mute, fontWeight = FontWeight.Normal, fontSize = 13.sp), Modifier.padding(bottom = 10.dp), 2)
        Row {
            val keys = if (store.platform.keys) Modifier.onFocusChanged { lit = it.isFocused; if (!it.isFocused) on = null }.onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val by = when (e.key) { Key.DirectionLeft -> if (rtl) 1 else -1; Key.DirectionRight -> if (rtl) -1 else 1; else -> return@onKeyEvent false }
                val to = (on ?: if (by > 0) -1 else all.size) + by; if (to !in all.indices) false else { on = to; true }
            }.focusable() else Modifier
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth().height(high).then(keys).semantics { contentDescription = words.orEmpty() }
                    .pointerInput(all) { detectTapGestures { p -> on = at(p.x, size.width.toFloat()).let { if (it == on) null else it } } }
                    .pointerInput(all) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (e.changes.any { it.type != androidx.compose.ui.input.pointer.PointerType.Mouse }) continue
                        if (e.type == PointerEventType.Move || e.type == PointerEventType.Enter) on = at(e.changes.first().position.x, size.width.toFloat()) else if (e.type == PointerEventType.Exit) on = null } } }
                    .then(if (lit) Modifier.border(2.dp, Ink.pandan, RoundedCornerShape(8.dp)) else Modifier)
                    .drawBehind { for (x in marks) { val y = size.height * (1 - x.toFloat() / most); drawLine(Ink.line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx()) }
                        bars(all, most, { i -> if (on == null || on == i) Ink.pandan else Ink.pandan.copy(alpha = .4f) }, rtl)
                        drawLine(Ink.line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) })
                // Each word under the middle of its bar.
                androidx.compose.ui.layout.Layout({ all.indices.forEach { i -> label(i)?.let { Txt(it, type.small.copy(fontSize = 11.sp, fontWeight = FontWeight.Normal)) } } }, Modifier.fillMaxWidth().padding(top = 6.dp)) { ms, c ->
                    val which = all.indices.filter { label(it) != null }; val each = c.maxWidth.toFloat() / all.size; val ps = ms.map { it.measure(Constraints()) }
                    layout(c.maxWidth, ps.maxOfOrNull { it.height } ?: 0) { var end = Int.MIN_VALUE
                        ps.forEachIndexed { k, p -> val x = (each * (which[k] + .5f) - p.width / 2).toInt().coerceIn(0, (c.maxWidth - p.width).coerceAtLeast(0)); if (x > end) { p.placeRelative(x, 0); end = x + p.width + 6 } } }
                }
            }
            if (marks.isNotEmpty()) Box(Modifier.height(high).padding(start = 8.dp)) { for (x in marks) Txt(short(x), type.small.copy(fontSize = 11.sp, fontWeight = FontWeight.Normal), Modifier.offset(y = high * (1 - x.toFloat() / most) - 8.dp)) }
        }
    }
}
private fun short(ms: Long) = if (ms % 3_600_000L == 0L) tr("{1} h", grouped((ms / 3_600_000L).toInt())) else tr("{1} min", ms / 60_000L)

@Composable
private fun Days(l: Listening, v: StatsView, h: PlayHistory, modifier: Modifier) {
    val years = l.of.span == StatSpan.All && l.bars.size > 1 && l.bars[1].day - l.bars[0].day > 31; val byDay = l.of.span == StatSpan.Week || l.of.span == StatSpan.Month
    val wide = LocalWide.current
    fun named(b: StatBar) = if (byDay) dayWord(b.day.toLong()) + " · " + dayText(b.day) else civil(b.day).let { (y, m, _) -> if (years) "$y" else monthTitle(MonthOf(y, m)) }
    Column(modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)).padding(16.dp)) {
        Bars(l.bars.map { it.ms }, { i -> val b = l.bars[i]; val (y, m, d) = civil(b.day)
            when { l.of.span == StatSpan.Week -> dayWord(b.day.toLong()); byDay -> if (d % 7 == 1) "$d" else null; years -> "$y"; else -> if (l.bars.size <= 12 && wide || i % 3 == 0) tr(monthWords()[m - 1]) else null }
        }, if (v.span == StatSpan.Week) 110.dp else 124.dp, lines = true) { on ->
            if (on != null) named(l.bars[on]) + ": " + (if (l.bars[on].ms < 60_000L) tr("nothing") else howLong(l.bars[on].ms))
            else l.busiest?.let { tr("Most on {1}", named(it)) + ": " + howLong(it.ms) }
        }
    }
}
@Composable
private fun Hours(l: Listening, modifier: Modifier) { val type = LocalType.current
    Column(modifier.fillMaxWidth()) {
        Txt(tr("When you listen"), type.row.copy(fontSize = 19.sp), Modifier.padding(bottom = 10.dp))
        Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)).padding(16.dp)) {
            Bars(l.hours.toList(), { i -> if (i % 6 == 0) dayTime(i * 60L) else null }, 84.dp, lines = false) { on -> val i = on ?: l.hour ?: 0
                if (on != null) dayTime(i * 60L) + " – " + dayTime((i + 1) % 24 * 60L) + ": " + (if (l.hours[i] < 60_000L) tr("nothing") else howLong(l.hours[i])) else tr("Mostly around {1}", dayTime(i * 60L)) }
        }
    } }

// The lists

/** An artist's own picture where the person follows them, else what its songs have. */
@Composable
private fun artOf(x: Ranked, r: Rank): String? { val m = LocalStore.current.music
    return remember(x.key, x.art, m.saved.following) { (if (r == Rank.Artists) m.saved.following.firstOrNull { it.art != null && SongSort.plain(it.name) == x.key }?.art else null) ?: x.art } }
/** As [artOf]; with [asks], looked for where it has none (what was brought in by name alone), as a playing song's is. */
@Composable
private fun pictureOf(x: Ranked, r: Rank, asks: Boolean): String? {
    val store = LocalStore.current; val has = artOf(x, r)
    val found by produceState<String?>(null, x.key, has) { if (has == null && asks && x.song.a != null) value = runCatching { store.music.facts.fill(Song("stats:" + x.song.same, x.song.t, "stats", x.song.a, album = x.song.b))?.art }.getOrNull() }
    return has ?: found
}
/** The song itself, to play: as the person's lists have it, else as it was played; null where only its name is known. */
internal fun songOf(store: Store, p: PlaySong): Song? {
    val s = store.music.saved; val all = s.recent + s.liked + s.lists.flatMap { it.songs } + store.ownSongs.songs
    if (p.k.isNotEmpty()) return all.firstOrNull { it.key == p.k } ?: Song(p.k.substringAfter('|'), p.t, p.k.substringBefore('|'), p.a, album = p.b, art = p.p, ms = p.ms)
    val n = SongSort.plain(p.t); return all.firstOrNull { !it.live && SongSort.plain(it.title) == n && playSong(it).same == p.same }
}
private fun openRanked(store: Store, nav: Nav, x: Ranked, r: Rank, among: List<Ranked>) { val m = store.music; val s = songOf(store, x.song)
    when (r) {
        Rank.Artists -> m.openArtist(nav, (s ?: Song("", x.song.t, "stats", x.name)).let { if (m.artistOf(it)?.let(SongSort::plain) == x.key) it else it.copy(artist = x.name, artistId = null) })
        Rank.Albums -> m.openAlbumNamed(nav, x.name, x.by, s)
        Rank.Songs -> if (s == null) m.lookFor(nav, listOfNotNull(x.name, x.song.lead).joinToString(" ")) else { val from = among.indexOf(x).coerceAtLeast(0); m.player.play(listOf(s) + among.drop(from + 1).take(99).mapNotNull { if (it.song.k.isEmpty()) null else songOf(store, it.song) }, 0) }
    } }
private fun rankMenu(store: Store, nav: Nav, x: Ranked, r: Rank, art: String?) { val s = songOf(store, x.song)
    if (r == Rank.Songs && s != null) songSheet(store, nav, s)
    else nav.sheet = menuOf(x.name, listOfNotNull(x.by, playsText(x.plays) + " · " + howLong(x.ms)).joinToString(" · "), listOf(Doing(if (r == Rank.Songs) tr("Search for it") else tr("Open"), if (r == Rank.Songs) Icons.search else Icons.forward) { openRanked(store, nav, x, r, listOf(x)) }), main = true, art = { Art(x.name, art, 56.dp, round = r == Rank.Artists, radius = 10.dp) }) }

/** A line of a ranked list; with [most] (the first one's), how it stands against it as a bar beneath. */
@Composable
private fun RankLine(n: Int, x: Ranked, r: Rank, most: Long?, time: Boolean, among: List<Ranked>, nav: Nav, asks: Boolean = false, modifier: Modifier = Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val art = pictureOf(x, r, asks)
    Row(modifier.fillMaxWidth().pressable(12.dp, onLong = { rankMenu(store, nav, x, r, art) }) { openRanked(store, nav, x, r, among) }.padding(vertical = 7.dp, horizontal = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Txt("$n", type.label.copy(color = Ink.mute, textAlign = TextAlign.Center), Modifier.widthIn(min = 22.dp))
        Art(x.name, art, 48.dp, round = r == Rank.Artists, radius = 8.dp)
        Column(Modifier.weight(1f)) {
            Txt(x.name, type.label.copy(fontSize = 15.sp)); x.by?.let { Txt(it, type.small.copy(fontWeight = FontWeight.Normal), Modifier.padding(top = 2.dp)) }
            if (most != null && most > 0) Box(Modifier.padding(top = 6.dp).fillMaxWidth(((if (time) x.ms else x.plays.toLong()).toFloat() / most).coerceIn(.01f, 1f)).height(3.dp).background(Ink.pandan, CircleShape))
        }
        Txt(if (time) howLong(x.ms) else grouped(x.plays), type.label)
    }
}

/** The whole of a list: artists, albums or songs, by plays or by time. */
@Composable
fun StatsTopScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val tv = store.platform.isTv; val v = store.music.stats; val edge = if (tv) 40.dp else if (wide) 28.dp else 20.dp
    val today = localDay(store.platform.now()); val h = rememberHistory(); val l = rememberListening(h, v, today); val first = remember { FocusRequester() }; FirstFocus(first); val list = rememberLazyListState()
    LaunchedEffect(v.rank, v.byTime) { list.scrollToItem(0) }
    val all = remember(l, v.rank, v.byTime) { l?.by(v.rank, v.byTime).orEmpty() }; val most = all.firstOrNull()?.let { if (v.byTime) it.ms else it.plays.toLong() }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { val middle = centred(780.dp, edge)
        LazyColumn(Modifier.fillMaxSize().then(middle.modifier).scrollBar(list), list, contentPadding = PaddingValues(middle.side, 0.dp, middle.side, 190.dp)) {
            item(key = "head") { Column(Modifier.clearOfTop().padding(top = 18.dp, bottom = 10.dp)) {
                PageHead(tr("Most played"), nav, stretchName(stretch(v.span, today, v.back), v.back))
                val what: @Composable (Modifier) -> Unit = { x -> SlidingChoice(Rank.entries.map { it.label }, v.rank.ordinal, x, height = 42.dp, fill = !wide, focus = first) { v.rank = Rank.entries[it] } }
                val how: @Composable () -> Unit = { SlidingChoice(listOf(tr("By plays"), tr("By time")), if (v.byTime) 1 else 0, height = 36.dp, quiet = true) { v.byTime = it == 1 } }
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) { what(Modifier); how() } else { what(Modifier.fillMaxWidth()); Spacer(Modifier.height(10.dp)); how() }
            } }
            if (l == null) item(key = "busy") { Box(Modifier.fillMaxWidth().padding(50.dp), Alignment.Center) { Busy() } }
            else if (all.isEmpty()) item(key = "none") { Txt(tr("Nothing was played then"), type.body, Modifier.padding(vertical = 30.dp), 2) }
            itemsIndexed(all, key = { _, x -> v.rank.name + x.key }, contentType = { _, _ -> "line" }) { i, x -> RankLine(i + 1, x, v.rank, most, v.byTime, all, nav) }
        }
    }
}

/** Every play, the last first, each with its time; held, one is taken away. */
@Composable
fun StatsPlaysScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val tv = store.platform.isTv; val edge = if (tv) 40.dp else if (wide) 28.dp else 20.dp; val who = store.profile.id
    val today = localDay(store.platform.now()); val h = rememberHistory(); val first = remember { FocusRequester() }; FirstFocus(first, h?.plays?.isEmpty()); val list = rememberLazyListState()
    // A heading, or a play.
    val lines = remember(h) { buildList<Any> { var day = Int.MAX_VALUE; h?.plays?.asReversed()?.forEach { p -> if (p.day != day) { day = p.day; add(day) }; add(p) } } }
    // One removed with a remote: the focus goes to its neighbour, as its own line is gone.
    fun named(x: Any) = if (x is ToldPlay) "${x.box}@${x.play.at}|${x.song.k}|${x.song.t}" else x
    var gone by remember { mutableStateOf<Pair<Any, Any>?>(null) }; val near = remember { FocusRequester() }
    LaunchedEffect(lines) { gone?.let { (x, _) -> if (lines.none { named(it) == x }) { if (store.platform.keys) near.take(); gone = null } } }
    fun remove(x: ToldPlay) { val i = lines.indexOf(x); val by = lines.drop(i + 1).firstOrNull { it is ToldPlay } ?: lines.take(maxOf(i, 0)).lastOrNull { it is ToldPlay }; gone = by?.let { named(x) to named(it) }; store.scope.launch { store.plays.remove(who, x.box, x.play.at) } }
    fun clear() { val some = store.plays.hasImported(who)
        nav.sheet = Sheet(tr("Clear statistics?"), tr("They go from all your devices. The time listened on your profile and your frames stay."),
            listOfNotNull(tr("Keep it") to {}, if (some) tr("Clear only what was imported") to { store.scope.launch { store.plays.clear(who, true) }; Unit } else null, tr("Clear all statistics") to { store.scope.launch { store.plays.clear(who) }; Unit })) }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { val middle = centred(780.dp, edge)
        LazyColumn(Modifier.fillMaxSize().then(middle.modifier).scrollBar(list), list, contentPadding = PaddingValues(middle.side, 0.dp, middle.side, 190.dp)) {
            item(key = "head") { Row(Modifier.clearOfTop().padding(top = 18.dp), verticalAlignment = Alignment.Top) { PageHead(tr("History"), nav, tr("Every song you played. Hold one to remove it"), Modifier.weight(1f))
                if (h?.empty == false) Button(tr("Clear"), Icons.bin, Look.Danger, if (lines.isEmpty()) Modifier.focusRequester(first) else Modifier) { clear() } } }
            if (h == null) item(key = "busy") { Box(Modifier.fillMaxWidth().padding(50.dp), Alignment.Center) { Busy() } }
            if (h != null && h.undated.isNotEmpty()) item(key = "undated") { Txt(tr("{1} plays from Musicolet have no dates, so they aren't listed here.", grouped(h.undated.sumOf { it.plays })), type.small.copy(fontWeight = FontWeight.Normal), Modifier.padding(start = 4.dp, bottom = 8.dp), 3) }
            if (h != null && h.plays.isEmpty() && h.undated.isEmpty()) item(key = "none") { Txt(tr("Play something"), type.body, Modifier.padding(vertical = 30.dp), 2) }
            items(lines, key = { named(it) }, contentType = { if (it is ToldPlay) "play" else "day" }) { x ->
                if (x is ToldPlay) { val s = x.song; fun ask() { val song = songOf(store, s)
                        nav.sheet = menuOf(s.t, listOfNotNull(s.a, clockText(x.play.at * 1000)).joinToString(" · "), listOf(
                            if (song != null) Doing(tr("Play"), Icons.play) { store.music.player.play(listOf(song), 0) } else Doing(tr("Search for it"), Icons.search) { store.music.lookFor(nav, listOfNotNull(s.t, s.lead).joinToString(" ")) },
                            Doing(tr("Remove from statistics"), Icons.bin, danger = true) { remove(x) }), main = true, art = { Art(s.t, s.p, 56.dp, radius = 10.dp) }) }
                    // A remote comes in on the newest, not on Clear.
                    Row(Modifier.fillMaxWidth().then(if (x === lines.getOrNull(1)) Modifier.focusRequester(first) else Modifier).then(if (gone?.second == named(x)) Modifier.focusRequester(near) else Modifier).pressable(12.dp, onLong = { ask() }) { if (store.platform.hasWindow || tv) ask() else songOf(store, s)?.let { store.music.player.play(listOf(it), 0) } ?: ask() }.padding(vertical = 7.dp, horizontal = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Art(s.t, s.p, 46.dp, radius = 8.dp)
                        Column(Modifier.weight(1f)) { Txt(s.t, type.label.copy(fontSize = 15.sp)); s.a?.let { Txt(it, type.small.copy(fontWeight = FontWeight.Normal), Modifier.padding(top = 2.dp)) } }
                        Txt(clockText(x.play.at * 1000), type.small)
                    }
                } else Txt(when (val d = x as Int) { today -> tr("Today"); today - 1 -> tr("Yesterday"); else -> dayText(d) }, type.row.copy(fontSize = 17.sp), Modifier.padding(start = 6.dp, top = 20.dp, bottom = 6.dp))
            }
        }
    }
}

/** What was listened to in another app, brought in: Musicolet's list from a file, ListenBrainz's by a name. */
@Composable
fun StatsImportScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val edge = if (store.platform.isTv) 40.dp else if (LocalWide.current) 28.dp else 20.dp; val from = store.playsImport
    val first = remember { FocusRequester() }; FirstFocus(first); val name = rememberTextFieldState(); val token = rememberTextFieldState(); val list = rememberLazyListState(); val going = from.going
    DisposableEffect(Unit) { onDispose { from.forget() } }
    // Another name: what was said of the last one goes, and so does its token.
    LaunchedEffect(Unit) { androidx.compose.runtime.snapshotFlow { name.text.toString() }.collect { if (it.isNotEmpty() && (from.wantsToken || from.wrong)) { from.forget(); token.edit { replace(0, length, "") } } } }
    val card: @Composable (ImageVector, String, String, String, @Composable () -> Unit) -> Unit = { icon, title, tag, about, act ->
        // Outlined, not raised: its field and its button are what is raised on it.
        Column(Modifier.fillMaxWidth().border(1.dp, Ink.line, RoundedCornerShape(20.dp)).padding(18.dp), Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(44.dp).background(Ink.pandan.copy(alpha = .14f), RoundedCornerShape(12.dp)), Alignment.Center) { Icon(icon, 20.dp, Ink.pandan) }
                Column(Modifier.weight(1f)) { Txt(title, type.row); Txt(tag, type.small.copy(color = Ink.pandan), Modifier.padding(top = 2.dp), 2); Txt(about, type.body, Modifier.padding(top = 6.dp), 6) }
            }
            act()
        }
    }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { val middle = centred(680.dp, edge)
        LazyColumn(Modifier.fillMaxSize().then(middle.modifier).scrollBar(list), list, contentPadding = PaddingValues(middle.side, 0.dp, middle.side, 190.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item(key = "head") { PageHead(tr("Import listening history"), nav, tr("What you played in another app, added to your statistics. Your songs and playlists stay as they are."), Modifier.clearOfTop().padding(top = 18.dp)) }
            if (going != null) item(key = "going") { Row(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Busy(); Txt(if (going.second > 0) tr("Adding {1} of {2}", grouped(going.first), grouped(going.second)) else if (from.waiting) tr("ListenBrainz is putting your history together. This can take some minutes") else tr("Reading…"), type.label, Modifier.weight(1f), 2); Button(tr("Stop")) { from.stop() } } }
            from.said?.let { x -> item(key = "said") { Said(x, !from.wrong) } }
            item(key = "musicolet") { card(Icons.folder, "Musicolet", tr("Counts for All time"), tr("Its Most played list, exported as a CSV file. It says how often you played each song, not when, so the hours are an estimate.")) {
                Button(tr("Choose the file"), Icons.folder, modifier = Modifier.focusRequester(first), enabled = going == null) { store.pickText { from.file(it) } } } }
            item(key = "listenbrainz") { card(Icons.globe, "ListenBrainz", tr("Keeps the dates"), tr("Everything a ListenBrainz profile has listened to, found by its name. No password is needed.")) {
                fun add() = from.listenBrainz(name.text.toString(), if (from.wantsToken) token.text.toString() else "")
                Field(name, tr("Name on ListenBrainz"), Modifier.fillMaxWidth(), androidx.compose.ui.text.input.ImeAction.Done) { add() }
                if (from.wantsToken) { Field(token, tr("Token"), Modifier.fillMaxWidth(), androidx.compose.ui.text.input.ImeAction.Done, secret = true) { add() }
                    Txt(tr("The token is on listenbrainz.org, under Settings. It is used for this and not kept."), type.small.copy(fontWeight = FontWeight.Normal), maxLines = 4) }
                Button(tr("Add"), Icons.plus, Look.Primary, enabled = going == null && name.text.isNotBlank() && (!from.wantsToken || token.text.isNotBlank())) { add() } } }
            item(key = "note") { Txt(tr("Added again, it takes the place of what was added before. Imported history counts for your statistics, not for frames."), type.small.copy(fontWeight = FontWeight.Normal), Modifier.padding(horizontal = 4.dp), 4) }
        }
    }
}
