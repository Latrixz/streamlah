package com.streamlah

import androidx.compose.foundation.lazy.LazyListScope

import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** "2 December 2026" as the person's language says it, from [ms]. */
internal fun sinceText(ms: Long) = today(ms).let { (y, m, d) -> tr("Friends since {1} {2}, {3}", monthName(m), d, y) }
private fun onSinceText(ms: Long) = today(ms).let { (y, m, _) -> tr("On Streamlah since {1} {2}", monthName(m), y) }

/**
 * A friend's face: the picture they publish, or the first letter of their handle until they have said. [simple]: the frame as a ring of its colour, the face a circle (in a list of many, at a small size, where its art would reach over the names and the next face); whole where the face is big: their page, a chat's start.
 */
@Composable
fun FriendFace(c: Contact, size: Dp, moving: Boolean = false, grand: Boolean = false, simple: Boolean = !grand && size < COMPACT_BELOW) {
    // A team frame only where the server's list says this key wears it: anyone's app could say it does.
    if (c.name.isNotEmpty()) Avatar(c.avatar, size, frame = c.frame?.takeIf { LocalStore.current.frames.mayWear(it, c.key) }, picture = c.picture, moving = moving, grand = grand, simple = simple)
    else Box(Modifier.size(size).background(Ink.pandan.copy(alpha = .22f), RoundedCornerShape(size * .18f)), Alignment.Center) {
        Txt((c.handle ?: "?").take(1).uppercase(), LocalType.current.row.copy(color = Ink.pandan, fontWeight = FontWeight.Bold))
    }
}

/** The green of a friend who is here. */
val HERE = Color(0xFF4ADE80)

/** On a friend's face: here now. */
@Composable
fun HereDot(modifier: Modifier = Modifier) = Box(modifier.size(14.dp).background(Ink.base, CircleShape).padding(2.5.dp).background(HERE, CircleShape).semantics { contentDescription = tr("Online now") })

/** On the profile's picture wherever it is (the rail, a phone's top): a dot while a friend's request waits. */
@Composable
fun RequestDot(modifier: Modifier = Modifier) {
    val book = LocalStore.current.friends.book()
    val asks = book.received.size; val unread = book.unread
    if (asks == 0 && unread == 0) return
    // How many: messages not read and requests waiting together, 9+ past nine; said as what they are.
    val n = asks + unread
    val said = listOfNotNull(if (unread > 0) tr("{1} unread messages", unread) else null, if (asks > 0) tr("Friend requests") else null).joinToString(", ")
    Box(modifier.offset(5.dp, (-5).dp).heightIn(min = 18.dp).widthIn(min = 18.dp).background(Ink.base, CircleShape).padding(2.dp).background(Ink.pandan, CircleShape).padding(horizontal = 4.dp)
        .clearAndSetSemantics { contentDescription = said }, Alignment.Center) {
        Txt(if (n > 9) "9+" else "$n", LocalType.current.small.copy(color = Ink.on, fontSize = 10.sp, lineHeight = 10.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
    }
}

/** A way to be added, in the card at the top: its icon over its words. */
@Composable
private fun Tile(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean, modifier: Modifier, onClick: () -> Unit) =
    Column(modifier.pressable(18.dp, onClick = onClick).background(if (on) Ink.ivory else Ink.base, RoundedCornerShape(18.dp)).padding(horizontal = 10.dp, vertical = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Icon(icon, 22.dp, if (on) Ink.base else Ink.pandan)
        Txt(text, LocalType.current.label.copy(color = if (on) Ink.base else Ink.ivory, textAlign = TextAlign.Center), maxLines = 2)
    }

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).padding(20.dp), Arrangement.spacedBy(14.dp), content = content)

/** A person in a list: their face, name, and a line under it; what can be done on the right. */
@Composable
private fun PersonLine(c: Contact, line: String, onClick: (() -> Unit)? = null, here: Boolean = false, lit: Boolean = false, end: @Composable RowScope.() -> Unit = {}) {
    val type = LocalType.current
    // A line that is pressed has its keys (Message) in it: a remote's right goes to them, its left back to the line, as they are
    // inside the line rather than beside it, where the focus would look for them.
    val me = remember { FocusRequester() }; val keys = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    fun KeyEvent.toward(end: Boolean) = this.type == KeyEventType.KeyDown && key == (if (end != rtl) Key.DirectionRight else Key.DirectionLeft)
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.focusRequester(me).onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e -> if (focused && e.toward(true)) { runCatching { keys.requestFocus() }; true } else false }.pressable(14.dp, onClick = onClick) else Modifier)
            .background(Ink.raised, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box { FriendFace(c, 44.dp); if (here) HereDot(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp)) }
        Column(Modifier.weight(1f)) { Txt(c.label, type.label, maxLines = 1); Txt(line, type.small.copy(color = if (lit) Ink.said(HERE) else Ink.mute), maxLines = 2) }
        if (onClick == null) end()
        else Row(Modifier.focusRequester(keys).focusGroup().onPreviewKeyEvent { e -> if (e.toward(false)) { runCatching { me.requestFocus() }; true } else false }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { end() }
    }
}

/** Its 6 digits, with or without a space between: an invite code rather than a handle. */
private fun codeIn(text: String) = text.filter { it != ' ' }.takeIf { it.length == 6 && it.all(Char::isDigit) }

/**
 * The profile's friends. At the top, the one card to add someone: this profile as they find it (its handle), one field
 * that takes their exact handle or their 6-digit code, and this profile's own code as a QR code or a link to send.
 * Then requests that came, the friends, and requests sent. The handle, what friends see and those blocked are on [FriendsMePage].
 */
@Composable
fun FriendsPage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val friends = store.friends; val book = friends.book(); val me = store.profile
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    val edge = if (wide) 28.dp else 20.dp
    var said by remember { mutableStateOf<Outcome?>(null) }
    var working by remember { mutableStateOf(false) }
    fun go(f: suspend () -> String?) { if (!working) scope.launch { working = true; said = null; try { f()?.let { said = bad(it) } } finally { working = false } } }
    DisposableEffect(Unit) { friends.looking = true; onDispose { friends.looking = false } }
    LaunchedEffect(Unit) { if (store.platform.keys) first.take(); runCatching { friends.take() } }

    // Their handle or code, in one field; a handle is looked up first and shown, a code sends the request at once.
    val theirs = remember { TextFieldState() }
    var found by remember { mutableStateOf<Someone?>(null) }
    val typed = theirs.text.toString()
    LaunchedEffect(typed) { found = null }
    fun sent() { said = good(tr("Friend request sent")); found = null; theirs.setTextAndPlaceCursorAtEnd("") }
    fun add() = when {
        typed.isBlank() -> {}
        codeIn(typed) != null -> go { val (f, e) = friends.byCode(codeIn(typed)!!); if (f != null) friends.request(f) ?: run { sent(); null } else e }
        else -> go { val (f, e) = friends.find(typed); found = f; e }
    }
    // This profile's own code, shown as a QR code until it runs out.
    var myCode by remember { mutableStateOf<Pair<String, Long>?>(null) }; var left by remember { mutableStateOf(0L) }
    var showing by remember { mutableStateOf(false) }
    LaunchedEffect(myCode) { val c = myCode ?: return@LaunchedEffect
        while (true) { left = (c.second - store.platform.now()).coerceAtLeast(0); if (left == 0L) { myCode = null; break }; delay(1000) } }
    suspend fun code(): Pair<String, String?> = myCode?.takeIf { it.second - store.platform.now() > 60_000 }?.let { it.first to null }
        ?: friends.newCode().let { (c, e) -> myCode = c; (c?.first ?: "") to e }
    fun copyLink() = go { val (c, e) = code(); if (e == null && store.platform.copy(tr("Add me as a friend on Streamlah: {1} (or type the code {2} in Add a friend, within ten minutes)", FRIEND_LINK + c, c))) said = good(tr("Link copied")); e }

    val addCard = @Composable {
        Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Ink.pandan.copy(alpha = .13f), Ink.raised)), RoundedCornerShape(28.dp))
            .border(1.dp, Ink.pandan.copy(alpha = .18f), RoundedCornerShape(28.dp)).padding(if (wide) 24.dp else 18.dp), Arrangement.spacedBy(16.dp)) {
            // Who they will find: this profile, by its handle.
            // A tile of its own in the card, the ring on its edge: room in it for the avatar's frame, which is drawn past the avatar.
            Row(Modifier.fillMaxWidth().pressable(20.dp, inside = RoundedCornerShape(20.dp)) { nav.push(Screen.FriendsMe) }.background(Ink.base.copy(alpha = .35f), RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Avatar(me, 52.dp)
                Column(Modifier.weight(1f)) {
                    Txt(me.label, type.row, maxLines = 1)
                    Txt(book.me.handle?.let { "@$it" } ?: tr("Pick a handle"), type.label.copy(color = if (book.me.handle == null) Ink.pandan else Ink.mute), maxLines = 1)
                }
                Icon(Icons.forward, 18.dp, Ink.mute)
            }
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                Txt(tr("Add a friend"), type.label, Modifier.padding(start = 6.dp))
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Field(theirs, tr("Handle or 6-digit code"), Modifier.weight(1f).focusRequester(first), ImeAction.Go, icon = Icons.search, most = 20, ground = Ink.well) { add() }
                    Button(if (working) tr("One moment") else tr("Add"), null, Look.Primary, enabled = typed.isNotBlank()) { add() }
                }
                found?.let { f ->
                    Row(Modifier.fillMaxWidth().background(Ink.well, RoundedCornerShape(20.dp)).padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        FriendFace(Contact(f.key, Bond.Sent, f.handle), 44.dp)
                        Column(Modifier.weight(1f)) {
                            Txt(f.handle?.let { "@$it" } ?: tr("Someone"), type.label, maxLines = 1)
                            f.since?.let { Txt(onSinceText(it), type.small, maxLines = 1) }
                        }
                        Button(tr("Send request"), null, Look.Primary) { go { friends.request(f) ?: run { sent(); null } } }
                    }
                } ?: Txt(tr("Only an exact handle finds someone. Nobody can browse handles."), type.small, Modifier.padding(horizontal = 6.dp), 3)
            }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                Tile(tr("Show my code"), Icons.qr, showing, Modifier.weight(1f).fillMaxHeight()) { showing = !showing; if (showing && myCode == null) go { code().second } }
                Tile(tr("Copy link"), Icons.link, false, Modifier.weight(1f).fillMaxHeight()) { copyLink() }
            }
            // This profile's code: to scan with their camera, or to type in their field.
            val c = myCode
            if (showing) Column(Modifier.fillMaxWidth().background(Ink.well, RoundedCornerShape(22.dp)).padding(20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                if (c == null) Txt(if (working) tr("One moment") else "", type.small)
                else {
                    Box(Modifier.background(Color.White, RoundedCornerShape(18.dp)).padding(10.dp)) { QrPicture(FRIEND_LINK + c.first, if (wide) 200.dp else 180.dp) }
                    Txt(c.first.take(3) + " " + c.first.drop(3), type.hero.copy(letterSpacing = 4.sp, textAlign = TextAlign.Center))
                    Txt(tr("Your code · {1} left", clock(left + 999)), type.small.copy(color = Ink.pandan))
                    Txt(tr("Let them scan this with their phone's camera, or type the code in Add a friend. It works for ten minutes."), type.small.copy(textAlign = TextAlign.Center), maxLines = 4)
                    Row(Modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Button(tr("Copy code")) { if (store.platform.copy(c.first)) said = good(tr("Code copied")) }
                        Button("", Icons.refresh, enabled = !working) { go { myCode = null; code().second } }
                    }
                }
            }
        }
    }

    val list = rememberLazyListState()
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 110.dp) { val middle = centred(760.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped(12.dp) {
        item { Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            PageName(tr("Friends"), nav, Modifier.weight(1f))
            Box(Modifier.pressable(20.dp) { nav.push(Screen.FriendsMe) }.semantics { contentDescription = tr("What friends see") }.size(40.dp).background(Ink.raised, CircleShape), Alignment.Center) { Icon(Icons.settings, 19.dp, Ink.ivory) }
        } }
        item(key = "add") { Column(Modifier.padding(top = 8.dp)) { addCard() } }
        said?.let { s -> item { Said(s) } }

        // Requests that came: accepted or let go.
        if (book.received.isNotEmpty()) {
            heading(tr("Friend requests"))
            for (c in book.received) item(key = "in" + c.key) {
                PersonLine(c, c.handle?.let { "@$it" } ?: tr("Wants to be your friend")) {
                    Button(tr("Accept"), null, Look.Primary) { go { friends.accept(c) } }
                    // Let go after asking: they aren't told; one who shouldn't ask again can be blocked there too.
                    Box(Modifier.pressable(23.dp) {
                        nav.sheet = Sheet(tr("Decline the request from {1}?", c.label), tr("They aren't told, and can ask again. To stop them asking, block them."),
                            listOf(tr("Keep") to {}, tr("Block") to { go { friends.block(c) }; Unit }, tr("Decline") to { friends.decline(c); said = good(tr("Request declined")); Unit }))
                    }.semantics { contentDescription = tr("Decline") }.size(46.dp).background(Ink.well, CircleShape).border(1.dp, Ink.line, CircleShape), Alignment.Center) { Icon(Icons.close, 18.dp, Ink.mute) }
                }
            }
        }
        // Friends; one pressed opens their page (FriendPage): their nickname, and the ways to watch with them, remove or block them.
        heading(if (book.friends.isEmpty()) tr("Friends") else tr("Friends · {1}", book.friends.size))
        if (book.friends.isEmpty()) item { Column(Modifier.fillMaxWidth().padding(vertical = 22.dp, horizontal = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            Box(Modifier.size(56.dp).background(Ink.raised, CircleShape), Alignment.Center) { Icon(Icons.people, 26.dp, Ink.mute) }
            Txt(tr("No friends yet. Add one by their handle, or show them your code."), type.body.copy(color = Ink.mute, textAlign = TextAlign.Center), maxLines = 3)
        } }
        // Those here first, then the rest as they were added.
        for (c in book.friends.sortedBy { if (friends.presence(it) != null) 0 else 1 }) item(key = "f" + c.key) {
            val p = friends.presence(c); val unread = book.chat(c.key).unread
            // Unread words first in the line; a round key to their chat, with how many.
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                PersonLine(c, (if (unread > 0) friends.lastSaid(c) else null) ?: p?.watching?.let { tr("Watching {1}", it) } ?: p?.let { tr("Online now") } ?: listOfNotNull(c.handle?.let { "@$it" }, c.since.takeIf { it > 0 }?.let(::sinceText)).joinToString(" · "),
                    onClick = { nav.push(Screen.Friend(c.key)) }, here = p != null, lit = p != null && unread == 0) {
                    Box(Modifier.pressable(20.dp) { nav.push(Screen.Chat(c.key)) }.semantics { contentDescription = tr("Message") }.size(40.dp).background(if (unread > 0) Ink.pandan else Ink.base, CircleShape), Alignment.Center) {
                        if (unread > 0) Txt(if (unread > 9) "9+" else unread.toString(), LocalType.current.small.copy(color = Ink.base, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)) else Icon(Icons.chat, 17.dp, Ink.ivory)
                    }
                }
            }
        }
        // Requests sent, waiting.
        if (book.sent.isNotEmpty()) {
            heading(tr("Requests you sent"))
            for (c in book.sent) item(key = "out" + c.key) {
                PersonLine(c, tr("Waiting for them to accept")) { Button(tr("Cancel")) { go { friends.cancel(c) } } }
            }
        }
    } } } }
}

/**
 * What this profile is to its friends: at the top, the card they see (its picture, name, handle and words), then its handle
 * (checked as it is typed), its words, what they see of it, and those blocked.
 */
@Composable
fun FriendsMePage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val friends = store.friends; val book = friends.book(); val me = store.profile
    val scope = rememberCoroutineScope()
    val edge = if (wide) 28.dp else 20.dp
    var said by remember { mutableStateOf<Outcome?>(null) }
    var working by remember { mutableStateOf(false) }
    fun go(f: suspend () -> String?) { if (!working) scope.launch { working = true; said = null; try { f()?.let { said = bad(it) } } finally { working = false } } }

    val handle = rememberHandleEditing()
    fun claim() { if (handle.state == HandleState.Free) go { friends.claim(handle.typed) ?: run { said = good(tr("Saved")); null } } }
    val about = remember { TextFieldState(book.me.about) }
    // Changed meanwhile (on another device): the field follows, unless something else is being typed there.
    var shownAbout by remember { mutableStateOf(book.me.about) }
    LaunchedEffect(book.me.about) { if (about.text.toString().trim() == shownAbout) about.setTextAndPlaceCursorAtEnd(book.me.about); shownAbout = book.me.about }
    val words = about.text.toString().trim()
    fun saveAbout() = go { friends.setMe { it.copy(about = words) } ?: run { said = good(tr("Saved")); null } }

    val list = rememberLazyListState()
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 110.dp) { val middle = centred(640.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped(14.dp) {
        item { PageName(tr("What friends see"), nav) }
        // The card, as a friend sees it: a band of this profile's colour, its picture over the band's edge, and what it says.
        item { Column(Modifier.padding(top = 6.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(28.dp)).border(1.dp, Ink.line, RoundedCornerShape(28.dp))) {
            // As a friend's page has it: the picture in the middle, over the band's edge, its frame whole (wings and all).
            val look = LocalStore.current.saved.looks[me.id]
            CardTop(look?.shownFrame, look?.shownFrame != null || look?.shownPicture != null, Brush.linearGradient(listOf(Ink.pandan.copy(alpha = .55f), Ink.pandan.copy(alpha = .12f)))) { size -> Avatar(me, size, grand = true) }
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
                Txt(me.label, type.title.copy(textAlign = TextAlign.Center), maxLines = 1)
                Txt(book.me.handle?.let { "@$it" } ?: tr("Pick a handle"), type.label.copy(color = if (book.me.handle == null) Ink.pandan else Ink.mute, textAlign = TextAlign.Center), maxLines = 1)
                if (book.me.about.isNotBlank()) Txt(book.me.about, type.body.copy(textAlign = TextAlign.Center), Modifier.padding(top = 10.dp), 6)
                // What a friend has at the card's foot, shown only: nothing to press here.
                Row(Modifier.padding(top = 14.dp).fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                    CardButton(tr("Start a watch party"), null, Look.Primary, Modifier.weight(1f).fillMaxHeight(), onClick = null)
                    CardButton(tr("Message"), Icons.chat, Look.Plain, Modifier.fillMaxHeight(), onClick = null)
                }
            }
        } }
        said?.let { s -> item { Said(s) } }
        // The handle, taken once it is free.
        item { Panel(tr("Your handle")) {
            HandleField(handle, end = { if (handle.state == HandleState.Free) Button(if (working) tr("One moment") else tr("Save"), null, Look.Primary) { claim() } }) { claim() }
        } }
        // A few words, on more than one line.
        item { Panel(tr("About")) {
            WordsField(about, tr("A few words for your friends"))
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Txt("${about.text.length}/$ABOUT_MOST", type.small.copy(color = if (about.text.length >= ABOUT_MOST) Ink.chili else Ink.mute), Modifier.weight(1f))
                if (words != book.me.about) Button(if (working) tr("One moment") else tr("Save"), null, Look.Primary) { saveAbout() }
            }
        } }
        heading(tr("Friends"))
        fun onOff(on: Boolean) = if (on) tr("On") else tr("Off")
        item(contentType = SettingRow) { Pick(tr("Online now"), book.me.showOnline, onOff(book.me.showOnline), tr("A green dot while the app is open")) { go { friends.setMe { it.copy(showOnline = !it.showOnline) } } } }
        item(contentType = SettingRow) { Pick(tr("What I'm watching"), book.me.showWatching, onOff(book.me.showWatching), tr("Title and episode, while it plays")) { go { friends.setMe { it.copy(showWatching = !it.showWatching) } } } }
        item(contentType = SettingRow) { Pick(tr("Can be added by handle"), book.me.findable, onOff(book.me.findable), tr("Off: only by QR code or invite code")) { go { friends.setMe { it.copy(findable = !it.findable) } } } }
        friendsOnHome(store, nav)
        // What friends see on this profile's page (FriendPage): nothing more until one is on.
        heading(tr("Your page for friends"))
        item(contentType = SettingRow) { Pick(tr("Hours watched"), book.me.showStats, onOff(book.me.showStats), tr("Hours and titles watched")) { go { friends.setMe { it.copy(showStats = !it.showStats) } } } }
        item(contentType = SettingRow) { Pick(tr("Hours listened"), book.me.showHeard, onOff(book.me.showHeard), tr("Of music, radio and audiobooks")) { go { friends.setMe { it.copy(showHeard = !it.showHeard) } } } }
        item(contentType = SettingRow) { Pick(tr("Taste"), book.me.showTaste, onOff(book.me.showTaste), tr("The kinds you watch most")) { go { friends.setMe { it.copy(showTaste = !it.showTaste) } } } }
        item(contentType = SettingRow) { Pick(tr("Watched lately"), book.me.showRecent, onOff(book.me.showRecent), tr("The titles you watched lately, and those you finished")) { go { friends.setMe { it.copy(showRecent = !it.showRecent) } } } }
        item(contentType = SettingRow) { Pick(tr("My list"), book.me.showList, onOff(book.me.showList), tr("The titles in your list")) { go { friends.setMe { it.copy(showList = !it.showList) } } } }
        aside(tr("Your handle and friends are kept by your sync. Without sync or a backup locked with a password, a lost device takes them with it."), top = 6.dp)

        if (book.blocked.isNotEmpty()) {
            heading(tr("Blocked"))
            for (c in book.blocked) item(key = "b" + c.key) { PersonLine(c, c.handle?.let { "@$it" } ?: "") { Button(tr("Unblock")) { go { friends.unblock(c) } } } }
        }
    } } } }
}

/** A part of [FriendsMePage]: its name, small, over what is in it, on a raised card. */
@Composable
private fun Panel(name: String, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp), Arrangement.spacedBy(10.dp)) {
        Txt(name, LocalType.current.small.copy(fontSize = 13.sp, letterSpacing = .3.sp), Modifier.padding(start = 6.dp))
        content()
    }

/** A field for a few lines of words, up to [ABOUT_MOST] letters. */
@Composable
internal fun WordsField(text: TextFieldState, hint: String, most: Int = ABOUT_MOST, tall: Int = 7, ground: Color = Ink.well) {
    val type = LocalType.current
    var on by remember { mutableStateOf(false) }
    BasicTextField(text, Modifier.fillMaxWidth().typedIn(remember(text) { Typed(text) }).onFocusChanged { on = it.isFocused },
        inputTransformation = InputTransformation.maxLength(most), textStyle = type.label.copy(fontSize = type.row.fontSize, color = Ink.ivory),
        lineLimits = TextFieldLineLimits.MultiLine(3, tall), cursorBrush = SolidColor(Ink.pandan),
        decorator = { inner ->
            Box(Modifier.fillMaxWidth().fieldLook(on, ground, Color.Transparent, 20.dp).padding(horizontal = 18.dp, vertical = 14.dp)) {
                if (text.text.isEmpty()) Txt(hint, type.label.copy(fontSize = type.row.fontSize, color = Ink.mute), maxLines = 4)
                inner()
            }
        })
}

/** This profile's handle as it is being changed: checked a moment after each letter, and following a change from elsewhere. */
class HandleEditing(val text: TextFieldState) {
    var state by mutableStateOf<HandleState?>(null)
    val typed get() = cleanHandle(text.text.toString())
}

@Composable
fun rememberHandleEditing(): HandleEditing {
    val friends = LocalStore.current.friends; val mine = friends.book().me.handle
    val e = remember { HandleEditing(TextFieldState(mine.orEmpty())).also { if (mine != null) it.state = HandleState.Yours } }
    val typed = e.typed
    LaunchedEffect(typed, mine) {
        if (typed.isEmpty()) { e.state = null; return@LaunchedEffect }
        handleProblem(typed)?.let { e.state = HandleState.Bad(it); return@LaunchedEffect }
        if (typed == mine) { e.state = HandleState.Yours; return@LaunchedEffect }
        delay(400); e.state = friends.check(typed)
    }
    var shown by remember { mutableStateOf(mine.orEmpty()) }
    LaunchedEffect(mine) { val h = mine.orEmpty(); if (e.typed == shown) e.text.setTextAndPlaceCursorAtEnd(h); shown = h }
    return e
}

/** The handle's field, and a line under it: whether it is free, taken or this profile's, or what it can be. */
@Composable
fun HandleField(e: HandleEditing, modifier: Modifier = Modifier, end: @Composable RowScope.() -> Unit = {}, onDone: () -> Unit) {
    val type = LocalType.current; val h = e.typed
    Column(modifier, Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Field(e.text, tr("Pick a handle"), Modifier.weight(1f), ImeAction.Done, most = 20, ground = Ink.well) { onDone() }
            if (e.state == HandleState.Yours) Icon(Icons.check, 20.dp, Ink.pandan, Modifier.padding(end = 6.dp))
            end()
        }
        Txt(when (val s = e.state) {
            HandleState.Yours -> tr("@{1} is yours. Your friends can find you with it.", h)
            HandleState.Free -> tr("@{1} is free", h)
            HandleState.Taken -> tr("@{1} is taken", h)
            is HandleState.Bad -> s.problem.label
            HandleState.Unknown -> tr("The server can't be reached")
            null -> tr("3 to 20 of a–z, 0–9, _ and . Friends add you by it.")
        }, type.small.copy(color = when (e.state) { HandleState.Yours, HandleState.Free -> Ink.pandan; HandleState.Taken, is HandleState.Bad -> Ink.chili; else -> Ink.mute }), Modifier.seenWhileTyping(e.state).padding(horizontal = 6.dp), 3)
    }
}

/**
 * On Home, under the banner: the profile's friends who are here now, as faces with what they watch under them (none here, no row).
 * A face opens the friend: to ask them into the watch party (one is started for it if there is none), or to see all friends.
 */
@Composable
fun FriendsOnline(nav: Nav, edge: Dp) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val friends = store.friends
    // A word gone quiet goes from the row in its time too, not only when something else is heard.
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); tick++ } }
    val here = remember(friends.book().friends, tick, friends.heardAll) { friends.book().friends.mapNotNull { c -> friends.presence(c)?.let { c to it } }.sortedBy { if (it.second.watching != null) 0 else 1 } }
    if (here.isEmpty()) return
    val face = if (wide) 72.dp else 64.dp
    // A face opens their page: watching with them is there.
    fun open(c: Contact) = nav.push(Screen.Friend(c.key))
    Column(Modifier.padding(bottom = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 10.dp).height(32.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Txt(tr("Friends online"), type.row, Modifier.weight(1f))
            Row(Modifier.pressable(16.dp) { nav.push(Screen.Friends) }.padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Txt(tr("See all"), type.small); Icon(Icons.forward, 14.dp, Ink.mute) }
        }
        Margins(edge, edge) { val drag = rememberLazyListState(); androidx.compose.foundation.lazy.LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(here.size, key = { here[it].first.key }) { i ->
                val (c, p) = here[i]
                val lift = rememberCardLift()
                Column(Modifier.width(face + 20.dp).pressable(18.dp, picture = lift) { open(c) }.padding(vertical = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                    Box(Modifier.lifted(lift, face / 2, shade = false)) { FriendFace(c, face, simple = true); HereDot(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp)) }
                    Txt(c.label, type.label, maxLines = 1)
                    Txt(p.watching?.substringBefore(" · ") ?: tr("Online"), type.small.copy(color = Ink.said(HERE), textAlign = TextAlign.Center), maxLines = 1)
                }
            }
        } }
    }
}

/** On Home: what friends watched lately (those who share it), newest first, each with their face; a press opens it here. */
@Composable
fun FriendsWatched(nav: Nav, edge: Dp) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val book = store.friends.book()
    val seen = remember(book.friends) { book.friends.flatMap { c -> c.shown?.recent.orEmpty().distinctBy { it.name.trim().lowercase() }.take(4).map { c to it } }.sortedByDescending { it.second.at }.take(14) }
    if (seen.isEmpty()) return
    val w = if (wide) 128.dp else 108.dp
    Column(Modifier.padding(bottom = 22.dp)) {
        Txt(tr("Friends watched lately"), type.row, Modifier.padding(start = edge, end = edge, bottom = 10.dp).height(32.dp).wrapContentHeight(), 1)
        Margins(edge, edge) { val drag = rememberLazyListState(); androidx.compose.foundation.lazy.LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(seen.size, key = { seen[it].first.key + "\n" + seen[it].second.name.trim().lowercase() }) { i ->
                val (c, x) = seen[i]
                val lift = rememberCardLift(); Column(Modifier.width(w).pressable(12.dp, picture = lift) { openSent(store, nav, SentTitle(x.name, poster = x.poster, type = x.type)) }, Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.lifted(lift, 10.dp)) { Poster(Title(x.name, "", "", x.poster, type = x.type), w, w * 1.45f)
                        Box(Modifier.align(Alignment.TopEnd).offset((-6).dp, 6.dp).background(Ink.base, RoundedCornerShape(12.dp)).padding(2.dp)) { FriendFace(c, 26.dp) } }
                    Txt(x.name, type.small.copy(color = Ink.ivory), maxLines = 1)
                    Txt(listOfNotNull(c.label, x.place).joinToString(" · "), type.small, maxLines = 1)
                }
            }
        } }
    }
}

/** On Home: watch parties planned, soonest first, to answer or start. */
@Composable
fun PlansRow(nav: Nav, edge: Dp) {
    val store = LocalStore.current; val type = LocalType.current
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); tick++ } }
    val plans = remember(store.friends.book().plans, tick) { store.friends.plans() }
    if (plans.isEmpty()) return
    Column(Modifier.padding(bottom = 22.dp)) {
        Txt(tr("Watch parties planned"), type.row, Modifier.padding(start = edge, end = edge, bottom = 10.dp).height(32.dp).wrapContentHeight(), 1)
        Margins(edge, edge) { val drag = rememberLazyListState(); androidx.compose.foundation.lazy.LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(plans.size, key = { plans[it].id }) { i -> PlanCard(nav, plans[i], Modifier.width(300.dp), even = true) }
        } }
    }
}

/** On Home: what friends like that this profile hasn't watched or kept, by how many and how near their taste is; their faces on it. */
@Composable
fun FriendPicks(nav: Nav, edge: Dp) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val book = store.friends.book()
    val picks = remember(book.friends, store.saved.library.size, store.saved.history.size) { store.friends.picks() }
    if (picks.size < 2) return
    val w = if (wide) 128.dp else 108.dp
    Column(Modifier.padding(bottom = 22.dp)) {
        Txt(tr("Your friends like"), type.row, Modifier.padding(start = edge, end = edge, bottom = 10.dp).height(32.dp).wrapContentHeight(), 1)
        Margins(edge, edge) { val drag = rememberLazyListState(); androidx.compose.foundation.lazy.LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(picks.size, key = { picks[it].first.name }) { i ->
                val (t, who) = picks[i]
                val lift = rememberCardLift(); Column(Modifier.width(w).pressable(12.dp, picture = lift) { openSent(store, nav, SentTitle(t.name, poster = t.poster, type = t.type)) }, Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.lifted(lift, 10.dp)) { Poster(Title(t.name, "", "", t.poster, type = t.type), w, w * 1.45f)
                        Row(Modifier.align(Alignment.TopEnd).offset((-6).dp, 6.dp), Arrangement.spacedBy((-8).dp)) { for (c in who.take(3)) Box(Modifier.background(Ink.base, RoundedCornerShape(12.dp)).padding(2.dp)) { FriendFace(c, 24.dp) } } }
                    Txt(t.name, type.small.copy(color = Ink.ivory), maxLines = 1)
                    Txt(if (who.size == 1) who[0].label else tr("{1} and {2} more", who[0].label, who.size - 1), type.small, maxLines = 1)
                }
            }
        } }
    }
}

/** On a title's page: friends watching it along with this profile, where each is, and the next one together (a party, they asked in). */
@Composable
fun AlongBand(nav: Nav, t: Title, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val friends = store.friends; val scope = rememberCoroutineScope()
    val along = remember(friends.book().alongs, t.name) { friends.alongsOf(t.name) }
    if (along.isEmpty()) return
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) { for (a in along) { val c = friends.book().of(a.friend) ?: continue
        Row(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)).border(1.dp, if (friends.ahead(a)) Ink.pandan.copy(alpha = .5f) else Ink.line, RoundedCornerShape(18.dp)).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            FriendFace(c, 36.dp)
            Column(Modifier.weight(1f)) {
                Txt(tr("Watching along with {1}", c.label), type.label, maxLines = 1)
                Txt(listOfNotNull(a.theirs?.let { tr("{1}: {2}", c.label, it) }, a.mine?.let { tr("You: {1}", it) }).joinToString(" · ").ifEmpty { tr("Not started yet") }, type.small.copy(color = if (friends.ahead(a)) Ink.pandan else Ink.mute), maxLines = 1)
            }
            Box(Modifier.pressable(21.dp) { scope.launch {
                val party = store.party
                val e = (if (party.active) null else party.start(store.profile.name, store.profile.avatar)) ?: friends.invite(c, party.code.orEmpty(), t.name)
                if (e != null) store.notice = e else { store.notice = tr("{1} is invited", c.label); nav.partyPlay = null; nav.party = PartyView.Room }
            } }.semantics { contentDescription = tr("Watch together") }.size(42.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(Icons.people, 18.dp, Ink.base) }
        }
    } }
}

/**
 * Friends' rows on this profile's Home: each on or off (Watched lately and Friends like off until turned on), in an order moved
 * a row at a time, and where on Home they go. Friends online stays first, Live TV and Keep watching right after it.
 */
fun LazyListScope.friendsOnHome(store: Store, nav: Nav, /** On Home rows' own page, where the others are moved too. */ here: Boolean = false) {
    heading(tr("Friends on Home"))
    val me = store.friends.book().me
    val order = (me.homeOrder + FriendRow.entries).distinct()
    fun set(f: (FriendMe) -> FriendMe) { store.scope.launch { store.friends.setMe(f) } }
    for ((i, r) in order.withIndex()) item(key = "home row " + r.name, contentType = SettingRow) {
        val on = r in me.homeOn
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Pick(r.label, on, if (on) tr("On") else tr("Off")) { set { it.copy(homeOn = if (on) it.homeOn - r else it.homeOn + r) } } }
            // Up and down: before or after the one next to it.
            for ((dir, icon, what) in listOf(Triple(-1, Icons.down, tr("Move up")), Triple(1, Icons.down, tr("Move down")))) { val j = i + dir
                val can = j in order.indices
                Box(Modifier.then(if (can) Modifier.pressable(20.dp) { set { val l = order.toMutableList(); l[i] = l[j].also { l[j] = l[i] }; it.copy(homeOrder = l) } } else Modifier)
                    .semantics { contentDescription = what }.size(40.dp).background(Ink.raised, CircleShape), Alignment.Center) {
                    Icon(icon, 16.dp, if (can) Ink.ivory else Ink.mute.copy(alpha = .35f), if (dir < 0) Modifier.graphicsLayer { rotationZ = 180f } else Modifier) }
            }
        }
    }
    item(key = "home rows at", contentType = SettingRow) { Pick(tr("Where on Home"), false, me.homeAt.label) {
        nav.sheet = Sheet(tr("Where on Home"), null, RowsAt.entries.map { a -> a.label to { set { it.copy(homeAt = a) } } }, chosen = me.homeAt.ordinal)
    } }
    if (!here) item(key = "home rows note") { Txt(tr("Home's other rows are put in order in Settings, Appearance, Home rows"), LocalType.current.small.copy(color = Ink.mute), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), 3) }
}

/** One floating card: who, what they ask, a yes and a no. */
private class Ask(val id: String, val c: Contact, val text: String, val yes: String, val onYes: () -> Unit, val onNo: () -> Unit)

/**
 * Asks over whatever is open, on a phone just over the tabs, elsewhere at the top right: friends asking to be let into this
 * profile's watch party (shown over a video too: the party's host is often watching), and asks into a friend's (not over a
 * video). Each stays until answered, put aside, over, or old ([INVITE_FRESH], [KNOCK_FRESH]).
 */
@Composable
fun InviteCards(modifier: Modifier, playing: Boolean) {
    val store = LocalStore.current; val type = LocalType.current; val friends = store.friends
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); tick++ } }
    val invites = remember(friends.book().friends, tick, friends.invitesAll, store.party.code) { friends.invites() }
    val knocks = remember(friends.book().friends, tick, friends.knocksAll, store.party.code) { friends.knocks() }
    // Once answered, the page has the focus back.
    fun done() { NavHolder.nav?.let { it.closedSheet++ } }
    val asks = knocks.mapNotNull { k -> friends.book().of(k.from)?.let { c -> Ask("k" + k.from, c, tr("{1} wants to join your watch party", c.label), tr("Let in"),
            { scope.launch { friends.letIn(k)?.let { store.notice = it } }; done() }, { friends.dropKnock(k); done() }) } } +
        (if (playing) emptyList() else invites.mapNotNull { i -> friends.book().of(i.from)?.let { c -> Ask("i" + i.from + i.code, c,
            if (i.music) tr("{1} asks you to listen together", c.label) else if (i.what != null) tr("{1} invites you to watch {2}", c.label, i.what) else tr("{1} invites you to a watch party", c.label), tr("Join"),
            { friends.join(i); done() }, { friends.dropInvite(i); done() }) } }) +
        // Into a playlist: put aside here, it waits with the playlists.
        (if (playing) emptyList() else store.music.shared.let { s -> s.asks.filter { it.id !in s.aside }.mapNotNull { a -> friends.book().of(a.from)?.let { c -> Ask("l" + a.id, c, tr("{1} invites you to fill their playlist {2}", c.label, a.name), tr("Join"),
            { scope.launch { s.answer(a, true)?.let { store.notice = it } }; done() }, { s.putAside(a.id); done() }) } } })
    if (asks.isEmpty()) return
    // With a remote (a TV), the newest takes the focus as it comes: OK says yes, right puts it aside; anywhere else, it waits.
    val join = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(asks.first().id) { join.take() }
    Column(modifier.widthIn(max = 420.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        for ((n, a) in asks.take(3).withIndex()) key(a.id) {
            // Swiped away: Not now, as its ✕.
            Row(Modifier.fillMaxWidth().swipeAway(a.id) { a.onNo() }.then(if (Ink.glass) Modifier.panelled(RoundedCornerShape(22.dp)) else Modifier.shadow(18.dp, RoundedCornerShape(22.dp)).background(if (Ink.light) Ink.panel else Color(0xF7101319), RoundedCornerShape(22.dp))).border(1.dp, Ink.pandan.copy(alpha = .35f), RoundedCornerShape(22.dp))
                .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Box { FriendFace(a.c, 42.dp); if (friends.presence(a.c) != null) HereDot(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp)) }
                Txt(a.text, type.label.copy(color = Ink.ivory), Modifier.weight(1f), 2)
                // Right from yes is Not now, and back: a remote goes between the two.
                val yes = remember { FocusRequester() }; val no = remember { FocusRequester() }
                Button(a.yes, null, Look.Primary, (if (n == 0) Modifier.focusRequester(join) else Modifier).focusRequester(yes).focusProperties { right = no }) { a.onYes() }
                Box(Modifier.focusRequester(no).focusProperties { left = yes }.pressable(19.dp) { a.onNo() }.semantics { contentDescription = tr("Not now") }.size(38.dp).background(Ink.raised, CircleShape), Alignment.Center) { Icon(Icons.close, 16.dp, Ink.mute) }
            }
        }
    }
}
