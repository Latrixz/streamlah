package com.streamlah

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertNotNull

/** A real page translated on a Mac (Vision, Google, Skia): PAGE=picture LANG_FROM=ko TO=ar PAGEWORDS_DIR=folder of pagewords. Skipped otherwise. */
class TranslateLiveTest {
    @Test fun page() = runBlocking<Unit> {
        val page = System.getenv("PAGE") ?: return@runBlocking
        val to = System.getenv("TO") ?: "ar"; val from = System.getenv("LANG_FROM") ?: "ko"
        System.setProperty("streamlah.native", System.getenv("PAGEWORDS_DIR") ?: "desktopApp/build/vision")
        val p = DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.GlobalScope)
        java.io.File(translatedFile(page, to)).delete()
        // Each step on its own, to tell which one fails.
        val words = p.pageWords(page, from); println("words: ${words?.size} ${words?.take(3)?.map { it.text }}")
        val said = words?.let { translateAll(p, it.map { w -> w.text }, to, from) }; println("said: ${said?.take(3)}")
        if (words != null && said != null) println("lettered: ${java.io.File(page).readBytes().let { b -> (pagePixels(b) ?: ApplePictures.read(b, null, null))?.let { letterSkia(it, words, said)?.size } }}")
        val out = translatePage(p, page, to, from)
        println("translated: $out")
        assertNotNull(out)
    }

    /** A real subtitle file translated: SUBS=file TO=ms. Skipped otherwise. */
    @Test fun subtitles() = runBlocking<Unit> {
        val file = System.getenv("SUBS") ?: return@runBlocking
        val p = DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.GlobalScope)
        val t0 = System.currentTimeMillis()
        val out = translateSubtitles(p, java.io.File(file).readText(), System.getenv("TO") ?: "ms")
        println("subtitles: ${System.currentTimeMillis() - t0} ms, ${out?.length} chars\n${out?.take(600)}")
        System.getenv("OUT")?.let { java.io.File(it).writeText(out.orEmpty()) }
        assertNotNull(out)
    }
}
