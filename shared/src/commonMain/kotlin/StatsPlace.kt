package com.streamlah

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** Where something lies on the screen, each way from 0 to 1 of the room it has: the same corner or edge on any screen, held either way, whatever its own size. */
@Serializable @Immutable data class CardSpot(val x: Float, val y: Float) {
    /** The next corner, the way a clock goes, from the one it is nearest to. */
    fun next(): CardSpot = if (y < .5f) (if (x < .5f) CardSpot(1f, 0f) else CardSpot(1f, 1f)) else if (x >= .5f) CardSpot(0f, 1f) else CardSpot(0f, 0f)
}

/**
 * Where the torrent's card lies over the video (anandver, Discord): held and dragged by a finger, dragged with a mouse, or sent
 * from corner to corner by holding its button (a remote, or keys). Kept on this device ([Turning.stats]).
 */
class StatsPlace(private val store: Store) {
    /** Null where the app has it. */
    var spot by mutableStateOf(store.prefs.turning.stats); private set
    /** A finger or a mouse is on it, so a hold there isn't the video's twice the speed; and it was picked up, so letting go isn't a tap. */
    var down = false
    var held = false
    var moving by mutableStateOf(false)
    /** Opened by hand, where it goes by that ([Turning.statsByHand]): small until pressed. */
    var whole by mutableStateOf(false)
    /** Just turned on: how it is moved is said beneath it for a moment. */
    var told by mutableStateOf(false)
    /** The controls' two bars, in the window: where the top one ends and the bottom one begins. Kept as they go, for the way back down. */
    var topFoot by mutableFloatStateOf(0f)
    var barTop by mutableFloatStateOf(0f)
    var bars by mutableStateOf(false)
    // As last laid out, in pixels: its corner, the room it has and where that begins.
    internal var at = Offset.Zero
    internal var room = Offset.Zero
    internal var from = Offset.Zero
    private var pulled = Offset.Zero

    private val remote get() = store.platform.isTv || !(store.platform.hasTouch || store.platform.hasWindow)
    /** Its button pressed: on or off. With a remote, which can't press the card itself, one that goes by hand is opened in between: small, whole, off. */
    fun toggle() {
        if (store.prefs.torrentStats && store.prefs.turning.statsByHand && remote && !whole) { whole = true; told = false; return }
        val on = !store.prefs.torrentStats; whole = false; store.setPrefs { it.copy(torrentStats = on) }; told = on
    }
    /** Its button held: to the next corner; turned on first where it is off. */
    fun next() {
        if (!store.prefs.torrentStats) return toggle()
        told = false; spot = (spot ?: if (store.platform.hasTouch || store.platform.hasWindow) CardSpot(0f, 0f) else CardSpot(1f, 0f)).next(); keep()
    }
    fun pick() { held = true; moving = true; told = false; pulled = at }
    fun pull(by: Offset) {
        pulled += by
        fun part(p: Float, room: Float) = if (room <= 0f) 0f else (p / room).coerceIn(0f, 1f)
        spot = CardSpot(part(pulled.x - from.x, room.x), part(pulled.y - from.y, room.y))
    }
    fun keep() { moving = false; val s = spot; store.setPrefs { it.copy(turning = it.turning.copy(stats = s)) } }
}

/** The controls' bottom bar: while it is up, the card keeps above it. */
@Composable
fun Modifier.clearOf(place: StatsPlace?): Modifier {
    if (place == null) return this
    DisposableEffect(place) { place.bars = true; onDispose { place.bars = false } }
    return onGloballyPositioned { place.barTop = it.boundsInRoot().top }
}

/** The torrent's card where the person put it, clear of the controls' bars while they are up. Fills the player; only the card itself takes a finger. [onPick]: picked up. */
@Composable
fun StatsCard(place: StatsPlace, stats: TorrentStats?, waiting: Boolean, small: Boolean, locked: Boolean, onPick: () -> Unit) {
    val store = LocalStore.current; val platform = store.platform; val type = LocalType.current
    val haptic = LocalHapticFeedback.current; val picked by rememberUpdatedState(onPick)
    val seen = if (platform.hasWindow) Seen.Desk else if (platform.isTv || !platform.hasTouch) Seen.Tv else Seen.Phone
    val clear by animateFloatAsState(if (place.bars) 1f else 0f, if (store.light) snap() else tween(220), label = "clear")
    LaunchedEffect(place.told) { if (place.told) { delay(6000); place.told = false } }
    val spot = place.spot; val byHand = store.prefs.turning.statsByHand
    // It grows from the side it lies at.
    val side = if (spot != null) BiasAlignment(spot.x * 2 - 1, spot.y * 2 - 1) else BiasAlignment(if (seen == Seen.Tv) 1f else -1f, -1f)
    var top by remember { mutableFloatStateOf(0f) }
    Layout({
        Column(
            Modifier.graphicsLayer { if (place.moving) { scaleX = 1.05f; scaleY = 1.05f } }.pointerInput(locked, byHand) {
                if (locked) return@pointerInput
                awaitEachGesture {
                    // Not taken until it is picked up: a swipe on it is still the video's, and a tap or a click too, but where it goes by hand.
                    val d = awaitFirstDown(requireUnconsumed = false)
                    val first = d.type != PointerType.Mouse || currentEvent.buttons.isPrimaryPressed
                    place.down = true
                    try {
                        val mouse = d.type == PointerType.Mouse
                        val go = if (mouse) awaitTouchSlopOrCancellation(d.id) { c, _ -> c.consume() } else if (!byHand) awaitLongPressOrCancellation(d.id) else {
                            // As that, but heard as the finger lifts, before the video beneath takes the tap for its own.
                            var over = false
                            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation(); over = true }
                            if (over) null else currentEvent.changes.firstOrNull { it.id == d.id && it.pressed }
                        }
                        if (go != null) {
                            if (!mouse) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            place.pick(); picked()
                            try { drag(go.id) { place.pull(it.positionChange()); it.consume() }; currentEvent.changes.forEach { it.consume() } } finally { place.keep() }
                        } else if (byHand && first) {
                            // Let go where it was pressed, neither held nor swiped: it opens or closes, and the video hears nothing of it.
                            val up = currentEvent.changes.firstOrNull { it.id == d.id }
                            if (up != null && up.changedToUp() && (up.position - d.position).getDistance() <= viewConfiguration.touchSlop) { up.consume(); place.held = true; place.told = false; place.whole = !place.whole }
                        }
                    } finally { place.down = false }
                }
            },
            Arrangement.spacedBy(6.dp), if (side.horizontalBias > 0f) androidx.compose.ui.Alignment.End else androidx.compose.ui.Alignment.Start,
        ) {
            TorrentCard(stats, waiting, seen, if (byHand) !place.whole else small, side)
            if (place.told) Txt(
                when (seen) { Seen.Phone -> tr("Hold and drag to move it"); Seen.Desk -> tr("Drag to move it"); Seen.Tv -> tr("Hold OK on its button to move it") },
                type.small.copy(color = Color.White, fontSize = type.small.fontSize * seen.scale), Modifier.widthIn(max = seen.width).background(Color(0xD90E1014), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 7.dp), 3)
        }
    }, Modifier.fillMaxSize().padding(top = platform.topBar).safeDrawingPadding().onGloballyPositioned { top = it.boundsInRoot().top }) { all, c ->
        val card = all.first().measure(c.copy(minWidth = 0, minHeight = 0))
        val w = c.maxWidth; val h = c.maxHeight
        layout(w, h) {
            val tv = seen == Seen.Tv
            val edgeX = (if (tv) 40.dp else 16.dp).toPx(); val edgeY = (if (tv) 32.dp else 12.dp).toPx(); val gap = 10.dp.toPx()
            val room = Offset((w - card.width - 2 * edgeX).coerceAtLeast(0f), (h - card.height - 2 * edgeY).coerceAtLeast(0f))
            val s = place.spot
            // Not moved: below the top bar on a phone and a computer, where it doesn't move as the controls come and go; a television's top corner.
            val at = if (s == null) Offset(if (tv) w - card.width - edgeX else edgeX, if (tv) edgeY else 70.dp.toPx()) else {
                val free = edgeY + s.y * room.y
                var y = free
                if (place.barTop > 0f) y = y.coerceAtMost(place.barTop - top - gap - card.height)
                y = y.coerceAtLeast(maxOf(edgeY, if (place.topFoot > 0f) place.topFoot - top + gap else 0f))
                Offset(edgeX + s.x * room.x, free + (y - free) * clear)
            }
            place.at = at; place.room = room; place.from = Offset(edgeX, edgeY)
            card.place(at.x.roundToInt(), at.y.roundToInt())
        }
    }
}
