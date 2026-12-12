package com.streamlah

import androidx.compose.ui.graphics.toPixelMap
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A long manhwa page read in pieces as Skia reads them (computers, iPhone): each row where it is, as wide as the page. */
class TallPageTest {
    @Test fun piecesOfALongPage() = runBlocking {
        // 800 by 30000, a band of red every 1000 rows (its first 10), white otherwise.
        val surface = Surface.makeRasterN32Premul(800, 30_000)
        surface.canvas.clear(0xFFFFFFFF.toInt())
        val red = Paint().apply { color = 0xFFFF0000.toInt() }
        for (y in 0 until 30_000 step 1000) surface.canvas.drawRect(Rect.makeXYWH(0f, y.toFloat(), 800f, 10f), red)
        val file = File.createTempFile("long", ".png").apply { deleteOnExit(); writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        surface.close()
        assertEquals(800 to 30_000, pageDims(file.path))
        val cuts = pieces(800, 30_000, 1080)!!
        val third = cuts[3]
        val piece = pagePiece(file.path, third.first, third.last + 1, 1080)!!
        // Not blown up nor shrunk: 800 across, as many rows as it has.
        assertEquals(800, piece.width); assertEquals(third.last + 1 - third.first, piece.height)
        val px = piece.toPixelMap()
        for (y in 0 until piece.height) {
            val row = third.first + y
            val isRed = px[400, y].green < .5f
            assertEquals(row % 1000 < 10, isRed, "row $row")
        }
        assertTrue(cuts.size > 1)
    }
}
