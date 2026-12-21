package com.streamlah


import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * A site made by Manus (donghua-ar.me): its page is an empty shell its scripts fill from its own API, tRPC at /api/trpc,
 * which answers anyone that says it is the site's own client (`x-trpc-source: client`). Read through that API, not its
 * pages: series and films, their episodes, and each episode's files (Gofile's, Google Drive's) as the site's player has them.
 * An episode its members see first ([vipExclusive], for some days) is left out until it is free; the members' own server
 * is never asked.
 */
object TrpcSite {
    const val API = "trpc"
    private val lax = Json { ignoreUnknownKeys = true; isLenient = true }

    fun origin(address: String) = Regex("^https?://[^/?#]+").find(address)?.value ?: address.trimEnd('/')
    fun headers(address: String) = mapOf("x-trpc-source" to "client", "Referer" to origin(address) + "/", "Accept" to "application/json")

    /** [proc]'s answer ([input] null where it takes none), its data; null where it didn't answer so. */
    suspend fun ask(platform: Platform, address: String, proc: String, input: String? = null): JsonElement? {
        val q = input?.let { "?input=" + encodePart("{\"json\":$it}") }.orEmpty()
        val a = runCatching { platform.send("${origin(address)}/api/trpc/$proc$q", headers(address), null, "GET") }.getOrNull() ?: return null
        if (!a.ok) return null
        val o = runCatching { lax.parseToJsonElement(a.text) }.getOrNull() as? JsonObject ?: return null
        return ((o["result"] as? JsonObject)?.get("data") as? JsonObject)?.get("json")
    }

    /** It is one: its API names its newest series. */
    suspend fun speaks(platform: Platform, address: String): Boolean =
        (ask(platform, address, "series.latest", "{\"limit\":1}") as? JsonArray)?.firstOrNull()?.let { it.str("slug") != null } == true

    /**
     * Its rows, named as its own menu names them (read from its page after it loads, [rendered]): its home's newest, its
     * completed series, its popular ones and its films, and its genres to choose among.
     */
    suspend fun rows(platform: Platform, address: String, rendered: String?): List<SiteRow> {
        val o = origin(address)
        val said = HashMap<String, String>()
        // Its menu's words (its <nav>'s, where it has one with them), not its logo's (a link home with its picture).
        val menu = rendered?.let { r -> Regex("(?is)<nav\\b.*?</nav>").findAll(r).map { it.value }.firstOrNull { "\"/completed\"" in it || "\"/movies\"" in it } ?: r }
        if (menu != null) for (m in Regex("(?is)<a\\b[^>]*href=\"(/[a-z]*)\"[^>]*>(.*?)</a>").findAll(menu)) {
            if (Regex("(?i)<img\\b").containsMatchIn(m.groupValues[2]) && m.groupValues[1] == "/") continue
            val name = m.groupValues[2].replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
            if (name.isNotEmpty() && name.length <= 40) said.getOrPut(m.groupValues[1]) { name }
        }
        fun name(path: String, or: String) = said[path] ?: or
        val genres = (ask(platform, address, "genres.list") as? JsonArray).orEmpty().mapNotNull { g ->
            val slug = g.str("slug") ?: return@mapNotNull null
            SiteRow(g.str("name") ?: g.str("nameEn") ?: slug, "$o/genres/$slug")
        }
        val films = (ask(platform, address, "movies.list") as? JsonArray).orEmpty().isNotEmpty()
        return listOfNotNull(
            SiteRow(name("/", tr("Home")), "$o/"),
            SiteRow(name("/completed", tr("Completed")), "$o/completed"),
            SiteRow(name("/popular", tr("Popular")), "$o/popular"),
            SiteRow(name("/movies", tr("Movies")), "$o/movies").takeIf { films },
            SiteRow(name("/genres", tr("Genres")), "$o/genres", genres).takeIf { genres.isNotEmpty() },
        )
    }

    /** Whether an episode is still its members' only: one is free once its days for them have passed. */
    fun membersOnly(e: JsonElement, now: Long): Boolean {
        if (e.flag("isStillExclusive") == true) return true
        if (e.flag("vipExclusive") != true) return false
        val days = e.num("vipExclusiveDays") ?: return true
        val from = e.str("publishedAt")?.let { parseIsoDate(it) } ?: e.str("createdAt")?.let { parseIsoDate(it) } ?: return true
        return now < from + days * 86_400_000L
    }

    /** A Google Drive file's page, as its file itself (as the site's player turns it); others as they are. */
    fun fileOf(url: String): String =
        Regex("drive\\.google\\.com/file/d/([\\w-]+)").find(url)?.groupValues?.get(1)?.let { "https://drive.usercontent.google.com/download?id=$it&export=download&confirm=t" } ?: url

    /**
     * An episode's or film's files, as its servers name them: the softsub first (its subtitles inside the file, Arabic),
     * then each hardsub (the words drawn in). Players of other sites (its filemoon) where it has no file of its own.
     */
    fun files(e: JsonElement): Pair<List<Stream>, List<String>> {
        val soft = e.str("softsubQuality"); val hard = e.str("hardsubQuality")
        fun q(s: String?) = s?.let { Regex("(?i)(\\d{3,4})p").find(it)?.groupValues?.get(1)?.toIntOrNull() ?: if (it.contains("4k", true)) 2160 else null } ?: 0
        val links = listOf("videoUrl" to ("Softsub" to soft), "videoUrl2" to ("Hardsub" to hard), "videoUrl3" to ("Hardsub" to hard)).mapNotNull { (key, how) ->
            val u = e.str(key)?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            val file = fileOf(u)
            val name = listOfNotNull(how.first, how.second).joinToString(" ")
            Stream(name, file, q(how.second), streamKindOf(file), emptyMap(), false, from = hostIn(file))
        }.distinctBy { it.url }
        val players = listOfNotNull(e.str("filemoonUrl"), e.str("earnvidsUrl")).filter { it.startsWith("http") }
        return links to players
    }

}

private fun JsonElement.str(key: String): String? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
private fun JsonElement.num(key: String): Int? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
private fun JsonElement.flag(key: String): Boolean? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.booleanOrNull

/** "2026-12-14T18:06:34.000Z" as ms; null where it isn't one. */
fun parseIsoDate(s: String): Long? {
    val m = Regex("^(\\d{4})-(\\d{2})-(\\d{2})(?:T(\\d{2}):(\\d{2})(?::(\\d{2}))?)?").find(s) ?: return null
    val (y, mo, d) = (1..3).map { m.groupValues[it].toInt() }
    val h = m.groupValues[4].toIntOrNull() ?: 0; val mi = m.groupValues[5].toIntOrNull() ?: 0; val se = m.groupValues[6].toIntOrNull() ?: 0
    // Days since 1970 (a proleptic Gregorian calendar's).
    val yy = if (mo <= 2) y - 1 else y
    val era = (if (yy >= 0) yy else yy - 399) / 400
    val yoe = yy - era * 400
    val doy = (153 * (mo + (if (mo > 2) -3 else 9)) + 2) / 5 + d - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    val days = era * 146097L + doe - 719468
    return ((days * 24 + h) * 60 + mi) * 60_000L + se * 1000L
}

/** A Manus site's titles, rows and episodes, read through its API ([TrpcSite]). */
class TrpcShelf(private val platform: Platform, private val server: MediaServer, private val catch: suspend (String) -> Streams) : ServerShelf {
    private val map get() = server.site ?: SiteMap()
    private val base get() = server.address
    private val origin get() = TrpcSite.origin(base)
    private val source get() = server.sourceId
    /** Each series' id by its slug, as its episodes are asked for by id. */
    private val ids = HashMap<String, Int>()

    private suspend fun ask(proc: String, input: String? = null) = TrpcSite.ask(platform, base, proc, input)
    private fun q(s: String) = Json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(s))

    private fun title(e: JsonElement, film: Boolean): Title? {
        val slug = e.str("slug") ?: return null
        e.num("id")?.let { if (!film) ids[slug] = it }
        val name = e.str("title") ?: e.str("titleEn") ?: slug
        return Title(name, "$origin/${if (film) "movies" else "series"}/$slug", source, e.str("image"), null,
            type = map.typeOf(!film) ?: if (film) "Movie" else "TvSeries", year = e.num("year"),
            score = e.str("rating")?.toDoubleOrNull()?.takeIf { it > 0 }, quality = e.str("quality"))
    }
    private fun titles(a: JsonElement?, film: Boolean) = (a as? JsonArray).orEmpty().mapNotNull { title(it, film) }

    private suspend fun list(section: String): List<Title> {
        val path = section.removePrefix(origin).trimEnd('/')
        return when {
            path.isEmpty() -> titles(ask("series.latest", "{\"limit\":200}"), false)
            path == "/completed" -> titles((ask("series.list", "{\"limit\":200}") as? JsonArray)?.filter { it.str("status") == "completed" }?.let(::JsonArray), false)
            path == "/popular" -> titles(ask("series.popular", "{\"limit\":200}"), false)
            path == "/movies" -> titles(ask("movies.list"), true)
            // Its genres with none chosen: all of it, its series and then its films.
            path == "/genres" -> titles(ask("series.list", "{\"limit\":200}"), false) + titles(ask("movies.list"), true)
            path.startsWith("/genres/") -> titles(ask("series.listByGenre", "{\"genreSlug\":${q(path.substringAfter("/genres/"))}}"), false)
            else -> emptyList()
        }
    }

    override suspend fun rows(): List<Row> = map.rows.filter { it.choices.isEmpty() }.mapNotNull { r ->
        runCatching { list(r.url) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { Row(r.name, it, r.url, more = true) }
    }

    override suspend fun page(section: String, page: Int): Page = if (page > 1) Page(emptyList(), false) else Page(list(section), false)

    override suspend fun search(query: String): List<Title> {
        val q = query.trim().ifEmpty { return emptyList() }
        return (ask("globalSearch.search", "{\"query\":${q(q)},\"limit\":40}") as? JsonArray).orEmpty().mapNotNull { title(it, it.str("type") == "movie") }
    }

    override suspend fun categories(): List<Category> = map.rows.filter { it.choices.isNotEmpty() }.map { r ->
        Category(r.url, r.name, listOf(CategoryFilter("f0", r.name, r.choices.map { Choice(it.url, it.name) })), emptyList())
    }

    override suspend fun categoryPage(category: Category, filters: Map<String, String>, query: String, page: Int): Page {
        if (query.isNotBlank()) return searchPage(query, page)
        val r = map.rows.firstOrNull { it.url == category.id } ?: return Page(emptyList(), false)
        return page(filters["f0"]?.takeIf { v -> r.choices.any { it.url == v } } ?: r.url, page)
    }

    private suspend fun idOf(slug: String): Int? = ids[slug] ?: ask("series.getBySlug", "{\"slug\":${q(slug)}}")?.num("id")?.also { ids[slug] = it }

    override suspend fun details(t: Title): Details {
        val path = t.url.removePrefix(origin)
        val slug = path.substringAfterLast('/')
        if (path.startsWith("/movies/")) {
            val m = ask("movies.getBySlug", "{\"slug\":${q(slug)}}") ?: throw ServerError(tr("{1} didn't answer", hostIn(base) ?: base))
            return Details(title(m, true) ?: t, m.str("description"), m.str("bannerImage"), emptyList(), m.num("duration"), t.url, emptyList(), emptyList())
        }
        val s = ask("series.getBySlug", "{\"slug\":${q(slug)}}") ?: throw ServerError(tr("{1} didn't answer", hostIn(base) ?: base))
        val id = s.num("id")?.also { ids[slug] = it }
        val now = platform.now()
        val episodes = (id?.let { ask("episodes.listBySeries", "{\"seriesId\":$it}") } as? JsonArray).orEmpty()
            .filter { !TrpcSite.membersOnly(it, now) }
            .sortedBy { it.num("sortOrder") ?: it.str("episodeNumber")?.toDoubleOrNull()?.toInt() ?: 0 }
            .mapNotNull { e ->
                val n = e.str("episodeNumber") ?: return@mapNotNull null
                Episode(e.str("title") ?: n.takeIf { it.toIntOrNull() == null }, null, n.toIntOrNull(), "$origin/watch/$slug/${encodePart(n)}",
                    e.str("thumbnail"), null, null, e.str("publishedAt")?.let(::parseIsoDate) ?: e.str("createdAt")?.let(::parseIsoDate))
            }
        val status = when (s.str("status")) { "completed" -> "Completed"; "ongoing" -> "Ongoing"; else -> null }
        return Details(title(s, false) ?: t, s.str("description"), s.str("bannerImage"), emptyList(), null, null, episodes, emptyList(), status = status)
    }

    override suspend fun streams(data: String): Streams {
        val path = data.removePrefix(origin)
        val e = if (path.startsWith("/movies/")) ask("movies.getBySlug", "{\"slug\":${q(path.substringAfterLast('/'))}}")
        else {
            val parts = path.removePrefix("/watch/").split('/')
            val id = parts.getOrNull(0)?.let { idOf(it) }
            val n = parts.getOrNull(1)?.let(::decodePart)
            if (id == null || n == null) null else ask("episodes.getByNumber", "{\"seriesId\":$id,\"episodeNumber\":${q(n)}}")
        }
        if (e == null || TrpcSite.membersOnly(e, platform.now())) return Streams(emptyList(), emptyList())
        val (links, players) = TrpcSite.files(e)
        if (links.isNotEmpty()) return Streams(links, emptyList())
        // Only on other sites' players (its filemoon's): caught on them.
        for (p in players) runCatching { catch(p) }.getOrNull()?.takeIf { it.links.isNotEmpty() }?.let { return it }
        return Streams(emptyList(), emptyList())
    }
}
