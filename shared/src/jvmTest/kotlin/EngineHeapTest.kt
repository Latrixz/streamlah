package com.streamlah

import kotlin.test.*

class EngineHeapTest {
    private val gb = 1L shl 30

    /** A quarter of the computer's memory, from 700 MB (as before) to 4 GB. */
    @Test fun quarter() {
        assertEquals(700, engineHeapMb(0))
        assertEquals(700, engineHeapMb(2 * gb))
        assertEquals(2048, engineHeapMb(8 * gb))
        assertEquals(4096, engineHeapMb(16 * gb))
        assertEquals(4096, engineHeapMb(64 * gb))
    }

    /** The engine holds about what it uses: G1 collects before it grows, and gives back what it holds free. */
    @Test fun givesBack() {
        val o = engineJavaOptions(4096).split(" ")
        assertEquals("-Xmx4096m", o.first())
        assertTrue("-XX:GCTimeRatio=4" in o && "-XX:MaxHeapFreeRatio=30" in o && "-XX:MinHeapFreeRatio=10" in o, o.toString())
    }

    /** A second of the window watch that took minutes was the computer asleep, not a window that didn't answer. */
    @Test fun sleepIsNoFreeze() {
        assertFalse(slept(1000)); assertFalse(slept(1800))
        assertTrue(slept(333_000))
    }
}
