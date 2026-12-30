package com.streamlah

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** This device has had the Wheel's hint (a file of its own, never synced: a new phone shows it once too). */
private const val HINT_FILE = "wheel-hint.txt"
/** Room each tab takes on the wheel. */
private val SLOT = 50.dp

/**
 * [Dock.Wheel] on a phone, on every tab (a Discord user's "Wheel-in-a-Pill", design board wheel-bar-plan): the tabs in a pill that turns,
 * the open one lit in its middle and one on each side peeking in, and a round button on each side doing that tab's two main things,
 * changing with the tab. Turned sideways, it goes to the next tab (all the way round); a neighbour tapped goes to it; the middle held
 * opens into all the tabs; on Home, pulled up or down, the next category. Held by [Tabs]; the pages give their buttons ([WheelSides]).
 */
@Stable
class Wheel {
    /** Held: all the tabs open in the pill, the side buttons gone. */
    var open by mutableStateOf(false)
    /** The first time's hint is up. */
    var hint by mutableStateOf(false)
    /** Where the bar is, in the root's terms: a touch outside it folds the open tabs. */
    var bar by mutableStateOf(Rect.Zero)
}

/** A side button of the Wheel: what it shows and says, lit while what it stands for is on, a dot when something waits behind it. */
class Side(val icon: ImageVector?, val name: String, val lit: Boolean = false, val dot: Boolean = false, val text: String? = null, /** The profile's picture filling it. */ val face: Boolean = false, val go: () -> Unit) {
    // The same when it looks the same: a page composed again gives a new one each time.
    override fun equals(other: Any?) = other is Side && other.icon == icon && other.name == name && other.lit == lit && other.dot == dot && other.text == text && other.face == face
    override fun hashCode() = name.hashCode()
}

/** A tab's two side buttons, from the page that gave them ([owner]). */
class Sides(val left: Side?, val right: Side?, internal val owner: Any)

/** The Wheel is the bar here: a phone (or a narrow window) with it chosen. */
fun wheelHere(store: Store, wide: Boolean) = !wide && store.prefs.dock == Dock.Wheel

/** The page is under the Wheel: the buttons it gives the Wheel's sides aren't at its top too. */
@Composable
fun wheelOn() = wheelHere(LocalStore.current, LocalWide.current)

/**
 * A page gives [tab]'s side buttons to the Wheel, while it is there; nothing where the Wheel isn't. Each press goes to what the page
 * has now, however often it is composed.
 */
@Composable
fun WheelSides(nav: Nav, tab: Tab, left: Side?, right: Side?, on: Boolean = true) {
    if (!wheelOn() || !on) return
    val me = remember { Any() }
    val l = rememberUpdatedState(left); val r = rememberUpdatedState(right)
    val shownLeft = left?.let { Side(it.icon, it.name, it.lit, it.dot, it.text, it.face) { l.value?.go?.invoke() } }
    val shownRight = right?.let { Side(it.icon, it.name, it.lit, it.dot, it.text, it.face) { r.value?.go?.invoke() } }
    SideEffect {
        val was = nav.sides[tab]
        if (was == null || was.owner !== me || was.left != shownLeft || was.right != shownRight) nav.sides[tab] = Sides(shownLeft, shownRight, me)
    }
    DisposableEffect(tab) { onDispose { if (nav.sides[tab]?.owner === me) nav.sides.remove(tab) } }
}

/** Swipe's stop on the wheel, after Home: Home on Shorts, or One Home for everything with a Shorts source (as [swipeShown], from any tab). */
private fun swipeStop(store: Store) =
    if (store.prefs.categories) store.prefs.mediaNow == Media.Shorts else store.prefs.sourcesIn(store.homeSources, Media.Shorts).isNotEmpty()

/** Over the whole of a phone's page: a touch outside the bar folds its open tabs, and ends the hint. Nothing is taken from what is touched. */
fun Modifier.wheelWatch(wheel: Wheel, on: Boolean): Modifier = if (!on) this else pointerInput(wheel) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type != PointerEventType.Press) continue
            val at = e.changes.firstOrNull()?.position ?: continue
            if (wheel.hint) wheel.hint = false
            if (wheel.open && !wheel.bar.contains(at)) wheel.open = false
        }
    }
}

/** The bar: the side buttons and the wheel between them, or all the tabs when [Wheel.open]; above it a moment, the first time, the hint. */
@Composable
fun BoxScope.WheelBar(wheel: Wheel, tabs: List<Tab>, nav: Nav) {
    val store = LocalStore.current
    val still = store.light
    store.platform.BackHandler(wheel.open) { wheel.open = false }
    WheelHint(wheel)
    val tab = if (nav.tab == Tab.Downloads) Tab.Library else nav.tab
    // Home's are the source and the profile (as Islands has them); Music's Home has its own top.
    val home = tab == Tab.Home && store.prefs.mediaNow != Media.Music
    val sides = nav.sides[tab]
    val none = remember { Islands() }
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (wheel.hint) Box(Modifier.padding(bottom = 12.dp).background(Ink.raised, RoundedCornerShape(12.dp)).border(1.dp, Ink.line, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 9.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Txt(tr("Swipe for your tabs"), LocalType.current.label)
                Txt(tr("Hold it to see them all"), LocalType.current.small)
            }
        }
        // Opened, clear of the screen's edges, as the other docks ([TabsRow]).
        Row(Modifier.then(if (wheel.open) Modifier.padding(horizontal = 16.dp) else Modifier).onGloballyPositioned { wheel.bar = it.boundsInRoot() }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            // Each tab's buttons come in as the others go, a little smaller; at once where graphics are light.
            fun AnimatedContentTransitionScope<*>.change() =
                if (still) fadeIn(snap()) togetherWith fadeOut(snap()) using SizeTransform(clip = false) { _, _ -> snap() }
                else (fadeIn(tween(200, 60)) + scaleIn(tween(220, easing = FastOutSlowInEasing), .8f)) togetherWith (fadeOut(tween(120)) + scaleOut(tween(160), .8f)) using SizeTransform(clip = false) { _, _ -> spring(dampingRatio = .85f, stiffness = 500f) }
            if (!wheel.open) AnimatedContent(tab to (home to sides?.left), transitionSpec = { change() }, contentKey = { it.first to it.second.first }, label = "left") { (_, s) ->
                if (s.first) IslandSource(none, nav) else s.second?.let { SideKey(it, "wheelLeft") }
            }
            WheelMiddle(wheel, tabs, nav)
            if (!wheel.open) AnimatedContent(tab to (home to sides?.right), transitionSpec = { change() }, contentKey = { it.first to it.second.first }, label = "right") { (_, s) ->
                if (s.first) IslandProfile(none, nav) else s.second?.let { SideKey(it, "wheelRight") }
            }
        }
    }
}

/** A side button: round glass as high as the bar, lit in the accent while what it stands for is on. */
@Composable
private fun SideKey(s: Side, tag: String) {
    val shape = CircleShape
    Box(
        Modifier.pressable(30.dp) { s.go() }.size(60.dp).then(if (s.lit) Modifier.background(Ink.pandan, shape) else Modifier.glassy(shape))
            .semantics { contentDescription = s.name }.testTag(tag),
        Alignment.Center,
    ) {
        val ink = if (s.lit) Ink.on else Ink.ivory
        if (s.face) Avatar(LocalStore.current.profile, 48.dp)
        else if (s.text != null) Txt(s.text, LocalType.current.label.copy(color = ink, fontSize = 16.sp))
        else if (s.icon != null) Icon(s.icon, 22.dp, ink)
        if (s.dot) Box(Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp).size(9.dp).background(Ink.pandan, CircleShape).border(1.5.dp, Ink.base, CircleShape))
    }
}

/**
 * The pill between them: the tabs on a wheel that turns with a finger, the open one in the middle under the light; held, all of them
 * in a row ([TabsRow]) to go to any at once.
 */
@Composable
private fun WheelMiddle(wheel: Wheel, tabs: List<Tab>, nav: Nav) {
    val store = LocalStore.current
    val still = store.light
    val shape = RoundedCornerShape(30.dp)
    Box(Modifier.clip(shape).glassy(shape)) {
        AnimatedContent(wheel.open, transitionSpec = {
            if (still) fadeIn(tween(120)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = true) { _, _ -> snap() }
            else fadeIn(tween(220, 80)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = true) { _, _ -> spring(dampingRatio = .82f, stiffness = 380f) }
        }, label = "wheel") { open ->
            if (open) TabsRow(Dock.Wheel, false, tabs, nav, Modifier, bare = true) {}
            else Turning(wheel, tabs, nav)
        }
    }
}

/** The wheel itself. */
@Composable
private fun Turning(wheel: Wheel, tabs: List<Tab>, nav: Nav) {
    val store = LocalStore.current
    val still = store.light
    // Its stops: the tabs, and Swipe after Home where it is (never lit: it opens the feed); null is Swipe.
    val swiping = swipeStop(store)
    val stops: List<Tab?> = remember(tabs, swiping) { tabs.flatMap { if (it == Tab.Home && swiping) listOf(it, null) else listOf(it) } }
    val n = stops.size
    val shown = if (nav.tab == Tab.Downloads) Tab.Library else nav.tab
    val at = stops.indexOf(shown).coerceAtLeast(0)
    // Where it has turned to, in stops; any whole number is a stop (n apart are the same one).
    val pos = remember { Animatable(at.toFloat()) }
    val scope = rememberCoroutineScope()
    var held by remember { mutableStateOf(false) }
    fun nearest(i: Int): Float { var d = (i - pos.value) % n; if (d > n / 2f) d -= n; if (d < -n / 2f) d += n; return pos.value + d }
    // Another tab opened (or the stops changed): the wheel turns to it, the short way round.
    LaunchedEffect(at, n) { if (!held) { val to = nearest(at); if (still) pos.snapTo(to) else pos.animateTo(to, spring(dampingRatio = .8f, stiffness = 420f)) } }
    // The hint's nudge: a little way on and back, twice.
    LaunchedEffect(wheel.hint) {
        if (!wheel.hint || still) return@LaunchedEffect
        val from = pos.value
        repeat(2) { pos.animateTo(from + .35f, tween(380, easing = FastOutSlowInEasing)); pos.animateTo(from, spring(dampingRatio = .5f, stiffness = 300f)); delay(250) }
    }
    val tabsNow = rememberUpdatedState(stops)
    fun stopAt(i: Int) = tabsNow.value[((i % n) + n) % n]
    // The tab open now, read when pressed: the gestures' code is made once and kept, and would know only the first one.
    fun here() = if (nav.tab == Tab.Downloads) Tab.Library else nav.tab
    fun go(t: Tab?) {
        wheel.hint = false
        if (t == null) { startSwipe(store, nav); scope.launch { pos.animateTo(nearest(tabsNow.value.indexOf(if (nav.tab == Tab.Downloads) Tab.Library else nav.tab).coerceAtLeast(0))) }; return }
        if (t == Tab.Home) nav.homeButton() else { if (t == Tab.Search) nav.openSearch(store); nav.mediaOpen = false; nav.tab = t }
    }
    // Turned (a finger, a key, a mouse), it passes over Swipe to the tab beyond, the way it was going: Swipe opens only when tapped
    // (it caught the wheel and sent it back, so nothing past it could be reached; the owner, on an iPhone).
    fun settle(to: Float, way: Int = 0) = scope.launch {
        var i = to.roundToInt()
        if (stopAt(i) == null) i += if (way != 0) way else if (to >= pos.value) 1 else -1
        if (still) pos.snapTo(i.toFloat()) else pos.animateTo(i.toFloat(), spring(dampingRatio = .8f, stiffness = 420f))
        held = false
        val t = stopAt(i)
        if (t != here()) go(t)
    }
    fun turn(by: Int) { held = true; settle(pos.value.roundToInt().toFloat() + by, by) }
    // The middle: Home's button on Home (the categories), else the page's list to its top.
    fun middle() { wheel.hint = false; if (here() == Tab.Home) nav.homeButton() else ClockTap.tapped() }
    fun nextMedia(way: Int) {
        if (!store.prefs.categories || here() != Tab.Home) return
        val all = store.prefs.mediaShown(); val i = all.indexOf(store.prefs.mediaNow).coerceAtLeast(0)
        store.useMedia(all[(i + way + all.size) % all.size])
    }
    val rtl = Lang.rtl
    val said = tr("Show tabs") + ": " + tabLabel(shown)
    val side = if (rtl) -1f else 1f
    var focused by remember { mutableStateOf(false) }
    val ring by animateFloatAsState(if (focused) 1f else 0f, tween(120), label = "ring")
    val light = Ink.light
    val lit = Ink.pandan
    Layout(
        content = { for ((i, t) in stops.withIndex()) Box(Modifier.size(SLOT), Alignment.Center) {
            val d = run { var x = (i - pos.value) % n; if (x > n / 2f) x -= n; if (x < -n / 2f) x += n; abs(x) }
            val tint = if (t == null) Ink.ivory else lerp(lit, Ink.ivory, d.coerceIn(0f, 1f))
            if (t == null) Icon(swipeIcon, 20.dp, tint) else TabIcon(t, if (d < .5f) 22.dp else 20.dp, tint)
        } },
        modifier = Modifier.width(SLOT * 3 + 26.dp).height(60.dp)
            .semantics {
                contentDescription = said
                onClick { middle(); true }
                onLongClick { wheel.open = true; true }
            }.testTag("wheel")
            .onFocusChanged { focused = it.isFocused }.focusable()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionRight -> { turn(if (rtl) -1 else 1); true }
                    Key.DirectionLeft -> { turn(if (rtl) 1 else -1); true }
                    Key.Enter, Key.NumPadEnter, Key.DirectionCenter -> { middle(); true }
                    Key.Menu -> { wheel.open = true; true }
                    else -> false
                }
            }
            // A mouse's wheel or a trackpad turns it a stop at a time.
            .pointerInput(n) {
                awaitPointerEventScope {
                    var last = 0L
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type != PointerEventType.Scroll) continue
                        val c = e.changes.firstOrNull() ?: continue
                        val d = if (abs(c.scrollDelta.x) > abs(c.scrollDelta.y)) c.scrollDelta.x else c.scrollDelta.y
                        if (d == 0f || c.uptimeMillis - last < 180) { c.consume(); continue }
                        last = c.uptimeMillis; c.consume(); turn(if (d > 0) 1 else -1)
                    }
                }
            }
            // A finger: sideways turns it, up or down (on Home) the category, a tap a neighbour or the middle, held all the tabs.
            .pointerInput(n, rtl) {
                val slot = SLOT.toPx()
                awaitEachGesture2 { down ->
                    val vt = VelocityTracker(); vt.addPosition(down.uptimeMillis, down.position)
                    var axis = 0; var total = Offset.Zero; var longed = false; val from = pos.value.roundToInt()
                    // Held from the first touch: a finger never quite still (moving less than a drag) still holds.
                    val holdAt = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis; var now = down.uptimeMillis
                    while (true) {
                        val ev = if (axis == 0 && !longed) withTimeoutOrNull((holdAt - now).coerceAtLeast(1)) { awaitPointerEvent() } else awaitPointerEvent()
                        if (ev == null) { longed = true; wheel.hint = false; wheel.open = true; continue }
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) { c.consume(); break }
                        now = c.uptimeMillis
                        val step = c.positionChange(); total += step; vt.addPosition(c.uptimeMillis, c.position)
                        if (axis == 0 && !longed && total.getDistance() > viewConfiguration.touchSlop) { axis = if (abs(total.x) >= abs(total.y)) 1 else 2; if (axis == 1) { held = true; wheel.hint = false } }
                        if (axis == 1) { c.consume(); val v = pos.value - side * step.x / slot; scope.launch { pos.snapTo(v) } }
                        if (axis == 2) c.consume()
                    }
                    when {
                        longed -> {}
                        axis == 0 -> {
                            // Which stop was tapped: the middle, or one beside it.
                            val off = ((down.position.x - size.width / 2f) / slot * side).roundToInt()
                            if (off == 0) middle() else if (stopAt(pos.value.roundToInt() + off) == null) go(null) else { held = true; settle(pos.value.roundToInt().toFloat() + off, off.coerceIn(-1, 1)) }
                        }
                        // A flick goes on a little past where the finger left it, two stops at most in one go.
                        axis == 1 -> { val v = -side * vt.calculateVelocity().x / slot; val to = (pos.value + (v * .12f).coerceIn(-1f, 1f)).coerceIn(from - 2f, from + 2f); settle(to, if (to.roundToInt() > from) 1 else if (to.roundToInt() < from) -1 else 0) }
                        abs(total.y) > 36.dp.toPx() -> nextMedia(if (total.y < 0) 1 else -1)
                    }
                }
            }
            // The light under the middle, and the ends fading away.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawBehind {
                val r = 24.dp.toPx(); val c = center
                drawRoundRect(Color.White.copy(alpha = if (light) .6f else .15f), Offset(c.x - r, c.y - r), Size(r * 2, r * 2), CornerRadius(r))
                drawRoundRect(Color.White.copy(alpha = if (light) .9f else .22f), Offset(c.x - r, c.y - r), Size(r * 2, r * 2), CornerRadius(r), style = Stroke(1.dp.toPx()))
                if (ring > 0f) drawRoundRect(lit.copy(alpha = ring), Offset(2.dp.toPx(), 2.dp.toPx()), Size(size.width - 4.dp.toPx(), size.height - 4.dp.toPx()), CornerRadius(size.height / 2), style = Stroke(2.dp.toPx()))
            }
            .drawWithContent {
                drawContent()
                drawRect(Brush.horizontalGradient(0f to Color.Transparent, .2f to Color.Black, .8f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            },
    ) { ms, c ->
        val slot = SLOT.roundToPx()
        val ps = ms.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(slot, slot)) }
        layout(c.maxWidth, c.maxHeight) {
            val mid = c.maxWidth / 2f
            for ((i, p) in ps.withIndex()) {
                var d = (i - pos.value) % n; if (d > n / 2f) d -= n; if (d < -n / 2f) d += n
                // Two stops away and more: gone (not pressed unseen).
                if (abs(d) >= 2f) continue
                val x = mid + side * d * slot - slot / 2f
                p.placeWithLayer(x.roundToInt(), (c.maxHeight - slot) / 2) { alpha = (1f - (abs(d) - 1f).coerceAtLeast(0f)) * (1f - .35f * abs(d).coerceAtMost(1f)) }
            }
        }
    }
}

/** One gesture after another, each from its first touch down. */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.awaitEachGesture2(block: suspend androidx.compose.ui.input.pointer.AwaitPointerEventScope.(androidx.compose.ui.input.pointer.PointerInputChange) -> Unit) =
    awaitEachGesture { val down = awaitFirstDown(); block(down) }

/** The first time the Wheel is the bar on this device: the hint above it and the wheel nudged; any touch, or 6 s, ends it. */
@Composable
private fun WheelHint(wheel: Wheel) {
    val store = LocalStore.current
    LaunchedEffect(Unit) {
        if (runCatching { store.platform.read(HINT_FILE) }.getOrNull() != null) return@LaunchedEffect
        snapshotFlowOf { !store.homeLoading }.first { it }
        delay(900)
        runCatching { store.platform.write(HINT_FILE, "1") }
        wheel.hint = true; delay(6000); wheel.hint = false
    }
}

private fun snapshotFlowOf(f: () -> Boolean) = androidx.compose.runtime.snapshotFlow(f)
