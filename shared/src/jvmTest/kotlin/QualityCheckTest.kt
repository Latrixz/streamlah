package com.streamlah

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A quality chosen in the player: its streams asked while what plays goes on; the first in order that answers is the one. */
class QualityCheckTest {
    private fun st(name: String, q: Int) = Stream(name, name, q, "VIDEO", emptyMap(), false)

    @Test fun orderKeepsToTheSourceAndLeavesOutWhatFailedAndPlays() {
        val links = listOf(st("a", 2160), st("b", 2160), st("c", 2160), st("d", 1080))
        val where = mapOf("a" to "X", "b" to "Y", "c" to "Y", "d" to "Y")
        val q = qualities(links, emptyList()).first { it.step == 2160 }
        assertEquals(listOf(1, 2, 0), qualityOrder(links, q, emptySet(), 3, "Y") { where.getValue(it.url) })
        assertEquals(listOf(2, 0), qualityOrder(links, q, setOf(1), 3, "Y") { where.getValue(it.url) })
        assertEquals(listOf(1, 2), qualityOrder(links, q, emptySet(), 0, "Y") { where.getValue(it.url) })
    }

    /** What played before comes back after 20 s, but not while the one picked is on its way (a remux's index and first seconds are tens of MB). */
    @Test fun timeToOpen() {
        assertTrue(tryOver(20_000, false)); assertEquals(false, tryOver(19_900, false))
        assertEquals(false, tryOver(20_000, true)); assertEquals(false, tryOver(59_000, true)); assertTrue(tryOver(60_000, true))
    }

    @Test fun theEarlierThatAnswersWins() = runBlocking {
        // 0 is gone; 1 answers late, after 2 has.
        assertEquals(1, firstAnswering(listOf(0, 1, 2), eachMs = 500) { when (it) { 0 -> StreamAnswer.No; 1 -> { delay(100); StreamAnswer.Yes }; else -> StreamAnswer.Yes } })
    }

    @Test fun oneThatAnswersComesBeforeOneThatMay() = runBlocking {
        assertEquals(2, firstAnswering(listOf(0, 1, 2), eachMs = 500) { when (it) { 0 -> StreamAnswer.Maybe; 1 -> StreamAnswer.No; else -> StreamAnswer.Yes } })
        // None answers: the earliest that may play, as the player gets past what a plain ask can't (headers, cookies, a proxy).
        assertEquals(1, firstAnswering(listOf(0, 1, 2), eachMs = 500) { when (it) { 0 -> StreamAnswer.No; else -> StreamAnswer.Maybe } })
    }

    @Test fun oneThatSaysNothingMayPlayAndIsntWaitedOn() = runBlocking {
        val began = System.currentTimeMillis()
        assertEquals(0, firstAnswering(listOf(0, 1), eachMs = 200) { if (it == 0) { delay(60_000); StreamAnswer.Yes } else error("refused") })
        assertTrue(System.currentTimeMillis() - began < 1500)
        assertEquals(1, firstAnswering(listOf(0, 1), eachMs = 200) { if (it == 0) { delay(60_000); StreamAnswer.Yes } else StreamAnswer.Yes })
    }

    @Test fun allGoneIsNone() = runBlocking {
        assertNull(firstAnswering(listOf(0, 1), eachMs = 200) { if (it == 0) error("refused") else StreamAnswer.No })
        assertEquals(StreamAnswer.Maybe, answerOf(Reach.Page)); assertEquals(StreamAnswer.Maybe, answerOf(Reach.No)); assertEquals(StreamAnswer.No, answerOf(Reach.Gone))
    }
}
