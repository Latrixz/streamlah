package com.streamlah

import kotlin.math.sin
import kotlin.test.*

class StripFoundTest {
    /** A drawing without end, each row nearly the one above it. */
    private fun drawing(w: Int, from: Int, h: Int, seed: Int = 0) = Grey(w, h, ByteArray(w * h) { i ->
        val x = i % w; val y = from + i / w
        (128 + 60 * sin(x / 31.0 + y / 90.0 + seed * 2.1) + 40 * sin(x / 13.0 - y / 70.0 + seed * 5.3)).toInt().toByte()
    })

    @Test fun aDrawingCutInTwoGoesOn() {
        val a = edgesOf(drawing(800, 0, 400))!!; val b = edgesOf(drawing(800, 400, 400))!!
        assertTrue(goesOn(a.bottom, b.top))
        assertFalse(goesOn(a.bottom, edgesOf(drawing(800, 400, 400, seed = 1))!!.top), "another drawing")
    }

    @Test fun paperAndFramesSayNothing() {
        fun rows(px: (Int) -> Int) = edgesOf(Grey(800, 4, ByteArray(3200) { px(it % 800).toByte() }))!!
        val white = rows { 255 }; assertFalse(goesOn(white.bottom, white.top))
        // Two pages drawn in the same frame: as alike as can be, and no strip.
        val framed = rows { if (it in 150..650) 20 else 250 }; assertFalse(goesOn(framed.bottom, framed.top))
    }

    @Test fun cutsOfAllHeights() {
        assertTrue(unevenCuts(listOf(720 to 900, 720 to 1400, 720 to 1100, 720 to 1900, 720 to 760, 720 to 1300)))
        // A manga's: nearly alike, a cover and a credits page among them, two pages in one picture.
        assertFalse(unevenCuts(listOf(800 to 1140, 800 to 1150, 800 to 1136, 800 to 1900, 800 to 820, 800 to 1144, 800 to 570, 800 to 575)))
        assertFalse(unevenCuts(listOf(800 to 1140, 820 to 1400, 790 to 1000, 810 to 1700, 805 to 1200)), "scans each as wide as it came")
        assertFalse(unevenCuts(listOf(720 to 900, 720 to 1900)))
    }
}
