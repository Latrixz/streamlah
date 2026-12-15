package com.streamlah

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.*

/**
 * Manga pages that move (an AVIF sequence, as Toomics' and some official scanlations' have; a GIF) are read a picture at a
 * time, with how long each shows, for the reader to play; a still one is left to Coil, as before.
 * MOVING_MPV=1 reads the AVIF with the player, as on Windows and Linux (run alone: the Mac's way is chosen once).
 */
class MovingPagesTest {
    init {
        if (System.getenv("MOVING_MPV") != null) { System.setProperty("streamlah.noapple", "1"); System.setProperty("streamlah.native", File("../desktopApp/native/macos").absolutePath) }
    }
    private fun file(n: String) = File(javaClass.getResource("/moving/$n")!!.toURI())

    @Test fun known() {
        assertTrue(isAvifSequence(file("four.avif").readBytes())); assertTrue(mayMove(file("four.avif").readBytes()))
        assertFalse(isAvifSequence(file("still.avif").readBytes())); assertFalse(mayMove(file("still.avif").readBytes()))
        assertTrue(mayMove(file("four.gif").readBytes()))
        // AVIF, moving or still, for Android's own reading of it; a GIF isn't.
        assertTrue(isAvif(file("four.avif").readBytes())); assertTrue(isAvif(file("still.avif").readBytes())); assertFalse(isAvif(file("four.gif").readBytes()))
        // An animated WebP says so in its VP8X chunk.
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBPVP8X\u000a\u0000\u0000\u0000\u0002".map { it.code.toByte() }.toByteArray() + ByteArray(12)
        assertTrue(isMovingWebp(webp)); assertFalse(isMovingWebp(webp.copyOf().also { it[20] = 0 }))
    }

    @Test fun avifSequence() = runBlocking {
        val f = assertNotNull(pageFrames(file("four.avif").path, 1080))
        assertEquals(4, f.pictures.size); assertEquals(64, f.pictures[0].width); assertEquals(96, f.pictures[0].height)
        assertTrue(f.ms.all { it in 200..300 }, f.ms.toString())
        assertNull(pageFrames(file("still.avif").path, 1080))
    }

    @Test fun gif() = runBlocking {
        val f = assertNotNull(pageFrames(file("four.gif").path, 32))
        assertEquals(4, f.pictures.size); assertEquals(32, f.pictures[0].width); assertEquals(48, f.pictures[0].height)
    }

    @Test fun avifSizes() {
        // A webtoon's page 1440 by 2120 on a phone 1080 across; a poster cut to its frame covers it; never larger than it is.
        assertEquals(1080 to 1590, avifSize(1440, 2120, 1080, null))
        assertEquals(1080 to 1590, avifSize(1440, 2120, 1080, 16384))
        assertEquals(300 to 441, avifSize(1440, 2120, 300, 300, fills = true)); assertEquals(203 to 300, avifSize(1440, 2120, 300, 300))
        assertEquals(1440 to 2120, avifSize(1440, 2120, 4000, null)); assertEquals(1440 to 2120, avifSize(1440, 2120, null, null))
    }

    @Test fun budget() {
        // Many large pictures are made smaller to fit, never wider than shown.
        val (w, h) = movingSize(1600, 2400, 1080, 90); assertTrue(w * h * 4L * 90 <= MOVING_BYTES, "$w x $h"); assertTrue(w <= 1080)
        assertEquals(720 to 1000, movingSize(720, 1000, 1080, 4))
        assertTrue(movingPicks(300).size <= MOVING_FRAMES); assertEquals(300, movingPicks(300).sumOf { it.count() })
    }
}
