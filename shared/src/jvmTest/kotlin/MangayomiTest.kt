package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** Mangayomi's JavaScript extensions: run as Mangayomi runs them, on mangayomi.js over nuvio.js. */
class MangayomiTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = File("/tmp/sl-myo").apply { mkdirs() }
    private val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope)
    private val kept = HashMap<String, Map<String, String>>()
    private val asks = ArrayList<String>()
    private val plugins = MangayomiPlugins(platform, { k, p -> kept[k] = p }) { what, payload ->
        asks += "$what ${payload.jsonObject["url"]?.jsonPrimitive?.content}"
        if (what == "epub") SourceBooks(platform).asked(payload.jsonObject) else """[{"url":"https://cdn/x.m3u8","quality":"720p","headers":{"Referer":"https://dood/"}}]"""
    }

    private val entry = """{"name":"Test","id":123,"baseUrl":"https://example.com","lang":"en","typeSource":"single","iconUrl":"","dateFormat":"","dateFormatLocale":"","isNsfw":false,"hasCloudflare":false,
        "sourceCodeUrl":"https://x/test.js","apiUrl":"","version":"0.1.2","isManga":true,"itemType":0,"isFullData":false,"appMinVerReq":"0.5.0","additionalParams":"","sourceCodeLanguage":1,"notes":""}"""
    private fun info(kind: Int = 0) = MangayomiParts.plugin(Json.parseToJsonElement(entry.replace("\"itemType\":0", "\"itemType\":$kind")).jsonObject)!!
    private fun write(name: String, js: String): String = File(dir, "$name.js").apply { writeText(js) }.path.also { plugins.forget(it) }
    private fun installed(path: String, kind: Int = 0, prefs: Map<String, String> = emptyMap()) = info(kind).let { Installed(it, path, emptyList(), null, it.internalName, prefs = prefs) }
    private fun call(path: String, fn: String, vararg args: JsonElement, kind: Int = 0, prefs: Map<String, String> = emptyMap()) =
        runBlocking { plugins.call(installed(path, kind, prefs), fn, JsonArray(args.toList()), 20_000) }

    private val ext = """
        const mangayomiSources = [{ "name": "Test", "lang": "en", "baseUrl": "https://example.com", "itemType": 0 }];
        class DefaultExtension extends MProvider {
          getHeaders(url) { return { Referer: this.source.baseUrl + "/" }; }
          get supportsLatest() { return false; }
          async getPopular(page) {
            const doc = new Document('<html><body><div class="item"><a href="/m/1"><img src="https://img/1.jpg"> One &amp; Two</a></div><div class="item"><a href="/m/2">Two</a></div><a class="next" href="?p=2">next</a></body></html>');
            const list = doc.select("div.item").map(e => ({ name: e.selectFirst("a").text.trim(), link: e.selectFirst("a").getHref, imageUrl: e.selectFirst("img").getSrc }));
            return { list, hasNextPage: doc.selectFirst("a.next").attr("href") !== "" && doc.selectFirst("a.missing").text === "" };
          }
          async getDetail(url) {
            const prefs = new SharedPreferences();
            return { name: "Name " + url, description: "<p>Line one</p><p>Line two</p>", author: "A", status: 1, genre: ["Action", "Drama"],
              chapters: [{ name: "Chapter 2", url: "/c/2", scanlator: prefs.get("group") }, { name: "Chapter 1", url: "/c/1" }] };
          }
          async getPageList(url) { return ["https://img/p1.jpg", { url: "https://img/p2.jpg", headers: { Referer: "https://example.com/" } }, "https://img/p1.jpg"]; }
          async getVideoList(url) {
            const own = [{ url: "https://h/a.mp4", originalUrl: "https://h/a.mp4", quality: "Own 1080p", subtitles: [{ file: "https://h/en.vtt", label: "English" }] }, { url: "https://h/no-original.mp4" }];
            return own.concat(await doodExtractor("https://dood.example/e/1", "Dood"));
          }
          async getHtmlContent(name, url) { return "<div><p>" + name + "</p><p>" + "Hello".substringBefore("l") + "</p></div>"; }
          async cleanHtmlContent(html) { return html.replace("He", "Clean He"); }
          getSourcePreferences() {
            return [
              { key: "group", listPreference: { title: "Group", summary: "", valueIndex: 1, entries: ["First", "Second"], entryValues: ["g1", "g2"] } },
              { key: "dub", switchPreferenceCompat: { title: "Dubbed", summary: "Only dubbed", value: true } },
            ];
          }
        }
    """

    @Test fun list() {
        val entries = listOf(Json.parseToJsonElement(entry).jsonObject, Json.parseToJsonElement(entry.replace("\"id\":123", "\"id\":124").replace("\"sourceCodeLanguage\":1", "\"sourceCodeLanguage\":0").replace("test.js", "test.dart")).jsonObject)
        assertTrue(MangayomiParts.isList(entries))
        // LNReader's ids are words, Mihon's have no code address.
        assertFalse(MangayomiParts.isList(listOf(buildJsonObject { put("id", "x"); put("name", "n"); put("sourceCodeUrl", "u") })))
        val r = MangayomiParts.repo("https://raw.githubusercontent.com/mangayomi-forked/mangayomi-extensions/main/index.json", entries, null)
        assertEquals("Mangayomi", r.name); assertTrue(r.myo)
        assertEquals(listOf(false, true), r.plugins.map { it.dart })
        assertEquals(listOf("myo-manga-123", "myo-manga-124"), r.plugins.map { it.internalName })
        assertEquals(listOf(MangaParts.ANIME), info(1).tvTypes); assertEquals(listOf(NovelParts.KIND), info(2).tvTypes)
        assertEquals(1_002, info().version)
        assertEquals(listOf(
            "https://h/main/anime_index.json", "https://h/main/index.json", "https://h/main/novel_index.json",
        ), MangayomiParts.siblings("https://h/main/anime_index.json").sorted())
        assertEquals(listOf("https://h/own.json"), MangayomiParts.siblings("https://h/own.json"))
    }

    @Test fun calls() = runBlocking {
        val p = write("calls", ext)
        val about = call(p, "about")!!.jsonObject
        val source = MangayomiParts.source(info(), "k", about)
        assertEquals(listOf(MangayomiParts.POPULAR), source.sections, "it says it has no latest")
        assertEquals(mapOf("Referer" to "https://example.com/"), source.headers)
        assertTrue(about["settings"]!!.jsonPrimitive.boolean)

        val page = MangayomiParts.page(call(p, "popular", JsonPrimitive(1)), source)
        assertEquals(listOf("One & Two", "Two"), page.items.map { it.name })
        assertEquals(listOf("/m/1", "/m/2"), page.items.map { it.url })
        assertEquals("https://img/1.jpg", page.items[0].poster); assertNull(page.items[1].poster)
        assertTrue(page.more)

        val d = MangayomiParts.details(call(p, "detail", JsonPrimitive("/m/1")), page.items[0], source)
        assertEquals("Name /m/1", d.title.name); assertEquals(MangaParts.KIND, d.title.type)
        assertEquals("Line one  Line two", d.plot); assertEquals(listOf("Action", "Drama"), d.tags); assertEquals("Completed", d.status)
        assertEquals(listOf("/c/1", "/c/2"), d.episodes.map { it.data }, "oldest first")
        assertEquals(listOf(1, 2), d.episodes.map { it.number })
        assertEquals("g2", d.episodes[1].plot, "a preference not set is as it starts")
        // Set, it is kept with the extension, and given back to it the next time.
        val set = MangayomiParts.settings(call(p, "setting", JsonPrimitive("group"), JsonPrimitive("g1")))
        assertEquals(listOf("list", "switch"), set.map { it.type })
        assertEquals("g1", set[0].value!!.jsonPrimitive.content); assertEquals(listOf("g1", "g2"), set[0].values)
        assertEquals(mapOf("group" to "\"g1\""), kept["myo-manga-123"])
        assertEquals("g1", MangayomiParts.details(call(p, "detail", JsonPrimitive("/m/1"), prefs = kept["myo-manga-123"]!!), page.items[0], source).episodes[1].plot)

        val pages = MangayomiParts.pages(call(p, "pages", JsonPrimitive("/c/1")))
        assertEquals(listOf("https://img/p1.jpg", "https://img/p2.jpg"), pages.map { it.url })
        assertEquals(listOf(null, """{"Referer":"https://example.com/"}"""), pages.map { it.image })

        val html = call(p, "html", JsonPrimitive("Book"), JsonPrimitive("/c/1"))!!.jsonPrimitive.content
        assertEquals("<div><p>Book</p><p>Clean He</p></div>", html)
    }

    /** A source that gives its books as EPUB files: their chapters' names, and a chapter's words, read by the app. */
    @Test fun books() = runBlocking {
        val given = ArrayList<String?>()
        val site = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x -> given += x.requestHeaders.getFirst("Referer"); val b = smallBook(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) } }; start()
        }
        try {
            val book = "http://127.0.0.1:${site.address.port}/book-${System.nanoTime()}.epub"
            val p = write("books", ext.replace("""async getDetail(url) {""", """async getDetail(url) {
                const book = await parseEpub("Name", url, { Referer: "https://books/" });
                return { name: book.title, author: book.author, status: 1, chapters: book.chapters.map(c => ({ name: c, url: url + ";;" + c })) };
              }
              async getDetailBefore(url) {""").replace("""return "<div><p>" + name""", """if (url.includes(";;")) return await parseEpubChapter(name, url.split(";;")[0], { Referer: "https://books/" }, url.split(";;")[1]);
                return "<div><p>" + name"""))
            val d = call(p, "detail", JsonPrimitive(book), kind = 2).toString()
            for (w in listOf("The Kopitiam & the Sea", "Rain", "The Ferry", "Home")) assertTrue(w in d, "$w: $d")
            val c = call(p, "html", JsonPrimitive("Name"), JsonPrimitive("$book;;The Ferry"), kind = 2).toString()
            assertTrue("She left at six." in c, c); assertFalse("rained" in c, "only that chapter: $c")
            assertEquals(listOf<String?>("https://books/"), given, "fetched once, as the source asks")
        } finally { site.stop(0) }
    }

    @Test fun videos() = runBlocking {
        val p = write("videos", ext)
        val source = MangayomiParts.source(info(1), "k", null)
        val s = MangayomiParts.streams(call(p, "videos", JsonPrimitive("/e/1"), kind = 1), source)
        assertEquals(listOf("https://h/a.mp4", "https://cdn/x.m3u8"), s.links.map { it.url }, "one without its originalUrl is left out, as Mangayomi does")
        assertEquals(listOf(1080, 720), s.links.map { it.quality })
        assertEquals(listOf("VIDEO", "M3U8"), s.links.map { it.type })
        assertEquals("Dood - 720p", s.links[1].name)
        assertEquals(mapOf("Referer" to "https://dood/"), s.links[1].headers)
        assertEquals(listOf("English"), s.subtitles.map { it.lang })
        assertEquals(listOf("extract https://dood.example/e/1"), asks)
    }

    @Test fun broken() = runBlocking {
        val p = write("broken", "class DefaultExtension extends MProvider { async getPopular() { throw new Error('Site is down'); } }")
        assertEquals("Site is down", assertFailsWith<EngineError> { call(p, "popular", JsonPrimitive(1)) }.message)
        // What it doesn't have: its latest is there unless it says otherwise, its headers none.
        val about = call(p, "about")!!.jsonObject
        assertTrue(about["supportsLatest"]!!.jsonPrimitive.boolean); assertEquals(0, about["headers"]!!.jsonObject.size)
        val notOne = write("notone", "var x = 1;")
        assertFailsWith<EngineError> { call(notOne, "about") }
        Unit
    }

    /**
     * Against the real sites: MANGAYOMI_LIVE=<a folder of Mangayomi's lists and their .js files, as the repository keeps them>,
     * MANGAYOMI_ONLY=<a part of their names>. Each extension's first page, its first title, and that title's first chapter's
     * pages, video or text. Says how far each got; fails only where none got anywhere.
     */
    @Test fun live() = runBlocking {
        val root = System.getenv("MANGAYOMI_LIVE")?.let(::File) ?: return@runBlocking
        val only = System.getenv("MANGAYOMI_ONLY")?.lowercase()
        val real = MangayomiPlugins(platform, { _, _ -> }) { what, payload ->
            if (what != "extract") null else {
                val url = payload.jsonObject["url"]?.jsonPrimitive?.content.orEmpty()
                println("    extract $url"); "[]"
            }
        }
        val entries = listOf("index.json", "anime_index.json", "novel_index.json").flatMap { f -> File(root, f).takeIf { it.exists() }?.let { Json.parseToJsonElement(it.readText()).jsonArray.map { e -> e.jsonObject } }.orEmpty() }
        // Of a file listed for many languages (MangaDex), the English one; else the first.
        val infos = entries.mapNotNull(MangayomiParts::plugin).filter { !it.dart }.sortedBy { if (it.language == "en") 0 else 1 }.distinctBy { it.url }.filter { only == null || only in it.name.lowercase() }
        val far = HashMap<String, Int>()
        for (info in infos) {
            val file = File(root, info.url.substringAfter("/main/"))
            if (!file.exists()) { println("${info.name}: no file"); continue }
            val i = Installed(info, file.path, emptyList(), null, info.internalName)
            val kind = info.tvTypes!!.first()
            var got = 0; var why = ""
            try {
                val about = real.call(i, "about", JsonArray(emptyList()), 30_000)!!.jsonObject
                val source = MangayomiParts.source(info, info.internalName, about)
                val page = MangayomiParts.page(real.call(i, "popular", JsonArray(listOf(JsonPrimitive(1))), 45_000), source)
                if (page.items.isEmpty()) throw Exception("an empty first page"); got = 1
                // A first title may have none (an oneshot, a licensed one): the next few are tried.
                var d: Details? = null
                for (t in page.items.take(4)) { d = MangayomiParts.details(real.call(i, "detail", JsonArray(listOf(JsonPrimitive(t.url))), 60_000), t, source); if (d.episodes.isNotEmpty()) break }
                if (d == null || d.episodes.isEmpty()) throw Exception("no chapters for ${page.items.take(4).joinToString { it.name }}"); got = 2
                val e = d.episodes.last()
                val n = when (kind) {
                    MangaParts.KIND -> MangayomiParts.pages(real.call(i, "pages", JsonArray(listOf(JsonPrimitive(e.data))), 60_000)).size
                    MangaParts.ANIME -> MangayomiParts.streams(real.call(i, "videos", JsonArray(listOf(JsonPrimitive(e.data))), 90_000), source).links.size
                    else -> passages((real.call(i, "html", JsonArray(listOf(JsonPrimitive(d.title.name), JsonPrimitive(e.data))), 60_000) as? JsonPrimitive)?.content.orEmpty()).size
                }
                if (n == 0) throw Exception("nothing in ${e.label}"); got = 3
                why = "$n in ${e.label} of ${d.title.name}"
            } catch (x: Throwable) { why = x.message ?: x::class.simpleName.orEmpty() }
            far[info.name] = got
            println("${info.name} [$kind ${info.language}]: ${listOf("failed", "a page", "a title", "all the way")[got]}: $why")
        }
        println("All the way: ${far.count { it.value == 3 }} of ${far.size}")
        assertTrue(far.isEmpty() || far.values.any { it > 0 })
    }
}
