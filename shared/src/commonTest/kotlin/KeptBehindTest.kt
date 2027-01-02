package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KeptBehindTest {
    /** A film of [rates] (megabytes a second, by the second) played as ExoPlayer loads: until the memory is full, 50 s ahead at most. The least it had ahead once begun, in seconds. */
    private fun leastAhead(behindMb: Int, aheadMb: Int, shared: Boolean, rates: (Int) -> Double): Int {
        val length = 1800; val room = (behindMb + aheadMb).toDouble()
        var kept = 0; var end = 0; var least = Int.MAX_VALUE
        fun held() = (kept until end).sumOf(rates)
        for (now in 0 until length - 60) {
            val most = behindMb * 1_000_000L; val full = held() + rates(end) > room
            val back = if (shared) keptBehind(most, (end - now) * 1_000_000L, full, behindMb, aheadMb) else most
            kept = maxOf(kept, now - (back / 1_000_000).toInt())
            while (end - now < 50 && held() + rates(end) <= room) end++
            if (now > 60) least = minOf(least, end - now)
        }
        return least
    }

    /** 1080p with a busy few minutes (24 Mbit/s): by time alone nothing is left ahead there. */
    @Test fun busyMinutes() {
        val film = { s: Int -> if (s in 600..840) 3.0 else 1.0 }
        assertTrue(leastAhead(120, 96, false, film) <= 1, "${leastAhead(120, 96, false, film)}")
        assertTrue(leastAhead(120, 96, true, film) >= 25, "${leastAhead(120, 96, true, film)}")
    }
    /** 4K at 40 Mbit/s, on a television with much memory and one with little. */
    @Test fun large() {
        assertTrue(leastAhead(120, 96, false) { 5.0 } <= 1); assertTrue(leastAhead(120, 96, true) { 5.0 } >= 15, "${leastAhead(120, 96, true) { 5.0 }}")
        assertTrue(leastAhead(10, 24, false) { 5.0 } <= 1); assertTrue(leastAhead(10, 24, true) { 5.0 } >= 3, "${leastAhead(10, 24, true) { 5.0 }}")
    }
    /** What fits is kept as long as was asked. */
    @Test fun small() {
        assertEquals(120_000_000L, keptBehind(120_000_000L, 5_000_000L, false, 120, 96))
        assertEquals(50, leastAhead(120, 96, true) { 0.5 })
        assertEquals(0L, keptBehind(120_000_000L, -1L, true, 120, 96))
    }
}
