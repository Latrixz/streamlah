package com.streamlah

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Still watching? (the owner): episodes that began by themselves one after another, nothing pressed meanwhile, are counted; at the
 * profile's number ([Prefs.stillAsk]) it is asked, small, in a corner, the video going on. Anything pressed, tapped or clicked answers
 * it. Nobody answering for [SECONDS], the video pauses there and says so: only that much of the episode counts as watched.
 * Never in a watch party (it has its own) nor in Swipe's feed.
 */
class StillWatching {
    /** Episodes in a row that began by themselves, nothing pressed since. */
    var inARow by mutableIntStateOf(0); private set
    var asking by mutableStateOf(false); internal set
    var left by mutableIntStateOf(SECONDS); internal set
    var paused by mutableStateOf(false); internal set
    /** The next episode began by itself. */
    fun playedOn() { inARow++ }
    /** Something pressed: the count starts again, and the question is answered. Whether it was being asked. */
    fun answered(): Boolean { inARow = 0; val was = asking; asking = false; return was }
    /** Going on after the pause, by its Resume or the player's own Play. */
    fun goneOn() { paused = false; inARow = 0 }
    companion object { const val SECONDS = 60 }
}

/** [ask]: after how many ([Prefs.stillAsk]; 0 never); [allowed]: a video playing, not a party's nor Swipe's; [pause]: the player paused. */
@Composable
fun rememberStillWatching(ask: Int, allowed: Boolean, pause: () -> Unit): StillWatching {
    val w = remember { StillWatching() }
    val due = ask > 0 && allowed && w.inARow >= ask
    LaunchedEffect(due) { if (due && !w.paused) w.asking = true }
    LaunchedEffect(w.asking) {
        if (!w.asking) return@LaunchedEffect
        w.left = StillWatching.SECONDS
        while (w.left > 0) { delay(1000); w.left-- }
        w.asking = false; w.paused = true; pause()
    }
    return w
}

/** The ring that counts the minute down, its seconds in it. */
@Composable
private fun Countdown(left: Int, size: Int) {
    val type = LocalType.current; val accent = Ink.pandan
    Box(Modifier.size(size.dp), Alignment.Center) {
        Canvas(Modifier.size(size.dp)) {
            val w = 3.dp.toPx(); val r = Size(this.size.width - w, this.size.height - w); val o = Offset(w / 2, w / 2)
            drawArc(Color(0x33FFFFFF), 0f, 360f, false, o, r, style = Stroke(w))
            drawArc(accent, -90f, 360f * left / StillWatching.SECONDS, false, o, r, style = Stroke(w, cap = StrokeCap.Round))
        }
        Txt("$left", type.label.copy(color = Color.White))
    }
}

/** Asking: small, in a corner, over the video as it goes on. */
@Composable
fun StillAskingCard(w: StillWatching, modifier: Modifier) {
    val type = LocalType.current
    AnimatedVisibility(w.asking, modifier, enter = fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 3 }, exit = fadeOut(tween(250))) {
        Row(Modifier.widthIn(max = 360.dp).smokeGlass(RoundedCornerShape(18.dp), Color(0xEB101319), CARD_VEIL).padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Countdown(w.left, 40)
            Column(Modifier.weight(1f, fill = false)) {
                Txt(tr("Still watching?"), type.row.copy(color = Color.White), maxLines = 2)
                Txt(tr("Pauses in {1} s", w.left), type.small.copy(color = Color(0xFFB9BAB4)), maxLines = 2)
            }
            Button(tr("Yes"), null, Look.Primary) { w.answered() }
        }
    }
}

/** Nobody answered: paused, with Resume (the focus on it) and Back to the title. */
@Composable
fun StillPausedCard(w: StillWatching, modifier: Modifier, goOn: () -> Unit, leave: () -> Unit) {
    if (!w.paused) return
    val type = LocalType.current
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(50); runCatching { first.requestFocus() } }
    Column(modifier.widthIn(max = 440.dp).smokeGlass(RoundedCornerShape(24.dp), Color(0xF2101319), CARD_VEIL).padding(28.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp).background(Color(0x22FFFFFF), CircleShape), Alignment.Center) { Icon(Icons.pause, 24.dp, Color.White) }
        Txt(tr("Paused"), type.title.copy(color = Color.White, textAlign = TextAlign.Center))
        Txt(tr("Nobody answered, so it stopped here. Your place is kept."), type.label.copy(color = Color(0xFFB9BAB4), textAlign = TextAlign.Center), maxLines = 4)
        Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Button(tr("Resume"), Icons.play, Look.Primary, Modifier.focusRequester(first)) { goOn() }
            Button(tr("Back to the title")) { leave() }
        }
    }
}
