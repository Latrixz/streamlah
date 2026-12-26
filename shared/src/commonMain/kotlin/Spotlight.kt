package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** Spotlight is for a computer's window and a television: a phone or tablet, even held sideways, has nothing to hover and keeps Home as it is. */
val Platform.spotlights get() = isTv || !mobile

/** Where Home's rows go: a lazy list's items (Home as it is), or Spotlight's rows, one under another. */
interface HomeRows { fun item(key: Any, contentType: Any? = null, content: @Composable () -> Unit) }

class ListRows(private val list: androidx.compose.foundation.lazy.LazyListScope) : HomeRows {
    override fun item(key: Any, contentType: Any?, content: @Composable () -> Unit) = list.item(key, contentType) { content() }
}

class SpotLines : HomeRows {
    val all = ArrayList<Pair<Any, @Composable () -> Unit>>()
    override fun item(key: Any, contentType: Any?, content: @Composable () -> Unit) { all += key to content }
}

/** How much of the window Spotlight's top takes. */
fun spotTop(tv: Boolean) = if (tv) .5f else .53f

/** How high a row's posters can be in Spotlight, in a window [h] high: under the top, with the row's name, the cards' names and the next row's name. */
fun spotRowsRoom(h: Dp, tv: Boolean) = h * (1f - spotTop(tv)) - 118.dp

/**
 * Home as Spotlight (Settings › Appearance › Home style), on a wide screen: the title in focus or under the mouse fills the top,
 * its wide picture the window's (else its poster whole, its colours behind), its name, story and buttons; its trailer after a
 * while, without sound. Under it the rows, the one in use always in the same place: Down or a turn of the wheel brings the next up
 * into it, the one before going up out of sight; the one after shows its top below.
 */
@Composable
fun SpotlightHome(nav: Nav, lines: List<Pair<Any, @Composable () -> Unit>>, start: Title?, edge: Dp, first: FocusRequester,
                  buttons: @Composable RowScope.() -> Unit, resume: (Title) -> (() -> Unit)?, open: (Title) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val tv = store.platform.isTv
    // Another tab's card (Explore's) isn't this page's; coming back from a card's page, that card is.
    val stale = remember { if (nav.opened == null) nav.lead else null }
    // Once here, that one is forgotten: the same card chosen again is this page's (it was taken for another's, and the top stayed on the first title).
    var cleared by remember { mutableStateOf(stale == null) }
    LaunchedEffect(Unit) { if (nav.lead === stale) nav.lead = null; cleared = true }
    DisposableEffect(Unit) { nav.spot = true; onDispose { nav.spot = false } }
    val t = nav.lead?.takeIf { cleared || it !== stale } ?: start
    // A mouse sweeping across the cards means the one it stays on.
    var seen by remember { mutableStateOf(t) }
    LaunchedEffect(t?.key) { if (seen != null && t != null) delay(if (tv) 200 else 180); seen = t }
    val s = seen
    var d by remember(s?.key) { mutableStateOf(s?.let { store.known(it) }) }
    var asked by remember(s?.key) { mutableStateOf(d != null) }
    LaunchedEffect(s?.key) {
        if (s == null || d != null) return@LaunchedEffect
        d = try { store.details(s) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        asked = true
    }
    // Its wide picture, whichever comes first and kept: the source's own, or TMDB's where it is surely the same title, asked
    // for at once by its name (by its IMDb id once its details say it), beside its details rather than after them.
    val private = store.space != null
    var wideArt by remember(s?.key) { mutableStateOf(s?.let { d?.background?.takeIf { u -> Shapes.wide[u] == true } ?: if (private) null else store.explore.backdropKnown(it) }) }
    var tmdbDone by remember(s?.key) { mutableStateOf(false) }
    val pictures = coil3.compose.LocalPlatformContext.current
    LaunchedEffect(s?.key, d, asked) {
        if (s == null || wideArt != null) return@LaunchedEffect
        // Its source's, unless that is another poster, upright and with its name on it.
        d?.background?.takeIf { it.isNotBlank() && Shapes.measure(pictures, s, it) != false }?.let { wideArt = it; return@LaunchedEffect }
        val a = if (private) null else try { store.explore.backdropFor(s, d) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        if (wideArt == null) wideArt = a
        if (d != null || asked) tmdbDone = true
    }
    val looked = wideArt == null && asked && tmdbDone
    // The window lit by the title's colours: its picture is drawn here, bright, not through the room's light.
    LaunchedEffect(s?.key) { if (s != null) { nav.stage = true; nav.art = s.poster; nav.spotWide = false } }

    // A remote starts on the title's first button, as Home's banner did; coming back from a card's page, on that card.
    if (store.platform.keys) LaunchedEffect(s != null) { if (s != null && nav.opened == null) first.take() }
    val at = androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var homeTop by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(nav.homeTop) }
    LaunchedEffect(nav.homeTop) { if (homeTop != nav.homeTop) { homeTop = nav.homeTop; at.intValue = 0 } }
    val scope = rememberCoroutineScope()
    // Back goes up to the first row and the title's buttons before it leaves.
    store.platform.BackHandler(at.intValue > 0) { at.intValue = 0; scope.launch { first.take() } }

    BoxWithConstraints(Modifier.fillMaxSize().spotSteps(lines.size, at)) {
        val heroH = maxHeight * spotTop(tv); val half = maxWidth * .5f
        // A television's 540 high: the name on one line, closer together, for a row and the next one's name below.
        val short = maxHeight < 640.dp
        // The picture and the trailer, on the right, melting into the page leftwards and down.
        val pw = maxWidth * .66f; val ph = minOf(pw * 9f / 16f, heroH + 56.dp)
        val melt = Modifier.align(Alignment.TopEnd).size(pw, ph).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            val rtl = layoutDirection == LayoutDirection.Rtl
            drawRect(Brush.horizontalGradient(0f to Color.Transparent, .38f to Color.Black, startX = if (rtl) size.width else 0f, endX = if (rtl) 0f else size.width), blendMode = BlendMode.DstIn)
            drawRect(Brush.verticalGradient(.6f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        }
        Box(melt) {
            val art = wideArt
            androidx.compose.animation.Crossfade(art, Modifier.fillMaxSize(), if (store.light) snap() else tween(260), label = "spot") { u ->
                if (u != null) coil3.compose.AsyncImage(u, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = Alignment.TopCenter)
            }
        }
        if (s != null && d != null && !store.light && store.prefs.heroTrailers) key(s.key) {
            var go by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { delay(2_500); go = true }
            val hero = remember { Hero(true, store.prefs.trailer.dubbed) }
            if (go) Box(melt) { HeroTrailer(s, d, hero, Modifier.fillMaxSize(), most = 1080) }
        }
        // No wide picture to be had: the poster whole, at the right, over its own colours.
        if (s != null && looked && wideArt == null && s.poster != null) {
            val h = heroH - 48.dp; val w = h / 1.5f
            Poster(s, w, h, Modifier.align(Alignment.TopEnd).padding(end = edge * 2.5f, top = 32.dp), radius = 14.dp)
        }
        Row(Modifier.clearOfTop().padding(start = edge, end = edge, top = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { buttons() }
        // The title: its name, what it is, its story and buttons, at the foot of the top.
        Box(Modifier.fillMaxWidth().height(heroH).padding(start = edge, end = edge, bottom = 14.dp), Alignment.BottomStart) {
            if (s != null) key(s.key) {
                val come = remember { Animatable(if (store.light) 1f else 0f) }
                LaunchedEffect(Unit) { come.animateTo(1f, tween(320)) }
                Column(Modifier.widthIn(max = minOf(if (tv) 640.dp else 560.dp, half)).graphicsLayer { alpha = come.value; translationY = (1f - come.value) * 10.dp.toPx() }) {
                    Meta(d?.title ?: s, d?.minutes, Modifier.padding(bottom = if (short) 4.dp else 8.dp), d?.rating)
                    Txt(s.name.ifBlank { d?.title?.name.orEmpty() }, if (tv) type.hero else type.hero.copy(fontSize = type.hero.fontSize * .85f, lineHeight = type.hero.lineHeight * .85f), maxLines = if (short) 1 else 2)
                    // Room for the story while it is asked for: the buttons stay where they are.
                    Box(Modifier.padding(top = if (short) 6.dp else 10.dp).height(if (short) 42.dp else if (tv) 50.dp else 44.dp)) { d?.plot?.let { Txt(it, type.body.copy(color = Ink.ivory.copy(alpha = .8f)), maxLines = 2) } }
                    Row(Modifier.padding(top = if (short) 10.dp else 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        val go = resume(s)
                        if (go != null) {
                            Button(tr("Resume"), Icons.play, Look.Primary, Modifier.focusRequester(first)) { go() }
                            Button(tr("Details"), Icons.info) { open(s) }
                        } else Button(tr("Details"), Icons.info, Look.Primary, Modifier.focusRequester(first)) { open(s) }
                        val kept = store.isSaved(s)
                        Box(Modifier.semantics { contentDescription = tr("My list") }.pressable(22.dp) { store.toggleSaved(s) }.size(44.dp).background(Ink.raised, CircleShape), Alignment.Center) {
                            Icon(if (kept) Icons.check else Icons.plus, 20.dp, if (kept) Ink.pandan else Ink.ivory)
                        }
                    }
                }
            } else Column { Bone(Modifier.size(360.dp, 40.dp)); Spacer(Modifier.height(14.dp)); Bone(Modifier.size(220.dp, 13.dp)); Spacer(Modifier.height(18.dp)); Bone(Modifier.size(128.dp, 44.dp), 22.dp) }
        }
        SpotRows(lines, at, Modifier.padding(top = heroH).fillMaxSize())
    }
}

/**
 * The rows, the one in use ([at]) at the top of this room, the one after it showing below; only those near it are made. The focus
 * coming into a row makes it the one in use; a mouse's wheel or a finger's swipe moves one row a turn.
 */
@Composable
private fun SpotRows(lines: List<Pair<Any, @Composable () -> Unit>>, at: MutableIntState, modifier: Modifier) {
    val store = LocalStore.current
    val n = lines.size
    if (n == 0) return
    val c = at.intValue.coerceIn(0, n - 1)
    val pos = remember { Animatable(c.toFloat()) }
    var from by remember { mutableIntStateOf(c) }
    LaunchedEffect(c) {
        if (store.light) pos.snapTo(c.toFloat()) else pos.animateTo(c.toFloat(), tween(340, easing = FastOutSlowInEasing))
        from = c
    }
    val lo = (minOf(c, from) - 1).coerceIn(0, n - 1); val hi = (maxOf(c, from) + 2).coerceIn(0, n - 1)
    Layout({
        for (i in lo..hi) key(lines[i].first) {
            Box(Modifier.onFocusChanged { if (it.hasFocus) at.intValue = i }) { lines[i].second() }
        }
    }, modifier.clipToBounds()) { ms, cs ->
        val loose = Constraints(minWidth = cs.maxWidth, maxWidth = cs.maxWidth, minHeight = 0, maxHeight = Constraints.Infinity)
        val ps = ms.map { it.measure(loose) }
        layout(cs.maxWidth, cs.maxHeight) {
            val p = pos.value
            val base = floor(p).toInt().coerceIn(lo, hi); val k0 = base - lo
            val ys = FloatArray(ps.size)
            ys[k0] = -(p - base) * ps[k0].height
            for (k in k0 + 1 until ps.size) ys[k] = ys[k - 1] + ps[k - 1].height
            for (k in k0 - 1 downTo 0) ys[k] = ys[k + 1] - ps[k].height
            ps.forEachIndexed { k, pl ->
                val i = lo + k
                // The one going up fades as it goes; the one below is quieter until it comes.
                val a = when { i < p -> (1f - (p - i)).coerceIn(0f, 1f); i > p -> 1f - .4f * minOf(1f, i - p); else -> 1f }
                pl.placeWithLayer(0, ys[k].roundToInt()) { alpha = a }
            }
        }
    }
}

/**
 * Spotlight's rows stepped by a mouse's wheel, a trackpad or a finger, anywhere on Home (the top too): a row a turn of the wheel,
 * a row a swipe ([Swipes]).
 */
private fun Modifier.spotSteps(n: Int, at: MutableIntState): Modifier {
    fun step(by: Int) { if (n > 0) at.intValue = (at.intValue.coerceIn(0, n - 1) + by).coerceIn(0, n - 1) }
    return pointerInput(n) {
        awaitPointerEventScope {
            val swipes = Swipes()
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type != PointerEventType.Scroll) continue
                val d = e.changes.fold(Offset.Zero) { a, ch -> a + ch.scrollDelta }
                val to = swipes.take(e.changes.first().uptimeMillis, d.x, d.y)
                // A swipe along is the row's own.
                if (swipes.vertical) e.changes.forEach { it.consume() }
                if (to != 0) step(to)
            }
        }
    }.pointerInput(n) {
        var total = 0f
        val far = 48.dp.toPx()
        detectVerticalDragGestures({ total = 0f }, { if (total < -far) step(1) else if (total > far) step(-1) }) { ch, dy -> ch.consume(); total += dy }
    }
}

/**
 * A wheel's or a trackpad's scrolling as steps: a row a turn of the wheel, a row a swipe. As a Mac's trackpad sends it (a recording
 * of the owner's is SwipesTest's): every 8 ms or so a scroll, its up-down and along parts often apart, at the same moment or a
 * millisecond later; a swipe's scrolls rising and dipping widely as the fingers go, then gliding after they lift, fading to 0.1
 * with pauses of up to 66 ms. A new swipe comes after a longer pause, or out of a glide's faded tail (0.2 or less) with two
 * scrolls of 0.5 or more in a row, as a tail's lone flicker never has. A swipe along (a row's cards) is never a step.
 */
class Swipes {
    private val never = Long.MIN_VALUE / 2
    private var last = never; private var lastUpDown = never
    private var acc = 0f; private var spent = false; private var along = 0f; private var upDown = 0f
    /** The up-down scroll of this moment (its parts added), the moment's before, and the faintest since the last step. */
    private var now0 = 0f; private var before = 0f; private var low = Float.MAX_VALUE
    /** Whether the swipe going on is up or down, not along: the page's to take. */
    var vertical = false; private set
    private fun fresh() { spent = false; acc = 0f; along = 0f; upDown = 0f; low = Float.MAX_VALUE; now0 = 0f; before = 0f; lastUpDown = never }
    /** A scroll of [dx] along and [dy] down at [now] (milliseconds): 1 a row down, -1 up, 0 none. */
    fun take(now: Long, dx: Float, dy: Float): Int {
        if (now - last > 140) fresh()
        last = now
        along += abs(dx); upDown += abs(dy)
        vertical = upDown > along * 2f
        if (dy == 0f) return 0
        // A new moment: the one before is whole.
        if (now - lastUpDown > 2) { if (lastUpDown != never) { before = now0; if (spent) low = minOf(low, now0) }; now0 = 0f }
        now0 += abs(dy); lastUpDown = now
        if (spent && low <= .2f && now0 >= .5f && before >= .5f) { spent = false; acc = 0f; along = abs(dx); upDown = now0; low = Float.MAX_VALUE }
        if (!vertical || spent) return 0
        acc += dy
        if (abs(acc) < .6f) return 0
        val to = if (acc > 0) 1 else -1
        acc = 0f; spent = true; low = Float.MAX_VALUE
        return to
    }
}
