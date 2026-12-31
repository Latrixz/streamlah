package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Where a highlight's words are in a chapter, as it was and as its site has changed it since (issue 64). */
class HighlightsTest {
    private val all = listOf("The Road Home", "The wind came down from the mountains.", "He walked on, and on.", "The end").map { Passage.Text(it) }
    private val b = Bookmark(Title("N", "n", "s", type = NovelParts.KIND), "c1", page = 1)
    private fun span(a: Int, x: Int, z: Int, y: Int) = WordSpan(NovelPlace(a, x), NovelPlace(z, y))
    private fun mark(s: WordSpan) = b.copy(page = s.from.at).marked(s, all)

    @Test fun whereItWas() {
        val one = span(1, 4, 1, 17); val two = span(1, 24, 2, 9)
        assertEquals("wind came dow", mark(one).words); assertEquals(one, spanOf(mark(one), all))
        assertEquals("the mountains.\nHe walked", mark(two).words); assertEquals(two, spanOf(mark(two), all))
    }
    @Test fun moved() {
        val now = listOf(Passage.Text("A note of the translator's")) + all.map { Passage.Text("  " + it.text) }
        assertEquals(span(2, 6, 2, 19), spanOf(mark(span(1, 4, 1, 17)), now))
        assertEquals(span(2, 26, 3, 9), spanOf(mark(span(1, 24, 2, 9)), now))
    }
    /** Not lit where its words aren't: translated, or a word too short to be told by. */
    @Test fun gone() {
        assertNull(spanOf(mark(span(1, 4, 1, 17)), all.map { Passage.Text(it.text.uppercase()) }))
        assertNull(spanOf(mark(span(2, 3, 2, 9)), listOf(Passage.Text("x")) + all))
        assertNull(spanOf(b, all))
    }
    @Test fun lines() {
        val got = linesOf(listOf(span(1, 24, 2, 9), span(2, 5, 2, 12), span(2, 15, 2, 17)).map { it to Pen.Orange }, all)
        assertEquals(mapOf(1 to listOf(Lit(24..37, Pen.Orange)), 2 to listOf(Lit(0..11, Pen.Orange), Lit(15..16, Pen.Orange))), got)
    }
    /** Two colours over each other: the newest's (the first), never both. */
    @Test fun colours() {
        val got = linesOf(listOf(span(2, 5, 2, 9) to Pen.Blue, span(2, 0, 2, 12) to Pen.Yellow), all)
        assertEquals(mapOf(2 to listOf(Lit(0..4, Pen.Yellow), Lit(5..8, Pen.Blue), Lit(9..11, Pen.Yellow))), got)
        assertEquals(Pen.Orange, MarkedWords(0, 0, 1).pen); assertEquals(Pen.Orange, MarkedWords(0, 0, 1, "of a later version").pen)
        assertEquals("green", b.marked(span(1, 4, 1, 17), all, Pen.Green).mark!!.ink)
    }
}
