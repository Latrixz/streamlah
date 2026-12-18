package com.streamlah

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Christmas, by this device's date ("2026-12-17"): 1 to 25 December. From the 26th there is no snow and no switch for it in Settings, until the 1st of the next. */
fun snowSeason(today: String): Boolean {
    if (today.length < 10) return false
    val m = today.substring(5, 7).toIntOrNull() ?: return false
    val d = today.substring(8, 10).toIntOrNull() ?: return false
    return m == 12 && d in 1..25
}

/** Whether snow falls now: chosen ([Prefs.snow], on unless turned off), Christmas, and things move at all (not with light graphics, nor a window put away, nor Movement None).
 *  Never on a TV, whatever its look (the owner asked). */
fun Store.snowsNow(today: String = platform.today()) = prefs.snow && !platform.isTv && !still && motion != Motion.None && snowSeason(today)

/** One flake: where it starts, how big, how fast it falls and sways. Sizes in dp, speeds in dp a second. */
private class Flake(r: Random) {
    val x = r.nextFloat()
    val y = r.nextFloat()
    // Bigger ones are nearer: they fall faster and show more.
    val near = r.nextFloat()
    val size = 1.1f + near * 2.2f
    val fall = 12f + near * 22f
    val sway = 5f + r.nextFloat() * 12f
    val swayHz = .08f + r.nextFloat() * .14f
    val phase = r.nextFloat() * 2f * PI.toFloat()
    val alpha = .16f + near * .30f
    /** One in six is a small six-armed crystal, turning slowly; the rest are soft dots. */
    val crystal = r.nextInt(6) == 0
    val turn = (r.nextFloat() - .5f) * 30f
}

/**
 * A few faint snowflakes drifting down over the pages at Christmas ([snowSeason]), never on a TV; drawn under the video, the sheets and the
 * notices, and touched through: nothing about it can be pressed, focused or read aloud. Few (about one to each 22,000 square dp:
 * some 15 on a phone, at most 36), small, slow and faint, fading out in the lower part of the screen, so what is read is
 * barely crossed. Moved at every frame of the screen, drawn on its own layer: the pages under it are not drawn again for it.
 */
@Composable
fun Snow(store: Store, modifier: Modifier = Modifier) {
    // The date looked at again every 10 minutes, so it starts and stops on its own at the season's ends.
    var today by remember { mutableStateOf(store.platform.today()) }
    LaunchedEffect(Unit) { while (true) { delay(600_000); today = store.platform.today() } }
    if (!store.snowsNow(today)) return
    val flakes = remember { val r = Random(2512); List(36) { Flake(r) } }
    var seconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        // At each of the screen's own frames: with a rest between (30 a second), the frames came 2, 3 or 4 of the screen's apart and the flakes jerked.
        // As an endless animation: where those are stopped (a test), the flakes stay where they are.
        val start = withInfiniteAnimationFrameNanos { it }
        while (true) withInfiniteAnimationFrameNanos { seconds = (it - start) / 1e9f }
    }
    val tint = if (Ink.light) Color(0xFF8DA4BF) else Color.White
    Canvas(modifier.fillMaxSize().graphicsLayer().testTag("snow")) {
        val t = seconds
        val dp = density
        val w = size.width; val h = size.height
        val count = (w * h / (dp * dp) / 22_000f).toInt().coerceIn(8, flakes.size)
        // A flake goes off the bottom and comes back at the top, a little above it.
        val span = h + 24f * dp
        for (i in 0 until count) {
            val f = flakes[i]
            val y = ((f.y * span + f.fall * dp * t) % span) - 12f * dp
            val x = f.x * w + sin(t * f.swayHz * 2f * PI.toFloat() + f.phase) * f.sway * dp
            // Full at the top, gone by the bottom fifth: less over what is read in the middle and the tabs below.
            val down = (y / h).coerceIn(0f, 1f)
            val fade = if (down < .45f) 1f else (1f - (down - .45f) / .35f).coerceIn(0f, 1f)
            if (fade <= 0f) continue
            val a = f.alpha * fade
            if (f.crystal) crystal(Offset(x, y), (f.size + 2.2f) * dp, f.turn * t, tint.copy(alpha = a * .9f))
            else {
                drawCircle(tint.copy(alpha = a * .3f), f.size * dp * 1.9f, Offset(x, y))
                drawCircle(tint.copy(alpha = a), f.size * dp, Offset(x, y))
            }
        }
    }
}

/** Six arms with a small fork on each, turned by [degrees]. */
private fun DrawScope.crystal(at: Offset, radius: Float, degrees: Float, color: Color) {
    val stroke = radius / 5.5f
    rotate(degrees, at) {
        for (k in 0 until 6) {
            val a = k * PI.toFloat() / 3f
            val dx = cos(a); val dy = sin(a)
            val end = Offset(at.x + dx * radius, at.y + dy * radius)
            drawLine(color, at, end, stroke, StrokeCap.Round)
            // The fork, two thirds out.
            val mid = Offset(at.x + dx * radius * .6f, at.y + dy * radius * .6f)
            for (s in listOf(-1f, 1f)) {
                val b = a + s * PI.toFloat() / 4f
                drawLine(color, mid, Offset(mid.x + cos(b) * radius * .35f, mid.y + sin(b) * radius * .35f), stroke, StrokeCap.Round)
            }
        }
    }
}
