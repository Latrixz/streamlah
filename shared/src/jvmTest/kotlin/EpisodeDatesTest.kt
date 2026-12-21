package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals

/** A chapter's or episode's date on its line (Discord, Lims): near ones by the day, the rest as a date. */
class EpisodeDatesTest {
    private val day = 86_400_000L
    // Noon of a day, so a zone's hours can't move it to another.
    private val now = (localDay(1_798_000_000_000L).toLong() * day) - zoneOffsetMs(1_798_000_000_000L) + day / 2

    @Test fun nearOnesByTheDay() {
        assertEquals("Today", putUp(now - 3_600_000L, now))
        assertEquals("Yesterday", putUp(now - day, now))
        assertEquals("Tomorrow", putUp(now + day, now))
        assertEquals("3 days ago", putUp(now - 3 * day, now))
        assertEquals("6 days ago", putUp(now - 6 * day, now))
    }

    @Test fun olderAsADate() {
        val at = now - 10 * day
        assertEquals(dayText(localDay(at)), putUp(at, now))
    }
}
