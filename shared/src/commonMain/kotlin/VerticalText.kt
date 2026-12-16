package com.streamlah

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Vertical writing on a manga page (Japanese, and Chinese in traditional characters), which the readers here read badly or not at
 * all (Vision reads nothing; ML Kit takes the columns for rows): its columns found from the picture itself (character-sized marks
 * stacked down a light ground, as wide as each other), each column's characters laid side by side as a line, every column of the
 * page one under another in a picture of their own, read by the reader as any line ([Platform.pageWords]), and the lines put back
 * as balloons, their columns right to left.
 */

/** A page's picture in grey, a byte a pixel (0 black, 255 white), row after row. */
class Grey(val w: Int, val h: Int, val px: ByteArray) {
    fun at(x: Int, y: Int) = px[y * w + x].toInt() and 0xFF
}

/** A box on a page, its right and bottom past its last pixel. */
data class PageBox(val l: Int, val t: Int, val r: Int, val b: Int) {
    val w get() = r - l
    val h get() = b - t
}

/** A column of vertical writing and its characters, top to bottom. */
class TextColumn(val box: PageBox, val chars: List<PageBox>)

/** The language is often written down the page: Japanese, Chinese in traditional characters. */
fun writtenDown(lang: String?): Boolean {
    val l = lang?.lowercase() ?: return false
    return l.startsWith("ja") || (l.startsWith("zh") && ("hant" in l || "tw" in l || "hk" in l))
}

private const val DARK = 128

/** [g] made no wider than [most], each pixel the darkest it covers (thin strokes kept); and how much smaller. */
private fun smaller(g: Grey, most: Int): Pair<Grey, Int> {
    val k = (g.w + most - 1) / most
    if (k <= 1) return g to 1
    val w = g.w / k; val h = g.h / k
    val out = ByteArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        var m = 255
        for (dy in 0 until k) for (dx in 0 until k) m = min(m, g.at(x * k + dx, y * k + dy))
        out[y * w + x] = m.toByte()
    }
    return Grey(w, h, out) to k
}

/** The marks of [g]: each joined run of dark pixels (touching across a corner too), as its box. */
private fun marks(g: Grey): List<PageBox> {
    // Runs of dark pixels a row at a time, joined to those touching them in the row above.
    val parent = ArrayList<Int>()
    fun find(a: Int): Int { var x = a; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
    val runX0 = ArrayList<Int>(); val runX1 = ArrayList<Int>(); val runY = ArrayList<Int>()
    var prevStart = 0; var prevEnd = 0
    for (y in 0 until g.h) {
        val start = runX0.size
        var x = 0
        while (x < g.w) {
            if (g.at(x, y) < DARK) {
                val x0 = x
                while (x < g.w && g.at(x, y) < DARK) x++
                val id = runX0.size
                runX0 += x0; runX1 += x - 1; runY += y; parent += id
                for (p in prevStart until prevEnd) if (runX0[p] <= x && runX1[p] >= x0 - 1) {
                    val a = find(p); val b = find(id); if (a != b) parent[b] = a
                }
            } else x++
        }
        prevStart = start; prevEnd = runX0.size
    }
    val boxes = HashMap<Int, IntArray>()
    for (i in runX0.indices) {
        val b = boxes.getOrPut(find(i)) { intArrayOf(Int.MAX_VALUE, Int.MAX_VALUE, -1, -1) }
        b[0] = min(b[0], runX0[i]); b[1] = min(b[1], runY[i]); b[2] = max(b[2], runX1[i] + 1); b[3] = max(b[3], runY[i] + 1)
    }
    return boxes.values.map { PageBox(it[0], it[1], it[2], it[3]) }
}

/** The columns of vertical writing on [page]: none where it has none. */
fun verticalColumns(page: Grey): List<TextColumn> {
    val (g, k) = smaller(page, 1000)
    // Marks the size of a character or a part of one; not a frame's line, a whole drawing, or a speck.
    val most = max(40, g.w / 8)
    val ms = marks(g).filter { it.w <= most && it.h <= most && (it.w >= 2 || it.h >= 2) && it.w * it.h >= 6 }.sortedBy { it.t }
    if (ms.isEmpty()) return emptyList()
    // Marks one under another, across each other and close down, are one column's.
    val parent = IntArray(ms.size) { it }
    fun find(a: Int): Int { var x = a; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
    for (i in ms.indices) {
        val a = ms[i]
        var j = i + 1
        while (j < ms.size && ms[j].t <= a.b + max(a.h, 14)) {
            val b = ms[j]
            val across = min(a.r, b.r) - max(a.l, b.l)
            val gap = b.t - a.b
            if (across >= min(a.w, b.w) * 0.4 && gap <= max(max(a.h, b.h), 12) * 0.9) { val x = find(i); val y = find(j); if (x != y) parent[y] = x }
            j++
        }
    }
    val groups = ms.indices.groupBy { find(it) }.values
    val out = ArrayList<TextColumn>()
    for (gr in groups) {
        if (gr.size < 3) continue
        val l = gr.minOf { ms[it].l }; val t = gr.minOf { ms[it].t }; val r = gr.maxOf { ms[it].r }; val b = gr.maxOf { ms[it].b }
        val w = r - l; val h = b - t
        // Tall and narrow, and characters fill its width: a column. (A drawing's stack of lines is seldom as even.)
        if (w < 8 || w > most || h < w * 2.2) continue
        // Its widest character: the marks side by side at one height together (媽's 女 and 馬, each half of it).
        val widest = gr.maxOf { i ->
            val a = ms[i]
            val row = gr.filter { j -> min(a.b, ms[j].b) - max(a.t, ms[j].t) >= min(a.h, ms[j].h) * 0.5 }
            row.maxOf { ms[it].r } - row.minOf { ms[it].l }
        }
        if (widest < w * 0.6) continue
        var dark = 0
        for (y in t until b) for (x in l until r) if (g.at(x, y) < DARK) dark++
        val fill = dark.toDouble() / (w * h)
        if (fill < 0.06 || fill > 0.5) continue
        // On a light ground: the strips beside it mostly light (a balloon), not a drawing.
        val side = max(2, w / 4)
        var light = 0; var all = 0
        for (y in t until b) for (x in (l - side until l) + (r until r + side)) if (x in 0 until g.w) { all++; if (g.at(x, y) >= DARK) light++ }
        if (all == 0 || light < all * 0.85) continue
        out += column(g, whole(ms, PageBox(l, t, r, b)))
    }
    // Back to the page's own size.
    return out.map { c -> TextColumn(c.box.times(k, page), c.chars.map { it.times(k, page) }) }
}

/**
 * [box] widened by the marks all but touching its sides within its height: a character's parts beside those stacked down
 * (媽's 女 beside its 馬), which were left out, and 媽 read as 馬. Columns are further apart than that.
 */
private fun whole(ms: List<PageBox>, box: PageBox): PageBox {
    var l = box.l; var r = box.r
    val near = max(2, box.w / 8)
    var grew = true
    while (grew) {
        grew = false
        for (m in ms) {
            if (m.t < box.t - near || m.b > box.b + near || m.r <= l - near - 1 || m.l >= r + near + 1 || (m.l >= l && m.r <= r)) continue
            if (min(m.l, l) < box.l - box.w || max(m.r, r) > box.r + box.w) continue
            l = min(l, m.l); r = max(r, m.r); grew = true
        }
    }
    return PageBox(l, box.t, r, box.b)
}

private fun PageBox.times(k: Int, page: Grey) = if (k == 1) this else PageBox(l * k, t * k, min(page.w, r * k), min(page.h, b * k))

/** [box]'s characters: where its rows are empty, the gaps between; pieces put together while they are less than a square. */
private fun column(g: Grey, box: PageBox): TextColumn {
    val c = box.w
    val pieces = ArrayList<IntArray>()
    var y = box.t
    while (y < box.b) {
        var inked = false
        for (x in box.l until box.r) if (g.at(x, y) < DARK) { inked = true; break }
        if (inked) { if (pieces.isNotEmpty() && pieces.last()[1] == y) pieces.last()[1] = y + 1 else pieces += intArrayOf(y, y + 1) }
        y++
    }
    val chars = ArrayList<PageBox>()
    var cur: IntArray? = null
    for (p in pieces) {
        val k = cur
        cur = if (k != null && k[1] - k[0] < c * 0.8 && p[1] - k[0] <= c * 1.15) intArrayOf(k[0], p[1]) else { k?.let { chars += PageBox(box.l, it[0], box.r, it[1]) }; p }
    }
    cur?.let { chars += PageBox(box.l, it[0], box.r, it[1]) }
    // A long dash drawn down after the words (爸爸——), laid across a line, is read as other characters: left out. A
    // character's own height (Japanese ー) is kept.
    fun inkWide(p: PageBox): Int {
        var l = p.r; var r = p.l
        for (yy in p.t until p.b) for (x in p.l until p.r) if (g.at(x, yy) < DARK) { l = min(l, x); r = max(r, x + 1) }
        return max(0, r - l)
    }
    return TextColumn(box, chars.filterNot { it.h > c * 1.4 && inkWide(it) < c * 0.3 })
}

/** [cols] as balloons: columns side by side, close across, overlapping down and as wide; each right to left. */
fun balloonsOf(cols: List<TextColumn>): List<List<TextColumn>> {
    val byRight = cols.sortedByDescending { it.box.r }
    val parent = IntArray(byRight.size) { it }
    fun find(a: Int): Int { var x = a; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
    for (i in byRight.indices) for (j in i + 1 until byRight.size) {
        val a = byRight[i].box; val b = byRight[j].box
        val gap = a.l - b.r
        val down = min(a.b, b.b) - max(a.t, b.t)
        val wide = max(a.w, b.w).toDouble() / min(a.w, b.w)
        if (gap in -a.w / 3..(max(a.w, b.w) * 1.0).toInt() && down >= min(a.h, b.h) * 0.3 && wide < 1.6) { val x = find(i); val y = find(j); if (x != y) parent[y] = x }
    }
    return byRight.indices.groupBy { find(it) }.values.map { g -> g.map { byRight[it] }.sortedByDescending { it.box.r } }
}

/** How tall a character is laid in the strips: the readers read characters of about this size best. */
private const val CHAR = 48

/** The strips' picture: a row a column, its characters side by side, rows far enough apart not to be read as one balloon. */
class Strips(val picture: Grey, val rowTop: List<Int>, val rowHeight: Int)

fun stripsOf(page: Grey, cols: List<TextColumn>): Strips {
    val pad = CHAR / 2; val space = CHAR / 6
    val rowH = CHAR + pad * 2
    val pitch = rowH + CHAR * 2
    val widths = cols.map { c -> pad * 2 + c.chars.sumOf { ch -> (ch.w * (CHAR.toDouble() / c.box.w)).roundToInt() + space } }
    val w = max(64, widths.maxOrNull() ?: 64); val h = max(64, pitch * cols.size)
    val px = ByteArray(w * h) { 255.toByte() }
    val tops = ArrayList<Int>()
    for ((i, c) in cols.withIndex()) {
        val top = i * pitch; tops += top
        val s = CHAR.toDouble() / c.box.w
        var x = pad
        for (ch in c.chars) {
            val cw = max(1, (ch.w * s).roundToInt()); val chh = max(1, (ch.h * s).roundToInt())
            val y0 = top + pad + max(0, (CHAR - chh) / 2)
            for (yy in 0 until min(chh, rowH)) for (xx in 0 until cw) {
                val sx = min(page.w - 1, ch.l + (xx / s).toInt()); val sy = min(page.h - 1, ch.t + (yy / s).toInt())
                val ty = y0 + yy; val tx = x + xx
                if (ty < h && tx < w) px[ty * w + tx] = page.px[sy * page.w + sx]
            }
            x += cw + space
        }
    }
    return Strips(Grey(w, h, px), tops, rowH)
}

/** [g] as an uncompressed 8-bit grey BMP, which every reader here opens. */
fun bmpOf(g: Grey): ByteArray {
    val row = (g.w + 3) / 4 * 4
    val head = 14 + 40 + 256 * 4
    val size = head + row * g.h
    val out = ByteArray(size)
    fun int(at: Int, v: Int) { out[at] = v.toByte(); out[at + 1] = (v shr 8).toByte(); out[at + 2] = (v shr 16).toByte(); out[at + 3] = (v shr 24).toByte() }
    fun short(at: Int, v: Int) { out[at] = v.toByte(); out[at + 1] = (v shr 8).toByte() }
    out[0] = 'B'.code.toByte(); out[1] = 'M'.code.toByte(); int(2, size); int(10, head)
    int(14, 40); int(18, g.w); int(22, g.h); short(26, 1); short(28, 8); int(34, row * g.h); int(38, 2835); int(42, 2835); int(46, 256); int(50, 256)
    for (i in 0 until 256) { val at = 54 + i * 4; out[at] = i.toByte(); out[at + 1] = i.toByte(); out[at + 2] = i.toByte() }
    // Bottom row first.
    for (y in 0 until g.h) g.px.copyInto(out, head + (g.h - 1 - y) * row, y * g.w, y * g.w + g.w)
    return out
}

/** What a line laid from a column says, its marks as they are written across: a long sound's bar, an ellipsis. */
internal fun laidLine(s: String): String {
    val jp = Regex("[\\u3040-\\u30ff\\u3400-\\u9fff]")
    val b = StringBuilder()
    for ((i, ch) in s.withIndex()) {
        val near = (i > 0 && jp.matches(s[i - 1].toString())) || (i + 1 < s.length && jp.matches(s[i + 1].toString()))
        b.append(when {
            ch == '|' || ch == '｜' || ch == '丨' -> 'ー'
            (ch == 'l' || ch == 'I' || ch == '1') && near -> 'ー'
            ch == ':' || ch == '：' -> '…'
            ch == ' ' -> ""
            else -> ch
        })
    }
    return b.toString().replace("……", "…")
}

/**
 * The vertical writing of the page at [path], read by [read] (the reader, given the strips' picture as a file, as any page),
 * as balloons; and [words] (read across) without those where these are, which were the columns misread. [words] as they are
 * where it has none.
 */
suspend fun withVertical(platform: Platform, path: String, lang: String?, words: List<PageWords>, read: suspend (String) -> List<PageWords>?): List<PageWords> {
    val page = platform.pageGrey(path) ?: return words
    val balloons = balloonsOf(verticalColumns(page))
    if (balloons.isEmpty()) return words
    val cols = balloons.flatten()
    val strips = stripsOf(page, cols)
    val file = "$path.down.bmp"
    try { platform.writeBytes(file, bmpOf(strips.picture)) } catch (_: Throwable) { return words }
    // Not read: the page's words without its columns aren't kept as all it says.
    val got = read(file) ?: return words.map { it.unsure() }
    val sure = got.all { it.sure }
    // Each line read to the row it lies in.
    val said = Array(cols.size) { StringBuilder() }
    for (blk in got.sortedBy { it.x }) {
        val mid = blk.y + blk.h / 2
        val row = strips.rowTop.indexOfLast { it <= mid }.takeIf { it >= 0 && mid < strips.rowTop[it] + strips.rowHeight + CHAR } ?: continue
        said[row].append(blk.text)
    }
    val text = cols.indices.associate { cols[it] to laidLine(said[it].toString()) }
    val down = balloons.mapNotNull { b ->
        val t = b.joinToString("") { text[it].orEmpty() }
        // A drawing's lines taken for a column read as nothing, or a few marks: kept only where it reads as the language's writing.
        if (Regex("[\\u3040-\\u30ff\\u3400-\\u9fff]").findAll(t).count() < 2) return@mapNotNull null
        val l = b.minOf { it.box.l }; val top = b.minOf { it.box.t }; val r = b.maxOf { it.box.r }; val bot = b.maxOf { it.box.b }
        PageWords(l, top, r - l, bot - top, t, b.size, sure)
    }
    fun covered(w: PageWords) = down.any { d ->
        val across = min(w.x + w.w, d.x + d.w) - max(w.x, d.x); val dn = min(w.y + w.h, d.y + d.h) - max(w.y, d.y)
        across > 0 && dn > 0 && across.toLong() * dn > w.w.toLong() * w.h * 0.3
    }
    return words.filterNot(::covered).map { if (sure) it else it.unsure() } + down
}

private fun PageWords.unsure() = PageWords(x, y, w, h, text, lines, false)
