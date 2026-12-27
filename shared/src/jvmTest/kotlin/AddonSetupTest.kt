package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * An add-on's address from before it was set up (AIOStreams' gives no catalogs and no resources) isn't added as one that
 * gives nothing: its own page is opened to set it up. An add-on removed goes at once, and the notice puts it back.
 */
class AddonSetupTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private var opened: String? = null
    private fun store(): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override fun openPage(url: String): Boolean { opened = url; return false }
            override suspend fun fetch(url: String): String = if ("aio" in url)
                """{"name":"AIOStreams","id":"aiostreams.viren070.com","version":"2.39.0","catalogs":[],"resources":[],"types":[],"behaviorHints":{"configurable":true,"configurationRequired":true}}"""
                else """{"id":"tor","name":"Torrentio","version":"0.0.15","resources":["stream"],"types":["movie"],"catalogs":[]}"""
        }
        // Its languages chosen, as once the first page has been passed: before that a notice waits.
        return Store(p, scope).also { runBlocking { it.start().join() }; it.languagesChosen() }
    }

    @Test fun setUpFirst() {
        val s = store()
        assertFalse(runBlocking { s.addAddon("https://aio.x/stremio/manifest.json").await() })
        assertTrue(s.saved.addons.isEmpty())
        assertEquals("https://aio.x/stremio/configure", opened)
        assertEquals("AIOStreams is set up on its own page first: https://aio.x/stremio/configure", s.notice)
        // Set up, its address gives streams, and is added.
        assertTrue(runBlocking { s.addAddon("https://tor.x/abc").await() }); assertEquals(1, s.saved.addons.size)
    }

    @Test fun removedAtOnceAndPutBack() {
        val s = store()
        assertTrue(runBlocking { s.addAddon("https://tor.x").await() })
        val a = s.saved.addons.single()
        s.removeAddon(a)
        assertTrue(s.saved.addons.isEmpty())
        val (said, back) = assertNotNull(s.noticeTap)
        assertEquals("Torrentio removed. Tap to put it back", said)
        back(); assertEquals(listOf(a), s.saved.addons)
    }

    @Test fun tallPages() {
        // A phone's width: a long manhwa slice may be 15 widths tall, not 6.
        assertEquals(16_384, tallest(1080))
        // Wide: never under the six widths it was.
        assertEquals(15_360, tallest(2560))
        assertEquals(16_384, tallest(400))
        // Coil holds what it decodes to 4096 a side unless told: a page 800 by 9025 (Shinigami's) was a third as sharp.
        assertEquals(coil3.size.Size(4096, 16_384), pageMost(1080))
        assertEquals(coil3.size.Size(5120, 30_720), pageMost(5120))
    }
}
