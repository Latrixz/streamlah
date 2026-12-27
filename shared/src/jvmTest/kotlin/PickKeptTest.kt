package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*
import kotlinx.serialization.json.jsonObject

/**
 * The stream a title plays with, kept for its next episode and synced ([Store.pickedFor]): the one the person chose stays, as the
 * owner's sister found (Bittersweet Love on Kisskh's link on her phone; her TV and the owner's Mac, not finding it, each played
 * their own first stream, and that became every device's). One that begins by itself is kept only where none was yet.
 */
class PickKeptTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun store(): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
        }
        return Store(p, scope).also { runBlocking { it.start().join() } }
    }
    private fun stream(name: String, q: Int = 720) = Stream(name, "https://x.example/$name", q, "M3U8", emptyMap(), false)

    @Test fun theChosenOneStays() {
        val s = store(); val t = Title("Bittersweet Love", "series|tt43321335", "nuvio/Nuvio")
        // The first to play, by itself: kept, there being none.
        s.pickedFor(t, stream("Purstream"), chosen = false)
        assertEquals("Purstream", s.picked(t)?.name)
        // Chosen by the person: kept in its place.
        s.pickedFor(t, stream("Kisskh"), chosen = true)
        assertEquals("Kisskh", s.picked(t)?.name)
        // Another device (or this one) not finding it plays its own first one: the person's choice stays.
        s.pickedFor(t, stream("Purstream", 1080), chosen = false)
        assertEquals("Kisskh", s.picked(t)?.name); assertEquals(720, s.picked(t)?.quality)
        // Chosen again: that one.
        s.pickedFor(t, stream("Purstream", 1080))
        assertEquals("Purstream", s.picked(t)?.name)
    }

    /**
     * The scraper a title's pick came from is asked first, outside the queue, and waited for: Kisskh, slower than another, still
     * gives the streams the player starts with, where without the pick the other's alone would (Kisskh's coming late).
     */
    @Test fun thePicksScraperFirst() = runBlocking<Unit> {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = when {
                url == "https://n.b/manifest.json" -> """{"name":"Nuvio one","version":"2","scrapers":[{"id":"b","name":"UHDMovies","filename":"b.js"},{"id":"c","name":"Kisskh","filename":"c.js"}]}"""
                url.endsWith("/manifest.json") -> """{"name":"Cinemeta","version":"3.0","types":["movie"],"resources":["catalog","meta"],"catalogs":[{"type":"movie","id":"top","name":"Popular"}]}"""
                "/meta/movie/tt1" in url -> """{"meta":{"name":"A film","moviedb_id":27205}}"""
                else -> ""
            }
            override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long): String {
                asked += id; if (id == "c") delay(4000)
                return """{"streams":[{"url":"https://h/$id.m3u8","quality":"1080p"}]}"""
            }
        }
        val s = Store(p, scope).also { it.start().join() }
        s.addAddon("v3-cinemeta.strem.io").join(); s.addNuvio("n.b").join()
        val film = s.homeSources.first { it.addon != null }
        val t = Title("A film", "movie|tt1", film.id, type = "Movie")
        val all = s.saved.nuvio[0].let { l -> l.scrapers.map { l to it } }
        // Which a pick names: by its first word, else a whole word of it; none for another's.
        assertEquals(setOf(s.scraperKey(all[1].first, all[1].second)), run { s.pickedFor(t, Stream("Kisskh  1080p", "u", 1080, "M3U8", emptyMap(), false)); s.favouredScrapers(t, all) })
        assertEquals(setOf(s.scraperKey(all[0].first, all[0].second)), run { s.pickedFor(t, Stream("[RD] UHDMovies 4K", "u", 2160, "M3U8", emptyMap(), false)); s.favouredScrapers(t, all) })
        s.pickedFor(t, Stream("Purstream", "u", 720, "M3U8", emptyMap(), false))
        assertTrue(s.favouredScrapers(t, all).isEmpty())
        // No pick of theirs: the quicker one's plays, Kisskh's comes late.
        assertEquals(listOf("https://h/b.m3u8"), s.streams(t, "movie|tt1").links.map { it.url })
        s.stopScrapers(); asked.clear()
        // Kisskh picked: asked first and waited for, its stream among those the player starts with, without the whole 20 s.
        s.pickedFor(t, Stream("Kisskh  1080p", "https://h/c.m3u8", 1080, "M3U8", emptyMap(), false))
        val start = System.currentTimeMillis()
        val got = s.streams(t, "movie|tt1").links.map { it.url }
        assertTrue("https://h/c.m3u8" in got, got.toString()); assertTrue("c" in asked)
        assertTrue(System.currentTimeMillis() - start < 9000, "waited ${System.currentTimeMillis() - start} ms")
        s.stopScrapers()
    }

    /**
     * A CloudStream source's links come one by one (StreamPlay's dozens of sites): the pick's (Kisskh) is waited for before the first
     * that plays (FrameX, quicker on the owner's sister's TV) is started; without a pick, the first is, as before.
     */
    @Test fun thePicksLinkWaitedFor() = runBlocking<Unit> {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        fun link(name: String) = """{"name":"$name","url":"https://h/$name.m3u8","quality":720,"type":"M3U8"}"""
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun download(url: String, name: String) = "p"
            override suspend fun engine(request: String): String = when {
                "loadPlugin" in request -> """{"id":1,"result":{"providers":[{"name":"A","hasMainPage":true,"sections":[],"lang":"en"}]}}"""
                "loadLinks" in request -> {
                    val tell = Regex("\"tell\":\"(\\w+)\"").find(request)?.groupValues?.get(1)
                    fun say(name: String) = EngineEvents.onLink?.invoke(kotlinx.serialization.json.Json.parseToJsonElement("""{"tell":"$tell","link":${link(name)}}""").jsonObject)
                    say("FrameX"); delay(5000); say("Kisskh"); delay(3000)
                    """{"id":1,"result":{"links":[${link("FrameX")},${link("Kisskh")}],"subtitles":[]}}"""
                }
                else -> real.engine(request)
            }
        }
        val s = Store(p, scope).also { it.start().join() }
        s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join()
        val t = Title("Your Sky of Us", "u", "P/A", type = "TvSeries")
        // Asked early, as its page is looked at: Play starts from the first, not after the whole search (8 s here), and the rest join late.
        s.prepare(t, "9", onPage = true); delay(300); val early = System.currentTimeMillis()
        assertEquals(listOf("https://h/FrameX.m3u8"), s.streams(t, "9").links.map { it.url })
        assertTrue(System.currentTimeMillis() - early < 4500, "waited ${System.currentTimeMillis() - early} ms"); assertNotNull(s.lateAsking)
        withTimeout(10_000) { while (s.lateAsking != null) delay(50) }; assertEquals(listOf("https://h/Kisskh.m3u8"), s.lateScrapers!!.second.links.map { it.url })
        s.stopScrapers()
        // No pick: FrameX, there first, is what it starts with.
        assertEquals(listOf("https://h/FrameX.m3u8"), s.streams(t, "1").links.map { it.url })
        s.stopScrapers()
        // This device plays FrameX, started by itself, before Kisskh is picked on her phone.
        s.playedWith(t, "1", Stream("FrameX", "https://h/FrameX.m3u8", 720, "M3U8", emptyMap(), false), emptyList())
        var before: Streams? = null
        repeat(50) { if (before == null) { delay(20); before = s.lastLink(t, "1") } }
        assertEquals("https://h/FrameX.m3u8", before?.links?.firstOrNull()?.url)
        // Kisskh picked on her phone: waited for, and there as it starts.
        s.pickedFor(t, Stream("Kisskh", "x", 720, "M3U8", emptyMap(), false))
        val start = System.currentTimeMillis()
        val got = s.streams(t, "1").links.map { it.url }
        assertTrue("https://h/Kisskh.m3u8" in got, got.toString())
        assertTrue(System.currentTimeMillis() - start < 7500, "waited ${System.currentTimeMillis() - start} ms")
        s.stopScrapers()
        // The link this device last played with (FrameX, from before the pick) isn't played again over the pick; the pick's is.
        assertNull(s.lastLink(t, "1"))
        // Played in the pick's place (it was looked for and didn't come, or didn't play): that one goes on, until another is picked.
        s.playedWith(t, "5", Stream("FrameX", "https://h/FrameX5.m3u8", 720, "M3U8", emptyMap(), false), emptyList())
        var instead: Streams? = null
        repeat(50) { if (instead == null) { delay(20); instead = s.lastLink(t, "5") } }
        assertEquals("https://h/FrameX5.m3u8", instead?.links?.firstOrNull()?.url)
        s.pickedFor(t, Stream("VidPlay", "x", 720, "M3U8", emptyMap(), false)); assertNull(s.lastLink(t, "5"))
        s.pickedFor(t, Stream("Kisskh", "x", 720, "M3U8", emptyMap(), false))
        s.playedWith(t, "1", Stream("Kisskh", "https://h/Kisskh.m3u8", 720, "M3U8", emptyMap(), false), emptyList())
        var kept: Streams? = null
        repeat(50) { if (kept == null) { delay(20); kept = s.lastLink(t, "1") } }
        assertEquals("https://h/Kisskh.m3u8", kept?.links?.firstOrNull()?.url)
        // Kept at another quality than the pick's: still the pick, played at once.
        s.playedWith(t, "2", Stream("Kisskh", "https://h/Kisskh1080.m3u8", 1080, "M3U8", emptyMap(), false), emptyList())
        kept = null; repeat(50) { if (kept == null) { delay(20); kept = s.lastLink(t, "2") } }
        assertEquals("https://h/Kisskh1080.m3u8", kept?.links?.firstOrNull()?.url)
        // A pick that never comes (its site gone): waited for once; the next episode starts with the first, without waiting.
        s.pickedFor(t, Stream("Gone", "x", 720, "M3U8", emptyMap(), false))
        s.streams(t, "3"); s.stopScrapers()
        assertNull(s.wantedPick(t))
        val again = System.currentTimeMillis()
        assertEquals(listOf("https://h/FrameX.m3u8"), s.streams(t, "4").links.map { it.url })
        assertTrue(System.currentTimeMillis() - again < 4000, "waited ${System.currentTimeMillis() - again} ms")
        s.stopScrapers()
        // It plays from it after all: waited for again.
        s.pickedFor(t, Stream("Gone", "https://h/Gone.m3u8", 720, "M3U8", emptyMap(), false), chosen = false)
        assertEquals("Gone", s.wantedPick(t)?.name)
    }
}
