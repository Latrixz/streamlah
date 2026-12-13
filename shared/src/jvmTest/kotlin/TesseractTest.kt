package com.streamlah

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A manga page's words read by Tesseract, as Windows and Linux read them (here with its parts for a Mac). */
class TesseractTest {
    @Test fun codes() {
        val t = TesseractPageWords(File("/nonexistent")) { null }
        assertEquals(listOf("kor", "eng"), t.codes("ko"))
        assertEquals(listOf("chi_tra", "eng"), t.codes("zh-Hant"))
        assertEquals(listOf("eng"), t.codes("en"))
        assertEquals(listOf("eng"), t.codes(null))
    }

    /** A real page (PAGE, else /tmp/pw-page.img: a webtoon slice in English); its language's data fetched the first time, then kept. */
    @Test fun readsAPage() = runBlocking {
        val page = System.getenv("PAGE") ?: "/tmp/pw-page.img"
        if (!File(page).exists()) { println("no page at $page: skipped"); return@runBlocking }
        val dir = File(System.getProperty("java.io.tmpdir"), "streamlah-tessdata")
        var fetched = 0
        val t = TesseractPageWords(dir) { url ->
            fetched++
            val c = java.net.URI(url).toURL().openConnection() as java.net.HttpURLConnection
            c.instanceFollowRedirects = true
            if (c.responseCode == 200) c.inputStream.readBytes() else null
        }
        assertTrue(t.here)
        val began = System.currentTimeMillis()
        val words = t.words(page, System.getenv("LANG_OF_PAGE") ?: "en")
        println("read in ${System.currentTimeMillis() - began} ms (fetched $fetched): " + words?.joinToString(" | ") { "${it.x},${it.y} ${it.w}x${it.h} ${it.lines}: ${it.text}" })
        assertTrue(words != null && words.isNotEmpty())
        if (System.getenv("PAGE") == null) assertTrue(words.any { "HEAD ON" in it.text.uppercase() })
    }
}
