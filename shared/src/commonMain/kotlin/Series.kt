package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.*

/**
 * A film's series: TMDB's collection of it and its sequels ("collection/9485", The Fast and the Furious Collection), or a universe
 * of several ([universes], "universe/mcu"). Its name is as TMDB, or the universe, writes it.
 */
@Immutable data class FilmSeries(val id: String, val name: String, val poster: String? = null, val backdrop: String? = null) {
    val universe get() = id.startsWith("universe/")
}

/** A series' films, in the order they came out, with its pictures as its own page has them. */
@Immutable data class SeriesFilms(val series: FilmSeries, val films: List<Title>)

/**
 * A universe: films of several of TMDB's collections, or those with one of its keywords (its own films in it too, not only sequels),
 * found by [words] in a search. TMDB has no collection so big: "The Avengers Collection" is four films of the Marvel one.
 */
class Universe(val slug: String, val name: String, val words: List<String>, val keywords: List<Int> = emptyList(), val collections: List<Int> = emptyList()) {
    val series get() = FilmSeries("universe/$slug", name)
}

/** The universes the app knows: few, and only where TMDB's collections are each a part of one. */
val universes = listOf(
    Universe("mcu", "Marvel Cinematic Universe", listOf("marvel", "mcu", "avengers", "marvel cinematic universe"), keywords = listOf(180547)),
    Universe("dceu", "DC Extended Universe", listOf("dc", "dceu", "dc extended universe", "justice league", "dc comics"), keywords = listOf(229266)),
    Universe("dcu", "DC Universe", listOf("dc", "dcu", "dc universe", "dc comics"), keywords = listOf(312528)),
    Universe("monsterverse", "MonsterVerse", listOf("monsterverse", "godzilla", "kong"), keywords = listOf(380322)),
    Universe("wizarding", "Wizarding World", listOf("wizarding world", "harry potter", "fantastic beasts", "hogwarts"), collections = listOf(1241, 435259)),
    Universe("middle-earth", "Middle-earth", listOf("middle earth", "lord of the rings", "lotr", "hobbit", "tolkien"), collections = listOf(119, 121938)),
    Universe("conjuring", "The Conjuring Universe", listOf("conjuring", "annabelle", "the nun"), collections = listOf(313086, 402074, 968052)),
    Universe("x-men", "X-Men Universe", listOf("x men", "xmen", "wolverine", "deadpool"), collections = listOf(748, 453993, 448150)),
)

/** Words alone, lower case, "&" as "and": "Fast & Furious!" is "fast and furious". */
private fun wordsOf(s: String) = s.replace("&", " and ").lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ")

/** The universes [query] names: one of their words is in it ("marvel movies", "dc films"), or it is the start of one of them ("harry pot"). */
fun universesNamed(query: String): List<Universe> {
    val q = wordsOf(query)
    if (q.length < 2) return emptyList()
    return universes.filter { u -> u.words.any { w -> val p = wordsOf(w); " $q ".contains(" $p ") || q.length >= 4 && p.startsWith(q) } }
}

/** Words that say nothing of which series: "the fast and furious movies" is "fast furious". */
private val idle = setOf("the", "and", "of", "a", "an", "movie", "movies", "film", "films", "collection", "series", "saga", "all")

/** TMDB's collections found by [query] worth offering: every word searched for is in their name ("fast and furious" finds The Fast and the Furious Collection); a few. */
fun collectionsNamed(query: String, found: List<FilmSeries>): List<FilmSeries> {
    val q = wordsOf(query).split(' ').filter { it.isNotEmpty() && it !in idle }
    if (q.isEmpty() || q.sumOf { it.length } < 3) return emptyList()
    return found.filter { s -> val n = wordsOf(s.name).split(' ').toSet(); s.poster != null && q.all { it in n } }.take(4)
}

/** Whether [a] and [b] name the same films: "Fast & Furious" and The Fast and the Furious Collection. Marvel and the Marvel Cinematic Universe don't. */
fun sameSeries(a: String, b: String): Boolean {
    fun told(s: String) = wordsOf(s).split(' ').filter { it.isNotEmpty() && it !in idle }
    return told(a).let { it.isNotEmpty() && it == told(b) }
}

/** The series [o], TMDB's details of a film with its keywords appended, belongs to: its collection, then the universes it is in. */
fun seriesIn(o: JsonObject, art: String): List<FilmSeries> {
    fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
    fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
    val c = o["belongs_to_collection"] as? JsonObject
    val own = c?.i("id")?.let { id -> FilmSeries("collection/$id", c.s("name") ?: return@let null, c.s("poster_path")?.let { art + "w342" + it }, c.s("backdrop_path")?.let { art + "w1280" + it }) }
    val kw = (o["keywords"] as? JsonObject)?.let { k -> ((k["keywords"] ?: k["results"]) as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.intOrNull } }.orEmpty().toSet()
    val cid = c?.i("id")
    return listOfNotNull(own) + universes.filter { u -> u.keywords.any { it in kw } || cid != null && cid in u.collections }.map { it.series }
}

/** Where [film] is in [films]: by its TMDB id ("movie/603"); 0 where it isn't. */
fun partOf(films: List<Title>, tmdbId: String?) = if (tmdbId == null) 0 else films.indexOfFirst { it.url == "movie/$tmdbId" } + 1

/** "2001–2023", or one year, from the films that have one. */
fun yearsOf(films: List<Title>): String? {
    val y = films.mapNotNull { it.year }
    if (y.isEmpty()) return null
    return if (y.min() == y.max()) "${y.min()}" else "${y.min()}–${y.max()}"
}
