package com.streamlah

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlin.test.*

/** GitHub issue 74: anime-odcinki.pl's shows were all films (its episodes are "Odc. 8"), and animezone.pl was taken for a site of manga. */
class PolishSitesTest {
    private val ao = "https://anime-odcinki.pl"
    private val show = """<html><head><title>Beyblade X</title><meta property="og:title" content="Beyblade X (2023)"></head><body><h1>Beyblade X</h1>
        <a href="$ao/anime/beyblade-x/1/" class="vod-play-btn">Oglądaj 1. odcinek</a><div class="vod-episodes-grid" id="vod-episodes-grid">
        ${listOf(8 to 8, 7 to 9, 6 to 6, 1 to 1).joinToString("") { (n, at) -> """<a href="$ao/anime/beyblade-x/$at/" class="vod-ep-item" data-ep-num="$n" title="Beyblade X 0$n PL"><span class="vod-ep-left"><span class="vod-ep-num">Odc. $n</span></span></a>""" }}
        </div></body></html>""" + " ".repeat(300)
    private fun sealed(url: String) = kotlin.io.encoding.Base64.Default.encode(url.encodeToByteArray()).reversed()
    private val episode = """<html><head><meta property="og:title" content="Beyblade X 8"></head><body><nav><a href="$ao/anime/">Anime</a></nav><a href="$ao/anime/beyblade-x/">Beyblade X</a><a href="$ao/anime/dbs-b/">Beerus</a>
        <div class="vod-tab" data-token="${sealed("https://vidmoly.org/embed-aksc61mwqvow.html")}">Serwer VIDMOLY [PL]</div><div class="vod-tab" data-token="${sealed("https://bysesukior.com/e/03iba11n7oz6")}">Serwer BYSE [PL]</div>
        <div class="x" data-token="c2Vzc2lvbi1zZWNyZXQtdmFsdWU="></div>
        <iframe id="vod-iframe" src="about:blank"></iframe><a href="$ao/anime/beyblade-x/9/" class="vod-btn">Poprzedni</a></body></html>""" + " ".repeat(300)

    /** Its episodes by the number they say, not their address's (its seventh is at /9/); none named by its number. */
    @Test fun odcinki() {
        val f = SiteReader.facts(JsoupDom, show, "$ao/anime/beyblade-x/")
        assertEquals(listOf(1 to "$ao/anime/beyblade-x/1/", 6 to "$ao/anime/beyblade-x/6/", 7 to "$ao/anime/beyblade-x/9/", 8 to "$ao/anime/beyblade-x/8/").drop(1), f.episodes.map { it.number to it.url }.filter { it.first > 1 })
        assertEquals(listOf(1, 6, 7, 8), f.episodes.map { it.number })
        assertTrue(f.episodes.all { it.name == null }, f.episodes.toString())
        assertEquals("Klątwa", SiteReader.episodeName("Odcinek 3 - Klątwa", null))
    }

    /** Its players, written backwards in its buttons; what isn't an address there is none. */
    @Test fun sealedPlayers() = assertEquals(listOf("https://vidmoly.org/embed-aksc61mwqvow.html", "https://bysesukior.com/e/03iba11n7oz6"), SiteReader.embedsOf(JsoupDom, episode, "$ao/anime/beyblade-x/8/"))

    /** A player's own address isn't a video for having "mp4" in its name. */
    @Test fun mp4uploadIsNoVideo() = assertEquals(listOf("https://a4.mp4upload.com:183/d/x/video.mp4?t=1"),
        SiteReader.videosInText("""<link href="https://www.mp4upload.com/embed-vv9.html"><script>player.src("https://a4.mp4upload.com:183/d/x/video.mp4?t=1")</script>"""))

    /** A front page's card of its newest episode opens the show; a film's number under /movie is no episode of "movie". */
    @Test fun cardOfAnEpisode() = runBlocking<Unit> {
        val s = MediaServer("w", ServerKind.Website, "anime-odcinki.pl", "$ao/", site = SiteMap(works = true, kind = "Anime"))
        val d = WebsiteShelf(net { url, _ -> mapOf("$ao/anime/beyblade-x/8/" to episode, "$ao/anime/beyblade-x/" to show)[url] }, s, JsoupDom) { Streams(emptyList(), emptyList()) }.details(Title("Beyblade X", "$ao/anime/beyblade-x/8/", s.sourceId))
        assertEquals(listOf(1, 6, 7, 8), d.episodes.map { it.number }); assertEquals("Anime", d.title.type); assertEquals("Beyblade X", d.title.name)
        assertEquals("$ao/anime/beyblade-x", SiteReader.numberedOf("$ao/anime/beyblade-x/8/"))
        for (u in listOf("https://a.example/movie/550", "https://a.example/en/movie/550", "https://a.example/genre/action/2/", "https://a.example/beyblade/2/", "https://a.example/watch/tv/12")) assertNull(SiteReader.numberedOf(u), u)
    }

    private val az = "https://animezone.pl/pl"
    private fun serie(slug: String, name: String, kind: String = "SerieWatchable", format: String = "tv") =
        """{"__typename":"$kind","slug":"$slug","title":"$name","category":{"slug":"$format"},"season":{"year":"2024"},"cover":{"srcSet":[{"path":"https://cdn.example/s.webp","width":117},{"path":"https://cdn.example/m.webp","width":288},{"path":"https://cdn.example/l.webp","width":424}]}}"""
    private val home = "<html><head><title>Strona główna | AnimeZone</title><meta property='og:site_name' content='AnimeZone'></head><body>" + " ".repeat(300) + "</body></html>"
    private val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
    private fun api(body: String): String {
        asked += body
        val more = "\"pagination\":{\"hasNext\":${"\"page\":1," in body && "singleSerieEpisodes" in body}}"
        val data = when {
            // As it answers any other number than nine.
            "recentPayable" in body && "\"limit\":9" !in body -> return """{"errors":[{"message":"Invalid pagination: page must be between 1 and 10 and limit must equal 9."}]}"""
            "recentPayable" in body -> "\"recentPayableEpisodeReleases\":{\"items\":[{\"episode\":{\"serie\":${serie("dadao", "Dadao Chaotian")}}},{\"episode\":{\"serie\":${serie("dadao", "Dadao Chaotian")}}}],$more}"
            "serieSearch" in body -> "\"serieSearch\":{\"items\":[${serie("dadao", "Dadao Chaotian")},${serie("dadao-m", "Dadao manga", "SerieReadable", "manga")},${serie("dadao-f", "Dadao Movie", format = "movie")}],$more}"
            "singleSerieEpisodes" in body && "dadao-f" in body -> "\"singleSerieEpisodes\":{\"items\":[{\"index\":1,\"name\":\"\",\"hasPlayableSources\":true}],\"pagination\":{\"hasNext\":false}}"
            "singleSerieEpisodes" in body -> if ("\"page\":1," in body) "\"singleSerieEpisodes\":{\"items\":[{\"index\":1,\"name\":\"Gdybym\",\"broadcastDate\":\"2024-10-09T17:00:00+00:00\",\"hasPlayableSources\":true},{\"index\":2,\"name\":\"\",\"hasPlayableSources\":true}],$more}"
                else "\"singleSerieEpisodes\":{\"items\":[{\"index\":3,\"name\":\"\",\"hasPlayableSources\":true},{\"index\":4,\"name\":\"\",\"hasPlayableSources\":false}],$more}"
            "singleSerieRelatedSeries" in body -> "\"singleSerieRelatedSeries\":{\"items\":[{\"relatedTo\":${serie("two", "Second")}}]}"
            "singleEpisodePlayableSources" in body -> """"singleEpisodePlayableSources":{"items":[
                {"resolution":720,"code":"22","dubbingLanguage":{"code":"zh-CN"},"server":{"pattern":"https://ebd.cda.pl/620x395/{CODE}"}},
                {"resolution":1080,"code":"5_6","dubbingLanguage":{"code":"ja"},"server":{"pattern":"https://vk.ru/video_ext.php?oid={OID}&id={ID}"}},
                {"resolution":1080,"code":"k","dubbingLanguage":null,"server":{"pattern":"https://mega.nz/embed/{CODE}"}},
                {"resolution":1080,"code":"k","dubbingLanguage":null,"server":{"pattern":"https://odd.example/{WHAT}"}}]}"""
            else -> "\"singleSerie\":" + serie(if ("dadao-f" in body) "dadao-f" else "dadao", "Dadao Chaotian", format = if ("dadao-f" in body) "movie" else "ona").dropLast(1) +
                ""","description":"Miecz.","genre":[{"name":"Akcja"}],"externalLinks":[{"url":"https://myanimelist.net/anime/59/x"}],"episodeDuration":19,"background":null}"""
        }
        return "{\"data\":{$data}}"
    }
    private fun net(answer: (String, String?) -> String?) = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)) {
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = answer(url, body)?.let { Answer(200, it.encodeToByteArray()) } ?: Answer(404, ByteArray(0))
        override suspend fun runPage(o: JsonObject) = null
    }
    private val zone = net { url, body -> if (url.startsWith("https://animezone.pl/api/graph")) body?.let(::api) else home }

    /** Looked at: anime, never manga, with its lists, its search and a title's episodes. */
    @Test fun animeZoneIsAnime() = runBlocking<Unit> {
        val said = HashMap<SiteStep, StepSaid>()
        val map = lookAtSite(zone, JsoupDom, az, { emptyList() }) { step, s -> said[step] = s }
        assertEquals("Anime", map.kind); assertEquals(AnimeZoneSite.API, map.api); assertTrue(map.works && map.episodes)
        assertTrue(SiteStep.entries.all { said[it]?.state == StepState.Done }, said.toString())
        assertEquals(AnimeZoneSite.API, map.taken().api)
        // Its API silent: read as any site, not an error.
        assertNull(lookAtSite(net { url, _ -> home.takeIf { "/api/" !in url } }, JsoupDom, az, { emptyList() }) { _, _ -> }.api)
    }

    @Test fun animeZoneTitles() = runBlocking<Unit> {
        var got: Triple<List<String>, String, Map<String, SiteReader.PlayerChoice>>? = null
        val shelf = AnimeZoneShelf(zone, MediaServer("z", ServerKind.Website, "animezone.pl", az, site = SiteMap(works = true, kind = "Anime", api = AnimeZoneSite.API, rows = AnimeZoneSite.rows(az)))) { p, page, c -> got = Triple(p, page, c); Streams(emptyList(), emptyList()) }
        // Two new episodes of one show are one card; its manga, with nothing to read there, are left out.
        assertEquals(listOf("Dadao Chaotian"), shelf.page(AnimeZoneSite.rows(az).first().url, 1).items.map { it.name })
        val found = shelf.search("da\"dao"); assertEquals(listOf("Anime", "AnimeMovie"), found.map { it.type }); assertEquals("https://cdn.example/m.webp", found.first().poster)
        assertTrue(asked.last().contains("da\\\"dao"))
        val genre = shelf.categories().single().let { c -> shelf.categoryPage(c, mapOf("f0" to c.filters.single().options.first().value), "", 1) }
        assertEquals(2, genre.items.size); assertTrue("\"genres\":[\"action\"]" in asked.last())
        // All its episodes, over its pages; not one nobody has put up.
        val d = shelf.details(found.first())
        assertEquals(listOf(1, 2, 3), d.episodes.map { it.number }); assertEquals("Gdybym", d.episodes.first().name); assertNull(d.movieData)
        assertEquals("59", d.ids["mal"]); assertEquals(listOf("Second"), d.related.map { it.name }); assertEquals(2024, d.title.year)
        val film = shelf.details(found.last()); assertEquals("$az/series/dadao-f/1", film.movieData); assertTrue(film.episodes.isEmpty())
        shelf.streams(d.episodes.first().data)
        assertEquals(listOf("https://ebd.cda.pl/620x395/22", "https://vk.ru/video_ext.php?oid=5&id=6"), got!!.first)
        assertEquals(SiteReader.PlayerChoice(1080, "Japanese"), got!!.third["https://vk.ru/video_ext.php?oid=5&id=6"])
    }
}
