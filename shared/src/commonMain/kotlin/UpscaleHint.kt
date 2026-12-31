package com.streamlah

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Once on a device, a word that anime upscaling is there: an anime at 720p or less playing a while, upscaling off, where this
 * device can draw it, and not only in one pass ([Platform.upscalesSimply]: there it is for who looks for it). It goes by itself after [SHOWN_MS], or swiped away (any side, or up), or ×; Turn on chooses Fast ([turnOn]). On a
 * television the player's own keys answer it ([PlayerScreen]): OK turns it on, Back closes it.
 */
class UpscaleHint {
    var shown by mutableStateOf(false); internal set
    /** An upscaled video has just begun: Anime4K's mark in the corner, for [MARK_MS]. */
    var marked by mutableStateOf(false); internal set
    fun close() { shown = false }
    companion object {
        /** Playing this long before it is said, out of the way of the title's opening and its rating. */
        const val AFTER_MS = 20_000L
        const val MARK_MS = 3_000L
        const val SHOWN_MS = 10_000L
        /** Below this height a video gains most: drawn twice as large. */
        const val SMALL = 720
    }
}

/** Whether the hint is due, and once it has shown, kept so ([Prefs.upscaleHinted]), never again on this device. */
@Composable
fun rememberUpscaleHint(type: String?, height: Int, playing: Boolean, /** What plays, to mark each once. */ of: Any? = null, /** It can be drawn: [Player.canUpscale]. */ can: Boolean = true): UpscaleHint {
    val store = LocalStore.current
    val p = store.prefs
    val hint = remember { UpscaleHint() }
    val due = store.platform.upscales && !store.platform.upscalesSimply && p.upscale.mode == Upscale.Off && !p.upscaleHinted && Anime4K.drawnOver(type) && height in 1..UpscaleHint.SMALL
    LaunchedEffect(due, playing) {
        if (!due || !playing) return@LaunchedEffect
        delay(UpscaleHint.AFTER_MS)
        hint.shown = true
        store.setPrefs { it.copy(upscaleHinted = true) }
    }
    LaunchedEffect(hint.shown) { if (hint.shown) { delay(UpscaleHint.SHOWN_MS); hint.shown = false } }
    val drawn = upscaledHere(type) && can; val begun = remember(of) { mutableStateOf(false) }
    LaunchedEffect(of, playing) {
        if (!playing || begun.value) return@LaunchedEffect
        begun.value = true
        if (drawn) try { hint.marked = true; delay(UpscaleHint.MARK_MS) } finally { hint.marked = false }
    }
    return hint
}

/** Turned on from the hint: Fast, or Lightest on a phone with little (its chip is as weak as its memory is short), said where it is changed. */
fun UpscaleHint.turnOn(store: Store) {
    store.setPrefs { it.copy(upscale = Upscaling(Upscale.A, least = store.platform.lightByDefault)) }
    store.notice = tr("Anime upscaling is on. Change it in Video effects.")
    close()
}

@Composable
fun UpscaleHintCard(hint: UpscaleHint, modifier: Modifier, /** The controls are up, their keys where the mark would be. */ busy: Boolean = false) {
    val store = LocalStore.current
    AnimatedVisibility(hint.marked && !hint.shown && !busy, modifier, enter = fadeIn(tween(300)), exit = fadeOut(tween(400))) { Anime4KPill(store.prefs.upscale.mode) }
    val type = LocalType.current
    AnimatedVisibility(hint.shown, modifier, enter = fadeIn(tween(300)) + slideInVertically(tween(300)) { -it / 3 }, exit = fadeOut(tween(250))) {
        var drag by remember { mutableStateOf(Offset.Zero) }
        var dragging by remember { mutableStateOf(false) }
        val x by animateFloatAsState(drag.x, if (dragging) snap() else spring())
        val y by animateFloatAsState(drag.y.coerceAtMost(0f), if (dragging) snap() else spring())
        Column(Modifier
            .graphicsLayer { translationX = x; translationY = y; alpha = (1f - maxOf(kotlin.math.abs(x), -y * 2) / (size.width.coerceAtLeast(1f))).coerceIn(0f, 1f) }
            .pointerInput(Unit) {
                val far = 90.dp.toPx()
                detectDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false; if (kotlin.math.abs(drag.x) > far || drag.y < -far / 2) hint.close() else drag = Offset.Zero },
                    onDragCancel = { dragging = false; drag = Offset.Zero },
                ) { change, by -> change.consume(); drag += by }
            }
            .width(300.dp).background(Ink.base, RoundedCornerShape(18.dp)).padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(tr("Make it sharper?"), type.row, Modifier.weight(1f).padding(top = 10.dp))
                PlayerKey(Icons.close, tr("Close"), 36) { hint.close() }
            }
            Txt(tr("Anime upscaling draws this video's lines crisper. It's in Video effects."), type.small, Modifier.padding(top = 4.dp, end = 10.dp, bottom = 14.dp), 3)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Button(tr("Turn on"), Icons.sparkle, Look.Primary) { hint.turnOn(store) } }
        }
    }
}
