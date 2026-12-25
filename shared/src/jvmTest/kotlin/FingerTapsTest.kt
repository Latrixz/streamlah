package com.streamlah

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** m4Aarkz: double tapping to move ahead flashed the controls on and off. A tap still shows them at once (the owner: no wait on an iPhone). */
class FingerTapsTest {
    private class Seen(var up: Boolean = false) { var changes = 0; val twice = mutableListOf<Pair<Int, Int>>() }

    private fun FingerTaps.tap(x: Float, seen: Seen, seeks: Boolean = true, middle: Boolean = false, locked: Boolean = false) =
        tapped(x, 900, seeks, middle, locked, seen.up, { seen.up = !seen.up; seen.changes++ }) { side, n -> seen.twice += side to n }

    @Test fun hiddenATapShowsThemAtOnceAndADoubleTapLeavesThemUp() = runBlocking {
        val seen = Seen(); val taps = FingerTaps(this, 200)
        taps.tap(800f, seen); assertEquals(true, seen.up)
        delay(40); taps.tap(800f, seen)
        delay(400)
        assertEquals(1, seen.changes); assertEquals(true, seen.up); assertEquals(listOf(1 to 1), seen.twice)
    }

    @Test fun shownADoubleTapDoesntHideThem() = runBlocking {
        val seen = Seen(up = true); val taps = FingerTaps(this, 200)
        taps.tap(800f, seen); delay(40); taps.tap(800f, seen)
        delay(400)
        assertEquals(0, seen.changes); assertEquals(listOf(1 to 1), seen.twice)
    }

    @Test fun shownATapHidesThemOnceNoSecondCame() = runBlocking {
        val seen = Seen(up = true); val taps = FingerTaps(this, 200)
        taps.tap(800f, seen); assertEquals(true, seen.up)
        delay(400); assertEquals(false, seen.up); assertEquals(emptyList(), seen.twice)
    }

    /** The second press puts the controls away (the owner: as YouTube, the line of time alone), and the first tap's own hiding doesn't bring them back. */
    @Test fun aSecondPressIsKnownBeforeItLifts() = runBlocking {
        val seen = Seen(up = true); val taps = FingerTaps(this, 200)
        assertEquals(false, taps.pressed())
        taps.tap(800f, seen); delay(40); assertEquals(true, taps.pressed()); seen.up = false
        delay(400); assertEquals(0, seen.changes); assertEquals(false, taps.pressed())
        // The middle's double tap plays and pauses: nothing is put away.
        taps.tap(450f, seen, middle = true); assertEquals(false, taps.pressed())
    }

    @Test fun tapsAfterADoubleTapGoOnMoving() = runBlocking {
        val seen = Seen(); val taps = FingerTaps(this, 200)
        taps.tap(100f, seen); delay(40); taps.tap(100f, seen)
        delay(150); taps.tap(100f, seen); delay(150); taps.tap(100f, seen)
        delay(800)
        assertEquals(1, seen.changes); assertEquals(listOf(-1 to 1, -1 to 2, -1 to 3), seen.twice)
        // Stopped a while: a tap is a tap again (the controls up: it hides them).
        taps.tap(100f, seen); delay(400)
        assertEquals(2, seen.changes); assertEquals(false, seen.up)
    }

    /** The owner: as YouTube, the count goes on for as long as one goes on double tapping; the other side, or a real stop, starts it again. */
    @Test fun doubleTapsOneAfterAnotherCountOn() = runBlocking {
        val seen = Seen(); val taps = FingerTaps(this, 200)
        suspend fun double(x: Float) { taps.tap(x, seen); delay(40); taps.tap(x, seen) }
        double(800f); delay(750); double(800f); delay(750); double(800f)
        assertEquals(listOf(1 to 1, 1 to 2, 1 to 3), seen.twice)
        delay(100); double(100f); assertEquals(-1 to 1, seen.twice.last())
        delay(1500); double(100f); assertEquals(-1 to 1, seen.twice.last())
        delay(400)
    }

    @Test fun whereADoubleTapDoesNothingATapActsAtOnce() = runBlocking {
        val seen = Seen(up = true); val taps = FingerTaps(this, 200)
        taps.tap(800f, seen, seeks = false); assertEquals(false, seen.up)
        taps.tap(800f, seen, locked = true); assertEquals(true, seen.up)
        taps.tap(450f, seen, middle = false, seeks = false); assertEquals(false, seen.up)
        // The middle third plays and pauses where that is on.
        taps.tap(450f, seen, middle = true); delay(40); taps.tap(450f, seen, middle = true); delay(400)
        assertEquals(4, seen.changes); assertEquals(listOf(0 to 1), seen.twice)
    }
}
