package com.streamlah

import kotlinx.coroutines.runBlocking
import kotlin.test.*

/**
 * Atsumaru (atsu.moe), added as a website (Discord: its titles showed only some chapters, as its page has "Show all chapters",
 * and it was looked at as a site of videos): read through its own API, every chapter of a title, each group's, and their pages;
 * looked at as comics from the start.
 */
class AtsuSiteTest {
    private val o = "https://atsu.moe"

    private fun item(id: String, name: String, medium: String = "Comic") =
        """{"id":"$id","title":"$name","image":"posters/$id.jpg","mediumImage":"posters/$id-w360.avif","type":"Manhwa","medium":"$medium","mbRating":8.61466}"""
    private fun chapter(id: String, n: String, by: String, at: Long = 1797570899524) =
        """{"id":"$id","scanlationMangaId":"$by","title":"Chapter $n","number":$n,"createdAt":$at,"index":0,"pageCount":3,"progress":null}"""

    /** As atsu.moe answers: its lists, its search, a title's page (only some chapters, "hasMoreChapters"), all its chapters, a chapter's pages. */
    private val answers: Map<String, String> = mapOf(
        "$o/" to """<html><head><title>Atsumaru</title><meta name="description" content="Read, track and download thousands of Manga, Manhwa and Manhua series all Ad-Free on Atsumaru"></head><body><div id="root"></div></body></html>""",
        "$o/api/home2/hotUpdates?offset=0&limit=30" to """{"items":[${item("oZOG5", "Solo Leveling")},${item("nv1", "Solo Leveling", "Novel")}]}""",
        "$o/api/home2/popular?offset=0&limit=30&timeframe=weekly" to """{"items":[${(1..30).joinToString(",") { item("p$it", "Popular $it") }}]}""",
        "$o/api/home2/popular?offset=30&limit=30&timeframe=weekly" to """{"items":[${item("p31", "Popular 31")}]}""",
        "$o/api/rs/search/series?q=Solo" to """{"items":[${item("oZOG5", "Solo Leveling")},${item("nv1", "Solo Leveling", "Novel")}]}""",
        "$o/api/manga/page?id=oZOG5" to """{"mangaPage":{"id":"oZOG5","title":"Solo Leveling","englishTitle":null,"synopsis":"Hunters.","status":"Completed","released":1514764800000,
            "poster":{"image":"posters/big.jpg","mediumImage":"posters/big-w360.avif"},"banner":{"url":"banners/oZOG5.jpg"},"anilistId":"105398","malId":"121496",
            "genres":[{"name":"Action"}],"tags":[{"name":"Dungeons","isSpoiler":false},{"name":"The ending","isSpoiler":true}],"authors":[{"name":"Chu-Gong","type":"Author"},{"name":"DUBU","type":"Artist"}],
            "scanlators":[{"id":"alpha","name":"Alpha"},{"id":"colter","name":"Colter"}],
            "hasMoreChapters":true,"chapters":[${chapter("c3", "3", "alpha")}],"similarManga":[${item("x1", "Other")}]}}""",
        "$o/api/manga/allChapters?mangaId=oZOG5" to """{"chapters":[${chapter("c3", "3", "alpha").replace("\"Chapter 3\"", "\"Chapter 3: The End\"")},${chapter("c2b", "2.5", "alpha")},${chapter("c2", "2", "alpha")},${chapter("k2", "2", "colter")},${chapter("c1", "1", "alpha", 1792786771345)}]}""",
        "$o/api/read/chapter?mangaId=oZOG5&chapterId=c3" to """{"readChapter":{"id":"c3","pages":[{"image":"/static/pages/alpha/c3/b.avif","number":1},{"image":"/static/pages/alpha/c3/a.avif","number":0},{"image":"/static/pages/alpha/c3/c.avif","number":2}]}}""",
    )

    private fun net(pages: Map<String, String>, asked: MutableList<String> = mutableListOf()) = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)) {
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            asked += url
            return pages[url]?.let { Answer(200, it.encodeToByteArray()) } ?: Answer(404, ByteArray(0))
        }
        override suspend fun runPage(o: kotlinx.serialization.json.JsonObject) = null
    }

    private fun shelf() = AtsuShelf(net(answers), MediaServer("site-a", ServerKind.Website, "atsu.moe", "$o/", site = SiteMap(works = true, kind = MangaParts.KIND, api = AtsuSite.API, rows = AtsuSite.rows("$o/"))))

    /** All its chapters, not only its page's few: first to last, 2.5 named so, each group's where two put a chapter up. */
    @Test fun allChapters() = runBlocking<Unit> {
        val d = shelf().details(Title("Solo Leveling", "$o/manga/oZOG5", "x"))
        assertEquals(listOf(tr("Chapter {1}", "1"), tr("Chapter {1}", "2"), tr("Chapter {1}", "2"), tr("Chapter {1}", "2.5"), tr("Chapter {1}: {2}", "3", "The End")), d.episodes.map { it.name })
        assertEquals(listOf(1, 2, 2, null, 3), d.episodes.map { it.number })
        // The group of most chapters first where two have one.
        assertEquals(listOf("Alpha", "Alpha", "Colter", "Alpha", "Alpha"), d.episodes.map { it.dub })
        assertEquals("$o/read/oZOG5/c1", d.episodes.first().data); assertEquals(1792786771345, d.episodes.first().date)
        assertEquals(MangaParts.KIND, d.title.type); assertEquals(2018, d.title.year)
        assertEquals("https://cdn.atsu.moe/static/posters/big-w360.avif", d.title.poster)
        assertEquals("https://cdn.atsu.moe/static/banners/oZOG5.jpg", d.background)
        assertEquals(listOf("Action", "Dungeons"), d.tags); assertEquals("Completed", d.status)
        assertEquals(listOf("Chu-Gong" to tr("Story"), "DUBU" to tr("Art")), d.cast.map { it.name to it.role })
        assertEquals("105398", d.ids["anilist"]); assertEquals("121496", d.ids["mal"])
        assertEquals(listOf("Other"), d.related.map { it.name })
    }

    /** A chapter's pictures in their order, from its pictures' server. */
    @Test fun chapterPages() = runBlocking<Unit> {
        val pages = shelf().chapterPages("$o/read/oZOG5/c3")
        assertEquals(listOf("a", "b", "c").map { "https://cdn.atsu.moe/static/pages/alpha/c3/$it.avif" }, pages.map { it.url })
    }

    /** Its lists as rows, a page at a time; its search; its novels left out (read elsewhere). */
    @Test fun rowsAndSearch() = runBlocking<Unit> {
        val s = shelf()
        val rows = s.rows()
        assertEquals(listOf("Hot Updates", "Popular"), rows.map { it.name })
        assertEquals(listOf("Solo Leveling"), rows.first().items.map { it.name })
        assertEquals("https://cdn.atsu.moe/static/posters/oZOG5-w360.avif", rows.first().items.first().poster)
        assertEquals(8.6, rows.first().items.first().score)
        val popular = rows[1].section!!
        assertEquals(30, s.page(popular, 1).items.size); assertTrue(s.page(popular, 1).more)
        assertEquals(listOf("Popular 31"), s.page(popular, 2).items.map { it.name }); assertFalse(s.page(popular, 2).more)
        assertEquals(listOf("$o/manga/oZOG5"), s.search("Solo").map { it.url })
    }

    /** Added by its address: comics from the start (so its steps say chapters and pages), its search, rows, all chapters and pages found. */
    @Test fun lookedAtAsComics() = runBlocking<Unit> {
        val said = HashMap<SiteStep, StepSaid>(); var comics = false; var comicsFirst = false
        val map = lookAtSite(net(answers), JsoupDom, "$o/", { fail("a comics site's page isn't caught for a video") }, { comics = true; comicsFirst = said[SiteStep.Episodes] == null }) { step, s -> said[step] = s }
        assertTrue(comics); assertTrue(comicsFirst)
        assertEquals(AtsuSite.API, map.api); assertEquals(MangaParts.KIND, map.kind); assertTrue(map.works)
        assertEquals(StepState.Done, said[SiteStep.Search]?.state)
        assertEquals(tr("{1} on a title's page", 5), said[SiteStep.Episodes]?.note)
        assertEquals(tr("Comics: {1} pages in a chapter", 3), said[SiteStep.Video]?.note)
        // Kept so in a link that shares websites.
        assertEquals(AtsuSite.API, map.taken().api)
    }

    /** Any site that says it is of comics, whose chapter's pictures its scripts put in: never caught for a video, and said so. */
    @Test fun comicsSiteNeverCaughtForVideo() = runBlocking<Unit> {
        val c = "https://comics.example"
        val home = """<html><head><title>Read manga online</title></head><body><h2>Latest</h2><div class="grid">${(1..8).joinToString("") { """<div class="item"><a href="$c/series/s$it/"><img src="/c/$it.jpg"><h3>Story number $it</h3></a></div>""" }}</div></body></html>"""
        val title = { n: Int -> """<html><head><meta property="og:title" content="Story number $n"></head><body><ul class="chapters">${(1..3).joinToString("") { """<li><a href="$c/series/s$n/chapter-$it/">Chapter $it</a></li>""" }}</ul></body></html>""" }
        val pages = mapOf("$c/" to home) + (1..8).associate { "$c/series/s$it/" to title(it) } + (1..8).flatMap { n -> (1..3).map { "$c/series/s$n/chapter-$it/" to "<html><body><div id=\"reader\"></div><script src=\"/r.js\"></script></body></html>" } }
        val said = HashMap<SiteStep, StepSaid>(); var comics = false
        val map = lookAtSite(net(pages), JsoupDom, "$c/", { fail("a comics site's page isn't caught for a video") }, { comics = true }) { step, s -> said[step] = s }
        assertTrue(comics); assertEquals(MangaParts.KIND, map.kind); assertTrue(map.works)
        assertEquals(tr("No pages were found in this chapter"), said[SiteStep.Video]?.note)
    }
}
