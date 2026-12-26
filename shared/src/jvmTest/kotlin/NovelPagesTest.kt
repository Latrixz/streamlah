package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A chapter cut into pages: every word on one page, in order, no page over full. */
class NovelPagesTest {
    /** Lines of ten characters, each 10 high. */
    private class Even(text: String) : LaidLines {
        val n = text.length
        override val count = (n + 9) / 10
        override fun top(line: Int) = line * 10f
        override fun bottom(line: Int) = line * 10f + 10f
        override fun start(line: Int) = line * 10
        override fun end(line: Int) = minOf(n, line * 10 + 10)
    }
    private fun cut(passages: List<Passage>, height: Float = 100f, gap: Float = 5f, head: Float = 30f, end: Float = 40f) =
        bookPages(passages, height, gap, head, end) { i -> (passages[i] as? Passage.Text)?.let { Even(it.text) } }

    @Test fun everyWordOnce() {
        val passages = (1..30).map { Passage.Text("x".repeat(it * 7)) }
        val pages = cut(passages)
        val seen = pages.flatMap { it.slices }
        for ((i, p) in passages.withIndex()) {
            val mine = seen.filter { it.at == i }
            assertEquals(0, mine.first().from); assertEquals((p as Passage.Text).text.length, mine.last().to)
            mine.zipWithNext().forEach { (a, b) -> assertEquals(a.to, b.from) }
        }
        // In order, and each page holds no more than fits.
        assertEquals(seen.sortedWith(compareBy({ it.at }, { it.from })), seen)
        for ((n, page) in pages.withIndex()) {
            val lines = page.slices.sumOf { (it.to - it.from + 9) / 10 } * 10f
            assertTrue(lines + (if (page.head) 30f else 0f) <= 100f, "page $n: $lines")
        }
        assertTrue(pages.first().head && pages.count { it.head } == 1)
        assertTrue(pages.last().end && pages.count { it.end } == 1)
    }
    @Test fun picturesOnTheirOwn() {
        val pages = cut(listOf(Passage.Text("a".repeat(30)), Passage.Picture("p"), Passage.Text("b".repeat(30))))
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), pages.map { p -> p.slices.map { it.at } })
        assertTrue(pages[2].end)
    }
    @Test fun endOnAPageOfItsOwnWhenFull() {
        val pages = cut(listOf(Passage.Text("a".repeat(70))))
        assertEquals(2, pages.size); assertTrue(pages[1].slices.isEmpty() && pages[1].end)
    }
    @Test fun whereAPlaceIs() {
        val passages = (1..30).map { Passage.Text("x".repeat(it * 7)) }
        val pages = cut(passages)
        for ((n, page) in pages.withIndex()) page.slices.firstOrNull()?.let { assertEquals(n, pageOf(pages, it.at, it.from)) }
        assertEquals(0, pageOf(pages, 0, 0))
    }

    /** The words on the slider's card: a whole word first, over as many paragraphs as fill it; and the sentence reading aloud goes on from. */
    @Test fun cardWords() {
        val all = listOf(Passage.Text("One two three. Four five."), Passage.Text("Six."), Passage.Picture("p"), Passage.Text("Seven " + "x".repeat(300)))
        assertEquals("One two three. Four five. Six.", wordsAt(all, NovelPlace(0, 0)))
        assertEquals("…three. Four five. Six.", wordsAt(all, NovelPlace(0, 6)))
        assertEquals("", wordsAt(all, NovelPlace(2, 0))); assertEquals(171, wordsAt(all, NovelPlace(3, 0)).length)
        assertEquals(NovelPlace(0, 0), placeAt(all, 0f)); assertEquals(NovelPlace(2, 0), placeAt(all, .5f)); assertEquals(3, placeAt(all, 1f).at); assertEquals(NovelPlace(0, 0), placeAt(emptyList(), .5f))
        assertEquals(0 to 0, sentenceFrom(all, NovelPlace(0, 0))); assertEquals(1 to 0, sentenceFrom(all, NovelPlace(0, 20))); assertEquals(2 to 0, sentenceFrom(all, NovelPlace(2, 0)))
        assertEquals(listOf(1, 1, 2, 5), listOf(0, 7, 8, 20).map { barStep(1, it) })
    }
}
