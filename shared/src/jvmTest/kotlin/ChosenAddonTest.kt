package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * The one chosen in Watch on plays, the other only where it has nothing, and an add-on that gave nothing says why beside the
 * streams of others (Cookie.Dept, Discord: AIOStreams added, yet Nuvio's played and AIOStreams "doesn't show up at all").
 */
class ChosenAddonTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val data = "series|tt1:1:1"
    @Volatile private var nuvioMs = 0L; @Volatile private var aioMs = 0L; @Volatile private var nuvioHas = true
    private val good = """{"streams":[{"name":"AIO 1080p","url":"https://h/aio.mp4"}]}"""
    @Volatile private var aio: () -> String = { good }
    private fun store() = Store(object : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) {
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun fetch(url: String): String = when {
            url == "https://n.b/manifest.json" -> """{"name":"One","version":"2","scrapers":[{"id":"n","name":"Lantern","filename":"n.js"}]}"""
            url == "https://aio.x/manifest.json" -> """{"id":"aio","name":"AIOStreams","version":"2","types":["movie","series"],"resources":["stream"],"idPrefixes":["tt"],"catalogs":[]}"""
            "aio.x/stream" in url -> { delay(aioMs); aio() }
            "/meta/" in url -> """{"meta":{"name":"A show","moviedb_id":27205}}"""
            else -> ""
        }
        override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long): String { delay(nuvioMs); return if (nuvioHas) """{"streams":[{"name":"N 1080p","url":"https://h/nuvio.mp4"}]}""" else """{"streams":[]}""" }
    }, scope).also { s -> runBlocking { s.start().join(); assertTrue(s.addAddon("https://aio.x").await()); s.addNuvio("n.b").join() } }
    private fun under(source: String) = Title("A show", "series|tt1", source, type = "TvSeries")
    private fun List<Stream>.ids() = map { it.url.substringAfterLast('/').substringBefore('.') }
    private suspend fun plays(s: Store, t: Title): Pair<List<String>, Long> { val at = System.currentTimeMillis(); return s.streams(t, data).links.ids() to System.currentTimeMillis() - at }

    @Test fun stremioChosen() = runBlocking<Unit> {
        val s = store(); val t = under(STREMIO_ID)
        // Nuvio's is there long before: AIOStreams' is waited for, and Nuvio's joins after it.
        aioMs = 3500; val (got, ms) = plays(s, t); assertEquals(listOf("aio"), got); assertTrue(ms in 3300..6500, "$ms")
        delay(300); assertEquals(listOf("nuvio"), s.lateScrapers?.second?.links?.ids()); assertTrue(s.addonsSaid[data].isNullOrEmpty()); s.stopScrapers()
        // It has none: Nuvio's play the moment that is known.
        aioMs = 500; aio = { """{"streams":[]}""" }
        val (other, soon) = plays(s, t); assertEquals(listOf("nuvio"), other); assertTrue(soon < 5000, "$soon"); s.stopScrapers()
        // Never answering, it is waited for no longer than its while.
        aioMs = 60_000; val (rest, long) = plays(s, t); assertEquals(listOf("nuvio"), rest); assertTrue(long in 14_000..18_500, "$long"); s.stopScrapers()
    }
    @Test fun addonOfHomeChosen() = runBlocking<Unit> {
        val s = store(); aioMs = 2500
        assertEquals(listOf("aio"), plays(s, under(s.homeSources.first { it.addon == "https://aio.x" }.id)).first); s.stopScrapers()
    }
    /** Nuvio's card the same way; a title only found under Nuvio (the Watch button) still plays what comes first. */
    @Test fun nuvioChosen() = runBlocking<Unit> {
        val s = store(); val t = under(NUVIO_ID); nuvioMs = 4000
        assertEquals(listOf("aio"), plays(s, t).first); s.stopScrapers()
        s.choseCard(t); assertEquals(listOf("nuvio"), plays(s, t).first); s.stopScrapers()
    }
    @Test fun saysWhy() = runBlocking<Unit> {
        val s = store(); val t = under(STREMIO_ID)
        suspend fun said(answer: () -> String): Store.AddonSaid { aio = answer; assertEquals(listOf("nuvio"), plays(s, t).first); s.stopScrapers(); return s.addonsSaid[data]!!.single() }
        assertEquals(Store.AddonSaid("AIOStreams", "Has no streams for this title"), said { """{"streams":[]}""" })
        assertEquals("Refused to answer. Set it up again on its own page", said { throw Exception("HTTP 403") }.why)
        assertEquals("The server answered 500", said { throw Exception("HTTP 500") }.why)
        assertEquals("It didn't answer", said { throw Exception("reset") }.why)
        assertTrue(said { """{"streams":[{"name":"[❌] AIOStreams","description":"Invalid key","externalUrl":"https://aio.x","streamData":{"type":"error"}}]}""" }.why.endsWith("Invalid key"))
        // Only torrents: counted on its line, not once more on the line of those left out.
        val torrents = said { """{"streams":[{"name":"AIO","infoHash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}]}""" }
        assertEquals("Only gave torrents (1)", torrents.why); assertEquals(0, s.leftOutBeside(data)); assertEquals(1, s.leftOutOf(data))
        // Asked again and answering, nothing is said of it.
        aio = { good }; assertEquals("aio", plays(s, t).first.first()); assertTrue(s.addonsSaid[data].isNullOrEmpty()); s.stopScrapers()
    }
    /** One that fails once Nuvio's play is told of too, and where nobody has any, which of them failed is said. */
    @Test fun saidLate() = runBlocking<Unit> {
        val s = store(); aioMs = 4000; aio = { throw Exception("HTTP 502") }; val t = under(NUVIO_ID)
        assertEquals(listOf("nuvio"), plays(s, t).first); assertTrue(s.addonsSaid[data].isNullOrEmpty())
        delay(4500); assertEquals("The server answered 502", s.addonsSaid[data]!!.single().why); s.stopScrapers()
        nuvioHas = false; aioMs = 0; runCatching { s.streams(t, data) }
        assertTrue("AIOStreams" in s.scrapersWhy(data)!! && "502" in s.scrapersWhy(data)!!, s.scrapersWhy(data))
    }
}
