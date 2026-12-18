package com.streamlah

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SnowTest {
    /** Snow falls from 1 to 25 December, by the device's own date. */
    @Test fun season() {
        for (d in listOf("2026-12-01", "2026-12-17", "2026-12-25")) assertTrue(snowSeason(d), d)
        for (d in listOf("2026-11-30", "2026-12-26", "2026-12-31", "2027-01-01", "2027-02-15", "2026-07-01", "", "bad")) assertFalse(snowSeason(d), d)
    }
}

class ChristmasTest {
    /** The days to the 25th, by the device's date; none outside 1 to 25 December. */
    @Test fun days() {
        kotlin.test.assertEquals(8, daysToChristmas("2026-12-17"))
        kotlin.test.assertEquals(1, daysToChristmas("2026-12-24"))
        kotlin.test.assertEquals(0, daysToChristmas("2026-12-25"))
        kotlin.test.assertEquals(null, daysToChristmas("2026-12-26"))
        kotlin.test.assertEquals(null, daysToChristmas("2026-11-30"))
        kotlin.test.assertEquals(24, daysToChristmas("2026-12-01"))
    }

    @Test fun cardSnowIsStableAndSparse() {
        val keys = (0 until 300).map { "title-$it" }
        val snowed = keys.filter(::christmasSnowed)
        kotlin.test.assertTrue(snowed.size in 80..120, "${snowed.size} of 300 cards had snow")
        kotlin.test.assertEquals(snowed, keys.filter(::christmasSnowed))
    }
}
