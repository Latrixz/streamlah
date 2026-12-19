package com.streamlah

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** A website by its address: its address as typed, its pages read (rows, search, a title's episodes), the shield, and a video caught as its page asks for it. */
class WebsitesTest {
    /** A site that answers with a check for robots (vivarium.st's Anubis) is told as one: open it as a website. */
    @Test fun aWallIsSaid() = runBlocking<Unit> {
        val wall = "<!doctype html><html><head><title>Making sure you&#39;re not a bot!</title></head><body>" + "x".repeat(300) + "</body></html>"
        var answer = wall; var shown: String? = wall
        val net = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = Answer(200, answer.encodeToByteArray())
            override suspend fun runPage(o: kotlinx.serialization.json.JsonObject) = shown?.let { kotlinx.serialization.json.buildJsonObject { put("html", kotlinx.serialization.json.JsonPrimitive(it)) } }
        }
        assertNull(readPage(net, "https://walled.example/browse/movie", false))
        assertTrue(SiteWalls.has("https://walled.example/"))
        assertEquals("This site blocks automatic reading: open it as a website", SiteWalls.says)
        // Looked at: it doesn't open, and says why.
        val said = HashMap<SiteStep, StepSaid>()
        val map = lookAtSite(net, JsoupDom, "https://walled.example/", { emptyList() }) { step, s -> said[step] = s }
        assertTrue(map.walled); assertFalse(map.works); assertEquals(SiteWalls.says, said[SiteStep.Opens]?.note)
        // Its page read after all (a pass from the person's own visit): no longer walled.
        answer = "<html><head><title>Vivarium</title></head><body>films</body></html>"
        assertNotNull(readPage(net, "https://walled.example/", false)); assertFalse(SiteWalls.has("https://walled.example/"))
        // A site that is simply down isn't a wall.
        shown = null; answer = ""
        val down = object : Platform by net { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = Answer(502, ByteArray(0)) }
        assertNull(readPage(down, "https://down.example/", false)); assertFalse(SiteWalls.has("https://down.example/"))
    }

    /** The page's own player names its video in its HTML: those are its video, best first, not the ad its player plays before it, nor other titles' previews. */
    @Test fun ownVideosNotTheAd() {
        val base = "https://tube.example/videos/a-film/"
        val html = """<html><head><script src="/vpaid/videojs_5.vast.vpaid.min.js"></script></head><body>
            <video id="video-1" class="video-js" poster="https://img.tube.example/1.jpg">
              <source src="https://tube.example/get_file/0/AAA.mp4/?v-acctoken=x" type="video/mp4" label="2160p">
              <source src="//tube.example/get_file/0/BBB.mp4/?v-acctoken=y" type="video/mp4" label="720p" selected="true">
              <source src="/get_file/0/CCC.mp4/?v-acctoken=z" type="video/mp4" label="480p">
              <track src="/subs/en.vtt" kind="subtitles">
            </video>
            <div class="item"><a href="https://tube.example/videos/another/"><div data-preview="https://cast.tube.example/preview/1.mp4"><video src="https://cast.tube.example/clip/1.mp4" muted></video></div></a></div>
            <video src="https://cast.tube.example/preview/2.mp4"></video>
            <video src="https://tube.example/trailer/a-film.mp4"></video>
        </body></html>"""
        val own = SiteReader.ownVideos(JsoupDom, html, base)
        assertEquals(listOf(2160, 720, 480), own.map { it.second })
        assertEquals("https://tube.example/get_file/0/AAA.mp4/?v-acctoken=x", own[0].first)
        assertEquals("https://tube.example/get_file/0/BBB.mp4/?v-acctoken=y", own[1].first)
        assertEquals("https://tube.example/get_file/0/CCC.mp4/?v-acctoken=z", own[2].first)
        // None named: caught as the page plays, as before.
        assertTrue(SiteReader.ownVideos(JsoupDom, "<html><body><div id=player></div></body></html>", base).isEmpty())
        // A preview clip caught is never the title.
        assertFalse(isVideoAddress("https://cast.tube.example/preview/93758898.mp4"))
        assertTrue(isVideoAddress("https://tube.example/get_file/0/BBB.mp4/?v-acctoken=y"))
    }

    /** A person's page lists their videos and has no player but an ad's frame: it opens as a list of them, never playing the ad. */
    @Test fun personPageIsAList() {
        val card = { n: Int -> """<div class="item"><a href="https://tube.example/videos/clip-$n/" title="Clip $n"><div class="img" data-preview="https://cast.tube.example/preview/$n.mp4"><img src="https://img.tube.example/$n.jpg"></div><strong class="title">Clip $n</strong></a></div>""" }
        val person = """<html><body><nav><a href="/">Home</a><a href="/models/">Pornstars</a></nav>
            <iframe src="https://svc.adnet.example/api/iframe?placement=0e81-19c2864f125f" width="300" height="250"></iframe>
            <h2>Jane Doe's Videos</h2><div class="list-videos">${(1..6).joinToString("") { card(it) }}</div></body></html>"""
        val base = "https://tube.example/models/jane-doe/"
        assertTrue(SiteReader.embedsOf(JsoupDom, person, base).isEmpty())
        val listed = SiteReader.listedTitles(JsoupDom, person, base)
        assertEquals((1..6).map { "https://tube.example/videos/clip-$it/" }, listed.map { it.url })
        assertEquals("Clip 1", listed[0].name); assertEquals("https://img.tube.example/1.jpg", listed[0].poster)
        // A video's own page, with its player, is not a list; nor a film's page at an address of a film.
        val video = person.replace("<h2>", "<video><source src=\"https://tube.example/get_file/0/A.mp4/\" label=\"720p\"></video><h2>")
        assertTrue(SiteReader.listedTitles(JsoupDom, video, base).isEmpty())
        assertTrue(SiteReader.listedTitles(JsoupDom, person, "https://tube.example/videos/clip-9/").isEmpty())
        // Its next pages' numbers ("2", "3" in a list's box) are pages, not episodes; a show's ".../its-name/2" episode is not a page.
        val paged = person.replace("</body>", """<div class="pagination"><ul class="list"><li><a href="/models/jane-doe/2/">2</a></li><li><a href="/models/jane-doe/3/">3</a></li></ul></div></body>""")
        assertTrue(SiteReader.facts(JsoupDom, paged, base).episodes.isEmpty())
        assertEquals(6, SiteReader.listedTitles(JsoupDom, paged, base).size)
        assertTrue(SiteReader.pageOfList("https://tube.example/models/jane-doe/2/", base.trimEnd('/')))
        assertTrue(SiteReader.pageOfList("https://site.example/show/naruto?page=2", "https://site.example/show/naruto"))
        assertTrue(SiteReader.pageOfList("https://site.example/show/naruto/page/2/", "https://site.example/show/naruto"))
        assertFalse(SiteReader.pageOfList("https://site.example/show/naruto/2", "https://site.example/show/naruto"))
        assertTrue(AdShield.blocks("cdn.velvetloom.net"))
        // Ads' frames by their slot or path; players are not.
        listOf("https://svc.adnet.example/api/iframe?placement=0e81", "https://x.example/ads/frame.html", "https://a.example/serve?zoneid=123", "https://b.example/banner/300x250.html").forEach { assertTrue(adFrame(it), it) }
        listOf("https://player.cinezo.live/embed/movie/550", "https://vidsrc.example/embed/tt0137523", "https://ok.ru/videoembed/123", "https://streamtape.com/e/abc", "https://example.com/player?id=5&ep=2").forEach { assertFalse(adFrame(it), it) }
    }

    /** A service's page (cinezo.st's /platform/netflix) or a person's is opened as a page of its titles, each to its own page; not a title with nothing to play. */
    @Test fun serviceOpensAsList() = runBlocking<Unit> {
        val cards = (1..8).joinToString("") { """<a href="/movie/$it"><img src="https://image.tmdb.org/t/p/w500/$it.jpg"><h3>Film $it</h3></a>""" }
        val page = """<html><head><title>Netflix - Cinezo</title></head><body><nav><a href="/">Home</a></nav><h1>Netflix</h1><h2>Movies on Netflix</h2><div class="grid">$cards</div></body></html>"""
        val net = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = Answer(200, page.encodeToByteArray())
        }
        val s = MediaServer("site-c", ServerKind.Website, "films.example", "https://films.example/", site = SiteMap(works = true))
        val d = WebsiteShelf(net, s, JsoupDom) { Streams(emptyList(), emptyList()) }.details(Title("Netflix", "https://films.example/platform/netflix", s.sourceId, "https://image.tmdb.org/t/p/original/logo.png"))
        assertEquals((1..8).map { "https://films.example/movie/$it" }, d.listing?.map { it.url })
        assertEquals("Film 1", d.listing?.first()?.name); assertTrue(d.episodes.isEmpty()); assertNull(d.movieData)
        // A film's page is a title as before.
        val film = WebsiteShelf(net, s, JsoupDom) { Streams(emptyList(), emptyList()) }.details(Title("Film 1", "https://films.example/movie/1", s.sourceId))
        assertNull(film.listing)
    }

    /** A site that says it is asked too much (429) is asked again after a while, as long as it said; then one page at a time. */
    @Test fun askedTooMuch() = runBlocking<Unit> {
        tooManyWaits = listOf(30L, 60L, 90L); forgetSlowSites()
        val page = "<html><head><title>Films</title></head><body>" + "x".repeat(300) + "</body></html>"
        val asked = java.util.concurrent.atomic.AtomicInteger(); var no = 2; var wait: String? = null; var code = 429
        val atOnce = java.util.concurrent.atomic.AtomicInteger(); var most = 0
        val net = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                asked.incrementAndGet(); val n = atOnce.incrementAndGet(); synchronized(this) { most = maxOf(most, n) }
                kotlinx.coroutines.delay(20); atOnce.decrementAndGet()
                return if (no-- > 0) Answer(code, "Too Many Requests".encodeToByteArray(), wait) else Answer(200, page.encodeToByteArray())
            }
            override suspend fun runPage(o: kotlinx.serialization.json.JsonObject) = null
        }
        // Twice too much, then the page: asked three times.
        assertEquals(page, readPage(net, "https://busy.example/a", false)); assertEquals(3, asked.get())
        // Asked too much four times: given up after three waits.
        asked.set(0); no = 10
        assertNull(readPage(net, "https://busy2.example/a", false)); assertEquals(4, asked.get())
        // Said to wait longer than half a minute: not waited for.
        asked.set(0); no = 1; wait = "120"; forgetSlowSites()
        assertNull(readPage(net, "https://busy3.example/a", false)); assertEquals(1, asked.get())
        // Said to wait a second: waited that, not the usual.
        asked.set(0); no = 1; wait = "1"
        val t = System.currentTimeMillis(); assertEquals(page, readPage(net, "https://busy4.example/a", false)); assertTrue(System.currentTimeMillis() - t >= 1000)
        // Busy (503): asked again once only, as a site that is down says it too.
        asked.set(0); no = 10; wait = null; code = 503
        assertNull(readPage(net, "https://down.example/a", false)); assertEquals(2, asked.get())
        // After a 429 its pages are asked one at a time; another site's are not held up.
        code = 429; no = 1; assertEquals(page, readPage(net, "https://busy.example/b", false))
        most = 0
        kotlinx.coroutines.coroutineScope { (1..4).map { async { readPage(net, "https://busy.example/p$it", false) } }.forEach { assertEquals(page, it.await()) } }
        assertEquals(1, most)
        most = 0
        kotlinx.coroutines.coroutineScope { (1..4).map { async { readPage(net, "https://calm.example/p$it", false) } }.forEach { assertEquals(page, it.await()) } }
        assertTrue(most > 1)
        // A check for robots answered with 429 is a wall, not asked again.
        asked.set(0); no = 10; code = 429; forgetSlowSites()
        val wall = "<html><head><title>Just a moment...</title></head><body>" + "x".repeat(300) + "</body></html>"
        val walled = object : Platform by net { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { asked.incrementAndGet(); return Answer(429, wall.encodeToByteArray()) } }
        assertNull(readPage(walled, "https://walled2.example/a", false)); assertEquals(1, asked.get()); assertTrue(SiteWalls.has("https://walled2.example/"))
        tooManyWaits = listOf(2_000L, 5_000L, 10_000L); forgetSlowSites()
    }

    /**
     * A site that turns the app's Chrome away (cinezo.st's 403) and answers Safari is read plain as Safari, at once from then
     * on, not loaded in a browser out of sight (5 to 6 s a page); one that turns Safari away too goes to that browser as before.
     */
    @Test fun refusedChromeAskedAsSafari() = runBlocking<Unit> {
        forgetPlainAsking(); forgetSlowSites()
        val page = "<html><head><title>Films</title></head><body>" + "x".repeat(300) + "</body></html>"
        val agents = ArrayList<String>(); var rendered = 0; var safariToo = false
        val net = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                val a = headers["User-Agent"].orEmpty(); synchronized(agents) { agents += a }
                return if ("Chrome/" in a || safariToo) Answer(403, "<p>Please turn on JavaScript</p>".encodeToByteArray()) else Answer(200, page.encodeToByteArray())
            }
            override suspend fun runPage(o: kotlinx.serialization.json.JsonObject): kotlinx.serialization.json.JsonObject? { rendered++; return kotlinx.serialization.json.buildJsonObject { put("html", kotlinx.serialization.json.JsonPrimitive(page)) } }
        }
        assertEquals(page, readPage(net, "https://refuses.example/a", false))
        assertEquals(listOf(SCRIPT_AGENT, SAFARI_AGENT), agents); assertEquals(0, rendered)
        // Its next page: asked as Safari straight away.
        agents.clear(); assertEquals(page, readPage(net, "https://refuses.example/b", false)); assertEquals(listOf(SAFARI_AGENT), agents); assertEquals(0, rendered)
        // Another site that answers neither: its page loaded out of sight, and the next one there without asking plain.
        safariToo = true; agents.clear()
        assertEquals(page, readPage(net, "https://closed.example/a", false)); assertEquals(listOf(SCRIPT_AGENT, SAFARI_AGENT), agents); assertEquals(1, rendered)
        agents.clear(); assertEquals(page, readPage(net, "https://closed.example/b", false)); assertEquals(emptyList(), agents); assertEquals(2, rendered)
        forgetPlainAsking()
    }

    /**
     * cinezo.st's player asks for its master list, then its picture's list and its English sound's: only the master is a stream
     * (its sound alone stayed on "Opening", its picture alone had no sound). Another site's list, and a video, stay.
     */
    @Test fun mastersPartsLeftOut() {
        val base = "https://media.example/s/cb84/"; val q = "?t=1&s=abc"
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="English",LANGUAGE="en",DEFAULT=YES,URI="28227d7ecd84.m3u8$q"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="Hindi",LANGUAGE="hi",URI="6fb23704b66e.m3u8$q"
            #EXT-X-STREAM-INF:BANDWIDTH=17884306,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2",AUDIO="audio"
            78e9c395ddc4.m3u8$q
        """.trimIndent()
        fun c(u: String) = Caught(u, mapOf("Referer" to "https://player.example/"), 0, "https://player.example/embed/movie/1")
        val got = withoutMastersParts(listOf(
            c("${base}index.m3u8$q") to master,
            c("${base}78e9c395ddc4.m3u8$q") to "#EXTM3U\n#EXT-X-MAP:URI=\"init.jpg\"\n",
            c("${base}28227d7ecd84.m3u8$q") to "#EXTM3U\n",
            c("https://other.example/movie/1/index.m3u8") to null,
            c("https://cdn.example/film.mp4") to null,
        ))
        assertEquals(listOf("${base}index.m3u8$q", "https://other.example/movie/1/index.m3u8", "https://cdn.example/film.mp4"), got.map { it.url })
        // Without a master caught, its parts are what there is: kept.
        assertEquals(2, withoutMastersParts(listOf(c("${base}78e9c395ddc4.m3u8$q") to "#EXTM3U\n", c("${base}28227d7ecd84.m3u8$q") to "#EXTM3U\n")).size)
    }

    /** A website's report sent: to the Assistant's /website-report, as JSON, and what the person is told of each answer. */
    @Test fun reportSent() = runBlocking<Unit> {
        var answer = Answer(200, """{"ok":true,"thread":"1"}""".encodeToByteArray()); val sent = ArrayList<Triple<String, Map<String, String>, String?>>()
        val net = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { sent += Triple(url, headers, body); return answer }
        }
        val report = """{"format":1,"site":"https://archive.org/details/feature_films","madeAt":"x","appVersion":"1.3.0","stages":{"Search":"None: None found"},"result":{}}"""
        assertEquals("Report sent to Streamlah's Discord", sendReport(net, report))
        assertEquals("$ASSISTANT/website-report", sent.last().first); assertEquals("application/json", sent.last().second["content-type"]); assertEquals(report, sent.last().third)
        answer = Answer(429, """{"error":"soon"}""".encodeToByteArray()); assertEquals("This site was reported a few minutes ago", sendReport(net, report))
        answer = Answer(429, """{"error":"many"}""".encodeToByteArray()); assertEquals("Too many reports from here. Try again in an hour", sendReport(net, report))
        answer = Answer(400, """{"error":"shape"}""".encodeToByteArray()); assertEquals("The report couldn't be sent", sendReport(net, report))
        // Not the Assistant's answer (a page in between, an older Assistant): not sent.
        answer = Answer(200, "<html>".encodeToByteArray()); assertEquals("Discord can't be reached. Try again", sendReport(net, report))
    }

    private val base = "https://watchsite.example/"

    @Test fun addresses() {
        assertEquals("https://watchsite.example/", websiteAddress("watchsite.example"))
        assertEquals("https://watchsite.example/anime?x=1", websiteAddress(" https://watchsite.example/anime?x=1#top "))
        assertNull(websiteAddress("two words")); assertNull(websiteAddress("ftp://watchsite.example")); assertNull(websiteAddress("nothing"))
        assertEquals("watchsite.example", hostIn("https://user@WatchSite.example:8080/x"))
        assertEquals("https://watchsite.example/a/b", resolveAddress("https://watchsite.example/a/c", "b"))
        assertEquals("https://watchsite.example/x", resolveAddress("https://watchsite.example/a/c", "/x"))
        assertEquals("https://cdn.example/p.jpg", resolveAddress("https://watchsite.example/", "//cdn.example/p.jpg"))
        assertEquals("https://watchsite.example/a/c?page=2", resolveAddress("https://watchsite.example/a/c?page=1", "?page=2"))
        assertNull(resolveAddress(base, "javascript:void(0)")); assertNull(resolveAddress(base, "#"))
        assertEquals("https://watchsite.example/search?q={redacted}&page={redacted}", safeDiagnosticUrl("https://user:pass@watchsite.example/search?q=Frieren&page=2&token=secret#x"))
    }

    @Test fun diagnosticFingerprintHasStructureNotValues() {
        val html = """<html><body><form action="/search?token=secret"><input name="q"><input type="hidden" name="csrf" value="private"></form>
            <a href="/vodshow/2-2026-4.html">Shows</a><script>fetch('/api/titles?page=2&key=private')</script><script>var player_aaaa={}</script></body></html>"""
        val f = SiteReader.fingerprint(JsoupDom, html, base)
        assertEquals(listOf("MacCMS", "XHR in scripts"), f.systems)
        assertTrue(f.forms.single().contains("fields=q,csrf"))
        assertTrue(f.requestPaths.single().contains("/api/titles?page={redacted}"))
        assertFalse(f.toString().contains("secret")); assertFalse(f.toString().contains("private"))
    }

    private fun card(slug: String, name: String) = """<div class="item"><a href="/watch/$slug" title="$name"><img data-src="/posters/$slug.jpg" src="/blank.gif"><span>$name</span></a></div>"""
    private val home = """<html><head><title>Watch Site</title></head><body>
        <nav><a href="/genre/action">Action</a><a href="/genre/drama">Drama</a><a href="/login">Log in</a></nav>
        <form action="/search" method="get"><input type="text" name="keyword"><input type="hidden" name="type" value="all"></form>
        <section><h2>Latest episodes</h2><a href="/latest">View all</a><div class="grid">${card("frieren", "Frieren") + card("dandadan", "Dandadan") + card("kaiju", "Kaiju No. 8") + card("solo", "Solo Leveling")}</div></section>
        <section><div class="head"><h2>Popular films</h2><a href="/providers">Providers</a></div><div class="grid">${card("suzume", "Suzume") + card("perfect-days", "Perfect Days") + card("past-lives", "Past Lives")}</div></section>
        </body></html>"""

    @Test fun rowsOfAHomePage() {
        val groups = SiteReader.groups(JsoupDom, home, base)
        assertEquals(listOf("Latest episodes", "Popular films"), groups.map { it.heading })
        assertEquals("https://watchsite.example/latest", groups[0].more)
        // A link beside a heading that doesn't say "all" or "more" isn't the rest of the row.
        assertNull(groups[1].more)
        assertEquals(listOf("Frieren", "Dandadan", "Kaiju No. 8", "Solo Leveling"), groups[0].cards.map { it.name })
        assertEquals("https://watchsite.example/watch/frieren", groups[0].cards[0].url)
        // A lazy page's picture: data-src, not the placeholder.
        assertEquals("https://watchsite.example/posters/frieren.jpg", groups[0].cards[0].poster)
        // The genres and log in are no titles.
        assertTrue(SiteReader.titles(JsoupDom, home, base).none { "/genre/" in it.url || "/login" in it.url })
        assertEquals(7, cardsIn(JsoupDom, home, base))
    }

    @Test fun searchFromItsForm() {
        assertEquals("https://watchsite.example/search?type=all&keyword={q}", SiteReader.searchForm(JsoupDom, home, base))
        // A form that posts can't be an address.
        assertNull(SiteReader.searchForm(JsoupDom, """<form action="/search" method="post"><input name="q"></form>""", base))
    }

    @Test fun aTitlesPage() {
        val page = """<html><head><meta property="og:title" content="Watch Frieren Online Free - WatchSite"><meta property="og:image" content="/posters/frieren.jpg">
            <meta property="og:description" content="An elf mage outlives her party."></head><body>
            <span class="year">Aired 2023</span><a href="/genre/fantasy">Fantasy</a>
            <ul class="episodes"><li><a href="/watch/frieren/ep-1">Episode 1</a></li><li><a href="/watch/frieren/ep-2">Episode 2</a></li><li><a href="/watch/frieren/ep-3">3</a></li></ul>
            <a href="https://other.example/episode-9">Episode 9 elsewhere</a></body></html>"""
        val f = SiteReader.facts(JsoupDom, page, "https://watchsite.example/watch/frieren")
        assertEquals("Frieren", f.name)
        assertEquals("https://watchsite.example/posters/frieren.jpg", f.poster)
        assertEquals(2023, f.year)
        assertEquals(listOf(1, 2, 3), f.episodes.map { it.number })
        assertEquals("https://watchsite.example/watch/frieren/ep-2", f.episodes[1].url)
        assertEquals(listOf("Fantasy"), f.tags)
        assertEquals("Frieren", SiteReader.cleanName("Frieren | WatchSite", base))
    }

    @Test fun episodePageLeadsToCompleteSeries() = runBlocking {
        val episode = """<html><head><title>Shrouding the Heavens Episode 194</title></head><body>
            <nav class="breadcrumb"><a href="/">Home</a><a href="/anime/shrouding-the-heavens/">Shrouding the Heavens</a></nav>
            <a class="previous" href="/shrouding-the-heavens-episode-193/">Previous Episode</a>
            <a class="next" href="/shrouding-the-heavens-episode-195/">Next Episode</a></body></html>"""
        val complete = """<html><head><title>Shrouding the Heavens</title></head><body><ul class="episodes">
            ${(1..12).joinToString("") { """<li><a href="/shrouding-the-heavens-episode-$it/">Episode $it</a></li>""" }}
            </ul></body></html>"""
        val platform = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.GlobalScope) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) =
                Answer(200, (if ("/anime/" in url) complete else episode).encodeToByteArray())
        }
        val shelf = WebsiteShelf(platform, MediaServer("w", ServerKind.Website, "Watch", base, site = SiteMap(search = "$base?s={q}", works = true)), JsoupDom) { Streams(emptyList(), emptyList()) }
        val details = shelf.details(Title("Shrouding the Heavens", "${base}shrouding-the-heavens-episode-194/", "server/Watch"))
        assertEquals((1..12).toList(), details.episodes.map { it.number })
    }

    /** An app's page: episodes as buttons that say which, or only in the data its scripts start with; each the page with the one to press. */
    @Test fun episodesThatArePressed() {
        val buttons = """<html><body><h1>Frieren</h1><div class="eps"><button data-ep="1">EP 1 · The Journey's End</button><button data-ep="2">EP 2</button><button data-ep="3">EP 3</button></div></body></html>"""
        val f = SiteReader.facts(JsoupDom, buttons, "https://watchsite.example/anime/frieren")
        assertEquals(listOf(1, 2, 3), f.episodes.map { it.number })
        assertEquals("https://watchsite.example/anime/frieren#sl-ep=2", f.episodes[1].url)
        assertEquals("The Journey's End", f.episodes[0].name)
        val data = """<html><body><h1>Dandadan</h1><div id="__next"></div><script id="__NEXT_DATA__" type="application/json">{"props":{"episodes":[{"number":1,"title":"That's How Love Starts"},{"number":2,"title":"That's a Space Alien"}]}}</script></body></html>"""
        val g = SiteReader.facts(JsoupDom, data, "https://watchsite.example/anime/dandadan")
        assertEquals(listOf(1, 2), g.episodes.map { it.number })
        assertEquals("That's a Space Alien", g.episodes[1].name)
        assertEquals("https://watchsite.example/anime/dandadan#sl-ep=1", g.episodes[0].url)
    }

    /** A card whose picture says only "video", holding the name, the cast and the story: the name alone. */
    @Test fun episodesInChineseAndCountedFromNought() {
        // A list in the page's script, each episode's name before its number and counted from 0, its server's "name" beside it.
        val list = (0..3).joinToString(", ") { "{'sid': ${100 + it}, 'name': '量子资源', 'name_id': 15, 'title': '第0${it + 1}集', 'episode': $it, 'score': 1548}" }
        val page = """<html><head><title>十八岁太奶奶驾到</title></head><body><h1>十八岁太奶奶驾到</h1><script>var urlList = {'source': ['量子(4)'], 'url_list': [[$list]]};</script></body></html>"""
        val f = SiteReader.facts(JsoupDom, page, "https://shorts.example/tvseries/174611")
        assertEquals(listOf(1, 2, 3, 4), f.episodes.map { it.number })
        assertEquals("第01集", f.episodes.first().name)
        assertEquals("https://shorts.example/tvseries/174611#sl-ep=1", f.episodes.first().url)
        // Buttons that say "第1集" and "2화".
        val buttons = """<html><body><h1>A show</h1><div class="list"><button>第1集</button><button>第2集</button><button>第3集</button></div></body></html>"""
        assertEquals(listOf(1, 2, 3), SiteReader.facts(JsoupDom, buttons, "https://shorts.example/show/1").episodes.map { it.number })
        val korean = """<html><body><h1>A show</h1><div class="eps"><button>1화</button><button>2화</button></div></body></html>"""
        assertEquals(listOf(1, 2), SiteReader.facts(JsoupDom, korean, "https://shorts.example/show/2").episodes.map { it.number })
    }

    @Test fun showsLookedAtFirst() {
        fun c(u: String) = SiteReader.Card(u, "https://site.example$u", null)
        val groups = listOf(
            SiteReader.Group("Top 10", null, listOf(c("/m/home-alone"), c("/m/elf"), c("/m/klaus"), c("/m/jingle"))),
            SiteReader.Group("Christmas Movies", null, listOf(c("/m/carol"), c("/m/grinch"), c("/m/santa"))),
            SiteReader.Group("Trending Series", null, listOf(c("/t/the-bear"), c("/t/severance"), c("/t/shogun"))),
        )
        assertEquals(listOf("/t/the-bear", "/t/severance", "/t/shogun", "/m/home-alone"), SiteReader.likelyShows(groups).take(4).map { it.name })
        // No heading says so: an address of a show's page first.
        val plain = listOf(SiteReader.Group(null, null, listOf(c("/movie/a"), c("/movie/b"), c("/tv/c"), c("/movie/d"))))
        assertEquals("/tv/c", SiteReader.likelyShows(plain).first().name)
    }

    @Test fun aListsFilters() {
        val list = "https://shorts.example/filter/tv"
        fun group(vararg l: Pair<String, String>) = """<div class="row">${l.joinToString("") { (u, t) -> """<a href="$u"><span>$t</span></a>""" }}</div>"""
        val page = """<html><body><div class="header-tab"><a href="/filter/tv/0-6-0-0">Korean</a><a href="/filter/tv/0-2-0-0">Western</a></div>
            <div class="filters">
            ${group("/filter/tv/0-0-0-0" to "All genres", "/filter/tv/1-0-0-0" to "Drama", "/filter/tv/4-0-0-0" to "Romance")}
            ${group("/filter/tv/0-0-0-0" to "All regions", "/filter/tv/0-1-0-0" to "China", "/filter/tv/0-6-0-0" to "Korea")}
            ${group("/filter/tv/0-0-0-0" to "All years", "/filter/tv/0-0-2025-0" to "2025", "/filter/tv/0-0-2024-0" to "2024")}
            ${group("/filter/tv/0-0-0-0" to "Newest", "/filter/tv/0-0-0-1" to "Popular", "/filter/tv/0-0-0-2" to "Top rated")}
            </div>
            <div class="grid"></div>
            <div class="pager">${group("/filter/tv?page=2" to "2", "/filter/tv?page=3" to "3", "/filter/tv?page=4" to "4")}</div></body></html>"""
        val f = SiteReader.filtersOf(JsoupDom, page, list)!!
        assertEquals("https://shorts.example/filter/tv/0-0-0-0", f.base)
        assertEquals(listOf("All genres", "All regions", "All years", "Newest"), f.filters.map { it.name })
        assertEquals(listOf("Drama", "Romance"), f.filters[0].options.map { it.label })
        // Romance, Korea, 2024: each in its own place.
        assertEquals("https://shorts.example/filter/tv/4-6-2024-0", SiteReader.combine(f.base, listOf("https://shorts.example/filter/tv/4-0-0-0", "https://shorts.example/filter/tv/0-6-0-0", "https://shorts.example/filter/tv/0-0-2024-0")))
        assertEquals(f.base, SiteReader.combine(f.base, emptyList()))
        // Filters after "?": the values chosen, together.
        assertEquals("https://site.example/movies?genre=romance&year=2024", SiteReader.combine("https://site.example/movies", listOf("https://site.example/movies?genre=romance", "https://site.example/movies?year=2024")))
    }

    /** An A-Z list (luciferdonghua's): its letters above the list and below it, a way of showing it, its next page, a sidebar. */
    @Test fun anAToZList() {
        val list = "https://dh.example/a-z-lists/"
        val letters = """<ul class="az">""" + listOf("." to "#", "0-9" to "0-9", "A" to "A", "B" to "B", "C" to "C").joinToString("") { (v, t) -> """<li><a href="/a-z-lists/?show=$v">$t</a></li>""" } + "</ul>"
        fun show(i: Int) = """<article class="bs"><a href="/anime/show-$i/"><img src="https://pic.example/$i.jpg"><h2>Show $i</h2></a></article>"""
        val side = """<div id="sidebar"><div class="widget">""" + (50..56).joinToString("") { show(it) } + "</div></div>"
        val page = """<html><body>$letters<div class="mode"><a href="/a-z-lists/?mode=text">Text Mode</a><a href="/a-z-lists/?mode=image">Image Mode</a></div>
            <div class="listupd">${(1..8).joinToString("") { show(it) }}</div><div class="pagination"><a href="/a-z-lists/page/2/">Next »</a></div>$letters$side</body></html>"""
        val f = SiteReader.filtersOf(JsoupDom, page, list, "A-Z lists")!!
        assertEquals(listOf("A-Z lists"), f.filters.map { it.name })
        assertEquals(listOf("#", "0-9", "A", "B", "C"), f.filters[0].options.map { it.label })
        // The list's own titles, not its sidebar's: a page that isn't there brings none.
        assertEquals((1..8).map { "Show $it" }, SiteReader.titlesIn(JsoupDom, page, list).map { it.name })
        assertEquals(emptyList(), SiteReader.titlesIn(JsoupDom, "<html><body><p>Nothing found</p>$side</body></html>", list).map { it.name })
    }

    /** A list's filters in a form (WordPress's): boxes, buttons and a menu, each under its heading. */
    @Test fun aFormsFilters() {
        val list = "https://dh.example/anime/?status=&order=update"
        val page = """<html><body><form action="https://dh.example/" method="get"><input type="text" name="s"></form>
            <form action="https://dh.example/anime" class="filters" method="GET">
            <div class="filter dropdown"><button class="dropdown-toggle">Genre <span>All</span></button><ul>
              <li><input type="checkbox" id="genre-action" name="genre[]" value="action"><label for="genre-action">Action</label></li>
              <li><input type="checkbox" id="genre-martial-arts" name="genre[]" value="martial-arts"><label for="genre-martial-arts">Martial Arts</label></li></ul></div>
            <div class="filter dropdown"><button class="dropdown-toggle">Status <span>All</span></button><ul>
              <li><input type="radio" id="status-" name="status" value=""><label for="status-">All</label></li>
              <li><input type="radio" id="status-ongoing" name="status" value="ongoing"><label for="status-ongoing">Ongoing</label></li>
              <li><input type="radio" id="status-completed" name="status" value="completed"><label for="status-completed">Completed</label></li></ul></div>
            <label>Order by<select name="order"><option value="">Default</option><option value="update">Latest update</option><option value="popular">Popular</option></select></label>
            </form><div class="listupd"></div></body></html>"""
        val f = SiteReader.formFilters(JsoupDom, page, list)!!
        assertEquals(list, f.base)
        assertEquals(listOf("Genre", "Status", "Order by"), f.filters.map { it.name })
        assertEquals(listOf("Action", "Martial Arts"), f.filters[0].options.map { it.label })
        assertEquals(listOf("Ongoing", "Completed"), f.filters[1].options.map { it.label })
        assertEquals("https://dh.example/anime/?status=ongoing&order=popular&genre%5B%5D=martial-arts", SiteReader.combine(f.base, listOf(f.filters[0].options[1].value, f.filters[1].options[0].value, f.filters[2].options[1].value)))
    }

    /** The names a title whose site lost its poster is looked up by: as the site writes it, bare, and its file's Chinese name. */
    @Test fun standInPosterNames() {
        fun t(name: String, poster: String) = Title(name, "https://dh.example/anime/x/", "w", poster)
        assertEquals(listOf("Thirty-six Cavalry Anime", "Thirty-six Cavalry", "三十六骑"), standInNames(t("Thirty-six Cavalry Anime", "https://dh.example/wp-content/uploads/2023/10/Thirty-six-Cavalry-Sanshiliu-Qi-%E4%B8%89%E5%8D%81%E5%85%AD%E9%AA%91.webp")))
        assertEquals(listOf("Three Kingdoms Kill: Taiping Heavenly Book", "太平天书之将魂觉醒", "三国杀之太平天书"), standInNames(t("Three Kingdoms Kill: Taiping Heavenly Book", "https://dh.example/u/Three-Kingdoms-Kill-Taiping-Tianshu-太平天书之将魂觉醒-三国杀之太平天书-768x1077.jpg")))
        assertEquals(listOf("Lord of Mysteries (Guimi Zhi Zhu)", "Lord of Mysteries", "Guimi Zhi Zhu"), standInNames(t("Lord of Mysteries (Guimi Zhi Zhu)", "https://dh.example/u/lom.jpg")))
    }

    /** A site's own name and logo, as it is added. */
    @Test fun nameAndLogo() {
        assertEquals("luciferdonghua", siteName("https://luciferdonghua.org/"))
        assertEquals("agoys", siteName("https://www.agoys.com/"))
        assertEquals("bbc", siteName("https://www.bbc.co.uk/iplayer"))
        assertEquals("192.168.1.2", siteName("http://192.168.1.2:8080/"))
        // One added under its address shows the site's word; renamed, the person's; its titles stay under the name it was added with.
        val site = MediaServer("s", ServerKind.Website, "luciferdonghua.org", "https://luciferdonghua.org/")
        assertEquals("luciferdonghua", site.shown)
        assertEquals("Lucifer", site.copy(label = "Lucifer").shown)
        assertEquals("server/luciferdonghua.org", site.copy(label = "Lucifer").sourceId)
        assertEquals("server/luciferdonghua.org", Source("Lucifer", SERVER_PLUGIN, key = site.sourceId).id)
        val page = """<html><head><link rel="icon" href="/fav-32.png" sizes="32x32"><link rel="icon" href="/fav-192.png" sizes="192x192"><link rel="shortcut icon" href="/favicon.ico"></head><body></body></html>"""
        assertEquals("https://dh.example/fav-192.png", SiteReader.iconOf(JsoupDom, page, "https://dh.example/"))
        assertEquals("https://dh.example/favicon.ico", SiteReader.iconOf(JsoupDom, "<html><body></body></html>", "https://dh.example/anime/"))
    }

    /** An episode's name says only what is its own; a page's players are read from its frame and its servers (base64). */
    @Test fun episodeNamesAndPlayers() {
        assertEquals(null, SiteReader.episodeName("1 A Will Eternal Final Season 4 Episode 1 English Subtitle Sub July 22, 2026", "A Will Eternal Final Season 4"))
        assertEquals("The Lost Sword", SiteReader.episodeName("Episode 3 - The Lost Sword", "Show"))
        val frame = "<iframe src=\"https://ok.ru/videoembed/1\"></iframe>"
        val b64 = java.util.Base64.getEncoder().encodeToString(frame.toByteArray())
        val page = """<html><body><div id="pembed"><iframe src="https://rumble.com/embed/v1/"></iframe></div>
            <select class="mirror"><option value="">Select</option><option value="$b64">OK</option><option value="https://geo.dailymotion.com/player/x.html?video=k1">DM</option></select>
            <iframe src="https://dh.example/ad.html"></iframe></body></html>"""
        assertEquals(listOf("https://rumble.com/embed/v1/", "https://ok.ru/videoembed/1", "https://geo.dailymotion.com/player/x.html?video=k1"), SiteReader.embedsOf(JsoupDom, page, "https://dh.example/ep-1/"))
    }

    /** What a site has, as it says of itself. */
    @Test fun aSitesKind() {
        fun kind(title: String, host: String = "https://site.example/") = SiteReader.kindOf(JsoupDom, "<html><head><title>$title</title></head></html>", host)
        assertEquals("Anime", kind("Lucifer Donghua - Watch Donghua/Anime4i Online In English Subtitles"))
        assertEquals(null, kind("ago影院-电影天堂-最新电影", "https://agoys.com/").let { if (it == "Movie") null else it }.let { kind("ago影院 电影 热门电视剧 热播动漫") })
        // Dramas and TV shows alike are a series site (Series, not "Asian dramas").
        assertEquals("TvSeries", kind("Watch Korean Drama online free"))
        assertEquals("TvSeries", kind("Watch TV shows online"))
        // One kept as an Asian drama site before still sorts and names its titles as it did.
        assertEquals("AsianDrama", SiteMap(kind = "AsianDrama").typeOf(true)); assertEquals("TvSeries", SiteMap(kind = "TvSeries").typeOf(true)); assertEquals("Movie", SiteMap(kind = "TvSeries").typeOf(false))
        assertEquals("Movie", kind("Free movies online"))
    }

    @Test fun aCardsName() {
        fun drama(id: Int, name: String) = """<div class="c"><a href="/shortplay/$id"><img alt="video" src="https://pic.example/$id.jpg"><div><div><svg></svg></div></div><div><div><span>$name</span><div><span>Lin Xi &amp; Fan Ming</span></div><div><span>## $name | A long story of how she left him and became a star, told over eighty episodes.</span></div></div></div></a><p>All episodes</p></div>"""
        val page = "<html><body><div class=\"grid\">" + (1..4).joinToString("") { drama(170000 + it, "分手你提的$it") } + "</div></body></html>"
        val cards = SiteReader.titles(JsoupDom, page, "https://shorts.example/filter/shortplay")
        assertEquals((1..4).map { "分手你提的$it" }, cards.map { it.name })
    }

    /** The JSON a page asks for as it is scrolled, and a search form with a plain text box. */
    @Test fun scrolledPagesAndPlainSearch() {
        val json = """{"list": [{"url": "/shortplay/193737", "image": "https://pic.example/1.jpg", "title": "这督军夫人，我不当了", "note": "全集"}, {"url": "/shortplay/189080", "image": "https://pic.example/2.jpg", "title": "谁说纨绔不能当状元"}]}"""
        val got = SiteReader.titlesIn(JsoupDom, json, "https://shorts.example/filter/shortplay?page=2")
        assertEquals(listOf("这督军夫人，我不当了", "谁说纨绔不能当状元"), got.map { it.name })
        assertEquals("https://shorts.example/shortplay/193737", got[0].url)
        assertEquals("https://pic.example/1.jpg", got[0].poster)
        assertEquals("https://shorts.example/search?q={q}", SiteReader.searchForm(JsoupDom, """<form class="search-box" id="search" method="get" action="/search"><input placeholder="输入搜索关键词" name="q" type="text"></form>""", "https://shorts.example/filter/shortplay"))
        // A form that isn't a search (a sign-up's) isn't taken for one.
        assertNull(SiteReader.searchForm(JsoupDom, """<form action="/subscribe"><input name="email" type="text"></form>""", "https://shorts.example/"))
    }

    /** A site with kinds in its menu: each a row, and each row goes on page by page as the site leads (its "next", or ?page=N giving JSON) until a page brings nothing new. */
    private class Kinds : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.GlobalScope) {
        val asked = mutableListOf<String>()
        var clock = 1_000_000L; var newFrom = 1
        override fun now() = clock
        fun card(kind: String, n: Int) = """<div class="card"><a href="/$kind/$n"><img src="/p/$kind$n.jpg"><span>${kind.replaceFirstChar { it.uppercase() }} number $n</span></a></div>"""
        fun list(kind: String, from: Int) = (from until from + 8).joinToString("") { card(kind, it) }
        val menu = """<header><nav class="menu"><a href="/">Home</a><a href="/films">Films</a><a href="/shows">Shows</a><a href="/fresh">Fresh</a><a href="/login">Login</a><a href="/about">About us</a><a href="/app">Get the app</a></nav></header>"""
        fun page(body: String) = "<html><head><title>Kinds</title></head><body>$menu$body</body></html>"
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            asked += url
            val text = when (url.removePrefix("https://kinds.example")) {
                "/" -> page("""<h2>New this week</h2><div class="row">${list("new", newFrom)}</div><div class="top"><span>Popular shows</span><a href="/shows">More ›</a></div><div class="row">${(1..4).joinToString("") { card("show", it) }}</div>""")
                "/films" -> page("""<div class="grid">${list("film", 1)}</div><div class="pagination"><a href="/films?p=2" rel="next">›</a></div>""")
                "/films?p=2" -> page("""<div class="grid">${list("film", 9)}</div><div class="pagination"><a href="/films">1</a><span>2</span><a href="/films?p=3">3</a></div>""")
                "/films?p=3" -> page("""<div class="grid">${list("film", 17)}</div>""")
                "/shows" -> page("""<div class="grid">${list("show", 1)}</div>""")
                "/shows?page=2" -> """{"list":[${(9..16).joinToString(",") { """{"url":"/show/$it","title":"Show number $it","image":"/p/show$it.jpg"}""" }}]}"""
                "/shows?page=3", "/shows?page=4" -> """{"list":[${(17..24).joinToString(",") { """{"url":"/show/$it","title":"Show number $it","image":"/p/show$it.jpg"}""" }}]}"""
                // A list its scripts add to as it is scrolled: any page asked for is its first.
                "/fresh", "/fresh?page=2", "/fresh/page/2/" -> page("""<div class="grid">${list("fresh", 1)}</div>""")
                "/login", "/about", "/app" -> error("asked for $url")
                else -> return Answer(404, ByteArray(0))
            }
            return Answer(200, text.encodeToByteArray())
        }
        val scrolled = mutableListOf<String>()
        val hidden = mutableListOf<String>()
        override suspend fun runPage(o: kotlinx.serialization.json.JsonObject): kotlinx.serialization.json.JsonObject? {
            val url = (o["url"] as kotlinx.serialization.json.JsonPrimitive).content
            val script = (o["script"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: run { hidden += url; return null }
            if (!url.endsWith("/fresh")) return null
            val rounds = Regex("var want = (\\d+)").find(script)!!.groupValues[1].toInt()
            scrolled += "$url $rounds"
            // Scrolled once, eight more come; then no more.
            val shown = if (rounds >= 1) 16 else 8
            return kotlinx.serialization.json.buildJsonObject {
                put("html", kotlinx.serialization.json.JsonPrimitive(page("""<div class="grid">${(1..shown).joinToString("") { card("fresh", it) }}</div>""")))
                put("result", kotlinx.serialization.json.JsonPrimitive(if (rounds <= 1) "more" else "end"))
            }
        }
    }

    @Test fun kindsAndAllTheirPages() = runBlocking<Unit> {
        val site = "https://kinds.example/"
        val home = Kinds().let { k -> k.page("""<h2>New this week</h2><div class="row">${k.list("new", 1)}</div>""") }
        assertEquals(listOf("Films" to "https://kinds.example/films", "Shows" to "https://kinds.example/shows", "Fresh" to "https://kinds.example/fresh"), SiteReader.menuPages(JsoupDom, home, site))
        assertEquals("https://kinds.example/films?p=2", SiteReader.nextPage(JsoupDom, """<a href="/films?p=2" rel="next">›</a>""", "https://kinds.example/films", 2))
        assertEquals("https://kinds.example/list/3.html", SiteReader.nextPage(JsoupDom, """<ul class="pages"><li><a href="/list/2.html">2</a></li><li><a href="/list/3.html">3</a></li></ul>""", "https://kinds.example/list/2.html", 3))
        assertEquals("https://kinds.example/films?p=2", SiteReader.nextPage(JsoupDom, """<a href="/films?p=2">Next ›</a>""", "https://kinds.example/films", 2))

        val k = Kinds()
        val map = lookAtSite(k, JsoupDom, site, { emptyList() }) { _, _ -> }
        assertEquals(listOf("New this week", "Popular shows", "Films", "Fresh"), map.rows.map { it.name })
        assertEquals("https://kinds.example/shows", map.rows[1].url)
        assertTrue(k.asked.none { it.endsWith("/login") || it.endsWith("/about") || it.endsWith("/app") })
        val shelf = WebsiteShelf(k, MediaServer("w", ServerKind.Website, "Kinds", site, site = map), JsoupDom) { Streams(emptyList(), emptyList()) }
        val rows = shelf.rows()
        assertEquals(listOf("New this week", "Popular shows", "Films", "Fresh"), rows.map { it.name })
        assertEquals(4, rows[1].items.size)
        // The site's home changes: Home shows it as it is now, once the few minutes a page is kept have gone.
        k.newFrom = 50
        assertEquals("New number 1", shelf.rows()[0].items.first().name)
        k.clock += 6 * 60_000L
        assertEquals("New number 50", shelf.rows()[0].items.first().name)
        k.newFrom = 1; k.clock += 6 * 60_000L
        assertEquals("Film number 1", rows[2].items.first().name)
        // Films: by its "next" link, then by the number in its pager.
        assertEquals("Film number 9", shelf.page(rows[2].section!!, 2).items.first().name)
        val third = shelf.page(rows[2].section!!, 3)
        assertEquals("Film number 17", third.items.first().name)
        assertTrue(shelf.page(rows[2].section!!, 4).items.isEmpty())
        // Popular shows: the home's four, then all of the list it leads to from its first page, then ?page=N giving JSON
        // (its "/page/2/" not found: a no, not a page for the browser out of sight), until a page is the one before again.
        assertEquals((1..8).map { "Show number $it" }, shelf.page(rows[1].section!!, 2).items.map { it.name })
        assertEquals("Show number 9", shelf.page(rows[1].section!!, 3).items.first().name)
        assertEquals("Show number 17", shelf.page(rows[1].section!!, 4).items.first().name)
        assertTrue(shelf.page(rows[1].section!!, 5).items.isEmpty())
        assertTrue(k.hidden.none { "/page/" in it }, k.hidden.toString())
        // Fresh: no address of its next page (each gives its first again), so it is scrolled out of sight.
        val feed2 = shelf.page(rows[3].section!!, 2)
        assertEquals(listOf("https://kinds.example/fresh 1"), k.scrolled)
        assertEquals(16, feed2.items.size); assertTrue(feed2.more)
        assertFalse(shelf.page(rows[3].section!!, 3).more)
    }

    @Test fun videosAndAds() {
        assertTrue(isVideoAddress("https://cdn.example/hls/abc/master.m3u8?token=1"))
        assertTrue(isVideoAddress("https://cdn.example/v/file_1080p.mp4"))
        assertFalse(isVideoAddress("https://cdn.example/hls/abc/seg-001.ts"))
        assertFalse(isVideoAddress("https://cdn.example/ads/preroll.mp4"))
        assertFalse(isVideoAddress("https://ad.doubleclick.net/video.mp4"))
        assertFalse(isVideoAddress("https://watchsite.example/api/imdb-trailer-media/tt0107688.mp4"))
        assertFalse(isVideoAddress("https://cdn.example/teasers/abc/master.m3u8"))
        assertEquals(1080, qualityOfAddress("https://cdn.example/v/file_1080p.mp4"))
        assertTrue(AdShield.blocks("ad.doubleclick.net")); assertTrue(AdShield.blocks("popads.net"))
        assertFalse(AdShield.blocks("watchsite.example")); assertFalse(AdShield.blocks("net"))
        assertTrue(isFrameAddress("https://player.example/embed/123", base)); assertFalse(isFrameAddress("https://watchsite.example/embed/123", base))
    }

    @Test fun macCmsDirectPlayers() {
        fun player(url: String, encrypt: Int) = """<script>var player_aaaa={"url":"$url","from":"line","encrypt":$encrypt}</script>"""
        assertEquals("https://cdn.example/video/master.m3u8", SiteReader.macCmsVideo(player("https://cdn.example/video/master.m3u8", 0)))
        assertEquals("https://cdn.example/video/index.m3u8?token=one", SiteReader.macCmsVideo(player("https%3A%2F%2Fcdn.example%2Fvideo%2Findex.m3u8%3Ftoken%3Done", 1)))
        val encoded = java.util.Base64.getEncoder().encodeToString("https%3A%2F%2Fcdn.example%2Fmovie.mp4".encodeToByteArray())
        assertEquals("https://cdn.example/movie.mp4", SiteReader.macCmsVideo(player(encoded, 2)))
        assertNull(SiteReader.macCmsVideo(player("JD-some-parser-code", 0)))
    }

    /** A page out of sight that asks for its player, then its video: the video is caught, with the player's site as where it was asked from. */
    @Test fun caughtAsThePageAsks() = runBlocking<Unit> {
        val page = object : WebPage {
            override var stopAt: String? = null; override var onGo: ((String) -> Unit)? = null
            override var onAsk: ((String, String) -> Unit)? = null; override var onShut: (() -> Unit)? = null
            override fun load(url: String, headers: Map<String, String>) {
                onAsk?.invoke("https://ad.doubleclick.net/preroll.mp4", "GET")
                onAsk?.invoke("https://player.example/embed/xyz", "GET")
                onAsk?.invoke("https://cdn.example/hls/xyz/master.m3u8", "GET")
            }
            override suspend fun eval(script: String): String? = null
            override suspend fun cookies(url: String) = mapOf("cf" to "1")
            override suspend fun agent() = "Agent/1"
            override fun agent(name: String) {}
            override fun show(title: String, inside: Boolean) {}
            override fun close() {}
        }
        val got = catchVideos(page, "https://watchsite.example/watch/frieren/ep-1", { System.currentTimeMillis() }, 10_000)
        val c = got.single()
        assertEquals("https://cdn.example/hls/xyz/master.m3u8", c.url)
        assertEquals("https://player.example/", c.headers["Referer"])
        assertNull(page.onAsk)
        val s = caughtStreams(got).links.single()
        assertEquals(PAGE_FROM, s.from)
    }

    /** luciferdonghua.org: an episode's page has its show's episodes in its sidebar, and the show's own page none. */
    @Test fun episodesBesideAnEpisode() {
        val u = "https://luciferdonghua.org/warriors-brisk-in-snow-episode-4-english-subtitle/"
        fun ep(n: Int) = """<li><a href="https://luciferdonghua.org/warriors-brisk-in-snow-episode-$n-english-subtitle/"><img src="/p.jpg"><div class="playinfo"><h3>Warriors Brisk in Snow Episode $n English Subtitle</h3><span>Eps $n - December 18, 2026</span></div></a></li>"""
        val page = """<html><head><title>Warriors Brisk in Snow Episode 4 English Subtitle - Lucifer Donghua</title></head><body>
            <div class="ts-breadcrumb"><a href="https://luciferdonghua.org/anime/warriors-brisk-in-snow/">Warriors Brisk in Snow</a></div>
            <h1>Warriors Brisk in Snow Episode 4 English Subtitle</h1>
            <div class="naveps"><a rel="prev" href="https://luciferdonghua.org/warriors-brisk-in-snow-episode-3-english-subtitle/">Prev</a></div>
            <div id="sidebar"><div id="mainepisode"><div class="episodelist"><ul>${(4 downTo 1).joinToString("") { ep(it) }}</ul></div></div>
              <div class="widget"><h3>Popular</h3><a href="https://luciferdonghua.org/anime/the-first-order-season-2/">The First Order Season 2</a>
                <a href="https://luciferdonghua.org/other-show-episode-9-english-subtitle/">Other Show Episode 9</a></div>
              <a href="https://luciferdonghua.org/genres/drama/">Drama</a></div></body></html>"""
        val f = SiteReader.facts(JsoupDom, page, u)
        assertEquals("Warriors Brisk in Snow Episode 4", f.name)
        assertEquals(listOf(1, 2, 3, 4), f.episodes.map { it.number })
        assertEquals(null, f.episodes.first { it.number == 3 }.name)
        // Its show's page only: not a related show's, nor a genre's.
        assertEquals(listOf("https://luciferdonghua.org/anime/warriors-brisk-in-snow/"), SiteReader.seriesPages(JsoupDom, page, u, f.name))
    }

    /**
     * kubb.tv (an app's pages): its episodes say their number twice (words and title), its videos' pictures say their running
     * time, and a row's heading sits in a bar of its kinds' links.
     */
    @Test fun kubbPages() {
        val u = "https://www.kubb.tv/play/O3MkOSlztbO"
        val play = """<html><head><title>凡人修仙传-01-免费在线观看-酷播</title></head><body><div class="playlist-new"><app-list><div class="n-media"><div class="n-media-list">${
            (1..3).joinToString("") { n -> """<div><app-media-button><div class="media-btn pmb"><a class="media-button" title="0$n" href="/play/O3MkOSlztbO?id=e$n">0$n </a></div></app-media-button></div>""" }
        }</div></div></app-list></div></body></html>"""
        assertEquals(listOf(1, 2, 3), SiteReader.facts(JsoupDom, play, u).episodes.map { it.number })
        val home = """<html><body><div class="container news"><div class="header-news"><h3><a href="/game">游戏</a></h3><div><a class="sub-category" href="/list/game?tag=a"><span>电竞</span></a><a class="sub-category" href="/list/game"><span>更多</span></a></div></div>
            <div class="items">${(1..4).joinToString("") { n -> """<div class="item"><div class="poster"><a href="/watch?v=v$n"><img src="/p$n.jpg"><span>00:0$n:20</span></a></div><div class="title-box"><a href="/watch?v=v$n">Video $n</a></div></div>""" }}</div></div>
            <div class="vip"><a href="/vip-center/index?r=1"><img src="/v1.png"><span>4K</span></a><a href="/vip-center/index?r=2"><img src="/v2.png"><span>广告过滤</span></a><a href="/vip-center/index?r=3"><img src="/v3.png"><span>下载</span></a></div></body></html>"""
        val g = SiteReader.groups(JsoupDom, home, "https://www.kubb.tv/")
        assertEquals(listOf("游戏"), g.map { it.heading })
        assertEquals(listOf("Video 1", "Video 2", "Video 3", "Video 4"), g.single().cards.map { it.name })
    }

    /** cinezo.st: a film's page plays only its trailer (YouTube's, behind it); its Play button, no link, leads to /watch/movie/<id>. */
    @Test fun trailerNotTheFilm() {
        val u = "https://www.cinezo.st/movie/550"
        val page = """<html><head><title>Fight Club — Cinezo</title></head><body><h1>Fight Club</h1><iframe src="https://www.youtube.com/embed/dfeUzm6KF4g?autoplay=1&mute=1&controls=0"></iframe>
            <button class="btn"><svg></svg> Play</button><button>Read More</button></body></html>"""
        val f = SiteReader.facts(JsoupDom, page, u)
        assertNull(f.watch); assertTrue(f.plays)
        assertEquals("https://www.cinezo.st/watch/movie/550", SiteReader.watchGuesses(u).first())
        assertEquals(emptyList(), SiteReader.embedsOf(JsoupDom, page, u))
        assertEquals(listOf("https://player.cinezo.live/embed/movie/550"), SiteReader.embedsOf(JsoupDom, """<iframe src="https://player.cinezo.live/embed/movie/550"></iframe>""", "https://www.cinezo.st/watch/movie/550"))
        assertFalse(isVideoAddress("https://rr3---sn-abc.googlevideo.com/videoplayback/x.mp4"))
        // A page whose Play is a link: that link, no guessing.
        assertFalse(SiteReader.facts(JsoupDom, """<html><body><a href="/watch/movie/550">Play</a></body></html>""", u).plays)
    }

    /** cinezo.st: a title's cast (links to /person/<id>: picture, name, part), its "More Like This" row, and its player's subtitles named. */
    @Test fun castAndMoreLikeThis() {
        val u = "https://www.cinezo.st/movie/550"
        fun person(id: Int, n: String, r: String) = """<a href="/person/$id"><div><img src="https://image.tmdb.org/t/p/w185/$id.jpg" alt="$n"></div><div><p>$n</p><p>$r</p></div></a>"""
        fun film(id: Int, n: String) = """<div><a href="/movie/$id"><img src="https://image.tmdb.org/t/p/w342/$id.jpg" alt="$n"></a><h3>$n</h3></div>"""
        val page = """<html><body><h1>Fight Club</h1><a href="/person/7467">David Fincher</a>
            <section><h2><span>Cast</span></h2><div>${person(819, "Edward Norton", "Narrator")}${person(287, "Brad Pitt", "Tyler Durden")}</div></section>
            <section><h2><span>More Like This</span></h2><div>${film(187, "Sin City")}${film(641, "Requiem for a Dream")}${film(550, "Fight Club")}${film(9, "Polar")}</div></section></body></html>"""
        val f = SiteReader.facts(JsoupDom, page, u)
        assertEquals(listOf(Person("Edward Norton", "https://image.tmdb.org/t/p/w185/819.jpg", "Narrator"), Person("Brad Pitt", "https://image.tmdb.org/t/p/w185/287.jpg", "Tyler Durden")), f.cast)
        assertEquals(listOf("Sin City", "Requiem for a Dream", "Polar"), f.related.map { it.name })
        assertEquals("Czech 2", subtitleName("https://cache.vdrk.site/v1/vtt/movie/550/Czech2.vtt"))
        assertEquals("English", subtitleName("https://x.example/subs/English.srt?t=1"))
        assertTrue(isSubtitleAddress("https://cache.vdrk.site/v1/vtt/movie/550/Czech2.vtt"))
        assertFalse(isSubtitleAddress("https://cdn.example/thumbnails.vtt"))
        val said = subtitlesSaid(SUBS_SAID + encodePart("""[["English","https://cache.vdrk.site/v1/vtt/movie/550/e98a6a.vtt"],["","https://cache.vdrk.site/v1/vtt/movie/550/Czech2.vtt"],["x","https://cdn.example/thumbs.vtt"]]"""))
        assertEquals(listOf("English" to "https://cache.vdrk.site/v1/vtt/movie/550/e98a6a.vtt", "" to "https://cache.vdrk.site/v1/vtt/movie/550/Czech2.vtt"), said)
        val s = caughtStreams(listOf(Caught("https://cdn.example/x.m3u8", mapOf("Referer" to "https://player.cinezo.live/"), 0, u, said.take(1) + listOf("" to "https://x.example/English.vtt"))))
        assertEquals(listOf("English", "English"), s.subtitles.map { it.lang })
        assertEquals("https://player.cinezo.live/", s.subtitles.first().headers["Referer"])
    }

    /** A title keeps its card's name over its page's longer heading; a site made from TMDB's gives its ids, year and every season. */
    @Test fun namesIdsAndSeasons() {
        assertEquals("Fight Club", SiteReader.nameOf("Fight Club", "Watch Fight Club (1999) Online Free HD"))
        assertEquals("Warriors Brisk in Snow", SiteReader.nameOf("Warriors Brisk in Snow Episode 4", "Warriors Brisk in Snow"))
        assertEquals("Fight Club", SiteReader.nameOf("Fight Club", null))
        assertEquals("凡人修仙传", SiteReader.nameOf("", "凡人修仙传"))
        val data = """{\"seasons\":[{\"air_date\":\"2010-12-05\",\"episode_count\":300,\"season_number\":0},{\"episode_count\":10,\"id\":1,\"season_number\":1},{\"episode_count\":7,\"season_number\":2}],\"first_air_date\":\"2011-04-17\"}"""
        assertEquals(listOf(1 to 10, 2 to 7), SiteReader.tmdbSeasons(data))
        assertEquals("/watch/tv/1399?season=2&episode=5", SiteReader.seasonWay("/watch/tv/1399?season=1&episode=1")!!(2, 5))
        assertEquals("https://x.example/show/season/3/episode/4", SiteReader.seasonWay("https://x.example/show/season/1/episode/2")!!(3, 4))
        assertNull(SiteReader.seasonWay("https://x.example/show/ep-2"))
        val u = "https://www.cinezo.st/tv/1399"
        val page = """<html><head><script>self.push("$data")</script></head><body><h1>Game of Thrones</h1><img src="https://image.tmdb.org/t/p/w342/a.jpg">
            <a href="/watch/tv/1399?season=1&episode=1">Episode 1</a><a href="/watch/tv/1399?season=1&episode=2">Episode 2</a></body></html>"""
        val f = SiteReader.facts(JsoupDom, page, u)
        assertEquals(mapOf("tmdb" to "1399"), f.ids)
        assertEquals(2011, f.year)
        assertEquals(17, f.episodes.size)
        assertEquals(2 to 7, f.episodes.last().let { it.season to it.number })
        assertEquals(mapOf("imdb" to "tt0137523"), SiteReader.idsOf("<a href=\"https://www.imdb.com/title/tt0137523/\">IMDb</a>", "https://site.example/film/fight-club"))
    }

    /** Dailymotion: its players' addresses read, and its master list given as its qualities, H.264 only, each with its sound. */
    @Test fun dailymotionQualities() {
        assertEquals("k1gG5401iIutmONNCMO", Dailymotion.idOf("https://geo.dailymotion.com/player/x1h6z6.html?video=k1gG5401iIutmONNCMO&scaleMode=fit"))
        assertEquals("x8abc12", Dailymotion.idOf("https://www.dailymotion.com/embed/video/x8abc12"))
        assertEquals("x8abc12", Dailymotion.idOf("https://dai.ly/x8abc12"))
        assertEquals(null, Dailymotion.idOf("https://ok.ru/videoembed/123?video=9"))
        val master = """#EXTM3U
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="0_aac_q1",NAME="(original)",AUTOSELECT=YES,DEFAULT=YES,URI="https://vod3.cf.dmcdn.net/a/aac_q1/manifest.m3u8"
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="0_aac_q2",NAME="(original)",AUTOSELECT=YES,DEFAULT=YES,URI="https://vod3.cf.dmcdn.net/a/aac_q2/manifest.m3u8"
#EXT-X-STREAM-INF:BANDWIDTH=6221600,CODECS="mp4a.40.2,avc1.640028",RESOLUTION=1920x816,NAME="1080",SUBTITLES="subtitles",AUDIO="0_aac_q2"
https://vod3.cf.dmcdn.net/v/h264_fhd/manifest.m3u8#cell=cf3
#EXT-X-STREAM-INF:BANDWIDTH=460560,CODECS="mp4a.40.2,avc1.42001e",RESOLUTION=512x216,NAME="380",SUBTITLES="subtitles",AUDIO="0_aac_q1"
https://vod3.cf.dmcdn.net/v/h264_sd/manifest.m3u8#cell=cf3
#EXT-X-STREAM-INF:BANDWIDTH=11303920,CODECS="mp4a.40.2,av01.0.12H.08",RESOLUTION=3840x1632,NAME="2160",SUBTITLES="subtitles",AUDIO="0_aac_q2"
https://vod3.cf.dmcdn.net/v/av1_uhd/manifest.m3u8#cell=cf3
"""
        val like = Stream("Dailymotion", "https://cdndirector.dailymotion.com/cdn/manifest/video/x.m3u8", 0, "M3U8", emptyMap(), false)
        val q = Dailymotion.qualities(master, like)
        assertEquals(listOf(1080, 380), q.map { it.quality })
        assertEquals(listOf("https://vod3.cf.dmcdn.net/a/aac_q2/manifest.m3u8"), q[0].audio.map { it.url })
        assertEquals(listOf("https://vod3.cf.dmcdn.net/a/aac_q1/manifest.m3u8"), q[1].audio.map { it.url })
        assertTrue(Dailymotion.guarded(like.url))
    }

    /** vegaplay.im: its lists are queries on its front page (/?tag=netflix), and a few tiles lead to some of them. */
    @Test fun listsByQuery() {
        assertEquals("?tag" to 1, SiteReader.shape("https://vegaplay.im/?tag=netflix"))
        assertEquals("?p" to 1, SiteReader.shape("https://blog.example/?p=12"))
        assertEquals("watch" to 2, SiteReader.shape("https://vegaplay.im/watch/tt27988879"))
        val page = """<html><body><header><nav><a href="/?cat=latest">Latest</a><a href="/?tag=netflix">Netflix <span>278</span></a><a href="/?industry=korean">Korean (63)</a></nav></header></body></html>"""
        assertEquals(listOf("Latest", "Netflix", "Korean"), SiteReader.menuPages(JsoupDom, page, "https://vegaplay.im/").map { it.first })
    }
}
