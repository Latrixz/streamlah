package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/*
 * Listening together as it looks (boards listen-together-phone, listen-together-wide): the panel of the room, or the way into one; the faces
 * of who listens over what plays; and who added each song of the queue.
 */

/** Someone of the room, by how they look there. */
@Composable
private fun MemberFace(m: RoomMember, size: Dp) = Avatar(m.avatar, size, frame = m.look.frame, picture = m.look.picture, simple = true)

/** Who put in [x]: the one still here, else by the name they had. */
@Composable
internal fun RoomAdder(x: RoomSong, size: Dp) {
    val r = LocalStore.current.music.together.room ?: return; val m = r.member(x.by)
    Box(Modifier.semantics { contentDescription = tr("Added by {1}", if (x.by == r.you) tr("You") else m?.name ?: x.name) }) { if (m != null) MemberFace(m, size) else Avatar(ROBOT, size, simple = true) }
}

/** Over what plays, in a room: who listens, a press away from the room's panel. */
@Composable
internal fun RoomStrip(nav: Nav?, modifier: Modifier = Modifier) {
    val store = LocalStore.current; val t = store.music.together; val r = t.room; val type = LocalType.current
    Row(modifier.pressable(18.dp) { nav?.together = true }.padding(horizontal = 8.dp, vertical = 5.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (r == null) Txt(tr("Connecting"), type.small.copy(color = nowInk))
        else {
            Row(horizontalArrangement = Arrangement.spacedBy((-7).dp)) { for (m in r.members.take(4)) MemberFace(m, 24.dp) }
            Column {
                Txt(if (r.members.size == 1) tr("Just you so far") else tr("{1} listening", r.members.size), type.label.copy(fontSize = 13.sp, color = nowInk), maxLines = 1)
                val x = t.playing
                Txt(if (!t.sounds) tr("Only adding songs") else if (t.held) tr("Paused for you") else if (r.members.firstOrNull { it.id == r.you }?.lacks == true) tr("Not in your sources") else if (x == null) tr("Add a song to begin") else tr("Added by {1}", if (x.by == r.you) tr("You") else r.member(x.by)?.name ?: x.name),
                    type.small.copy(fontSize = 12.sp, color = nowInk.copy(alpha = .75f)), maxLines = 1)
            }
            // A screen everyone in the room sees: with its code their phones add songs.
            if (store.platform.isTv) t.code?.let { Txt(tr("Code {1}", prettyParty(it)), type.label.copy(fontSize = 13.sp, color = nowInk), Modifier.padding(start = 6.dp).background(nowInk.copy(alpha = .14f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp), maxLines = 1) }
        }
    }
}

/** On Music's front: the room this device is in, or the way to listen together. */
@Composable
internal fun TogetherLine(nav: Nav, modifier: Modifier) {
    val store = LocalStore.current; val t = store.music.together; val type = LocalType.current; val r = t.room
    Row(modifier.fillMaxWidth().pressable(16.dp) { nav.together = true }.background(if (t.active) Ink.pandan.copy(alpha = .14f) else Ink.raised, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (r != null) Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) { for (m in r.members.take(3)) MemberFace(m, 26.dp) } else Icon(Icons.people, 20.dp, Ink.pandan)
        Column(Modifier.weight(1f)) {
            Txt(if (t.active) tr("Listening together") else tr("Listen together"), type.label.copy(fontSize = 15.sp))
            Txt(if (!t.active) tr("One queue with your friends, heard by all of you at once") else t.playing?.song?.title ?: tr("Add a song to begin"), type.small, Modifier.padding(top = 2.dp), 2)
        }
        Icon(Icons.forward, 14.dp, Ink.mute)
    }
}

/** The room's panel: its code, who is in it, friends to ask, what may be done; before one, starting it or going into a friend's. */
@Composable
internal fun BoxScope.TogetherPanel(nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val t = store.music.together; val r = t.room; val scope = rememberCoroutineScope()
    fun close() { if (nav.together) { nav.together = false; nav.closedSheet++ } }
    var busy by remember { mutableStateOf<String?>(null) }; var wrong by remember { mutableStateOf<String?>(null) }; var copied by remember(t.code) { mutableStateOf(false) }; var posted by remember(t.code) { mutableStateOf(false) }
    val typed = remember { TextFieldState() }; val first = remember { FocusRequester() }
    LaunchedEffect(t.active, r != null) { first.take() }
    fun run(key: String, f: suspend () -> String?) { if (busy == null) scope.launch { busy = key; wrong = null; try { wrong = f() } finally { busy = null } } }
    val friends = store.friends.book().friends.sortedBy { if (store.friends.presence(it) != null) 0 else 1 }
    /** Asked in; with no room yet, one begins with what plays. */
    fun ask(c: Contact) = run(c.key) { (if (t.active) null else t.start()) ?: t.code?.let { store.friends.invite(c, it, t.playing?.song?.title ?: store.music.player.now?.title, music = true) } }
    val invite: @Composable () -> Unit = { if (friends.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Txt(tr("Invite friends"), type.small.copy(color = Ink.mute, fontWeight = FontWeight.Bold))
        MenuCard(friends.map { c -> val here = store.friends.presence(c); val at = store.friends.invitedAt(c, t.code); val no = store.friends.declined(c, t.code)
            MenuRow(c.label, note = if (no) tr("Not now") else if (here != null) tr("Online now") else c.handle?.let { "@$it" }, value = if (at != null && !no) tr("Invited") else if (no) tr("Invite again") else tr("Invite"), valueHue = Ink.pandan.takeIf { at == null || no }, waiting = busy == c.key,
                art = { Box { FriendFace(c, 36.dp, simple = true); if (here != null) HereDot(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp)) } }) { ask(c) } })
    } }
    Panel(::close, slide, nav.together && nav.sheet == null) {
        MenuHead(null, if (t.active) tr("Listening together") else tr("Listen together"), if (r == null) tr("Up to 10 people, each from their own sources") else if (r.members.size == 1) tr("Just you so far") else tr("{1} people", r.members.size), Modifier.padding(horizontal = 24.dp), signArt(Icons.people, Hue.pink))
        (wrong ?: t.problem.takeIf { !t.active })?.let { Txt(it, type.small.copy(color = Ink.chili), Modifier.padding(horizontal = 24.dp), 3) }
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (!t.active) {
                item(key = "start") { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(if (busy == "start") tr("Starting…") else tr("Start listening together"), Icons.people, Look.Primary, Modifier.fillMaxWidth().focusRequester(first)) { run("start") { t.start() } }
                    Txt(if (store.music.player.now?.let { !it.live && it.source != Books.SOURCE } == true) tr("What plays now goes on, and your friends join it.") else tr("Everyone adds songs to one queue, and hears them at the same moment."), type.small.copy(color = Ink.mute), maxLines = 3)
                } }
                item(key = "invite") { invite() }
                item(key = "code") { Column(Modifier.fillMaxWidth().background(Ink.lineAt(.45f), RoundedCornerShape(18.dp)).padding(14.dp), Arrangement.spacedBy(10.dp)) {
                    Txt(tr("Join with a code"), type.small.copy(color = Ink.mute, fontWeight = FontWeight.Bold))
                    Field(typed, tr("Code"), Modifier.fillMaxWidth(), ImeAction.Done) { run("join") { t.join(typed.text.toString()) } }
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                        Button(if (busy == "join") tr("Joining…") else tr("Join"), look = Look.Plain, modifier = Modifier.weight(1f)) { run("join") { t.join(typed.text.toString()) } }
                        Button(tr("Only add songs"), look = Look.Plain, modifier = Modifier.weight(1f)) { run("join") { t.join(typed.text.toString(), sounds = false) } }
                    }
                    Txt(tr("Only add songs: this device stays silent, as beside a TV that plays them."), type.small.copy(color = Ink.mute), maxLines = 3)
                } }
            } else {
                item(key = "the code") { Row(Modifier.fillMaxWidth().background(Ink.lineAt(.45f), RoundedCornerShape(18.dp)).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    val code = t.code.orEmpty(); val text = listOf(tr("Listen to music with me on Streamlah."), tr("Code {1}", prettyParty(code)), musicInvite(code)).joinToString("\n")
                    QrPicture(musicInvite(code), 112.dp)
                    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                        Txt(prettyParty(code), type.title.copy(letterSpacing = 2.sp))
                        Button(if (copied) tr("Copied") else tr("Copy invite"), Icons.link, Look.Plain, Modifier.focusRequester(first)) { copied = store.platform.copy(text) }
                    }
                } }
                // The host's alone to do, and asked first, as with a party: anyone there can come in.
                if (r?.isHost == true) item(key = "discord") { MenuCard(listOf(MenuRow(tr("Announce on Discord"), Icons.discord, if (posted) tr("Posted in #listen-together on Streamlah's Discord") else tr("Anyone there can join"), lit = posted, waiting = busy == "discord") {
                    val code = t.code; if (code != null) nav.sheet = Sheet(tr("Announce this room on Discord?"), tr("Posts the code, the song that plays and your name in #listen-together on Streamlah's Discord, for anyone there to join."), listOf(tr("Cancel") to {}, tr("Announce on Discord") to {
                        if (t.code == code) run("discord") { PartyClient.announceMusic(store.platform, code, store.profile.name, t.playing?.song).also { posted = it == null } }
                    }))
                })) }
                if (r == null) item(key = "line") { Txt(if (t.line == PartyLine.Lost) tr("Reconnecting") else tr("Connecting"), type.small) }
                else {
                    if (r.members.any { it.id == r.you && it.lacks }) item(key = "missing") { RoomLacks() }
                    item(key = "here") { MenuCard(r.members.map { m -> val you = m.id == r.you
                        MenuRow(if (you) tr("{1} (you)", m.name) else m.name, note = listOfNotNull(tr("Host").takeIf { m.id == r.host }, if (!m.sounds) tr("Only adding songs") else if (m.lacks) tr("Doesn't have this song") else if (m.away) tr("Away") else null).joinToString(" · ").ifEmpty { null },
                            value = if (r.isHost && !you) tr("Take out") else null, art = { MemberFace(m, 36.dp) }) {
                            if (r.isHost && !you) nav.sheet = Sheet(tr("Take {1} out of the room?", m.name), tr("They can't come back with this code."), listOf(tr("Keep them in it") to {}, tr("Take out") to { t.kick(m.id) }))
                        } }) }
                    item(key = "invite") { invite() }
                    item(key = "rules") { MenuCard(listOfNotNull(
                        if (r.isHost) MenuRow(tr("Everyone can skip and arrange"), MusicIcons.sort, if (r.everyone) null else tr("Off: they only add songs"), toggle = r.everyone) { t.everyone(!r.everyone) } else null,
                        MenuRow(tr("Play on this device"), Icons.sound, if (t.sounds) null else tr("Off: you only add songs"), toggle = t.sounds) { t.soundHere(!t.sounds) })) }
                    if (!r.isHost && !r.everyone) item(key = "guest") { Txt(tr("The host skips and arranges. Pause stops the music for you alone."), type.small.copy(color = Ink.mute), maxLines = 3) }
                }
                item(key = "leave") { MenuCard(listOf(MenuRow(tr("Leave"), Icons.close, tr("Your own queue comes back"), danger = true) {
                    nav.sheet = Sheet(tr("Stop listening together?"), if ((r?.members?.size ?: 0) > 1) tr("The others listen on without you") else null, listOf(tr("Stay") to {}, tr("Leave") to { t.leave(); close() }))
                })) }
            }
        }
    }
}

/** The song that plays isn't in any source here: where it can be had, one press adds it. */
@Composable
private fun RoomLacks() {
    val store = LocalStore.current; val t = store.music.together; val type = LocalType.current; val scope = rememberCoroutineScope()
    val r = t.room ?: return; if (r.members.firstOrNull { it.id == r.you }?.lacks != true) return
    val x = t.playing ?: return; val from = x.from
    var getting by remember(from) { mutableStateOf(false) }; var wrong by remember(from) { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().background(Ink.lineAt(.45f), RoundedCornerShape(18.dp)).padding(14.dp), Arrangement.spacedBy(10.dp)) {
        Txt(tr("{1} isn't in your sources", x.song.title), type.label, maxLines = 2)
        Txt(wrong ?: if (from != null) tr("Plays with {1}, from {2}. Install only what you trust.", from.name, listPlace(from.list)) else tr("The others hear it. The next song plays for you too, if one of your sources has it."), type.small.copy(color = if (wrong != null) Ink.chili else Ink.mute), maxLines = 4)
        if (from != null) Button(if (getting) tr("Installing {1}", from.name) else tr("Install {1}", from.name), Icons.download, Look.Primary) {
            if (!getting) scope.launch { getting = true; try { wrong = store.installFrom(from); if (wrong == null) t.again() } finally { getting = false } }
        }
    }
}

/** Where the invite opens: a page with the code, which opens the app. */
fun musicInvite(code: String) = "$ASSISTANT/party/$code?listen"

/** Into friends' room [code] (from an invite, a link, or its code given where a watch party's goes). */
fun MusicStore.toRoom(code: String) { NavHolder.nav?.let { n -> n.party = null; n.together = true }; say { together.join(code) } }
