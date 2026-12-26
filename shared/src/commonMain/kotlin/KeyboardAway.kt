package com.streamlah

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The field that has the focus and where it is, known as it gets it, not a frame later. */
private object Typing {
    var now: Typed? = null
    var at: LayoutCoordinates? = null
    /** Rows whose buttons are the field's own (a chat's Send). */
    val beside = mutableSetOf<Array<LayoutCoordinates?>>()
    fun holds(p: Offset): Boolean = beside.any { it[0]?.takeIf { c -> c.isAttached }?.boundsInWindow()?.contains(p) == true } || (at?.takeIf { it.isAttached }?.boundsInWindow() ?: Rect.Zero).contains(p) || now?.let { it.showing && it.bar.contains(p) } == true
}

/** On every field that takes text: a touch outside it puts the keyboard away ([keyboardAway]). */
@Composable
fun Modifier.typedIn(typed: Typed): Modifier {
    val mine = remember(typed) { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(typed) { onDispose { if (Typing.now === typed) { Typing.now = null; Typing.at = null }; if (RemoteTyping.field === typed) RemoteTyping.field = null } }
    return onGloballyPositioned { mine[0] = it; if (Typing.now === typed) Typing.at = it }
        .onFocusChanged { if (it.isFocused) { Typing.now = typed; Typing.at = mine[0]; RemoteTyping.field = typed } else if (Typing.now === typed) { Typing.now = null; Typing.at = null; if (RemoteTyping.field === typed) RemoteTyping.field = null } }
}

/** A field's row with its own buttons: a touch on them leaves the keyboard up, as one on the field does. A chat's Send empties the field only once it is sent. */
@Composable
fun Modifier.besideTyping(): Modifier {
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(at) { Typing.beside += at; onDispose { Typing.beside -= at } }
    return onGloballyPositioned { at[0] = it }
}

/**
 * Around the whole app, on what is touched: a touch outside the field typed in puts the keyboard away, and so does scrolling, so
 * what was found under it can be seen (the Add box's results were left behind it). What was touched does its work as ever. A
 * button that writes in the field (Send, a suggestion) or goes to another field leaves the keyboard up.
 */
@Composable
fun Modifier.keyboardAway(): Modifier {
    val platform = LocalStore.current.platform
    if (platform.isTv || platform.hasWindow) return this
    val focus by rememberUpdatedState(LocalFocusManager.current); val keyboard by rememberUpdatedState(LocalSoftwareKeyboardController.current)
    val scope = rememberCoroutineScope()
    val root = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onGloballyPositioned { root[0] = it }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            val typed = Typing.now ?: return@awaitEachGesture
            if (down.type == PointerType.Mouse || Typing.holds(root[0]?.localToWindow(down.position) ?: down.position)) return@awaitEachGesture
            val words = typed.text.text.toString()
            while (true) {
                val c = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: break
                val by = c.position - down.position
                if (by.getDistance() > viewConfiguration.touchSlop) {
                    // Scrolled: only the keyboard goes. The field keeps the focus, as Search's suggestions close without it.
                    if (abs(by.y) > abs(by.x)) keyboard?.hide()
                    break
                }
                if (!c.pressed) {
                    // A moment for what was touched to do its work first. Forced: a drawer keeps the focus in it, and would keep the keyboard.
                    scope.launch { delay(60); if (Typing.now === typed && typed.text.text.toString() == words) { keyboard?.hide(); focus.clearFocus(force = true) } }
                    break
                }
            }
        }
    }
}
