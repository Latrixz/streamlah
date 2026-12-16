package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
/** A notice or the downloading bar swiped sideways or down goes; a short drag brings it back; a mouse drags it away too; a tap still taps. */
class SwipeAwayTest {
    private fun ComposeUiTest.pill(): IntArray {
        val n = intArrayOf(0, 0) // gone, tapped
        setContent { Box(Modifier.size(400.dp, 300.dp), Alignment.Center) { Box(Modifier.size(300.dp, 50.dp).swipeAway(Unit) { n[0]++ }.background(Ink.ivory).testTag("pill").clickable { n[1]++ }) } }
        waitForIdle(); return n
    }
    @Test fun sideways() = runComposeUiTest { val n = pill(); onNodeWithTag("pill").performTouchInput { swipeLeft(centerX, centerX - width * .6f, 200) }; waitForIdle(); assertEquals(1, n[0]) }
    @Test fun down() = runComposeUiTest { val n = pill(); onNodeWithTag("pill").performTouchInput { swipeDown(centerY, centerY + height * 1.5f, 200) }; waitForIdle(); assertEquals(1, n[0]) }
    @Test fun shortStays() = runComposeUiTest {
        val n = pill(); onNodeWithTag("pill").performTouchInput { down(center); moveBy(Offset(30f, 0f), 400); moveBy(Offset(1f, 0f), 400); up() }; waitForIdle()
        assertEquals(0, n[0]); onNodeWithTag("pill").assertLeftPositionInRootIsEqualTo(50.dp)
    }
    @Test fun mouse() = runComposeUiTest { val n = pill(); onNodeWithTag("pill").performMouseInput { moveTo(center); press(); moveBy(Offset(width * .6f, 0f), 200); release() }; waitForIdle(); assertEquals(1, n[0]) }
    @Test fun tapStillTaps() = runComposeUiTest { val n = pill(); onNodeWithTag("pill").performTouchInput { click(center) }; waitForIdle(); assertEquals(0, n[0]); assertEquals(1, n[1]) }
}
