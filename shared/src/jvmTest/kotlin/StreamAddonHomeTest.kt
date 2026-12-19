package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * A Stremio add-on with streams alone (PlavioHD, Pengu) is a source on Home, as a user found them missing there (Discord, HOME
 * SOURCES): it browses Cinemeta's films and series, its titles open and play as its own; searched once, not once each.
 */
class StreamAddonHomeTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun streams(id: String, name: String) = """{"id":"$id","name":"$name","version":"1","resources":["stream"],"types":["movie","series"],"idPrefixes":["tt"],"catalogs":[]}"""
    /** What was fetched, written from the engine's own threads at once (searches go together): kept whole. */
    private fun newAsked(): MutableList<String> = java.util.Collections.synchronizedList(ArrayList())
    private fun platform(asked: MutableList<String>): Platform {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        return object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String { asked += url; return when {
                url.endsWith("manifest.json") && "plavio" in url -> streams("plavio", "PlavioHD")
                url.endsWith("manifest.json") && "pengu" in url -> streams("pengu", "Pengu")
                url.endsWith("manifest.json") && "hdhub" in url -> """{"id":"hdhub","name":"HdHub","version":"1","resources":["stream","catalog"],"types":["movie","series","HdHub"],"idPrefixes":["tt"],"catalogs":[{"type":"HdHub","id":"hdhub-featured-movies","name":"Featured Movies","extraSupported":["search"]},{"type":"HdHub","id":"hdhub-popular-series","name":"Popular Series"}]}"""
                url.endsWith("manifest.json") && "subs" in url -> """{"id":"subs","name":"Subs","version":"1","resources":["subtitles"],"types":["movie"],"catalogs":[]}"""
                url.startsWith("$CINEMETA/catalog/") -> { val row = url.removePrefix("$CINEMETA/catalog/").substringBefore(".json")
                    """{"metas":[{"id":"tt${row.hashCode() and 0xffff}","type":"${row.substringBefore('/')}","name":"$row"}]}""" }
                else -> "{}"
            } }
        }
    }
    @Test fun browses() {
        val asked = newAsked(); val s = Store(platform(asked), scope)
        runBlocking { s.start().join(); for (a in listOf("https://plavio.x", "https://pengu.x", "https://subs.x")) assertTrue(s.addAddon(a).await()) }
        // Each on Home; one with subtitles alone isn't.
        assertEquals(listOf("PlavioHD", "Pengu"), s.homeSources.map { it.name })
        val p = s.homeSources[0]; assertEquals(listOf("Movie", "TvSeries"), p.types)
        s.choose(p); runBlocking { while (s.homeLoading || s.rows.isEmpty()) delay(10) }
        assertEquals(listOf("Popular", "Popular · Series", "Featured", "Featured · Series"), s.rows.map { it.name })
        assertEquals("stremio/PlavioHD", s.rows[0].items.single().source)
        assertTrue(asked.any { it == "$CINEMETA/catalog/movie/top.json" }); assertTrue(asked.none { it.startsWith("https://plavio.x/catalog") })
        // A next page from Cinemeta too.
        val pager = s.pages(s.rows[0])!!; runBlocking { pager.next()?.join() }
        assertTrue(asked.any { it.startsWith("$CINEMETA/catalog/movie/top/skip=1") })
        // Searched in the first alone: Cinemeta asked once for films and once for series.
        asked.clear()
        assertNotNull(runBlocking { s.search(p, "x") }); assertNull(runBlocking { s.search(s.homeSources[1], "x") })
        assertEquals(2, asked.count { "/search=" in it })
        // Its rows arranged as any add-on's.
        s.hideShelf("https://plavio.x", "series|imdbRating", true)
        s.choose(s.homeSources[1]); s.choose(p); runBlocking { while (s.homeLoading || s.rows.size != 3) delay(10) }
        assertEquals(listOf("Popular", "Popular · Series", "Featured"), s.rows.map { it.name })
    }
    /** Explore's Add-ons: a stream add-on's rows are Cinemeta's, of the kinds asked for, paged from Cinemeta, its titles its own. */
    @Test fun inExplore() {
        val asked = newAsked(); val s = Store(platform(asked), scope)
        runBlocking { s.start().join(); for (a in listOf("https://plavio.x", "https://subs.x")) assertTrue(s.addAddon(a).await()) }
        val films = s.addonShelves(setOf("movie", "series"))
        assertEquals(listOf("movie|top", "series|top", "movie|imdbRating", "series|imdbRating"), films.map { it.catalog.type + "|" + it.catalog.id })
        assertTrue(films.all { it.addon.name == "PlavioHD" && it.catalog.at == CINEMETA })
        assertTrue(s.addonShelves(setOf("anime")).isEmpty())
        val page = runBlocking { s.addonShelfPage(films[1], 1) }
        assertEquals("stremio/PlavioHD", page.items.single().source)
        assertTrue(asked.any { it == "$CINEMETA/catalog/series/top.json" })
    }
    /** An add-on whose catalogs are of its own kind (HdHub's "HdHub", of films and series) is among Explore's films and series, as a user found it missing. */
    @Test fun ownKindInExplore() {
        val s = Store(platform(newAsked()), scope)
        runBlocking { s.start().join(); assertTrue(s.addAddon("https://hdhub.x").await()) }
        assertEquals(listOf("hdhub-featured-movies", "hdhub-popular-series"), s.addonShelves(setOf("movie", "series")).map { it.catalog.id })
        assertTrue(s.addonShelves(setOf("anime")).isEmpty())
    }
    /** Its source on Home is in Movies & Dramas, not in Anime alone (Telegram 1298: HdHub on, Movies & Dramas said "No sources yet"). */
    @Test fun ownKindInMovies() {
        val s = Store(platform(newAsked()), scope)
        runBlocking { s.start().join(); assertTrue(s.addAddon("https://hdhub.x").await()) }
        val hd = s.homeSources.single { it.name == "HdHub" }
        assertEquals(setOf(Media.Films), s.prefs.mediaOf(hd))
    }
}
