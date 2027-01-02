package com.streamlah

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.drawscope.scale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.graphics.Path
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.*
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.*
import kotlinx.coroutines.sync.withLock
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.animation.core.animateDecay
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import coil3.SingletonImageLoader
import coil3.request.SuccessResult
import coil3.size.Scale
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest

val CardShape = RoundedCornerShape(10.dp)

/**
 * On a TV, a row kept as a picture of its own, drawn again only when something in it changes. A TV draws its whole screen
 * for every frame (the owner's projector allows nothing less), so each row's every card, tile and line was drawn again for a
 * focus ring moving in another; kept, a row still is one picture. Elsewhere only what changed is drawn: nothing is gained.
 * What it holds stays inside it, so the picture is a little taller than the row, above and below, and takes no more room on the page
 * for it: the focus ring of a row's View more goes past the row's top, and was cut flat there.
 */
@Composable
fun Modifier.kept(): Modifier = if (!LocalStore.current.platform.isTv) this else layout { row, c ->
    val more = KEPT_ROOM.roundToPx()
    val p = row.measure(c.offset(vertical = more * 2))
    layout(p.width, (p.height - more * 2).coerceAtLeast(0)) { p.place(0, -more) }
}.graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }.padding(vertical = KEPT_ROOM)
/** Enough for the thick ring (Easier to see) around what is at a row's very edge. */
private val KEPT_ROOM = 12.dp

/**
 * Drawn into a picture of its own, on a TV only: what changes inside it (a line taking the focus) is drawn again by itself, not with
 * all that is beside it. Without one, a press in Settings' list drew the whole screen again, the page beside it too, 150 ms a frame
 * on a projector. Unlike [kept], nothing is drawn offscreen: its own drawing is only kept until it changes.
 */
@Composable
fun Modifier.ownLayer(): Modifier = if (!LocalStore.current.platform.isTv) this else graphicsLayer()

/**
 * What a card or anything pressed reads of the settings: only these, so a change to anything else kept (a place in a video saved,
 * a sync's turn) composes none of the sixty cards on a page again. Each read the whole of the settings before, and every change
 * to them built every card once more, on a weak TV in the middle of the remote's presses. Worked out once, at the top ([App]).
 */
@Immutable
data class CardLook(val corners: Dp, val tags: Boolean, val names: Names, val thickRing: Boolean, val feel: Boolean, val motion: Motion, val scores: Boolean = true, val whole: Boolean = false, val nameTags: Boolean = false, val seen: SeenLook = SeenLook.Grey) {
    /** [t]'s name on its card: as its site writes it where that was asked for (Title page, Source's own name). */
    fun nameOf(t: Title) = if (whole) t.whole else t.name
}
fun Store.cardLook() = prefs.let { CardLook(it.corners.dp.dp, it.tags, it.names, it.thickRing, it.feel, motion, it.posters.scores, it.posters.siteNames, it.posters.nameTags, it.posters.seen) }
val LocalCardLook = compositionLocalOf<CardLook?> { null }
/** The settings a card reads (see [CardLook]). */
val cardLook: CardLook @Composable get() = LocalCardLook.current ?: LocalStore.current.cardLook()

/** Where the mouse was last seen in the window, told by the cards it passes over. */
internal object Pointed { var x = -1e9f; var y = -1e9f
    /** What holding the one in focus does, and whose it is: a remote's Menu key does it too ([App]), for one whose OK can't be held. */
    var hold: (() -> Unit)? = null; var holder: Any? = null
    /** When the keys last moved the focus: a row they slide under the mouse a moment after isn't the mouse's. */
    var keyed = kotlin.time.TimeSource.Monotonic.markNow() - kotlin.time.Duration.parse("1h") }

/** A tap (a mouse's left click) on words that can be chosen ([Copyable]): seen before the choosing does, so it is never taken from it; a hold or a drag, which choose, isn't one. [onTap] is kept from the first time, so it should change state, not be a new lambda each time. */
fun Modifier.tappedOver(onTap: () -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        val first = awaitPointerEvent(PointerEventPass.Initial)
        val down = first.changes.firstOrNull() ?: return@awaitEachGesture
        if (first.type != PointerEventType.Press || (down.type == PointerType.Mouse && !first.buttons.isPrimaryPressed)) return@awaitEachGesture
        var held = false
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial); val c = e.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) held = true
            if (!c.pressed) break
        }
        if (!held && currentEvent.changes.first().uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) onTap()
    }
}

/** The shadow of a card that has risen [by] 0 to 1: only outside its edges. The system's lies under the whole card, and showed through one that is see-through (a channel's on Glass) as a second box. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.shadeAround(by: Float, radius: Dp) {
    val a = by.coerceIn(0f, 1f); if (a <= 0f) return
    val r = minOf(radius.toPx(), size.minDimension / 2)
    val card = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(r))) }
    clipPath(card, ClipOp.Difference) {
        // Wider and wider, each a little: darkest at the card's edge, gone 12dp out, before the words under it; a little lower than the card, as light from above.
        val dark = Color.Black.copy(alpha = (if (Ink.light) .013f else .035f) * a); val down = 3.dp.toPx() * a
        for (n in 1..10) { val out = n * 1.2f.dp.toPx() * a; drawRoundRect(dark, Offset(-out, down - out), Size(size.width + out * 2, size.height + out * 2), CornerRadius(r + out)) }
    }
}
/** How a card rises under a computer's mouse, and goes back: quick, and to its size without going past it. */
private val risesTo = androidx.compose.animation.core.spring<Float>(dampingRatio = 1f, stiffness = 600f)
/** How far a card's picture has risen, 0 to 1, and whether the mouse is over the card ([pressable]'s picture). */
class CardLift { val up = androidx.compose.animation.core.Animatable(0f); var over by mutableStateOf(false) }
@Composable
fun rememberCardLift() = remember { CardLift() }
/** The picture of a card ([CardLift]): it grows up from its foot, so never into the words beneath, with a shadow; with motion off, a soft light over it. */
@Composable
fun Modifier.lifted(by: CardLift, radius: Dp, /** Not under a face, which isn't a card's shape. */ shade: Boolean = true): Modifier {
    // Nothing for a television or a phone, where the card is as it was: no layer for each poster.
    val platform = LocalStore.current.platform; if (!platform.hasWindow || platform.isTv) return this
    val still = cardLook.motion != Motion.Full
    return graphicsLayer {
        val s = 1f + by.up.value * .06f; scaleX = s; scaleY = s; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 1f)
    // The picture in a layer of its own: the shadow is drawn anew as it rises, the picture is not.
    }.drawBehind { if (shade) shadeAround(by.up.value, radius) }.graphicsLayer().drawWithContent { drawContent(); if (still && by.over) drawRoundRect(Ink.ivory.copy(alpha = .1f), cornerRadius = CornerRadius(radius.toPx())) }
}

/** A press target whose ring is drawn, never recomposed: moving focus redraws two outlines and nothing else. */
@Composable
fun Modifier.pressable(radius: Dp = 10.dp, ring: Color = Ink.pandan, onFocus: (() -> Unit)? = null, onLong: (() -> Unit)? = null, /** Grows a little under the mouse, or a remote's focus: a poster. */ grows: Boolean = false, /** How far it has grown, 0 to 1, for what is beneath it to make room. */ grown: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>? = null, /** The ring just inside this shape, rather than around it: a line of a group, whose neighbours lie too close for one outside to show whole. */ inside: Shape? = null, /** The faint ring under the mouse (a computer's soft light); off where the thing lights up its own way. */ hoverRing: Boolean = true,
    /** A button: a touch bigger under a computer's mouse. It brightens itself ([onHover]), beneath its words. */ swells: Boolean = false, /** A shadow beneath as it grows: not where words of its own lie outside its picture. */ shade: Boolean = grows,
    /** A card of a picture with words under it: under a computer's mouse only its picture rises ([lifted]), with nothing drawn over its words. */ picture: CardLift? = null,
    /** A computer's mouse come over it, or gone: for its words to brighten. */ onHover: ((Boolean) -> Unit)? = null, onClick: () -> Unit): Modifier {
    // 0 plain, 1 hovered, 2 focused. Plain state rather than interaction flows: a row builds eight of these in one frame.
    val state = remember { mutableIntStateOf(0) }
    val placed = remember { FloatArray(2) }
    val store = LocalStore.current; val platform = store.platform; val tv = platform.isTv
    // Easier to see: a ring twice as thick. A press felt: a click on a television, a key's buzz on a phone (VirtualKey: a text handle's tick was too faint to feel on many phones).
    val look = cardLook
    val thick = if (look.thickRing) 2f else 1f
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val pressed: () -> Unit = if (!look.feel) onClick else ({ if (tv) platform.click() else haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.VirtualKey); onClick() })
    val long by rememberUpdatedState(onLong); val hover by rememberUpdatedState(onHover)
    val me = remember { FocusRequester() }; val modes = androidx.compose.ui.platform.LocalInputModeManager.current
    // How it moves (see Motion.kt): pressed, it gives and springs back; a poster grows where it is pointed at. Drawn, never recomposed.
    val motion = look.motion
    val moves = rememberCoroutineScope()
    val push = remember { androidx.compose.animation.core.Animatable(0f) }; val lift = grown ?: remember { androidx.compose.animation.core.Animatable(0f) }
    // A computer's mouse: no ring, which is the keys' and a remote's (they have no pointer to say where they are), but what suits each thing:
    // a poster rises with a shadow, a button brightens and grows a touch, and the rest has a soft light over it. A person's thick ring stays.
    val computer = platform.hasWindow && !tv; val soft = computer && !look.thickRing
    val handed = picture.takeIf { soft }
    val growing = grows && handed == null && (motion == Motion.Full || motion == Motion.Light && tv)
    val swelling = swells && computer && motion == Motion.Full
    fun grow(on: Boolean) { if (handed != null) { handed.over = on; if (motion == Motion.Full) moves.launch { handed.up.animateTo(if (on) 1f else 0f, risesTo) } }
        else if (growing || swelling) moves.launch { lift.animateTo(if (on) 1f else 0f, if (tv) androidx.compose.animation.core.tween(150) else risesTo) } }
    val squish = motion == Motion.Full
    // Lit where the finger is, as it gives; on a panel that is itself lit, no more than that.
    val lights = squish && !tv && !LocalLit.current; val spot = remember { FloatArray(2) }
    val bounce = androidx.compose.animation.core.spring<Float>(dampingRatio = .42f, stiffness = 520f)
    val layer = if (!squish && !growing && !swelling) Modifier else Modifier.graphicsLayer {
        // The smaller it is, the more it gives; a whole row, a few points.
        val give = push.value * minOf(.07f, 10.dp.toPx() / maxOf(size.width, size.height, 1f))
        val more = if (growing) .06f else if (swelling) minOf(.03f, 6.dp.toPx() / maxOf(size.width, 1f)) else 0f
        val s = (1f + lift.value * more) * (1f - give); scaleX = s; scaleY = s
        // Up by no more than it grows below, so its foot never leaves the mouse that is on it.
        if (growing && computer && shade) {
            translationY = -lift.value * minOf(4.dp.toPx(), size.height * .03f)
        }
    }.then(if (!squish) Modifier else Modifier.pointerInput(Unit) {
        // Released: true; taken by a scroll, or gone: false.
        suspend fun AwaitPointerEventScope.held(id: androidx.compose.ui.input.pointer.PointerId): Boolean {
            while (true) { val c = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == id } ?: return false; if (!c.pressed) return true; if (c.isConsumed) return false }
        }
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Final)
            if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            spot[0] = down.position.x; spot[1] = down.position.y
            // A finger may be starting a scroll: a moment's wait. A quick tap still gives, and springs back.
            if (down.type != PointerType.Mouse) when (withTimeoutOrNull(60) { held(down.id) }) {
                false -> return@awaitEachGesture
                true -> { moves.launch { push.animateTo(1f, androidx.compose.animation.core.tween(70)); push.animateTo(0f, bounce) }; return@awaitEachGesture }
                null -> {}
            }
            moves.launch { push.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 900f)) }
            try { held(down.id) } finally { moves.launch { push.animateTo(0f, bounce) } }
        }
    })
    // The shadow is drawn anew as it rises; what rises is in a layer of its own, and is not.
    val shaded = if (growing && computer && shade) Modifier.drawBehind { shadeAround(lift.value, radius) }.graphicsLayer() else Modifier
    return then(layer).then(shaded).drawWithContent {
        drawContent()
        if (lights) push.value.coerceAtMost(1f).let { k -> if (k > .01f) {
            val light = lightOf(Offset(spot[0], spot[1]), k, minOf(90.dp.toPx(), maxOf(size.width, size.height)))
            if (inside != null) drawOutline(inside.createOutline(size, layoutDirection, this), light) else drawRoundRect(light, cornerRadius = CornerRadius(radius.toPx()))
        } }
        val now = state.intValue
        if (now == 1 && soft) { if (hoverRing && !growing && !swells && handed == null) {
            val light = Ink.ivory.copy(alpha = .08f)
            if (inside != null) drawOutline(inside.createOutline(size, layoutDirection, this), light) else drawRoundRect(light, cornerRadius = CornerRadius(radius.toPx()))
        } }
        else if (now == 1 && hoverRing || now == 2 && platform.keyed) {
            // Thick enough to be seen across a room on a TV; elsewhere a fine line, the same for the keys as for the mouse.
            val w = (if (tv) 3.dp else 1.5.dp).toPx() * thick; val gap = (if (tv) 3.dp else 2.dp).toPx() + (thick - 1f) * 1.dp.toPx(); val color = if (now == 2) ring else ring.copy(alpha = .5f)
            if (inside != null) translate(w / 2, w / 2) { drawOutline(inside.createOutline(Size(size.width - w, size.height - w), layoutDirection, this), color, style = Stroke(w)) }
            else drawRoundRect(color, Offset(-gap, -gap), Size(size.width + gap * 2, size.height + gap * 2), CornerRadius(radius.toPx() + gap), Stroke(w))
        }
    }.onFocusChanged { if (it.isFocused) { state.intValue = 2; Pointed.keyed = kotlin.time.TimeSource.Monotonic.markNow(); if (long != null) { Pointed.holder = state; Pointed.hold = { long?.invoke() } } else { Pointed.holder = null; Pointed.hold = null }; onFocus?.invoke(); if (platform.keyed && grows) grow(true) } else if (state.intValue == 2) { state.intValue = 0; grow(false); if (Pointed.holder === state) { Pointed.holder = null; Pointed.hold = null } } }
        // On a TV, a mouse's own ways only once there is one (Platform.mouse): a remote alone needs none of them, and a row built twelve.
        .then(if (tv && !platform.mouse) Modifier else if (tv) Modifier.focusRequester(me).pointerInput(Unit) {
            // A mouse on a television: what it clicks takes the focus, as a remote's OK would, and the remote goes on from there.
            awaitEachGesture {
                var press = awaitPointerEvent(PointerEventPass.Initial)
                while (press.type != PointerEventType.Press) press = awaitPointerEvent(PointerEventPass.Initial)
                val down = press.changes.first()
                if (down.type != PointerType.Mouse) return@awaitEachGesture
                // The other button does what holding does.
                if (press.buttons.isSecondaryPressed) { long?.let { press.changes.forEach { c -> c.consume() }; it() }; return@awaitEachGesture }
                val up = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
                if ((up.position - down.position).getDistance() >= viewConfiguration.touchSlop) return@awaitEachGesture
                // A click puts the system in touch mode, where nothing but a text field takes the focus: back to the remote's.
                if (modes.inputMode != androidx.compose.ui.input.InputMode.Keyboard) modes.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
                runCatching { me.requestFocus() }
            }
        }.pointerInput(Unit) {
            // Under the mouse, the faint ring; the remote's stays where it is.
            awaitPointerEventScope {
                while (true) { val e = awaitPointerEvent(); when (e.type) {
                    PointerEventType.Enter -> if (state.intValue == 0 && e.changes.any { it.type == PointerType.Mouse }) state.intValue = 1
                    PointerEventType.Exit -> if (state.intValue == 1) state.intValue = 0
                } }
            }
        } else Modifier.onGloballyPositioned { val p = it.positionInWindow(); placed[0] = p.x; placed[1] = p.y }.pointerInput(Unit) {
            awaitPointerEventScope {
                // Before the click sees it: Control-click is a Mac's right click, and the click mustn't happen as well.
                while (true) { val e = awaitPointerEvent(PointerEventPass.Initial)
                    val mouse = e.changes.firstOrNull { it.type == PointerType.Mouse }
                    // Where the mouse is in the window: a card coming under a mouse that stays still (a row moved by the keys) isn't pointed at.
                    val moved = mouse?.let { c -> val x = c.position.x + placed[0]; val y = c.position.y + placed[1]; (abs(x - Pointed.x) > .5f || abs(y - Pointed.y) > .5f).also { Pointed.x = x; Pointed.y = y } } ?: true
                    when (e.type) {
                    PointerEventType.Press -> if (e.buttons.isSecondaryPressed || e.buttons.isPrimaryPressed && e.keyboardModifiers.isCtrlPressed) long?.let { e.changes.forEach { c -> c.consume() }; it() }
                    // The one in focus too: the mouse come back to it makes it the one meant again.
                    PointerEventType.Enter -> { if (state.intValue == 0 || !platform.keyed) state.intValue = 1; if (state.intValue == 1 && mouse != null) { grow(true); if (computer) hover?.invoke(true) }
                        if (moved && (mouse != null || state.intValue == 1) && (mouse == null || Pointed.keyed.elapsedNow().inWholeMilliseconds > 900)) onFocus?.invoke() }
                    PointerEventType.Exit -> { if (state.intValue == 1) state.intValue = 0; grow(false); if (computer) hover?.invoke(false) }
                } }
            }
        })
        .then(if (onLong == null) Modifier.clickable(null, indication = null, onClick = pressed) else Modifier.combinedClickable(null, indication = null, onLongClick = onLong, onClick = pressed))
}

/** A row with a mouse's way along it: dragged as a finger drags it, and an arrow at each end there is more at while the mouse is over it. */
@Composable
fun Sideways(state: androidx.compose.foundation.lazy.LazyListState, middle: Dp, content: @Composable () -> Unit) {
    val window = LocalStore.current.platform.hasWindow
    var over by remember { mutableStateOf(false) }; val scope = rememberCoroutineScope()
    // A computer's pointer is always a mouse's; elsewhere a finger passes over too, and only a mouse brings the arrows.
    Box(Modifier.mouseDrags(state).pointerInput(window) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); when (e.type) { PointerEventType.Enter, PointerEventType.Move -> over = window || e.changes.any { it.type == PointerType.Mouse }; PointerEventType.Exit -> over = false } } } }) {
        content()
        @Composable fun End(icon: ImageVector, at: Alignment, by: Float) = Box(Modifier.align(at).padding(horizontal = 10.dp).padding(top = middle).offset(y = (-22).dp)) {
            Box(Modifier.size(44.dp).smokeGlass(androidx.compose.foundation.shape.CircleShape, Color(0xE6101216)).pointerInput(Unit) { detectTapGestures { scope.launch { state.animateScrollBy(state.layoutInfo.viewportSize.width * by) } } }, Alignment.Center) { Icon(icon, 18.dp, Color.White) }
        }
        if (over && state.canScrollBackward) End(Icons.back, Alignment.TopStart, -.8f)
        if (over && state.canScrollForward) End(Icons.forward, Alignment.TopEnd, .8f)
    }
}

/** A mouse drags a row along as a finger does. Compose leaves a mouse only its wheel, and few wheels go sideways. */
@Composable
fun Modifier.mouseDrags(state: androidx.compose.foundation.gestures.ScrollableState): Modifier {
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    return pointerInput(state, rtl) {
        // Right to left, the row's start is at the right: the same pull goes the other way along it.
        val way = if (rtl) 1f else -1f
        awaitEachGesture {
            val down = awaitFirstDown(false)
            if (down.type != PointerType.Mouse) return@awaitEachGesture
            val speed = androidx.compose.ui.input.pointer.util.VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
            var pulled = 0f; var going = false
            while (true) {
                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                // Let go after a drag: it was no click.
                if (!c.pressed) { if (going) c.consume(); break }
                // Something in the row took the drag for itself (a channel being arranged): the row stays where it is.
                if (!going && c.isConsumed) break
                val by = c.position.x - c.previousPosition.x
                speed.addPosition(c.uptimeMillis, c.position)
                if (going) state.dispatchRawDelta(way * by)
                else { pulled += by; if (abs(pulled) > viewConfiguration.touchSlop) { going = true; state.dispatchRawDelta(way * pulled) } }
                if (going) c.consume()
            }
            if (going) {
                val v = way * speed.calculateVelocity().x
                scope.launch { state.scroll { var was = 0f; androidx.compose.animation.core.AnimationState(0f, v).animateDecay(androidx.compose.animation.core.exponentialDecay()) { scrollBy(value - was); was = value } } }
            }
        }
    }
}

/** Keeps [ahead] beyond each edge built, in the spare time between frames. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberAheadState(index: Int = 0, ahead: Dp = 420.dp, behind: Dp = 240.dp) =
    rememberLazyListState(cacheWindow = LazyLayoutCacheWindow(ahead, behind), initialFirstVisibleItemIndex = index)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberAheadGrid() = androidx.compose.foundation.lazy.grid.rememberLazyGridState(LazyLayoutCacheWindow(700.dp, 300.dp))

@Composable
fun Icon(v: ImageVector, size: Dp = 22.dp, tint: Color = nowInk, modifier: Modifier = Modifier) =
    Image(rememberVectorPainter(v), null, (if ((v === Icons.back || v === Icons.forward || v === PlayerIcons.back) && androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) modifier.scale(-1f, 1f) else modifier).size(size), colorFilter = ColorFilter.tint(tint))

private val arrivals = kotlinx.coroutines.sync.Mutex()

/**
 * A picture with round corners as one GPU operation: a rounded rectangle filled with the picture. Clipping instead costs a
 * layer per card, which is most of a frame on a small box. Loading is read while drawing, so a picture arriving composes nothing.
 */
@Composable
fun Poster(t: Title, w: Dp, h: Dp, modifier: Modifier = Modifier, url: String? = t.poster, radius: Dp = 10.dp, /** Tried in turn where [url] won't load (an episode's picture a site lacks: the title's). */ or: List<String?> = emptyList(),
    /** Without its colour and darker ([seenGrey]), a title already watched: read as it is drawn, so its colour comes back under a remote or mouse with nothing composed. */ grey: (() -> Boolean)? = null,
    /** What shows where there is no picture, on a plain tile, in place of the coloured wash and our mark (a source's first letter). */ standIn: (@Composable () -> Unit)? = null) {
    val store = LocalStore.current; val blank = blankGround
    // Its sharper poster first where one was found (TMDB's or AniList's: [Store.findCovers]), its source's own if that won't load.
    // Not one of a person's own server ([SignIns.own]): its titles' names say little of which they are.
    val own = SignIns.own(t.poster)
    val hd = if (url != null && url == t.poster && !own) store.coverOf(t) else null
    val density = LocalDensity.current
    val pw = with(density) { w.toPx() }; val ph = with(density) { h.toPx() }
    // Then the whole one a site's small copy was made from ([wholePicture]), that copy where it isn't there: a card's on mobile data
    // or a weak device stays the small one (whole, some are megabytes), a big picture is always the whole one.
    val whole = url != null && (pw > 500 || !(store.light || store.platform.metered))
    // One found in place of a lost one ([Store.standInCover]) first: the lost one isn't asked for again each time the card comes back.
    val stand = if (url != null && url == t.poster && hd == null && !own) store.standInOf(t) else null
    val tries = remember(hd, stand, url, or, whole) { listOfNotNull(hd, stand, url?.takeIf { whole }?.let(::wholePicture), url).plus(or.filterNotNull()).distinct() }
    val context = LocalPlatformContext.current
    // Kept by its address and the size it was fitted to, so a card built again (a row scrolled back, a page come back to) finds
    // it as it composes: there at once, with no frame of its own. Asked for, each kept one arrived a frame later, alone, and
    // on a TV each such frame drew the whole screen again: eight frames a press where a row moved, on the owner's projector.
    fun keyOf(u: String) = coil3.memory.MemoryCache.Key("$u#${pw.toInt()}x${ph.toInt()}")
    fun fitted(image: coil3.Image): Pair<ShaderBrush, Size> {
        val bitmap = image.asSoftwareBitmap()
        val k = maxOf(pw / bitmap.width, ph / bitmap.height)
        val matrix = Matrix().apply { translate((pw - bitmap.width * k) / 2, (ph - bitmap.height * k) / 2); scale(k, k) }
        return ShaderBrush(pictureShader(bitmap, matrix)) to Size(pw, ph)
    }
    val kept = remember(tries, pw, ph) { SingletonImageLoader.get(context).memoryCache?.let { cache -> tries.firstNotNullOfOrNull { cache[keyOf(it)]?.image } }?.let(::fitted) }
    // The picture, and the size it was fitted to.
    val shown = remember(url) { mutableStateOf(kept) }
    val fade = remember(url) { mutableFloatStateOf(1f) }
    // No picture to be had (none given, or it wouldn't load twice): our own stands in, with the title's name.
    val missing = remember(url) { mutableStateOf(tries.isEmpty()) }
    // A window that grows or shrinks changes them, too.
    LaunchedEffect(tries, pw, ph) {
        if (tries.isEmpty() || kept != null) return@LaunchedEffect
        if (shown.value != null) delay(180)
        // The source's headers are for its own pictures only.
        // A picture smaller than its place comes as it is, and [fitted] stretches it smoothly: made larger as it is read, it is in hard squares.
        val requests = tries.map { ImageRequest.Builder(context).let { b -> if (it == hd || it == stand) b.data(it) else b.poster(t, it) }.memoryCacheKey(keyOf(it)).size(pw.toInt(), ph.toInt()).precision(coil3.size.Precision.INEXACT).scale(Scale.FILL).lean().build() }
        suspend fun any() = requests.firstNotNullOfOrNull { SingletonImageLoader.get(context).execute(it) as? SuccessResult }
        // A site that turns away many pictures at once often gives one a moment later: one more try.
        val result = any()
            ?: run { delay(3_000); any() }
            // Its source's own lost (the site has no such file): another of the same title, AniList's or TMDB's.
            ?: url?.takeIf { it == t.poster && hd == null && stand == null && !own && shown.value == null }?.let { store.standInCover(t) }?.let { u ->
                SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(u).memoryCacheKey(keyOf(u)).size(pw.toInt(), ph.toInt()).scale(Scale.FILL).lean().build()) as? SuccessResult
            }
            ?: run { if (shown.value == null) missing.value = true; return@LaunchedEffect }
        missing.value = false
        val picture = fitted(result.image)
        // Its shape, for a card of the other one to show it whole ([WholePoster]): as it comes, before it is drawn.
        if (url != null && url == t.poster && listOfNotNull(url, wholePicture(url)).any { keyOf(it) == result.memoryCacheKey }) Shapes.note(url, result.image)
        // One that was kept shows at once; one that comes late eases in, drawn with its own alpha and no layer.
        val late = result.dataSource != coil3.decode.DataSource.MEMORY_CACHE
        // 1: no fade. 2: pictures arrive one to a frame.
        val ease = late && !store.light && !Probe.on(1)
        if (late && Probe.on(2)) arrivals.withLock { withFrameNanos { } }
        if (ease && shown.value == null) fade.floatValue = 0f
        // A card that changed size as its picture was fading in: that fade was given up part way, and one had at once now has none of its own to end it.
        if (!ease) fade.floatValue = 1f
        shown.value = picture
        if (ease) {
            val start = withFrameNanos { it }
            while (fade.floatValue < 1f) withFrameNanos { fade.floatValue = ((it - start) / 180_000_000f).coerceAtMost(1f) }
        }
    }
    // One kept at this very size goes up at once, whatever was shown before: a card that changed size (a page laid out turned, as the
    // player was left, and again upright) found its picture kept but showed nothing, the fetch at the other size given up.
    val none = kept == null && missing.value && shown.value == null
    Box(modifier.size(w, h).drawBehind {
        val r = CornerRadius(radius.toPx())
        val (brush, of) = kept ?: shown.value ?: (null to size)
        val a = if (kept != null) 1f else fade.floatValue
        val tint = if (grey?.invoke() == true) seenGrey else null
        if (none) { if (standIn != null) drawRoundRect(blank, cornerRadius = r) else drawRoundRect(placeholderBrush(t.name, size), cornerRadius = r, colorFilter = tint) }
        else if (brush == null || a < 1f) drawRoundRect(if (Ink.light) Ink.line else Ink.raised, cornerRadius = r)
        if (brush == null) {}
        else if (abs(of.width - size.width) < 1.5f && abs(of.height - size.height) < 1.5f) drawRoundRect(brush, cornerRadius = r, alpha = a, colorFilter = tint)
        // Stretched, until it is fitted to this size.
        else { val x = size.width / of.width; val y = size.height / of.height; scale(x, y, Offset.Zero) { drawRoundRect(brush, size = of, cornerRadius = CornerRadius(r.x / x, r.y / y), alpha = a, colorFilter = tint) } }
    }) { if (none) { if (standIn != null) Box(Modifier.size(w, h), Alignment.Center) { standIn() } else PosterStandIn(t.name, w, h) } }
}

/** A watched title's picture: no colour, and 28% darker (the owner's choice of three). A filter of the paint's own, so no layer a card. */
private val seenGrey = androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f); for (row in 0..2) for (c in 0..2) this[row, c] *= .72f })

/** The tick a finished title wears at a poster's top right. */
@Composable
internal fun SeenTick(modifier: Modifier) = Box(modifier.padding(7.dp).size(22.dp).background(Ink.pandan, CircleShape).semantics { contentDescription = tr("Completed") }, Alignment.Center) { Icon(Icons.check, 13.dp, Ink.on) }

/** A soft two-colour wash, its colour picked by [name], so a row of titles without pictures isn't all one colour. */
private fun placeholderBrush(name: String, size: Size): Brush {
    val hue = ((name.hashCode() and 0x7fffffff) % 360).toFloat()
    val light = Ink.light
    val a = Color.hsl(hue, .38f, if (light) .82f else .24f)
    val b = Color.hsl((hue + 40f) % 360f, .42f, if (light) .70f else .14f)
    return Brush.linearGradient(listOf(a, b), Offset.Zero, Offset(size.width, size.height))
}

/** What stands in for a picture: the StreamLah mark, faint, and the title's name where there is room for it. */
@Composable
private fun PosterStandIn(name: String, w: Dp, h: Dp) {
    val light = Ink.light
    val ink = if (light) Color(0xFF0B0C0F) else Color(0xFFF5F1E8)
    val mark = remember(light) { markVector(ink.copy(alpha = .16f)) }
    val small = minOf(w, h)
    Box(Modifier.size(w, h)) {
        Image(rememberVectorPainter(mark), null, Modifier.align(if (h >= 90.dp) Alignment.TopStart else Alignment.Center)
            .padding(if (h >= 90.dp) small * .1f else 0.dp).size(small * if (h >= 90.dp) .32f else .5f))
        if (h >= 90.dp && w >= 60.dp && name.isNotBlank()) Txt(
            name, LocalType.current.label.copy(color = ink.copy(alpha = .9f), fontWeight = FontWeight.Bold),
            Modifier.align(Alignment.BottomStart).padding(horizontal = small * .09f, vertical = small * .1f), if (h >= 180.dp) 4 else 3,
        )
    }
}

/**
 * A saved title's mark: a ribbon in the accent hanging from a poster's top edge, as a bookmark in a book. A soft shadow
 * beneath keeps it seen on a poster of the accent's own colour, and in a light room.
 */
@Composable
fun Ribbon(modifier: Modifier = Modifier, width: Dp = 17.dp, height: Dp = 24.dp) {
    val said = tr("In Library")
    val accent = Ink.pandan
    Box(modifier.size(width + 2.dp, height + 3.dp).semantics { contentDescription = said }.drawWithCache {
        val w = width.toPx(); val h = height.toPx()
        fun ribbon(x: Float, y: Float) = Path().apply { moveTo(x, 0f); lineTo(x + w, 0f); lineTo(x + w, y + h); lineTo(x + w / 2, y + h * .76f); lineTo(x, y + h); close() }
        val shade = ribbon(1.dp.toPx(), 2.dp.toPx()); val mark = ribbon(0f, 0f)
        onDrawBehind { drawPath(shade, Color(0x73000000)); drawPath(mark, accent) }
    })
}

/** A word on a picture's corner; amber for a copy filmed in a cinema. */
@Composable
internal fun Tag(text: String, modifier: Modifier, warn: Boolean = false) = Txt(
    text, LocalType.current.small.copy(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = .4.sp),
    modifier.padding(6.dp).drawBehind { drawRoundRect(if (warn) Color(0xE6B26A00) else Color(0xBF000000), cornerRadius = CornerRadius(6.dp.toPx())) }.padding(horizontal = 6.dp, vertical = 2.dp),
)

/** A source's score as a poster shows it, "8.0", none where it gives none (0 is none, as some send that for unscored). */
fun shownStar(score: Double?): String? = score?.takeIf { it > 0 && it <= 10 }?.let { (kotlin.math.round(it * 10) / 10).toString() }

/** ★ 8.0 at a poster's corner: the star in gold, the number white, on the tags' dark. */
@Composable
internal fun ScoreTag(score: String, modifier: Modifier) = Txt(
    androidx.compose.ui.text.buildAnnotatedString {
        pushStyle(androidx.compose.ui.text.SpanStyle(color = Color(0xFFF5C542))); append("★ "); pop(); append(score)
    },
    LocalType.current.small.copy(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = .2.sp),
    modifier.padding(6.dp).drawBehind { drawRoundRect(Color(0xBF000000), cornerRadius = CornerRadius(6.dp.toPx())) }.padding(horizontal = 6.dp, vertical = 2.dp),
)

/** Whether the mouse is over it or the focus in it, told to [over]: a poster's languages are then said in full ([PosterTags]). */
internal fun Modifier.watched(over: androidx.compose.runtime.MutableState<Boolean>) = onFocusChanged { over.value = it.hasFocus }.pointerInput(over) {
    awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); if (e.changes.firstOrNull()?.type == PointerType.Mouse) { if (e.type == PointerEventType.Enter) over.value = true else if (e.type == PointerEventType.Exit) over.value = false } } }
}

/**
 * A poster's tags: its quality at the top left and DUB · SUB under it, as its source tells; and with Details from names (issue 53), what its name says:
 * its quality where the source tells none, the languages it is heard in under it (HI · KO, DUAL, MULTI; all of them by name while it is [over]), and the
 * parts or episodes out at its foot, or under those where its name or how far it was watched is there (not [low]). [start]: beside a ribbon; [starred]: a score shares the top.
 */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.PosterTags(t: Title, w: Dp, look: CardLook, start: Dp, starred: Boolean, over: Boolean, low: Boolean) {
    val facts = if (look.nameTags && !t.explored && !t.read) remember(t.whole) { factsIn(t.whole) } else null
    val q = (if (look.tags) qualityTag(t.quality) else null) ?: facts?.quality
    val d = if (look.tags) dubTag(t.dub) else null
    val heard = facts?.heard?.let { h -> if (over && facts.languages.isNotEmpty()) facts.languages.joinToString(listComma()) { tr(it) } else h }
    val lines = listOfNotNull(q?.let { it to ("CAM" in it) }, d?.let { it to false }, heard?.let { it to false }, facts?.parts?.takeIf { !low }?.let { it to false })
    // Only the first line shares the top with the score.
    if (lines.isNotEmpty()) Column(Modifier.align(Alignment.TopStart).padding(start = start)) {
        lines.forEachIndexed { i, (text, warn) -> Tag(text, if (i == 0) Modifier.widthIn(max = w - start - if (starred) 46.dp else 0.dp) else Modifier.widthIn(max = w - start).offset(y = (-6 * i).dp), warn) }
    }
    if (low) facts?.parts?.let { Tag(it, Modifier.align(Alignment.BottomEnd)) }
}

@Composable
fun PosterCard(t: Title, w: Dp, modifier: Modifier = Modifier, progress: Float? = null, onFocus: (() -> Unit)? = null, onLong: (() -> Unit)? = null, note: String? = null, /** Height over width. */ tall: Float = 1.5f, /** Whether a held one offers My list and Save to. */ keep: Boolean = true,
    /** Its mark at the corner, in the accent: an episode just out (New · E10), the day one is due (Fri 18). */ badge: String? = null,
    /** Finished (Completed): a tick at its other corner. */ done: Boolean = false, /** On a tracker's list: held, it can be moved there. */ tracked: Pair<Tracker, Listed>? = null,
    /** Whether a saved one wears its ribbon ([Ribbon]): not where everything shown is saved (Library, My list's rows). */ marks: Boolean = true,
    /** Posters being chosen (the Library's Select): whether this one is, a round mark at its corner saying so; null when not choosing. */ chosen: Boolean? = null,
    /** Its name as it is said here, where that isn't the one it is kept by (a film's in the app's language). */ called: String? = null,
    /** On a page of several sources' titles: a picture of the other shape than the card's is shown whole ([WholePoster]), not cut to it. */ whole: Boolean = false, /** With [whole]: its shape asked for at once, not once its picture is here. */ asks: Boolean = true, onClick: () -> Unit) {
    val type = LocalType.current
    val store = LocalStore.current
    val look = cardLook; val names = look.names
    // Saved already, here or from another source, or on a tracker's list: its ribbon, and what is at that corner goes beside it.
    val plain = if (marks) remember(t.name) { plainTitle(t.name) } else ""
    // Watched already, on whichever source or tracker: its tick in place of the ribbon, and grey where that is the look chosen.
    val watched = done || marks && look.seen != SeenLook.Plain && store.watchedMarks.has(t, plain)
    val grey = marks && watched && look.seen == SeenLook.Grey
    val saved = marks && (!watched || look.seen == SeenLook.Plain) && store.savedMarks.has(t, plain)
    val besideRibbon = if (saved) 26.dp else 0.dp
    // Held, it lifts out of its row (see Lift.kt), unless the page has something else for a long press.
    val lifter = LocalLifter.current
    val at = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val back = remember { FocusRequester() }
    val open by rememberUpdatedState(onClick)
    val pick = LocalPick.current
    val hold = onLong ?: lifter?.let { l -> { at[0]?.takeIf { it.isAttached }?.let { c -> l.now = Lift(t, c.boundsInRoot(), { open() }, keep, back, at, tracked, pick?.let { p -> { p(t) } }) }; Unit } }
    // Pressed, it gives (see pressable); under the mouse or a remote, it grows a little, and its name beneath moves down with it.
    val grown = remember { androidx.compose.animation.core.Animatable(0f) }; val over = remember { mutableStateOf(false) }
    Column(modifier.arrives().width(w)) {
        // Lifted out of its row, it isn't drawn here: read while drawing, so nothing composes, and no layer of its own (one a card, sixty on Home, cost a weak TV its frames).
        Box(Modifier.onPlaced { at[0] = it }.drawWithContent { if (lifter?.now?.token !== at) drawContent() }
            .focusRequester(back).then(if (look.nameTags || grey) Modifier.watched(over) else Modifier).pressable(look.corners, onFocus = onFocus, onLong = hold, grows = true, grown = grown, onClick = onClick)) {
            if (whole) WholePoster(t, w, w * tall, look.corners, if (grey) ({ !over.value }) else null, ask = asks)
            else Poster(t, w, w * tall, radius = look.corners, grey = if (grey) ({ !over.value }) else null)
            if (store.christmasDressed && christmasSnowed(t.key)) ChristmasCardSnow(w, Modifier.align(Alignment.TopStart))
            if (saved) Ribbon(Modifier.align(Alignment.TopStart).padding(start = 9.dp))
            // Its quality, DUB · SUB under it, at the top left (beside a ribbon); its score at the top right: as sites that show both do.
            val star = if (look.scores && !watched && chosen == null) shownStar(t.score) else null
            // A mark (Part 12, New · E10) and the score share the top when both fit; else the score goes under it, at the right, never over its words.
            if (badge != null) androidx.compose.ui.layout.Layout({
                Box(Modifier.padding(start = besideRibbon).padding(7.dp).widthIn(max = w - besideRibbon - if (watched) 44.dp else 14.dp).background(Ink.pandan, RoundedCornerShape(9.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Txt(badge, type.small.copy(color = Ink.on, fontWeight = FontWeight.Black), maxLines = 1)
                }
                if (star != null) ScoreTag(star, Modifier)
            }, Modifier.matchParentSize()) { parts, c ->
                val free = c.copy(minWidth = 0, minHeight = 0)
                val mark = parts[0].measure(free); val score = parts.getOrNull(1)?.measure(free)
                layout(c.maxWidth, c.maxHeight) {
                    mark.place(0, 0)
                    if (score != null) {
                        val along = mark.width - 7.dp.roundToPx() + score.width <= c.maxWidth
                        score.place(c.maxWidth - score.width, if (along) (mark.height - score.height) / 2 else mark.height - 10.dp.roundToPx())
                    }
                }
            }
            if (badge == null) PosterTags(t, w, look, besideRibbon, star != null, look.nameTags && over.value, low = names != Names.On && progress == null)
            if (star != null && badge == null) ScoreTag(star, Modifier.align(Alignment.TopEnd))
            if (watched && chosen == null) SeenTick(Modifier.align(Alignment.TopEnd))
            if (names == Names.On) Txt(called ?: look.nameOf(t), type.small.copy(color = Color.White), Modifier.align(Alignment.BottomStart).width(w).drawBehind {
                drawRoundRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))), Offset(0f, -18.dp.toPx()), Size(size.width, size.height + 18.dp.toPx()), CornerRadius(look.corners.toPx()))
            }.padding(start = 9.dp, end = 9.dp, top = 6.dp, bottom = 9.dp), 2)
            if (progress != null) Box(Modifier.align(Alignment.BottomStart).padding(8.dp).width(w - 16.dp).height(4.dp).drawWithContent {
                val r = CornerRadius(size.height / 2)
                drawRoundRect(Color(0xCC000000), cornerRadius = r)
                drawRoundRect(Ink.pandan, size = Size(size.width * progress, size.height), cornerRadius = r)
            })
            // Being chosen: a ring round it and a tick at its corner where it is, an empty round where it isn't.
            if (chosen != null) {
                if (chosen) Box(Modifier.matchParentSize().border(3.dp, Ink.pandan, RoundedCornerShape(look.corners)))
                Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(26.dp).semantics { selected = chosen }
                    .background(if (chosen) Ink.pandan else Color(0x66000000), CircleShape).border(2.dp, if (chosen) Ink.pandan else Color.White, CircleShape), Alignment.Center) {
                    if (chosen) Icon(Icons.check, 15.dp, Ink.on)
                }
            }
        }
        // The poster grows from its middle: room for what it grows below it (makesRoom).
        if (names == Names.Below || note != null) Column(Modifier.givesWay(grown, w * tall, look)) {
            if (names == Names.Below) Txt(called ?: look.nameOf(t), type.small.copy(color = Ink.ivory), Modifier.padding(top = 9.dp))
            if (note != null) Txt(note, type.small)
        }
    }
}

/** The words beneath a poster [h] tall, going down as it grows ([makesRoom]). On a computer smoothly, in a layer, with nothing placed again; elsewhere as they are placed, by whole dots: no layer a card. */
@Composable
internal fun Modifier.givesWay(grown: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, h: Dp, look: CardLook): Modifier {
    val on = LocalStore.current.platform
    return if (on.hasWindow && !on.isTv) graphicsLayer { translationY = grown.value * makesRoom(h.toPx(), on, look) }
        else offset { androidx.compose.ui.unit.IntOffset(0, (grown.value * makesRoom(h.toPx(), on, look)).roundToInt()) }
}

/** How far the words beneath a poster [h] tall go down as it grows: half its growth, and a little more for the ring; under a computer's mouse there is no ring, and it rises as well (pressable). */
internal fun androidx.compose.ui.unit.Density.makesRoom(h: Float, on: Platform, look: CardLook): Float =
    if (on.hasWindow && !on.isTv && !on.keyed && !look.thickRing) h * .03f - minOf(4.dp.toPx(), h * .03f) else h * .03f + 4.dp.toPx()

enum class Look { Primary, Plain, Quiet, /** What takes something away: its words in red. */ Danger }

@Composable
fun Button(text: String, icon: ImageVector? = null, look: Look = Look.Plain, modifier: Modifier = Modifier, enabled: Boolean = true, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    // Disabled keeps the focus: a remote waiting on it is not thrown elsewhere when it wakes.
    val fg = if (!enabled) Ink.mute else if (look == Look.Primary) Ink.on else if (look == Look.Danger) Ink.chili else Ink.ivory
    var lit by remember { mutableStateOf(false) }
    val ground = if (!enabled) Ink.line else when (look) { Look.Primary -> Ink.pandan; Look.Plain -> Ink.raised; Look.Quiet, Look.Danger -> Color.Transparent }
    Row(
        modifier.pressable(24.dp, if (look == Look.Primary) Ink.ivory else Ink.pandan, swells = enabled, onHover = { lit = it }, onLong = onLong?.let { l -> { if (enabled) l() } }, onClick = { if (enabled) onClick() })
            .background(ground, RoundedCornerShape(24.dp))
            // Brighter under a computer's mouse, beneath its words.
            .then(if (lit && enabled) Modifier.background(if (look == Look.Primary) Color.White.copy(alpha = if (Ink.light) .16f else .28f) else Ink.ivory.copy(alpha = .09f), RoundedCornerShape(24.dp)) else Modifier)
            .height(46.dp).padding(horizontal = 20.dp),
        Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, 18.dp, fg)
        if (text.isNotEmpty()) Txt(text, type.label.copy(color = fg))
    }
}

/**
 * The dark over a page behind a card of its own. A page ends above the keyboard ([imePadding]), so it is drawn on under the keys:
 * an iPhone's have round corners, and the page's light ground showed in them. [under]: the keyboard (a test's own).
 */
@Composable
fun Modifier.dimsPage(under: WindowInsets = WindowInsets.ime): Modifier = drawBehind { drawRect(Color(0xB3000000), size = Size(size.width, size.height + under.getBottom(this))) }

/** Beside the page; on a phone held upright, up from its edge. */
@Composable
fun BoxScope.panel(width: Dp, tall: Float): Modifier = if (LocalWide.current) Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(width) else Modifier.align(Alignment.BottomCenter).fillMaxWidth().imePadding().fillMaxHeight(tall)

/** How far [list]'s first thing has gone, between [from] and [to] of it: 0 to 1. */
/** How far [list]'s first item is scrolled from [from] to [to] pixels, 0 to 1. */
fun gone(list: androidx.compose.foundation.lazy.LazyListState, from: Float, to: Float) = if (list.firstVisibleItemIndex > 0) 1f else ((list.firstVisibleItemScrollOffset - from) / (to - from)).coerceIn(0f, 1f)
/** Beneath what stays at the top: what scrolls goes dark there, the further the darker, and softly at its edge. */
fun Modifier.headShade(list: androidx.compose.foundation.lazy.LazyListState, from: Dp, to: Dp, most: Float = 1f) = drawBehind {
    val a = gone(list, from.toPx(), to.toPx()) * most
    if (a > 0f) { val h = size.height + 26.dp.toPx(); drawRect(Brush.verticalGradient(0f to Ink.base.copy(alpha = .98f * a), size.height / h to Ink.base.copy(alpha = .96f * a), 1f to Ink.base.copy(alpha = 0f), endY = h), size = Size(size.width, h)) }
}
/** For a page whose buttons at its top are glass ([HeadBar]); none where the bar is always solid. */
@Composable
fun rememberHeadBehind(): Behind? = if (LocalStore.current.prefs.topBar == TopBar.Fixed) null else rememberBehind()
/** Goes as it is scrolled away. */
fun Modifier.fadesAway(list: androidx.compose.foundation.lazy.LazyListState, by: Dp) = graphicsLayer { alpha = 1f - gone(list, 0f, by.toPx()) }
/**
 * What stays at the top of a list on a phone, as the person chose ([TopBar]): dark once scrolled (Fades in), always dark
 * (Always solid), away while scrolling down and back on the way up, or gone up with the page. Once it is dark, what lies
 * beneath isn't pressed through it.
 */
@Composable
fun HeadBar(list: androidx.compose.foundation.lazy.LazyListState, edge: Dp, /** The page beneath, kept for buttons of glass ([rememberHeadBehind]). */ behind: Behind? = null, under: (@Composable () -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    val how = LocalStore.current.prefs.topBar
    val solid by remember(list, how) { derivedStateOf { how == TopBar.Fixed || how != TopBar.Scrolls && (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 300) } }
    var tall by remember { mutableIntStateOf(0) }
    // Hides: down a little puts it away, up a little brings it back; near the top it is always there.
    val away = remember { androidx.compose.animation.core.Animatable(0f) }
    if (how == TopBar.Hides) LaunchedEffect(list) {
        var was = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.collect { now ->
            val down = now.first > was.first || now.first == was.first && now.second > was.second
            val top = now.first == 0 && now.second < 200
            val want = if (top || !down) 0f else 1f
            if (want != away.targetValue) launch { away.animateTo(want, androidx.compose.animation.core.tween(220)) }
            was = now
        }
    } else LaunchedEffect(Unit) { away.snapTo(0f) }
    val shade = when (how) {
        TopBar.Fixed -> if (Ink.glass) Modifier.groundHere() else Modifier.background(Ink.base.copy(alpha = .97f))
        TopBar.Scrolls -> Modifier
        // Buttons of glass read by themselves: only the clock above them needs some dark.
        else -> Modifier.headShade(list, 30.dp, 300.dp, if (behind != null) .55f else 1f)
    }
    // [under]: a line of its own beneath the buttons (Explore's Nuvio | Add-ons | Explore on a phone), going as they go.
    Column(Modifier.fillMaxWidth().onSizeChanged { tall = it.height }.graphicsLayer {
            translationY = when (how) {
                TopBar.Hides -> -away.value * tall
                // With the page: as far up as the page has gone, and gone once its first part is.
                TopBar.Scrolls -> if (list.firstVisibleItemIndex > 0) -tall.toFloat() else -minOf(list.firstVisibleItemScrollOffset.toFloat(), tall.toFloat())
                else -> 0f
            }
        }.then(shade).then(if (solid) Modifier.pointerInput(Unit) { detectTapGestures { } } else Modifier).clearOfTop().padding(start = edge, end = edge, top = 10.dp, bottom = 6.dp)) {
        CompositionLocalProvider(LocalBehind provides behind) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically, content)
            if (under != null) { Spacer(Modifier.height(10.dp)); under() }
        }
    }
}
/** The way back, staying where it is over [list]; [end] (given its modifier) across from it, at its height; between them the page's [name] once it is scrolled away. */
@Composable
fun BackBar(nav: Nav, list: androidx.compose.foundation.lazy.LazyListState, name: NameBar? = null, /** The page beneath, for Down from the bar. */ page: FocusRequester? = name?.page, /** Where Down goes while the page is at its top: Play. */ start: FocusRequester? = null, end: @Composable (Modifier) -> Unit = {}) {
    if (LocalStore.current.platform.isTv) return
    val side = if (LocalWide.current) 8.dp else 14.dp
    // With a [name] the list draws the glass beneath it ([underBar]); what is under it isn't pressed through it.
    // The page's list fills the screen, so to the arrows nothing in it is below the bar: Down is told where to go.
    Box(Modifier.fillMaxWidth().then(if (page == null) Modifier else Modifier.focusProperties { down = if (start != null && list.firstVisibleItemIndex == 0 && name?.shown != true) start else page }).then(if (name == null) Modifier.headShade(list, 20.dp, 200.dp) else if (name.shown) name.ofBar.pointerInput(Unit) { detectTapGestures { } } else name.ofBar)) {
        if (name != null) BarName(name, Modifier.align(Alignment.TopCenter).clearOfTop().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(start = side + 52.dp, end = side + 52.dp, top = 12.dp, bottom = 4.dp))
        BackKey(nav, Modifier.clearOfTop().padding(start = side, top = 12.dp, bottom = 4.dp))
        end(Modifier.align(Alignment.TopEnd).clearOfTop().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End)).padding(end = side, top = 12.dp, bottom = 4.dp))
    }
}

/** Back, where there is no remote or key for it. Clear of the side a phone on its side has its camera and rounded corner on:
 *  there, it sat half off the glass, and was hard to press. */
@Composable
fun BackKey(nav: Nav, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    if (!LocalStore.current.platform.isTv) Box(modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)).semantics { contentDescription = tr("Back") }.pressable(20.dp) { onBack?.invoke() ?: nav.pop() }.size(40.dp).background(Ink.raised, RoundedCornerShape(20.dp)), Alignment.Center) { Icon(Icons.back, 18.dp, Ink.ivory) }
}

/** What a page is called, with the way back. */
@Composable
fun PageName(text: String, nav: Nav, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) =
    Row(modifier, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { if (!LocalPaned.current) BackKey(nav, onBack = onBack); Txt(text, LocalType.current.hero, maxLines = 2) }

/**
 * A row of chips or buttons that scrolls across: room around it for the ring the one in focus has (a TV's, thick, the
 * widest), which the scrolling would cut off at its ends, while what is in it stays in line with what is above it.
 */
@Composable
fun Modifier.scrollsAcross(state: androidx.compose.foundation.ScrollState = androidx.compose.foundation.rememberScrollState()): Modifier =
    layout { m, c ->
        val px = RING_ROOM.roundToPx()
        val p = m.measure(if (c.hasBoundedWidth) c.copy(minWidth = c.minWidth + 2 * px, maxWidth = c.maxWidth + 2 * px) else c)
        layout(p.width - 2 * px, p.height - 2 * px) { p.place(-px, -px) }
    }.horizontalScroll(state).focusGroup().padding(RING_ROOM)
private val RING_ROOM = 10.dp

@Composable
fun Chip(text: String, selected: Boolean, modifier: Modifier = Modifier, onLong: (() -> Unit)? = null, icon: ImageVector? = null, iconTint: Color? = null, /** After the words: a list to open, one to take away. */ after: ImageVector? = null, /** How many it holds, quietly after its name. */ count: Int? = null, /** Words after its name in a colour of their own: a season's score. */ tail: Pair<String, Color>? = null, /** It lies over a picture ([Modifier.overArt]). */ overArt: Boolean = false, onClick: () -> Unit) {
    val type = LocalType.current
    Row(
        modifier.pressable(18.dp, onLong = onLong, onClick = onClick).then(if (overArt && !selected) Modifier.overArt(RoundedCornerShape(18.dp)) else Modifier.background(if (selected) Ink.ivory else Ink.raised, RoundedCornerShape(18.dp))).height(36.dp).padding(start = if (icon != null) 12.dp else 15.dp, end = if (after != null) 11.dp else 15.dp),
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, 15.dp, iconTint ?: if (selected) Ink.base else Ink.ivory)
        Txt(text, type.small.copy(color = if (selected) Ink.base else Ink.ivory))
        if (count != null) Txt(count.toString(), type.small.copy(color = (if (selected) Ink.base else Ink.ivory).copy(alpha = .55f), fontSize = 11.sp))
        if (tail != null) Txt(tail.first, type.small.copy(color = if (selected) Ink.base else tail.second, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
        if (after != null) Icon(after, 14.dp, (if (selected) Ink.base else Ink.ivory).copy(alpha = .7f))
    }
}

/** A box typed into says so softly: on a computer, where its cursor blinks in it (a person's thick ring stays). */
private val softField: Boolean @Composable get() = LocalStore.current.platform.let { it.hasWindow && !it.isTv } && !cardLook.thickRing
/** A box for words: typed into ([on]), a ring in the accent; on a computer a little lighter with a quiet edge instead. */
@Composable
internal fun Modifier.fieldLook(on: Boolean, ground: Color, edge: Color, round: Dp): Modifier {
    val shape = RoundedCornerShape(round); val soft = on && softField
    return background(ground, shape).then(if (soft) Modifier.background(Ink.ivory.copy(alpha = .06f), shape).border(1.5.dp, Ink.ivory.copy(alpha = .34f), shape) else Modifier.border(2.dp, if (on) Ink.pandan else edge, shape))
}

/** Enter opens the keyboard's action; up and down leave the field on a remote. */
@Composable
fun Field(text: TextFieldState, hint: String, modifier: Modifier = Modifier, action: ImeAction = ImeAction.Search, numeric: Boolean = false, most: Int = 5, hidden: Boolean = false, /** Hidden while it is typed in, too: a private space's password. */ secret: Boolean = false, icon: ImageVector? = null, onClear: (() -> Unit)? = null, /** What was asked is still being looked for: the loading shape in the cross's place, which still clears. */ busy: Boolean = false, onPress: (() -> Unit)? = null, ground: Color = Ink.raised, /** Examples the empty field goes through after its hint, one at a time, as a ticker. */ ticker: List<String> = emptyList(), /** Where it searches, a small tag at its end (a service's name). */ badge: String? = null,
    /** Where Down goes, where the next row's place isn't found by looking below (a row of chips that scrolls). */ down: FocusRequester? = null,
    /** A name written large in the middle, as a profile's page shows it. */ large: Boolean = false,
    /** What it is, small over its words: one of a page's several. */ label: String? = null, /** Outlined: it isn't what it was. */ marked: Boolean = false,
    /** At its end, inside its pill and its ring: buttons that go with it (the Add box's Paste and Add). Pressed, not stops for a remote's focus: OK in the field does their work. */ end: (@Composable RowScope.() -> Unit)? = null, onSubmit: () -> Unit) {
    val type = LocalType.current
    val focus = LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    // On a remote, passing over a field must not bring the keyboard: OK does.
    val tv = LocalStore.current.platform.isTv
    var on by remember { mutableStateOf(false) }
    // Typed into with too little room above the keyboard (a phone held sideways): drawn again along the top (TypingAbove).
    val typed = remember(text) { Typed(text) }; typed.hint = hint; typed.icon = icon; typed.secret = secret || hidden && !on; typed.onClear = onClear
    LaunchedEffect(typed, on, tv) { if (on && !tv) TypingAbove.now = typed else if (TypingAbove.now === typed) TypingAbove.now = null }
    DisposableEffect(typed) { onDispose { if (TypingAbove.now === typed) TypingAbove.now = null } }
    // The field owns its text: a slow box can't put an older text back over newer keystrokes.
    // The system's keyboard comes to a field that takes text in: on a remote that begins with OK.
    var wanted by remember { mutableStateOf(false) }; var found by remember { mutableStateOf("") }
    val up = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    fun open() { onPress?.invoke(); wanted = true; keyboard?.show() }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val me = remember { FocusRequester() }; val cross = remember { FocusRequester() }
    // Right after the last letter goes on, to the cross where there is one, and nothing else does: it isn't a stop on the way down.
    var reach by remember { mutableStateOf(false) }; var onCross by remember { mutableStateOf(false) }
    BasicTextField(
        text,
        modifier.focusRequester(me).typedIn(typed).onGloballyPositioned { typed.bottom = it.boundsInWindow().bottom }.then(if (!tv) Modifier else Modifier.pointerInput(Unit) {
            // A click on a television: the keyboard, as OK brings it. A remote's passing over brings none.
            awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); if (waitForUpOrCancellation(PointerEventPass.Initial) != null) { runCatching { me.requestFocus() }; open() } }
        }).then(if (onPress != null) Modifier.pointerInput(Unit) { awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); onPress() } } else Modifier).onFocusChanged { if (it.isFocused && !on) found = text.text.toString(); if (!it.isFocused) wanted = false; on = it.isFocused }.onPreviewKeyEvent { e ->
            if (onCross && (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter)) false
            else if (e.type != KeyEventType.KeyDown) false else when (e.key) {
                Key.DirectionLeft -> if (onCross) { me.requestFocus(); true } else false
                // Past the cross, to what stands beside the box (Search's Filters); in Arabic that is on its left. With nothing there, it stays.
                Key.DirectionRight -> if (onCross) { focus.moveFocus(if (rtl) FocusDirection.Left else FocusDirection.Right); true } else if (text.selection.end < text.text.length) false else if (onClear != null && text.text.isNotEmpty()) { reach = true; cross.requestFocus(); true } else focus.moveFocus(FocusDirection.Right)
                // Taken even where there is nowhere to go: the cursor would jump to the start.
                Key.DirectionDown -> { if (down == null || !runCatching { down.requestFocus() }.getOrDefault(false)) focus.moveFocus(FocusDirection.Down); true }
                Key.DirectionUp -> { focus.moveFocus(FocusDirection.Up); true }
                Key.DirectionCenter, Key.ButtonA -> { open(); true }
                // Many remotes' OK is an Enter. One pressed on a box as it was found opens the keyboard; after typing it is done.
                Key.Enter, Key.NumPadEnter -> { if (tv && !up && text.text.toString() == found) open() else { found = text.text.toString(); onSubmit() }; true }
                else -> false
            }
        },
        inputTransformation = if (numeric) InputTransformation.maxLength(most).then { if (!asCharSequence().all { it.isDigit() }) revertAllChanges() } else null,
        // Dots, but for while it is typed into.
        outputTransformation = if (secret || hidden && !on) OutputTransformation { replace(0, length, "•".repeat(length)) } else null,
        textStyle = if (large) type.hero.copy(fontSize = 28.sp, lineHeight = 34.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center) else type.label.copy(fontSize = type.row.fontSize), lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(Ink.pandan),
        // A password's own kind of keyboard: one that neither learns it nor suggests it, and types it letter by letter rather than
        // as words it is still guessing (Gboard dropped the keyboard while a private space's password was typed in, Discord).
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) (if (hidden || secret) androidx.compose.ui.text.input.KeyboardType.NumberPassword else androidx.compose.ui.text.input.KeyboardType.Number) else if (hidden || secret) androidx.compose.ui.text.input.KeyboardType.Password else androidx.compose.ui.text.input.KeyboardType.Text, imeAction = action, showKeyboardOnFocus = !tv || wanted, autoCorrectEnabled = if (hidden || secret) false else null),
        onKeyboardAction = { keyboard?.hide(); onSubmit() },
        decorator = { inner ->
            Row(Modifier.height(if (label != null) 62.dp else 54.dp).fieldLook(on, ground, if (marked) Ink.pandan else if (icon != null) Ink.line else Color.Transparent, if (label != null) 16.dp else 27.dp).padding(start = if (label != null) 16.dp else 22.dp, end = if (end != null) 6.dp else if (label != null) 16.dp else 22.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                if (icon != null) Icon(icon, 20.dp, if (on && softField) Ink.ivory else Ink.mute)
                // Drawn along the top (TypingAbove): its words moved out of its own sight, so its handles, which go where it is, don't show under the bar's.
                Column(Modifier.weight(1f)) { if (label != null) Txt(label, type.small, Modifier.padding(bottom = 1.dp), 1)
                Box(Modifier.fillMaxWidth().then(if (typed.showing) Modifier.clipToBounds() else Modifier), if (large) Alignment.Center else Alignment.CenterStart) {
                    if (text.text.isEmpty()) { if (ticker.isEmpty()) Txt(hint, if (large) type.hero.copy(fontSize = 28.sp, lineHeight = 34.sp, color = Ink.mute) else type.label.copy(color = Ink.mute)) else Ticker(listOf(hint) + ticker) }
                    Box(if (typed.showing) Modifier.layout { m, c -> val p = m.measure(c); layout(p.width, p.height) { p.place(-p.width - 64, 0) } } else Modifier) { inner() }
                } }
                if (badge != null) Txt(badge, type.small.copy(color = Ink.mute), Modifier.border(1.dp, Ink.line, RoundedCornerShape(10.dp)).padding(horizontal = 9.dp, vertical = 3.dp))
                if (onClear != null && text.text.isNotEmpty()) Box(
                    Modifier.focusRequester(cross).onFocusChanged { onCross = it.isFocused; if (!it.isFocused) reach = false }.focusProperties { canFocus = reach }.pressable(18.dp) { me.requestFocus(); onClear() }.size(36.dp), Alignment.Center,
                ) { if (busy) Busy(Modifier.testTag("searching").size(20.dp)) else Icon(Icons.close, 17.dp, Ink.mute) }
                if (end != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { end() }
            }
        },
    )
}

/** How long a film runs, as its page says it: "2h 28m", "45m". */
fun runTime(minutes: Int) = if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"

@Composable
fun Meta(t: Title, minutes: Int? = null, modifier: Modifier = Modifier, /** Its age rating, in a box of its own. */ rating: String? = null) {
    val type = LocalType.current
    val parts = listOfNotNull(
        t.year?.toString(), t.type?.takeIf { it != OWN_PLAY }?.let { typeName(it) }, minutes?.takeIf { it > 0 }?.let(::runTime),
        qualityTag(t.quality), dubTag(t.dub), (if (t.ownBook) tr("Your books") else t.source.substringAfter('/')).takeUnless { t.explored },
    )
    Row(modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        t.score?.let { Txt("★ ${(it * 10).toInt() / 10.0}", type.small.copy(color = Ink.pandan)) }
        rating?.let { Txt(it, type.small.copy(color = Ink.ivory.copy(alpha = .86f)), Modifier.border(1.dp, Ink.ivory.copy(alpha = .45f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp)) }
        Txt(parts.joinToString("   "), type.small.copy(color = Ink.ivory.copy(alpha = .72f)))
    }
}

/** CloudStream's kind of a title its extension plays itself, not the player (a game): no kind it is said to be. */
const val OWN_PLAY = "CustomMedia"

fun typeName(t: String) = when (t) {
    "TvSeries" -> tr("Series"); "AsianDrama" -> tr("Drama"); "AnimeMovie" -> tr("Anime film"); "OVA" -> "OVA"; "Live" -> tr("Live"); "Anime" -> tr("Anime"); "Movie" -> tr("Movie"); "Cartoon" -> tr("Cartoon"); "Documentary" -> tr("Documentary"); "Manga" -> tr("Manga"); "Novel" -> tr("Novel"); else -> t
}

/** How wide a poster is: a computer is looked at from nearer than a TV, but its window is measured in more and smaller points. */
@Composable
fun cardWidth(row: Boolean = false, /** The one source whose titles these are, for its own size. */ source: String? = null): Dp =
    (if (LocalStore.current.platform.hasWindow) (if (LocalWide.current) 180.dp else 136.dp) else if (row && !LocalWide.current) 118.dp else 112.dp) * (LocalStore.current.prefs.posterSizeOn(LocalStore.current.platform) / 100f) * (if (LocalStore.current.prefs.compact) .9f else 1f) * sourceScale(source)

/** The most a TV's Keep watching, and the posters on its pages, grow by [Prefs.posterSizeOn] alone, in hundredths: bigger, they filled the screen (a TV user, December 2026). Chosen for themselves ([PosterLook.watchSize], [PosterLook.gridSize]), they go on to 200. */
const val WATCH_MOST = 160
const val GRID_MOST = 150
/** How big Keep watching's cards are here, in hundredths. */
fun Prefs.watchSizeOn(platform: Platform) = posterSizeOn(platform).let { if (!platform.isTv) it else if (posters.watchSize > 0) posters.watchSize else minOf(it, WATCH_MOST) }

/** A poster on a page of them ([filling]): [least] wide, and no wider than [most]. */
class GridCard(val least: Dp, val most: Dp = Dp.Infinity)
/**
 * How big posters are on a page of them, of [source] alone or of several. On a TV they are widened to fill the line, and big ones by so much
 * (two across where three just didn't fit) that one was most of the screen: there they stop at [GRID_MOST] unless a size was chosen for them, and are at any size
 * at most a little wider than Home's are, one more in the line instead (beside Search's keys, 150% alone was widened to 246 where Home's are 186: the owner's projector).
 */
@Composable
fun gridCard(source: String? = null): GridCard {
    val store = LocalStore.current; val p = store.prefs; val w = cardWidth(source = source)
    if (!store.platform.isTv) return GridCard(w)
    val scale = sourceScale(source); val now = p.posterSizeOn(store.platform) * scale
    val size = if (p.posters.gridSize > 0) p.posters.gridSize * scale else minOf(now, GRID_MOST.toFloat())
    val least = w * (size / now)
    return GridCard(least, least * (124f / 112f * 1.15f))
}

/** Which kind of device this is, for its own poster size ([PosterLook.sizes]): a tablet is a phone's. */
fun Platform.screenKind() = if (isTv) "tv" else if (hasWindow) "computer" else "phone"
/** How big posters are on this kind of device, in hundredths. */
fun Prefs.posterSizeOn(platform: Platform) = posters.sizes[platform.screenKind()] ?: posterSize
/** [p] with this kind of device's poster size [n]. */
fun Prefs.withPosterSize(platform: Platform, n: Int) = copy(posters = posters.copy(sizes = posters.sizes + (platform.screenKind() to n)))

/** How big a source's posters are beside the others' ([Prefs.posterSizes]). */
@Composable
fun sourceScale(source: String?): Float = source?.let { LocalStore.current.prefs.posterSizes[it] }?.let { it / 100f } ?: 1f

/** The sizes posters can be, in hundredths. A look's code (LookCode) has room for eight of them ([codedSizes]). */
val posterSizes = listOf(70, 80, 90, 100, 115, 130, 150, 160, 180, 200)
/** Those a look's code can say, in 3 bits and in this order for good: codes already shared are read by it. */
val codedSizes = listOf(70, 80, 90, 100, 115, 130, 150, 200)

/** Whether a picture is wider than tall, by its address: once known, a row is laid out right from its first frame. */
/** Its rows stand as books do, whatever shape their pictures are: Audiobooks' Home (its sites' covers are often wide thumbnails). */
val LocalStanding = androidx.compose.runtime.staticCompositionLocalOf { false }

object Shapes {
    val wide = androidx.compose.runtime.snapshots.SnapshotStateMap<String, Boolean>()
    /** How each source's last row was laid out: what its next one starts as, until its own pictures are known. */
    private val last = HashMap<String, Boolean>()
    /**
     * Whether a row (or a grid) of [titles] is laid out for wide pictures: most of its first ones are. By its first alone, a row turned over
     * with each refresh that put another title first, and Keep watching with each title watched (Sandeep, Discord). Until enough of them are
     * known it stays as it was, or as its source's last row; a channel's are wide until then. A picture that doesn't load says nothing.
     */
    @Composable fun row(titles: List<Title>, /** One source's go as was chosen for it above Search ([Store.acrossOf]); not Keep watching, which is only by chance all of one. */ asChosen: Boolean = true): Boolean {
        if (LocalStanding.current) return false
        val store = LocalStore.current; val context = LocalPlatformContext.current
        if (asChosen) titles.firstOrNull()?.source?.let { s -> store.acrossOf(s)?.takeIf { titles.all { it.source == s } } }?.let { return it }
        val first = titles.take(6).filter { !it.poster.isNullOrBlank() }
        if (first.isEmpty()) return false
        val source = first[0].source.takeIf { s -> first.all { it.source == s } }
        fun stands(t: Title) = upright(t) || store.coverOf(t) != null
        val urls = first.map { it.poster }
        val done = remember(urls) { mutableStateOf(false) }
        LaunchedEffect(urls) { coroutineScope { for (t in first) if (!stands(t)) launch { measure(context, t, t.poster!!) } }; done.value = true }
        val now = remember(first) { derivedStateOf {
            val known = first.mapNotNull { if (stands(it)) false else wide[it.poster!!] }; val lie = known.count { it }; val stand = known.size - lie
            when { lie * 2 > first.size -> true; stand * 2 >= first.size -> false; done.value && known.isNotEmpty() -> lie > stand; else -> null }
        } }.value
        val was = remember(source) { arrayOfNulls<Boolean>(1) }
        SideEffect { if (now != null) { was[0] = now; if (source != null) last[source] = now } }
        return now ?: was[0] ?: source?.let { last[it] } ?: (first[0].type == "Live")
    }
    /**
     * Whether a page of [titles] from several sources is laid out for wide pictures: most of its first ones have them. Upright until
     * that is known; those that come at its end change nothing.
     */
    @Composable fun most(titles: List<Title>): Boolean {
        val store = LocalStore.current; val first = titles.take(12)
        val context = LocalPlatformContext.current
        // One with a sharper poster found has that, and it stands.
        fun stands(t: Title) = upright(t) || store.coverOf(t) != null
        LaunchedEffect(first.map { it.poster }) { for (t in first) if (!stands(t)) launch { measure(context, t, t.poster!!) } }
        // Derived: the map tells every reader of each picture measured, and few change this.
        return remember(first) { derivedStateOf { first.count { !stands(it) && wide[it.poster!!] == true } * 2 > first.size } }.value
    }
    /** Whether any of the first of [titles] has a wide picture, as far as [most] or [row] has looked. */
    @Composable fun any(titles: List<Title>): Boolean {
        val store = LocalStore.current; val first = titles.take(24)
        return remember(first) { derivedStateOf { first.any { !upright(it) && store.coverOf(it) == null && wide[it.poster!!] == true } } }.value
    }
    /** Whether [t]'s own picture is wide; null until it is known. */
    @Composable fun one(t: Title, /** Looked at for this alone; else known once its card has it ([Poster]), with nothing more asked for. */ ask: Boolean = true): Boolean? {
        if (upright(t) || LocalStore.current.coverOf(t) != null) return false
        val url = t.poster!!; val context = LocalPlatformContext.current
        if (ask) LaunchedEffect(url) { measure(context, t, url) }
        return remember(url) { derivedStateOf { wide[url] } }.value
    }
    /** Known without looking: Explore's posters all stand. */
    private fun upright(t: Title) = t.poster.isNullOrBlank() || t.explored
    /** Whether [t]'s picture at [url] is wide, by looking at it once; null where it doesn't load. */
    suspend fun measure(context: coil3.PlatformContext, t: Title, url: String): Boolean? {
        wide[url]?.let { return it }
        val r = SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).poster(t, url).size(64, 64).scale(Scale.FIT).memoryCacheKey("shape:$url").build()) as? SuccessResult ?: return null
        return note(url, r.image)
    }
    /** The picture at [url] is this: whether it is wide, kept. */
    fun note(url: String, image: coil3.Image): Boolean {
        val lies = image.width > image.height * 1.05f
        if (wide[url] != lies) { if (wide.size > 3000) wide.clear(); wide[url] = lies }
        return lies
    }
    /** A poster by its very address, which some sources (VMovies) give as a title's wide picture: small, and with its name on it. */
    fun poster(url: String?) = url != null && "metahub.space/poster/" in url
}
/** As wide as a poster is tall, near enough. */
fun wideCard(w: Dp) = w * 1.55f
/** A card's height over its width, for wide pictures or posters. */
fun cardTall(across: Boolean) = if (across) .5625f else 1.5f

/** [t]'s picture on a card [w] by [h]. Of the other shape than the card's, all of it is shown in the middle of a plain tile, where filling the card would cut most of it away. */
@Composable
fun WholePoster(t: Title, w: Dp, h: Dp, radius: Dp, grey: (() -> Boolean)? = null, or: List<String?> = emptyList(), /** As [Shapes.one] has it. */ ask: Boolean = true) {
    val across = h > w; val lies = Shapes.one(t, ask)
    if (lies == null || lies != across) return Poster(t, w, h, radius = radius, grey = grey, or = or)
    Box(Modifier.size(w, h).background(if (Ink.light) Ink.line else Ink.raised, RoundedCornerShape(radius)), Alignment.Center) {
        Poster(t, if (across) w else h / 1.5f, if (across) w * .5625f else h, radius = if (across) 0.dp else radius, grey = grey)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TitleRow(name: String, items: List<Title>, cardW: Dp, edge: Dp, onFocus: (Title) -> Unit, first: FocusRequester? = null, progress: ((Title) -> Float?)? = null, back: Pair<String?, FocusRequester>? = null, pager: Pager? = null, note: ((Title) -> String?)? = null, onLong: ((Title) -> Unit)? = null, /** Each one's mark at its corner ([PosterCard]). */ badge: ((Title) -> String?)? = null, onAll: (() -> Unit)? = null, /** Whose the row is, small after its name (an add-on's, in Explore). */ whose: String? = null, /** Before its name, the tracker whose list it is. */ mark: Tracker? = null, /** Finished: a tick at its corner ([PosterCard]). */ done: ((Title) -> Boolean)? = null, /** Saved ones wear their ribbon ([PosterCard]): not in a row of what is saved. */ marks: Boolean = true,
    /** Between its name and its cards ([ShelfChips]), given the cards for the focus to go to; and which of several lists it shows: another, and it starts at its first. */ under: (@Composable (FocusRequester) -> Unit)? = null, which: String? = null, onOpen: (Title) -> Unit) {
    val type = LocalType.current
    val state = rememberAheadState()
    if (which != null) { var was by remember { mutableStateOf(which) }; LaunchedEffect(which) { if (was != which) { was = which; state.scrollToItem(0) } } }
    // Titles that come after the row showed (its first page asked for as it opened): it starts at the first of them. A list keeps
    // in view what it showed, and that was the placeholder after where they came, so it was left scrolled to the end.
    var had by remember { mutableStateOf(items.isNotEmpty()) }
    LaunchedEffect(items.isNotEmpty()) { if (items.isNotEmpty() && !had) { had = true; state.scrollToItem(0) } }
    // The next page is asked for before the end comes into view.
    if (pager != null) LaunchedEffect(state, pager) {
        snapshotFlow { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to pager.items.size }.collect { (last, size) -> if (pager.failed == null && last >= size - 5) pager.next() }
    }
    // A row seen for the first time on its page comes in as a wave of its own.
    // Compact (Settings → Appearance → Home): rows and cards closer together, so more fits.
    val tight = LocalStore.current.prefs.compact
    val cards = remember { FocusRequester() }
    Arrives(on = { it?.first(name) == true }) {
    Column(Modifier.padding(bottom = if (tight) 10.dp else 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = if (tight) 6.dp else 10.dp).height(32.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            if (mark != null) TrackerLogo(mark, 22.dp, Modifier.padding(end = 9.dp))
            if (whose == null) Txt(said(name), type.row, Modifier.weight(1f))
            else Row(Modifier.weight(1f), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Txt(said(name), type.row, Modifier.weight(1f, fill = false)); Txt(whose, type.small.copy(color = Ink.mute)) }
            // At the right edge, so a remote moving up and down the rows passes it by.
            // Left from it goes into its own row, where nothing beside it took a remote up to whatever was nearest above (Search's
            // filters, on the projector).
            if (onAll != null) Row(Modifier.focusProperties { left = cards }.pressable(16.dp, onClick = onAll).padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Txt(tr("View more"), type.small); Icon(Icons.forward, 14.dp, Ink.mute) }
        }
        under?.invoke(cards)
        // A row of one source's titles is as big as that source's are.
        val one = items.firstOrNull()?.source?.takeIf { s -> items.all { it.source == s } }; val cardW = cardW * sourceScale(one)
        // Each picture is whole, whatever the row's shape: one of the other was cut to it, on a TV worst (December 2026). (Audiobooks' covers are cut to stand, on purpose.)
        val mixed = one == null && !LocalStanding.current
        // What is saved is of any source: shaped as most of it is.
        val across = if (which != null && mixed) Shapes.most(items) else Shapes.row(items); val w = if (across) wideCard(cardW) else cardW; val tall = if (across) .5625f else 1.5f
        Sideways(state, cardW * .75f) { Margins(edge, edge) { LazyRow(
            Modifier.focusRequester(cards).focusRestorer(first ?: FocusRequester.Default).focusGroup(), state,
            contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(if (tight) 9.dp else 14.dp),
        ) {
            // By source and address: two sources can have the same one ("/1").
            items(items.size, key = { items[it].key }, contentType = { 0 }) { i ->
                val t = items[i]
                PosterCard(t, w, (if (i == 0 && first != null) Modifier.focusRequester(first) else Modifier).then(if (back != null && back.first == name + t.key) Modifier.focusRequester(back.second) else Modifier), progress?.invoke(t), { onFocus(t) }, onLong?.let { { it(t) } }, note?.invoke(t), tall, keep = t.source != TRACKED, badge = badge?.invoke(t), done = done?.invoke(t) == true, marks = marks, whole = !LocalStanding.current, asks = mixed) { onOpen(t) }
            }
            if (pager != null && pager.more) item(key = " more", contentType = 1) { Bone(Modifier.size(w, w * tall), 10.dp) }
        } } }
    }
    }
}

@Composable
fun Busy(modifier: Modifier = Modifier, on: Color = Ink.pandan, width: Dp = 54.dp, blob: Dp = 26.dp) {
    // A blob that turns and changes shape, one to the next; the only animation that runs while waiting.
    // Drawn as big as the smaller side of its box allows, so a caller's size(18.dp) makes it small.
    val phase = rememberLoop(0f, BLOBS.size.toFloat(), BLOBS.size * 700)
    val path = remember { Path() }
    // A layer of its own: each of its frames draws it alone again, not all that is around it (the player's controls and picture, on the
    // projector most of each frame while a seek waited, 50 ms and more a frame).
    Canvas(modifier.size(width, blob).graphicsLayer()) {
        val p = phase.value; val k = p.toInt() % BLOBS.size; val f = p - p.toInt()
        // Each shape holds a moment, then turns into the next, easing in and out.
        val m = ((f - .35f) / .65f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        val from = BLOBS[k]; val to = BLOBS[(k + 1) % BLOBS.size]
        val turn = (p * 40f + (k + m) * 90f) * (PI / 180).toFloat()
        val r = minOf(size.width, size.height) / 2; val c = center
        path.reset()
        val steps = 96
        for (i in 0..steps) {
            val a = i * 2 * PI.toFloat() / steps
            val d = from.at(a) * (1 - m) + to.at(a) * m
            val x = c.x + r * d * cos(a + turn); val y = c.y + r * d * sin(a + turn)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, on)
    }
}

/** The shapes [Busy] goes through: [lobes] bumps around it, [depth] how deep. Never more than 1 from the middle. */
private class Blob(val lobes: Int, val depth: Float) {
    fun at(a: Float) = (1 + depth * cos(lobes * a)) / (1 + abs(depth))
}
private val BLOBS = listOf(Blob(10, .09f), Blob(9, .12f), Blob(5, .07f), Blob(2, .28f), Blob(8, .06f), Blob(4, .16f), Blob(2, .14f))

/** A placeholder where something will be. Still on small boxes; elsewhere it breathes, redrawn and never recomposed. */
@Composable
fun Bone(modifier: Modifier, radius: Dp = 8.dp) {
    val still = LocalStore.current.still
    val glow = if (still) null else androidx.compose.animation.core.rememberInfiniteTransition().animateFloat(
        .55f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900), androidx.compose.animation.core.RepeatMode.Reverse),
    )
    Box(modifier.drawBehind { drawRoundRect(Ink.lineAt(.75f * (glow?.value ?: .8f)), cornerRadius = CornerRadius(radius.toPx())) })
}

@Composable
/** A title's cast; [onPerson], where given, opens what else one of them was in. */
fun CastRow(people: List<Person>, of: Title, edge: Dp, onPerson: ((Person) -> Unit)? = null) {
    val type = LocalType.current
    Column(Modifier.padding(bottom = 26.dp)) {
        Txt(if (of.source == ANILIST) tr("Characters") else if (of.read) tr("Made by") else tr("Cast"), type.row, Modifier.padding(start = edge, bottom = 14.dp))
        Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            // Someone can be in it twice: two roles (Plex, Jellyfin), or its actor and its director.
            items(people.size, key = { "$it " + people[it].name }, contentType = { 0 }) { i ->
                val p = people[i]
                Column(Modifier.width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(if (onPerson != null) Modifier.pressable(42.dp, grows = true) { onPerson(p) } else Modifier, Alignment.Center) {
                        Poster(of, 84.dp, 84.dp, url = p.picture, radius = 42.dp)
                        if (p.picture == null) Txt(p.name.take(1).uppercase(), type.title.copy(color = Ink.mute))
                    }
                    Txt(p.name, type.small.copy(color = Ink.ivory), Modifier.padding(top = 9.dp))
                    p.role?.let { Txt(it, type.small, Modifier.padding(top = 2.dp)) }
                }
            }
        } }
    }
}

/** A source's logo, or its first letter. */
@Composable
fun Logo(url: String?, name: String, size: Dp) {
    val blank = remember(name) { Title(name, "", "") }
    // No icon, or one that won't load (twice): the source's first letter, as where it has none, never a picture forever on its way.
    Poster(blank, size, size, url = url, radius = size / 4) { Txt(name.take(1).uppercase(), LocalType.current.row.copy(color = Ink.pandan)) }
}

/**
 * What a Keep watching card says under its title, a line each: where it is and how much is left ([part] of it seen). Also the
 * home screen's Continue widget's (Widgets.kt).
 */
fun watchedLine(p: Progress, part: Float): List<String> {
    val left = (p.durationMs - p.positionMs) / 60_000
    // A manga's place is in pages read, of pages.
    val reading = p.title.read
    // A manga's place: its chapter by number (names run long), and the page; the page first where the chapter has only a name.
    // A novel's: how much of the chapter is read.
    val page = if (reading && part > 0f && !p.caughtUp && p.positionMs < p.durationMs) (if (p.title.type == NovelParts.KIND) tr("{1}% read", p.positionMs * 100 / p.durationMs) else tr("Page {1} of {2}", p.positionMs, p.durationMs)) else null
    return if (reading) (p.number?.let { listOfNotNull(tr("Chapter {1}", it), page) } ?: listOfNotNull(page, p.episode?.takeIf { it != p.title.name }))
        .ifEmpty { listOfNotNull(if (!p.caughtUp && !p.newEpisode) tr("Up next") else null) }
        else listOfNotNull((if (p.title.spoken) p.number?.let { tr("Chapter {1}", it) } else place(p.season, p.number)) ?: p.episode?.takeIf { it != p.title.name }, if (part > 0f && !p.caughtUp && left > 0) tr("{1} min left", left) else if (!p.caughtUp && !p.newEpisode && part == 0f) tr("Up next") else null)
}

/** How big a [PlaceMark] is. */
private val PLACE = 24.dp

/** A card's place in the person's order, at its corner; the first in the accent. A [WatchCard] under it is told ([WatchCard]'s placed). */
@Composable
fun PlaceMark(i: Int, posters: Boolean) = Box(Modifier.padding(if (posters) 6.dp else 8.dp).size(PLACE).background(if (i == 0) Ink.pandan else Color.Black.copy(alpha = .7f), RoundedCornerShape(8.dp)), Alignment.Center) {
    Txt((i + 1).toString(), LocalType.current.small.copy(color = if (i == 0) Ink.on else Color.White, fontWeight = FontWeight.Black, fontSize = 12.sp))
}

/** Where a person stopped: the episode's own picture (or, [posters], the title's poster), how far, and what is next. */
@Composable
fun WatchCard(p: Progress, w: Dp, now: Long, modifier: Modifier = Modifier, onFocus: () -> Unit, onLong: () -> Unit, posters: Boolean = false, /** Wide, the title's own picture before the episode's. */ backdrops: Boolean = false,
    /** An episode out today: its mark (New · E10), over New episode's. */ fresh: String? = null, /** Its place in an order is drawn at its corner ([PlaceMark]): its mark goes clear of it, under it on a narrow poster, else beside it. */ placed: Boolean = false, onClick: () -> Unit) {
    val type = LocalType.current
    val h = if (posters) w * 1.5f else w * .5625f
    // A channel has no place to come back to: it is on now.
    val live = p.title.type == "Live"
    val part = if (!live && p.durationMs > 0) (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f
    // Under the mouse or a remote it grows a little, as a poster does, and the words beneath move down with it.
    val grown = remember { androidx.compose.animation.core.Animatable(0f) }
    Column(modifier.width(w)) {
        val look = cardLook
        Box(Modifier.pressable(look.corners + 2.dp, onFocus = onFocus, onLong = onLong, grows = true, grown = grown, onClick = onClick)) {
            // A poster is tall: the episode's wide picture would be cut to a strip of it.
            // The episode's picture found for its page (TMDB's, IMDb's) where its source gave none: a source's own art may be its poster or its title's picture
            // (CineTv's Naruto had only its poster, though its page showed each episode's).
            val store = LocalStore.current
            val order = store.watchPictures(p, posters, backdrops)
            if (posters && !LocalStanding.current && p.title.poster != null) WholePoster(p.title, w, h, look.corners, or = order)
            else Poster(p.title, w, h, url = order.firstOrNull { it != null }, radius = look.corners + if (posters) 0.dp else 2.dp, or = order)
            // On a narrow poster it keeps within it, a long word cut rather than over the edge.
            if (fresh != null || p.newEpisode || p.caughtUp) Box(
                Modifier.align(Alignment.TopStart).padding(start = if (placed && !posters) PLACE + 5.dp else 0.dp, top = if (placed && posters) PLACE + 5.dp else 0.dp).padding(if (posters) 6.dp else 8.dp).widthIn(max = w - (if (posters) 12.dp else 16.dp) - if (placed && !posters) PLACE + 5.dp else 0.dp).background(if (fresh != null || p.newEpisode) Ink.pandan else Color(0xD9000000), RoundedCornerShape(9.dp)).padding(horizontal = if (posters) 7.dp else 9.dp, vertical = 4.dp),
            ) { Txt(fresh ?: if (p.newEpisode) tr("New episode") else tr("Caught up"), type.small.copy(color = if (fresh != null || p.newEpisode) Ink.on else Color.White, fontWeight = if (fresh != null) FontWeight.Black else null)) }
            if (part > 0f && !p.caughtUp) Box(Modifier.align(Alignment.BottomStart).padding(9.dp).size(w - 18.dp, 4.dp).drawBehind {
                val r = CornerRadius(size.height / 2)
                drawRoundRect(Color(0xB3000000), cornerRadius = r); drawRoundRect(Ink.pandan, size = Size(size.width * part, size.height), cornerRadius = r)
            })
        }
        Column(Modifier.givesWay(grown, h, look)) {
        Txt(p.title.name, type.small.copy(color = Ink.ivory), Modifier.padding(top = 9.dp))
        val line = watchedLine(p, part)
        if (live) Box(Modifier.padding(top = 4.dp).background(Color(0x33FF3B30), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) { Txt(capitals(tr("Live")), type.small.copy(color = Color(0xFFFF453A), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = androidx.compose.ui.unit.TextUnit(.5f, androidx.compose.ui.unit.TextUnitType.Sp))) }
        // Under a poster there is room for little across: where it is, then how much is left, each a line.
        else if (posters) line.forEach { Txt(it, type.small, Modifier.padding(top = 1.dp)) }
        else Txt(line.joinToString("  ·  "), type.small, Modifier.padding(top = 1.dp))
        }
    }
}

/** The status bar where it shows, and a camera's notch, as room inside a list: what scrolls slides under rather than being cut. */
@Composable
fun barHeight(): Dp = LocalStore.current.platform.topBar + WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()
/**
 * The phone's own bars and the notch, without the keyboard (which `safeDrawing` has in it): for what lies over a video. Typing in the
 * party's chat beside it, the player's bar went up by the keyboard's height, onto the title.
 */
val screenEdges: WindowInsets @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)
@Composable
fun Modifier.clearOfTop() = padding(top = LocalStore.current.platform.topBar).windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top))

/** Scrolls what takes the focus to inside the page's margins, not only just onto the screen. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Margins(before: Dp, after: Dp, /** At once, not sliding there: a slow TV draws a frame rather than twenty ([TvHome]). */ snapped: Boolean = false, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val spec = remember(before, after, density, snapped) {
        val a = with(density) { before.toPx() }; val b = with(density) { after.toPx() }
        fun distance(offset: Float, size: Float, containerSize: Float): Float = when {
            // Bigger than the room between the margins: its start matters.
            size > containerSize - a - b -> if (offset in 0f..a) 0f else offset - minOf(a, maxOf(0f, containerSize - size))
            offset < a -> offset - a
            offset + size > containerSize - b -> offset + size - (containerSize - b)
            else -> 0f
        }
        if (snapped) object : androidx.compose.foundation.gestures.BringIntoViewSpec {
            @Suppress("OVERRIDE_DEPRECATION") override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> = androidx.compose.animation.core.snap()
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = distance(offset, size, containerSize)
        } else object : androidx.compose.foundation.gestures.BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = distance(offset, size, containerSize)
        }
    }
    CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides spec, content = content)
}

/** A category of a source: what it is about as a small coloured picture, its name beside it. [label] is the source's own word, for the picture. */
@Composable
fun CategoryTile(name: String, label: String = name, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    val mark = remember(label, Labels.meant) { markOf(label) }
    val round = RoundedCornerShape(16.dp); val badge = RoundedCornerShape(11.dp)
    // As wide as its name: names run from two characters to three words.
    Row(modifier.pressable(16.dp, onClick = onClick).height(56.dp).widthIn(min = 120.dp)
        .background(Ink.raised, round)
        .background(Brush.horizontalGradient(listOf(mark.hue.copy(alpha = if (Ink.light) .10f else .16f), Color.Transparent)), round)
        .border(1.dp, Ink.line, round).padding(start = 9.dp, end = 20.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).background(Brush.linearGradient(listOf(lerp(mark.hue, Color.White, .18f), lerp(mark.hue, Color.Black, .28f))), badge)
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .32f), Color.White.copy(alpha = .04f))), badge), Alignment.Center) {
            Icon(mark.icon, 20.dp, Color.White)
        }
        Txt(name, type.label)
    }
}

/** A panel that comes in from the side, or from below on a phone held upright, and goes back the same way; what is behind it darkens softly. [content] puts the slide on the panel itself. */
@Composable
fun <T : Any> BoxScope.Slides(value: T?, /** Out of this place on the screen instead, as a card beside it, where it [pops] ([growsFrom]). */ from: androidx.compose.ui.geometry.Offset? = null, pops: Boolean = false, content: @Composable BoxScope.(T, Modifier) -> Unit) {
    // What it showed stays while it goes.
    var last by remember { mutableStateOf(value) }
    if (value != null) last = value
    // Where it came from is where it goes back to; one shown in another's place (a question a menu asks) stays there, unless it is too long for a card.
    val out = remember { arrayOf(from) }; val was = remember { booleanArrayOf(false) }
    if (value != null && !was[0]) out[0] = from.takeIf { pops } else if (value != null && !pops) out[0] = null
    was[0] = value != null
    val wide = LocalWide.current
    androidx.compose.animation.AnimatedVisibility(value != null, Modifier.matchParentSize(), enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)), exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200))) {
        val slide = out[0]?.let { growsFrom(it) } ?: if (Ink.springs) springsIn(wide) else Modifier.animateEnterExit(
            enter = if (wide) androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it } else androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(280, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it },
            exit = if (wide) androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(200)) { it } else androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(220)) { it },
        )
        CompositionLocalProvider(LocalPopsFrom provides out[0]) { Box(Modifier.fillMaxSize()) { last?.let { content(it, slide) } } }
    }
}

/**
 * A drawer: beside the page, or up from the bottom of a phone held upright. Put it in [Slides] and give it the slide.
 * On a phone it has a handle: held by it, it follows the finger exactly; let go, it springs back, or goes on down from
 * there and only then closes (closing at once while it sprang back jerked it). With [grows] it also goes up to the whole
 * screen, as it does for the keyboard. [fit]: only as tall as what it holds, up to [tall] of the screen. Beside the page it is
 * [width] wide, or [share] of the window where that is less.
 */
@Composable
fun BoxScope.Drawer(
    close: () -> Unit, slide: Modifier, width: Dp, share: Float = 1f, tall: Float = .8f, fit: Boolean = false, grows: Boolean = false,
    ground: Color = Ink.panel, edge: Color? = null, scrim: Color = Color(0x99000000), outside: (() -> Unit)? = close, modifier: Modifier = Modifier, arrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    val wide = LocalWide.current
    // Frosted, over a page kept for it: what is behind is darkened half as much, to be seen through it. One of its own colour stays that.
    val frosted = LocalBehind.current != null && ground == Ink.panel
    // Over a video, or where a device can't blur, a thick pane of glass.
    val glassed = Ink.glass && ground == Ink.panel; val based = Ink.glass && ground == Ink.base
    Box(Modifier.fillMaxSize().background(if (frosted) scrim.copy(alpha = scrim.alpha / 2) else scrim).clickable(null, null) { outside?.invoke() }.focusProperties { canFocus = false })
    // A short menu: a card beside what was pressed.
    val pops = LocalPopsFrom.current
    val shape = if (pops != null) RoundedCornerShape(26.dp) else if (wide) RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    var full by remember { mutableStateOf(false) }
    val typing = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    val pull = remember { androidx.compose.animation.core.Animatable(0f) }
    val moves = rememberCoroutineScope()
    var tallPx by remember { mutableIntStateOf(0) }
    val high by androidx.compose.animation.core.animateFloatAsState(if (grows && (full || typing)) 1f else tall)
    val place = if (pops != null) Modifier.beside(pops, width)
        else if (wide) Modifier.align(Alignment.CenterEnd).fillMaxHeight().layout { m, c ->
            val w = minOf(width.roundToPx(), (c.maxWidth * share).toInt()).coerceAtLeast(minOf(width, 360.dp).roundToPx()).coerceIn(c.minWidth, c.maxWidth)
            val p = m.measure(c.copy(minWidth = w, maxWidth = w)); layout(w, p.height) { p.place(0, 0) }
        }
        else Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top)).padding(top = 36.dp).fillMaxHeight(high)
            .then(if (fit) Modifier.wrapContentHeight(Alignment.Bottom) else Modifier).onSizeChanged { tallPx = it.height }.offset { androidx.compose.ui.unit.IntOffset(0, pull.value.coerceAtLeast(0f).toInt()) }
    Column(
        place.then(slide).stretches(pops != null || !wide, floats = pops != null) { pull.value.coerceAtMost(0f) }
            .then(if (glassed) Modifier.panelled(shape) else if (based) Modifier.thickPane(shape, ground) else Modifier.background(ground, shape)).fingerLit(shape, frosted).then(if (edge != null) Modifier.border(1.dp, edge, shape) else Modifier).pointerInput(Unit) { detectTapGestures { } }
            .then(if (pops != null) Modifier.padding(top = 18.dp) else (if (wide) Modifier.clearOfTop().padding(top = 20.dp) else Modifier).navigationBarsPadding().imePadding()).then(modifier).keepsFocus(), arrangement,
    ) {
        if (!wide && pops == null) Box(Modifier.fillMaxWidth().height(28.dp).pointerInput(Unit) {
            val far = 110.dp.toPx(); val up = 60.dp.toPx()
            detectVerticalDragGestures(
                onDragEnd = {
                    val at = pull.value
                    moves.launch {
                        if (at > far) { pull.animateTo(tallPx.toFloat().coerceAtLeast(at), androidx.compose.animation.core.tween(160)); close(); return@launch }
                        if (grows) { if (at < -up) full = true else if (full && at > up) full = false }
                        pull.animateTo(0f, androidx.compose.animation.core.spring())
                    }
                },
                onDragCancel = { moves.launch { pull.animateTo(0f, androidx.compose.animation.core.spring()) } },
            ) { c, by -> c.consume(); moves.launch { pull.snapTo(pull.value + by) } }
        }, Alignment.Center) { Box(Modifier.size(40.dp, 5.dp).background(if (ground.luminance() > .5f) Color(0x40000000) else Color(0x59FFFFFF), RoundedCornerShape(3.dp))) }
        // Glass within it lies on the drawer, not over the page.
        CompositionLocalProvider(LocalBehind provides null, LocalLit provides Ink.springs, LocalPopsFrom provides null) { content() }
    }
}

/**
 * Makes a phone bottom sheet follow the finger down and then slide shut or spring back — the same feel as [Drawer]'s handle.
 * Put it on the sheet's grab area (its handle or header row). The caller applies [drop]'s value to the sheet's translationY
 * (`graphicsLayer { translationY = drop.value }`) and tells [tall] the sheet's height in pixels (from `onSizeChanged`). Let go
 * past a quarter of the way down, or flung, it animates the rest of the way and calls [gone]; otherwise it springs back.
 * Every custom drawer that can't use [Drawer] itself drives its pull-down through this, so they all feel alike.
 */
fun Modifier.pullsDown(
    drop: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    scope: kotlinx.coroutines.CoroutineScope, tall: () -> Float, gone: () -> Unit,
) = pointerInput(Unit) {
    val speed = androidx.compose.ui.input.pointer.util.VelocityTracker()
    fun back() { scope.launch { drop.animateTo(0f, androidx.compose.animation.core.spring()) } }
    detectVerticalDragGestures({ speed.resetTracking() }, {
        val v = speed.calculateVelocity().y
        if (drop.value > 0f && (v > 900.dp.toPx() || drop.value > tall() / 4 && v > -200.dp.toPx())) scope.launch { drop.animateTo(tall(), androidx.compose.animation.core.tween(200)); gone() } else back()
    }, ::back) { c, by -> speed.addPosition(c.uptimeMillis, c.position); c.consume(); scope.launch { drop.snapTo((drop.value + by).coerceAtLeast(0f)) } }
}

/** How much of a list, a grid or a page is in view (0..1), how far along it is (0..1), and how many pixels it goes past its window; null where it all fits. */
internal class Along(val seen: Float, val at: Float, val past: Float)

/** Rows may differ in height, so a list's or a grid's whole is reckoned from those in view. */
internal fun reachOf(state: androidx.compose.foundation.gestures.ScrollableState): Along? {
    if (!(state.canScrollForward || state.canScrollBackward)) return null
    fun of(view: Float, whole: Float, done: Float) = (whole - view).takeIf { view > 0f && it > 1f }?.let { Along((view / whole).coerceIn(.06f, 1f), (done / it).coerceIn(0f, 1f), it) }
    return when (state) {
        is ScrollState -> of(state.viewportSize.toFloat(), (state.maxValue + state.viewportSize).toFloat(), state.value.toFloat())
        is LazyListState -> { val info = state.layoutInfo; val seen = info.visibleItemsInfo
            if (seen.isEmpty()) null else { val each = seen.sumOf { it.size }.toFloat() / seen.size
                of((info.viewportEndOffset - info.viewportStartOffset).toFloat(), each * info.totalItemsCount + info.beforeContentPadding + info.afterContentPadding, state.firstVisibleItemIndex * each + state.firstVisibleItemScrollOffset) } }
        is androidx.compose.foundation.lazy.grid.LazyGridState -> { val info = state.layoutInfo; val seen = info.visibleItemsInfo
            if (seen.isEmpty()) null else {
                val rows = seen.groupBy { it.row }; val across = rows.values.maxOf { it.size }.coerceAtLeast(1)
                val each = (seen.maxOf { it.offset.y + it.size.height } - seen.minOf { it.offset.y }).toFloat() / rows.size
                val lines = (info.totalItemsCount + across - 1) / across
                of((info.viewportEndOffset - info.viewportStartOffset).toFloat(), each * lines + info.beforeContentPadding + info.afterContentPadding, state.firstVisibleItemIndex / across * each + state.firstVisibleItemScrollOffset) } }
        else -> null
    }
}

/** How wide the room a page is drawn in is, where it is known before it is measured (Settings' page beside the list). */
val LocalRoom = androidx.compose.runtime.staticCompositionLocalOf<Dp?> { null }

/** A list as wide as its room whose rows are at most [max] wide in the middle, [edge] in from their sides: put [side] at either side of its content, [modifier] on it. Its scroll bar is at the window's edge, and it scrolls from the room at its sides. */
class Centred(val modifier: Modifier, val side: Dp)
@Composable
fun centred(max: Dp, edge: Dp): Centred {
    val density = LocalDensity.current
    // Until it is measured, as wide as the room it is given ([LocalRoom]) or the window: a Settings page beside the list was
    // laid out for the whole window in its first frame, narrow and in from the list, then jumped to its width (a TV's stutter).
    var width by remember { mutableIntStateOf(0) }
    val given = LocalRoom.current
    val room = with(density) { if (width > 0) width.toDp() else given ?: androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() }
    return Centred(Modifier.onSizeChanged { width = it.width }, maxOf(edge, (room - max) / 2 + edge))
}

/** A page that scrolls, with its [scrollBar]. */
@Composable
fun Modifier.scrolls(state: ScrollState = rememberScrollState()): Modifier = scrollBar(state).verticalScroll(state)

/**
 * A computer's scroll bar at the right of a list, a grid or a page ([state] is a [LazyListState], a grid's or a [ScrollState];
 * on a scrolled Column it goes before verticalScroll). Its thumb shows where it is and how much is in view, and is dragged
 * to move along it; a click above or below it goes a page. Slim and out of the way: a hairline while it moves or the mouse
 * is near, a little wider under the mouse, gone a moment after; or always there, faint, where [Prefs.scrollBars] says so.
 * Only where there is a window (Mac, Windows, Linux), and only while there is more than fits.
 */
/** Tests: each scroll bar's list as last laid out, and what it scrolls. */
internal var scrollBarsAt: MutableMap<Any, Pair<androidx.compose.ui.layout.LayoutCoordinates, androidx.compose.foundation.gestures.ScrollableState>>? = null

fun Modifier.scrollBar(state: androidx.compose.foundation.gestures.ScrollableState): Modifier = composed {
    val store = LocalStore.current
    if (!store.platform.hasWindow) return@composed if (store.platform.clockTaps) this.then(ClockTap.follow(state)) else this
    val reach by remember(state) { derivedStateOf { reachOf(state) } }
    val always = store.prefs.scrollBars
    var over by remember { mutableStateOf(false) }; var dragging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val moving = state.isScrollInProgress
    var awake by remember { mutableStateOf(false) }
    LaunchedEffect(moving, over, dragging) { if (moving || over || dragging) awake = true else { delay(1200); awake = false } }
    val wide by androidx.compose.animation.core.animateDpAsState(if (over || dragging) 6.dp else 3.dp, androidx.compose.animation.core.tween(160))
    val shade by androidx.compose.animation.core.animateFloatAsState(if (over || dragging) .5f else if (awake) .26f else if (always) .16f else 0f, androidx.compose.animation.core.tween(if (awake) 140 else 420))
    val color = Ink.ivory
    val told = scrollBarsAt; val me = remember { Any() }
    // Where its track is: the window's height but for a little at either end.
    fun track(h: Float, inset: Float) = (h - 2 * inset).coerceAtLeast(1f)
    this.then(if (told == null) Modifier else Modifier.onGloballyPositioned { told[me] = it to state }).drawWithContent {
        drawContent()
        val r = reach ?: return@drawWithContent
        if (shade <= 0f) return@drawWithContent
        val inset = 6.dp.toPx(); val t = track(size.height, inset); val thumb = t * r.seen; val w = wide.toPx()
        drawRoundRect(color.copy(alpha = shade), Offset(size.width - 3.dp.toPx() - w, inset + (t - thumb) * r.at), Size(w, thumb), CornerRadius(w / 2))
    }.pointerInput(state) {
        // Before the list sees it: the mouse near the right edge, and a press there.
        val strip = 14.dp.toPx(); val inset = 6.dp.toPx()
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val p = e.changes.firstOrNull() ?: continue
                if (p.type != PointerType.Mouse) continue
                val near = e.type != PointerEventType.Exit && p.position.x >= size.width - strip && p.position.x <= size.width
                over = near && reach != null
                val r = reach
                if (e.type != PointerEventType.Press || !near || r == null || !e.buttons.isPrimaryPressed) continue
                p.consume()
                val t = track(size.height.toFloat(), inset); val thumb = t * r.seen; val top = inset + (t - thumb) * r.at
                val y = p.position.y
                if (y < top || y > top + thumb) {
                    // Pressed above or below the thumb: a page that way.
                    scope.launch { state.animateScrollBy((if (y < top) -1 else 1) * size.height * .9f) }
                    while (true) { val m = awaitPointerEvent(PointerEventPass.Initial); m.changes.forEach { it.consume() }; if (m.changes.none { it.pressed }) break }
                    continue
                }
                dragging = true
                try {
                    while (true) {
                        val m = awaitPointerEvent(PointerEventPass.Initial)
                        val c = m.changes.firstOrNull { it.id == p.id } ?: break
                        if (!c.pressed) { c.consume(); break }
                        val past = reach?.past; val room = t * (1 - r.seen)
                        if (past != null && room > 0) state.dispatchRawDelta((c.position.y - c.previousPosition.y) * past / room)
                        c.consume()
                    }
                } finally { dragging = false; over = false }
            }
        }
    }
}

/** A field's hint, then each example in turn, each sliding up in the place of the one before; the hint stays longer. Still where nothing moves. */
@Composable
private fun Ticker(lines: List<String>) {
    val type = LocalType.current; val still = LocalStore.current.motion == Motion.None
    var at by remember(lines) { mutableIntStateOf(0) }
    LaunchedEffect(lines) { while (true) { kotlinx.coroutines.delay(if (at == 0) 4000 else 2600); at = (at + 1) % lines.size } }
    androidx.compose.animation.AnimatedContent(at, transitionSpec = {
        if (still) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
        else (androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(380)) { it } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(380))) togetherWith
            (androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(380)) { -it } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(250)))
    }, contentAlignment = Alignment.CenterStart) { i -> Txt(lines[i % lines.size], type.label.copy(color = Ink.mute)) }
}


/** What came of something just done: it went well ([ok]) or it didn't. Shown by [Said]. */
@androidx.compose.runtime.Immutable data class Outcome(val text: String, val ok: Boolean)
fun good(text: String) = Outcome(text, true)
fun bad(text: String) = Outcome(text, false)

/** What came of something just done, as a card of its own: green with a tick when it went well, red with a cross when it didn't. The same everywhere. */
@Composable
fun Said(told: Outcome, modifier: Modifier = Modifier) = Said(told.text, told.ok, modifier)

/** Scrolled to as [key] comes or changes while a keyboard is open: the answer to what was typed is never left under the keys, nor above the page's top. */
@Composable
fun Modifier.seenWhileTyping(key: Any?): Modifier {
    val seen = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val typing by rememberUpdatedState(WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0)
    // A moment first, for the page to lay out what came with it.
    LaunchedEffect(key) { if (key != null) { delay(80); if (typing) seen.bringIntoView() } }
    return this.then(Modifier.bringIntoViewRequester(seen))
}

@Composable
fun Said(text: String, ok: Boolean, modifier: Modifier = Modifier) {
    val tone = if (ok) Ink.pandan else Ink.chili
    Row(modifier.seenWhileTyping(text).fillMaxWidth().background(tone.copy(alpha = .12f), RoundedCornerShape(14.dp)).border(1.dp, tone.copy(alpha = .35f), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 11.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(22.dp).background(tone, CircleShape), Alignment.Center) { Icon(if (ok) Icons.check else Icons.close, 14.dp, Color(0xFF0B0C0F)) }
        Txt(text, LocalType.current.small.copy(color = Ink.ivory), Modifier.weight(1f), 4)
    }
}

/**
 * A switch of a few choices in one pill (Planner | All titles, All | Films | Shows): the light slides to the one chosen and the
 * words change colour with it, as the Library's My list | Downloads does. Each choice is as wide as its words; a remote's ring
 * goes on each. Every new switch of this kind is one of these (CLAUDE.md).
 */
@Composable
fun SlidingChoice(names: List<String>, chosen: Int, modifier: Modifier = Modifier, height: Dp = 40.dp, ground: Color = Ink.raised, fill: Boolean = false,
    /** On the one chosen, for the focus to come to it. */ focus: FocusRequester? = null, /** A choice the focus comes to, with a remote or keys. */ onFocus: ((Int) -> Unit)? = null,
    /** How wide each is, where that is decided outside ([SwitchLine]). */ widths: List<Dp>? = null,
    /** Its light soft, not ivory: a choice of how a page looks, which shouldn't outshine what plays (the Library's Planner | All titles on a phone). */ quiet: Boolean = false,
    /** One that opens something (Choose…) answers again though it is the one chosen. */ again: Int = -1,
    /** Its light and the words on it in a colour of their own, where the choice means something (the Library's filters: Only, Hide). */ tint: Pair<Color, Color>? = null,
    /** Where its light is, between the choices (1.5: half-way from the second to the third), where something else moves it: pages turned by a finger. */ along: (() -> Float)? = null,
    /** Over a picture ([SwitchLine]'s [overArt]): the words not chosen nearly as bright as the page's own, grey was lost on it. */ bright: Boolean = false, pick: (Int) -> Unit) {
    val type = LocalType.current; val density = androidx.compose.ui.platform.LocalDensity.current; val still = LocalStore.current.light
    // Where each choice is, in the pill: measured as it is laid out.
    val spots = remember(names.size) { androidx.compose.runtime.mutableStateListOf<Pair<Float, Float>>().apply { repeat(names.size) { add(0f to 0f) } } }
    val x = remember { androidx.compose.animation.core.Animatable(0f) }; val w = remember { androidx.compose.animation.core.Animatable(0f) }
    val spot = spots.getOrNull(chosen) ?: (0f to 0f)
    LaunchedEffect(spot) {
        if (spot.second <= 0f) return@LaunchedEffect
        // Where it first stands it is at once; then it slides.
        if (w.value <= 0f || still) { x.snapTo(spot.first); w.snapTo(spot.second); return@LaunchedEffect }
        val ease = androidx.compose.animation.core.tween<Float>(260, easing = androidx.compose.animation.core.FastOutSlowInEasing)
        launch { x.animateTo(spot.first, ease) }; w.animateTo(spot.second, ease)
    }
    val led = along?.let { f -> f().coerceIn(0f, (names.size - 1).toFloat()).let { at -> val i = at.toInt(); val a = spots[i]; val b = spots.getOrNull(i + 1) ?: a; val by = at - i
        if (a.second <= 0f || b.second <= 0f) null else a.first + (b.first - a.first) * by to a.second + (b.second - a.second) * by } }
    val left = led?.first ?: x.value; val broad = led?.second ?: w.value
    val inner = height - 8.dp
    Box(modifier.height(height).background(ground, RoundedCornerShape(height / 2)).padding(4.dp)) {
        // From the pill's left, as the choices are measured, in a language written from the right too.
        if (broad > 0f) Box(Modifier.align(androidx.compose.ui.AbsoluteAlignment.TopLeft).absoluteOffset { androidx.compose.ui.unit.IntOffset(kotlin.math.round(left).toInt(), 0) }.size(with(density) { broad.toDp() }, inner).background(tint?.first ?: if (quiet) nowInk.copy(alpha = .16f) else nowInk, RoundedCornerShape(inner / 2)))
        // [fill]: as wide as it is given, its choices sharing it alike (a phone's line of its own).
        Row(if (fill) Modifier.fillMaxSize() else Modifier.fillMaxHeight(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            names.forEachIndexed { i, name ->
                // Lit as far as the light has come over it, from middle to middle: a long word beside a short one lit was dimmed.
                val lit = if (broad <= 0f) (if (i == chosen) 1f else 0f) else spots.getOrNull(i)?.let { (sx, sw) -> if (sw <= 0f) 0f else (1f - kotlin.math.abs(left + broad / 2 - sx - sw / 2) / ((sw + broad) / 2)).coerceIn(0f, 1f) } ?: 0f
                Box((if (widths != null) Modifier.width(widths[i]) else if (fill) Modifier.weight(1f) else Modifier).onPlaced { c -> val at = c.positionInParent().x to c.size.width.toFloat(); if (spots.getOrNull(i) != at) spots[i] = at }
                    .then(if (focus != null && i == chosen) Modifier.focusRequester(focus) else Modifier).then(if (onFocus != null) Modifier.onFocusChanged { if (it.isFocused) onFocus(i) } else Modifier)
                    .pressable(inner / 2) { if (i != chosen || i == again) pick(i) }.fillMaxHeight().padding(horizontal = if (widths != null) 0.dp else 14.dp), Alignment.Center) {
                    Txt(name, type.small.copy(color = androidx.compose.ui.graphics.lerp(if (bright) nowInk.copy(alpha = .88f) else if (LocalNow.current == null) Ink.mute else nowInk.copy(alpha = .7f), tint?.second ?: if (quiet) nowInk else nowOn, lit), fontWeight = FontWeight.Bold), maxLines = 1)
                }
            }
        }
    }
}

/**
 * [SlidingChoice] on a line of its own, as wide as it is given (a phone's, in Explore): the choices share the room left beside their
 * words, and where they are more than fit, the pill is swiped along, faded at an end that has more, the one chosen kept in sight.
 */
@Composable
fun SwitchLine(names: List<String>, chosen: Int, modifier: Modifier = Modifier, height: Dp = 44.dp, again: Int = -1, ground: Color = Ink.raised, /** As [SlidingChoice]'s. */ along: (() -> Float)? = null,
    /** It lies over a picture (the top of a page, [HeadBar]): with glass on it is glass as the buttons there, thicker, for the faint white it is elsewhere can't be seen on one. */ overArt: Boolean = false, pick: (Int) -> Unit) {
    val glass = overArt && Ink.glass && LocalStore.current.prefs.topBar != TopBar.Fixed
    val style = LocalType.current.small.copy(fontWeight = FontWeight.Bold); val density = androidx.compose.ui.platform.LocalDensity.current
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val own = remember(names, style, density) { with(density) { names.map { measurer.measure(it, style, maxLines = 1).size.width.toDp() + 27.dp } } }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val spare = maxWidth - 8.dp - 4.dp * (names.size - 1) - own.fold(0.dp) { a, w -> a + w }
        if (spare >= 0.dp) { SlidingChoice(names, chosen, Modifier.fillMaxWidth().then(if (glass) Modifier.wordsGlass(RoundedCornerShape(height / 2)) else Modifier), height, if (glass) Color.Transparent else ground, widths = own.map { it + spare / names.size }, again = again, along = along, bright = glass, pick = pick); return@BoxWithConstraints }
        val scroll = androidx.compose.foundation.rememberScrollState(); val room = with(density) { maxWidth.toPx() }
        LaunchedEffect(chosen, scroll.maxValue) {
            val before = own.take(chosen).fold(4.dp) { a, w -> a + w + 4.dp }
            scroll.animateScrollTo(with(density) { (before + (own.getOrNull(chosen) ?: 0.dp) / 2).toPx() - room / 2 }.toInt().coerceIn(0, scroll.maxValue))
        }
        // On glass its ends go clear themselves: there is no one colour to fade into.
        Box(Modifier.fillMaxWidth().then(if (glass) Modifier.wordsGlass(RoundedCornerShape(height / 2)) else Modifier).graphicsLayer { shape = RoundedCornerShape(height / 2); clip = true; if (glass) compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }.then(if (glass) Modifier else Modifier.background(ground)).drawWithContent {
            drawContent()
            val w = 34.dp.toPx()
            if (glass) {
                val through = androidx.compose.ui.graphics.BlendMode.DstIn
                if (scroll.canScrollBackward) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, w), blendMode = through)
                if (scroll.canScrollForward) drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - w, size.width), blendMode = through)
                return@drawWithContent
            }
            val clear = ground.copy(alpha = 0f)
            if (scroll.canScrollBackward) drawRect(Brush.horizontalGradient(listOf(ground, clear), 0f, w), size = androidx.compose.ui.geometry.Size(w, size.height))
            if (scroll.canScrollForward) drawRect(Brush.horizontalGradient(listOf(clear, ground), size.width - w, size.width), androidx.compose.ui.geometry.Offset(size.width - w, 0f), androidx.compose.ui.geometry.Size(w, size.height))
        }.mouseDrags(scroll).horizontalScroll(scroll)) { SlidingChoice(names, chosen, height = height, ground = Color.Transparent, widths = own, again = again, along = along, bright = glass, pick = pick) }
    }
}
