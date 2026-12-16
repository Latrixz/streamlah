@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.streamlah

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A manga page's words read on an iPhone (the simulator) by Vision, as a Mac reads them, a band too; and the colours around them. A real page at
 * /tmp/pw-page.img, else skipped. Vision reads nothing as Gradle starts the simulator's tests: run test.kexe with
 * xcrun simctl spawn <device> (build with -PtestPlayer).
 */
class PageWordsTest {
    @Test fun readsAndGrounds() = runBlocking {
        val page = "/tmp/pw-page.img"
        if (fileBytes(page) == null) { println("no page at $page: skipped"); return@runBlocking }
        val words = IosPageWords.words(page, "en")
        println("read: " + words?.joinToString(" | ") { "${it.x},${it.y} ${it.w}x${it.h} ${it.lines}: ${it.text}" })
        assertTrue(words != null && words.isNotEmpty())
        assertTrue(words.any { "TOOK IT HEAD ON" in it.text.uppercase() })
        val grounds = IosPageWords.grounds(page, words)
        assertEquals(words.size, grounds?.size)
        // A band: only its words, where they are on the whole page.
        val top = words.minOf { it.y }
        val band = IosPageWords.words(page, "en", top until top + 1500).orEmpty()
        assertTrue(band.isNotEmpty() && band.all { it.y >= top - 10 && it.y < top + 1500 })
    }

    @Test fun blocks() {
        val lines = listOf(PageLine(10.0, 10.0, 100.0, 20.0, "HELLO"), PageLine(12.0, 32.0, 90.0, 20.0, "THERE"), PageLine(300.0, 500.0, 50.0, 20.0, "BYE"), PageLine(300.0, 700.0, 20.0, 20.0, "123"))
        val b = pageBlocks(lines, true)
        assertEquals(listOf("HELLO THERE", "BYE"), b.map { it.text })
        assertEquals(2, b[0].lines)
        assertEquals(listOf(0 to 1000), pagePieces(800, 1000))
        assertEquals(listOf(0 to 1500, 1125 to 2625, 2250 to 3000), pagePieces(1000, 3000))
        assertEquals(listOf(1000 to 2500, 2125 to 3000), pagePieces(1000, 5000, 1000 until 3000))
    }
}
