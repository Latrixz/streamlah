package com.streamlah

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** When a key, a click or a touch last came; and whether the screensaver is over everything now. */
object Idle {
    var at by mutableLongStateOf(0L)
    var saver by mutableStateOf(false)
    /** Touches and clicks go nowhere until then: just after a finger or face opened something, the taps meant for the PIN pad
     *  that was under it don't land on what opened (a show's Play on Home). */
    var deafUntil = 0L
}

/** Drawn [part] (hundredths) in from each edge: for a television that cuts its edges off. */
fun Modifier.inset(part: Int): Modifier = if (part <= 0) this else layout { m, c ->
    if (!c.hasBoundedWidth || !c.hasBoundedHeight) { val p = m.measure(c); return@layout layout(p.width, p.height) { p.place(0, 0) } }
    val dx = c.maxWidth * part / 100; val dy = c.maxHeight * part / 100
    val p = m.measure(Constraints.fixed(c.maxWidth - dx * 2, c.maxHeight - dy * 2))
    layout(c.maxWidth, c.maxHeight) { p.place(dx, dy) }
}

/** Whether times are written with AM and PM now: the person's choice ([AppLook.clock]), else as the device's clock is. Set by [App]. */
object ClockHours { var twelve by mutableStateOf(false) }

/** The time here, as 21:05, or 9:05 PM. */
fun clockText(at: Long): String = dayTime((at + zoneOffsetMs(at)).mod(86_400_000L) / 60_000L)

/** [mins] since midnight as a time of day, as the person has them: 21:05, or 9:05 PM. */
fun dayTime(mins: Long): String {
    val h = mins / 60; val m = (mins % 60).toString().padStart(2, '0')
    if (!ClockHours.twelve) return "$h:$m"
    val t = "${(h + 11) % 12 + 1}:$m"
    return if (h < 12) tr("{1} AM", t) else tr("{1} PM", t)
}

/** The time, a minute at a time; right at once as the app is come back to (a wait doesn't go on while a phone sleeps), and not counted out of sight. */
@Composable
fun rememberClock(): String {
    val platform = LocalStore.current.platform
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val now by produceState(clockText(platform.now()), life) {
        life.currentStateFlow.map { it.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }.distinctUntilChanged().collectLatest { seen ->
            while (seen) { platform.freshZone(); value = clockText(platform.now()); delay(1_000L * (60 - (platform.now() / 1000 % 60)).coerceAtLeast(1)) }
        }
    }
    return now
}

/** A television's clock in the corner of Home. */
@Composable
fun TvClock(modifier: Modifier, ground: Color = Ink.base.copy(alpha = .55f)) {
    val type = LocalType.current
    Txt(rememberClock(), type.row.copy(fontSize = 22.sp, color = Ink.ivory.copy(alpha = .86f)), modifier.background(ground, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 6.dp))
}

/** Watches for nothing being pressed for [Prefs.screensaver] minutes, then shows the screensaver; any key or touch puts it away. */
@Composable
fun BoxScope.Screensaver(on: Boolean) {
    val store = LocalStore.current
    val minutes = store.prefs.screensaver
    LaunchedEffect(on, minutes) {
        if (Idle.at == 0L) Idle.at = store.platform.now()
        while (on && minutes > 0) { delay(5_000); if (!Idle.saver && store.platform.now() - Idle.at >= minutes * 60_000L) Idle.saver = true }
        Idle.saver = false
    }
    AnimatedVisibility(Idle.saver && on, Modifier.matchParentSize(), enter = fadeIn(tween(1200)), exit = fadeOut(tween(300))) { Saver() }
}

/** Posters from My list (then what was watched) drifting up in columns, slowly, over black, the time in a corner. */
@Composable
fun Saver(modifier: Modifier = Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val titles = remember(store.saved.library, store.saved.history) {
        (store.saved.library + store.saved.history.map { it.title }).filter { !it.poster.isNullOrEmpty() }.distinctBy { it.key }.take(40)
    }
    BoxWithConstraints(modifier.fillMaxSize().background(Color.Black).clipToBounds()) {
        val columns = if (maxWidth > 900.dp) 6 else if (maxWidth > 600.dp) 4 else 3
        val w = (maxWidth - 24.dp * (columns + 1)) / columns; val h = w * 1.5f
        if (titles.isNotEmpty()) Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), Arrangement.spacedBy(24.dp)) {
            for (c in 0 until columns) {
                val mine = titles.filterIndexed { i, _ -> i % columns == c }.ifEmpty { titles }
                val tall = (h + 24.dp) * mine.size
                // Each column its own pace, half of them going the other way.
                val v by rememberLoop(0f, 1f, 90_000 + c * 17_000)
                Column(Modifier.width(w).fillMaxHeight().graphicsLayer { translationY = -((if (c % 2 == 0) v else 1f - v) * tall.toPx()) }.wrapContentHeight(Alignment.Top, unbounded = true), Arrangement.spacedBy(24.dp)) {
                    // Twice over, so the end runs into the beginning.
                    for (round in 0..1) for (t in mine) Poster(t, w, h, Modifier.graphicsLayer { alpha = .62f }, radius = 14.dp)
                }
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .1f), Color.Black.copy(alpha = .75f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(48.dp)) {
            Txt(rememberClock(), type.hero.copy(fontSize = 72.sp, lineHeight = 76.sp, color = Color.White))
            Txt("Streamlah", type.label.copy(color = Color.White.copy(alpha = .7f)))
        }
    }
}
