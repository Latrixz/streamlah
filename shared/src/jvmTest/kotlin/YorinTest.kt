package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** Yorin's extensions: run as Yorin's app runs them (its manga host, its media prelude), on yorin.js over nuvio.js. */
class YorinTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // The Mac's browser helper, as the app carries it, for a source that reads its site in a page (Comix).
    init { File("../desktopApp/native/macos").canonicalFile.takeIf { File(it, "streamlah-web").exists() }?.let { System.setProperty("streamlah.native", it.path) } }
    private val dir = File("/tmp/sl-yorin").apply { mkdirs() }
    private val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope)
    private val kept = HashMap<String, Map<String, String>>()
    private val plugins = MangayomiPlugins(platform, { k, p -> kept[k] = p }) { _, _ -> null }

    private val list = "https://raw.githubusercontent.com/harold0011/ext-index/repo/index.json"
    private val mangaEntry = """{"name":"Test","pkg":"all.test","versionCode":3,"versionName":"2.3","lang":"all","nsfw":false,"api":2,"file":"all.test.js","sha256":"SHA","icon":"icon/all.test.png",
        "sources":[{"name":"Test","lang":"en","id":"1","baseUrl":"https://example.com"},{"name":"Test","lang":"fr","id":"2","baseUrl":"https://example.com"}]}"""
    private val mediaEntry = """{"name":"Anime","pkg":"en.anime","kind":"media","mediaApi":1,"type":["anime"],"versionCode":1,"versionName":"1.1","lang":"en","nsfw":false,"file":"en.anime.js","sha256":"SHA","icon":"icon/en.anime.png","id":"anime","baseUrl":"https://anime.example","hasSettings":true}"""
    private fun info(entry: String) = YorinParts.plugin(Json.parseToJsonElement(entry).jsonObject, list)!!
    private fun write(name: String, js: String): String = File(dir, "$name.js").apply { writeText(js) }.path.also { plugins.forget(it) }
    private fun installed(path: String, entry: String, prefs: Map<String, String> = emptyMap()) = info(entry).let { Installed(it, path, emptyList(), null, it.internalName, prefs = prefs) }
    private fun call(path: String, entry: String, fn: String, vararg args: JsonElement, at: Int = 0, prefs: Map<String, String> = emptyMap()) =
        runBlocking { plugins.call(installed(path, entry, prefs), fn, JsonArray(args.toList()), 20_000, at) }

    /**
     * A manga extension as Yorin's build makes one: an IIFE naming __extension, whose default is what its SDK's defineExtension
     * gives (api, sources, describe, invoke), written against __host alone. Two sources, as a multi-language one has.
     */
    private val manga = """
        "use strict";
        var __extension = (() => {
          const host = () => __host;
          const langs = ["en", "fr"];
          function get(index, url, extra) {
            return new Promise((ok, no) => host().http(JSON.stringify(Object.assign({ source: index, url, method: "GET", headers: {}, body: null, bodyBase64: null, fetch: "document", initiator: null, cookies: [], rateLimit: null, ensureSuccess: true, responseType: "text" }, extra || {})),
              (e, r) => (e !== null ? no(new Error(e)) : ok(JSON.parse(r)))));
          }
          const page = '<html><body><div class="Item"><a href="/m/1"><img src="/i/1.jpg"> One &amp; Two </a></div><div class="item"><a href="/m/2">Two</a><span>x</span></div><a class="next" href="?p=2">next</a></body></html>';
          const calls = {
            getPopularManga(index, [n]) {
              const doc = host().parseHtml(page, "https://example.com/list");
              const items = doc.select("div.item").map((e) => {
                const a = e.selectFirst("a");
                return { url: a.attr("href"), title: a.text(), thumbnail_url: a.selectFirst("img") ? a.selectFirst("img").absUrl("src") : null };
              });
              const second = doc.select("div.item")[1];
              const facts = [doc.location(), second.children().map((c) => c.tagName()).join(","), second.selectFirst("span").parent().hasClass("item"), String(doc.selectFirst("a.next").hasAttr("href")), doc.selectFirst("a.missing") === null ? "none" : "some", second.selectFirst("a").attr("abs:href"), second.selectFirst("a").nextElementSibling().ownText()];
              return { mangas: items.concat([{ url: "/facts", title: facts.join("|") }]), hasNextPage: !!doc.selectFirst("a.next") };
            },
            getLatestUpdates() { return { mangas: [], hasNextPage: false }; },
            getSearchManga(index, [n, query, filters]) {
              // What it was asked with, filters and all: "type=2 done=true genres=[1,0] sort=1 asc".
              const f = filters || [];
              const said = f.length ? " " + ["type=" + f[0].state, "done=" + f[1].state, "genres=" + JSON.stringify(f[3].state.map((g) => g.state)), "sort=" + (f[4].state ? f[4].state.index + " " + (f[4].state.ascending ? "asc" : "desc") : "none")].join(" ") : "";
              return { mangas: [{ url: "/s/" + query, title: "Found " + query + " " + langs[index] + said }], hasNextPage: false };
            },
            getMangaUpdate(index, [m]) {
              const kept = host().prefGet(index, "q"), q = kept == null ? null : JSON.parse(kept);
              return { manga: { url: m.url, title: "Name of " + m.title, description: "About", author: "A", artist: "B", genre: "Action, Drama", status: 2, thumbnail_url: "https://img/c.jpg" },
                chapters: [{ url: "/c/2", name: "Chapter 2", chapter_number: 2, date_upload: 0, scanlator: q }, { url: "/c/1.5", name: "Extra", chapter_number: 1.5, date_upload: 0, scanlator: null }] };
            },
            getPageList(index) { if (index === 1) return [{ index: 0, url: "", imageUrl: "https://img/p1.jpg#swap" }];
              return [{ index: 0, url: "", imageUrl: "https://img/p1.jpg" }, { index: 1, url: "https://example.com/reader/2", imageUrl: null }]; },
            getImageUrl(index, [p]) { return p.url + ".jpg"; },
            getImageRequest(index, [p]) { return { url: p.imageUrl, headers: { Referer: "https://example.com/" } }; },
            // The second source scrambles its pictures as Asura Scans does: the two halves swapped, the order in the address.
            getImageTransform(index, [p, w, h]) {
              if (!(p.imageUrl || "").includes("#swap")) return null;
              const half = Math.trunc(w / 2);
              return { width: half * 2, height: h, tiles: [{ sx: 0, sy: 0, sw: half, sh: h, dx: half, dy: 0 }, { sx: half, sy: 0, sw: half, sh: h, dx: 0, dy: 0 }] };
            },
            async getFilterList() {
              return [{ type: "select", name: "Type", values: ["All", "Manga", "Manhwa"], state: 0 }, { type: "checkbox", name: "Completed", state: false },
                { type: "header", name: "Genres below" },
                { type: "group", name: "Genres", state: [{ type: "tristate", name: "Action", state: 0 }, { type: "tristate", name: "Drama", state: 0 }] },
                { type: "sort", name: "Sort", values: ["Popular", "Newest"], state: null }];
            },
          };
          return { default: {
            api: 2, sources: langs.map((l) => ({ lang: l })),
            describe(i) {
              return JSON.stringify({ name: "Test", lang: langs[i], baseUrl: "https://example.com", supportsLatest: i === 0, versionId: 1, id: String(i + 1),
                client: { userAgent: null, headers: {}, rateLimits: [] },
                preferences: [
                  { type: "list", key: "q", title: "Quality", summary: "Which", entries: [{ title: "High", value: "h" }, { title: "Low", value: "l" }], default: "h" },
                  { type: "toggle", key: "t", title: "Tidy", summary: null, default: true },
                  { type: "multiselect", key: "m", title: "Many", summary: null, entries: [{ title: "A", value: "a" }], default: ["a"] },
                ], hasImageTransform: i === 1 });
            },
            invoke(i, method, args, cb) {
              const fn = calls[method];
              if (!fn) { cb("Unknown call " + method, null); return; }
              Promise.resolve().then(() => fn(i, JSON.parse(args))).then((r) => cb(null, JSON.stringify(r ?? null)), (e) => cb("Test (" + langs[i].toUpperCase() + ") " + method + " failed: " + e, null));
            },
            rateLimitFor() { return null; }, cookiesFor() { return "[]"; },
          } };
        })();
    """

    /** A media source in Zangetsu's form (plain functions), as Yorin's prelude registers one. */
    private val media = """
        function getInfo() { return { name: "Anime", lang: "en", baseUrl: "https://anime.example", type: "anime", version: "1.1" }; }
        function getSettings() { return [{ key: "server", label: "Server", type: "enum", default: "a", options: [{ value: "a", label: "A" }, { value: "b", label: "B" }] }, { key: "dub", label: "Dubbed", type: "bool", default: false }]; }
        async function getHome() {
          return [{ title: "Trending", id: "trending", items: [{ id: "1", title: "One", url: "/a/1", cover: "https://img/1.jpg" }] }, { title: "Empty", items: [] }];
        }
        async function getHomePage(id, page) { return page > 2 ? [] : [{ id: id + page, title: "Page " + page + " of " + id, url: "/a/" + id + page }]; }
        async function search(q, page) { return [{ id: "s", title: "Found " + q, url: "/a/s" }]; }
        async function getDetail(url) {
          const doc = __host.parseHtml("<p class='d'>Story <b>bold</b></p>", "https://anime.example" + url);
          return { id: "1", title: "Show", url, cover: "https://img/1.jpg", description: doc.selectFirst("p.d").text(), status: "Finished Airing", genres: ["Action"], studios: ["S"], malId: 5114, episodes: [] };
        }
        async function getEpisodes(url) { return [{ id: "e1", number: 1, title: null, url: "/e/1" }, { id: "e2", number: 2, title: "The second", url: "/e/2" }]; }
        async function getVideoSources(url) {
          const plain = await aesDecrypt({ mode: "cbc", keyHex: "000102030405060708090a0b0c0d0e0f", ivHex: "0f0e0d0c0b0a09080706050403020100", dataB64: "${aes("https://cdn/x")}" });
          return [{ url: plain + "/master.m3u8", quality: "auto", headers: { Referer: "https://anime.example/" }, kind: __settings[__SOURCE_ID].dub ? "dub" : "sub", label: "Zoko",
            subtitles: [{ url: "https://cdn/en.vtt", lang: "en", label: "English" }] }, { url: "https://cdn/b", container: "hls", quality: "1080p", headers: {}, kind: "raw", subtitles: [] }];
        }
    """
    private fun aes(text: String): String {
        val c = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(ByteArray(16) { it.toByte() }, "AES"), javax.crypto.spec.IvParameterSpec(ByteArray(16) { (15 - it).toByte() }))
        return java.util.Base64.getEncoder().encodeToString(c.doFinal(text.toByteArray()))
    }

    @Test fun list() {
        val entries = listOf(mangaEntry, mediaEntry).map { Json.parseToJsonElement(it).jsonObject }
        assertTrue(YorinParts.isList(entries))
        // Mihon's have an .apk and no SHA-256; Mangayomi's a number for an id and no package.
        assertFalse(YorinParts.isList(listOf(buildJsonObject { put("name", "n"); put("pkg", "p"); put("apk", "a.apk") })))
        assertFalse(MangayomiParts.isList(entries))
        val r = YorinParts.repo(list, entries)
        assertEquals("Yorin", r.name); assertTrue(r.yorin); assertFalse(r.myo)
        assertEquals(listOf("yrn-all.test", "yrn-en.anime"), r.plugins.map { it.internalName })
        val m = r.plugins[0]; val a = r.plugins[1]
        assertEquals("https://raw.githubusercontent.com/harold0011/ext-index/repo/all.test.js", m.url)
        assertEquals("https://raw.githubusercontent.com/harold0011/ext-index/repo/icon/all.test.png", m.iconUrl)
        assertEquals(listOf(MangaParts.KIND), m.tvTypes); assertEquals(listOf(MangaParts.ANIME), a.tvTypes)
        assertNull(m.language); assertEquals("en", a.language)
        assertEquals(3, m.version); assertEquals("2.3", m.description)
        assertEquals(YorinParts.MANGA, YorinParts.kindOf(m)); assertEquals(YorinParts.MEDIA, YorinParts.kindOf(a)); assertEquals("sha", YorinParts.shaOf(m)); assertEquals("anime", YorinParts.idOf(a))
        assertEquals(listOf("https://example.com"), m.sites)
        assertEquals("harold0011/other", YorinParts.repo("https://raw.githubusercontent.com/harold0011/other/repo/index.json", entries).name)
        // A host newer than the one here: not offered.
        assertNull(YorinParts.plugin(Json.parseToJsonElement(mangaEntry.replace("\"api\":2", "\"api\":3")).jsonObject, list))
        assertNull(YorinParts.plugin(Json.parseToJsonElement(mediaEntry.replace("\"mediaApi\":1", "\"mediaApi\":2")).jsonObject, list))
        assertEquals(listOf("https://h/repo/index.json", "https://h/repo/media.json"), YorinParts.siblings("https://h/repo/media.json").sorted())
        assertEquals(listOf("https://h/own.json"), YorinParts.siblings("https://h/own.json"))
        assertEquals("yorin", Directory.kindAt("https://raw.githubusercontent.com/harold0011/ext-index/repo/index.json"))
    }

    @Test fun manga() = runBlocking {
        val p = write("manga", manga)
        val about = call(p, mangaEntry, "about")!!.jsonObject
        assertTrue(about["settings"]!!.jsonPrimitive.boolean)
        // Its sources: those in a language the person reads, named apart by it where two share a name.
        val all = YorinParts.sources(info(mangaEntry), "k", about, setOf("en", "fr"))
        assertEquals(listOf("Test (EN)", "Test (FR)"), all.map { it.name }); assertEquals(listOf(0, 1), all.map { it.yorin })
        assertEquals(listOf(listOf(MangayomiParts.POPULAR, MangayomiParts.LATEST), listOf(MangayomiParts.POPULAR)), all.map { it.sections }, "the second has no latest")
        val fr = YorinParts.sources(info(mangaEntry), "k", about, setOf("fr")).single()
        assertEquals("Test", fr.name); assertEquals(1, fr.yorin); assertTrue(fr.myo)
        assertEquals("Test", YorinParts.sources(info(mangaEntry), "k", about, setOf("de")).first().name.substringBefore(" "), "none in a language read: all")
        val source = all[0]

        val page = MangayomiParts.page(call(p, mangaEntry, "popular", JsonPrimitive(1)), source)
        // Jsoup's classes match whatever their case, as Yorin's app's do.
        assertEquals(listOf("One & Two", "Two"), page.items.take(2).map { it.name })
        assertEquals(listOf("/m/1", "/m/2"), page.items.take(2).map { it.url })
        assertEquals("https://example.com/i/1.jpg", page.items[0].poster)
        assertEquals("https://example.com/list|a,span|true|true|none|https://example.com/m/2|x", page.items[2].name)
        assertTrue(page.more)
        assertEquals("Found x fr", MangayomiParts.page(call(p, mangaEntry, "search", JsonPrimitive("x"), JsonPrimitive(1), at = 1), fr).items.single().name, "the second source asked")

        val d = MangayomiParts.details(call(p, mangaEntry, "detail", JsonPrimitive("/m/1"), JsonPrimitive("One")), page.items[0], source)
        assertEquals("Name of One", d.title.name); assertEquals("https://img/c.jpg", d.title.poster)
        assertEquals("About", d.plot); assertEquals(listOf("Action", "Drama"), d.tags); assertEquals("Completed", d.status)
        assertEquals(mapOf("web" to "https://example.com/m/1"), d.ids)
        assertEquals(listOf("/c/1.5", "/c/2"), d.episodes.map { it.data }, "oldest first")
        assertEquals(listOf("Extra", "Chapter 2"), d.episodes.map { it.name })
        assertNull(d.episodes[1].plot, "a setting not set: none kept")

        // Set, it is kept with the extension under its source, and given back to it the next time.
        val set = MangayomiParts.settings(call(p, mangaEntry, "setting", JsonPrimitive("q"), JsonPrimitive("l")))
        assertEquals(listOf("list", "switch", "multi"), set.map { it.type })
        assertEquals("l", set[0].value!!.jsonPrimitive.content); assertEquals(listOf("h", "l"), set[0].values); assertEquals(listOf("High", "Low"), set[0].entries)
        assertEquals(true, set[1].value!!.jsonPrimitive.boolean, "a switch not set is as it starts")
        assertEquals(mapOf("y0:q" to "\"l\""), kept["yrn-all.test"])
        assertEquals("l", MangayomiParts.details(call(p, mangaEntry, "detail", JsonPrimitive("/m/1"), prefs = kept["yrn-all.test"]!!), page.items[0], source).episodes[1].plot)
        assertEquals("h", MangayomiParts.settings(call(p, mangaEntry, "settings", at = 1, prefs = kept["yrn-all.test"]!!))[0].value!!.jsonPrimitive.content, "each source's own")

        val pages = MangayomiParts.pages(call(p, mangaEntry, "pages", JsonPrimitive("/c/1")))
        assertEquals(listOf("https://img/p1.jpg", "https://example.com/reader/2.jpg"), pages.map { it.url })
        assertEquals(listOf("""{"Referer":"https://example.com/"}""", """{"Referer":"https://example.com/"}"""), pages.map { it.image })
        assertEquals(listOf(null, null), pages.map { it.tiles }, "a source that doesn't scramble: nothing to ask")
    }

    /** A source that reads its site in a browser (Comix): its options go to the app's, what the page posted comes back. */
    @Test fun webview() = runBlocking {
        var asked: JsonElement? = null
        val viewing = MangayomiPlugins(platform, { _, _ -> }) { what, payload ->
            if (what != "webview") null else { asked = payload; """{"payloads":["{\"t\":\"Seen\"}"],"result":"polled","html":"<p></p>","url":"https://example.com/browse?p=1","timedOut":false}""" }
        }
        val js = """
            "use strict";
            var __extension = (() => {
              const view = (o) => new Promise((ok, no) => __host.webview(JSON.stringify(Object.assign({ timeoutMs: 30000 }, o)), (e, r) => e !== null ? no(new Error(e)) : ok(JSON.parse(r))));
              const calls = {
                async getPopularManga(index, [n]) {
                  const r = await view({ url: "https://example.com/browse?p=" + n, script: "__tachiyomi.done()", loadImages: false });
                  return { mangas: r.payloads.map((p) => ({ url: "/m", title: JSON.parse(p).t + " " + r.result + " " + r.url })), hasNextPage: r.timedOut };
                },
              };
              return { default: {
                api: 2, sources: [{ lang: "en" }],
                describe: () => JSON.stringify({ name: "View", lang: "en", baseUrl: "https://example.com", supportsLatest: false, versionId: 1, id: "1", client: { userAgent: null, headers: {}, rateLimits: [] }, preferences: [], hasImageTransform: false }),
                invoke(i, method, args, cb) { Promise.resolve().then(() => calls[method](i, JSON.parse(args))).then((r) => cb(null, JSON.stringify(r)), (e) => cb(String(e), null)); },
                rateLimitFor() { return null; }, cookiesFor() { return "[]"; },
              } };
            })();
        """.trimIndent()
        val p = write("view", js)
        val source = YorinParts.sources(info(mangaEntry), "k", call(p, mangaEntry, "about")!!.jsonObject, setOf("en")).first()
        val page = MangayomiParts.page(runBlocking { viewing.call(installed(p, mangaEntry), "popular", JsonArray(listOf(JsonPrimitive(2))), 20_000, 0) }, source)
        assertEquals("Seen polled https://example.com/browse?p=1", page.items.single().name)
        assertFalse(page.more)
        val o = asked!!.jsonObject
        assertEquals("https://example.com/browse?p=2", o["url"]!!.jsonPrimitive.content)
        assertEquals(30000, o["timeoutMs"]!!.jsonPrimitive.int); assertEquals("__tachiyomi.done()", o["script"]!!.jsonPrimitive.content)
        // Where there is no browser to give it, it is told so, as Yorin's own SDK would be.
        val none = MangayomiPlugins(platform, { _, _ -> }) { _, _ -> null }
        val failed = assertFailsWith<EngineError> { none.call(installed(p, mangaEntry), "popular", JsonArray(listOf(JsonPrimitive(1))), 20_000, 0) }
        assertTrue("not answered" in failed.message.orEmpty(), failed.message)
    }

    /** A Yorin source's filters: its Filters page as Mihon's, and its search asked with those chosen. */
    @Test fun filters() = runBlocking {
        val p = write("manga", manga)
        val c = MangaParts.category(call(p, mangaEntry, "filters") as JsonArray)!!
        assertEquals(listOf("0" to "Type", "1" to "Completed", "3.0" to "Action", "3.1" to "Drama"), c.filters.map { it.key to it.name })
        assertEquals(listOf("Manga", "Manhwa"), c.filters[0].options.map { it.label }, "its first, All, is the page's own All")
        assertEquals(listOf("4|0|desc", "4|0|asc", "4|1|desc", "4|1|asc"), c.sorts.map { it.value })
        val set = buildJsonObject { put("0", "2"); put("1", "1"); put("3.0", "1"); put("4", "1|asc") }
        assertEquals("Found x en type=2 done=true genres=[1,0] sort=1 asc", MangayomiParts.page(call(p, mangaEntry, "filtered", JsonPrimitive(1), JsonPrimitive("x"), set), info(mangaEntry).let { YorinParts.sources(it, "k", call(p, mangaEntry, "about")!!.jsonObject, setOf("en")).first() }).items.single().name)
        assertEquals("Found  en type=0 done=false genres=[0,0] sort=none", MangayomiParts.page(call(p, mangaEntry, "filtered", JsonPrimitive(1), JsonPrimitive(""), JsonObject(emptyMap())), YorinParts.sources(info(mangaEntry), "k", call(p, mangaEntry, "about")!!.jsonObject, setOf("en")).first()).items.single().name, "none chosen: its own")
    }

    /** A source that scrambles its pictures (Asura Scans): each page says so, and its extension says where its tiles go. */
    @Test fun scrambled() = runBlocking {
        val p = write("manga", manga)
        val page = MangayomiParts.pages(call(p, mangaEntry, "pages", JsonPrimitive("/c/1"), at = 1)).single()
        assertEquals("https://img/p1.jpg#swap", page.url)
        val asked = Json.parseToJsonElement(page.tiles!!)
        val u = untangleOf(call(p, mangaEntry, "transform", asked, JsonPrimitive(41), JsonPrimitive(10), at = 1))!!
        assertEquals(40, u.width); assertEquals(10, u.height)
        assertEquals(listOf(Tile(0, 0, 20, 10, 20, 0, 20, 10), Tile(20, 0, 20, 10, 0, 0, 20, 10)), u.tiles, "dw and dh as sw and sh where not said")
        assertNull(untangleOf(call(p, mangaEntry, "transform", JsonObject(mapOf("index" to JsonPrimitive(0), "url" to JsonPrimitive(""), "imageUrl" to JsonPrimitive("https://img/x.jpg"))), JsonPrimitive(40), JsonPrimitive(10), at = 1)), "one it leaves as it is")
        assertNull(untangleOf(Json.parseToJsonElement("""{"width":0,"height":5,"tiles":[]}""")))
        assertNull(untangleOf(Json.parseToJsonElement("""{"width":5,"height":5,"tiles":[{"sx":0,"sy":0,"sw":-1,"sh":5,"dx":0,"dy":0}]}""")))

        // Put back together: red on the left of the page and blue on the right, where the picture came the other way round.
        val f = File.createTempFile("scrambled", ".png")
        java.awt.image.BufferedImage(41, 10, 1).also { for (x in 0 until 41) for (y in 0 until 10) it.setRGB(x, y, if (x < 20) 0x0000FF else 0xFF0000) }.let { javax.imageio.ImageIO.write(it, "png", f) }
        val out = javax.imageio.ImageIO.read(untangle(f.path, u)!!.inputStream())
        assertEquals(40 to 10, out.width to out.height)
        fun near(rgb: Int, want: Int) = listOf(16, 8, 0).all { kotlin.math.abs((rgb shr it and 0xFF) - (want shr it and 0xFF)) < 40 }
        assertTrue(near(out.getRGB(5, 5), 0xFF0000), "left: red"); assertTrue(near(out.getRGB(35, 5), 0x0000FF), "right: blue")
    }

    @Test fun media() = runBlocking {
        val p = write("media", media)
        val about = call(p, mediaEntry, "about")!!.jsonObject
        val source = YorinParts.sources(info(mediaEntry), "k", about, setOf("en")).single()
        assertEquals("Anime", source.name); assertEquals(listOf(MangaParts.ANIME), source.types); assertTrue(MangayomiParts.run { source.played })
        assertTrue(about["settings"]!!.jsonPrimitive.boolean)

        val rows = call(p, mediaEntry, "home")!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("Trending"), rows.map { it["name"]!!.jsonPrimitive.content }, "an empty row is left out")
        assertEquals("trending", rows[0]["section"]!!.jsonPrimitive.content)
        assertEquals(listOf("One"), MangayomiParts.page(rows[0], source).items.map { it.name })
        val next = MangayomiParts.page(call(p, mediaEntry, "row", JsonPrimitive("trending"), JsonPrimitive(2)), source)
        assertEquals(listOf("Page 2 of trending"), next.items.map { it.name }); assertTrue(next.more)
        assertEquals("Found x", MangayomiParts.page(call(p, mediaEntry, "search", JsonPrimitive("x"), JsonPrimitive(1)), source).items.single().name)

        val t = Title("One", "/a/1", source.id)
        val d = MangayomiParts.details(call(p, mediaEntry, "detail", JsonPrimitive("/a/1")), t, source)
        assertEquals("Show", d.title.name); assertEquals(MangaParts.ANIME, d.title.type)
        assertEquals("Story bold", d.plot); assertEquals("Completed", d.status)
        assertEquals("5114", d.ids["mal"]); assertEquals("https://anime.example/a/1", d.ids["web"])
        // Its episodes asked apart where its details have none; in order, numbered by what it says.
        assertEquals(listOf("/e/1", "/e/2"), d.episodes.map { it.data }); assertEquals(listOf(1, 2), d.episodes.map { it.number })
        assertEquals("The second", d.episodes[1].name)

        val s = MangayomiParts.streams(call(p, mediaEntry, "videos", JsonPrimitive("/e/1")), source)
        assertEquals(listOf("https://cdn/x/master.m3u8", "https://cdn/b"), s.links.map { it.url }, "AES through the app's own")
        assertEquals(listOf("M3U8", "M3U8"), s.links.map { it.type }, "an HLS one by what it says, not its address")
        assertEquals(listOf("Zoko · Sub", "1080p · Raw"), s.links.map { it.name }); assertEquals(1080, s.links[1].quality)
        assertEquals(mapOf("Referer" to "https://anime.example/"), s.links[0].headers)
        assertEquals(listOf("English"), s.subtitles.map { it.lang })

        val set = MangayomiParts.settings(call(p, mediaEntry, "setting", JsonPrimitive("dub"), JsonPrimitive(true)))
        assertEquals(listOf("list", "switch"), set.map { it.type }); assertEquals(listOf("A", "B"), set[0].entries)
        assertEquals(mapOf("m:dub" to "true"), kept["yrn-en.anime"])
        assertEquals("Zoko · Dub", MangayomiParts.streams(call(p, mediaEntry, "videos", JsonPrimitive("/e/1"), prefs = kept["yrn-en.anime"]!!), source).links[0].name, "its settings as it was told them")
    }

    @Test fun broken() = runBlocking {
        // A request refused (this network's own machines) fails the call, which says so as the extension words it.
        val p = write("broken", manga.replace("getLatestUpdates() { return { mangas: [], hasNextPage: false }; }", "getLatestUpdates(index) { return get(index, \"http://127.0.0.1:9/x\").then(() => ({ mangas: [], hasNextPage: false })); }"))
        val e = assertFailsWith<EngineError> { call(p, mangaEntry, "latest", JsonPrimitive(1)) }
        assertTrue(e.message.orEmpty().startsWith("Test (EN) getLatestUpdates failed:"), e.message)
        assertTrue("127.0.0.1" in e.message.orEmpty(), e.message)
        val notOne = write("notone", "var x = 1;")
        assertFailsWith<EngineError> { call(notOne, mangaEntry, "about") }
        assertFailsWith<EngineError> { call(notOne, mediaEntry, "about") }
        Unit
    }

    /**
     * Against the real sites: YORIN_LIVE=1 reads Yorin's lists (or YORIN_LIST=<its index.json>), YORIN_ONLY=<a part of
     * their names>. Each extension's first page, a title, and its first chapter's pages or first episode's videos. Says how
     * far each got; fails only where none got anywhere.
     */
    @Test fun live() = runBlocking {
        if (System.getenv("YORIN_LIVE") == null) return@runBlocking
        val at = System.getenv("YORIN_LIST") ?: list
        val only = System.getenv("YORIN_ONLY")?.lowercase()
        val entries = YorinParts.siblings(at).flatMap { u -> runCatching { Json.parseToJsonElement(platform.fetch(u)).jsonArray.map { it.jsonObject } }.getOrDefault(emptyList()) }
        val infos = YorinParts.repo(at, entries).plugins.filter { only == null || only in it.name.lowercase() || only in it.internalName }
        val far = LinkedHashMap<String, Int>()
        for (info in infos) {
            var got = 0; var why = ""
            try {
                val bytes = platform.send(info.url, emptyMap(), null).bytes
                if (sha256Hex(bytes) != YorinParts.shaOf(info)) throw Exception("its file isn't the one its list names")
                val path = File(dir, info.internalName + ".js").apply { writeBytes(bytes) }.path.also { plugins.forget(it) }
                val i = Installed(info, path, emptyList(), null, info.internalName)
                val about = plugins.about(path, info)
                val source = YorinParts.sources(info, info.internalName, about, setOf("en")).first()
                val at0 = source.yorin ?: 0
                val media = MangayomiParts.run { source.played }
                val rows = if (media) (plugins.call(i, "home", JsonArray(emptyList()), 60_000, at0) as JsonArray) else null
                if (rows != null) println("  rows: " + rows.joinToString(" | ") { it.jsonObject["name"]?.jsonPrimitive?.content.orEmpty() })
                val page = if (media) rows!!.firstOrNull()?.let { MangayomiParts.page(it, source) } ?: MangayomiParts.page(plugins.call(i, "search", JsonArray(listOf(JsonPrimitive("one"), JsonPrimitive(1))), 60_000, at0), source)
                    else MangayomiParts.page(plugins.call(i, "popular", JsonArray(listOf(JsonPrimitive(1))), 60_000, at0), source)
                if (page.items.isEmpty()) throw Exception("an empty first page"); got = 1
                var d: Details? = null
                for (t in page.items.take(4)) { d = MangayomiParts.details(plugins.call(i, "detail", JsonArray(listOf(JsonPrimitive(t.url), JsonPrimitive(t.name))), 90_000, at0), t, source); if (d.episodes.isNotEmpty()) break }
                if (d == null || d.episodes.isEmpty()) throw Exception("no chapters for ${page.items.take(4).joinToString { it.name }}"); got = 2
                val e = if (media) d.episodes.first() else d.episodes.last()
                val n = if (media) MangayomiParts.streams(plugins.call(i, "videos", JsonArray(listOf(JsonPrimitive(e.data))), 90_000, at0), source).links.size
                    else MangayomiParts.pages(plugins.call(i, "pages", JsonArray(listOf(JsonPrimitive(e.data))), 90_000, at0)).size
                if (n == 0) throw Exception("nothing in ${e.label}"); got = 3
                why = "$n in ${e.label} of ${d.title.name}"
            } catch (x: Throwable) { why = (x.message ?: x::class.simpleName.orEmpty()).lineSequence().first().take(300) }
            far[info.name] = got
            println("${info.name} [${info.tvTypes?.first()} ${info.language}]: ${listOf("failed", "a page", "a title", "all the way")[got]}: $why")
        }
        println("All the way: ${far.count { it.value == 3 }} of ${far.size}")
        assertTrue(far.isEmpty() || far.values.any { it > 0 })
    }

    /**
     * Through the app itself, against the real sites: YORIN_STORE=1. Yorin's list added, MangaDex and HiAnime installed from
     * it, each chosen on Home with its rows, a title opened, a chapter's first picture kept, an episode's streams found.
     * YORIN_NAMES=<names, with commas> for others (Asura Scans: its pages put back together); YORIN_KEEP=<a folder> keeps each first page.
     */
    @Test fun store() = runBlocking {
        if (System.getenv("YORIN_STORE") == null) return@runBlocking
        val home = File(dir, "store").apply { deleteRecursively(); mkdirs() }
        val p = DesktopPlatform(home, File("../engine-desktop/lib").canonicalFile, scope)
        val s = Store(p, scope); s.start().join()
        assertTrue(s.addRepo(list).await(), s.notice)
        val repo = s.saved.repos.single(); assertTrue(repo.yorin)
        println("list: ${repo.name}, ${repo.plugins.size} extensions")
        for (name in (System.getenv("YORIN_NAMES") ?: "MangaDex,HiAnime").split(',').map { it.trim() }) {
            s.toggleInstall(repo.plugins.single { it.name == name }, repo).join()
            val source = s.sources.first { it.plugin == "yrn-" + repo.plugins.single { p -> p.name == name }.internalName.removePrefix("yrn-") && (it.lang == null || it.lang == "en") }
            s.choose(source)
            // Its rows, not the last source's: they start loading a moment after it is chosen.
            withTimeout(90_000) { while (s.rowsOf != source.id || s.homeLoading || s.rows.none { r -> r.items.any { it.source == source.id } }) delay(200) }
            println("$name rows: " + s.rows.joinToString(" | ") { "${said(it.name)} (${it.items.size})" } + (s.homeError?.let { " error: $it" } ?: ""))
            assertTrue(s.rows.isNotEmpty())
            if (!MangayomiParts.run { source.played }) {
                // Its Filters page, and a search with its first filter's first choice.
                withTimeout(60_000) { while (s.categories[source.id] == null && source.id !in s.silent) delay(200) }
                val c = s.categories[source.id]?.firstOrNull()
                println("  filters: " + (c?.filters?.joinToString { "${it.name} (${it.options.size})" } ?: "none") + (c?.sorts?.let { "; sorts ${it.size}" } ?: ""))
                val f = c?.filters?.firstOrNull { it.options.isNotEmpty() }
                if (c != null && f != null) {
                    val pager = s.categoryPages(source, c, mapOf(f.key to f.options.first().value), ""); pager.next()?.join()
                    // Said, not required: a filter may leave nothing on its own (Atsumaru's adult switch with no words searched).
                    println("  ${f.name} = ${f.options.first().label}: ${pager.items.size} titles, " + pager.items.take(3).joinToString { it.name })
                }
            }
            val d = s.rows.first().items.take(4).map { s.details(it) }.first { it.episodes.isNotEmpty() }
            println("$name: ${d.title.name}, ${d.episodes.size} ${if (MangayomiParts.run { source.played }) "episodes" else "chapters"}")
            if (MangayomiParts.run { source.played }) {
                val got = s.links(d.title, d.episodes.first().data)
                println("  streams: " + got.links.joinToString { "${it.name} ${it.type}" } + "; subtitles: " + got.subtitles.size)
                assertTrue(got.links.isNotEmpty())
            } else {
                // The newest chapter, and where a source scrambles some, the first scrambled page of the newest chapters of its Latest.
                var e = d.episodes.last(); var pages = s.mangaPages(d.title, e)
                var t = d.title
                if (pages.first().tiles != null) for (item in s.rows.last().items.take(10)) {
                    val dd = runCatching { s.details(item) }.getOrNull() ?: continue
                    val n = dd.episodes.lastOrNull() ?: continue
                    val some = runCatching { s.mangaPages(dd.title, n) }.getOrDefault(emptyList())
                    println("  ${dd.title.name} ${n.name}: ${some.size} pages, ${some.count { '#' in it.url }} with their tiles' order")
                    if (some.any { '#' in it.url }) { e = n; t = dd.title; pages = some.sortedByDescending { '#' in it.url }; break }
                }
                val file = File(s.mangaImage(t, pages.first()))
                println("  ${e.name}: ${pages.size} pages${if (pages.first().tiles != null) ", scrambled" else ""}, the first ${file.length()} bytes; on the web: ${s.mangaWeb(d.title, e)}")
                System.getenv("YORIN_KEEP")?.let { file.copyTo(File(it, name.filter(Char::isLetterOrDigit) + ".jpg"), overwrite = true) }
                assertTrue(file.length() > 1000)
            }
        }
    }
}
