package com.streamlah

import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** A website's search over its pages (a Discord user: only the first page of a site's results came). */
class WebsiteSearchPagesTest {
    private fun card(n: Int) = """<a href="/movie/$n"><img src="https://img.example/$n.jpg"><h3>Dragon $n</h3></a>"""
    private fun page(from: Int, next: String?) = """<html><body><h1>Results</h1><div class="grid">${(from until from + 10).joinToString("") { card(it) }}</div>""" +
        (next?.let { """<div class="pagination"><a class="next" href="$it">Next</a></div>""" } ?: "") + "</body></html>"

    private fun site(pages: Map<String, String>): Pair<WebsiteShelf, MutableList<String>> {
        val asked = mutableListOf<String>()
        val net = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                asked += url
                return pages[url]?.let { Answer(200, it.encodeToByteArray()) } ?: Answer(404, ByteArray(0))
            }
        }
        val s = MediaServer("site-p", ServerKind.Website, "films.example", "https://films.example/", site = SiteMap(works = true, search = "https://films.example/?s={q}"))
        return WebsiteShelf(net, s, JsoupDom) { Streams(emptyList(), emptyList()) } to asked
    }

    /** Its next pages by its Next link, each bringing its own titles, until the last has none. */
    @Test fun resultsGoOnByNext() = runBlocking<Unit> {
        val (shelf, _) = site(mapOf(
            "https://films.example/?s=dragon" to page(1, "/page/2/?s=dragon"),
            "https://films.example/page/2/?s=dragon" to page(11, "/page/3/?s=dragon"),
            "https://films.example/page/3/?s=dragon" to page(21, null),
        ))
        val first = shelf.searchPage("dragon", 1)
        assertEquals((1..10).map { "https://films.example/movie/$it" }, first.items.map { it.url }); assertTrue(first.more)
        assertEquals((11..20).map { "https://films.example/movie/$it" }, shelf.searchPage("dragon", 2).items.map { it.url })
        assertEquals((21..30).map { "https://films.example/movie/$it" }, shelf.searchPage("dragon", 3).items.map { it.url })
        assertTrue(shelf.searchPage("dragon", 4).items.isEmpty())
        // The search as before: its first page.
        assertEquals(10, shelf.search("dragon").size)
    }

    /** A site that gives its first page whatever page is asked has no more; nor a search whose page had nothing of what was looked for. */
    @Test fun noMoreWhereNone() = runBlocking<Unit> {
        val same = page(1, null)
        val (shelf, _) = site(mapOf("https://films.example/?s=dragon" to same, "https://films.example/page/2/?s=dragon" to same, "https://films.example/?s=dragon&page=2" to same))
        assertTrue(shelf.searchPage("dragon", 2).items.isEmpty())
        val (other, _) = site(mapOf("https://films.example/?s=cat" to page(1, "/page/2/?s=cat")))
        assertFalse(other.searchPage("cat", 1).more)
    }
}
