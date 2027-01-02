package com.streamlah

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * AnimeZone (animezone.pl), a Polish site of anime (GitHub issue 74): a title's page names none of its episodes (they are behind
 * a button), its search's finds and an episode's players come only by its scripts. Read through the API its pages ask, GraphQL
 * at /api/graph, which answers anyone: its lists, its search, a title with all its episodes, and the players an episode has.
 * Its manga and novels are only told about there, with nothing to read: left out.
 */
object AnimeZoneSite {
    const val API = "animezone"
    private val lax = Json { ignoreUnknownKeys = true; isLenient = true }

    fun speaks(address: String) = hostIn(address)?.let { it == "animezone.pl" || it.endsWith(".animezone.pl") } == true
    /** Its address with the language it is read in ("https://animezone.pl/pl"): what it says of a title is in that. */
    fun home(address: String): String = (Regex("^https?://[^/?#]+").find(address)?.value ?: address.trimEnd('/')) + "/" + tongue(address)
    private fun tongue(address: String) = Regex("^https?://[^/?#]+/([a-z]{2})(?:[/?#]|$)").find(address)?.groupValues?.get(1) ?: "pl"

    /** [query]'s answer, its data; null where it didn't answer so. */
    suspend fun ask(platform: Platform, address: String, query: String, variables: JsonObject): JsonObject? {
        val o = home(address).substringBeforeLast('/')
        val body = buildJsonObject { put("query", query); put("variables", variables) }.toString()
        val a = runCatching { platform.send("$o/api/graph?_locale=${tongue(address)}", mapOf("Accept" to "application/json", "Content-Type" to "application/json", "Referer" to "$o/"), body, "POST") }.getOrNull() ?: return null
        if (!a.ok) return null
        return (runCatching { lax.parseToJsonElement(a.text) }.getOrNull() as? JsonObject)?.get("data") as? JsonObject
    }

    /** Its genres, by the word its addresses have for each. */
    private val genres = listOf("action" to "Action", "adventure" to "Adventure", "avant-garde" to "Avant garde", "boys-love" to "Boys love", "comedy" to "Comedy", "drama" to "Drama", "ecchi" to "Ecchi",
        "fantasy" to "Fantasy", "girls-love" to "Girls love", "gourmet" to "Gourmet", "horror" to "Horror", "mystery" to "Mystery", "romance" to "Romance", "sci-fi" to "Sci-fi", "slice-of-life" to "Slice of life",
        "sports" to "Sports", "supernatural" to "Supernatural", "suspense" to "Suspense")
    private val lists = listOf("episodes" to "Latest episodes", "added" to "Recently added", "airing" to "Ongoing", "popular" to "Popular", "rated" to "Top rated", "films" to "Movies")

    fun rows(address: String): List<SiteRow> = home(address).let { h ->
        lists.map { (key, name) -> SiteRow(name, "$h/series?list=$key") } + SiteRow("Genres", "$h/series?list=all", genres.map { (slug, name) -> SiteRow(name, "$h/series?genres=$slug") })
    }

    /** What a title is asked for in a list. */
    const val CARD = "title slug category{slug} cover{srcSet{path width}} ...on SerieWatchable{season{year}} __typename"

    /** The smallest of a picture's sizes that is sharp on a card, else its largest. */
    fun picture(e: JsonElement?, wide: Int = 288): String? {
        val sizes = (e.o("srcSet") as? JsonArray).orEmpty().mapNotNull { s -> s.s("path")?.let { (s.d("width")?.toInt() ?: 0) to it } }
        return (sizes.filter { it.first >= wide }.minByOrNull { it.first } ?: sizes.maxByOrNull { it.first })?.second
    }

    /** A player's address, as the site's own page puts it together: its server's pattern with this video's code in it; null where that says something else. */
    fun player(source: JsonElement): String? {
        val code = source.s("code")?.trim() ?: return null
        var at = source.o("server").s("pattern") ?: return null
        if ("{OID}" in at || "{ID}" in at) {
            val (oid, id) = code.split('_').takeIf { p -> p.size == 2 && p.all { it.isNotEmpty() } } ?: return null
            at = at.replace("{OID}", oid).replace("{ID}", id)
        }
        return at.replace("{CODE}", code).takeIf { it.startsWith("https://") && '{' !in it }
    }

    /** The dub its players say each is in, as [languagesOf] names it. */
    fun choice(source: JsonElement): SiteReader.PlayerChoice {
        val code = source.o("dubbingLanguage").s("code")?.lowercase()?.substringBefore('-')
        return SiteReader.PlayerChoice(source.d("resolution")?.toInt() ?: 0, code?.let { c -> languagesOf.entries.firstOrNull { (_, codes) -> c in codes }?.key })
    }
}

private fun JsonElement?.o(key: String): JsonElement? = (this as? JsonObject)?.get(key)
private fun JsonElement?.s(key: String): String? = (o(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
private fun JsonElement?.d(key: String): Double? = (o(key) as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
private fun JsonElement?.items(): List<JsonElement> = (o("items") as? JsonArray).orEmpty()

/** AnimeZone's lists, titles, episodes and players, read through its API ([AnimeZoneSite]); [play] opens an episode's players. */
class AnimeZoneShelf(private val platform: Platform, private val server: MediaServer,
    private val play: suspend (players: List<String>, page: String, choices: Map<String, SiteReader.PlayerChoice>) -> Streams) : ServerShelf {
    private val base get() = server.address
    private val home get() = AnimeZoneSite.home(base)
    private val map get() = server.site ?: SiteMap()
    private val size = 30

    private suspend fun ask(query: String, variables: JsonObject) = AnimeZoneSite.ask(platform, base, query, variables)
    private fun paged(page: Int, limit: Int = size) = buildJsonObject { put("page", page.coerceAtLeast(1)); put("limit", limit) }

    private fun title(e: JsonElement?): Title? {
        val slug = e.s("slug") ?: return null
        if (e.s("__typename") == "SerieReadable") return null
        return Title(e.s("title") ?: slug, "$home/series/$slug", server.sourceId, AnimeZoneSite.picture(e.o("cover")), null,
            type = map.typeOf(e.o("category").s("slug") != "movie"), year = e.o("season").s("year")?.toIntOrNull())
    }

    private suspend fun searched(query: String, sort: String, page: Int, genre: String? = null, format: String? = null): Page {
        val input = buildJsonObject {
            put("adultContent", false); put("query", query); put("pagination", paged(page))
            put("filter", buildJsonObject {
                put("kind", "WATCHABLE")
                genre?.let { g -> put("genres", buildJsonArray { add(JsonPrimitive(g)) }) }
                format?.let { f -> put("formats", buildJsonArray { add(JsonPrimitive(f)) }) }
            })
            put("sort", buildJsonObject { put("field", sort); put("direction", "DESC") })
        }
        val got = ask("query(\$i:SearchInput!){serieSearch(input:\$i){items{${AnimeZoneSite.CARD}}pagination{hasNext}}}", buildJsonObject { put("i", input) }).o("serieSearch")
        return Page(got.items().mapNotNull(::title), more(got))
    }
    private fun more(e: JsonElement?) = (e.o("pagination").o("hasNext") as? JsonPrimitive)?.booleanOrNull == true

    override suspend fun page(section: String, page: Int): Page {
        Regex("[?&]genres=([a-z-]+)").find(section)?.let { return searched("", "POPULARITY", page, genre = it.groupValues[1]) }
        return when (Regex("[?&]list=([a-z]+)").find(section)?.groupValues?.get(1)) {
            // An episode's card opens its title: one of each, where more than one episode of it is new.
            // (The API gives nine at a time and no other number, ten pages of them: two here are a page.)
            "episodes" -> if (page > 5) Page(emptyList(), false) else coroutineScope {
                val got = listOf(page * 2 - 1, page * 2).map { n -> async { ask("query(\$p:PaginationInput){recentPayableEpisodeReleases(pagination:\$p){items{episode{serie{${AnimeZoneSite.CARD}}}}pagination{hasNext}}}", buildJsonObject { put("p", paged(n, 9)) }).o("recentPayableEpisodeReleases") } }.map { it.await() }
                Page(got.flatMap { g -> g.items().mapNotNull { title(it.o("episode").o("serie")) } }.distinctBy { it.url }, page < 5 && more(got.last()))
            }
            "added" -> ask("query(\$p:PaginationInput){recentlyAddedSeries(pagination:\$p){items{${AnimeZoneSite.CARD}}pagination{hasNext}}}", buildJsonObject { put("p", paged(page)) }).o("recentlyAddedSeries")
                .let { g -> Page(g.items().mapNotNull(::title), more(g)) }
            "airing" -> if (page > 1) Page(emptyList(), false) else Page(ask("{currentlyPlayingSeries{items{${AnimeZoneSite.CARD}}}}", JsonObject(emptyMap())).o("currentlyPlayingSeries").items().mapNotNull(::title), false)
            "rated" -> searched("", "RATING", page)
            "films" -> searched("", "POPULARITY", page, format = "movie")
            "popular", "all" -> searched("", "POPULARITY", page)
            else -> Page(emptyList(), false)
        }
    }

    override suspend fun rows(): List<Row> = coroutineScope {
        map.rows.filter { it.choices.isEmpty() }.map { r -> async { runCatching { page(r.url, 1) }.getOrNull()?.items?.takeIf { it.isNotEmpty() }?.let { Row(r.name, it, r.url, more = true) } } }.mapNotNull { it.await() }
    }

    override suspend fun search(query: String): List<Title> = searchPage(query, 1).items
    override suspend fun searchPage(query: String, page: Int): Page = query.trim().ifEmpty { return Page(emptyList(), false) }.let { searched(it, "POPULARITY", page) }

    override suspend fun categories(): List<Category> = map.rows.filter { it.choices.isNotEmpty() }.map { r ->
        Category(r.url, r.name, listOf(CategoryFilter("f0", r.name, r.choices.map { Choice(it.url, it.name) })), emptyList())
    }
    override suspend fun categoryPage(category: Category, filters: Map<String, String>, query: String, page: Int): Page {
        if (query.isNotBlank()) return searchPage(query, page)
        val r = map.rows.firstOrNull { it.url == category.id } ?: return Page(emptyList(), false)
        return page(filters["f0"]?.takeIf { v -> r.choices.any { it.url == v } } ?: r.url, page)
    }

    /** All a title's episodes that can be played, [slug]'s, a hundred asked for at a time. */
    private suspend fun episodes(slug: String): List<Episode> {
        val all = ArrayList<Episode>()
        for (n in 1..40) {
            val got = ask("query(\$s:String!,\$p:PaginationInput!){singleSerieEpisodes(serie:{slug:\$s},pagination:\$p,sort:{field:INDEX,direction:ASC}){items{index name broadcastDate hasPlayableSources}pagination{hasNext}}}",
                buildJsonObject { put("s", slug); put("p", paged(n, 100)) }).o("singleSerieEpisodes") ?: break
            got.items().forEach { e ->
                val at = e.d("index")?.toInt() ?: return@forEach
                // One not out yet, or that nobody has put up, has no player.
                if ((e.o("hasPlayableSources") as? JsonPrimitive)?.booleanOrNull == true) all += Episode(e.s("name"), null, at, "$home/series/$slug/$at", null, null, null, e.s("broadcastDate")?.let(::parseIsoDate))
            }
            if (!more(got)) break
        }
        return all
    }

    override suspend fun details(t: Title): Details = coroutineScope {
        fun quiet(): Nothing = throw ServerError(tr("{1} didn't answer", hostIn(base) ?: base))
        val slug = Regex("/series/([^/?#]+)").find(t.url)?.groupValues?.get(1) ?: quiet()
        val said = async { ask("query(\$s:String!){singleSerie(by:{slug:\$s}){${AnimeZoneSite.CARD} description background{srcSet{path width}} genre{name} externalLinks{url} ...on SerieWatchable{episodeDuration}}}", buildJsonObject { put("s", slug) }).o("singleSerie") }
        val like = async { ask("query(\$s:String!){singleSerieRelatedSeries(by:{slug:\$s}){items{relatedTo{${AnimeZoneSite.CARD}}}}}", buildJsonObject { put("s", slug) }).o("singleSerieRelatedSeries").items().mapNotNull { title(it.o("relatedTo")) }.distinctBy { it.url } }
        val eps = episodes(slug)
        val m = said.await()?.takeIf { it.s("slug") != null } ?: quiet()
        val film = m.o("category").s("slug") == "movie" && eps.size <= 1
        val links = (m.o("externalLinks") as? JsonArray).orEmpty().mapNotNull { it.s("url") }
        fun id(site: String) = links.firstNotNullOfOrNull { Regex("${Regex.escape(site)}/anime/(\\d+)").find(it)?.groupValues?.get(1) }
        val ids = listOfNotNull(id("anilist.co")?.let { "anilist" to it }, id("myanimelist.net")?.let { "mal" to it }).toMap()
        val whole = title(m)
        Details(t.copy(name = whole?.name ?: t.name, poster = whole?.poster ?: t.poster, type = map.typeOf(!film), year = whole?.year ?: t.year), m.s("description"),
            AnimeZoneSite.picture(m.o("background"), 1200), (m.o("genre") as? JsonArray).orEmpty().mapNotNull { it.s("name") }, m.d("episodeDuration")?.toInt()?.takeIf { it > 0 },
            if (film) eps.firstOrNull()?.data else null, if (film) emptyList() else eps, like.await(), ids = ids)
    }

    override suspend fun streams(data: String): Streams {
        val (slug, n) = Regex("/series/([^/?#]+)/(\\d+)").find(data)?.destructured ?: return Streams(emptyList(), emptyList())
        val got = ask("query(\$s:String!,\$e:Int!){singleEpisodePlayableSources(serie:{slug:\$s},episodeIndex:\$e){items{resolution code dubbingLanguage{code} server{pattern}}}}",
            buildJsonObject { put("s", slug); put("e", n.toInt()) }).o("singleEpisodePlayableSources").items()
        val choices = LinkedHashMap<String, SiteReader.PlayerChoice>()
        for (s in got) AnimeZoneSite.player(s)?.let { if (it !in choices) choices[it] = AnimeZoneSite.choice(s) }
        // Mega's seals its video for its own page only.
        return play(choices.keys.filter { hostIn(it) != "mega.nz" }, data, choices)
    }
}
