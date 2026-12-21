package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** What the player last asked of how the phone is held, so [TurnCover] knows a turn is coming. */
class TurnAsk {
    var asked by mutableStateOf<Way?>(null); internal set
    var times by mutableIntStateOf(0); internal set
}

/**
 * The player asks the phone to lie down, stand up, or be held as it likes. Only a change is a turn to cover: the player's layer
 * begun again as the person turned the phone themselves (Music's, its page turned) asks again as it was, and was covered in black
 * for most of a second, as the owner found.
 */
fun Store.askTurn(way: Way?) { if (way != turnAsk.asked) { turnAsk.asked = way; turnAsk.times++ }; platform.turn(way) }

/**
 * A phone turning into the player or back out of it drew what was on the screen in the wrong shape for a moment and then laid it
 * out again mid-turn (the title page wide as the player closed, then jumping upright): jerky, as the owner found. Black, as the
 * player is, covers it from the moment the turn is asked until the window has its new shape, then fades away from what is now
 * laid out as it will stay. Phones only (a tablet and a TV don't turn for the player).
 */
@Composable fun TurnCover(store: Store, playing: Boolean) {
    if (store.platform.isTv || !store.platform.hasTouch) return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (minOf(maxWidth, maxHeight) >= 600.dp) return@BoxWithConstraints
        val lying = maxWidth > maxHeight
        val lyingNow by rememberUpdatedState(lying)
        // The player closed while the phone lay down: covered in this very frame, before the page under it is drawn wide.
        val was = remember { booleanArrayOf(playing) }
        // Only where the player held the phone a way: its letting go comes next and takes the cover away (nothing else would).
        val left = was[0] && !playing && lying && store.turnAsk.asked != null
        SideEffect { was[0] = playing }
        val ask = store.turnAsk.times
        val turns = ask > 0 && if (store.turnAsk.asked == Way.Wide) !lying else lying
        val seen = remember { intArrayOf(0) }
        var held by remember { mutableStateOf(false) }
        val fade = remember { Animatable(1f) }
        LaunchedEffect(ask) {
            val from = lyingNow
            val want = store.turnAsk.asked
            if (!(ask > 0 && if (want == Way.Wide) !from else from)) { seen[0] = ask; held = false; return@LaunchedEffect }
            seen[0] = ask; held = true; fade.snapTo(1f)
            try {
                // Let go, the phone may well stay as it is held: then it isn't waited for long.
                withTimeoutOrNull(if (want == null) 400L else 1200L) { snapshotFlow { lyingNow }.first { it != from } }
                delay(120)
                fade.animateTo(0f, tween(if (store.light) 0 else 220))
            } finally { held = false }
        }
        if (left || held || turns && ask != seen[0]) Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (held) fade.value else 1f }.background(Color.Black)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } })
    }
}
