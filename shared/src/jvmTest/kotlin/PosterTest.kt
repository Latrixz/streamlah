package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import coil3.network.httpHeaders
import java.io.File
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PosterTest {
    /** A window that grows: the picture fills its card all the while, rather than smearing its edge. */
    @Test fun grows() = runComposeUiTest {
        val f = File.createTempFile("poster", ".png")
        java.awt.image.BufferedImage(200, 300, 1).also { for (x in 0 until 200) for (y in 0 until 300) it.setRGB(x, y, if (x < 100) 0xFF0000 else 0x0000FF) }.let { javax.imageio.ImageIO.write(it, "png", f) }
        coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(coil3.PlatformContext.INSTANCE).build())
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val store = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope)
        var k by mutableFloatStateOf(1f)
        mainClock.autoAdvance = false
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalDensity provides Density(k)) { Box(Modifier.size(400.dp)) { Poster(Title("a", "u", "s", f.toURI().toString()), 200.dp, 300.dp) } } }
        fun at(x: Double, y: Double) = onRoot().captureToImage().toAwtImage().getRGB((200 * k * x).toInt(), (300 * k * y).toInt()) and 0xFFFFFF
        fun rest(ms: Int) { val e = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < e) { mainClock.advanceTimeByFrame(); Thread.sleep(8) } }
        fun right(n: String) { assertEquals(0xFF0000, at(.44, .5), n); assertEquals(0x0000FF, at(.56, .5), n); assertEquals(0xFF0000, at(.44, .95), n) }
        rest(1500); right("first")
        k = 1.5f; repeat(3) { mainClock.advanceTimeByFrame() }; right("as it grows"); rest(1500); right("grown")
        k = .8f; repeat(3) { mainClock.advanceTimeByFrame() }; right("as it shrinks"); rest(1500); right("shrunk")
    }

    /**
     * A source's icon: an SVG (cinezo's, as its site gives it) is drawn, its colour where the picture is; one that won't load is
     * the source's first letter on a plain tile, as one without an icon (it was our faint mark on a wash, taken for one still on its way).
     */
    @Test fun sourceIcons() = runComposeUiTest {
        val dir = kotlin.io.path.createTempDirectory("icons").toFile()
        val svg = File(dir, "icon.svg").apply { writeText("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 32"><rect width="32" height="32" fill="#ff0000"/></svg>""") }
        coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(coil3.PlatformContext.INSTANCE).components { add(SvgPictures) }.build())
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val store = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope)
        mainClock.autoAdvance = false
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalDensity provides Density(1f)) {
            Row { Logo(svg.toURI().toString(), "cinezo", 40.dp); Logo(File(dir, "gone.png").toURI().toString(), "Lucifer", 40.dp); Logo(null, "Nothing", 40.dp) }
        } }
        fun rest(ms: Int) { val e = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < e) { mainClock.advanceTimeByFrame(); Thread.sleep(8) } }
        rest(1500); mainClock.advanceTimeBy(4000); rest(800)
        assertEquals(0xFF0000, onRoot().captureToImage().toAwtImage().getRGB(20, 20) and 0xFFFFFF, "the SVG drawn")
        assertTrue(onAllNodesWithText("C").fetchSemanticsNodes().isEmpty(), "a drawn icon has no letter")
        onNodeWithText("L").assertExists(); onNodeWithText("N").assertExists()
    }

    /** A site's small copy of a cover (WordPress's "-175x238", Jetpack's "?resize="): the whole one asked for instead. */
    @Test fun wholeCovers() {
        assertEquals("https://gdscans.com/wp-content/uploads/2024/03/cover-1.jpeg", wholePicture("https://gdscans.com/wp-content/uploads/2024/03/cover-1-175x238.jpeg"))
        assertEquals("https://x.org/up/file-700x1024-1.png", wholePicture("https://x.org/up/file-700x1024-1-175x238.png"), "only its last size")
        assertEquals("https://i0.wp.com/madarascans.com/up/a.jpg?w=720", wholePicture("https://i0.wp.com/madarascans.com/up/a.jpg?resize=165,225"))
        assertEquals("https://i3.wp.com/s.com/a.webp?ssl=1&w=720", wholePicture("https://i3.wp.com/s.com/a.webp?ssl=1&resize=165%2C225"))
        assertNull(wholePicture("https://rackusreads.com/up/AHIRU5-1-218x300.gif"), "a GIF moves, and whole is megabytes")
        assertNull(wholePicture("https://site.com/up/wallpaper-1920x1080.jpg"), "big already")
        assertNull(wholePicture("https://cdn.anipixcdn.co/thumbnail/d6fc82da38d7cfe2684e9db6265b295d.jpg"))
        assertNull(wholePicture("https://example.com/a.jpg?resize=165,225"), "only Jetpack's makes any size asked")
    }

    /** A card shows the whole cover where the site has it, its small copy where it hasn't. */
    @Test fun wholeOrSmall() = runComposeUiTest {
        val dir = kotlin.io.path.createTempDirectory("covers").toFile()
        fun png(name: String, rgb: Int) = File(dir, name).also { f -> java.awt.image.BufferedImage(20, 30, 1).also { for (x in 0 until 20) for (y in 0 until 30) it.setRGB(x, y, rgb) }.let { javax.imageio.ImageIO.write(it, "png", f) } }
        png("whole.png", 0xFF0000); val small = png("whole-175x238.png", 0x0000FF); val alone = png("alone-175x238.png", 0x00FF00)
        coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(coil3.PlatformContext.INSTANCE).build())
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val store = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope)
        mainClock.autoAdvance = false
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalDensity provides Density(1f)) {
            Row { Poster(Title("a", "u", "s", small.toURI().toString()), 100.dp, 150.dp); Poster(Title("b", "u", "s", alone.toURI().toString()), 100.dp, 150.dp) }
        } }
        val e = System.currentTimeMillis() + 2000; while (System.currentTimeMillis() < e) { mainClock.advanceTimeByFrame(); Thread.sleep(8) }
        val shot = onRoot().captureToImage().toAwtImage()
        assertEquals(0xFF0000, shot.getRGB(50, 75) and 0xFFFFFF, "the whole one")
        assertEquals(0x00FF00, shot.getRGB(150, 75) and 0xFFFFFF, "its small copy, there being no whole one")
    }

    /** A picture is asked for by the app's name where its request names none: servers that turn away OkHttp's own (Asura Scans') or a browser's (Atsumaru's) let it in. */
    @Test fun pictureAgent() = runBlocking {
        val png = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(java.awt.image.BufferedImage(4, 4, 1), "png", it) }.toByteArray()
        val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val agent = x.requestHeaders.getFirst("User-Agent").orEmpty(); seen += agent
                val ok = !agent.startsWith("okhttp") && !agent.startsWith("Mozilla") && agent.isNotEmpty()
                x.sendResponseHeaders(if (ok) 200 else 403, if (ok) png.size.toLong() else -1); if (ok) x.responseBody.write(png); x.close()
            }
            start()
        }
        try {
            val ctx = coil3.PlatformContext.INSTANCE
            val loader = coil3.ImageLoader.Builder(ctx).components { add(PictureAgent) }.diskCache(null).memoryCache(null).build()
            val at = "http://127.0.0.1:${server.address.port}"
            assertTrue(loader.execute(coil3.request.ImageRequest.Builder(ctx).data("$at/a.png").build()) is coil3.request.SuccessResult, "seen: $seen")
            assertEquals(PICTURE_AGENT, seen.last())
            // Its own, where it names one (a site's pass, an extension's): left as it is.
            val own = coil3.request.ImageRequest.Builder(ctx).data("$at/b.png").httpHeaders(coil3.network.NetworkHeaders.Builder().set("User-Agent", "Mozilla/5.0 Own").build()).build()
            assertTrue(loader.execute(own) is coil3.request.ErrorResult); assertEquals("Mozilla/5.0 Own", seen.last())
        } finally { server.stop(0) }
    }
}
