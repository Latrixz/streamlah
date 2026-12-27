package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** The link an episode last played with plays again while it is young enough, and is forgotten once it fails. */
class LastLinksTest {
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val dir = File.createTempFile("links", "").let { it.delete(); it.mkdirs(); it }
    private var clock = 1_000_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @AfterTest fun done() { scope.cancel() }
    private fun links(): LastLinks {
        val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real {
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override fun now() = clock
        }
        return LastLinks(p, scope)
    }
    private val a = Stream("Server A", "http://a/v.m3u8", 1080, "M3U8", mapOf("Referer" to "http://a/"), false)

    @Test fun keptForgottenAndAged() = runBlocking<Unit> {
        val l = links()
        assertNull(l.of("S|/ep1", 24))
        l.keep("S|/ep1", a, listOf(Subtitle("English", "http://a/en.vtt"))).join()
        assertEquals(listOf(a), l.of("S|/ep1", 24)!!.links); assertEquals("English", l.of("S|/ep1", 24)!!.subtitles.single().lang)
        // Read again as the app opens anew.
        val again = links(); assertEquals(a, again.of("S|/ep1", 24)!!.links.single())
        clock += 25 * 3_600_000L; assertNull(again.of("S|/ep1", 24)); assertNotNull(again.of("S|/ep1", 72))
        again.forget("S|/ep1").join(); assertNull(again.of("S|/ep1", 72)); assertNull(links().of("S|/ep1", 72))
    }

    /** In a private space: kept while it is open, never in the file, and gone once it locks. */
    @Test fun privateSpace() = runBlocking<Unit> {
        var inSpace = true
        val l = links().also { it.hushed = { inSpace } }
        l.keep("S|/secret", a, emptyList()).join()
        assertEquals(a, l.of("S|/secret", 24)!!.links.single()); assertFalse("secret" in files[LastLinks.FILE].orEmpty())
        l.dropSpace(); assertNull(l.of("S|/secret", 24))
        inSpace = false; assertNull(l.of("S|/secret", 24))
    }

    /** An extension updated, removed or set otherwise: its sources' links go, others' stay (also in a private space). */
    @Test fun ofSources() = runBlocking<Unit> {
        var inSpace = false
        val l = links().also { it.hushed = { inSpace } }
        l.keep("Kisskh|/ep1", a, emptyList()).join(); l.keep("Kisskh2|/ep1", a, emptyList()).join(); l.keep("Other|/ep1", a, emptyList()).join()
        inSpace = true; l.keep("Kisskh|/hidden", a, emptyList()).join()
        l.forgetSources(listOf("Kisskh")).join()
        assertNull(l.of("Kisskh|/hidden", 24))
        inSpace = false
        assertNull(l.of("Kisskh|/ep1", 24)); assertNotNull(l.of("Kisskh2|/ep1", 24)); assertNotNull(l.of("Other|/ep1", 24))
        // Read again as the app opens anew.
        assertNull(links().of("Kisskh|/ep1", 24)); assertNotNull(links().of("Other|/ep1", 24))
    }

    /** One size of a list, kept by an app from before sizes came with their sound (Kisskh's donghua): not played again, here or from another device, but looked for anew. */
    @Test fun oldSizesLookedForAnew() = runBlocking<Unit> {
        fun old(s: Stream) = kotlinx.serialization.json.Json.encodeToString(KeptLink(s, at = clock))
        val list = a.copy(url = "http://a/master.m3u8", quality = 0); val file = a.copy(url = "http://a/v.mp4", type = "VIDEO")
        files[LastLinks.FILE] = """{"S|/size":${old(a)},"S|/list":${old(list)},"S|/file":${old(file)}}"""
        val l = links(); assertNull(l.of("S|/size", 24)); assertEquals(list, l.of("S|/list", 24)!!.links.single()); assertEquals(file, l.of("S|/file", 24)!!.links.single())
        // Another device's, still on such an app, and one it gives to play here now.
        l.others = { mapOf("S|/there" to KeptLink(a, at = clock), "S|/new" to KeptLink(a, at = clock, withSound = true)) }
        assertNull(l.ofOthers("S|/there", 24)); assertEquals(a, l.ofOthers("S|/new", 24)!!.stream)
        l.hand("S|/size", KeptLink(a, at = clock)); assertNull(l.handed("S|/size"))
        // Kept from now on, it is.
        l.keep("S|/size", a, emptyList()).join(); assertEquals(a, links().of("S|/size", 24)!!.links.single())
    }

    @Test fun onlyTheLatest() = runBlocking<Unit> {
        val l = links()
        repeat(LastLinks.MOST + 5) { l.keep("S|/e$it", a.copy(url = "http://a/$it"), emptyList()).join() }
        assertNull(l.of("S|/e0", 24)); assertNull(l.of("S|/e4", 24)); assertEquals("http://a/5", l.of("S|/e5", 24)!!.links.single().url)
        // Played again, it is the newest.
        l.keep("S|/e5", a, emptyList()).join(); l.keep("S|/new", a, emptyList()).join(); assertNotNull(l.of("S|/e5", 24)); assertNull(l.of("S|/e6", 24))
    }

    /** Asked in place of a source none of whose streams played: no audiobooks, music or live channels, and for a film no short dramas (an iPhone asked both). */
    @Test fun whoMayHaveIt() {
        fun of(vararg types: String) = Source("S", "S", types = types.toList())
        for (film in listOf(true, false)) {
            assertTrue(mayHave(of(), film)); assertTrue(mayHave(of("Movie", "TvSeries"), film)); assertTrue(mayHave(of("Anime", "AnimeMovie", "OVA"), film)); assertTrue(mayHave(of("Movie", "Others", "TvSeries"), film))
            assertFalse(mayHave(of("Others"), film)); assertFalse(mayHave(of("Music", "Others"), film)); assertFalse(mayHave(of("Live"), film)); assertFalse(mayHave(of("Novel"), film))
        }
        assertFalse(mayHave(of("AsianDrama", "TvSeries"), true)); assertTrue(mayHave(of("AsianDrama", "TvSeries"), false))
    }

    /** Continue watching, the source asked again: the one watched comes first, by its address or else its name (its address new). */
    @Test fun playedComesFirst() {
        val b = Stream("Server B 4K", "http://b/1", 2160, "MKV", emptyMap(), false)
        val c = Stream("Server C 1080p", "http://c/fresh-signed", 1080, "MKV", emptyMap(), false)
        assertEquals(listOf(c, b, a), playedFirst(listOf(b, c, a), c.copy(url = "http://c/old-signed")))
        assertEquals(listOf(a, b, c), playedFirst(listOf(b, a, c), a))
        assertEquals(listOf(b, c), playedFirst(listOf(b, c), Stream("Gone", "http://x", 0, "MKV", emptyMap(), false)))
    }
}
