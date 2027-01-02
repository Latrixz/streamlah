package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * jeckson's "Shixiong A Shixiong - Big Brother" (Kisskh, China, 2023) had the British Big Brother's episodes: the only one of that
 * name begun that year. It is TMDB's My Senior Brother is Too Steady, which lists "Shixiong A Shixiong" among its other names.
 */
class NamesakeTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val files = HashMap<String, String>()
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    /** [first]: Cinemeta's answer to the name's first half. */
    private fun platform(first: String = ""): Platform {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val uk = """{"id":237243,"name":"Big Brother","original_name":"Big Brother","first_air_date":"2023-10-08","origin_country":["GB"]}"""
        val cn = """{"id":218642,"name":"My Senior Brother is Too Steady","original_name":"师兄啊师兄","first_air_date":"2023-01-19","origin_country":["CN"]}"""
        val near = """{"id":79514,"name":"What's Wrong with My Big Brother","first_air_date":"2018-04-04","origin_country":["CN"]}"""
        fun season(name: String) = """{"season/1":{"episodes":[{"episode_number":1,"name":"$name 1","overview":"About $name 1.","still_path":"/$name-1.jpg"},{"episode_number":2,"name":"$name 2","still_path":"/$name-2.jpg","air_date":"2027-01-10"}]}}"""
        return object : Platform by real {
            override suspend fun read(name: String): String? = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun fetch(url: String): String { asked += url; return when {
                "v3-cinemeta" in url && "/series/" in url && "Shixiong" in url -> """{"metas":[$first]}"""
                "v3-cinemeta" in url && "/series/" in url -> """{"metas":[{"imdb_id":"tt0251497","name":"Big Brother","releaseInfo":"2000","type":"series"},{"imdb_id":"tt29954053","name":"Big Brother","releaseInfo":"2023","type":"series"}]}"""
                "v3-cinemeta" in url -> """{"metas":[]}"""
                "/find/tt29954053" in url -> """{"tv_results":[$uk]}"""
                "/find/tt27834263" in url -> """{"tv_results":[$cn]}"""
                "/search/tv" in url && "Shixiong" in url -> """{"results":[$near,$cn]}"""
                "/search/tv" in url -> """{"results":[$uk]}"""
                "/tv/218642/alternative_titles" in url -> """{"results":[{"iso_3166_1":"CN","title":"Shixiong A Shixiong"},{"iso_3166_1":"US","title":"Big Brother"}]}"""
                "/tv/218642/external_ids" in url -> """{"imdb_id":"tt27834263"}"""
                "/tv/237243/external_ids" in url -> """{"imdb_id":"tt29954053"}"""
                "/tv/218642" in url -> season("steady")
                "/tv/237243" in url -> season("housemates")
                else -> throw java.io.IOException("not here: $url")
            } }
        }
    }
    private val t = Title("Shixiong A Shixiong - Big Brother", "https://k/6943", "Kisskh/Kisskh Asia", type = "AsianDrama", year = 2023)
    private val eps = (1..2).map { Episode("Episode $it", null, it, "$it", null, null, null) }
    private fun details(country: String?) = Details(t, null, null, listOfNotNull(country), null, null, eps, emptyList())
    private suspend fun store(p: Platform) = Store(p, scope).also { it.start().join(); it.setKeys { k -> k.copy(tmdb = "k") } }

    @Test fun ofItsCountry() = runBlocking<Unit> {
        val s = store(platform())
        assertEquals("tt27834263", s.idsOf(t, details("China"), false)["imdb"])
        s.findLooks(t, details("China"), eps)
        assertEquals("steady 1", s.looks(t)?.of(eps[0])?.name)
        assertEquals("tt27834263", s.found(t)?.imdb)
    }

    /** Matched as its page opened, before its details said where it is from. */
    @Test fun matchedBeforeItsDetails() = runBlocking<Unit> {
        val s = store(platform())
        s.matchSoon(t)
        assertEquals("tt27834263", s.idsOf(t, details("China"), false)["imdb"])
    }

    /** No country told: the first name's own answer of that year is another title, so its second name alone doesn't say. */
    @Test fun otherNameDisagrees() = runBlocking<Unit> {
        val s = store(platform("""{"imdb_id":"tt27834263","name":"My Senior Brother is Too Steady","releaseInfo":"2023","type":"series"}"""))
        assertEquals("tt27834263", s.idsOf(t, details(null), false)["imdb"])
        val brother = Match("tt29954053", "Big Brother", "2023"); val steady = Match("tt27834263", "My Senior Brother is Too Steady", "2023")
        assertNull(byOtherNames(listOf("Shixiong A Shixiong", "Big Brother"), 2023, false, mapOf("Shixiong A Shixiong" to listOf(steady), "Big Brother" to listOf(brother))))
        // Both the same show by its two names, or the other found nothing of that year: as before.
        val jade = Match("tt1", "Pursuit of Jade", "2025")
        assertEquals(jade, byOtherNames(listOf("Pursuit of Jade", "Chasing Jade"), 2025, false, mapOf("Pursuit of Jade" to listOf(jade), "Chasing Jade" to listOf(jade))))
        assertEquals(jade, byOtherNames(listOf("Pursuit of Jade", "Chasing Jade"), 2025, false, mapOf("Pursuit of Jade" to listOf(jade), "Chasing Jade" to listOf(Match("tt2", "Jade", "2011")))))
    }

    /** What an older version kept of the namesake's is found anew, once; one its source gives an id for is left. */
    @Test fun keptAreFoundAnew() = runBlocking<Unit> {
        files["looks.json"] = """{"${t.key}":{"unnumbered":1,"seasons":true,"at":${System.currentTimeMillis()},"eps":[{"s":1,"n":1,"name":"housemates 1","pic":"https://x/housemates-1.jpg"},{"s":1,"n":2,"name":"housemates 2","pic":"https://x/housemates-2.jpg"}],"posters":{}}}"""
        val s = store(platform()); withTimeout(5000) { while (s.looks(t) == null) delay(10) }
        assertEquals("housemates 1", s.looks(t)?.of(eps[0])?.name)
        s.findLooks(t, details("China"), eps)
        assertEquals("steady 1", s.looks(t)?.of(eps[0])?.name)
        withTimeout(5000) { while ("steady 1" !in files["looks.json"]!!) delay(10) }
        assertTrue("\"v\":3" in files["looks.json"]!!)
        // Once: nothing is asked the next time.
        val again = store(platform()); withTimeout(5000) { while (again.looks(t) == null) delay(10) }
        asked.clear(); again.findLooks(t, details("China"), eps); assertEquals(emptyList(), asked.toList())
        // What an episode is about is kept too (the owner: the player's Episodes had only pictures after the app was closed).
        assertEquals("About steady 1.", again.episodePlot(t, eps[0]))
    }

    /** Kept by a version that didn't keep what they are about: asked for once more, and never again, though one has none. */
    @Test fun aboutAskedOnce() = runBlocking<Unit> {
        files["looks.json"] = """{"${t.key}":{"unnumbered":1,"seasons":true,"at":${System.currentTimeMillis()},"v":2,"eps":[{"s":1,"n":1,"name":"steady 1","pic":"https://x/steady-1.jpg"},{"s":1,"n":2,"name":"steady 2","pic":"https://x/steady-2.jpg"}],"posters":{}}}"""
        val s = store(platform()); withTimeout(5000) { while (s.looks(t) == null) delay(10) }; assertNull(s.episodePlot(t, eps[0]))
        s.findLooks(t, details("China"), eps); assertEquals("About steady 1.", s.episodePlot(t, eps[0])); assertNotNull(s.looks(t)?.of(eps[0])?.picture)
        asked.clear(); s.findLooks(t, details("China"), eps); assertEquals(emptyList(), asked.toList())
    }

    /** Kept by a version that didn't keep the day each came out: asked for once more, and kept from then on. */
    @Test fun daysAskedOnce() = runBlocking<Unit> {
        files["looks.json"] = """{"${t.key}":{"unnumbered":1,"seasons":true,"at":${System.currentTimeMillis()},"v":3,"eps":[{"s":1,"n":1,"name":"steady 1","pic":"https://x/steady-1.jpg","about":"a"},{"s":1,"n":2,"name":"steady 2","pic":"https://x/steady-2.jpg","about":"b"}],"posters":{}}}"""
        val s = store(platform()); withTimeout(5000) { while (s.looks(t) == null) delay(10) }; assertNull(s.looks(t)?.of(eps[1])?.aired)
        s.findLooks(t, details("China"), eps); assertEquals(dateDay("2027-01-10"), s.looks(t)?.of(eps[1])?.aired)
        withTimeout(5000) { while ("\"dated\":true" !in files["looks.json"]!!) delay(10) }
        val again = store(platform()); withTimeout(5000) { while (again.looks(t) == null) delay(10) }
        assertEquals(dateDay("2027-01-10"), again.looks(t)?.of(eps[1])?.aired)
        asked.clear(); again.findLooks(t, details("China"), eps); assertEquals(emptyList(), asked.toList())
    }

    /** Still to come by TMDB's day, unless its source says otherwise; a chapter never is. */
    @Test fun ahead() = runBlocking<Unit> {
        val s = store(platform()); val now = s.platform.now(); val today = localDay(now).toLong()
        fun look(day: Long?) = EpisodeLook(null, null, null, aired = day)
        assertTrue(s.ahead(t, eps[0], look(today + 1))); assertFalse(s.ahead(t, eps[0], look(today))); assertFalse(s.ahead(t, eps[0], look(null)))
        assertFalse(s.ahead(t, eps[0].copy(date = now - DAY_MS), look(today + 1))); assertTrue(s.ahead(t, eps[0].copy(date = now + DAY_MS), look(null)))
        assertFalse(s.ahead(t.copy(type = "Manga"), eps[0].copy(date = now + DAY_MS), null))
    }

    /** The same of an anime, from Kitsu: its picture stays where Kitsu has only the words. */
    @Test fun animeAboutAskedOnce() = runBlocking<Unit> {
        val a = Title("Black Clover", "https://k/bc", "src", type = "Anime", year = 2026); val d = Details(a, null, null, emptyList(), null, null, eps, emptyList(), ids = mapOf("mal" to "5"))
        files["looks.json"] = """{"${a.key}":{"unnumbered":0,"seasons":false,"at":${System.currentTimeMillis()},"kitsu":"77","v":2,"eps":[{"s":0,"n":1,"name":"One","pic":"https://x/1.jpg"},{"s":0,"n":2,"name":"Two","pic":"https://x/2.jpg"}]}}"""
        val p = platform(); val s = store(object : Platform by p { override suspend fun fetch(url: String) = if ("kitsu.io" in url && "episodes" in url) { asked += url; """{"data":[{"attributes":{"number":1,"canonicalTitle":"One","synopsis":"It begins."}},{"attributes":{"number":2,"canonicalTitle":"Two"}}]}""" } else p.fetch(url) })
        withTimeout(5000) { while (s.looks(a) == null) delay(10) }
        // From Keep watching: no details known.
        s.findLooks(a, null, eps); assertEquals("It begins.", s.episodePlot(a, eps[0])); assertEquals("https://x/1.jpg", s.looks(a)?.of(eps[0])?.picture)
        asked.clear(); s.findLooks(a, d, eps); assertEquals(emptyList(), asked.filter { "kitsu" in it })
    }
}
