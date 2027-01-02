package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A chat with a friend: their face and whether they are here at the top, the messages newest at the bottom (theirs on the
 * left, this profile's on the right, a title sent as a card that opens it), and a line to write in. Read while it is open.
 */
@Composable
fun ChatPage(nav: Nav, key: String) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val friends = store.friends
    val c = friends.book().of(key)?.takeIf { it.bond == Bond.Friend }
    if (c == null) { LaunchedEffect(Unit) { if (nav.stack.lastOrNull() == Screen.Chat(key)) nav.pop() }; return }
    val chat = friends.book().chat(key)
    // Open: what comes is read, and isn't said over the app.
    DisposableEffect(key) { friends.chatting = key; friends.looking = true; onDispose { if (friends.chatting == key) friends.chatting = null; friends.looking = false } }
    LaunchedEffect(chat.lines.size) { friends.readChat(key) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2_000); tick++ } }
    val p = remember(tick, friends.heardAll, c) { friends.presence(c) }
    val typing = remember(tick, chat) { friends.isTyping(key) }
    val scope = rememberCoroutineScope()
    val words = remember { TextFieldState() }
    var sending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    var replying by remember { mutableStateOf<ChatLine?>(null) }
    // Writing: they see "writing…" a moment.
    LaunchedEffect(words.text) { if (words.text.isNotBlank()) friends.typing(key) }
    fun send() {
        val t = words.text.toString(); if (t.isBlank() || sending) return
        scope.launch { sending = true; failed = null; try { friends.say(c, t, reply = replying?.id)?.let { failed = it } ?: run { words.clearText(); replying = null } } finally { sending = false } }
    }
    // Held, a message offers reactions and a reply.
    fun hold(l: ChatLine) { nav.sheet = Sheet(if (l.text.isNotEmpty()) l.text.take(80) else l.title?.name ?: "", null, marks = { SheetMark(Icons.chat, Hue.slate, 1) },
        head = SheetHead(null, if (l.text.isNotEmpty()) l.text.take(80) else l.title?.name ?: "", across = REACTS.size, on = REACTS.indexOf(l.myReact), art = null),
        actions = REACTS.map { e -> e to { scope.launch { friends.react(key, l, e)?.let { failed = it } }; Unit } } + (tr("Reply") to { replying = l })) }
    val list = rememberLazyListState()
    // The newest in view as one comes.
    LaunchedEffect(chat.lines.lastOrNull()?.id) { if (chat.lines.isNotEmpty()) list.animateScrollToItem(0) }
    val edge = if (wide) 28.dp else 16.dp
    // The last of this profile's: read by them, or only sent.
    val lastMine = chat.lines.lastOrNull { it.mine }?.id
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().imePadding().navigationBarsPadding()) {
            // Who: their face (their page a press away), name, here or not, writing.
            Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 20.dp + barHeight(), bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                BackKey(nav)
                Row(Modifier.weight(1f).pressable(16.dp) { nav.push(Screen.Friend(key)) }.padding(4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Box { FriendFace(c, 44.dp); if (p != null) HereDot(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp)) }
                    Column(Modifier.weight(1f)) {
                        Txt(c.label, type.row, maxLines = 1)
                        Txt(if (typing) tr("Writing…") else p?.watching?.let { tr("Watching {1}", it) } ?: if (p != null) tr("Online now") else c.handle?.let { "@$it" } ?: "", type.small.copy(color = if (typing || p != null) Ink.said(HERE) else Ink.mute), maxLines = 1)
                    }
                }
                // A watch party for later, with them.
                Box(Modifier.pressable(21.dp) { nav.push(Screen.PlanParty(null, key)) }.semantics { contentDescription = tr("Plan a watch party") }.size(42.dp).background(Ink.raised, CircleShape), Alignment.Center) { Icon(Icons.clock, 18.dp, Ink.ivory) }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
            // The messages, newest at the bottom.
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (chat.lines.isEmpty()) Column(Modifier.align(Alignment.Center).padding(32.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                    FriendFace(c, 72.dp, moving = true)
                    Txt(tr("Say hi to {1}", c.label), type.row, maxLines = 2)
                    Txt(tr("Messages and titles you send are sealed for {1} alone.", c.label), type.small, maxLines = 3)
                }
                else LazyColumn(Modifier.fillMaxSize().scrollBar(list), list, reverseLayout = true, contentPadding = PaddingValues(start = edge, end = edge, top = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (typing) item(key = " typing") { Row(Modifier.padding(top = 6.dp).background(Ink.raised, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) { Txt("•••", type.body.copy(color = Ink.mute)) } }
                    val lines = chat.lines.asReversed()
                    items(lines.size, key = { lines[it].id }) { i ->
                        val l = lines[i]; val older = lines.getOrNull(i + 1)
                        Column {
                            // A day's first, or after a long while: when.
                            if (older == null || l.at - older.at > 3 * 3_600_000L) Txt(whenText(l.at, store.platform.now()), type.small.copy(fontSize = 11.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp), 1)
                            Bubble(nav, c, l, chat.lines.firstOrNull { it.id == l.reply }, older?.mine == l.mine && l.at - older.at < 3 * 3_600_000L) { hold(l) }
                            if (l.id == lastMine) Txt(if (chat.seen >= l.at) tr("Seen") else tr("Sent"), type.small.copy(fontSize = 11.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End), Modifier.fillMaxWidth().padding(top = 3.dp, end = 4.dp), 1)
                        }
                    }
                }
            }
            failed?.let { f -> Txt(f, type.small.copy(color = Ink.chili), Modifier.padding(horizontal = edge + 6.dp, vertical = 4.dp), 2) }
            // Answering one: it, over the line to write in.
            replying?.let { r -> Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 8.dp).background(Ink.raised, RoundedCornerShape(14.dp)).padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Box(Modifier.width(3.dp).height(30.dp).background(Ink.pandan, RoundedCornerShape(2.dp)))
                Column(Modifier.weight(1f)) { Txt(tr("Replying to {1}", if (r.mine) tr("You") else c.label), type.small.copy(color = Ink.pandan), maxLines = 1); Txt(r.text.ifEmpty { r.title?.name.orEmpty() }, type.small, maxLines = 1) }
                Box(Modifier.pressable(16.dp) { replying = null }.semantics { contentDescription = tr("Close") }.size(32.dp), Alignment.Center) { Icon(Icons.close, 14.dp, Ink.mute) }
            } }
            // A line to write in.
            Row(Modifier.besideTyping().fillMaxWidth().padding(start = edge, end = edge, top = 8.dp, bottom = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Field(words, tr("Message {1}", c.label), Modifier.weight(1f), ImeAction.Send) { send() }
                Box(Modifier.pressable(23.dp) { send() }.semantics { contentDescription = tr("Send") }.size(46.dp)
                    .background(if (words.text.isNotBlank()) Ink.pandan else Ink.raised, CircleShape), Alignment.Center) { Icon(Icons.forward, 18.dp, if (words.text.isNotBlank()) Ink.base else Ink.mute) }
            }
        }
    }
}

/**
 * A message: theirs on the left, this profile's on the right in the accent; the one it answers above it; a title (a moment of it,
 * a planned party) as a card; reactions under it. [joined]: after one of the same side. Held (or a long press): reactions, reply.
 */
@Composable
private fun Bubble(nav: Nav, c: Contact, l: ChatLine, replied: ChatLine?, joined: Boolean, onHold: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val shape = RoundedCornerShape(20.dp, 20.dp, if (l.mine) 6.dp else 20.dp, if (l.mine) 20.dp else 6.dp)
    val plan = l.plan?.let { store.friends.book().plans[it] }
    Row(Modifier.fillMaxWidth().padding(top = if (joined) 0.dp else 6.dp), if (l.mine) Arrangement.End else Arrangement.Start) {
        Column(Modifier.widthIn(max = 300.dp), Arrangement.spacedBy(4.dp), if (l.mine) Alignment.End else Alignment.Start) {
            replied?.let { r -> Row(Modifier.padding(horizontal = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Box(Modifier.width(2.dp).height(16.dp).background(Ink.line))
                Txt((if (r.mine) tr("You") else c.label) + ": " + r.text.ifEmpty { r.title?.name.orEmpty() }, type.small.copy(fontSize = 12.sp), maxLines = 1)
            } }
            Box(Modifier.pressable(20.dp, onLong = onHold, hoverRing = false) { if (l.title == null) onHold() else if (plan == null) openSent(store, nav, l.title, l.moment) }) {
                Column(horizontalAlignment = if (l.mine) Alignment.End else Alignment.Start, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (plan != null) PlanCard(nav, plan, Modifier.width(280.dp))
                    else l.title?.let { t -> SentCard(nav, t, l.mine, l.moment) }
                    if (l.text.isNotEmpty()) Txt(l.text, type.body.copy(color = if (l.mine) Ink.base else Ink.ivory),
                        Modifier.background(if (l.mine) Ink.pandan else Ink.raised, shape).padding(horizontal = 14.dp, vertical = 10.dp), 40)
                }
            }
            // A look's code they sent: what it is, and to take it at once.
            if (!l.mine) remember(l.text) { LOOK_IN_TEXT.findAll(l.text).firstNotNullOfOrNull { LookCode.read(it.value) } }?.let { got -> SentLook(got, c.label) }
            // Reactions, each side's.
            val reacts = listOfNotNull(l.theirReact, l.myReact)
            if (reacts.isNotEmpty()) Row(Modifier.offset(y = (-2).dp).background(Ink.raised, RoundedCornerShape(12.dp)).border(1.dp, Ink.line, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 3.dp), Arrangement.spacedBy(2.dp)) {
                for (e in reacts.distinct()) Txt(if (reacts.count { it == e } > 1) "$e 2" else e, type.small.copy(fontSize = 13.sp))
            }
        }
    }
}

/** A title sent in a chat: its poster and name, and the moment of it where it is one; a press opens it (from its source where that is here, else as a search). */
@Composable
fun SentCard(nav: Nav, t: SentTitle, mine: Boolean, moment: Moment? = null) {
    val store = LocalStore.current; val type = LocalType.current
    Row(Modifier.width(260.dp).pressable(18.dp) { openSent(store, nav, t, moment) }.background(Ink.raised, RoundedCornerShape(18.dp)).border(1.dp, if (mine) Ink.pandan.copy(alpha = .5f) else Ink.line, RoundedCornerShape(18.dp)).padding(10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Poster(Title(t.name, t.url, t.source, t.poster, type = t.type, year = t.year), 56.dp, 80.dp, radius = 8.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Txt(t.name, type.row, maxLines = 2)
            Txt(moment?.let { m -> listOfNotNull(place(m.season, m.number), clock(m.ms)).joinToString(" · ") } ?: listOfNotNull(t.type, t.year?.toString()).joinToString(" · "), type.small, maxLines = 1)
            Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Txt(if (moment != null) tr("Watch from here") else tr("Open"), type.small.copy(color = Ink.pandan)); Icon(Icons.forward, 11.dp, Ink.pandan) }
        }
    }
}

/**
 * A planned watch party, as a card: what and when, who planned it, who is going; a guest answers Going, Maybe or Can't; the host
 * starts it (near its time) or calls it off.
 */
@Composable
fun PlanCard(nav: Nav, p: Plan, modifier: Modifier = Modifier, /** In a row of them: each the same height (one line of title and time, the answers at the bottom). */ even: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current; val friends = store.friends; val scope = rememberCoroutineScope()
    val book = friends.book(); val now = store.platform.now()
    val host = if (p.hosting) null else book.of(p.host)
    val going = p.who.filter { p.answers[it] == Rsvp.Going }.mapNotNull { book.of(it) }
    Column(modifier.then(if (even) Modifier.height(194.dp) else Modifier).background(Ink.raised, RoundedCornerShape(20.dp)).border(1.dp, if (p.off) Ink.line else Ink.pandan.copy(alpha = .45f), RoundedCornerShape(20.dp)).padding(12.dp), Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Poster(Title(p.title.name, p.title.url, p.title.source, p.title.poster, type = p.title.type), 48.dp, 70.dp, radius = 8.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Txt(if (p.off) tr("Called off") else tr("Watch party"), type.small.copy(color = if (p.off) Ink.chili else Ink.pandan, fontSize = 11.sp), maxLines = 1)
                Txt(p.title.name, type.row, maxLines = if (even) 1 else 2)
                Txt(whenText(p.at, now) + " · " + (host?.let { tr("Planned by {1}", it.label) } ?: tr("Planned by you")), type.small, maxLines = if (even) 1 else 2)
            }
        }
        if (going.isEmpty() && even) Spacer(Modifier.height(28.dp))
        if (going.isNotEmpty()) Row(Modifier.height(28.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) { for (g in going.take(5)) Box(Modifier.background(Ink.raised, RoundedCornerShape(10.dp)).padding(2.dp)) { FriendFace(g, 24.dp) } }
            Txt(tr("{1} going", going.size), type.small, maxLines = 1)
        }
        if (even) Spacer(Modifier.weight(1f))
        if (!p.off) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            // The host's: how long until it, or Start once it is near; calling it off beside, in the same bar as a guest's answers.
            if (p.hosting) Row(Modifier.fillMaxWidth().background(Ink.well, RoundedCornerShape(20.dp)).padding(3.dp), Arrangement.spacedBy(3.dp)) {
                val bold = type.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                if (now > p.at - 15 * 60_000) Row(Modifier.weight(1f).pressable(17.dp) { scope.launch { friends.startPlan(p)?.let { store.notice = it } } }.background(Ink.pandan, RoundedCornerShape(17.dp)).height(34.dp), Arrangement.Center, Alignment.CenterVertically) {
                    Icon(Icons.play, 13.dp, Ink.base); Spacer(Modifier.width(6.dp)); Txt(tr("Start"), bold.copy(color = Ink.base), maxLines = 1) }
                else Row(Modifier.weight(1f).height(34.dp), Arrangement.Center, Alignment.CenterVertically) {
                    Icon(Icons.clock, 13.dp, Ink.mute); Spacer(Modifier.width(6.dp))
                    val mins = ((p.at - now) / 60_000).coerceAtLeast(1)
                    Txt(if (mins < 60) tr("Starts in {1} min", mins) else tr("Starts in {1} h", (mins + 30) / 60), bold.copy(color = Ink.mute), maxLines = 1) }
                Box(Modifier.weight(1f).pressable(17.dp) { nav.sheet = Sheet(tr("Call off {1}?", p.title.name), tr("Those asked are told."), listOf(tr("Keep") to {}, tr("Call off") to { scope.launch { friends.callOff(p) }; Unit })) }
                    .background(Ink.raised, RoundedCornerShape(17.dp)).height(34.dp), Alignment.Center) { Txt(tr("Call off"), bold.copy(color = Ink.chili), maxLines = 1) }
            } else Row(Modifier.fillMaxWidth().background(Ink.well, RoundedCornerShape(20.dp)).padding(3.dp), Arrangement.spacedBy(3.dp)) {
                for ((a, w) in listOf(Rsvp.Going to tr("Going"), Rsvp.Maybe to tr("Maybe"), Rsvp.No to tr("Can't"))) { val on = p.mine == a
                    Box(Modifier.weight(1f).pressable(17.dp) { scope.launch { friends.answer(p, a)?.let { store.notice = it } } }.background(if (on) Ink.pandan else Ink.base, RoundedCornerShape(17.dp)).height(34.dp), Alignment.Center) {
                        Txt(w, type.small.copy(color = if (on) Ink.base else Ink.ivory, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), maxLines = 1) }
                }
            }
        }
    }
}

/** Opens a title a friend sent: its page where its source is here, else a search for its name. */
fun openSent(store: Store, nav: Nav, t: SentTitle, moment: Moment? = null) {
    val here = t.url.isNotEmpty() && store.source(t.source) != null
    val title = Title(t.name, t.url, t.source, t.poster, type = t.type, year = t.year)
    // A moment: played from there, where its source is here.
    if (here && moment != null && moment.data.isNotEmpty()) { nav.push(Screen.Play(title, listOf(Episode(moment.episode, moment.season, moment.number, moment.data, null, null, null)), 0, moment.ms, partial = true)); return }
    if (here) { nav.push(Screen.DetailsOf(title)); return }
    nav.query.edit { replace(0, length, t.name) }; nav.searchHere = false; nav.searchExplore = false; nav.stack.clear(); nav.tab = Tab.Search
}

/** When a message was sent, as a chat says it: today's time, yesterday, or the day. */
fun whenText(at: Long, now: Long): String {
    val here = at + zoneOffsetMs(at); val nowHere = now + zoneOffsetMs(now)
    val days = nowHere.floorDiv(86_400_000L) - here.floorDiv(86_400_000L)
    val mins = here.mod(86_400_000L) / 60_000L
    val time = dayTime(mins)
    return when (days) { 0L -> time; 1L -> tr("Yesterday") + " · " + time; -1L -> tr("Tomorrow") + " · " + time
        else -> today(here).let { (y, m, d) -> if (days < 300) tr("{1} {2}", monthName(m), d) else tr("{1} {2}, {3}", monthName(m), d, y) } + " · " + time }
}

/** The friend's chats, newest first, for a line on Friends: the last message, and how many are unread. */
fun Friends.lastSaid(c: Contact): String? = book().chats[c.key]?.last?.let { l -> (if (l.mine) tr("You") + ": " else "") + (l.text.ifEmpty { l.title?.name.orEmpty() }) }

/** K7QF-2A9M, or a longer one in fours (the last maybe fewer), holding a theme of the person's own. */
private val LOOK_IN_TEXT = Regex("\\b[0-9A-Za-z]{4}(?:-[0-9A-Za-z]{4})*-[0-9A-Za-z]{1,4}\\b")

/** A look a friend sent: its colour, what it is, and Use this look. One with a theme of their own: its colours, Try it and Keep it. */
@Composable
private fun SentLook(got: Prefs, from: String) {
    val store = LocalStore.current; val type = LocalType.current
    val shape = RoundedCornerShape(16.dp)
    val own = got.theme
    if (own != null) return Column(Modifier.widthIn(max = 300.dp).background(Ink.raised, shape).border(1.dp, Ink.line, shape).padding(12.dp), Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ThemeSwatch(own, got.glassy, 44.dp)
            Column(Modifier.weight(1f)) {
                Txt(tr("A theme from {1}", from), type.label, maxLines = 2)
                Txt(listOfNotNull(tr("A theme"), if (got.glassy) tr("Liquid glass") else null, if (got.letters != AppLetters.Own) got.letters.label else null).joinToString(" · "), type.small, maxLines = 2)
            }
        }
        val named = own.copy(name = tr("From {1}", from).take(24))
        val held = store.prefs.themes.holds(own)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(tr("Try it"), null, Look.Primary, Modifier.weight(1f)) { store.setPrefs { LookCode.tried(it, got.copy(theme = named), store.platform) }; store.notice = tr("Look changed") }
            Button(if (held) tr("Kept") else tr("Keep the theme"), null, Look.Plain, Modifier.weight(1f), enabled = !held) { store.setPrefs { it.copy(themes = it.themes + named) }; store.notice = tr("Kept in Your themes") }
        }
    }
    Row(Modifier.widthIn(max = 300.dp).background(Ink.raised, shape).border(1.dp, Ink.line, shape).padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(22.dp).background(androidx.compose.ui.graphics.Color(got.room.base), CircleShape).border(3.dp, androidx.compose.ui.graphics.Color(if (got.room.light) got.accent.deep else got.accent.argb), CircleShape))
        Txt(LookCode.said(got), type.small.copy(color = Ink.ivory), Modifier.weight(1f), 3)
        Button(tr("Use this look"), null, Look.Primary) { store.setPrefs { LookCode.tried(it, got, store.platform) }; store.notice = tr("Look changed") }
    }
}

/** Sends the code of the look in use to a friend, chosen in a sheet; it shows in the chat with Use this look. */
fun sendLook(store: Store, nav: Nav) {
    val friends = store.friends.book().friends
    if (friends.isEmpty()) { nav.sheet = Sheet(tr("Send to a friend"), tr("Add friends from your profile's page, then send them what you like."), listOf(tr("OK") to {})); return }
    val code = LookCode.write(store.prefs.let { it.copy(posterSize = it.posterSizeOn(store.platform)) })
    nav.sheet = Sheet(tr("Send my look"), code, friends.take(12).map { c -> c.label to { store.scope.launch { store.notice = store.friends.say(c, tr("My look in Streamlah: {1}", code)) ?: tr("Sent to {1}", c.label) }; Unit } })
}

/** Sends [t] to a friend, chosen in a sheet; said when sent. */
fun sendToFriend(store: Store, nav: Nav, t: Title) {
    val friends = store.friends.book().friends
    if (friends.isEmpty()) { nav.sheet = Sheet(tr("Send to a friend"), tr("Add friends from your profile's page, then send them what you like."), listOf(tr("OK") to {})); return }
    val sent = SentTitle(t.name, t.url, t.source, t.poster, t.type, t.year)
    fun along() { nav.sheet = Sheet(tr("Watch it along with a friend"), tr("You each see where the other is in it."), friends.map { c -> c.label to {
        store.scope.launch { store.notice = store.friends.watchAlong(c, sent) ?: tr("Watching {1} along with {2}", t.name, c.label) }; Unit } }, faces = friends) }
    // Their faces first; beneath, what is done together. A series: watched along with one of them, each seeing where the other is.
    val more = listOfNotNull(Triple(tr("Plan a watch party"), SheetMark(Icons.people, Hue.violet, 0)) { nav.push(Screen.PlanParty(sent, null)) },
        if (t.type != "Movie") Triple(tr("Watch it along with a friend"), SheetMark(Icons.view, Hue.teal, 0), ::along) else null)
    nav.sheet = Sheet(tr("Send to a friend"), null, friends.map { c -> c.label to {
        store.scope.launch { store.notice = store.friends.say(c, "", sent) ?: tr("Sent to {1}", c.label) }; Unit } } + more.map { it.first to it.third },
        about = t, marks = { i -> more.getOrNull(i - friends.size)?.second }, faces = friends)
}

/** Sends the moment playing (the title, its episode and the place in it) to a friend, chosen in a sheet. */
fun sendMoment(store: Store, nav: Nav, s: Screen.Play, ms: Long) {
    val friends = store.friends.book().friends; if (friends.isEmpty()) return
    val e = s.episodes.getOrNull(s.index) ?: return
    val t = SentTitle(s.title.name, s.title.url, s.title.source, s.title.poster, s.title.type, s.title.year)
    val m = Moment(e.season, e.number, e.name, e.data, ms)
    nav.sheet = Sheet(tr("Send this moment"), listOfNotNull(s.title.name, place(e.season, e.number), clock(ms)).joinToString(" · "), friends.map { c -> c.label to {
        store.scope.launch { store.notice = store.friends.say(c, "", t, moment = m) ?: tr("Sent to {1}", c.label) }; Unit } }, faces = friends)
}
