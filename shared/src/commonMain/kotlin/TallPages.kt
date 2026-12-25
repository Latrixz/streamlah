package com.streamlah

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo

/**
 * A webtoon's page longer than one picture may be ([tallest]): read in pieces, each as sharp as the page, and only those
 * near the screen kept, where it was shrunk to fit and blown up again, a blur (a user's from Discord, a 2026-12-12 thread).
 */

/** A still page's width and height, from its file; null where it can't be read so, or may move. */
internal expect suspend fun pageDims(path: String): Pair<Int, Int>?
/**
 * A still AVIF page ([bytes]) as a JPEG as large as it is, read by the app's own AVIF reader: what a page's words are read from
 * ([readablePage]), as Android's region decoder, Skia and so Google Lens's slices take no AVIF. Null where it can't be read.
 */
internal expect suspend fun avifJpeg(bytes: ByteArray): ByteArray?
/** Rows [top] to [bottom] (exclusive) of a page, [w] across at most; null where it can't be read so. */
internal expect suspend fun pagePiece(path: String, top: Int, bottom: Int, w: Int): ImageBitmap?

/** How tall a piece is, shown: a few screens, so few are kept at a time. */
private const val PIECE = 4096

/**
 * The tallest picture drawn whole: many phones' graphics chips (Mali's, in many Samsung and Xiaomi phones) hold no
 * picture taller than 8192, and one taller is shrunk to fit as it is drawn. Team X's 750 by 11287 pages were drawn
 * so, a blur on a phone that the emulator, holding 16384, drew sharp (the same Discord thread, 2026-12-15).
 */
internal const val DRAWN = 8192

/**
 * The rows a page [iw] by [ih], shown [w] across, is read in: null where it is read whole without losing any of its
 * sharpness (not wider than it is, it is no taller than [DRAWN] nor [tallest] allows).
 */
internal fun pieces(iw: Int, ih: Int, w: Int): List<IntRange>? {
    if (iw <= 0 || ih <= 0 || w <= 0) return null
    val across = minOf(iw, w)
    val shown = ih.toLong() * across / iw
    if (shown <= minOf(DRAWN, tallest(w))) return null
    val n = ((shown + PIECE - 1) / PIECE).toInt()
    return (0 until n).map { k -> (ih.toLong() * k / n).toInt() until (ih.toLong() * (k + 1) / n).toInt() }
}

/** A page [dims] in its [cuts], one under the other with no seam, as wide as its room; [failed] when one can't be read. */
@Composable
internal fun TallPage(file: String, dims: Pair<Int, Int>, cuts: List<IntRange>, w: Int, filter: ColorFilter?, modifier: Modifier, failed: () -> Unit) {
    val (iw, ih) = dims
    val screen = LocalWindowInfo.current.containerSize.height.coerceAtLeast(1)
    Layout({
        for (rows in cuts) {
            // Near the screen (one above it, one below): read; further, let go.
            var near by remember(rows) { mutableStateOf(false) }
            val picture by produceState<ImageBitmap?>(null, file, rows, w, near) {
                value = if (!near) null else pieceOr(failed) { pagePiece(file, rows.first, rows.last + 1, w) }
            }
            Box(Modifier.onGloballyPositioned { val b = it.boundsInWindow(); near = b.bottom > -screen && b.top < 2f * screen }) {
                picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, colorFilter = filter, filterQuality = FilterQuality.High) }
            }
        }
    }, modifier) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = (width.toLong() * ih / iw).toInt()
        // Each from where its first row falls, to where the next's does: rounded alike, so none overlap nor leave a gap.
        val at = cuts.map { (height.toLong() * it.first / ih).toInt() } + height
        val placeables = measurables.mapIndexed { k, m -> val h = (at[k + 1] - at[k]).coerceAtLeast(0); m.measure(androidx.compose.ui.unit.Constraints.fixed(width, h)) }
        layout(width, height) { placeables.forEachIndexed { k, p -> p.place(0, at[k]) } }
    }
}

/**
 * A piece [read], [failed] where it can't be: not where it was let go before it was read (scrolled past, out of sight).
 * That was taken for a broken page, and the page was read whole instead, shrunk to fit and blown up again: a long page
 * blurred on a Mac where its site showed it sharp (the owner's Aqua Manga, 2026-12-16). [read] may answer null as it is
 * let go (pagePiece keeps nothing from failing), so whether it was is asked after.
 */
internal suspend fun pieceOr(failed: () -> Unit, read: suspend () -> ImageBitmap?): ImageBitmap? {
    val got = try { read() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
    kotlinx.coroutines.currentCoroutineContext().let { if (it[kotlinx.coroutines.Job]?.isActive == false) throw kotlinx.coroutines.CancellationException("let go") }
    if (got == null) failed()
    return got
}

/** How wide a piece is read, from a page [iw] across, to be shown [w] across: never wider than it is. */
internal fun pieceWidth(iw: Int, w: Int) = minOf(iw, w).coerceAtLeast(1)
/** How tall rows [rows] of a page [iw] across are, read [pw] across. */
internal fun pieceHeight(iw: Int, rows: Int, pw: Int) = (rows.toLong() * pw / iw.coerceAtLeast(1)).toInt().coerceAtLeast(1)
