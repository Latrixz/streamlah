package com.streamlah

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlin.math.*

/**
 * The opening animation (GitHub issue 41: "a smooth startup animation like Nuvio's, with a toggle to disable it"), as the owner
 * chose it on the drawing board (opening-animation-glint.html, "Brighter"): the app's icon, its own colours, as a tile of glass
 * that turns towards the person and catches a glint (moving as a phone is tilted); the glass melts away and the mark goes beside
 * the name, "Stream" coming out of a blur and "lah" landing with a lime glow; then one band of light, cream with lime and a
 * white core, sweeps across the screen, lighting the letters as it passes, and leaves the app behind it. About 3 s.
 *
 * It plays once a start of the app (the start arms it: [arm]), over the app, which is made beneath it all the while. A touch,
 * a click or any key ends it at once (faded in a fifth of a second). Off in Settings › Appearance (the person's, synced:
 * [AppLook.opening]). Where things move less (Settings › Appearance › Motion), only the name, faded in and out; with light graphics
 * (most TVs) or Android's animations off, the name alone a moment, no frames drawn between (a television with graphics on Automatic has all of it, for as long as it keeps up).
 */
object Opening {
    private var armed = false
    /** Still to play, or playing: over everything until it ends. */
    var due by mutableStateOf(false); private set
    /** Ended early by a touch or a key: it fades away at once. */
    var skipped by mutableStateOf(false); private set
    /** The start of the app (its window, its activity, the iPhone's screen): once for the process, never again as a screen comes back. */
    fun arm() { if (!armed) { armed = true; due = true } }
    /** The device has its animations turned off. (Asked here: with light graphics Android says so to every page, turned off or not.) */
    var systemStill = false
    fun skip() { if (due) skipped = true }
    /** Again, as if the app had just started (tests). */
    internal fun replay() { armed = true; due = true; skipped = false }
    fun done() { due = false; skipped = false }
}

// The shapes of brand/logo-on-dark.svg (Logo.kt), each in its own units: the mark spans x 226…851, y 171…851; the name y 86…230.
private class LogoShapes {
    private fun path(d: String) = PathParser().parsePathString(d).toPath()
    val top = path(LOGO_TOP); val stream = path(LOGO_STREAM); val name = path(LOGO_NAME); val lah = path(LOGO_LAH)
}

private val LIME = Color(0xFFC7F24A)
private val CREAM = Color(0xFFF5F1E8)
private val GROUND = Color(0xFF0B0C0F)

/** CSS's cubic-bezier(a, b, c, d) of the drawing board, on 0…1. */
private class Ease(a: Float, b: Float, c: Float, d: Float) { private val e = CubicBezierEasing(a, b, c, d); fun of(f: Float) = e.transform(f.coerceIn(0f, 1f)) }
private val OVERSHOOT = Ease(.2f, 1.2f, .4f, 1f)
private val MELT = Ease(.5f, 0f, .3f, 1f)
private val GLIDE = Ease(.7f, 0f, .2f, 1f)
private val OUT = Ease(.2f, .8f, .2f, 1f)
private val SWEEP = Ease(.55f, 0f, .25f, 1f)
private val GLINT = Ease(.4f, 0f, .2f, 1f)

/** How far from [from] to [to] (ms) the time [t] is, 0…1, eased. */
private fun part(t: Float, from: Float, to: Float, e: Ease? = null): Float { val f = ((t - from) / (to - from)).coerceIn(0f, 1f); return e?.of(f) ?: f }
private fun mix(a: Float, b: Float, f: Float) = a + (b - a) * f

/** When each moment comes, in ms from the first frame. */
private object When {
    const val TURN_FROM = 90f; const val TURN_TO = 790f       // the glass tile turns in
    const val GLINT_FROM = 750f; const val GLINT_TO = 1190f   // a glint across the glass
    const val MELT_FROM = 1100f; const val MELT_TO = 1580f    // the glass melts away
    const val GLIDE_TO = 1670f                                 // the mark beside the name
    const val NAME_FROM = 1450f; const val NAME_TO = 2020f    // "Stream" out of a blur
    // "lah" comes as "Stream" reaches it, in the same motion, and the light as "lah" has settled: begun later, each was a halt (issue 52).
    const val LAH_FROM = 1590f; const val LAH_TO = 2160f; const val LAH_SETTLED = 2500f
    const val SWEEP_FROM = 2020f; const val SWEEP_TO = 3030f  // the band of light, and the app behind it
    const val END = 3050f
}

/** The opening over the app ([Opening]), while it is due. */
@Composable
fun OpeningScreen(store: Store, nav: Nav) {
    // Before the settings are read, the ground alone: the app's own (an iPhone's blue) never shows between the system's dark start and this.
    if (!store.ready) { Canvas(Modifier.fillMaxSize()) { ground(1f) }; return }
    if (!store.prefs.app.opening) { SideEffect { Opening.done() }; return }
    // A link, a notification or a widget that opens something goes straight there.
    val elsewhere = nav.stack.isNotEmpty() || store.offered != null || store.openKey != null || store.resumeKey != null
    LaunchedEffect(elsewhere) { if (elsewhere) Opening.skip() }
    val shapes = remember { LogoShapes() }
    val icon = store.prefs.app.icon
    val haptic = LocalHapticFeedback.current
    val phone = store.platform.hasTouch && !store.platform.isTv
    // full: all of it; calm: the name faded in and out; still: the name a moment, no frames between.
    // A television has all of it too: its graphics are light by themselves, and it showed only the name. (Most count as short of memory: that decides
    // nothing here; one too slow for it goes on to the app, below.)
    val tv = store.platform.isTv
    val kind = when { tv && store.prefs.graphics == Graphics.Auto && (store.prefs.moves ?: Motion.Full) == Motion.Full -> 0; store.light -> 2; store.motion != Motion.Full -> 1; else -> 0 }
    val time = remember { mutableFloatStateOf(0f) }
    val gone = remember { mutableFloatStateOf(1f) }
    val tilt = remember { mutableStateOf(Offset.Zero) }
    if (phone && kind == 0) DisposableEffect(Unit) {
        var first: Offset? = null
        store.platform.tilt { x, y -> val o = Offset(x, y); val f = first ?: o.also { first = it }; tilt.value = o - f }
        onDispose { store.platform.tilt(null) }
    }
    LaunchedEffect(Unit) {
        // Android's animations turned off: as with light graphics.
        val still = kind == 2 || Opening.systemStill || !store.light && coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor == 0f
        if (still) { time.floatValue = -1f; kotlinx.coroutines.delay(600); Opening.done(); return@LaunchedEffect }
        val length = if (kind == 1) 1100f else When.END
        var last = withFrameMillis { it }
        var t = 0f; var tapped = false; var skippedAt = -1f; var spent = 0L; var frames = 0
        // A television's first frames are the app's own start (the projector: up to a second and a half each), then thirty a second: begun once three in a row
        // come in time, or after three seconds.
        if (tv) { val from = last; var good = 0; while (good < 3 && last - from < 3000 && !Opening.skipped) { val now = withFrameMillis { it }; if (now - last < 70) good++ else good = 0; last = now } }
        while (true) {
            // A frame late (the app starting beneath it) holds the motion where it was, never jumps it on: at most two frames' time a frame.
            val now = withFrameMillis { it }
            // A slow television's frames are longer: held to two it would take twice its time.
            t += (now - last).coerceIn(0L, if (tv) 67L else 34L).toFloat(); spent += (now - last).coerceAtMost(250); last = now; frames++
            // Fewer than ten a second once it is under way: no animation to look at. (One long stop of the app's start counts for little.)
            if (tv && !Opening.skipped && spent > 900 && frames * 100L < spent) Opening.skip()
            time.floatValue = t
            if (kind == 0 && !tapped && t >= When.TURN_TO) { tapped = true; if (phone) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
            if (Opening.skipped && skippedAt < 0) skippedAt = t
            if (skippedAt >= 0) gone.floatValue = 1f - part(t, skippedAt, skippedAt + 200f)
            if (t >= length || gone.floatValue <= 0f) break
        }
        Opening.done()
    }
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        // Nothing beneath is touched while it plays: a touch ends it.
        awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); e.changes.forEach { it.consume() }; if (e.changes.any { it.pressed }) Opening.skip() } }
    }) {
        Canvas(Modifier.fillMaxSize()) {
            val t = time.floatValue
            when {
                t < 0f -> still(shapes)
                kind == 1 -> calm(shapes, t, gone.floatValue)
                else -> full(shapes, t, gone.floatValue, icon, tilt.value)
            }
        }
    }
}

/** How big the name is drawn here: as on the board on a phone, larger on a TV or a big window. */
private fun DrawScope.k() = (min(size.width, size.height) / 400.dp.toPx()).coerceIn(1f, 1.8f) * density

/** Where the name and its mark are (the whole 254 dp wide), its middle the screen's. */
private class Lockup(s: DrawScope) {
    val k = s.run { k() }
    val cx = s.size.width / 2; val cy = s.size.height / 2
    val left = cx - 127f * k
    val markX = left + 20f * k
    val nameLeft = left + 54f * k
    val lahLeft = nameLeft + 145f * k
    /** The name's units (the logo's) in pixels. */
    val unit = 141f * k / 640f
}

private fun DrawScope.ground(alpha: Float) {
    drawRect(Brush.radialGradient(listOf(Color(0xFF14171D), GROUND, Color(0xFF08090B)), Offset(size.width / 2, size.height * .45f), max(size.width, size.height) * .75f), alpha = alpha)
}

/** The mark, its middle at [c], [h] pixels high, turned [turn] (its width by the cosine, as a card turning), in [topC] and [streamC]. */
private fun DrawScope.mark(sh: LogoShapes, c: Offset, h: Float, turn: Float, topC: Color, streamC: Color, alpha: Float) {
    if (alpha <= 0f) return
    val u = h / 680f
    withTransform({ translate(c.x, c.y); scale(u * abs(cos(turn)).coerceAtLeast(.02f), u, Offset.Zero); translate(-538.5f, -511f) }) {
        drawPath(sh.top, topC, alpha); drawPath(sh.stream, streamC, alpha)
    }
}

/** "Stream" (shown from its left as far as [shown] of it) and "lah". */
private fun DrawScope.name(sh: LogoShapes, l: Lockup, shown: Float, nameAlpha: Float, nameShift: Float, lahAlpha: Float, lahLift: Float, lahScale: Float) {
    // The name's middle (y 158 of its 86…230) on the screen's.
    val y = l.cy - 72f * l.unit
    if (nameAlpha > 0f) clipRect(l.nameLeft - 20f, 0f, l.nameLeft + 141f * l.k * shown, size.height) {
        withTransform({ translate(l.nameLeft + nameShift, y); scale(l.unit, l.unit, Offset.Zero); translate(-288f, -86f) }) { drawPath(sh.name, CREAM, nameAlpha) }
    }
    if (lahAlpha > 0f) withTransform({ translate(l.lahLeft, y + lahLift); scale(lahScale, lahScale, Offset(27.5f * l.k, 16f * l.k)); scale(l.unit, l.unit, Offset.Zero); translate(-946f, -86f) }) { drawPath(sh.lah, LIME, lahAlpha.coerceAtMost(1f)) }
}

/** The name as it ends: still, where nothing moves. */
private fun DrawScope.still(sh: LogoShapes) {
    val l = Lockup(this)
    ground(1f)
    mark(sh, Offset(l.markX, l.cy), 44f * l.k, 0f, LIME, CREAM, 1f)
    name(sh, l, 1f, 1f, 0f, 1f, 0f, 1f)
}

/** Where things move less: the name faded in, a moment, then the app through it. */
private fun DrawScope.calm(sh: LogoShapes, t: Float, gone: Float) {
    val l = Lockup(this)
    val inn = part(t, 0f, 250f, OUT); val out = 1f - part(t, 750f, 1100f, MELT)
    ground(out * gone)
    val a = inn * out * gone
    mark(sh, Offset(l.markX, l.cy), 44f * l.k, 0f, LIME, CREAM, a)
    name(sh, l, 1f, a, 0f, a, 0f, 1f)
}

private fun DrawScope.full(sh: LogoShapes, t: Float, gone: Float, icon: AppIcon, tilt: Offset) {
    val l = Lockup(this); val k = l.k
    val c = Offset(l.cx, l.cy)
    // The band's line: across the screen, leaning as the board's (CSS 105°).
    val dir = Offset(sin(105f * PI.toFloat() / 180f), -cos(105f * PI.toFloat() / 180f))
    val length = size.width * abs(dir.x) + size.height * abs(dir.y)
    val lineStart = c - dir * (length / 2f)
    fun along(f: Float) = lineStart + dir * (length * f)
    val sweep = part(t, When.SWEEP_FROM, When.SWEEP_TO, SWEEP)
    val edge = mix(-.30f, 1.10f, sweep)          // the app shows behind this, softly over the next 22%
    val band = mix(-.21f, 1.24f, sweep)          // the band's middle, just ahead of it
    val bandAlpha = part(t, When.SWEEP_FROM, When.SWEEP_FROM + 90f) * (1f - part(t, When.SWEEP_TO - 260f, When.SWEEP_TO))
    fun bandBrush(bright: Float) = Brush.linearGradient(
        0f to Color.Transparent, .3f to CREAM.copy(alpha = .16f * bright), .46f to LIME.copy(alpha = .28f * bright), .5f to Color.White.copy(alpha = (.42f * bright).coerceAtMost(1f)),
        .54f to LIME.copy(alpha = .28f * bright), .7f to CREAM.copy(alpha = .16f * bright), 1f to Color.Transparent,
        start = along(band - .17f), end = along(band + .17f))

    // A layer of the whole screen only while something is taken out of it or it fades: before that it is drawn straight, which costs a phone less.
    val layered = t >= When.SWEEP_FROM || gone < 1f
    if (layered) drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = gone }) }
    ground(1f)
    // A soft light behind, breathing out as the name settles.
    val glowIn = part(t, 0f, 790f); val glowOut = part(t, 790f, 1900f); val glowGone = part(t, 1900f, 2340f)
    val glowA = mix(mix(0f, 1f, glowIn), .7f, glowOut) * (1f - glowGone)
    val glowR = 150f * k * mix(mix(.6f, 1.1f, glowIn), .95f, glowOut)
    if (glowA > 0f) drawCircle(Brush.radialGradient(0f to LIME.copy(alpha = .2f * glowA), .45f to LIME.copy(alpha = .05f * glowA), 1f to Color.Transparent, center = c, radius = glowR), glowR, c)

    // The glass tile: the icon chosen, turning in from the side, a glint across it, then melting away.
    val turnF = part(t, When.TURN_FROM, When.TURN_TO, OVERSHOOT)
    val turn = mix(-95f, 0f, turnF) * PI.toFloat() / 180f
    val inA = part(t, When.TURN_FROM, When.TURN_TO)
    val melt = part(t, When.MELT_FROM, When.MELT_TO, MELT)
    val tileA = inA * (1f - melt)
    if (tileA > 0f) {
        val s = 150f * k * mix(mix(.85f, 1f, turnF), 1.35f, melt)
        val w = s * abs(cos(turn)).coerceAtLeast(.02f)
        val r = 40f * k * mix(mix(.85f, 1f, turnF), 1.35f, melt)
        val box = Rect(Offset(c.x - w / 2, c.y - s / 2), Size(w, s))
        // Its shadow beneath, soft.
        drawOval(Brush.radialGradient(listOf(Color.Black.copy(alpha = .5f * tileA), Color.Transparent), Offset(c.x, c.y + s * .55f), s * .55f), Offset(c.x - s * .55f, c.y + s * .3f), Size(s * 1.1f, s * .5f))
        val shape = Path().apply { addRoundRect(RoundRect(box, CornerRadius(min(r, w / 2), r))) }
        val (g1, g2) = icon.ground
        drawPath(shape, Brush.verticalGradient(listOf(Color(g1).copy(alpha = .82f), Color(g2).copy(alpha = .82f)), box.top, box.bottom), tileA)
        // Glass over it: light from the top left (moving a little as a phone tilts), a fine bright edge.
        val light = Offset(box.left + w * (.25f + tilt.x * .35f), box.top + s * (.2f - tilt.y * .3f))
        drawPath(shape, Brush.radialGradient(listOf(Color.White.copy(alpha = .22f), Color.White.copy(alpha = .03f), Color.Transparent), light, s * .9f), tileA)
        drawPath(shape, Color.White.copy(alpha = .22f * tileA), style = Stroke(1.dp.toPx()))
        // The glint: a bar of light across the glass, its way bent by the tilt.
        val g = part(t, When.GLINT_FROM, When.GLINT_TO, GLINT)
        if (g in .001f..0.999f) clipPath(shape) {
            val x = box.left + mix(-.55f, 1.55f, g) * w + tilt.x * w * .25f
            withTransform({ translate(x, c.y); rotate(20f, Offset.Zero) }) {
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = .55f * tileA), Color.Transparent), -23f * k, 23f * k), Offset(-23f * k, -s), Size(46f * k, s * 2))
            }
        }
    }
    // The mark: on the glass in the icon's colours, then beside the name in the logo's.
    val glide = part(t, When.MELT_FROM, When.GLIDE_TO, GLIDE)
    val (tc, sc) = icon.mark
    val markC = Offset(mix(c.x, l.markX, glide), c.y)
    mark(sh, markC, 44f * k * mix(2f, 1f, glide), turn, lerp(Color(tc), LIME, melt), lerp(Color(sc), CREAM, melt), inA)

    // The name, lit where the band crosses it: drawn alone, the band's light on its letters only.
    val nameF = part(t, When.NAME_FROM, When.NAME_TO, OUT)
    val lahF = part(t, When.LAH_FROM, When.LAH_TO, OUT)
    val lahGlow = part(t, When.LAH_FROM + 60f, 1960f) * (1f - .7f * part(t, 1960f, When.LAH_SETTLED))
    if (lahGlow > 0f) { val lc = Offset(l.lahLeft + 27.5f * k, l.cy); drawCircle(Brush.radialGradient(listOf(LIME.copy(alpha = .38f * lahGlow), Color.Transparent), lc, 46f * k), 46f * k, lc) }
    val lit = bandAlpha > 0f
    if (lit) drawIntoCanvas { it.saveLayer(Rect(l.nameLeft - 20f * k, l.cy - 40f * k, l.nameLeft + 220f * k, l.cy + 40f * k), Paint()) }
    name(sh, l, nameF, nameF, -12f * k * (1f - nameF), (lahF * 1.2f).coerceAtMost(1f), 8f * k * (1f - lahF), mix(.85f, 1f, lahF))
    if (lit) { drawRect(bandBrush(2.4f * bandAlpha), blendMode = BlendMode.SrcAtop); drawIntoCanvas { it.restore() } }

    // The app behind the band: what it has passed is taken away, softly.
    if (t >= When.SWEEP_FROM) drawRect(Brush.linearGradient(listOf(Color.Black, Color.Transparent), along(edge), along(edge + .22f)), blendMode = BlendMode.DstOut)
    if (layered) drawIntoCanvas { it.restore() }
    // The band itself, over the app as well.
    if (bandAlpha > 0f) drawRect(bandBrush(bandAlpha * gone))
}
