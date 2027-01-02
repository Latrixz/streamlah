package com.streamlah

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What is told at the next start as the app having closed by itself, and what the person did. */
class StartEndingTest {
    private fun beat(late: String) = "+15.0s free 1121 MB, app 373 MB (java 108/512, native 114, gfx 41), main ${late}s, 1 extensions, on Home; 15 channels"
    private val used = listOf("+0.0s screen", "+0.2s shown", "+0.5s drawn", "+11.4s put away", "+12.6s shown", "+14.7s asked to free memory (15)", beat("1.0"))

    @Test fun cleared() {
        assertTrue(closedByPerson(13, "OneKeyClean", used))
        assertTrue(closedByPerson(10, "remove task", used))
        assertTrue(closedByPerson(11, null, used))
        assertTrue(closedByPerson(10, null, listOf("+0.0s back", "+0.0s shown")))
    }
    @Test fun failed() {
        for (r in listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 12, 14)) assertFalse(closedByPerson(r, "OneKeyClean", used), "$r")
        assertFalse(closedByPerson(13, null, used)); assertFalse(closedByPerson(13, "AutoPowerKill", used))
    }
    /** Closed by the person because it never drew, or stood still: still told. */
    @Test fun stuck() {
        assertFalse(closedByPerson(13, "OneKeyClean", listOf("+0.0s screen", "+0.2s shown", beat("0.1"))))
        assertFalse(closedByPerson(10, "remove task", used.dropLast(1) + beat("8.3") + "+15.0s main stuck 2.1s at a.b:1"))
    }
}
