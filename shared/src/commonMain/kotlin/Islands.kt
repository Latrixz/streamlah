package com.streamlah

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** The tour's steps ([Islands.tour]). */
private const val TOUR_SOURCE = 1
private const val TOUR_TABS = 2
private const val TOUR_PROFILE = 3
private const val TOUR_DONE = 4
/** With light graphics: the three tips at once, nothing moving. */
private const val TOUR_STILL = 9
/** This device has had the tour (a file of its own, never synced: a new phone shows it once too). */
private const val TOUR_FILE = "islands-tour.txt"

/**
 * [Dock.Islands] on a phone's Home: the source, the tabs folded into one button, and the profile, three pieces of glass side by side
 * at the bottom, where a thumb is (Discord: the source's button moved down; the owner's design). The middle pressed opens the tabs and
 * pushes the two others out past the screen's edges; the page scrolled, Back, a touch on the page or coming back to Home folds them,
 * the two others coming back. The first time, a short tour shows where everything went. Held by [Tabs]; Home's top keeps nothing.
 */
@Stable
class Islands {
    /** The tabs open in the middle, the source and the profile pushed out. */
    var open by mutableStateOf(false)
    /** The first time's tour: 0 none, else the step it is at ([TOUR_SOURCE]…). */
    var tour by mutableIntStateOf(0)
    /** Where the bar and its pieces are, in the root's terms: for a touch outside it, and the tour's tips over them. */
    var bar by mutableStateOf(Rect.Zero)
    var left by mutableStateOf(Rect.Zero)
    var middle by mutableStateOf(Rect.Zero)
    var right by mutableStateOf(Rect.Zero)
    /** The tour opened the tabs itself: ended early, they fold again. */
    internal var tourOpened = false
    /** [Nav.islandsTour] as last toured: Settings' "Show how Islands works" asks once more by counting it up. */
    internal var toured = 0

    fun endTour() { if (tour != 0) { tour = 0; if (tourOpened) { open = false; tourOpened = false } } }
}

/** Islands is the bar here: a phone's Home (not Music's page, which has its own top). */
fun islandsHere(store: Store, nav: Nav, wide: Boolean) =
    !wide && store.prefs.dock == Dock.Islands && nav.tab == Tab.Home && store.prefs.mediaNow != Media.Music

/**
 * Over the whole of a phone's page: a touch anywhere ends the tour (and still does what it touched), and one outside the bar folds
 * its open tabs. Nothing is taken from what is touched.
 */
fun Modifier.islandsWatch(islands: Islands, on: Boolean): Modifier = if (!on) this else pointerInput(islands) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type != PointerEventType.Press) continue
            val at = e.changes.firstOrNull()?.position ?: continue
            if (islands.tour != 0) { islands.endTour(); continue }
            if (islands.open && !islands.bar.contains(at)) islands.open = false
        }
    }
}

/** Where this lies in the root's terms, for [Islands]' rects. */
private fun Modifier.at(put: (Rect) -> Unit) = onGloballyPositioned { put(it.boundsInRoot()) }

/**
 * The three pieces, the open tabs in the middle when [Islands.open]. Each piece is as high as the other docks (60 dp), so
 * the middle opened is the Compact dock the other tabs show, and nothing jumps between Home and them.
 */
@Composable
fun BoxScope.IslandsBar(islands: Islands, tabs: List<Tab>, nav: Nav) {
    val store = LocalStore.current
    val still = store.light
    // Where the pieces are: 0 folded, 1 open. Made where it is (Home come back to with the tabs open folds from there).
    val p = remember { Animatable(if (islands.open) 1f else 0f) }
    LaunchedEffect(islands.open, still) {
        val to = if (islands.open) 1f else 0f
        if (still) p.snapTo(to) else p.animateTo(to, spring(dampingRatio = .82f, stiffness = 380f))
    }
    val gap = 8.dp
    val edge = 12.dp
    IslandsTour(islands, nav)
    // Back folds the open tabs, and does nothing else (made after the page, so before its own Back).
    store.platform.BackHandler(islands.open && islands.tour == 0) { islands.open = false }
    Layout(
        contents = listOf(
            { IslandSource(islands, nav) },
            { IslandMiddle(islands, tabs, nav) },
            { IslandProfile(islands, nav) },
        ),
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp).at { islands.bar = it },
    ) { (l, m, r), c ->
        val loose = c.copy(minWidth = 0, minHeight = 0)
        val gapPx = gap.roundToPx(); val edgePx = edge.roundToPx()
        val mp = m.first().measure(loose.copy(maxWidth = (c.maxWidth - 2 * edgePx).coerceAtLeast(0)))
        val lp = l.firstOrNull()?.measure(loose)
        val rp = r.firstOrNull()?.measure(loose)
        val lw = lp?.let { it.width + gapPx } ?: 0
        val rw = rp?.let { it.width + gapPx } ?: 0
        val o = p.value
        // Folded: the three centred together. Open: the middle centred, the others pushed out by its edges and on past the screen's.
        val together = (c.maxWidth - (lw + mp.width + rw)) / 2 + lw
        val alone = (c.maxWidth - mp.width) / 2
        val mx = lerp(together.toFloat(), alone.toFloat(), o).toInt()
        val push = (o * (edgePx * 3)).toInt()
        val h = maxOf(mp.height, lp?.height ?: 0, rp?.height ?: 0)
        layout(c.maxWidth, h) {
            mp.placeRelative(mx, (h - mp.height) / 2)
            // Gone once all the way out: not pressed unseen.
            if (o < .99f) {
                lp?.placeRelativeWithLayer(mx - gapPx - lp.width - push, (h - lp.height) / 2) { alpha = 1f - o }
                rp?.placeRelativeWithLayer(mx + mp.width + gapPx + push, (h - rp.height) / 2) { alpha = 1f - o }
            }
        }
    }
}

/** The source: its logo filling a round piece, its name beside it a moment as Home opens or the source changes. Pressed: the sources. */
@Composable
internal fun IslandSource(islands: Islands, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    val s = store.current ?: return
    var named by remember(s.name) { mutableStateOf(true) }
    LaunchedEffect(s.name) { delay(1500); named = false }
    val shown = islands.tour == TOUR_SOURCE || islands.tour == TOUR_STILL
    val lift by animateFloatAsState(if (islands.tour == TOUR_SOURCE && !store.light) 1f else 0f, spring(dampingRatio = .6f, stiffness = 300f), label = "lift")
    val shape = RoundedCornerShape(30.dp)
    Row(
        Modifier.at { islands.left = it }.graphicsLayer { translationY = -lift * 6.dp.toPx(); scaleX = 1f + lift * .06f; scaleY = scaleX }
            // Held for 3 seconds, where that is how the private space opens: as the pill at Home's top was.
            .held(on = store.spaceWay == SpaceWay.Hold && store.space == null) { nav.spaceAsk = false }
            .pressable(30.dp) { nav.push(Screen.PickSource) }.glassy(shape)
            .then(if (shown) Modifier.border(2.dp, Ink.pandan, shape) else Modifier)
            .height(60.dp).padding(6.dp).semantics { contentDescription = tr("Source: {1}", s.name) }.testTag("islandSource"),
        Arrangement.Start, Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape), Alignment.Center) { Logo(s.iconUrl, s.name, 48.dp) }
        AnimatedVisibility(
            named,
            enter = fadeIn(tween(300, 120)) + expandHorizontally(tween(420, easing = FastOutSlowInEasing), Alignment.Start),
            exit = fadeOut(tween(150)) + shrinkHorizontally(tween(280, easing = FastOutSlowInEasing), Alignment.Start),
        ) { Txt(s.name, type.label, Modifier.padding(start = 10.dp, end = 12.dp).widthIn(max = 150.dp)) }
    }
}

/** The tabs folded into Home's button (its category's picture and name, three dots saying it opens), or open. */
@Composable
private fun IslandMiddle(islands: Islands, tabs: List<Tab>, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    val still = store.light
    val shape = RoundedCornerShape(30.dp)
    val shown = islands.tour == TOUR_TABS || islands.tour == TOUR_STILL
    Box(Modifier.at { islands.middle = it }.clip(shape).glassy(shape).then(if (shown && !islands.open) Modifier.border(2.dp, Ink.pandan, shape) else Modifier)) {
        AnimatedContent(islands.open, transitionSpec = {
            if (still) fadeIn(tween(120)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = true) { _, _ -> snap() }
            else fadeIn(tween(220, 80)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = true) { _, _ -> spring(dampingRatio = .82f, stiffness = 380f) }
        }, label = "islands") { open ->
            if (open) TabsRow(Dock.Islands, false, tabs, nav, Modifier, bare = true) {}
            else Row(
                // Pulled sideways: the next category, as Home's button does; held, the categories.
                Modifier.mediaSwipe().pressable(30.dp, onLong = { nav.homeButton(held = true) }) { islands.open = true }
                    .height(60.dp).padding(start = 18.dp, end = 18.dp).semantics { contentDescription = tr("Show tabs") }.testTag("islandTabs"),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                TabIcon(Tab.Home, 22.dp, Ink.ivory)
                Txt(tabLabel(Tab.Home), type.label, Modifier.widthIn(max = 120.dp))
                Row(Modifier.padding(start = 2.dp), Arrangement.spacedBy(3.dp)) { repeat(3) { Box(Modifier.size(3.dp).background(Ink.ivory.copy(alpha = .45f), CircleShape)) } }
            }
        }
    }
}

/**
 * The profile: its picture filling a round piece. Pressed, the profile; held, Watch party (and the private space's lock, while one is open).
 * What is on for now sits beside the picture: the watch party one is in, lit, and the open space's lock.
 */
@Composable
internal fun IslandProfile(islands: Islands, nav: Nav) {
    val store = LocalStore.current
    val shape = RoundedCornerShape(30.dp)
    val toParty = { nav.partyPlay = null; nav.party = PartyView.Room }
    val press by animateFloatAsState(if (islands.tour == TOUR_PROFILE && !store.light) 1f else 0f, tween(260), label = "press")
    val shown = islands.tour == TOUR_PROFILE || islands.tour == TOUR_STILL
    val menu = {
        nav.sheet = menuOf(store.profile.label, null, listOf(
            Doing(tr("Watch party"), Icons.people) { toParty() },
            if (store.space != null) Doing(tr("Lock it now"), Icons.lock) { leaveSpace(store, nav) } else null,
        )) { Avatar(store.profile, 56.dp) }
    }
    Row(
        Modifier.at { islands.right = it }.glassy(shape).then(if (shown) Modifier.border(2.dp, Ink.pandan, shape) else Modifier).height(60.dp).padding(6.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
    ) {
        if (store.party.active) Box(Modifier.pressable(24.dp) { toParty() }.size(48.dp).background(Ink.pandan, CircleShape).semantics { contentDescription = tr("Watch party") }, Alignment.Center) {
            Icon(Icons.people, 20.dp, Ink.on)
        }
        SpaceButton(nav, Modifier.size(48.dp))
        Box(Modifier.graphicsLayer { val k = 1f - press * .08f; scaleX = k; scaleY = k }) {
            Box(Modifier.avatarSpot(nav.flight, false).pressable(24.dp, onLong = menu) { nav.openProfile(store) }.semantics { contentDescription = tr("Hold for Watch party") }.testTag("islandProfile")) {
                Avatar(store.profile, 48.dp, moving = store.cornerMoves)
            }
            if (store.christmasDressed) SantaHat(48.dp, Modifier.align(Alignment.TopStart).offset((-8).dp, (-9).dp))
            RequestDot(Modifier.align(Alignment.TopEnd))
        }
    }
}

/**
 * The first time Home has Islands on this device (or Settings' "Show how Islands works"): Home dimmed behind the bar, then the
 * source lifted and named, the middle opened a moment to show the tabs in it, the profile pressed with its Watch party; about 9 s.
 * Any touch, Skip or Back ends it at once. With light graphics, the three tips together for 4 s, nothing moving.
 */
@Composable
private fun IslandsTour(islands: Islands, nav: Nav) {
    val store = LocalStore.current
    val again = nav.islandsTour
    LaunchedEffect(again) {
        if (again == islands.toured && runCatching { store.platform.read(TOUR_FILE) }.getOrNull() != null) return@LaunchedEffect
        // Once Home has come (its rows, or what it says instead), nothing open over it and no page on it.
        snapshotFlow { !store.homeLoading && store.current != null && nav.sheet == null && !nav.mediaOpen && nav.stack.isEmpty() && nav.party == null }.first { it }
        delay(700)
        islands.toured = again
        runCatching { store.platform.write(TOUR_FILE, "1") }
        if (store.light) { islands.tour = TOUR_STILL; delay(4000); if (islands.tour == TOUR_STILL) islands.tour = 0; return@LaunchedEffect }
        islands.tour = TOUR_SOURCE; delay(2600)
        if (islands.tour != TOUR_SOURCE) return@LaunchedEffect
        islands.tour = TOUR_TABS; delay(500)
        if (islands.tour != TOUR_TABS) return@LaunchedEffect
        islands.tourOpened = true; islands.open = true; delay(1400)
        if (islands.tour != TOUR_TABS) return@LaunchedEffect
        islands.open = false; islands.tourOpened = false; delay(700)
        if (islands.tour != TOUR_TABS) return@LaunchedEffect
        islands.tour = TOUR_PROFILE; delay(2600)
        if (islands.tour != TOUR_PROFILE) return@LaunchedEffect
        islands.tour = TOUR_DONE; delay(1300)
        if (islands.tour == TOUR_DONE) islands.tour = 0
    }
    // Home left in the middle of it: it ends there (it was had: not again).
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { islands.endTour() } }
    store.platform.BackHandler(islands.tour != 0) { islands.endTour() }
}

/** Over the page while the tour is on: Home dimmed, the tips above their pieces, Skip at the top. Drawn by [Tabs] above the page, the bar above it. */
@Composable
fun BoxScope.IslandsTourOver(islands: Islands) {
    val store = LocalStore.current; val type = LocalType.current
    val t = islands.tour
    val dim by animateFloatAsState(if (t != 0) .55f else 0f, tween(if (store.light) 120 else 300), label = "dim")
    if (dim > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = dim }.background(Color.Black))
    if (t == 0) return
    // Said once, for those who hear the screen.
    Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = tr("Your source, tabs and profile are at the bottom. Hold your profile for Watch party.") })
    Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 12.dp, end = 16.dp).pressable(16.dp) { islands.endTour() }
        .background(Color.White.copy(alpha = .12f), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 7.dp)) { Txt(tr("Skip"), type.label.copy(color = Color.White)) }
    val src = store.current?.name
    if ((t == TOUR_SOURCE || t == TOUR_STILL) && src != null) Tip(islands.left, if (t == TOUR_STILL) 2 else 0, src, tr("Your source: tap to change it"))
    if (t == TOUR_TABS || t == TOUR_STILL) Tip(islands.middle, if (t == TOUR_STILL) 1 else 0, tr("Your tabs are in here"), tr("Tap to open them"))
    if (t == TOUR_PROFILE || t == TOUR_STILL) Tip(islands.right, 0, tr("Hold for Watch party"), tr("Tap for your profile"), Icons.people)
    if (t == TOUR_DONE) Box(Modifier.align(Alignment.Center).background(Ink.raised, RoundedCornerShape(16.dp)).border(1.dp, Ink.line, RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 12.dp)) {
        Txt(tr("You're all set"), type.label)
    }
}

/** A tip above [over] (in the root's terms), kept on the screen; [high] lifts it a row, where tips would lie on each other. */
@Composable
private fun Tip(over: Rect, high: Int, title: String, note: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null) {
    if (over == Rect.Zero) return
    val type = LocalType.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.layout { m, c ->
            val p = m.measure(c.copy(minWidth = 0, minHeight = 0, maxWidth = (c.maxWidth - 24.dp.roundToPx()).coerceAtLeast(0)))
            layout(c.maxWidth, c.maxHeight) {
                val x = (over.center.x - p.width / 2f).toInt().coerceIn(12.dp.roundToPx(), (c.maxWidth - p.width - 12.dp.roundToPx()).coerceAtLeast(0))
                val y = (over.top - p.height - 12.dp.toPx() - high * (p.height + 8.dp.toPx())).toInt()
                p.place(x, y)
            }
        }.background(Ink.raised, shape).border(1.dp, Ink.line, shape).padding(horizontal = 12.dp, vertical = 8.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        if (icon != null) Box(Modifier.size(30.dp).background(Ink.ivory.copy(alpha = .08f), CircleShape), Alignment.Center) { Icon(icon, 16.dp, Ink.ivory) }
        Column {
            Txt(title, type.label)
            Txt(note, type.small)
        }
    }
}
