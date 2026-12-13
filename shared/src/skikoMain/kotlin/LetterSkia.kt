package com.streamlah

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Surface
import org.jetbrains.skia.paragraph.Alignment
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.TextStyle
import kotlin.math.max
import kotlin.math.min

private val fonts by lazy { FontCollection().apply { setDefaultFontManager(FontMgr.default) } }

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

/**
 * A page's picture ([pixels]) with each of [words] covered over in the colour around it and what it [said] lettered in
 * its place, centred, as large as fits: as JPEG. Skia's paragraphs shape and turn the words (Arabic from the right) and
 * find letters for any script among the system's fonts.
 */
internal fun letterSkia(pixels: Bitmap, words: List<PageWords>, said: List<String>): ByteArray? = runCatching {
    if (pixels.width.toLong() * pixels.height * 4 > 160_000_000L) return null
    val image = Image.makeFromBitmap(pixels)
    val surface = Surface.makeRasterN32Premul(image.width, image.height)
    val c = surface.canvas
    c.drawImage(image, 0f, 0f)
    val fill = Paint().apply { isAntiAlias = true }
    for ((i, w) in words.withIndex()) {
        val text = said.getOrNull(i)?.takeIf { it.isNotBlank() } ?: continue
        val ground = groundAround(pixels, w.x, w.y, w.x + w.w, w.y + w.h)
        val line = w.h.toFloat() / w.lines.coerceAtLeast(1)
        val pad = line * .25f
        var l = w.x - pad; var t = w.y - pad; var r = w.x + w.w + pad; var b = w.y + w.h + pad
        // Written down the page (tall and narrow): wider room, as translations go across.
        if (b - t > (r - l) * 2f) { val more = (min((b - t) * .5f, (r - l) * 3f) - (r - l)) / 2f; l -= more; r += more }
        l = max(0f, l); t = max(0f, t); r = min(image.width.toFloat(), r); b = min(image.height.toFloat(), b)
        fill.color = ground
        c.drawRRect(RRect.makeLTRB(l, t, r, b, pad), fill)
        val g = ground
        val light = ((g shr 16) and 0xFF) * .3f + ((g shr 8) and 0xFF) * .59f + (g and 0xFF) * .11f > 140
        val ink = if (light) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        val width = max(8f, r - l)
        var size = max(10f, line * .85f)
        while (true) {
            val style = ParagraphStyle().apply { alignment = Alignment.CENTER; textStyle = TextStyle().setFontSize(size).setColor(ink).setFontStyle(FontStyle.BOLD) }
            val p = ParagraphBuilder(style, fonts).addText(text).build()
            p.layout(width)
            // Its longest word whole on a line, not cut in two: smaller rather than "glutto-nous".
            if (p.height <= b - t && p.minIntrinsicWidth <= width || size <= 10f) { p.paint(c, l, t + (b - t - p.height) / 2f); break }
            size = max(10f, size * .9f)
        }
    }
    surface.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG, 90)?.bytes
}.onFailure { println("letterSkia: $it") }.getOrNull()

/** [b] in grey, a byte a pixel ([verticalColumns] reads it). */
internal fun greyOf(b: Bitmap): Grey? = runCatching {
    val px = b.readPixels(ImageInfo(b.width, b.height, org.jetbrains.skia.ColorType.GRAY_8, org.jetbrains.skia.ColorAlphaType.OPAQUE), b.width, 0, 0) ?: return null
    Grey(b.width, b.height, px)
}.getOrNull()
