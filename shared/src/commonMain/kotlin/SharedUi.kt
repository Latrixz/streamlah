package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/*
 * How playlists friends fill together look ([SharedLists]; boards shared-playlist-phone, listen-together-wide): the faces of their people on
 * the playlist, who put each song in on its line, the panel of its people, and being asked into one.
 */

/** One of a shared playlist's people: the person's own face, a friend's as they are now, another's as they were when they came in. */
@Composable
internal fun SharedFace(p: SharedPerson, size: Dp) {
    val store = LocalStore.current; val look = store.saved.looks[store.profile.id]
    val friend = if (p.key == store.music.shared.me) null else store.friends.book().of(p.key)?.takeIf { it.bond == Bond.Friend && it.name.isNotEmpty() }
    if (p.key == store.music.shared.me) Avatar(store.profile.avatar, size, photo = store.profile.photo, frame = look?.shownFrame, picture = look?.shownPicture, simple = true)
    else if (friend != null) FriendFace(friend, size, simple = true)
    else Avatar(p.avatar, size, frame = p.frame?.takeIf { store.frames.mayWear(it, p.key) }, picture = p.picture, simple = true)
}

/** The faces of who is in the shared playlist [l], one over another, and how many more. */
@Composable
internal fun SharedFaces(l: SharedList, size: Dp, modifier: Modifier = Modifier, most: Int = 3) {
    val people = l.here; val names = people.map { LocalStore.current.music.shared.nameOf(it) }.joinToString(", ")
    Row(modifier.semantics { contentDescription = names }, Arrangement.spacedBy(-size * .28f), Alignment.CenterVertically) {
        for (p in people.take(most)) Box(Modifier.background(Ink.base, CircleShape).padding(1.5.dp)) { SharedFace(p, size) }
        if (people.size > most) Box(Modifier.background(Ink.base, CircleShape).padding(1.5.dp).size(size).background(Ink.raised, CircleShape), Alignment.Center) { Txt("+${people.size - most}", LocalType.current.small.copy(fontSize = 10.sp, color = Ink.ivory)) }
    }
}

/** Under a playlist's name among the others: how many songs, and where it is shared, that it is, or how many are new. */
internal fun listSaid(store: Store, l: OwnPlaylist): String {
    val n = counted(l.songs.size, "track"); if (store.music.shared.of(l.id) == null) return n
    val new = store.music.shared.fresh(l.id).size
    return n + " · " + if (new > 0) tr("{1} new", new) else tr("Shared")
}

/** At the end of a song's line in a shared playlist: the face of who put it in, with a dot while it is new to the person. */
@Composable
internal fun AddedBy(l: SharedList, s: Song, new: Boolean) {
    val store = LocalStore.current; val x = l.of(s) ?: return
    val p = l.person(x.by); val name = p?.let { store.music.shared.nameOf(it) } ?: tr("Someone")
    val said = if (new) tr("Added by {1}, new", name) else tr("Added by {1}", name)
    Box(Modifier.semantics { contentDescription = said }) {
        if (p != null) SharedFace(p, 24.dp) else Avatar(ROBOT, 24.dp, simple = true)
        if (new) Box(Modifier.align(Alignment.TopEnd).offset(3.dp, (-3).dp).background(Ink.base, CircleShape).padding(2.dp).size(8.dp).background(Ink.pandan, CircleShape))
    }
}

/** What was new stays marked while the playlist is open; gone from it, all of it has been seen. */
@Composable
internal fun rememberNew(id: String): Set<String> {
    val shared = LocalStore.current.music.shared
    var new by remember(id) { mutableStateOf(shared.fresh(id)) }
    val now = shared.fresh(id); LaunchedEffect(id, now) { if (!new.containsAll(now)) new = new + now }
    DisposableEffect(id) { onDispose { shared.saw(id) } }
    return new
}

/** Songs of a shared playlist that none of the sources here has, where the source they came from can be added: one press does. */
@Composable
internal fun LackingCard(l: SharedList, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val scope = rememberCoroutineScope(); val lacking = store.music.friends.lacking
    val some = remember(l.songs, lacking) { l.songs.filter { it.from != null && it.song.key in lacking } }
    val from = some.firstNotNullOfOrNull { it.from } ?: return; val these = some.count { it.from == from }
    var getting by remember(from) { mutableStateOf(false) }; var wrong by remember(from) { mutableStateOf<String?>(null) }
    Column(modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)).padding(14.dp), Arrangement.spacedBy(10.dp)) {
        Txt(if (these == 1) tr("{1} isn't in your sources", some.first { it.from == from }.song.title) else tr("{1} songs aren't in your sources", these), type.label, maxLines = 2)
        Txt(wrong ?: tr("Plays with {1}, from {2}. Install only what you trust.", from.name, listPlace(from.list)), type.small.copy(color = if (wrong != null) Ink.chili else Ink.mute), maxLines = 4)
        Button(if (getting) tr("Installing {1}", from.name) else tr("Install {1}", from.name), Icons.download, Look.Primary) {
            if (!getting) scope.launch { getting = true; try { wrong = store.installFrom(from); if (wrong == null) store.music.friends.again() } finally { getting = false } }
        }
    }
}

/** The extension or source of music [f] says, from its list; what went wrong in words, or null. Only ever once the person pressed Install. */
suspend fun Store.installFrom(f: SongFrom): String? = if (f.kind == 0) installForParty(PartyMedia(f.name, f.name, "", "", repo = f.list, plugin = f.plugin), guarded = true) else {
    val failed = tr("{1} could not be installed", f.name)
    (if (saved.musicLists.any { it.url == f.list }) null else music.addList(f.list)) ?: run {
        val l = saved.musicLists.firstOrNull { it.url == f.list }; val info = l?.sources?.firstOrNull { it.id == f.plugin }
        if (info == null) failed else if (music.pluginOf(l, info) != null) null
        else try { music.install(info, l); null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { (e as? MusicError)?.message ?: failed }
    }
}

/** Asked into friends' playlists, over the person's own, until each is answered. */
internal fun LazyListScope.listAsks(store: Store, nav: Nav, edge: Dp) {
    for (a in store.music.shared.asks) item(key = "asked " + a.id) { ListAskCard(a, nav, Modifier.padding(horizontal = edge).padding(top = 12.dp)) }
}
@Composable
private fun ListAskCard(a: SharedAsk, nav: Nav, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val scope = rememberCoroutineScope()
    val c = store.friends.book().of(a.from); var busy by remember { mutableStateOf(false) }; val shape = RoundedCornerShape(20.dp)
    fun say(yes: Boolean) { if (!busy) scope.launch { busy = true; try { store.music.shared.answer(a, yes)?.let { store.notice = it } } finally { busy = false }; nav.closedSheet++ } }
    Column(modifier.widthIn(max = 560.dp).fillMaxWidth().background(Ink.raised, shape).border(1.dp, Ink.pandan.copy(alpha = .35f), shape).padding(14.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (c != null) FriendFace(c, 42.dp)
            Column(Modifier.weight(1f)) {
                Txt(a.name, type.label.copy(fontSize = 16.sp), maxLines = 2)
                Txt(tr("{1} invites you to fill it with them", c?.label ?: tr("Someone")), type.small, Modifier.padding(top = 2.dp), 3)
                Txt(listOfNotNull(counted(a.songs, "song"), tr("{1} people", a.people).takeIf { a.people > 1 }).joinToString(" · "), type.small.copy(color = Ink.mute), Modifier.padding(top = 2.dp), 1)
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            Button(tr("No thanks"), look = Look.Plain, modifier = Modifier.weight(1f)) { say(false) }
            Button(tr("Join"), look = Look.Primary, modifier = Modifier.weight(1f)) { say(true) }
        }
    }
}

/** Out of a shared playlist, or its end where the person made it: asked first. [gone]: its page closes where no copy is kept. */
internal fun leaveSheet(store: Store, nav: Nav, l: SharedList, gone: () -> Unit) {
    val s = store.music.shared; val name = store.music.saved.lists.firstOrNull { it.id == l.id }?.name ?: l.name
    fun out(copy: Boolean) { store.scope.launch { val w = s.leave(l.id, copy); if (w != null) store.notice = w else { store.notice = if (copy) tr("You keep a copy of {1}", name) else tr("You left {1}", name) } }; if (!copy) gone() }
    nav.sheet = if (l.owner == s.me) Sheet(tr("Stop sharing {1}?", name), tr("Each of you keeps a copy, and what one changes the others no longer see"), listOf(tr("Keep it shared") to {}, tr("Stop sharing") to { out(true) }))
        else Sheet(tr("Leave {1}?", name), tr("Your songs stay in it for the others"), listOf(tr("Stay") to {}, tr("Leave, keep a copy") to { out(true) }, tr("Leave") to { out(false) }))
}

/** Who fills the playlist [id] with the person: those in it, friends to ask, and what everyone may do. Not shared yet, asking the first friend shares it. */
@Composable
internal fun BoxScope.PeoplePanel(id: String, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val s = store.music.shared; val scope = rememberCoroutineScope()
    fun close() { if (nav.peopleOf == id) { nav.peopleOf = null; nav.closedSheet++ } }
    val list = store.music.saved.lists.firstOrNull { it.id == id }
    if (list == null) { LaunchedEffect(Unit) { close() }; return }
    val l = s.of(id); val mine = l == null || l.owner == s.me
    val first = remember { FocusRequester() }; LaunchedEffect(Unit) { first.take() }
    var asking by remember { mutableStateOf<String?>(null) }; var wrong by remember { mutableStateOf<String?>(null) }
    val people = l?.people.orEmpty(); val inside = people.mapTo(HashSet()) { it.key }
    val friends = store.friends.book().friends.filter { it.key !in inside }.sortedBy { if (store.friends.presence(it) != null) 0 else 1 }
    fun run(key: String, f: suspend () -> String?) { if (asking == null) scope.launch { asking = key; try { wrong = f() } finally { asking = null } } }
    Panel(::close, slide, nav.peopleOf == id && nav.sheet == null) {
        MenuHead(null, list.name, if (l == null) tr("Ask a friend, and you fill it together") else tr("{1} of {2} people. Only they can see it", people.size, SharedLists.MOST_IN_LIST), Modifier.padding(horizontal = 24.dp)) { Covers(list.name, list.songs, 56.dp, 10.dp) }
        wrong?.let { Txt(it, type.small.copy(color = Ink.chili), Modifier.padding(horizontal = 24.dp), 3) }
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (l != null) item(key = "people") { MenuCard(people.mapIndexed { i, p ->
                val n = l.songs.count { it.by == p.key }; val you = p.key == s.me
                MenuRow(s.nameOf(p), note = if (p.asked) tr("Not in it yet") else listOfNotNull(tr("Made it").takeIf { p.key == l.owner }, counted(n, "song")).joinToString(" · "),
                    value = if (mine && !you) tr("Take out") else null, waiting = asking == p.key, focus = first.takeIf { i == 0 }, art = { SharedFace(p, 36.dp) }) {
                    if (mine && !you) nav.sheet = Sheet(tr("Take {1} out of {2}?", s.nameOf(p), list.name), if (l.door == null) tr("They keep a copy. The songs they added stay") else tr("They keep a copy. The songs they added stay. The invite link is turned off, so they can't come back by it"), listOf(tr("Keep them in it") to {}, tr("Take out") to { run(p.key) { s.putOut(id, p.key) } }))
                }
            }) }
            // For those who aren't friends here: a link lets in whoever has it. Turned on by sending it the first time, which shares the playlist.
            if (mine && (people.size < SharedLists.MOST_IN_LIST || l?.door != null)) item(key = "link") { MenuCard(listOfNotNull(
                if (people.size < SharedLists.MOST_IN_LIST) MenuRow(tr("Send an invite link"), Icons.share, tr("Anyone with it can join and add songs"), waiting = asking == "link") { run("link") {
                    var to = id; fun went(now: String) { to = now; if (now != id && nav.peopleOf == id) { nav.peopleOf = now; if (store.music.pane == id) store.music.pane = now else nav.push(Screen.OwnMusic(now)) } }
                    (if (l == null) s.share(id, emptyList(), ::went) else null) ?: (if (s.of(to)?.door == null) s.openDoor(to) else null) ?: s.of(to)?.let(PlaylistLinks::invite).let { if (it == null) tr("The server can't be reached") else { shareTone(store, nav, list.name, it); null } }
                } } else null,
                if (l?.door != null) MenuRow(tr("Turn the link off"), Icons.close, tr("Those already in it stay"), waiting = asking == "shut") { run("shut") { s.shutDoor(id) } } else null)) }
            if (mine && friends.isNotEmpty() && people.size < SharedLists.MOST_IN_LIST) item(key = "friends") { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt(tr("Invite friends"), type.small.copy(color = Ink.mute, fontWeight = FontWeight.Bold))
                MenuCard(friends.mapIndexed { i, c -> val here = store.friends.presence(c) != null
                    MenuRow(c.label, note = if (here) tr("Online now") else c.handle?.let { "@$it" }, value = tr("Invite"), valueHue = Ink.pandan, waiting = asking == c.key, focus = first.takeIf { i == 0 && l == null },
                        art = { Box { FriendFace(c, 36.dp, simple = true); if (here) HereDot(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp)) } }) {
                        // Shared from here on: the playlist may have a new id (the Browser's own go on by themselves), which this panel goes over to.
                        run(c.key) { s.share(id, listOf(c)) { to -> if (to != id && nav.peopleOf == id) { nav.peopleOf = to; if (store.music.pane == id) store.music.pane = to else nav.push(Screen.OwnMusic(to)) } } }
                    } })
            } }
            if (mine && friends.isEmpty() && l == null) item(key = "none") { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Txt(tr("You have no friends here yet. Add one with their code, and ask them into it."), type.body, maxLines = 4)
                Button(tr("Friends"), MusicIcons.person, Look.Primary, Modifier.fillMaxWidth().focusRequester(first)) { close(); nav.push(Screen.Friends) }
            } }
            if (l != null) item(key = "rules") { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (mine) MenuCard(listOf(MenuRow(tr("Everyone can arrange"), MusicIcons.sort, tr("Change its order and its name"), toggle = l.arrange) { run("arrange") { s.letArrange(id, !l.arrange) } }))
                else Txt(if (l.arrange) tr("Everyone adds songs and puts them in order. You take out your own.") else tr("Everyone adds songs, and takes out their own. {1} puts them in order.", l.person(l.owner)?.let(s::nameOf) ?: tr("Someone")), type.small.copy(color = Ink.mute), maxLines = 4)
                MenuCard(listOf(MenuRow(if (mine) tr("Stop sharing") else tr("Leave the playlist"), Icons.close, if (mine) tr("Each of you keeps a copy") else null, danger = true) { leaveSheet(store, nav, l) { close(); if (store.music.pane == id) store.music.pane = null; nav.stack.filterIsInstance<Screen.OwnMusic>().filter { it.id == id }.forEach(nav::leave) } }))
            } }
        }
    }
}
