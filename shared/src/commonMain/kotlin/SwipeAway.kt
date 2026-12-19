package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/**
 * Something that says a moment (a notice, the downloading bar), swiped away: dragged sideways or down by a finger or a mouse, it
 * follows and fades; let go past a third of its width (half its height down) or flung, it slides out and [gone] runs; short of that,
 * it comes back. The way is taken from the drag's first move, so a swipe down doesn't drift. A tap still taps. [key] anew: in place again.
 * [up]: a card at the top, swiped up (or sideways) rather than down.
 */
fun Modifier.swipeAway(key: Any?, up: Boolean = false, gone: () -> Unit): Modifier = composed {
    val x = remember(key) { Animatable(0f) }; val y = remember(key) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val goneNow by rememberUpdatedState(gone)
    val along = if (up) -1f else 1f
    graphicsLayer {
        translationX = x.value; translationY = y.value
        alpha = (1f - maxOf(abs(x.value) / size.width.coerceAtLeast(1f), abs(y.value) / (size.height * 2).coerceAtLeast(1f))).coerceIn(0f, 1f)
    }.pointerInput(key) {
        val tracker = VelocityTracker(); var moved = Offset.Zero; var down: Boolean? = null
        fun back() { scope.launch { x.animateTo(0f, spring()) }; scope.launch { y.animateTo(0f, spring()) } }
        detectDragGestures(onDragStart = { tracker.resetTracking(); moved = Offset.Zero; down = null }, onDragCancel = ::back, onDragEnd = {
            val v = tracker.calculateVelocity(); val w = size.width.toFloat(); val h = size.height.toFloat()
            when {
                down == false && (abs(x.value) > w / 3 || (abs(v.x) > 1200f && sign(v.x) == sign(x.value))) -> scope.launch { x.animateTo(sign(x.value) * w * 1.2f, tween(160)); goneNow() }
                down == true && (abs(y.value) > h / 2 || abs(v.y) > 1200f && sign(v.y) == along) -> scope.launch { y.animateTo(along * h * 3, tween(160)); goneNow() }
                else -> back()
            }
        }) { c, by ->
            c.consume(); moved += by; tracker.addPosition(c.uptimeMillis, moved)
            if (down == null) down = abs(by.y) > abs(by.x)
            scope.launch { if (down == true) y.snapTo(if (up) (y.value + by.y).coerceAtMost(0f) else (y.value + by.y).coerceAtLeast(0f)) else x.snapTo(x.value + by.x) }
        }
    }
}
