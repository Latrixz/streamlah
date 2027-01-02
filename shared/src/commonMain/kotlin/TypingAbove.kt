package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp

/** The field being typed in, as the bar along the top draws it again: its text (the same state, so the same cursor), and how it looks. */
class Typed(val text: TextFieldState) {
    var hint by mutableStateOf(""); var icon by mutableStateOf<ImageVector?>(null); var secret by mutableStateOf(false); var onClear by mutableStateOf<(() -> Unit)?>(null)
    /** Where its bottom is in the window, in pixels. */
    var bottom by mutableFloatStateOf(0f)
    /** Drawn along the top now: the field moves its own words out of its sight, so its handles, placed where it is (under the bar, lower down), don't show. */
    var showing by mutableStateOf(false)
    /** Where the bar along the top is while it shows, in the window: a touch there is on the field too. */
    var bar = Rect.Zero
}

/**
 * A phone held sideways leaves a strip above its keyboard too thin for the page, and the field typed in goes under the keyboard
 * (Compose turns off the system's own full-screen box). The field typed in is drawn again along the top, its cursor put anywhere
 * by a touch: a user on Telegram couldn't see their search to fix a typo. The field keeps the focus and the keyboard; the bar only
 * shows its text and moves its cursor.
 */
object TypingAbove {
    /** The field that has the focus, where it is one that takes text (Field). */
    var now by mutableStateOf<Typed?>(null)
    /** Less room than this above the keyboard: the bar, wherever the field is. */
    val ROOM = 170.dp
    val HIGH = 78.dp

    /** A window lower than this and wider than high: a phone held sideways, which has the bar whatever room the keyboard leaves (an iPhone Pro Max leaves 230). */
    val SIDEWAYS = 500.dp

    /** Whether the bar is wanted, by the keyboard's height now ([ime]) and where it is going ([target]), in pixels. */
    fun wanted(ime: Int, target: Int, window: Int, fieldBottom: Float, room: Float, sideways: Boolean = false): Boolean =
        target > 0 && (sideways || window - target < room || ime == target && fieldBottom > window - ime + 1)
}

/** How high the keyboard will be when it has finished coming or going, in pixels: where a platform doesn't say, how high it is now. */
@Composable
expect fun keyboardGoing(): Int

/** The bar along the top, coming down as the keyboard comes up and going up as it goes, at the keyboard's own pace. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun BoxScope.TypingAboveBar() {
    val density = LocalDensity.current
    val ime = WindowInsets.ime.getBottom(density); val target = keyboardGoing()
    BoxWithConstraints(Modifier.matchParentSize()) {
        val window = constraints.maxHeight
        val field = TypingAbove.now
        // Once shown it stays while the keyboard goes, and with the field it was showing: a bar gone at once would jump.
        var shown by remember { mutableStateOf<Typed?>(null) }
        var peak by remember { mutableIntStateOf(0) }
        val sideways = maxWidth > maxHeight && maxHeight < TypingAbove.SIDEWAYS
        val wanted = field != null && TypingAbove.wanted(ime, target, window, field.bottom, with(density) { TypingAbove.ROOM.toPx() }, sideways)
        if (wanted) { if (shown !== field) shown = field } else if (ime == 0 || field != null && field !== shown) shown = null
        // Nothing typed in any more: gone a moment after, the keyboard gone or not (an iPhone turned upright said it was still up).
        if (field == null && shown != null) LaunchedEffect(Unit) { kotlinx.coroutines.delay(400); if (TypingAbove.now == null) shown = null }
        if (shown == null) { if (peak != 0) peak = 0 } else peak = maxOf(peak, ime, target)
        val f = if (peak == 0) 0f else (ime.toFloat() / peak).coerceIn(0f, 1f)
        val showing = shown?.takeIf { f > 0f }
        DisposableEffect(showing) { showing?.showing = true; onDispose { showing?.showing = false } }
        shown?.let { typed -> if (f > 0f) TypingBar(typed, Modifier.align(Alignment.TopCenter).graphicsLayer { translationY = -(1f - f) * size.height; alpha = f }) }
    }
}

@Composable
fun TypingBar(typed: Typed, modifier: Modifier = Modifier) {
    val type = LocalType.current
    Box(modifier.fillMaxWidth().thickPane(androidx.compose.ui.graphics.RectangleShape, Ink.base).drawBehind { drawLine(Ink.line, Offset(0f, size.height - 1), Offset(size.width, size.height - 1), 1.dp.toPx()) }
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).height(TypingAbove.HIGH).padding(horizontal = 24.dp, vertical = 12.dp).testTag("typing-above").onGloballyPositioned { typed.bar = it.boundsInWindow() }) {
        Row(Modifier.fillMaxSize().background(Ink.raised, RoundedCornerShape(27.dp)).border(2.dp, Ink.pandan, RoundedCornerShape(27.dp)).padding(start = 22.dp, end = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            typed.icon?.let { Icon(it, 20.dp, Ink.mute) }
            Box(Modifier.weight(1f), Alignment.CenterStart) {
                if (typed.text.text.isEmpty()) Txt(typed.hint, type.label.copy(color = Ink.mute), Modifier.padding(start = 6.dp))
                TypedText(typed)
            }
            val clear = typed.onClear
            if (typed.text.text.isNotEmpty()) Box(Modifier.size(36.dp).pressable(18.dp) { if (clear != null) clear() else typed.text.clearText() }, Alignment.Center) { Icon(Icons.close, 17.dp, Ink.mute) }
        }
    }
}

/**
 * The text with its cursor or what is chosen, its own handles (a line with a dot, as an iPhone's) and the device's own menu (Cut,
 * Copy, Paste, Select all). A touch puts the cursor there (on the cursor, the menu); a drag takes it along; a double touch or a hold
 * chooses the word, and a drag after it chooses more; either handle dragged moves its end.
 */
@Composable
private fun TypedText(typed: Typed) {
    val type = LocalType.current; val text = typed.text
    val platform = LocalStore.current.platform
    val toolbar = LocalTextToolbar.current
    val shown = text.text.toString().let { if (typed.secret) "•".repeat(it.length) else it }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var width by remember { mutableIntStateOf(0) }
    var corner by remember { mutableStateOf(Offset.Zero) }
    // How far the line has gone along, so the cursor stays in sight at either end.
    var shift by remember { mutableFloatStateOf(0f) }
    val sel = text.selection
    val density = LocalDensity.current
    val edge = with(density) { 16.dp.toPx() }
    layout?.let { l -> if (width > 0) {
        val x = l.getHorizontalPosition(sel.end.coerceIn(0, l.layoutInput.text.length), true)
        val most = (l.size.width - width + 4f).coerceAtLeast(0f)
        val s = when { x - shift > width - edge -> x - width + edge; x - shift < edge -> x - edge; else -> shift }.coerceIn(0f, most)
        if (s != shift) shift = s
    } }
    val blink by rememberInfiniteTransition().animateFloat(1f, 0f, infiniteRepeatable(tween(1000, easing = { if (it < .5f) 0f else 1f }), RepeatMode.Restart))
    val accent = Ink.pandan
    // Measured on the words as last laid out: a letter just typed isn't in them yet.
    fun laid() = minOf(layout?.layoutInput?.text?.length ?: 0, text.text.length)
    // Room around the words for the handles' dots, inside what is drawn (a layer on computers and iPhones clips to its own size).
    val pad = with(density) { 6.dp.toPx() }
    fun at(p: Offset): Int = layout?.let { l -> l.getOffsetForPosition(Offset(p.x + shift - pad, l.size.height / 2f)).coerceIn(0, laid()) } ?: text.text.length
    fun put(a: Int, b: Int = a) { text.edit { selection = TextRange(a.coerceIn(0, length), b.coerceIn(0, length)) } }
    /** Where an end of the words is along the box, in its own pixels. */
    fun xOf(i: Int): Float = (layout?.getHorizontalPosition(i.coerceIn(0, laid()), true) ?: 0f) - shift + pad
    fun word(i: Int): TextRange? = layout?.takeIf { i <= laid() }?.getWordBoundary(i)?.takeIf { !it.collapsed }
    /** What is chosen as it is at the moment the menu is pressed. */
    fun now(): String = text.text.toString().let { t -> val c = text.selection; t.substring(c.min.coerceIn(0, t.length), c.max.coerceIn(0, t.length)) }
    // The device's own menu, over what is chosen (or the cursor).
    fun menu() {
        val l = layout ?: return
        val s = text.selection; val n = laid(); val a = s.min.coerceIn(0, n); val b = s.max.coerceIn(0, n)
        val r = Rect(corner.x + xOf(a), corner.y, corner.x + xOf(b) + 1f, corner.y + l.size.height.toFloat())
        val chosen = !s.collapsed && !typed.secret
        toolbar.showMenu(r,
            onCopyRequested = if (chosen) ({ platform.copy(now()); toolbar.hide() }) else null,
            onPasteRequested = { platform.pasted()?.let { p -> text.edit { val c = selection; replace(c.min, c.max, p); selection = TextRange(c.min + p.length) } }; toolbar.hide() },
            onCutRequested = if (chosen) ({ platform.copy(now()); text.edit { val c = selection; replace(c.min, c.max, ""); selection = TextRange(c.min) }; toolbar.hide() }) else null,
            onSelectAllRequested = if (text.text.isNotEmpty() && (s.min > 0 || s.max < text.text.length)) ({ put(0, text.text.length); toolbar.hide(); menu() }) else null)
    }
    DisposableEffect(typed) { onDispose { toolbar.hide() } }
    val grab = with(density) { 22.dp.toPx() }
    Box(Modifier.fillMaxWidth().height(44.dp).clipToBounds().onSizeChanged { width = it.width }.onGloballyPositioned { corner = it.positionInRoot() }.pointerInput(typed) {
        val holding = viewConfiguration.longPressTimeoutMillis; val twice = viewConfiguration.doubleTapTimeoutMillis
        var lastUp = -1L; var lastAt = Offset.Zero
        awaitEachGesture {
            val down = awaitFirstDown(); down.consume()
            val was = text.selection
            // Near one of the handles of what is chosen: that end is dragged, the other stays.
            val handle = if (was.collapsed) 0 else {
                val dStart = kotlin.math.abs(down.position.x - xOf(was.min)); val dEnd = kotlin.math.abs(down.position.x - xOf(was.max))
                when { dEnd <= grab && dEnd <= dStart -> 2; dStart <= grab -> 1; else -> 0 }
            }
            val double = handle == 0 && lastUp >= 0 && down.uptimeMillis - lastUp < twice && (down.position - lastAt).getDistance() < viewConfiguration.touchSlop * 3
            var start = at(down.position); var end = start; var moved = false; var held = false
            fun chooseWord() { held = true; word(start)?.let { w -> start = w.start; end = w.end; put(w.start, w.end) } ?: put(start) }
            toolbar.hide()
            if (double) chooseWord() else if (handle == 0) put(start)
            val begun = down.uptimeMillis
            while (true) {
                // Still and not yet held: waited for only as long as a hold takes, then it is one.
                val e = if (moved || held || handle != 0) awaitPointerEvent() else withTimeoutOrNull(holding) { awaitPointerEvent() }
                if (e == null) { chooseWord(); continue }
                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) {
                    c.consume()
                    val tap = !moved && !held && handle == 0
                    lastUp = if (tap) c.uptimeMillis else -1L; lastAt = c.position
                    // A touch on the cursor where it was: the menu (Paste), as a phone's own field does.
                    if (held || handle != 0 || tap && was.collapsed && start == was.start && text.text.isNotEmpty() || tap && was.collapsed && text.text.isEmpty()) menu()
                    break
                }
                if (!moved && !held && handle == 0 && c.uptimeMillis - begun >= holding) chooseWord()
                if (!moved && (c.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                if (moved || held && c.positionChange() != Offset.Zero) {
                    val o = at(c.position)
                    when {
                        handle == 1 -> put(minOf(o, was.max - 1).coerceAtLeast(0), was.max)
                        handle == 2 -> put(was.min, maxOf(o, was.min + 1))
                        held -> put(minOf(start, o), maxOf(end, o))
                        else -> put(o)
                    }
                }
                c.consume()
            }
        }
    }, Alignment.CenterStart) {
        BasicText(shown, Modifier.wrapContentWidth(Alignment.Start, unbounded = true).graphicsLayer { translationX = -shift }.drawBehind { translate(pad, pad) {
            val l = layout ?: return@translate
            val n = l.layoutInput.text.length; val a = sel.min.coerceIn(0, n); val b = sel.max.coerceIn(0, n)
            if (a != b) {
                drawPath(l.getPathForRange(a, b), accent.copy(alpha = .35f))
                // Handles: a line at each end, a dot above the start and below the end.
                val ra = l.getCursorRect(a); val rb = l.getCursorRect(b); val w = 2.dp.toPx(); val dot = 4.dp.toPx()
                drawLine(accent, Offset(ra.left, ra.top), Offset(ra.left, ra.bottom), w); drawCircle(accent, dot, Offset(ra.left, ra.top - dot / 2))
                drawLine(accent, Offset(rb.left, rb.top), Offset(rb.left, rb.bottom), w); drawCircle(accent, dot, Offset(rb.left, rb.bottom + dot / 2))
            }
            else if (blink > .5f) { val r = l.getCursorRect(a); drawLine(accent, Offset(r.left + 1f, r.top), Offset(r.left + 1f, r.bottom), 2.dp.toPx()) }
        } }.padding(6.dp), style = type.label.copy(fontSize = type.row.fontSize, color = Ink.ivory), softWrap = false, maxLines = 1, onTextLayout = { layout = it })
    }
}
