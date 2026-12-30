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
        "https://github.com/mornyeapp/Mornye-Extension" to "<html>A repository</html>",
        "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/main/registry.json" to """{"version":1,"extensions":[{"id":"soundcloud","display_name":"SoundCloud","version":"1.0.16","download_url":"https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/main/extensions/soundcloud.sflx","category":"download"}]}""",
        "https://github.com/someone/lists" to "<html>A repository</html>",
        "https://box.example/tv" to """//x
            {"sites":[{"key":"a","name":"甲","type":1,"api":"https://a.example/api.php/provide/vod/"}],}""",
        "https://apps.example/vod" to "",
        "https://site.example" to "<!doctype html><html><head><title>Site</title></head><body><a href='/film/1'>A film</a></body></html>",
    )
    private fun store(): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = pages[url] ?: throw Exception("HTTP 404")
            // One gives a browser nothing, another an error: only TVBox's apps get their services.
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer =
                if (headers["User-Agent"] == "okhttp/4.12.0" && url in setOf("https://apps.example/vod", "https://refuses.example/vod")) Answer(200, """{"sites":[{"key":"a","name":"甲","type":1,"api":"https://a.example/api.php/provide/vod/"}]}""".encodeToByteArray()) else Answer(404, ByteArray(0))
            override suspend fun follow(url: String): Pair<String, String> = url to (pages[url] ?: throw Exception("HTTP 404"))
        }
        return Store(p, scope).also { runBlocking { it.start().join() } }
    }

    /** Mornye's repository, by its page on GitHub, is its list of music sources. */
    @Test fun mornyesRepository() {
        val l = assertIs<LinkIs.OfMusic>(runBlocking { store().whatIs("https://github.com/mornyeapp/Mornye-Extension") })
        assertEquals("Mornye", l.list.name); assertEquals(listOf("SoundCloud"), l.list.sources.map { it.name }); assertFalse(l.had)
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

    /** Kotatsu plugins of a form that can't be opened: said so (not "not a list"), however they are added. */
    @Test fun kotatsuPluginsNotOpened() {
        val s = store(); val redo = "https://kotatsu-83g.pages.dev/kotatsu/kotatsu-parsers-redo.json"
        val f = assertIs<LinkIs.Unopened>(runBlocking { s.whatIs(redo) }); assertTrue(f.alike); assertEquals(Takes.Kotatsu, takesOf(f))
        assertFalse(assertIs<LinkIs.Unopened>(runBlocking { s.whatIs("https://github.com/skepsun/kototoro-parsers") }).alike)
        assertFalse(runBlocking { s.addRepo(redo).await() }); assertTrue(s.notice.orEmpty().startsWith("Streamlah can't open this kind of Kotatsu plugin yet."), s.notice)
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

    /** A TVBox link is said to be one, not "not a list"; so is one service's own API. */
    @Test fun tvBoxLink() {
        val s = store()
        for (u in listOf("https://box.example/tv", "https://apps.example/vod", "https://refuses.example/vod", "https://a.example/api.php/provide/vod/")) { val f = assertIs<LinkIs.OfSite>(runBlocking { s.whatIs(u) }); assertTrue(f.box); assertFalse(f.had); assertEquals(Takes.TvBox, takesOf(f)) }
        assertFalse(assertIs<LinkIs.OfSite>(runBlocking { s.whatIs("https://site.example") }).box)
    }

    @Test fun nuvioMusicAndPlaylists() {
        val s = store()
        assertEquals("All-in-One-Nuvio", assertIs<LinkIs.OfNuvio>(runBlocking { s.whatIs("https://nuvio.example/manifest.json") }).list.name)
        assertEquals("Tunes", assertIs<LinkIs.OfMusic>(runBlocking { s.whatIs("https://music.example/list.json") }).list.name)
        assertIs<LinkIs.OfPlaylist>(runBlocking { s.whatIs("https://tv.example/list.m3u") })
    }

    @Test fun aListGoneIsSaidSo() {
        // A tester's Mangayomi list whose repository was taken down: said so, not "not a list" or "try again".
        val s = store()
        val gone = assertIs<LinkIs.Unknown>(runBlocking { s.whatIs("https://raw.githubusercontent.com/m2k3a/mangayomi-extensions/refs/heads/main/index.json") })
        assertEquals("The GitHub repository m2k3a/mangayomi-extensions is gone or private", gone.why)
        // The repository is there, the file isn't.
        assertEquals("Nothing is at that address. The list may have moved or been taken down", assertIs<LinkIs.Unknown>(runBlocking { s.whatIs("https://raw.githubusercontent.com/someone/lists/main/index.json") }).why)
        // As the tabs' and Discover's way adds it, too.
        assertFalse(runBlocking { s.addRepo("https://raw.githubusercontent.com/m2k3a/mangayomi-extensions/refs/heads/main/index.json").await() })
        assertEquals("The GitHub repository m2k3a/mangayomi-extensions is gone or private", s.notice)
    }

    /** Mihon's lists by what they are, as Mihon reads them, not by their names: Keiyoushi's index.min.json is gone, its index.json is JSON now. */
    @Test fun mihonsListsInEveryForm() {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val kei = "https://raw.githubusercontent.com/keiyoushi/extensions/repo"
        val ext = """{"name":"AchyManga","packageName":"eu.kanade.tachiyomi.extension.all.achymanga","resources":{"apkUrl":"https://x/a.apk","iconUrl":"https://x/a.png","jarUrl":"https://x/a.jar"},
            "extensionLib":"1.6","versionCode":"106001","versionName":"1.6.1","contentWarning":"CONTENT_WARNING_MIXED",
            "sources":[{"id":"9124545289113350724","name":"AchyManga","language":"es","homeUrl":"https://achymanga.online"},{"id":"2","name":"AchyManga","language":"en","homeUrl":"https://achymanga.online"}]},
            {"name":"Hentai","packageName":"eu.kanade.tachiyomi.extension.en.h","resources":{"apkUrl":"https://x/h.apk","iconUrl":""},"extensionLib":"1.6","versionCode":"3","versionName":"1.6.3",
            "contentWarning":"CONTENT_WARNING_NSFW","sources":[{"id":"3","name":"H","language":"en"}]}"""
        val head = """"name":"Keiyoushi","badgeLabel":"KEI","signingKey":"9add","contact":{"website":"https://keiyoushi.github.io"},"iconUrl":"https://keiyoushi.github.io/i.png""""
        val pages = mapOf(
            "$kei/index.json" to """{$head,"extensionList":{"extensions":[$ext]}}""",
            // Its extensions kept apart from it.
            "https://split.example/index.json" to """{$head,"extensionListUrl":"https://split.example/list.json"}""",
            "https://split.example/list.json" to """{"extensions":[$ext]}""",
            // The older repo.json, naming its newer list.
            "https://old.example/repo.json" to """{"meta":{"name":"Old","website":"https://old.example","signingKeyFingerprint":"ab"},"index_v2":"$kei/index.json"}""",
        )
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = pages[url] ?: throw Exception("HTTP 404")
            override suspend fun follow(url: String): Pair<String, String> = url to (pages[url] ?: throw Exception("HTTP 404"))
        }
        val s = Store(p, scope).also { runBlocking { it.start().join() } }
        for (at in listOf("$kei/index.json", "https://split.example/index.json", "https://old.example/repo.json", "mihon://extension-store?url=${java.net.URLEncoder.encode("$kei/index.json", "UTF-8")}")) {
            val f = assertIs<LinkIs.OfList>(runBlocking { s.whatIs(at) }, at)
            assertEquals("Keiyoushi", f.repo.name, at); assertTrue(f.repo.manga, at); assertFalse(f.repo.anime, at)
            val (a, h) = f.repo.plugins
            assertEquals("eu.kanade.tachiyomi.extension.all.achymanga", a.internalName); assertEquals("https://x/a.apk", a.url); assertEquals("https://x/a.jar", a.jar)
            assertEquals(106001, a.version); assertEquals("all", a.language); assertFalse(a.forAdults); assertEquals(listOf("https://achymanga.online"), a.sites)
            assertTrue(h.forAdults); assertEquals("en", h.language); assertEquals(null, h.jar)
        }
        // The address kept is the list's own: the old repo.json's newer one.
        assertEquals("$kei/index.json", assertIs<LinkIs.OfList>(runBlocking { s.whatIs("https://old.example/repo.json") }).repo.url)
    }

    /**
     * Yūzōnō's list pasted as its index.min.json (someone on Discord: "That link is not a list of extensions"): read as Aniyomi's by
     * its index.pb, by itself where that is missing or can't be read, and never here twice under its two addresses.
     */
    @Test fun aniyomisListByEitherAddress() {
        val yuzono = "https://raw.githubusercontent.com/yuzono/anime-repo/repo"
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        var readable = setOf("$yuzono/index.pb", "$yuzono/index.min.json")
        fun store() = Store(object : Platform by real {
            override val reads get() = true
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = throw Exception("HTTP 404")
            override suspend fun follow(url: String): Pair<String, String> = throw Exception("HTTP 404")
            override suspend fun manga(request: String): String = if (readable.any { "\"$it\"" in request })
                """{"result":{"name":"Yuzono","anime":true,"extensions":[{"package":"eu.kanade.tachiyomi.animeextension.all.onsen","name":"Onsen","apk":"o.apk","version":12,"lang":"all"}]}}""" else """{"error":"HTTP 404"}"""
        }, scope).also { runBlocking { it.start().join() } }
        val link = "aniyomi://add-repo?url=${java.net.URLEncoder.encode("$yuzono/index.min.json", "UTF-8")}"
        for (typed in listOf("$yuzono/index.min.json", link)) {
            readable = setOf("$yuzono/index.pb", "$yuzono/index.min.json")
            val f = assertIs<LinkIs.OfList>(runBlocking { store().whatIs(typed) }, typed)
            assertEquals(Kind.Aniyomi, f.kind); assertEquals("$yuzono/index.pb", f.repo.url); assertEquals(Takes.Aniyomi, takesOf(f))
            readable = setOf("$yuzono/index.min.json")
            assertEquals("$yuzono/index.min.json", assertIs<LinkIs.OfList>(runBlocking { store().whatIs(typed) }, typed).repo.url)
        }
        // Added while only the old one could be read, then again when both can.
        val s = store()
        assertTrue(runBlocking { s.addRepo("$yuzono/index.min.json").await() })
        readable = setOf("$yuzono/index.pb", "$yuzono/index.min.json")
        for (typed in listOf("$yuzono/index.min.json", "$yuzono/index.pb", link)) {
            assertTrue(assertIs<LinkIs.OfList>(runBlocking { s.whatIs(typed) }, typed).had, typed)
            assertTrue(runBlocking { s.addRepo(typed).await() }, typed)
            assertEquals(listOf("$yuzono/index.min.json"), s.saved.repos.map { it.url }, typed)
        }
        // Discover's directory may name it by the other address: offered once.
        val other = Repo("$yuzono/index.pb", "Yuzono", plugins = s.saved.repos[0].plugins, manga = true, anime = true)
        assertEquals(listOf("$yuzono/index.min.json"), s.discovery.withOwn(listOf(ListRead(other.url, other.name, other))).map { it.url })
        assertEquals(Takes.Aniyomi, guessed("$yuzono/index.min.json"))
    }

    /**
     * A list that moves to an index.pb, its index.min.json gone or "Outdated App" in its place: one here by the old address goes on
     * by it, its extensions and updates the newer file's, in Discover too; a closed one keeps what it had, never the stand-in.
     */
    @Test fun aListThatMoves() {
        val at = "https://raw.githubusercontent.com/someone/manga/repo"
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        fun list(v: Int, vararg names: String) = """{"result":{"name":"Some","extensions":[${names.joinToString(",") { """{"package":"eu.kanade.tachiyomi.extension.en.$it","name":"$it","apk":"https://x/$it.apk","version":$v,"lang":"en"}""" }}]}}"""
        val old = list(1, "a", "b", "c", "d"); val outdated = list(1, "keiyoushi", "mihon")
        val host = HashMap<String, String>(); val pages = HashMap<String, String>()
        val s = Store(object : Platform by real {
            override val reads get() = true
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = pages[url] ?: throw Exception("HTTP 404")
            override suspend fun follow(url: String): Pair<String, String> = url to (pages[url] ?: throw Exception("HTTP 404"))
            override suspend fun manga(request: String): String = host.entries.firstOrNull { "\"${it.key}\"" in request }?.value ?: """{"error":"HTTP 404"}"""
        }, scope).also { runBlocking { it.start().join() } }
        fun here() = s.saved.repos.single().let { r -> assertEquals("$at/index.min.json", r.url); r.plugins.map { it.name + it.version } }
        host["$at/index.min.json"] = old
        assertTrue(runBlocking { s.addRepo("$at/index.min.json").await() }); assertEquals(listOf("a1", "b1", "c1", "d1"), here())
        // Moved, the old file a stand-in, then gone.
        host["$at/index.min.json"] = outdated; host["$at/index.pb"] = list(2, "a", "b", "c", "d", "e")
        runBlocking { s.refreshRepos(quiet = true).join() }; assertEquals(listOf("a2", "b2", "c2", "d2", "e2"), here())
        host.remove("$at/index.min.json"); host["$at/index.pb"] = list(3, "a", "b", "c", "d", "e")
        runBlocking { s.refreshRepos(quiet = true).join() }; assertEquals("a3", here().first())
        // As Discover reads the address a directory names.
        assertEquals(5, runBlocking { s.readList("$at/index.min.json") }.plugins.size)
        // Pasted by its newer address, it is the one here.
        assertTrue(runBlocking { s.addRepo("$at/index.pb").await() }); assertEquals("a3", here().first())
        // Closed, or the newer file unreachable for a moment: what it had stays, refreshed, opened or pasted again.
        host.remove("$at/index.pb"); host["$at/index.min.json"] = outdated
        runBlocking { s.refreshRepos(quiet = true).join(); s.look(s.saved.repos.single()); s.addRepo("$at/index.min.json").await() }
        assertEquals(5, here().size); assertEquals("a3", here().first())
        // A list that only lost some, or is small, is as it is now.
        host["$at/index.min.json"] = list(4, "b"); runBlocking { s.refreshRepos(quiet = true).join() }; assertEquals(listOf("b4"), here())
        // A repo.json naming a newer list that isn't there (Komikku's), and the older list named index.json (Aniyomi's own).
        val k = "https://k.example/repo"; host["$k/index.pb"] = old
        pages["$k/repo.json"] = """{"index_v2":"https://gone.example/index.pb","meta":{"name":"K","signingKeyFingerprint":"ab"}}"""
        assertEquals(4, assertIs<LinkIs.OfList>(runBlocking { s.whatIs("$k/repo.json") }).repo.plugins.size)
        val o = "https://o.example/repo/index.json"; host[o] = old; pages[o] = """[{"name":"Aniyomi: Drive","pkg":"eu.kanade.tachiyomi.animeextension.all.drive","apk":"d.apk","code":1}]"""
        assertEquals(o, assertIs<LinkIs.OfList>(runBlocking { s.whatIs(o) }).repo.url)
    }

    @Test fun mihonsLinks() {
        val kei = "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.json"
        assertEquals(kei, listAddresses("mihon://extension-store?url=https%3A%2F%2Fraw.githubusercontent.com%2Fkeiyoushi%2Fextensions%2Frepo%2Findex.json").first())
        assertEquals(kei, listAddresses("tachiyomi://add-repo?url=$kei").first())
        assertEquals(kei, listAddresses("aniyomi://extension-store?name=K&url=$kei").first())
        assertEquals(Gives.List, parseLink("mihon://extension-store?url=$kei")?.gives)
        // Each app's link opens the app here too (Android, iPhone, Mac): LNReader's as well.
        assertEquals("https://x.example/plugins.min.json", parseLink("lnreader://repo/add?url=https%3A%2F%2Fx.example%2Fplugins.min.json")?.address)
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
