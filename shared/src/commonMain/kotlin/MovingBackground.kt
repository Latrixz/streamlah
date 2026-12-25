package com.streamlah

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.testTag
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** What is drawn for the sounds: thunder is its rain with a slow glow, wind its leaves (or at sea, its breaths alone). [dark] and [light]: its colours on dark paper and on light. */
internal enum class Picture(internal val dark: List<Long>, internal val light: List<Long>) {
    Fire(listOf(0xFFFFA24A, 0xFFF5762A, 0xFFC23F18), listOf(0xFFE89A4E, 0xFFEBA766, 0xFFEFBE8E)),
    Rain(listOf(0xFF9DB9E8, 0xFF6F8CC0, 0xFF7480B4), listOf(0xFF7D97B5, 0xFF9DB2C9, 0xFFC3CADC)),
    Trees(listOf(0xFF2F6B4E, 0xFF1F4A38), listOf(0xFFA9C296, 0xFFC4D3B0)),
    Wind(listOf(0xFF9CC48A, 0xFF8FA3A8), listOf(0xFF9AA05A, 0xFFB9C0B4)),
    Waves(listOf(0xFF7FC4CE, 0xFF2A7F90, 0xFF1F5F78, 0xFF17465C), listOf(0xFF7FB4BA, 0xFFA3CFD3, 0xFFB6DADC, 0xFFC9E3E2)),
    Brook(listOf(0xFF9FD4E0, 0xFF2C788F, 0xFF1F566F), listOf(0xFF7FB0BE, 0xFFA8D0DA, 0xFFBEDDE2)),
}

private val Paper.dark get() = Color(ground).luminance() < .5f

/** A picture's colours on this paper, never past the ink's own in any of them, so that not even a tinge is laid on the words. On dark paper dimmed evenly, to keep their hue. */
internal fun Paper.colours(p: Picture): List<Color> { val i = Color(ink); return if (dark) p.dark.map { Color(it) }.map { c -> minOf(1f, i.red / c.red, i.green / c.green, i.blue / c.blue).let { Color(c.red * it, c.green * it, c.blue * it) } }
    else p.light.map { Color(it) }.map { Color(maxOf(it.red, i.red), maxOf(it.green, i.green), maxOf(it.blue, i.blue)) } }

/** What a paper shows under the colour [c] at [alpha]: only ever lightened where it is dark, only darkened where it is light. */
internal fun Paper.under(c: Color, alpha: Float): Color {
    val g = Color(ground)
    fun one(a: Float, b: Float) = a + ((if (dark) maxOf(a, b) else minOf(a, b)) - a) * alpha
    return Color(one(g.red, c.red), one(g.green, c.green), one(g.blue, c.blue))
}

/** How strongly these may be drawn on this paper: the most that leaves the words easy to read (4.5 to 1) at their brightest. */
internal fun Paper.most(pictures: List<Picture>): Float = pictures.flatMap { colours(it) }.let { all -> (80 downTo 5).firstOrNull { a -> all.all { contrast(Color(ink), under(it, a / 100f)) >= 4.5f } } ?: 5 } / 100f

/** The pictures of a mix: those of its loudest sounds, two at most, so that the page stays a quiet one. */
internal fun picturesOf(mix: Map<NatureSound, Int>): List<Picture> = mix.entries.sortedByDescending { it.value }.map { when (it.key) {
    NatureSound.Fireplace -> Picture.Fire; NatureSound.Rain, NatureSound.Thunder -> Picture.Rain; NatureSound.Forest -> Picture.Trees
    NatureSound.Wind -> Picture.Wind; NatureSound.Waves -> Picture.Waves; NatureSound.Brook -> Picture.Brook } }.distinct().take(2)

/** What moves behind the words now: that of the sounds chosen, playing or paused, where it is turned on. Nothing where things keep still. */
internal fun Store.picturesNow() = prefs.ambience.let { if (it.moving && !still && motion != Motion.None) picturesOf(it.mix) else emptyList() }

private const val TURN = 2f * PI.toFloat()
/** One of the things a picture is made of, with chances of its own (0 to 1). */
private class Bit(r: Random) { val x = r.nextFloat(); val y = r.nextFloat(); val a = r.nextFloat(); val b = r.nextFloat(); val phase = r.nextFloat() }
private fun bits(seed: Int, n: Int) = Random(seed).let { r -> List(n) { Bit(r) } }
/** Somewhere else every time round, without keeping anything. */
private fun again(b: Bit, lap: Float) = (b.x + lap * .618034f).let { it - floor(it) }

/**
 * The sounds' scene, soft and moving, on a novel's page (asked for beside Lims's sounds). It lies over the page rather than under it, as a page
 * turning is solid paper; and as it only lightens a dark paper (or darkens a light one), a word is left just as it was, never washed over.
 * On a layer of its own: the page isn't drawn again for it. Touched through, and nothing to a screen reader.
 */
@Composable
internal fun MovingBackground(store: Store, modifier: Modifier = Modifier) {
    val pictures = store.picturesNow()
    if (pictures.isEmpty()) return
    val paper = store.prefs.paper; val mix = store.prefs.ambience.mix
    val most = remember(paper, pictures) { paper.most(pictures) }
    val draw = remember(paper) { Scenery(paper) }
    var seconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withInfiniteAnimationFrameNanos { it }
        while (true) withInfiniteAnimationFrameNanos { seconds = (it - start) / 1e9f }
    }
    val strength = store.prefs.ambience.strength
    Canvas(modifier.fillMaxSize().graphicsLayer {
        alpha = most * strength / 100f
        blendMode = if (paper.dark) BlendMode.Lighten else BlendMode.Darken
    }.testTag("moving")) {
        val t = seconds + 60f
        with(draw) {
            // Far to near: the rain and the wind behind, the water in front of the trees.
            if (Picture.Rain in pictures) { if (NatureSound.Thunder in mix) thunder(t); rain(t, rings = pictures.size == 1 || Picture.Wind in pictures) }
            if (Picture.Wind in pictures) wind(t, leaves = Picture.Waves !in pictures)
            if (Picture.Trees in pictures) trees(t, windy = NatureSound.Wind in mix, raised = if (Picture.Brook in pictures) 34f else 0f)
            if (Picture.Waves in pictures) waves(t)
            if (Picture.Brook in pictures) brook(t)
            if (Picture.Fire in pictures) fire(t)
        }
    }
}

/** Draws each picture on a paper, at a moment [t] (seconds). What it needs again at every frame is made once. */
private class Scenery(paper: Paper) {
    private val fire = paper.colours(Picture.Fire); private val rain = paper.colours(Picture.Rain); private val trees = paper.colours(Picture.Trees)
    private val wind = paper.colours(Picture.Wind); private val waves = paper.colours(Picture.Waves); private val brook = paper.colours(Picture.Brook)
    private fun soft(c: Color) = Brush.radialGradient(0f to c, .5f to c.copy(alpha = .62f), 1f to c.copy(alpha = 0f), center = Offset.Zero, radius = 1f)
    private val glows = fire.map { soft(it) }
    private val flash = soft(rain[2]); private val mist = soft(trees[1])
    private val puffs = bits(7, 44); private val sparks = bits(11, 9); private val drops = bits(3, 150); private val rings = bits(5, 7)
    private val leaves = bits(13, 9); private val breaths = bits(17, 7); private val firs = bits(19, 60); private val glints = bits(23, 26)
    private val line = Path(); private val lean = Matrix()
    /** A fir one high and about half as wide, its foot at 0, 0. */
    private val fir = Path().apply {
        moveTo(0f, -1f)
        for ((x, y) in listOf(.12f to -.72f, .07f to -.72f, .19f to -.45f, .11f to -.45f, .26f to -.12f, .03f to -.12f, .03f to 0f)) lineTo(x, y)
        for ((x, y) in listOf(-.03f to 0f, -.03f to -.12f, -.26f to -.12f, -.11f to -.45f, -.19f to -.45f, -.07f to -.72f, -.12f to -.72f)) lineTo(x, y)
        close()
    }
    private val leaf = Path().apply { moveTo(-1f, 0f); quadraticTo(0f, -.75f, 1f, 0f); quadraticTo(0f, .75f, -1f, 0f); close() }

    private fun DrawScope.glow(brush: Brush, at: Offset, wide: Float, high: Float, alpha: Float) =
        withTransform({ translate(at.x, at.y); scale(wide, high, Offset.Zero) }) { drawCircle(brush, 1f, Offset.Zero, alpha.coerceIn(0f, 1f)) }

    fun DrawScope.fire(t: Float) {
        val dp = density; val w = size.width; val h = size.height
        val tall = minOf(h * .34f, 290f * dp)
        // The glow the whole of it gives, breathing.
        glow(glows[2], Offset(w / 2f, h + 30f * dp), w * .85f, tall * 1.25f, .5f + .1f * sin(t * 1.3f) + .06f * sin(t * 3.1f))
        // On a wide page the tongues are wider too, so they still meet.
        val across = (w / (390f * dp)).coerceIn(1f, 3f)
        for (heat in 2 downTo 0) for ((i, p) in puffs.withIndex()) {
            val x0 = (i % 22 + p.x) / 22f; val whole = t / (1.5f + p.y * 1.4f) + p.phase; val lap = floor(whole); val age = whole - lap
            // Higher in the middle, and each a little different every time round.
            val round = sin(lap * 12.9f + i) * .5f + .5f
            val reach = (.45f + p.a * .55f) * (.65f + .5f * sin(PI.toFloat() * x0)) * (.7f + .3f * round) * when (heat) { 2 -> 1f; 1 -> .72f; else -> .5f }
            val x = x0 * w + sin(t * 1.7f + p.phase * TURN + age * 3f) * (5f + p.b * 9f) * dp * age
            val r = (26f + p.b * 24f) * dp * across * (1f - age * .72f) * when (heat) { 2 -> 1.15f; 1 -> .85f; else -> .6f }
            val shown = (age / .15f).coerceAtMost(1f) * (1f - age).pow(1.3f)
            glow(glows[heat], Offset(x, h + 8f * dp - age.pow(.85f) * tall * reach), r, r * 1.75f, shown * when (heat) { 2 -> .75f; 1 -> .85f; else -> 1f })
        }
        for (s in sparks) {
            val whole = t / (4f + s.a * 4f) + s.phase; val lap = floor(whole); val age = whole - lap
            val r = (2f + s.b * 2f) * dp
            glow(glows[0], Offset(again(s, lap) * w + sin(t * .9f + s.phase * 9f) * (8f + s.y * 16f) * dp * age, h - age * h * .59f), r, r, sin(PI.toFloat() * age))
        }
    }

    fun DrawScope.rain(t: Float, rings: Boolean) {
        val dp = density; val w = size.width; val h = size.height; val span = h + 60f * dp
        // As many as the page is large, the nearer ones longer, quicker and a little clearer.
        for (d in drops.subList(0, (w * h / (dp * dp) / 4200f).toInt().coerceIn(30, drops.size))) {
            val whole = d.y + t * (210f + d.a * 190f) * dp / span; val lap = floor(whole); val y = (whole - lap) * span - 30f * dp
            val long = (12f + d.a * 16f) * dp; val x = again(d, lap) * (w + h * .12f) - y * .12f
            // Faintest over the middle of the page, where it is read.
            val edge = abs(y / h - .5f).coerceAtMost(.5f) * 2f
            drawLine(rain[if (d.a > .5f) 0 else 1], Offset(x, y), Offset(x - long * .12f, y + long), (1f + d.a * .7f) * dp, StrokeCap.Round, alpha = (.55f + d.a * .35f) * (.65f + .35f * edge * edge))
        }
        if (rings) for (r in this@Scenery.rings) {
            val whole = t / (2.6f + r.a * 1.6f) + r.phase; val lap = floor(whole); val age = whole - lap
            val wide = (8f + 34f * age) * dp; val at = Offset(again(r, lap) * w, h - (14f + r.b * 46f) * dp)
            drawOval(rain[0], at - Offset(wide, wide * .24f), androidx.compose.ui.geometry.Size(wide * 2f, wide * .48f), alpha = (1f - age) * .9f, style = Stroke(1.1f * dp))
        }
    }

    /** A far glow that swells and goes, slow and dim, every quarter of a minute or so: never a flash. */
    fun DrawScope.thunder(t: Float) {
        val whole = (t - 58f) / 14f; val lap = floor(whole); val age = (whole - lap) * 14f
        if (age > 5f) return
        val s = sin(PI.toFloat() * (age / 5f).pow(.7f)); val x = (lap * .618034f).let { it - floor(it) }
        glow(flash, Offset(size.width * (.15f + .7f * x), 0f), size.width * .9f, size.height * .42f, s * s * .75f)
    }

    fun DrawScope.wind(t: Float, leaves: Boolean) {
        val dp = density; val w = size.width; val h = size.height
        // Its breaths: long faint lines passing, curved enough never to look like a line under words.
        for (b in breaths) {
            val whole = t / (7f + b.a * 5f) + b.phase; val lap = floor(whole); val age = whole - lap
            val long = (110f + b.b * 90f) * dp; val x = age * (w + long * 2f) - long * 1.5f; val y = again(b, lap) * h * .9f + h * .05f; val up = (26f + b.y * 18f) * dp
            line.rewind(); line.moveTo(x, y + up * .5f); line.cubicTo(x + long * .35f, y - up, x + long * .6f, y + up, x + long, y - up * .7f)
            drawPath(line, wind[1], alpha = .5f * sin(PI.toFloat() * age), style = Stroke(1.5f * dp, cap = StrokeCap.Round))
        }
        if (leaves) for (l in this@Scenery.leaves) {
            val whole = t / (11f + l.a * 8f) + l.phase; val lap = floor(whole); val age = whole - lap
            val x = age * (w + 40f * dp) - 20f * dp; val y = again(l, lap) * h * .8f + age * h * .16f + sin(t * 1.1f + l.phase * TURN) * 14f * dp
            val r = (7f + l.b * 4.5f) * dp
            withTransform({ translate(x, y); rotate(t * (30f + l.b * 40f) + l.phase * 360f, Offset.Zero); scale(r, r * (.45f + .55f * abs(sin(t * .8f + l.phase * TURN))), Offset.Zero) }) { drawPath(leaf, wind[0], alpha = .95f) }
        }
    }

    fun DrawScope.trees(t: Float, windy: Boolean, raised: Float) {
        val dp = density; val w = size.width; val foot = size.height + (4f - raised) * dp
        glow(mist, Offset(w / 2f, foot), w * .9f, 190f * dp, .5f)
        for (row in 0..1) {
            // The far ones close together; the near ones tall at the sides, low in the middle, where the words are.
            val apart = (if (row == 0) 42f else 66f) * dp; val n = (w / apart).toInt() + 2
            for (i in 0 until n) {
                val b = firs[(i + row * 30) % firs.size]; val x = (i - .5f + (b.x - .5f) * .6f) * apart; val side = abs(x / w * 2f - 1f).coerceAtMost(1.1f)
                val high = (if (row == 0) 92f + b.a * 50f else 74f + b.a * 34f + 105f * side * side) * dp
                val gust = sin(t * .75f - x / w * 2.2f) * .6f + sin(t * 1.9f + b.phase * TURN) * .25f
                lean.reset(); lean.values[Matrix.SkewX] = -(gust + .35f) * if (windy) .085f else .04f
                withTransform({ translate(x, foot); transform(lean); scale(high * .92f, high, Offset.Zero) }) { drawPath(fir, trees[1 - row], alpha = if (row == 0) .6f else .85f) }
            }
        }
    }

    /** The water's edge along the foot of the page: from [x] = 0 across, [y] at each place, filled down. */
    private fun DrawScope.water(colour: Color, crest: Color?, alpha: Float, y: (Float) -> Float) {
        val dp = density; val step = 10f * dp; var x = 0f
        line.rewind(); line.moveTo(0f, y(0f)); while (x < size.width) { x += step; line.lineTo(x, y(x)) }
        if (crest != null) drawPath(line, crest, alpha = .5f, style = Stroke(1.4f * dp, cap = StrokeCap.Round))
        line.lineTo(x, size.height); line.lineTo(0f, size.height); line.close()
        drawPath(line, colour, alpha = alpha)
    }

    fun DrawScope.waves(t: Float) {
        val dp = density; val h = size.height
        for (k in 0..2) {
            // Each comes in and draws back in its own time.
            val top = (118f - k * 36f + sin(t * (.42f + k * .06f) + k * 1.9f) * 13f) * dp; val long = (210f - k * 35f) * dp; val go = t * (.5f + k * .14f)
            water(waves[3 - k], waves[0], .8f) { x -> h - top + sin(x / long * TURN - go) * (8f - k) * dp + sin(x / long * TURN * 2.3f - go * 1.6f + k) * 3f * dp }
        }
    }

    fun DrawScope.brook(t: Float) {
        val dp = density; val w = size.width; val h = size.height
        for (k in 0..1) water(brook[2 - k], if (k == 0) brook[0] else null, .85f) { x -> h - (56f - k * 24f) * dp + sin(x / (120f * dp) * TURN - t * (.9f + k * .3f)) * 2.6f * dp + sin(x / (47f * dp) * TURN - t * 1.7f) * 1.3f * dp }
        // The light on it, carried along.
        for (g in glints) {
            val long = (12f + g.a * 26f) * dp; val whole = t * (20f + g.b * 26f) * dp / (w + long) + g.phase; val lap = floor(whole); val x = (whole - lap) * (w + long) - long
            val y = h - (5f + g.y * 42f) * dp + sin(t * 1.4f + g.phase * TURN) * 1.5f * dp
            drawLine(brook[0], Offset(x, y), Offset(x + long, y), 1.3f * dp, StrokeCap.Round, alpha = .25f + .4f * (sin(t * 1.2f + g.b * TURN) * .5f + .5f))
        }
    }
}
