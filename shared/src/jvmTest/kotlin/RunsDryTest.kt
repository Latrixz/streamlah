package com.streamlah

import kotlin.test.*

class RunsDryTest {
    /** More each time it runs out soon after the last, the same however often one stop is asked about; from the least again after a good while, and for another video. */
    @Test fun waits() {
        val d = RunsDry()
        assertEquals(listOf(10_000L, 10_000L, 20_000L, 20_000L, 30_000L, 30_000L), listOf(1_000L, 1_000L, 30_000L, 30_000L, 90_000L, 150_000L).map(d::wait))
        assertEquals(10_000L, d.wait(500_000)); assertEquals(20_000L, d.wait(520_000))
        d.anew(); assertEquals(10_000L, d.wait(530_000))
    }
    /** Where memory is short: 144 MB in all where the app has the memory for it, half of what it has where not, never less than before. */
    @Test fun ahead() {
        assertEquals(listOf(134, 118, 86, 24), listOf(512L, 256L, 192L, 64L).map { usualAhead(true, it) }); assertEquals(96, usualAhead(false, 512))
        // What the person has kept behind is part of it.
        assertEquals(listOf(84, 144, 24), listOf(60, -1, 300).map { usualAhead(true, 512, it) })
    }
}
