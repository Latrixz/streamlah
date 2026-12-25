package com.streamlah

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.ImageInfo
import kotlinx.coroutines.sync.withLock
import kotlin.math.max
import kotlin.math.min

/** The colour around the words: the commonest of the pixels just outside them (a balloon's white, a box's colour). */
private fun groundAround(b: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): Int {
    val pad = max(3, (y1 - y0) / 12)
    val l = max(0, x0 - pad); val t = max(0, y0 - pad); val r = min(b.width - 1, x1 + pad); val bt = min(b.height - 1, y1 + pad)
    val counts = HashMap<Int, Int>()
    fun take(x: Int, y: Int) { val c = b.getColor(x, y); val k = (((c shr 16) and 0xFF shr 4) shl 8) or (((c shr 8) and 0xFF shr 4) shl 4) or ((c and 0xFF) shr 4); counts[k] = (counts[k] ?: 0) + 1 }
    val sx = max(1, (r - l) / 40); val sy = max(1, (bt - t) / 40)
    for (x in l..r step sx) { take(x, t); take(x, bt) }
    for (y in t..bt step sy) { take(l, y); take(r, y) }
    val k = counts.maxByOrNull { it.value }?.key ?: return -1
    return (0xFF shl 24) or ((((k shr 8) and 15) * 17) shl 16) or ((((k shr 4) and 15) * 17) shl 8) or ((k and 15) * 17)
}

/** A page's picture as Skia reads it (JPEG, PNG, WebP, GIF): by its codec, as the reader reads pages. Null where it can't (AVIF), or it is too large to hold. */
internal fun pagePixels(bytes: ByteArray): Bitmap? = runCatching {
    val codec = Codec.makeFromData(Data.makeFromBytes(bytes))
    try {
        if (codec.width.toLong() * codec.height * 4 > 160_000_000L) return null
        Bitmap().apply { allocPixels(ImageInfo.makeN32Premul(codec.width, codec.height)); codec.readPixels(this) }
    } finally { codec.close() }
}.getOrNull()

/** The page last read for its colours, as a long page's bands ask in turn: read once. */
private var groundsOf: Pair<String, Bitmap>? = null
private val groundsLock = kotlinx.coroutines.sync.Mutex()

/**
 * The colour around each of [words] on the page at [path] ([groundAround]), read by [decode] (Skia's codec, else the
 * system's): what the translation is drawn over in. Null where it can't be read.
 */
internal suspend fun groundsSkia(path: String, words: List<PageWords>, decode: (ByteArray) -> Bitmap?): List<Int>? = groundsLock.withLock {
    runCatching {
        val b = groundsOf?.takeIf { it.first == path }?.second ?: run {
            groundsOf?.second?.close(); groundsOf = null
            val raw = fileBytes(path) ?: return@runCatching null
            (decode(raw) ?: return@runCatching null).also { groundsOf = path to it }
        }
        // -1 (none found) is white, as it is in ARGB.
        words.map { w -> groundAround(b, w.x, w.y, w.x + w.w, w.y + w.h) }
    }.getOrNull()
}

/** [b] in grey, a byte a pixel ([verticalColumns] reads it). */
internal fun greyOf(b: Bitmap): Grey? = runCatching {
    val px = b.readPixels(ImageInfo(b.width, b.height, org.jetbrains.skia.ColorType.GRAY_8, org.jetbrains.skia.ColorAlphaType.OPAQUE), b.width, 0, 0) ?: return null
    Grey(b.width, b.height, px)
}.getOrNull()

/** [b] as a JPEG ([avifJpeg]); null where it can't be made one. */
internal fun jpegOf(b: Bitmap): ByteArray? = runCatching {
    val image = org.jetbrains.skia.Image.makeFromBitmap(b)
    try { image.encodeToData(org.jetbrains.skia.EncodedImageFormat.JPEG, 92)?.bytes } finally { image.close() }
}.getOrNull()
