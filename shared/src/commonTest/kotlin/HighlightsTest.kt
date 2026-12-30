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
        val got = linesOf(listOf(span(1, 24, 2, 9), span(2, 5, 2, 12), span(2, 15, 2, 17)), all)
        assertEquals(mapOf(1 to listOf(24..37), 2 to listOf(0..11, 15..16)), got)
    }
}
