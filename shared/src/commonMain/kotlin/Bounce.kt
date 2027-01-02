package com.streamlah

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/*
 * Panels that spring, stretch and are lit under the finger, and short menus that pop out of what was pressed (Discord, KnightX: "bouncy and
 * glowing and popup effects"; board bounce-glow-popups, "Gentle"). On every theme, where everything moves ([Ink.springs]): never on a TV, with
 * light graphics or with less movement. All of it moves or grows what is already drawn, in a layer of its own; nothing runs while nothing is touched.
 */

/** Something in it is lit under the finger already ([fingerLit]): what is pressed on it needs no light of its own. */
internal val LocalLit = staticCompositionLocalOf { false }

/** The light of a finger at [at], [k] of the way on: the words' own colour, so it is seen on a light theme too; on glass, white and brighter. */
internal fun lightOf(at: Offset, k: Float, far: Float, glass: Boolean = false): Brush {
    val c = if (glass) Color.White.copy(alpha = (if (Ink.light) .4f else .16f) * k) else Ink.ivory.copy(alpha = (if (Ink.light) .07f else .12f) * k)
    return Brush.radialGradient(listOf(c, c.copy(alpha = 0f)), at, far.coerceAtLeast(1f))
}

/** Lit where the finger (or the mouse) lies on it, going with it, and out when it is let go. Takes nothing from what is on it. */
internal fun Modifier.fingerLit(shape: Shape, glass: Boolean = true): Modifier = composed {
    if (!Ink.springs) return@composed this
    var on by remember { mutableStateOf(false) }; var last by remember { mutableStateOf(Offset.Zero) }
    val k by animateFloatAsState(if (on) 1f else 0f, tween(if (on) 120 else 420))
    // A layer on either side: as the light moves neither what is on it nor the glass beneath (its blur) is drawn again.
    pointerInput(Unit) { awaitPointerEventScope { while (true) { val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull(); if (c != null && c.pressed) { last = c.position; on = true } else on = false } } }
        .graphicsLayer().drawWithContent { drawContent(); if (k > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), lightOf(last, k, 90.dp.toPx(), glass)) }.graphicsLayer()
}

/** Where a menu was asked for on the screen, and when: it pops out of there ([growsFrom]). */
class AskedAt(val at: Offset, val since: kotlin.time.TimeSource.Monotonic.ValueTimeMark = kotlin.time.TimeSource.Monotonic.markNow()) {
    /** Still what a menu coming now was asked for with (held half a second, then a moment to be made). */
    val fresh: Boolean get() = since.elapsedNow().inWholeMilliseconds < 1500
}

/** A sheet short enough to pop out of a button: a menu or a question, not a list of streams, notes or one to search. */
internal val Sheet.short: Boolean get() = !streams && notes == null && find == null && beside == null && coming == null && actions.size <= 10

/** What a [Drawer] here pops out of, a place on the screen: it is a card beside it then, not a drawer. */
internal val LocalPopsFrom = compositionLocalOf<Offset?> { null }

/** Comes out of [at], a place on the screen, growing to where it lies, and goes back into it. */
@Composable
internal fun AnimatedVisibilityScope.growsFrom(at: Offset): Modifier {
    var place by remember { mutableStateOf<Rect?>(null) }
    val k by transition.animateFloat({ if (targetState == EnterExitState.Visible) spring(dampingRatio = .74f, stiffness = 420f) else tween(190, easing = FastOutSlowInEasing) }) { if (it == EnterExitState.Visible) 1f else 0f }
    return Modifier.onPlaced { val p = it.positionInRoot(); place = Rect(p.x, p.y, p.x + it.size.width, p.y + it.size.height) }.graphicsLayer {
        val p = place?.takeIf { it.width > 0f && it.height > 0f }
        // Not placed yet: not seen yet.
        if (p == null) { alpha = k; return@graphicsLayer }
        transformOrigin = TransformOrigin((at.x - p.left) / p.width, (at.y - p.top) / p.height)
        val s = .2f + .8f * k; scaleX = s; scaleY = s; alpha = (k * 2.4f).coerceIn(0f, 1f)
    }
}

/** Comes in from below, or from the side where it is [wide], a little past its place and back. Past it, it is drawn out from its edge of the screen, so nothing shows behind it there. */
@Composable
internal fun AnimatedVisibilityScope.springsIn(wide: Boolean): Modifier {
    val k by transition.animateFloat({ if (targetState == EnterExitState.Visible) spring(dampingRatio = .72f, stiffness = 380f) else tween(200, easing = FastOutSlowInEasing) }) { if (it == EnterExitState.Visible) 1f else 0f }
    return Modifier.graphicsLayer {
        val short = (1f - k).coerceAtLeast(0f); val past = 1f + (k - 1f).coerceAtLeast(0f)
        if (wide) { transformOrigin = TransformOrigin(1f, .5f); translationX = short * size.width; scaleX = past }
        else { transformOrigin = TransformOrigin(.5f, 1f); translationY = short * size.height; scaleY = past }
    }
}

/** Where a card of [size] lies in a [room], beside [at]: over it in the lower half, under it in the upper, wherever it fits, and never past [edge]s (left, top, right, bottom). */
internal fun besideOf(at: Offset, size: IntSize, room: IntSize, edge: Rect, gap: Float): IntOffset {
    val x = (at.x - size.width / 2f).coerceIn(edge.left, (room.width - edge.right - size.width).coerceAtLeast(edge.left))
    val over = at.y - gap - size.height; val under = at.y + gap; val last = room.height - edge.bottom - size.height
    val y = when { over >= edge.top && (at.y > room.height / 2f || under > last) -> over; under <= last -> under; else -> at.y - size.height / 2f }
    return IntOffset(x.roundToInt(), y.coerceIn(edge.top, last.coerceAtLeast(edge.top)).roundToInt())
}

/** A card at most [width] wide beside [at], a place on the screen, clear of its edges, its notch and its keyboard. */
@Composable
internal fun Modifier.beside(at: Offset, width: Dp): Modifier {
    val safe = WindowInsets.safeDrawing
    return layout { m, c ->
        val room = IntSize(c.maxWidth, c.maxHeight); val by = 12.dp.toPx()
        val edge = Rect(safe.getLeft(this, LayoutDirection.Ltr) + by, safe.getTop(this) + by, safe.getRight(this, LayoutDirection.Ltr) + by, safe.getBottom(this) + by)
        val w = minOf(width.toPx(), room.width - edge.left - edge.right).roundToInt().coerceAtLeast(0)
        val p = m.measure(androidx.compose.ui.unit.Constraints(w, w, 0, (room.height - edge.top - edge.bottom).roundToInt().coerceAtLeast(0)))
        layout(room.width, room.height) { val o = coordinates?.positionInRoot() ?: Offset.Zero; p.place(besideOf(at - o, IntSize(p.width, p.height), room, edge, 26.dp.toPx())) }
    }
}

/** How far something pulled by [by] gives, never more than [most]: less and less the further it is pulled. */
internal fun rubber(by: Float, most: Float): Float = if (most <= 0f) 0f else sign(by) * most * (1f - 1f / (abs(by) * .5f / most + 1f))

/**
 * Pulled past its end by a finger, a panel gives as rubber does, and springs back when it is let go: drawn out upwards from its foot, or pressed
 * down on it; a card ([floats]) is drawn out either way. What is in it scrolls first, and scrolls back only once it has sprung back. [upOnly]:
 * pulled down it does something else. [drags]: where nothing in it scrolls too. [also]: pulled by its handle.
 */
@Composable
internal fun Modifier.stretches(on: Boolean, floats: Boolean = false, upOnly: Boolean = false, drags: Boolean = true, also: () -> Float = { 0f }): Modifier {
    // Fingers only: a computer has none to pull with.
    if (!on || !Ink.springs || LocalStore.current.platform.hasWindow) return this
    val scope = rememberCoroutineScope()
    val by = remember { mutableFloatStateOf(0f) }; val held = remember { booleanArrayOf(false) }; val going = remember { arrayOfNulls<Job>(1) }
    fun pull(d: Float) { going[0]?.cancel(); by.floatValue += d }
    fun back() { going[0]?.cancel(); if (by.floatValue != 0f) going[0] = scope.launch { animate(by.floatValue, 0f, 0f, spring(dampingRatio = .5f, stiffness = 420f)) { v, _ -> by.floatValue = v } } }
    val scrolls = remember(upOnly) { object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            val now = by.floatValue
            if (!held[0] || now == 0f || available.y == 0f || sign(available.y) == sign(now)) return Offset.Zero
            val d = if (abs(available.y) < abs(now)) available.y else -now
            pull(d); return Offset(0f, d)
        }
        // A finger's only: a wheel has no letting go, and a fling would knock on it.
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (!held[0] || source != NestedScrollSource.UserInput || available.y == 0f || upOnly && available.y > 0f) return Offset.Zero
            pull(available.y); return Offset(0f, available.y)
        }
        override suspend fun onPreFling(available: Velocity): Velocity = if (by.floatValue != 0f && !upOnly) available else Velocity.Zero
    } }
    val pulls = rememberDraggableState { d -> if (!upOnly || by.floatValue + d <= 0f) pull(d) }
    return graphicsLayer {
        val t = rubber(by.floatValue + also(), 44.dp.toPx())
        if (t == 0f || size.height <= 0f) return@graphicsLayer
        val part = t / size.height
        if (floats) { transformOrigin = TransformOrigin(.5f, if (t < 0f) 1f else 0f); scaleY = 1f + abs(part); scaleX = 1f - abs(part) * .3f }
        else { transformOrigin = TransformOrigin(.5f, 1f); scaleY = if (t < 0f) 1f - part else 1f - part * .5f }
    }.pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); val now = e.changes.any { it.pressed }; if (held[0] && !now) back(); held[0] = now } } }
        .nestedScroll(scrolls).then(if (drags) Modifier.draggable(pulls, Orientation.Vertical) else Modifier)
}
