package com.streamlah

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * The player's controls before there is a picture (While a video opens: Player; Sandeep and Neko Daioh, Discord): its own bars on black
 * from the first moment, in their places, what needs a video faint until there is one. [paused]: the person had it wait
 * ([PlayerVars.waits]); [words] what is out of the ordinary, said under the ring.
 */
@Immutable class Early(val paused: Boolean, val words: String?)

/** What works with no video yet. */
private val beforeVideo = setOf(Ctl.Minimise, Ctl.Turn, Ctl.Lock, Ctl.Play, Ctl.Previous, Ctl.Next, Ctl.Episodes, Ctl.Sources, Ctl.Fit, Ctl.Volume, Ctl.Mute, Ctl.Full, Ctl.Clock)

/** Whether [c] waits for a video: drawn faint, and passed over by a remote. */
internal fun Early?.dims(c: Ctl) = this != null && c !in beforeVideo

/** Faint and not to be pressed or come to, [said] what it is: it needs a video, and there is none yet. */
internal fun Modifier.faint(said: String?) = graphicsLayer { alpha = .35f; compositingStrategy = CompositingStrategy.ModulateAlpha }.focusProperties { canFocus = false }
    .clearAndSetSemantics { if (said != null) contentDescription = said; disabled() }
    .pointerInput(Unit) { awaitEachGesture { do { val e = awaitPointerEvent(PointerEventPass.Initial); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed }) } }

/** What is said under the ring: only what the bars don't show (the Sources button has the stream's name). */
internal fun earlyWords(store: Store, away: Boolean, choosing: Boolean, looking: Boolean, software: Boolean): String? = when {
    away -> tr("Playing in another app")
    choosing -> tr("Choose a stream to play")
    store.torrents.doing != null -> store.torrents.doing
    looking -> store.asking ?: store.lateAsking ?: tr("Its own didn't play. Looking in other sources")
    software -> tr("Switching to software decoding")
    else -> null
}

/** In the middle: a ring turning round Pause ([onToggle]), which has the video wait once it is there; the sign alone where a remote's bar has the button. */
@Composable
internal fun EarlyPlay(e: Early, onToggle: (() -> Unit)?, modifier: Modifier = Modifier) = Box(modifier.size(76.dp), Alignment.Center) {
    val turn = rememberLoop(0f, 360f, 1100); val accent = Ink.pandan
    // A layer of its own, as [Busy]'s: its frames redraw the ring alone.
    Canvas(Modifier.matchParentSize().graphicsLayer()) {
        val w = 4.dp.toPx(); val o = Offset(w / 2, w / 2); val s = Size(size.width - w, size.height - w)
        drawArc(Color.White.copy(alpha = .2f), 0f, 360f, false, o, s, style = Stroke(w))
        drawArc(accent, turn.value - 90f, 80f, false, o, s, style = Stroke(w, cap = StrokeCap.Round))
    }
    val said = if (e.paused) tr("Play") else tr("Pause")
    Box((if (onToggle != null) Modifier.pressable(30.dp, inside = CircleShape, onClick = onToggle).semantics { contentDescription = said } else Modifier).size(60.dp), Alignment.Center) {
        Icon(if (e.paused) PlayerIcons.play else PlayerIcons.pause, 32.dp, Color.White)
    }
    if (e.words != null) Txt(e.words, LocalType.current.small.copy(color = Color.White.copy(alpha = .85f), textAlign = TextAlign.Center),
        Modifier.wrapContentSize(unbounded = true).offset(y = 66.dp).width(280.dp), 2)
}

/** Beside the panel, or above it on a phone held upright: the way out and the ring go on, so the list doesn't stand on nothing. */
@Composable
internal fun BoxScope.EarlyBeside(e: Early, onToggle: () -> Unit, onBack: () -> Unit) {
    val top = LocalStore.current.platform.topBar
    Box(if (LocalWide.current) Modifier.fillMaxSize().padding(end = 430.dp) else Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight(.38f)) {
        EarlyPlay(e, onToggle, Modifier.align(Alignment.Center))
        Box(Modifier.align(Alignment.TopStart).padding(top = top).safeDrawingPadding().padding(start = 14.dp, top = 8.dp)) { PlayerKey(PlayerIcons.back, tr("Back"), 50, onClick = onBack) }
    }
}

/** A remote goes past it. */
internal fun Modifier.unfocused() = focusProperties { canFocus = false }
