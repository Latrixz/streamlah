package com.streamlah

import kotlin.test.*

class EndsAtTest {
    private val hour = 3_600_000L; private val min = 60_000L

    /** What is left, at the speed it plays, from now; a live one, or one whose length isn't known yet, has no end. */
    @Test fun end() {
        assertEquals(101 * min, endOf(0, 47 * min, 148 * min, 1f))
        assertEquals((101 * min / 1.5).toLong(), endOf(0, 47 * min, 148 * min, 1.5f))
        assertEquals(91 * min, endOf(0, 57 * min, 148 * min, 1f), "Ten minutes ahead, it ends ten sooner")
        assertEquals(5L, endOf(5, 200 * min, 148 * min, 1f))
        assertNull(endOf(0, 0, 0, 1f)); assertNull(endOf(0, 0, hour, 0f))
    }

    /** A player's place in steps doesn't have the minute go to and fro; a pause's seconds add up, and a seek is at once. */
    @Test fun steady() {
        val k = EndKept(); assertEquals(60_000, k.of(60_000)); assertEquals(60_000, k.of(59_400)); assertEquals(60_000, k.of(60_900))
        assertEquals(65_000, k.of(65_000)); assertEquals(5_000, k.of(5_000))
    }

    /** Said by the clock of where the person is, in the zone the device has then. */
    @Test fun abroad() {
        val zone = java.util.TimeZone.getDefault(); val twelve = ClockHours.twelve
        try {
            val end = 1_798_730_520_000L // 15:22 UTC, 31 December 2026
            fun there(z: String) { java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(z)) }
            ClockHours.twelve = true
            there("Asia/Singapore"); assertEquals("11:22 PM", clockText(end))
            there("Asia/Dhaka"); assertEquals("9:22 PM", clockText(end))
            ClockHours.twelve = false; assertEquals("21:22", clockText(end))
            there("Asia/Tokyo"); assertEquals("0:22", clockText(end))
        } finally { java.util.TimeZone.setDefault(zone); ClockHours.twelve = twelve }
    }

    /** A computer's zone is asked of the system again, and its pattern of the time says 12 or 24 hours. */
    @Test fun computer() {
        val zone = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(if (zone.id == "Asia/Tokyo") "Asia/Dhaka" else "Asia/Tokyo"))
            zoneAgain(); assertEquals(zone.id, java.util.TimeZone.getDefault().id)
        } finally { java.util.TimeZone.setDefault(zone) }
        assertTrue(twelveIn("h:mm tt")); assertTrue(twelveIn("h:mm a")); assertFalse(twelveIn("HH:mm")); assertFalse(twelveIn("HH 'h' mm"))
    }
}
