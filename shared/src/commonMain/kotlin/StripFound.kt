package com.streamlah

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A long strip known by its pages, where its source only says "Manga" (Du5ht, Discord: Automatic read some from the right).
 * Sites cut a strip into pictures shaped as a book's pages too, so their shape alone doesn't tell: the drawing going on
 * from one picture's foot into the next one's head does, and pictures as wide as each other but of all heights.
 * Only looked for where the title is read as Automatic says; the page's file is only looked at, here on the device.
 */
internal object StripsFound {
    /** Titles found to be one, while the app is open: their next chapter opens as a strip at once. */
    val titles = mutableStateMapOf<String, Boolean>()
}

/** A page's first and last rows, in grey, as [ACROSS] steps across its middle (its sides may be a scan's margins). */
internal class PageEdges(val top: IntArray, val bottom: IntArray)

private const val ACROSS = 140

internal fun edgesOf(g: Grey): PageEdges? {
    if (g.w < ACROSS * 2 || g.h < 2) return null
    val from = g.w * 8 / 100; val wide = g.w - from * 2
    fun row(y: Int) = IntArray(ACROSS) { i ->
        val a = from + i * wide / ACROSS; val b = maxOf(a + 1, from + (i + 1) * wide / ACROSS)
        (a until b).sumOf { g.px[y * g.w + it].toInt() and 0xFF } / (b - a)
    }
    return PageEdges(row(0), row(g.h - 1))
}

/** The drawing goes on from the row [above] into the row [below]. Plain paper, or a frame's two sides, say nothing. */
internal fun goesOn(above: IntArray, below: IntArray): Boolean {
    fun drawn(r: IntArray) = (1 until r.size).count { abs(r[it] - r[it - 1]) > 5 } >= 14
    if (!drawn(above) || !drawn(below)) return false
    val a = above.average(); val b = below.average()
    var both = 0.0; var va = 0.0; var vb = 0.0; var apart = 0
    for (i in above.indices) { val x = above[i] - a; val y = below[i] - b; both += x * y; va += x * x; vb += y * y; apart += abs(above[i] - below[i]) }
    val n = above.size
    if (sqrt(va / n) < 12 || sqrt(vb / n) < 12) return false
    return both / sqrt(va * vb) > .9 && apart / n < 16
}

/** Pictures (width and height) all as wide, but of all heights: a strip cut between its drawings. Two pages in one picture don't count. */
internal fun unevenCuts(sizes: List<Pair<Int, Int>>): Boolean {
    val upright = sizes.filter { (w, h) -> w > 0 && h * 1.15f > w }
    val wide = upright.groupBy { it.first }.maxByOrNull { it.value.size }?.value ?: return false
    if (wide.size < 5 || wide.size * 4 < upright.size * 3) return false
    // Not by one page longer and one shorter than the others: a credits page, a cover.
    val heights = wide.map { it.second }.sorted().drop(1).dropLast(1)
    return heights.last() > heights.first() * 1.25f
}

private val looking = Mutex()

/** Looks through a chapter's pages as they come, keeping only each one's [PageEdges]. */
internal class StripFinder(private val platform: Platform) {
    private val edges = HashMap<String, PageEdges?>()

    /** Whether [files] (a run of pages in order, null where one isn't here yet) are a strip's: two seams drawn across, or [unevenCuts]. */
    suspend fun strip(files: List<String?>, sizes: (String) -> Pair<Int, Int>?): Boolean {
        if (unevenCuts(files.mapNotNull { it?.let(sizes) })) return true
        var seams = 0
        for (i in 1 until files.size) {
            val a = files[i - 1] ?: continue; val b = files[i] ?: continue
            val above = of(a, sizes(a)) ?: continue; val below = of(b, sizes(b)) ?: continue
            if (goesOn(above.bottom, below.top) && ++seams == 2) return true
        }
        return false
    }

    private suspend fun of(file: String, size: Pair<Int, Int>?): PageEdges? {
        if (file in edges) return edges[file]
        // One very large isn't held whole only for this.
        val e = if (size == null || size.first.toLong() * size.second > 12_000_000L) null else looking.withLock {
            try { platform.pageGrey(file)?.let { withContext(Dispatchers.Default) { edgesOf(it) } } }
            catch (x: CancellationException) { throw x } catch (_: Throwable) { null }
        }
        edges[file] = e
        return e
    }
}
