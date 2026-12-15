package com.streamlah

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
     * words aren't shrunk to nothing; a block found twice where the pieces overlap is kept once.
     */
    @Suppress("DEPRECATION")
    suspend fun words(path: String, lang: String?): List<PageWords>? {
        val d = runCatching { BitmapRegionDecoder.newInstance(path, false) }.getOrNull() ?: return null
        try {
            val w = d.width; val h = d.height
            if (w <= 0 || h <= 0) return null
            val step = max(1200, (w * 1.5f).toInt()); val overlap = min(step / 4, 400)
            val reader = reader(lang)
            val out = ArrayList<PageWords>()
            var top = 0
            while (top < h) {
                val bottom = min(h, top + step)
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
                if (bottom >= h) break
                top = bottom - overlap
            }
            return out
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { return null }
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

    fun letter(path: String, out: String, words: List<PageWords>, said: List<String>): Boolean = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        // Too large to hold whole (some 100 MB): left as it is.
        if (o.outWidth <= 0 || o.outHeight <= 0 || o.outWidth.toLong() * o.outHeight * 4 > 120_000_000L) return false
        val b = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inMutable = true; inPreferredConfig = Bitmap.Config.ARGB_8888 }) ?: return false
        val c = Canvas(b)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        for ((i, wd) in words.withIndex()) {
            val text = said.getOrNull(i)?.takeIf { it.isNotBlank() } ?: continue
            val r = Rect(wd.x, wd.y, wd.x + wd.w, wd.y + wd.h)
            val ground = groundAround(b, r)
            // Room for it: the words' own, a little more; tall and narrow (written down the page), wider.
            val line = wd.h.toFloat() / wd.lines
            val pad = line * .25f
            var room = RectF(r.left - pad, r.top - pad, r.right + pad, r.bottom + pad)
            if (room.height() > room.width() * 2f) { val more = (min(room.height() * .5f, room.width() * 3f) - room.width()) / 2f; room = RectF(room.left - more, room.top, room.right + more, room.bottom) }
            room.intersect(0f, 0f, b.width.toFloat(), b.height.toFloat())
            fill.color = ground
            c.drawRoundRect(room, pad, pad, fill)
            val light = Color.red(ground) * .3f + Color.green(ground) * .59f + Color.blue(ground) * .11f > 140
            ink.color = if (light) Color.BLACK else Color.WHITE
            // The largest size it fits at, from a little under the original's line down.
            val width = max(8, room.width().roundToInt())
            var size = max(10f, line * .85f)
            var layout: StaticLayout
            while (true) {
                ink.textSize = size
                layout = StaticLayout.Builder.obtain(text, 0, text.length, ink, width).setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1f).setIncludePad(false).build()
                // Its longest word whole on a line, not cut in two: smaller rather than "glutto-nous".
                val longest = text.split(' ').maxOf { Layout.getDesiredWidth(it, ink) }
                if (layout.height <= room.height() && longest <= width || size <= 10f) break
                size = max(10f, size * .9f)
            }
            c.save()
            c.translate(room.left, room.top + (room.height() - layout.height) / 2f)
            layout.draw(c)
            c.restore()
        }
        val f = File(out); val part = File("$out.part")
        part.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        b.recycle()
        part.renameTo(f)
    }.getOrDefault(false)
}
