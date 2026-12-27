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

    /** The same title finished on two sources (the owner: Harry Potter twice) is one, the last; a remake, a film of the name and another profile's stay their own. */
    @Test fun oncePerTitle() = runBlocking<Unit> {
        var now = 1_000L; val real = platform()
        val s = Store(object : Platform by real { override fun now() = now }, scope); s.start().join()
        fun show(src: String, year: Int?, name: String = "Harry Potter") = Title(name, "$src-$year", "P/$src", type = "TvSeries", year = year)
        fun d(t: Title) = Details(t, null, null, emptyList(), 24, null, (1..2).map { Episode("E$it", 1, it, "${t.url}/$it", null, null, null) }, emptyList(), status = "Ongoing")
        fun mark(t: Title, on: Boolean) { now += 1_000; s.setCompleted(t, d(t), on) }
        val first = show("4K HD", 2026); val again = show("Cinejoy", 2026, "Harry Potter ")
        mark(first, true); mark(again, true)
        val one = s.completed().single(); assertEquals(again.key, one.title.key); assertEquals(now, one.at); assertEquals(1, one.times)
        assertNotNull(s.done(first), "the first source's is kept under it")
        assertEquals(first.key, s.completed { it.key != again.key }.single().title.key)
        // The one finished before, taken back on its own page: the later stays.
        mark(first, false); assertEquals(again.key, s.completed().single().title.key); assertNull(s.done(first))
        // The one shown taken back: the title goes, the other source's doesn't come up in its place, nor lose its marks.
        now += 1_000; s.setWatched(again, d(again).episodes, false, d(again)); mark(first, true); mark(again, true); mark(again, false)
        assertTrue(s.completed().isEmpty()); assertNull(s.done(first)); assertEquals(2, s.marks(first).size)
        // Another year, and a film of the name: titles of their own; one of no year goes with one of them, never brings the two together.
        val old = show("A", 2001); val new = show("B", 2026); val film = Title("Harry Potter", "f", "P/A", type = "Movie", year = 2001)
        mark(old, true); mark(new, true); now += 1_000; s.setFilmWatched(film, "m", true); mark(show("C", null), true)
        assertEquals(listOf(show("C", null).key, film.key, old.key), s.completed().map { it.title.key })
        // Films on two sources, taken back.
        now += 1_000; val other = film.copy(source = "P/B"); s.setFilmWatched(other, "m", true); assertEquals(listOf(other.key), s.completed().filter { it.film }.map { it.title.key })
        now += 1_000; s.setFilmWatched(other, "m", false); assertTrue(s.completed().none { it.film })
    }

    /** Keep watching keeps 200 of each category: many tried in one leave the others' (the owner: an evening of trying sources pushed out all that was being watched). */
    @Test fun keepWatchingPerCategory() = runBlocking<Unit> {
        var now = 1_000L; val real = platform()
        val s = Store(object : Platform by real { override fun now() = now }, scope); s.start().join()
        val e = Episode("E1", 1, 1, "e", null, null, null)
        fun of(n: Int, type: String) = Title("$type $n", "$type/$n", "P/x", type = type)
        val anime = of(1, "Anime"); val book = of(1, "Manga")
        s.watched(anime, e, 10, 1000); s.watched(book, e, 10, 1000)
        for (n in 1..250) { now += 1_000; s.opened(of(n, "TvSeries"), e) }
        assertEquals(202, s.saved.history.size); assertEquals("TvSeries 250", s.saved.history.first().title.name)
        assertNotNull(s.progress(anime)); assertNotNull(s.progress(book)); assertNull(s.progress(of(50, "TvSeries"))); assertNotNull(s.progress(of(51, "TvSeries")))
        // The oldest played on comes first, and nothing goes for it.
        now += 1_000; s.watched(of(51, "TvSeries"), e, 20, 1000); assertEquals(202, s.saved.history.size); assertEquals("TvSeries 51", s.saved.history.first().title.name)
        // One Home for everything: each kind keeps its own still.
        s.setPrefs { it.copy(categories = false) }; now += 1_000; s.opened(of(300, "TvSeries"), e); assertEquals(202, s.saved.history.size); assertNotNull(s.progress(anime))
        // A list as long as it gets is gone through quickly.
        val long = (1..1400).map { Progress(Title("Some Title $it", "u/$it", "P/${it % 90}", type = "TvSeries"), "d", null, 1, 2, it.toLong()) }.reversed()
        oncePerTitle(long) { 0 }; val at = System.nanoTime(); assertEquals(1400, oncePerTitle(long) { 0 }.size); val ms = (System.nanoTime() - at) / 1_000_000; println("1400 titles: $ms ms"); assertTrue(ms < 500, "$ms ms")
    }
}
