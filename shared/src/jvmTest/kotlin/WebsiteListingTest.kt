package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** A website's service or person opened from a row: its title's page gives way to a page of its titles. */
@OptIn(ExperimentalTestApi::class)
class WebsiteListingTest {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    @Test fun serviceOpensAsList() = runComposeUiTest {
        val cards = (1..8).joinToString("") { """<a href="/movie/$it"><img src="https://image.tmdb.org/t/p/w500/$it.jpg"><h3>Film $it</h3></a>""" }
        val page = """<html><head><title>Netflix - Films</title></head><body><nav><a href="/">Home</a></nav><h1>Netflix</h1><h2>Movies on Netflix</h2><div class="grid">$cards</div></body></html>"""
        val frame = """<html><head><title>Netflix — Films</title><script>self.__next_f=[]</script></head><body><nav><a href="/">Home</a></nav><div id="root"></div>${" ".repeat(400)}</body></html>"""
        val dir = File("/tmp/website-listing-test").apply { deleteRecursively(); mkdirs() }
        val net = object : Platform by DesktopPlatform(dir, File("/tmp/none"), scope) {
            // Asked plainly, its frame only (cinezo.st's): its titles come in a browser out of sight.
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) =
                if ("films.example" in url) Answer(200, frame.encodeToByteArray()) else Answer(404, ByteArray(0))
            override suspend fun runPage(o: kotlinx.serialization.json.JsonObject) = kotlinx.serialization.json.buildJsonObject { put("html", kotlinx.serialization.json.JsonPrimitive(page)) }
        }
        val store = Store(net, scope); val nav = Nav()
        val s = MediaServer("site-c", ServerKind.Website, "films.example", "https://films.example/", site = SiteMap(works = true))
        runBlocking { store.start().join(); store.keepServer(s, null); delay(300) }
        val netflix = Title("Netflix", "https://films.example/platform/netflix", s.sourceId, "https://image.tmdb.org/t/p/original/logo.png")
        nav.push(Screen.DetailsOf(netflix))
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(960.dp, 540.dp)) {
            when (val top = nav.stack.lastOrNull()) { is Screen.DetailsOf -> DetailsScreen(top, nav); is Screen.Listing -> ListingScreen(top, nav); else -> {} }
        } } }
        waitUntil(timeoutMillis = 20_000) { nav.stack.lastOrNull() is Screen.Listing }
        val l = nav.stack.single() as Screen.Listing
        assertEquals("Netflix", l.name); assertEquals("films", l.from)
        assertEquals((1..8).map { "https://films.example/movie/$it" }, l.pager.items.map { it.url })
        waitForIdle()
        onAllNodesWithText("Film 1").fetchSemanticsNodes().isNotEmpty().let { assertTrue(it) }
    }
}
