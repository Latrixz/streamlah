package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Moving a title to another source, on the screen (Moving.kt; boards move-source-phone, -many and -wide). [MovePanel]: one title, first where
 * it can go, then what goes along. [MovingScreen]: a source's titles together: where to look, what was found, what came of it.
 */

/** Where [title] can move to. [screen]: its page, which the new one's takes the place of; [line]: one of many, whose place is chosen here and moved with the others. */
class MoveView(store: Store, val title: Title, val screen: Screen.DetailsOf? = null, val line: MoveMany.Line? = null, val many: MoveMany? = null) {
    val finder = MoveFinder(store, title)
    /** The one whose move is looked at. */
    var chosen by mutableStateOf<MoveTo?>(null)
    var keep by mutableStateOf(false); var busy by mutableStateOf(false)
    /** The one the focus was last on, come back to. */
    var at by mutableStateOf<String?>(null)
}

/** Whether moving [t] is offered: something of it is kept, and it can go somewhere. */
@Composable
internal fun offersMove(t: Title): Boolean {
    val store = LocalStore.current; val all = store.sources
    val can = remember(t.key, all) { store.canMove(t) && store.movesTo(t).isNotEmpty() }
    return can && (store.isSaved(t) || store.progress(t) != null || store.marks(t).isNotEmpty())
}
/** Several [titles] moved together, from [from] (a source's name) or chosen in the Library: where they were left, if they are being moved already. */
internal fun Nav.moveTitles(store: Store, from: String?, titles: List<Title>) {
    val now = store.moveMany; val keys = titles.mapTo(HashSet()) { it.key }
    if (now == null || now.stage == MoveMany.Stage.Done || now.lines.mapTo(HashSet()) { it.title.key } != keys) { now?.stop(); store.moveMany = MoveMany(store, from, titles) }
    push(Screen.Moving)
}
/** "Move its 24 titles", for the menu of what brings [sources]; null where none of them is kept here. */
internal fun moveDoing(store: Store, nav: Nav, name: String, sources: Set<String>, group: Int = 0): Doing? {
    val t = store.titlesFrom(sources); if (t.isEmpty()) return null
    return Doing(tr("Move its titles to another source"), Icons.elsewhere, group, note = tr("What you read and watched goes along"), value = t.size.toString()) { nav.moveTitles(store, name, t) }
}

/** Where one is, in words: "Chapter 148", "S2 E5". */
internal fun atSaid(e: Episode, read: Boolean): String = if (read) shownNumber(e)?.let { tr("Chapter {1}", it) } ?: e.name ?: "" else place(e.season, e.number) ?: e.name ?: ""
private val MoveFit.said get() = when (this) { MoveFit.Has -> tr("Has your place"); MoveFit.Short -> tr("Stops before it"); MoveFit.Unsure -> tr("Not sure it's the same"); MoveFit.Other -> tr("Looks like another title") }
private val MoveFit.hue: Color @Composable get() = when (this) { MoveFit.Has -> Ink.pandan; MoveFit.Short, MoveFit.Unsure -> Ink.mute; MoveFit.Other -> Ink.chili }
/** How far a place goes, and when its newest came: "Up to chapter 152 · 3 h ago". */
private fun farSaid(m: MoveTo, now: Long): String {
    val e = m.plan.last; val read = m.title.read
    return listOfNotNull(if (m.plan.film) factsSaid(m.facts).ifEmpty { null } else e?.let { if (it.number == null) it.name else if (read) tr("Up to chapter {1}", shownNumber(it) ?: it.number) else tr("Up to {1}", place(it.season, it.number) ?: "") },
        m.latest.takeIf { it in 1..now }?.let { ago(now - it) }).joinToString("  ·  ")
}

@Composable
fun BoxScope.MovePanel(v: MoveView, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val f = v.finder
    fun close() { if (nav.moveFor === v) { nav.moveFor = null; nav.closedSheet++; f.stop() } }
    LaunchedEffect(v) { if (f.asked == 0 && !f.busy) f.look() }
    val first = remember { FocusRequester() }
    val here = nav.moveFor === v && nav.sheet == null
    Panel(::close, slide, here) {
        store.platform.BackHandler(here && v.chosen != null) { v.chosen = null }
        val to = v.chosen
        if (to == null) MovePlaces(v, nav, first, here) { m ->
            v.at = m.title.key
            fun on() { val l = v.line; if (l != null) { v.many?.choose(l, m); close() } else v.chosen = m }
            if (m.fit != MoveFit.Short) on()
            else nav.sheet = Sheet(m.plan.last?.let { e -> (if (m.title.read) shownNumber(e) else null)?.let { tr("{1} stops at chapter {2}", m.source.name, it) } ?: tr("{1} stops at {2}", m.source.name, atSaid(e, m.title.read)) } ?: tr("Doesn't have your place"),
                listOfNotNull(m.plan.at?.let { youAt(it, m.title.read) }, tr("What you finished is marked already, should the rest be added there later.")).joinToString("\n"),
                listOf(tr("Choose another") to {}, tr("Move anyway") to { on() }))
        } else MoveWith(v, to, first, here) {
            if (v.busy) return@MoveWith
            v.busy = true
            store.scope.launch { try {
                val m = store.move(listOf(to.plan), v.keep)
                if (m == null) { store.notice = tr("Nothing was moved. Try again in a moment."); return@launch }
                close()
                val s = v.screen
                if (s != null && nav.stack.any { it === s }) nav.replace(s, Screen.DetailsOf(m.to))
                store.tell(tr("Moved to {1}. Tap to undo", to.source.name), Icons.elsewhere) { undoMoved(store, nav, m) }
            } finally { v.busy = false } }
        }
    }
}

/** [m] taken back, its new page giving its place to the old one's. */
private fun undoMoved(store: Store, nav: Nav, m: Moved) {
    if (store.moved !== m) return
    store.undoMove(m)
    nav.stack.lastOrNull { it is Screen.DetailsOf && it.title.key == m.to.key }?.let { nav.replace(it, Screen.DetailsOf(m.from)) }
    store.notice = tr("Back as it was")
}

/** On the page a title was just moved to: where it is from, and the way back. */
@Composable
fun MovedBand(t: Title, nav: Nav, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val m = store.moved?.takeIf { it.size == 1 && it.to.key == t.key } ?: return
    Row(modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(14.dp)).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp).testTag("movedBand"), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(Icons.check, 16.dp, Ink.pandan)
        Txt(store.source(m.from.source)?.let { tr("Moved from {1}", it.name) } ?: tr("Moved here with your place"), type.label, Modifier.weight(1f), 2)
        Button(tr("Undo")) { undoMoved(store, nav, m) }
    }
}

/** The places found, those that have where one is first. */
@Composable
private fun ColumnScope.MovePlaces(v: MoveView, nav: Nav, first: FocusRequester, here: Boolean, choose: (MoveTo) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val f = v.finder; val list = rememberLazyListState()
    val ranked = f.ranked; var typing by remember { mutableStateOf(false) }; val text = rememberTextFieldState(v.title.name); val field = remember { FocusRequester() }
    val lit = v.at?.takeIf { k -> ranked.any { it.title.key == k } } ?: ranked.firstOrNull()?.title?.key
    LaunchedEffect(here, ranked.isEmpty(), f.busy && ranked.isEmpty()) { if (here && !typing) first.take() }
    LaunchedEffect(typing) { if (typing) field.take() }
    val now = remember { store.platform.now() }; val at = remember(v) { store.placeIn(v.title) }
    MenuHead(tr("Move to another source"), v.title.name, listOfNotNull(at?.let { youAt(it, v.title.read).takeUnless { _ -> v.title.isFilm } },
        if (f.busy) tr("Checked {1} of {2}", f.asked, f.sources.size) else counted(f.sources.size, "source")).joinToString("  ·  "), Modifier.padding(horizontal = 24.dp), posterArt(v.title))
    LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(list).testTag("moves"), list, PaddingValues(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (fit in MoveFit.entries) {
            val of = ranked.filter { it.fit == fit }; if (of.isEmpty()) continue
            item(key = " $fit", contentType = 0) { Txt(fit.said, type.small.copy(color = fit.hue, fontWeight = FontWeight.Bold), Modifier.padding(start = 8.dp, top = 8.dp, bottom = 2.dp), 1) }
            items(of.size, key = { of[it].title.key }, contentType = { 1 }) { i ->
                val m = of[i]; val key = m.title.key
                Row((if (key == lit) Modifier.focusRequester(first) else Modifier).testTag("move").fillMaxWidth().pressable(14.dp, onFocus = { v.at = key }) { choose(m) }.background(Ink.lineAt(.45f), RoundedCornerShape(14.dp)).padding(8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    CompositionLocalProvider(LocalOnPanel provides true) { Poster(m.title, 40.dp, 60.dp, radius = 6.dp) }
                    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                        Txt(m.source.name, type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
                        farSaid(m, now).ifEmpty { null }?.let { Txt(it, type.small, maxLines = 2) }
                        // A name that isn't the very one is said, to be told apart.
                        if (fit == MoveFit.Other || !m.title.name.equals(v.title.name, true)) Txt(m.title.name, type.small.copy(color = Ink.ivory), maxLines = 2)
                    }
                    Icon(Icons.forward, 16.dp, Ink.mute)
                }
            }
        }
        if (f.busy) item(key = " busy", contentType = 2) { Row(Modifier.padding(8.dp, 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Busy(Modifier.width(30.dp)); Txt(tr("Still looking…"), type.small) } }
        else if (ranked.isEmpty()) item(key = " none", contentType = 2) { Txt(if (f.sources.isEmpty()) tr("No other source for this is installed.") else tr("None of your other sources has it. It may go by another name there."), type.small, Modifier.padding(8.dp, 10.dp), 4) }
        if (f.sources.isNotEmpty()) item(key = " name", contentType = 3) {
            if (typing) Field(text, tr("Its name there"), Modifier.padding(top = 6.dp).fillMaxWidth().focusRequester(field), ground = Ink.line) { text.text.toString().trim().ifEmpty { null }?.let { typing = false; v.at = null; f.look(it) } }
            else MenuCard(listOf(MenuRow(tr("Search by another name"), Icons.search, focus = first.takeIf { lit == null }) { typing = true }), Modifier.padding(top = 6.dp))
        } else item(key = " close", contentType = 3) { MenuCard(listOf(MenuRow(tr("Open Extensions"), Icons.sources, opens = true, focus = first.takeIf { lit == null }) { nav.moveFor = null; nav.closedSheet++; nav.push(Screen.Extensions()) })) }
    }
}

/** One thing that goes along: its sign, what it is, and how much of it. */
@Composable
private fun Along(icon: ImageVector, text: String, value: String? = null, note: String? = null, on: Color = Ink.pandan) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(icon, 18.dp, on)
        Column(Modifier.weight(1f)) { Txt(text, type.label, maxLines = 2); note?.let { Txt(it, type.small, Modifier.padding(top = 1.dp), 3) } }
        value?.let { Txt(it, type.label.copy(color = Ink.mute, textAlign = TextAlign.End), Modifier.widthIn(max = 150.dp), 2) }
    }
}

/** What goes along to [to], and the button. */
@Composable
private fun ColumnScope.MoveWith(v: MoveView, to: MoveTo, first: FocusRequester, here: Boolean, go: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val scope = rememberCoroutineScope(); val p = to.plan; val t = v.title; val scroll = rememberScrollState()
    val old = store.source(t.source)?.name ?: tr("The old source"); val new = to.source.name
    LaunchedEffect(here) { if (here) first.take() }
    val lists = remember(v) { listOfNotNull(tr("My list").takeIf { store.saved.library.any { it.key == t.key } }) + store.saved.collections.filter { c -> c.items.any { it.key == t.key } }.map { it.name } }
    val kept = remember(v) { store.downloads.all.count { it.title.key == t.key } }
    MenuHead(tr("What goes along"), t.name, null, Modifier.padding(horizontal = 24.dp), null)
    // The buttons are always in sight; a remote's Up and Down past them go through what is above.
    fun past(by: Float): Boolean { if (if (by < 0) !scroll.canScrollBackward else !scroll.canScrollForward) return false; scope.launch { scroll.animateScrollBy(by) }; return true }
    Column(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(scroll).verticalScroll(scroll).padding(horizontal = 24.dp).testTag("along")) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            @Composable fun side(x: Title, name: String) = Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                CompositionLocalProvider(LocalOnPanel provides true) { Poster(x, 36.dp, 54.dp, radius = 6.dp) }
                Txt(name, type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 2)
            }
            side(t, old); Icon(Icons.forward, 18.dp, Ink.pandan); side(to.title, new)
        }
        val read = t.read
        if (p.done > 0) if (p.film) Along(Icons.check, tr("Watched")) else Along(Icons.check, if (read) tr("Chapters read") else tr("Episodes watched"), p.done.toString())
        if (p.progress != null) Along(Icons.clock, tr("Your place"), p.progress.let { q -> if (p.film) null else atSaid(Episode(q.episode, q.season, q.number, q.data, null, null, null), read) },
            if (p.inside) (if (read) tr("The page you were at too") else tr("The minute you were at too")) else if (p.there == null) tr("The last one it has before yours") else null)
        if (p.bookmarks.isNotEmpty() || p.left > 0) Along(Icons.bookmarks, tr("Bookmarks"), p.bookmarks.size.toString(), if (p.left > 0) tr("{1} stay with the old one, as their place isn't on {2}", p.left, new) else null)
        if (lists.isNotEmpty()) Along(Icons.library, tr("Library"), lists.joinToString(", "))
        if (!p.film || !read) for (k in store.trackers.shown.keys) Along(Icons.check, k.label, null, tr("Goes on counting"))
        if (p.lost.isNotEmpty()) Along(Icons.info, tr("Not on {1}", new), p.lost.take(4).joinToString(", ") + if (p.lost.size > 4) " +${p.lost.size - 4}" else "", tr("Marked already, should they be added later"), Ink.mute)
        if (p.unknown > 0) Along(Icons.info, tr("Can't be told apart"), p.unknown.toString(), tr("Finished ones without a number, while {1} doesn't answer. They don't go along.", old), Ink.mute)
        if (kept > 0) Along(Icons.download, tr("Downloads"), kept.toString(), tr("Stay as they are, to play or read from Downloads"), Ink.mute)
    }
    Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp)) {
        Box(Modifier.onPreviewKeyEvent { e -> e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp && past(-220f) }) {
            MenuCard(listOf(MenuRow(store.source(t.source)?.let { tr("Keep it on {1} too", it.name) } ?: tr("Keep the old one too"), Icons.copy, note = tr("Else it leaves your Library there"), toggle = v.keep) { v.keep = !v.keep }))
        }
        Row(Modifier.padding(horizontal = 8.dp).onPreviewKeyEvent { e -> e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown && past(220f) }, Arrangement.spacedBy(10.dp)) {
            Button(if (v.busy) tr("Moving…") else tr("Move to {1}", new), Icons.elsewhere, Look.Primary, Modifier.weight(1f, fill = false).focusRequester(first).testTag("moveGo"), !v.busy, onClick = go)
            Button(tr("Back")) { v.chosen = null }
        }
    }
}

/** Many moved together. */
@Composable
fun MovingScreen(nav: Nav) {
    val store = LocalStore.current; val m = store.moveMany
    // Its space locked, or another profile in: nothing of it is shown.
    LaunchedEffect(m == null) { if (m == null) nav.leave(Screen.Moving) }
    Box(Modifier.fillMaxSize().ground().clearOfTop()) { if (m != null) when (m.stage) { MoveMany.Stage.Where -> MoveWhere(m, nav); MoveMany.Stage.Done -> MoveDone(m, nav); else -> MoveFound(m, nav) } }
}

/** The page's heading, what is under it, and its buttons: at the top beside each other where it is wide, else at the foot. */
@Composable
private fun MovePage(name: String, under: String?, nav: Nav, onBack: (() -> Unit)? = null, keys: @Composable RowScope.() -> Unit, foot: String? = null, list: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) {
    val wide = LocalWide.current; val type = LocalType.current; val edge = if (wide) 48.dp else 18.dp
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = if (wide) 24.dp else 10.dp, bottom = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { PageName(name, nav, onBack = onBack); under?.let { Txt(it, type.small, Modifier.padding(top = 4.dp), 3) }; if (wide && foot != null) Txt(foot, type.small, Modifier.padding(top = 2.dp), 2) }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), content = keys)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(list).testTag("moving"), list, PaddingValues(start = edge, end = edge, bottom = 24.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
        if (!wide) Column(Modifier.fillMaxWidth().background(Ink.raised).navigationBarsPadding().padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), content = keys); foot?.let { Txt(it, type.small, maxLines = 2) }
        }
    }
}
private fun LazyListScope.head(text: String) = item(key = " h$text", contentType = 0) { Txt(text, LocalType.current.row, Modifier.padding(top = 12.dp, bottom = 4.dp), 2) }

@Composable
private fun MoveWhere(m: MoveMany, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(m) { first.take() }
    val n = m.lines.size
    MovePage(tr("Where to look"), if (m.from != null) tr("{1} from {2}", counted(n, "title"), m.from) else counted(n, "title"), nav, keys = {
        Button(tr("Find them"), Icons.search, Look.Primary, Modifier.focusRequester(first).testTag("moveFind"), m.order.isNotEmpty()) {
            m.find { if (nav.stack.lastOrNull() !== Screen.Moving) store.tell(tr("{1} of {2} found. Tap to see them", m.lines.count { it.to != null }, m.lines.size), Icons.elsewhere) { if (store.moveMany === m && nav.stack.none { it === Screen.Moving }) nav.push(Screen.Moving) } }
        }
    }) {
        if (m.sources.isEmpty()) item { Txt(tr("No other source for this is installed."), type.body, maxLines = 3) }
        else {
            item(key = " how") { Column(Modifier.widthIn(max = 720.dp)) {
                Txt(tr("Press the sources to look in, the best one first."), type.small, Modifier.padding(bottom = 10.dp), 3)
                SlidingChoice(listOf(tr("First that has it"), tr("Goes furthest")), if (m.most) 1 else 0, fill = !LocalWide.current) { m.most = it == 1 }
                Spacer(Modifier.height(8.dp))
            } }
            items(m.sources.size, key = { m.sources[it].first.id }) { i ->
                val (s, have) = m.sources[i]; val at = m.order.indexOf(s.id); val on = at >= 0; val shape = RoundedCornerShape(14.dp)
                Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().pressable(14.dp) { m.pick(s.id) }.testTag("moveSource").background(Ink.raised, shape).then(if (on) Modifier.background(Ink.pandan.copy(alpha = .1f), shape) else Modifier).padding(12.dp, 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp).then(if (on) Modifier.background(Ink.pandan, CircleShape) else Modifier.border(2.dp, Ink.mute.copy(alpha = .6f), CircleShape)), Alignment.Center) { if (on) Txt("${at + 1}", type.small.copy(color = Ink.on, fontWeight = FontWeight.Bold)) }
                    Logo(s.iconUrl, s.name, 38.dp)
                    Column(Modifier.weight(1f)) {
                        Txt(s.name, type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
                        (if (store.notWorking(s.id)) tr("Didn't work when last checked") else if (have > 0) tr("{1} of your titles are from here", have) else null)?.let { Txt(it, type.small, maxLines = 2) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoveFound(m: MoveMany, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val first = remember { FocusRequester() }; val finding = m.stage == MoveMany.Stage.Finding
    // Not taken from a line the person is on as the last ones come.
    if (store.platform.keys) LaunchedEffect(finding, nav.closedSheet == 0) { first.take() }
    val n = m.lines.size; val go = m.chosen.size; val found = m.lines.count { it.to != null }; val stay = n - go
    MovePage(if (finding) tr("Finding them…") else tr("{1} of {2} found", found, n), if (finding) tr("{1} of {2}", m.asked, n) + "  ·  " + tr("You can leave this page meanwhile") else m.from?.let { tr("From {1}", it) }, nav, keys = {
        if (finding) Button(tr("Stop"), Icons.close, modifier = Modifier.focusRequester(first)) { m.stop() }
        else {
            Button(if (m.busy) tr("Moving…") else tr("Move {1}", go), Icons.elsewhere, Look.Primary, Modifier.focusRequester(first).testTag("moveAll"), go > 0 && !m.busy) { m.go() }
            Button(tr("Where to look"), Icons.sources) { m.stage = MoveMany.Stage.Where }
        }
    }, foot = if (!finding && stay > 0) tr("{1} stay where they are for now", counted(stay, "title")) else null) {
        if (finding) item(key = " bar") { Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Ink.line)) { Box(Modifier.fillMaxWidth(m.asked / n.toFloat().coerceAtLeast(1f)).fillMaxHeight().background(Ink.pandan)) } }
        fun part(name: String, all: List<MoveMany.Line>) {
            if (all.isEmpty()) return
            head("$name  ·  ${all.size}")
            items(all.size, key = { all[it].title.key }, contentType = { 1 }) { MoveLine(m, all[it], finding, nav) }
        }
        part(tr("Have a look"), m.look); part(tr("Ready"), m.ready); part(tr("Not found"), m.missing)
    }
}

/** One of them: ticked or not, where it goes, and the way to another place. */
@Composable
private fun MoveLine(m: MoveMany, l: MoveMany.Line, finding: Boolean, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val to = l.to; val shape = RoundedCornerShape(14.dp); val now = remember { store.platform.now() }
    Row(Modifier.widthIn(max = 980.dp).fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Row(Modifier.weight(1f).pressable(14.dp) { if (to != null) l.on = !l.on else if (!finding) nav.moveFor = MoveView(store, l.title, line = l, many = m) }.testTag("moveLine").background(Ink.raised, shape).padding(10.dp, 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (to != null) TickBox(l.on)
            Poster(l.title, 36.dp, 54.dp, radius = 6.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Txt(l.title.name, type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 2)
                if (to != null) Txt(to.source.name + "  ·  " + farSaid(to, now), type.small, maxLines = 2)
                else { Txt(tr("None of the sources looked in has it"), type.small, maxLines = 2); if (!finding) Txt(tr("Look elsewhere"), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.SemiBold), maxLines = 1) }
                to?.why?.let { Txt(it, type.small.copy(color = Ink.ivory), maxLines = 2) }
            }
            if (to == null && !finding) Icon(Icons.forward, 16.dp, Ink.mute)
        }
        // On a phone a sign, its line needing the room.
        if (!finding && to != null) { val change = { nav.moveFor = MoveView(store, l.title, line = l, many = m) }
            if (LocalWide.current) Button(tr("Change"), onClick = change)
            else Box(Modifier.semantics { contentDescription = tr("Change") }.pressable(14.dp, onClick = change).background(Ink.raised, shape).size(46.dp, 70.dp), Alignment.Center) { Icon(Icons.sources, 18.dp, Ink.ivory) } }
    }
}

@Composable
private fun MoveDone(m: MoveMany, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val first = remember { FocusRequester() }; val moved = m.moved ?: return
    if (store.platform.keys) LaunchedEffect(moved) { first.take() }
    val by = remember(moved) { moved.plans.groupingBy { it.to.source }.eachCount().entries.sortedByDescending { it.value } }
    MovePage(tr("{1} moved", counted(moved.size, "title")), tr("What you read and watched goes along"), nav, keys = {
        Button(tr("Open the Library"), Icons.library, Look.Primary, Modifier.focusRequester(first)) { store.moveMany = null; nav.downloadsPart = false; nav.stack.clear(); nav.tab = Tab.Library }
        if (store.moved === moved) Button(tr("Undo all")) { m.undo() }
    }) {
        items(by.size, key = { by[it].key }) { i -> val s = store.source(by[i].key)
            Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(14.dp)).padding(12.dp, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Logo(s?.iconUrl, s?.name ?: by[i].key, 38.dp); Txt(s?.name ?: by[i].key, type.label, Modifier.weight(1f)); Txt(by[i].value.toString(), type.label.copy(color = Ink.mute)) }
        }
        if (m.lines.isNotEmpty()) {
            head(tr("Still where they were") + "  ·  ${m.lines.size}")
            items(m.lines.size, key = { m.lines[it].title.key }, contentType = { 1 }) { MoveLine(m, m.lines[it], false, nav) }
            if (m.chosen.isNotEmpty()) item(key = " more") { Button(tr("Move {1}", m.chosen.size), Icons.elsewhere, Look.Primary, enabled = !m.busy) { m.go() } }
        }
    }
}
