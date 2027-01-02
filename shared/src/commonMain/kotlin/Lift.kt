package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
        // Its name copied, where it can be put to use (on a television only with a mouse); its page on the site its source takes it from, where that is known.
        val copies = store.platform.mouse
        val web = store.sitePage(t)
        val moves = offersMove(t)
        // A sharper poster was found for it: shown (lit), or its source's own kept.
        val cover = store.hasCover(t)
        val finishes = !t.read && t.type != "Live" && t.source != LIVE && t.source != DIRECT
        // For you can be told it was liked, or not, or isn't wanted (and it can be taken back).
        val tells = store.tellsTaste(t)
        // The tracker's list it is held on; elsewhere, one that looks watched has each tracker that says so, to be put right there.
        val lists = store.trackers.lists.all; val seen = store.watchedMarks
        val tracked = remember(lift, lists, seen) { if (lift.tracked != null) listOf(lift.tracked).filter { (_, x) -> x.ref != null } else if (store.space != null || !seen.has(t)) emptyList() else completedOn(t, lists) }
        // What can be done with it, a line each, in cards of those that belong together.
        val saved = store.isSaved(t); val done = store.done(t) != null; val said = store.saidOf(t); val watched = done || seen.has(t)
        val sharp = t.coverKey !in store.saved.ownCovers
        val cards = listOf(
            listOfNotNull(
                // Chosen, the Library's posters can be chosen with it, to be marked, moved or removed together.
                lift.pick?.let { p -> MenuRow(tr("Select"), Icons.selectAll) { close { p() } } },
                // Where it is on the tracker's lists: pressed, the lists it can go to and off it.
                *tracked.map { (tk, x) -> MenuRow(tr("{1} on {2}", x.shelf.label(x.manga), tk.label), Icons.edit, opens = true) { close { nav.trackedSheet(store, tk, x) } } }.toTypedArray()),
            listOfNotNull(
                if (lift.keep) MenuRow(if (saved) tr("In my list") else tr("My list"), if (saved) Icons.bookmark else Icons.plus, lit = saved) { store.toggleSaved(t) } else null,
                if (lift.keep) MenuRow(tr("Save to"), Icons.library, opens = true) { close { nav.saveTo = t } } else null,
                if (shareable(store, t)) MenuRow(tr("Share"), Icons.share) { close { shareTitle(store, nav, t) } } else null,
                if (moves) MenuRow(tr("Move to another source"), Icons.elsewhere, opens = true) { close { nav.moveFor = MoveView(store, t) } } else null),
            listOfNotNull(
                // Finished, or marked so from here; taking it back asks first (a show's every mark goes).
                // Not offered where a tracker has it as Completed and Streamlah doesn't: it is watched already, and is changed there.
                if (finishes && (done || tracked.none { (_, x) -> x.shelf == OnList.Completed })) MenuRow(if (done) tr("Completed") else if (t.isFilm) tr("Mark as watched") else tr("Mark as completed"), Icons.view, lit = done) {
                    if (!done) close { store.markDone(t, true) }
                    else close { nav.sheet = Sheet(tr("Mark as not watched?"), tr("It leaves Completed"), listOf(tr("Mark as not watched") to { store.markDone(t, false) }, tr("Keep it") to {})) }
                } else null,
                if (tells) MenuRow(tr("I like it"), Icons.heart, lit = said == true) { if (said == true) store.likeIt(t) else close { store.likeIt(t) } } else null,
                if (tells) MenuRow(if (watched) tr("Didn't like it") else tr("Not interested"), Icons.close, lit = said == false) { if (said == false) store.dislikeIt(t, watched) else close { store.dislikeIt(t, watched) } } else null),
            listOfNotNull(
                if (cover) MenuRow(tr("Sharper poster"), Icons.picture, lit = sharp) { store.keepOwnCover(t, sharp) } else null,
                if (copies) MenuRow(tr("Copy the name"), Icons.copy) { close { copyName(store, t.whole) } } else null,
                web?.let { u -> MenuRow(tr("Open in the browser"), Icons.globe) { close { nav.open(store, t.name, u) } } }),
        ).filter { it.isNotEmpty() }
        // Beside its poster on a wide window (a television, a computer, a phone on its side), where both have room; beneath it on a phone held upright.
        val beside = maxWidth > maxHeight
        // A name as a site writes it in full takes more lines than a title.
        val long = t.whole.length > 60
        val menuH = 46.dp + (if (long) 50.dp else 0.dp) + cards.fold(0.dp) { a, c -> a + 10.dp + 48.dp * c.size }
        val tw: Dp = if (beside) minOf(maxWidth * .34f, 300.dp, maxHeight * .78f / ratio).coerceAtLeast(80.dp)
            else minOf(maxWidth * .52f, 300.dp, (maxHeight - menuH - 150.dp) / ratio).coerceAtLeast(80.dp)
        val th = tw * ratio
        val gap = 36.dp
        val panelW = if (beside) minOf(340.dp, maxWidth - tw - gap - 48.dp) else maxOf(tw + 40.dp, 300.dp).coerceAtMost(maxWidth - 32.dp)
        val top = if (beside) (maxHeight - th) / 2 else ((maxHeight - (th + 76.dp + menuH)) / 2).coerceAtLeast(36.dp)
        val left = if (beside) (maxWidth - tw - gap - panelW) / 2 else (maxWidth - tw) / 2
        // Room round the lines for a remote's ring, which the scroll would cut.
        val ring = 8.dp
        with(d) {
            // Read from the right (Arabic), the two change sides.
            val x = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) maxWidth - tw - left else left
            val tx = lift.from.left - x.toPx(); val ty = lift.from.top - top.toPx(); val s = lift.from.width / tw.toPx()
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
        val place = if (beside) Modifier.offset(x = left + tw + gap - ring).width(panelW + ring * 2).fillMaxHeight().padding(vertical = 16.dp)
            else Modifier.offset(y = top + th + 14.dp).fillMaxWidth().height((maxHeight - top - th - 14.dp).coerceAtLeast(0.dp))
        val words = if (beside) androidx.compose.ui.text.style.TextAlign.Start else androidx.compose.ui.text.style.TextAlign.Center
        Column(
            place.graphicsLayer {
                val a = ((l.k.value - .45f) / .55f).coerceIn(0f, 1f); alpha = a; translationY = (1 - a) * 18.dp.toPx()
            },
            if (beside) Arrangement.Center else Arrangement.Top,
            if (beside) androidx.compose.ui.Alignment.Start else androidx.compose.ui.Alignment.CenterHorizontally,
        ) {
            val inner = if (beside) Modifier.padding(horizontal = ring) else Modifier
            // As its site writes it, all of it, whatever its card says (issue 53).
            Txt(t.whole, (if (beside && !long) type.title else type.label).copy(color = Color.White, textAlign = words), inner.widthIn(max = panelW), if (long) 5 else 2)
            // Its year, what it is, and the source it is from (a name, as that source writes it).
            val kind = t.type?.takeIf { it in setOf("TvSeries", "AsianDrama", "AnimeMovie", "Anime", "Movie", "Cartoon", "Documentary", "Manga", "Novel") }?.let { typeName(it) }
            val about = listOfNotNull(t.year?.toString(), kind, store.source(t.source)?.let { if (t.ownBook) tr("Your books") else t.source.substringAfter('/') }).joinToString("  ·  ")
            if (about.isNotEmpty()) Txt(about, type.small.copy(color = Color.White.copy(alpha = .7f), textAlign = words), inner.padding(top = 2.dp).widthIn(max = panelW), 2)
            // Its page, the big button, lit first; the rest lines beneath, which scroll where they don't all fit.
            Column(Modifier.padding(top = 14.dp - ring).weight(1f, fill = false).width(panelW + ring * 2).onPreviewKeyEvent { k ->
                if (!held[0] || !k.isOk) false
                // Repeats come many times a second: after a gap it is a press of its own.
                else if (k.type == KeyEventType.KeyDown && last[0]?.let { it.elapsedNow().inWholeMilliseconds > 900 } == true) { held[0] = false; false }
                else { last[0] = kotlin.time.TimeSource.Monotonic.markNow(); if (k.type == KeyEventType.KeyUp) held[0] = false; true }
            }.keepsFocus().verticalScroll(rememberScrollState()).padding(ring).then(if (beside) Modifier else Modifier.navigationBarsPadding()), Arrangement.spacedBy(10.dp)) {
                Button(detailsWord(t), Icons.info, Look.Primary, Modifier.fillMaxWidth().focusRequester(first)) { close(lift.open) }
                // The page beneath is already blurred and dark (underLift): as glass, its cards let it through.
                val ground = if (LocalBehind.current != null && !still) sheetGlass().tint else Ink.panel
                cards.forEach { MenuCard(it, ground = ground) }
            }
        }
    }
}
