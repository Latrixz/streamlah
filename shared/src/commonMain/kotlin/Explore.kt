package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*

/** Titles that aren't a source's: known by TMDB, or AniList for anime. */
const val TMDB = "tmdb"; const val ANILIST = "anilist"
val Title.explored get() = source == TMDB || source == ANILIST
val Title.isFilm get() = type == "Movie" || type == "AnimeMovie"

@Immutable data class Seek(val genre: String? = null, val year: Int? = null, val rating: Int? = null, val language: String? = null) { val any get() = this != Seek() }
class ExploreRow(val name: String, val pager: Pager)
/** More than a source tells: every name it goes by, where its trailer is, and how many seasons. */
class Found2(val names: List<String>, val trailer: String?, val seasons: String?, val line: String?)

/** TMDB's numbers for a genre, among films and among shows; none where it has none. */
val genres = linkedMapOf(
    "Action" to (28 to 10759), "Adventure" to (12 to 10759), "Animation" to (16 to 16), "Comedy" to (35 to 35), "Crime" to (80 to 80), "Documentary" to (99 to 99), "Drama" to (18 to 18),
    "Family" to (10751 to 10751), "Fantasy" to (14 to 10765), "History" to (36 to null), "Horror" to (27 to null), "Kids" to (null to 10762), "Music" to (10402 to null), "Mystery" to (9648 to 9648),
    "Reality" to (null to 10764), "Romance" to (10749 to null), "Sci-Fi" to (878 to 10765), "Thriller" to (53 to null), "War" to (10752 to 10768), "Western" to (37 to 37),
)
val animeGenres = listOf("Action", "Adventure", "Comedy", "Drama", "Fantasy", "Horror", "Mahou Shoujo", "Mecha", "Music", "Mystery", "Psychological", "Romance", "Sci-Fi", "Slice of Life", "Sports", "Supernatural", "Thriller")
/** As they were first made in. */
val exploreLanguages = linkedMapOf(
    "en" to "English", "zh" to "Chinese", "cn" to "Cantonese", "ko" to "Korean", "ja" to "Japanese", "hi" to "Hindi", "kn" to "Kannada", "ta" to "Tamil", "te" to "Telugu", "ml" to "Malayalam", "bn" to "Bengali", "mr" to "Marathi", "pa" to "Punjabi",
    "th" to "Thai", "vi" to "Vietnamese", "id" to "Indonesian", "ms" to "Malay", "tl" to "Filipino", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian", "pt" to "Portuguese", "tr" to "Turkish", "ru" to "Russian", "ar" to "Arabic",
)

private val loose = Json { ignoreUnknownKeys = true }
private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.o(k: String) = this[k] as? JsonObject
private fun JsonObject.all(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
private fun enc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = (b.toInt() and 0xff).toChar(); if (c.code < 128 && (c.isLetterOrDigit() || c in "-_.~")) c.toString() else "%" + c.code.toString(16).uppercase().padStart(2, '0') }
/** AniList writes its stories with a page's marks. */
fun unmarked(t: String?) = t?.replace(Regex("<[^>]+>"), " ")?.replace("&amp;", "&")?.replace("&quot;", "\"")?.replace("&#039;", "'")?.replace("&mdash;", "—")?.replace("&rsquo;", "’")?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null }

private const val ART = "https://image.tmdb.org/t/p/"

/** One of TMDB's; null for people and what has no name. */
fun tmdbTitle(o: JsonObject, kind: String?): Title? {
    val k = o.s("media_type") ?: kind ?: return null
    if (k != "movie" && k != "tv") return null
    val name = o.s("title") ?: o.s("name") ?: return null
    return Title(name, "$k/${o.i("id") ?: return null}", TMDB, o.s("poster_path")?.let { ART + "w342" + it }, null, if (k == "movie") "Movie" else "TvSeries", (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull(), o.d("vote_average")?.takeIf { it > 0 })
}
private fun animeNames(o: JsonObject) = o.o("title").let { t -> listOf("english", "romaji", "native").mapNotNull { t?.s(it) } }
fun animeTitle(o: JsonObject): Title? {
    val c = o.o("coverImage")
    return Title(animeNames(o).firstOrNull() ?: return null, "${o.i("id") ?: return null}", ANILIST, c?.s("extraLarge") ?: c?.s("large"), null, if (o.s("format") == "MOVIE") "AnimeMovie" else "Anime", o.i("seasonYear") ?: o.o("startDate")?.i("year"), o.d("averageScore")?.let { it / 10 })
}

class Explore(private val platform: Platform, private val scope: CoroutineScope, private val ownKey: () -> String) {
    var rows by mutableStateOf<List<ExploreRow>>(emptyList()); private set
    /** What its banner shows. */
    var lead by mutableStateOf<List<Title>>(emptyList()); private set
    var failed by mutableStateOf<String?>(null); private set
    /** Asking for them now. */
    var busy by mutableStateOf(false); private set
    private var said = ""; private var of: Pair<Boolean, Seek>? = null; private var at = 0L; private var job: Job? = null
    private val more = HashMap<String, Found2>()
    private val key get() = ownKey().ifEmpty { TrackerIds.tmdb }
    val hasKey get() = key.isNotEmpty()

    private suspend fun tmdb(path: String, vararg q: Pair<String, Any?>): JsonObject = withContext(Dispatchers.Default) {
        val text = withTimeout(15_000) { platform.fetch("https://api.themoviedb.org/3$path?api_key=$key" + q.filter { it.second != null }.joinToString("") { "&${it.first}=${enc(it.second.toString())}" }) }
        loose.parseToJsonElement(text).jsonObject
    }
    private suspend fun anilist(query: String): JsonObject = withContext(Dispatchers.Default) {
        val a = withTimeout(15_000) { platform.send("https://graphql.anilist.co", mapOf("Content-Type" to "application/json", "Accept" to "application/json"), buildJsonObject { put("query", query) }.toString()) }
        if (!a.ok) throw EngineError(if (a.code == 429) tr("AniList asks to wait a minute") else tr("AniList isn't reachable"))
        loose.parseToJsonElement(a.text).jsonObject.o("data") ?: throw EngineError(tr("AniList had no answer"))
    }

    /** What a file's name is on TMDB: the best of its search, near the year where one is known. Null without a key or a match. */
    suspend fun lookUp(name: String, year: Int?, show: Boolean): TmdbHit? {
        if (!hasKey || name.isBlank()) return null
        val kind = if (show) "tv" else "movie"
        suspend fun search(y: Int?) = tmdb("/search/$kind", "query" to name, (if (show) "first_air_date_year" else "year") to y, "language" to "en-US").all("results")
        val hits = search(year).ifEmpty { if (year != null) search(null) else emptyList() }
        val plain = name.replace("&", "and").lowercase().filter { it.isLetterOrDigit() }
        // Only the same name, and a year near it where both have one: a wrong picture is worse than none.
        fun yearOf(o: JsonObject) = (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull()
        val o = hits.firstOrNull { o -> listOf(o.s("title") ?: o.s("name"), o.s("original_title") ?: o.s("original_name")).any { it.orEmpty().replace("&", "and").lowercase().filter { c -> c.isLetterOrDigit() } == plain } && (year == null || yearOf(o) == null || kotlin.math.abs(yearOf(o)!! - year) <= 1) } ?: return null
        val id = o.i("id") ?: return null
        val imdb = runCatching { tmdb("/$kind/$id/external_ids").s("imdb_id") }.getOrNull()
        val names = (o["genre_ids"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull }.mapNotNull { g -> genres.entries.firstOrNull { (if (show) it.value.second else it.value.first) == g }?.key }
        return TmdbHit(id.toString(), o.s("title") ?: o.s("name") ?: name, (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull(), o.s("poster_path")?.let { ART + "w342" + it }, o.s("backdrop_path")?.let { ART + "w1280" + it }, o.s("overview"), o.d("vote_average")?.takeIf { it > 0 }, imdb, names)
    }

    /** Fills the page for [anime] and [seek], unless it holds just that and not for long. */
    fun load(anime: Boolean, seek: Seek, again: Boolean = false) {
        val again = again || said != Lang.code; said = Lang.code
        if (!again && of == anime to seek && rows.isNotEmpty() && platform.now() - at < 30 * 60_000) return
        if (!again && of == anime to seek && job?.isActive == true) return
        job?.cancel()
        if (of != anime to seek) { rows = emptyList(); lead = emptyList() }
        of = anime to seek; failed = null
        job = scope.launch {
            busy = true
            try {
                try { if (anime) anime(seek) else films(seek); at = platform.now() } catch (e: TimeoutCancellationException) { failed = tr("It took too long to answer") } catch (e: CancellationException) { throw e } catch (t: Throwable) { if (rows.isEmpty()) failed = if (t.message?.contains("resolve host") == true) tr("There is no connection") else if (!anime && t.message == "HTTP 401") tr("TMDB didn't accept your key. See Settings, Services and keys") else t.message ?: tr("Couldn't be reached") }
            } finally { if (job === coroutineContext[Job]) busy = false }
        }
    }
    private class Def(val name: String, val kind: String, val path: String, vararg val q: Pair<String, Any?>)
    private suspend fun films(s: Seek) = coroutineScope {
        if (!hasKey) throw EngineError(tr("Films and shows need a TMDB key: add one in Settings, under Services and keys"))
        val today = platform.today()
        val defs = if (!s.any) listOf(
            Def(tr("Trending films"), "movie", "/trending/movie/week"), Def(tr("Trending shows"), "tv", "/trending/tv/week"), Def(tr("In cinemas"), "movie", "/movie/now_playing"), Def(tr("New episodes today"), "tv", "/tv/airing_today"),
            Def(tr("Popular films"), "movie", "/movie/popular"), Def(tr("Popular shows"), "tv", "/tv/popular"), Def(tr("Coming soon"), "movie", "/movie/upcoming"), Def(tr("Best films"), "movie", "/movie/top_rated"), Def(tr("Best shows"), "tv", "/tv/top_rated"),
        ) else {
            val (movie, tv) = s.genre?.let { genres[it] } ?: (null to null)
            fun of(name: String, kind: String, vararg q: Pair<String, Any?>) = Def(name, kind, "/discover/$kind", "with_genres" to (if (kind == "movie") movie else tv), (if (kind == "movie") "primary_release_year" else "first_air_date_year") to s.year, "vote_average.gte" to s.rating, "with_original_language" to s.language, "vote_count.gte" to (if (s.rating != null) (if (s.language != null && s.language != "en") 20 else 150) else null), *q)
            listOf(
                of(tr("Popular films"), "movie", "sort_by" to "popularity.desc"), of(tr("Popular shows"), "tv", "sort_by" to "popularity.desc"),
                of(tr("New films"), "movie", "sort_by" to "primary_release_date.desc", "primary_release_date.lte" to today, "vote_count.gte" to 3), of(tr("New shows"), "tv", "sort_by" to "first_air_date.desc", "first_air_date.lte" to today, "vote_count.gte" to 3),
                of(tr("Best films"), "movie", "sort_by" to "vote_average.desc", "vote_count.gte" to 100), of(tr("Best shows"), "tv", "sort_by" to "vote_average.desc", "vote_count.gte" to 50),
                // One kind may not have the genre.
            ).filter { s.genre == null || (if (it.kind == "movie") movie else tv) != null }
        }
        suspend fun page(d: Def, n: Int): Page { val q = d.q.associate { it }.toList().toTypedArray(); val o = tmdb(d.path, *q, "page" to n, "language" to "en-US"); return Page(o.all("results").mapNotNull { tmdbTitle(it, d.kind) }.filter { it.poster != null }, n < (o.i("total_pages") ?: 0)) }
        val firsts = defs.map { d -> async { runCatching { page(d, 1) } } }
        val out = ArrayList<ExploreRow>()
        var wrong: Throwable? = null
        for ((i, f) in firsts.withIndex()) {
            val p = f.await().getOrElse { if (it is CancellationException && it !is TimeoutCancellationException) throw it; wrong = it; null } ?: continue
            if (p.items.isEmpty()) continue
            out += ExploreRow(defs[i].name, Pager(scope, p) { n -> page(defs[i], n) })
            rows = out.toList()
            if (out.size <= 2) lead = out.flatMap { it.pager.items.take(if (out.size == 1) 5 else 3) }.let { l -> if (out.size == 1) l else out[0].pager.items.take(3) + out[1].pager.items.take(3) }
        }
        if (out.isEmpty()) wrong?.let { throw it } ?: run { failed = tr("Nothing matches these choices") }
    }
    private val fields = "id title{romaji english native} coverImage{extraLarge large} bannerImage format averageScore seasonYear startDate{year}"
    private suspend fun anime(s: Seek) {
        val (y, m) = platform.today().split("-").let { it[0].toInt() to it[1].toInt() }
        val seasons = listOf("WINTER", "SPRING", "SUMMER", "FALL"); val now = (m - 1) / 3
        val last = if (now == 0) seasons[3] to y - 1 else seasons[now - 1] to y
        val limit = listOfNotNull(s.genre?.let { "genre:\"$it\"" }, s.rating?.let { "averageScore_greater:${it * 10 - 1}" }).joinToString(",").let { if (it.isEmpty()) "" else ",$it" }
        val year = s.year?.let { ",seasonYear:$it" }.orEmpty()
        val defs = listOfNotNull(
            tr("Trending") to "sort:TRENDING_DESC$year",
            if (s.year == null) tr("Airing now") to "status:RELEASING,sort:POPULARITY_DESC" else null,
            if (s.year == null) tr("Best of this season") to "season:${seasons[now]},seasonYear:$y,sort:SCORE_DESC" else null,
            if (s.year == null) tr("Best of last season") to "season:${last.first},seasonYear:${last.second},sort:SCORE_DESC" else null,
            tr("Popular") to "sort:POPULARITY_DESC$year", tr("Films") to "format:MOVIE,sort:POPULARITY_DESC$year",
            if (s.year == null) tr("Coming soon") to "status:NOT_YET_RELEASED,sort:POPULARITY_DESC" else null,
            tr("Best rated") to "sort:SCORE_DESC$year",
        )
        fun ask(d: Pair<String, String>, n: Int) = "Page(page:$n,perPage:24){pageInfo{hasNextPage} media(type:ANIME,isAdult:false,${d.second}$limit){$fields}}"
        fun page(o: JsonObject?): Page = Page(o?.all("media").orEmpty().mapNotNull { a -> animeTitle(a)?.also { t -> more[t.key] = Found2(animeNames(a), null, null, null) } }, (o?.o("pageInfo")?.get("hasNextPage") as? JsonPrimitive)?.booleanOrNull == true)
        // All in one question: it answers only so many a minute.
        val got = anilist("{" + defs.withIndex().joinToString(" ") { (i, d) -> "r$i:" + ask(d, 1) } + "}")
        rows = defs.mapIndexedNotNull { i, d -> page(got.o("r$i")).takeIf { it.items.isNotEmpty() }?.let { p -> ExploreRow(d.first, Pager(scope, p) { n -> page(anilist("{" + ask(d, n) + "}").o("Page")) }) } }
        lead = rows.firstOrNull()?.pager?.items?.take(6).orEmpty()
        if (rows.isEmpty()) failed = tr("Nothing matches these choices")
    }

    fun about(t: Title): Found2? = more[t.key]
    suspend fun details(t: Title): Details = if (t.source == TMDB) ofTmdb(t) else ofAnime(t)
    private suspend fun ofTmdb(t: Title): Details {
        val kind = t.url.substringBefore('/')
        val o = tmdb("/" + t.url, "language" to "en-US", "append_to_response" to "credits,videos,external_ids,alternative_titles,translations,recommendations")
        val people = o.o("credits")?.all("cast").orEmpty().take(24).mapNotNull { p -> p.s("name")?.let { Person(it, p.s("profile_path")?.let { x -> ART + "w185" + x }, p.s("character")) } }.distinctBy { it.name }
        val own = o.s("title") ?: o.s("name") ?: t.name
        // Its first name, and those it goes by where the sources are from.
        val others = o.o("alternative_titles").let { a -> a?.all("titles").orEmpty() + a?.all("results").orEmpty() }.filter { it.s("iso_3166_1") in setOf("US", "GB", "CN", "TW", "HK", "KR", "JP", "IN", "TH", "SG") }.mapNotNull { it.s("title") }
        val told = o.o("translations")?.all("translations").orEmpty().filter { it.s("iso_639_1") in setOf("zh", "ko", "ja", "en", "hi") }.mapNotNull { it.o("data")?.let { d -> d.s("title") ?: d.s("name") } }
        val video = o.o("videos")?.all("results").orEmpty().filter { it.s("site") == "YouTube" }.sortedBy { if (it.s("type") == "Trailer") 0 else if (it.s("type") == "Teaser") 1 else 2 }.firstOrNull()?.s("key")
        val n = o.i("number_of_seasons"); val e = o.i("number_of_episodes")
        more[t.key] = Found2((listOf(own) + listOfNotNull(o.s("original_title") ?: o.s("original_name")) + told + others).distinct(), video?.let { "https://www.youtube.com/watch?v=$it" }, if (kind == "tv" && n != null) listOfNotNull(if (n == 1) tr("1 season") else tr("{1} seasons", n), e?.let { counted(it, "episode") }).joinToString("  ·  ") else null, o.s("tagline"))
        return Details(
            (tmdbTitle(o, kind) ?: t).copy(poster = o.s("poster_path")?.let { ART + "w342" + it } ?: t.poster), o.s("overview"), o.s("backdrop_path")?.let { ART + (if (platform.lowMemory) "w780" else "w1280") + it },
            o.all("genres").mapNotNull { it.s("name") }, o.i("runtime")?.takeIf { it > 0 } ?: (o["episode_run_time"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.intOrNull }, null, emptyList(),
            o.o("recommendations")?.all("results").orEmpty().mapNotNull { tmdbTitle(it, kind) }.filter { it.poster != null }, people, o.s("status"), false, listOfNotNull(o.o("external_ids")?.s("imdb_id")?.let { "imdb" to it }, "tmdb" to t.url.substringAfter('/')).toMap(),
        )
    }
    private suspend fun ofAnime(t: Title): Details {
        val o = anilist("{Media(id:${t.url.toInt()},type:ANIME){$fields description(asHtml:false) genres duration episodes status synonyms idMal trailer{id site} characters(sort:ROLE,perPage:20){edges{role node{name{full} image{medium}}}} recommendations(sort:RATING_DESC,perPage:15){nodes{mediaRecommendation{$fields}}}}}").o("Media") ?: throw EngineError(tr("It isn't there any more"))
        val names = animeNames(o) + (o["synonyms"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val video = o.o("trailer")?.takeIf { it.s("site") == "youtube" }?.s("id")
        more[t.key] = Found2(names.distinct(), video?.let { "https://www.youtube.com/watch?v=$it" }, o.i("episodes")?.takeIf { o.s("format") != "MOVIE" }?.let { counted(it, "episode") }, null)
        return Details(
            animeTitle(o) ?: t, unmarked(o.s("description")), o.s("bannerImage"), (o["genres"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }, o.i("duration"), null, emptyList(),
            o.o("recommendations")?.all("nodes").orEmpty().mapNotNull { it.o("mediaRecommendation") }.mapNotNull { animeTitle(it) },
            o.o("characters")?.all("edges").orEmpty().mapNotNull { e -> val n = e.o("node"); n?.o("name")?.s("full")?.let { Person(it, n.o("image")?.s("medium"), e.s("role")?.lowercase()?.replaceFirstChar { c -> c.uppercase() }) } }.distinctBy { it.name },
            when (o.s("status")) { "FINISHED" -> "Completed"; "RELEASING" -> "Ongoing"; "NOT_YET_RELEASED" -> "Not out yet"; else -> null }, false, listOfNotNull("anilist" to t.url, o.i("idMal")?.let { "mal" to "$it" }).toMap(),
        )
    }
}

/** Which sources have a title: asked a few at a time, and taken up again where it was left. */
class Seeker(private val store: Store, val title: Title) {
    var found by mutableStateOf<List<Pair<Source, Title>>>(emptyList()); private set
    var left by mutableIntStateOf(-1); private set
    private val asked = HashSet<String>()
    val done get() = left == 0
    suspend fun run(names: List<String>, year: Int?) = coroutineScope {
        val film = title.isFilm; val anime = title.source == ANILIST
        val at = store.order()
        // Anime is looked for in what has it.
        val all = store.sources.filter { it.hasMainPage || it.addon == null }.filter { s -> val k = kindsOf(s); k.isEmpty() || if (anime) "Anime" in k else k.any { it != "Live" && it != "Anime" } }.sortedBy { at[it.id] ?: 999 }
        left = all.count { it.id !in asked }
        val foreignOnes = names.filter { foreign(it) }; val plain = names.filter { !foreign(it) }
        val room = Semaphore(if (store.platform.lowMemory) 2 else 5)
        for (s in all) if (s.id !in asked) launch {
            room.withPermit {
                val ways = (if (s.lang?.startsWith("zh") == true || s.lang?.startsWith("ja") == true || s.lang?.startsWith("ko") == true) foreignOnes.take(2) + plain.take(1) else plain.take(2) + foreignOnes.take(1))
                val hit = try { withTimeout(20_000) { var h: Title? = null; for (n in ways) { h = store.search(s, n)?.items?.firstOrNull { same(names, year, film, it) }; if (h != null) break }; h } } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                asked += s.id; left--
                if (hit != null) found = (found + (s to hit)).sortedBy { at[it.first.id] ?: 999 }
            }
        }
    }
}
