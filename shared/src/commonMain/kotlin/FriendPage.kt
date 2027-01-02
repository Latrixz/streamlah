package com.streamlah

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A friend's own page: their card (picture, name, handle, words), whether they are here and what they watch, the ways to watch
 * with them (join the party they asked you into, ask to be let into theirs, or ask them into yours), what they chose to show
 * friends (hours and titles watched, what they watch most, their list), and, at the end, their nickname, removing and blocking.
 */
@Composable
fun FriendPage(nav: Nav, key: String) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val friends = store.friends
    val c = friends.book().of(key)?.takeIf { it.bond == Bond.Friend }
    // No longer a friend (removed here or elsewhere): back to the list.
    if (c == null) { LaunchedEffect(Unit) { if (nav.stack.lastOrNull() == Screen.Friend(key)) nav.pop() }; return }
    val scope = rememberCoroutineScope()
    val edge = if (wide) 28.dp else 20.dp
    var said by remember { mutableStateOf<Outcome?>(null) }
    var working by remember { mutableStateOf(false) }
    fun go(f: suspend () -> String?) { if (!working) scope.launch { working = true; said = null; try { f()?.let { said = bad(it) } } finally { working = false } } }
    // What is kept of their page may be older than their card says: asked for again.
    LaunchedEffect(key) { runCatching { friends.freshen(c) } }
    // Who is here goes on its own after a while; the buttons that say "Invited" or "Asked" turn back.
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(10_000); tick++ } }
    val p = remember(tick, friends.heardAll, c) { friends.presence(c) }
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val nickname = remember { TextFieldState(c.nickname) }

    val list = rememberLazyListState()
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 110.dp) { val middle = centred(680.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped(14.dp) {
        item { PageName(tr("Friends"), nav) }
        // Their card: a band, their picture over its edge, and what they say; here now, in green.
        item { Column(Modifier.padding(top = 6.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(28.dp)).border(1.dp, Ink.line, RoundedCornerShape(28.dp))) {
            // The picture in the middle, over the band's edge, its frame whole (wings and all); what they say centred under it.
            val worn = c.frame?.takeIf { c.name.isNotEmpty() && LocalStore.current.frames.mayWear(it, c.key) }
            CardTop(worn, worn != null || c.name.isNotEmpty() && c.picture != null, Brush.linearGradient(listOf((if (p != null) HERE else Ink.pandan).copy(alpha = .45f), Ink.pandan.copy(alpha = .08f)))) { size ->
                Box { FriendFace(c, size, moving = true, grand = true); if (p != null) HereDot(Modifier.align(Alignment.BottomEnd).offset((-2).dp, (-2).dp)) }
            }
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
                Txt(c.label, type.title.copy(textAlign = TextAlign.Center), maxLines = 1)
                Txt(listOfNotNull(c.handle?.let { "@$it" }, c.nickname.takeIf { it.isNotBlank() && c.name.isNotBlank() }?.let { c.name }).joinToString(" · "), type.label.copy(color = Ink.mute, textAlign = TextAlign.Center), maxLines = 1)
                if (p != null) Txt(p.watching?.let { tr("Watching {1}", it) } ?: tr("Online now"), type.label.copy(color = Ink.said(HERE), textAlign = TextAlign.Center), maxLines = 2)
                if (c.about.isNotBlank()) Txt(c.about, type.body.copy(textAlign = TextAlign.Center), Modifier.padding(top = 10.dp), 6)
                if (c.since > 0) Txt(sinceText(c.since), type.small, Modifier.padding(top = 8.dp))
                // Watching with them, and a chat with them (how many unread on it), side by side at the card's foot.
                WatchWith(nav, c, p, first, Modifier.padding(top = 14.dp)) { e -> said = e?.let(::bad) }
            }
        } }
        said?.let { s -> item { Said(s) } }
        // Planned with them, and series watched along with them.
        val planned = friends.plans().filter { pl -> pl.host == key || pl.hosting && key in pl.who }
        if (planned.isNotEmpty()) { item { SharedHead(tr("Planned")) }; for (pl in planned) item(key = "p" + pl.id) { PlanCard(nav, pl, Modifier.fillMaxWidth()) } }
        val along = friends.book().alongs.values.filter { it.friend == key }
        if (along.isNotEmpty()) { item { SharedHead(tr("Watching along")) }
            item { ShownCard(Modifier, PaddingValues(top = 8.dp, bottom = 8.dp)) { for (a in along) Row(Modifier.fillMaxWidth().pressable(14.dp) { openSent(store, nav, a.title) }.padding(horizontal = 18.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Poster(Title(a.title.name, a.title.url, a.title.source, a.title.poster, type = a.title.type), 40.dp, 58.dp, radius = 7.dp)
                Column(Modifier.weight(1f)) { Txt(a.title.name, type.row, maxLines = 1); Txt(listOfNotNull(a.theirs?.let { tr("{1}: {2}", c.label, it) }, a.mine?.let { tr("You: {1}", it) }).joinToString(" · ").ifEmpty { tr("Not started yet") }, type.small, maxLines = 1) }
            } } } }
        // What they show friends, as they chose; nothing yet, the shape of what could be there, faint.
        val shown = c.shown
        item { SharedHead(tr("Shared with friends")) }
        if (shown == null) item { NothingShared(c) }
        else {
            if (shown.hours != null || shown.titles != null) item { ShownCard { Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                shown.hours?.let { Figure(Icons.clock, it.toString(), tr("Hours watched"), true, Modifier.weight(1f)) }
                if (shown.hours != null && shown.titles != null) Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp).width(1.dp).fillMaxHeight().background(Ink.line))
                shown.titles?.let { Figure(Icons.film, it.toString(), tr("Titles watched"), false, Modifier.weight(1f)) }
            } } }
            shown.heard?.let { h -> item { ShownCard { Row(Modifier.fillMaxWidth()) { Figure(MusicIcons.note, groupedNumber(h), tr("Hours listened"), true, Modifier.weight(1f)) } } } }
            shown.taste?.takeIf { it.isNotEmpty() }?.let { t -> item { Taste(t.map { it.kind to it.share }, theirs = true) } }
            shown.recent?.let { r -> item { ShownCard(Modifier, PaddingValues(top = 16.dp, bottom = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Chip(Icons.clock); Txt(tr("Watched lately"), type.row, Modifier.weight(1f), 1) }
                if (r.isEmpty()) Txt(tr("Nothing yet"), type.small, Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp))
                else Column(Modifier.padding(top = 8.dp)) { for (w in r.take(5)) Row(Modifier.fillMaxWidth().pressable(14.dp) { openSent(store, nav, SentTitle(w.name, poster = w.poster, type = w.type)) }.padding(horizontal = 18.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Poster(Title(w.name, "", "", w.poster, type = w.type), 40.dp, 58.dp, radius = 7.dp)
                    Column(Modifier.weight(1f)) { Txt(w.name, type.row, maxLines = 1); Txt(listOfNotNull(w.place, agoText(w.at, store.platform.now())).joinToString(" · "), type.small, maxLines = 1) }
                } }
            } } }
            // What they finished (Completed), newest first: shown with what they watched lately.
            shown.done?.takeIf { it.isNotEmpty() }?.let { l -> item { ShownCard(Modifier, PaddingValues(top = 16.dp, bottom = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Chip(Icons.check); Txt(tr("Completed"), type.row, Modifier.weight(1f), 1)
                    shown.doneCount?.let { Txt(tr("{1} titles", it), type.small, maxLines = 1) }
                }
                LazyRow(Modifier.padding(top = 14.dp), contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(l.size) { i -> val x = l[i]
                        val lift = rememberCardLift(); Column(Modifier.width(104.dp).pressable(12.dp, picture = lift) { openSent(store, nav, SentTitle(x.name, poster = x.poster, type = x.type)) }, Arrangement.spacedBy(6.dp)) {
                            Poster(Title(x.name, "", "", x.poster, type = x.type), 104.dp, 150.dp, Modifier.lifted(lift, 10.dp))
                            if (x.poster != null) Txt(x.name, type.small.copy(color = Ink.ivory), maxLines = 2)
                        }
                    }
                }
            } } }
            shown.list?.let { l -> item { ShownCard(Modifier, PaddingValues(top = 16.dp, bottom = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Chip(Icons.library); Txt(tr("My list"), type.row, Modifier.weight(1f), 1)
                    shown.listCount?.let { Txt(tr("{1} titles", it), type.small, maxLines = 1) }
                }
                if (l.isEmpty()) Txt(tr("Nothing in it yet"), type.small, Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp))
                else LazyRow(Modifier.padding(top = 14.dp), contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(l.size) { i -> val x = l[i]
                        // Theirs, from their sources: opened here as a search for it.
                        val lift = rememberCardLift(); Column(Modifier.width(104.dp).pressable(12.dp, picture = lift) { nav.searchFor(x.name) }, Arrangement.spacedBy(6.dp)) {
                            Poster(Title(x.name, "", "", x.poster, type = x.type), 104.dp, 150.dp, Modifier.lifted(lift, 10.dp))
                            // Without a picture the poster says its name itself.
                            if (x.poster != null) Txt(x.name, type.small.copy(color = Ink.ivory), maxLines = 2)
                        }
                    }
                }
            } } }
        }
        // Theirs to name, and to let go: one card, a line each.
        item { SharedHead(tr("Friend")) }
        item { ShownCard(Modifier, PaddingValues(0.dp)) {
            Column(Modifier.padding(start = 18.dp, end = 14.dp, top = 16.dp, bottom = 14.dp), Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { Chip(Icons.edit); Txt(tr("Nickname"), type.row, maxLines = 1) }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Field(nickname, c.name.ifBlank { c.handle?.let { "@$it" } ?: tr("Nickname") }, Modifier.weight(1f), ImeAction.Done, ground = Ink.well) { friends.rename(c, nickname.text.toString()); said = good(tr("Saved")) }
                    if (nickname.text.toString().trim() != c.nickname) Button(tr("Save"), null, Look.Primary) { friends.rename(c, nickname.text.toString()); said = good(tr("Saved")) }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
            Line(Icons.bin, tr("Remove friend"), Ink.ivory) { nav.sheet = Sheet(tr("Remove {1}?", c.label), tr("They are told, and can send a request again."), listOf(tr("Keep") to {}, tr("Remove") to { go { friends.remove(c) }; Unit })) }
            Box(Modifier.padding(start = 62.dp).fillMaxWidth().height(1.dp).background(Ink.line))
            Line(Icons.lock, tr("Block"), Ink.chili) { nav.sheet = Sheet(tr("Block {1}?", c.label), tr("They are no longer your friend, and nothing they send reaches you."), listOf(tr("Keep") to {}, tr("Block") to { go { friends.block(c) }; Unit })) }
        } }
    } } } }
}

/**
 * The ways to watch with [c], as things are: join the party they asked you into; ask to be let into the one they are in;
 * or ask them into yours (one is started for it if there is none). What was just asked says so a while, then can be asked again.
 */
@Composable
private fun WatchWith(nav: Nav, c: Contact, p: Friends.Presence?, first: FocusRequester, modifier: Modifier = Modifier, said: (String?) -> Unit) {
    val store = LocalStore.current; val friends = store.friends; val party = store.party
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    fun go(f: suspend () -> String?) { if (!working) scope.launch { working = true; try { said(f()) } finally { working = false } } }
    val now = store.platform.now()
    val ask = friends.invites().firstOrNull { it.from == c.key }
    val at = friends.invitedAt(c, party.code); val just = at != null && now - at < 30_000; val again = at != null || friends.declined(c, party.code)
    val knocked = friends.knockedAt(c); val knocking = knocked != null && now - knocked < 30_000
    val unread = friends.book().chat(c.key).unread
    var firstTaken = false
    fun m(): Modifier = if (!firstTaken) { firstTaken = true; Modifier.focusRequester(first) } else Modifier
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        // Their party, to join or to be let into: the whole width over the two.
        if (ask != null) CardButton(tr("Join their watch party"), Icons.people, Look.Primary, m().fillMaxWidth()) { friends.join(ask) }
        // In a party of their own (not this one): ask to be let in.
        else if (p?.party != null && party.code?.let(::partyTag) != p.party)
            CardButton(if (knocking) tr("Asked") else tr("Ask to join"), Icons.people, Look.Primary, m().fillMaxWidth(), enabled = !knocking && !working) { go { friends.knock(c) } }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
            CardButton(if (just) tr("Invited") else if (again) tr("Invite again") else if (party.active) tr("Invite to the watch party") else tr("Start a watch party"), null,
                if (ask == null && p?.party == null) Look.Primary else Look.Plain, m().weight(1f).fillMaxHeight(), enabled = !just && !working) {
                go {
                    val e = (if (party.active) null else party.start(store.profile.name, store.profile.avatar)) ?: friends.invite(c, party.code.orEmpty(), party.room?.media?.label)
                    if (e == null) { store.notice = tr("{1} is invited", c.label); nav.partyPlay = null; nav.party = PartyView.Room }
                    e
                }
            }
            CardButton(if (unread > 0) tr("Message") + " · $unread" else tr("Message"), Icons.chat, if (unread > 0) Look.Primary else Look.Plain, m().fillMaxHeight()) { nav.push(Screen.Chat(c.key)) }
        }
    }
}

/**
 * A button at the foot of a profile's card: on the card's own colour a plain one has a fine edge, and long words (Tamil)
 * take two lines rather than being cut. Without [onClick] it is only shown, as on What friends see.
 */
@Composable
internal fun CardButton(text: String, icon: ImageVector?, look: Look, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: (() -> Unit)?) {
    val fg = if (!enabled) Ink.mute else if (look == Look.Primary) Ink.on else Ink.ivory
    val shape = RoundedCornerShape(24.dp)
    Row(modifier.then(if (onClick != null) Modifier.pressable(24.dp, if (look == Look.Primary) Ink.ivory else Ink.pandan) { if (enabled) onClick() } else Modifier)
            .background(if (!enabled) Ink.line else if (look == Look.Primary) Ink.pandan else Ink.base.copy(alpha = .5f), shape)
            .then(if (look == Look.Primary || !enabled) Modifier else Modifier.border(1.dp, Ink.line, shape))
            .heightIn(min = 46.dp).padding(horizontal = 14.dp, vertical = 6.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (icon != null) Icon(icon, 18.dp, fg)
        Txt(text, LocalType.current.label.copy(color = fg, textAlign = TextAlign.Center), maxLines = 2)
    }
}

/**
 * The top of a profile's card: a band, the picture in the middle over its edge. Unframed, on a tile of the card's colour,
 * half over the band. In a [frame], the frame drawn whole as on the profile's own page: the picture as big as lets its
 * ornaments fit the card's width (the team's wings spread far to the sides), the band down to the picture's middle and as
 * much room above and below as the frame reaches there, so nothing touches the card's top or the name.
 */
@Composable
internal fun CardTop(frame: String?, framed: Boolean, band: Brush, face: @Composable (Dp) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val bandShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    if (!framed) Box(Modifier.fillMaxWidth().height(92.dp + 47.dp)) {
        Box(Modifier.fillMaxWidth().height(92.dp).background(band, bandShape))
        Box(Modifier.align(Alignment.BottomCenter).background(Ink.raised, RoundedCornerShape(24.dp)).padding(5.dp)) { face(84.dp) }
        return@BoxWithConstraints
    }
    // The picture inside the frame is the avatar's size / 1.18 (its ring fits the rest); the reach is of that.
    val ring = if (frame != null) 1.18f else 1f
    val d = cardFace(frame, maxWidth)
    val spread = frameSpread(frame, d)
    val middle = maxOf(92.dp, 14.dp + d * (.5f + spread.up))
    Box(Modifier.fillMaxWidth().height(middle + d * (.5f + spread.down))) {
        Box(Modifier.fillMaxWidth().height(middle).background(band, bandShape))
        Box(Modifier.align(Alignment.TopCenter).padding(top = middle - d * ring / 2).size(d * ring), Alignment.Center) { face(d * ring) }
    }
}

/** The picture's size in a profile card [width] wide (its frame's ring and ornaments outside it): as big as on the card's tile, or as lets the frame's ornaments fit the width less a little. */
internal fun cardFace(frame: String?, width: Dp): Dp {
    // In a frame the picture itself is as big as an unframed one's tile (84), its ring outside: big enough for a frame's full form (wings).
    val most = 84.dp
    fun fit(d: Dp) = minOf(most, (width - 16.dp) / (1 + 2 * frameSpread(frame, d).side))
    // Smaller, a frame may draw its compact form, which reaches less.
    // Before the card has its width (a first measure), never nothing.
    return fit(most).let { if (it < most) fit(it) else it }.coerceAtLeast(24.dp)
}

/** A part's name over it, small and spaced. */
@Composable
private fun SharedHead(name: String) = Txt(name.uppercase(), LocalType.current.small.copy(fontSize = 11.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold), Modifier.padding(start = 6.dp, top = 18.dp))

/** The page's cards below the top: raised, rounded, a fine edge. */
@Composable
private fun ShownCard(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(18.dp), content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).border(1.dp, Ink.line, RoundedCornerShape(24.dp)).padding(padding), content = content)

/** An icon in a soft round of the accent. */
@Composable
private fun Chip(icon: ImageVector, tint: Color = Ink.pandan) =
    Box(Modifier.size(32.dp).background(tint.copy(alpha = .14f), CircleShape), Alignment.Center) { Icon(icon, 16.dp, tint) }

/** A number and what it counts, with its icon. */
@Composable
private fun Figure(icon: ImageVector, n: String, label: String, lit: Boolean, modifier: Modifier) {
    val type = LocalType.current
    Row(modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Chip(icon, if (lit) Ink.pandan else Ink.ivory)
        Column(Modifier.weight(1f)) {
            Txt(n, type.title.copy(color = if (lit) Ink.pandan else Ink.ivory), maxLines = 1)
            Txt(label, type.small, maxLines = 2)
        }
    }
}

/** A line of the friend's card that does something: its icon, its words, an arrow. */
@Composable
private fun Line(icon: ImageVector, words: String, tint: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().pressable(0.dp, inside = RoundedCornerShape(0.dp), onClick = onClick).padding(start = 18.dp, end = 16.dp, top = 14.dp, bottom = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Chip(icon, tint); Txt(words, LocalType.current.row.copy(color = tint), Modifier.weight(1f), 1); Icon(Icons.forward, 14.dp, Ink.mute)
    }
}

/** Nothing shared yet: the three things a friend may share, faint and locked, and a word on it. */
@Composable
private fun NothingShared(c: Contact) {
    val type = LocalType.current
    ShownCard(Modifier, PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 20.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
            for ((icon, name) in listOf(Icons.film to tr("Hours watched"), Icons.sparkle to tr("Taste"), Icons.clock to tr("Watched lately"), Icons.library to tr("My list")))
                Column(Modifier.weight(1f).fillMaxHeight().heightIn(min = 92.dp).background(Ink.base.copy(alpha = .6f), RoundedCornerShape(18.dp)).border(1.dp, Ink.line, RoundedCornerShape(18.dp)).padding(10.dp),
                    Arrangement.spacedBy(10.dp), Alignment.Start) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Icon(icon, 18.dp, Ink.mute.copy(alpha = .7f)); Spacer(Modifier.weight(1f)); Icon(Icons.lock, 12.dp, Ink.mute.copy(alpha = .5f)) }
                    // Where a number would be: a faint bar.
                    Box(Modifier.width(34.dp).height(10.dp).background(Ink.mute.copy(alpha = .16f), RoundedCornerShape(5.dp)))
                    Spacer(Modifier.weight(1f)); Txt(name, type.small.copy(fontSize = 11.sp, lineHeight = 13.sp), maxLines = 2)
                }
        }
        Txt(tr("{1} hasn't shared more yet.", c.label), type.row, Modifier.padding(start = 4.dp, top = 18.dp), 2)
        Txt(tr("What they choose to share shows here: hours watched and listened, taste, what they watched lately and their list."), type.small, Modifier.padding(start = 4.dp, top = 4.dp), 3)
    }
}

/** How long ago, to the hour: "Just now", "3 h ago", "Yesterday", "4 days ago". */
fun agoText(at: Long, now: Long): String {
    val h = ((now - at) / 3_600_000L).coerceAtLeast(0)
    return when { h < 1 -> tr("Just now"); h < 24 -> tr("{1} h ago", h); h < 48 -> tr("Yesterday"); else -> tr("{1} days ago", h / 24) }
}
