package com.streamlah

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlin.test.*

/** Liquid glass that moves (Discord, KnightX): the open tab's drop goes with the finger, and a menu grows out of where it was asked for. */
@OptIn(ExperimentalTestApi::class)
class GlassMoveTest {
    private val spots = mapOf("a" to (0f to 48f), "b" to (52f to 48f), "c" to (104f to 48f))
    @Test fun dropDrawnOut() {
        val still = dropOf(52f, 48f, 52f, 48f); assertEquals(52f, still.left); assertEquals(48f, still.width); assertEquals(48f, still.height)
        val right = dropOf(0f, 48f, 52f, 48f); assertEquals(0f, right.left); assertTrue(right.right > 60f && right.right < 80f, "$right"); assertTrue(right.height < 48f)
        val left = dropOf(104f, 48f, 0f, 48f); assertTrue(left.left < 104f && left.left >= 104f - 48 * .6f - .01f); assertEquals(152f, left.right)
        assertEquals("a", tabNear(spots, -20f)); assertEquals("b", tabNear(spots, 80f)); assertEquals("c", tabNear(spots, 900f)); assertNull(tabNear(emptyMap<String, Pair<Float, Float>>(), 1f))
    }
    /** Along the tabs the finger pulls, and what lies beneath isn't pressed; a tap, a pull up and a quick pull on Home are left to the tabs. */
    @Test fun fingerAlong() = runComposeUiTest {
        val pulled = ArrayList<Float>(); val let = ArrayList<Boolean>(); var taps = 0; var swiped = 0f
        setContent { Box(Modifier.testTag("bar").size(300.dp, 60.dp).pointerInput(Unit) { slidesAlong({ it < 100.dp.toPx() }, { pulled += it }, { let += it }) }) {
            Box(Modifier.size(100.dp, 60.dp).pointerInput(Unit) { detectHorizontalDragGestures { c, d -> c.consume(); swiped += d } }); Box(Modifier.fillMaxSize().padding(start = 100.dp).pointerInput(Unit) { detectTapGestures { taps++ } }) } }
        val bar = onNodeWithTag("bar")
        bar.performTouchInput { down(Offset(150f, 30f)); up() }; waitForIdle(); assertEquals(1, taps); assertTrue(pulled.isEmpty())
        bar.performTouchInput { down(Offset(150f, 30f)); for (x in 160..280 step 10) moveTo(Offset(x.toFloat(), 30f)); up() }; waitForIdle()
        assertEquals(1, taps); assertEquals(listOf(true), let); assertEquals(280f, pulled.last())
        // Up over the page: not this.
        pulled.clear(); let.clear(); bar.performTouchInput { down(Offset(150f, 50f)); for (y in 40 downTo 0 step 10) moveTo(Offset(152f, y.toFloat())); up() }; waitForIdle(); assertTrue(pulled.isEmpty() && let.isEmpty())
        // Home: a quick pull is for the next category; held a moment first, the drop goes along.
        bar.performTouchInput { down(Offset(20f, 30f)); for (x in 30..90 step 10) moveTo(Offset(x.toFloat(), 30f), delayMillis = 8); up() }; waitForIdle(); assertTrue(pulled.isEmpty()); assertTrue(swiped > 0f)
        swiped = 0f; bar.performTouchInput { down(Offset(20f, 30f)); advanceEventTime(HOME_HOLD_MS + 60); for (x in 30..250 step 10) moveTo(Offset(x.toFloat(), 30f), delayMillis = 8); up() }; waitForIdle(); assertEquals(250f, pulled.last()); assertEquals(0f, swiped)
    }
    /** Out of where it was asked for: small by that place at first, whole where it lies in the end. */
    @Test fun menuGrows() = runComposeUiTest {
        mainClock.autoAdvance = false; val on = MutableTransitionState(false)
        setContent { Box(Modifier.size(300.dp).background(Color.Black).testTag("page")) { androidx.compose.animation.AnimatedVisibility(on, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
            Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { Box(growsFrom(Offset(30f, 30f)).size(200.dp, 100.dp).background(Color.White)) } } } }
        fun white(x: Int, y: Int) = onNodeWithTag("page").captureToImage().toPixelMap()[x, y].red
        runOnIdle { on.targetState = true }; mainClock.advanceTimeBy(48)
        assertTrue(white(150, 290) < .2f, "It is whole at once"); mainClock.advanceTimeBy(32); assertTrue((90..150 step 5).any { white(60, it) > .1f } && white(150, 250) < .1f, "It doesn't come out of where it was asked for"); mainClock.advanceTimeBy(2000); assertTrue(white(150, 290) > .9f); assertTrue(white(60, 210) > .9f); assertTrue(white(30, 30) < .1f)
        runOnIdle { on.targetState = false }; mainClock.advanceTimeBy(120); assertTrue(white(240, 295) < .9f); mainClock.advanceTimeBy(1000); assertTrue(white(150, 290) < .1f)
    }
    /** Only menus and questions; not a list of streams, nor notes. */
    @Test fun shortOnes() {
        assertTrue(menuOf("x", null, listOf(Doing("a", Icons.play) {}), art = null).short); assertFalse(Sheet("x", null, List(30) { "a" to {} }).short)
        assertTrue(GlassStyle().moves)
    }
}
