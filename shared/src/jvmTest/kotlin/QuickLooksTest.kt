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
}
