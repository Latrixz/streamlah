package com.streamlah

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Color
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min

/**
 * Words read off a manga's pages with Google's ML Kit, on the phone (its models inside the app: nothing is sent), and
 * the translation lettered over them with Android's own drawing.
 */
internal object PageWordsAndroid {
    private val readers = HashMap<String, TextRecognizer>()

    /** The reader for a source's language: Korean, Japanese and Chinese each have their own (which read Latin letters too). */
    private fun reader(lang: String?): TextRecognizer {
        val kind = when (lang?.lowercase()?.substringBefore('-')) { "ko" -> "ko"; "ja" -> "ja"; "zh" -> "zh"; else -> "latin" }
        return synchronized(readers) {
            readers.getOrPut(kind) {
                TextRecognition.getClient(when (kind) {
                    "ko" -> KoreanTextRecognizerOptions.Builder().build()
                    "ja" -> JapaneseTextRecognizerOptions.Builder().build()
                    "zh" -> ChineseTextRecognizerOptions.Builder().build()
                    else -> TextRecognizerOptions.DEFAULT_OPTIONS
                })
            }
        }
    }

    private suspend fun TextRecognizer.read(b: Bitmap): Text = suspendCancellableCoroutine { c ->
        process(InputImage.fromBitmap(b, 0)).addOnSuccessListener { c.resume(it) }.addOnFailureListener { c.resumeWithException(it) }
    }

    /**
     * Languages ML Kit can't read, written in letters other than its Latin, Chinese, Japanese and Korean: Arabic's (a
     * Team X reader's pages, Discord 2026-12-15), Cyrillic, Thai, India's, and others. Those are read online ([lensWords]).
     */
    private val unread = setOf(
        "ar", "fa", "ur", "ps", "ku", "he", "yi", "ru", "uk", "bg", "sr", "mk", "be", "kk", "ky", "mn", "tg", "th", "lo", "km", "my",
        "hi", "mr", "ne", "bn", "as", "ta", "te", "kn", "ml", "gu", "pa", "or", "si", "ka", "hy", "el", "am", "bo", "dv",
    )
    fun reads(lang: String?) = lang?.lowercase()?.substringBefore('-')?.substringBefore('_') !in unread

    /** Rows [top] to [bottom] of a page as a JPEG, [most] across at most: a slice sent to Google Lens. */
    @Suppress("DEPRECATION")
    fun jpeg(path: String, top: Int, bottom: Int, most: Int): ByteArray? = runCatching {
        val d = BitmapRegionDecoder.newInstance(path, false) ?: return@runCatching null
        try {
            val b = d.decodeRegion(Rect(0, top, d.width, min(bottom, d.height)), BitmapFactory.Options()) ?: return@runCatching null
            val s = if (b.width <= most) b else Bitmap.createScaledBitmap(b, most, max(1, (b.height.toLong() * most / b.width).toInt()), true).also { if (it !== b) b.recycle() }
            java.io.ByteArrayOutputStream().also { s.compress(Bitmap.CompressFormat.JPEG, 85, it); s.recycle() }.toByteArray()
        } finally { d.recycle() }
    }.getOrNull()

    /** Joined without spaces where the language writes without them. */
    private fun joined(lines: List<String>, lang: String?) = if (lang?.lowercase()?.substringBefore('-') in setOf("ja", "zh")) lines.joinToString("") else lines.joinToString(" ")

    /**
     * A tall webtoon's slice is read a piece at a time (each no taller than one and a half widths, overlapping), so its
     * words aren't shrunk to nothing; a block found twice where the pieces overlap is kept once. Only [rows] where given:
     * a band of a long page ([readBands]).
     */
    @Suppress("DEPRECATION")
    suspend fun words(path: String, lang: String?, rows: IntRange? = null): List<PageWords>? {
        val d = runCatching { BitmapRegionDecoder.newInstance(path, false) }.getOrNull() ?: return null
        try {
            val w = d.width; val h = d.height
            if (w <= 0 || h <= 0) return null
            val step = max(1200, (w * 1.5f).toInt()); val overlap = min(step / 4, 400)
            val reader = reader(lang)
            val out = ArrayList<PageWords>()
            val end = min(h, rows?.let { it.last + 1 } ?: h)
            var top = rows?.first?.coerceIn(0, h) ?: 0
            while (top < end) {
                val bottom = min(end, top + step)
                val piece = d.decodeRegion(Rect(0, top, w, bottom), BitmapFactory.Options()) ?: return null
                val text = try { reader.read(piece) } finally { piece.recycle() }
                for (b in text.textBlocks) {
                    val r = b.boundingBox ?: continue
                    val lines = b.lines.map { it.text.trim() }.filter { it.isNotEmpty() }
                    val said = joined(lines, lang)
                    if (said.count(Char::isLetter) < 1) continue
                    val x = r.left; val y = r.top + top
                    val cx = x + r.width() / 2; val cy = y + r.height() / 2
                    if (out.any { cx in it.x..(it.x + it.w) && cy in it.y..(it.y + it.h) }) continue
                    out += PageWords(x, y, r.width(), r.height(), said, lines.size.coerceAtLeast(1))
                }
                if (bottom >= end) break
                top = bottom - overlap
            }
            return out
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (t: Throwable) { AndroidCrashes.note("translate: the page's words couldn't be read: $t"); return null }
        finally { d.recycle() }
    }

    /** The colour around the words: the commonest of the pixels just outside them (a balloon's white, a box's colour). */
    private fun groundAround(b: Bitmap, r: Rect): Int {
        val pad = max(3, r.height() / 12)
        val o = Rect(max(0, r.left - pad), max(0, r.top - pad), min(b.width - 1, r.right + pad), min(b.height - 1, r.bottom + pad))
        val counts = HashMap<Int, Int>()
        fun take(x: Int, y: Int) { val c = b.getPixel(x, y); val k = ((Color.red(c) shr 4) shl 8) or ((Color.green(c) shr 4) shl 4) or (Color.blue(c) shr 4); counts[k] = (counts[k] ?: 0) + 1 }
        val sx = max(1, o.width() / 40); val sy = max(1, o.height() / 40)
        for (x in o.left..o.right step sx) { take(x, o.top); take(x, o.bottom) }
        for (y in o.top..o.bottom step sy) { take(o.left, y); take(o.right, y) }
        val k = counts.maxByOrNull { it.value }?.key ?: return Color.WHITE
        return Color.rgb(((k shr 8) and 15) * 17, ((k shr 4) and 15) * 17, (k and 15) * 17)
    }

    /** The page in grey (vertical writing found on it), read a row at a time; null where it can't be, or is very large (a long webtoon strip, never written down). */
    fun grey(path: String): Grey? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        if (o.outWidth.toLong() * o.outHeight > 30_000_000L) return null
        val b = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }) ?: return null
        try {
            val w = b.width; val h = b.height
            val px = ByteArray(w * h); val row = IntArray(w)
            for (y in 0 until h) {
                b.getPixels(row, 0, w, 0, y, w, 1)
                for (x in 0 until w) { val c = row[x]; px[y * w + x] = ((Color.red(c) * 30 + Color.green(c) * 59 + Color.blue(c) * 11) / 100).toByte() }
            }
            Grey(w, h, px)
        } finally { b.recycle() }
    }.getOrNull()

    /**
     * The colour around each of [words] ([groundAround]): what the translation is drawn over in. Only the rows they are in
     * are read, at half size, so a long page's band doesn't hold the whole page.
     */
    @Suppress("DEPRECATION")
    fun grounds(path: String, words: List<PageWords>): List<Int>? = runCatching {
        if (words.isEmpty()) return emptyList()
        val d = BitmapRegionDecoder.newInstance(path, false) ?: return null
        try {
            val pad = 64
            val top = max(0, words.minOf { it.y } - pad); val bottom = min(d.height, words.maxOf { it.y + it.h } + pad)
            val b = d.decodeRegion(Rect(0, top, d.width, bottom), BitmapFactory.Options().apply { inSampleSize = 2; inPreferredConfig = Bitmap.Config.RGB_565 }) ?: return null
            try {
                words.map { w -> groundAround(b, Rect(w.x / 2, (w.y - top) / 2, (w.x + w.w) / 2, (w.y + w.h - top) / 2)) }
            } finally { b.recycle() }
        } finally { d.recycle() }
    }.getOrElse { AndroidCrashes.note("translate: the page's colours couldn't be read: $it"); null }
}
