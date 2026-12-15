package com.streamlah

import coil3.request.ImageRequest

/**
 * Pages that move: an AVIF sequence (Toomics', MangaDistrict's, some official scanlations'), a GIF, an animated WebP. Android
 * plays GIFs and WebP through Coil ([moving]); the rest are read here ([pageFrames]: all at once, or on Android as it plays) and
 * played by the reader.
 */

/** The most a moving page's pictures may take together: more, and they are made smaller, or fewer. */
const val MOVING_BYTES = 96L * 1024 * 1024
/** The most pictures of a moving page kept; those of a longer one are left out between. */
const val MOVING_FRAMES = 90

private fun ByteArray.word(at: Int) = if (size < at + 4) "" else (0 until 4).map { this[at + it].toInt().toChar() }.joinToString("")

/** An AVIF sequence: "avis" its brand, or among those its ftyp box says it is also. */
fun isAvifSequence(head: ByteArray): Boolean {
    if (head.word(4) != "ftyp") return false
    val box = ((head[0].toInt() and 0xff) shl 24 or (head[1].toInt() and 0xff shl 16) or (head[2].toInt() and 0xff shl 8) or (head[3].toInt() and 0xff)).coerceIn(16, minOf(head.size, 256))
    return head.word(8) == "avis" || (16 until box step 4).any { head.word(it) == "avis" }
}
/** An AVIF picture, still or moving: "avif" or "avis" its brand, or among those its ftyp box says it is also. */
fun isAvif(head: ByteArray): Boolean {
    if (head.word(4) != "ftyp" || head.size < 16) return false
    val box = ((head[0].toInt() and 0xff) shl 24 or (head[1].toInt() and 0xff shl 16) or (head[2].toInt() and 0xff shl 8) or (head[3].toInt() and 0xff)).coerceIn(16, minOf(head.size, 256))
    return head.word(8) in setOf("avif", "avis") || (16 until box step 4).any { head.word(it) in setOf("avif", "avis") }
}
/** A WebP that says it is animated (its VP8X chunk's flag). */
fun isMovingWebp(head: ByteArray) = head.word(0) == "RIFF" && head.word(8) == "WEBP" && head.word(12) == "VP8X" && head.size > 20 && (head[20].toInt() and 2) != 0
/** What may move, by its first bytes: whether it does is known once it is read (a GIF may be one picture). */
fun mayMove(head: ByteArray) = isAvifSequence(head) || isGif(head) || isMovingWebp(head)

/** How large each of [n] pictures [iw] by [ih] is kept, as wide as [w] at most, so that all of them fit in [MOVING_BYTES]. */
fun movingSize(iw: Int, ih: Int, w: Int, n: Int): Pair<Int, Int> {
    var k = minOf(1.0, w.toDouble() / iw.coerceAtLeast(1))
    val most = MOVING_BYTES / 4.0 / n.coerceAtLeast(1)
    if (iw * k * ih * k > most) k = kotlin.math.sqrt(most / (iw.toDouble() * ih))
    return (iw * k).toInt().coerceAtLeast(1) to (ih * k).toInt().coerceAtLeast(1)
}
/**
 * An [iw] by [ih] picture's size for [w] by [h] where they are given, keeping its shape and never larger than it is: within
 * both, or covering both where it [fills] them (a poster cut to its frame).
 */
internal fun avifSize(iw: Int, ih: Int, w: Int?, h: Int?, fills: Boolean = false): Pair<Int, Int> {
    val kw = w?.let { it.toDouble() / iw }; val kh = h?.let { it.toDouble() / ih }
    val k = minOf(1.0, if (kw != null && kh != null) (if (fills) maxOf(kw, kh) else minOf(kw, kh)) else kw ?: kh ?: 1.0)
    return (iw * k).toInt().coerceAtLeast(1) to (ih * k).toInt().coerceAtLeast(1)
}
/** Which of [n] pictures are kept: every one, or as evenly as [MOVING_FRAMES] allow, each showing for those it stands for. */
fun movingPicks(n: Int): List<IntRange> { val every = (n + MOVING_FRAMES - 1) / MOVING_FRAMES; return (0 until n step every.coerceAtLeast(1)).map { it until minOf(n, it + every) } }

/** A moving page's pictures, [w] across at most, and how long each shows; null where it is still, can't be read, or Coil plays it ([moving]). */
expect suspend fun pageFrames(path: String, w: Int): Frames?
/** A page's request that plays a moving picture as it moves, where Coil can (Android); elsewhere as it is. */
expect fun ImageRequest.Builder.moving(): ImageRequest.Builder
