package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class PartyView { Room, Chat }

/** A round picture. */
@Composable
fun Face(avatar: Int, size: Dp) = Box(Modifier.clip(CircleShape)) { Avatar(avatar, size) }

/** What a party away from the player is doing, as one line; null where there is nothing to say. */
fun lobby(p: Party): String? {
    if (!p.active || p.hasPlayer) return null
    val r = p.room
    if (r == null || p.line == PartyLine.Lost) return if (r == null) tr("Connecting to the party") else tr("Reconnecting to the party")
    val m = r.media ?: return if (r.isHost) tr("Open a title and press Play to start") else tr("Waiting for the host to start")
    return when (m.key) { p.finding -> tr("Opening {1}", m.label); p.missing -> tr("{1} isn't on your sources. Add {2} to watch along", m.title, m.source); else -> tr("They are watching {1}", m.label) }
}

/** Beside the page or the video: the room, or its chat. */
@Composable
fun BoxScope.PartyDrawer(nav: Nav, view: PartyView, slide: Modifier = Modifier) {
    val store = LocalStore.current; val wide = LocalWide.current
    fun close() { nav.party = null; nav.closedSheet++ }
    store.platform.BackHandler(true, ::close)
    Box(Modifier.fillMaxSize().clickable(null, null) { close() }.focusProperties { canFocus = false })
    val shape = if (wide) RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    // A phone's sheet: held by its handle, it goes down to close, up to the whole screen (as it does for the keyboard), and back.
    var full by remember { mutableStateOf(false) }
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // Where the finger has it, followed exactly; let go, it springs back, or goes on down from there and only then closes
    // (closing at once while it sprang back jerked it).
    val pull = remember { androidx.compose.animation.core.Animatable(0f) }
    val moves = rememberCoroutineScope()
    var tallPx by remember { mutableIntStateOf(0) }
    val tall by androidx.compose.animation.core.animateFloatAsState(if (full || typing) 1f else .66f)
    Column((if (wide) Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(392.dp) else Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top)).padding(top = 36.dp).fillMaxHeight(tall).onSizeChanged { tallPx = it.height }.offset { IntOffset(0, pull.value.coerceAtLeast(0f).toInt()) }).then(slide).imePadding().background(Color(0xFA101319), shape).border(1.dp, Color(0x1FFFFFFF), shape).pointerInput(Unit) { detectTapGestures { } }.then(if (wide) Modifier.clearOfTop().padding(top = 20.dp) else Modifier).keepsFocus()) {
        if (!wide) Box(Modifier.fillMaxWidth().height(28.dp).pointerInput(Unit) {
            val far = 110.dp.toPx(); val up = 60.dp.toPx()
            detectVerticalDragGestures(
                onDragEnd = {
                    val at = pull.value
                    moves.launch {
                        if (at > far) { pull.animateTo(tallPx.toFloat().coerceAtLeast(at), androidx.compose.animation.core.tween(160)); close(); return@launch }
                        if (at < -up) full = true else if (full && at > up) full = false
                        pull.animateTo(0f, androidx.compose.animation.core.spring())
                    }
                },
                onDragCancel = { moves.launch { pull.animateTo(0f, androidx.compose.animation.core.spring()) } },
            ) { c, by -> c.consume(); moves.launch { pull.snapTo(pull.value + by) } }
        }, Alignment.Center) { Box(Modifier.size(40.dp, 5.dp).background(Color(0x59FFFFFF), RoundedCornerShape(3.dp))) }
        if (view == PartyView.Chat && store.party.active) ChatView(nav, ::close) else RoomView(nav, ::close)
    }
}

private val ivory = Color(0xFFF5F1E8); private val mute = Color(0xFFA4A59F); private val raised = Color(0xFF1E2128)

@Composable
private fun Head(title: String, note: String?, nav: Nav, other: PartyView, onClose: () -> Unit) {
    val type = LocalType.current; val party = LocalStore.current.party
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 14.dp, bottom = 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Txt(title, type.title.copy(color = ivory)); if (note != null) Txt(note, type.small.copy(color = mute), Modifier.padding(top = 2.dp)) }
        if (party.active) Box(Modifier.pressable(21.dp) { nav.party = other }.size(42.dp), Alignment.Center) { Icon(if (other == PartyView.Chat) Icons.chat else Icons.people, 20.dp, ivory) }
        Box(Modifier.pressable(21.dp, onClick = onClose).size(42.dp), Alignment.Center) { Icon(Icons.close, 18.dp, ivory) }
    }
}

@Composable
private fun RoomView(nav: Nav, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val p = store.party; val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    val typed = remember { TextFieldState() }
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(p.active, p.room != null) { first.take() }
    fun go(f: suspend () -> String?) { if (!busy) scope.launch { busy = true; said = null; try { said = f() } finally { busy = false } } }
    val me = store.profile
    val r = if (p.active) p.room else null
    Head(tr("Watch party"), r?.let { if (it.members.size == 1) tr("Just you so far") else tr("{1} people", it.members.size) }, nav, PartyView.Chat, onClose)
    Margins(60.dp, 70.dp) { LazyColumn(Modifier.fillMaxSize().focusGroup(), contentPadding = PaddingValues(24.dp, 4.dp, 24.dp, 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        fun note(text: String, colour: Color = mute) = item { Txt(text, type.small.copy(color = colour), maxLines = 5) }
        if (!p.active) {
            note(tr("Watch in step with others. Each device plays from its own source; only play, pause and the place are shared."))
            item { PartyButton(tr("Start a watch party"), true, Modifier.focusRequester(first)) { go { p.start(me.name, me.avatar) } } }
            item { Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Field(typed, tr("Party code"), Modifier.weight(1f), ImeAction.Done, ground = raised) { go { p.join(typed.text.toString(), me.name, me.avatar) } }; PartyButton(tr("Join"), false) { go { p.join(typed.text.toString(), me.name, me.avatar) } } } }
            (said ?: p.problem?.words)?.let { note(it, Color(0xFFFF8A70)) }
            if (busy) note(tr("One moment"))
        } else {
            item { Row(Modifier.fillMaxWidth().background(raised, RoundedCornerShape(18.dp)).padding(14.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                QrPicture(partyLink(p.code.orEmpty()), 112.dp)
                Column(Modifier.weight(1f)) { Txt(prettyParty(p.code.orEmpty()), type.title.copy(color = ivory, letterSpacing = 2.sp)); Txt(tr("Others enter this under Watch party in Settings, in StreamLah or SkyStream Dev."), type.small.copy(color = mute), Modifier.padding(top = 4.dp), 4) }
            } }
            if (r == null) note(if (p.line == PartyLine.Lost) tr("Reconnecting to the party") else tr("Connecting"))
            else {
                item { Txt(r.media?.label ?: if (r.isHost) (if (nav.partyPlay != null) tr("Share the code, then start when you are ready.") else tr("Open a title and press Play to start.")) else tr("Waiting for the host to start."), type.label.copy(color = ivory), Modifier.padding(vertical = 4.dp), 2) }
                val play = nav.partyPlay
                if (!p.hasPlayer && (r.media != null && p.finding != r.media.key || r.media == null && r.isHost && play != null)) item { PartyButton(if (r.media == null) tr("Start watching") else tr("Watch"), true, Modifier.focusRequester(first)) { onClose(); if (r.media == null) play?.invoke() else p.reopen() } }
                if (p.missing != null && p.missing == r.media?.key) note(tr("{1} isn't on your sources. Add {2} to watch along.", r.media?.title, r.media?.source), Color(0xFFFF8A70))
                val mine = p.otherCut; val theirs = r.cut
                if (mine != null && theirs != null) item { Column(Modifier.fillMaxWidth().background(raised, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(10.dp)) {
                    Txt(tr("Your video is another version ({1}, the host's is {2}), so the same time may not be the same picture. Move yours until they match.", clock((mine.length * 1000).toLong()), clock((theirs.length * 1000).toLong())), type.small.copy(color = ivory), maxLines = 6)
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        for (s in listOf(-5, -1)) PartyButton("$s s", false) { p.shiftTo(p.shift + s) }
                        Txt("${p.shift.roundToInt()} s", type.label.copy(color = ivory, textAlign = TextAlign.Center), Modifier.weight(1f))
                        for (s in listOf(1, 5)) PartyButton("+$s s", false) { p.shiftTo(p.shift + s) }
                    }
                } }
                items(r.members.size, key = { r.members[it].id }) { i ->
                    val m = r.members[i]; val you = m.id == r.you
                    val state = when { m.away -> tr("Away"); r.media != null && !m.watching -> tr("Not watching right now"); r.media != null && (m.id in r.waiting || !m.ready) -> if (m.slow) tr("Slow connection, catching up") else tr("Loading"); else -> null }
                    val off = m.id in p.muted
                    Row((if (i == 0 && (p.hasPlayer || r.media == null && play == null)) Modifier.focusRequester(first) else Modifier).fillMaxWidth().pressable(14.dp) { if (!you) p.mute(m.id, !off) }.padding(8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Box(Modifier.alpha(if (m.away) .45f else 1f)) { Face(m.avatar, 38.dp) }
                        Column(Modifier.weight(1f)) { Txt(if (you) tr("{1} (you)", m.name) else m.name, type.label.copy(color = ivory)); val under = if (off) tr("Messages hidden") else state; if (under != null) Txt(under, type.small.copy(color = mute), Modifier.padding(top = 2.dp)) }
                        if (m.id == r.host) Txt(tr("Host"), type.small.copy(color = Color(0xFF0B0C0F)), Modifier.background(Ink.pandan, RoundedCornerShape(10.dp)).padding(horizontal = 9.dp, vertical = 3.dp))
                        else if (!you) Txt(if (off) tr("Show") else tr("Hide messages"), type.small.copy(color = mute))
                    }
                }
                if (r.isHost) item { PartyPick(tr("Everyone can control playback"), if (r.everyone) tr("On") else tr("Off"), r.everyone) { p.everyone(!r.everyone) } } else if (!r.mayControl) note(tr("The host controls playback."))
            }
            item { PartyPick(tr("Messages over the video"), if (store.prefs.bullets) tr("On") else tr("Off"), store.prefs.bullets) { store.setPrefs { it.copy(bullets = !it.bullets) } } }
            if (store.prefs.bullets) {
                item { PartyPick(tr("Their size"), listOf(tr("Small"), tr("Medium"), tr("Large"))[store.prefs.bulletSize.coerceIn(0, 2)], false) { store.setPrefs { it.copy(bulletSize = (it.bulletSize + 1) % 3) } } }
                item { PartyPick(tr("Their speed"), listOf(tr("Slow"), tr("Medium"), tr("Fast"))[store.prefs.bulletSpeed.coerceIn(0, 2)], false) { store.setPrefs { it.copy(bulletSpeed = (it.bulletSpeed + 1) % 3) } } }
            }
            item { Box(Modifier.padding(top = 8.dp)) { PartyButton(tr("Leave the party"), false, colour = Color(0xFFFF8A70)) { p.leave(); onClose() } } }
        }
    } }
}

@Composable
private fun PartyButton(text: String, main: Boolean, modifier: Modifier = Modifier, colour: Color = ivory, onClick: () -> Unit) =
    Box(modifier.pressable(23.dp, if (main) ivory else Ink.pandan, onClick = onClick).background(if (main) Ink.pandan else raised, RoundedCornerShape(23.dp)).height(46.dp).padding(horizontal = 18.dp), Alignment.Center) { Txt(text, LocalType.current.label.copy(color = if (main) Color(0xFF0B0C0F) else colour)) }

@Composable
private fun PartyPick(name: String, value: String, on: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).background(raised, RoundedCornerShape(14.dp)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) { Txt(name, LocalType.current.label.copy(color = ivory), Modifier.weight(1f)); Txt(value, LocalType.current.small.copy(color = if (on) Ink.pandan else mute)) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.ChatView(nav: Nav, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val p = store.party
    val r = p.room; val log = p.log
    val list = rememberLazyListState(); val text = remember { TextFieldState() }; val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    LaunchedEffect(log.size) { if (log.isNotEmpty()) list.scrollToItem(log.lastIndex) }
    fun send() { val t = text.text.toString().trim(); if (t.isNotEmpty()) { p.say(t); text.setTextAndPlaceCursorAtEnd("") } }
    Head(tr("Chat"), r?.let { tr("{1} in the party", it.members.size) }, nav, PartyView.Room, onClose)
    LazyColumn(Modifier.weight(1f).fillMaxWidth().focusProperties { canFocus = false }, list, PaddingValues(24.dp, 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (log.isEmpty()) item { Txt(tr("No messages yet. Say hi!"), type.small.copy(color = mute)) }
        items(log, key = { it.n }) { c ->
            val mine = c.from == r?.you
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Face(c.avatar, 30.dp); Column { Txt(if (mine) tr("You") else c.name, type.small.copy(color = if (mine) Ink.pandan else mute)); Txt(c.text, type.label.copy(color = ivory), Modifier.padding(top = 2.dp), 6) } }
        }
    }
    Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 20.dp), Arrangement.spacedBy(10.dp)) {
        Margins(20.dp, 20.dp) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(6.dp, 4.dp)) { items(reactions) { e -> Box((if (e == reactions[0]) Modifier.focusRequester(first) else Modifier).pressable(19.dp) { p.react(e) }.size(38.dp), Alignment.Center) { Txt(e, type.row) } } } }
        Margins(20.dp, 20.dp) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(6.dp, 4.dp)) { items(phrases.map { tr(it) }) { x -> Box(Modifier.pressable(17.dp) { p.say(x) }.background(raised, RoundedCornerShape(17.dp)).height(34.dp).padding(horizontal = 14.dp), Alignment.Center) { Txt(x, type.small.copy(color = ivory)) } } } }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { Field(text, tr("Say something"), Modifier.weight(1f), ImeAction.Send, ground = raised) { send() }; PartyButton(tr("Send"), true) { send() } }
    }
}

/** Over the video: what the party waits for, what is said, and the faces. Nothing here takes a press. */
@Composable
fun BoxScope.PartyOverlay() {
    val store = LocalStore.current; val type = LocalType.current; val p = store.party
    if (!p.active) return
    val r = p.room
    if (store.prefs.bullets) Bullets()
    Floating()
    // Each is said for a while, once.
    var cutTold by remember { mutableStateOf(false) }; var idleTold by remember { mutableStateOf(false) }
    LaunchedEffect(p.otherCut != null) { cutTold = false; if (p.otherCut != null) { delay(10_000); cutTold = true } }
    val idle = r != null && !r.isHost && r.hostIdle
    LaunchedEffect(idle) { idleTold = false; if (idle) { delay(8000); idleTold = true } }
    fun name(id: String?) = r?.members?.firstOrNull { it.id == id }?.name?.ifEmpty { null } ?: tr("The host")
    val words = when {
        p.line == PartyLine.Lost -> tr("Reconnecting to the party")
        r?.media != null && p.finding == r.media.key -> tr("Opening {1}", r.media.label)
        r?.media != null && p.missing == r.media.key -> tr("{1} isn't on your sources. Add {2} to watch along", r.media.title, r.media.source)
        p.matching -> tr("Finding the same video as the host")
        p.otherCut != null && !cutTold -> tr("Your video is another version and may be ahead or behind. Adjust it in the party panel")
        idle && !idleTold -> tr("{1} left the video. Anyone can control it until they are back", name(r?.host))
        r != null && r.playing && r.waiting.any { it != r.you } -> tr("Waiting for {1}", r.members.filter { it.id in r.waiting && it.id != r.you }.joinToString(", ") { it.name })
        else -> null
    }
    if (words != null) Txt(words, type.label.copy(color = ivory), Modifier.align(Alignment.TopCenter).clearOfTop().padding(top = 108.dp, start = 24.dp, end = 24.dp).background(Color(0xCC101319), RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 10.dp), 2)
    if (p.stillUntil != null || p.asleep) Column(Modifier.align(Alignment.Center).background(Color(0xF2101319), RoundedCornerShape(24.dp)).padding(28.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Txt(if (p.asleep) tr("The party is paused") else tr("Still watching?"), type.title.copy(color = ivory)); Txt(if (p.asleep) tr("Press any key, then Play") else tr("Press any key to keep the party going"), type.label.copy(color = mute))
    }
}

private class Bullet(val chat: PartyChat, val row: Int, val width: Float, val from: Long)

/** Messages crossing the top third, each in a row of its own until it has wholly come in. */
@Composable
private fun BoxScope.Bullets() {
    val store = LocalStore.current; val p = store.party; val d = LocalDensity.current
    val font = listOf(15.sp, 20.sp, 27.sp)[store.prefs.bulletSize.coerceIn(0, 2)]; val crossing = listOf(12f, 8f, 5f)[store.prefs.bulletSpeed.coerceIn(0, 2)]
    val style = LocalType.current.label.copy(color = Color.White, fontSize = font, fontWeight = FontWeight.SemiBold)
    val measure = rememberTextMeasurer()
    val flying = remember { mutableStateListOf<Bullet>() }; val queue = remember { mutableStateListOf<PartyChat>() }
    var size by remember { mutableStateOf(IntSize.Zero) }; var now by remember { mutableLongStateOf(0L) }
    val rowH = with(d) { (font.toPx() * 1.3f + 22.dp.toPx()) }
    LaunchedEffect(font) { p.chats.collect { c -> if (c.from !in p.muted) { queue += c; if (queue.size > 20) queue.removeAt(0) } } }
    val run = queue.isNotEmpty() || flying.isNotEmpty()
    LaunchedEffect(run, size, font, crossing) {
        if (!run || size.width == 0) return@LaunchedEffect
        val rows = (size.height / 3f / rowH).toInt().coerceAtLeast(1); val speed = size.width / (crossing * 1000)
        while (true) {
            now = withFrameMillis { it }
            flying.removeAll { (now - it.from) * speed > size.width + it.width }
            while (queue.isNotEmpty()) {
                val c = queue[0]; val w = measure.measure(c.text, style, maxLines = 1).size.width + with(d) { font.toPx() * 1.3f + 36.dp.toPx() }
                val row = (0 until rows).firstOrNull { x -> flying.none { it.row == x && (now - it.from) * speed < it.width + with(d) { 40.dp.toPx() } } } ?: break
                queue.removeAt(0); flying += Bullet(c, row, w, now)
            }
            if (queue.isEmpty() && flying.isEmpty()) break
        }
    }
    Box(Modifier.fillMaxSize().onSizeChanged { size = it }) {
        val speed = size.width / (crossing * 1000)
        for (b in flying) key(b.chat.n) {
            val mine = b.chat.from == p.room?.you
            Row(Modifier.offset { IntOffset((size.width - (now - b.from) * speed).roundToInt(), (14.dp.toPx() + b.row * rowH).roundToInt()) }.background(if (mine) Ink.pandan.copy(alpha = .85f) else Color(0x99101319), RoundedCornerShape(40.dp)).padding(start = 4.dp, end = 14.dp, top = 3.dp, bottom = 3.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Face(b.chat.avatar, with(d) { (font * 1.3f).toDp() }); Txt(b.chat.text, if (mine) style.copy(color = Color(0xFF0B0C0F)) else style)
            }
        }
    }
}

/** Faces rising from the bottom, with whose they are. */
@Composable
private fun BoxScope.Floating() {
    val p = LocalStore.current.party; val type = LocalType.current
    class Rise(val n: Int, val e: String, val name: String, val from: Long)
    val rising = remember { mutableStateListOf<Rise>() }; var n by remember { mutableIntStateOf(0) }; var now by remember { mutableLongStateOf(0L) }; var size by remember { mutableStateOf(IntSize.Zero) }
    val places = listOf(.5f, .15f, .8f, .32f, .65f, .06f, .9f, .42f, .22f, .73f)
    LaunchedEffect(Unit) { p.reacted.collect { (from, e) -> if (from !in p.muted) { now = withFrameMillis { it }; rising += Rise(n++, e, p.room?.members?.firstOrNull { it.id == from }?.name.orEmpty(), now); if (rising.size > 12) rising.removeAt(0) } } }
    LaunchedEffect(rising.isNotEmpty()) { while (rising.isNotEmpty()) { now = withFrameMillis { it }; rising.removeAll { now - it.from > 3600 } } }
    Box(Modifier.fillMaxSize().onSizeChanged { size = it }) {
        for (x in rising) key(x.n) {
            Column(Modifier.offset { val t = (now - x.from) / 3600f; IntOffset((places[x.n % places.size] * size.width * .9f).roundToInt(), (size.height * (.86f - .62f * t)).roundToInt()) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Txt(x.e, TextStyle(fontSize = 40.sp)); if (x.name.isNotEmpty()) Txt(x.name, type.small.copy(color = ivory), Modifier.background(Color(0x99101319), RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }
    }
}
