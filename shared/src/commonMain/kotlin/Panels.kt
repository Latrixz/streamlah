package com.streamlah

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The panels of a manga's or a comic's page, for reading it panel by panel: found from the picture itself, here on the device. A page is
 * cut along its gutters, one at a time: a line of plain paper (or plain black) straight across what is cut, level or upright and
 * leaning a little, with a drawing's edge all along both its sides. Only what is surely a gutter cuts: panels it can't tell apart
 * stay one, and a page with none is shown whole. A gutter somebody, a balloon or a sound is drawn across is known by what is left of
 * it: both panels' edges, straight and as far apart all along ([PageCutter.crossed]). Panels laid on a drawing as large as the page, where no
 * gutter goes from side to side, are known by their white frames ([PageCutter.laid]). Nothing is asked of a server, and the page's file isn't touched.
 */

/** A panel: its corners in turn round it, each 0 to 1 of the page's width ([xs]) and height ([ys]). */
class ComicPanel(val xs: FloatArray, val ys: FloatArray) {
    val left = xs.min(); val right = xs.max(); val top = ys.min(); val bottom = ys.max()
}

/** A page's panels in the order they are read; empty where it has none to tell apart. [dark]: its paper is black. */
class PagePanels(val all: List<ComicPanel>, val dark: Boolean) { companion object { val Whole = PagePanels(emptyList(), false) } }

/** How wide a page is looked at. */
private const val ACROSS = 520
/** How much of a gutter is left to see, at the least. */
private const val WIDE = .46f
private const val THIN = .72f
private const val OPEN = .5f
private const val PLAIN_LIGHT: Byte = 1
private const val PLAIN_DARK: Byte = 2

/** [g] made [w] wide, each pixel the middle of those it covers. */
private fun shrunk(g: Grey, w: Int): Grey {
    if (g.w <= w) return g
    val h = max(1, (g.h.toLong() * w / g.w).toInt()); val out = ByteArray(w * h); val sum = IntArray(w)
    // Which column each pixel goes to, and how many go there.
    val to = IntArray(g.w) { min(w - 1, (it.toLong() * w / g.w).toInt()) }; val many = IntArray(w); for (t in to) many[t]++
    for (y in 0 until h) {
        val y0 = (y.toLong() * g.h / h).toInt(); val y1 = max(y0 + 1, ((y + 1).toLong() * g.h / h).toInt())
        sum.fill(0)
        for (sy in y0 until y1) { val row = sy * g.w; for (x in 0 until g.w) sum[to[x]] += g.px[row + x].toInt() and 0xFF }
        for (x in 0 until w) out[y * w + x] = (sum[x] / (many[x] * (y1 - y0))).toByte()
    }
    return Grey(w, h, out)
}

/** What is cut: a shape with straight sides and no dents, in the small picture's pixels. */
private class PagePart(val xs: FloatArray, val ys: FloatArray) {
    val l = xs.min(); val r = xs.max(); val t = ys.min(); val b = ys.max()
    val area: Float get() { var a = 0f; for (i in xs.indices) { val j = (i + 1) % xs.size; a += xs[i] * ys[j] - xs[j] * ys[i] }; return abs(a) / 2 }
    /** What of it is where a x + b y <= c. */
    fun side(a: Float, b: Float, c: Float): PagePart? {
        val nx = ArrayList<Float>(); val ny = ArrayList<Float>()
        for (i in xs.indices) {
            val j = (i + 1) % xs.size; val di = a * xs[i] + b * ys[i] - c; val dj = a * xs[j] + b * ys[j] - c
            if (di <= 0) { nx += xs[i]; ny += ys[i] }
            if ((di < 0 && dj > 0) || (di > 0 && dj < 0)) { val k = di / (di - dj); nx += xs[i] + (xs[j] - xs[i]) * k; ny += ys[i] + (ys[j] - ys[i]) * k }
        }
        return if (nx.size < 3) null else PagePart(nx.toFloatArray(), ny.toFloatArray())
    }
}

/** A gutter: from [from] to [to] across it, in the middle of what it cuts, leaning [lean]; [sure] how much of both sides is a drawing's edge. */
private class PageGutter(val level: Boolean, val from: Int, val to: Int, val lean: Float, val middle: Float, val plain: Byte, val sure: Float) {
    /** The widest way through is the one it goes: a cut leaning off it is narrower. */
    val best = sure + min(to - from, 24) * .012f - abs(lean) * .05f
}

private class PageCutter(private val page: Grey, private val g: Grey, private val backwards: Boolean) {
    private val w = g.w; private val h = g.h
    /** Each pixel: plain paper, plain black, or neither. */
    private val kind: ByteArray
    /** The same picture nearer, for gutters too thin to be seen in the small one. */
    private class Looked(val kind: ByteArray, val w: Int, val h: Int)
    private val fine: Looked by lazy { val n = shrunk(page, w * 9 / 5); Looked(kinds(n), n.w, n.h) }
    private val light: Int
    private fun kinds(g: Grey) = ByteArray(g.px.size) { val v = g.px[it].toInt() and 0xFF; if (v >= light) PLAIN_LIGHT else if (v <= 44) PLAIN_DARK else 0 }
    val dark: Boolean
    init {
        val many = IntArray(256); for (p in g.px) many[p.toInt() and 0xFF]++
        // The paper's own white: a scan's may be grey.
        var left = g.px.size / 50; var white = 255; while (white > 0 && left > many[white]) { left -= many[white]; white-- }
        light = max(white - 26, 196)
        kind = kinds(g)
        var l = 0; var d = 0
        fun see(x: Int, y: Int) { when (kind[y * w + x]) { PLAIN_LIGHT -> l++; PLAIN_DARK -> d++ } }
        for (x in 0 until w) for (y in intArrayOf(1, 3, h - 4, h - 2)) see(x, y)
        for (y in 0 until h) for (x in intArrayOf(1, 3, w - 4, w - 2)) see(x, y)
        dark = d > l
    }
    /** The smallest a panel is: a side, and its room. */
    private val least = w * .07f; private val room = w.toFloat() * h * .012f

    /** [p] without the plain margins round it; small print above or below (a page's number) goes with them, a balloon out at a side doesn't. */
    private fun trimmed(p: PagePart, plain: Byte): PagePart {
        val x0 = max(0, p.l.toInt()); val x1 = min(w - 1, p.r.toInt()); val y0 = max(0, p.t.toInt()); val y1 = min(h - 1, p.b.toInt())
        if (x1 <= x0 || y1 <= y0) return p
        val rows = IntArray(y1 - y0 + 1); val columns = IntArray(x1 - x0 + 1)
        for (y in y0..y1) for (x in x0..x1) if (kind[y * w + x] != plain) { rows[y - y0]++; columns[x - x0]++ }
        fun ends(n: IntArray, across: Int, part: Int): Pair<Int, Int> {
            val few = across / part; val far = h * 6 / 100
            fun first(from: IntProgression): Int? { val any = from.firstOrNull { n[it] > 1 } ?: return null; val much = from.firstOrNull { n[it] > few }; return if (much != null && abs(much - any) <= far) much else any }
            return (first(n.indices) ?: 0) to (first(n.indices.reversed()) ?: n.lastIndex)
        }
        val (t, b) = ends(rows, columns.size, 8); val (l, r) = ends(columns, rows.size, 40)
        return p.side(-1f, 0f, -(x0 + l).toFloat())?.side(1f, 0f, (x0 + r + 1).toFloat())?.side(0f, -1f, -(y0 + t).toFloat())?.side(0f, 1f, (y0 + b + 1).toFloat()) ?: p
    }

    /** The gutters that may go [level] (or upright) right across [p], the surest first. */
    private fun gutters(p: PagePart, level: Boolean): List<PageGutter> {
        // u goes along the gutter, v across it.
        val us = if (level) p.xs else p.ys; val vs = if (level) p.ys else p.xs
        val u0 = us.min(); val u1 = us.max(); val v0 = vs.min(); val v1 = vs.max(); val long = u1 - u0
        if (v1 - v0 < least * 2 || long < least) return emptyList()
        val middle = (u0 + u1) / 2; val n = us.size; val most = if (level) h else w
        val out = ArrayList<PageGutter>(); val steps = (.27f / max(.007f, 2.2f / long)).toInt().coerceAtLeast(1)
        val a = (v0 + least * .8f).toInt(); val z = (v1 - least * .8f).toInt()
        if (z <= a) return emptyList()
        val fine = BooleanArray(z - a + 1)
        fun at(u: Int, v: Int): Byte = if (v < 0 || v >= most) -1 else if (level) kind[v * w + u] else kind[u * w + v]
        // Where the line at [v], leaning [s], goes into the piece and out of it.
        var from = 0; var to = 0
        fun span(v: Int, s: Float) {
            var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
            for (i in 0 until n) {
                val j = if (i + 1 == n) 0 else i + 1
                val di = vs[i] - v - s * (us[i] - middle); val dj = vs[j] - v - s * (us[j] - middle)
                if (di == 0f) { lo = min(lo, us[i]); hi = max(hi, us[i]) }
                if ((di < 0) != (dj < 0)) { val u = us[i] + (us[j] - us[i]) * (di / (di - dj)); lo = min(lo, u); hi = max(hi, u) }
            }
            from = max(0, lo.coerceAtMost(1e6f).toInt() + 1); to = min((if (level) w else h) - 1, hi.coerceAtLeast(-1f).toInt() - 1)
        }
        for (plain in byteArrayOf(PLAIN_LIGHT, PLAIN_DARK)) for (k in -steps..steps) {
            val s = .27f * k / steps
            for (v in a..z) {
                fine[v - a] = false
                span(v, s); val len = to - from + 1
                if (len < least) continue
                // A little may cross it (a balloon's edge, a hair); at its very ends nothing, where a panel's own frame would (a window's bars are no gutter).
                fun clear(way: Int): Boolean {
                    var off = 0; val last = (if (level) w else h) - 1
                    for (i in -1 until min(5, len)) { val u = if (way > 0) from + i else to - i; if (u in 0..last && at(u, (v + s * (u - middle)).roundToInt()) != plain && ++off > 1) return false }
                    return true
                }
                if (!clear(1) || !clear(-1)) continue
                var spare = len / 20; val end = max(3, len / 50); var near = end / 3; var ok = true
                for (i in 0 until end) if (at(from + i, (v + s * (from + i - middle)).roundToInt()) != plain && near-- == 0) { ok = false; break }
                near = end / 3
                if (ok) for (i in 0 until end) if (at(to - i, (v + s * (to - i - middle)).roundToInt()) != plain && near-- == 0) { ok = false; break }
                if (ok) { var u = from; while (u <= to) { if (at(u, (v + s * (u - middle)).roundToInt()) != plain && spare-- == 0) { ok = false; break }; u++ } }
                fine[v - a] = ok
            }
            // How much of a side has a drawing's edge within a few pixels of it.
            fun edge(v: Int, way: Int, reach: Int): Float {
                span(v, s); if (to <= from) return 0f
                var seen = 0
                for (u in from..to) { val c = (v + s * (u - middle)).roundToInt(); for (d in 1..reach) { val q = at(u, c + d * way); if (q != plain && q >= 0) { seen++; break } } }
                return seen.toFloat() / (to - from + 1)
            }
            var v = a
            while (v <= z) {
                if (!fine[v - a]) { v++; continue }
                var e = v; while (e < z && fine[e + 1 - a]) e++
                // A thin line of the paper's other colour is somebody's outline, not a gutter.
                if (e - v >= (if ((plain == PLAIN_DARK) == dark) 1 else 3)) { var sure = min(edge(v, -1, 4), edge(e, 1, 4))
                    // Panels side by side that don't end at one height: a wide clean way under both, a little surer than none.
                    if (sure < .7f && e - v >= 4 && plain == (if (dark) PLAIN_DARK else PLAIN_LIGHT)) sure = min(edge(v, -1, w / 24), edge(e, 1, w / 24)).let { if (it >= .85f) .7f else 0f }
                    if (sure >= .7f) out += PageGutter(level, v, e, s, middle, plain, sure) }
                v = e + 1
            }
        }
        return out.sortedByDescending { it.best }
    }

    /**
     * The gutter somebody is drawn across, or a balloon or a sound: what is left of it is known by the panels' edges, straight and as far
     * from each other all along it. Level or upright, the one most of is left.
     */
    private fun crossed(whole: PagePart, level: Boolean, close: Boolean = false): PageGutter? {
        val m = if (close) fine else Looked(kind, w, h); val kind = m.kind; val w = m.w; val h = m.h; val big = w.toFloat() / this.w
        val p = if (close) PagePart(FloatArray(whole.xs.size) { whole.xs[it] * big }, FloatArray(whole.ys.size) { whole.ys[it] * big }) else whole
        val us = if (level) p.xs else p.ys; val vs = if (level) p.ys else p.xs
        val u0 = us.min(); val u1 = us.max(); val v0 = vs.min(); val v1 = vs.max(); val long = u1 - u0; val side = w * .12f
        if (v1 - v0 < side * 2 || long < side) return null
        val middle = (u0 + u1) / 2; val n = us.size; val most = if (level) h else w; val across = if (level) w else h
        val steps = (.25f / max(.008f, 2.5f / long)).toInt().coerceAtLeast(1); val a = (v0 + side * .8f).toInt(); val z = (v1 - side * .8f).toInt(); if (z <= a) return null
        fun at(u: Int, v: Int): Byte = if (v < 0 || v >= most) -1 else if (level) kind[v * w + u] else kind[u * w + v]
        var from = 0; var to = 0
        fun span(v: Int, s: Float) {
            var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
            for (i in 0 until n) {
                val j = if (i + 1 == n) 0 else i + 1; val di = vs[i] - v - s * (us[i] - middle); val dj = vs[j] - v - s * (us[j] - middle)
                if (di == 0f) { lo = min(lo, us[i]); hi = max(hi, us[i]) }
                if ((di < 0) != (dj < 0)) { val u = us[i] + (us[j] - us[i]) * (di / (di - dj)); lo = min(lo, u); hi = max(hi, u) }
            }
            from = max(0, lo.coerceAtMost(1e6f).toInt() + 1); to = min(across - 1, hi.coerceAtLeast(-1f).toInt() - 1)
        }
        val far = w * 6 / 100; val up = IntArray(across); val down = IntArray(across); val ups = IntArray(far + 2); val downs = IntArray(far + 2)
        var best: PageGutter? = null
        // Looked at first at sixteen places along it: most lines go through the drawing and are done with at once.
        val places = IntArray(16) { (u0 + long * (2 * it + 1) / 32).toInt().coerceIn(0, across - 1) }; val leans = IntArray(across); val each = if (close) 6 else 4
        val one = if (level) w else 1; val along = if (level) 1 else w
        // Level or upright first, as most are, then leaning more and more: a sure one found, no more are looked for.
        for (plain in byteArrayOf(PLAIN_LIGHT, PLAIN_DARK)) for (o in 0..steps * 2) {
            if ((best?.sure ?: 0f) > .85f) break
            val k = if (o % 2 == 0) -o / 2 else (o + 1) / 2
            val s = .25f * k / steps; for (u in 0 until across) leans[u] = (s * (u - middle)).roundToInt(); var v = a; var run = -1; var clear = -1
            /** What is straight along the line at [v]. */
            fun see(v: Int) {
                span(v, s); val len = to - from + 1; ups.fill(0); downs.fill(0)
                for (u in from..to) {
                    val c = v + leans[u]; up[u] = 0; down[u] = 0
                    if (at(u, c) != plain) continue
                    var d = 1; while (d <= far && at(u, c - d) == plain) d++; up[u] = d; ups[d]++
                    d = 1; while (d <= far && at(u, c + d) == plain) d++; down[u] = d; downs[d]++
                }
                fun often(x: IntArray): Int { var b = 1; for (d in 1..far) if (x[d] > x[b]) b = d; return b }
                val t = often(ups); val b = often(downs); val thick = t + b - 1
                if (thick < (if ((plain == PLAIN_DARK) == dark) 2f else if (close) 7f else 4f)) return
                var many = 0; var first = -1; var last = -1
                for (u in from..to) if (up[u] > 0 && abs(up[u] - t) <= 1 && abs(down[u] - b) <= 1) { many++; if (first < 0) first = u; last = u }
                val share = many.toFloat() / len; val wide = thick >= 6 * big
                // Much of a wide one may be hidden; a thin one may be a line of the drawing's.
                val short = len < this.w * big * .45f
                // Plain from end to end, if its edges are hidden here and there (a balloon out of a panel, a page's margin): less of them will do.
                var bare = 0; for (u in from..to) if (up[u] > 0) bare++
                val open = bare > len * .94f && (plain == PLAIN_DARK) == dark
                if (share < (if (open) OPEN else if (short) THIN else if ((plain == PLAIN_DARK) != dark) .66f else if (wide) WIDE else THIN) || thick > w * .09f) return
                // All of it there, and closed at both its ends: a window's bar within a panel.
                fun closed(way: Int): Boolean { var on = 0; for (i in -1 until (5 * big).toInt()) { val u = if (way > 0) from + i else to - i; if (u in 0 until across && at(u, v + leans[u]) != plain) on++ }; return on > 1 }
                if ((share > .9f || open) && closed(1) && closed(-1)) return
                // Hidden to its end: by somebody, not by a panel beside it, whose own gutter would cross it there.
                if (!open && share < THIN && (plain == PLAIN_DARK) == dark && max(first - from, to - last) > len * .1f) {
                    var on = 0
                    val long = (w * .16f).toInt()
                    // (A balloon is plain too, but not for so long both ways.)
                    fun goes(u: Int): Boolean { val c = v + leans[u]; for (d in 1..long) if (at(u, c - d) != plain || at(u, c + d) != plain) return false; return true }
                    for (u in from..to) if (u !in first..last && up[u] > far && down[u] > far && goes(u)) { if (++on > 2) return } else on = 0
                }
                val g = PageGutter(level, ((v - t + 1) / big).roundToInt(), max(((v - t + 1) / big).roundToInt(), ((v + b) / big).roundToInt() - 1), s, middle / big, plain, share - abs(s) * .05f)
                if (g.sure > (best?.sure ?: 0f) && cut(whole, g, this.w * .12f) != null) best = g
            }
            while (v <= z) {
                var few = 0; for (i in 0 until 16) { val c = v + leans[places[i]]; if (c < 0 || c >= most || kind[c * one + places[i] * along] == plain) few++ }
                var off = 0; var len = 0; if (few >= 5) { span(v, s); len = to - from + 1 }; val spare = len * 52 / 100
                if (len >= side) { var u = from; while (u <= to) { val at = (v + leans[u]) * one + u * along; if (at !in kind.indices || kind[at] != plain) { if (++off * each > spare) break }; u += each } } else off = Int.MAX_VALUE / 8
                if (off * each <= spare) { if (run < 0 || off < clear) { run = v; clear = off } } else if (run >= 0) { see(run); run = -1 }
                v++
            }
            if (run >= 0) see(run)
        }
        return best
    }

    private fun cut(p: PagePart, by: PageGutter, least: Float = this.least): Pair<PagePart, PagePart>? {
        val s = by.lean; val m = by.middle
        // v - s u <= from - s m on one side, v - s u >= to - s m on the other.
        val one = if (by.level) p.side(-s, 1f, by.from - s * m) else p.side(1f, -s, by.from - s * m)
        val two = if (by.level) p.side(s, -1f, -(by.to + 1 - s * m)) else p.side(-1f, s, -(by.to + 1 - s * m))
        val a = trimmed(one ?: return null, by.plain); val b = trimmed(two ?: return null, by.plain)
        fun fits(x: PagePart) = x.r - x.l >= least && x.b - x.t >= least && x.area >= room
        return if (fits(a) && fits(b)) a to b else null
    }

    private fun first(p: PagePart, level: Boolean) = gutters(p, level).take(40).firstNotNullOfOrNull { g -> cut(p, g)?.let { g to it } }

    private fun surest(p: PagePart, close: Boolean) = listOfNotNull(crossed(p, true, close), crossed(p, false, close)).maxByOrNull { it.sure }

    private fun split(p: PagePart, depth: Int, out: MutableList<PagePart>) {
        val down = if (depth > 9) null else first(p, true)
        val over = if (depth > 9) null else first(p, false)
        // Rows before columns, as a page is read, unless the column is much the surer.
        if (down != null && (over == null || down.first.sure >= over.first.sure - .15f)) { split(down.second.first, depth + 1, out); split(down.second.second, depth + 1, out) }
        else if (over != null) { val (l, r) = over.second; split(if (backwards) r else l, depth + 1, out); split(if (backwards) l else r, depth + 1, out) }
        else {
            // Nothing goes through clean: the gutter something is drawn across, whichever way more of one is left.
            val g = if (depth > 9) null else surest(p, false) ?: if (p.area > w.toFloat() * h * .1f) surest(p, true) else null
            val (a, b) = g?.let { cut(p, it, w * .12f) } ?: run { out += p; return }
            val swap = !g.level && backwards; split(if (swap) b else a, depth + 1, out); split(if (swap) a else b, depth + 1, out)
        }
    }

    /** A straight line of a frame: through [v] in the middle of what is looked at, leaning [lean], [thick]; [on] where along it is seen. */
    private class FrameLine(val v: Float, val lean: Float, val middle: Float, val thick: Int, val on: BooleanArray, val many: Int) {
        fun at(u: Float) = v + lean * (u - middle)
        /** How much of it is seen between [a] and [b]. */
        fun seen(a: Float, b: Float): Float { val i = max(0, a.toInt() + 2); val j = min(on.lastIndex, b.toInt() - 2); if (j <= i) return 0f; var n = 0; for (u in i..j) if (on[u]) n++; return n.toFloat() / (j - i + 1) }
    }

    /** The white lines there are in [p], level or upright, leaning a little, as thick all along: what a panel laid on a drawing is framed with. */
    private fun frameLines(p: PagePart, level: Boolean): List<FrameLine> {
        val x0 = max(0, p.l.toInt()); val x1 = min(w, p.r.roundToInt()); val y0 = max(0, p.t.toInt()); val y1 = min(h, p.b.roundToInt())
        val u0 = if (level) x0 else y0; val u1 = if (level) x1 else y1; val v0 = if (level) y0 else x0; val v1 = if (level) y1 else x1
        val middle = (u0 + u1) / 2f; val most = w * 4 / 100; val long = w * .2f
        // Every short white stretch across: where its middle is, and how thick.
        val pu = ArrayList<Int>(); val pv = ArrayList<Float>(); val pt = ArrayList<Int>()
        for (u in u0 until u1) { var v = v0; while (v < v1) {
            fun light(v: Int) = (if (level) kind[v * w + u] else kind[u * w + v]) == PLAIN_LIGHT
            if (!light(v)) { v++; continue }
            var e = v; while (e < v1 && light(e)) e++
            if (e - v in 3..most) { pu += u; pv += (v + e - 1) / 2f; pt += e - v }
            v = e
        } }
        val n = pu.size; val us = pu.toIntArray(); val vs = pv.toFloatArray(); val ts = pt.toIntArray()
        val steps = (.16f * (u1 - u0) / 3f).roundToInt().coerceAtLeast(1); val off = ((u1 - u0) * .1f).toInt() + 2; val many = IntArray(v1 - v0 + off * 2)
        val out = ArrayList<FrameLine>(); val thick = IntArray(most + 2)
        for (k in -steps..steps) {
            val s = .16f * k / steps; many.fill(0); for (i in 0 until n) many[(vs[i] - s * (us[i] - middle)).roundToInt() - v0 + off]++
            for (b in 1 until many.lastIndex) {
                if (many[b] < many[b - 1] || many[b] < many[b + 1] || many[b - 1] + many[b] + many[b + 1] < long * .7f) continue
                val v = (b + v0 - off).toFloat(); thick.fill(0)
                fun near(i: Int) = abs(vs[i] - s * (us[i] - middle) - v) <= 1.5f
                for (i in 0 until n) if (near(i)) thick[ts[i]]++
                val t = thick.indices.maxBy { thick[it] }; val on = BooleanArray(u1)
                for (i in 0 until n) if (abs(ts[i] - t) <= 1 && near(i)) on[us[i]] = true
                val seen = on.count { it }; if (seen >= long * .7f) out += FrameLine(v, s, middle, t, on, seen)
            }
        }
        // Each once: the lean most of it is seen with.
        val kept = ArrayList<FrameLine>()
        for (l in out.sortedByDescending { it.many }) {
            if (kept.size == 14) break
            if (kept.none { k -> var both = 0; for (u in l.on.indices) if (l.on[u] && k.on[u] && abs(k.at(u.toFloat()) - l.at(u.toFloat())) <= 4) both++; both > l.many / 2 }) kept += l
        }
        return kept
    }

    /**
     * Panels laid on a drawing as large as the page (an American comic's), which no gutter goes through to the page's sides: each known by
     * the white frame round it, and the drawing by what of it is clear under them, or over them. Empty where there are none.
     */
    private fun laid(p: PagePart): List<PagePart> {
        val wide = p.r - p.l; val high = p.b - p.t
        if (p.area < wide * high * .97f) return emptyList()
        val levels = frameLines(p, true); if (levels.isEmpty()) return emptyList()
        val uprights = frameLines(p, false); if (uprights.isEmpty()) return emptyList()
        val none = BooleanArray(0)
        fun side(v: Float) = FrameLine(v, 0f, 0f, 0, none, 0)
        val ls = levels + side(p.t) + side(p.b); val us = uprights + side(p.l) + side(p.r)
        /** Where an upright and a level line meet. */
        fun meet(u: FrameLine, l: FrameLine): Pair<Float, Float> { val y = (l.v + l.lean * (u.v - u.lean * u.middle - l.middle)) / (1 - l.lean * u.lean); return u.at(y) to y }
        val some = ArrayList<PagePart>()
        for (l in us) for (r in us) if (l !== r) for (t in ls) for (b in ls) if (t !== b) {
            if (listOf(l, r, t, b).count { it.on.isEmpty() } > 1) continue
            val (ax, ay) = meet(l, t); val (bx, by) = meet(r, t); val (cx, cy) = meet(r, b); val (dx, dy) = meet(l, b)
            if (min(bx - ax, cx - dx) < w * .2f || min(dy - ay, cy - by) < w * .16f) continue
            fun there(f: FrameLine, a: Float, z: Float) = f.on.isEmpty() || f.seen(a, z) >= .7f
            if (!there(t, ax, bx) || !there(b, dx, cx) || !there(l, ay, dy) || !there(r, by, cy)) continue
            val i = (l.thick + 1) / 2; val j = (r.thick + 1) / 2; val k = (t.thick + 1) / 2; val m = (b.thick + 1) / 2
            val q = PagePart(floatArrayOf(ax + i, bx - j, cx - j, dx + i), floatArrayOf(ay + k, by + k, cy - m, dy - m))
            if (q.area < wide * high * .8f) some += q
        }
        fun over(a: PagePart, b: PagePart) = max(0f, min(a.r, b.r) - max(a.l, b.l)) * max(0f, min(a.b, b.b) - max(a.t, b.t))
        /** Those of [x] that don't lie on each other, the largest first. */
        fun apart(x: List<PagePart>): List<PagePart> { val out = ArrayList<PagePart>(); for (q in x) if (out.none { over(it, q) > min(it.area, q.area) * .12f }) out += q; return out }
        val sized = some.sortedByDescending { it.area }
        // One that is only smaller ones side by side is those.
        val single = sized.filter { q -> apart(sized.filter { it.area < q.area * .85f && over(it, q) > it.area * .9f }).sumOf { it.area.toDouble() } < q.area * .85 }
        // (Little of the page: a letter of a cover's title, a window.)
        val all = apart(single); if (all.size > 9 || all.sumOf { it.area.toDouble() } < wide * high * .12) return emptyList()
        // As read: a row at a time, those beside each other the way the page goes.
        val rows = ArrayList<ArrayList<PagePart>>()
        for (q in all.sortedBy { it.t + it.b }) { val row = rows.lastOrNull(); if (row != null && row.all { min(it.b, q.b) - max(it.t, q.t) > min(it.b - it.t, q.b - q.t) * .5f }) row += q else rows += arrayListOf(q) }
        val read = rows.flatMap { r -> r.sortedBy { if (backwards) -it.l else it.l } }
        /** What is clear of them all under them, or over them, its edge going along theirs. */
        fun clear(under: Boolean): PagePart? {
            fun low(q: PagePart) = if (under) q.b else -q.t
            val ends = all.filter { q -> all.none { o -> o !== q && low(o) > low(q) && min(o.r, q.r) - max(o.l, q.l) > (q.r - q.l) * .3f } }.sortedBy { it.l }
            val xs = ArrayList<Float>(); val ys = ArrayList<Float>(); val foot = if (under) p.b else p.t
            for (q in ends) for (i in if (under) intArrayOf(3, 2) else intArrayOf(0, 1)) { xs += q.xs[i]; ys += q.ys[i] + (if (under) 6 else -6) }
            val room = abs(foot - (if (under) ys.max() else ys.min())); if (room < high * .15f) return null
            return PagePart((listOf(p.l, p.l) + xs + listOf(p.r, p.r)).toFloatArray(), (listOf(foot, ys.first()) + ys + listOf(ys.last(), foot)).toFloatArray())
        }
        val above = clear(false); val under = clear(true)
        if (above == null && under == null) return emptyList()
        return listOfNotNull(above) + read + listOfNotNull(under)
    }

    private fun whole(l: Float, r: Float) = trimmed(PagePart(floatArrayOf(l, r, r, l), floatArrayOf(0f, 0f, h.toFloat(), h.toFloat())), if (dark) PLAIN_DARK else PLAIN_LIGHT)

    fun panels(): List<ComicPanel> {
        val out = ArrayList<PagePart>()
        if (w <= h * 1.1f) split(whole(0f, w.toFloat()), 0, out)
        else {
            // Two pages in one picture: each by itself, the one read first first, where their gutter is in the middle; else one drawing.
            val all = whole(0f, w.toFloat())
            val spine = gutters(all, false).firstOrNull { abs((it.from + it.to) / 2f - w / 2f) < w * .04f }?.let { cut(all, it) } ?: return emptyList()
            for (p in if (backwards) listOf(spine.second, spine.first) else listOf(spine.first, spine.second)) split(p, 1, out)
        }
        // One piece as large as most of the page, or all of it: panels may be laid on it.
        for (p in out.filter { it.area > w * h * .5f }) { val on = laid(p); if (on.size > 1) { val i = out.indexOf(p); out.removeAt(i); out.addAll(i, on) } }
        if (out.size !in 2..24) return emptyList()
        return out.map { p -> ComicPanel(FloatArray(p.xs.size) { (p.xs[it] / w).coerceIn(0f, 1f) }, FloatArray(p.ys.size) { (p.ys[it] / h).coerceIn(0f, 1f) }) }
    }
}

/** The panels of [page], read from the right where [backwards]. Slow: not on the main thread. */
fun panelsOf(page: Grey, backwards: Boolean): PagePanels {
    val shape = page.w.toFloat() / page.h
    // A webtoon's tall slice has no page's panels, nor a banner.
    if (page.w < 200 || page.h < 200 || shape < .5f || shape > 2.2f) return PagePanels.Whole
    val c = PageCutter(page, shrunk(page, if (shape > 1.1f) ACROSS * 3 / 2 else ACROSS), backwards)
    return PagePanels(c.panels(), c.dark)
}
