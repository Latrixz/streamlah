package com.streamlah

import kotlin.random.Random

/**
 * A manga page's words read online by Google Lens, as Chrome's own "Search with Google Lens" asks it: for a language
 * this device can't read (Android's ML Kit reads Latin letters, Chinese, Japanese and Korean only: not Arabic, as a
 * Team X reader found on Discord, 2026-12-15, nor Russian, Thai or Hindi). Free and without an account, as Google
 * Translate's address is, and as unofficial: Google may change it. The page's picture is sent, a slice at a time, as
 * Lens shrinks one larger than 1.5 million pixels. Asked only where the person chose it ([Prefs.pagesOnline]).
 */
private const val LENS = "https://lensfrontend-pa.googleapis.com/v1/crupload"
/** Chrome's own key for Lens, written in Chromium's source for anyone to read: not one of the owner's. */
private const val LENS_KEY = "AIzaSyDr2UxVnv_U85AbhhY8XSHSIavUW0DC-sY"
private val LENS_HEADERS = mapOf(
    "Content-Type" to "application/x-protobuf", "X-Goog-Api-Key" to LENS_KEY,
    "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
)
/** The most pixels a slice sent has: Lens shrinks one past 1.5 million, and small words with it. */
private const val LENS_AREA = 1_400_000
/** The widest a slice is sent: a wider page is sent narrower, as Lens would make it. */
internal const val LENS_WIDTH = 1600

/** Lens's question and answer are protocol buffers: written by hand, as the few fields it needs are few. */
internal class ProtoOut {
    private var b = ByteArray(256); private var n = 0
    private fun room(more: Int) { if (n + more > b.size) b = b.copyOf(maxOf(b.size * 2, n + more)) }
    private fun varint(v: Long) { var x = v; room(10); while (x and 0x7FL.inv() != 0L) { b[n++] = ((x and 0x7F) or 0x80).toByte(); x = x ushr 7 }; b[n++] = x.toByte() }
    fun number(field: Int, v: Long) { varint((field shl 3).toLong()); varint(v) }
    fun bytes(field: Int, v: ByteArray) { varint(((field shl 3) or 2).toLong()); varint(v.size.toLong()); room(v.size); v.copyInto(b, n); n += v.size }
    fun text(field: Int, v: String) = bytes(field, v.encodeToByteArray())
    fun message(field: Int, f: ProtoOut.() -> Unit) = bytes(field, ProtoOut().apply(f).done())
    fun done() = b.copyOf(n)
}

/** A message's fields in turn: a number's as a Long, a message's, text's or bytes' as a ByteArray, a float's as a Float. */
internal fun protoFields(b: ByteArray): List<Pair<Int, Any>> {
    val out = ArrayList<Pair<Int, Any>>(); var i = 0
    fun varint(): Long { var r = 0L; var s = 0; while (true) { val x = b[i++].toInt() and 0xFF; r = r or ((x and 0x7F).toLong() shl s); if (x < 0x80) return r; s += 7 } }
    while (i < b.size) {
        val key = varint(); val f = (key ushr 3).toInt()
        when ((key and 7).toInt()) {
            0 -> out += f to varint()
            1 -> { out += f to b.copyOfRange(i, i + 8); i += 8 }
            2 -> { val len = varint().toInt(); out += f to b.copyOfRange(i, i + len); i += len }
            5 -> { var bits = 0; for (k in 0 until 4) bits = bits or ((b[i + k].toInt() and 0xFF) shl (8 * k)); out += f to Float.fromBits(bits); i += 4 }
            else -> error("wire type ${key and 7}")
        }
    }
    return out
}
private fun List<Pair<Int, Any>>.all(f: Int) = filter { it.first == f }.mapNotNull { it.second as? ByteArray }
private fun List<Pair<Int, Any>>.sub(f: Int) = all(f).lastOrNull()?.let(::protoFields)
private fun List<Pair<Int, Any>>.str(f: Int) = all(f).lastOrNull()?.decodeToString().orEmpty()
private fun List<Pair<Int, Any>>.float(f: Int) = (lastOrNull { it.first == f }?.second as? Float) ?: 0f

/**
 * Lens's question for a picture ([jpeg], [w] by [h]): its words, as Chrome's Lens overlay asks (LensOverlayServerRequest:
 * an objects request, from the web's Chromium, its filter the automatic one). [uuid] tells one question from another.
 */
internal fun lensRequest(jpeg: ByteArray, w: Int, h: Int, uuid: Long, usec: Long) = ProtoOut().apply {
    message(1) {                                                   // objects_request
        message(1) {                                               // request_context
            message(3) { number(1, uuid); number(2, 1); number(3, 1); number(7, usec) }   // request_id
            message(4) {                                           // client_context
                number(1, 3); number(2, 4)                         // PLATFORM_WEB, SURFACE_CHROMIUM
                message(4) { text(2, "US"); text(3, "America/New_York") }                // locale_context
                message(17) { message(1) { number(1, 7) } }        // client_filters: AUTO_FILTER
                message(20) { number(2, 14) }                      // rendering_context: RENDERING_ENV_LENS_OVERLAY
            }
        }
        message(3) { message(1) { bytes(1, jpeg) }; message(3) { number(1, w.toLong()); number(2, h.toLong()) } }   // image_data
    }
}.done()

/** A block of words Lens found (a paragraph: a balloon's), where it is as parts of the picture (0 to 1) from its middle, and its lines. */
internal class LensBlock(val cx: Float, val cy: Float, val w: Float, val h: Float, val lines: List<String>)

/** Lens's answer read: its blocks of words, none where it found none; null where it is no answer (an error). */
internal fun lensBlocks(answer: ByteArray): List<LensBlock>? {
    val objects = protoFields(answer).sub(2) ?: return null                         // objects_response
    val layout = objects.sub(3)?.sub(1) ?: return emptyList()                        // text, text_layout
    return layout.all(1).mapNotNull { p ->                                           // paragraphs
        val para = protoFields(p)
        val lines = para.all(2).map { l -> protoFields(l).all(1).joinToString("") { w -> protoFields(w).let { it.str(2) + it.str(3) } }.trim() }.filter { it.isNotEmpty() }
        val box = para.sub(3)?.sub(1) ?: return@mapNotNull null                     // geometry, bounding_box
        if (lines.isEmpty()) null else LensBlock(box.float(1), box.float(2), box.float(3), box.float(4), lines)
    }
}

/** How a page [w] by [h] is sent ([rows] of it only, where given): rows in slices of no more than [LENS_AREA] as sent ([LENS_WIDTH] across at most), overlapping. */
internal fun lensSlices(w: Int, h: Int, rows: IntRange? = null): List<IntRange> {
    if (w <= 0 || h <= 0) return emptyList()
    val across = minOf(w, LENS_WIDTH); val k = across.toDouble() / w
    val step = (LENS_AREA / (across * k)).toInt().coerceAtLeast(200)
    val overlap = minOf(step / 4, 400)
    val end = minOf(h, rows?.let { it.last + 1 } ?: h)
    val out = ArrayList<IntRange>(); var top = rows?.first?.coerceIn(0, h) ?: 0
    if (top >= end) return out
    while (true) { val bottom = minOf(end, top + step); out += top until bottom; if (bottom >= end) break; top = bottom - overlap }
    return out
}

/**
 * The words on the picture at [path], read by Google Lens, a slice at a time, as [PageWords] where they are on the
 * whole page; [lang] the source's ("ja": lines joined without spaces). Null where it couldn't be read (no connection,
 * Lens turned it away, or this device can't send it).
 */
suspend fun lensWords(platform: Platform, path: String, lang: String?, rows: IntRange? = null): List<PageWords>? {
    val (w, h) = pageDims(path) ?: return null
    val across = minOf(w, LENS_WIDTH)
    val joined = if (lang?.lowercase()?.substringBefore('-') in setOf("ja", "zh")) "" else " "
    val out = ArrayList<PageWords>()
    for (slice in lensSlices(w, h, rows)) {
        val top = slice.first; val tall = slice.last + 1 - top
        val jpeg = platform.pageJpeg(path, top, slice.last + 1, across) ?: return null
        val sent = maxOf(1, (tall.toLong() * across / w).toInt())
        val answer = try { platform.sendBytes(LENS, LENS_HEADERS, lensRequest(jpeg, across, sent, Random.nextLong() ushr 1, platform.now() * 1000)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null } ?: return null
        if (!answer.ok) { platform.note("lens: Google said ${answer.code} ${answer.text.take(200)}"); return null }
        val blocks = runCatching { lensBlocks(answer.bytes) }.getOrNull() ?: run { platform.note("lens: an answer that can't be read"); return null }
        for (b in blocks) {
            val x = ((b.cx - b.w / 2) * w).toInt().coerceIn(0, w - 1); val y = top + ((b.cy - b.h / 2) * tall).toInt().coerceIn(0, tall - 1)
            val bw = (b.w * w).toInt().coerceIn(1, w - x); val bh = (b.h * tall).toInt().coerceIn(1, h - y)
            val said = b.lines.joinToString(joined)
            // A speck of the drawing taken for a letter: too small to be words.
            if (said.count(Char::isLetter) < 1 || bw < 12 || bh < 12) continue
            val found = PageWords(x, y, bw, bh, said, b.lines.size)
            // Found twice where the slices overlap, once cut off by a slice's end: the larger kept.
            val twice = out.indexOfFirst { overlapping(it, found) }
            if (twice < 0) out += found else if (bw * bh > out[twice].w * out[twice].h) out[twice] = found
        }
    }
    return out
}

/** Two blocks mostly one over the other: half the smaller's area in both. */
internal fun overlapping(a: PageWords, b: PageWords): Boolean {
    val w = minOf(a.x + a.w, b.x + b.w) - maxOf(a.x, b.x); val h = minOf(a.y + a.h, b.y + b.h) - maxOf(a.y, b.y)
    return w > 0 && h > 0 && w.toLong() * h * 2 >= minOf(a.w.toLong() * a.h, b.w.toLong() * b.h)
}
