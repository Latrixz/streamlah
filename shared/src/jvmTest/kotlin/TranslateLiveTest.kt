package com.streamlah

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertNotNull

/** A real page translated on a Mac (Vision, Google), a band at a time, then into another language from its kept words: PAGE=picture LANG_FROM=ko TO=ar PAGEWORDS_DIR=folder of pagewords. Skipped otherwise. */
class TranslateLiveTest {
    @Test fun page() = runBlocking<Unit> {
        val page = System.getenv("PAGE") ?: return@runBlocking
        val to = System.getenv("TO") ?: "ar"; val from = System.getenv("LANG_FROM") ?: "ko"
        System.setProperty("streamlah.native", System.getenv("PAGEWORDS_DIR") ?: "desktopApp/build/vision")
        val p = DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.GlobalScope)
        java.io.File(wordsFile(page, from, false)).delete(); java.io.File(saidFile(page, from, to, false)).delete()
        // Each step on its own, to tell which one fails.
        val words = p.pageWords(page, from); println("words: ${words?.size} ${words?.take(3)?.map { it.text }}")
        val said = words?.let { translateAll(p, it.map { w -> w.text }, to, from) }; println("said: ${said?.take(3)}")
        if (words != null) println("grounds: ${p.pageGrounds(page, words)?.take(3)?.map { Integer.toHexString(it) }}")
        var bands = 0
        val began = System.currentTimeMillis()
        val out = translatePage(p, page, to, from) { if (bands++ == 0) println("first band shown in ${System.currentTimeMillis() - began} ms") }
        println("translated in ${System.currentTimeMillis() - began} ms, $bands bands: ${out?.blocks?.size} blocks, ${out?.said?.take(3)}")
        assertNotNull(out)
        // Again, into another language: its words are kept, only asked what they say.
        val again = System.currentTimeMillis()
        val other = translatePage(p, page, if (to == "ms") "fr" else "ms", from)
        println("another language in ${System.currentTimeMillis() - again} ms: ${other?.said?.take(3)}")
        assertNotNull(other)
    }

    /** A real site's words (WORDS' JSON) translated as the Browser does, in its pieces: SITEWORDS=file TO=en. Skipped otherwise. */
    @Test fun siteWords() = runBlocking<Unit> {
        val file = System.getenv("SITEWORDS") ?: return@runBlocking
        val p = DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.GlobalScope)
        val texts = (kotlinx.serialization.json.Json.parseToJsonElement(java.io.File(file).readText()) as kotlinx.serialization.json.JsonArray).map { (it as kotlinx.serialization.json.JsonPrimitive).content }
        var at = 0
        while (at < texts.size) {
            val piece = texts.subList(at, minOf(texts.size, at + if (at == 0) 40 else 160))
            val t0 = System.currentTimeMillis()
            val out = translateAll(p, piece, System.getenv("TO") ?: "en")
            val same = out?.indices?.count { out[it] == piece[it].replace('\n', ' ').trim() }
            println("piece at $at (${piece.size}): ${System.currentTimeMillis() - t0} ms, ${out?.size} back, $same unchanged: ${out?.take(6)}")
            at += piece.size
        }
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
