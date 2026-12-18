package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** A poster held: it lifts out of its row to the middle, over the page gone soft, with what can be done with its title beneath. */
class Lift(val title: Title, val from: Rect, val open: () -> Unit, val keep: Boolean, val back: FocusRequester, val token: Any,
    /** On a tracker's list (Library's shelves of one): moved to another of its lists, or off it, from here. */ val tracked: Pair<Tracker, Listed>? = null,
    /** In the Library's posters: Select, choosing this one and then others, to do something with all at once ([LocalPick]). */ val pick: (() -> Unit)? = null)

/** Where posters can be chosen many at once (the Library's): what a held one's Select does with its title. */
val LocalPick = staticCompositionLocalOf<((Title) -> Unit)?> { null }

/** The poster lifted now, and how far it has come (0 in its row, 1 in the middle). */
class Lifter {
    var now by mutableStateOf<Lift?>(null)
    val k = Animatable(0f)
}

val LocalLifter = staticCompositionLocalOf<Lifter?> { null }

/** Beneath a held poster's lift, the page: soft and darker while it is up. Not on a television unless Full graphics are chosen, nor with light graphics. */
fun Modifier.underLift(l: Lifter, soft: Boolean): Modifier = if (!soft) this else graphicsLayer {
    val r = l.k.value.coerceIn(0f, 1f) * 18.dp.toPx()
    renderEffect = if (l.now != null && r > .5f) BlurEffect(r, r, TileMode.Decal) else null
}

@Composable
fun LiftLayer(l: Lifter, nav: Nav) {
    val lift = l.now ?: return
    val store = LocalStore.current; val type = LocalType.current
    val still = store.motion != Motion.Full
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var leaving by remember(lift) { mutableStateOf(false) }
    // Held up with OK: its repeats, and letting go of it, press nothing here (the first button, lit, was pressed by them).
    val held = remember(lift) { booleanArrayOf(nav.okAt != null) }
    val last = remember(lift) { arrayOf(nav.okAt) }
    LaunchedEffect(lift) {
        l.k.snapTo(0f)
        if (store.platform.keys) first.take()
        l.k.animateTo(1f, if (still) tween(160) else spring(dampingRatio = .78f, stiffness = 340f))
    }
    fun close(then: (() -> Unit)? = null) {
        if (leaving) return; leaving = true
        scope.launch {
            // Whatever comes next is begun as it goes back, so neither waits on the other.
            then?.invoke()
            l.k.animateTo(0f, if (still) tween(140) else spring(dampingRatio = 1f, stiffness = 520f))
            if (l.now === lift) l.now = null
            if (store.platform.keys) runCatching { lift.back.requestFocus() }
        }
    }
    store.platform.BackHandler(true) { close() }
    val t = lift.title
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val d = LocalDensity.current
        // The page behind, darker; a touch there puts the poster back.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = l.k.value.coerceIn(0f, 1f) }.background(Color.Black.copy(alpha = if (still) .7f else .5f)).pointerInput(lift) { detectTapGestures { close() } })
        // Where it comes to: as wide as a phone's poster made larger, and room beneath for its words and lines.
        val ratio = (lift.from.height / lift.from.width).takeIf { it.isFinite() && it > 0f } ?: 1.5f
        // Its name copied, where there is a clipboard to use (not on a television); its page on the site its source takes it from, where that is known.
        val copies = !store.platform.isTv
        val web = store.sitePage(t)
        // A sharper poster was found for it: shown (lit), or its source's own kept.
        val cover = store.hasCover(t)
        val finishes = !t.read && t.type != "Live" && t.source != LIVE && t.source != DIRECT
        // One of TMDB's or AniList's: For you can be told it isn't wanted (and it can be taken back).
        val tells = t.explored && store.space == null
        val tiles = lift.keep || copies || web != null || cover || finishes || tells
        val tracked = lift.tracked?.takeIf { (_, x) -> x.ref != null }
        val menuH = 46.dp + (if (tracked != null) 56.dp else 0.dp) + (if (lift.pick != null) 56.dp else 0.dp) + (if (tiles) 10.dp + 96.dp else 0.dp) + 8.dp
        val tw: Dp = minOf(maxWidth * .56f, 300.dp, (maxHeight - menuH - 120.dp) / ratio).coerceAtLeast(80.dp)
        val th = tw * ratio
        val panelW = maxOf(tw + 40.dp, 260.dp).coerceAtMost(maxWidth - 32.dp)
        val total = th + 62.dp + menuH
        val top = ((maxHeight - total) / 2).coerceAtLeast(24.dp)
        val left = (maxWidth - tw) / 2
        with(d) {
            val tx = lift.from.left - left.toPx(); val ty = lift.from.top - top.toPx(); val s = lift.from.width / tw.toPx()
            val lifted = Modifier.offset(left, top).size(tw, th).graphicsLayer {
                val k = l.k.value
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = tx * (1 - k); translationY = ty * (1 - k)
                val sc = s + (1 - s) * k; scaleX = sc; scaleY = sc
                if (!still) { shadowElevation = 28.dp.toPx() * k.coerceIn(0f, 1f); shape = RoundedCornerShape(10.dp); clip = true }
            }.pointerInput(lift) { detectTapGestures { close(lift.open) } }
            Box(lifted) {
                // The row's own picture, at once; the larger one over it as it comes.
                Poster(t, with(d) { lift.from.width.toDp() }, with(d) { lift.from.height.toDp() }, Modifier.graphicsLayer { transformOrigin = TransformOrigin(0f, 0f); scaleX = 1 / s; scaleY = 1 / s })
                Poster(t, tw, th)
            }
        }
        // Its name, and what can be done: up from beneath as the poster arrives.
        Column(
            Modifier.offset(y = top + th + 14.dp).fillMaxWidth().graphicsLayer {
                val a = ((l.k.value - .45f) / .55f).coerceIn(0f, 1f); alpha = a; translationY = (1 - a) * 18.dp.toPx()
            },
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        ) {
            Txt(t.name, type.label.copy(color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.widthIn(max = panelW), 2)
            // Its year, what it is, and the source it is from (a name, as that source writes it).
            val kind = t.type?.takeIf { it in setOf("TvSeries", "AsianDrama", "AnimeMovie", "Anime", "Movie", "Cartoon", "Documentary", "Manga", "Novel") }?.let { typeName(it) }
            val about = listOfNotNull(t.year?.toString(), kind, store.source(t.source)?.let { t.source.substringAfter('/') }).joinToString("  ·  ")
            if (about.isNotEmpty()) Txt(about, type.small.copy(color = Color.White.copy(alpha = .7f), textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.padding(top = 2.dp).widthIn(max = panelW), 2)
            // Its page, the big button, lit first; what else it can do, round marks with their names, side by side.
            Column(Modifier.padding(top = 14.dp).width(panelW).onPreviewKeyEvent { k ->
                if (!held[0] || !k.isOk) false
                // Repeats come many times a second: after a gap it is a press of its own.
                else if (k.type == KeyEventType.KeyDown && last[0]?.let { it.elapsedNow().inWholeMilliseconds > 900 } == true) { held[0] = false; false }
                else { last[0] = kotlin.time.TimeSource.Monotonic.markNow(); if (k.type == KeyEventType.KeyUp) held[0] = false; true }
            }.keepsFocus(), Arrangement.spacedBy(10.dp)) {
                Button(detailsWord(t), Icons.info, Look.Primary, Modifier.fillMaxWidth().focusRequester(first)) { close(lift.open) }
                // Where it is on the tracker's lists: pressed, the lists it can go to and off it.
                tracked?.let { (tk, x) -> Button(tr("{1} on {2}", x.shelf.label(x.manga), tk.label), Icons.edit, Look.Plain, Modifier.fillMaxWidth()) { close { nav.trackedSheet(store, tk, x) } } }
                // Chosen, the Library's posters can be chosen with it, to be marked, moved or removed together.
                lift.pick?.let { p -> Button(tr("Select"), Icons.check, Look.Plain, Modifier.fillMaxWidth()) { close { p() } } }
                if (tiles) Row(Modifier.fillMaxWidth().background(Ink.panel, RoundedCornerShape(18.dp)).padding(horizontal = 4.dp, vertical = 10.dp).focusGroup(), Arrangement.spacedBy(2.dp), androidx.compose.ui.Alignment.Top) {
                    if (lift.keep) {
                        val saved = store.isSaved(t)
                        LiftTile(if (saved) tr("In my list") else tr("My list"), if (saved) Icons.check else Icons.plus, lit = saved) { store.toggleSaved(t) }
                        LiftTile(tr("Save to"), Icons.library) { close { nav.saveTo = t } }
                    }
                    // Finished, or marked so from here; taking it back asks first (a show's every mark goes).
                    if (finishes) {
                        val done = store.done(t) != null
                        LiftTile(if (done) tr("Completed") else if (t.isFilm) tr("Mark as watched") else tr("Mark as completed"), Icons.check, lit = done) {
                            if (!done) close { store.markDone(t, true) }
                            else close { nav.sheet = Sheet(tr("Mark as not watched?"), tr("It leaves Completed"), listOf(tr("Mark as not watched") to { store.markDone(t, false) }, tr("Keep it") to {})) }
                        }
                    }
                    if (tells) {
                        val not = store.taste(t)?.like == false
                        LiftTile(tr("Not interested"), Icons.close, lit = not) { if (not) store.setTaste(t, null) else close { store.setTaste(t, false); store.notice = tr("For you won't suggest it again") } }
                    }
                    if (cover) { val sharp = t.key !in store.saved.ownCovers; LiftTile(tr("Sharper poster"), if (sharp) Icons.check else Icons.picture, lit = sharp) { store.keepOwnCover(t, sharp) } }
                    if (copies) LiftTile(tr("Copy the name"), Icons.copy) { close { copyName(store, t.name) } }
                    web?.let { u -> LiftTile(tr("Open in the browser"), Icons.globe) { close { nav.open(store, t.name, u) } } }
                }
            }
        }
    }
}

/** One of what a held poster can do: a round mark, its name under it (two lines where it is long); [lit] in the accent (in My list). */
@Composable
private fun RowScope.LiftTile(name: String, icon: androidx.compose.ui.graphics.vector.ImageVector, lit: Boolean = false, onClick: () -> Unit) {
    Column(Modifier.weight(1f).pressable(14.dp, onClick = onClick).padding(vertical = 6.dp, horizontal = 2.dp), Arrangement.spacedBy(7.dp), androidx.compose.ui.Alignment.CenterHorizontally) {
        Box(Modifier.size(46.dp).background(if (lit) Ink.pandan.copy(alpha = .2f) else Ink.raised, androidx.compose.foundation.shape.CircleShape), androidx.compose.ui.Alignment.Center) { Icon(icon, 19.dp, if (lit) Ink.pandan else Ink.ivory) }
        Txt(name, LocalType.current.small.copy(color = if (lit) Ink.pandan else Ink.ivory.copy(alpha = .85f), textAlign = androidx.compose.ui.text.style.TextAlign.Center), maxLines = 2)
    }
}
