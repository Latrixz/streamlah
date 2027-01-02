package com.streamlah

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AmbientTest {
    /** A background made once is drawn as it is each frame, not copied and sent to the graphics chip again (Windows: lag, then a crash). */
    @Test fun bakedOnce() {
        val b = ImageBitmap(64, 36).uploaded()
        assertTrue(b.asSkiaBitmap().isImmutable)
    }
    /** A small cover behind a whole window is smooth, not in hard squares (the owner's screenshot: MangaBaka's are often 256 wide). */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun smallCoverIsSmooth() = androidx.compose.ui.test.runComposeUiTest {
        val f = java.io.File.createTempFile("cover", ".png").apply { deleteOnExit() }
        // Eight across: dark and light by turns.
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(8, 12, java.awt.image.BufferedImage.TYPE_INT_RGB).apply { for (x in 0 until 8) for (y in 0 until 12) setRGB(x, y, if (x % 2 == 0) 0x202020 else 0xE0E0E0) }, "png", f)
        val scope = CoroutineScope(Dispatchers.Unconfined); val t = Title("A", "1", BAKA, "file://" + f.path, null, MangaParts.KIND); var got: androidx.compose.runtime.State<ImageBitmap?>? = null
        setContent { CompositionLocalProvider(LocalStore provides androidx.compose.runtime.remember { Store(DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), scope), scope) }) { got = rememberAmbient { Light(t, t.poster!!, true, centre = true) } } }
        waitUntil(timeoutMillis = 15_000) { got?.value != null }
        val p = got!!.value!!.toPixelMap(); val y = p.height / 10; val row = (0 until p.width).map { p[it, y].red }
        val jump = row.zipWithNext { a, b -> abs(a - b) }.max()
        assertTrue(p.width >= 640 && row.max() - row.min() > .2f, "Not the cover: ${p.width}, ${row.min()} to ${row.max()}"); assertTrue(jump < .05f, "In hard squares: $jump from one dot to the next")
    }
    /** A page's light goes from one colour to the next without a jump, also where another comes while the last is still coming in; at the end it is the last. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun lightsFlow() = androidx.compose.ui.test.runComposeUiTest {
        fun plain(c: Color) = ImageBitmap(64, 36).also { androidx.compose.ui.graphics.Canvas(it).drawRect(androidx.compose.ui.geometry.Rect(0f, 0f, 64f, 36f), androidx.compose.ui.graphics.Paint().apply { color = c }) }
        val reds = listOf(0f, 1f, .1f, .9f).map { plain(Color(it, 0f, 0f)) }; val picture = androidx.compose.runtime.mutableStateOf<ImageBitmap?>(reds[0]); mainClock.autoAdvance = false
        val real = DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), CoroutineScope(Dispatchers.Unconfined)); val store = Store(real, CoroutineScope(Dispatchers.Unconfined)); store.setPrefs { it.copy(graphics = Graphics.Full) }
        setContent { CompositionLocalProvider(LocalStore provides store) { Box(Modifier.testTag("page").size(80.dp, 45.dp).ambient(picture)) } }
        fun red() = onNodeWithTag("page").captureToImage().toPixelMap()[40, 20].red
        mainClock.advanceTimeBy(2000); assertTrue(red() < .02f); val seen = ArrayList<Float>()
        // Another each 320 ms, a third of the way in.
        for (x in reds.drop(1)) { runOnIdle { picture.value = x }; repeat(20) { mainClock.advanceTimeBy(16); seen += red() } }
        repeat(80) { mainClock.advanceTimeBy(16); seen += red() }
        assertTrue(seen.zipWithNext { a, b -> abs(a - b) }.max() < .06f, "$seen"); assertTrue(seen.max() > .15f); assertEquals(.9f, seen.last(), .01f)
    }
}
