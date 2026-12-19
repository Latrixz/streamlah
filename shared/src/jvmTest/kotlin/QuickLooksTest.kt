package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Episodes' pictures as Stremio has them: by the show's IMDb id from metahub at once, before TMDB is asked; TMDB then says
 * which have none (and gives names). The show's IMDb id is looked for by its name as its page opens, and that answer is used.
 */
class QuickLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val t = Title("Queen of Tears", "https://k/1", "Kisskh/Kisskh Asia", type = "AsianDrama", year = 2024)
    // Kisskh's extras after the last: "Episode 3.1", numbered 4, past TMDB's three; a part has no picture, and is no sign of counting otherwise.
    private val eps = (1..3).map { Episode("Episode $it", 1, it, "$it", null, null, null) } + Episode("Episode 3.1", 1, 4, "4", null, null, null)

    @Test fun quick() = runBlocking<Unit> {
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        // TMDB answers only when let: until then the pictures shown are metahub's.
        val tmdb = CompletableDeferred<Unit>()
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String { asked += url; return when {
                "v3-cinemeta" in url && "/series/" in url -> """{"metas":[{"imdb_id":"tt26693803","name":"Queen of Tears","releaseInfo":"2024","type":"series"}]}"""
                "v3-cinemeta" in url -> """{"metas":[]}"""
                "/find/tt26693803" in url -> { tmdb.await(); """{"tv_results":[{"id":209083}]}""" }
                "/tv/209083" in url -> """{"season/1":{"episodes":[{"episode_number":1,"name":"Episode 1","still_path":"/a.jpg"},{"episode_number":2,"name":"The Divorce","still_path":null},{"episode_number":3,"still_path":"/c.jpg"}]}}"""
                else -> throw java.io.IOException("not here: $url")
            } }
        }
        val s = Store(p, scope); s.start().join(); s.setKeys { it.copy(tmdb = "k") }
        // As the page opens: matched by name, once.
        s.matchSoon(t)
        val d = Details(t, null, null, emptyList(), null, null, eps, emptyList())
        val job = launch { s.findLooks(t, d, eps) }
        withTimeout(5000) { while (s.looks(t) == null) delay(10) }
        val l = s.looks(t)!!
        assertEquals("https://episodes.metahub.space/tt26693803/1/2/w300.jpg", l.of(eps[1])?.picture)
        assertEquals(1, asked.count { "v3-cinemeta" in it && "/series/" in it })
        tmdb.complete(Unit); job.join()
        val done = s.looks(t)!!
        // Those TMDB has a picture of keep metahub's address (the same picture, already loading); one it has none of, none.
        assertEquals("https://episodes.metahub.space/tt26693803/1/1/w300.jpg", done.of(eps[0])?.picture)
        assertNull(done.of(eps[1])?.picture); assertEquals("The Divorce", done.of(eps[1])?.name)
        assertEquals("https://episodes.metahub.space/tt26693803/1/3/w300.jpg", done.of(eps[2])?.picture)
        assertNull(done.of(eps[3]))
    }

    /** A show TMDB doesn't know by that id: metahub has none either, so the pictures shown at once go. */
    @Test fun unknown() = runBlocking<Unit> {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = if ("/find/" in url) """{"tv_results":[]}""" else throw java.io.IOException("not here")
        }
        val s = Store(p, scope); s.start().join(); s.setKeys { it.copy(tmdb = "k") }
        s.findLooks(t, Details(t, null, null, emptyList(), null, null, eps, emptyList(), ids = mapOf("imdb" to "tt1")), eps)
        assertNull(s.looks(t))
    }

    /** Not on TMDB by its IMDb id (a new show), but by its name: its episodes, without pictures yet, are known, so the show's own stands in. */
    @Test fun byName() = runBlocking<Unit> {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = when {
                "/find/" in url -> """{"tv_results":[]}"""
                "/search/tv" in url -> """{"results":[{"id":326973,"name":"Queen of Tears","first_air_date":"2024-11-03"}]}"""
                "/external_ids" in url -> "{}"
                "/tv/326973" in url -> """{"season/1":{"episodes":[{"episode_number":1},{"episode_number":2},{"episode_number":3}]}}"""
                else -> throw java.io.IOException("not here")
            }
        }
        val s = Store(p, scope); s.start().join(); s.setKeys { it.copy(tmdb = "k") }
        s.findLooks(t, Details(t, null, null, emptyList(), null, null, eps, emptyList(), ids = mapOf("imdb" to "tt1")), eps)
        val l = s.looks(t)!!; assertNotNull(l.of(eps[0])); assertNull(l.of(eps[0])?.picture)
    }

    /** Numbered on past TMDB's season (Hunter x Hunter: 148 where TMDB has 62, 74 and 12): counted on through its next seasons, the pictures kept. */
    @Test fun countedOn() = runBlocking<Unit> {
        val hunter = Title("Hunter x Hunter (2011)", "https://kaa/hxh", "KickAssAnime", type = "Anime", year = 2011)
        val ten = (1..10).map { Episode(null, null, it, "$it", null, null, null) }
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        fun season(n: Int, count: Int) = "\"season/$n\":{\"episodes\":[" + (1..count).joinToString(",") { "{\"episode_number\":$it,\"name\":\"S$n-$it\",\"still_path\":\"/$n-$it.jpg\"}" } + "]}"
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = when {
                "/find/tt2098220" in url -> """{"tv_results":[{"id":46298}]}"""
                "/tv/46298" in url -> "{" + season(1, 4) + "," + season(2, 4) + "," + season(3, 2) + "}"
                else -> throw java.io.IOException("not here: $url")
            }
        }
        val s = Store(p, scope); s.start().join(); s.setKeys { it.copy(tmdb = "k") }
        s.findLooks(hunter, Details(hunter, null, null, emptyList(), null, null, ten, emptyList(), ids = mapOf("imdb" to "tt2098220")), ten)
        val l = s.looks(hunter)!!
        assertEquals("S1-1", l.of(ten[0])?.name); assertEquals("S2-1", l.of(ten[4])?.name); assertEquals("S3-2", l.of(ten[9])?.name)
        // Those TMDB numbers the same keep metahub's address; past its first season TMDB's own (metahub has none there).
        assertEquals("https://episodes.metahub.space/tt2098220/1/2/w300.jpg", l.of(ten[1])?.picture)
        assertTrue(l.of(ten[4])?.picture!!.endsWith("/2-1.jpg"), "${l.of(ten[4])?.picture}")
    }

    /**
     * Past TMDB's season by an extra or two, or counted otherwise (Steins;Gate's 25 where TMDB has 24; a film in three parts here,
     * one there): followed by the names, each the one of TMDB's it is; without names, a short season counted otherwise has none.
     */
    @Test fun extraAtTheEnd() = runBlocking<Unit> {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = when {
                "/find/tt1910272" in url -> """{"tv_results":[{"id":42509}]}"""
                "/tv/42509" in url -> "{\"season/1\":{\"episodes\":[" + (1..8).joinToString(",") { "{\"episode_number\":$it,\"name\":\"Name $it\",\"still_path\":\"/$it.jpg\"}" } + "]}}"
                else -> throw java.io.IOException("not here: $url")
            }
        }
        suspend fun looked(key: String, names: List<String?>): Pair<List<Episode>, Store.Looks?> {
            val t = Title("Steins;Gate", "https://kaa/sg-$key", "KickAssAnime", type = "Anime", year = 2011)
            val eps = names.mapIndexed { i, nm -> Episode(nm, null, i + 1, "${i + 1}", null, null, null) }
            val s = Store(p, scope); s.start().join(); s.setKeys { it.copy(tmdb = "k") }
            s.findLooks(t, Details(t, null, null, emptyList(), null, null, eps, emptyList(), ids = mapOf("imdb" to "tt1910272")), eps)
            return eps to s.looks(t)
        }
        // One extra at the end: the eight theirs, the ninth none.
        looked("extra", (1..9).map { "Name $it" }).let { (eps, l) -> assertEquals("Name 8", l!!.of(eps[7])?.name); assertNotNull(l.of(eps[7])?.picture); assertNull(l.of(eps[8])) }
        // No names, a short season one past: as likely counted otherwise, none.
        looked("bare", (1..9).map { null }).let { (eps, l) -> assertNull(l?.of(eps[0])?.picture) }
        // The film in three parts: the first part the film's, the second none, the episodes after it each their own.
        looked("film", listOf("Name 1 Part One", "Name 1 Part Two", "Name 1 Part Three") + (2..8).map { "Name $it" }).let { (eps, l) ->
            assertEquals("Name 1", l!!.of(eps[0])?.name); assertNull(l.of(eps[1]))
            assertEquals("Name 2", l.of(eps[3])?.name); assertTrue(l.of(eps[3])?.picture!!.endsWith("/2.jpg"), "${l.of(eps[3])?.picture}"); assertEquals("Name 8", l.of(eps[9])?.name)
        }
    }
}
