package com.streamlah

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Vertical writing found on a page, laid as lines and read; a drawn page here, and with a Mac's reader where the app is installed. */
class VerticalTextTest {
    /** A page of two balloons, three columns each, down the page and right to left (Hiragino, as manga lettering is). */
    private fun page(): Grey? {
        val f = File(System.getenv("JA_PAGE") ?: "/tmp/pw-ja.png").takeIf { it.exists() } ?: return null
        return greyOf(pagePixels(f.readBytes()) ?: return null)
    }

    @Test fun findsColumns() {
        val g = page() ?: run { println("no page: skipped"); return }
        val cols = verticalColumns(g)
        println(cols.joinToString("\n") { "${it.box} ${it.chars.size} characters" })
        if (System.getenv("JA_PAGE") != null) return
        assertEquals(6, cols.size)
        assertEquals(listOf(3, 5, 5, 3, 4, 5), cols.sortedWith(compareBy({ it.box.t > 600 }, { -it.box.r })).map { it.chars.size })
        val balloons = balloonsOf(cols)
        assertEquals(2, balloons.size)
        assertTrue(balloons.all { b -> b.size == 3 && b.zipWithNext().all { (a, c) -> a.box.r > c.box.r } })
    }

    /** Traditional Chinese down a page as manga letters it (爸爸—— and 媽媽——): 媽 whole (its 女 beside its 馬), the long dash left out. */
    @Test fun wholeCharactersNoDash() {
        val font = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames
            .firstOrNull { it == "Hiragino Sans GB" || it == "Heiti TC" || it == "Noto Sans CJK TC" } ?: run { println("no font: skipped"); return }
        val img = java.awt.image.BufferedImage(1000, 700, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = java.awt.Color.WHITE; g.fillRect(0, 0, 1000, 700)
        g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = java.awt.Color.BLACK; g.font = java.awt.Font(font, java.awt.Font.BOLD, 60)
        for ((x, s) in listOf(300 to "媽", 120 to "爸")) {
            g.drawString(s, x, 160); g.drawString(s, x, 230)
            g.fillRect(x + 28, 250, 4, 110)
        }
        g.dispose()
        val grey = Grey(img.width, img.height, ByteArray(img.width * img.height) { i -> (img.getRGB(i % img.width, i / img.width) and 0xFF).toByte() })
        val cols = verticalColumns(grey).sortedByDescending { it.box.r }
        println(cols.joinToString("\n") { "${it.box} ${it.chars}" })
        assertEquals(2, cols.size)
        assertEquals(listOf(2, 2), cols.map { it.chars.size })
        assertTrue(cols[0].box.l <= 305 && cols[0].box.r >= 355, "媽 whole: ${cols[0].box}")
    }

    @Test fun laid() {
        assertEquals("ちょっとー…", laidLine("ちょっと|:"))
        assertEquals("すごーい", laidLine("すご1い"))
        assertEquals("Hello1", laidLine("Hello1"))
        val g = Grey(3, 2, byteArrayOf(0, 127, -1, 10, 20, 30))
        val b = bmpOf(g)
        assertEquals('B'.code.toByte(), b[0]); assertEquals(14 + 40 + 1024 + 4 * 2, b.size)
    }

    /** Read whole, as the app reads a Japanese page, with a Mac's Vision (the installed app's pagewords). */
    @Test fun readsDown() = runBlocking {
        val native = listOf(System.getenv("NATIVE"), "${System.getProperty("user.home")}/Applications/StreamLah Translate.app/Contents/app/resources/native")
            .firstOrNull { it != null && File(it, "pagewords").exists() } ?: run { println("no pagewords: skipped"); return@runBlocking }
        val f = File(System.getenv("JA_PAGE") ?: "/tmp/pw-ja.png").takeIf { it.exists() } ?: return@runBlocking
        System.setProperty("streamlah.native", native)
        val dir = kotlin.io.path.createTempDirectory("down").toFile()
        val page = File(dir, "page.png"); f.copyTo(page)
        val p = DesktopPlatform(dir, dir, kotlinx.coroutines.GlobalScope)
        val lang = System.getenv("PAGE_LANG") ?: "ja"
        val across = p.pageWords(page.path, lang).orEmpty()
        val words = withVertical(p, page.path, lang, across) { p.pageWords(it, lang) }
        println("across: ${across.map { it.text }}\ndown: " + words.joinToString(" | ") { "${it.x},${it.y} ${it.w}x${it.h} ${it.lines}: ${it.text}" })
        if (System.getenv("JA_PAGE") == null) {
            assertEquals(listOf("本当にあの攻撃を受けたのか", "無事でいられるはずがない"), words.sortedBy { it.y }.map { it.text })
        }
        dir.deleteRecursively()
    }

    /** Read whole with Tesseract, as Windows and Linux read it (its Mac parts in the tests; its Japanese fetched the first time). */
    @Test fun readsDownWithTesseract() = runBlocking {
        val f = File(System.getenv("JA_PAGE") ?: "/tmp/pw-ja.png").takeIf { it.exists() } ?: return@runBlocking
        val dir = kotlin.io.path.createTempDirectory("down2").toFile()
        val page = File(dir, "page.png"); f.copyTo(page)
        val p = DesktopPlatform(dir, dir, kotlinx.coroutines.GlobalScope)
        val t = TesseractPageWords(File(System.getProperty("java.io.tmpdir"), "streamlah-tessdata")) { url ->
            val c = java.net.URI(url).toURL().openConnection() as java.net.HttpURLConnection
            if (c.responseCode == 200) c.inputStream.readBytes() else null
        }
        val across = t.words(page.path, "ja").orEmpty()
        val words = withVertical(p, page.path, "ja", across) { t.words(it, "ja") }
        println("tesseract down: " + words.joinToString(" | ") { "${it.x},${it.y} ${it.w}x${it.h} ${it.lines}: ${it.text}" })
        if (System.getenv("JA_PAGE") == null) assertEquals(2, words.count { "攻撃" in it.text || "無事" in it.text || "はず" in it.text })
        dir.deleteRecursively()
    }
}
