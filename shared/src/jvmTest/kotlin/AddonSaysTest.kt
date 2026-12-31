package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * An add-on that answers with only an error (AIOStreams' "[❌]" streams) has that said, not "no streams"; an AniList anime,
 * which has no IMDb id, is asked of the stream add-ons by its Kitsu id, and its episodes come from Anime Kitsu.
 */
class AddonSaysTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val asked = ArrayList<String>()
    private val aioError = """{"streams":[{"name":"[❌] Torrentio","description":"Your debrid key is not valid","externalUrl":"https://github.com/Viren070/AIOStreams","streamData":{"type":"error","error":{"title":"[❌] Torrentio"}}}]}"""
    private var streams = aioError
    private fun store(): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String { asked += url; return when {
                url.endsWith("manifest.json") -> """{"id":"aio","name":"AIOStreams","version":"2.39.0","catalogs":[],"resources":[{"name":"stream","types":["movie","series","anime"],"idPrefixes":["tt","kitsu"]}],"types":["movie","series"]}"""
                "kitsu.io" in url -> """{"data":[{"id":"254544","type":"mappings"}],"included":[{"id":"12","type":"anime","attributes":{"subtype":"TV"}}]}"""
                "anime-kitsu" in url -> """{"meta":{"id":"kitsu:12","type":"series","name":"One Piece","imdb_id":"tt0388629","videos":[{"id":"kitsu:12:1","title":"I'm Luffy!","season":1,"episode":1},{"id":"kitsu:12:2","title":"Zoro","season":1,"episode":2}]}}"""
                "/stream/" in url -> streams
                else -> error("not asked: $url")
            } }
        }
        return Store(p, scope).also { runBlocking { it.start().join(); assertTrue(it.addAddon("https://aio.x/abc").await()) } }
    }

    @Test fun errorStreams() {
        val got = parseStreams(aioError, "AIOStreams")
        assertTrue(got.links.isEmpty()); assertTrue(got.torrents.isEmpty())
        assertEquals(listOf("Torrentio: Your debrid key is not valid"), got.errors)
        // Another's, with no streamData: nothing to play and a cross in its name.
        assertEquals(listOf("Comet: Debrid service down"), parseStreams("""{"streams":[{"name":"❌ Comet","title":"Debrid service down"}]}""", "Comet").errors)
        // A stream that plays isn't one.
        assertTrue(parseStreams("""{"streams":[{"name":"❌ odd","url":"https://x/v.mp4"}]}""", "X").errors.isEmpty())
    }

    @Test fun errorSaid() {
        val s = store()
        val (src, t) = assertNotNull(s.viaAddons(Title("Up", "", TMDB, null, null, "Movie", 2009, null), "tt1049413"))
        val e = assertFailsWith<EngineError> { runBlocking { s.linksAsFound(t, t.url) { _, _ -> } } }
        assertEquals("AIOStreams answered: Torrentio: Your debrid key is not valid", e.message)
        assertEquals(ADDON_STREAMS, src.addon)
    }

    /** Streailer's: only a trailer's YouTube id. Told of, never among what plays. */
    @Test fun youTubeOnly() {
        val got = parseStreams("""{"streams":[{"name":"Streailer","title":"Official Trailer","ytId":"YoHD9XEInc0"},{"ytId":"not one"},{"name":"Film","url":"https://x/v.mp4","ytId":"YoHD9XEInc0"}]}""", "Streailer")
        assertEquals(listOf("https://x/v.mp4"), got.links.map { it.url })
        assertEquals(listOf(TubeStream("YoHD9XEInc0", "Streailer Official Trailer", "Streailer")), got.tubes)
        assertEquals(got.tubes, got.by("A:x").tubes)
        streams = """{"streams":[{"name":"Trailer","ytId":"YoHD9XEInc0"}]}"""
        val s = store()
        val (_, t) = assertNotNull(s.viaAddons(Title("Up", "", TMDB, null, null, "Movie", 2009, null), "tt1049413"))
        assertTrue(runBlocking { s.linksAsFound(t, t.url) { _, _ -> } }.links.isEmpty())
        assertEquals(listOf("YoHD9XEInc0"), s.tubes[t.url]?.map { it.id })
        assertEquals("AIOStreams only gave a video on YouTube, a trailer most likely. It is under Choose the stream.", s.onlyTubes(t.url))
    }

    @Test fun animeByKitsu() {
        assertEquals("kitsu:12", kitsuIdIn("""{"data":[],"included":[{"id":"12","type":"anime"}]}"""))
        assertNull(kitsuIdIn("""{"data":[],"meta":{"count":0}}"""))
        val s = store()
        assertEquals("kitsu:12", runBlocking { s.kitsuOf("21") })
        // Kept: Kitsu is asked once.
        assertEquals("kitsu:12", runBlocking { s.kitsuOf("21") }); assertEquals(1, asked.count { "kitsu.io" in it })
        val (_, t) = assertNotNull(s.viaAddons(Title("One Piece", "21", ANILIST, null, null, "Anime", 1999, null), "kitsu:12"))
        assertEquals("series|kitsu:12", t.url)
        val d = runBlocking { s.details(t) }
        assertEquals(listOf("series|kitsu:12:1", "series|kitsu:12:2"), d.episodes.map { it.data })
        assertEquals("tt0388629", d.ids["imdb"])
    }

    @Test fun filmsOneVideo() {
        val t = Title("Spirited Away", "movie|kitsu:176", ADDON_STREAMS, null, null, "Movie", 2001, null)
        val d = assertNotNull(parseMeta("""{"meta":{"id":"kitsu:176","type":"movie","name":"Spirited Away","videos":[{"id":"kitsu:176","title":"Episode 1","season":1,"episode":1}]}}""", t))
        assertTrue(d.episodes.isEmpty()); assertEquals("movie|kitsu:176", d.movieData)
    }
}
