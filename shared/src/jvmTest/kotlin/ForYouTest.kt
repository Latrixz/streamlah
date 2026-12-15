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
}
