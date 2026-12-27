package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Part of a page: passage [at]'s words from [from] up to [to] (its lines that fit there), or its picture. */
internal data class Slice(val at: Int, val from: Int, val to: Int)

/** A novel's page: the slices on it, the chapter's name over the first, and the way on to the next chapter under the last. */
internal class BookPage(val slices: List<Slice>, val head: Boolean, val end: Boolean)

/** A passage's words laid out in lines, as wide as a page: where each line begins and ends, in the words and down the page. */
internal interface LaidLines {
    val count: Int
    fun top(line: Int): Float
    fun bottom(line: Int): Float
    fun start(line: Int): Int
    fun end(line: Int): Int
}

internal fun TextLayoutResult.laidLines() = object : LaidLines {
    override val count get() = lineCount
    override fun top(line: Int) = getLineTop(line)
    override fun bottom(line: Int) = getLineBottom(line)
    override fun start(line: Int) = getLineStart(line)
    override fun end(line: Int) = getLineEnd(line)
}

/**
 * A chapter cut into pages [height] high: whole lines on each, a paragraph that doesn't fit going on over the page,
 * [gap] after each paragraph, [head] taken at the top of the first by the chapter's name, a picture on a page of its own
 * (or under the name), and [end] left at the bottom of the last for the way on, else a page of its own.
 */
internal fun bookPages(passages: List<Passage>, height: Float, gap: Float, head: Float, end: Float, lines: (Int) -> LaidLines?): List<BookPage> {
    val pages = mutableListOf<BookPage>()
    var slices = mutableListOf<Slice>(); var used = head; var first = true
    fun close() { pages += BookPage(slices, first, false); slices = mutableListOf(); used = 0f; first = false }
    for ((i, x) in passages.withIndex()) {
        if (x is Passage.Picture) {
            if (slices.isNotEmpty()) close()
            slices += Slice(i, 0, 0); close(); continue
        }
        val l = lines(i) ?: continue
        var line = 0
        while (line < l.count) {
            // As many lines as there is room for; one at least on a page of its own, however tall.
            var k = 0
            while (line + k < l.count && l.bottom(line + k) - l.top(line) <= height - used) k++
            if (k == 0) { if (slices.isEmpty() && !first) k = 1 else { close(); continue } }
            slices += Slice(i, l.start(line), l.end(line + k - 1))
            used += l.bottom(line + k - 1) - l.top(line)
            line += k
            if (line < l.count) close()
        }
        used += gap
    }
    if (slices.isNotEmpty() || first) {
        if (height - used >= end) { pages += BookPage(slices, first, true); return pages }
        close()
    }
    pages += BookPage(emptyList(), false, true)
    return pages
}

/** Which page has passage [at]'s character [char] on it: the last one beginning at or before it. */
internal fun pageOf(pages: List<BookPage>, at: Int, char: Int): Int {
    var found = 0
    for ((n, p) in pages.withIndex()) {
        val s = p.slices.firstOrNull() ?: continue
        if (s.at < at || (s.at == at && s.from <= char)) found = n else break
    }
    return found
}

/** What the reader asks of the pages: turn by one (false where there is no more of the chapter that way), and show a place. */
class BookTurns {
    internal var turn: (Int) -> Boolean = { false }
    internal var show: (Int, Int) -> Unit = { _, _ -> }
    /** On the chapter's last page (or pages). */
    internal var last: () -> Boolean = { true }
    /** The spread shown. */
    internal var page: () -> Int = { 0 }
    /** To a spread at once, not turned to. */
    internal var go: suspend (Int) -> Unit = {}
    /** The chapter's pages once laid out, how many are side by side, and the spread read: for the bar over them. */
    internal var pages by mutableStateOf<List<BookPage>>(emptyList())
    internal var per by mutableIntStateOf(1)
    internal var at by mutableIntStateOf(0)
    internal val spreads get() = (pages.size + per - 1) / per
    /** Where a spread begins, in the chapter (null on an ending page of its own, with no words). */
    internal fun begins(spread: Int): NovelPlace? = pages.getOrNull(spread * per)?.slices?.firstOrNull()?.let { NovelPlace(it.at, it.from) }
    internal fun spreadOf(p: NovelPlace) = pageOf(pages, p.at, p.char) / per
}

/**
 * A chapter page by page, as a book's: each curled over as a paper is (slid where graphics are light), the
 * sides of a page turning it and its middle showing what is over it; in a wide window two side by side where the
 * person wants them so. Before the first page is the chapter before (its last page), after the last the next.
 */
@Composable
internal fun BookPagesView(
    got: List<Passage>, name: String, label: String?, words: TextStyle, heading: TextStyle, gap: androidx.compose.ui.unit.Dp, ink: Color,
    start: () -> Pair<Int, Int>, atEnd: Boolean, turns: BookTurns, next: Episode?, spot: Pair<Int, Int>?, highlight: (Int, Int, Int) -> AnnotatedString?,
    onAt: (Int, Int, Boolean) -> Unit, zones: TapZones, onMove: () -> Unit, onTap: () -> Unit, onBefore: () -> Unit, onNext: () -> Unit, onReadFrom: (Int) -> Unit, chosen: ChosenWords, endBlock: @Composable () -> Unit,
) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val p = store.prefs; val density = LocalDensity.current
    val measurer = rememberTextMeasurer(0)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val small = type.small.copy(color = ink.copy(alpha = .6f))
    val big = words.copy(fontSize = words.fontSize * 1.35f, lineHeight = words.fontSize * 1.8f, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    BoxWithConstraints(Modifier.fillMaxSize().clearOfTop().navigationBarsPadding().padding(top = 20.dp + p.bookEnds.dp, bottom = 6.dp + p.bookEnds.dp)) {
        val side = p.bookSidesOf(wide).dp
        // Two side by side in a window wider than high, where both have room enough.
        val two = p.twoPages && maxWidth > maxHeight && maxWidth >= 360.dp * 2 + side * 3
        val per = if (two) 2 else 1
        val column = minOf(p.bookWide.dp, if (two) (maxWidth - side * 3) / 2 else maxWidth - side * 2)
        // Under each page, which it is: room kept for it.
        val high = maxHeight - 30.dp
        val pages = remember(got, words, heading, column, high, gap, name, label) {
            with(density) {
                val c = Constraints(maxWidth = column.roundToPx())
                val headH = measurer.measure(name, small, maxLines = 2, overflow = TextOverflow.Ellipsis, constraints = c).size.height +
                    (if (label != null) 6.dp.toPx() + measurer.measure(label, big, maxLines = 3, overflow = TextOverflow.Ellipsis, constraints = c).size.height else 0f) + maxOf(26.dp, gap).toPx()
                bookPages(got, high.toPx(), gap.toPx(), headH, 150.dp.toPx()) { i -> (got[i] as? Passage.Text)?.let { measurer.measure(it.text, if (it.heading) heading else words, constraints = c).laidLines() } }
            }
        }
        val spreads = (pages.size + per - 1) / per
        val pager = rememberPagerState(0) { spreads + if (next != null) 1 else 0 }
        val scope = rememberCoroutineScope()
        // Placed for these pages: until then, where it is isn't said (the first page shown before it is turned to).
        var placedFor by remember { mutableStateOf<Any?>(null) }
        var openAtEnd by remember { mutableStateOf(atEnd) }
        val from by rememberUpdatedState(start)
        LaunchedEffect(pages) {
            val (a, c) = from()
            pager.scrollToPage(if (openAtEnd) spreads - 1 else pageOf(pages, a, c) / per)
            openAtEnd = false; placedFor = pages
            turns.per = per; turns.at = pager.currentPage; turns.pages = pages
        }
        LaunchedEffect(pages, placedFor) {
            if (placedFor !== pages) return@LaunchedEffect
            snapshotFlow { pager.currentPage }.collectLatest { s ->
                if (s >= spreads) { onNext(); return@collectLatest }
                turns.at = s
                val page = pages[s * per]
                val first = page.slices.firstOrNull() ?: pages.subList(0, s * per).lastOrNull { it.slices.isNotEmpty() }?.slices?.last()
                onAt(first?.at ?: 0, first?.from ?: 0, s == spreads - 1)
            }
        }
        LaunchedEffect(pager) { snapshotFlow { pager.isScrollInProgress }.collect { if (it) { onMove(); if (chosen.at != null) chosen.letGo() } } }
        fun turn(by: Int): Boolean { 
            val to = pager.currentPage + by
            if (to < 0) { onBefore(); return false }
            if (to >= pager.pageCount) return false
            scope.launch { if (store.light) pager.scrollToPage(to) else pager.animateScrollToPage(to) }
            return true
        }
        turns.turn = ::turn
        turns.last = { pager.currentPage >= spreads - 1 }
        turns.page = { pager.currentPage }
        turns.go = { pager.scrollToPage(it.coerceIn(0, spreads - 1)) }
        turns.show = { a, c -> val s = pageOf(pages, a, c) / per; if (s != pager.currentPage) scope.launch { pager.animateScrollToPage(s) } }
        // A trackpad's swipe or a wheel's turn is one page, as in the manga reader: a burst turns once, its tail let go.
        val wheel = Modifier.pointerInput(rtl) {
            var last = 0L; var across = 0f; var down = 0f; var turned = false
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    if (e.type != PointerEventType.Scroll) continue
                    val d = e.changes.fold(Offset.Zero) { a, ch -> a + ch.scrollDelta }
                    val now = e.changes.first().uptimeMillis
                    if (now - last > 280) { across = 0f; down = 0f; turned = false }
                    last = now; across += d.x; down += d.y
                    e.changes.forEach { it.consume() }
                    if (turned) continue
                    if (abs(across) >= 3f && abs(across) > 2 * abs(down)) { turned = true; turn(if ((across > 0) != rtl) 1 else -1) }
                    else if (abs(down) >= 1f && abs(down) >= abs(across)) { turned = true; turn(if (down > 0) 1 else -1) }
                }
            }
        }
        HorizontalPager(pager, Modifier.fillMaxSize().then(wheel), key = { it }, beyondViewportPageCount = 1,
            flingBehavior = PagerDefaults.flingBehavior(pager, pagerSnapDistance = PagerSnapDistance.atMost(1))) { s ->
            // Turned as a paper is: a slanted fold sweeps across the page going, what is past it folded over so its
            // words show through the back faintly, lit along the bend and casting a soft shadow on what it uncovers.
            val turned = if (store.light) Modifier else Modifier.zIndex(((pager.currentPage - s) + pager.currentPageOffsetFraction).coerceIn(-1f, 1f) + 1f).graphicsLayer {
                // The pager's own slide undone: each page sits still, the one leaving curled over it.
                val o = ((pager.currentPage - s) + pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
                translationX = o * size.width * (if (rtl) -1 else 1)
            }.drawWithContent {
                val o = ((pager.currentPage - s) + pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
                if (o <= 0f) {
                    // Waiting beneath the page turning: in its shadow until that has gone.
                    drawContent()
                    if (o < -0.01f) drawRect(Color.Black.copy(alpha = -o * .35f))
                } else if (o < 1f) {
                    val w = size.width; val h = size.height
                    val c = w * (1f - o)
                    // Gripped a little below the middle, the fold leaning most mid-turn, square again as it settles.
                    val lean = -18f * sin(PI.toFloat() * o)
                    val pivot = Offset(c, h * .55f)
                    val ground = Color(p.paper.ground)
                    val middle = Offset(w / 2f, h / 2f)
                    withTransform({ if (rtl) scale(-1f, 1f, middle) }) {
                        // What is still to turn, bending away into the fold.
                        withTransform({ rotate(lean, pivot); clipRect(-w, -h, c, h * 2f) }) {
                            withTransform({ rotate(-lean, pivot); if (rtl) scale(-1f, 1f, middle) }) { this@drawWithContent.drawContent() }
                            drawRect(Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = .26f), startX = c - w * .16f, endX = c),
                                topLeft = Offset(c - w * .16f, -h), size = Size(w * .16f, h * 3f))
                        }
                        // The back of what is folded over: the page's own paper, its words faint through it.
                        val strip = w - c
                        if (strip > 0.5f) withTransform({ rotate(lean, pivot); clipRect(c - strip, -h, c, h * 2f) }) {
                            drawRect(ground, Offset(c - strip, -h), Size(strip, h * 3f))
                            withTransform({ scale(-1f, 1f, pivot); rotate(-lean, pivot); if (rtl) scale(-1f, 1f, middle) }) { this@drawWithContent.drawContent() }
                            drawRect(ground.copy(alpha = .72f), Offset(c - strip, -h), Size(strip, h * 3f))
                            drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = .22f), .3f to Color.Transparent, .85f to Color.Transparent, 1f to Color.White.copy(alpha = .18f), startX = c - strip, endX = c),
                                topLeft = Offset(c - strip, -h), size = Size(strip, h * 3f))
                        }
                        // Its shadow, cast just ahead on what it uncovers.
                        val cast = w * .12f * (1f - o)
                        if (cast > 1f) withTransform({ rotate(lean, pivot); clipRect(c, -h, w * 2f, h * 2f) }) {
                            drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = .3f * (1f - o)), 1f to Color.Transparent, startX = c, endX = c + cast),
                                topLeft = Offset(c, -h), size = Size(cast, h * 3f))
                        }
                    }
                }
            }
            // Where on the page a press began, across and down it (0 to 1): a paragraph tapped while it is read aloud
            // turns the page as well where the person chose ([TapZones]), and is read from only in the middle.
            val pressed = remember { floatArrayOf(.5f, .5f) }
            fun side(x: Float, y: Float) = zones.at(x, y, rtl)
            Box(turned.fillMaxSize().background(Color(p.paper.ground)).pointerInput(Unit) {
                awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); if (e.type == PointerEventType.Press) e.changes.first().position.let { pressed[0] = it.x / size.width; pressed[1] = it.y / size.height } } }
            }.then(chosen.watch).pointerInput(rtl, zones) {
                // Where the person chose turns the page, the middle shows what is over it.
                // Words chosen, a tap lets go of them first.
                detectTapGestures { o -> if (chosen.tapLetsGo()) return@detectTapGestures; val by = side(o.x / size.width, o.y / size.height); if (by != 0) turn(by) else onTap() }
            }) {
                // Held, words are chosen, to copy or keep a bookmark at.
                if (s >= spreads) {
                    // The next chapter, coming in as it is turned to.
                    if (next != null) BasicText(next.label, Modifier.align(Alignment.Center).padding(32.dp), big, maxLines = 3)
                } else Choosable(chosen) { Row(Modifier.fillMaxSize(), Arrangement.spacedBy(side, Alignment.CenterHorizontally)) {
                    for (k in 0 until per) {
                        val n = s * per + k
                        val page = pages.getOrNull(n)
                        Column(Modifier.width(column).fillMaxHeight()) {
                            Column(Modifier.width(column).height(high).clipToBounds(), Arrangement.spacedBy(gap)) {
                                if (page != null) {
                                    if (page.head) Column(Modifier.padding(bottom = 26.dp - gap.coerceAtMost(26.dp))) {
                                        BasicText(name, style = small, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (label != null) BasicText(label, Modifier.padding(top = 6.dp), big, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    }
                                    for (x in page.slices) when (val v = got[x.at]) {
                                        is Passage.Picture -> AsyncImage(v.url, null, Modifier.fillMaxWidth().weight(1f), contentScale = ContentScale.Fit)
                                        is Passage.Text -> {
                                            val said = highlight(x.at, x.from, x.to) ?: AnnotatedString(v.text.substring(x.from, x.to.coerceAtMost(v.text.length)).trimEnd('\n'))
                                            val m = if (spot != null) Modifier.pointerInput(x.at, zones) { detectTapGestures { val by = side(pressed[0], pressed[1]); if (by != 0) turn(by) else onReadFrom(x.at) } } else Modifier
                                            BasicText(said, m.then(chosen.place(s, x.at)), if (v.heading) heading else words)
                                        }
                                    }
                                    if (page.end) Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) { endBlock() }
                                }
                            }
                            // Which page of how many, quietly under it.
                            if (page != null) Box(Modifier.fillMaxWidth().height(30.dp), Alignment.Center) { BasicText(tr("Page {1} of {2}", n + 1, pages.size), style = type.small.copy(color = ink.copy(alpha = .45f))) }
                        }
                    }
                } }
            }
        }
    }
}
