package com.streamlah

import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** A website by its address: its address as typed, its pages read (rows, search, a title's episodes), the shield, and a video caught as its page asks for it. */
class WebsitesTest {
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
        assertEquals("AsianDrama", kind("Watch Korean Drama online free"))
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
}
