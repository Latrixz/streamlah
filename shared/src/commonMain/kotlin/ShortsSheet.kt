package com.streamlah

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Swipe's episodes of a title gone into (as the short-drama apps have them): on a phone a sheet from below, the video, playing on,
 * shrinking into the space above it; pulled up over the whole video (a long title), the video waits paused under it and plays on as
 * it comes down. On a TV or a computer a panel at the right, the video beside it. The player reads [open] and [top] to place the video.
 */
@Stable class EpisodeSheet {
    var open by mutableStateOf(false)
    /** Its top, in pixels from the screen's top, on a phone: where it is, as it opens, is dragged and closes. */
    var top by mutableFloatStateOf(Float.NaN)
    /** Where it rests half open: the video fits above this, and stays there as the sheet goes on up over it. */
    var half by mutableFloatStateOf(Float.NaN)
    /** Pulled all the way up, over the video. */
    var full by mutableStateOf(false)
    /** The video was paused by its being pulled up: it plays on as the sheet comes down, not otherwise. */
    var paused = false
    /** Asked to close: it goes down first. */
    var closing by mutableIntStateOf(0)
    fun close() { if (open) closing++ }
    fun shut() { open = false; full = false; top = Float.NaN; half = Float.NaN; closing = 0 }
}

/** The sheet's width as a panel at the right of a wide screen. */
val SHEET_WIDE = 380.dp

/**
 * Where a tall video in Swipe ends (its foot), the bar in the room below it: where the screen has that much more room than it.
 * The video sits in the middle of the screen's height where the black under it holds the bar (a tall phone: Cruezxsp's 20.5:9 found it
 * high with the bar centred along with it); else as near the middle as leaves the bar its room below ([feedTop]).
 */
fun flushTop(w: Float, h: Float, ratio: Float, room: Float, middle: Boolean = false): Float? = feedTop(w, h, ratio, room, middle)?.let { it + w / ratio }

/** How far below the screen's top that video begins: half the spare height, or less, as the bar needs [room] under it. Null: no room, it fills the screen.
 *  [middle]: never lifted for the bar, which goes over its foot where it doesn't fit under it (everything over Shorts hidden by itself: with no bar there it looked lopsided). */
fun feedTop(w: Float, h: Float, ratio: Float, room: Float, middle: Boolean = false): Float? {
    if (w <= 0f || h <= w || ratio !in .3f..0.95f) return null
    val spare = h - w / ratio
    if (spare < room || middle && spare / 2 < room) return null
    return minOf(spare / 2, spare - room)
}

/**
 * The box such a video is drawn in, from its top down to its foot; the whole screen where it doesn't sit so. Its place is found as it
 * is laid out, by the size it has then: by the size told a frame before, a phone's floating window (Android) had the video first by
 * the whole screen's, cut short at the window's foot, and its picture could stay that small in the window's corner (Du5ht, Discord).
 */
fun Modifier.feedArea(ratio: Float, room: Float, middle: Boolean = false): Modifier = fillMaxSize().layout { m, c ->
    val w = c.maxWidth; val h = c.maxHeight
    val top = feedTop(w.toFloat(), h.toFloat(), ratio, room, middle)
    val p = m.measure(if (top == null) c else androidx.compose.ui.unit.Constraints.fixed(w, (w / ratio).roundToInt()))
    layout(w, h) { p.place(0, top?.roundToInt() ?: 0) }
}

/** The room below such a video for the line of time and the bar, the phone's own bar beneath them. */
@Composable
fun feedRoom(): Float { val d = LocalDensity.current; val screenEdges = screenEdges; return with(d) { FEED_FOOT.toPx() + screenEdges.getBottom(this) } }

/** The corners of that video rounded off (the top ones too where it is lower than the top): black over its own corners, so whatever draws the video. */
@Composable
fun RoundedFoot(bottom: Dp, ratio: Float, modifier: Modifier = Modifier) {
    val r = 18.dp
    Canvas(modifier.fillMaxSize()) {
        val k = r.toPx(); val w = size.width; val b = bottom.toPx(); val t = b - w / ratio
        drawPath(Path().apply { moveTo(0f, b - k); lineTo(0f, b); lineTo(k, b); arcTo(Rect(0f, b - 2 * k, 2 * k, b), 90f, 90f, false); close() }, Color.Black)
        drawPath(Path().apply { moveTo(w, b - k); lineTo(w, b); lineTo(w - k, b); arcTo(Rect(w - 2 * k, b - 2 * k, w, b), 90f, -90f, false); close() }, Color.Black)
        if (t >= k) {
            drawPath(Path().apply { moveTo(0f, t + k); lineTo(0f, t); lineTo(k, t); arcTo(Rect(0f, t, 2 * k, t + 2 * k), 270f, -90f, false); close() }, Color.Black)
            drawPath(Path().apply { moveTo(w, t + k); lineTo(w, t); lineTo(w - k, t); arcTo(Rect(w - 2 * k, t, w, t + 2 * k), 270f, 90f, false); close() }, Color.Black)
        }
    }
}

@Composable
fun EpisodeSheetView(
    sheet: EpisodeSheet, title: Title, details: Details?, episodes: List<Episode>, index: Int, wide: Boolean,
    onPick: (Int) -> Unit, /** Its page, where it can be opened from here (not a TV's). */ onTitle: (() -> Unit)?, onFull: (Boolean) -> Unit,
) {
    val store = LocalStore.current; val type = LocalType.current; val density = LocalDensity.current
    val still = store.light
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(1) }
    val first = remember { FocusRequester() }
    // A remote or keys: the focus on the episode playing as it opens.
    LaunchedEffect(Unit) { if (!store.platform.hasTouch) { kotlinx.coroutines.delay(60); runCatching { first.requestFocus() } } }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    // A remote's arrows and a keyboard's move through it, wherever the system wouldn't by itself.
    val arrows = Modifier.onKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) false else when (e.key) {
            Key.DirectionUp -> focus.moveFocus(FocusDirection.Up); Key.DirectionDown -> focus.moveFocus(FocusDirection.Down)
            Key.DirectionLeft -> focus.moveFocus(FocusDirection.Left); Key.DirectionRight -> focus.moveFocus(FocusDirection.Right)
            else -> false
        }
    }
    val content: @Composable ColumnScope.() -> Unit = {
        // The title (its page a press away), and how many episodes it has.
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).then(if (onTitle != null) Modifier.pressable(12.dp, onClick = onTitle) else Modifier).padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Poster(title, 38.dp, 54.dp, radius = 6.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt(title.name, type.label.copy(color = Ink.ivory), Modifier.weight(1f, fill = false), 2)
                    if (onTitle != null) Icon(Icons.forward, 16.dp, Ink.ivory)
                }
                Txt(listOfNotNull(if (details?.ended == true) tr("Ended") else null, counted(episodes.size, "episode")).joinToString("  ·  "), type.small.copy(color = Ink.mute), maxLines = 1)
            }
        }
        SlidingChoice(listOf(tr("About"), tr("Episodes")), tab, Modifier.padding(start = 16.dp, top = 10.dp, bottom = 6.dp)) { tab = it }
        if (tab == 0) Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
            // The source's words for its kinds, in the app's language where they are known ([said]).
            val tags = saidAll(details?.tags.orEmpty().take(8))
            if (tags.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (t in tags) Txt(t, type.small.copy(color = Ink.ivory), Modifier.background(Ink.raised, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp), 1)
            }
            // Its whole story: the tab scrolls; its words can be chosen and copied.
            details?.plot?.takeIf { it.isNotBlank() }?.let { Copyable { Txt(remember(it) { story(it) }, type.body.copy(color = Ink.ivory.copy(alpha = .85f)), maxLines = Int.MAX_VALUE) } }
        } else {
            // Thirty at a time, numbered by their place in the title (a source's own numbers can be off), the one playing's first.
            val pages = remember(episodes) { pagesOf(episodes.indices.toList(), 30) }
            var page by remember(pages) { mutableIntStateOf(pages.indexOfFirst { index in it }.coerceAtLeast(0)) }
            if (pages.size > 1) { val row = rememberLazyListState(page); LazyRow(Modifier.padding(top = 4.dp).focusGroup(), row, PaddingValues(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(pages.size) { i -> Chip("${pages[i].first() + 1}–${pages[i].last() + 1}", i == page) { page = i } }
            } }
            val marks = store.marks(title)
            val grid = rememberLazyGridState()
            LaunchedEffect(page) { grid.scrollToItem((pages[page].indexOf(index)).coerceAtLeast(0)) }
            LazyVerticalGrid(GridCells.Fixed(if (wide) 5 else 6), Modifier.weight(1f).fillMaxWidth().focusGroup(), grid, PaddingValues(16.dp, 8.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(pages[page].size, { pages[page][it] }) { k ->
                    val i = pages[page][k]; val now = i == index; val seen = !now && (marks[episodes[i].id] ?: 0f) >= 1f
                    val shape = RoundedCornerShape(10.dp)
                    Box(Modifier.then(if (now || (k == 0 && index !in pages[page])) Modifier.focusRequester(first) else Modifier).height(44.dp).pressable(10.dp, inside = shape) { onPick(i) }
                        .background(if (now) Ink.pandan.copy(alpha = .16f) else Ink.raised, shape).then(if (now) Modifier.border(1.5.dp, Ink.pandan, shape) else Modifier)
                        .semantics { contentDescription = tr("Episode {1}", i + 1) }, Alignment.Center) {
                        Txt("${i + 1}", type.label.copy(color = if (now) Ink.pandan else if (seen) Ink.mute.copy(alpha = .7f) else Ink.ivory), maxLines = 1)
                        // The one playing: a little sign of it at its corner.
                        if (now) Row(Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 6.dp).height(8.dp), Arrangement.spacedBy(1.5.dp), Alignment.Bottom) {
                            for (f in listOf(.6f, 1f, .75f)) Box(Modifier.width(2.dp).fillMaxHeight(f).background(Ink.pandan, RoundedCornerShape(1.dp)))
                        }
                    }
                }
            }
        }
        // My list, as the bookmark keeps it.
        val kept = store.isSaved(title)
        Box(Modifier.fillMaxWidth().background(if (Ink.glass) Color.Transparent else Ink.base).padding(horizontal = 16.dp, vertical = 10.dp).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)), Alignment.Center) {
            Button(if (kept) tr("In my list") else tr("My list"), Icons.bookmark, if (kept) Look.Plain else Look.Primary, Modifier.widthIn(min = 180.dp)) { store.toggleSaved(title) }
        }
    }

    if (wide) {
        // A panel at the right, sliding in; the video has the rest.
        var x by remember { mutableFloatStateOf(if (still) 0f else 1f) }
        LaunchedEffect(Unit) { if (!still) animate(1f, 0f, animationSpec = tween(260)) { v, _ -> x = v } }
        LaunchedEffect(sheet.closing) { if (sheet.closing > 0) { if (!still) animate(x, 1f, animationSpec = tween(220)) { v, _ -> x = v }; sheet.shut() } }
        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
        Box(Modifier.fillMaxSize(), Alignment.CenterEnd) {
            Column(arrows.fillMaxHeight().width(SHEET_WIDE).offset { IntOffset(((if (rtl) -x else x) * SHEET_WIDE.toPx()).roundToInt(), 0) }.thickPane(androidx.compose.ui.graphics.RectangleShape, Ink.base).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)).padding(top = 12.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.End) {
                    Box(Modifier.pressable(18.dp) { sheet.close() }.size(36.dp).semantics { contentDescription = tr("Close") }, Alignment.Center) { Icon(Icons.close, 18.dp, Ink.ivory) }
                }
                content()
            }
        }
        return
    }

    // A phone: a sheet from below. Its places: half open (the video above it), full (over the video, just under the status bar), and shut.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = with(density) { maxHeight.toPx() }
        val roof = with(density) { WindowInsets.safeDrawing.getTop(this) + 4.dp.toPx() }
        val half = h * .42f
        LaunchedEffect(half) { sheet.half = half }
        fun go(to: Float, then: () -> Unit = {}) = scope.launch {
            val from = if (sheet.top.isNaN()) h else sheet.top
            if (still) sheet.top = to else animate(from, to, animationSpec = tween(280)) { v, _ -> sheet.top = v }
            then()
        }
        LaunchedEffect(Unit) { if (sheet.top.isNaN()) { sheet.top = h; go(half) } }
        LaunchedEffect(sheet.closing) { if (sheet.closing > 0) go(h) { sheet.shut() } }
        // Let go: to the nearest place, or where it was flicked.
        fun settle(v: Float) {
            val t = sheet.top
            val to = when {
                v < -900f -> if (t > half + 1f) half else roof
                v > 900f -> if (t < half - 1f) half else h
                else -> listOf(roof, half, h).minBy { abs(it - t) }
            }
            if (to == h) go(h) { sheet.shut() } else go(to)
        }
        // Over the video, its being pulled up pauses it; down again, it plays on.
        LaunchedEffect(Unit) { snapshotFlow { !sheet.top.isNaN() && sheet.top <= roof + 2f }.distinctUntilChanged().collect { sheet.full = it; onFull(it) } }
        // The grid scrolled up first draws the sheet up, and drawn down at its top takes the sheet down.
        val nested = remember(roof, h) { object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val dy = available.y; val t = sheet.top
                if (dy < 0 && t > roof) { val n = maxOf(roof, t + dy); sheet.top = n; return Offset(0f, n - t) }
                return Offset.Zero
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val dy = available.y
                if (dy > 0 && source == NestedScrollSource.UserInput) { sheet.top = minOf(h, sheet.top + dy); return Offset(0f, dy) }
                return Offset.Zero
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                val t = sheet.top
                if (abs(t - roof) > 1f && abs(t - half) > 1f) { settle(available.y); return available }
                return Velocity.Zero
            }
        } }
        val top = if (sheet.top.isNaN()) h else sheet.top
        // Above it, the video: a tap there closes it, and a drag there doesn't go along the episodes beneath.
        Box(Modifier.fillMaxWidth().height(with(density) { top.toDp() }).pointerInput(Unit) { detectTapGestures { sheet.close() } }.pointerInput(Unit) { detectDragGestures { c, _ -> c.consume() } })
        val drag = rememberDraggableState { d -> sheet.top = (sheet.top + d).coerceIn(roof, h) }
        Column(arrows.offset { IntOffset(0, top.roundToInt()) }.fillMaxWidth().height(with(density) { (h - top).coerceAtLeast(0f).toDp() })
            .thickPane(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp), Ink.base).nestedScroll(nested)) {
            // Its handle and head: dragged, the sheet goes with the finger.
            Box(Modifier.fillMaxWidth().draggable(drag, Orientation.Vertical, onDragStopped = { v -> settle(v) }).padding(top = 8.dp, bottom = 4.dp)) {
                Box(Modifier.align(Alignment.TopCenter).size(36.dp, 4.dp).background(Ink.line, RoundedCornerShape(2.dp)))
                Box(Modifier.align(Alignment.TopStart).padding(start = 8.dp).pressable(18.dp) { sheet.close() }.size(36.dp).semantics { contentDescription = tr("Close") }, Alignment.Center) {
                    Icon(Icons.down, 20.dp, Ink.ivory)
                }
                Spacer(Modifier.height(36.dp))
            }
            content()
        }
    }
}


/** The room a video leaves below it at the least, for the line of time along its foot and the bar (and the phone's own bar beneath). */
val FEED_FOOT = 88.dp
