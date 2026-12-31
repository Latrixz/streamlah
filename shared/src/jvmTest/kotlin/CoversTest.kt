package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*

/** Sharper posters (Explore.coverFor): only for a title that is surely the same, and only of kinds TMDB and AniList know. */
class CoversTest {
    private data class Hit(val names: List<String?>, val year: Int?)
    private fun pick(name: String, year: Int?, vararg found: Hit) = surelyNamed(name, year, found.toList(), { it.names }) { it.year }

    @Test fun sameNameAndYear() {
        val old = Hit(listOf("Oldboy", "올드보이"), 2003); val remake = Hit(listOf("Oldboy"), 2013)
        assertEquals(old, pick("Oldboy", 2003, old, remake))
        assertEquals(remake, pick("Oldboy", 2014, old, remake))
        // Two of that name and no year to tell them apart: none, rather than the wrong one.
        assertNull(pick("Oldboy", null, old, remake))
        // Its own name in its own language, and what is only written another way.
        assertEquals(old, pick("올드보이", 2003, old, remake))
        assertEquals(Hit(listOf("Love & Death"), 2023), pick("Love and Death", null, Hit(listOf("Love & Death"), 2023)))
    }
    @Test fun onlyTheSameName() {
        // A name that only begins the same, or a remake's country after it, is another title.
        assertNull(pick("Moving", 2023, Hit(listOf("Moving Pictures"), 2023)))
        assertNull(pick("Start-Up (PH)", 2022, Hit(listOf("Start-Up"), 2020)))
        assertNull(pick("", null, Hit(listOf(""), null)))
        // A year far off: another title of that name.
        assertNull(pick("Dune", 1984, Hit(listOf("Dune"), 2021)))
        // One with no year of its own, alone of its name, is taken.
        assertEquals(Hit(listOf("Dune"), null), pick("Dune", 2021, Hit(listOf("Dune"), null)))
    }
    private fun ani(romaji: String, year: Int? = null, english: String? = null, vararg others: String, oneShot: Boolean = false) = AniNamed(listOf(romaji, english), others.toList(), year, oneShot, romaji)
    /** A source's Japanese name in Latin letters, however it spells it (Lims): AniList's is found. */
    @Test fun romaji() {
        fun same(a: String, b: String) = assertEquals(b, surelyAni(a, null, listOf(ani(b), ani("Another Title Altogether")))?.cover, a)
        same("Sono Bisque Doll wa Koi o Suru", "Sono Bisque Doll wa Koi wo Suru"); same("Shokugeki no Soma", "Shokugeki no Souma"); same("Shokugeki no Sōma", "Shokugeki no Souma")
        same("Mahō Tsukai no Yome", "Mahoutsukai no Yome"); same("Ōkami to Kōshinryō", "Ookami to Koushinryou"); same("Boku no Hero Academia Season 2", "Boku no Hero Academia 2")
        same("Tensei Shitara Slime Datta Ken Season 2", "Tensei Shitara Slime Datta Ken 2nd Season")
        // Another season, or a short name that only sounds alike, is another title.
        assertNull(surelyAni("Jujutsu Kaisen Season 3", null, listOf(ani("Jujutsu Kaisen"), ani("Jujutsu Kaisen 2nd Season"))))
        assertNull(surelyAni("Good", null, listOf(ani("God")))); assertNull(surelyAni("Shokugeki no Soma", 2019, listOf(ani("Shokugeki no Souma", 2012))))
        assertEquals("Mahou Tsukai no Yome", romajiSearch("Mahō Tsukai no Yome (TV)")); assertEquals("Shuumatsu no Walkure", romajiSearch("Shūmatsu no Walküre")); assertEquals("Shingeki no Kyojin", romajiSearch("Shingeki no Kyojin (Dub)"))
        assertEquals("進撃の巨人", romajiSearch("進撃の巨人"))
    }
    /** Several of one name, no year told: the one whose title it is, and the series rather than its single chapter; two such, none. */
    @Test fun romajiOfSeveral() {
        assertEquals("Tonikaku Kawaii", surelyAni("Tonikaku Kawaii", null, listOf(ani("FLY ME TO THE MOON", 2021, null, "Tonikaku Kawaii"), ani("Tonikaku Kawaii", 2018)))?.cover)
        assertEquals("Komi-san wa, Komyushou desu.", surelyAni("Komi-san wa Komyushou Desu", null, listOf(ani("Komi-san wa Komyushou desu.", 2015, oneShot = true), ani("Komi-san wa, Komyushou desu.", 2016)))?.cover)
        assertNull(surelyAni("Kanon", null, listOf(ani("Kanon", 2002), ani("Kanon", 2006))))
    }
    /** The real AniList: ANILIST=1. */
    @Test fun live() {
        if (System.getenv("ANILIST") == null) return
        runBlocking {
            val scope = CoroutineScope(SupervisorJob()); val x = Explore(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope) { "" }
            for ((n, k) in listOf("Shūmatsu no Walküre" to CoverKind.Manga, "Mahō Tsukai no Yome" to CoverKind.Anime, "Sono Bisque Doll wa Koi o Suru" to CoverKind.Manga, "Shokugeki no Sōma" to CoverKind.Manga, "Jujutsu Kaisen (TV)" to CoverKind.Anime,
                "Tensei Shitara Slime Datta Ken Season 2" to CoverKind.Anime, "Boku no Hero Academia Season 2" to CoverKind.Anime, "Komi-san wa Komyushou desu" to CoverKind.Manga, "Tonikaku Kawaii" to CoverKind.Manga, "Shingeki no Kyojin" to CoverKind.Manga)) {
                val got = x.coverFor(n, null, k); println("LIVE $n: $got"); assertTrue(got!!.startsWith("http"), n); delay(2_100)
            }
            scope.cancel()
        }
    }
    @Test fun kinds() {
        fun k(type: String?, source: String = "Kisskh/Kisskh Asia") = coverKind(Title("A", "u", source, type = type))
        assertEquals(CoverKind.Film, k("Movie")); assertEquals(CoverKind.Show, k("AsianDrama")); assertEquals(CoverKind.Anime, k("AnimeMovie"))
        assertEquals(CoverKind.Manga, k("Manga")); assertEquals(CoverKind.Novel, k("Novel")); assertEquals(CoverKind.Either, k(null))
        assertNull(k("NSFW")); assertNull(k("Torrent")); assertNull(k("Live")); assertNull(k("Movie", TMDB)); assertNull(k("Movie", DIRECT)); assertNull(k("Movie", LIVE))
        assertNull(coverKind(Title("A", "u", "s", type = "Movie"), own = true))
    }
    /** Only called anime (what CloudStream calls titles whose extension doesn't say): TMDB is asked too, but not of a source of nothing but anime, nor of what is surely an anime. */
    @Test fun calledAnime() {
        fun k(type: String, vararg has: String) = coverKinds(Title("Toy Story", "u", "s", type = type), has.toList())
        assertEquals(listOf(CoverKind.Anime, CoverKind.Either), k("Anime", "Movie", "TvSeries", "Anime"))
        assertEquals(listOf(CoverKind.Anime), k("Anime", "Anime", "AnimeMovie", "OVA")); assertEquals(listOf(CoverKind.Anime), k("Anime"))
        assertEquals(listOf(CoverKind.Anime), k("AnimeMovie", "Movie", "Anime")); assertEquals(listOf(CoverKind.Film), k("Movie", "Movie", "Anime")); assertEquals(emptyList(), k("NSFW", "Movie"))
    }

    private class Net(real: Platform, saved: Saved) : Platform by real {
        val files = ConcurrentHashMap(mapOf("saved.json" to Json.encodeToString(Saved.serializer(), saved))); val asked = CopyOnWriteArrayList<String>()
        @Volatile var anilist = 200
        override suspend fun read(name: String): String? = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            if ("anilist" !in url) return Answer(404, ByteArray(0))
            asked += "anilist"; return Answer(anilist, """{"data":{"Page":{"media":[]}}}""".toByteArray())
        }
        override suspend fun fetch(url: String): String {
            if (TMDB_HOST !in url || "/search/" !in url) error("HTTP 404")
            val q = java.net.URLDecoder.decode(url.substringAfter("query=").substringBefore('&'), "UTF-8"); asked += url.substringAfter("/search/").substringBefore('?') + " " + q
            fun hit(year: Int, id: String) = """{"media_type":"movie","title":"$q","release_date":"$year-01-01","poster_path":"/$id.jpg"}"""
            return """{"results":[${when (q) { "Toy Story" -> hit(1995, "toy"); "Cars" -> hit(2006, "cars") + "," + hit(1979, "old"); else -> "" }}]}"""
        }
        override suspend fun engine(request: String): String {
            val o = Json.parseToJsonElement(request).jsonObject
            return buildJsonObject { put("id", 1); put("result", when (o["method"]!!.jsonPrimitive.content) {
                "loadPlugin" -> buildJsonObject { putJsonArray("providers") { addJsonObject { put("name", "Hotstar"); putJsonArray("types") { add("Movie"); add("TvSeries"); add("Anime") } } } }
                "load" -> buildJsonObject { put("name", "Cars"); put("year", 2006); put("type", "Movie"); put("dataUrl", "d"); putJsonArray("episodes") {} }
                else -> JsonObject(emptyMap()) }) }.toString()
        }
    }
    private val toy = Title("Toy Story", "1", "CNC/Hotstar", type = "Anime"); private val cars = Title("Cars", "2", "CNC/Hotstar", type = "Anime")
    private fun kept() = Saved(library = listOf(toy, cars), covers = mapOf(toy.key to "", cars.key to ""), keys = Keys(tmdb = "k"),
        installed = listOf(Installed(PluginInfo("CNC", url = "https://x/c.cs3"), "/c", listOf(Source("Hotstar", "CNC", types = listOf("Movie", "TvSeries", "Anime"))))))
    private suspend fun until(f: () -> Boolean) = withTimeout(20_000) { while (!f()) delay(20) }

    /** Lims's Toy Story, of Hotstar: called anime by its source, and found none by an older version, it has TMDB's poster; Cars, two films by that name, once its page has told its year. */
    @Test fun foundWhereItWasNone() = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }.asCoroutineDispatcher().let { one -> runBlocking<Unit>(one) {
        val scope = CoroutineScope(one + SupervisorJob()); val net = Net(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), kept()); val store = Store(net, scope)
        store.start().join()
        until { store.hasCover(toy) && store.saved.covers[cars.key] == "" }
        assertTrue(store.hasCover(toy)); assertTrue(store.saved.covers[toy.key]!!.endsWith("/toy.jpg")); assertFalse(store.hasCover(cars))
        store.details(cars)
        until { store.hasCover(cars) }
        assertTrue(store.saved.covers[cars.key]!!.endsWith("/cars.jpg")); assertTrue("movie Cars" in net.asked)
        scope.cancel()
    } }
    /** AniList not answering isn't AniList knowing none: TMDB isn't taken in its place, and it is asked again another time. */
    @Test fun unansweredIsNotNone() = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }.asCoroutineDispatcher().let { one -> runBlocking<Unit>(one) {
        val scope = CoroutineScope(one + SupervisorJob()); val net = Net(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), kept()).apply { anilist = 500 }; val store = Store(net, scope)
        store.start().join()
        until { net.asked.count { it == "anilist" } >= 2 }; delay(1500)
        assertTrue(store.saved.covers.isEmpty()); assertTrue(net.asked.none { "Toy" in it })
        scope.cancel()
    } }
}
