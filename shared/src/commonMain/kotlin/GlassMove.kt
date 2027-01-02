package com.streamlah

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/*
 * Liquid glass that moves (Settings › Appearance › Liquid glass › Liquid movement; Discord, KnightX): the open tab's drop goes with the finger.
 * Not on a TV, with light graphics or with less movement. What moves on every theme is in Bounce.kt.
 */

/** Whether glass moves as a liquid here ([Ink.flows], said by the app). */
internal fun liquidMoves(): Boolean = Ink.glass && Ink.flows

/** How long a finger lies on Home before pulling it moves the drop: a quick pull there is for the next category ([mediaSwipe]). */
internal const val HOME_HOLD_MS = 180L

/** The drop as drawn: from [x], [w] wide, on its way to [to]: drawn out towards it, and as much lower. */
internal fun dropOf(x: Float, w: Float, to: Float, tall: Float): Rect {
    val far = ((to - x) * .35f).coerceIn(-w * .6f, w * .6f); val thin = tall * .1f * (abs(far) / (w * .6f).coerceAtLeast(1f))
    return Rect(x + minOf(far, 0f), thin / 2, x + w + maxOf(far, 0f), tall - thin / 2)
}

/** The one of [spots] (where each begins, and its width) that is nearest [at]. */
internal fun <T> tabNear(spots: Map<T, Pair<Float, Float>>, at: Float): T? = spots.minByOrNull { (_, s) -> abs(s.first + s.second / 2 - at) }?.key

/**
 * A finger that goes along the tabs: [pull] with where it is, [let] when it is let go (false where the touch was taken away). Up and down isn't
 * for this, nor is a quick pull beginning on a tab that has a pull of its own ([waits] at that place).
 */
internal suspend fun PointerInputScope.slidesAlong(waits: (Float) -> Boolean, pull: (Float) -> Unit, let: (Boolean) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(false, PointerEventPass.Initial); val slow = waits(down.position.x); var mine = false
    while (true) {
        val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
        if (c == null || !mine && c.isConsumed) { if (mine) let(false); return@awaitEachGesture }
        if (!c.pressed) { if (mine) { c.consume(); let(true) }; return@awaitEachGesture }
        if (!mine) {
            val far = c.position - down.position
            if (far.getDistance() < viewConfiguration.touchSlop) continue
            if (abs(far.x) < abs(far.y) || slow && c.uptimeMillis - down.uptimeMillis < HOME_HOLD_MS) return@awaitEachGesture
            mine = true
        }
        if (mine) { c.consume(); pull(c.position.x) }
    }
}
