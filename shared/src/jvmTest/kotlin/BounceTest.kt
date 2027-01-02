package com.streamlah

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.test.*

/** Where a menu's card lies beside what was pressed, and how far a panel gives (Bounce.kt); how they look is in LooksTest.popsUp. */
class BounceTest {
    private val room = IntSize(400, 800); private val edge = Rect(12f, 40f, 12f, 30f)
    private fun at(x: Float, y: Float, w: Int = 300, h: Int = 300) = besideOf(Offset(x, y), IntSize(w, h), room, edge, 20f)
    @Test fun besideWhatWasPressed() {
        assertEquals(IntOffset(88, 280), at(380f, 600f)); assertEquals(IntOffset(12, 120), at(10f, 100f)); assertEquals(IntOffset(50, 370), at(200f, 350f))
        // Too tall for either side of it: over it, and clear of the edges.
        for (y in 0..800 step 25) for (h in listOf(80, 300, 500, 730)) { val p = at(200f, y.toFloat(), h = h); assertTrue(p.y >= 40 && p.y + h <= 770, "$y $h $p") }
        // Larger than there is room for: from the top.
        assertEquals(IntOffset(12, 40), at(200f, 400f, 390, 790))
    }
    @Test fun givesLessAndLess() {
        assertEquals(0f, rubber(0f, 44f)); assertEquals(0f, rubber(50f, 0f)); assertEquals(-rubber(80f, 44f), rubber(-80f, 44f))
        var was = 0f; for (d in 10..3000 step 10) { val now = rubber(d.toFloat(), 44f); assertTrue(now > was && now < 44f && now < d); was = now }
    }
}
