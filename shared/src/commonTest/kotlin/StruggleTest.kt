package com.streamlah

import kotlin.test.*

class StruggleTest {
    private fun run(vararg seconds: Triple<Int, Int, Boolean>): Boolean { val s = Struggle(); var d = 0; var l = 0; s.second(0, 0, true); return seconds.map { (drawn, late, steady) -> d += drawn; l += late; s.second(d, l, steady) }.last() }
    private fun times(n: Int, s: Triple<Int, Int, Boolean>) = Array(n) { s }

    @Test fun lateSecondsInARow() {
        // As the phone in the report: 3 pictures drawn of 24.
        assertTrue(run(*times(5, Triple(3, 21, true)))); assertFalse(run(*times(4, Triple(3, 21, true))))
        assertFalse(run(*times(30, Triple(23, 1, true))), "A picture lost now and then")
        assertFalse(run(*times(30, Triple(1, 1, true))), "Too few to say")
    }
    @Test fun aGoodOrUnsteadySecondBeginsAgain() {
        val bad = Triple(3, 21, true)
        assertFalse(run(*times(4, bad), Triple(24, 0, true), *times(4, bad))); assertFalse(run(*times(4, bad), bad.copy(third = false), *times(4, bad)))
        // Counted from nothing again, as the video starts again where it is.
        val s = Struggle(); s.second(500, 400, true); repeat(4) { s.second(503 + 3 * it, 421 + 21 * it, true) }; assertFalse(s.second(0, 0, true)); assertFalse(s.second(3, 21, true))
    }
    @Test fun lighter() {
        assertEquals(Upscaling(Upscale.C, strength = 80), Upscaling(Upscale.C, best = true, strength = 80).lighter())
        assertEquals(Upscaling(Upscale.C, least = true), Upscaling(Upscale.C).lighter())
        assertEquals(Upscaling(Upscale.C, least = true, simple = true), Upscaling(Upscale.C, least = true).lighter())
        val off = Upscaling(Upscale.C, least = true, simple = true).lighter(); assertFalse(off.drawn); assertEquals(Upscale.C, off.mode)
    }
}
