package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/*
 * A row arranged as a television's home is (Home's Live TV row, the Library's planner): held, the one held lifts; it goes where it is
 * dragged (held and dragged in one go, as on a phone; while arranging, any of them at once), or where the arrows beside it or a remote's
 * Left and Right take it; OK, Back or Done keeps the order. Every row of this kind arranges so (CLAUDE.md).
 */

/** The arranging of a row of things known by their keys ([keys], as the row is now); [save] keeps the order arranged. */
@Stable
class RowArranging internal constructor(private val along: LazyListState, private val scope: CoroutineScope) {
    internal var keys: () -> List<String> = { emptyList() }
    internal var save: (List<String>) -> Unit = {}
    internal var haptic: HapticFeedback? = null
    /** The space each takes along the row, its own and the gap after it. */
    internal var gap = 0f
    /** The one held, being arranged. */
    var moving by mutableStateOf<String?>(null)
    /** The row's order as it is arranged, while [moving]. */
    var order by mutableStateOf<List<String>>(emptyList())
    val held = FocusRequester()
    internal var dragKey by mutableStateOf<String?>(null)
    var dragging by mutableStateOf(false); private set
    /** How far the one dragged is drawn from its place, along the screen. */
    internal var dragDx by mutableFloatStateOf(0f)
    private var settling: Job? = null
    internal var pushing by mutableStateOf(false)
    /** A mouse takes one and drags it at once, without holding it first, and it is put where it is let go (a row of a page of its own, not one a mouse drags along). */
    internal var grabs = false
    /** Left and right are the other way round where the page reads from the right. */
    internal val ahead get() = if (Lang.rtl) -1 else 1

    /** [row] in the order arranged, while one is held; as it is, otherwise. */
    fun <T> shown(row: List<T>, key: (T) -> String): List<T> = if (moving == null) row else row.associateBy(key).let { by -> order.mapNotNull { by[it] } }
    fun done() { if (moving != null) { save(order); moving = null } }
    fun hold(k: String) { if (moving == null) order = keys(); moving = k }
    /** The one held a place along ([by]), the row going along to keep it in view. */
    fun step(by: Int) {
        val k = moving ?: return; val l = order.toMutableList(); val i = l.indexOf(k); val j = (i + by).coerceIn(0, l.lastIndex)
        if (i == j) return
        l.removeAt(i); l.add(j, k); order = l
        scope.launch { val seen = along.layoutInfo.visibleItemsInfo; if (seen.none { it.index == j } || j <= (seen.firstOrNull()?.index ?: 0) || j >= (seen.lastOrNull()?.index ?: 0)) along.animateScrollToItem((j - 1).coerceAtLeast(0)) }
    }
    /** [k] out of the row while it is arranged (taken off, removed): the next is held in its place, or none is left. */
    fun without(k: String) {
        val i = order.indexOf(k); order = order - k
        moving = if (order.isEmpty()) null else order[i.coerceIn(0, order.lastIndex)]
    }
    private fun dragStep(by: Int) {
        val k = dragKey ?: return; val i = order.indexOf(k); val j = i + by
        if (i < 0 || j !in order.indices) return
        // The row keeps its place by its first item: when that is the one moving, it is held where it was.
        val fi = along.firstVisibleItemIndex; val fo = along.firstVisibleItemScrollOffset
        if (i == fi || j == fi) along.requestScrollToItem(fi, fo)
        order = order.toMutableList().also { l -> l.removeAt(i); l.add(j, k) }
        dragDx -= by * gap * ahead
        // Each place passed is felt, a light tick.
        haptic?.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
    /** Into each place it is more than half over. */
    internal fun follow() {
        while (dragDx * ahead > gap / 2 && order.indexOf(dragKey) < order.lastIndex) dragStep(1)
        while (dragDx * ahead < -gap / 2 && order.indexOf(dragKey) > 0) dragStep(-1)
    }
    internal fun dragStart(k: String) { settling?.cancel(); moving = k; dragKey = k; dragDx = 0f; dragging = true }
    internal fun dragEnd() {
        if (!dragging) return
        dragging = false; pushing = false; val rest = dragDx
        settling = scope.launch {
            try { androidx.compose.animation.core.animate(rest, 0f, animationSpec = androidx.compose.animation.core.spring(.8f, androidx.compose.animation.core.Spring.StiffnessMedium)) { v, _ -> dragDx = v } }
            finally { if (!dragging) { dragKey = null; dragDx = 0f } }
        }
    }
    /** How fast the row is to go along under it, in places a second: only while it is at an end, and there is more that way;
     *  slowly at the zone's start, faster the further in (eased, so it doesn't leap), never more than about three places a second. */
    internal fun edge(): Float {
        val info = along.layoutInfo
        val it = info.visibleItemsInfo.firstOrNull { it.key == dragKey } ?: return 0f
        // Where it is drawn, along the row (from its start, whichever side that is).
        val at = it.offset + dragDx * ahead; val zone = gap * .6f; val most = gap * 3f
        fun eased(depth: Float) = depth.coerceIn(.12f, 1f).let { d -> d * d }
        return when {
            at < info.viewportStartOffset + zone && along.canScrollBackward -> -most * eased(1 - (at - info.viewportStartOffset) / zone)
            at + it.size > info.viewportEndOffset - zone && along.canScrollForward -> most * eased(1 - (info.viewportEndOffset - at - it.size) / zone)
            else -> 0f
        }
    }
    internal suspend fun push() {
        // By the time between frames, so a 120 Hz phone goes as fast as a 60 Hz one.
        var last = withFrameNanos { it }
        while (pushing && dragging) {
            val now = withFrameNanos { it }; val dt = ((now - last) / 1e9f).coerceAtMost(.05f); last = now
            // Slowest, it is under a pixel a frame: the row takes it in on the next, so nothing gone along isn't an end.
            val went = along.scrollBy((edge().takeIf { it != 0f } ?: break) * dt)
            // The row went along under it: it stays under the pointer, and takes the places it now passes.
            dragDx += went * ahead; follow()
        }
        pushing = false
    }
}

/** A row ([along]) to arrange, each [width] wide with [space] between; [keys] its order now, [save] keeps the one arranged. */
@Composable
fun rememberRowArranging(along: LazyListState, width: Dp, space: Dp, keys: () -> List<String>, grabs: Boolean = false, save: (List<String>) -> Unit): RowArranging {
    val scope = rememberCoroutineScope()
    val a = remember(along) { RowArranging(along, scope) }
    a.grabs = grabs; a.keys = keys; a.save = save; a.haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    a.gap = with(androidx.compose.ui.platform.LocalDensity.current) { (width + space).toPx() }
    LocalStore.current.platform.BackHandler(a.moving != null) { a.done() }
    // Left mid-way (another page, another tab): what was arranged stays.
    DisposableEffect(a) { onDispose { a.done() } }
    LaunchedEffect(a.moving) { if (a.moving != null) runCatching { a.held.requestFocus() } }
    LaunchedEffect(a.pushing) { a.push() }
    return a
}

/**
 * Item [key] of a row being arranged ([a]): it lifts while held, follows the pointer while dragged (the others gliding out of its way),
 * takes a remote's Left and Right while held; held and dragged in one go, the finger that held it carries it on rather than the row
 * scrolling under it. [restart]: what the gesture starts again for (the row as it is).
 */
@Composable
fun LazyItemScope.arranged(a: RowArranging, key: String, restart: Any?): Modifier {
    val me = key == a.moving
    val lift by androidx.compose.animation.core.animateFloatAsState(if (me) 1.1f else 1f)
    val carried = key == a.dragKey
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    return Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = if (carried) null else androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow))
        .zIndex(if (carried) 2f else if (me) 1f else 0f)
        .graphicsLayer { scaleX = lift; scaleY = lift; translationX = if (carried) a.dragDx else 0f }
        .then(if (!me) Modifier else Modifier.focusRequester(a.held)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent e.key == Key.DirectionLeft || e.key == Key.DirectionRight || e.key == Key.Enter || e.key == Key.DirectionCenter
                when (e.key) { Key.DirectionLeft -> { a.step(-a.ahead); true }; Key.DirectionRight -> { a.step(a.ahead); true }; Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Escape -> { a.done(); true }; else -> false }
            })
        // Held and dragged in one go, as a television's home is on a phone: the finger that held it carries it on, rather than the row
        // scrolling under it. While arranging, any of them is dragged at once: one after another, without holding each.
        .pointerInput(key, restart) { awaitEachGesture {
            // Seen before the item's own press (Initial): after a hold that one keeps every touch to itself until the finger lifts.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val slop = viewConfiguration.touchSlop
            // Held now: this finger carries it, whichever way it goes, and the page doesn't scroll under it.
            var heldNow = false
            // Grabbed with a mouse: taken at once as it moves along, let go where it is.
            var grabbed = false
            if (a.moving == null && a.grabs && down.type == androidx.compose.ui.input.pointer.PointerType.Mouse) {
                while (true) {
                    val ch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (!ch.pressed) return@awaitEachGesture
                    val d = ch.position - down.position
                    // Taken here, so the row doesn't start going along under it.
                    if (abs(d.x) > slop) { ch.consume(); break }
                    if (abs(d.y) > slop) return@awaitEachGesture
                }
                a.hold(key); heldNow = true; grabbed = true
            }
            else if (a.moving == null) {
                // Not held long enough (lifted, or moved: the row scrolls as ever): not an arranging.
                var gone = false
                withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (!gone) { val ch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                        gone = ch == null || !ch.pressed || (ch.position - down.position).getDistance() > slop }
                }
                if (gone) return@awaitEachGesture
                a.hold(key); heldNow = true; haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            var started = false
            // Cut off (the row changed under it, the page went): it still settles into its place, never left where the finger was.
            try {
                while (true) {
                    val ch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) { if (heldNow) ch.consume(); break }
                    if (!started) {
                        val d = ch.position - down.position
                        if (abs(d.x) > slop) { started = true; a.dragStart(key); a.dragDx += d.x; a.follow() }
                        // Up or down first, when it wasn't just held: the page scrolls, or it is a tap.
                        else if (!heldNow && abs(d.y) > slop) break
                    } else { a.dragDx += ch.position.x - ch.previousPosition.x; a.follow(); if (!a.pushing && a.edge() != 0f) a.pushing = true }
                    if (started || heldNow) ch.consume()
                }
            } finally { if (started) a.dragEnd(); if (grabbed) a.done() }
        } }
}

/** Over the one held ([key]) while it isn't dragged: the arrows that move it, beside it as a television's home has them. [y]: how far up from its middle. */
@Composable
fun BoxScope.ArrangeArrows(a: RowArranging, key: String, y: Dp = 0.dp) {
    if (key != a.moving || a.dragging) return
    @Composable fun Side(icon: androidx.compose.ui.graphics.vector.ImageVector, at: Alignment, by: Int, x: Dp) =
        androidx.compose.foundation.layout.Box(Modifier.align(at).offset(x = x, y = y).zIndex(3f).pressable(15.dp) { a.step(by) }.size(30.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(icon, 15.dp, Ink.on) }
    if (a.order.indexOf(key) > 0) Side(Icons.back, Alignment.CenterStart, -1, (-6).dp)
    if (a.order.indexOf(key) < a.order.lastIndex) Side(Icons.forward, Alignment.CenterEnd, 1, 6.dp)
}

/*
 * A grid arranged as the row is: held, it lifts; dragged anywhere, up, down or along, it takes the place it is over, the others
 * gliding out of its way, and the page goes up or down under it at its top and bottom; a remote's Left and Right move it a place,
 * Up and Down a line. Its cells are all alike ([pitch], one cell and the gap beside it, and each line as tall as the one held).
 */

/** The arranging of a grid of [columns] across, of things known by their keys ([keys], as it is now); [save] keeps the order arranged. */
@Stable
class GridArranging internal constructor(private val grid: androidx.compose.foundation.lazy.grid.LazyGridState, private val scope: CoroutineScope) {
    internal var keys: () -> List<String> = { emptyList() }
    internal var save: (List<String>) -> Unit = {}
    internal var haptic: HapticFeedback? = null
    internal var columns = 1
    /** A cell and the gap beside it, across; a line and the gap under it, down (from the one held). */
    internal var pitch = 0f; internal var gapDown = 0f; private var lineDown = 0f
    var moving by mutableStateOf<String?>(null)
    var order by mutableStateOf<List<String>>(emptyList())
    val held = FocusRequester()
    internal var dragKey by mutableStateOf<String?>(null)
    var dragging by mutableStateOf(false); private set
    /** How far the one dragged is drawn from its place, on the screen. */
    internal var dragAt by mutableStateOf(androidx.compose.ui.geometry.Offset.Zero)
    private var settling: Job? = null
    internal var pushing by mutableStateOf(false)
    internal val ahead get() = if (Lang.rtl) -1 else 1

    fun <T> shown(all: List<T>, key: (T) -> String): List<T> = if (moving == null) all else all.associateBy(key).let { by -> order.mapNotNull { by[it] } }
    fun done() { if (moving != null) { save(order); moving = null } }
    fun hold(k: String) { if (moving == null) order = keys(); moving = k }
    /** The one held [by] places (a line is [columns]), the page going to keep it in view. */
    fun step(by: Int) {
        val k = moving ?: return; val l = order.toMutableList(); val i = l.indexOf(k); val j = (i + by).coerceIn(0, l.lastIndex)
        if (i == j) return
        // As [follow]: the grid keeps its place by its first item, so one moved to the top went above it, out of sight.
        val fi = grid.firstVisibleItemIndex; if (i == fi || j == fi) grid.requestScrollToItem(fi, grid.firstVisibleItemScrollOffset)
        l.removeAt(i); l.add(j, k); order = l
        // Once it is laid out so: scrolled sooner, it holds on to the old first one again.
        scope.launch { withFrameNanos { }; val seen = grid.layoutInfo.visibleItemsInfo; if (seen.none { it.index == j } || j < (seen.firstOrNull()?.index ?: 0) + columns || j > (seen.lastOrNull()?.index ?: 0) - columns) grid.animateScrollToItem((j - columns).coerceAtLeast(0)) }
    }
    fun without(k: String) {
        val i = order.indexOf(k); order = order - k
        moving = if (order.isEmpty()) null else order[i.coerceIn(0, order.lastIndex)]
    }
    /** Into the place it is more than half over, along and down: where it lands it is drawn from, so it stays under the pointer. */
    internal fun follow() {
        val k = dragKey ?: return; val i = order.indexOf(k); if (i < 0 || pitch <= 0f || lineDown <= 0f) return
        val col = i % columns; val line = i / columns
        val across = kotlin.math.round(dragAt.x * ahead / pitch).toInt(); val down = kotlin.math.round(dragAt.y / lineDown).toInt()
        if (across == 0 && down == 0) return
        val toCol = (col + across).coerceIn(0, columns - 1); val toLine = (line + down).coerceAtLeast(0)
        val j = (toLine * columns + toCol).coerceIn(0, order.lastIndex)
        if (j == i) return
        // The grid keeps its place by its first item: when that is the one moving, it is held where it was.
        val fi = grid.firstVisibleItemIndex; val fo = grid.firstVisibleItemScrollOffset
        if (i == fi || j == fi) grid.requestScrollToItem(fi, fo)
        order = order.toMutableList().also { l -> l.removeAt(i); l.add(j, k) }
        dragAt -= androidx.compose.ui.geometry.Offset((j % columns - col) * pitch * ahead, (j / columns - line) * lineDown)
        haptic?.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
    internal fun dragStart(k: String) {
        settling?.cancel(); moving = k; dragKey = k; dragAt = androidx.compose.ui.geometry.Offset.Zero; dragging = true
        lineDown = (grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == k }?.size?.height ?: 0) + gapDown
    }
    internal fun dragEnd() {
        if (!dragging) return
        dragging = false; pushing = false; val rest = dragAt
        settling = scope.launch {
            try { androidx.compose.animation.core.animate(1f, 0f, animationSpec = androidx.compose.animation.core.spring(.8f, androidx.compose.animation.core.Spring.StiffnessMedium)) { v, _ -> dragAt = rest * v } }
            finally { if (!dragging) { dragKey = null; dragAt = androidx.compose.ui.geometry.Offset.Zero } }
        }
    }
    /** How fast the page is to go under it, up (less than 0) or down, in pixels a second: only near the top or bottom, and where there is more that way. */
    internal fun edge(): Float {
        val info = grid.layoutInfo
        val it = info.visibleItemsInfo.firstOrNull { it.key == dragKey } ?: return 0f
        val at = it.offset.y + dragAt.y; val zone = it.size.height * .5f; val most = (it.size.height + gapDown) * 4f
        fun eased(depth: Float) = depth.coerceIn(.12f, 1f).let { d -> d * d }
        return when {
            at < info.viewportStartOffset + zone && grid.canScrollBackward -> -most * eased(1 - (at - info.viewportStartOffset) / zone)
            at + it.size.height > info.viewportEndOffset - zone && grid.canScrollForward -> most * eased(1 - (info.viewportEndOffset - at - it.size.height) / zone)
            else -> 0f
        }
    }
    internal suspend fun push() {
        var last = withFrameNanos { it }
        while (pushing && dragging) {
            val now = withFrameNanos { it }; val dt = ((now - last) / 1e9f).coerceAtMost(.05f); last = now
            val went = grid.scrollBy((edge().takeIf { it != 0f } ?: break) * dt)
            dragAt += androidx.compose.ui.geometry.Offset(0f, went); follow()
        }
        pushing = false
    }
}

/** A grid ([grid]) to arrange, [columns] across, each [width] wide with [across] between and [down] between its lines; [keys] its order now, [save] keeps the one arranged. */
@Composable
fun rememberGridArranging(grid: androidx.compose.foundation.lazy.grid.LazyGridState, columns: Int, width: Dp, across: Dp, down: Dp, keys: () -> List<String>, save: (List<String>) -> Unit): GridArranging {
    val scope = rememberCoroutineScope()
    val a = remember(grid) { GridArranging(grid, scope) }
    a.keys = keys; a.save = save; a.haptic = androidx.compose.ui.platform.LocalHapticFeedback.current; a.columns = columns.coerceAtLeast(1)
    with(androidx.compose.ui.platform.LocalDensity.current) { a.pitch = (width + across).toPx(); a.gapDown = down.toPx() }
    LocalStore.current.platform.BackHandler(a.moving != null) { a.done() }
    DisposableEffect(a) { onDispose { a.done() } }
    LaunchedEffect(a.moving) { if (a.moving != null) runCatching { a.held.requestFocus() } }
    LaunchedEffect(a.pushing) { a.push() }
    return a
}

/** Item [key] of a grid being arranged ([a]), as [arranged] is a row's: dragged any way, and Up and Down a line for a remote. */
@Composable
fun androidx.compose.foundation.lazy.grid.LazyGridItemScope.arranged(a: GridArranging, key: String, restart: Any?): Modifier {
    val me = key == a.moving
    val lift by androidx.compose.animation.core.animateFloatAsState(if (me) 1.08f else 1f)
    val carried = key == a.dragKey
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    return Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = if (carried) null else androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow))
        .zIndex(if (carried) 2f else if (me) 1f else 0f)
        .graphicsLayer { scaleX = lift; scaleY = lift; if (carried) { translationX = a.dragAt.x; translationY = a.dragAt.y } }
        .then(if (!me) Modifier else Modifier.focusRequester(a.held)
            .onPreviewKeyEvent { e ->
                val ours = e.key == Key.DirectionLeft || e.key == Key.DirectionRight || e.key == Key.DirectionUp || e.key == Key.DirectionDown || e.key == Key.Enter || e.key == Key.DirectionCenter
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent ours
                when (e.key) {
                    Key.DirectionLeft -> { a.step(-a.ahead); true }; Key.DirectionRight -> { a.step(a.ahead); true }
                    Key.DirectionUp -> { a.step(-a.columns); true }; Key.DirectionDown -> { a.step(a.columns); true }
                    Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Escape -> { a.done(); true }; else -> false
                }
            })
        // Held and dragged in one go, on a phone or with a mouse; while arranging, any of them at once.
        .pointerInput(key, restart) { awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val slop = viewConfiguration.touchSlop
            var heldNow = false
            if (a.moving == null) {
                // Not held long enough (lifted, or moved: the page scrolls as ever): not an arranging.
                var gone = false
                withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (!gone) { val ch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                        gone = ch == null || !ch.pressed || (ch.position - down.position).getDistance() > slop }
                }
                if (gone) return@awaitEachGesture
                a.hold(key); heldNow = true; haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            var started = false
            while (true) {
                val ch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (!ch.pressed) { if (heldNow) ch.consume(); break }
                if (!started) {
                    val d = ch.position - down.position
                    // Held (just now, or the one already lifted, let go and taken again), it goes any way at once: a list of one column
                    // is arranged up and down. Another, while arranging, a drag up or down first is the page's scroll.
                    val mine = heldNow || key == a.moving
                    if (mine && d.getDistance() > slop || !mine && abs(d.x) > slop) { started = true; a.dragStart(key); a.dragAt += d; a.follow() }
                    else if (!mine && abs(d.y) > slop) break
                } else { a.dragAt += ch.position - ch.previousPosition; a.follow(); if (!a.pushing && a.edge() != 0f) a.pushing = true }
                if (started || heldNow) ch.consume()
            }
            if (started) a.dragEnd()
        } }
}

/**
 * Over the one held in a grid ([key]) while it isn't dragged: the arrows that move it a place back or on, as a row's are; a grid of one
 * column (a list, one under another, as a Nuvio list's scrapers are on a phone) has them above and below it, pointing up and down.
 */
@Composable
fun BoxScope.ArrangeArrows(a: GridArranging, key: String, y: Dp = 0.dp) {
    if (key != a.moving || a.dragging) return
    val at = a.order.indexOf(key)
    if (a.columns == 1) {
        @Composable fun End(up: Boolean) = androidx.compose.foundation.layout.Box(Modifier.align(if (up) Alignment.TopCenter else Alignment.BottomCenter).offset(y = if (up) (-12).dp else 12.dp).zIndex(3f)
            .pressable(15.dp) { a.step(if (up) -1 else 1) }.semantics { contentDescription = if (up) tr("Move up") else tr("Move down") }.size(30.dp).background(Ink.pandan, CircleShape), Alignment.Center) {
            Icon(Icons.down, 15.dp, Ink.on, if (up) Modifier.graphicsLayer { rotationZ = 180f } else Modifier)
        }
        if (at > 0) End(true)
        if (at < a.order.lastIndex) End(false)
        return
    }
    @Composable fun Side(icon: androidx.compose.ui.graphics.vector.ImageVector, at: Alignment, by: Int, x: Dp) =
        androidx.compose.foundation.layout.Box(Modifier.align(at).offset(x = x, y = y).zIndex(3f).pressable(15.dp) { a.step(by) }.size(30.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(icon, 15.dp, Ink.on) }
    if (at > 0) Side(Icons.back, Alignment.CenterStart, -1, (-6).dp)
    if (at < a.order.lastIndex) Side(Icons.forward, Alignment.CenterEnd, 1, 6.dp)
}
