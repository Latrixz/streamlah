package com.streamlah

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A manga page translated as the owner asked it be faster (2026-12-16): a long page read a band at a time from its top, each
 * band shown as it is translated; its words kept, so another language asks only what they say; a page seen before shown at once.
 */
class PageTranslateTest {
    /** Balloons on a page, as a reader finds them in [rows]: one cut off by the rows' end is found cut off, as a real one is. */
    private fun reading(balloons: List<PageWords>, asked: MutableList<IntRange?>): suspend (IntRange?) -> List<PageWords>? = { rows ->
        asked += rows
        balloons.mapNotNull { b ->
            if (rows == null) return@mapNotNull b
            val top = maxOf(b.y, rows.first); val bottom = minOf(b.y + b.h, rows.last + 1)
            if (bottom <= top) null else PageWords(b.x, top, b.w, bottom - top, b.text + if (bottom - top < b.h) " (cut)" else "", b.lines)
        }
    }

    @Test fun longPageInBandsFromItsTop() = runBlocking<Unit> {
        val w = 690; val band = bandOf(w)
        val balloons = listOf(PageWords(100, 100, 200, 120, "top", 2), PageWords(300, band - 250, 200, 180, "across the edge", 3),
            PageWords(100, band + 900, 200, 120, "second", 2), PageWords(100, 11_500, 200, 120, "last", 2))
        val asked = mutableListOf<IntRange?>(); val shown = mutableListOf<List<String>>()
        val all = assertNotNull(readBands(w, 12_000, false, reading(balloons, asked)) { shown += it.map { b -> b.text } })
        // Each once, whole: the one at a band's bottom left for the next band, which starts above it.
        assertEquals(listOf("top", "across the edge", "second", "last"), all.map { it.text })
        assertEquals(listOf("top"), shown.first())
        assertTrue(asked.size >= 3 && asked.all { it != null }, "read in bands: $asked")
        assertEquals(0, asked.first()!!.first)
        assertTrue(asked.zipWithNext().all { (a, b) -> b!!.first > a!!.first && b.first < a.last }, "each band starts below the last, overlapping it: $asked")
    }

    @Test fun ordinaryPageAtOnce() = runBlocking<Unit> {
        val asked = mutableListOf<IntRange?>()
        val all = readBands(900, 1300, false, reading(listOf(PageWords(10, 10, 100, 40, "hi", 1)), asked)) {}
        assertEquals(listOf<IntRange?>(null), asked); assertEquals(1, all?.size)
        // Written down the page (Japanese): read whole however long, its columns found on the whole page.
        asked.clear(); readBands(690, 12_000, true, reading(emptyList(), asked)) {}
        assertEquals(listOf<IntRange?>(null), asked)
    }

    private fun line(y: Int, text: String, x: Int = 100, w: Int = 200, h: Int = 25) = PageLine(x.toDouble(), y.toDouble(), w.toDouble(), h.toDouble(), text)

    /** A line a piece's end cut through, read as other words ("IN DIDNT I ACT"), gives way to the whole one; kept where no other piece read it. */
    @Test fun cutLinesGiveWay() {
        val read = PieceLines(800, 5000)
        read.add(line(1175, "IN DIDNT I ACT"), 0, 1200); read.add(line(600, "HELLO"), 0, 1200)
        read.add(line(1172, "WHY DIDN'T WE", h = 30), 900, 2100); read.add(line(2080, "WHAT IF", h = 20), 900, 2100)
        assertEquals(listOf("HELLO", "WHY DIDN'T WE", "WHAT IF"), read.all().map { it.text })
        // At the page's own ends nothing is cut.
        val short = PieceLines(800, 1000); short.add(line(0, "TOP"), 0, 1000); short.add(line(975, "END"), 0, 1000)
        assertEquals(listOf("TOP", "END"), short.all().map { it.text })
    }

    /** A balloon set wide is one; two balloons are two. */
    @Test fun wideSetBalloonIsOne() {
        assertEquals(listOf("YOU CAME ALL THIS WAY WITHOUT"), pageBlocks(listOf(line(100, "YOU CAME ALL"), line(151, "THIS WAY WITHOUT")), true).map { it.text })
        assertEquals(2, pageBlocks(listOf(line(100, "SIR!"), line(160, "RUN!")), true).size)
        assertEquals(2, pageBlocks(listOf(line(100, "SIR!"), line(151, "RUN AWAY", x = 180)), true).size)
    }

    /** Chinese down the page (as ML Kit reads a page of One-Punch Man): its columns one balloon, from the right; another balloon apart; a line across as it was. */
    @Test fun columnsFromTheRight() {
        fun col(x: Int, y: Int, w: Int, h: Int, t: String) = PageLine(x.toDouble(), y.toDouble(), w.toDouble(), h.toDouble(), t)
        val got = pageBlocks(listOf(col(870, 441, 69, 388, "隻螃蟹怪物做"), col(955, 451, 63, 383, "你是不是對那"), col(792, 452, 70, 251, "了什麼?"),
            col(1700, 250, 62, 302, "喂,小鬼,"), col(100, 60, 640, 56, "一拳超人")), false)
        assertEquals(listOf("一拳超人", "喂,小鬼,", "你是不是對那隻螃蟹怪物做了什麼?"), got.map { it.text })
        assertEquals(3, got.last().lines); assertEquals(792 to 441, got.last().x to got.last().y)
    }

    @Test fun brokenWordsWhole() {
        assertEquals("I CAN'T BELIEVE HE DEFEATED THE GUARDIAN", joinedLines(listOf("I CAN'T BE-", "LIEVE HE DE-", "FEATED THE GUARD-", "IAN")))
        assertEquals("SELF-CONTROL", joinedLines(listOf("SELF-", "CONTROL")))
        assertEquals("WHAT THE- HE'S HERE", joinedLines(listOf("WHAT THE-", "HE'S HERE")))
        assertEquals("They're- they're pretty good", joinedLines(listOf("They're-", "they're pretty good")))
        assertEquals("W- WHAT?", joinedLines(listOf("W-", "WHAT?"))); assertEquals("GROWL-- HUH?", joinedLines(listOf("GROWL--", "HUH?")))
    }

    @Test fun capitalsCalmed() {
        assertEquals("Get out of my way! I can't, I'm late...", calmed("GET OUT OF MY WAY! I CAN'T, I'M LATE...", "en"))
        assertEquals("The TV and HP of S1109", calmed("THE TV AND HP OF S1109", "en"))
        assertEquals("¿Qué haces?", calmed("¿QUÉ HACES?", "es")); assertEquals("Işık geldi", calmed("IŞIK GELDİ", "tr"))
        for (t in listOf("Hello, AJ.", "안녕 OK", "なに", "I", "Kaiden SAID so")) assertEquals(t, calmed(t, null))
    }

    @Test fun drawnSoundsLeft() {
        assertTrue(drawnSound(PageWords(0, 4, 680, 813, "CLASH", 1), 690))
        assertTrue(!drawnSound(PageWords(0, 4, 300, 60, "SIR!", 1), 690) && !drawnSound(PageWords(0, 4, 300, 400, "NO WAY", 3), 690))
        assertTrue(!drawnSound(PageWords(0, 4, 54, 800, "你想死喔", 1), 690))
    }

    /** Read by an earlier way: read again; with no connection, as it was kept. */
    @Test fun earlierReadingDoneAgain() = runBlocking<Unit> {
        val file = page()
        File(wordsFile(file, "en", false)).writeText("""{"w":600,"h":900,"blocks":[{"x":1,"y":1,"w":50,"h":20,"text":"OLD","lines":1,"ground":-1}]}""")
        File(saidFile(file, "en", "fr", false, 0)).writeText("""["vieux"]""")
        val shouting = Shouting(listOf(PageWords(10, 10, 200, 60, "RUN AWAY!", 1)))
        val offline = object : Platform by shouting { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = Answer(0, ByteArray(0)) }
        assertEquals(listOf("vieux"), translatePage(offline, file, "fr", "en")?.said)
        val t = assertNotNull(translatePage(shouting, file, "fr", "en"))
        assertEquals(listOf("RUN AWAY!"), t.blocks.map { it.text }); assertEquals(listOf("fr:RUN AWAY!"), t.said)
        val read = shouting.read; translatePage(shouting, file, "fr", "en"); assertEquals(read, shouting.read, "kept now")
        listOf(wordsFile(file, "en", false), saidFile(file, "en", "fr", false), saidFile(file, "en", "fr", false, 0)).forEach { File(it).delete() }
    }

    /** What upper-cases what it is asked, and reads [words] off any page (counting how often): a translator and a reader to watch. */
    private class Shouting(val words: List<PageWords>) : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), kotlinx.coroutines.GlobalScope) {
        var read = 0; var asked = 0
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            asked++
            val qs = body!!.split('&').map { java.net.URLDecoder.decode(it.removePrefix("q="), "UTF-8") }
            return Answer(200, qs.joinToString(",", "[", "]") { "\"${if ("tl=fr" in url) "fr:" else ""}${it.uppercase()}\"" }.encodeToByteArray())
        }
        override suspend fun pageWords(path: String, lang: String?, rows: IntRange?): List<PageWords> { read++; return words }
        override suspend fun pageGrounds(path: String, words: List<PageWords>) = words.map { 0xFF336699.toInt() }
    }

    private fun page(): String = File.createTempFile("page", ".png").apply {
        deleteOnExit()
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(600, 900, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", this)
    }.path

    @Test fun wordsKeptForAnotherLanguage() = runBlocking<Unit> {
        val file = page()
        val p = Shouting(listOf(PageWords(10, 10, 200, 60, "what happened?", 1), PageWords(10, 300, 200, 60, "run!", 1)))
        val ar = assertNotNull(translatePage(p, file, "ar", "en"))
        assertEquals(listOf("WHAT HAPPENED?", "RUN!"), ar.said); assertEquals(600 to 900, ar.iw to ar.ih)
        assertEquals(0xFF336699.toInt(), ar.blocks[0].ground)
        assertEquals(1, p.read)
        // Another language: the words as they were kept, only what they say asked for.
        val fr = assertNotNull(translatePage(p, file, "fr", "en"))
        assertEquals(listOf("fr:WHAT HAPPENED?", "fr:RUN!"), fr.said); assertEquals(1, p.read)
        // The first again: nothing read, nothing asked, shown at once.
        val asked = p.asked; var shown = 0
        assertEquals(ar.said, translatePage(p, file, "ar", "en") { shown++ }?.said)
        assertEquals(1, p.read); assertEquals(asked, p.asked); assertEquals(1, shown)
        File(wordsFile(file, "en", false)).delete()
    }

    /** Words read roughly (a Mac's quick reading, its careful one failing) are shown, not kept: read again next time. */
    @Test fun roughWordsNotKept() = runBlocking<Unit> {
        val file = page()
        val p = Shouting(listOf(PageWords(10, 10, 200, 60, "hm?", 1, sure = false)))
        assertEquals(true, translatePage(p, file, "ms", "en")?.rough, "said rough: the reader reads it again once it can carefully")
        assertEquals(listOf("HM?"), translatePage(p, file, "ms", "en")?.said)
        assertEquals(2, p.read)
        // Read carefully the next time: kept, and not rough.
        val q = Shouting(listOf(PageWords(10, 10, 200, 60, "hmm?", 1)))
        assertEquals(false, translatePage(q, file, "ms", "en")?.rough)
        assertEquals(listOf("HMM?"), translatePage(q, file, "ms", "en")?.said)
        assertEquals(1, q.read)
    }

    /** A page with no words: nothing drawn over it, and not read again. */
    @Test fun noWords() = runBlocking<Unit> {
        val file = page()
        val p = Shouting(emptyList())
        assertEquals(0, translatePage(p, file, "ms", "en")?.blocks?.size)
        assertEquals(0, translatePage(p, file, "th", "en")?.blocks?.size)
        assertEquals(1, p.read); assertEquals(0, p.asked)
    }

    /**
     * An AVIF page (Atsumaru's, Witch Hat Atelier's: Discord, it alone wasn't translated): read off a JPEG of it as large as it,
     * as no reader of words here takes AVIF; its words kept beside the page itself, and the JPEG made once.
     */
    @Test fun avifPageReadAsJpeg() = runBlocking<Unit> {
        val avif = PageTranslateTest::class.java.getResource("/moving/still.avif")!!.readBytes()
        val file = File.createTempFile("page", ".img").apply { deleteOnExit(); writeBytes(avif) }.path
        val paths = mutableListOf<String>()
        val p = object : Platform by Shouting(listOf(PageWords(4, 4, 40, 20, "hello", 1))) {
            override suspend fun pageWords(path: String, lang: String?, rows: IntRange?): List<PageWords> { paths += path; return listOf(PageWords(4, 4, 40, 20, "hello", 1)) }
            override suspend fun pageGrounds(path: String, words: List<PageWords>): List<Int> { paths += path; return words.map { -1 } }
        }
        val t = assertNotNull(translatePage(p, file, "fr", "en"))
        assertEquals(64 to 96, t.iw to t.ih); assertEquals(listOf("fr:HELLO"), t.said)
        assertTrue(paths.isNotEmpty() && paths.all { it.endsWith(".jpg") && it != file }, "read off its JPEG: $paths")
        assertEquals(64 to 96, pageDims(paths.first()))
        assertTrue(File(wordsFile(file, "en", false)).exists(), "its words kept beside the page itself")
        assertEquals(paths.first(), readablePage(p, file))
        File(wordsFile(file, "en", false)).delete(); File(paths.first()).delete()
    }
}
