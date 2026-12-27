package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The manga reader's own reckoning: a scan's margins, its settings as they sync. */
class ReaderTest {
    /** A page [w] by [h], [ground] around a drawing from [l],[t] to [r],[b] (exclusive). */
    private fun page(w: Int, h: Int, ground: Int, ink: Int, l: Int, t: Int, r: Int, b: Int): (Int, Int) -> Int = { x, y -> if (x in l until r && y in t until b) ink else ground }

    /** A long manhwa page is read in pieces where read whole it would be shrunk: the 800 by 30000 of a user's, on a phone 1080 across. */
    @Test fun longPagesInPieces() {
        val cuts = pieces(800, 30_000, 1080)!!
        // Each piece no taller than 4096 shown (800 across, as it is), together every row once.
        assertEquals(8, cuts.size); assertEquals(0, cuts.first().first); assertEquals(29_999, cuts.last().last)
        cuts.zipWithNext().forEach { (a, b) -> assertEquals(a.last + 1, b.first) }
        // What fits whole stays whole: an ordinary page, a slice up to 8192 shown, one shown narrower than it is.
        assertEquals(null, pieces(800, 1200, 1080)); assertEquals(null, pieces(1080, 8192, 1080)); assertEquals(null, pieces(800, 0, 1080))
        assertTrue(pieces(1080, 8193, 1080) != null)
        assertEquals(null, pieces(2000, 15_000, 1080))
        // Team X's 750 by 11287, blurred on a phone whose graphics hold 8192: in pieces, each as sharp as the page.
        assertEquals(3, pieces(750, 11_287, 1080)!!.size); assertTrue(pieces(2000, 20_000, 1080) != null)
        assertEquals(800, pieceWidth(800, 1080)); assertEquals(1080, pieceWidth(2000, 1080)); assertEquals(5000, pieceHeight(800, 5000, 800))
    }
    @Test fun whiteMargins() {
        val c = bordersOf(400, 600, page(400, 600, 0xFFFFFFFF.toInt(), 0xFF202020.toInt(), 40, 60, 360, 540))
        // What is left is the drawing, with a sliver (1/200) of margin kept.
        assertEquals(38 / 400f, c.left, .003f); assertEquals(57 / 600f, c.top, .003f)
        assertEquals((400 - 362) / 400f, c.right, .003f); assertEquals((600 - 543) / 600f, c.bottom, .003f)
        assertEquals(400f / 600f * (1 - c.left - c.right) / (1 - c.top - c.bottom), c.shape(400f / 600f))
    }
    @Test fun blackMarginsAndStrayDots() {
        val drawing = page(300, 400, 0xFF000000.toInt(), 0xFFE0E0E0.toInt(), 30, 20, 270, 380)
        // A speck in the margin, as scans have: still margin.
        val c = bordersOf(300, 400) { x, y -> if (x == 150 && y == 5) 0xFFFFFFFF.toInt() else drawing(x, y) }
        assertTrue(c.top > .03f && c.left > .08f, "$c")
    }
    @Test fun nothingToCut() {
        // A drawing to its edges, a coloured ground, a page that is all margin, a light drawing that would leave too little.
        assertEquals(Crop.None, bordersOf(200, 300, page(200, 300, 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0, 0, 200, 300)))
        assertEquals(Crop.None, bordersOf(200, 300, page(200, 300, 0xFF3366CC.toInt(), 0xFF000000.toInt(), 20, 20, 180, 280)))
        assertEquals(Crop.None, bordersOf(200, 300) { _, _ -> 0xFFFFFFFF.toInt() })
        assertEquals(Crop.None, bordersOf(200, 300, page(200, 300, 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 90, 100, 110, 200)))
    }
    /** A tap's zone: back or on at the sides (swapped when read from the right) or at the top and bottom; the middle, and everywhere when off, shows the bars. */
    @Test fun tapZones() {
        assertEquals(listOf(-1, 0, 1), listOf(.1f, .5f, .9f).map { TapZones.Sides.at(it, .5f) })
        assertEquals(listOf(1, 0, -1), listOf(.1f, .5f, .9f).map { TapZones.Sides.at(it, .1f, backwards = true) })
        assertEquals(listOf(-1, 0, 1), listOf(.1f, .5f, .9f).map { TapZones.Ends.at(.1f, it) })
        assertEquals(-1, TapZones.Ends.at(.9f, .1f, backwards = true), "Up is back whichever way pages are read")
        assertEquals(listOf(0, 0, 0), listOf(.1f, .5f, .9f).map { TapZones.Off.at(it, it) })
        assertEquals(TapZones.Sides, ReaderLook().tapZones); assertEquals(TapZones.Sides, Prefs().bookTapZones)
    }
    /** The page read in a long strip: the one across the middle, the last once its foot is in sight, however short; not by a page's guessed height. */
    @Test fun placeInAStrip() {
        fun at(vararg i: StripItem, settled: (Int) -> Boolean = { true }) = stripPlace(i.toList(), 0, 1400, 4, settled)
        assertEquals(1 to .25f, at(StripItem(1, -300, 4000), StripItem(2, 3700, 900)))
        // Du5ht's: a banner across the middle, the last page a short one under it, then the end.
        val end = arrayOf(StripItem(1, -900, 1100), StripItem(2, 200, 650), StripItem(3, 850, 355), StripItem(4, 1205, 400))
        assertEquals(3 to 0f, at(*end))
        assertEquals(2, at(*end, settled = { it != 2 })!!.first, "one in sight still coming")
        // Its foot not in sight yet: the one before it still.
        assertEquals(2, at(StripItem(2, 500, 650), StripItem(3, 1150, 355))!!.first)
        // Only the end across the middle, and nothing laid out.
        assertEquals(3 to 1f, at(StripItem(3, -200, 355), StripItem(4, 155, 1300)))
        assertEquals(3 to 0f, at(StripItem(4, 0, 1300))); assertEquals(null, at())
    }
    @Test fun wordsOnTheGround() {
        assertEquals(androidx.compose.ui.graphics.Color.White, inkOn(groundOf(PageGround.Black, androidx.compose.ui.graphics.Color.Red)))
        assertEquals(androidx.compose.ui.graphics.Color(0xFF17181C), inkOn(groundOf(PageGround.White, androidx.compose.ui.graphics.Color.Black)))
        assertEquals(androidx.compose.ui.graphics.Color.Red, groundOf(PageGround.Theme, androidx.compose.ui.graphics.Color.Red))
    }
    /** Pulled past the end by a finger: once far enough and let go, the next chapter; a fling's momentum is no pull. */
    @Test fun pull() = kotlinx.coroutines.runBlocking {
        val went = mutableListOf<Int>()
        val p = ChapterPull(true, false, 100f, { true }) { went += it }
        val finger = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput
        val fling = androidx.compose.ui.input.nestedscroll.NestedScrollSource.SideEffect
        p.held = true
        p.onPostScroll(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(0f, -60f), finger)
        p.onPreFling(androidx.compose.ui.unit.Velocity.Zero); assertEquals(emptyList(), went)
        p.onPostScroll(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(0f, -500f), fling); assertEquals(0f, p.far)
        repeat(3) { p.onPostScroll(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(0f, -50f), finger) }
        // Back a little before letting go: still far enough.
        p.onPreScroll(androidx.compose.ui.geometry.Offset(0f, 20f), finger); assertEquals(130f, p.far)
        p.onPreFling(androidx.compose.ui.unit.Velocity.Zero); assertEquals(listOf(1), went)
        // Before the first page, on a pager read from the right: a finger going left.
        val q = ChapterPull(false, true, 100f, { it < 0 }) { went += it }
        q.held = true; q.onPostScroll(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(-150f, 0f), finger); q.onPreFling(androidx.compose.ui.unit.Velocity.Zero)
        assertEquals(listOf(1, -1), went)
        // A wheel isn't let go: twice as far.
        q.held = false; q.onPostScroll(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(-150f, 0f), finger); assertEquals(listOf(1, -1), went)
        q.onPostScroll(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(-60f, 0f), finger); assertEquals(listOf(1, -1, -1), went)
    }
    /** The reader's settings are each profile's own (OWN): they go with its other settings, and a phone's old settings read as the defaults. */
    @Test fun personal() {
        val mine = Prefs(reader = ReaderLook(fit = PageFit.Height, ground = PageGround.White, filter = PageFilter.Sepia, tint = PageTint.Warm, tintStrength = 50, crop = true, volumeKeys = true, light = 40, pageNumber = false))
        assertEquals(mine.reader, withOwn(Prefs(), own(mine)).reader)
        assertEquals(ReaderLook(), withOwn(Prefs(), "{\"bookSize\":20}").reader)
    }
}
