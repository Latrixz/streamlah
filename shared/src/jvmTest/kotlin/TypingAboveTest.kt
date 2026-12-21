package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class TypingAboveTest {
    /** A phone held sideways (360 high, keyboard 256): the bar, wherever the field is, from the keyboard's first frame. Held upright: only when the keyboard has settled over the field. */
    @Test fun wantedWhenRoomIsShort() {
        val room = 170f
        assertTrue(TypingAbove.wanted(ime = 0, target = 256, window = 360, fieldBottom = 50f, room = room), "coming, sideways")
        assertTrue(TypingAbove.wanted(ime = 256, target = 256, window = 360, fieldBottom = 50f, room = room), "up, sideways")
        assertFalse(TypingAbove.wanted(ime = 100, target = 0, window = 360, fieldBottom = 50f, room = room), "going")
        assertFalse(TypingAbove.wanted(ime = 0, target = 300, window = 800, fieldBottom = 780f, room = room), "upright, still coming: the page may move it up")
        assertFalse(TypingAbove.wanted(ime = 300, target = 300, window = 800, fieldBottom = 480f, room = room), "upright, the field above it")
        assertTrue(TypingAbove.wanted(ime = 300, target = 300, window = 800, fieldBottom = 780f, room = room), "upright, the field under it")
        assertFalse(TypingAbove.wanted(ime = 0, target = 0, window = 360, fieldBottom = 50f, room = room), "no keyboard")
        // An iPhone Pro Max sideways: 230 left above the keyboard and the field in sight, the bar all the same.
        assertFalse(TypingAbove.wanted(ime = 210, target = 210, window = 440, fieldBottom = 120f, room = room), "a tall window's room, not sideways")
        assertTrue(TypingAbove.wanted(ime = 210, target = 210, window = 440, fieldBottom = 120f, room = room, sideways = true), "sideways")
    }

    /** A touch in the bar puts the field's cursor there, a hold chooses the word, and what is typed shows in it at once. */
    @Test fun barMovesTheCursor() = runComposeUiTest {
        val text = TextFieldState("Frieren beyomd journey's end", TextRange(28))
        val typed = Typed(text).apply { hint = "Search"; icon = Icons.search }
        val dir = File("/tmp/typing-above-test").apply { deleteRecursively(); mkdirs() }
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val store = Store(DesktopPlatform(dir, File("/tmp/none"), scope), scope)
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType()) { Box(Modifier.size(810.dp, 360.dp).background(Ink.base)) { TypingBar(typed) } } }
        val bar = onNodeWithTag("typing-above")
        bar.assertExists()
        // Tapped near the start of the words: the cursor goes there, the field's own.
        bar.performTouchInput { click(androidx.compose.ui.geometry.Offset(70.dp.toPx(), centerY)) }
        waitForIdle()
        assertTrue(text.selection.collapsed && text.selection.start in 1..6, "cursor near the start, was ${text.selection}")
        // Held on "beyomd": the word chosen.
        val at = text.text.indexOf("beyomd")
        bar.performTouchInput { longClick(androidx.compose.ui.geometry.Offset(70.dp.toPx() + (at + 2) * 9.dp.toPx(), centerY)) }
        waitForIdle()
        assertFalse(text.selection.collapsed, "a word chosen, was ${text.selection}")
        // Its end handle dragged to the end of the words: the choice goes on to there, its start where it was.
        val chosen = text.selection
        bar.performTouchInput { val y = centerY; val from = androidx.compose.ui.geometry.Offset(70.dp.toPx() + (chosen.max) * 9.dp.toPx(), y)
            down(from); moveTo(from + androidx.compose.ui.geometry.Offset(4.dp.toPx(), 0f)); moveTo(androidx.compose.ui.geometry.Offset(width - 80.dp.toPx(), y)); up() }
        waitForIdle()
        assertEquals(chosen.min, text.selection.min, "start stayed")
        assertEquals(text.text.length, text.selection.max, "end dragged to the end")
        // A touch elsewhere, then a double touch on "Frieren": the word chosen, as a phone's own field does.
        bar.performTouchInput { click(androidx.compose.ui.geometry.Offset(width - 80.dp.toPx(), centerY)) }
        mainClock.advanceTimeBy(1000)
        bar.performTouchInput { doubleClick(androidx.compose.ui.geometry.Offset(70.dp.toPx() + 20.dp.toPx(), centerY)) }
        waitForIdle()
        assertEquals(TextRange(0, 7), text.selection, "Frieren chosen by a double touch")
        // Fixed in the field: shown at once in the bar.
        text.edit { replace(at, at + 6, "beyond") }
        waitForIdle()
        File("/tmp/looks").mkdirs()
        javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("/tmp/looks/typing-above.png"))
        assertEquals("Frieren beyond journey's end", text.text.toString())
        // Typed on at the end, a letter at a time: the cursor is past the words as last laid out until they are laid out again (it crashed on a phone).
        repeat(12) { text.edit { append("s"); selection = TextRange(length) }; mainClock.advanceTimeByFrame() }
        waitForIdle()
        assertEquals(40, text.selection.start)
    }
}
