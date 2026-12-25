package com.streamlah

import kotlinx.coroutines.runBlocking
import kotlin.test.*

/**
 * A website of comics (people added webtoons.com and got nothing): found to be Manga's, its titles' chapters all of them
 * though its page shows ten at a time, each chapter's pictures read in the reader and asked for as from that chapter's page.
 */
class WebsiteComicsTest {
    private val o = "https://comics.example"

    private fun site(pages: Map<String, String>, kind: String? = MangaParts.KIND): Pair<WebsiteShelf, MutableList<Pair<String, Map<String, String>>>> {
        val asked = mutableListOf<Pair<String, Map<String, String>>>()
        val net = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                asked += url to headers
                return pages[url]?.let { Answer(200, it.encodeToByteArray()) } ?: Answer(404, ByteArray(0))
            }
        }
        val s = MediaServer("site-c", ServerKind.Website, "comics.example", "$o/en/", site = SiteMap(works = true, kind = kind))
        return WebsiteShelf(net, s, JsoupDom) { Streams(emptyList(), emptyList()) } to asked
    }

    /** A chapter's page as webtoons.com's viewer has it: its pictures one after another, its list of all chapters beside them. */
    private fun chapterPage(n: Int, of: Int) = """<html><head><title>Doom Breaker - Episode $n</title></head><body>
        <header><img src="/static/logo.png"><a href="/en/"><img src="/static/home.png"></a></header>
        <div class="episode_lst"><ul>${(1..of).joinToString("") { """<li><a href="$o/en/action/doom/episode-$it/viewer?title_no=1&episode_no=$it"><img src="/thumb/$it.jpg"><span class="subj">Episode $it</span></a></li>""" }}</ul></div>
        <div class="viewer_img _img_viewer_area" id="_imageList">${(1..7).joinToString("") { """<img src="https://pics.example/ep$n/$it.jpg?type=q90" class="_images" data-url="https://pics.example/ep$n/$it.jpg?type=q90">""" }}</div>
        </body></html>"""

    /** A title's page: its newest chapters ten at a time ("Read" for its first, a link to the list from its first, its pages). */
    private val titlePage = """<html><head><meta property="og:title" content="Doom Breaker"><meta property="og:image" content="/poster.jpg">
        <meta property="og:description" content="Zephyr is the last human fighting evil."></head><body>
        <a class="first" href="$o/en/action/doom/episode-1/viewer?title_no=1&episode_no=1"><span class="subj">Read</span> Episode 1</a>
        <a class="sort_by" href="$o/en/action/doom/list?title_no=1&sort=oldest">From Ep.1</a>
        <ul id="_listUl" class="detail_list">${(12 downTo 10).joinToString("") { """<li class="_episodeItem"><a href="$o/en/action/doom/episode-$it/viewer?title_no=1&episode_no=$it"><span class="thmb"><img src="/thumb/$it.jpg" alt="Episode $it"></span><span class="subj"><span>${if (it == 12) "(S2) Episode 12 - The End" else "(S2) Episode $it"}</span></span><span class="tx">#$it</span></a></li>""" }}</ul>
        <div class="paginate"><a href="/en/action/doom/list?title_no=1&page=1">1</a><a href="/en/action/doom/list?title_no=1&page=2">2</a></div>
        </body></html>"""

    @Test fun aComicsSiteIsMangas() {
        fun kind(title: String) = SiteReader.kindOf(JsoupDom, "<html><head><title>$title</title></head></html>", "https://site.example/")
        assertEquals(MangaParts.KIND, kind("WEBTOON - Read Comics, Manga & Manhwa"))
        assertEquals(MangaParts.KIND, kind("Baca Komik Manhwa Bahasa Indonesia"))
        assertEquals(MangaParts.KIND, kind("漫画在线阅读"))
        // A site to watch on that also names manga isn't.
        assertNotEquals(MangaParts.KIND, kind("Watch anime online and read manga"))
        assertNotEquals(MangaParts.KIND, kind("Comic book movies free"))
        // Its source is Manga's alone, its titles read.
        val m = SiteMap(kind = MangaParts.KIND)
        assertEquals(listOf(MangaParts.KIND), m.types); assertEquals(MangaParts.KIND, m.typeOf(true)); assertEquals(MangaParts.KIND, m.typeOf(false))
        val source = Source("Webtoons", SERVER_PLUGIN, types = m.types, server = "s1")
        assertEquals(setOf(Media.Manga), source.mediaCan()); assertEquals(setOf(Media.Manga), source.mediaDefault()); assertFalse(source.shorts)
        // Another website stays among the videos.
        assertFalse(Media.Manga in Source("Films", SERVER_PLUGIN, types = SiteMap().types, server = "s2").mediaCan())
    }

    @Test fun aChaptersPictures() {
        val base = "$o/en/action/doom/episode-3/viewer?title_no=1&episode_no=3"
        // webtoons.com's: its seven, not the chapters' pictures in its list (links to other pages), nor its header's logo.
        assertEquals((1..7).map { "https://pics.example/ep3/$it.jpg?type=q90" }, SiteReader.chapterPictures(JsoupDom, chapterPage(3, 20), base))
        // A WordPress theme's reader (Madara): each in a box of its own, put in as they are scrolled to (data-src).
        val madara = """<html><body><div class="site-header"><img src="/logo.png"></div><div class="reading-content">${(1..6).joinToString("") { """<div class="page-break no-gaps"><img id="image-$it" data-src=" https://cdn.example/manga/c1/$it.webp" src="/wp-content/themes/madara/images/dflazy.jpg" class="wp-manga-chapter-img lazyload"></div>""" }}</div>
            <div class="related"><a href="/manga/other/"><img src="/covers/o1.jpg"></a><a href="/manga/other2/"><img src="/covers/o2.jpg"></a><a href="/manga/other3/"><img src="/covers/o3.jpg"></a><a href="/manga/other4/"><img src="/covers/o4.jpg"></a><a href="/manga/other5/"><img src="/covers/o5.jpg"></a></div></body></html>"""
        assertEquals((1..6).map { "https://cdn.example/manga/c1/$it.webp" }, SiteReader.chapterPictures(JsoupDom, madara, "https://madara.example/manga/a/chapter-1/"))
        // MangaThemesia's: given to its script.
        val ts = """<html><body><div id="readerarea"></div><script>ts_reader.run({"prevUrl":"","nextUrl":"https:\/\/ts.example\/b-chapter-2\/","mode":"full","sources":[{"source":"Server 1","images":["https:\/\/ts.example\/wp-content\/uploads\/1.jpg","https:\/\/ts.example\/wp-content\/uploads\/2.jpg","https:\/\/ts.example\/wp-content\/uploads\/3.jpg"]}]});</script></body></html>"""
        assertEquals((1..3).map { "https://ts.example/wp-content/uploads/$it.jpg" }, SiteReader.chapterPictures(JsoupDom, ts, "https://ts.example/b-chapter-1/"))
        // A title's page, its chapters' pictures in their links, and a page of covers: no chapter.
        assertEquals(emptyList(), SiteReader.chapterPictures(JsoupDom, titlePage, "$o/en/action/doom/list?title_no=1"))
        assertEquals(emptyList(), SiteReader.chapterPictures(JsoupDom, madara.substringAfter("</div></div>").let { "<html><body>$it" }, "https://madara.example/"))
    }

    /** All its chapters, as the first chapter's page lists them, by number, the title page's names kept; and each chapter's pictures asked for as from it. */
    @Test fun allChaptersAndTheirPages() = runBlocking<Unit> {
        val list = "$o/en/action/doom/list?title_no=1"
        val (shelf, asked) = site(mapOf(
            list to titlePage,
            
            "$o/en/action/doom/episode-1/viewer?title_no=1&episode_no=1" to chapterPage(1, 12),
        ))
        val d = shelf.details(Title("Doom Breaker", list, "server/comics.example", "$o/poster.jpg", null, MangaParts.KIND))
        assertEquals(MangaParts.KIND, d.title.type); assertEquals("Doom Breaker", d.title.name)
        assertEquals((1..12).toList(), d.episodes.map { it.number })
        assertEquals("$o/en/action/doom/episode-1/viewer?title_no=1&episode_no=1", d.episodes.first().data)
        // "Read" is a button's word, "Episode 1" its number again: Chapter 1. Its own name kept where it has one.
        assertEquals("Chapter 1", d.episodes.first().label); assertEquals("Chapter 12: (S2) The End", d.episodes.last().label)
        assertNull(d.movieData); assertEquals("Zephyr is the last human fighting evil.", d.plot)
        // The list's next pages weren't needed: its first chapter's page had them all.
        assertTrue(asked.none { "page=2" in it.first })
    }

    @Test fun chapterPagesAskedFromTheChapter() = runBlocking<Unit> {
        val ch = "$o/en/action/doom/episode-3/viewer?title_no=1&episode_no=3"
        val (shelf, _) = site(mapOf(ch to chapterPage(3, 5)))
        val pages = shelf.chapterPages(ch)
        assertEquals((0..6).toList(), pages.map { it.index })
        assertEquals("https://pics.example/ep3/1.jpg?type=q90", pages.first().url)
        assertEquals("""{"Referer":"$ch"}""", pages.first().image)
        // None on it: said so.
        val (empty, _) = site(mapOf(ch to "<html><body>${"x".repeat(300)}</body></html>"))
        assertFailsWith<ServerError> { empty.chapterPages(ch) }
    }

    /** Its chapter list's next pages, read until one brings none new, where no chapter's page lists them all. */
    @Test fun chaptersOverTheListsPages() = runBlocking<Unit> {
        val list = "$o/en/action/doom/list?title_no=1"
        fun page(range: IntProgression, next: Int?) = """<html><head><meta property="og:title" content="Doom"></head><body><ul class="chapter-list">${range.joinToString("") { """<li><a href="$o/doom/chapter-$it/">Chapter $it</a></li>""" }}</ul>""" +
            (next?.let { """<div class="pagination"><a class="next" href="$list&page=$it">Next</a></div>""" } ?: "") + "</body></html>"
        val (shelf, _) = site(mapOf(list to page(30 downTo 21, 2), "$list&page=2" to page(20 downTo 11, 3), "$list&page=3" to page(10 downTo 1, null),
            "$o/doom/chapter-21/" to "<html><body>${"x".repeat(300)}</body></html>"))
        val d = shelf.details(Title("Doom", list, "server/comics.example", null, null, MangaParts.KIND))
        assertEquals((1..30).toList(), d.episodes.map { it.number })
        assertEquals("Chapter 30", d.episodes.last().label)
    }

    /** Looked at as it is added: a site whose chapter's page is its pictures is Manga's, whatever it calls itself; a video site's episode with a gallery of its stills beside its player isn't. */
    @Test fun lookedAtAsItIsAdded() = runBlocking<Unit> {
        fun home(kind: String) = """<html><head><title>Daily stories</title></head><body><h2>Latest</h2><div class="grid">${(1..8).joinToString("") { """<div class="item"><a href="https://$kind.example/series/s$it/"><img src="/c/$it.jpg"><h3>Story number $it</h3></a></div>""" }}</div></body></html>"""
        fun title(kind: String, n: Int) = """<html><head><meta property="og:title" content="Story number $n"></head><body><ul class="episodes">${(1..3).joinToString("") { """<li><a href="https://$kind.example/series/s$n/chapter-$it/">Chapter $it</a></li>""" }}</ul></body></html>"""
        val stills = (1..6).joinToString("") { """<div class="shot"><img src="https://img.example/still$it.jpg"></div>""" }
        fun pagesOf(kind: String, chapter: String) = (mapOf("https://$kind.example/" to home(kind)) + (1..8).associate { "https://$kind.example/series/s$it/" to title(kind, it) } +
            (1..8).flatMap { n -> (1..3).map { "https://$kind.example/series/s$n/chapter-$it/" to chapter } })
        suspend fun look(pages: Map<String, String>, address: String): SiteMap {
            val net = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)) {
                override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = pages[url]?.let { Answer(200, it.encodeToByteArray()) } ?: Answer(404, ByteArray(0))
                override suspend fun runPage(o: kotlinx.serialization.json.JsonObject) = null
            }
            val said = HashMap<SiteStep, StepSaid>()
            return lookAtSite(net, JsoupDom, address, { emptyList() }) { step, s -> said[step] = s }.also { if (it.kind == MangaParts.KIND) assertEquals(tr("Comics: {1} pages in a chapter", 6), said[SiteStep.Video]?.note) }
        }
        val comics = look(pagesOf("comics", "<html><body><div class=\"reader\">$stills</div></body></html>"), "https://comics.example/")
        assertEquals(MangaParts.KIND, comics.kind); assertTrue(comics.works)
        val films = look(pagesOf("films", """<html><body><iframe src="https://player.example/embed/abc"></iframe><div class="gallery">$stills</div></body></html>"""), "https://films.example/")
        assertNotEquals(MangaParts.KIND, films.kind); assertTrue(films.works)
    }

    /** Its search under the path it was added at (webtoons.com's /en/search?keyword=), before the site's root. */
    @Test fun searchUnderItsLanguage() {
        val places = SiteReader.searchPlaces("https://www.webtoons.com/en/")
        assertEquals("https://www.webtoons.com/en/search?keyword={q}", places.first { "keyword" in it })
        assertTrue(places.indexOf("https://www.webtoons.com/en/search?keyword={q}") < places.indexOf("https://www.webtoons.com/search?keyword={q}"))
        // A site added at its root, or at a path that isn't a language's: its root's alone.
        assertEquals(SiteReader.searchGuesses.map { "https://films.example$it" }, SiteReader.searchPlaces("https://films.example/"))
        assertEquals(SiteReader.searchGuesses.map { "https://films.example$it" }, SiteReader.searchPlaces("https://films.example/movies/"))
        assertEquals("https://www.webtoons.com/zh-hant/?s={q}", SiteReader.searchPlaces("https://www.webtoons.com/zh-hant/").first())
    }

    /** webtoons.com's Home: a card's name not all of its link's words (its link's class says "title"), its rows named by their section's heading deep above them. */
    @Test fun cardsAndRowsOfDeepCarousels() {
        val home = """<html><body><main><section class="main_section"><div class="section_header"><h2 class="section_title">Trending &amp; Popular Series</h2>
            <a href="$o/en/ranking/trending" class="button_view_all"><span class="blind">Trending</span> View all</a></div>
            <div class="carousel_wrap"><div class="flicking-viewport"><div class="flicking-camera"><div class="_panel"><ul class="webtoon_list">${(1..5).joinToString("") { """
            <li><a href="$o/en/fantasy/t$it/list?title_no=$it" class="link _popular_title_a"><div class="image_wrap"><img src="/p/$it.jpg" alt="T$it"></div>
            <div class="ranking_text"><strong class="ranking_number_$it"><span class="blind">"$it"</span></strong></div><div class="info_text"><strong class="title">Title $it</strong><div class="genre">Fantasy</div></div></a></li>""" }}
            </ul></div><div class="_panel"><ul class="webtoon_list">${(6..10).joinToString("") { """
            <li><a href="$o/en/fantasy/t$it/list?title_no=$it" class="link _popular_title_a"><div class="image_wrap"><img src="/p/$it.jpg" alt="T$it"></div><div class="info_text"><strong class="title">Title $it</strong></div></a></li>""" }}
            </ul></div></div></div></div></section></main></body></html>"""
        val groups = SiteReader.groups(JsoupDom, home, "$o/en/")
        assertEquals(2, groups.size)
        assertEquals(listOf("Title 1", "Title 2", "Title 3", "Title 4", "Title 5"), groups[0].cards.map { it.name })
        groups.forEach { g -> assertEquals("Trending & Popular Series", g.heading); assertEquals("$o/en/ranking/trending", g.more) }
    }
}
