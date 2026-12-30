package com.streamlah

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlin.test.*

/** The hold that opens a private space ([held]): each one counts, by a finger that drifts and by a remote's OK, time after time. */
@OptIn(ExperimentalTestApi::class)
class SpaceHoldTest {
    private var opened = 0; private var tapped = 0
    private var width by mutableStateOf(160.dp); private var box by mutableStateOf(false)
    private val name = FocusRequester(); private val field = FocusRequester()

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
    private val store = Store(DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), scope), scope)
    @Composable private fun Page() = CompositionLocalProvider(LocalStore provides store) { Column(Modifier.size(400.dp).verticalScroll(rememberScrollState())) {
        Box(Modifier.held { opened++; box = true }.pointerInput(Unit) { detectTapGestures { tapped++ } }.focusRequester(name).focusable().size(width, 44.dp).testTag("name"))
        if (box) { Box(Modifier.focusRequester(field).focusable().size(100.dp)); LaunchedEffect(Unit) { field.requestFocus() } }
        Spacer(Modifier.height(2000.dp))
    } }
    private fun ComposeUiTest.hold(ms: Long, drift: Offset, steps: Int = 20) {
        onNodeWithTag("name").performTouchInput { down(Offset(120f, 20f)); repeat(steps) { moveBy(drift / steps.toFloat(), ms / steps) }; up() }
        waitForIdle()
    }

    @Test fun fingerThatDrifts() = runComposeUiTest {
        setContent { Page() }
        hold(3200, Offset(0f, 0f)); assertEquals(1, opened, "still")
        // Further than what begins a scroll, slowly.
        hold(3200, Offset(6f, 30f), 32); assertEquals(2, opened, "drifting"); assertEquals(0, tapped)
        // A tap is a tap, and a scroll a scroll.
        onNodeWithTag("name").performTouchInput { down(Offset(20f, 20f)); advanceEventTime(80); up() }; waitForIdle(); assertEquals(1, tapped)
        hold(400, Offset(0f, -200f)); assertEquals(2, opened); assertEquals(1, tapped)
    }

    /** The name folds away to its logo while it is held: the finger is outside it then. */
    @Test fun nameFoldsAway() = runComposeUiTest {
        setContent { Page() }
        onNodeWithTag("name").performTouchInput { down(Offset(120f, 20f)); moveBy(Offset(1f, 0f), 500) }
        width = 44.dp; waitForIdle()
        onNodeWithTag("name").performTouchInput { moveBy(Offset(1f, 0f), 500); moveBy(Offset(-1f, 0f), 2300); up() }; waitForIdle()
        assertEquals(1, opened)
    }

    /** The box takes the focus while OK is still down, so its letting go never comes: each second hold did nothing. */
    @Test fun okHeldAgain() = runComposeUiTest {
        setContent { Page() }
        repeat(3) { n ->
            runOnIdle { box = false }; waitForIdle(); runOnIdle { name.requestFocus() }
            onRoot().performKeyInput { keyDown(Key.DirectionCenter); advanceEventTime(3300) }; waitForIdle()
            assertEquals(n + 1, opened)
            onRoot().performKeyInput { keyUp(Key.DirectionCenter) }
        }
        runOnIdle { box = false }; waitForIdle(); runOnIdle { name.requestFocus() }
        onRoot().performKeyInput { pressKey(Key.DirectionCenter, 500) }; waitForIdle(); mainClock.advanceTimeBy(4000); assertEquals(3, opened)
    }
}
