package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*

/** Kitsu's catalogue with Nuvio's scrapers (Eclipsia's developer): they know a title by its TMDB number, which a Kitsu id has none of, so none was asked. */
class NuvioKitsuTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun video(id: String, n: Int, season: Int?, episode: Int?) = """{"id":"$id:$n","season":1,"episode":$n${if (season == null) "" else ""","imdb_id":"tt9335498","imdbSeason":$season,"imdbEpisode":$episode"""}}"""
    private val slayer = """{"meta":{"id":"kitsu:44081","type":"series","name":"Yuukaku-hen","imdb_id":"tt9335498","videos":[${video("kitsu:44081", 1, 3, 1)},${video("kitsu:44081", 2, 3, 2)},${video("kitsu:44081", 3, null, null)}]}}"""
    private val spirited = """{"meta":{"id":"kitsu:176","type":"movie","name":"Spirited Away","imdb_id":"tt0245429","videos":[{"id":"kitsu:176","season":1,"episode":1,"imdb_id":"tt0245429","imdbSeason":1,"imdbEpisode":1}]}}"""

    @Test fun placed() {
        val a = assertNotNull(AnimeOnImdb.of(slayer))
        assertEquals(Aim("tt9335498", 3, 2), a.aim("kitsu:44081:2", false))
        // This week's, not placed yet: counted on from the last that is.
        assertEquals(Aim("tt9335498", 3, 3), a.aim("kitsu:44081:3", false))
        assertEquals(Aim("tt0245429", null, null), AnimeOnImdb.of(spirited)!!.aim("kitsu:176", true))
        // None placed: not guessed at, as it may be a later season.
        assertNull(AnimeOnImdb.of("""{"meta":{"id":"kitsu:9","imdb_id":"tt1","videos":[{"id":"kitsu:9:1","season":1,"episode":1}]}}""")!!.aim("kitsu:9:1", false))
        assertNull(AnimeOnImdb.of("not json"))
        assertEquals("kitsu:44081", animeIdIn("kitsu:44081:2")); assertEquals("mal:5", animeIdIn("mal:5")); assertNull(animeIdIn("tt1:1:2"))
    }

    @Test fun scrapersAsked() = runBlocking<Unit> {
        val calls = CopyOnWriteArrayList<String>()
        val p = object : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = when {
                url == "https://n.b/manifest.json" -> """{"name":"Nuvio one","version":"2","scrapers":[{"id":"s","name":"S","filename":"s.js","supportedTypes":["movie","tv"]}]}"""
                url.endsWith("/manifest.json") -> """{"id":"community.anime.kitsu","name":"Anime Kitsu","version":"0.0.10","types":["anime","movie","series"],"idPrefixes":["kitsu"],"resources":["catalog","meta","subtitles"],"catalogs":[{"type":"anime","id":"kitsu-anime-trending","name":"Kitsu Trending"}]}"""
                "44081" in url -> slayer
                "176" in url -> spirited
                "cinemeta" in url && "tt9335498" in url -> """{"meta":{"name":"Demon Slayer","moviedb_id":85937}}"""
                "cinemeta" in url && "tt0245429" in url -> """{"meta":{"name":"Spirited Away","moviedb_id":129}}"""
                else -> ""
            }
            override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long): String { calls += call; return """{"streams":[{"name":"S","url":"https://v.x/1.mp4"}]}""" }
        }
        val s = Store(p, scope).also { it.start().join() }
        s.addAddon("https://anime-kitsu.strem.fun").join(); s.addNuvio("n.b").join()
        val from = s.homeSources.first { it.addon != null }
        val got = s.streams(Title("Yuukaku-hen", "series|kitsu:44081", from.id, type = "TvSeries"), "series|kitsu:44081:2")
        assertEquals(listOf("https://v.x/1.mp4"), got.links.map { it.url })
        assertTrue("""f("85937", "tv", 3, 2)""" in calls.single(), calls.single())
        calls.clear()
        s.streams(Title("Spirited Away", "movie|kitsu:176", from.id, type = "Movie"), "movie|kitsu:176")
        assertTrue("""f("129", "movie", undefined, undefined)""" in calls.single(), calls.single())
    }
}
