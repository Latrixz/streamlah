package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.*

/**
 * Issue 41's opening animation (Opening.kt): over the app while it plays, gone at its end with the app seen; a touch ends it at
 * once; turned off, never there. LOOKS=<folder> draws its moments on a phone and a TV.
 */
@OptIn(ExperimentalTestApi::class)
class OpeningTest {
    private val app = Color(0xFF2266DD)
    private fun ComposeUiTest.open(w: Int, h: Int, off: Boolean = false): Store {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val dir = File.createTempFile("opening", "").apply { delete(); mkdirs() }
        val store = Store(DesktopPlatform(dir, File("/tmp/none"), scope), scope); val nav = Nav()
        runBlocking { store.start().join() }
        if (off) store.setPrefs { it.copy(app = it.app.copy(opening = false)) }
        Opening.replay()
        mainClock.autoAdvance = false
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType()) {
            Box(Modifier.size(w.dp, h.dp).background(app)) { if (Opening.due) OpeningScreen(store, nav) }
        } }
        return store
    }
    private fun ComposeUiTest.middle(): Color { val p = onRoot().captureToImage().toPixelMap(); return p[p.width / 2, p.height / 8] }
    private fun ComposeUiTest.shot(name: String) { System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
    private fun ComposeUiTest.to(ms: Long) { mainClock.advanceTimeBy(ms); waitForIdle() }

    private fun plays(where: String, w: Int, h: Int) = runComposeUiTest {
        open(w, h)
        var at = 0L
        for (ms in listOf(16L, 400, 800, 1000, 1300, 1700, 2100, 2650, 2850, 3050, 3300)) { to(ms - at); at = ms; shot("opening-$where-$ms")
            if (ms < 2500) { assertTrue(Opening.due); assertNotEquals(app, middle(), "the app showed at $ms") } }
        to(4000 - at); shot("opening-$where-end")
        assertFalse(Opening.due); assertEquals(app, middle())
    }
    @Test fun phone() = plays("phone", 390, 844)
    @Test fun tv() = plays("tv", 960, 540)

    @Test fun touchEndsIt() = runComposeUiTest {
        open(390, 844); to(600); assertTrue(Opening.due)
        onRoot().performTouchInput { click(center) }; to(400)
        assertFalse(Opening.due); assertEquals(app, middle())
    }
    @Test fun offNeverShows() = runComposeUiTest {
        open(390, 844, off = true); to(50)
        assertFalse(Opening.due); assertEquals(app, middle())
    }
}
