package com.streamlah

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/*
 * Ambient light in a video's black bars (board ambient-player; Discord, KnightX): the colours beside the picture's edges carried out into
 * the bars, blurred, and faded from one to the next. Worked out as numbers here, for every platform and for a test; [GlowBars] draws it.
 */

/** The picture read this small: enough for a glow, and quick to read. */
const val GLANCE_W = 24
const val GLANCE_H = 14
/** The glow's own size, stretched over the screen: the blur hides that it is so small. */
internal const val GLOW_W = 36
internal const val GLOW_H = 20

/** Where a picture of [ratio] lies in an area of [w] by [h], fitted in its middle: its parts of the area (left, top, right, bottom). */
fun fitted(w: Float, h: Float, ratio: Float): Rect {
    if (w <= 0f || h <= 0f || ratio <= 0f) return Rect(0f, 0f, 1f, 1f)
    val wide = w / h
    return if (ratio < wide) (ratio / wide).let { Rect((1f - it) / 2, 0f, (1f + it) / 2, 1f) } else (wide / ratio).let { Rect(0f, (1f - it) / 2, 1f, (1f + it) / 2) }
}
/** Whether the bars beside a picture lying at [at] are wide enough to light at all. */
fun barred(at: Rect) = at.left > .012f || at.top > .012f

/**
 * The glow of a picture ([glance], [GLANCE_W] by [GLANCE_H] colours as 0xRRGGBB) that lies at [at] of the screen: [GLOW_W] by [GLOW_H] of them, red, green and blue each 0 to 1.
 * Beside the picture is what is in it there, mirrored outwards; [BarLight.soft] blurs it, [BarLight.fade] darkens it towards the edge of the screen.
 */
internal fun barGlow(glance: IntArray, at: Rect, b: BarLight): FloatArray {
    val l = b.kept(); val out = FloatArray(GLOW_W * GLOW_H * 3)
    val pw = (at.right - at.left).coerceAtLeast(.01f); val ph = (at.bottom - at.top).coerceAtLeast(.01f)
    // Mirrored at the edge, and squeezed: the bar shows the quarter of the picture beside it.
    fun into(v: Float) = when { v < 0f -> (-v * .5f).coerceAtMost(.3f); v > 1f -> 1f - ((v - 1f) * .5f).coerceAtMost(.3f); else -> v }
    for (y in 0 until GLOW_H) for (x in 0 until GLOW_W) {
        val u = into(((x + .5f) / GLOW_W - at.left) / pw) * GLANCE_W - .5f; val v = into(((y + .5f) / GLOW_H - at.top) / ph) * GLANCE_H - .5f
        val x0 = u.toInt().coerceIn(0, GLANCE_W - 1); val y0 = v.toInt().coerceIn(0, GLANCE_H - 1); val x1 = (x0 + 1).coerceAtMost(GLANCE_W - 1); val y1 = (y0 + 1).coerceAtMost(GLANCE_H - 1)
        val fx = (u - x0).coerceIn(0f, 1f); val fy = (v - y0).coerceIn(0f, 1f); val i = (y * GLOW_W + x) * 3
        for (c in 0..2) { val s = 16 - c * 8; fun p(px: Int, py: Int) = (glance[py * GLANCE_W + px] shr s and 255) / 255f
            out[i + c] = (p(x0, y0) * (1 - fx) + p(x1, y0) * fx) * (1 - fy) + (p(x0, y1) * (1 - fx) + p(x1, y1) * fx) * fy }
    }
    val r = 1 + l.soft * 4 / 100
    var now = out; repeat(2) { now = blurred(blurred(now, r, true), r, false) }
    val left = at.left; val top = at.top
    for (y in 0 until GLOW_H) for (x in 0 until GLOW_W) {
        val i = (y * GLOW_W + x) * 3; val u = (x + .5f) / GLOW_W; val v = (y + .5f) / GLOW_H
        var c = richer(Color(now[i].coerceIn(0f, 1f), now[i + 1].coerceIn(0f, 1f), now[i + 2].coerceIn(0f, 1f)), l.rich / 100f)
        if (l.tint >= 0) c = tinted(c, Color(0xFF000000 or l.tint.toLong()))
        // How far out in its bar: 0 beside the picture, 1 at the screen's edge.
        val out1 = if (left > .012f) (if (u < left) 1f - u / left else if (u > at.right) (u - at.right) / (1f - at.right) else 0f) else 0f
        val out2 = if (top > .012f) (if (v < top) 1f - v / top else if (v > at.bottom) (v - at.bottom) / (1f - at.bottom) else 0f) else 0f
        val k = l.bright / 100f * (1f - l.fade / 100f * maxOf(out1, out2).coerceIn(0f, 1f))
        now[i] = c.red * k; now[i + 1] = c.green * k; now[i + 2] = c.blue * k
    }
    return now
}

private fun blurred(from: FloatArray, r: Int, along: Boolean): FloatArray {
    val to = FloatArray(from.size); val n = if (along) GLOW_W else GLOW_H; val step = (if (along) 1 else GLOW_W) * 3
    for (line in 0 until (if (along) GLOW_H else GLOW_W)) { val start = line * (if (along) GLOW_W else 1) * 3
        for (i in 0 until n) for (c in 0..2) { var sum = 0f; for (d in -r..r) sum += from[start + (i + d).coerceIn(0, n - 1) * step + c]; to[start + i * step + c] = sum / (r * 2 + 1) } }
    return to
}

/**
 * One look at the picture after another, as far apart as [by] says. Smoothly, the glow follows what itself goes only part of the way to each, never further than
 * [Follows.most] at once: a cut sets off gently, comes over in about two seconds and settles gently, and a flash in the film never flashes in the bars. Closely it is
 * there in half a second; with no delay it is each look as it is, a flash too.
 */
internal class GlowKeeper(private val by: Follows = Follows.Smoothly) {
    private var lead: FloatArray? = null; private var now: FloatArray? = null
    fun next(to: FloatArray): FloatArray { val l = lead; val n = now
        if (l == null || n == null) { lead = to.copyOf(); now = to.copyOf(); return to.copyOf() }
        val ahead = FloatArray(to.size) { i -> l[i] + ((to[i] - l[i]) * by.step).coerceIn(-by.most, by.most) }
        val out = if (!by.eases) ahead else FloatArray(to.size) { i -> n[i] + (ahead[i] - n[i]) * by.step }
        lead = ahead; now = out; return out }
}
/** The most any colour of [a] and [b] is apart. */
internal fun apart(a: FloatArray, b: FloatArray): Float { var most = 0f; for (i in a.indices) most = maxOf(most, kotlin.math.abs(a[i] - b[i])); return most }

/** Colours as a small picture. */
internal fun painted(c: FloatArray, w: Int = GLOW_W, h: Int = GLOW_H): ImageBitmap {
    val out = ImageBitmap(w, h); val canvas = Canvas(out); val p = Paint().apply { isAntiAlias = false }
    for (y in 0 until h) for (x in 0 until w) { val i = (y * w + x) * 3; p.color = Color(c[i].coerceIn(0f, 1f), c[i + 1].coerceIn(0f, 1f), c[i + 2].coerceIn(0f, 1f)); canvas.drawRect(Rect(x.toFloat(), y.toFloat(), x + 1f, y + 1f), p) }
    return out
}

/** A picture read as a [barGlow]'s glance: the part of it that is picture, without black bars of its own ([trimmed]). */
internal fun glanceOf(src: ImageBitmap): IntArray {
    val smooth = Paint().apply { filterQuality = FilterQuality.Medium; isAntiAlias = true }
    fun shrink(from: ImageBitmap, w: Int, h: Int) = ImageBitmap(w, h).also { Canvas(it).drawImageRect(from, IntOffset.Zero, IntSize(from.width, from.height), IntOffset.Zero, IntSize(w, h), smooth) }
    var b = src; while (b.width > GLANCE_W * 3 && b.height > GLANCE_H * 3) b = shrink(b, b.width / 2, b.height / 2)
    b = shrink(b, GLANCE_W, GLANCE_H)
    return trimmed(IntArray(GLANCE_W * GLANCE_H).also { b.readPixels(it) })
}

/**
 * Black bars that are in the video itself (a wide film kept in a 16:9 file) give no light: the lines at its top and foot, and the columns at its sides, that are
 * all black take the colours of the nearest that isn't. All of it black, it stays as it is.
 */
internal fun trimmed(px: IntArray): IntArray {
    fun dark(c: Int) = maxOf(c shr 16 and 255, c shr 8 and 255, c and 255) < 14
    val rows = (0 until GLANCE_H).filter { y -> (0 until GLANCE_W).any { x -> !dark(px[y * GLANCE_W + x]) } }; val cols = (0 until GLANCE_W).filter { x -> (0 until GLANCE_H).any { y -> !dark(px[y * GLANCE_W + x]) } }
    if (rows.isEmpty() || rows.size == GLANCE_H && cols.size == GLANCE_W) return px
    return IntArray(px.size) { i -> px[(i / GLANCE_W).coerceIn(rows.first(), rows.last()) * GLANCE_W + (i % GLANCE_W).coerceIn(cols.first(), cols.last())] }
}
