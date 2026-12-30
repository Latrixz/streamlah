package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The time now, to the minute, for what is on: given by Live TV's page and Home's row to their tiles; 0 where nobody gives it. */
val LocalMinute = compositionLocalOf { 0L }

/** The time now, a new value as each minute begins. */
@Composable
fun rememberMinute(): Long {
    val platform = LocalStore.current.platform
    val now by produceState(platform.now()) { while (true) { value = platform.now(); kotlinx.coroutines.delay(1_000L * (60 - (platform.now() / 1000 % 60)).coerceAtLeast(1)) } }
    return now
}

/** "20:30 – 21:30". */
fun programmeTimes(p: Programme) = clockText(p.start) + " – " + clockText(p.end)
/** How far into [p] [at] is, 0 to 1. */
fun programmePart(p: Programme, at: Long) = ((at - p.start).toFloat() / (p.end - p.start).coerceAtLeast(1)).coerceIn(0f, 1f)
/** Its day, where it isn't today. */
private fun programmeDay(p: Programme, now: Long): String? = when (localDay(p.start) - localDay(now)) { 0 -> null; 1 -> tr("Tomorrow"); -1 -> tr("Yesterday"); else -> null }

/** A thin bar of how far along. */
@Composable
fun ProgrammeBar(part: Float, modifier: Modifier = Modifier) {
    Box(modifier.height(3.dp).background(Ink.ivory.copy(alpha = .14f), RoundedCornerShape(2.dp))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(part).background(Ink.pandan, RoundedCornerShape(2.dp)))
    }
}

/** A channel's logo on a small square, or its first letters. */
@Composable
internal fun ChannelLogo(c: Channel, size: Dp) {
    val type = LocalType.current
    Box(Modifier.size(size).background(if (LocalOnPanel.current) Ink.line else Ink.raised, RoundedCornerShape(size / 4)), Alignment.Center) {
        val logo = c.title.poster
        var failed by remember(logo) { mutableStateOf(logo == null) }
        if (!failed) AsyncImage(logo, null, Modifier.fillMaxSize().padding(size * .14f), contentScale = ContentScale.Fit, onError = { failed = true })
        else Txt(c.title.name.split(' ', '-', '_').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }, type.small.copy(color = Ink.mute, fontWeight = FontWeight.Bold))
    }
}

/** A row of the grid as drawn: its programmes, and what brings the focus to each (or to its one line where it has none). */
private class RowFocus(val list: List<Programme>, val reqs: List<FocusRequester>, val none: FocusRequester)

/**
 * The guide on a TV or a computer: the programme in focus described on top, then the channels down and the time across, the red line
 * at now. A remote's Up and Down go from channel to channel, Left and Right along its programmes (the grid going with them), OK plays the
 * channel; sideways with a trackpad or a mouse's wheel with Shift, and down for more channels.
 */
@Composable
fun GuideGrid(shown: List<Channel>, nav: Nav, start: Dp, edge: Dp, first: FocusRequester? = null) {
    val store = LocalStore.current; val type = LocalType.current; val live = store.live; val guide = live.guide
    val density = LocalDensity.current; val scope = rememberCoroutineScope(); val still = store.light
    val now = rememberMinute()
    // The grid's time: from two hours back, a half hour at a time; [x] is how far along it the view is, in px.
    val from = remember { (store.platform.now() - GUIDE_BACK) / 1_800_000L * 1_800_000L }
    val perMin = with(density) { 6.dp.toPx() }
    fun px(at: Long) = (at - from) / 60_000f * perMin
    val most = px(from + GUIDE_BACK + GUIDE_AHEAD)
    // It begins at a half hour: the one now is in, or the one before where that began only just now.
    fun half(at: Long) = at / 1_800_000L * 1_800_000L
    var x by remember { mutableFloatStateOf(px(half(now - 15 * 60_000L)).coerceAtLeast(0f)) }
    var view by remember { mutableIntStateOf(0) }
    val maxX = (most - view).coerceAtLeast(0f)
    var going by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun goTo(to: Float) {
        val target = to.coerceIn(0f, maxX); going?.cancel()
        if (still) x = target else going = scope.launch { androidx.compose.animation.core.animate(x, target, animationSpec = androidx.compose.animation.core.tween(220)) { v, _ -> x = v } }
    }
    // A programme in focus is brought into sight: where it ends before the view, or begins near its end.
    fun show(p: Programme, a: Float, b: Float) { if (b < x + perMin * 12 || a > x + view - perMin * 20) goTo(px(half(maxOf(p.start, from)))) }
    val scroll = rememberScrollableState { d -> val was = x; x = (x - d).coerceIn(0f, maxX); was - x }
    var lit by remember { mutableStateOf<Pair<Channel, Programme?>?>(null) }
    // A remote's way about: Left and Right along a row, Up and Down to the programme on at the same time ([cursor]) on the next channel.
    val rowFocus = remember { HashMap<Int, RowFocus>() }
    var cursor by remember { mutableLongStateOf(0L) }
    var keepCursor by remember { mutableStateOf(false) }
    fun timeAtView() = from + (x / perMin * 60_000f).toLong()
    val rows = rememberLazyListState()
    val rowPx = with(density) { (66.dp + 2.dp).toPx() }
    fun focusAt(i: Int) {
        val rf = rowFocus[i] ?: return
        keepCursor = true
        if (rf.list.isEmpty()) { runCatching { rf.none.requestFocus() }; return }
        val at = if (cursor == 0L) now else cursor
        val k = rf.list.indexOfFirst { it.start <= at && at < it.end }.takeIf { it >= 0 } ?: rf.list.indices.minBy { kotlin.math.abs(rf.list[it].start - at) }
        runCatching { rf.reqs[k].requestFocus() }
    }
    fun keys(i: Int, k: Int?): Modifier = Modifier.onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val along = if (Lang.rtl) Key.DirectionLeft else Key.DirectionRight; val back = if (Lang.rtl) Key.DirectionRight else Key.DirectionLeft
        val rf = rowFocus[i]
        when (e.key) {
            along -> { if (k != null && rf != null && k < rf.list.lastIndex) { cursor = maxOf(rf.list[k + 1].start, timeAtView()); runCatching { rf.reqs[k + 1].requestFocus() } }; true }
            back -> if (k != null && rf != null && k > 0) { cursor = maxOf(rf.list[k - 1].start, timeAtView()); runCatching { rf.reqs[k - 1].requestFocus() }; true } else false
            Key.DirectionDown, Key.DirectionUp -> {
                val down = e.key == Key.DirectionDown; val to = if (down) i + 1 else i - 1
                if (to < 0) false else if (to >= shown.size) true else {
                    scope.launch {
                        val info = rows.layoutInfo; val item = info.visibleItemsInfo.firstOrNull { it.index == to }
                        if (item == null) rows.scrollToItem(to)
                        else if (down && item.offset + item.size > info.viewportEndOffset - info.afterContentPadding) rows.scrollBy(rowPx)
                        else if (!down && item.offset < info.viewportStartOffset) rows.scrollBy(-rowPx)
                        withFrameNanos {}; withFrameNanos {}
                        focusAt(to)
                    }
                    true
                }
            }
            else -> false
        }
    }
    val about = lit ?: shown.firstOrNull()?.let { c -> c to guide.now(c.title.key, now) }
    val chWidth = 184.dp; val rowH = 66.dp
    Column(Modifier.fillMaxSize()) {
        // The programme in focus, or under the mouse.
        Row(Modifier.fillMaxWidth().padding(start = start, end = edge, top = 16.dp, bottom = 12.dp).height(92.dp), Arrangement.spacedBy(18.dp)) {
            about?.let { (c, p) ->
                ChannelLogo(c, 92.dp)
                Column(Modifier.weight(1f)) {
                    Txt(p?.name ?: c.title.name, type.title, maxLines = 1)
                    val bits = listOfNotNull(p?.let { programmeDay(it, now) }, p?.let(::programmeTimes), p?.takeIf { it.start <= now && now < it.end }?.let { tr("{1} min left", ((it.end - now) / 60_000).toInt().coerceAtLeast(1)) }, p?.episode, c.title.name.takeIf { p != null })
                    Row(Modifier.padding(top = 3.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                        if (p != null && p.start <= now && now < p.end) Txt(tr("Now"), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold))
                        Txt(bits.joinToString("  ·  ").ifEmpty { tr("No guide for this channel") }, type.small.copy(color = Ink.mute, fontWeight = FontWeight.Normal), maxLines = 1)
                    }
                    p?.about?.let { Txt(it, type.body.copy(fontSize = 14.sp), Modifier.padding(top = 5.dp), 2) }
                }
            }
        }
        Box(Modifier.fillMaxSize().scrollable(scroll, Orientation.Horizontal, reverseDirection = Lang.rtl)) {
            Column(Modifier.fillMaxSize()) {
                // The times along the top, each half hour.
                Box(Modifier.fillMaxWidth().padding(start = start + chWidth, end = edge).height(30.dp).clipToBounds().onSizeChanged { view = it.width }) {
                    val n = ((GUIDE_BACK + GUIDE_AHEAD) / 1_800_000L).toInt()
                    for (i in 0..n) {
                        val at = from + i * 1_800_000L
                        // Not under now's mark.
                        if (kotlin.math.abs(at - now) < 9 * 60_000L) continue
                        Txt(clockText(at), type.small.copy(color = Ink.mute, fontSize = 12.5.sp), Modifier.offset { IntOffset((px(at) - x).roundToInt() + 6, 0) }.align(Alignment.CenterStart))
                    }
                    Txt(clockText(now), type.small.copy(color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp), Modifier.offset { IntOffset((px(now) - x).roundToInt() - if (ClockHours.twelve) 34 else 22, 0) }.align(Alignment.CenterStart).background(Ink.chili, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                }
                Box(Modifier.fillMaxSize()) {
                    Margins(0.dp, 60.dp) { LazyColumn(Modifier.fillMaxSize().focusRestorer(first ?: FocusRequester.Default).focusGroup().scrollBar(rows), rows, PaddingValues(start = start, end = edge, bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        items(shown.size, key = { shown[it].feed + "|" + shown[it].title.key }, contentType = { 0 }) { i ->
                            val c = shown[i]
                            val list = guide.shows[c.title.key].orEmpty()
                            val reqs = remember(list) { List(list.size) { FocusRequester() } }; val none = remember { FocusRequester() }
                            DisposableEffect(i, list) { val me = RowFocus(list, reqs, none); rowFocus[i] = me; onDispose { if (rowFocus[i] === me) rowFocus.remove(i) } }
                            Row(Modifier.fillMaxWidth().height(rowH)) {
                                Row(Modifier.width(chWidth).fillMaxHeight().padding(end = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                                    ChannelLogo(c, 44.dp)
                                    Column(Modifier.weight(1f)) {
                                        Txt(c.title.name, type.small, maxLines = 2)
                                        (c.number?.takeIf { c.title.source != LIVE } ?: live.nameOf(c.feed, c.from).takeIf { shown.any { o -> o.feed != c.feed } })?.let { Txt(it, type.small.copy(color = Ink.mute, fontWeight = FontWeight.Normal, fontSize = 12.sp), maxLines = 1) }
                                    }
                                }
                                // Clipped at the time's edges, with room above and below for the ring of the one in focus.
                                Box(Modifier.weight(1f).fillMaxHeight().clipToBounds().padding(vertical = 3.dp)) {
                                    val shape = RoundedCornerShape(11.dp)
                                    if (list.isEmpty()) Row(Modifier.fillMaxSize().focusRequester(none).then(keys(i, null)).pressable(11.dp, onFocus = { lit = c to null; keepCursor = false }, onLong = { live.held(c, nav) }) { live.open(c, nav, shown) }.background(Ink.raisedAt(.5f), shape).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Txt(tr("No guide for this channel"), type.small.copy(color = Ink.mute, fontWeight = FontWeight.Normal), maxLines = 1)
                                    }
                                    else for ((k, p) in list.withIndex()) {
                                        val a = px(p.start); val b = px(p.end); val w = with(density) { (b - a - 6).coerceAtLeast(4f).toDp() }
                                        val over = p.end <= now; val on = p.start <= now && now < p.end
                                        val ring = if (i == 0 && k == list.indexOfFirst { it.end > now }.coerceAtLeast(0) && first != null) Modifier.focusRequester(first) else Modifier
                                        Box(Modifier.offset { IntOffset((a - x).roundToInt(), 0) }.width(w).fillMaxHeight().then(ring).focusRequester(reqs[k]).then(keys(i, k))
                                            .pressable(11.dp, onFocus = { lit = c to p; show(p, a, b); if (!keepCursor) cursor = maxOf(p.start, timeAtView()); keepCursor = false }, onLong = { live.held(c, nav) }) { live.open(c, nav, shown) }
                                            .background(if (over) Ink.base.copy(alpha = .7f) else if (on) Ink.raised else Ink.raisedAt(.75f), shape)) {
                                            // Its name stays in sight while it began before the view.
                                            Column(Modifier.offset { IntOffset((x - a).coerceIn(0f, (b - a - 120f).coerceAtLeast(0f)).roundToInt(), 0) }.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                                Txt(p.name, type.small.copy(color = if (over) Ink.mute else Ink.ivory), maxLines = 1)
                                                Txt(listOfNotNull(clockText(p.start), p.episode).joinToString("  ·  "), type.small.copy(color = Ink.mute, fontWeight = FontWeight.Normal, fontSize = 12.sp), maxLines = 1)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } }
                    // Now: a red line down the programmes, kept to them: scrolled past, it is out of sight, never over the channels.
                    Box(Modifier.padding(start = start + chWidth, end = edge).fillMaxSize().clipToBounds()) {
                        Box(Modifier.fillMaxHeight().width(2.dp).offset { IntOffset((px(now) - x).roundToInt(), 0) }.background(Ink.chili))
                    }
                }
            }
        }
    }
}

/** The guide on a phone: each channel with what is on, how far along, and what comes next. */
@Composable
fun GuideList(shown: List<Channel>, nav: Nav, edge: Dp) {
    val store = LocalStore.current; val type = LocalType.current; val live = store.live; val guide = live.guide
    val now = rememberMinute()
    val rows = rememberLazyListState()
    Margins(10.dp, 60.dp) { LazyColumn(Modifier.fillMaxSize().focusGroup().scrollBar(rows), rows, PaddingValues(start = edge, end = edge, top = 6.dp, bottom = 90.dp)) {
        items(shown.size, key = { shown[it].feed + "|" + shown[it].title.key }, contentType = { 0 }) { i ->
            val c = shown[i]; val p = guide.now(c.title.key, now); val next = guide.next(c.title.key, now)
            Row(Modifier.fillMaxWidth().pressable(14.dp, onLong = { live.held(c, nav) }) { live.open(c, nav, shown) }.padding(vertical = 10.dp, horizontal = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                ChannelLogo(c, 52.dp)
                Column(Modifier.weight(1f)) {
                    Txt(c.title.name, type.small.copy(color = Ink.mute, fontWeight = FontWeight.Normal, fontSize = 12.5.sp), maxLines = 1)
                    if (p == null && next == null) Txt(tr("No guide for this channel"), type.body.copy(color = Ink.mute), maxLines = 1)
                    else {
                        Txt(p?.name ?: next!!.name, type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
                        if (p != null) Row(Modifier.padding(top = 6.dp, bottom = 5.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            ProgrammeBar(programmePart(p, now), Modifier.weight(1f))
                            Txt(tr("{1} min left", ((p.end - now) / 60_000).toInt().coerceAtLeast(1)), type.small.copy(color = Ink.mute, fontWeight = FontWeight.Normal, fontSize = 12.sp))
                        }
                        val then = if (p != null) next else null
                        (then ?: next.takeIf { p == null })?.let { n -> Txt(clockText(n.start) + "  " + n.name, type.small.copy(color = Ink.mute, fontWeight = FontWeight.Normal, fontSize = 12.5.sp), maxLines = 1) }
                    }
                }
            }
        }
    } }
}

/** What is on now, under a channel's tile: its name and a thin bar. Nothing where it has no guide, or the time isn't given here. */
@Composable
fun TileNow(c: Channel, centred: Boolean) {
    val store = LocalStore.current; val type = LocalType.current; val now = LocalMinute.current
    if (now == 0L || !store.prefs.liveGuide) return
    val p = store.live.guide.now(c.title.key, now) ?: return
    Txt(p.name, type.small.copy(color = Ink.mute, fontWeight = FontWeight.Normal, fontSize = (type.small.fontSize.value - 1).sp, textAlign = if (centred) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start), Modifier.fillMaxWidth().padding(top = 1.dp), 1)
    ProgrammeBar(programmePart(p, now), Modifier.fillMaxWidth().padding(top = 5.dp, start = if (centred) 16.dp else 0.dp, end = 16.dp))
}

/** A channel's guide chosen by hand: the guides' channels, those named most like it first; or none. */
@Composable
fun LiveGuidePickScreen(s: Screen.LiveGuidePick, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val live = store.live; val guide = live.guide
    val edge = if (wide) 28.dp else 20.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val c = s.channel
    val query = s.query.text.toString().trim()
    val chosen = store.prefs.liveGuideOf[c.title.key]
    val plain = remember(c) { guideName(c.title.name) }
    val shown = remember(guide.channels, query, plain) {
        val q = guideName(query)
        guide.channels.asSequence().map { g -> g to g.names.map(::guideName) }
            .filter { (g, n) -> q.isEmpty() || n.any { q in it } || q in guideId(g.id) }
            .sortedBy { (g, n) -> when { n.any { it == plain } -> 0; plain.isNotEmpty() && n.any { plain in it || it.isNotEmpty() && it in plain } -> 1; else -> 2 } }
            .map { it.first }.take(200).toList()
    }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Column { PageName(tr("Guide for {1}", c.title.name), nav); Txt(tr("From the guides you have. Pick the one that shows this channel's programmes."), type.body, Modifier.padding(top = 8.dp, bottom = 10.dp), 3) } }
        item { Field(s.query, tr("Find a channel"), Modifier.fillMaxWidth().padding(bottom = 6.dp).focusRequester(first), ImeAction.Search, icon = Icons.search, onClear = { s.query.edit { replace(0, length, "") } }) {} }
        if (chosen != null) item { Pick(tr("Find it by itself"), false, note = tr("By its id in the playlist, or its name"), icon = Icons.refresh) { guide.choose(c, null); nav.pop() } }
        item { Pick(tr("No guide"), chosen == "", icon = if (chosen == "") Icons.check else null) { guide.choose(c, ""); nav.pop() } }
        if (shown.isEmpty()) item { Txt(tr("Nothing matches."), type.body, Modifier.padding(top = 14.dp)) }
        items(shown.size, key = { shown[it].guide + "|" + shown[it].id }) { i ->
            val g = shown[i]; val on = chosen == g.id
            Pick(g.names.firstOrNull() ?: g.id, on, note = listOfNotNull(hostIn(g.guide), g.id).joinToString("  ·  "), icon = if (on) Icons.check else null) { guide.choose(c, g.id); nav.pop() }
        }
    } } }
}

/** A live channel's programme now ("Evening News Hour · 20:30 – 21:30") and what is next, for the player; nulls where there is no guide. */
@Composable
fun programmeLines(t: Title): Pair<String?, String?> {
    val store = LocalStore.current; val guide = store.live.guide
    if (!(t.type == "Live" || t.source == LIVE) || !guide.any) return null to null
    val now = rememberMinute()
    val p = guide.now(t.key, now); val n = guide.next(t.key, now)
    return p?.let { listOfNotNull(it.name, it.episode, programmeTimes(it)).joinToString("  ·  ") } to n?.let { tr("Coming next: {1}", clockText(it.start) + "  " + it.name) }
}
