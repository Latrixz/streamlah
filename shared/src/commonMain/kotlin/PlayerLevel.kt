package com.streamlah

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

/** The light or the sound as it is changed, for [LevelBar]: which of them, how much (0 to 1), and how many times it was set (each keeps the bar up a little longer). */
@Stable
class LevelShown {
    var of by mutableStateOf(Swipe.Volume); private set
    var at by mutableFloatStateOf(0f); private set
    var times by mutableIntStateOf(0); private set
    fun show(what: Swipe, level: Float) { of = what; at = level.coerceIn(-1f, 1f); times++ }
    /** How far the light was taken below the screen's own least (0 to 1): black laid over the player, as no screen goes lower by itself. */
    var dark by mutableFloatStateOf(0f); private set
    private var past = 0f
    /**
     * A finger's step at the light ([nudge] sets the screen's own). At its least, going on down darkens the player, shown as less than nothing;
     * a little way must be swiped there first, so that a swipe to the least stops at it. Up again takes that away before the screen gets brighter.
     */
    fun light(by: Float, nudge: (Float) -> Float) {
        if (dark == 0f) {
            val now = nudge(by)
            if (by > 0f) past = 0f
            if (by >= 0f || now > LEAST) { show(Swipe.Brightness, now); return }
        }
        past = (past - by).coerceIn(0f, CATCH + 1f); dark = (past - CATCH).coerceIn(0f, 1f)
        show(Swipe.Brightness, -dark)
    }
    // What the swipe under way began from, where it changed it: the sound; the light, and how far past its least it was.
    private var soundWas: Float? = null; private var lightWas: Pair<Float, Float>? = null
    fun swipeBegins() { soundWas = null; lightWas = null }
    fun swipeSound(by: Float, nudge: (Float) -> Float) { if (soundWas == null) soundWas = nudge(0f); show(Swipe.Volume, nudge(by)) }
    fun swipeLight(by: Float, nudge: (Float) -> Float) { if (lightWas == null) lightWas = nudge(0f) to past; light(by, nudge) }
    /**
     * The swipe was taken away from the player (the phone took it for its own, to its home screen say): the sound and the light as they
     * were before it. Going to an iPhone's small window could leave the sound very loud (the owner).
     */
    fun swipeTaken(sound: (Float) -> Float, light: (Float) -> Float) {
        soundWas?.let { sound(it - sound(0f)) }
        lightWas?.let { (was, dim) -> past = dim; dark = (dim - CATCH).coerceIn(0f, 1f); light(was - light(0f)) }
        swipeBegins()
    }
    /** The screen has its own light again. */
    fun lit() { past = 0f; dark = 0f }
}

/** The least a phone's screen is set to: 0 on an iPhone, a hundredth on Android. */
private const val LEAST = .011f
/** How much of the player's height is swiped at the least before it darkens. */
private const val CATCH = .06f
/** The black over the player at its darkest: what is under it can still be made out. */
private const val DARKEST = .85f

/** How far above a picture with black over it the bar sits, its own height among it. */
private val OVER = 40.dp

/**
 * The light or the sound as a finger, a key or the wheel changes it: its sign, a thin line and the number, at the top in the middle, with nothing
 * behind them but their own shadow (the owner's choice of the mockups). A phone held upright has it in the black just over a wide picture, covering
 * nothing; elsewhere it is at the very top, or right under the title while the controls show ([head], where they end, 0 while hidden).
 * [under]: something else is at the very top. It goes a moment after the last change.
 * Under it lies the black of a light below the screen's least ([LevelShown.dark]), over the video and its controls, but not in a [small] window.
 */
@Composable
fun BoxScope.LevelBar(level: LevelShown, ratio: Float, head: Float, under: Boolean, small: Boolean, hidden: Boolean) {
    if (level.dark > 0f && !small) Canvas(Modifier.matchParentSize()) { drawRect(Color.Black, alpha = level.dark * DARKEST) }
    val store = LocalStore.current; val light = store.light; val dens = LocalDensity.current
    var up by remember { mutableStateOf(false) }; var seen by remember { mutableIntStateOf(level.times) }
    LaunchedEffect(level.times, hidden) { if (hidden) seen = level.times else if (level.times > seen) { up = true; delay(900) }; up = false }
    if (hidden) return
    BoxWithConstraints(Modifier.matchParentSize()) {
        // The shape it is shown in: the person's own (16:9…), or the video's; none where it fills the screen.
        val fit = if (ratio > 0f) fitHere(store.prefs.fit, ratio, maxWidth / maxHeight) else Fit.Fit; val shape = if (ratio <= 0f) 0f else fit.shape ?: if (fit == Fit.Fit) ratio else 0f
        val black = if (shape > 0f) (maxHeight - maxWidth / shape) / 2 else 0.dp
        val safe = with(dens) { WindowInsets.safeDrawing.getTop(this).toDp() } + store.platform.topBar
        val foot = with(dens) { head.toDp() }
        val top = maxOf(safe + (if (under) 60.dp else 16.dp), if (head > 0f) foot + 6.dp else 0.dp, if (maxHeight > maxWidth) black - OVER else 0.dp)
        AnimatedVisibility(up, Modifier.align(Alignment.TopCenter).padding(top = top), enter = fadeIn(if (light) snap() else tween(120)), exit = fadeOut(if (light) snap() else tween(260))) {
            val said = level.of.label; val at by animateFloatAsState(level.at, if (light) snap() else tween(90))
            val n = (level.at * 100).roundToInt()
            Row(Modifier.clearAndSetSemantics { contentDescription = "$said $n%" }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Canvas(Modifier.size(20.dp)) { shaded { c, more -> if (level.of == Swipe.Brightness) { if (n < 0) moon(c, more) else sun(at.coerceAtLeast(0f), c, more) } else speaker(at, n == 0, c, more) } }
                Canvas(Modifier.width(if (store.platform.hasWindow || store.platform.isTv) 220.dp else 170.dp).height(8.dp)) {
                    val w = 4.dp.toPx(); val y = size.height / 2; val from = Offset(w / 2, y)
                    fun to(x: Float) = Offset(w / 2 + (size.width - w) * x, y)
                    for (more in SOFT) drawLine(SHADE, from, to(1f), w + more.dp.toPx(), StrokeCap.Round)
                    drawLine(Color.White.copy(alpha = .38f), from, to(1f), w, StrokeCap.Round)
                    if (at > 0f) drawLine(Color.White, from, to(at), w, StrokeCap.Round)
                    // Below nothing it fills from its other end: the light still goes to the left as the finger goes down.
                    else if (n < 0) drawLine(Color.White, to(1f + at), to(1f), w, StrokeCap.Round)
                }
                Txt("$n", LocalType.current.label.copy(color = Color.White, shadow = Shadow(Color(0xCC000000), blurRadius = 8f)), Modifier.widthIn(min = 28.dp), 1)
            }
        }
    }
}

/** The shadow: faint dark, a few times over, each a little thinner, so that it fades out. */
private val SHADE = Color(0x1C000000); private val SOFT = listOf(7f, 5.5f, 4f, 2.5f, 1.2f)
/** Its shadow first, then white over it: seen on a bright picture as on a dark one. */
private fun DrawScope.shaded(draw: DrawScope.(Color, Float) -> Unit) { for (more in SOFT) draw(SHADE, more.dp.toPx()); draw(Color.White, 0f) }

/** A loudspeaker on a square of 24: its waves come one after the other with the sound; crossed out when there is none. */
private fun DrawScope.speaker(at: Float, silent: Boolean, c: Color, more: Float) = square { u ->
    val line = Stroke(2 * u + more, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val body = Path().apply { moveTo(4 * u, 9.5f * u); lineTo(7.2f * u, 9.5f * u); lineTo(12 * u, 5.5f * u); lineTo(12 * u, 18.5f * u); lineTo(7.2f * u, 14.5f * u); lineTo(4 * u, 14.5f * u); close() }
    if (more == 0f) drawPath(body, c)
    drawPath(body, c, style = line)
    if (silent) { drawLine(c, Offset(16 * u, 9.5f * u), Offset(21 * u, 14.5f * u), line.width, StrokeCap.Round); drawLine(c, Offset(21 * u, 9.5f * u), Offset(16 * u, 14.5f * u), line.width, StrokeCap.Round) }
    else for ((r, from) in listOf(4.2f to 0f, 8.2f to .45f)) {
        val seen = ((at - from) / .1f).coerceIn(0f, 1f)
        if (seen > 0f) drawArc(c.copy(alpha = c.alpha * seen), -42f, 84f, false, Offset((12 - r) * u, (12 - r) * u), Size(2 * r * u, 2 * r * u), style = line)
    }
}

/** A sun on a square of 24, its rays longer the brighter. */
private fun DrawScope.sun(at: Float, c: Color, more: Float) = square { u ->
    drawCircle(c, 4.5f * u + more / 2, center)
    val to = 8f + 2.5f * at
    for (i in 0 until 8) { val a = i * PI / 4; val d = Offset(cos(a).toFloat(), sin(a).toFloat()); drawLine(c, center + d * (7.5f * u), center + d * (to * u), 2 * u + more, StrokeCap.Round) }
}

/** A crescent moon on a square of 24: darker than the screen's own least. */
private fun DrawScope.moon(c: Color, more: Float) = square { u ->
    fun disc(x: Float, y: Float, r: Float) = Path().apply { addOval(Rect(Offset(x * u, y * u), r * u)) }
    val shape = Path.combine(PathOperation.Difference, disc(11.5f, 12.5f, 8.5f), disc(15.5f, 8.5f, 7.5f))
    if (more == 0f) drawPath(shape, c) else drawPath(shape, c, style = Stroke(more, join = StrokeJoin.Round))
}

private inline fun DrawScope.square(draw: DrawScope.(Float) -> Unit) = draw(size.minDimension / 24f)
