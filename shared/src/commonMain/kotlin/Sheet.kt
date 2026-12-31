package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** How many streams a list has before it can be narrowed (see [StreamBar]). */
const val STREAMS_TO_NARROW = 2

/** How long after a question comes up a Back is still of the presses that brought it, not an answer ([Sheet.back]). */
const val BACK_AGAIN_MS = 600L

/** A remote can't wander out of it; Back closes it. */
fun Modifier.keepsFocus() = focusProperties { onExit = { cancelFocusChange() } }.focusGroup()

val KeyEvent.isOk get() = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter

@Composable
fun BoxScope.SheetPanel(sheet: Sheet, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val first = remember { FocusRequester() }
    // Opened by holding OK: letting go of it, and its repeats, choose nothing.
    val held = remember { booleanArrayOf(nav.okAt != null) }
    val last = remember { arrayOf(nav.okAt) }
    // Still going away: it is no longer the one to answer.
    val here = nav.sheet == sheet
    fun close() { if (nav.sheet == sheet) { nav.sheet = null; nav.closedSheet++ } }
    // A stream's own actions, in the list's place: Back goes to the list, which goes on filling meanwhile.
    var opened by remember(sheet) { mutableStateOf<Held?>(null) }
    var about by remember(sheet) { mutableStateOf(false) }
    val heldFirst = remember { FocusRequester() }
    // The list of streams is put away while one's actions or details are open: where it was scrolled to, and which one
    // a remote was on, stay for Back to come back to.
    val scrolled = remember(sheet) { androidx.compose.foundation.lazy.LazyListState() }
    var heldAt by remember(sheet) { mutableStateOf(-1) }
    val again = remember { FocusRequester() }
    fun backTo() = if (heldAt >= 0 && runCatching { again.requestFocus() }.getOrDefault(false)) true else runCatching { first.requestFocus() }.getOrDefault(false)
    fun unhold() { opened = null; about = false }
    // A long list of streams narrowed: what it is narrowed to, and the panel of filters open in its place.
    // Those wanted in Settings (Player → Streams) to begin with.
    val wanted = remember(sheet) { mineOf(store.prefs) }
    var pick by remember(sheet) { mutableStateOf(StreamPick.first(wanted, wantedOf(store.prefs, store.platform)?.takeIf { it.ordered }, mostFor(store.prefs.quality, store.platform.lowMemory))) }
    var filtering by remember(sheet) { mutableStateOf(false) }
    val filtersFirst = remember { FocusRequester() }
    // Each row read once, as they come: a source that answers late adds to them.
    val read = remember(sheet) { ArrayList<StreamLine>() }
    val count = if (sheet.streams) sheet.actions.size else 0
    val lines = remember(sheet, count) {
        if (read.size > count) read.clear()
        while (read.size < count) { val i = read.size; read += streamLine(sheet.actions[i].first, sheet.stream?.invoke(i), sheet.stream == null || sheet.stream.invoke(i) != null) }
        read.toList()
    }
    val streamsIn = remember(lines) { lines.count { it.stream } }
    val named = remember(lines) { lines.map { it.face } }
    // A size found out after the list was read, where its name says none.
    val faces = if (sheet.aside == null) named else named.mapIndexed { i, f -> if (f.size != null) f else sheet.aside.invoke(i)?.let { f.copy(size = it) } ?: f }
    // Narrowed where there are enough to look through, and their streams are known.
    val barred = sheet.stream != null && streamsIn >= STREAMS_TO_NARROW
    // Where none of them is one wanted, all are shown: the wanted only put first.
    val shown = remember(lines, pick) { pick.mine?.takeIf { m -> m.hide && lines.none { it.stream && m.fits(it) } }?.let { pick.copy(mine = it.copy(hide = false)) } ?: pick }
    val groups = remember(lines, shown, barred) { arranged(lines, if (barred) shown else shown.bare().copy(mine = shown.mine)) }
    val asked = remember(sheet) { kotlin.time.TimeSource.Monotonic.markNow() }
    store.platform.BackHandler(here) { if (about) about = false else if (opened != null) unhold() else if (filtering) { filtering = false }
        else if (sheet.back == null) close() else if (asked.elapsedNow().inWholeMilliseconds >= BACK_AGAIN_MS) { close(); sheet.back.invoke() } }
    // The panel open, a remote starts on its first choice; closed, back on the list.
    val wasFiltering = remember(sheet) { booleanArrayOf(false) }
    LaunchedEffect(filtering) {
        if (filtering) { wasFiltering[0] = true; kotlinx.coroutines.delay(30); filtersFirst.take() }
        else if (wasFiltering[0] && store.platform.keys) { wasFiltering[0] = false; kotlinx.coroutines.delay(30); backTo() }
    }
    LaunchedEffect(opened, about) {
        if (opened != null) { kotlinx.coroutines.delay(30); heldFirst.take() }
        else if (heldAt >= 0 && store.platform.keys) repeat(20) { kotlinx.coroutines.delay(50); if (runCatching { again.requestFocus() }.getOrDefault(false)) return@LaunchedEffect }
    }
    LaunchedEffect(sheet) { first.take() }
    // A page that finishes loading beneath it takes the focus for itself: it comes back here.
    var has by remember { mutableStateOf(false) }
    if (store.platform.keys) LaunchedEffect(sheet, has, here) { while (!has && here) { kotlinx.coroutines.delay(120); backTo() } }
    // A choice of one (a setting) shows a mark before each, the one set filled in; a list of things to do doesn't.
    val choosing = sheet.chosen >= 0
    val line = @Composable { i: Int, at: Int, of: Int, before: Int?, after: Int? ->
        val (label, run) = sheet.actions[i]
        val set = i == sheet.chosen
        // Marked rows are cards of their own groups, a gap between them.
        val mark = sheet.marks?.invoke(i)
        val starts = if (sheet.marks == null) at == 0 else before == null || sheet.marks.invoke(before)?.group != mark?.group
        val stops = if (sheet.marks == null) at == of - 1 else after == null || sheet.marks.invoke(after)?.group != mark?.group
        val end = when { starts && stops -> End.Only; starts -> End.First; stops -> End.Last; else -> End.Middle }
        Row(
            Modifier.fillMaxWidth().padding(top = if (sheet.marks != null && starts && at > 0) 10.dp else 0.dp).then(if (i == sheet.chosen.coerceAtLeast(0)) Modifier.focusRequester(first) else Modifier).overNeighboursWhenLit().parted(end.after, if (mark != null) 58.dp else 16.dp)
                .pressable(14.dp, inside = end.ring) { if (nav.sheet == sheet) { close(); run() } }
                .background(if (set) Ink.pandan.copy(alpha = if (Ink.light) .12f else .08f) else if (mark != null) groupCard() else Ink.lineAt(.45f), end.shape).padding(horizontal = 16.dp, vertical = 14.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            if (mark != null) HueTile(mark.icon, mark.hue, 30.dp)
            if (choosing) OneRing(set)
            sheet.leads?.invoke(i)?.let { l ->
                if (l.icon != null) Box(Modifier.size(28.dp).background(Ink.line, RoundedCornerShape(7.dp)), Alignment.Center) { Icon(l.icon, 16.dp, Ink.ivory) }
                else Logo(l.url, l.name, 28.dp)
            }
            Txt(label, type.label.copy(fontWeight = if (set || mark != null) FontWeight.Bold else FontWeight.Medium, color = if (mark?.danger == true) Ink.chili else if (set) Ink.ivory else Ink.ivory.copy(alpha = .92f)), Modifier.weight(1f), 2)
            sheet.aside?.invoke(i)?.let { Txt(it, sheet.asideHue?.invoke(i)?.let { h -> type.small.copy(color = h, fontWeight = FontWeight.Bold) } ?: type.small, maxLines = 2) }
            sheet.leads?.invoke(i)?.tag?.let { Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(Ink.pandan, androidx.compose.foundation.shape.CircleShape)); Txt(it, type.small.copy(color = Ink.pandan, fontWeight = FontWeight.SemiBold), maxLines = 1)
            } }
        }
    }
    // A question with a few answers: each a button, the first lit, rather than rows of a list.
    // One that begins with keeping it asks before something is taken away: that is in red, said more of or not.
    val keeps = sheet.actions.size > 1 && sheet.actions[0].first.let { it == tr("Keep it") || it == tr("Keep them") || it == tr("Keep") }
    val asking = sheet.head == null && (sheet.looks != null || !choosing && !sheet.streams && sheet.faces == null && sheet.find == null && sheet.coming == null && sheet.actions.size in 1..3 && (sheet.note != null || sheet.notes != null || keeps))
    val answers = @Composable {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
            sheet.actions.forEachIndexed { i, (label, run) ->
                val look = sheet.looks?.invoke(i) ?: if (i == 0) Look.Primary else if (keeps) Look.Danger else Look.Plain
                val main = look == Look.Primary
                val ink = when (look) { Look.Primary -> Ink.on; Look.Danger -> Ink.chili; else -> Ink.ivory }
                Box(Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier).pressable(14.dp, ring = if (main) Ink.ivory else Ink.pandan) { if (nav.sheet == sheet) { close(); run() } }
                    .background(when (look) { Look.Primary -> Ink.pandan; Look.Danger, Look.Quiet -> Color.Transparent; Look.Plain -> Ink.line }, RoundedCornerShape(14.dp)).padding(15.dp), Alignment.Center) {
                    val aside = sheet.aside?.invoke(i)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Txt(label, type.label.copy(color = ink, fontWeight = if (main || look == Look.Danger) FontWeight.Bold else FontWeight.SemiBold), maxLines = 2)
                        if (aside != null) Txt(aside, type.small.copy(color = ink.copy(alpha = .8f)), maxLines = 2)
                    }
                }
            }
        }
    }
    // Streams' rows have their badges side by side, and a file's name on a line or two, as wide as most of the window allows.
    Drawer(::close, slide, if (sheet.streams) 640.dp else if (sheet.notes != null) 420.dp else if (sheet.head != null) 380.dp else 340.dp, share = if (sheet.streams) .62f else 1f, fit = true, modifier = Modifier.padding(bottom = 24.dp).onPreviewKeyEvent { k ->
        if (!held[0] || !k.isOk) false
        // Repeats come many times a second: after a gap it is a press of its own.
        else if (k.type == KeyEventType.KeyDown && last[0]?.let { it.elapsedNow().inWholeMilliseconds > 900 } == true) { held[0] = false; false }
        else { last[0] = kotlin.time.TimeSource.Monotonic.markNow(); if (k.type == KeyEventType.KeyUp) held[0] = false; true }
    }.onFocusChanged { has = it.hasFocus }, arrangement = if (sheet.streams) Arrangement.spacedBy(8.dp) else Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        val h = opened
        if (h != null) {
            Row(Modifier.padding(horizontal = 18.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).pressable(20.dp) { if (about) about = false else unhold() }, Alignment.Center) { Icon(Icons.back, 20.dp) }
                Txt(if (about) tr("Details") else h.stream.name, type.title.copy(fontSize = 18.sp, lineHeight = 23.sp), Modifier.weight(1f), maxLines = 4)
            }
            Margins(60.dp, 60.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(barred), barred, PaddingValues(24.dp, 10.dp, 24.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val details = if (about) streamDetails(h.stream) else emptyList()
                if (about) items(details.size) { i ->
                    val (label, value) = details[i]
                    Column(Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(heldFirst).focusable() else Modifier).background(Ink.line, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(4.dp)) {
                        Txt(label, type.small)
                        if (store.platform.keyed) Txt(value, type.label, maxLines = 40)
                        else androidx.compose.foundation.text.selection.SelectionContainer { Txt(value, type.label, maxLines = 40) }
                    }
                }
                else {
                    val rows = h.actions.mapIndexed { i, (label, run) -> h.whose(i) to MenuRow(label, h.signs.getOrNull(i), focus = if (i == 0) heldFirst else null) { if (nav.sheet == sheet) run() } } +
                        (false to MenuRow(tr("Details"), Icons.info, opens = true, focus = if (h.actions.isEmpty()) heldFirst else null) { if (nav.sheet == sheet) about = true })
                    // What is done with it, then what gave it played first or last.
                    val cards = rows.groupBy({ it.first }, { it.second }).values.toList()
                    items(cards.size) { MenuCard(cards[it]) }
                }
            } }
        } else if (sheet.head != null) {
            val head = sheet.head; val from = if (head.main != null) 1 else 0
            fun press(i: Int) { if (nav.sheet == sheet) { close(); sheet.actions[i].second() } }
            // All of it scrolls on a low window (a phone on its side); room round it for the rings.
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
                MenuHead(head.over, head.title, head.under, art = head.art)
                sheet.note?.let { Txt(it, type.small.copy(fontSize = 14.sp, lineHeight = 20.sp), maxLines = 6) }
                head.main?.let { Button(sheet.actions[0].first, it, Look.Primary, Modifier.fillMaxWidth().focusRequester(first)) { press(0) } }
                if (head.across > 0) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    for (i in 0 until head.across) Box(Modifier.then(if (i == 0) Modifier.focusRequester(first) else Modifier).pressable(23.dp) { press(i) }.size(46.dp).background(if (i == head.on) Ink.pandan.copy(alpha = .24f) else Ink.lineAt(.45f), androidx.compose.foundation.shape.CircleShape)
                        .then(if (i == head.on) Modifier.border(2.dp, Ink.pandan, androidx.compose.foundation.shape.CircleShape) else Modifier), Alignment.Center) { Txt(sheet.actions[i].first, type.title.copy(fontSize = 22.sp, lineHeight = 26.sp)) }
                }
                (from + head.across until sheet.actions.size).groupBy { sheet.marks?.invoke(it)?.group ?: 0 }.values.forEach { g ->
                    MenuCard(g.map { i -> val mark = sheet.marks?.invoke(i); MenuRow(sheet.actions[i].first, mark?.icon, head.notes[i], head.values[i], danger = mark?.danger == true, art = mark?.art, focus = if (i == 0) first else null) { press(i) } })
                }
            }
        } else if (filtering) StreamFilters(lines, pick, filtersFirst, { pick = it }) { filtering = false }
        else {
        // What the streams are for: its picture, its whole name (never cut), its year or episode.
        sheet.about?.let { t -> Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Poster(t, 30.dp, 45.dp, radius = 6.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Txt(t.name, type.label.copy(fontWeight = FontWeight.Bold), maxLines = 4)
                sheet.aboutNote?.let { Txt(it, type.small, maxLines = 3) }
            }
        } }
        val seeking = sheet.coming?.invoke() == true
        // Filters beside the title, where the switch beneath can't push it out of sight. While streams are asked for, in its
        // place, dimmed: nothing moves when it can be used.
        // Its picture and its buttons scroll together: on a low window (a phone on its side) the last ones are still reached.
        // Room at its foot for the last button's ring, which is drawn outside it: the scroll cuts off what passes its edge.
        sheet.watched?.let { Column(Modifier.weight(1f, fill = false).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(bottom = 12.dp)) { WatchedHead(it, sheet.title, sheet.note); answers() } }
        if (sheet.watched == null) Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Txt(sheet.title, type.title, Modifier.weight(1f), maxLines = 3)
            if (barred) FiltersKey(pick) { filtering = true }
            else if (sheet.streams && sheet.stream != null && seeking) Box(Modifier.size(44.dp).background(Ink.lineAt(.5f), RoundedCornerShape(12.dp)), Alignment.Center) { Icon(Icons.options, 18.dp, Ink.ivory.copy(alpha = .35f)) }
        }
        // Where a stream chosen plays, on a computer that has other players (issue 31): Settings' Play videos in, at hand.
        if (sheet.streams && sheet.held != null && sheet.watched == null && store.platform.hasWindow && !store.platform.isTv) PlaysIn(Modifier.padding(horizontal = 24.dp))
        if (sheet.notes != null) {
            NotesList(sheet.notes, Modifier.weight(1f, fill = false))
            answers()
        } else {
        // Still asking: the blob beside it, as everywhere something is waited for; streams say how many so far, and once all
        // are in, how many from how many sources.
        if (sheet.streams && sheet.coming != null) Row(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (seeking) Busy(width = 18.dp, blob = 18.dp) else if (streamsIn > 0) Box(Modifier.size(18.dp), Alignment.Center) { Icon(Icons.check, 14.dp, Ink.pandan) }
            val from = remember(lines) { streamSources(lines).size }
            val said = when { seeking && streamsIn == 0 -> sheet.note; seeking -> tr("{1} found, still asking", streamsIn); streamsIn == 0 -> null
                from > 1 -> counted(streamsIn, "stream") + "  ·  " + counted(from, "source"); else -> counted(streamsIn, "stream") }
            if (said != null) Txt(said, type.small, Modifier.weight(1f, fill = false), 3)
        }
        else sheet.note?.takeIf { sheet.watched == null && sheet.coming?.invoke() != false }?.let { Row((if (asking) Modifier.weight(1f, fill = false).verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier).padding(horizontal = 24.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (sheet.coming != null) Busy(width = 18.dp, blob = 18.dp)
            Txt(it, if (sheet.coming != null) type.small else type.body, Modifier.weight(1f, fill = false), /* What is asked is read whole (what is sent, in a long language): on a low window it scrolls over its answers. */ if (asking) 20 else 6)
        } }
        // Nothing yet: the shapes of what comes, where it will be.
        if (sheet.streams && sheet.stream != null && seeking && streamsIn == 0) StreamsComing()
        if (barred) {
            val kept = keptOf(lines, shown)
            if (kept < streamsIn) Txt(tr("Streams shown: {1} of {2}", kept, streamsIn), type.small, Modifier.padding(horizontal = 24.dp), 2)
            StreamBar(lines, shown, wanted, seeking, { p -> pick = if (shown !== pick && p.mine == shown.mine) p.copy(mine = pick.mine) else p })
            if (kept == 0) Column(Modifier.fillMaxWidth().padding(24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                Txt(tr("No stream is left with these filters"), type.small, maxLines = 3)
                Box(Modifier.pressable(18.dp) { pick = pick.bare() }.background(Ink.line, RoundedCornerShape(18.dp)).padding(horizontal = 18.dp, vertical = 10.dp)) { Txt(tr("Clear all"), type.label) }
            }
        }
        if (asking) { if (sheet.watched == null) answers() }
        else if (sheet.streams) {
            if (!(sheet.stream != null && seeking && streamsIn == 0)) StreamChoices(faces, groups, first, Modifier.weight(1f, fill = false), scrolled, heldAt, again, sheet.stream != null && seeking, sheet.held?.let { of -> { i: Int -> of(i)?.let {
            // Held with OK: letting go of it doesn't choose the first of its actions.
            if (nav.okAt != null) { held[0] = true; last[0] = nav.okAt }
            heldAt = i; opened = it
        } } }, quick = sheet.held?.let { of -> { i: Int -> of(i)?.row.orEmpty() } }) { i -> if (nav.sheet == sheet) { close(); sheet.actions[i].second() } }
            // A remote has no dots to see: it is told what holding does, as everywhere holding does something; at the foot, where
            // it doesn't push the list down.
            if (sheet.held != null && store.platform.keyed && streamsIn > 0) Txt(tr("Hold OK on a stream to copy its link, play it in another app or see its details"), type.small, Modifier.padding(horizontal = 24.dp), 3)
        }
        else {
            // Another list beside this one: a switch between them.
            var other by remember(sheet) { mutableIntStateOf(0) }
            val besides = remember(sheet) { generateSequence(sheet.beside) { it.then }.toList() }
            sheet.beside?.let { b -> val names = listOf(b.own) + besides.map { it.name }
                if (names.size > 2) SwitchLine(names, other, Modifier.padding(horizontal = 24.dp), 40.dp, ground = Ink.line) { other = it }
                else SlidingChoice(names, other, Modifier.padding(horizontal = 24.dp).fillMaxWidth(), ground = Ink.line, fill = true) { other = it } }
            besides.getOrNull(other - 1)?.let { b -> return@Drawer key(other) { val along = rememberLazyListState(); Margins(60.dp, 60.dp) { LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(along), along, PaddingValues(24.dp, 10.dp, 24.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { b.content(this, first, ::close) } } } }
            // Narrowed as it is typed in: a number finds those with it, a word those named so.
            val asked = remember(sheet) { androidx.compose.foundation.text.input.TextFieldState() }
            val q = asked.text.toString().trim()
            val shown = remember(sheet, q) { if (q.isEmpty()) sheet.actions.indices.toList() else sheet.actions.indices.filter { sheet.actions[it].first.contains(q, ignoreCase = true) } }
            if (sheet.find != null) Field(asked, sheet.find, Modifier.padding(horizontal = 24.dp).fillMaxWidth(), icon = Icons.search, onClear = { asked.setTextAndPlaceCursorAtEnd("") }) {
                shown.singleOrNull()?.let { i -> if (nav.sheet == sheet) { close(); sheet.actions[i].second() } }
            }
            if (sheet.find != null && shown.isEmpty()) Txt(tr("Nothing found"), type.small, Modifier.padding(horizontal = 24.dp, vertical = 10.dp))
            Margins(60.dp, 60.dp) { val barred = rememberLazyListState((sheet.chosen - 2).coerceAtLeast(0)); LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(barred), barred, PaddingValues(24.dp, 10.dp, 24.dp, 10.dp)) {
                val people = sheet.faces.orEmpty()
                items((people.size + 3) / 4, key = { "faces $it" }) { r -> Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                    for (i in r * 4 until r * 4 + 4) people.getOrNull(i)?.let { c -> FriendPick(c, Modifier.weight(1f).then(if (i == 0) Modifier.focusRequester(first) else Modifier)) { if (nav.sheet == sheet) { close(); sheet.actions[i].second() } } } ?: Spacer(Modifier.weight(1f))
                } }
                if (people.isNotEmpty()) { val rest = sheet.actions.indices.drop(people.size); items(rest.size, key = { rest[it] }) { j -> Box(Modifier.padding(top = if (j == 0) 10.dp else 0.dp)) { line(rest[j], j, rest.size, rest.getOrNull(j - 1), rest.getOrNull(j + 1)) } } }
                else items(shown.size, key = { shown[it] }) { j -> line(shown[j], j, shown.size, shown.getOrNull(j - 1), shown.getOrNull(j + 1)) }
            } }
        }
        }
        }
    }
}

/** A friend to choose, among others side by side: their face, with a dot while they are here, and what they are called. */
@Composable
private fun FriendPick(c: Contact, modifier: Modifier, pick: () -> Unit) {
    val here = LocalStore.current.friends.presence(c) != null
    Column(modifier.pressable(14.dp, onClick = pick).padding(horizontal = 4.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Box { FriendFace(c, 54.dp); if (here) HereDot(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp)) }
        Txt(c.label, LocalType.current.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center), maxLines = 1)
    }
}

/** A row's picture in its colour, and its [group] (rows of one group are one card); [danger]: it takes something away, its words in red. */
/** A row's logo: a source's picture (its first letter where it has none), or [icon] on a tile for a choice that isn't a source. */
@Immutable class SheetLead(val name: String, val url: String? = null, val icon: androidx.compose.ui.graphics.vector.ImageVector? = null, /** Said at the row's end in the accent ("In use"). */ val tag: String? = null)

@Immutable data class SheetMark(val icon: androidx.compose.ui.graphics.vector.ImageVector, val hue: Color, val group: Int, val danger: Boolean = false, /** Its picture, in the sign's place (a playlist's covers). */ val art: (@Composable () -> Unit)? = null)

/** A new version's notes: what they begin with, then each part (New, Fixed) and its points, the name of each in bold. */
@Composable
private fun NotesList(notes: ReleaseNotes, modifier: Modifier) {
    val type = LocalType.current; val keys = LocalStore.current.platform.keys
    Margins(40.dp, 40.dp) { val barred = rememberLazyListState(); LazyColumn(modifier.fillMaxWidth().scrollBar(barred), barred, PaddingValues(24.dp, 4.dp, 24.dp, 8.dp)) {
        notes.lead?.let { item("lead") { Txt(it, type.body.copy(color = Ink.ivory.copy(alpha = .85f)), Modifier.padding(bottom = 6.dp), 8) } }
        notes.parts.forEachIndexed { p, part ->
            item("h$p") {
                Txt(notesHeading(part.heading).uppercase(), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp), Modifier.padding(top = 14.dp, bottom = 8.dp), 2)
            }
            items(part.points.size, key = { "p$p-$it" }) { i ->
                val point = part.points[i]
                // A remote goes through them one by one, and the list scrolls with it.
                var lit by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).then(if (keys) Modifier.onFocusChanged { lit = it.isFocused }.focusable() else Modifier)
                    .background(if (lit) Ink.line else Ink.lineAt(.45f), RoundedCornerShape(12.dp))
                    .then(if (lit) Modifier.border(2.dp, Ink.pandan, RoundedCornerShape(12.dp)) else Modifier).padding(12.dp, 11.dp), Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.padding(top = 6.dp).size(6.dp).background(Ink.pandan, RoundedCornerShape(3.dp)))
                    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                        when {
                            point.name == null -> Txt(point.text, type.body.copy(color = Ink.ivory), maxLines = 30)
                            point.runsOn -> BasicText(androidx.compose.ui.text.buildAnnotatedString {
                                pushStyle(androidx.compose.ui.text.SpanStyle(color = Ink.ivory, fontWeight = FontWeight.SemiBold)); append(point.name); pop(); append(" "); append(point.text)
                            }, style = type.body)
                            else -> { Txt(point.name, type.label, maxLines = 3); Txt(point.text, type.body, maxLines = 30) }
                        }
                    }
                }
            }
        }
    } }
}

/**
 * A stream's name as one picks by it: the name its source gives it, its size (as streams are compared by it), what kind
 * of picture and file it is, and the rest of what it says. Every part of the name is in one of these, once.
 * Names of sources' streams aren't translated: none of this is either.
 */
@Immutable data class StreamFace(val head: String, val size: String?, val tags: List<String>, val rest: List<String>, /** Its picture's height, 0 where it doesn't say. */ val height: Int = 0, /** Its name whole, as its source wrote it. */ val given: String = "", /** [given] in its add-on's own lines ([Stream.lines]), where those came apart from it. */ val lines: String? = null) {
    /** Its height as it is said: 4K, 1080p. */
    val quality get() = heightName(height)
    /** Its size in bytes, roughly, to compare by: 0 where it doesn't say. */
    val bytes get() = size?.split(' ')?.let { (n, u) -> (n.toDoubleOrNull() ?: 0.0) * when (u) { "TB" -> 1e12; "GB" -> 1e9; else -> 1e6 } } ?: 0.0
    val lit get() = tags.any { it == "DV" || it.startsWith("HDR") }
}
fun heightName(h: Int) = when { h <= 0 -> null; h >= 4320 -> "8K"; h >= 2160 -> "4K"; else -> "${h}p" }

private val sizeIn = Regex("""(?<![\w.])(\d{1,4}(?:[.,]\d{1,2})?)\s?(TB|GB|MB|TiB|GiB|MiB)(?![a-z])""", RegexOption.IGNORE_CASE)
/** A group of marked rows' card: apart from the sheet behind it, which in most rooms is the colour rows are, so the groups showed as nothing. */
@Composable
private fun groupCard(): Color = if (Ink.light) Ink.base else Ink.base.copy(alpha = .55f)

/** Where one stopped in a title, over its choices: its wide picture (a manga's or a novel's poster) with how far, its name and [note] beneath. */
@Composable
private fun WatchedHead(p: Progress, name: String, note: String?) {
    val type = LocalType.current
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 24.dp), contentAlignment = Alignment.TopCenter) {
        val tall = p.title.read
        val w = if (tall) 110.dp else minOf(maxWidth, 360.dp); val h = if (tall) 165.dp else w * .5625f
        val part = if (p.durationMs > 0 && !p.caughtUp && p.title.type != "Live") (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                val order = if (tall) listOf(p.title.poster, p.art, p.backdrop) else listOf(p.backdrop, p.art, p.title.poster)
                Poster(p.title, w, h, url = order.firstOrNull { it != null }, radius = 14.dp, or = order)
                if (part > 0f) Box(Modifier.align(Alignment.BottomStart).padding(10.dp).size(w - 20.dp, 4.dp).drawBehind {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(Color(0xB3000000), cornerRadius = r); drawRoundRect(Ink.pandan, size = Size(size.width * part, size.height), cornerRadius = r)
                })
            }
            Txt(name, type.title.copy(fontSize = 19.sp, lineHeight = 24.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.padding(top = 12.dp), 3)
            note?.let { Txt(it, type.small.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.padding(top = 3.dp), 2) }
        }
    }
}

/** What is said of the file and its sound, on its own between marks: a tag. */
private val techWord = Regex("""(hls|m3u8|mkv|mp4|avi|webm|blu-?ray|bdrip|brrip|remux|web-?dl|web-?rip|web|hdtv|hdrip|dvdrip|10 ?-?bit|8 ?-?bit|12 ?-?bit|atmos|truehd|dts(-?hd)?( ?ma)?|dts-?x|ddp?\+? ?\d\.\d|dd\+|eac3|ac3|aac( ?\d\.\d)?|opus|flac|imax|sdr|hlg|multi|dual audio)""", RegexOption.IGNORE_CASE)

/** An emoji, a flag or a symbol drawn as one: how add-ons mark the parts of a name. */
private fun isMark(c: Char) = c.isSurrogate() || c.code in 0x2190..0x2BFF || c.code == 0xFE0F || c.code == 0x200D || c.code == 0x20E3

/**
 * Letters and digits written in Unicode's mathematical styles (bold, italic, sans-serif: "𝗧𝗼𝗿𝗿𝗲𝗻𝘁𝗶𝗼", as CineStream
 * names its providers) as the plain ones they stand for: otherwise, outside the basic plane, they read as marks.
 */
fun plainLetters(s: String): String {
    if (s.none { it.isSurrogate() }) return s
    val out = StringBuilder(s.length); var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
            val cp = 0x10000 + ((c.code - 0xD800) shl 10) + (s[i + 1].code - 0xDC00)
            val plain = when (cp) {
                in 0x1D400..0x1D6A3 -> ((cp - 0x1D400) % 52).let { n -> if (n < 26) 'A' + n else 'a' + (n - 26) }
                in 0x1D7CE..0x1D7FF -> '0' + (cp - 0x1D7CE) % 10
                else -> null
            }
            if (plain != null) out.append(plain) else out.append(c).append(s[i + 1])
            i += 2
        } else { out.append(c); i++ }
    }
    return out.toString()
}

fun streamFace(given: String): StreamFace {
    val name = plainLetters(given)
    fun has(r: String) = Regex(r, RegexOption.IGNORE_CASE).containsMatchIn(name)
    val tags = ArrayList<String>()
    val height = when {
        has("""(?<![a-z0-9])(2160p|4k|uhd)(?![a-z0-9])""") -> 2160
        has("""(?<![a-z0-9])1440p(?![a-z0-9])""") -> 1440
        has("""(?<![a-z0-9])(1080p|fhd)(?![a-z0-9])""") -> 1080
        has("""(?<![a-z0-9])720p(?![a-z0-9])""") -> 720
        else -> Regex("""(?<![a-z0-9])(576|480|360|240)p(?![a-z0-9])""", RegexOption.IGNORE_CASE).find(name)?.groupValues?.get(1)?.toInt() ?: 0
    }
    heightName(height)?.let { tags += it }
    if (has("""(?<![a-z0-9])(dv|dovi|dolby ?vision)(?![a-z0-9])""")) tags += "DV"
    when { has("""hdr10\+|hdr10plus""") -> "HDR10+"; has("""(?<![a-z0-9])hdr(10)?(?![a-z0-9+])""") -> "HDR"; else -> null }?.let { tags += it }
    when { has("""(?<![a-z0-9])av1(?![a-z0-9])""") -> "AV1"; has("""(?<![a-z0-9])(hevc|[xh]\.?265)(?![a-z0-9])""") -> "HEVC"; has("""(?<![a-z0-9])(avc|[xh]\.?264)(?![a-z0-9])""") -> "H.264"; else -> null }?.let { tags += it }
    val size = sizeIn.find(name)?.let { m -> "${m.groupValues[1].replace(',', '.')} ${m.groupValues[2].uppercase().replace("I", "")}" }
    // Its parts: between marks and between dots, bars and lines. A number alone keeps its mark (👤 120 is who share it).
    val parts = ArrayList<String>()
    var mark = ""; val part = StringBuilder()
    fun end() {
        for (p in part.split('•', '·', '|', '\n', '\t')) {
            val x = p.trim().trim('-', '–', ',', ':', '~').trim()
            if (x.isNotEmpty()) parts += if (mark.isNotEmpty() && x.all { it.isDigit() || it in ".,%" }) "$mark $x" else x
            mark = ""
        }
        part.clear()
    }
    var i = 0
    while (i < name.length) {
        if (isMark(name[i])) { end(); val from = i; while (i < name.length && (isMark(name[i]) || name[i] == ' ')) i++; mark = name.substring(from, i).trim() }
        else { part.append(name[i]); i++ }
    }
    end()
    val said = HashSet<String>(); val rest = ArrayList<String>()
    fun key(s: String) = s.lowercase().replace(Regex("[^a-z0-9+]"), "")
    tags.forEach { said += key(it) }
    for (p in parts) {
        val k = key(p)
        when {
            k.isEmpty() || k in said -> {}
            size != null && sizeIn.matchEntire(p) != null -> {}
            Regex("""(2160p|4k|uhd|1440p|1080p|fhd|720p|576p|480p|360p|240p|dv|dovi|dolby ?vision|hdr10\+?|hdr|av1|hevc|[xh]\.?265|avc|[xh]\.?264)""", RegexOption.IGNORE_CASE).matches(p) -> {}
            techWord.matches(p) -> { tags += p; said += k }
            else -> { rest += p; said += k }
        }
    }
    // A file's name (The.Odyssey.2026.1080p.WEB-DL) and what is already a tag go from its name to what it says.
    val words = rest.firstOrNull()?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
    val file = words.filter { w -> w.count { it == '.' } >= 2 && w.length > 12 }
    val head = words.filter { w -> w !in file && key(w) !in tags.map(::key) }.joinToString(" ")
    if (file.isEmpty() || head.isEmpty()) return StreamFace(rest.firstOrNull() ?: name.trim(), size, tags, rest.drop(1), height, given.trim())
    return StreamFace(head, size, tags, file + rest.drop(1), height, given.trim())
}

/**
 * Streams to pick one from, in [groups] (see [arranged]): by their height (4K, 1080p, then those that don't say) or what
 * gave them, under its name, or in one list without one; every size in one column, with a bar for it
 * beside the biggest of them all. Nothing is cut short. [first] is what a remote starts on.
 */
@Composable
fun StreamChoices(faces: List<StreamFace>, groups: List<StreamGroup>, first: FocusRequester, modifier: Modifier, state: androidx.compose.foundation.lazy.LazyListState, held: Int, again: FocusRequester, /** More may come: the shape of one more at the end. */ more: Boolean, hold: ((Int) -> Unit)? = null, /** Each one's buttons at its end (a computer's; elsewhere, another app's alone). */ quick: ((Int) -> List<RowAction>)? = null, pick: (Int) -> Unit) {
    val type = LocalType.current
    val whole = LocalStore.current.prefs.wholeStreamNames
    val biggest = faces.maxOfOrNull { it.bytes } ?: 0.0
    val top = groups.firstOrNull()?.rows?.firstOrNull()
    // Buttons at the rows' ends where there is room for them beside the names; else the dots alone, as before.
    BoxWithConstraints(modifier.fillMaxWidth()) { val roomy = maxWidth >= 520.dp
    Margins(60.dp, 60.dp) { LazyColumn(Modifier.fillMaxWidth().scrollBar(state), state, PaddingValues(24.dp, 0.dp, 24.dp, 10.dp)) {
        for (g in groups) {
            if (g.name != null) item(key = "n" + g.key) {
                Row(Modifier.padding(start = 2.dp, top = 14.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
                    Txt(g.name, type.label.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), Modifier.weight(1f, fill = false), maxLines = 2)
                    Txt(counted(g.rows.size, "stream"), type.small, Modifier.padding(bottom = 1.dp))
                }
            }
            item(key = "g" + g.key) {
                Column(Modifier.fillMaxWidth().padding(top = if (g.name == null) 12.dp else 0.dp).clip(RoundedCornerShape(16.dp)).background(Ink.line)) {
                    g.rows.forEachIndexed { n, i -> StreamRow(faces[i], whole, biggest, n > 0, roomy, (if (i == top) Modifier.focusRequester(first) else Modifier).then(if (i == held) Modifier.focusRequester(again) else Modifier), hold?.let { { it(i) } },
                        // Narrow (a phone), a lone one only: another app's.
                        if (quick != null) remember(faces[i]) { quick(i) }.takeIf { roomy || it.size == 1 }.orEmpty() else emptyList()) { pick(i) } }
                }
            }
        }
        if (more) item(key = "more") { Column(Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(16.dp)).background(Ink.lineAt(.6f))) { RowComing() } }
    } } }
}

/**
 * A stream's [actions] as one slim pill of small buttons, a hairline between them, under its quality and size at its row's end (a
 * computer's: issue 31), what each does said under the mouse. Keys come to them from the row with Right ([into] is the first's) and go
 * back to it with Left from the first ([back]).
 */
@Composable
fun RowActions(actions: List<RowAction>, into: FocusRequester, back: FocusRequester) {
    val pill = RoundedCornerShape(50)
    Row(Modifier.height(IntrinsicSize.Min).background(Ink.ivory.copy(alpha = if (Ink.light) .05f else .06f), pill).border(1.dp, Ink.ivory.copy(alpha = .08f), pill).padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
        actions.forEachIndexed { k, a ->
            var over by remember { mutableStateOf(false) }
            if (k > 0) Box(Modifier.width(1.dp).padding(vertical = 6.dp).fillMaxHeight().background(Ink.ivory.copy(alpha = .08f)))
            Box(Modifier.then(if (k == 0) Modifier.focusRequester(into).onPreviewKeyEvent { e ->
                e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft && runCatching { back.requestFocus(); true }.getOrDefault(false)
            } else Modifier)
                .pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); when (e.type) { PointerEventType.Enter -> over = true; PointerEventType.Exit, PointerEventType.Press -> over = false } } } }
                .pressable(15.dp) { over = false; a.run() }
                .semantics { contentDescription = a.label }
                .size(34.dp, 30.dp), Alignment.Center) {
                Icon(a.icon, 15.dp, if (over) Ink.ivory else Ink.ivory.copy(alpha = .85f))
                if (over) HoverTip(a.label)
            }
        }
    }
}

/** Streamlah or one of the other players this computer has, for the stream chosen (and those after: [Prefs.player]); none where it has none. */
@Composable
private fun PlaysIn(modifier: Modifier) {
    val store = LocalStore.current
    val players by produceState(emptyList<Pair<String, String>>()) { value = runCatching { store.platform.players() }.getOrDefault(emptyList()) }
    if (players.isEmpty()) return
    val ids = listOf<String?>(null) + players.map { it.first }
    Row(modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Txt(tr("Plays in"), LocalType.current.small, maxLines = 1)
        SlidingChoice(listOf("Streamlah") + players.map { it.second }, ids.indexOf(store.prefs.player).coerceAtLeast(0), height = 36.dp, ground = Ink.line) { i -> store.setPrefs { it.copy(player = ids[i]) } }
    }
}

/** A gentle light passing over the shape of what is still to come; still with light graphics. */
@Composable
private fun Modifier.shining(shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(6.dp)): Modifier {
    val base = Ink.ivory.copy(alpha = .07f); val lit = Ink.ivory.copy(alpha = .16f)
    if (LocalStore.current.still) return background(base, shape)
    val at by androidx.compose.animation.core.rememberInfiniteTransition().animateFloat(-1f, 2f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1600, easing = androidx.compose.animation.core.LinearEasing)))
    return clip(shape).drawBehind {
        val x = at * size.width
        drawRect(Brush.linearGradient(listOf(base, lit, base), Offset(x - size.width * .6f, 0f), Offset(x + size.width * .6f, 0f)))
    }
}

/** One stream's shape: its name, a line of facts, its badges, its size. */
@Composable
private fun RowComing() = Row(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth(.4f).height(13.dp).shining())
        Box(Modifier.fillMaxWidth(.75f).height(9.dp).shining())
        Box(Modifier.fillMaxWidth(.55f).height(11.dp).shining())
    }
    Box(Modifier.width(56.dp).height(14.dp).shining())
}

/** Before any stream has come: the shapes of the tabs, the quality switch and a few streams, where they will be. */
@Composable
private fun ColumnScope.StreamsComing() {
    Row(Modifier.padding(horizontal = 26.dp, vertical = 12.dp), Arrangement.spacedBy(18.dp)) { for (w in listOf(40, 84, 72, 96)) Box(Modifier.width(w.dp).height(14.dp).shining()) }
    Box(Modifier.padding(horizontal = 24.dp).width(220.dp).height(40.dp).shining(RoundedCornerShape(12.dp)))
    Column(Modifier.padding(horizontal = 24.dp).padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Ink.lineAt(.6f))) {
        repeat(4) { n -> if (n > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.panel)); RowComing() }
    }
}

/** A name as its source wrote it, by lines: the first over the others. */
fun givenLines(f: StreamFace): List<String> = (f.lines ?: f.given).lines().map { it.trim() }.filter { it.isNotEmpty() }

private val fileEnd = Regex("""(?i)\.(mkv|mp4|avi|webm|ts|m2ts|mov|m4v)$""")
/** A line that is the file's name: marked so, ending as one, or written with dots for spaces (The.Odyssey.2026.1080p). */
internal fun isFileLine(l: String) = l.startsWith("📄") || fileEnd.containsMatchIn(l) || l.split(' ').any { w -> w.length > 15 && w.count { it == '.' } >= 3 && !w.startsWith("http") }

/** The lines under a name's first: lighter than it, and the file's name, where it is the last, quieter still. */
@Composable
internal fun GivenLines(rest: List<String>, modifier: Modifier = Modifier) {
    val type = LocalType.current; val style = type.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Normal, lineHeight = 19.sp, color = Ink.ivory.copy(alpha = .86f))
    val file = rest.lastOrNull()?.takeIf(::isFileLine); val said = if (file != null) rest.dropLast(1) else rest
    Column(modifier) {
        if (said.isNotEmpty()) Txt(said.joinToString("\n"), style, maxLines = 16)
        if (file != null) Txt(file, type.small.copy(lineHeight = 18.sp), maxLines = 6)
    }
}

/** One stream: its name, all it says and what it is, and its size with how it stands to the biggest. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StreamRow(f: StreamFace, /** Its name as given, rather than tidied ([Prefs.wholeStreamNames]). */ whole: Boolean, biggest: Double, ruled: Boolean, /** Room for its size and buttons beside all its lines; else they are beside the first alone. */ roomy: Boolean, modifier: Modifier, onHold: (() -> Unit)?, /** Buttons at its end. */ quick: List<RowAction>, onClick: () -> Unit) {
    val type = LocalType.current; val rule = Ink.panel; val accent = Ink.pandan; val track = Ink.ivory.copy(alpha = .1f)
    // A television's remote holds OK for them; a finger or a mouse has the dots too. A computer keeps them while its keys are
    // used: the mouse is still at hand, and the row doesn't change its width under the arrows.
    val dots = onHold != null && !LocalStore.current.platform.isTv
    // The one a remote or the arrows are on: lit whole and ringed within, as the card around the rows would cut a ring outside
    // it down to a line.
    var lit by remember { mutableStateOf(false) }
    val card = RoundedCornerShape(16.dp)
    // Its buttons, Right from the row; Left from the first comes back.
    val self = remember { FocusRequester() }; val into = remember { FocusRequester() }
    val lines = if (whole && f.given.isNotEmpty()) remember(f) { givenLines(f) } else emptyList()
    // As given, on a phone: its size, buttons and dots beside its first line, the others the row's whole width.
    val below = !roomy && lines.size > 1
    val sized = @Composable {
        if (f.size != null) Txt(f.size, type.label.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold))
        if (f.size != null && biggest > 0) Box(Modifier.padding(top = 6.dp).width(56.dp).height(4.dp).drawBehind {
            val r = CornerRadius(2.dp.toPx())
            drawRoundRect(track, cornerRadius = r)
            drawRoundRect(accent, size = Size(size.width * (f.bytes / biggest).toFloat().coerceIn(.06f, 1f), size.height), cornerRadius = r)
        })
    }
    Column(
        modifier.fillMaxWidth().onFocusChanged { lit = it.hasFocus }
            .then(if (quick.isEmpty()) Modifier else Modifier.focusRequester(self).onPreviewKeyEvent { k ->
                k.type == KeyEventType.KeyDown && k.key == Key.DirectionRight && runCatching { into.requestFocus(); true }.getOrDefault(false)
            }).then(if (lit) Modifier.background(accent.copy(alpha = if (Ink.light) .14f else .12f), card) else Modifier)
            .pressable(0.dp, inside = card, onLong = onHold, onClick = onClick)
            .drawBehind { if (ruled) drawRect(rule, Offset.Zero, Size(size.width, 1.dp.toPx())) }
            .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), if (lines.isEmpty()) Alignment.CenterVertically else Alignment.Top) {
            if (lines.isNotEmpty()) Column(Modifier.weight(1f)) {
                Txt(lines[0], type.label.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Bold, lineHeight = 20.sp), maxLines = 12)
                if (!below && lines.size > 1) GivenLines(lines.drop(1), Modifier.padding(top = 2.dp))
            }
            else Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Txt(f.head, type.label.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Bold, lineHeight = 19.sp), maxLines = 6)
                // What the badges don't say, in a line; then the badges.
                val facts = remember(f) { factsOf(f) }; val badges = remember(f) { badgesOf(f) }
                if (facts.isNotEmpty()) Txt(facts.joinToString("  ·  "), type.small.copy(lineHeight = 16.sp), maxLines = 10)
                StreamBadges(badges, Modifier.padding(top = 5.dp))
            }
            if (below) { if (f.size != null) Column(horizontalAlignment = Alignment.End) { sized() }; if (quick.isNotEmpty()) RowActions(quick, into, self) }
            else if (f.size != null || quick.isNotEmpty()) Column(horizontalAlignment = Alignment.End) {
                sized()
                // Its buttons under its size: the row's end one tidy column.
                if (quick.isNotEmpty()) Box(Modifier.padding(top = 10.dp)) { RowActions(quick, into, self) }
            }
            if (dots) Box(Modifier.offset(x = 6.dp).size(32.dp).pressable(16.dp, onClick = onHold!!), Alignment.Center) { Icon(Icons.dots, 18.dp, Ink.mute) }
        }
        if (below) GivenLines(lines.drop(1), Modifier.padding(top = 2.dp))
    }
}

/** All a stream is, whole: what it is called, its address, kind, quality, file and the headers it is asked for with. */
fun streamDetails(s: Stream): List<Pair<String, String>> = listOfNotNull(
    tr("Name") to s.name,
    tr("Address") to s.url,
    tr("Type of stream") to s.type,
    heightName(s.quality)?.let { tr("Quality") to it },
    s.file?.let { tr("File") to it },
    s.headers.takeIf { it.isNotEmpty() }?.let { h -> tr("Headers") to h.entries.joinToString("\n") { "${it.key}: ${it.value}" } },
    if (s.drm) tr("Protection") to tr("Copy protected") else null,
)

@Composable
fun ListingScreen(s: Screen.Listing, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp
    val cardW = cardWidth(source = s.pager.items.firstOrNull()?.source); val grid = rememberAheadGrid()
    val across = Shapes.row(s.pager.items); val least = if (across) wideCard(cardW) else cardW; val tall = if (across) .5625f else 1.5f
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    LaunchedEffect(grid, s.pager) {
        snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to s.pager.items.size }.collect { (last, size) -> if (s.pager.failed == null && last >= size - 18) s.pager.next() }
    }
    if (store.platform.keys) LaunchedEffect(Unit) { if (s.opened == null || !back.take()) first.take() }
    Column(Modifier.fillMaxSize().ground().clearOfTop().padding(top = 28.dp)) {
        PageName(if (s.named) s.name else said(s.name), nav, Modifier.padding(horizontal = edge)); Txt(s.from, type.small, Modifier.padding(start = edge, top = 4.dp, bottom = 8.dp))
        // As many across as fit, each widened to fill the row: no gap left at its end.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) { val (cols, w) = filling(maxWidth - edge * 2, least, 14.dp, if (wide || across) 1 else 3)
        Margins(14.dp, 70.dp) { LazyVerticalGrid(
            GridCells.Fixed(cols), Modifier.fillMaxSize().scrollBar(grid), grid, PaddingValues(edge, 10.dp, edge, 60.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            val items = s.pager.items
            items(items.size, key = { items[it].url }, contentType = { 0 }) { i ->
                val t = items[i]
                PosterCard(t, w, if (s.opened == t.key) Modifier.focusRequester(back) else if (i == 0) Modifier.focusRequester(first) else Modifier, note = s.note?.invoke(t), tall = tall, keep = t.source != TRACKED) { s.opened = t.key; nav.openCatalogued(store, t) }
            }
            if (s.pager.more && s.pager.failed == null) items(7, contentType = { 1 }) { Bone(Modifier.size(w, w * tall), 10.dp) }
            else if (items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, contentType = { 2 }) {
                val why = s.pager.failed
                if (why != null) NotReached(why, s.pager.blocked, nav, Modifier.padding(top = 20.dp)) { s.pager.next() } else Txt(tr("Nothing found"), type.small, Modifier.padding(top = 20.dp))
            }
        } } }
    }
}
