package com.streamlah

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.Polygon
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.test.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** The panels of a page, found from its picture ([panelsOf]), on pages drawn here. */
class PanelsTest {
    private fun draw(w: Int = 1000, h: Int = 1450, paper: Color = Color.WHITE, paint: Graphics2D.() -> Unit): BufferedImage {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB); val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = paper; g.fillRect(0, 0, w, h); g.paint(); g.dispose(); return img
    }
    private fun grey(img: BufferedImage) = Grey(img.width, img.height, ByteArray(img.width * img.height) { i -> val c = Color(img.getRGB(i % img.width, i / img.width)); ((c.red * 30 + c.green * 59 + c.blue * 11) / 100).toByte() })
    /** A framed panel with a drawing in it: lines and blots, the same each time, on white as manga's are. */
    private fun Graphics2D.panel(vararg at: Int, frame: Color = Color.BLACK, ground: Color = Color.WHITE) {
        val p = Polygon(IntArray(at.size / 2) { at[it * 2] }, IntArray(at.size / 2) { at[it * 2 + 1] }, at.size / 2); val b = p.bounds; val r = Random(at.sum().toLong())
        val was = clip; clip(p); color = ground; fill(p)
        repeat(14) { color = Color(r.nextInt(170), r.nextInt(170), r.nextInt(170)); val s = 30 + r.nextInt(90); fillOval(b.x + r.nextInt(b.width), b.y + r.nextInt(b.height), s, s); drawLine(b.x + r.nextInt(b.width), b.y, b.x + r.nextInt(b.width), b.y + b.height) }
        clip = was; color = frame; stroke = BasicStroke(5f); draw(p)
    }
    private fun found(img: BufferedImage, backwards: Boolean = true) = panelsOf(grey(img), backwards)
    /** Each panel's middle, in the page's pixels, is in the one drawn there. */
    private fun assertAt(img: BufferedImage, got: PagePanels, vararg boxes: List<Int>) {
        fun say() = got.all.joinToString { "${(it.left * img.width).toInt()},${(it.top * img.height).toInt()}-${(it.right * img.width).toInt()},${(it.bottom * img.height).toInt()}" }
        assertEquals(boxes.size, got.all.size, say())
        for ((p, b) in got.all.zip(boxes)) for ((a, z) in listOf(p.left * img.width to b[0], p.top * img.height to b[1], p.right * img.width to b[2], p.bottom * img.height to b[3])) assertTrue(abs(a - z) < 16, "$b: ${say()}")
    }

    @Test fun rowsThenSides() {
        val img = draw { panel(40, 40, 960, 40, 960, 450, 40, 450); panel(40, 480, 500, 480, 500, 900, 40, 900); panel(520, 480, 960, 480, 960, 900, 520, 900); panel(40, 930, 960, 930, 960, 1400, 40, 1400) }
        val a = listOf(40, 40, 960, 450); val l = listOf(40, 480, 500, 900); val r = listOf(520, 480, 960, 900); val z = listOf(40, 930, 960, 1400)
        assertAt(img, found(img), a, r, l, z); assertAt(img, found(img, backwards = false), a, l, r, z)
    }
    /** A gutter of eight pixels in a thousand, and one that leans. */
    @Test fun thinAndLeaning() {
        val img = draw { panel(40, 40, 960, 40, 960, 420, 40, 520); panel(40, 545, 960, 445, 960, 900, 40, 900); panel(40, 925, 496, 925, 496, 1400, 40, 1400); panel(510, 925, 960, 925, 960, 1400, 510, 1400) }
        assertAt(img, found(img), listOf(40, 40, 960, 520), listOf(40, 445, 960, 900), listOf(510, 925, 960, 1400), listOf(40, 925, 496, 1400))
        // Cut as the gutter leans: what is on its other side isn't in it.
        val first = found(img).all[0]; val y = first.ys.filterIndexed { i, _ -> first.xs[i] > .9f }.max() * img.height
        assertTrue(y < 445, "the first panel ends at $y on the right")
    }
    /** One high at a side, two beside it. */
    @Test fun highAtASide() {
        val img = draw { panel(600, 40, 960, 40, 960, 1400, 600, 1400); panel(40, 40, 570, 40, 570, 700, 40, 700); panel(40, 730, 570, 730, 570, 1400, 40, 1400) }
        assertAt(img, found(img), listOf(600, 40, 960, 1400), listOf(40, 40, 570, 700), listOf(40, 730, 570, 1400))
    }
    @Test fun blackPaper() {
        val img = draw(paper = Color.BLACK) { for (k in 0..2) panel(40, 40 + k * 460, 960, 40 + k * 460, 960, 470 + k * 460, 40, 470 + k * 460, frame = Color(230, 230, 230)) }
        val got = found(img); assertTrue(got.dark); assertAt(img, got, *Array(3) { k -> listOf(40, 40 + k * 460, 960, 470 + k * 460) })
    }
    /** A scan whose paper is grey, and speckled. */
    @Test fun greyPaper() {
        val img = draw(paper = Color(222, 220, 214)) { panel(40, 40, 960, 40, 960, 700, 40, 700, ground = Color(222, 220, 214)); panel(40, 730, 960, 730, 960, 1400, 40, 1400, ground = Color(222, 220, 214)) }
        val r = Random(1); repeat(900) { img.setRGB(r.nextInt(1000), r.nextInt(1450), Color(150, 150, 150).rgb) }
        assertAt(img, found(img), listOf(40, 40, 960, 700), listOf(40, 730, 960, 1400))
    }
    /** Somebody drawn across a gutter, a balloon over its end: cut where what is left of it goes. */
    @Test fun brokenOutOf() {
        val two: Graphics2D.() -> Unit = { panel(40, 40, 960, 40, 960, 700, 40, 700); panel(40, 730, 960, 730, 960, 1400, 40, 1400); color = Color(60, 60, 60) }
        val img = draw { two(); fillOval(300, 400, 300, 640) }
        assertAt(img, found(img), listOf(40, 40, 960, 700), listOf(40, 730, 960, 1400))
        val balloon = draw { two(); color = Color.WHITE; fillOval(700, 600, 262, 230); color = Color.BLACK; drawOval(700, 600, 262, 230) }
        assertAt(balloon, found(balloon), listOf(40, 40, 960, 700), listOf(40, 730, 960, 1400))
        // Most of it hidden: nothing is guessed.
        assertEquals(0, found(draw { two(); fillOval(120, 300, 780, 760) }).all.size)
    }
    /** Thin gutters (an American comic's), under a panel as wide as the page, with balloons out over them: clear from end to end, though their edges are hidden here and there. */
    @Test fun thinUnderBalloons() {
        fun Graphics2D.balloon(x: Int, y: Int, w: Int, h: Int) { color = Color.WHITE; fillOval(x, y, w, h); stroke = BasicStroke(2f); color = Color.BLACK; drawOval(x, y, w, h) }
        val img = draw {
            panel(0, 30, 1000, 30, 1000, 820, 0, 820); panel(40, 830, 330, 830, 330, 1400, 40, 1400); panel(340, 830, 660, 830, 660, 1400, 340, 1400); panel(670, 830, 960, 830, 960, 1400, 670, 1400)
            // Out at the top of one, its foot and side plain with the gutter.
            color = Color.WHITE; fillRect(60, 824, 250, 60); balloon(345, 1150, 180, 120); color = Color.WHITE; fillRect(332, 1180, 30, 60)
        }
        assertAt(img, found(img, false), listOf(0, 30, 1000, 820), listOf(40, 830, 330, 1400), listOf(340, 830, 660, 1400), listOf(670, 830, 960, 1400))
    }
    /** A tall panel beside two: what parts those two doesn't go through it, though a balloon lies over its own gutter. */
    @Test fun tallBesideTwo() {
        val img = draw { panel(520, 40, 960, 40, 960, 1400, 520, 1400); panel(40, 40, 490, 40, 490, 700, 40, 700); panel(40, 730, 490, 730, 490, 1400, 40, 1400); color = Color(60, 60, 60); fillOval(430, 200, 170, 200) }
        assertAt(img, found(img), listOf(520, 40, 960, 1400), listOf(40, 40, 490, 700), listOf(40, 730, 490, 1400))
    }
    /** An American comic's page: two leaning panels in white frames laid on a drawing as large as the page, somebody of it over one's frame. Each, then the drawing. */
    @Test fun laidOnADrawing() {
        val night = Color(70, 90, 100)
        fun Graphics2D.framed(vararg at: Int) { panel(*at, ground = Color(150, 160, 165)); color = Color.WHITE; stroke = BasicStroke(12f); drawPolygon(IntArray(at.size / 2) { at[it * 2] }, IntArray(at.size / 2) { at[it * 2 + 1] }, at.size / 2) }
        fun page(more: Graphics2D.() -> Unit = {}) = draw { panel(0, 0, 1000, 0, 1000, 1450, 0, 1450, ground = night); framed(30, -20, 585, -20, 535, 745, 40, 718); framed(585, -20, 975, -20, 925, 795, 535, 772); more() }
        val l = listOf(33, 0, 585, 745); val r = listOf(535, 0, 970, 795); val foot = listOf(0, 735, 1000, 1450)
        assertAt(page(), found(page(), false), l, r, foot); assertAt(page(), found(page()), r, l, foot)
        val over = page { color = Color(40, 120, 60); fillOval(760, 740, 70, 120) }; assertAt(over, found(over, false), l, r, foot)
        // A small one is a window, or a letter: nothing is laid there.
        assertEquals(0, found(draw { panel(0, 0, 1000, 0, 1000, 1450, 0, 1450, ground = night); framed(400, 500, 640, 500, 640, 760, 400, 760) }).all.size)
    }
    /** Nothing to tell apart: one drawing, blank paper, a window's white bars inside a panel, a webtoon's slice, a banner. */
    @Test fun whole() {
        assertEquals(0, found(draw { panel(40, 40, 960, 40, 960, 1400, 40, 1400) }).all.size)
        assertEquals(0, found(draw { }).all.size); assertEquals(0, found(draw(paper = Color.BLACK) { }).all.size)
        assertEquals(0, found(draw { panel(40, 40, 960, 40, 960, 1400, 40, 1400); for (x in listOf(300, 600)) { color = Color.WHITE; fillRect(x, 43, 24, 1354); color = Color.BLACK; drawLine(x, 43, x, 1397); drawLine(x + 24, 43, x + 24, 1397) } }).all.size)
        val rows: Graphics2D.() -> Unit = { panel(40, 40, 760, 40, 760, 900, 40, 900); panel(40, 950, 760, 950, 760, 1800, 40, 1800) }
        assertEquals(0, found(draw(800, 2600, paint = rows)).all.size); assertEquals(0, found(draw(1400, 400) { panel(20, 20, 680, 20, 680, 380, 20, 380); panel(720, 20, 1380, 20, 1380, 380, 720, 380) }).all.size)
    }
    /** Two pages in one picture: each by itself, the right one first where it is read from the right. */
    @Test fun twoPages() {
        val img = draw(2000, 1450) { for (x in listOf(0, 1000)) { panel(x + 60, 40, x + 940, 40, x + 940, 700, x + 60, 700); panel(x + 60, 730, x + 940, 730, x + 940, 1400, x + 60, 1400) } }
        val (l, r) = listOf(0, 1000).map { x -> listOf(listOf(x + 60, 40, x + 940, 700), listOf(x + 60, 730, x + 940, 1400)) }
        assertAt(img, found(img), *(r + l).toTypedArray()); assertAt(img, found(img, backwards = false), *(l + r).toTypedArray())
    }
    /** A downloaded page is only looked at; one that can't be read is shown whole. */
    @Test fun itsFileStays() = runBlocking {
        val dir = File(System.getProperty("java.io.tmpdir"), "streamlah-panels-${System.nanoTime()}").apply { mkdirs() }
        try {
            val f = File(dir, "0.img"); javax.imageio.ImageIO.write(draw { panel(40, 40, 960, 40, 960, 700, 40, 700); panel(40, 730, 960, 730, 960, 1400, 40, 1400) }, "png", f)
            val bytes = f.readBytes(); val at = f.lastModified(); val here = DesktopPlatform(dir, dir, CoroutineScope(Dispatchers.Unconfined))
            assertEquals(2, panelsIn(here, f.path, true).all.size)
            assertContentEquals(bytes, f.readBytes()); assertEquals(at, f.lastModified()); assertTrue(File(dir, "0.img").exists())
            File(dir, "1.img").writeText("not a picture"); assertEquals(0, panelsIn(here, File(dir, "1.img").path, true).all.size); assertEquals(0, panelsIn(here, File(dir, "none").path, true).all.size)
        } finally { dir.deleteRecursively() }
    }
    /** On to the next, back, past the end, and a page gone back to is at its last. */
    @Test fun steps() {
        fun of(n: Int) = PagePanels(List(n) { ComicPanel(floatArrayOf(0f, 1f, 1f), floatArrayOf(0f, 0f, 1f)) }, false)
        val s = PanelSteps(); assertFalse(s.step(0, 1)); s.found[0] = of(3); s.found[1] = PagePanels.Whole
        assertFalse(s.step(0, -1)); assertTrue(s.step(0, 1)); s.whole = true; assertTrue(s.step(0, 1)); assertFalse(s.whole); assertEquals(2, s.at(0)); assertFalse(s.step(0, 1))
        s.come(1, 1); s.settled(1); assertEquals(0, s.at(0)); assertFalse(s.step(1, 1)); s.come(0, -1); assertEquals(2, s.at(0)); s.settled(0); assertEquals(2, s.at(0)); assertTrue(s.step(0, -1)); assertEquals(1, s.at(0))
        // Not found yet: the first tap waits for them, the next goes on; one going back, or before its picture is there, doesn't wait.
        assertFalse(s.waits(5, 1, false)); assertFalse(s.waits(5, -1, true)); assertTrue(s.waits(5, 1, true)); assertFalse(s.waits(5, 1, true)); assertFalse(s.waits(1, 1, true))
    }
}
