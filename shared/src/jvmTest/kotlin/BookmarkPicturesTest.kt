package com.streamlah

import kotlinx.coroutines.*
import org.jetbrains.skia.*
import java.io.File
import kotlin.test.*

/** Bookmarks' pictures (Lims, Discord): a manga page's square from where it was on screen, kept on the device, into a backup and back, let go when their bookmark goes. */
class BookmarkPicturesTest {
    private val dir = File.createTempFile("marks", "").let { it.delete(); it.mkdirs(); it }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @AfterTest fun done() { scope.cancel(); dir.deleteRecursively() }

    /** A long page, red at its top, blue below its middle. */
    private fun page(): String {
        val s = Surface.makeRasterN32Premul(400, 1600)
        s.canvas.drawRect(Rect.makeWH(400f, 800f), Paint().apply { color = 0xFFFF0000.toInt() })
        s.canvas.drawRect(Rect.makeXYWH(0f, 800f, 400f, 800f), Paint().apply { color = 0xFF0000FF.toInt() })
        val f = File(dir, "page.png"); f.writeBytes(s.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes); return f.path
    }
    private fun middle(path: String): Pair<Int, Pair<Int, Int>> {
        val i = Image.makeFromEncoded(File(path).readBytes())
        val b = Bitmap.makeFromImage(i)
        return b.getColor(i.width / 2, i.height / 2) to (i.width to i.height)
    }

    @Test fun keptBackedUpAndLetGo() = runBlocking<Unit> {
        val p = DesktopPlatform(dir, dir, scope)
        val key = "main|S|/t|abc@3"
        // Three quarters down the page: the blue, a square as wide as the page, no wider than the card's.
        assertTrue(BookmarkPictures.ofPage(p, key, page(), .75f))
        val at = BookmarkPictures.path(p, key)!!
        val (colour, size) = middle(at)
        assertEquals(360 to 360, size); assertTrue(Color.getB(colour) > 200 && Color.getR(colour) < 60, Integer.toHexString(colour))
        // At its top: the red.
        assertTrue(BookmarkPictures.ofPage(p, "main|S|/t|abc@1", page(), 0f))
        assertTrue(Color.getR(middle(BookmarkPictures.path(p, "main|S|/t|abc@1")!!).first) > 200)
        // Into a backup's files and back, where it isn't here.
        val files = BookmarkPictures.forBackup(p, listOf(key, "main|S|/t|none@9"))
        assertEquals(1, files.size); assertTrue(files.keys.single().startsWith("bookmark-"))
        val bytes = File(at).readBytes()
        File(at).delete()
        BookmarkPictures.restore(p, files + ("bookmark-../x.jpg" to "AAAA"))
        assertContentEquals(bytes, File(at).readBytes())
        assertFalse(File(dir, "x.jpg").exists())
        // The other's bookmark gone: its picture let go, this one's kept.
        BookmarkPictures.sweep(p, listOf(key))
        assertTrue(File(at).exists()); assertFalse(File(BookmarkPictures.path(p, "main|S|/t|abc@1")!!).exists())
        BookmarkPictures.forget(p, key); assertFalse(File(at).exists())
    }
}
