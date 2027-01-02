package com.streamlah

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * A page of the system's browser drawn in StreamLah's own window (a Mac's, Windows'): a site's check that wants a person, answered
 * here, as CloudStream shows its own, rather than in a window of its own. The page stays out of sight in the browser;
 * its pictures come here as they change, and the person's pointer goes back to it.
 */
interface PageInside {
    val title: String
    /** What it shows now; null until its first picture. */
    val frame: ImageBitmap?
    /** The room it has here, in points. */
    fun size(width: Int, height: Int)
    /** The person's pointer: "move", "down", "drag" or "up", at [x], [y] points from its top left. */
    fun pointer(kind: String, x: Float, y: Float)
    fun scroll(x: Float, y: Float, dx: Float, dy: Float)
    /** The person closed it, as they would its window. */
    fun shut()
}

@Composable
fun InsidePanel(page: PageInside) {
    val store = LocalStore.current; val type = LocalType.current
    store.platform.BackHandler(true) { page.shut() }
    // Over everything, and nothing beneath it takes a click meanwhile.
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .62f)).pointerInput(Unit) { detectTapGestures {} }, Alignment.Center) {
        val w = minOf(maxWidth - 48.dp, 980.dp); val h = minOf(maxHeight - 120.dp, 720.dp)
        Column(Modifier.width(w).background(Ink.raised, RoundedCornerShape(18.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(page.title, type.label, Modifier.weight(1f), 2)
                Box(Modifier.size(36.dp).pressable(18.dp) { page.shut() }, Alignment.Center) { Icon(Icons.close, 18.dp) }
            }
            val inner = w - 24.dp
            LaunchedEffect(page, inner, h) { page.size(inner.value.toInt(), h.value.toInt()) }
            Box(Modifier.size(inner, h).testTag("inside page").clip(RoundedCornerShape(10.dp)).background(Ink.line).pointerInput(page) {
                awaitPointerEventScope {
                    var moved = 0L
                    while (true) {
                        val e = awaitPointerEvent()
                        val c = e.changes.firstOrNull() ?: continue
                        val x = c.position.x / density; val y = c.position.y / density
                        when (e.type) {
                            PointerEventType.Press -> page.pointer("down", x, y)
                            PointerEventType.Release -> page.pointer("up", x, y)
                            // A few a second are enough for a check to see a person's hand.
                            PointerEventType.Move -> if (c.uptimeMillis - moved >= 30) { moved = c.uptimeMillis; page.pointer(if (c.pressed) "drag" else "move", x, y) }
                            PointerEventType.Scroll -> page.scroll(x, y, c.scrollDelta.x * 40, c.scrollDelta.y * 40)
                        }
                        c.consume()
                    }
                }
            }, Alignment.Center) {
                page.frame?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) } ?: Busy()
            }
        }
    }
}

/**
 * An extension's own page with the whole screen its own (a game), on a computer: the browser's window laid over this
 * part of StreamLah's window, so it runs as a page in view does, its keyboard and sound its own, and moves with it.
 */
interface DockedPage {
    val title: String
    /** Where it is in StreamLah's window, in its pixels from the top left. */
    fun place(x: Float, y: Float, width: Float, height: Float)
    /** The person closed it. */
    fun shut()
}

@Composable
fun DockedPanel(page: DockedPage) {
    val store = LocalStore.current; val type = LocalType.current
    store.platform.BackHandler(true) { page.shut() }
    Column(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures {} }) {
        // Clear of a Mac's window buttons, at its top left.
        Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 84.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(page.title, type.label.copy(color = Color.White), Modifier.weight(1f), 1)
            Box(Modifier.size(40.dp).pressable(20.dp) { page.shut() }.semantics { contentDescription = tr("Close") }, Alignment.Center) { Icon(Icons.close, 18.dp, Color.White) }
        }
        Box(Modifier.fillMaxSize().testTag("docked page").onGloballyPositioned { c -> val at = c.positionInWindow(); page.place(at.x, at.y, c.size.width.toFloat(), c.size.height.toFloat()) }, Alignment.Center) { Busy() }
    }
}
