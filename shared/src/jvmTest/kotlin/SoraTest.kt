package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** Sora's modules: run as Sora runs them (global async functions over fetchv2), on sora.js over nuvio.js. */
class SoraTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = File("/tmp/sl-sora").apply { mkdirs() }
    private val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope)
    private val plugins = MangayomiPlugins(platform, { _, _ -> }) { _, _ -> null }
    init { if (System.getenv("SORA_LOG") != null) platform.scripts.heard = { println("LOG " + it.take(600)) } }

    private fun manifest(type: String, extra: String = "") = Json.parseToJsonElement("""{"sourceName":"Test","iconUrl":"https://x/i.png","author":{"name":"Me"},"version":"1.2.3","language":"English",
        "baseUrl":"https://site.example/","searchBaseUrl":"https://site.example/?q=%s","scriptUrl":"https://raw.githubusercontent.com/me/mods/main/test/test.js","type":"$type","asyncJS":true$extra}""").jsonObject
    private fun info(type: String) = SoraParts.plugin(manifest(type), "https://raw.githubusercontent.com/me/mods/main/test/test.json")!!
    private fun write(name: String, js: String): String = File(dir, "$name.js").apply { writeText(js) }.path.also { plugins.forget(it) }
    private fun call(path: String, type: String, fn: String, vararg args: JsonElement) =
        runBlocking { plugins.call(info(type).let { Installed(it, path, emptyList(), null, it.internalName) }, fn, JsonArray(args.toList()), 20_000) }
    private fun s(v: String) = JsonPrimitive(v)

    @Test fun manifestsRead() {
        val v = info("anime/movies/shows")
        assertTrue(v.sora); assertEquals("Test", v.name); assertEquals(1_002_003, v.version); assertEquals("en", v.language)
        assertEquals("sora-raw-githubusercontent-com-me-mods-main-test-test-js", v.internalName)
        assertEquals(listOf("TvSeries", "Movie", "Anime"), v.tvTypes)
        assertEquals(listOf("Anime", "AnimeMovie"), info("anime").tvTypes)
        assertEquals(listOf(MangaParts.KIND), info("mangas").tvTypes)
        assertEquals(listOf(NovelParts.KIND), info("novels").tvTypes)
        assertEquals(SoraParts.VIDEO, SoraParts.kindOf(v)); assertEquals(SoraParts.MANGA, SoraParts.kindOf(info("mangas")))
        assertEquals("https://raw.githubusercontent.com/me/mods/main/test/test.json", SoraParts.address("sora://default_page?url=https%3A%2F%2Fraw.githubusercontent.com%2Fme%2Fmods%2Fmain%2Ftest%2Ftest.json"))
        // A registry: each entry's own manifest; those kept for another app beside the same module left out; one no longer kept, said so.
        val reg = Json.parseToJsonElement("""{"repo":"https://raw.githubusercontent.com/me/mods","modules":[
            {"id":"test","name":"Test","category":"anime","manifestUrl":"https://m/test.json"},
            {"id":"test-eclipse","name":"Test","category":"anime","manifestUrl":"https://m/test-eclipse.json"},
            {"id":"old","name":"Old","category":"anime","manifestUrl":"https://m/old.json","discontinued":true}]}""").jsonObject
        assertTrue(SoraParts.isRegistry(reg))
        val asked = ArrayList<String>()
        val repo = runBlocking { SoraParts.registry("https://raw.githubusercontent.com/me/mods/main/modules.json", reg) { u ->
            synchronized(asked) { asked += u }
            manifest("anime").let { m -> JsonObject(m + ("scriptUrl" to JsonPrimitive("https://s/" + u.substringAfterLast('/').replace(".json", ".js")))) }.toString()
        } }
        assertTrue(repo.sora); assertEquals("me", repo.name)
        assertEquals(setOf("https://m/test.json", "https://m/old.json"), asked.toSet())
        assertEquals(1, repo.plugins.first { "test" in it.url }.status)
        assertEquals(0, repo.plugins.first { "old" in it.url }.status)
    }

    /** A video module as they are written: global async functions, JSON as text, fetchv2 for the web. */
    private val video = """
        async function searchResults(keyword) {
          const r = await fetchv2("https://httpbin.org/anything?q=" + encodeURIComponent(keyword), { "X-Test": "1" }, "GET", null);
          const said = await r.json();
          return JSON.stringify([{ title: "Found " + keyword + " " + (said ? "web" : "none"), image: "/i/1.jpg", href: "/watch/1" }, { title: "Two", image: "https://img/2.jpg", href: "https://site.example/watch/2" }]);
        }
        async function extractDetails(url) { return JSON.stringify([{ description: "About " + url, aliases: "A, B", airdate: "2020" }]); }
        async function extractEpisodes(url) { return JSON.stringify([{ href: url + "/ep1", number: 1 }, { href: url + "/ep2", number: 2, title: "The second" }]); }
        async function extractStreamUrl(url) {
          if (url.endsWith("ep1")) return JSON.stringify({ streams: [{ title: "1080p • Sub", streamUrl: "https://cdn/1.m3u8", headers: { Referer: "https://site.example/" } }, "https://cdn/1b.mp4"], subtitles: "https://cdn/en.vtt" });
          return JSON.stringify({ streams: ["SUB", "https://cdn/2s.m3u8", "DUB", "https://cdn/2d.m3u8"], subtitles: "" });
        }
    """

    @Test fun videoModule() {
        val path = write("video", video)
        assertEquals(false, (call(path, "anime", "about") as JsonObject)["supportsLatest"]?.jsonPrimitive?.boolean)
        val found = call(path, "anime", "search", s("frieren"), JsonPrimitive(1)) as JsonObject
        val items = found["list"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, items.size)
        assertTrue(items[0]["name"]!!.jsonPrimitive.content.startsWith("Found frieren"))
        // Its addresses made whole by its site.
        assertEquals("https://site.example/watch/1", items[0]["link"]!!.jsonPrimitive.content)
        assertEquals("https://site.example/i/1.jpg", items[0]["imageUrl"]!!.jsonPrimitive.content)
        assertEquals(0, (call(path, "anime", "search", s("frieren"), JsonPrimitive(2)) as JsonObject)["list"]!!.jsonArray.size)

        val source = SoraParts.source(info("anime"), "k")
        val t = Title("One", "https://site.example/watch/1", source.id, null)
        val d = MangayomiParts.details(call(path, "anime", "detail", s(t.url), s(t.name)), t, source)
        assertEquals("About https://site.example/watch/1", d.plot)
        assertEquals(listOf(1, 2), d.episodes.map { it.number })
        assertEquals("The second", d.episodes[1].name)
        assertEquals("https://site.example/watch/1/ep1", d.episodes[0].data)

        val one = MangayomiParts.streams(call(path, "anime", "videos", s("https://site.example/watch/1/ep1")), source)
        assertEquals(listOf("https://cdn/1.m3u8", "https://cdn/1b.mp4"), one.links.map { it.url })
        assertEquals("M3U8", one.links[0].type); assertEquals(1080, one.links[0].quality)
        assertEquals("https://site.example/", one.links[0].headers["Referer"])
        assertEquals(listOf("https://cdn/en.vtt"), one.subtitles.map { it.url })
        val two = MangayomiParts.streams(call(path, "anime", "videos", s("https://site.example/watch/1/ep2")), source)
        assertEquals(listOf("SUB" to "https://cdn/2s.m3u8", "DUB" to "https://cdn/2d.m3u8"), two.links.map { it.name to it.url })
    }

    /** A module of live channels, as USA TV is written: every channel for an empty search, each known by a bare id. */
    private val channels = """
        var CHANNELS = [{ id: "ustv-abc", name: "ABC", url: "https://cdn/abc.m3u8" }, { id: "ustv-fox", name: "Fox", url: "https://cdn/fox.m3u8" }];
        function one(id) { return CHANNELS.find(function (c) { return c.id === id; }); }
        async function searchResults(q) { return JSON.stringify(CHANNELS.filter(function (c) { return c.name.toLowerCase().indexOf(String(q || "").toLowerCase()) !== -1; }).map(function (c) { return { title: c.name, image: "https://img/1.png", href: c.id }; })); }
        async function extractDetails(id) { return JSON.stringify(one(id) ? [{ title: one(id).name, description: "Live" }] : []); }
        async function extractEpisodes(id) { return JSON.stringify(one(id) ? [{ number: 1, title: "Watch Live", href: id }] : []); }
        async function extractStreamUrl(id) { return JSON.stringify({ streams: one(id) ? [{ title: "1080P", streamUrl: one(id).url, headers: {} }] : [], subtitles: [] }); }
    """

    /** A person's log (Windows, 1.5.1): Live TV gave USA TV's script to the CloudStream engine ("not a .dex or .zip file") and had none of its channels. */
    @Test fun liveModuleInLiveTv() {
        val path = write("live", channels); val i = info("live"); val source = SoraParts.source(i, i.internalName)
        val files = java.util.concurrent.ConcurrentHashMap<String, String>(); val engine = java.util.concurrent.CopyOnWriteArrayList<String>()
        val p = object : Platform by platform {
            override suspend fun read(name: String): String? = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun engine(request: String): String { engine += request; throw Exception("not a .dex or .zip file") }
        }
        val s = Store(p, scope)
        runBlocking {
            s.start().join()
            s.changeForTests { it.copy(installed = listOf(Installed(i, path, listOf(source), null, i.internalName))) }
            assertEquals(listOf(source.id), s.liveSources.map { it.id })
            val got = s.liveChannels(s.liveSources.single())
            assertEquals(listOf("ABC" to "ustv-abc", "Fox" to "ustv-fox"), got.map { it.second.name to it.second.url })
            assertTrue(got.all { it.second.type == "Live" })
            // And one plays.
            val t = got[1].second; val d = s.details(t)
            assertEquals(listOf("ustv-fox"), d.episodes.map { it.data }); assertEquals("Live", d.title.type); assertNull(d.ids["web"])
            assertEquals(listOf("https://cdn/fox.m3u8"), s.streams(t, d.episodes[0].data).links.map { it.url })
        }
        assertEquals(emptyList(), engine.filter { path in it })
    }

    @Test fun mangaModule() {
        val path = write("manga", """
            async function searchResults(keyword, page = 0) { return [{ id: "m-" + keyword + "-" + page, title: "Manga " + keyword, imageURL: "https://img/m.jpg" }]; }
            async function extractDetails(id) { return { description: "Story of " + id, tags: ["Action", "Drama"] }; }
            async function extractChapters(id) {
              return { fr: [["1", [{ id: "fr1", title: "Un", chapter: 1 }]]],
                en: [["1", [{ id: "c1", title: "Chapter 1", chapter: 1, scanlation_group: "G" }, { id: "c1b", title: "Chapter 1", chapter: 1 }]], ["2", [{ id: "c2", title: "Chapter 2", chapter: 2 }]]] };
            }
            async function extractImages(id) { return ["https://img/" + id + "/1.jpg", "/2.jpg"]; }
        """)
        val found = call(path, "mangas", "search", s("x"), JsonPrimitive(1)) as JsonObject
        assertEquals("m-x-0", found["list"]!!.jsonArray[0].jsonObject["link"]!!.jsonPrimitive.content)
        val source = SoraParts.source(info("mangas"), "k")
        val t = Title("Manga x", "m-x-0", source.id, null)
        val d = MangayomiParts.details(call(path, "mangas", "detail", s(t.url), s(t.name)), t, source)
        assertEquals(listOf("c1", "c2"), d.episodes.map { it.data })
        assertEquals(listOf("Action", "Drama"), d.tags)
        val pages = MangayomiParts.pages(call(path, "mangas", "pages", s("c1")))
        assertEquals(listOf("https://img/c1/1.jpg", "https://site.example/2.jpg"), pages.map { it.url })
        assertTrue("https://site.example/" in pages[0].image.orEmpty())
    }

    @Test fun novelModule() {
        val path = write("novel", """
            async function searchResults(keyword) { return JSON.stringify([{ title: "Novel", image: "https://img/n.jpg", href: "https://site.example/n/1" }]); }
            async function extractDetails(url) { return JSON.stringify([{ description: "Long", aliases: "", airdate: "" }]); }
            async function extractChapters(url) { return JSON.stringify([{ title: "One", href: url + "/1", number: 1 }, { title: "Two", href: url + "/2", number: 2 }]); }
            async function extractText(url) { return "<p>Text of " + url + "</p>"; }
        """)
        val source = SoraParts.source(info("novels"), "k")
        val t = Title("Novel", "https://site.example/n/1", source.id, null)
        val d = MangayomiParts.details(call(path, "novels", "detail", s(t.url), s(t.name)), t, source)
        assertEquals(listOf("One", "Two"), d.episodes.map { it.name })
        assertEquals("<p>Text of https://site.example/n/1/2</p>", call(path, "novels", "html", s("Novel"), s("https://site.example/n/1/2"))!!.jsonPrimitive.content)
    }

    @Test fun notAModule() {
        val path = write("broken", "async function searchResults(k) { return '[]'; }")
        val e = assertFails { call(path, "anime", "about") }
        assertTrue("extractEpisodes" in e.message.orEmpty(), e.message)
    }

    /**
     * The modules of a registry on the real sites (SORA_LIVE=<registry address or path> [SORA_ONLY=a,b]): each searched for its
     * sample, its first title opened, its first episode's streams (a chapter's pages, a novel chapter's text) asked for.
     */
    @Test fun live() {
        val at = System.getenv("SORA_LIVE") ?: return
        val only = System.getenv("SORA_ONLY")?.split(',')?.map { it.trim() }?.toSet()
        val text = if (at.startsWith("http")) runBlocking { platform.fetch(at) } else File(at).readText()
        val reg = Json.parseToJsonElement(text).jsonObject
        val samples = (reg["modules"] as JsonArray).associate { it.jsonObject["id"]!!.jsonPrimitive.content to (it.jsonObject["sampleQuery"]?.jsonPrimitive?.contentOrNull ?: "one") }
        val entries = (reg["modules"] as JsonArray).map { it.jsonObject }.filter { only == null || it["id"]!!.jsonPrimitive.content in only }
        val results = java.util.concurrent.ConcurrentHashMap<String, String>()
        runBlocking {
            val gate = kotlinx.coroutines.sync.Semaphore(6)
            entries.map { e -> async(Dispatchers.Default) { gate.acquire(); try {
                val id = e["id"]!!.jsonPrimitive.content
                if (e["discontinued"]?.jsonPrimitive?.booleanOrNull == true) { results[id] = "discontinued"; return@async }
                results[id] = try { withTimeout(240_000) { one(e, samples[id] ?: "one") } } catch (t: Throwable) { "FAIL ${t.message?.take(160)}" }
            } finally { gate.release() } } }.awaitAll()
        }
        val lines = results.toSortedMap().map { (k, v) -> "$k: $v" }
        File("/tmp/sl-sora/live.txt").writeText(lines.joinToString("\n"))
        println(lines.joinToString("\n"))
        println("OK ${results.values.count { it.startsWith("OK") }} of ${results.size}")
    }

    private suspend fun one(e: JsonObject, sample: String): String {
        val murl = e["manifestUrl"]!!.jsonPrimitive.content
        val m = Json.parseToJsonElement(platform.fetch(murl)).jsonObject
        val info = SoraParts.plugin(m, murl, e) ?: return "FAIL not a module"
        val path = platform.download(info.url, info.internalName + ".js")
        // As the app installs one (Store.ready): made ready for QuickJS.
        File(path).readText().let { code -> val plain = code.removePrefix("\uFEFF")
            File(path).writeText(VegaPlugins(platform) { _, _ -> }.tidy(JsonObject(mapOf("s" to JsonPrimitive(plain))))?.get("s")?.jsonPrimitive?.contentOrNull ?: plain) }
        plugins.forget(path)
        val i = Installed(info, path, emptyList(), null, info.internalName)
        val source = SoraParts.source(info, info.internalName)
        plugins.call(i, "about", JsonArray(emptyList()), 30_000)
        val empty = runCatching { MangayomiParts.page(plugins.call(i, "popular", JsonArray(listOf(JsonPrimitive(1))), 60_000), source).items.size }.getOrDefault(-1)
        val found = MangayomiParts.page(plugins.call(i, "search", JsonArray(listOf(JsonPrimitive(sample), JsonPrimitive(1))), 60_000), source).items
        val t = found.firstOrNull() ?: return "FAIL search '$sample' found nothing (home $empty)"
        val d = MangayomiParts.details(plugins.call(i, "detail", JsonArray(listOf(JsonPrimitive(t.url), JsonPrimitive(t.name))), 90_000), t, source)
        val ep = d.episodes.firstOrNull() ?: return "FAIL '${t.name}' has no episodes (found ${found.size}, home $empty)"
        val what = when (SoraParts.kindOf(info)) {
            SoraParts.MANGA -> MangayomiParts.pages(plugins.call(i, "pages", JsonArray(listOf(JsonPrimitive(ep.data))), 90_000)).size.let { if (it == 0) return "FAIL no pages"; "$it pages" }
            SoraParts.NOVEL -> (plugins.call(i, "html", JsonArray(listOf(JsonPrimitive(t.name), JsonPrimitive(ep.data))), 90_000) as? JsonPrimitive)?.contentOrNull.orEmpty().length.let { if (it < 200) return "FAIL text $it long"; "$it letters" }
            else -> MangayomiParts.streams(plugins.call(i, "videos", JsonArray(listOf(JsonPrimitive(ep.data))), 90_000), source).let { if (it.links.isEmpty()) return "FAIL no streams for ${ep.data.take(80)}"; "${it.links.size} streams ${it.links.first().type} ${it.subtitles.size} subs" }
        }
        return "OK found ${found.size}, ${d.episodes.size} eps, $what (home $empty)"
    }
}
