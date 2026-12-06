package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A manga's chapter: a long strip, or page by page (right to left for manga read that way). A tap shows and hides
 * what is over it; on a page, the sides turn it. Where it is goes to Keep watching as pages read of pages.
 */
@Composable
fun ReaderScreen(r: Screen.Read, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    val chapter = r.chapters[r.index]
    // From Keep watching only the chapter is known: the rest come with the title.
    LaunchedEffect(r) {
        if (!r.partial) return@LaunchedEffect
        val d = try { store.details(r.title) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: return@LaunchedEffect
        val at = d.episodes.indexOfFirst { it.data == chapter.data }.takeIf { it >= 0 } ?: d.episodes.indexOfFirst { it.number != null && it.number == chapter.number }
        if (at >= 0) { r.chapters = d.episodes; r.index = at }
    }
    var pages by remember(chapter.data) { mutableStateOf<List<MangaPage>?>(null) }
    var error by remember(chapter.data) { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(chapter.data, attempt) {
        error = null
        try { pages = store.mangaPages(r.title, chapter); store.opened(r.title, chapter) }
        catch (e: CancellationException) { throw e } catch (t: Throwable) { error = t.message ?: tr("This chapter could not be opened") }
    }
    val opening = remember(r) { r.chapters[r.index].data }
    // A chapter gone back to (Back to): opened at its page and how far down it, not at its start.
    var landing by remember(r) { mutableStateOf<Spot?>(null) }
    val land = landing?.takeIf { it.data == chapter.data }
    val start = land?.page ?: if (chapter.data == opening) (r.startPage - 1).coerceAtLeast(0) else 0
    var at by remember(chapter.data) { mutableIntStateOf(start) }
    // How far down that page (0 to 1), for one taller than the screen: Continue reading comes back to it.
    val startWithin = land?.within ?: if (chapter.data == opening) r.startWithin.coerceIn(0f, 1f) else 0f
    var within by remember(chapter.data) { mutableFloatStateOf(startWithin) }
    fun onAt(page: Int, down: Float) { at = page; within = down }
    var shown by remember { mutableStateOf(true) }
    val next = r.chapters.getOrNull(r.index + 1); val before = r.chapters.getOrNull(r.index - 1)
    fun go(to: Int, spot: Spot? = null) { if (to in r.chapters.indices) { landing = spot; r.index = to; shown = false } }
    // A page or a chapter gone to straight, and where it was read before the first of such jumps: Back to goes there.
    var jump by remember(chapter.data) { mutableStateOf<Spot?>(null) }
    var back by remember(r) { mutableStateOf<Spot?>(null) }
    fun leave() { if (back == null) back = Spot(chapter.data, at, within) }
    fun toPage(p: Int) { if (p == at) return; leave(); jump = Spot(chapter.data, p, 0f); onAt(p, 0f) }
    fun toChapter(i: Int) { if (i == r.index) return; leave(); go(i); shown = true }
    fun goBack() {
        val b = back ?: return
        back = null
        if (b.data == chapter.data) { jump = b; onAt(b.page, b.within) }
        else r.chapters.indexOfFirst { it.data == b.data }.takeIf { it >= 0 }?.let { go(it, b) }
    }
    // The page the bar is held at, before it is let go.
    val held = remember { mutableStateOf<Int?>(null) }
    // Pages read, of pages: the last one finishes the chapter.
    val count = pages?.size ?: 0
    LaunchedEffect(chapter.data, count) { if (count > 0) snapshotFlow { at to within }.collectLatest { (p, w) -> delay(800); store.watched(r.title, chapter, (p + 1).toLong(), count.toLong(), w) } }
    // Left before that moment's wait was over: where it is now, as the chapter or the reader closes.
    DisposableEffect(chapter.data, count) { onDispose { if (count > 0) store.watched(r.title, chapter, (at + 1).toLong(), count.toLong(), within) } }
    // AniList and MyAnimeList: reading as a chapter opens, its number once its last page is reached.
    val told = remember(chapter.data) { mutableStateOf(false) }
    LaunchedEffect(chapter.data, count) {
        val n = chapter.number ?: return@LaunchedEffect
        if (count == 0 || !store.trackers.any) return@LaunchedEffect
        val w = Watch(r.title.name, false, false, null, null, n, emptyMap(), manga = true)
        store.trackers.now(w, "start", 0f)
        snapshotFlow { at }.collect { p -> if (!told.value && p >= count - 1) { told.value = true; store.trackers.owe("m|" + r.title.key + "|" + chapter.data.hashCode(), w, true, 1f) } }
    }
    // Shown on Discord, where it runs beside the app: from when the reader opened, a chapter at a time.
    if (store.platform.tellsDiscord) {
        val since = remember { store.platform.now() }
        DisposableEffect(chapter.data, store.prefs.discord) {
            store.platform.showing(if (store.prefs.discord) reading(r.title, chapter, since) else null)
            onDispose { store.platform.showing(null) }
        }
    }
    DisposableEffect(Unit) { store.platform.fullScreen(true); onDispose { store.platform.fullScreen(false) } }
    // Pictures as files, the ones ahead asked for first.
    val files = remember(chapter.data) { mutableStateMapOf<Int, String>() }
    // Each page's width over its height, once drawn: a page that comes back into sight keeps its room, so the strip
    // doesn't jump under the finger as one scrolls back up.
    val shapes = remember(chapter.data) { mutableStateMapOf<String, Float>() }
    val failed = remember(chapter.data) { mutableStateMapOf<Int, String>() }
    val room = remember(chapter.data) { Semaphore(3) }
    val scope = rememberCoroutineScope()
    fun want(i: Int) {
        val p = pages?.getOrNull(i) ?: return
        if (files.containsKey(i)) return
        failed.remove(i); files[i] = ""
        scope.launch {
            try { val f = room.withPermit { store.mangaImage(r.title, p) }; files[i] = f }
            catch (e: CancellationException) { files.remove(i); throw e } catch (t: Throwable) { files.remove(i); failed[i] = t.message ?: tr("This page could not be loaded") }
        }
    }
    LaunchedEffect(pages, at) { if (pages != null) for (i in at until at + 5) want(i) }
    // As the person chose for this title, else as its kind is read.
    val mode = store.prefs.readingOf[r.title.key] ?: readingFor(store.known(r.title)?.tags.orEmpty(), store.source(r.title.source)?.lang)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.take() }
    val keys = remember { mutableStateOf<((Key) -> Boolean)?>(null) }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus).focusable().onPreviewKeyEvent { k ->
        if (k.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        if (k.isOk) { shown = !shown; true } else keys.value?.invoke(k.key) == true
    }) {
        val list = pages
        when {
            error != null -> Column(Modifier.align(Alignment.Center).padding(32.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                Txt(error!!, type.body.copy(color = Color.White), maxLines = 4)
                Button(tr("Try again"), null, Look.Primary) { attempt++ }
            }
            list == null -> Busy(Modifier.align(Alignment.Center))
            list.isEmpty() -> Txt(tr("This chapter has no pages"), type.body.copy(color = Color.White), Modifier.align(Alignment.Center))
            mode == Reading.Strip -> Strip(list, start, startWithin, jump, files, failed, ::want, next, shapes, ::onAt, keys, { shown = !shown }) { next?.let { go(r.index + 1) } }
            else -> Paged(list, start, startWithin, jump, mode == Reading.Right, files, failed, ::want, next, shapes, ::onAt, keys, { shown = !shown }) { next?.let { go(r.index + 1) } }
        }
        if (shown) {
            Row(Modifier.fillMaxWidth().background(Color(0xCC000000)).clearOfTop().padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                BackKey(nav)
                // The chapter's name opens the list of them, to go to any.
                Row(Modifier.weight(1f, fill = false).pressable(10.dp) {
                    nav.sheet = Sheet(tr("Chapters"), null, r.chapters.mapIndexed { i, c -> c.label to { toChapter(i) } }, r.index)
                }.padding(horizontal = 6.dp, vertical = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f, fill = false)) {
                        Txt(r.title.name, type.label.copy(color = Color.White))
                        Txt(chapter.label, type.small.copy(color = Color.White.copy(alpha = .7f)))
                    }
                    if (r.chapters.size > 1) Icon(Icons.down, 18.dp, Color.White.copy(alpha = .7f))
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                back?.let { b ->
                    val other = b.data != chapter.data
                    val label = r.chapters.firstOrNull { it.data == b.data }?.label
                    Row(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp).pressable(20.dp) { goBack() }
                        .background(Color(0xE6000000), RoundedCornerShape(20.dp)).padding(start = 12.dp, end = 16.dp, top = 9.dp, bottom = 9.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Icon(Icons.back, 16.dp, Ink.pandan)
                        Txt(if (other && label != null) tr("Back to {1}, page {2}", label, b.page + 1) else tr("Back to page {1}", b.page + 1), type.small.copy(color = Color.White))
                    }
                }
                Column(Modifier.fillMaxWidth().background(Color(0xCC000000)).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(2.dp)) {
                    // Dragged or tapped along, it goes to that page; for manga read from the right, it fills from the right.
                    if (count > 1) PageBar(at, count, mode == Reading.Right, held, Modifier.fillMaxWidth().padding(horizontal = 8.dp), ::toPage)
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                PlayerKey(Icons.previous, tr("Chapter before"), 40, if (before != null) Color.White else Color.White.copy(alpha = .3f)) { go(r.index - 1) }
                // Pressed, the pages as a list: a remote's way to go to one.
                Box(Modifier.weight(1f)) {
                    if (count > 0) Txt(tr("Page {1} of {2}", minOf((held.value ?: at) + 1, count), count), type.label.copy(color = Color.White), Modifier.pressable(10.dp) {
                        nav.sheet = Sheet(tr("Go to page"), null, (0 until count).map { p -> tr("Page {1}", p + 1) to { toPage(p) } }, at.coerceAtMost(count - 1))
                    }.padding(horizontal = 6.dp, vertical = 4.dp))
                }
                Box(Modifier.pressable(18.dp) {
                    val all = Reading.entries
                    nav.sheet = Sheet(tr("Pages"), tr("For this title"), all.map { m -> m.label to { store.setPrefs { it.copy(readingOf = it.readingOf + (r.title.key to m)) } } }, all.indexOf(mode))
                }.background(Color.White.copy(alpha = .14f), RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) { Txt(mode.label, type.small.copy(color = Color.White)) }
                PlayerKey(Icons.next, tr("Next chapter"), 40, if (next != null) Color.White else Color.White.copy(alpha = .3f)) { go(r.index + 1) }
                    }
                }
            }
        }
    }
}

/** One under another, as webtoons are read. */
@Composable
private fun Strip(
    pages: List<MangaPage>, start: Int, startWithin: Float, jump: Spot?, files: Map<Int, String>, failed: Map<Int, String>, want: (Int) -> Unit, next: Episode?,
    shapes: MutableMap<String, Float>, onAt: (Int, Float) -> Unit, keys: MutableState<((Key) -> Boolean)?>, onTap: () -> Unit, onNext: () -> Unit,
) {
    val list = rememberLazyListState(start)
    val scope = rememberCoroutineScope()
    // Gone to straight (a page chosen, Back to): its point there across the middle of the screen once it is drawn.
    var moved by remember { mutableStateOf(false) }
    suspend fun within(page: Int, down: Float) {
        if (down <= 0f) return
        withTimeoutOrNull(20_000) { snapshotFlow { files[page]?.takeIf { it.isNotEmpty() }?.let { shapes[it] } }.filterNotNull().first() } ?: return
        withFrameNanos { }
        val l = list.layoutInfo
        val item = l.visibleItemsInfo.firstOrNull { it.index == page } ?: return
        list.scrollBy(down * item.size - (l.viewportEndOffset - l.viewportStartOffset) / 2f)
    }
    LaunchedEffect(jump) {
        val j = jump ?: return@LaunchedEffect
        moved = true
        list.scrollToItem(j.page)
        within(j.page, j.within)
    }
    // The page across the middle of the screen, and how far down it that middle is; nothing is said until the strip
    // has been moved.
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress || moved }.first { it }
        snapshotFlow {
            list.layoutInfo.let { l ->
                val mid = (l.viewportStartOffset + l.viewportEndOffset) / 2
                val item = l.visibleItemsInfo.lastOrNull { it.offset <= mid && it.index < pages.size }
                if (item == null) list.firstVisibleItemIndex.coerceAtMost(pages.lastIndex) to 0f
                else item.index to ((mid - item.offset).toFloat() / item.size.coerceAtLeast(1)).coerceIn(0f, 1f)
            }
        }.collect { (p, w) -> onAt(p, w) }
    }
    // Back where it was left inside its page, once that page is drawn and so as tall as it will be: its point there
    // across the middle of the screen. Not if the strip was moved meanwhile.
    LaunchedEffect(list) {
        if (startWithin <= 0f) return@LaunchedEffect
        withTimeoutOrNull(20_000) { snapshotFlow { files[start]?.takeIf { it.isNotEmpty() }?.let { shapes[it] } }.filterNotNull().first() } ?: return@LaunchedEffect
        if (moved || list.firstVisibleItemIndex != start || list.firstVisibleItemScrollOffset != 0) return@LaunchedEffect
        within(start, startWithin)
    }
    var height by remember { mutableIntStateOf(1000) }
    keys.value = { k ->
        val by = when (k) { Key.DirectionDown, Key.DirectionRight, Key.Spacebar, Key.PageDown -> .8f; Key.DirectionUp, Key.DirectionLeft, Key.PageUp -> -.8f; else -> 0f }
        if (by != 0f) scope.launch { list.animateScrollBy(by * height) }
        by != 0f
    }
    Zoomed(Modifier.fillMaxSize(), onTap) { BoxWithConstraints(Modifier.fillMaxSize()) {
        val column = readingColumn(maxWidth, maxHeight)
        LazyColumn(Modifier.fillMaxSize().onSizeKnown { height = it }, list, horizontalAlignment = Alignment.CenterHorizontally) {
            items(pages.size, key = { it }) { i -> LaunchedEffect(Unit) { want(i) }; PagePicture(files[i], failed[i], true, Modifier.width(column), shapes) { want(i) } }
            item(key = "end") { ChapterEnd(next, onNext) }
        }
    } }
}

/**
 * How wide pages are read: a phone's whole width, but in a wide window a column as a book's or a webtoon's site has
 * it (nine tenths of the window's height, from 600 to 900), so a page isn't blown up to a blur and screens long.
 */
private fun readingColumn(width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp) =
    if (width <= height) width else minOf(width, (height * .9f).coerceIn(600.dp, 900.dp))

/** One at a time; [backwards] for manga read from the right. */
@Composable
private fun Paged(
    pages: List<MangaPage>, start: Int, startWithin: Float, jump: Spot?, backwards: Boolean, files: Map<Int, String>, failed: Map<Int, String>, want: (Int) -> Unit, next: Episode?,
    shapes: MutableMap<String, Float>, onAt: (Int, Float) -> Unit, keys: MutableState<((Key) -> Boolean)?>, onTap: () -> Unit, onNext: () -> Unit,
) {
    val pager = rememberPagerState(start) { pages.size + 1 }
    val scope = rememberCoroutineScope()
    // Each page as wide as the screen: one taller than it scrolls down before the next is turned to.
    val scrolls = remember { mutableStateMapOf<Int, ScrollState>() }
    // How far down a page it is scrolled, 0 to 1 (0 for one that doesn't scroll).
    fun down(s: ScrollState?) = if (s == null || s.maxValue <= 0) 0f else (s.value.toFloat() / s.maxValue).coerceIn(0f, 1f)
    // The first page is where it was left, scrolled down there once it is drawn: what is said waits for that.
    var placed by remember { mutableStateOf(startWithin <= 0f) }
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage.let { p -> if (!placed && p == start) null else p.coerceAtMost(pages.lastIndex) to down(scrolls[p]) } }
            .filterNotNull().drop(if (placed) 1 else 0).collect { (p, w) -> onAt(p, w) }
    }
    // Gone to straight (a page chosen, Back to): turned to at once, scrolled down it as far as it was.
    LaunchedEffect(jump) {
        val j = jump ?: return@LaunchedEffect
        placed = true
        pager.scrollToPage(j.page)
        val s = withTimeoutOrNull(20_000) { snapshotFlow { scrolls[j.page]?.takeIf { it.maxValue in 1 until Int.MAX_VALUE } }.filterNotNull().first() } ?: return@LaunchedEffect
        s.scrollTo((j.within * s.maxValue).toInt())
    }
    fun turn(by: Int) { scope.launch { pager.animateScrollToPage((pager.currentPage + by).coerceIn(0, pages.size)) } }
    var height by remember { mutableIntStateOf(1000) }
    keys.value = { k ->
        val down = when (k) { Key.DirectionDown, Key.Spacebar, Key.PageDown -> 1; Key.DirectionUp, Key.PageUp -> -1; else -> 0 }
        val by = when (k) { Key.DirectionRight -> if (backwards) -1 else 1; Key.DirectionLeft -> if (backwards) 1 else -1; else -> down }
        val scroll = scrolls[pager.currentPage]
        when {
            by == 0 -> {}
            down > 0 && scroll?.canScrollForward == true -> scope.launch { scroll.animateScrollBy(height * .8f) }
            down < 0 && scroll?.canScrollBackward == true -> scope.launch { scroll.animateScrollBy(-height * .8f) }
            else -> turn(by)
        }
        by != 0
    }
    var width by remember { mutableIntStateOf(1) }
    // A window wider than high (a computer's, a tablet on its side) shows each page whole, as a book's; a phone held
    // upright, as wide as it is, scrolling down.
    val wide = width > height
    // Only pages shaped as a book's (half as wide as high, or more): a webtoon's tall one, shown whole, would be a
    // sliver; it is as wide as the window instead, scrolling down. Its shape is known once it was drawn.
    fun wholeAt(i: Int) = wide && (files[i]?.let { shapes[it] } ?: 0f) >= .55f
    // A trackpad's swipe (and its momentum after) or a wheel's turn is one page, not as far as it scrolls: a burst of
    // scrolling turns once, and its tail is let go. Up and down turn too where pages are shown whole.
    val turns = Modifier.pointerInput(wide, backwards) {
        // One gesture: its scrolling, across and down, until it rests a moment.
        var last = 0L; var across = 0f; var down = 0f; var turned = false
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type != PointerEventType.Scroll) continue
                val d = e.changes.fold(Offset.Zero) { a, c -> a + c.scrollDelta }
                val now = e.changes.first().uptimeMillis
                if (now - last > 280) { across = 0f; down = 0f; turned = false }
                last = now
                across += d.x; down += d.y
                val whole = wholeAt(pager.currentPage)
                val sideways = kotlin.math.abs(d.x) > kotlin.math.abs(d.y)
                // Up and down on a tall page are its own scrolling: let through.
                if (!sideways && !whole) continue
                // What is sideways is never the pager's to scroll by itself: a trackpad's stray drift would move it.
                e.changes.forEach { it.consume() }
                if (turned) continue
                // Sideways only when the gesture is that, clearly and far enough: not a scroll down that wobbles at its end.
                if (kotlin.math.abs(across) >= 3f && kotlin.math.abs(across) > 2 * kotlin.math.abs(down)) { turned = true; turn(if ((across > 0) != backwards) 1 else -1) }
                else if (whole && !sideways && kotlin.math.abs(down) >= 1f) { turned = true; turn(if (down > 0) 1 else -1) }
            }
        }
    }
    HorizontalPager(pager, Modifier.fillMaxSize().onSizeChanged { width = it.width; height = it.height }.then(turns), reverseLayout = backwards, key = { it }, beyondViewportPageCount = 1,
        // A fling, however hard, turns one page.
        flingBehavior = androidx.compose.foundation.pager.PagerDefaults.flingBehavior(pager, pagerSnapDistance = androidx.compose.foundation.pager.PagerSnapDistance.atMost(1))) { i ->
        // A page turned as in a book: the one being left lifts at its spine and swings over, the next waits beneath it.
        // Over one another by how far through their turn: the one turning on top, the page read, then the next beneath.
        val shape = files[i]?.let { shapes[it] }
        val turned = Modifier.zIndex(((pager.currentPage - i) + pager.currentPageOffsetFraction).coerceIn(-1f, 1f) + 1f).graphicsLayer {
            val o = ((pager.currentPage - i) + pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
            // Kept where it is: the turn moves it, not the pager.
            translationX = o * size.width * (if (backwards) -1 else 1)
            if (o > 0f) {
                // It turns on its own edge, where the page is shown whole in the middle of a wide window.
                val page = if (wholeAt(i) && shape != null) minOf(size.width, size.height * shape) else readingColumn(size.width.toDp(), size.height.toDp()).toPx()
                val edge = (size.width - page) / 2f / size.width
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (backwards) 1f - edge else edge, .5f)
                rotationY = o * 90f * (if (backwards) 1 else -1)
                // The camera three pages' widths away, however large the page: the same turn on a phone and a computer.
                cameraDistance = 3f * page / cameraPixels(density)
            }
        }.drawWithContent {
            drawContent()
            val o = ((pager.currentPage - i) + pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
            // Shade: the turning page darkens as it goes over, the one beneath comes out of its shadow.
            val shade = if (o > 0f) o * .45f else -o * .55f
            if (shade > 0.01f) drawRect(Color.Black.copy(alpha = shade))
        }
        if (i == pages.size) Box(turned.fillMaxSize().background(Color.Black), Alignment.Center) { ChapterEnd(next, onNext) }
        else {
            LaunchedEffect(Unit) { want(i) }
            // The sides turn the page, the middle shows what is over it.
            Zoomed(turned.fillMaxSize().background(Color.Black), { x -> when { x < width / 3f -> turn(if (backwards) 1 else -1); x > width * 2 / 3f -> turn(if (backwards) -1 else 1); else -> onTap() } }) {
                if (wholeAt(i)) { if (i == start) LaunchedEffect(Unit) { placed = true }; PagePicture(files[i], failed[i], false, Modifier.fillMaxSize(), shapes, fit = true) { want(i) } }
                else {
                    val scroll = rememberScrollState()
                    DisposableEffect(i) { scrolls[i] = scroll; onDispose { scrolls.remove(i) } }
                    if (i == start && !placed) LaunchedEffect(scroll) {
                        withTimeoutOrNull(20_000) { snapshotFlow { scroll.maxValue.takeIf { it in 1 until Int.MAX_VALUE } }.filterNotNull().first() }
                        if (scroll.value == 0 && scroll.maxValue in 1 until Int.MAX_VALUE) scroll.scrollTo((startWithin * scroll.maxValue).toInt())
                        placed = true
                    }
                    // Its own size, known as it is laid out: not the window's, which is told a moment later.
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val column = readingColumn(maxWidth, maxHeight); val tall = maxHeight
                        Column(Modifier.fillMaxSize().verticalScroll(scroll), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            PagePicture(files[i], failed[i], false, Modifier.width(column).heightIn(min = tall), shapes) { want(i) }
                        }
                    }
                }
            }
        }
    }
}

/** A chapter's page, and how far down it (0 to 1): where it is gone to, or was left. */
private class Spot(val data: String, val page: Int, val within: Float)

/**
 * The pages along a line, the one read marked: a tap or a drag goes to one, when it is let go; while it is held,
 * [held] is the one under the finger.
 */
@Composable
private fun PageBar(at: Int, count: Int, backwards: Boolean, held: MutableState<Int?>, modifier: Modifier, go: (Int) -> Unit) {
    val toGo by rememberUpdatedState(go)
    fun page(x: Float, w: Int): Int {
        val f = (x / w.coerceAtLeast(1)).coerceIn(0f, 1f)
        return ((if (backwards) 1f - f else f) * (count - 1) + .5f).toInt().coerceIn(0, count - 1)
    }
    val fill = Ink.pandan
    Box(modifier.height(32.dp)
        .pointerInput(count, backwards) { detectTapGestures { toGo(page(it.x, size.width)) } }
        .pointerInput(count, backwards) {
            detectHorizontalDragGestures(onDragEnd = { held.value?.let { toGo(it) }; held.value = null }, onDragCancel = { held.value = null }) { c, _ ->
                c.consume(); held.value = page(c.position.x, size.width)
            }
        }
        .drawBehind {
            val h = 4.dp.toPx(); val y = (size.height - h) / 2; val r = CornerRadius(h / 2); val w = size.width
            val f = (held.value ?: at).coerceIn(0, count - 1).toFloat() / (count - 1).coerceAtLeast(1)
            val x = w * (if (backwards) 1f - f else f)
            drawRoundRect(Color(0x40FFFFFF), Offset(0f, y), Size(w, h), r)
            if (backwards) drawRoundRect(fill, Offset(x, y), Size(w - x, h), r) else drawRoundRect(fill, Offset(0f, y), Size(x, h), r)
            drawCircle(Color.White, (if (held.value != null) 9 else 7).dp.toPx(), Offset(x, size.height / 2))
        })
}

/** Pinched larger, moved about, a double tap back; a plain tap is [onTap]'s, with where it was across. */
@Composable
private fun Zoomed(modifier: Modifier, onTap: (Float) -> Unit, content: @Composable () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val state = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 4f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Box(modifier
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { scale = if (scale > 1f) 1f else 2f; offset = Offset.Zero }) { onTap(it.x) } }
        .transformable(state, lockRotationOnZoomPan = true, canPan = { scale > 1f })
        .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }) { content() }
}
@Composable
private fun Zoomed(modifier: Modifier, onTap: () -> Unit, content: @Composable () -> Unit) = Zoomed(modifier, { _: Float -> onTap() }, content)

@Composable
private fun PagePicture(file: String?, failed: String?, strip: Boolean, modifier: Modifier, shapes: MutableMap<String, Float>?, fit: Boolean = false, again: () -> Unit) {
    val type = LocalType.current
    val context = LocalPlatformContext.current
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val w = with(density) { maxWidth.toPx().toInt().coerceAtLeast(1) }
        val known = file?.let { shapes?.get(it) }
        val tall = if (strip) (if (known != null) maxWidth / known else maxWidth * 1.4f) else with(density) { if (constraints.hasBoundedHeight) maxHeight else constraints.minHeight.toDp() }
        when {
            failed != null -> Column(Modifier.fillMaxWidth().height(if (strip) 320.dp else tall).padding(24.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Txt(failed, type.small.copy(color = Color.White), maxLines = 3); Button(tr("Try again"), null, Look.Plain) { again() }
            }
            file.isNullOrEmpty() -> Box(Modifier.fillMaxWidth().height(tall), Alignment.Center) { Busy() }
            else -> {
                // A webtoon's page may be very long: never more than six widths tall, so it can be drawn.
                val request = remember(file, w) { ImageRequest.Builder(context).data("file://$file").size(w, w * 6).scale(Scale.FIT).build() }
                // Its room is kept until it is drawn: a strip of pages with none would seem read to its end.
                var drawn by remember(file) { mutableStateOf(false) }
                AsyncImage(request, null, if (fit) Modifier.fillMaxSize() else Modifier.fillMaxWidth().then(if (known != null && strip) Modifier.height(tall) else if (drawn) Modifier else Modifier.height(tall)),
                    contentScale = if (fit) ContentScale.Fit else ContentScale.FillWidth, onError = { drawn = true }, onSuccess = { got ->
                        drawn = true
                        val size = got.painter.intrinsicSize
                        if (shapes != null && size.width > 0f && size.height > 0f) shapes[file] = size.width / size.height
                    })
            }
        }
    }
}

@Composable
private fun ChapterEnd(next: Episode?, onNext: () -> Unit) {
    val type = LocalType.current
    Column(Modifier.fillMaxWidth().padding(vertical = 60.dp, horizontal = 24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        Txt(tr("End of the chapter"), type.row.copy(color = Color.White))
        if (next != null) Button(tr("Next: {1}", next.label), Icons.next, Look.Primary) { onNext() }
        else Txt(tr("That's the last chapter there is"), type.body.copy(color = Color.White.copy(alpha = .7f)))
    }
}

private fun Modifier.onSizeKnown(wide: Boolean = false, got: (Int) -> Unit) = onSizeChanged { got(if (wide) it.width else it.height) }
