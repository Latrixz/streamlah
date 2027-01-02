package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How the small video is moved about by a finger or the mouse: by so far as it is dragged, then let go (to a corner, or off the side to close).
 * [shaped]: the picture's width for each of its height, told as it is known and as it changes (a tall short, the next one wide), which the small video takes.
 */
class MiniMoves(val drag: (Offset) -> Unit, val letGo: () -> Unit, val shaped: (Float) -> Unit = {})

/**
 * The player, over the pages: whole while it is the page on top, or made small in a corner of them ([Nav.mini], Lims on Discord),
 * where it plays on while the rest of the app is used. The same composition either way, so nothing stops or opens again as it changes.
 * Small, it has the picture's own shape: wide for a film, tall for a short (Swipe's, or any tall video), going from one to the other as it changes.
 * On phones, tablets and computers; a TV has no way to make it small (its remote couldn't reach it).
 */
@Composable
fun PlayerLayer(nav: Nav, wide: Boolean) {
    val top = nav.stack.lastOrNull()
    val s = (top as? Screen.Play) ?: nav.mini ?: return
    val mini = nav.mini === s
    val store = LocalStore.current
    remember(s) { if (s.whose == null) s.whose = store.whose }
    // Time goes to the right, whatever is read.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Surfing(s, nav, whole = !mini) { key(s) { BoxWithConstraints(Modifier.fillMaxSize()) {
            val d = LocalDensity.current
            val safe = WindowInsets.safeDrawing
            // Clear of the system's bars, the tabs on a phone and the rail beside them elsewhere (on the right where words go from the right).
            val tabs = top == null; val below = LocalTabsBelow.current
            val rail = if (wide && !below && tabs) 88.dp else 12.dp
            val left = safe.getLeft(d, LayoutDirection.Ltr) + with(d) { (if (Lang.rtl) 12.dp else rail).roundToPx() }
            val right = safe.getRight(d, LayoutDirection.Ltr) + with(d) { (if (Lang.rtl) rail else 12.dp).roundToPx() }
            val topEdge = safe.getTop(d) + with(d) { 12.dp.roundToPx() }
            val bottom = safe.getBottom(d) + with(d) { (if ((!wide || below) && tabs) 84.dp else 12.dp).roundToPx() }
            // Its shape: what it goes to (the picture's), and where it is on the way there.
            var shape by remember { mutableFloatStateOf(16f / 9f) }
            val ratio = remember { Animatable(16f / 9f) }
            // Told the picture's shape since it was made small: until then it may still have the last one's.
            var known by remember { mutableStateOf(false) }
            var snapNext by remember { mutableStateOf(false) }
            // As wide as ever for a wide picture (less tall for a wider one); a tall one keeps to about its height, so it doesn't cover half the page.
            val base = if (wide) 320.dp else (maxWidth * .52f).coerceIn(180.dp, 260.dp)
            val tallest = minOf(base * 1.4f, maxHeight * .5f)
            fun sized(r: Float): Pair<Float, Float> = with(d) { if (r >= 1f) base.toPx() to (base / r).toPx() else (tallest * r).toPx() to tallest.toPx() }
            val (wPx, hPx) = sized(ratio.value)
            val across = constraints.maxWidth.toFloat(); val down = constraints.maxHeight.toFloat()
            fun corner(c: Int, size: Pair<Float, Float> = wPx to hPx) = Offset(
                if (c % 2 == 1) (across - right - size.first).coerceAtLeast(left.toFloat()) else left.toFloat(),
                if (c >= 2) (down - bottom - size.second).coerceAtLeast(topEdge.toFloat()) else topEdge.toFloat(),
            )
            // Where it rests, at the size it is going to.
            val target = corner(nav.miniCorner, sized(shape))
            val place = remember { Animatable(target, Offset.VectorConverter) }
            var placed by remember { mutableStateOf(false) }
            var dragging by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            // Where it rests: at once as it is made small (and as its shape is first known), gliding there when the room around it changes
            // (the tabs come or go, the screen turns) or its shape does, as it grows or shrinks into it.
            LaunchedEffect(mini, target) {
                if (!mini) { placed = false; known = false; return@LaunchedEffect }
                if (!placed || snapNext) { place.snapTo(target); placed = true; snapNext = false } else if (!dragging) place.animateTo(target, spring(dampingRatio = .85f, stiffness = 500f))
            }
            // Let go: what it is now (its size and room may have changed since it was made small).
            val letGoNow by rememberUpdatedState {
                dragging = false
                val p = place.value
                // Mostly off either side: gone, as it was flung.
                val off = if (p.x < left - wPx * .45f) -1 else if (p.x > across - right - wPx * .55f) 1 else 0
                if (off != 0) scope.launch { place.animateTo(Offset(if (off < 0) -wPx - 40f else across + 40f, p.y), spring(stiffness = 700f)); nav.closePlayer(s) }
                else {
                    // To the nearest corner: the side its middle is on, up or down alike.
                    val c = (if (p.x + wPx / 2 > across / 2) 1 else 0) + (if (p.y + hPx / 2 > down / 2) 2 else 0)
                    nav.miniCorner = c
                    scope.launch { place.animateTo(corner(c, sized(shape)), spring(dampingRatio = .8f, stiffness = 500f)) }
                }
            }
            val moves = remember(s) { MiniMoves(
                drag = { by -> dragging = true; scope.launch { place.snapTo(place.value + by) } },
                letGo = { letGoNow() },
                shaped = { r ->
                    val to = (if (r.isFinite() && r > 0f) r else 16f / 9f).coerceIn(.42f, 2.38f)
                    if (!known) { known = true; if (to != shape) { shape = to; snapNext = true }; scope.launch { ratio.snapTo(to) } }
                    else if (abs(to - shape) > .01f) { shape = to; scope.launch { ratio.animateTo(to, spring(dampingRatio = .85f, stiffness = 500f)) } }
                },
            ) }
            val round = RoundedCornerShape(14.dp)
            Box(if (!mini) Modifier.fillMaxSize() else Modifier.offset { (if (placed) place.value else target).let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
                .size(with(d) { wPx.toDp() }, with(d) { hPx.toDp() }).shadow(18.dp, round).clip(round).background(Color.Black).testTag("mini video")) {
                PlayerScreen(s, nav, if (mini) moves else null)
            }
        } } }
    }
}

/**
 * Over the small video: dragged anywhere, it goes to the nearest corner when let go, or away when flung off the side; a double tap
 * (a double click) makes it whole. Tapped (or the mouse over it), its keys: whole again, close, play or pause, and back or ahead.
 * A thin line along its foot says how far it is.
 */
@Composable
internal fun BoxScope.MiniKeys(player: Player, title: Title, step: Int, desk: Boolean, moves: MiniMoves, onToggle: () -> Unit, onStep: (Long) -> Unit, onGrow: () -> Unit, onClose: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    var touched by remember { mutableIntStateOf(0) }
    // A finger's keys go again after a while; the mouse's while it is over the video.
    LaunchedEffect(shown, touched) { if (shown && !desk) { delay(3000); shown = false } }
    // The picture's shape, for the small video to take.
    val ratio = player.ratio
    LaunchedEffect(ratio) { moves.shaped(ratio) }
    var left by remember { mutableIntStateOf(0) }
    LaunchedEffect(left) { if (left > 0 && desk) { delay(250); shown = false } }
    Box(Modifier.matchParentSize()
        .then(if (!desk) Modifier else Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); when (e.type) {
            PointerEventType.Enter, PointerEventType.Move -> { if (!shown) shown = true; if (left > 0) left = 0 }
            PointerEventType.Exit -> left++
        } } } })
        .pointerInput(moves) { detectDragGestures(onDragEnd = { moves.letGo() }, onDragCancel = { moves.letGo() }) { c, by -> c.consume(); moves.drag(by) } }
        .pointerInput(desk) { detectTapGestures(onDoubleTap = { onGrow() }, onTap = { if (!desk) { shown = !shown; touched++ } }) }
    ) {
        if (shown) {
            Box(Modifier.matchParentSize().background(Color(0x73000000)))
            Box(Modifier.align(Alignment.TopStart).padding(2.dp)) { PlayerKey(PlayerIcons.full, tr("Back to the player"), 30, onClick = onGrow) }
            Box(Modifier.align(Alignment.TopEnd).padding(2.dp)) { PlayerKey(Icons.close, tr("Close"), 30, onClick = onClose) }
            Row(Modifier.align(Alignment.Center).padding(top = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                val seeks = liveKindOf(player, title) != LiveKind.Edge
                if (seeks) PlayerKey(PlayerIcons.rewind(step), tr("{1} seconds back", step), 32) { onStep(-step * 1000L); touched++ }
                val going = player.going && !player.ended
                Box(Modifier.smokeGlass(CircleShape, Color(0x66000000), BUTTON_VEIL)) { PlayerKey(if (going) PlayerIcons.pause else PlayerIcons.play, if (going) tr("Pause") else tr("Play"), 42) { onToggle(); touched++ } }
                if (seeks) PlayerKey(PlayerIcons.ahead(step), tr("{1} seconds ahead", step), 32) { onStep(step * 1000L); touched++ }
            }
        }
        if (player.seeks) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color(0x4DFFFFFF))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth((player.positionMs.toFloat() / player.durationMs).coerceIn(0f, 1f)).background(Ink.pandan))
        }
    }
}
