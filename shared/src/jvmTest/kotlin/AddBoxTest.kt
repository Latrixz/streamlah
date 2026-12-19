package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * The one Add box (Du5ht, from Yorin's): whatever is pasted, it says what it is before anything is kept. A list of any kind, a
 * Stremio add-on (by its manifest, or its own page), a Nuvio list, music sources, a playlist, a short code, an app's link, and only
 * then a web page as a website; a link naming extensions ticks them. Reading keeps nothing.
 */
class AddBoxTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val pages = mapOf(
        "https://cs.example/repo.json" to """{"name":"CS Example","pluginLists":["https://cs.example/plugins.json"]}""",
        "https://cs.example/plugins.json" to """[{"internalName":"Kisskh","name":"Kisskh","url":"https://cs.example/k.cs3","version":3,"status":1,"language":"en","tvTypes":["AsianDrama","Movie"]},
            {"internalName":"AnimeKai","name":"AnimeKai","url":"https://cs.example/a.cs3","version":1,"status":1,"language":"en","tvTypes":["Anime"]},
            {"internalName":"Naughty","name":"Naughty","url":"https://cs.example/n.cs3","version":1,"status":1,"language":"en","tvTypes":["NSFW"]}]""",
        "https://tor.example/manifest.json" to """{"id":"tor","name":"Torrentio","version":"0.0.15","resources":["stream"],"types":["movie"],"catalogs":[]}""",
        "https://addon.example/configure" to "<html><body>Set it up</body></html>",
        "https://addon.example/manifest.json" to """{"id":"plv","name":"PlavioHD","version":"1.9.325","resources":["stream"],"types":["movie","series"],"catalogs":[]}""",
        "https://nuvio.example/manifest.json" to """{"name":"All-in-One-Nuvio","version":"1.0.0","scrapers":[{"id":"a","name":"A","filename":"a.js","supportedTypes":["movie"],"enabled":true}]}""",
        "https://music.example/list.json" to """{"name":"Tunes","music":[{"id":"t","name":"T","url":"t.js","version":1}]}""",
        "https://tv.example/list.m3u" to "#EXTM3U\n#EXTINF:-1,One\nhttps://tv.example/one.m3u8\n",
        "https://dir.example/lists.json" to """{"lists":[{"kind":"cloudstream","url":"https://cs.example/repo.json"},{"kind":"stremio","url":"https://tor.example/manifest.json"}]}""",
        "https://cutt.ly/mydir" to """{"lists":[{"kind":"cloudstream","url":"https://cs.example/repo.json"}]}""",
        "https://site.example" to "<!doctype html><html><head><title>Site</title></head><body><a href='/film/1'>A film</a></body></html>",
    )
    private fun store(): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = pages[url] ?: throw Exception("HTTP 404")
            override suspend fun follow(url: String): Pair<String, String> = url to (pages[url] ?: throw Exception("HTTP 404"))
        }
        return Store(p, scope).also { runBlocking { it.start().join() } }
    }

    @Test fun aListIsReadNotKept() {
        val s = store()
        val f = assertIs<LinkIs.OfList>(runBlocking { s.whatIs("https://cs.example/repo.json") })
        assertEquals("CS Example", f.repo.name); assertEquals(Kind.CloudStream, f.kind); assertFalse(f.had)
        assertEquals(3, f.repo.plugins.size)
        // Nothing kept by reading it.
        assertTrue(s.saved.repos.isEmpty())
        // Outside a private space, the NSFW one isn't offered.
        assertEquals(listOf("Kisskh", "AnimeKai"), s.offeredOf(f.repo).map { it.name })
        // Without its scheme, as people paste it.
        assertIs<LinkIs.OfList>(runBlocking { s.whatIs("cs.example/repo.json") })
    }

    @Test fun aLinkNamingExtensionsTicksThem() {
        val s = store()
        val f = assertIs<LinkIs.OfList>(runBlocking { s.whatIs("streamlah://install?repo=https://cs.example/repo.json&plugin=AnimeKai,Naughty") })
        // The NSFW one named isn't ticked outside a private space.
        assertEquals(setOf("AnimeKai"), f.ticked)
    }

    @Test fun addOnsByTheirManifestOrTheirPage() {
        val s = store()
        assertEquals("Torrentio", assertIs<LinkIs.OfAddon>(runBlocking { s.whatIs("https://tor.example/manifest.json") }).addon.name)
        assertEquals("Torrentio", assertIs<LinkIs.OfAddon>(runBlocking { s.whatIs("stremio://tor.example/manifest.json") }).addon.name)
        // Its own page (where it is set up): the manifest beside it.
        assertEquals("PlavioHD", assertIs<LinkIs.OfAddon>(runBlocking { s.whatIs("https://addon.example/configure") }).addon.name)
        assertTrue(s.saved.addons.isEmpty())
    }

    @Test fun nuvioMusicAndPlaylists() {
        val s = store()
        assertEquals("All-in-One-Nuvio", assertIs<LinkIs.OfNuvio>(runBlocking { s.whatIs("https://nuvio.example/manifest.json") }).list.name)
        assertEquals("Tunes", assertIs<LinkIs.OfMusic>(runBlocking { s.whatIs("https://music.example/list.json") }).list.name)
        assertIs<LinkIs.OfPlaylist>(runBlocking { s.whatIs("https://tv.example/list.m3u") })
    }

    @Test fun aWebPageIsAWebsiteLast() {
        val s = store()
        assertEquals("https://site.example/", assertIs<LinkIs.OfSite>(runBlocking { s.whatIs("site.example") }).url)
        // Nothing there at all: said, not taken for a site.
        assertIs<LinkIs.Unknown>(runBlocking { s.whatIs("https://gone.example/x") })
    }

    /** A directory (AIOlist's) pasted into the box: offered to Discover, by its address or its code, never taken for a list. */
    @Test fun aDirectoryIsForDiscover() {
        val s = store()
        val d = assertIs<LinkIs.OfDirectory>(runBlocking { s.whatIs("https://dir.example/lists.json") })
        assertEquals(2, d.lists); assertFalse(d.inUse)
        assertEquals("https://cutt.ly/mydir", assertIs<LinkIs.OfDirectory>(runBlocking { s.whatIs("mydir") }).url)
        s.setPrefs { it.copy(directory = "https://dir.example/lists.json") }
        assertTrue(assertIs<LinkIs.OfDirectory>(runBlocking { s.whatIs("dir.example/lists.json") }).inUse)
        // A list is still a list.
        assertIs<LinkIs.OfList>(runBlocking { s.whatIs("https://cs.example/repo.json") })
    }

    @Test fun otherLinksAreAskedAboutAsBefore() {
        val s = store()
        assertIs<LinkIs.OfLink>(runBlocking { s.whatIs("streamlah://pack?code=ABC234") })
        assertIs<LinkIs.OfLink>(runBlocking { s.whatIs("streamlah://friend?code=123456") })
    }

    @Test fun linksWordsAndCodes() {
        assertTrue(looksLikeLink("keiyoushi.github.io/extensions"))
        assertTrue(looksLikeLink("stremio://tor.example"))
        assertFalse(looksLikeLink("asura scans"))
        assertFalse(looksLikeLink("asura"))
        assertTrue(looksLikeCode("csasian"))
        assertTrue(looksLikeCode("!abc123"))
        assertFalse(looksLikeCode("asura scans"))
    }

    /** The tabs have no fields of their own: the box opened on one reads what is typed as that tab did. */
    @Test fun readAsTheTabReadIt() {
        val s = store()
        assertEquals("https://raw.githubusercontent.com/himanshu8443/vega-providers/main/manifest.json", runBlocking { s.meant("himanshu8443", Kind.Vega) })
        assertEquals("https://raw.githubusercontent.com/a/b/main/manifest.json", runBlocking { s.meant("https://github.com/a/b", Kind.Vega) })
        assertEquals("https://cs.example/repo.json", runBlocking { s.meant("https://cs.example/repo.json", Kind.Vega) })
        // Elsewhere, and from the + outside a tab, as it is.
        assertEquals("himanshu8443", runBlocking { s.meant("himanshu8443", Kind.CloudStream) })
        assertEquals("csasian", runBlocking { s.meant(" csasian ", null) })
    }

    /** What lights under the field: a guess by a link's look, then what it was read to be. */
    @Test fun whatLightsUp() {
        assertEquals(Takes.Mihon, guessed("https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.min.json"))
        assertEquals(Takes.Aidoku, guessed("https://aidoku-community.github.io/sources/index.min.json"))
        assertEquals(Takes.Stremio, guessed("stremio://tor.example/manifest.json"))
        assertEquals(Takes.Stremio, guessed("https://tor.example/configure"))
        assertEquals(Takes.CloudStream, guessed("https://cs.example/repo.json"))
        assertEquals(Takes.Live, guessed("https://iptv-org.github.io/iptv/index.m3u"))
        assertEquals(Takes.Kotatsu, guessed("https://github.com/x/y/releases/latest/download/plugin.jar"))
        assertEquals(Takes.Nuvio, guessed("nuvio://x.example/list.json"))
        assertEquals(null, guessed("https://site.example"))
        assertEquals(null, guessed("asura scans"))
        val s = store()
        assertEquals(Takes.CloudStream, takesOf(runBlocking { s.whatIs("https://cs.example/repo.json") }))
        assertEquals(Takes.Stremio, takesOf(runBlocking { s.whatIs("https://tor.example/manifest.json") }))
        assertEquals(Takes.Websites, takesOf(runBlocking { s.whatIs("site.example") }))
        assertEquals(null, takesOf(runBlocking { s.whatIs("https://gone.example/x") }))
    }
}
