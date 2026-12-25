package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * A user's CineTv Naruto (Telegram): its source names it "Naruto - Season 1" and gives no wide picture nor episode pictures of its own.
 * Its page found its logo by its IMDb id but looked for its wide picture by that name, which TMDB doesn't have, so the poster stayed beside it
 * though Hide the poster was on; and Keep watching showed its poster in place of the episode's picture its page had found.
 */
class SeasonNamedArtTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun platform(): Platform {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val files = HashMap<String, String>()
        return object : Platform by real {
            override suspend fun read(name: String): String? = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun fetch(url: String): String = when {
                "/find/tt0409591" in url -> """{"movie_results":[],"tv_results":[{"id":46260,"name":"Naruto","backdrop_path":"/naruto.jpg"}]}"""
                "/tv/46260" in url -> """{"id":46260,"name":"Naruto","backdrop_path":"/naruto.jpg"}"""
                "/search/" in url -> """{"results":[{"id":46260,"name":"Naruto","first_air_date":"2002-10-03","backdrop_path":"/naruto.jpg"}]}"""
                else -> "{}"
            }
        }
    }
    private val show = Title("Naruto - Season 1", "https://cinetv/naruto-s1", "cinetv", "https://cinetv/poster.jpg", type = "Anime", year = 2002)
    private fun details(ids: Map<String, String> = emptyMap()) = Details(show, "A plot.", null, emptyList(), null, "", listOf(Episode("Attack! Fury of the Rasengan!", 1, 94, "94", null, null, null)), emptyList(), ids = ids)

    @Test fun wideArtByMatchedIds() = runBlocking<Unit> {
        val s = Store(platform(), scope); s.start().join(); s.setKeys { it.copy(tmdb = "k") }
        // By its name alone: not TMDB's Naruto, as before.
        assertNull(s.explore.backdropFor(show, details()))
        // By the IMDb id its name was matched to, as its logo is found: TMDB's picture.
        assertEquals(true, s.explore.backdropFor(show, details(), mapOf("imdb" to "tt0409591"))?.endsWith("/naruto.jpg"))
        // A TMDB number alone (a website made from TMDB's).
        val other = show.copy(url = "https://cinetv/naruto-s1b")
        assertEquals(true, s.explore.backdropFor(other, details(), mapOf("tmdb" to "46260"))?.endsWith("/naruto.jpg"))
    }

    @Test fun keepWatchingTakesFoundEpisodePicture() = runBlocking<Unit> {
        val s = Store(platform(), scope); s.start().join()
        val e = details().episodes.single()
        s.putLooks(show, Store.Looks(1, mapOf((1 to 94) to EpisodeLook(null, "https://tmdb/still94.jpg", null))))
        s.opened(show, e)
        assertEquals("https://tmdb/still94.jpg", s.progress(show)?.art)
        // Kept before the pictures were found (as the user's was): the card finds it by the episode it was left at.
        assertEquals("https://tmdb/still94.jpg", s.looks(show)?.of(Progress(show, "94", e.name, 0, 0, 0, 1, 94, show.poster))?.picture)
        // The source's own episode picture still comes first.
        s.opened(show, e.copy(poster = "https://cinetv/ep94.jpg"))
        assertEquals("https://cinetv/ep94.jpg", s.progress(show)?.art)
    }
}
