package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** How much moves: nothing with light graphics; on a television, only what the remote lands on, unless Full is chosen in Settings; on phones and computers, all of it. */
enum class Motion(val word: String) { Full("All of it"), Light("Less"), None("None"); val label get() = tr(word) }

val Store.motion: Motion get() = when { light -> Motion.None; prefs.moves != null -> prefs.moves!!; platform.isTv && prefs.graphics != Graphics.Full -> Motion.Light; else -> Motion.Full }

/**
 * Whether the picture in the corner (the rail's, a phone's top bar, the one flying to Settings) moves in its frame: only when
 * everything moves. It is on every page, and a frame moving there drew the whole window again and again, for ever: with light
 * graphics (any device under 2.3 GB, most TVs) one's own frame moved, and a projector spent its time on it, the remote waiting
 * (about 400 frames in 6 s with nothing touched; none now). It moves on its own pages (Profile, Frames), but never on a TV ([facesStill]).
 */
val Store.cornerMoves: Boolean get() = motion == Motion.Full && !away

/** On a TV no frame or picture moves, anywhere (the owner asked): each moving one drew the whole window again and again. */
val Store.facesStill: Boolean get() = platform.isTv || away

/**
 * A page, tab or row that has just come: what is drawn in it in its first moments comes in as a wave, one after another.
 * Going back to a page brings nothing in; nor does a row seen before on the same page, scrolled back to.
 */
class Arrival(val on: Boolean) {
    private val born = TimeSource.Monotonic.markNow()
    private var count = 0
    private val seen = mutableSetOf<Any>()
    /** Its place in the wave, or null when the wave is over. */
    fun next(): Int? = if (on && born.elapsedNow() < 900.milliseconds) count++ else null
    /** Whether [key] is here for the first time. */
    fun first(key: Any): Boolean = on && seen.add(key)
    val fresh get() = born.elapsedNow() < 1500.milliseconds
}

val LocalArrival = staticCompositionLocalOf<Arrival?> { null }

/** What is in [content] comes in as a wave, if [on] says so of the one around it. A new [key], a new wave. */
@Composable
fun Arrives(key: Any? = null, on: (Arrival?) -> Boolean = { true }, content: @Composable () -> Unit) {
    val parent = LocalArrival.current
    val a = remember(key) { Arrival(on(parent)) }
    CompositionLocalProvider(LocalArrival provides a, content = content)
}

/** Comes in with its wave: up a little, from nothing. Only on phones and computers. */
@Composable
fun Modifier.arrives(): Modifier {
    val a = LocalArrival.current ?: return this
    if (LocalStore.current.motion != Motion.Full) return this
    val k = remember { a.next()?.let { it to Animatable(0f) } } ?: return this
    LaunchedEffect(Unit) { delay(minOf(k.first, 7) * 40L); k.second.animateTo(1f, spring(dampingRatio = .8f, stiffness = 260f)) }
    return graphicsLayer {
        val v = k.second.value
        alpha = v.coerceIn(0f, 1f); translationY = (1 - v) * 22.dp.toPx()
        val s = .94f + .06f * v; scaleX = s; scaleY = s
    }
}

/**
 * From [from] to [to] over [ms], again and again, by the frame's own clock: it moves however fast Compose's animations are set
 * to go. On a TV with light graphics they end at once (see [StillMotion]), as with Android's animations turned off; what shows
 * that something is under way (a loading sign, an update coming down) and the screensaver's drift must still be seen to move.
 */
@Composable
fun rememberLoop(from: Float, to: Float, ms: Int): State<Float> = produceState(from, from, to, ms) {
    // As an endless animation, which a screen waiting to settle (a test's) doesn't wait for.
    val start = androidx.compose.animation.core.withInfiniteAnimationFrameNanos { it }
    while (true) androidx.compose.animation.core.withInfiniteAnimationFrameNanos { t -> value = from + (to - from) * (((t - start) / 1_000_000L) % ms).toFloat() / ms }
}
