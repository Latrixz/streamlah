package com.streamlah

import androidx.compose.animation.core.snap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.key
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What the TV's still top shows: the title the remote is on, its picture ([wide] a backdrop or an episode's, else its poster),
 * the row it is in, and its year, score, quality and place.
 */
internal class TvLead(val title: Title, val picture: String?, val wide: Boolean, val kicker: String, val line: List<String>, val part: Float = 0f)

/**
 * Streamlah TV's Home ([Lite]): still and premium, drawn for a slow television. A still top describes the title the remote is on and
 * changes only once it has rested there (one quick fade); under it Keep watching and the source's rows, whose posters never grow,
 * cast no shadows and lie on no glass, and which jump to the card in focus rather than sliding: a press is a frame or two, not twenty.
 */
@Composable
fun TvHome(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    val media = store.prefs.mediaNow
    if (store.homeSources.isEmpty()) return Welcome(nav)
    if (store.mediaSources.isEmpty()) return NoneHere(nav, media)
    LaunchedEffect(store.current?.id) { if (store.current != null && store.rowsOf != store.current?.id) store.showHome() }
    val rows = store.rows
    val watching = remember(store.saved.history, store.trackers.lists.all, store.trackers.lists.hidden, media, store.prefs.placed) { store.watchingIn(media, false) }
    // The one the remote is on, and what the top shows: that one once it has rested on it a moment.
    var lead by remember { mutableStateOf<TvLead?>(null) }
    var shown by remember { mutableStateOf<TvLead?>(null) }
    LaunchedEffect(lead) { if (shown == null) shown = lead else { delay(350); shown = lead } }
    // A title whose source gives only its poster: the top was the page's black with the poster small at its corner (the owner). Its
    // wide picture is found as Spotlight's top finds it, once the remote rests on it: TMDB's by its name, else its page's own, else
    // TMDB's by the ids its page gives. Not in a private space, which asks TMDB nothing.
    LaunchedEffect(shown) {
        val l = shown?.takeIf { !it.wide && store.space == null } ?: return@LaunchedEffect
        val t = l.title
        suspend fun <T> tried(f: suspend () -> T?): T? = try { f() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
        val art = store.explore.backdropKnown(t) ?: tried { store.explore.backdropFor(t, null) }
            ?: tried { store.details(t) }?.let { d -> d.background ?: tried { store.explore.backdropFor(t, d) } }
        // None anywhere: the poster itself, cut wide as Keep watching's cards are, rather than black.
        if (shown === l) shown = TvLead(t, art ?: l.picture ?: return@LaunchedEffect, true, l.kicker, l.line, l.part)
    }
    val first = remember { FocusRequester() }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val keepName = keepWord(media)
    // At first, the first of Keep watching, else of the first row.
    // Again when the rows come anew (a source's Home loaded again), unless the remote is already somewhere on the page.
    var inside by remember { mutableStateOf(false) }
    LaunchedEffect(watching.firstOrNull()?.first?.title?.key, rows.firstOrNull()?.items?.firstOrNull()?.key, rows.size, store.current?.id) {
        if (lead == null) (watching.firstOrNull()?.first?.let { watchLead(it, keepName) } ?: rows.firstOrNull()?.let { r -> r.items.firstOrNull()?.let { titleLead(it, said(r.name)) } })?.let { lead = it; shown = it }
        if (watching.isNotEmpty() || rows.isNotEmpty()) if (!inside) { delay(100); first.take() }
    }
    // Keep watching come where there was none (back from the first video in a category): the list kept its place by its first row's key,
    // and the new row lay above the screen.
    LaunchedEffect(watching.isEmpty()) { if (watching.isNotEmpty() && list.firstVisibleItemIndex <= 1) list.scrollToItem(0) }
    // Back climbs to the top before it leaves.
    val top by remember { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0 } }
    store.platform.BackHandler(!top) { scope.launch { list.scrollToItem(0); first.take() } }
    BoxWithConstraints(Modifier.fillMaxSize().onFocusChanged { inside = it.hasFocus }) {
        val heroH = maxHeight * .52f
        val edge = 48.dp
        TvHero(shown, Modifier.fillMaxWidth().height(heroH))
        Column(Modifier.fillMaxSize()) {
            // The source and the category, at the top: Up from the first row comes to them.
            Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                SourcePill(nav)
                Spacer(Modifier.weight(1f))
                val kinds = store.prefs.mediaShown()
                // On a ground of its own, not see-through: over a bright picture the words not chosen were lost.
                if (kinds.size > 1) SlidingChoice(kinds.map { it.label }, kinds.indexOf(media).coerceAtLeast(0), height = 40.dp, ground = Ink.raised.compositeOver(Ink.base)) { i -> lead = null; shown = null; store.useMedia(kinds[i]) }
            }
            Spacer(Modifier.height(heroH - 64.dp))
            // A row's cards come up to just under the top, its name above them; each move along it a jump.
            Snapped(36.dp) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth().focusGroup(), list, PaddingValues(bottom = 200.dp)) {
                    if (watching.isNotEmpty()) item(key = " watching", contentType = 1) {
                        TvRow(keepName, edge) {
                            LazyRow(Modifier.focusRestorer(first).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                items(watching.size, key = { watching[it].first.title.key }, contentType = { 0 }) { i ->
                                    val (p, from) = watching[i]
                                    TvWatchCard(p, media == Media.Shorts, if (i == 0) Modifier.focusRequester(first) else Modifier, onFocus = { lead = watchLead(p, keepName) },
                                        onLong = { nav.watchSheet(store, p, from, false) {} }) { nav.playWatched(store, p, from) }
                                }
                            }
                        }
                    }
                    for ((n, row) in rows.withIndex()) item(key = row.name, contentType = 2) {
                        val pager = store.pages(row)
                        val items = pager?.items ?: row.items
                        val name = said(row.name)
                        TvRow(name, edge) {
                            LazyRow(Modifier.then(if (n == 0 && watching.isEmpty()) Modifier.focusRestorer(first) else Modifier).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                items(items.size, key = { items[it].key }, contentType = { 0 }) { i ->
                                    val t = items[i]
                                    // Near its end, the next page of a row that has more.
                                    if (pager != null && i >= items.size - 6) LaunchedEffect(items.size) { pager.next() }
                                    TvPosterCard(t, if (n == 0 && i == 0 && watching.isEmpty()) Modifier.focusRequester(first) else Modifier, onFocus = { lead = titleLead(t, name) }) { nav.push(Screen.DetailsOf(t)) }
                                }
                            }
                        }
                    }
                    if (rows.isEmpty() && store.homeLoading) item(key = " loading") { Box(Modifier.fillMaxWidth().padding(top = 24.dp), Alignment.Center) { Busy() } }
                    if (rows.isEmpty() && !store.homeLoading && store.homeError != null) item(key = " error") {
                        Txt(store.homeError.orEmpty(), type.body.copy(color = Ink.mute), Modifier.padding(horizontal = edge, vertical = 24.dp), maxLines = 3)
                    }
                }
            }
        }
    }
}

private fun watchLead(p: Progress, kicker: String): TvLead {
    val part = if (p.durationMs > 0) (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f
    val wide = p.backdrop ?: p.art?.takeIf { it != p.title.poster }
    return TvLead(p.title, wide ?: p.title.poster, wide != null, kicker, listOfNotNull(p.title.year?.toString()) + watchedLine(p, part), part)
}

private fun titleLead(t: Title, kicker: String) =
    TvLead(t, t.poster, false, kicker, listOfNotNull(t.year?.toString(), t.score?.takeIf { it > 0 }?.let { "★ " + ((it * 10).toInt() / 10.0) }, t.quality))

/** The still top: the picture at the right, faded into the page by one gradient drawn once, the words at the left. */
@Composable
private fun TvHero(lead: TvLead?, modifier: Modifier) {
    val type = LocalType.current
    BoxWithConstraints(modifier) {
        val w = maxWidth; val h = maxHeight
        // Changed in one frame, never faded: a fade is drawn off-screen first, two big layers a frame, and on a TV's chip each such
        // frame took 50 to 100 ms (the projector, 24 presses: every frame late). The pause before it changes keeps it calm.
        if (lead != null) key(lead) {
            val l = lead
            Box(Modifier.fillMaxSize()) {
                if (l.wide) Poster(l.title, w * .7f, h, Modifier.align(Alignment.TopEnd), url = l.picture, radius = 0.dp)
                // Upright, under the top's pills and clear of the first row.
                else Poster(l.title, (h - 96.dp) * 2f / 3f, h - 96.dp, Modifier.align(Alignment.TopEnd).padding(top = 80.dp, end = 64.dp), url = l.picture, radius = 14.dp)
            }
        }
        // The page's own colour over the picture's left edge and its foot, and only there: where no picture lies the ground is the page's
        // own. Drawn once for its size; two layers over the whole top had made every frame of the projector's late with the rest.
        if (lead?.wide != false) Box(Modifier.fillMaxSize().drawWithCache {
            val ground = Ink.base
            val left = size.width * .3f; val edge = size.width * .3f; val foot = size.height * .4f
            val across = Brush.horizontalGradient(0f to ground, 1f to ground.copy(alpha = 0f), startX = left, endX = left + edge)
            val down = Brush.verticalGradient(0f to Color.Transparent, 1f to ground, startY = size.height - foot, endY = size.height)
            onDrawBehind {
                // From a little before the picture's edge: begun on it, the edge's half pixel showed as a light line down the top.
                drawRect(across, Offset(left - 3f, 0f), Size(edge + 3f, size.height))
                drawRect(down, Offset(left, size.height - foot), Size(size.width - left, foot))
            }
        })
        // Its words over that shade.
        if (lead != null) key(lead) {
            val l = lead
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.align(Alignment.BottomStart).padding(start = 48.dp, bottom = 20.dp).widthIn(max = w * .5f)) {
                    Txt(l.kicker.uppercase(), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp), maxLines = 1)
                    Txt(l.title.name, type.hero.copy(color = Ink.ivory, fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Black), Modifier.padding(top = 6.dp), maxLines = 2)
                    if (l.line.isNotEmpty()) Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
                        for (bit in l.line) Box(Modifier.background(Ink.raised, RoundedCornerShape(6.dp)).padding(horizontal = 9.dp, vertical = 4.dp)) { Txt(bit, type.small.copy(color = Ink.ivory), maxLines = 1) }
                    }
                }
            }
        }
    }
}

/** A row's name and its cards. */
@Composable
private fun TvRow(name: String, edge: Dp, cards: @Composable () -> Unit) {
    val type = LocalType.current
    Column(Modifier.fillMaxWidth().padding(bottom = 22.dp)) {
        Txt(name, type.row, Modifier.padding(start = edge, bottom = 10.dp), maxLines = 1)
        Margins(edge, edge, snapped = true) { cards() }
    }
}

/** A poster and its name, the ring drawn round it in focus: nothing grows, nothing is shaded. */
@Composable
private fun TvPosterCard(t: Title, modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current
    Column(Modifier.width(124.dp)) {
        Box(modifier.pressable(12.dp, onFocus = onFocus, hoverRing = false, onClick = onClick)) { Poster(t, 124.dp, 186.dp, radius = 10.dp) }
        Txt(t.name, type.small.copy(color = Ink.ivory), Modifier.padding(top = 8.dp), maxLines = 1)
    }
}

/**
 * Where a person stopped, wide: the episode's or the title's own picture, how far along, and what is next.
 * [tall] (Shorts, upright videos): the show's poster standing, as the rows' beside it.
 */
@Composable
private fun TvWatchCard(p: Progress, tall: Boolean, modifier: Modifier, onFocus: () -> Unit, onLong: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current
    val part = if (p.title.type != "Live" && p.durationMs > 0) (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f
    val order = if (tall) listOf(p.title.poster, p.art, p.backdrop) else listOf(p.art?.takeIf { it != p.title.poster }, p.backdrop, p.title.poster)
    val w = if (tall) 124.dp else 232.dp
    Column(Modifier.width(w)) {
        Box(modifier.pressable(12.dp, onFocus = onFocus, onLong = onLong, hoverRing = false, onClick = onClick).testTag("tvWatch")) {
            Poster(p.title, w, if (tall) 186.dp else 130.dp, url = order.firstOrNull { it != null }, radius = 10.dp, or = order)
            if (part > 0f && !p.caughtUp) Box(Modifier.align(Alignment.BottomStart).padding(10.dp).size(w - 20.dp, 4.dp).drawWithCache {
                val r = CornerRadius(size.height / 2)
                onDrawBehind { drawRoundRect(Color(0xB3000000), cornerRadius = r); drawRoundRect(Ink.pandan, size = Size(size.width * part, size.height), cornerRadius = r) }
            })
        }
        Txt(p.title.name, type.small.copy(color = Ink.ivory), Modifier.padding(top = 8.dp), maxLines = 1)
        Txt(watchedLine(p, part).joinToString("  ·  "), type.small, Modifier.padding(top = 1.dp), maxLines = 1)
    }
}

/** Up and down bring a row's cards to just under the top ([before] for its name above them), at once rather than sliding. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Snapped(before: Dp, content: @Composable () -> Unit) {
    val a = with(LocalDensity.current) { before.toPx() }
    val spec = remember(a) {
        object : BringIntoViewSpec {
            @Suppress("OVERRIDE_DEPRECATION") override val scrollAnimationSpec = snap<Float>()
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = offset - a
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}
