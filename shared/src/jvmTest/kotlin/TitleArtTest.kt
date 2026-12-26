package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlin.test.*

/** A title's page: its poster at once, its wide picture fading in over it, once; nothing blinks and nothing moves. */
@OptIn(ExperimentalTestApi::class)
class TitleArtTest {
    private val film = Title("Dune", "https://x/dune", "s/p", poster = "https://x/row.jpg", type = "Movie")
    private fun about(back: String?) = Details(film.copy(poster = "https://x/page.jpg"), null, back, emptyList(), 120, "m", emptyList(), emptyList())
    private fun store(): Store { val dir = kotlin.io.path.createTempDirectory("art").toFile().also { it.deleteOnExit() }; val scope = CoroutineScope(Dispatchers.Unconfined); return Store(DesktopPlatform(dir, dir, scope), scope) }

    /** Looked at before, so that these don't wait on an address that isn't there. */
    @BeforeTest fun shapes() { Shapes.wide["https://x/wide.jpg"] = true; Shapes.wide["https://x/upright.jpg"] = false }

    private class Page(val store: Store) { var d by mutableStateOf<Details?>(null); var failed by mutableStateOf(false); lateinit var art: TitleArt; val seen = ArrayList<String?>() }
    private fun ComposeUiTest.open(store: Store, title: Title, found: (suspend (Details?) -> String?)? = null): Page {
        val p = Page(store); val screen = Screen.DetailsOf(title)
        mainClock.autoAdvance = false
        setContent { CompositionLocalProvider(LocalStore provides store) { p.art = rememberTitleArt(screen, p.d, p.failed, found)
            // Every picture shown as it is, in turn.
            val l = p.art.light(title, true); SideEffect { if (l != null && l.wide && p.seen.lastOrNull() != l.art) p.seen.add(l.art) } } }
        on()
        return p
    }
    private fun ComposeUiTest.on(ms: Long = 100) { mainClock.advanceTimeBy(ms); waitForIdle(); mainClock.advanceTimeBy(50); waitForIdle() }

    @Test fun posterThenWide() = runComposeUiTest {
        val p = open(store(), film)
        assertFalse(p.art.settled); assertEquals(listOf(film.poster), p.seen)
        p.d = about("https://x/wide.jpg"); on()
        // Its page's own copy of the poster never comes between.
        assertEquals(listOf(film.poster, "https://x/wide.jpg"), p.seen); assertFalse(p.art.first)
        assertEquals("https://x/wide.jpg", p.store.explore.logos.pictureOf(film.key))
    }
    /** Come back to: there from the start, and stays, though its source names another. */
    @Test fun knownAtOnce() = runComposeUiTest {
        val s = store(); runBlocking { s.explore.logos.keepPicture(film.key, "https://x/kept.jpg") }
        val p = open(s, film); assertTrue(p.art.first)
        p.d = about("https://x/wide.jpg"); on()
        assertEquals(listOf<String?>("https://x/kept.jpg"), p.seen)
        assertEquals("https://x/wide.jpg", s.explore.logos.pictureOf(film.key))
    }
    @Test fun foundElsewhere() = runComposeUiTest {
        val p = open(store(), film) { d -> if (d == null) null else { delay(400); "https://t/tmdb.jpg" } }
        p.d = about(null); on(); assertFalse(p.art.settled); on(600)
        assertEquals(listOf(film.poster, "https://t/tmdb.jpg"), p.seen)
    }
    /** Its source's "wide" picture is another poster (VMovies'): the one found for it, else its poster as it is; the other never. */
    @Test fun uprightIsNoWide() { for (found in listOf("https://t/tmdb.jpg", null)) runComposeUiTest {
        val p = open(store(), film) { d -> if (d == null) null else found }
        p.d = about("https://x/upright.jpg"); on()
        assertEquals<List<String?>>(listOfNotNull(film.poster, found), p.seen); assertEquals(found, p.art.wide); assertTrue(p.art.settled)
        assertEquals(found, p.store.explore.logos.pictureOf(film.key))
    } }
    @Test fun posterOnly() = runComposeUiTest {
        val p = open(store(), film); p.d = about(null); on()
        assertEquals(listOf(film.poster), p.seen); assertNull(p.art.wide); assertTrue(p.art.settled)
    }
    @Test fun failed() = runComposeUiTest { val p = open(store(), film); p.failed = true; on(); assertEquals(listOf(film.poster), p.seen); assertTrue(p.art.settled) }

    /** On a phone, drawn: red (its poster) turns to blue (its wide picture) by degrees, never through anything else. LOOKS=<folder> keeps the frames. */
    @Test fun fades() = runComposeUiTest {
        fun png(c: Int, w: Int, h: Int) = java.io.File.createTempFile("art", ".png").apply { deleteOnExit(); javax.imageio.ImageIO.write(java.awt.image.BufferedImage(w, h, 1).apply { createGraphics().run { color = java.awt.Color(c); fillRect(0, 0, w, h) } }, "png", this) }.absolutePath
        val red = png(0xE02020, 200, 300); val blue = png(0x2020E0, 640, 360); val s = store(); val t = film.copy(poster = red); val art = TitleArt(null, red, false)
        setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides false) { androidx.compose.foundation.layout.Box { PhoneHero(t, null, 390.dp, 280.dp, art, 20.dp, Nav()) } } }
        fun colour() = onRoot().captureToImage().toPixelMap()[195, 40]
        waitUntil(timeoutMillis = 5_000) { colour().let { it.red > .8f && it.blue < .2f } }
        mainClock.autoAdvance = false; art.settle(blue, null)
        val blues = ArrayList<Float>(); var n = 0; val end = System.currentTimeMillis() + 15_000
        while ((blues.lastOrNull() ?: 0f) < .85f && System.currentTimeMillis() < end) {
            mainClock.advanceTimeByFrame(); Thread.sleep(5); val c = colour()
            assertTrue(c.red + c.blue > .9f, "neither picture: $c"); assertTrue(c.blue >= (blues.lastOrNull() ?: 0f) - .02f); blues.add(c.blue)
            if (n++ % 8 == 0) System.getenv("LOOKS")?.let { d -> java.io.File(d).mkdirs(); java.io.File(d, "fade-${"%03d".format(n)}.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        }
        assertTrue(blues.last() >= .85f); assertTrue(blues.count { it in .2f..<.8f } > 10, "it jumped: $blues")
    }
}
