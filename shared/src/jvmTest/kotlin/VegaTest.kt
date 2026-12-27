package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** Vega's providers: run as Vega runs them, on vega.js over nuvio.js. */
class VegaTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = File("/tmp/sl-vega").apply { mkdirs() }
    private val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope)
    private val kept = HashMap<String, Map<String, String>>()
    private val plugins = VegaPlugins(platform) { k, p -> kept[k] = p }

    private val manifest = """[
        {"type":"source","name":"Zenda-Cross","disabled":true},
        {"display_name":"VMovies","value":"vega","version":"2.52","icon":"https://i/vega.png","type":"india","disabled":false,"hasSettings":true},
        {"display_name":"HiAnime","value":"hiAnime","version":"1.0","icon":"https://i/h.png","type":"anime","disabled":true},
        {"display_name":"Bad","value":"../x","version":"1.0","icon":"","type":"global"},
        {"display_name":"Adult","value":"adult","version":"1.3","icon":"","type":"global","adult":true}
    ]"""
    private val list = "https://cdn.jsdelivr.net/gh/Zenda-Cross/vega-providers@main/manifest.json"
    private fun repo() = VegaParts.repo(list, Json.parseToJsonElement(manifest).jsonArray.map { it.jsonObject })

    // A web of its own: what fetch is asked is answered here, and kept to be looked at.
    private val web = """
        globalThis.__asked = [];
        globalThis.fetch = async function (url, init) {
          init = init || {};
          __asked.push({ url: String(url), method: init.method, redirect: init.redirect, body: init.body == null ? null : String(init.body), headers: init.headers });
          var status = 200, body = '', headers = {};
          if (url.indexOf('/list') !== -1) body = JSON.stringify([{ t: 'One', u: '/t/1' }, { t: 'Two &amp; Three', u: '/t/2' }]);
          else if (url.indexOf('/moved') !== -1) { status = 302; headers = { Location: 'https://site/landed' }; }
          else if (url.indexOf('/missing') !== -1) { status = 404; body = 'gone'; }
          else body = '<html><body><a class="v" href="https://cdn/video.m3u8">v</a></body></html>';
          return { status: status, ok: status < 300, url: String(url), statusText: '', redirected: false,
            headers: { forEach: function (f) { Object.keys(headers).forEach(function (k) { f(headers[k], k); }); } },
            text: async function () { return body; }, arrayBuffer: async function () { return new TextEncoder().encode(body).buffer; } };
        };
    """
    private val modules = mapOf(
        "catalog" to """"use strict";
            exports.catalog = [{ title: "Latest", filter: "/latest" }, { title: "Hindi", filter: "/hindi" }];
            exports.genres = async function () { return [{ title: "Action", filter: "/genre/action" }]; };""",
        "posts" to """"use strict";$web
            async function getPosts({ filter, page, providerValue, providerContext }) {
              const { axios } = providerContext;
              const res = await axios.get("https://site" + filter + "/list", { params: { page: page, empty: undefined, q: "a b" }, headers: providerContext.commonHeaders, timeout: 5000 });
              return res.data.map(x => ({ title: x.t, link: "https://site" + x.u + "?p=" + providerValue, image: "https://img" + x.u + ".jpg" }));
            }
            async function getSearchPosts({ searchQuery, page, providerContext }) {
              const r = await providerContext.axios.post("https://site/search/list", { q: searchQuery, page });
              return r.data.map(x => ({ title: searchQuery + " " + x.t, link: "https://site/s" + x.u }));
            }
            exports.getPosts = getPosts; exports.getSearchPosts = getSearchPosts;""",
        "meta" to """"use strict";
            exports.getMeta = async function ({ link }) {
              if (link.indexOf("film") !== -1) return { title: "A Film", image: "https://img/f.jpg", synopsis: "<p>Plot</p>", imdbId: "tt123", type: "movie", rating: "7.5", tags: ["Drama"], cast: ["Someone"],
                linkList: [{ title: "1080p [2GB]", directLinks: [{ title: "Movie", link: "https://site/f/1080" }] }, { title: "720p [1GB]", directLinks: [{ title: "Movie", link: "https://site/f/720" }] }] };
              return { title: "A Show", image: "https://img/s.jpg", poster: "https://img/bg.jpg", synopsis: "About", type: "series",
                linkList: [
                  { title: "Season 1 1080p", episodesLink: "https://site/s1/1080" }, { title: "Season 1 720p", episodesLink: "https://site/s1/720" },
                  { title: "Season 2 720p", episodesLink: "https://site/s2/720" },
                ] };
            };""",
        "episodes" to """"use strict";
            exports.getEpisodes = async function ({ url }) {
              if (url.indexOf("/s2/") !== -1) return [{ title: "Episode 1: The Return", link: url + "/e1" }];
              if (url.indexOf("/720") !== -1) return [{ title: "Episode-02 1.2 GB", link: url + "/e2" }, { title: "EP01 – 720p [138 MB] - HubCloud", link: url + "/e1" }];
              return [{ title: "S01E01", link: url + "/e1" }, { title: "Episode 2", link: url + "/e2" }];
            };""",
        "stream" to """"use strict";$web
            exports.getStream = async function ({ link, type, providerContext }) {
              const { axios, cheerio, kvStore, Crypto } = providerContext;
              const q = (await kvStore.get("quality")) || "auto";
              await kvStore.set("lastType", type);
              const page = await axios.get(link);
              const $ = cheerio.load(page.data);
              const moved = await axios.get("https://site/moved", { maxRedirects: 0, validateStatus: s => s >= 200 && s < 400 });
              let missing = 0;
              try { await axios.get("https://site/missing"); } catch (e) { missing = e.response.status; }
              const hash = await Crypto.digestStringAsync(Crypto.CryptoDigestAlgorithm.MD5, "abc");
              providerGlobal.seen = (providerGlobal.seen || 0) + 1;
              return [
                { server: "Main " + q + " " + missing + " " + hash.slice(0, 6) + " " + providerGlobal.seen, link: $("a.v").attr("href"), type: "m3u8", quality: "1080",
                  headers: { Referer: moved.headers.location }, subtitles: [{ title: "English", language: "en", type: "text/vtt", uri: "https://cdn/en.vtt" }] },
                { server: "Locked", link: "https://cdn/drm.mpd", type: "mpd", drm: { type: "widevine" } },
              ];
            };""",
        "settings" to """"use strict";
            exports.getSettingsSchema = async function () {
              return [
                { key: "quality", type: "select", label: "Quality", options: [{ label: "Auto", value: "auto" }, { label: "1080p", value: "1080" }], defaultValue: "auto" },
                { key: "sizes", type: "multiselect", label: "Sizes", options: [2160, 1080].map(q => ({ label: q + "p", value: String(q) })), defaultValue: ["1080"] },
                { key: "quick", type: "toggle", label: "Quick", description: "One press", defaultValue: true },
              ];
            };""",
    )
    private fun bundle(name: String, mods: Map<String, String> = modules): String =
        File(dir, "$name.vega").apply { writeText(JsonObject(mods.mapValues { JsonPrimitive(it.value) }).toString()) }.path.also { plugins.forget(it) }
    private fun installed(path: String, prefs: Map<String, String> = emptyMap()) = repo().plugins.first().let { Installed(it, path, emptyList(), list, "k-" + path.hashCode(), prefs = prefs) }
    private fun call(i: Installed, fn: String, vararg args: JsonElement) = runBlocking { plugins.call(i, fn, JsonArray(args.toList()), 20_000) }

    @Test fun lists() {
        val r = repo()
        assertTrue(r.vega); assertEquals("Zenda-Cross", r.name)
        assertEquals(listOf("vega-vega", "vega-hiAnime", "vega-adult"), r.plugins.map { it.internalName }, "a value that isn't a folder's name is left out")
        val v = r.plugins[0]
        assertEquals("https://cdn.jsdelivr.net/gh/Zenda-Cross/vega-providers@main/dist/vega", v.url)
        assertEquals(2_052_000, v.version); assertEquals("hi", v.language); assertEquals(1, v.status); assertEquals(listOf("Movie", "TvSeries"), v.tvTypes)
        assertEquals(0, r.plugins[1].status, "its makers turned it off"); assertEquals(listOf("Anime", "AnimeMovie"), r.plugins[1].tvTypes)
        assertTrue(r.plugins[2].forAdults)
        assertTrue(VegaParts.isList(Json.parseToJsonElement(manifest).jsonArray.map { it.jsonObject }))
        assertFalse(VegaParts.isList(listOf(buildJsonObject { put("id", 1); put("name", "n"); put("sourceCodeUrl", "u") })))
        assertEquals("Zenda-Cross (manifest-nsfw)", VegaParts.maker("https://cdn.jsdelivr.net/gh/Zenda-Cross/vega-providers@main/manifest-nsfw.json"))
        assertEquals("someone", VegaParts.maker("https://raw.githubusercontent.com/someone/vega-providers/main/manifest.json"))
        // What can be typed for a list.
        assertEquals(list, VegaParts.address(list))
        assertEquals(list, VegaParts.address("https://vega.8man.in/add-source?url=https%3A%2F%2Fcdn.jsdelivr.net%2Fgh%2FZenda-Cross%2Fvega-providers%40main%2Fmanifest.json&name=Zenda"))
        assertEquals("https://raw.githubusercontent.com/a/vega-providers/main/manifest.json", VegaParts.address("https://github.com/a/vega-providers"))
        assertEquals("https://raw.githubusercontent.com/a/p/dev/manifest.json", VegaParts.address("github.com/a/p/tree/dev"))
        assertEquals("https://raw.githubusercontent.com/Zenda-Cross/vega-providers/main/manifest.json", VegaParts.address("Zenda-Cross"))
        assertEquals("https://h/x/manifest.json", VegaParts.address("https://h/x/"))
    }

    @Test fun runs() = runBlocking {
        val i = installed(bundle("runs"))
        val source = VegaParts.source(i.info, i.key)
        assertTrue(source.vega); assertTrue(source.hasMainPage)
        val about = call(i, "about")!!.jsonObject
        assertEquals(true, about["settings"]?.jsonPrimitive?.boolean)
        val cat = call(i, "catalog")
        assertEquals(listOf("/latest" to "Latest", "/hindi" to "Hindi"), VegaParts.catalog(cat, "catalog"))
        assertEquals(listOf("/genre/action"), VegaParts.genres(cat).single().filters.single().options.map { it.value }, "its genres, given by a function")
        // axios over the app's fetch: its params, its JSON read, its headers.
        val posts = VegaParts.titles(call(i, "posts", JsonPrimitive("/latest"), JsonPrimitive(2)), source)
        assertEquals(listOf("One", "Two & Three"), posts.map { it.name })
        assertEquals("https://site/t/1?p=vega", posts[0].url, "told its own value"); assertEquals("https://img/t/1.jpg", posts[0].poster)
        val found = VegaParts.titles(call(i, "search", JsonPrimitive("q"), JsonPrimitive(1)), source)
        assertEquals("q One", found[0].name)
    }

    /** VMovies cuts its rows' names at the year and its pages take Cinemeta's (issue 53): the site's own, whole, is found in the page beside the link; a score for a tag is a score. */
    @Test fun wholeNames() = runBlocking<Unit> {
        val site = """"use strict"; globalThis.fetch = async function (url) {
              const body = String(url).indexOf("/tantara") !== -1
                ? '<h1 class="post-title">Download Tantara (2026) Season 1 (P.1 &#8211; P.3) NetFlix : Dual-Audio (Hindi-Korean) 1080p WEB-DL</h1>'
                : '<div class="movies-grid"><a href="https://site/tantara/"><img src="https://img/t.jpg" alt="Tantara (2026) Season 1 (P.1 &#8211; P.3) NetFlix : Dual-Audio (Hindi-Korean) 1080p WEB-DL"><p class="poster-title">Tantara (2026) Season 1 (P.1 &#8211; P.3) NetFlix : Dual-Audio (Hindi-Korean) 1080p WEB-DL</p></a>' +
                  '<a href="https://site/plain/"><p class="poster-title">Plain (2025)</p></a><a href="https://site/tantara-ost/"><p class="poster-title">Another thing, longer than the rest of them</p></a></div>';
              return { status: 200, ok: true, url: String(url), statusText: '', headers: { forEach: function () {} }, text: async function () { return body; }, arrayBuffer: async function () { return new TextEncoder().encode(body).buffer; } };
            };"""
        val i = installed(bundle("whole", modules + mapOf(
            "posts" to site + """exports.getPosts = async function ({ providerContext }) {
                const ${'$'} = providerContext.cheerio.load(await (await fetch("https://site/row")).text()); const out = [];
                ${'$'}(".movies-grid").children("a").each((i, e) => { const t = ${'$'}(e).find(".poster-title").text();
                  out.push({ title: (t.match(/^(.*?)\s*\((\d{4})\)/) || [i ? "Short" : ""])[0], link: new URL(${'$'}(e).attr("href")).pathname, image: "https://img/t.jpg", tag: i ? "WEB" : "7.5★" }); });
                return out; };""",
            "meta" to site + """exports.getMeta = async function ({ link, providerContext }) {
                const ${'$'} = providerContext.cheerio.load((await providerContext.axios.get("https://site" + link)).data);
                return { title: "Tantara", type: "series", linkList: [] }; };""")))
        val source = VegaParts.source(i.info, i.key)
        val row = VegaParts.titles(call(i, "posts", JsonPrimitive("/latest"), JsonPrimitive(1)), source)
        val whole = "Tantara (2026) Season 1 (P.1 – P.3) NetFlix : Dual-Audio (Hindi-Korean) 1080p WEB-DL"
        assertEquals(listOf("Tantara (2026)", "Plain (2025)", "Short"), row.map { it.name })
        assertEquals(listOf(whole, null, null), row.map { it.full }); assertEquals(whole, row[0].whole); assertEquals("Plain (2025)", row[1].whole)
        assertEquals(7.5, row[0].score); assertNull(row[0].quality); assertEquals("WEB", row[1].quality)
        val d = VegaParts.details(call(i, "meta", JsonPrimitive("/tantara/")), emptyMap(), row[0].copy(full = null), source)
        assertEquals("Tantara", d.title.name); assertEquals(whole, d.title.full)
    }

    @Test fun axios() = runBlocking {
        val probe = """"use strict";$web
            exports.getPosts = async function ({ providerContext }) {
              const { axios } = providerContext;
              await axios.get("https://site/a/list", { params: { page: 2, empty: undefined, q: "a b" } });
              await axios.post("https://site/b/list", { q: 1 });
              await axios.post("https://site/c/list", new URLSearchParams({ x: "1" }));
              const moved = await axios.get("https://site/moved", { maxRedirects: 0, validateStatus: null });
              const api = axios.create({ baseURL: "https://site/api", headers: { "X-Own": "1" } });
              await api.get("/list");
              let err = null; try { await axios.get("https://site/missing"); } catch (e) { err = e; }
              const parts = new FormData(); parts.append("x", "a b");
              await axios.post("https://site/d/list", parts, { headers: { "Content-Type": "application/x-www-form-urlencoded" } });
              const a = __asked;
              return [{ title: JSON.stringify({ parts: a[6].body,
                get: a[0].url, post: [a[1].body, a[1].headers["Content-Type"]], form: [a[2].body, a[2].headers["Content-Type"]],
                moved: [moved.status, moved.headers.location, a[3].redirect], base: [a[4].url, a[4].headers["X-Own"]],
                err: [err && err.response.status, err && err.isAxiosError, err && err.message], agent: !!a[0].headers["User-Agent"],
              }), link: "x" }];
            };"""
        val i = installed(bundle("axios", modules + ("posts" to probe)))
        val got = Json.parseToJsonElement(call(i, "posts", JsonPrimitive("/"), JsonPrimitive(1))!!.jsonArray[0].jsonObject["title"]!!.jsonPrimitive.content).jsonObject
        assertEquals("https://site/a/list?page=2&q=a%20b", got["get"]!!.jsonPrimitive.content)
        assertEquals("""["{\"q\":1}","application/json"]""", got["post"].toString())
        assertEquals("""["x=1","application/x-www-form-urlencoded;charset=utf-8"]""", got["form"].toString())
        assertEquals("""[302,"https://site/landed","manual"]""", got["moved"].toString())
        assertEquals("""["https://site/api/list","1"]""", got["base"].toString())
        assertEquals("""[404,true,"Request failed with status code 404"]""", got["err"].toString())
        assertEquals("true", got["agent"].toString()); assertEquals("x=a%20b", got["parts"]!!.jsonPrimitive.content)
    }
    /** A site that asks for a browser, said in the person's words where the provider wraps it in its own too. */
    @Test fun askedForABrowser() {
        val i = installed(bundle("asked", modules + ("posts" to """"use strict"; exports.getPosts = async function () { throw new Error("UHDMovies posts failed: streamlah:webview"); };""")))
        assertEquals("This source's site asks to be opened in a browser first, and that didn't work", assertFailsWith<EngineError> { call(i, "posts", JsonPrimitive("/"), JsonPrimitive(1)) }.message)
    }

    @Test fun details() = runBlocking {
        val i = installed(bundle("details"))
        val source = VegaParts.source(i.info, i.key)
        // A film in two sizes is one thing to play, both asked.
        val film = VegaParts.details(call(i, "meta", JsonPrimitive("https://site/film")), emptyMap(), Title("x", "https://site/film", source.id), source)
        assertEquals("Movie", film.title.type); assertEquals("A Film", film.title.name); assertEquals(7.5, film.title.score); assertEquals("Plot", film.plot)
        assertEquals("tt123", film.ids["imdb"]); assertEquals(listOf("Someone"), film.cast.map { it.name })
        val (type, ways) = VegaParts.played(film.movieData!!)
        assertEquals("movie", type); assertEquals(listOf("1080p [2GB]" to "https://site/f/1080", "720p [1GB]" to "https://site/f/720"), ways.map { it.label to it.link })
        // A show listed once for each size: its episodes together, by season.
        val meta = call(i, "meta", JsonPrimitive("https://site/show"))
        val links = VegaParts.episodeLinks(meta)
        assertEquals(3, links.size)
        val eps = links.associateWith { call(i, "episodes", JsonPrimitive(it)) as JsonArray }
        val show = VegaParts.details(meta, eps, Title("x", "https://site/show", source.id), source)
        assertEquals("TvSeries", show.title.type); assertEquals("https://img/bg.jpg", show.background); assertNull(show.movieData)
        assertEquals(listOf(Triple(1, 1, null), Triple(1, 2, null), Triple(2, 1, "Episode 1: The Return")), show.episodes.map { Triple(it.season, it.number, it.name) })
        // Numbered as their names say ("S01E01", "Episode-02", "EP01"), whatever order they came in; a name of sizes isn't one.
        assertEquals(listOf("https://site/s1/1080/e1", "https://site/s1/720/e1"), VegaParts.played(show.episodes[0].data).second.map { it.link })
        assertEquals(listOf("https://site/s1/1080/e2", "https://site/s1/720/e2"), VegaParts.played(show.episodes[1].data).second.map { it.link })
        assertEquals("series", VegaParts.played(show.episodes[0].data).first)
    }

    /** Kisskh's: the sizes of a list whose sound is beside the picture are silent one by one; the list is given in their place, once. A list with its sound in each size stays as its sizes. */
    @Test fun sizesHaveTheirSound() = runBlocking {
        val sizes = "#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=1920x816AUD\n/s/816.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=400000,RESOLUTION=1280x544AUD\n//HOST/s/544.m3u8\n"
        val host = "k.example"
        // The web as the provider sees it: the runner's own fetch, answered here.
        val runner = ScriptRunner(kotlinx.coroutines.Dispatchers.IO) { object : ScriptWorld {
            override suspend fun fetch(o: JsonObject): String {
                val url = o["url"]!!.jsonPrimitive.content; val apart = "/apart" in url
                val text = "#EXTM3U\n" + (if (apart) "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"zh\",DEFAULT=YES,URI=\"//HOST/s/sound.m3u8\"\n" else "") + sizes.replace("AUD", if (apart) ",AUDIO=\"a\"" else "")
                return buildJsonObject { put("ok", true); put("status", 200); put("statusText", ""); put("url", url); put("redirected", false); put("body", text.replace("HOST", host)); putJsonObject("headers") {} }.toString()
            }
            override fun crypto(o: JsonObject) = "{}"
            override fun page(op: String, o: JsonObject) = "{}"
            override fun close() {}
        } }
        val plugins = VegaPlugins(object : Platform by platform {
            override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk?) = runner.sky(setup, code, call, timeoutMs, ask)
        }) { _, _ -> }
        val i = installed(bundle("sizes", modules + ("stream" to """"use strict";
            exports.getStream = async function ({ link, providerContext }) {
              const t = (await providerContext.axios.get(link)).data, out = [];
              t.split("\n").forEach(function (l, n, all) { var m = /RESOLUTION=\d+x(\d+)/.exec(l); if (!m) return; var u = all[n + 1];
                out.push({ server: "KissKH (" + m[1] + "p)", link: u.indexOf("//") === 0 ? "http:" + u : "http://$host" + u, type: "m3u8", quality: m[1], headers: { Referer: "https://k/" } }); });
              return out;
            };""")))
        val source = VegaParts.source(i.info, i.key)
        suspend fun of(path: String) = vegaStreams(listOf(VegaParts.Way("", "http://$host$path")), source) { w -> plugins.call(i, "stream", JsonArray(listOf(JsonPrimitive(w.link), JsonPrimitive("series"))), 20_000) }.links
        assertEquals(listOf(816, 544), of("/plain/m.m3u8").map { it.quality })
        val one = of("/apart/m.m3u8").single()
        assertEquals("http://$host/apart/m.m3u8", one.url); assertEquals("KissKH", one.name); assertEquals(0, one.quality); assertEquals("M3U8", one.type); assertEquals("https://k/", one.headers["Referer"])
        // The other list's sizes have the sound in them; their addresses are its own.
        SilentSizes.read("http://other/x.m3u8", "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"in it\"\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"en\",URI=\"en.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1x360,AUDIO=\"a\"\n360.m3u8")
        val heard = Stream("X 360p", "http://other/360.m3u8", 360, "M3U8", emptyMap(), false)
        assertEquals(listOf(heard), SilentSizes.withSound(listOf(heard)))
        // One that brings its sound in a file beside it is left alone, and Nuvio's scrapers go the same way.
        val beside = one.copy(url = "http://$host/s/816.m3u8", quality = 816, audio = listOf(AudioFile("zh", "http://a")))
        assertEquals(listOf(beside), SilentSizes.withSound(listOf(beside)))
        val nuvio = parseNuvioStreams("""{"streams":[{"name":"KissKH 816p","url":"http://$host/s/816.m3u8","quality":"816p"},{"name":"KissKH 544p","url":"http://$host/s/544.m3u8"},{"name":"File","url":"http://f/v.mp4"}]}""", "KissKH")
        assertEquals(listOf("KissKH" to one.url, "KissKH  File" to "http://f/v.mp4"), nuvio.map { it.name to it.url })
    }

    /** Sizes with the sound in each stay as they are. */
    @Test fun sizesWithSoundStay() {
        SilentSizes.read("http://plain/m.m3u8", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1x720\n720.m3u8")
        val s = Stream("X 720p", "http://plain/720.m3u8", 720, "M3U8", emptyMap(), false)
        assertEquals(listOf(s), SilentSizes.withSound(listOf(s)))
    }

    @Test fun streams() = runBlocking {
        val i = installed(bundle("streams"), mapOf("quality" to "\"1080\""))
        val source = VegaParts.source(i.info, i.key)
        val ways = listOf(VegaParts.Way("1080p", "https://site/v1"), VegaParts.Way("720p", "https://site/v2"))
        val got = vegaStreams(ways, source) { w -> plugins.call(i, "stream", JsonArray(listOf(JsonPrimitive(w.link), JsonPrimitive("series"))), 20_000) }
        // The same video twice is one; the protected one is left out.
        val s = got.links.single()
        assertEquals("https://cdn/video.m3u8", s.url); assertEquals("M3U8", s.type); assertEquals(1080, s.quality)
        assertTrue(s.name.startsWith("Main 1080 404 900150 1 · 1080p"), s.name)
        assertEquals("https://site/landed", s.headers["Referer"])
        assertEquals(listOf("English"), got.subtitles.map { it.lang })
        // What it kept: in its kvStore (synced as its prefs), and what it keeps a while (its providerGlobal).
        assertEquals("\"series\"", kept[i.key]!!["lastType"])
        val again = VegaParts.streams(plugins.call(i, "stream", JsonArray(listOf(JsonPrimitive("https://site/v1"), JsonPrimitive("movie"))), 20_000), ways[0], false, source)
        assertTrue(again.links.single().name.endsWith(" 3") || again.links.single().name.endsWith(" 2"), again.links.single().name)
    }

    @Test fun settings() = runBlocking {
        val i = installed(bundle("settings"))
        val all = VegaParts.settings(call(i, "settings"))
        assertEquals(listOf("list", "multi", "switch"), all.map { it.type })
        assertEquals(JsonPrimitive("auto"), all[0].value); assertEquals(listOf("Auto", "1080p"), all[0].entries)
        assertEquals(JsonArray(listOf(JsonPrimitive("1080"))), all[1].value); assertEquals("One press", all[2].summary)
        val now = VegaParts.settings(call(i, "setting", JsonPrimitive("quality"), JsonPrimitive("1080")))
        assertEquals(JsonPrimitive("1080"), now[0].value)
        assertEquals("\"1080\"", kept[i.key]!!["quality"])
        VegaParts.settings(call(i.copy(prefs = kept[i.key]!!), "setting", JsonPrimitive("sizes"), JsonArray(listOf(JsonPrimitive("2160"), JsonPrimitive("1080")))))
        assertEquals("[\"2160\",\"1080\"]", kept[i.key]!!["sizes"])
    }

    /** A regular expression inside a template's ${…}, which QuickJS fails on here: written as new RegExp as it is installed. */
    @Test fun tidied() = runBlocking {
        val meta = """"use strict";exports.getMeta=async function({link}){const m=["a","b","1 GB/episode"];return{title:`${'$'}{m[2]}${'$'}{/\//.test(m[2])?"/episode":""}${'$'}{/`/.test("`")?"!":""} – ok`,linkList:[]}};"""
        val raw = modules + ("meta" to meta)
        assertFailsWith<EngineError> { call(installed(bundle("untidied", raw)), "meta", JsonPrimitive("x")) }
        val fixed = plugins.tidy(JsonObject(raw.mapValues { JsonPrimitive(it.value) }))!!
        assertTrue("new RegExp(" in fixed["meta"]!!.jsonPrimitive.content)
        assertEquals(raw["posts"], fixed["posts"]!!.jsonPrimitive.content, "the others as they were")
        val got = call(installed(bundle("tidied", fixed.mapValues { it.value.jsonPrimitive.content })), "meta", JsonPrimitive("x"))!!.jsonObject
        assertEquals("1 GB/episode/episode! – ok", got["title"]!!.jsonPrimitive.content)
    }

    /** A provider of Vega's own list, all the way: VEGA=kissKh (its value) VEGA_FIND=… ./gradlew :shared:jvmTest --tests '*VegaTest.live'. */
    @Test fun live() = runBlocking {
        val name = System.getenv("VEGA") ?: return@runBlocking
        val r = VegaParts.repo(list, Json.parseToJsonElement(platform.fetch(list)).jsonArray.map { it.jsonObject })
        val info = r.plugins.first { VegaParts.value(it) == name }
        val path = platform.download("${info.url}/posts.js?v=${info.version}", "live-$name.vega")
        plugins.forget(path); plugins.bundle(info, path)
        val i = Installed(info, path, emptyList(), list, "live-$name")
        val source = VegaParts.source(info, i.key)
        val cat = plugins.call(i, "catalog", JsonArray(emptyList()), 60_000)
        println("catalog: " + VegaParts.catalog(cat, "catalog") + "  genres: " + VegaParts.catalog(cat, "genres").size)
        val first = VegaParts.catalog(cat, "catalog").first().first
        val home = VegaParts.titles(plugins.call(i, "posts", JsonArray(listOf(JsonPrimitive(first), JsonPrimitive(1))), 60_000), source)
        println("home: ${home.size} " + home.take(3).map { it.name + " " + it.url })
        val t = System.getenv("VEGA_FIND")?.let { q -> VegaParts.titles(plugins.call(i, "search", JsonArray(listOf(JsonPrimitive(q), JsonPrimitive(1))), 60_000), source).also { println("found: " + it.take(5).map { x -> x.name }) }.first() } ?: home.first()
        val meta = plugins.call(i, "meta", JsonArray(listOf(JsonPrimitive(t.url))), 90_000)
        val eps = VegaParts.episodeLinks(meta).take(4).associateWith { l -> plugins.call(i, "episodes", JsonArray(listOf(JsonPrimitive(l))), 90_000) as? JsonArray ?: JsonArray(emptyList()) }
        val d = VegaParts.details(meta, eps, t, source)
        println("details: ${d.title.name} ${d.title.type} episodes=${d.episodes.size} movie=${d.movieData?.take(200)}")
        d.episodes.take(4).forEach { println("  S${it.season} E${it.number} ${it.name} ways=${VegaParts.played(it.data).second.size}") }
        val data = d.movieData ?: d.episodes.first().data
        val (type, ways) = VegaParts.played(data)
        val s = vegaStreams(ways.take(2), source) { w -> plugins.call(i, "stream", JsonArray(listOf(JsonPrimitive(w.link), JsonPrimitive(type))), 120_000) }
        println("streams: " + s.links.map { "${it.name} ${it.quality} ${it.type} ${it.url.take(90)}" } + " subs=" + s.subtitles.size)
        assertTrue(s.links.isNotEmpty())
    }
}
