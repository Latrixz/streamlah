package com.streamlah

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Google Lens reads a page online ([lensWords]): its question as Chrome asks it, its answer read, a long page in slices. */
class LensTest {
    @Test fun answerRead() {
        // Written by hand, as Lens answers: Arabic balloons, the second of two lines.
        val bytes = lensAnswer(listOf(
            listOf(listOf("لقد", "كنت", "مركزا"), listOf("و", "نسيت")) to floatArrayOf(.3f, .5f, .4f, .1f),
            listOf(listOf("ارتطام!")) to floatArrayOf(.7f, .2f, .2f, .05f),
        ))
        val blocks = assertNotNull(lensBlocks(bytes))
        assertEquals(2, blocks.size)
        assertEquals(listOf("لقد كنت مركزا", "و نسيت"), blocks[0].lines)
        assertEquals(.3f, blocks[0].cx); assertEquals(.1f, blocks[0].h)
        assertEquals(listOf("ارتطام!"), blocks[1].lines)
        // No words on it: none; an error alone: no answer.
        assertEquals(emptyList(), lensBlocks(ProtoOut().apply { message(2) {} }.done())!!.map { it.lines })
        assertEquals(null, lensBlocks(ProtoOut().apply { message(1) { number(1, 3) } }.done()))
    }

    @Test fun questionAsChromeAsks() {
        val q = protoFields(lensRequest(byteArrayOf(1, 2, 3), 750, 1866, 42, 7))
        val objects = protoFields(q.single { it.first == 1 }.second as ByteArray)
        val context = protoFields(objects.single { it.first == 1 }.second as ByteArray)
        val id = protoFields(context.single { it.first == 3 }.second as ByteArray)
        assertEquals(42L, id.single { it.first == 1 }.second)
        val client = protoFields(context.single { it.first == 4 }.second as ByteArray)
        assertEquals(3L, client.single { it.first == 1 }.second); assertEquals(4L, client.single { it.first == 2 }.second)
        val image = protoFields(objects.single { it.first == 3 }.second as ByteArray)
        val meta = protoFields(image.single { it.first == 3 }.second as ByteArray)
        assertEquals(750L, meta.single { it.first == 1 }.second); assertEquals(1866L, meta.single { it.first == 2 }.second)
        val payload = protoFields(image.single { it.first == 1 }.second as ByteArray)
        assertTrue((payload.single { it.first == 1 }.second as ByteArray).contentEquals(byteArrayOf(1, 2, 3)))
    }

    /** Team X's 750 by 11287 page: slices of no more than 1.4 million pixels, overlapping, every row in one. */
    @Test fun slices() {
        val s = lensSlices(750, 11_287)
        assertTrue(s.all { it.last + 1 - it.first <= 1_400_000 / 750 }, "$s")
        assertEquals(0, s.first().first); assertEquals(11_286, s.last().last)
        s.zipWithNext().forEach { (a, b) -> assertTrue(b.first <= a.last && b.first > a.first) }
        // Wider than Lens takes: sent 1600 across, so each slice of the page is taller than 1.4 million over its width.
        assertTrue(lensSlices(3200, 3000).first().let { it.last + 1 - it.first } > 1_400_000 / 3200)
        assertEquals(listOf(0 until 500), lensSlices(400, 500))
    }

    /** A balloon found in two slices, once cut off by a slice's end: one over the other, the larger kept by [lensWords]. */
    @Test fun foundTwice() {
        val half = PageWords(52, 3310, 174, 21, "ملعب كرة السلة", 1); val whole = PageWords(1, 3311, 275, 61, "ملعب كرة السلة بمدرسة تشينغ تاي الثانوية", 2)
        assertTrue(overlapping(half, whole)); assertTrue(overlapping(whole, half))
        assertTrue(!overlapping(whole, PageWords(172, 3518, 167, 70, "جلجلة", 1)))
    }

    /** Team X's Arabic, read in Arabic: nothing to translate. A traditional Chinese source into simplified Chinese still is. */
    @Test fun alreadyInIt() {
        assertTrue(sameLanguage("ar", "ar")); assertTrue(sameLanguage("zh", "zh")); assertTrue(sameLanguage("zh-hant", "zh-Hant")); assertTrue(sameLanguage("pt-BR", "pt"))
        assertTrue(!sameLanguage("zh-hant", "zh")); assertTrue(!sameLanguage("en", "ar")); assertTrue(!sameLanguage("all", "en")); assertTrue(!sameLanguage(null, "ar"))
    }

    /** Live: LENS=<a page> (LENS_LANG=ar) reads it with Google Lens, as the reader would. */
    @Test fun live() = runBlocking<Unit> {
        val page = System.getenv("LENS") ?: return@runBlocking
        val dir = File("/tmp/sl-lens").apply { mkdirs() }
        val p = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        val t = System.currentTimeMillis()
        val words = assertNotNull(lensWords(p, page, System.getenv("LENS_LANG")))
        println("LENS ${words.size} blocks in ${System.currentTimeMillis() - t} ms")
        for (w in words) println("LENS ${w.x},${w.y} ${w.w}x${w.h} (${w.lines}) ${w.text}")
        assertTrue(words.isNotEmpty())
    }
}

/** Lens's answer, written as it is sent: each paragraph's lines of words and its box (middle across, down, width, height). */
internal fun lensAnswer(paras: List<Pair<List<List<String>>, FloatArray>>): ByteArray {
    fun box(v: FloatArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for ((k, f) in v.withIndex()) { out.write(((k + 1) shl 3) or 5); val bits = f.toRawBits(); for (i in 0 until 4) out.write(bits ushr (8 * i) and 0xFF) }
        return out.toByteArray()
    }
    return ProtoOut().apply {
        message(2) { message(3) { message(1) {
            for ((lines, b) in paras) message(1) {
                for (words in lines) message(2) { for ((i, w) in words.withIndex()) message(1) { text(2, w); if (i < words.size - 1) text(3, " ") } }
                message(3) { bytes(1, box(b)) }
            }
        }; text(2, "ar") } }
    }.done()
}
