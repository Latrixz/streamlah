package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ZoomTest {
    /** Two fingers apart about a point off the middle: that point stays under them, and no edge of the screen shows past the picture's. */
    @Test fun aboutTheFingers() {
        val z = Zoom().by(2f, .2f, -.1f)
        assertEquals(2f, z.scale)
        // A point at .2 of the width from the middle is still there: 2 * .2 + x = .2.
        assertEquals(-.2f, z.x, 1e-4f); assertEquals(.1f, z.y, 1e-4f)
        val far = z.moved(5f, -5f)
        assertEquals(.5f, far.x, 1e-4f); assertEquals(-.5f, far.y, 1e-4f)
    }

    /** Smaller than the screen it never is, nor more than four times; nearly as it was is as it was, in the middle. */
    @Test fun held() {
        assertEquals(Zoom(), Zoom(1.5f, .2f, .2f).by(.1f))
        assertEquals(Zoom(), Zoom().by(1.02f, .4f, .4f))
        assertEquals(Zoom.MOST, Zoom(3f).by(10f).scale)
        assertTrue(!Zoom().on && Zoom(1.25f).on)
    }

    /** A pinch is two fingers both moving apart or together; a thumb resting while the other finger swipes is none (Shorts zoomed as they were swiped). */
    @Test fun onlyAPinch() {
        fun o(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(x, y)
        val slop = 18f
        assertTrue(pinches(o(100f, 400f), o(40f, 300f), o(200f, 500f), o(260f, 600f), slop), "apart")
        assertTrue(pinches(o(40f, 300f), o(100f, 400f), o(260f, 600f), o(200f, 500f), slop), "together")
        assertTrue(!pinches(o(10f, 400f), o(11f, 401f), o(200f, 700f), o(200f, 200f), slop), "a resting thumb and a swipe")
        assertTrue(!pinches(o(100f, 700f), o(100f, 300f), o(250f, 700f), o(250f, 320f), slop), "two fingers swiping up together")
    }

    /** The shapes of their own stretch the picture into a box of that shape; Fit and Fill the screen keep the video's. */
    @Test fun shapes() {
        assertEquals(listOf(Fit.Stretch, Fit.Wide, Fit.Classic, Fit.Cinema), Fit.entries.filter { it.stretches })
        assertEquals(4f / 3, Fit.Classic.shape)
    }
}
