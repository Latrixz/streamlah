package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** For you: worked out on the device from what a profile finished, saved and watched, with TMDB's recommendations after those titles. */
class ForYouTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun film(id: Int, name: String, genres: List<Int> = listOf(878), lang: String = "en", votes: Int = 500, score: Double = 7.5) =
        """{"id":$id,"title":"$name","poster_path":"/$id.jpg","release_date":"2015-01-01","genre_ids":$genres,"original_language":"$lang","vote_count":$votes,"vote_average":$score,"adult":false}"""
    private val recs = mapOf(
        // Arrival: Annihilation, Interstellar (finished), Contact; Interstellar: Contact, Gravity and three more; Dune: a Korean drama-like film of other genres.
        329865 to listOf(film(300668, "Annihilation"), film(157336, "Interstellar"), film(686, "Contact")),
        157336 to listOf(film(686, "Contact"), film(49047, "Gravity"), film(11, "Star Wars", listOf(12)), film(12, "Sunshine"), film(13, "Moon"), film(14, "Ad Astra")),
    )
    private fun platform(asked: MutableList<String>): Platform {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val files = HashMap<String, String>()
        return object : Platform by real {
            override suspend fun read(name: String): String? = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun fetch(url: String): String { asked += url
                val path = url.substringAfter("/3/").substringBefore('?')
                val id = path.substringAfter("movie/").substringBefore('/').toIntOrNull()
                return when {
                    path.endsWith("/recommendations") -> """{"results":[]}"""
                    path.startsWith("movie/") && id != null -> """{"id":$id,"genres":[{"id":878,"name":"Science Fiction"}],"original_language":"en","recommendations":{"results":[${recs[id].orEmpty().joinToString(",")}]}}"""
                    else -> "{}"
                }
            }
        }
    }
    private fun Store.settle() = runBlocking { forYou.refresh(); delay(900); repeat(50) { if (forYou.films.all.isNotEmpty()) return@runBlocking; delay(20) } }

    @Test fun picks() = runBlocking<Unit> {
        val asked = ArrayList<String>(); val s = Store(platform(asked), scope); s.start().join(); s.forYou.wait = 0
        s.setKeys { it.copy(tmdb = "k") }
        val arrival = Title("Arrival", "movie/329865", TMDB, "p", type = "Movie", year = 2016)
        val interstellar = Title("Interstellar", "movie/157336", TMDB, "p", type = "Movie", year = 2014)
        s.toggleSaved(arrival); s.setFilmWatched(interstellar, "movie/157336", true)
        s.settle()
        val all = s.forYou.films.all
        // Contact: both point to it, it comes first, like the one finished (counting more) before the one saved.
        assertEquals("Contact", all.first().title.name); assertEquals(listOf("Interstellar", "Arrival"), all.first().because)
        // What was finished or saved is never suggested; anime isn't films'.
        assertTrue(all.none { it.title.name == "Interstellar" || it.title.name == "Arrival" }); assertTrue(s.forYou.anime.all.isEmpty())
        assertEquals(tr("Like {1}", "Interstellar"), likeNote(all.first()))
        // Because you watched: what was finished, its own recommendations.
        assertEquals(listOf("Interstellar"), s.forYou.films.rows.map { it.first })
        // Its taste: science fiction, all of it.
        assertEquals("Sci-Fi", s.forYou.films.taste.first().first)
        // Not interested: gone, and gone from Because you watched too; taken back, it comes back.
        val contact = all.first().title
        s.setTaste(contact, false); s.settle(); assertTrue(s.forYou.films.all.none { it.title.key == contact.key }); assertTrue(s.forYou.films.rows.single().second.none { it.title.key == contact.key })
        assertEquals(listOf(contact.key), s.notInterested().map { it.key })
        s.setTaste(contact, null); s.settle(); assertEquals("Contact", s.forYou.films.all.first().title.name)
        // A title page's More like this: the best first and marked, the one seen at the end.
        val (order, marked, seen) = s.forYou.films.arrange(listOf(interstellar, Title("Gravity", "movie/49047", TMDB), contact))
        assertEquals(listOf("Contact", "Gravity", "Interstellar"), order.map { it.name }); assertTrue(contact.key in marked); assertEquals(setOf(interstellar.key), seen)
        // Asked once each, then kept: worked out again without asking TMDB.
        val before = asked.size; s.toggleSaved(arrival); s.toggleSaved(arrival); s.settle(); assertEquals(before, asked.size)
        // Start over: what was said is forgotten.
        s.setTaste(contact, false); s.forgetTaste(); assertTrue(s.notInterested().isEmpty())
    }

    /**
     * Discord "Better recommendations system": one watched and not liked no longer points to anything, whatever source it was watched on;
     * what is like it goes down, or away where nothing liked points to it more. Liked, it counts as much as one finished.
     */
    @Test fun dislikedPointsToNothing() = runBlocking<Unit> {
        val s = Store(platform(ArrayList()), scope); s.start().join(); s.forYou.wait = 0; s.setKeys { it.copy(tmdb = "k") }
        val arrival = Title("Arrival", "movie/329865", TMDB, "p", type = "Movie", year = 2016)
        val interstellar = Title("Interstellar", "movie/157336", TMDB, "p", type = "Movie", year = 2014)
        s.setFilmWatched(arrival, "movie/329865", true); s.setFilmWatched(interstellar, "movie/157336", true); s.settle()
        assertTrue(s.forYou.films.all.any { it.title.name == "Gravity" })
        s.dislikeIt(interstellar, seen = true); s.settle()
        val f = s.forYou.films
        assertEquals(tr("For you will suggest less like it"), s.notice)
        // Only Interstellar pointed to Gravity and the rest; Contact stays for Arrival's sake, after Annihilation now, and says so.
        assertEquals(listOf("Annihilation", "Contact"), f.all.map { it.title.name }); assertEquals(listOf("Arrival"), f.all.last().because)
        assertTrue(f.rows.none { it.first == "Interstellar" })
        assertEquals(listOf("Interstellar"), s.notInterested().map { it.name })
        // Liked instead: back, and among what is liked.
        s.likeIt(interstellar); s.settle()
        assertEquals("Contact", s.forYou.films.all.first().title.name); assertTrue(s.forYou.films.all.any { it.title.name == "Gravity" })
        assertEquals(listOf("Interstellar"), s.notInterested(like = true).map { it.name }); assertTrue(s.notInterested().isEmpty())
        s.likeIt(interstellar); assertNull(s.taste(interstellar))
    }

    /** What a tracker has watched counts as watched here, its low ratings as not liked; what was said here goes before its rating, and what is read there is left alone. */
    @Test fun trackersCount() = runBlocking<Unit> {
        val s = Store(platform(ArrayList()), scope); s.start().join(); s.forYou.wait = 0; s.setKeys { it.copy(tmdb = "k") }
        val arrival = Title("Arrival", "movie/329865", TMDB, "p", type = "Movie", year = 2016)
        val interstellar = Title("Interstellar", "movie/157336", TMDB, "p", type = "Movie", year = 2014)
        fun has(vararg l: Listed) { s.trackers.lists.all = mapOf(Tracker.Trakt to l.toList()); s.settle() }
        has(Listed(arrival, OnList.Completed), Listed(interstellar, OnList.Completed), Listed(Title("Moon", "simkl/1", TRACKED, type = MangaParts.KIND), OnList.Completed, manga = true))
        val names = s.forYou.films.all.map { it.title.name }
        assertEquals("Contact", names.first()); assertTrue("Interstellar" !in names && "Gravity" in names && "Moon" in names)
        has(Listed(arrival, OnList.Completed), Listed(interstellar, OnList.Completed, rating = 3))
        assertEquals(listOf("Annihilation", "Contact"), s.forYou.films.all.map { it.title.name })
        s.setTaste(interstellar, true); s.settle(); assertTrue(s.forYou.films.all.any { it.title.name == "Gravity" })
        // Dropped there: seen, but it points to nothing.
        s.setTaste(interstellar, null); has(Listed(arrival, OnList.Completed), Listed(interstellar, OnList.Dropped))
        assertEquals(setOf("Annihilation", "Contact"), s.forYou.films.all.map { it.title.name }.toSet())
    }

    /** A source's title is TMDB's where its name and year are surely the same; a private space shows nothing and counts nothing. */
    @Test fun scores() {
        val seed = Seed(Title("A", "a", "S/x"), 3.0, 10, true)
        fun c(n: String, g: List<String>, lang: String = "en") = Cand(Title(n, n, TMDB, "p", score = 8.0), g, lang, votes = 100)
        val info = Seeded(0, listOf("Drama"), "ko", listOf(c("Same genre, same language", listOf("Drama"), "ko"), c("Other", listOf("Horror")), c("Adult", listOf("Drama"), "ko").copy(adult = true), c("Seen", listOf("Drama"))))
        val p = rankForYou(listOf(seed to info), emptySet(), mapOf("seen" to listOf(null)), emptySet(), mapOf("Horror" to 3), false, 0)
        assertEquals(listOf("Same genre, same language", "Other"), p.all.map { it.title.name })
        assertTrue(p.saw(Title("Seen", "x", TMDB))); assertFalse(p.saw(Title("Other", "x", TMDB)))
        // Fewer than four: no Because you watched row.
        assertTrue(p.rows.isEmpty())
        assertEquals(listOf("Adult", "Other", "Same genre, same language"), rankForYou(listOf(seed to info), emptySet(), mapOf("seen" to listOf(null)), emptySet(), emptyMap(), true, 0).all.map { it.title.name }.sorted())
    }

    /** What waits to be rated: finished, last first, each title once; not what was said something of, skipped, or rated on a tracker, nor with For you off. */
    @Test fun toRate() = runBlocking<Unit> {
        val s = Store(platform(ArrayList()), scope); s.start().join()
        val films = listOf("Arrival", "Interstellar", "Moon", "Gravity").mapIndexed { i, n -> Title(n, "movie/${i + 1}", TMDB, "p", type = "Movie", year = 2010 + i) }
        for (f in films) { s.setFilmWatched(f, f.url, true); delay(5) }
        fun names() = s.toRate().map { it.title.name }
        assertEquals(listOf("Gravity", "Moon", "Interstellar", "Arrival"), names())
        s.rate(films[3], true); s.rate(films[2], false); s.rate(films[1], null)
        assertEquals(listOf("Arrival"), names()); assertEquals(listOf(true, false, null, null), listOf(3, 2, 1, 0).map { s.saidOf(films[it]) })
        assertEquals(listOf("Gravity"), s.notInterested(true).map { it.name }); assertEquals(listOf("Moon"), s.notInterested().map { it.name })
        // The same film of another source is the same title.
        s.rate(Title("Arrival", "x/9", "Other", "p", type = "Movie", year = 2010), true); assertTrue(names().isEmpty())
        s.forgetTaste(); assertEquals(4, names().size)
        s.setForYou(false); assertTrue(names().isEmpty())
    }
}
