package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** Mark as watched from a held poster (Discord: anandver): TMDB's and AniList's titles have no video of their own, and still go into Completed. */
class MarkDoneTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun platform(): Platform {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val files = HashMap<String, String>()
        return object : Platform by real {
            override suspend fun read(name: String): String? = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun fetch(url: String): String =
                if ("/3/tv/" in url) """{"id":1399,"name":"Shogun","status":"Returning Series"}""" else """{"id":1040148,"title":"57 Seconds"}"""
        }
    }

    @Test fun exploredFilm() = runBlocking<Unit> {
        val s = Store(platform(), scope); s.start().join(); s.setKeys { it.copy(tmdb = "k") }
        val film = Title("57 Seconds", "movie/1040148", TMDB, "p", type = "Movie", year = 2023)
        s.markDone(film, true).join()
        assertNotNull(s.done(film)); assertTrue(s.filmWatched(film)); assertEquals(listOf("57 Seconds"), s.completed().map { it.title.name })
        s.markDone(film, false).join()
        assertNull(s.done(film)); assertFalse(s.filmWatched(film))
    }

    @Test fun exploredShow() = runBlocking<Unit> {
        val s = Store(platform(), scope); s.start().join(); s.setKeys { it.copy(tmdb = "k") }
        val show = Title("Shogun", "tv/1399", TMDB, "p", type = "TvSeries", year = 2024)
        s.markDone(show, true).join()
        val d = assertNotNull(s.done(show)); assertFalse(d.film); assertTrue(d.airing)
        s.markDone(show, false).join()
        assertNull(s.done(show)); assertTrue(s.completed().isEmpty())
    }
}
