package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import kotlin.math.roundToInt
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.graphicsLayer

/** The picture at the top: with one profile, its page; with more, a choice of its page or another profile. */
fun Nav.openProfile(store: Store) { if (store.profiles.size < 2) push(Screen.Me) else profileMenu = Unit }

/** Off the page to another tab. */
private fun Nav.toTab(t: Tab) { if (t == Tab.Library) toLibrary() else { stack.clear(); tab = t } }

/**
 * What the picture at the top offers: the profile's own page, the others to switch to (a locked one asks its PIN here),
 * and managing them. Beside the rail where there is one; up from the bottom of a phone.
 */
@Composable
fun BoxScope.ProfileMenu(nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    fun close() { if (nav.profileMenu != null) { nav.profileMenu = null; nav.closedSheet++ } }
    var asking by remember { mutableStateOf<Profile?>(null) }
    store.platform.BackHandler(nav.profileMenu != null && asking == null, ::close)
    val first = remember { FocusRequester() }
    LaunchedEffect(asking) { if (asking == null) first.take() }
    val me = store.profile; val others = store.profiles.filter { it.id != me.id }
    fun go(p: Profile) { close(); store.enter(p.id) }
    // Where things move freely: the panel springs out of the picture, the row of the one in use slides in, and the others' faces pop up one after another.
    val fancy = store.motion == Motion.Full
    val pop = remember { androidx.compose.animation.core.Animatable(if (fancy) 0f else 1f) }
    val closing = nav.profileMenu == null
    if (fancy) LaunchedEffect(closing) {
        if (!closing) pop.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = .62f, stiffness = 420f))
        else { kotlinx.coroutines.delay(40); pop.animateTo(0f, androidx.compose.animation.core.tween(170, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
    }
    val content: @Composable ColumnScope.() -> Unit = {
        Row(Modifier.graphicsLayer { translationX = (1f - pop.value) * -18.dp.toPx() }.focusRequester(first).fillMaxWidth().pressable(16.dp) { close(); nav.push(Screen.Me) }.background(Ink.pandan.copy(alpha = .13f), RoundedCornerShape(16.dp)).padding(12.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Avatar(me, 48.dp)
            Column(Modifier.weight(1f)) { Txt(me.label, type.row); Txt(tr("View my profile"), type.small.copy(color = Ink.pandan)) }
            Icon(Icons.forward, 18.dp, Ink.pandan)
        }
        if (others.isNotEmpty()) {
            Txt(tr("Switch profile"), type.small, Modifier.padding(start = 4.dp, top = 8.dp))
            // The ring under the mouse lies outside a face: the row scrolls over a little more than it shows, so the first's and last's aren't cut.
            Row(Modifier.layout { m, c -> val out = 8.dp.roundToPx(); val p = m.measure(c.copy(maxWidth = if (c.hasBoundedWidth) c.maxWidth + out * 2 else c.maxWidth)); layout(p.width - out * 2, p.height) { p.place(-out, 0) } }
                .horizontalScroll(rememberScrollState()).focusGroup().padding(8.dp), Arrangement.spacedBy(10.dp)) {
                for ((i, p) in others.withIndex()) { val lift = rememberCardLift(); Column(Modifier.faceComes(i, others.size, closing, fancy).width(72.dp).pressable(14.dp, picture = lift) { if (p.locked) asking = p else go(p) }.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.lifted(lift, 28.dp, shade = false)) { Avatar(p, 56.dp, p.locked) }
                    Txt(p.label, type.small.copy(textAlign = TextAlign.Center), Modifier.padding(top = 6.dp).fillMaxWidth())
                } }
            }
        }
        Row(Modifier.fillMaxWidth().pressable(14.dp) { close(); nav.push(Screen.Profiles) }.padding(horizontal = 6.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(Icons.people, 18.dp, Ink.mute); Txt(tr("Manage profiles"), type.label)
        }
    }
    // While a locked profile asks for its PIN or password the menu steps aside: it keeps the focus in itself, and so
    // kept it from the pad, where typed digits go. Cancelled, it is back.
    if (asking != null) Unit
    else if (wide) {
        Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(null, null) { close() }.focusProperties { canFocus = false })
        val shape = RoundedCornerShape(20.dp)
        // Beside the rail's picture; on a phone's side or a tablet, under its picture at the far end.
        val below = LocalTabsBelow.current
        Column((if (below) Modifier.align(Alignment.TopEnd).clearOfTop().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End)).padding(end = 28.dp, top = 68.dp, bottom = 8.dp) else Modifier.align(Alignment.TopStart).clearOfTop().padding(start = 96.dp, top = 12.dp)).width(300.dp)
            .graphicsLayer { val k = pop.value; scaleX = .55f + .45f * k; scaleY = scaleX; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (below != Lang.rtl) 1f else 0f, 0f); alpha = k.coerceIn(0f, 1f) }.panelled(shape).border(1.dp, Ink.line, shape)
            .clickable(null, null) {}.padding(10.dp).keepsFocus(), Arrangement.spacedBy(6.dp), content = content)
    } else Drawer(::close, slide, 360.dp, .85f, fit = true, modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 24.dp), arrangement = Arrangement.spacedBy(8.dp), content = content)
    asking?.let { p ->
        val bio = store.biometric?.any?.takeIf { p.id in store.bioHere.profiles }
        val byBio: suspend () -> Unit = { if (store.openProfileByBiometric(p)) { asking = null; go(p) } }
        if (p.password) PasswordPad(tr("Enter the password for {1}", p.label), p.avatar, { p.opens(it) }, { asking = null; go(p) }, { asking = null }, photo = p.photo, bio = bio, byBio = byBio, bioAtOnce = true)
        else PinPad(tr("Enter the PIN for {1}", p.label), p.avatar, { p.opens(it) }, { asking = null; go(p); store.pinOpened(p) }, { asking = null }, photo = p.photo, bio = bio, byBio = byBio, bioAtOnce = true)
    }
}

/** The kinds a profile watches most, from its list and Keep watching: each kind's share. */
fun tasteOf(titles: List<Title>): List<Pair<String, Float>> {
    val kinds = titles.distinctBy { it.key }.mapNotNull { it.type?.takeIf { t -> t.isNotBlank() && t != "Live" } }
    if (kinds.isEmpty()) return emptyList()
    return kinds.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5).map { it.key to it.value.toFloat() / kinds.size }
}

/** Manga and novels: read rather than watched. */
private fun Title.reads() = type == MangaParts.KIND || type == NovelParts.KIND

/** Titles with an episode (or the film) seen to the end. */
fun titlesWatched(marks: Map<String, Map<String, Float>>) = marks.count { (_, m) -> m.values.any { it >= 1f } }

/** The profile in use: its picture and name, how much it has watched, what it is watching, its lists, what it leans to, and what it is signed in to. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilePage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val me = store.profile; val s = store.saved
    val edge = if (wide) 40.dp else 20.dp
    val first = remember { FocusRequester() }
    // Opened, the picture takes the focus; back from a page opened from it, where it was is kept (the focus would bring the top back into view).
    if (store.platform.keys) LaunchedEffect(Unit) { if (nav.me.value == 0) first.take() }
    // Videos apart from what is read (manga and novels), which has a row of its own.
    val going = remember(s.history) { store.keepWatching() }
    val watching = remember(going) { going.filter { !it.title.reads() }.take(20) }
    val reading = remember(going) { going.filter { it.title.reads() }.take(20) }
    // The trackers' lists, as Library has them: what is being watched on each one signed in to.
    val lists = store.trackers.lists
    LaunchedEffect(Unit) { if (store.trackers.any) lists.pull() }
    val music = Media.Music in store.prefs.mediaShown()
    val kept = store.downloads.all.filter { it.state == Saved2.Done }
    val taste = remember(s.library, s.history) { tasteOf(s.library + s.history.map { it.title }) }
    val ms = store.watchedMs(me.id); val heard = store.listenedMs(me.id)
    val glow = Ink.pandan
    Box(Modifier.fillMaxSize().ground()) {
        Column(Modifier.fillMaxSize().scrolls(nav.me).profileGlow(glow, if (wide) .2f else .5f, if (wide) .55f else .9f).clearOfTop().padding(top = 16.dp, bottom = 120.dp)) {
            // The way back; at the other end, other profiles and Settings, as icons.
            Row(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                BackKey(nav)
                Spacer(Modifier.weight(1f))
                TopKey(Icons.people, if (store.profiles.size > 1) tr("Switch profile") else tr("Manage profiles")) { nav.push(Screen.Profiles) }
                TopKey(Icons.settings, Tab.Settings.label) { nav.push(Screen.AllSettings) }
            }
            // Who it is: the picture, with a pencil on it, changes it; the handle; friends.
            val book = store.friends.book()
            val face: @Composable (Dp) -> Unit = { size ->
                Box(Modifier.focusRequester(first).pressable(size * .18f) { nav.push(Screen.EditProfile(me.id) ) }.semantics { contentDescription = tr("Edit profile") }) {
                    Avatar(me, size, moving = true, own = true, grand = !wide)
                    Box(Modifier.align(Alignment.BottomEnd).offset(6.dp, 6.dp).size(34.dp).background(Ink.base, CircleShape).padding(3.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(Icons.edit, 15.dp, Ink.on) }
                }
            }
            val handle: @Composable () -> Unit = { book.me.handle?.let { Txt("@$it", type.label.copy(color = Ink.mute)) } }
            val friends: @Composable () -> Unit = {
                val asked = book.received.size
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(if (asked > 0) tr("Friend requests") + " · " + asked else tr("Friends") + " · " + book.friends.size, Icons.people, if (asked > 0) Look.Primary else Look.Plain) { nav.push(Screen.Friends) }
                    // Frames: those got, and a mark while one got since is unseen.
                    val look = store.frames.look()
                    Box { Button(tr("Frames") + " · " + look.earned.size, Icons.sparkle, Look.Plain) { nav.push(Screen.Frames) }
                        if (look.anyNew) RequestDot(Modifier.align(Alignment.TopEnd)) }
                }
            }
            if (wide) Row(Modifier.padding(start = edge, end = edge, top = 8.dp), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
                face(132.dp)
                Column(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) { Txt(me.label, type.hero, maxLines = 2); handle(); friends() }
            } else Column(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                face(104.dp)
                Spacer(Modifier.height(2.dp))
                Txt(me.label, type.hero.copy(textAlign = TextAlign.Center), maxLines = 2)
                handle()
                Spacer(Modifier.height(2.dp))
                friends()
            }
            Spacer(Modifier.height(28.dp))
            // How much: time watched (on every device), titles seen to the end, Keep watching, My list.
            val hours = ms >= 3_600_000L
            val stats = listOf(
                // On a phone, hours alone: four numbers side by side have little room.
                (if (hours && !wide) (ms / 3_600_000L).toString() else if (hours) tr("{1} h {2} min", ms / 3_600_000L, ms / 60_000L % 60) else (ms / 60_000L).toString()) to
                    (if (hours && !wide) tr("Hours watched") else if (hours) tr("Time watched") else tr("Minutes watched")),
                store.completed().size.toString() to tr("Completed"),
                watching.size.toString() to tr("Watching now"),
                s.library.size.toString() to tr("In My list"),
            )
            // Completed, pressed: the library's own page of it.
            val toDone = { nav.shelf = DONE_SHELF; nav.downloadsPart = false; nav.toTab(Tab.Library) }
            // On a phone, one card with the four in it, a line between each, and time listened under them once there is any; wider, a card each.
            if (!wide) Column(Modifier.padding(horizontal = edge).fillMaxWidth().background(Ink.raised, RoundedCornerShape(22.dp)).border(1.dp, Ink.line, RoundedCornerShape(22.dp))) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = 16.dp)) {
                    stats.forEachIndexed { i, (n, label) ->
                        if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 4.dp).background(Ink.line))
                        Column(Modifier.weight(1f).then(if (i == 1) Modifier.pressable(14.dp) { toDone() } else Modifier).padding(horizontal = 4.dp), Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
                            Txt(n, type.title.copy(color = if (i == 0) Ink.pandan else Ink.ivory, textAlign = TextAlign.Center), maxLines = 1)
                            Txt(label, type.small.copy(fontSize = 11.sp, lineHeight = 14.sp, textAlign = TextAlign.Center), maxLines = 2)
                        }
                    }
                }
                if (heard >= 60_000L) {
                    Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp).background(Ink.line))
                    Row(Modifier.fillMaxWidth().then(if (statsHere(store)) Modifier.pressable(14.dp) { openStats(nav, store) } else Modifier).padding(horizontal = 18.dp, vertical = 13.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Txt(tr("Time listened"), type.small, Modifier.weight(1f), 2); Txt(howLong(heard), type.label.copy(color = Ink.pandan), maxLines = 1)
                        if (statsHere(store)) Icon(if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) Icons.back else Icons.forward, 12.dp, Ink.mute)
                    }
                }
            } else Row(Modifier.padding(horizontal = edge).widthIn(max = 980.dp).height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
                // With five, the times are given more room than the counts, so they stay on a line.
                val time = if (heard >= 60_000L) 1.4f else 1f
                stats.forEachIndexed { i, (n, label) ->
                    if (i == 1 && heard >= 60_000L) Stat(howLong(heard), tr("Time listened"), true, Modifier.weight(time).fillMaxHeight().then(if (statsHere(store)) Modifier.pressable(16.dp) { openStats(nav, store) } else Modifier), wide)
                    Stat(n, label, i == 0, Modifier.weight(if (i == 0) time else 1f).fillMaxHeight().then(if (i == 1) Modifier.pressable(16.dp) { toDone() } else Modifier), wide)
                }
            }
            Spacer(Modifier.height(28.dp))
            val rows: @Composable () -> Unit = {
                if (watching.isNotEmpty()) {
                    Txt(tr("Keep watching"), type.row, Modifier.padding(start = edge, bottom = 10.dp))
                    Margins(edge, edge) { LazyRow(Modifier.focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(watching.size, key = { watching[it].title.key }) { i ->
                            val p = watching[i]
                            WatchCard(p, if (wide) 260.dp else 200.dp, 0, onFocus = {}, onLong = { nav.push(Screen.DetailsOf(p.title)) }) { if (p.caughtUp) nav.push(Screen.DetailsOf(p.title)) else nav.push(resume(p)) }
                        }
                    } }
                    Spacer(Modifier.height(26.dp))
                }
                if (reading.isNotEmpty()) {
                    Txt(tr("Reading"), type.row, Modifier.padding(start = edge, bottom = 10.dp))
                    Margins(edge, edge) { LazyRow(Modifier.focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(reading.size, key = { reading[it].title.key }) { i ->
                            val p = reading[i]
                            WatchCard(p, cardWidth(true), 0, onFocus = {}, onLong = { nav.push(Screen.DetailsOf(p.title)) }, posters = true) { if (p.caughtUp) nav.push(Screen.DetailsOf(p.title)) else nav.push(resume(p)) }
                        }
                    } }
                    Spacer(Modifier.height(26.dp))
                }
                // What the profile finished, newest first: the library's Completed in full.
                val done = store.completed()
                if (done.isNotEmpty()) {
                    TitleRow(tr("Completed"), done.take(20).map { it.title }, cardWidth(true), edge, {}, marks = false, onAll = toDone) { nav.push(Screen.DetailsOf(it)) }
                    Spacer(Modifier.height(26.dp))
                }
            }
            // My list and the collections, each a row (wide: on a phone the cards in Lists are them).
            val shelves: @Composable () -> Unit = {
                if (s.library.isNotEmpty()) {
                    TitleRow(tr("My list"), s.library.filter(store::opensHere).take(20), cardWidth(true), edge, {}, marks = false, onAll = { nav.shelf = null; nav.downloadsPart = false; nav.toTab(Tab.Library) }) { nav.push(Screen.DetailsOf(it)) }
                    Spacer(Modifier.height(26.dp))
                }
                // The person's own collections, each a row.
                for (c in s.collections) { val items = c.items.filter(store::opensHere); if (items.isEmpty()) continue
                    TitleRow(c.label, items.take(20), cardWidth(true), edge, {}, marks = false, onAll = { nav.shelf = c.id; nav.downloadsPart = false; nav.toTab(Tab.Library) }) { nav.push(Screen.DetailsOf(it)) }
                    Spacer(Modifier.height(26.dp))
                }
            }
            // What each tracker says is being watched.
            val tracked: @Composable () -> Unit = {
                for (t in store.trackers.shown.keys.sortedBy { it.ordinal }) {
                    val on = lists.all[t].orEmpty().filter { it.shelf == OnList.Watching && !it.manga }.sortedByDescending { it.at }
                    if (on.isEmpty()) continue
                    val of = on.associateBy { it.title.key }
                    TitleRow(tr("Watching on {1}", t.label), on.take(20).map { it.title }, cardWidth(true), edge, {},
                        progress = { x -> of[x.key]?.let { if (it.total != null && it.seen != null) (it.seen.toFloat() / it.total).coerceIn(0f, 1f) else null } },
                        note = { x -> of[x.key]?.line }, marks = false, onAll = { nav.shelf = "tracker:" + t.id; nav.downloadsPart = false; nav.toTab(Tab.Library) }) { nav.openListed(store, it) }
                    Spacer(Modifier.height(26.dp))
                }
            }
            // Music: played lately, the person's playlists, the artists followed.
            val tunes: @Composable () -> Unit = {
                if (music) {
                    val m = s.music
                    if (m.recent.isNotEmpty()) MusicRow(MusicShelf(tr("Played lately"), tracks = m.recent.take(20)), edge, nav)
                    if (m.lists.isNotEmpty()) Column(Modifier.padding(top = 6.dp, bottom = 28.dp)) {
                        Txt(tr("Your playlists"), type.row, Modifier.padding(start = edge, end = edge, bottom = 12.dp))
                        Margins(edge, edge) { LazyRow(Modifier.focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            items(m.lists.size, key = { m.lists[it].id }) { i -> val l = m.lists[i]
                                MusicCard(l.name, counted(l.songs.size, "track"), l.songs.firstOrNull { it.art != null }?.art, if (wide) 168.dp else 136.dp, false) { nav.push(Screen.OwnMusic(l.id)) }
                            }
                        } }
                    }
                    if (m.following.isNotEmpty()) MusicRow(MusicShelf(tr("Artists you follow"), items = m.following), edge, nav)
                }
            }
            val leaning: @Composable () -> Unit = { if (taste.isNotEmpty()) { Label(tr("Your taste")); Taste(taste) } }
            val listCards: @Composable () -> Unit = {
                Label(tr("Lists"), tr("See all")) { nav.shelf = null; nav.downloadsPart = false; nav.toTab(Tab.Library) }
                Lists(nav, music, kept)
            }
            val connected: @Composable () -> Unit = { Label(tr("Connected")); Connected(nav) }
            if (wide) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) { rows(); shelves(); tracked(); tunes() }
                Column(Modifier.padding(end = edge).width(340.dp)) { leaning(); listCards(); connected() }
            } else {
                // A phone: what is going on first, the lists close after it, what it leans to, and what it is signed in to last.
                val side = Modifier.padding(horizontal = edge)
                rows()
                Column(side.padding(bottom = 8.dp)) { listCards() }
                Spacer(Modifier.height(18.dp))
                tracked()
                Column(side.padding(bottom = 26.dp)) { leaning() }
                tunes()
                Column(side) { connected() }
            }
        }
    }
}

/** A round key at the top of the page, with only an icon; [tip] is what it says to a screen reader. */
@Composable
private fun TopKey(icon: ImageVector, tip: String, onClick: () -> Unit) =
    Box(Modifier.pressable(20.dp, onClick = onClick).semantics { contentDescription = tip }.size(40.dp).background(Ink.raised, CircleShape), Alignment.Center) { Icon(icon, 19.dp, Ink.ivory) }

/** "12 h 5 min", or "48 min" under an hour. */
internal fun howLong(ms: Long) = if (ms >= 3_600_000L) tr("{1} h {2} min", ms / 3_600_000L, ms / 60_000L % 60) else tr("{1} min", ms / 60_000L)

@Composable
internal fun Stat(n: String, label: String, lit: Boolean, modifier: Modifier, wide: Boolean) {
    val type = LocalType.current
    Column(modifier.background(Ink.raised, RoundedCornerShape(16.dp)).border(1.dp, Ink.line, RoundedCornerShape(16.dp)).padding(horizontal = if (wide) 18.dp else 8.dp, vertical = 14.dp),
        Arrangement.spacedBy(2.dp), if (wide) Alignment.Start else Alignment.CenterHorizontally) {
        Txt(n, (if (wide) type.title else type.row).copy(color = if (lit) Ink.pandan else Ink.ivory, textAlign = if (wide) TextAlign.Start else TextAlign.Center), maxLines = 2)
        Txt(label, type.small.copy(textAlign = if (wide) TextAlign.Start else TextAlign.Center), maxLines = 2)
    }
}



/** A face in the profile's menu: up after the one before, turned a little, springing straight (where things move freely). */
@Composable
private fun Modifier.faceComes(i: Int, count: Int, closing: Boolean, fancy: Boolean): Modifier {
    val k = remember { androidx.compose.animation.core.Animatable(if (fancy) 0f else 1f) }
    if (fancy) LaunchedEffect(closing) {
        if (!closing) { kotlinx.coroutines.delay(90L + i * 55L); k.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = .5f, stiffness = 380f)) }
        else { kotlinx.coroutines.delay((count - 1 - i) * 25L); k.animateTo(0f, androidx.compose.animation.core.tween(120)) }
    }
    val tilt = if (i % 2 == 0) -8f else 7f
    return graphicsLayer { val p = k.value; alpha = p.coerceIn(0f, 1f); scaleX = .6f + .4f * p; scaleY = scaleX; rotationZ = tilt * (1f - p); translationY = (1f - p) * 14.dp.toPx() }
}

/** A part's name over it, small and spaced, as the stats' words; [more] at the other end where there is more of it elsewhere. */
@Composable
internal fun Label(name: String, more: String? = null, /** Null: [more] only says something. */ onMore: (() -> Unit)? = {}) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 0.dp, top = 26.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(name.uppercase(), type.small.copy(fontSize = 11.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold), Modifier.weight(1f))
        if (more != null && onMore == null) Txt(more, type.small, Modifier.padding(horizontal = 6.dp))
        else if (more != null) Row(Modifier.pressable(12.dp, onClick = onMore!!).padding(horizontal = 6.dp, vertical = 4.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
            Txt(more, type.small); Icon(Icons.forward, 13.dp, Ink.mute)
        }
    }
}

/** The colours of the kinds after the first (which is the accent's): fixed, so a kind keeps its colour on every device. */
private val tasteHues = listOf(Color(0xFF8FD3FF), Color(0xFFF59AD0), Color(0xFFFFB86B), Color(0xFFB69CFF))

/** What it leans to: the most watched kind's share, large; every kind's share as one bar, and as chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Taste(kinds: List<Pair<String, Float>>, /** Whose: "you" ("{1} of what you watch is {2}"), or a friend's. */ theirs: Boolean = false) {
    // A kind that comes to 0% is left out: a friend's comes as 0 itself, and a piece of the bar can't be of no width (Compose throws).
    val taste = kinds.filter { it.second >= .005f }; if (taste.isEmpty()) return
    val type = LocalType.current
    val all = taste.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(.0001f)
    val hues = listOf(Ink.pandan) + tasteHues
    fun pct(share: Float) = "${(share * 100).roundToInt()}%"
    Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Ink.pandan.copy(alpha = .09f), Ink.raised), Offset.Zero, Offset(600f, 900f)), RoundedCornerShape(24.dp))
        .border(1.dp, Ink.line, RoundedCornerShape(24.dp)).padding(18.dp), Arrangement.spacedBy(14.dp)) {
        val (first, share) = taste[0]
        // "39% of what you watch is Series": the share large, the kind bright, as the language orders them.
        val big = pct(share); val kind = typeName(first)
        val said = if (theirs) tr("{1} of what they watch is {2}", big, kind) else tr("{1} of what you watch is {2}", big, kind)
        BasicText(buildAnnotatedString {
            append(said)
            said.indexOf(big).takeIf { it >= 0 }?.let { addStyle(SpanStyle(color = Ink.pandan, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold), it, it + big.length) }
            said.indexOf(kind).takeIf { it >= 0 }?.let { addStyle(SpanStyle(color = Ink.ivory, fontWeight = FontWeight.SemiBold), it, it + kind.length) }
        }, style = type.label.copy(color = Ink.mute, lineHeight = 38.sp))
        Row(Modifier.fillMaxWidth().height(10.dp), Arrangement.spacedBy(3.dp)) {
            taste.forEachIndexed { i, (_, sh) -> Box(Modifier.weight(sh / all).fillMaxHeight().background(hues[i % hues.size], RoundedCornerShape(5.dp))) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            taste.forEachIndexed { i, (k, sh) ->
                Row(Modifier.background(Ink.ivory.copy(alpha = .04f), RoundedCornerShape(16.dp)).border(1.dp, Ink.line, RoundedCornerShape(16.dp)).padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(hues[i % hues.size], CircleShape))
                    Txt(typeName(k), type.small.copy(color = Ink.ivory)); Txt(pct(sh), type.small)
                }
            }
        }
    }
}

/** The lists, as cards side by side: a few of each one's posters fanned out, its name and how many. */
@Composable
private fun Lists(nav: Nav, music: Boolean, kept: List<Download>) {
    val store = LocalStore.current; val type = LocalType.current; val s = store.saved
    fun library(shelf: String?) { nav.shelf = shelf; nav.downloadsPart = false; nav.toLibrary() }
    // The ring around the picture alone, clear of the words under it; the words open it too, with no stop of their own.
    @Composable fun Card(name: String, count: String, onClick: () -> Unit, face: @Composable BoxScope.() -> Unit) =
        Column(Modifier.width(150.dp), Arrangement.spacedBy(2.dp)) {
            Box(Modifier.fillMaxWidth().height(100.dp).pressable(18.dp, onClick = onClick).semantics { contentDescription = name }, Alignment.Center, content = face)
            Column(Modifier.fillMaxWidth().focusProperties { canFocus = false }.clickable(remember { MutableInteractionSource() }, null, onClick = onClick)) {
                Txt(name, type.label, Modifier.padding(top = 8.dp, start = 2.dp)); Txt(count, type.small, Modifier.padding(start = 2.dp))
            }
        }
    @Composable fun Fan(titles: List<Title>) = Box(Modifier.fillMaxSize().background(Ink.raised, RoundedCornerShape(18.dp)).border(1.dp, Ink.line, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))) {
        val three = titles.take(3)
        three.forEachIndexed { i, t ->
            val at = when { three.size == 1 -> 0; i == 0 -> -1; i == 1 -> if (three.size == 2) 1 else 0; else -> 1 }
            Box(Modifier.align(Alignment.Center).offset(x = (at * 34).dp, y = 6.dp).zIndex(if (at == 0) 2f else 1f).rotate(at * 6f)
                .shadow(8.dp, RoundedCornerShape(9.dp))) { Poster(t, 56.dp, 80.dp, radius = 9.dp) }
        }
    }
    @Composable fun Plain(icon: ImageVector, tint: Color) = Box(Modifier.fillMaxSize().background(tint.copy(alpha = .1f), RoundedCornerShape(18.dp)).border(1.dp, tint.copy(alpha = .22f), RoundedCornerShape(18.dp)), Alignment.Center) {
        Box(Modifier.size(40.dp).background(tint.copy(alpha = .16f), CircleShape), Alignment.Center) { Icon(icon, 20.dp, tint) }
    }
    // Room around the cards for the focus ring, which a row that scrolls would cut off; taken back, so they line up with the rest.
    Row(Modifier.fillMaxWidth().bleed(8.dp).horizontalScroll(rememberScrollState()).focusGroup().padding(8.dp), Arrangement.spacedBy(12.dp)) {
        // My list: empty, a word to fill it.
        Card(tr("My list"), counted(s.library.size, "title"), { library(null) }) {
            if (s.library.isNotEmpty()) Fan(s.library)
            else Column(Modifier.fillMaxSize().dashed(Ink.line, 18.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Box(Modifier.size(30.dp).background(Ink.pandan.copy(alpha = .13f), CircleShape), Alignment.Center) { Icon(Icons.heart, 15.dp, Ink.pandan) }
                Txt(tr("Add titles to My list"), type.small.copy(textAlign = TextAlign.Center), Modifier.padding(horizontal = 10.dp), 2)
            }
        }
        for (c in s.collections) Card(c.label, counted(c.items.size, "title"), { library(c.id) }) { if (c.items.isNotEmpty()) Fan(c.items) else Plain(Icons.library, Ink.mute) }
        if (s.music.liked.isNotEmpty() && music) Card(tr("Liked songs"), counted(s.music.liked.size, "track"), { nav.push(Screen.OwnMusic(LIKED)) }) { Plain(MusicIcons.note, Color(0xFFF59AD0)) }
        // What is kept on this device to watch, read or play without a connection, and the room it takes.
        if (kept.isNotEmpty()) Card(Tab.Downloads.label, tr("{1} saved, {2}", kept.size, sizeText(kept.sumOf { maxOf(it.bytes, it.total) })), { nav.toDownloads() }) { Plain(Icons.download, Color(0xFF8FD3FF)) }
    }
}

/** A thin dashed edge around it, rounded by [radius]: a place for something not there yet. */
private fun Modifier.dashed(color: Color, radius: Dp) = drawBehind {
    val r = radius.toPx()
    drawRoundRect(color, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
        style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
}

/** What it is signed in to, each with its mark; the trackers it isn't, together behind one Connect. */
@Composable
private fun Connected(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val s = store.saved
    val on = Tracker.entries.filter { it in store.trackers.logins }; val off = Tracker.entries - on.toSet()
    val debrid = SubtitlePlace.entries.filter { it.debrid != null && it.key(s.keys).isNotBlank() }
    @Composable fun Line(name: String, note: String?, onClick: () -> Unit, logo: @Composable () -> Unit) =
        Row(Modifier.fillMaxWidth().pressable(16.dp, onClick = onClick).padding(horizontal = 12.dp, vertical = 11.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            logo()
            Column(Modifier.weight(1f)) { Txt(name, type.label); if (note != null) Txt(note, type.small) }
            Row(Modifier.background(Color(0xFF4ADE80).copy(alpha = .1f), RoundedCornerShape(12.dp)).border(1.dp, Color(0xFF4ADE80).copy(alpha = .25f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 5.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(Color(0xFF4ADE80), CircleShape)); Txt(tr("Signed in"), type.small.copy(color = if (Ink.light) Ink.good else Color(0xFF4ADE80), fontWeight = FontWeight.SemiBold))
            }
        }
    Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).border(1.dp, Ink.line, RoundedCornerShape(24.dp)).padding(6.dp), Arrangement.spacedBy(2.dp)) {
        for (t in on) Line(t.label, t.note, { nav.push(Screen.Setting(Part.Trackers)) }) { TrackerLogo(t, 36.dp) }
        for (d in debrid) Line(d.label, null, { nav.push(Screen.Setting(Part.Services)) }) { LetterLogo(d.label, Color(0xFF3B3F4A), 36.dp) }
        if (off.isNotEmpty()) Row(Modifier.fillMaxWidth().pressable(18.dp) { nav.push(Screen.Setting(Part.Trackers)) }.background(Ink.base.copy(alpha = .5f), RoundedCornerShape(18.dp)).padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            // Their marks, overlapping a little.
            Box(Modifier.width((30 + 17 * (off.size - 1)).dp).height(30.dp)) {
                off.forEachIndexed { i, t -> TrackerLogo(t, 30.dp, Modifier.offset(x = (17 * i).dp).border(2.dp, Ink.raised, RoundedCornerShape(9.dp))) }
            }
            Column(Modifier.weight(1f)) {
                Txt(tr("{1} more to connect", off.size), type.label, maxLines = 2)
                Txt(off.joinToString(", ") { it.label }, type.small, maxLines = 2)
            }
            Box(Modifier.background(Ink.pandan, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) { Txt(tr("Connect"), type.small.copy(color = Ink.on, fontWeight = FontWeight.Bold)) }
        }
    }
}

/** Laid out [by] larger on every side than the room it is given, and drawn over that edge: for what is drawn around its parts (a focus ring) that a clip at its edge would cut. */
private fun Modifier.bleed(by: Dp) = layout { m, c ->
    val px = by.roundToPx()
    val p = m.measure(c.copy(minWidth = if (c.hasBoundedWidth) c.minWidth + 2 * px else c.minWidth, maxWidth = if (c.hasBoundedWidth) c.maxWidth + 2 * px else c.maxWidth))
    layout(p.width - 2 * px, p.height - 2 * px) { p.place(-px, -px) }
}
