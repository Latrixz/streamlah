package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/**
 * What Explore can show, each a catalog of its own, in the order of the switch at its top: the Nuvio collection, the Stremio add-ons'
 * catalogs, and each tracker's. [id] is as it is kept in the person's settings ("explore" was TMDB's before the others came).
 */
enum class Catalog(val id: String, val tracker: Tracker?) {
    Nuvio("nuvio", null), Addons("addons", null), Trakt("trakt", Tracker.Trakt), Simkl("simkl", Tracker.Simkl), Tmdb("explore", Tracker.Tmdb), AniList("anilist", Tracker.AniList), Mal("mal", Tracker.Mal), Baka("mangabaka", Tracker.MangaBaka);
    /** On the switch: a service's name stays its own. */
    val label get() = when (this) { Nuvio -> "Nuvio"; Addons -> tr("Add-ons"); else -> tracker!!.label }
    /** It has something of [k]. */
    fun has(k: Exploring) = when (this) {
        Nuvio, Trakt -> k == Exploring.Films; Addons, Simkl -> k == Exploring.Films || k == Exploring.Anime
        Tmdb -> k.tmdb; AniList -> !k.tmdb; Mal -> !k.tmdb; Baka -> k == Exploring.Manga || k == Exploring.Novels
    }
    /** Asked of its own service, not TMDB's or AniList's: [Catalogs] reads it. */
    val apart get() = this == Trakt || this == Simkl || this == Mal || this == Baka
    /** This build can ask it: Trakt and MyAnimeList want the app's own number there. Simkl's files and MangaBaka are open to all. */
    val usable get() = when (this) { Trakt, Mal -> tracker!!.client.isNotEmpty(); else -> true }
    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id }
        /** What shows [k] where nothing else does. */
        fun own(k: Exploring) = if (k.tmdb) Tmdb else AniList
    }
}

/** Explore's catalogs, as the person has them: more of it goes here, as [Prefs] has as many fields as a JVM method takes. Synced. */
@Serializable @Immutable data class ExploreLook(
    /** Those turned on ([Catalog.id]); none kept: the one [Prefs.exploreFrom] says, as before there were several ([catalogsOn]). */
    val on: Set<String> = emptySet(),
    /** The one last looked at for anime, manga and novels ([Exploring]'s names); films and shows' is [Prefs.exploreFrom]. */
    val from: Map<String, String> = emptyMap(),
    /** The person's own lists on the trackers they are signed in to, first in each tracker's catalog. */
    val mine: Boolean = true,
)

/** The catalogs turned on. */
fun Prefs.catalogsOn(): Set<Catalog> = explorer.on.mapNotNullTo(LinkedHashSet()) { Catalog.of(it) }.ifEmpty { when (exploreFrom) {
    "addons" -> setOf(Catalog.Addons); "explore" -> setOf(Catalog.Tmdb, Catalog.AniList); else -> setOf(Catalog.Nuvio, Catalog.AniList)
} }
/** [c] turned on or off. Films and shows always keep one, and so do anime: TMDB's or AniList's in place of the last, or where that is the last, it stays (TMDB's gives way to the collection). */
fun Prefs.withCatalog(c: Catalog, on: Boolean): Prefs {
    var next = catalogsOn().let { if (on) it + c else it - c }
    if (next.none { it.has(Exploring.Films) }) next = next + (if (c == Catalog.Tmdb) Catalog.Nuvio else Catalog.Tmdb)
    if (next.none { it.has(Exploring.Anime) }) next = next + Catalog.AniList
    return copy(explorer = explorer.copy(on = next.mapTo(LinkedHashSet()) { it.id }))
}
/** Those there are for [k], of the ones turned on: the collection and the add-ons only where there are any ([nuvio], [addons]). In a private space for adults ([adult]) its own alone. */
fun Prefs.catalogsFor(k: Exploring, nuvio: Boolean, addons: Boolean, adult: Boolean = false): List<Catalog> {
    val own = listOf(Catalog.own(k)); if (adult) return own
    val on = catalogsOn()
    return Catalog.entries.filter { it in on && it.has(k) && it.usable && (it != Catalog.Nuvio || nuvio) && (it != Catalog.Addons || addons) }.ifEmpty { own }
}
/** The one of [there] that [k] shows: the one last looked at, else the collection, else TMDB's or AniList's. */
fun Prefs.catalogShown(k: Exploring, there: List<Catalog>): Catalog {
    val want = Catalog.of(explorer.from[k.name] ?: exploreFrom).let { if (it == Catalog.Tmdb || it == Catalog.AniList) Catalog.own(k) else it }
    return listOf(want, Catalog.Nuvio, Catalog.own(k)).firstOrNull { it in there } ?: there.first()
}
/** [k] shows [c] from now; the ones turned on stay as they are. */
fun Prefs.showing(k: Exploring, c: Catalog): Prefs {
    val look = explorer.copy(on = catalogsOn().mapTo(LinkedHashSet()) { it.id })
    return if (k == Exploring.Films) copy(exploreFrom = c.id, explorer = look) else copy(explorer = look.copy(from = look.from + (k.name to c.id)))
}
/** [o] with an older app's "exploreSwitch" (a version before [ExploreLook]) put into "explorer": on, all there were are turned on, unless [mine] says which already. */
fun exploreSwitchMoved(o: JsonObject, mine: JsonObject): JsonObject {
    val switch = o["exploreSwitch"] ?: return o
    val rest = JsonObject(o - "exploreSwitch"); val had = (mine["explorer"] as? JsonObject).orEmpty()
    if ((switch as? JsonPrimitive)?.booleanOrNull != true || "explorer" in o || (had["on"] as? JsonArray)?.isNotEmpty() == true) return rest
    val all = listOf(Catalog.Nuvio, Catalog.Addons, Catalog.Tmdb, Catalog.AniList)
    return JsonObject(rest + ("explorer" to JsonObject(had + ("on" to JsonArray(all.map { JsonPrimitive(it.id) })))))
}

// What each can be narrowed by: Explore's words for it, and that service's own.

private fun slug(s: String) = s.lowercase().replace(' ', '-')
private val simklFilms = genres.keys.associateWith { when (it) { "Sci-Fi" -> "science-fiction"; "Kids" -> "children"; "Music" -> "music"; else -> slug(it) } }
/** Films and shows have files of their own there: the genres only one has. */
private val simklNoFilms = setOf("Kids", "Reality"); private val simklNoShows = setOf("Music")
private val simklAnime = (animeGenres - setOf(HENTAI, "Mahou Shoujo")).associateWith(::slug)
private val simklTopics = mapOf("Isekai" to "isekai", "Reincarnation" to "reincarnation", "Boys' love" to "shounen-ai", "Girls' love" to "shoujo-ai", "School life" to "school", "Idols" to "idol", "Martial arts" to "martial-arts",
    "Military" to "military", "Magic" to "magic", "Superpowers" to "super-power", "Vampires" to "vampire", "Shounen" to "shounen", "Shoujo" to "shoujo", "Seinen" to "seinen", "Josei" to "josei")
private val simklFormats = mapOf("TV" to "tv", "MOVIE" to "movie", "OVA" to "ova", "ONA" to "ona", "SPECIAL" to "special")
private val simklStatuses = mapOf("RELEASING" to "ongoing", "FINISHED" to "ended")
private val traktGenres = genres.keys.associateWith { when (it) { "Sci-Fi" -> "science-fiction"; "Kids" -> "children"; else -> slug(it) } }
private val malGenres = (animeGenres - HENTAI).associateWith { if (it == "Thriller") "Suspense" else it }
private val malTopics = mapOf("Isekai" to "Isekai", "Reincarnation" to "Reincarnation", "Time travel" to "Time Travel", "Villainess" to "Villainess", "Boys' love" to "Boys Love", "Girls' love" to "Girls Love", "School life" to "School", "Office life" to "Workplace",
    "Survival" to "Survival", "Martial arts" to "Martial Arts", "Military" to "Military", "Superpowers" to "Super Power", "Video games" to "Video Game", "Vampires" to "Vampire", "Shounen" to "Shounen", "Shoujo" to "Shoujo", "Seinen" to "Seinen", "Josei" to "Josei")
private val malFormats = mapOf("TV" to listOf("tv"), "MOVIE" to listOf("movie"), "OVA" to listOf("ova"), "ONA" to listOf("ona"), "SPECIAL" to listOf("special", "tv_special"), "MANGA" to listOf("manga", "manhwa", "manhua", "oel"), "ONE_SHOT" to listOf("one_shot"))
private val malStatuses = mapOf("RELEASING" to listOf("currently_airing", "currently_publishing"), "FINISHED" to listOf("finished_airing", "finished"), "NOT_YET_RELEASED" to listOf("not_yet_aired", "not_yet_published"), "HIATUS" to listOf("on_hiatus"), "CANCELLED" to listOf("discontinued"))

/** The genres, topics, formats and statuses [this] can be narrowed by, for [k], in Explore's words; null: all of them, as TMDB's and AniList's. */
fun Catalog.genresOf(k: Exploring): Set<String>? = when (this) { Catalog.Trakt -> traktGenres.keys; Catalog.Simkl -> if (k == Exploring.Anime) simklAnime.keys else simklFilms.keys; Catalog.Mal -> malGenres.keys; Catalog.Baka -> bakaGenres.keys + HENTAI; else -> null }
fun Catalog.topicsOf(k: Exploring): Set<String>? = when (this) { Catalog.Trakt -> emptySet(); Catalog.Simkl -> if (k == Exploring.Anime) simklTopics.keys else emptySet(); Catalog.Mal -> malTopics.keys; Catalog.Baka -> bakaTopics; else -> null }
fun Catalog.formatsOf(): Set<String>? = when (this) { Catalog.Simkl -> simklFormats.keys; Catalog.Mal -> malFormats.keys; Catalog.Baka -> emptySet(); else -> null }
fun Catalog.statusesOf(): Set<String>? = when (this) { Catalog.Simkl -> simklStatuses.keys; Catalog.Mal -> malStatuses.keys; else -> null }
/** [this] without what [c] can't be narrowed by: chosen in another catalog, it waits there. */
fun Seek.on(c: Catalog, k: Exploring): Seek = if (!c.apart) (if (k == Exploring.Novels) copy(language = null) else this) else copy(
    genre = genre?.takeIf { it in c.genresOf(k)!! }, topic = topic?.takeIf { it in c.topicsOf(k)!! },
    language = language?.takeIf { k.tmdb || c == Catalog.Baka && it in bakaLanguages }, format = format?.takeIf { c.formatsOf()?.contains(it) != false }, status = status?.takeIf { c.statusesOf()?.contains(it) != false },
)

private fun JsonObject?.s(k: String) = (this?.get(k) as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject?.i(k: String) = (this?.get(k) as? JsonPrimitive)?.doubleOrNull?.toInt()
private fun JsonObject?.d(k: String) = (this?.get(k) as? JsonPrimitive)?.doubleOrNull
private fun JsonObject?.o(k: String) = this?.get(k) as? JsonObject
private fun JsonObject?.all(k: String) = (this?.get(k) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
private fun JsonObject?.words(k: String) = (this?.get(k) as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

/** One of Simkl's trending files' titles: what it is narrowed by, beside it. */
class SimklTitle(val title: Title, val genres: Set<String>, val language: String?, val country: String?, val format: String?, val status: String?, val season: String?, val page: String?)

/** One of [kind] ("movies", "tv", "anime") in Simkl's files; null for what Explore couldn't open, and what is for adults. */
fun simklTitle(o: JsonObject, kind: String): SimklTitle? {
    val name = o.s("title") ?: return null; val ids = o.o("ids"); val anime = kind == "anime"
    val genres = o.words("genres").mapTo(HashSet(), ::slug)
    if ("hentai" in genres || "erotica" in genres) return null
    val tmdb = ids.s("tmdb")?.toIntOrNull(); val ani = ids.s("anilist")?.toIntOrNull(); val film = kind == "movies" || o.s("anime_type") == "movie"
    val poster = o.s("poster")?.let { "https://simkl.in/posters/${it}_m.jpg" }
    // "10/30/2026"
    val year = o.s("release_date")?.takeLast(4)?.toIntOrNull(); val score = o.o("ratings")?.o("simkl").d("rating")?.takeIf { it > 0 }
    val title = when {
        anime && ani != null -> Title(name, "$ani", ANILIST, poster, null, if (film) "AnimeMovie" else "Anime", year, score)
        tmdb != null -> Title(name, (if (film) "movie/" else "tv/") + tmdb, TMDB, poster, null, if (film) "Movie" else "TvSeries", year, score)
        else -> return null
    }
    return SimklTitle(title, genres, o.s("original_language"), o.s("country"), o.s("anime_type"), o.s("status"), o.s("season_name_year")?.substringBefore(' ')?.uppercase(), o.s("url")?.let { "https://simkl.com$it" })
}
/** [x] is what [s] asks for. */
fun simklFits(x: SimklTitle, s: Seek, anime: Boolean): Boolean {
    val genre = s.genre?.let { if (anime) simklAnime[it] else simklFilms[it] }; val topic = s.topic?.let { simklTopics[it] }
    return (genre == null || genre in x.genres) && (topic == null || topic in x.genres) && (s.year == null || x.title.year == s.year) && (s.rating == null || (x.title.score ?: 0.0) >= s.rating) &&
        (s.language == null || x.language.equals(s.language, true)) && (s.country == null || x.country.equals(s.country, true)) &&
        (s.format == null || x.format == simklFormats[s.format]) && (s.status == null || x.status == simklStatuses[s.status]) && (s.season == null || x.season == s.season)
}
/** One of Trakt's films or shows, alone or in what was counted of it ({"watchers": 5, "show": {…}}); null for what TMDB doesn't know. */
fun traktTitle(x: JsonObject, film: Boolean): Title? {
    val o = x.o(if (film) "movie" else "show") ?: x
    val tmdb = o.o("ids").i("tmdb") ?: return null
    val poster = o.o("images").words("poster").firstOrNull()?.let { if (it.startsWith("http")) it else "https://$it" }
    return Title(o.s("title") ?: return null, (if (film) "movie/" else "tv/") + tmdb, TMDB, poster, null, if (film) "Movie" else "TvSeries", o.i("year"), o.d("rating")?.takeIf { it > 0 }?.let { kotlin.math.round(it * 10) / 10 })
}
/** How Trakt is asked for [s]. */
fun traktFilters(s: Seek) = listOfNotNull(s.genre?.let { "genres=${traktGenres[it]}" }, s.year?.let { "years=$it" }, s.rating?.let { "ratings=${it * 10}-100" }, s.language?.let { "languages=${if (it == "cn") "zh" else it}" }, s.country?.let { "countries=${it.lowercase()}" })
    .joinToString("") { "&$it" }
/** One of MyAnimeList's ([o], its "node"): by AniList's number ([ani]) where it is known, else by its name alone. */
fun malTitle(o: JsonObject, manga: Boolean, ani: Int?): Title? {
    val id = o.i("id") ?: return null; val name = o.o("alternative_titles").s("en") ?: o.s("title") ?: return null; val of = o.s("media_type")
    val kind = if (!manga) (if (of == "movie") "AnimeMovie" else "Anime") else if (of == "novel" || of == "light_novel") NovelParts.KIND else MangaParts.KIND
    val poster = o.o("main_picture").let { it.s("large") ?: it.s("medium") }; val year = o.o("start_season").i("year") ?: o.s("start_date")?.take(4)?.toIntOrNull()
    return if (ani != null) Title(name, "$ani", ANILIST, poster, null, kind, year, o.d("mean")) else Title(name, (if (manga) "mal-manga/" else "mal/") + id, TRACKED, poster, null, kind, year, o.d("mean"))
}
/** [o] (MyAnimeList's) is what [s] asks for, and of [k]: its novels are among its manga. */
fun malFits(o: JsonObject, s: Seek, k: Exploring): Boolean {
    val of = o.s("media_type"); val novel = of == "novel" || of == "light_novel"
    if (k == Exploring.Novels && !novel || k == Exploring.Manga && novel) return false
    val g = o.all("genres").mapNotNullTo(HashSet()) { it.s("name") }; val year = o.o("start_season").i("year") ?: o.s("start_date")?.take(4)?.toIntOrNull()
    // Its girls' and boys' idols are two.
    val topic = s.topic == null || malTopics[s.topic] in g
    return (s.genre == null || malGenres[s.genre] in g) && topic && (s.year == null || year == s.year) && (s.rating == null || (o.d("mean") ?: 0.0) >= s.rating) && (s.format == null || of in malFormats[s.format].orEmpty()) &&
        (s.status == null || o.s("status") in malStatuses[s.status].orEmpty()) && (s.season == null || o.o("start_season").s("season").equals(s.season, true))
}

/** Which of [all] (a tracker's lists) are planned and of [k], newest first. */
fun plannedIn(all: List<Listed>, k: Exploring): List<Listed> = all.filter { x ->
    val anime = x.title.type == "Anime" || x.title.type == "AnimeMovie" || x.title.type == "OVA"
    x.shelf == OnList.Planning && when (k) { Exploring.Films -> !x.manga && !anime; Exploring.Anime -> !x.manga && anime; Exploring.Manga -> x.manga && !x.novel; Exploring.Novels -> x.manga && x.novel; Exploring.Shorts -> false }
}.sortedByDescending { it.at }.distinctBy { it.title.url }

/** AniList's numbers for MyAnimeList's, fifty to a page, all pages in one question. */
internal suspend fun aniIds(platform: Platform, mal: List<Int>, manga: Boolean = false, /** Those it answered about, known there or not. */ answered: (List<Int>) -> Unit = {}): Map<Int, Int> {
    val out = HashMap<Int, Int>()
    for (group in mal.distinct().chunked(500)) {
        val q = "{" + group.chunked(50).withIndex().joinToString(" ") { (i, c) -> "p$i:Page(perPage:50){media(idMal_in:[${c.joinToString(",")}],type:${if (manga) "MANGA" else "ANIME"}){id idMal}}" } + "}"
        val a = runCatching { withTimeout(20_000) { platform.send("https://graphql.anilist.co", mapOf("Content-Type" to "application/json", "Accept" to "application/json"), buildJsonObject { put("query", q) }.toString()) } }.getOrElse { if (it is CancellationException && it !is TimeoutCancellationException) throw it; null }
        val d = a?.takeIf { it.ok }?.let { runCatching { (Json.parseToJsonElement(it.text) as? JsonObject).o("data") }.getOrNull() } ?: continue
        for (p in d.values) for (m in (p as? JsonObject).all("media")) { val id = m.i("id"); val idMal = m.i("idMal"); if (id != null && idMal != null) out[idMal] = id }
        answered(group)
    }
    return out
}

/**
 * Trakt's, Simkl's and MyAnimeList's own catalogs, for Explore, no sign-in needed; and what Trakt recommends to a person signed in.
 * Their titles are TMDB's and AniList's, by the numbers each service gives, so their pages, sources and lists are as Explore's own.
 */
class Catalogs(private val platform: Platform, private val scope: CoroutineScope) {
    /** The person's logins, once there are any to ask with. */
    var trackers: Trackers? = null
    private val agent = "User-Agent" to "streamlah/${platform.version}"

    /** The rows of [c] for [k] with [s] chosen, told as they come ([told]); throws where none could be read. */
    suspend fun rows(c: Catalog, k: Exploring, s: Seek, told: (List<ExploreRow>) -> Unit) = when (c) {
        Catalog.Trakt -> trakt(s, told); Catalog.Simkl -> simkl(k, s, told); Catalog.Mal -> mal(k, s, told); Catalog.Baka -> baka(k, s, told); else -> error("not one of these")
    }
    private suspend fun get(url: String, vararg head: Pair<String, String>): JsonElement = withContext(Dispatchers.Default) {
        val a = withTimeout(30_000) { platform.send(url, mapOf(agent, *head), null) }
        if (!a.ok) throw EngineError(tr("The server answered {1}", a.code))
        Json.parseToJsonElement(a.text)
    }
    /** First pages asked for together, each a row as it comes, in [defs]' order; those that come back empty or fail are left out. */
    private suspend fun <D> firsts(defs: List<D>, told: (List<ExploreRow>) -> Unit, page: suspend (D) -> Page, row: (D, Page) -> ExploreRow) = coroutineScope {
        var wrong: Throwable? = null; val out = ArrayList<ExploreRow>()
        for ((d, f) in defs.map { d -> d to async { runCatching { page(d) } } }) {
            val p = f.await().getOrElse { if (it is CancellationException && it !is TimeoutCancellationException) throw it; wrong = it; null } ?: continue
            if (p.items.isNotEmpty()) { out += row(d, p); told(out.toList()) }
        }
        if (out.isEmpty()) wrong?.let { throw it }
    }

    // Trakt

    private class Def(val name: String, val film: Boolean, val path: String)
    private suspend fun traktPage(d: Def, s: Seek, n: Int): Page {
        val got = (get("https://api.trakt.tv/${if (d.film) "movies" else "shows"}/${d.path}?page=$n&limit=$PAGE&extended=full${traktFilters(s)}", "trakt-api-version" to "2", "trakt-api-key" to TrackerIds.trakt, "Content-Type" to "application/json") as? JsonArray).orEmpty()
        return Page(got.mapNotNull { x -> (x as? JsonObject)?.let { traktTitle(it, d.film) } }.filter { it.poster != null }, got.size >= PAGE)
    }
    private suspend fun trakt(s: Seek, told: (List<ExploreRow>) -> Unit) {
        val defs = listOf(Def(tr("Trending films"), true, "trending"), Def(tr("Trending shows"), false, "trending"), Def(tr("Popular films"), true, "popular"), Def(tr("Popular shows"), false, "popular"),
            Def(tr("Most watched films this week"), true, "watched/weekly"), Def(tr("Most watched shows this week"), false, "watched/weekly"), Def(tr("Most anticipated films"), true, "anticipated"), Def(tr("Most anticipated shows"), false, "anticipated"))
            // What isn't out yet has no scores.
            .filter { s.rating == null || it.path != "anticipated" }
        firsts(defs, told, { traktPage(it, s, 1) }) { d, p -> ExploreRow(d.name, Pager(scope, p) { n -> traktPage(d, s, n) }, "Trakt") }
    }
    /** What Trakt recommends the person: films and shows in turn; empty until it has come, and where they aren't signed in. */
    var picks by mutableStateOf<List<Title>>(emptyList()); private set
    private var picksOf: Pair<String, Long>? = null
    suspend fun loadPicks() {
        val t = trackers ?: return; val who = if (t.hushed()) null else t.logins[Tracker.Trakt]?.token
        if (who == null) { picks = emptyList(); picksOf = null; return }
        picksOf?.let { (w, at) -> if (w == who && platform.now() - at < HOUR) return else if (w != who) picks = emptyList() }
        picksOf = who to platform.now()
        suspend fun ask(film: Boolean) = t.ask(Tracker.Trakt, "https://api.trakt.tv/recommendations/${if (film) "movies" else "shows"}?limit=40&ignore_collected=true&ignore_watchlisted=true&extended=full", null)?.takeIf { it.ok }?.let { a ->
            withContext(Dispatchers.Default) { runCatching { (Json.parseToJsonElement(a.text) as? JsonArray).orEmpty().mapNotNull { x -> (x as? JsonObject)?.let { traktTitle(it, film) } }.filter { it.poster != null } }.getOrNull() } }
        val (films, shows) = coroutineScope { val a = async { ask(true) }; val b = async { ask(false) }; a.await() to b.await() }
        // Not kept as asked where it couldn't be: the next look asks again.
        if (films == null && shows == null) picksOf = null else picks = inTurn(films.orEmpty(), shows.orEmpty())
    }
    private fun inTurn(a: List<Title>, b: List<Title>) = (0 until maxOf(a.size, b.size)).flatMap { listOfNotNull(a.getOrNull(it), b.getOrNull(it)) }.distinctBy { it.url }

    // Simkl: files of what is most watched there, open to all and not counted against the app.

    private val files = HashMap<String, Pair<Long, Map<String, List<SimklTitle>>>>(); private val reading = Mutex()
    private val pages = HashMap<String, String>()
    /** [t]'s own page on Simkl, where it came from there: Simkl asks for a way to it. */
    fun simklPage(t: Title): String? = pages[t.key]
    /** One of its files, by kind; kept an hour, as it is there, the last few of them. */
    private suspend fun file(name: String, kind: String? = null): Map<String, List<SimklTitle>> = reading.withLock {
        files[name]?.let { (at, got) -> if (platform.now() - at < HOUR) return@withLock got }
        val by = if (TrackerIds.simkl.isEmpty()) "" else "?client_id=${TrackerIds.simkl}&app-name=streamlah&app-version=${platform.version}"
        val d = get("https://data.simkl.in/discover/trending/$name.json$by")
        val got = withContext(Dispatchers.Default) {
            val lists = if (kind != null) mapOf(kind to d as? JsonArray) else listOf("movies", "tv", "anime").associateWith { (d as? JsonObject)?.get(it) as? JsonArray }
            lists.mapValues { (k, l) -> l.orEmpty().mapNotNull { x -> (x as? JsonObject)?.let { simklTitle(it, k) } }.distinctBy { it.title.key } }
        }
        while (files.size >= 6) files.remove(files.entries.minBy { it.value.first }.key)
        files[name] = platform.now() to got
        for (l in got.values) for (x in l) x.page?.let { pages[x.title.key] = it }
        got
    }
    private suspend fun simkl(k: Exploring, s: Seek, told: (List<ExploreRow>) -> Unit) {
        val anime = k == Exploring.Anime
        fun cut(all: List<Title>, n: Int) = Page(all.drop((n - 1) * PAGE).take(PAGE), all.size > n * PAGE)
        class Row(val name: String, val all: suspend () -> List<Title>)
        suspend fun of(file: String, kind: String) = file(file)[kind].orEmpty().map { it.title }
        // Its name is in each row's, as Simkl asks.
        val main = if (s.any) {
            // The five hundred of the month, of the genre (or an anime's topic) where one is chosen; narrowed here by the rest.
            suspend fun month(kind: String): List<Title> {
                val g = if (anime) s.topic?.let { simklTopics[it] } ?: s.genre?.let { simklAnime[it] } else s.genre?.let { simklFilms[it] }
                return file(if (g != null) "$kind/genre/${g}_month_500" else "$kind/month_500", kind)[kind].orEmpty().filter { simklFits(it, s, anime) }.map { it.title }
            }
            if (anime) listOf(Row(tr("Simkl Trending This Month")) { month("anime") })
            else listOfNotNull(if (s.genre in simklNoFilms) null else Row(tr("Simkl Trending This Month: films")) { month("movies") }, if (s.genre in simklNoShows) null else Row(tr("Simkl Trending This Month: shows")) { month("tv") })
        } else if (anime) listOf(Row(tr("Simkl Trending Today")) { of("today_100", "anime") }, Row(tr("Simkl Trending This Week")) { of("week_100", "anime") }, Row(tr("Simkl Trending This Month")) { of("month_100", "anime") })
        else listOf(Row(tr("Simkl Trending Today: films")) { of("today_100", "movies") }, Row(tr("Simkl Trending Today: shows")) { of("today_100", "tv") }, Row(tr("Simkl Trending This Week: films")) { of("week_100", "movies") }, Row(tr("Simkl Trending This Week: shows")) { of("week_100", "tv") })
        var shown = emptyList<ExploreRow>()
        firsts(main, { shown = it; told(it) }, { cut(it.all(), 1) }) { r, p -> ExploreRow(r.name, Pager(scope, p) { n -> cut(r.all(), n) }) }
        if (s.any) return
        // Genres after them, each its own file: asked for only once its row is reached.
        val later = if (anime) listOf("Action", "Romance", "Fantasy", "Comedy", "Slice of Life", "Sports").map { g -> tr(g) to suspend { file("anime/genre/${simklAnime[g]}_month_500", "anime")["anime"].orEmpty().map { it.title } } }
            else listOf(tr("Korean dramas") to suspend { file("tv/genre/korean-drama_month_500", "tv")["tv"].orEmpty().map { it.title } }) +
                listOf("Action", "Comedy", "Romance", "Horror", "Sci-Fi", "Animation").map { g -> tr(g) to suspend { inTurn(file("movies/genre/${simklFilms[g]}_month_500", "movies")["movies"].orEmpty().map { it.title }, file("tv/genre/${simklFilms[g]}_month_500", "tv")["tv"].orEmpty().map { it.title }) } }
        told(shown + later.map { (name, all) -> ExploreRow(tr("Popular on Simkl: {1}", name), Pager(scope, null) { n -> cut(all(), n) }) })
    }

    // MyAnimeList

    /** AniList's numbers for its own; null: AniList hasn't it, and isn't asked again. */
    private val known = HashMap<Pair<Boolean, Int>, Int?>()
    private suspend fun malNodes(path: String, n: Int, many: Int): List<JsonObject> {
        val fields = "alternative_titles,start_season,start_date,mean,media_type,status,genres,main_picture"
        return (get("https://api.myanimelist.net/v2/$path&limit=$many&offset=${(n - 1) * many}&fields=$fields", "X-MAL-CLIENT-ID" to TrackerIds.mal) as? JsonObject).all("data").mapNotNull { it.o("node") }
    }
    private suspend fun malTitles(nodes: List<JsonObject>, manga: Boolean): List<Title> {
        // Explore opens them by AniList's number; asked for all of them together, once.
        val new = nodes.mapNotNull { it.i("id") }.filter { (manga to it) !in known }
        if (new.isNotEmpty()) {
            val asked = ArrayList<Int>()
            for ((mal, ani) in aniIds(platform, new, manga) { asked += it }) known[manga to mal] = ani
            for (mal in asked) if (manga to mal !in known) known[manga to mal] = null
        }
        return nodes.mapNotNull { malTitle(it, manga, known[manga to it.i("id")]) }
    }
    private suspend fun mal(k: Exploring, s: Seek, told: (List<ExploreRow>) -> Unit) = coroutineScope {
        val manga = k != Exploring.Anime
        val (y, m) = platform.today().split("-").let { it[0].toInt() to it[1].toInt() }; val season = listOf("winter", "spring", "summer", "fall")[(m - 1) / 3]
        val defs = when (k) {
            Exploring.Anime -> listOfNotNull(
                // A season with its year is a list of its own there.
                if (s.season != null && s.year != null) tr("Popular") to "anime/season/${s.year}/${s.season.lowercase()}?sort=anime_num_list_users" else tr("Popular") to "anime/ranking?ranking_type=bypopularity",
                tr("Airing now") to "anime/ranking?ranking_type=airing", tr("Best of this season") to "anime/season/$y/$season?sort=anime_score",
                tr("Best rated") to "anime/ranking?ranking_type=all", tr("Films") to "anime/ranking?ranking_type=movie", tr("Coming soon") to "anime/ranking?ranking_type=upcoming",
            ).let { l -> if (s.any) listOf(l[0], l[3]) else listOf(l[1], l[2], l[0], l[3], l[4], l[5]) }
            Exploring.Novels -> listOf(tr("Light novels") to "manga/ranking?ranking_type=lightnovels", tr("Best rated") to "manga/ranking?ranking_type=novels")
            else -> listOf(tr("Popular") to "manga/ranking?ranking_type=bypopularity", tr("Best rated") to "manga/ranking?ranking_type=manga", tr("Manhwa") to "manga/ranking?ranking_type=manhwa", tr("Manhua") to "manga/ranking?ranking_type=manhua")
        }
        // Its lists take no filters: with any chosen, each is read five hundred at a time and sifted here.
        val many = if (s.any) 500 else PAGE
        suspend fun nodes(path: String, n: Int) = malNodes(path, n, many).let { l -> l.filter { malFits(it, s, k) } to (l.size >= many) }
        var wrong: Throwable? = null
        val got = defs.map { d -> d to async { runCatching { nodes(d.second, 1) } } }.mapNotNull { (d, f) -> f.await().getOrElse { if (it is CancellationException && it !is TimeoutCancellationException) throw it; wrong = it; null }?.let { d to it } }.filter { it.second.first.isNotEmpty() }
        if (got.isEmpty()) wrong?.let { throw it }
        // Those of every row in one question to AniList; a long row's rest as it is.
        malTitles(got.flatMap { it.second.first.take(PAGE * 2) }.distinctBy { it.i("id") }, manga)
        told(got.map { (d, p) -> ExploreRow(d.first, Pager(scope, Page(malTitles(p.first.take(PAGE * 2), manga), p.second || p.first.size > PAGE * 2)) { n ->
            // The rest of the first five hundred comes as the second page.
            if (p.first.size > PAGE * 2) { if (n == 2) Page(malTitles(p.first.drop(PAGE * 2), manga), p.second) else nodes(d.second, n - 1).let { Page(malTitles(it.first, manga), it.second) } }
            else nodes(d.second, n).let { Page(malTitles(it.first, manga), it.second) }
        }, "MyAnimeList") })
    }

    // MangaBaka

    /** Told a title's other names, as its search says them: the sources are searched by them. */
    internal var named: BakaNamed = { _, _ -> }
    private suspend fun baka(k: Exploring, s: Seek, told: (List<ExploreRow>) -> Unit) {
        val novels = k == Exploring.Novels
        class Row(val name: String, val sort: String, val query: String)
        fun from(name: String, l: String) = if (s.language != null) null else Row(name, "popularity_asc", bakaQuery(s, novels, false, bakaLanguages.getValue(l)))
        val all = bakaQuery(s, novels, false)
        // Five at once is as many as it takes.
        firsts(listOfNotNull(Row(tr("Trending"), "trending_30d", all), Row(tr("Popular"), "popularity_asc", all), from(if (novels) tr("From Korea") else tr("Manhwa"), "ko"), from(if (novels) tr("From China") else tr("Manhua"), "zh"), Row(tr("Best rated"), "score_desc", all)),
            told, { bakaList(platform, it.query, it.sort, 1, named) }) { r, p -> ExploreRow(r.name, Pager(scope, p) { n -> bakaList(platform, r.query, r.sort, n, named) }, "MangaBaka") }
    }

    private companion object { const val PAGE = 24; const val HOUR = 3_600_000L }
}
